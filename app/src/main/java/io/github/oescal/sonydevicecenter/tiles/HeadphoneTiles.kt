package io.github.oescal.sonydevicecenter.tiles

import android.app.*
import android.annotation.SuppressLint
import android.content.ComponentName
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
import io.github.oescal.sony.protocol.Feature
import kotlinx.coroutines.*

class NoiseTile : HeadphoneTile(false)
class ListeningTile : HeadphoneTile(true)

abstract class HeadphoneTile(private val listening: Boolean) : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observing: Job? = null
    private val controller get() = (application as SonyApplication).controller
    override fun onStartListening() {
        super.onStartListening()
        observing?.cancel()
        observing = scope.launch {
            controller.load()
            controller.state.collect { render(it) }
        }
    }
    override fun onStopListening() { observing?.cancel(); observing = null; super.onStopListening() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
    private fun render(state: AppState) {
        val tile = qsTile ?: return
        val connected = state.connection == Connection.CONNECTED
        val live = connected && if (listening) state.headphone.listeningAvailable
            else Feature.NOISE !in state.headphone.unavailable
        val unsupported = connected && if (listening) state.headphone.listeningMode == null else state.headphone.noise == null
        val value = if (live) {
            if (listening) state.headphone.listeningMode?.label else state.headphone.noise?.mode?.label
        } else if (listening) state.savedListening else state.savedNoise
        tile.label = if (listening) "Listening mode" else "Noise control"
        tile.subtitle = when {
            state.pending != null -> "Updating…"
            state.access == Access.PERMISSION -> "Set up in app"
            state.access == Access.BLUETOOTH_OFF -> "Bluetooth is off"
            unsupported -> "Not supported"
            live -> value ?: "Not supported"
            value != null -> "Saved · $value"
            else -> "Tap to connect"
        }
        tile.state = when {
            state.pending != null || state.access == Access.UNSUPPORTED || unsupported -> Tile.STATE_UNAVAILABLE
            live -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.contentDescription = "${tile.label}. ${tile.subtitle}"
        tile.updateTile()
    }
    override fun onClick() {
        super.onClick()
        if (controller.busy) return
        val action = Runnable {
            scope.launch {
                controller.load()
                val state = controller.state.value
                if (state.access != Access.READY || state.selected == null) openApp()
                else try {
                    startForegroundService(Intent(this@HeadphoneTile, TileActionService::class.java).putExtra("listening", listening))
                } catch (_: RuntimeException) {
                    Toast.makeText(this@HeadphoneTile, "Open Device Center to connect and try again.", Toast.LENGTH_LONG).show()
                }
            }
        }
        if (isLocked) unlockAndRun(action) else action.run()
    }
    @SuppressLint("StartActivityAndCollapseDeprecated") // Intent overload is required on API 31–33 only.
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("section", if (listening) "listening" else "noise")
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, if (listening) 2 else 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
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
            Toast.makeText(this, "Allow Nearby devices in Device Center, then try again.", Toast.LENGTH_LONG).show()
            running = false; stopSelf(); return START_NOT_STICKY
        }
        scope.launch {
            val controller = (application as SonyApplication).controller
            try {
                val ok = controller.cycle(intent.getBooleanExtra("listening", false))
                if (!ok) Toast.makeText(this@TileActionService, controller.state.value.error ?: "Another update is in progress", Toast.LENGTH_LONG).show()
            } finally {
                for (tile in listOf(NoiseTile::class.java, ListeningTile::class.java)) TileService.requestListeningState(this@TileActionService, ComponentName(this@TileActionService, tile))
                running = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
