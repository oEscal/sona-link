package io.github.oescal.sonydevicecenter.firmware

import android.Manifest
import androidx.core.content.edit
import android.app.*
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.job.JobParameters
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import io.github.oescal.sony.protocol.FirmwareCatalogue
import io.github.oescal.sony.protocol.FirmwareRelease
import io.github.oescal.sonydevicecenter.MainActivity
import io.github.oescal.sonydevicecenter.R
import io.github.oescal.sonydevicecenter.SonyApplication
import io.github.oescal.sonydevicecenter.data.AppState
import io.github.oescal.sonydevicecenter.data.Connection
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import java.net.URL
import java.time.LocalDate
import java.time.ZoneOffset
import javax.net.ssl.HttpsURLConnection

private const val INDEX = "https://raw.githubusercontent.com/oEscal/sony-device-center-android/firmware/firmware.txt"
private const val DAY = 86_400_000L
private const val WEEK = 7 * DAY
private const val JOB = 4601
private const val CHANNEL = "headphone-firmware"
internal const val NOTICE = 4602

data class FirmwareStatus(
    val address: String, val model: String, val installed: String,
    val release: FirmwareRelease? = null, val dismissed: Boolean = false,
    val checking: Boolean = false, val failed: Boolean = false, val notifications: Boolean = false
) {
    val update get() = release?.newerThan(installed) == true
    val banner get() = update && !dismissed
    val summary get() = when {
        update -> "Version ${release?.version} available"
        checking -> "Checking for updates…"
        failed -> "Last check unavailable"
        release == null -> "Version $installed"
        release.version == installed -> "Up to date · $installed"
        else -> "Installed $installed · Listed ${release.version}"
    }
}

private fun fetch(url: String, limit: Int): String {
    val connection = URL(url).openConnection() as HttpsURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 6000
        connection.readTimeout = 8000
        check(connection.responseCode == 200 && connection.contentLengthLong <= limit)
        return connection.inputStream.use { input ->
            val bytes = ByteArray(limit + 1)
            var size = 0
            while (size < bytes.size) {
                val count = input.read(bytes, size, bytes.size - size)
                if (count < 0) break
                size += count
            }
            check(size in 1..limit)
            String(bytes, 0, size, Charsets.UTF_8)
        }
    } finally { connection.disconnect() }
}

internal fun loadIndex(today: LocalDate, download: (String, Int) -> String = ::fetch): String {
    try {
        return download(INDEX, 2048).also { FirmwareCatalogue.decode(it, today) }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        // Private or stale GitHub index. Fetch the same public document for every model.
        val entries = FirmwareCatalogue.fromSony(download(FirmwareCatalogue.SOURCE, FirmwareCatalogue.MAX_BYTES), today)
        return FirmwareCatalogue.encode(entries, today)
    }
}

/** All catalogue I/O runs off the Bluetooth path. Never opens a device or sends a command. */
class FirmwareUpdates(private val context: Context, private val download: (LocalDate) -> String = { loadIndex(it) }) {
    private val prefs = context.getSharedPreferences("firmware", Context.MODE_PRIVATE)
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val lock = Mutex()
    private val mutable = MutableStateFlow<FirmwareStatus?>(null)
    val status = mutable.asStateFlow()
    private var checking = false
    private val ready = CompletableDeferred<Unit>()
    suspend fun awaitReady() = ready.await()

    suspend fun observe(states: StateFlow<AppState>, scope: CoroutineScope) {
        states.map { state ->
            val reading = state.headphone.takeIf { state.connection == Connection.CONNECTED }
            Triple(state.selected?.address, reading?.model, reading?.firmware)
        }.distinctUntilChanged().collect { (address, model, installed) ->
            select(address, model, installed)
            ready.complete(Unit)
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (status.value != null) {
                // Replace the persisted daily job when upgrading an existing installation.
                if (scheduler.getPendingJob(JOB)?.intervalMillis != WEEK) {
                    scheduler.schedule(JobInfo.Builder(JOB, ComponentName(context, FirmwareJob::class.java))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).setPeriodic(WEEK).build())
                }
                if (installed != null) scope.launch { refresh() }
            } else if (scheduler.getPendingJob(JOB) != null) scheduler.cancel(JOB)
        }
    }

    @Synchronized
    internal fun select(address: String?, name: String?, installed: String?) {
        val model = name?.let(FirmwareCatalogue::model)
        if (address != null && !installed.isNullOrBlank()) {
            val version = installed.trim()
            if (model != null && FirmwareCatalogue.validVersion(version))
                prefs.edit { putString("reading:$address", "$model $version") }
            else prefs.edit { remove("reading:$address") }
        }
        val reading = address?.let { prefs.getString("reading:$it", null) }?.split(' ')
        if (address == null || reading?.size != 2 || (model != null && reading.first() != model)) {
            mutable.value = null
            manager.cancel(NOTICE)
            return
        }
        if (prefs.getString("owner", null) != address) {
            manager.cancel(NOTICE)
            prefs.edit { putString("owner", address) }
        }
        render(FirmwareStatus(address, reading[0], reading[1]))
    }

    suspend fun refresh(force: Boolean = false) {
        if (status.value == null || !lock.tryLock()) return
        try {
            val now = System.currentTimeMillis()
            if (!force && now - prefs.getLong("attempt", 0) in 0 until WEEK) return
            setChecking(true)
            try {
                val today = LocalDate.now(ZoneOffset.UTC)
                val releases = FirmwareCatalogue.decode(download(today), today)
                // A valid weekly index may already be six days old when the phone checks.
                // Date the local snapshot from this check, keeping the actual release dates.
                val text = FirmwareCatalogue.encode(releases, today)
                currentCoroutineContext().ensureActive()
                prefs.edit { putString("index", text).putBoolean("failed", false).putLong("attempt", now) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                prefs.edit { putBoolean("failed", true).putLong("attempt", now) }
            } finally { setChecking(false) }
        } finally { lock.unlock() }
    }

    @Synchronized private fun setChecking(value: Boolean) { checking = value; render() }

    @Synchronized fun discard(shown: FirmwareStatus) {
        if (!shown.banner) return
        prefs.edit { putString("discard:${shown.address}:${shown.model}", shown.release!!.version) }
        render()
    }

    @Synchronized fun render() { mutable.value?.let { render(it) } }

    private fun render(state: FirmwareStatus) {
        val saved = prefs.getString("index", null)
        val latest = saved?.let {
            runCatching { FirmwareCatalogue.decode(it, LocalDate.now(ZoneOffset.UTC))[state.model] }.getOrNull()
        }
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Headphone firmware", NotificationManager.IMPORTANCE_DEFAULT))
        val enabled = (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            == PackageManager.PERMISSION_GRANTED) && manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        val key = "${state.address}:${state.model}"
        val next = state.copy(release = latest, checking = checking, notifications = enabled,
            failed = prefs.getBoolean("failed", false) || (saved != null && latest == null),
            dismissed = latest != null && prefs.getString("discard:$key", null) == latest.version)
        mutable.value = next
        if (!next.banner || latest == null) {
            manager.cancel(NOTICE)
            return
        }
        if (!enabled || prefs.getString("posted:$key", null) == latest.version) return
        val open = PendingIntent.getActivity(context, NOTICE,
            Intent(context, MainActivity::class.java).putExtra("section", "firmware"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_firmware)
            .setContentTitle("Firmware ${latest.version} available")
            .setContentText("${state.model} · Last read ${state.installed}")
            .setStyle(Notification.BigTextStyle().bigText(
                "${state.model} · Last read ${state.installed}\nCheck availability in Sony | Sound Connect."))
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
            .setTimeoutAfter(3 * DAY).build()
        try {
            manager.notify(NOTICE, notification)
            prefs.edit { putString("posted:$key", latest.version) }
        } catch (_: SecurityException) { /* Permission changed. Keep the in-app notice. */ }
    }
}

class FirmwareJob : JobService() {
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as SonyApplication
        work = app.applicationScope.launch {
            val initialized = withTimeoutOrNull(30_000) { app.firmware.awaitReady() }
            if (initialized != null) app.firmware.refresh()
            withContext(Dispatchers.Main) { jobFinished(params, initialized == null) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return true }
}
