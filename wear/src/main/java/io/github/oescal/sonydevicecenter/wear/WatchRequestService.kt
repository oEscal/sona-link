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
    private val admission=WatchRequestAdmission()
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repository=(application as WearApplication).repository
        if(!admission.tryBegin(startId)) {
            repository.requestBusy("Another request is finishing. Try again shortly.")
            return START_NOT_STICKY
        }
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("requests","Headphone controls",NotificationManager.IMPORTANCE_LOW))
        val notification=Notification.Builder(this,"requests").setSmallIcon(R.drawable.ic_headphones)
            .setContentTitle("Updating headphones").setContentText("Waiting for the phone").setOngoing(true).build()
        try {
            if(android.os.Build.VERSION.SDK_INT>=34) startForeground(1,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(1,notification)
        } catch(error:Exception) {
            admission.finish { latest ->
                repository.requestBusy("The request service could not start. Open the controls and try again.")
                stopSelfResult(latest)
            }
            return START_NOT_STICKY
        }
        scope.launch {
            try {
                withTimeout(55_000) {
                    val bytes=intent?.getByteArrayExtra("command")
                    val c=if(bytes!=null) WearCodec.command(bytes) else widgetCommand(intent ?: return@withTimeout,repository)
                    c.validate(System.currentTimeMillis())
                    repository.request(c)
                }
            } catch(e:Exception) {
                if(e !is CancellationException || e is TimeoutCancellationException)
                    repository.requestFailed("Request ended without confirmation. Refresh before trying again.")
            } finally {
                admission.finish { latest ->
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelfResult(latest)
                }
            }
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

/** Exactly one worker owns the service; later start IDs are reported Busy. */
internal class WatchRequestAdmission {
    private val lock=Any()
    private var running=false
    private var latestStartId=0
    fun tryBegin(startId:Int):Boolean=synchronized(lock) {
        latestStartId=startId
        if(running) false else { running=true; true }
    }
    fun finish(action:(Int)->Unit)=synchronized(lock) {
        running=false
        action(latestStartId)
    }
}
fun launchRequest(context: android.content.Context, command: Command) {
    try {
        androidx.core.content.ContextCompat.startForegroundService(context,Intent(context,WatchRequestService::class.java)
            .putExtra("command",WearCodec.encode(command)))
    } catch(error:Exception) {
        (context.applicationContext as? WearApplication)?.repository?.requestBusy(
            "Could not start the request service. Open the controls and try again.")
    }
}
