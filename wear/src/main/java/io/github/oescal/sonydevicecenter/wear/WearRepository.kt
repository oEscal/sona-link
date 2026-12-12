package io.github.oescal.sonydevicecenter.wear

import android.app.Application
import android.content.Context
import android.annotation.SuppressLint
import com.google.android.gms.wearable.*
import io.github.oescal.sony.wear.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.selects.select
import java.util.UUID

data class WatchState(val snapshot: Snapshot=Snapshot(), val reachable: Boolean=false,
    val busy: Boolean=false, val message: String?=null, val busyArea: WidgetArea? = null) {
    fun updating(area: WidgetArea) = busy && (busyArea == null || busyArea == area)
    val canChange get() = reachable && !busy && snapshot.pending == null && snapshot.target != null && snapshot.accessError==null
}
private fun Command.widgetArea(): WidgetArea? = when (action) {
    Action.NOISE, Action.AMBIENT_LEVEL -> WidgetArea.NOISE
    Action.LISTENING, Action.ROOM -> WidgetArea.LISTENING
    Action.HOST, Action.PLAYBACK -> WidgetArea.DEVICES
    Action.REFRESH -> when (refreshScope) {
        RefreshScope.NOISE -> WidgetArea.NOISE
        RefreshScope.LISTENING -> WidgetArea.LISTENING
        RefreshScope.DEVICES -> WidgetArea.DEVICES
        else -> null
    }
}

class WearApplication : Application() {
    val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val repository by lazy { WearRepository(this,scope) }
    override fun onCreate() { super.onCreate(); repository.start() }
}
interface PhoneLink {
    suspend fun reachable(): String?
    suspend fun request(node:String,command:Command):OperationResult
}
class DataLayerPhoneLink(private val context:Context):PhoneLink {
    override suspend fun reachable():String?=Wearable.getCapabilityClient(context)
        .getCapability(WearPaths.PHONE,CapabilityClient.FILTER_REACHABLE).await().nodes.sortedByDescending { it.isNearby }.firstOrNull()?.id
    override suspend fun request(node:String,command:Command)=WearCodec.result(Wearable.getMessageClient(context)
        .sendRequest(node,WearPaths.REQUEST,WearCodec.encode(command)).await())
}
@SuppressLint("ApplySharedPref", "UseKtx") // State is saved on the delivery/IO thread before widget invalidation.
class WearRepository(private val context: Context, private val scope: CoroutineScope,
    private val link:PhoneLink=DataLayerPhoneLink(context)) {
    private val prefs=context.getSharedPreferences("watch_state",Context.MODE_PRIVATE)
    private val _state=MutableStateFlow(WatchState(snapshot=loadSnapshot().copy(connected=false,pending=null)))
    val state=_state.asStateFlow()
    fun requestFailed(message:String) { _state.update { it.copy(busy=false,busyArea=null,message=message) }; widgets.trySend(Unit) }
    fun requestBusy(message:String) { _state.update { it.copy(message=message) }; widgets.trySend(Unit) }
    private val gate=kotlinx.coroutines.sync.Mutex()
    private var lastAutomaticRead: Pair<String?, RefreshScope>? = null
    private var lastRefreshNanos=0L
    private val incoming=Channel<Unit>(Channel.CONFLATED)
    private var newest: Snapshot? = null
    private var pendingExpiry: Job? = null
    private val widgets=Channel<Unit>(Channel.CONFLATED)
    @Volatile private var lastWidgetPush: Long? = null
    init {
        scope.launch {
            for (signal in incoming) {
                val snapshot=synchronized(this@WearRepository) {
                    newest.also { newest=null }
                } ?: continue
                acceptOnIo(snapshot)
            }
        }
        scope.launch {
            for (ignored in widgets) {
                lastWidgetPush = System.nanoTime()
                runCatching { updateWidgets(context) }
            }
        }
    }
    private fun loadSnapshot()=prefs.getString("snapshot",null)?.let { runCatching { WearCodec.snapshot(it.encodeToByteArray()) }.getOrNull() } ?: Snapshot()
    // Compare revisions before conflating delivery. An older callback can arrive last.
    fun accept(snapshot: Snapshot) {
        synchronized(this) {
            if (snapshot.revision <= state.value.snapshot.revision ||
                snapshot.revision <= (newest?.revision ?: 0L)) return
            newest=snapshot
        }
        incoming.trySend(Unit)
    }
    fun acceptBytes(bytes: ByteArray) {
        val snapshot=runCatching { WearCodec.snapshot(bytes) }.getOrNull() ?: return
        accept(snapshot)
    }
    private fun acceptOnIo(snapshot: Snapshot) {
        var update=false
        synchronized(this) {
            val current=state.value.snapshot
            if (snapshot.revision <= current.revision) return
            update=widgetProjection(snapshot)!=widgetProjection(current)
            prefs.edit().putString("snapshot",WearCodec.encode(snapshot).decodeToString()).apply()
            _state.update { it.copy(snapshot=snapshot) }
            // Remote progress is advisory. Revisions during the same operation must
            // not restart the timer. The phone still serializes all actual requests.
            if (snapshot.pending == null || snapshot.target != current.target) {
                pendingExpiry?.cancel()
                pendingExpiry = null
            }
            if (snapshot.pending != null && pendingExpiry == null) pendingExpiry = scope.launch {
                delay(6_000)
                synchronized(this@WearRepository) {
                    if (pendingExpiry !== coroutineContext[Job]) return@launch
                    pendingExpiry = null
                    clearRemoteProgress()
                }
            }
        }
        // The request owner pushes the final state. Do not let intermediate
        // connection snapshots flood the renderer or bury that final update.
        if (update && !state.value.busy) widgets.trySend(Unit)
    }
    @Synchronized private fun clearRemoteProgress() {
        pendingExpiry?.cancel()
        pendingExpiry = null
        _state.update {
            if (it.snapshot.pending == null) it else
                it.copy(snapshot = it.snapshot.copy(pending = null, connected = false))
        }
        widgets.trySend(Unit)
    }

    private suspend fun phone(): String? = link.reachable()
    private var lastProbe: Long? = null
    private var widgetRead: Job? = null

    /** Glance also renders in response to our own push. Do not start a refresh loop. */
    @Synchronized fun widgetVisible(area: WidgetArea, fromEvent: Boolean = false) {
        if (area == WidgetArea.DEVICES) return
        val now = System.nanoTime()
        if (!fromEvent && lastWidgetPush?.let { now - it < 5_000_000_000L } == true) return
        if (widgetRead?.isActive == true || lastProbe?.let { now - it < 3_000_000_000L } == true) return
        lastProbe = now
        // Both widget sizes and both modes share one read. Keep tap admission free.
        widgetRead = scope.launch {
            delay(200)
            if (state.value.busy || state.value.snapshot.pending != null) return@launch
            try {
                withTimeoutOrNull(12_000) {
                    val node = findPhone()
                    reachabilityChanged(node != null)
                    if (node == null || state.value.busy) return@withTimeoutOrNull
                    val read = command(Action.REFRESH).copy(refreshScope = RefreshScope.MODES)
                    val result = link.request(node, read)
                    if (result.id == read.id) acceptOnIo(result.snapshot)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the last reading and its age when a passive read fails.
            }
        }
    }

    // Only discovery is retried. Once handed to MessageClient a request is never replayed.
    private suspend fun findPhone(): String? {
        for (wait in listOf(0L, 300L, 900L)) {
            delay(wait)
            try { withTimeoutOrNull(2_000) { phone() }?.let { return it } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Play services may still be starting. */ }
        }
        return null
    }
    private val discovery = kotlinx.coroutines.sync.Mutex()
    @Volatile private var capabilityGeneration = 0L
    suspend fun refreshReachability() {
        if (!discovery.tryLock()) return
        try {
            val generation = capabilityGeneration
            val online = withTimeoutOrNull(5_000) { phone() != null } ?: return
            if (generation == capabilityGeneration) reachabilityChanged(online)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A transient Play services failure does not invalidate a known route.
        } finally { discovery.unlock() }
    }
    fun reachabilityChanged(reachable:Boolean) {
        val was=state.value.reachable
        _state.update { it.copy(reachable=reachable) }
        // The visible screen owns scoped reads on reconnect. A background
        // capability change must not open a headset connection on its own.
        if(was!=reachable) widgets.trySend(Unit)
    }
    fun start() {
        Wearable.getCapabilityClient(context).addListener(CapabilityClient.OnCapabilityChangedListener {
            capabilityGeneration++
            reachabilityChanged(it.nodes.isNotEmpty())
        },WearPaths.PHONE)
        // Decode on a single background callback thread, just like service delivery.
        // Only one validated snapshot needs to wait for the storage worker.
        val callbacks=android.os.HandlerThread("sony-watch-snapshots").apply { start() }
        val options=Wearable.WearableOptions.Builder().setLooper(callbacks.looper).build()
        val client=Wearable.getDataClient(context,options)
        val listener=DataClient.OnDataChangedListener { events ->
            events.forEach { event -> if (event.type == DataEvent.TYPE_CHANGED && event.dataItem.uri.path == WearPaths.SNAPSHOT)
                event.dataItem.data?.let(::acceptBytes)
            }
        }
        client.addListener(listener)
        scope.coroutineContext[Job]?.invokeOnCompletion {
            client.removeListener(listener)
            callbacks.quitSafely()
        }
        scope.launch {
            runCatching { Wearable.getDataClient(context).dataItems.await().use { items ->
                items.forEach { if (it.uri.path == WearPaths.SNAPSHOT) it.data?.let(::acceptBytes) }
            } }
        }
        scope.launch { refreshReachability() }
    }
    fun command(action: Action, noise: NoiseMode?=null, level: Int?=null, listening: ListeningMode?=null,
        room: Room?=null, host: String?=null, connected: Boolean?=null,
        displayedNoise: NoiseMode?=null, displayedListening: ListeningMode?=null) =
        Command(id=UUID.randomUUID().toString(),target=state.value.snapshot.target?.address,createdAt=System.currentTimeMillis(),
            action=action,noise=noise,level=level,listening=listening,room=room,host=host,connected=connected,
            displayedNoise=displayedNoise,displayedListening=displayedListening)
    // Race the RPC against the phone's terminal receipt for this exact request.
    // A changed mode, a cleared pending flag or a different receipt proves nothing.
    private suspend fun awaitResult(node: String, command: Command): OperationResult = coroutineScope {
        val pushed = async(start = CoroutineStart.UNDISPATCHED) {
            val snapshot = state.map { it.snapshot }.first {
                it.receipt?.id == command.id && (command.target == null || it.target?.address == command.target)
            }
            val receipt = checkNotNull(snapshot.receipt)
            OperationResult(id = receipt.id, outcome = receipt.outcome, snapshot = snapshot, message = receipt.message)
        }
        val rpc = async { link.request(node, command) }
        try {
            select {
                rpc.onAwait { it }
                pushed.onAwait { it }
            }
        } finally {
            // Cancellation only stops awaiting a result. Never submit the command again.
            rpc.cancel()
            pushed.cancel()
        }
    }

    suspend fun request(command: Command) {
        val automatic = command.refreshScope?.takeIf { command.action == Action.REFRESH }
        if (!gate.tryLock()) {
            if (automatic == null) requestBusy("Another request is finishing. Try again shortly.")
            return
        }
        var progress: Job? = null
        try {
            if (automatic != null) {
                val key = command.target to automatic
                val now = System.nanoTime()
                if (lastAutomaticRead == key && now-lastRefreshNanos < 1_500_000_000L) return
                lastAutomaticRead = key
                lastRefreshNanos = now
            }
            _state.update { it.copy(busy=true,busyArea=command.widgetArea(),message=null) }
            progress = scope.launch {
                delay(350)
                widgets.trySend(Unit)
            }
            val budget = if (command.action == Action.REFRESH && automatic == null) 30_000L else 18_000L
            withTimeout(budget) {
                val node=findPhone() ?: error("Phone offline. Pull down to retry.")
                _state.update { it.copy(reachable=true) }
                command.validate(System.currentTimeMillis())
                val result=awaitResult(node,command)
                check(result.id == command.id) { "Unexpected response. Refresh before trying again." }
                acceptOnIo(result.snapshot)
                val message = result.message ?: when {
                    result.outcome != Outcome.CONFIRMED -> result.outcome.name.lowercase()
                    automatic != null -> null
                    command.action == Action.REFRESH -> "Refreshed"
                    else -> "Confirmed"
                }
                _state.update { it.copy(message=message) }
            }
        } catch(e: Exception) {
            if(e is CancellationException && e !is TimeoutCancellationException) throw e
            clearRemoteProgress()
            val reachable=runCatching { withTimeout(1000) { phone()!=null } }.getOrDefault(false)
            _state.update { it.copy(reachable=reachable,message=if(e is TimeoutCancellationException)
                "No confirmation. Refresh before trying again." else e.message) }
        } finally {
            progress?.cancel()
            _state.update { it.copy(busy=false,busyArea=null) }
            widgets.trySend(Unit)
            gate.unlock()
        }
    }
    private fun widgetProjection(snapshot:Snapshot)=snapshot.copy(revision=0,receipt=null)
}
