package io.github.oescal.sonydevicecenter.tiles

import android.app.*
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.app.NotificationCompat
import io.github.oescal.sonydevicecenter.*
import io.github.oescal.sonydevicecenter.data.*
import kotlinx.coroutines.*

// Keep the original component names so installed Noise/Listening tiles migrate in place.
class NoiseTile : HeadphoneTile(HeadphoneToggle.NOISE_CANCELLING)
class AmbientTile : HeadphoneTile(HeadphoneToggle.AMBIENT)
class ListeningTile : HeadphoneTile(HeadphoneToggle.BACKGROUND_MUSIC)
class CinemaTile : HeadphoneTile(HeadphoneToggle.CINEMA)

fun HeadphoneToggle.serviceClass(): Class<out HeadphoneTile> = when (this) {
    HeadphoneToggle.NOISE_CANCELLING -> NoiseTile::class.java
    HeadphoneToggle.AMBIENT -> AmbientTile::class.java
    HeadphoneToggle.BACKGROUND_MUSIC -> ListeningTile::class.java
    HeadphoneToggle.CINEMA -> CinemaTile::class.java
}
fun HeadphoneToggle.icon(): Int = when (this) {
    HeadphoneToggle.NOISE_CANCELLING -> R.drawable.ic_noise
    HeadphoneToggle.AMBIENT -> R.drawable.ic_ambient
    HeadphoneToggle.BACKGROUND_MUSIC -> R.drawable.ic_listening
    HeadphoneToggle.CINEMA -> R.drawable.ic_cinema
}

abstract class HeadphoneTile(private val toggle: HeadphoneToggle) : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observing: Job? = null
    private val controller get() = (application as SonyApplication).controller
    override fun onStartListening() {
        super.onStartListening()
        if (observing == null) controller.tileShown()
        observing?.cancel()
        observing = scope.launch {
            controller.load()
            controller.state.collect { render(it) }
        }
    }
    private fun stopObserving() {
        observing?.cancel() ?: return
        observing = null
        controller.tileHidden()
    }
    override fun onStopListening() { stopObserving(); super.onStopListening() }
    override fun onDestroy() { stopObserving(); scope.cancel(); super.onDestroy() }
    private fun render(state: AppState) {
        val tile = qsTile ?: return
        val presentation = toggle.presentation(state)
        tile.label = toggle.label
        tile.subtitle = presentation.subtitle
        tile.state = when (presentation.status) {
            TileStatus.ACTIVE -> Tile.STATE_ACTIVE
            TileStatus.INACTIVE -> Tile.STATE_INACTIVE
            TileStatus.UNAVAILABLE -> Tile.STATE_UNAVAILABLE
        }
        tile.contentDescription = "${tile.label}. ${tile.subtitle}"
        tile.updateTile()
    }
    override fun onClick() {
        super.onClick()
        if (controller.busy) {
            Toast.makeText(this, "Another headphone update is in progress.", Toast.LENGTH_SHORT).show()
            return
        }
        val action = Runnable {
            scope.launch {
                controller.load()
                val state = controller.state.value
                if (state.access != Access.READY || state.selected == null) openApp()
                else try {
                    startForegroundService(Intent(this@HeadphoneTile, TileActionService::class.java).putExtra("toggle", toggle.name))
                } catch (_: RuntimeException) {
                    Toast.makeText(this@HeadphoneTile, getString(R.string.tile_open_app, getString(R.string.app_name)), Toast.LENGTH_LONG).show()
                }
            }
        }
        if (isLocked) unlockAndRun(action) else action.run()
    }
    @SuppressLint("StartActivityAndCollapseDeprecated") // Intent overload is required on API 31–33 only.
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("section", toggle.section)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, toggle.ordinal + 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else @Suppress("DEPRECATION") startActivityAndCollapse(intent)
    }
}

class TileActionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var running = false
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_NOT_STICKY
        if (intent == null) { stopSelf(); return START_NOT_STICKY }
        val toggle = HeadphoneToggle.entries.firstOrNull { it.name == intent.getStringExtra("toggle") }
        if (toggle == null) { stopSelf(); return START_NOT_STICKY }
        running = true
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(NotificationChannel("tile_actions", "Headphone controls", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, "tile_actions")
            .setSmallIcon(R.drawable.ic_headphones).setContentTitle("Updating headphones")
            .setContentText("Applying your Quick Settings action")
            .setContentIntent(open).setOngoing(true).setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).build()
        try { startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) }
        catch (_: RuntimeException) {
            Toast.makeText(this, getString(R.string.tile_permission, getString(R.string.app_name)), Toast.LENGTH_LONG).show()
            running = false; stopSelf(); return START_NOT_STICKY
        }
        scope.launch {
            val controller = (application as SonyApplication).controller
            try {
                val ok = controller.toggle(toggle)
                // A fresh reading can restore the tile even when the interrupted
                // write remains unconfirmed. Only report an actual issue.
                if (!ok) controller.state.value.error?.let { message ->
                    Toast.makeText(this@TileActionService, message, Toast.LENGTH_LONG).show()
                }
            } finally {
                running = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
