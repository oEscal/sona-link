package io.github.oescal.sonydevicecenter.data

import io.github.oescal.sony.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class PairedHeadphone(val address: String, val name: String, val services: Set<String> = emptySet())
enum class Access(val explanation: String) {
    READY(""), PERMISSION("Allow Nearby devices to connect to your headphones."),
    BLUETOOTH_OFF("Turn on Bluetooth to connect."), UNSUPPORTED("Bluetooth is unavailable on this device.")
}
interface DeviceAccess {
    fun access(): Access
    suspend fun paired(): List<PairedHeadphone>
    suspend fun open(device: PairedHeadphone): Pair<Profile, ByteTransport>
}
data class SavedSettings(val selected: PairedHeadphone? = null, val ambient: Int = 10,
                         val noise: String? = null, val listening: String? = null)
interface SettingsStore {
    suspend fun load(): SavedSettings
    suspend fun select(device: PairedHeadphone)
    suspend fun saveState(device: PairedHeadphone, state: HeadphoneState)
}
enum class Connection { DISCONNECTED, CONNECTING, CONNECTED }
data class AppState(
    val access: Access = Access.PERMISSION, val selected: PairedHeadphone? = null,
    val devices: List<PairedHeadphone> = emptyList(), val connection: Connection = Connection.DISCONNECTED,
    val headphone: HeadphoneState = HeadphoneState(), val pending: String? = null,
    val error: String? = null, val savedNoise: String? = null, val savedListening: String? = null
)

/** Platform-independent owner of the single session, shared by activities and all tiles. */
class HeadphoneController(private val devices: DeviceAccess, private val store: SettingsStore,
                          private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(AppState())
    val state = _state.asStateFlow()
    private val operations = Mutex()
    private val loading = Mutex()
    private var loaded = false
    private var saved = SavedSettings()
    private var protocol: SonyProtocol? = null
    private var observer: Job? = null
    private var failureObserver: Job? = null
    @Volatile private var visible = false
    val busy get() = operations.isLocked

    suspend fun load() = loading.withLock {
        if (!loaded) {
            saved = store.load()
            _state.update { it.copy(selected = saved.selected, savedNoise = saved.noise, savedListening = saved.listening) }
            loaded = true
        }
        _state.update { it.copy(access = devices.access()) }
    }
    suspend fun onVisible() {
        visible = true
        load()
        updateDevices()
        if (state.value.access == Access.READY && state.value.selected != null && protocol == null) connect()
    }
    fun onHidden() {
        visible = false
        if (operations.tryLock()) try { closeSession() } finally { operations.unlock() }
    }
    suspend fun updateDevices() {
        val access = devices.access()
        _state.update { it.copy(access = access) }
        if (access != Access.READY) {
            closeSession()
            _state.update { it.copy(devices = emptyList()) }
            return
        }
        try {
            val paired = devices.paired()
            _state.update { it.copy(devices = paired) }
        }
        catch (e: Exception) {
            if (e is CancellationException) throw e
            _state.update { it.copy(error = e.message ?: "Unable to read paired devices", access = devices.access()) }
        }
    }
    suspend fun connect(device: PairedHeadphone? = null): Boolean = perform("Connecting") {
        if (device != null) {
            closeSession()
            store.select(device)
            saved = store.load()
            _state.update { it.copy(selected = device, savedNoise = saved.noise, savedListening = saved.listening) }
        }
        ensureConnected()
    }
    suspend fun disconnect(): Boolean = perform("Disconnecting") { closeSession() }
    suspend fun refresh(): Boolean = perform("Refreshing") {
        ensureConnected()
        protocol!!.refresh()
    }
    fun clearError() { _state.update { it.copy(error = null) } }

    private suspend fun ensureConnected() {
        val access = devices.access()
        _state.update { it.copy(access = access) }
        check(access == Access.READY) { access.explanation }
        if (protocol != null && state.value.connection == Connection.CONNECTED) return
        val selected = state.value.selected ?: error("Select your paired headphones in the app first.")
        saved = store.load()
        _state.update { it.copy(connection = Connection.CONNECTING, headphone = HeadphoneState()) }
        var session: SonySession? = null
        try {
            val current = devices.paired().firstOrNull { it.address == selected.address }
                ?: error("These headphones are no longer paired. Open Android Bluetooth settings.")
            val (profile, transport) = withTimeout(12_000) { devices.open(current) }
            session = SonySession(transport, scope)
            val connected = SonyProtocol(session, profile, saved.ambient)
            protocol = connected
            observer = scope.launch {
                connected.state.collect { snapshot ->
                    if (protocol === connected) {
                        _state.update { current -> current.copy(
                            headphone = snapshot,
                            savedNoise = snapshot.noise?.takeIf { Feature.NOISE !in snapshot.unavailable }?.mode?.label ?: current.savedNoise,
                            savedListening = snapshot.listeningMode?.takeIf { snapshot.listeningAvailable }?.label ?: current.savedListening
                        ) }
                        // External changes (for example the physical NC button) are
                        // also confirmed values and should survive closing the app.
                        try { store.saveState(selected, snapshot) }
                        catch (error: Exception) { if (error is CancellationException) throw error }
                    }
                }
            }
            connected.initialize()
            _state.update { it.copy(connection = Connection.CONNECTED, headphone = connected.state.value) }
            failureObserver = scope.launch {
                session.failure.filterNotNull().first()
                if (protocol === connected) {
                    _state.update { it.copy(error = "Control connection lost. Tap Connect to try again.") }
                    closeSession()
                }
            }
        } catch (e: Throwable) {
            session?.close()
            closeSession()
            throw e
        }
    }

    private fun closeSession() {
        val current = protocol
        protocol = null
        observer?.cancel(); observer = null
        failureObserver?.cancel(); failureObserver = null
        current?.session?.close()
        _state.update { it.copy(connection = Connection.DISCONNECTED, headphone = HeadphoneState()) }
    }
    private suspend fun perform(label: String, onBusy: () -> Unit = {}, action: suspend () -> Unit): Boolean {
        if (!operations.tryLock()) { onBusy(); return false }
        _state.update { it.copy(pending = label, error = null) }
        return try {
            load()
            withTimeout(40_000) { action() }
            val current = protocol
            val selected = state.value.selected
            if (current != null && selected != null) {
                store.saveState(selected, current.state.value)
                saved = store.load()
                _state.update { it.copy(headphone = current.state.value, savedNoise = saved.noise, savedListening = saved.listening) }
            }
            true
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            val access = devices.access()
            if (access != Access.READY) closeSession()
            _state.update { it.copy(error = if (e is TimeoutCancellationException) "Headphones did not respond. Try connecting again." else e.message ?: "Unable to update headphones", access = access) }
            false
        } finally {
            _state.update { it.copy(pending = null) }
            if (!visible) closeSession()
            operations.unlock()
        }
    }
    private suspend fun change(label: String, action: suspend SonyProtocol.() -> Unit) = perform(label) {
        check(devices.access() == Access.READY) { devices.access().explanation }
        val current = protocol ?: error("Connect to your headphones first.")
        current.action()
    }
    suspend fun noise(mode: NoiseMode, level: Int? = null) = change("Updating noise control") {
        if (level == null) setNoise(mode) else setNoise(mode, level)
    }
    suspend fun listening(mode: ListeningMode, room: Room? = null) = change("Updating listening mode") {
        if (room == null) setListening(mode) else setListening(mode, room)
    }
    suspend fun equalizer(eq: Equalizer) = change("Updating equalizer") { setEqualizer(eq) }
    suspend fun preset(id: Int) = change("Updating preset") { setPreset(id) }
    suspend fun dsee(value: Boolean) = change("Updating DSEE Extreme") { setDsee(value) }
    suspend fun speak(value: Boolean) = change("Updating Speak-to-Chat") { setSpeak(value) }
    suspend fun adaptive(value: Boolean) = change("Updating Adaptive Volume") { setAdaptive(value) }
    suspend fun autoOff(value: AutoPowerOff) = change("Updating auto power off") { setAutoOff(value) }
    suspend fun hostConnection(address: String, connected: Boolean) = change("Updating connected devices") { setHostConnected(address, connected) }
    suspend fun playbackHost(address: String) = change("Switching playback device") { setPlaybackHost(address) }
    /** Captures confirmed values while the temporary RFCOMM session is still alive. */
    suspend fun remote(command: io.github.oescal.sony.wear.Command): RemoteReply {
        var captured: AppState? = null
        var conflict = false
        var busy = false
        val success = perform("Watch: ${command.action.name.lowercase()}", onBusy = { busy = true }) {
            command.validate(System.currentTimeMillis())
            check(command.target == state.value.selected?.address ||
                (command.action == io.github.oescal.sony.wear.Action.REFRESH && command.target == null)) {
                "Selected headphones changed. Refresh on the watch."
            }
            try {
                ensureConnected()
                val current = protocol!!
                current.refresh()
                val actual = current.state.value
                conflict = (command.displayedNoise != null && command.displayedNoise?.name != actual.noise?.mode?.name) ||
                    (command.displayedListening != null && command.displayedListening?.name != actual.listeningMode?.name)
                if (!conflict) when (command.action) {
                    io.github.oescal.sony.wear.Action.REFRESH -> Unit
                    io.github.oescal.sony.wear.Action.NOISE -> current.setNoise(NoiseMode.valueOf(command.noise!!.name))
                    io.github.oescal.sony.wear.Action.AMBIENT_LEVEL -> {
                        check(actual.noise?.mode == NoiseMode.AMBIENT) { "Ambient mode changed. Refresh and try again." }
                        current.setNoise(NoiseMode.AMBIENT, command.level!!)
                    }
                    io.github.oescal.sony.wear.Action.LISTENING -> current.setListening(ListeningMode.valueOf(command.listening!!.name))
                    io.github.oescal.sony.wear.Action.ROOM -> {
                        check(actual.listeningMode == ListeningMode.BACKGROUND) { "Select Background music first." }
                        current.setListening(ListeningMode.BACKGROUND, Room.valueOf(command.room!!.name))
                    }
                    io.github.oescal.sony.wear.Action.HOST -> current.setHostConnected(command.host!!, command.connected!!)
                    io.github.oescal.sony.wear.Action.PLAYBACK -> current.setPlaybackHost(command.host!!)
                }
            } finally {
                captured = state.value.copy(headphone = protocol?.state?.value ?: state.value.headphone, pending = null)
            }
        }
        return RemoteReply(captured ?: state.value, when {
            conflict -> io.github.oescal.sony.wear.Outcome.CONFLICT
            success -> io.github.oescal.sony.wear.Outcome.CONFIRMED
            busy -> io.github.oescal.sony.wear.Outcome.BUSY
            else -> io.github.oescal.sony.wear.Outcome.REJECTED
        }, if (conflict) "Changed on another device. Check the updated state and tap again." else state.value.error)
    }
    suspend fun toggle(toggle: HeadphoneToggle): Boolean = perform("Updating ${toggle.label.lowercase()}") {
        ensureConnected()
        val current = protocol!!
        current.refreshModes()
        val snapshot = current.state.value
        if (toggle.listening != null) {
            require(snapshot.listeningAvailable) { "Listening mode could not be refreshed. Open the app to retry." }
            check(toggle.listening in snapshot.listeningModes) { "${toggle.label} is not supported by these headphones." }
            current.setListening(if (toggle.active(snapshot)) ListeningMode.STANDARD else toggle.listening)
        } else {
            require(Feature.NOISE !in snapshot.unavailable) { "Noise control could not be refreshed. Open the app to retry." }
            check(snapshot.noise != null) { "Noise control is not supported by these headphones." }
            current.setNoise(if (toggle.active(snapshot)) NoiseMode.OFF else requireNotNull(toggle.noise))
        }
    }
}
data class RemoteReply(val state: AppState, val outcome: io.github.oescal.sony.wear.Outcome, val message: String?)
