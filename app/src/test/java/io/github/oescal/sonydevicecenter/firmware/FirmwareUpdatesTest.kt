package io.github.oescal.sonydevicecenter.firmware

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import io.github.oescal.sony.protocol.*
import io.github.oescal.sonydevicecenter.data.*
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirmwareUpdatesTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val model = "WH-1000XM6"
    private val today = LocalDate.now(ZoneOffset.UTC)
    private fun feed(version: String = "3.1.5") = FirmwareCatalogue.encode(FirmwareCatalogue.models.associateWith {
        FirmwareRelease(it, version, today.minusDays(1))
    }, today)
    private fun grant() { shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS) }

    @Test fun automaticChecksWaitAWeekEvenAfterFailureAndManualChecksBypassTheWait() = runBlocking {
        val prefs = context.getSharedPreferences("firmware", Application.MODE_PRIVATE)
        val previousWeek = FirmwareCatalogue.encode(FirmwareCatalogue.models.associateWith {
            FirmwareRelease(it, "3.1.5", today.minusDays(30))
        }, today.minusDays(6))
        var calls = 0
        val updates = FirmwareUpdates(context) {
            if (++calls == 2) error("offline")
            previousWeek
        }
        updates.select("a", model, "3.0.0")
        updates.refresh()
        val saved = FirmwareCatalogue.decode(prefs.getString("index", null)!!, today.plusDays(6))
        assertEquals(today.minusDays(30), saved.getValue(model).date)
        fun daysSinceAttempt(days: Long) {
            prefs.edit { putLong("attempt", System.currentTimeMillis() - TimeUnit.DAYS.toMillis(days)) }
        }
        daysSinceAttempt(6)
        updates.refresh()
        assertEquals(1, calls)
        daysSinceAttempt(7)
        updates.refresh()
        assertTrue(updates.status.value!!.failed)
        daysSinceAttempt(2)
        updates.refresh()
        assertEquals(2, calls)
        updates.refresh(force = true)
        assertEquals(3, calls)
        assertFalse(updates.status.value!!.failed)
    }

    @Test fun dismissSurvivesRestartAndIsScopedToDeviceAndRelease() = runBlocking {
        grant()
        val updates = FirmwareUpdates(context) { feed() }
        updates.select("a", model, "3.0.0")
        updates.refresh()
        assertTrue(updates.status.value!!.banner)
        updates.discard(updates.status.value!!)
        assertFalse(updates.status.value!!.banner)
        assertTrue(manager.activeNotifications.isEmpty())
        val restarted = FirmwareUpdates(context) { feed("3.10.0") }
        restarted.select("a", null, null)
        assertTrue(restarted.status.value!!.update)
        assertFalse(restarted.status.value!!.banner)
        restarted.select("b", model, "3.0.0")
        assertTrue(restarted.status.value!!.banner)
        restarted.select("a", null, null)
        restarted.refresh(force = true)
        assertTrue(restarted.status.value!!.banner)
        assertEquals(1, manager.activeNotifications.size)
        restarted.select("a", model, "3.10.0")
        assertFalse(restarted.status.value!!.update)
        assertTrue(manager.activeNotifications.isEmpty())
        restarted.select("a", "unknown", "1.0.0")
        assertNull(restarted.status.value)
    }

    @Test fun deniedPermissionStillShowsBannerAndFailedCheckKeepsCache() = runBlocking {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        var calls = 0
        val updates = FirmwareUpdates(context) { if (++calls == 1) feed() else error("offline") }
        updates.select("a", model, "3.0.0")
        updates.refresh()
        updates.refresh()
        assertEquals(1, calls)
        assertTrue(manager.activeNotifications.isEmpty())
        assertTrue(updates.status.value!!.banner)
        updates.refresh(force = true)
        assertTrue(updates.status.value!!.failed)
        assertTrue(updates.status.value!!.banner)
        grant()
        updates.render()
        assertEquals(1, manager.activeNotifications.size)
        FirmwareUpdates(context).select("a", null, null)
        assertEquals(1, manager.activeNotifications.size)
        manager.cancel(NOTICE)
        updates.render()
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun privateMirrorFallsBackWithoutSendingDeviceInformation() {
        val urls = mutableListOf<String>()
        val xml = FirmwareCatalogue.models.joinToString("", "<root>", "</root>") {
            "<content><productType>$it</productType><startUpdate>2024年1月1日</startUpdate>" +
                "<networkDL><term>開始</term><softwareVersion>3.1.5</softwareVersion></networkDL></content>"
        }
        val text = loadIndex(today) { url, _ ->
            urls += url
            if (urls.size == 1) error("404")
            xml
        }
        assertEquals("3.1.5", FirmwareCatalogue.decode(text, today)[model]?.version)
        assertEquals(2, urls.size)
        assertEquals(FirmwareCatalogue.SOURCE, urls.last())
        assertFalse(urls.any { it.contains(model, ignoreCase = true) })
        assertEquals(text, loadIndex(today) { _, _ -> text })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun schedulesOnlyAfterARealReadingAndDoesNotHoldBluetooth() = runTest {
        val states = MutableStateFlow(AppState(selected = PairedHeadphone("a", model)))
        val updates = FirmwareUpdates(context) { feed() }
        backgroundScope.launch { updates.observe(states, backgroundScope) }
        runCurrent()
        assertNull(updates.status.value)
        val scheduler = context.getSystemService(JobScheduler::class.java)
        assertTrue(scheduler.allPendingJobs.isEmpty())
        states.value = states.value.copy(connection = Connection.CONNECTED,
            headphone = HeadphoneState(model = model, firmware = "3.0.0"))
        runCurrent()
        val weekly = scheduler.allPendingJobs.single()
        assertTrue(weekly.isPeriodic)
        assertTrue(weekly.isPersisted)
        assertEquals(TimeUnit.DAYS.toMillis(7), weekly.intervalMillis)
        scheduler.schedule(JobInfo.Builder(weekly.id, weekly.service)
            .setPersisted(true).setPeriodic(TimeUnit.DAYS.toMillis(1)).build())
        assertEquals(TimeUnit.DAYS.toMillis(1), scheduler.allPendingJobs.single().intervalMillis)
        states.value = states.value.copy(connection = Connection.DISCONNECTED, headphone = HeadphoneState())
        runCurrent()
        assertEquals(TimeUnit.DAYS.toMillis(7), scheduler.allPendingJobs.single().intervalMillis)
        assertTrue(updates.status.value!!.banner)
        states.value = AppState()
        runCurrent()
        assertTrue(scheduler.allPendingJobs.isEmpty())
    }

    @Suppress("DEPRECATION")
    @Test fun androidNotificationOpensFirmwareAndRenders() = runBlocking {
        grant()
        val updates = FirmwareUpdates(context) { feed() }
        updates.select("a", model, "3.0.0")
        updates.refresh()
        val notification = manager.activeNotifications.single().notification
        assertEquals("Firmware 3.1.5 available", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("firmware", shadowOf(notification.contentIntent).savedIntent.getStringExtra("section"))
        assertTrue(notification.contentIntent.isImmutable)
        val content = Notification.Builder.recoverBuilder(context, notification).createBigContentView()!!
        val view = content.apply(context, FrameLayout(context))
        view.measure(View.MeasureSpec.makeMeasureSpec(824, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(420, View.MeasureSpec.AT_MOST))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(Color.WHITE)
        view.draw(canvas)
        val dir = File("build/ui-previews").apply { mkdirs() }
        File(dir, "firmware-notification.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Unit
    }
}
