package io.github.oescal.sonydevicecenter.wear

import android.app.Application
import android.content.Context
import android.annotation.SuppressLint
import com.google.android.gms.wearable.*
import io.github.oescal.sony.wear.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.tasks.await
import java.util.UUID

data class WatchState(val snapshot: Snapshot=Snapshot(), val reachable: Boolean=false,
    val busy: Boolean=false, val message: String?=null) {
    val canChange get() = reachable && !busy && snapshot.pending == null && snapshot.target != null && snapshot.accessError==null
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
    private val _state=MutableStateFlow(WatchState(snapshot=loadSnapshot()))
    val state=_state.asStateFlow()
    fun requestFailed(message:String) { _state.update { it.copy(busy=false,message=message) } }
    private val gate=kotlinx.coroutines.sync.Mutex()
    private fun loadSnapshot()=prefs.getString("snapshot",null)?.let { runCatching { WearCodec.snapshot(it.encodeToByteArray()) }.getOrNull() } ?: Snapshot()
    fun accept(snapshot: Snapshot) {
        synchronized(this) {
            val current=state.value.snapshot
            if (snapshot.revision < current.revision) return
            prefs.edit().putString("snapshot",WearCodec.encode(snapshot).decodeToString()).commit()
            _state.update { it.copy(snapshot=snapshot) }
        }
        scope.launch { updateWidgets(context) }
    }
    private suspend fun phone(): String? = link.reachable()
    fun reachabilityChanged(reachable:Boolean) {
        val was=state.value.reachable
        _state.update { it.copy(reachable=reachable) }
        scope.launch {
            updateWidgets(context)
            if(reachable && !was) request(command(Action.REFRESH))
        }
    }
    fun start() {
        Wearable.getCapabilityClient(context).addListener(CapabilityClient.OnCapabilityChangedListener {
            reachabilityChanged(it.nodes.isNotEmpty())
        },WearPaths.PHONE)
        Wearable.getDataClient(context).addListener(DataClient.OnDataChangedListener { events ->
            events.forEach { event -> if (event.type == DataEvent.TYPE_CHANGED && event.dataItem.uri.path == WearPaths.SNAPSHOT)
                event.dataItem.data?.let { runCatching { accept(WearCodec.snapshot(it)) } }
            }
        })
        scope.launch {
            runCatching { Wearable.getDataClient(context).dataItems.await().use { items ->
                items.forEach { if (it.uri.path == WearPaths.SNAPSHOT) it.data?.let { b -> accept(WearCodec.snapshot(b)) } }
            } }
            runCatching { reachabilityChanged(phone()!=null) }
        }
    }
    fun command(action: Action, noise: NoiseMode?=null, level: Int?=null, listening: ListeningMode?=null,
        room: Room?=null, host: String?=null, connected: Boolean?=null,
        displayedNoise: NoiseMode?=null, displayedListening: ListeningMode?=null) =
        Command(id=UUID.randomUUID().toString(),target=state.value.snapshot.target?.address,createdAt=System.currentTimeMillis(),
            action=action,noise=noise,level=level,listening=listening,room=room,host=host,connected=connected,
            displayedNoise=displayedNoise,displayedListening=displayedListening)
    suspend fun request(command: Command) {
        if (!gate.tryLock()) return
        _state.update { it.copy(busy=true,message=null) }
        updateWidgets(context)
        try {
            withTimeout(52_000) {
                val node=phone() ?: error("Pixel unreachable. Saved values are shown; changes are disabled.")
                _state.update { it.copy(reachable=true) }
                command.validate(System.currentTimeMillis())
                val result=link.request(node,command)
                check(result.id == command.id) { "Unexpected response. Refresh before trying again." }
                accept(result.snapshot)
                _state.update { it.copy(message=result.message ?: if(result.outcome==Outcome.CONFIRMED) "Confirmed" else result.outcome.name.lowercase()) }
            }
        } catch(e: Exception) {
            if(e is CancellationException && e !is TimeoutCancellationException) throw e
            val reachable=runCatching { withTimeout(1000) { phone()!=null } }.getOrDefault(false)
            _state.update { it.copy(reachable=reachable,message=if(e is TimeoutCancellationException)
                "No confirmation. Refresh before trying again." else e.message) }
        } finally {
            _state.update { it.copy(busy=false) }
            gate.unlock()
            updateWidgets(context)
        }
    }
}
