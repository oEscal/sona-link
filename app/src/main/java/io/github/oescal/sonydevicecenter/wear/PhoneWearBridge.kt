package io.github.oescal.sonydevicecenter.wear

import android.content.Context
import android.annotation.SuppressLint
import com.google.android.gms.wearable.*
import io.github.oescal.sony.wear.*
import io.github.oescal.sony.protocol.ControlStage
import io.github.oescal.sony.protocol.ControlTiming
import io.github.oescal.sonydevicecenter.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.tasks.await

fun AppState.watchSnapshot(revision: Long): Snapshot {
    val h = headphone
    val batteryAt=if(h.battery!=null) h.batteryObservedAt.takeIf { it>0 } ?: h.observedAt else 0L
    val noiseAt=if(h.noise!=null) h.noiseObservedAt.takeIf { it>0 } ?: h.observedAt else 0L
    val listeningAt=if(h.listeningMode!=null) h.listeningObservedAt.takeIf { it>0 } ?: h.observedAt else 0L
    val hostsAt=if(h.hosts!=null) h.devicesObservedAt.takeIf { it>0 } ?: h.observedAt else 0L
    val oldest=listOf(batteryAt,noiseAt,listeningAt,hostsAt).filter { it>0 }.minOrNull() ?: 0L
    return Snapshot(target=selected?.let { Headphone(it.address,it.name) },
        battery=h.battery?.let { it.main ?: it.left ?: it.right },
        connected=connection == Connection.CONNECTED,
        noise=h.noise?.mode?.let { NoiseMode.valueOf(it.name) }, ambient=h.noise?.level,
        listening=h.listeningMode?.let { ListeningMode.valueOf(it.name) },
        room=h.room.takeIf { h.bgm!=null }?.let { Room.valueOf(it.name) }, modes=h.listeningModes.map { ListeningMode.valueOf(it.name) }.toSet(),
        hosts=h.hosts?.map { Host(it.address,it.name,it.connected,it.playback) },
        unavailable=h.unavailable.mapKeys { it.key.name }, pending=pending,error=error,
        accessError=access.takeIf { it!=Access.READY }?.explanation,
        revision=revision, observedAt=oldest,batteryObservedAt=batteryAt,noiseObservedAt=noiseAt,
        listeningObservedAt=listeningAt,hostsObservedAt=hostsAt,sessionId=sessionId)
}
// A temporary connection may only query a single feature. Keep the last reading
// for each other feature, including its original age, for the disconnected view.
private fun Snapshot.mergeReadings(previous: Snapshot, clearListening: Boolean): Snapshot {
    if (target == null || target != previous.target) return this
    // A missing effect makes the whole group unavailable. Preserve the last
    // complete saved mode and its age until both effects can be resolved.
    val updateListening = clearListening || listening != null
    val refreshed=buildSet {
        if (noise != null) add("NOISE")
        if (battery != null) add("BATTERY")
        if (hosts != null) add("DEVICES")
        if (updateListening) addAll(listOf("BGM","CINEMA"))
    }
    val merged=copy(
        battery=battery ?: previous.battery,
        batteryObservedAt=if (battery != null) batteryObservedAt else previous.batteryObservedAt,
        noise=noise ?: previous.noise,
        ambient=if (noise != null) ambient else previous.ambient,
        noiseObservedAt=if (noise != null) noiseObservedAt else previous.noiseObservedAt,
        listening=if (updateListening) listening else previous.listening,
        modes=if (updateListening) modes else previous.modes,
        room=if (updateListening) room else previous.room,
        listeningObservedAt=if (updateListening) listeningObservedAt else previous.listeningObservedAt,
        hosts=hosts ?: previous.hosts,
        hostsObservedAt=if (hosts != null) hostsObservedAt else previous.hostsObservedAt,
        unavailable=(previous.unavailable - refreshed) + unavailable
    )
    val oldest=listOf(merged.batteryObservedAt,merged.noiseObservedAt,merged.listeningObservedAt,
        merged.hostsObservedAt).filter { it>0 }.minOrNull() ?: 0L
    return merged.copy(observedAt=oldest)
}

/** Durable tombstones prevent process death or duplicate RPC delivery replaying a SET. */
// Synchronous IO-thread commits are required before issuing a mutation or returning its receipt.
@SuppressLint("ApplySharedPref", "UseKtx")
class PhoneWearBridge(private val context: Context, private val controller: HeadphoneController,
    private val publisher: (suspend (Snapshot)->Unit)? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val timing: ControlTiming = ControlTiming.None) {
    private val gate = Mutex()
    private val publications = Channel<Snapshot>(Channel.CONFLATED)
    private val prefs = context.getSharedPreferences("wear_bridge",Context.MODE_PRIVATE)
    private var revision = prefs.getLong("revision",0)
    @Volatile private var saved = prefs.getString("snapshot",null)?.let { runCatching { WearCodec.snapshot(it.encodeToByteArray()) }.getOrNull() } ?: Snapshot()
    private val retiredSessionIds = LinkedHashSet<String>()
    private var closedSessionId: String? = null
    private var readings = saved
    init {
        scope.launch {
            for (snapshot in publications) {
                try {
                    withTimeout(12_000) {
                        val latest = if (saved.revision > snapshot.revision) saved else snapshot
                        if(publisher!=null) publisher.invoke(latest)
                        else Wearable.getDataClient(context).putDataItem(PutDataRequest.create(WearPaths.SNAPSHOT)
                            .setData(WearCodec.encode(latest)).setUrgent()).await()
                    }
                } catch (_: Exception) { /* Snapshot dissemination is best effort; durable receipts remain available by RPC. */ }
            }
        }
    }
    private data class Capture(val snapshot: Snapshot, val changed: Boolean)
    private fun record(state: AppState, receipt: WatchReceipt? = null): Capture = synchronized(this) {
        // A fresh phone installation must supersede a watch's previously saved revision.
        val projected = state.watchSnapshot(saved.revision)
        // Keep the receipt on subsequent updates for this target. The publisher conflates
        // changes, including the close of a temporary Bluetooth connection.
        val fresh = projected.copy(receipt = receipt ?: saved.receipt?.takeIf { projected.target == saved.target })
        val oldSession=saved.sessionId
        if (fresh.sessionId != null && fresh.sessionId in retiredSessionIds) return@synchronized Capture(saved,false)
        if (oldSession != null && fresh.target != saved.target) retire(oldSession)
        if (oldSession != null && fresh.sessionId != null && fresh.sessionId != oldSession) retire(oldSession)
        // CONNECTING also projects to connected=false. Only a terminal disconnect
        // rules out later live events. The final RPC may still supply its readings.
        if (fresh.sessionId != null && fresh.sessionId == closedSessionId && state.connection != Connection.DISCONNECTED)
            return@synchronized Capture(saved,false)
        if (state.connection == Connection.DISCONNECTED) closedSessionId=fresh.sessionId
        readings=fresh.mergeReadings(readings, state.headphone.listeningFeatures?.isEmpty() == true)
        // A temporary connection may read just one group. Keep the others visible,
        // with their original age and disabled until their own GET succeeds.
        val candidate = if (!fresh.connected) readings else {
            val missing = buildSet {
                if (fresh.noise == null && readings.noise != null) add("NOISE")
                if (fresh.hosts == null && readings.hosts != null) add("DEVICES")
                if (fresh.battery == null && readings.battery != null) add("BATTERY")
                if (fresh.listening == null && readings.listening != null) addAll(listOf("BGM", "CINEMA"))
            }
            readings.copy(unavailable = missing.associateWith { "Saved reading" } + readings.unavailable)
        }
        if(candidate == saved) return@synchronized Capture(saved,false)
        revision=maxOf(revision+1,System.currentTimeMillis())
        saved=candidate.copy(revision=revision)
        prefs.edit().putLong("revision",revision).putString("snapshot",WearCodec.encode(saved).decodeToString()).apply()
        Capture(saved,true)
    }
    private fun retire(sessionId: String) {
        retiredSessionIds.remove(sessionId)
        retiredSessionIds.add(sessionId)
        while (retiredSessionIds.size > 64) retiredSessionIds.remove(retiredSessionIds.first())
    }
    fun capture(state: AppState): Snapshot = record(state).snapshot
    suspend fun publish(state: AppState) {
        val capture=record(state)
        if(capture.changed) publications.trySend(capture.snapshot)
    }
    suspend fun handle(c: Command): OperationResult {
        val started=System.nanoTime()
        return try { handleRequest(c) }
        finally { runCatching { timing.record(ControlStage.WATCH_RPC,(System.nanoTime()-started).coerceAtLeast(0)) } }
    }
    private suspend fun handleRequest(c: Command): OperationResult {
        try { c.validate(System.currentTimeMillis()) } catch(e: Exception) {
            return OperationResult(id=c.id,outcome=Outcome.REJECTED,snapshot=saved,message=e.message)
        }
        // Widget visibility is read-only. Do not spend mutation receipts or block a tap.
        if (c.action == Action.REFRESH && c.refreshScope == RefreshScope.MODES) {
            val reply = controller.remote(c)
            if (reply.outcome == Outcome.BUSY) return OperationResult(id=c.id,outcome=Outcome.BUSY,snapshot=saved)
            val capture = record(reply.state)
            if (capture.changed) publications.trySend(capture.snapshot)
            return OperationResult(id=c.id,outcome=reply.outcome,snapshot=capture.snapshot)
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
            // Keep every unexpired tombstone. Prune in one commit before enforcing the cap.
            val expiry=System.currentTimeMillis()-120_000
            val all=prefs.all
            val expired=all.filterKeys { it.startsWith("time_") }.filterValues { (it as? Long ?: Long.MAX_VALUE) < expiry }
            val editor=prefs.edit()
            expired.keys.forEach { timeKey -> editor.remove(timeKey).remove("request_"+timeKey.removePrefix("time_")) }
            val receiptCount=all.keys.count { it.startsWith("request_") }-expired.size
            if(receiptCount>=MAX_RECEIPTS) {
                if(expired.isNotEmpty()) check(editor.commit())
                return OperationResult(id=c.id,outcome=Outcome.BUSY,snapshot=saved,message="Watch request history is full. Try again later.")
            }
            check(editor.putString(key,"started").putLong("time_"+c.id,System.currentTimeMillis()).commit())
            val reply=controller.remote(c)
            val captured=record(reply.state.copy(pending=null,error=reply.message),
                WatchReceipt(c.id, reply.outcome, reply.message))
            val snapshot=captured.snapshot
            val result=OperationResult(id=c.id,outcome=reply.outcome,snapshot=snapshot,message=reply.message)
            check(prefs.edit().putString(key,WearCodec.encode(result).decodeToString()).commit())
            if(captured.changed) publications.trySend(snapshot)
            return result
        } finally { gate.unlock() }
    }
    fun busyResult(command: Command) = OperationResult(id=command.id,outcome=Outcome.BUSY,snapshot=saved,
        message="Another watch request is running. Try again shortly.")
    companion object { private const val MAX_RECEIPTS=512 }
}
