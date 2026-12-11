package io.github.oescal.sonydevicecenter.wear

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import io.github.oescal.sony.wear.*
import kotlinx.coroutines.*

/** User-triggered only. No durable command queue, restart or retry. */
class WatchRequestService : Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var running=false
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("requests","Headphone controls",NotificationManager.IMPORTANCE_LOW))
        val notification=Notification.Builder(this,"requests").setSmallIcon(R.drawable.ic_headphones)
            .setContentTitle("Updating headphones").setContentText("Waiting for the Pixel").setOngoing(true).build()
        if(android.os.Build.VERSION.SDK_INT>=34) startForeground(1,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(1,notification)
        if(running) return START_NOT_STICKY
        running=true
        scope.launch {
            try {
                withTimeout(55_000) {
                    val repository=(application as WearApplication).repository
                    val bytes=intent?.getByteArrayExtra("command")
                    val c=if(bytes!=null) WearCodec.command(bytes) else widgetCommand(intent ?: return@withTimeout,repository)
                    c.validate(System.currentTimeMillis())
                    repository.request(c)
                }
            } catch(e:Exception) {
                if(e !is CancellationException || e is TimeoutCancellationException)
                    (application as WearApplication).repository.requestFailed("Request ended without confirmation. Refresh before trying again.")
            } finally { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
fun launchRequest(context: android.content.Context, command: Command) {
    androidx.core.content.ContextCompat.startForegroundService(context,Intent(context,WatchRequestService::class.java)
        .putExtra("command",WearCodec.encode(command)))
}
