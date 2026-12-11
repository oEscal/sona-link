package io.github.oescal.sonydevicecenter.wear

import android.content.Context
import android.annotation.SuppressLint
import com.google.android.gms.wearable.*
import io.github.oescal.sony.wear.*
import io.github.oescal.sonydevicecenter.data.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

fun AppState.watchSnapshot(revision: Long, now: Long): Snapshot {
    val h = headphone
    return Snapshot(target=selected?.let { Headphone(it.address,it.name) },
        battery=h.battery?.let { it.main ?: it.left ?: it.right },
        connected=connection == Connection.CONNECTED,
        noise=h.noise?.mode?.let { NoiseMode.valueOf(it.name) }, ambient=h.noise?.level,
        listening=h.listeningMode?.let { ListeningMode.valueOf(it.name) },
        room=h.room.takeIf { h.bgm!=null }?.let { Room.valueOf(it.name) }, modes=h.listeningModes.map { ListeningMode.valueOf(it.name) }.toSet(),
        hosts=h.hosts?.map { Host(it.address,it.name,it.connected,it.playback) },
        unavailable=h.unavailable.mapKeys { it.key.name }, pending=pending,error=error,
        accessError=access.takeIf { it!=Access.READY }?.explanation,
        revision=revision, observedAt=if (connection == Connection.CONNECTED) now else 0)
}
/** Durable tombstones prevent process death or duplicate RPC delivery replaying a SET. */
// Synchronous IO-thread commits are required before issuing a mutation or returning its receipt.
@SuppressLint("ApplySharedPref", "UseKtx")
class PhoneWearBridge(private val context: Context, private val controller: HeadphoneController,
    private val publisher: (suspend (Snapshot)->Unit)? = null) {
    private val gate = Mutex()
    private val publication = Mutex()
    private val prefs = context.getSharedPreferences("wear_bridge",Context.MODE_PRIVATE)
    private var revision = prefs.getLong("revision",0)
    @Volatile private var saved = prefs.getString("snapshot",null)?.let { runCatching { WearCodec.snapshot(it.encodeToByteArray()) }.getOrNull() } ?: Snapshot()
    @Synchronized fun capture(state: AppState): Snapshot {
        // A fresh phone installation must supersede a watch's previously saved revision.
        revision=maxOf(revision+1,System.currentTimeMillis())
        val fresh=state.watchSnapshot(revision,System.currentTimeMillis())
        saved=if (fresh.target == saved.target && !fresh.connected && fresh.noise == null)
            saved.copy(connected=false,pending=fresh.pending,error=fresh.error,accessError=fresh.accessError,revision=revision)
        else fresh
        prefs.edit().putLong("revision",revision).putString("snapshot",WearCodec.encode(saved).decodeToString()).commit()
        return saved
    }
    suspend fun publish(state: AppState) { publish(capture(state)) }
    private suspend fun publish(snapshot: Snapshot) = publication.withLock {
        val latest=if(saved.revision>snapshot.revision) saved else snapshot
        if(publisher!=null) publisher.invoke(latest)
        else Wearable.getDataClient(context).putDataItem(PutDataRequest.create(WearPaths.SNAPSHOT)
            .setData(WearCodec.encode(latest)).setUrgent()).await()
        Unit
    }
    suspend fun handle(c: Command): OperationResult {
        try { c.validate(System.currentTimeMillis()) } catch(e: Exception) {
            return OperationResult(id=c.id,outcome=Outcome.REJECTED,snapshot=saved,message=e.message)
        }
        if (!gate.tryLock()) return OperationResult(id=c.id,outcome=Outcome.BUSY,snapshot=saved,message="Another watch request is running")
        try {
            val key="request_"+c.id
            if (prefs.contains(key)) {
                val previous=prefs.getString(key,null)
                return if (previous == "started") OperationResult(id=c.id,outcome=Outcome.UNKNOWN,snapshot=saved,
                    message="Previous result is uncertain. Refresh; this request will not be replayed.")
                else WearCodec.result(previous!!.encodeToByteArray())
            }
            // Keep at least the command validity window; expired IDs are never accepted.
            val expiry=System.currentTimeMillis()-120_000
            prefs.all.filterKeys { it.startsWith("time_") }.filterValues { (it as? Long ?: Long.MAX_VALUE) < expiry }
                .keys.forEach { prefs.edit().remove(it).remove("request_"+it.removePrefix("time_")).commit() }
            check(prefs.edit().putString(key,"started").putLong("time_"+c.id,System.currentTimeMillis()).commit())
            val reply=controller.remote(c)
            val snapshot=capture(reply.state).copy(pending=null,error=reply.message)
            val result=OperationResult(id=c.id,outcome=reply.outcome,snapshot=snapshot,message=reply.message)
            check(prefs.edit().putString(key,WearCodec.encode(result).decodeToString()).commit())
            runCatching { publish(snapshot) }
            return result
        } finally { gate.unlock() }
    }
}
