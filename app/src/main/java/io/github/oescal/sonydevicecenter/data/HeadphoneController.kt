package io.github.oescal.sonydevicecenter.data

import io.github.oescal.sony.protocol.*
import io.github.oescal.sony.wear.Outcome
import io.github.oescal.sony.wear.RefreshScope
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
    suspend fun linked(device: PairedHeadphone): Boolean = false
    suspend fun open(device: PairedHeadphone): Pair<Profile, ByteTransport>
}
data class SavedSettings(val selected: PairedHeadphone? = null, val ambient: Int = 10,
                         val noise: String? = null, val listening: String? = null, val paused: Boolean = false)
interface SettingsStore {
    suspend fun load(): SavedSettings
    suspend fun pauseReconnect(device: PairedHeadphone, paused: Boolean) {}
    suspend fun select(device: PairedHeadphone)
    suspend fun saveState(device: PairedHeadphone, state: HeadphoneState)
}
enum class ModeUpdate { NOISE, LISTENING, NONE, BOTH }
enum class Connection { DISCONNECTED, CONNECTING, CONNECTED }
sealed interface SliderRequest {
    data class Ambient(val level: Int) : SliderRequest
    /** A null index denotes Clear Bass. */
    data class Band(val index: Int?, val value: Int) : SliderRequest
}
data class AppState(
    val access: Access = Access.PERMISSION, val selected: PairedHeadphone? = null,
    val devices: List<PairedHeadphone> = emptyList(), val connection: Connection = Connection.DISCONNECTED,
    val headphone: HeadphoneState = HeadphoneState(), val pending: String? = null,
    val error: String? = null, val savedNoise: String? = null, val savedListening: String? = null,
    val enriching: Boolean = false, val sessionId: String? = null,
    // Never use retained values for commands, live snapshots or confirmation.
    val retained: HeadphoneState = HeadphoneState(), val tileConfirmed: Boolean = false,
    val modeUpdate: ModeUpdate = ModeUpdate.BOTH,
    val sliderRequest: SliderRequest? = null
)

/** Platform-independent owner of the single session, shared by activities and all tiles. */
class HeadphoneController(private val devices: DeviceAccess, private val store: SettingsStore,
                          private val scope: CoroutineScope,
                          private val timing: ControlTiming = ControlTiming.None) {
    private val _state = MutableStateFlow(AppState())
    val state = _state.asStateFlow()
    private val modeFeatures = setOf(Feature.NOISE, Feature.BGM, Feature.CINEMA)
    private val operations = Mutex()
    private val requests = Mutex()
    private val tileListeners = java.util.concurrent.atomic.AtomicInteger()
    private val keepOpen get() = visible || tileListeners.get() > 0
    private val loading = Mutex()
    private val persistence = Mutex()
    @Volatile private var paused = false
    private var loaded = false
    private var saved = SavedSettings()
    @Volatile private var protocol: SonyProtocol? = null
    private var observer: Job? = null
    private var failureObserver: Job? = null
    private var enrichmentJob: Job? = null
    private var recoveryJob: Job? = null
    @Volatile private var activeOperation: Job? = null
    private var persistedAddress: String? = null
    private var persistedNoise: Noise? = null
    private var persistedListening: ListeningMode? = null
    @Volatile private var visible = false
    val busy get() = requests.isLocked

    /** All four visible Quick Settings tiles share one read and notification stream. */
    fun tileShown() {
        if (tileListeners.incrementAndGet() != 1) return
        scope.launch {
            delay(200) // Coalesce shade changes and give an immediate tap priority.
            repeat(3) {
                if (tileListeners.get() == 0 || readModes().outcome != Outcome.BUSY) return@launch
                delay(500)
            }
        }
    }

    fun tileHidden() {
        if (tileListeners.decrementAndGet() == 0) releaseIfHidden()
    }

    private fun releaseIfHidden() {
        if (keepOpen) return
        if (operations.tryLock()) try {
            if (!keepOpen) closeSession()
        } finally { operations.unlock() }
        else scope.launch {
            // The final listener may leave between the owner's last check and unlock.
            operations.withLock { if (!keepOpen && protocol != null) closeSession() }
        }
    }

    /** Visibility reads have no SET path. They never clear the intentional disconnect guard. */
    private suspend fun readModes(target: String? = null): RemoteReply {
        if (busy || !operations.tryLock()) return RemoteReply(state.value, Outcome.BUSY, null)
        try {
            load()
            val device = state.value.selected
            if (device == null || state.value.access != Access.READY || (target != null && target != device.address))
                return RemoteReply(state.value, Outcome.REJECTED, null)
            if (protocol == null && (paused || !devices.linked(device)))
                return RemoteReply(state.value, Outcome.REJECTED, null)
            val report = withTimeout(8_000) {
                val current = protocol
                if (current == null) ensureConnected(modeFeatures)!!
                else if (enrichmentJob?.isActive == true) return@withTimeout null
                else current.refresh(modeFeatures)
            } ?: return RemoteReply(state.value, Outcome.BUSY, null)
            val current = protocol ?: return RemoteReply(state.value, Outcome.UNKNOWN, null)
            val reading = current.state.value
            _state.update { state ->
                if (current !== protocol) state else state.copy(headphone = reading,
                    savedNoise = reading.noise?.takeIf { Feature.NOISE in report.received }?.mode?.label ?: state.savedNoise,
                    savedListening = reading.listeningMode?.label ?: state.savedListening)
            }
            persistConfirmed(device, reading)
            if (!keepOpen) closeSession()
            return RemoteReply(state.value.copy(headphone = reading),
                if (report.failed.isEmpty() && report.received.isNotEmpty()) Outcome.CONFIRMED else Outcome.UNKNOWN, null)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            return RemoteReply(state.value, Outcome.UNKNOWN, null)
        } finally {
            if (!keepOpen && protocol != null) closeSession()
            operations.unlock()
        }
    }

    suspend fun load() = loading.withLock {
        if (!loaded) {
            saved = store.load()
            paused = saved.paused
            _state.update { it.copy(selected = saved.selected, savedNoise = saved.noise, savedListening = saved.listening) }
            loaded = true
        }
        _state.update { it.copy(access = devices.access()) }
    }
    suspend fun onVisible() {
        val entering = !visible
        visible = true
        load()
        updateDevices()
        if (state.value.access == Access.READY && state.value.selected != null && !paused &&
            (entering || protocol == null)) connect()
    }
    fun onHidden() {
        visible = false
        recoveryJob?.cancel()
        cancelEnrichment()
        releaseIfHidden()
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
            val selected = state.value.selected
            if (selected != null && paired.none { it.address == selected.address }) {
                closeSession()
                _state.update { it.copy(devices = paired, error = "These headphones are no longer paired. Open Android Bluetooth settings.") }
            } else _state.update { it.copy(devices = paired) }
        }
        catch (e: Exception) {
            if (e is CancellationException) throw e
            _state.update { it.copy(error = e.message ?: "Unable to read paired devices", access = devices.access()) }
        }
    }
    suspend fun onBluetoothChanged() {
        val access = devices.access()
        _state.update { it.copy(access = access) }
        if (access != Access.READY) { cancelEnrichment(); closeSession() }
        updateDevices()
    }
    private suspend fun pauseReconnect(value: Boolean) {
        val selected = state.value.selected ?: return
        if (value == paused) return
        store.pauseReconnect(selected, value)
        paused = value
    }
    suspend fun connect(device: PairedHeadphone? = null): Boolean {
        return perform("Connecting", loadOptional = true) {
            if (device != null) {
                closeSession()
                store.select(device)
                saved = store.load()
                paused = saved.paused
                persistedAddress = null
                persistedNoise = null
                persistedListening = null
                _state.update { it.copy(selected = device, sessionId = null, retained = HeadphoneState(), savedNoise = saved.noise, savedListening = saved.listening) }
            }
            pauseReconnect(false)
            ensureConnected(setOf(Feature.NOISE))
        }
    }
    suspend fun disconnect(): Boolean {
        return perform("Disconnecting") { pauseReconnect(true); closeSession() }
    }
    suspend fun refresh(): Boolean {
        return perform("Refreshing", resumeOptional = false) {
            pauseReconnect(false)
            check(state.value.access == Access.READY) { state.value.access.explanation }
            // An open RFCOMM socket can stop answering without reporting EOF.
            // Check the primary controls before spending time on optional reads.
            val warm = protocol
            val primary = if (warm == null) null else {
                val prior = warm.state.value
                val known = buildSet {
                    if (prior.noise != null) add(Feature.NOISE)
                    if (prior.bgm != null) add(Feature.BGM)
                    if (prior.cinema != null) add(Feature.CINEMA)
                }
                if (known.any { it in prior.unavailable }) null
                else warm.refresh(modeFeatures).takeUnless { report ->
                    report.failed.any { it in known } || warm.session.failure.value != null
                }
            }
            val modes = primary ?: run {
                if (warm != null) closeSession()
                checkNotNull(ensureConnected(modeFeatures))
            }
            val details = checkNotNull(protocol).enrich(excluding = modeFeatures)
            RefreshReport(details.received + modes.received, details.failed + modes.failed).requireComplete()
        }
    }
    /** The failed SET remains UNKNOWN. The new session only reads current settings. */
    private suspend fun recoverUnansweredModes(mode: ModeUpdate): String? {
        _state.update { it.copy(pending = "Reconnecting", sliderRequest = null) }
        closeSession()
        return try {
            val report = withTimeout(15_000) { ensureConnected(modeFeatures) }
            val live = protocol?.state?.value
            val restored = when (mode) {
                ModeUpdate.NOISE -> live?.noise != null && report?.received?.contains(Feature.NOISE) == true
                ModeUpdate.LISTENING -> live?.listeningAvailable == true && report?.received?.any {
                    it == Feature.BGM || it == Feature.CINEMA
                } == true
                else -> false
            }
            // The refreshed selection is the feedback. It does not change the
            // original operation's UNKNOWN outcome into a success.
            if (restored) null else "Could not read the current setting. Pull down to retry."
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            "Change unconfirmed. Pull down to reconnect."
        }
    }

    private fun RefreshReport.requireComplete() {
        check(received.isNotEmpty()) {
            if (failed.isEmpty()) "These controls are unavailable on this headset."
            else "Refresh failed. No settings were received from the headphones."
        }
        if (failed.isNotEmpty()) throw ProtocolOperationException(ChangeOutcome.UNKNOWN,
            "Partial refresh. Some settings could not be read. Check the affected controls.")
    }
    fun clearError() { _state.update { it.copy(error = null) } }
    fun cancelPending() { activeOperation?.cancel(CancellationException("Connection cancelled by the user")) }

    /** Returns the initial read pass for a new session, or null for a warm session. */
    private suspend fun ensureConnected(requiredFeatures: Set<Feature>): RefreshReport? {
        val access = devices.access()
        _state.update { it.copy(access = access) }
        check(access == Access.READY) { access.explanation }
        if (protocol != null && state.value.connection == Connection.CONNECTED) return null
        val selected = state.value.selected ?: error("Select your paired headphones in the app first.")
        saved = store.load()
        val sessionId=java.util.UUID.randomUUID().toString()
        _state.update { it.copy(connection = Connection.CONNECTING, headphone = HeadphoneState(), sessionId=sessionId) }
        var session: SonySession? = null
        try {
            val current = devices.paired().firstOrNull { it.address == selected.address }
                ?: error("These headphones are no longer paired. Open Android Bluetooth settings.")
            val connectStarted = System.nanoTime()
            val (profile, transport) = try { withTimeout(12_000) { devices.open(current) } }
                finally { runCatching { timing.record(ControlStage.BLUETOOTH_CONNECT, (System.nanoTime() - connectStarted).coerceAtLeast(0)) } }
            if (state.value.pending == "Connecting") _state.update { it.copy(pending = "Reading primary controls") }
            session = SonySession(transport, scope)
            val connected = SonyProtocol(session, profile, saved.ambient, timing)
            protocol = connected
            observer = scope.launch {
                connected.state.collect { snapshot ->
                    if (protocol === connected) {
                        _state.update { current ->
                            if (protocol !== connected || current.sessionId != sessionId) return@update current
                            current.copy(
                                retained = current.headphone.withPrevious(current.retained),
                                headphone = snapshot,
                                savedNoise = snapshot.noise?.takeIf { Feature.NOISE !in snapshot.unavailable }?.mode?.label ?: current.savedNoise,
                                savedListening = snapshot.listeningMode?.takeIf { snapshot.listeningAvailable }?.label ?: current.savedListening
                            )
                        }
                        // External changes (for example the physical NC button) are
                        // also confirmed values and should survive closing the app.
                        try { persistConfirmed(selected, snapshot) }
                        catch (error: Exception) { if (error is CancellationException) throw error }
                    }
                }
            }
            failureObserver = scope.launch {
                session.failure.filterNotNull().first()
                // Let an active operation finish its own read-only recovery first.
                // A late EOF from its old socket must never close the replacement.
                operations.withLock {
                    if (protocol === connected) {
                        val recover = !paused && visible && state.value.connection == Connection.CONNECTED
                        closeSession()
                        if (recover) scheduleRecovery(selected, sessionId)
                    }
                }
            }
            val report = connected.initialize(requiredFeatures, includeMetadata = false, includePresets = false)
            _state.update {
                check(protocol === connected && session.failure.value == null && it.sessionId == sessionId &&
                    it.connection == Connection.CONNECTING) { "Control connection failed during initialization" }
                it.copy(connection = Connection.CONNECTED, headphone = connected.state.value)
            }
            return report
        } catch (e: Throwable) {
            session?.close()
            closeSession()
            throw e
        }
    }

    private fun scheduleRecovery(selected: PairedHeadphone, sessionId: String) {
        recoveryJob?.cancel()
        recoveryJob = scope.launch {
            for (wait in listOf(0L, 1_000L, 3_000L)) {
                delay(wait)
                if (!visible || paused || protocol != null || state.value.selected != selected ||
                    state.value.sessionId != sessionId || devices.access() != Access.READY) return@launch
                if (busy) continue
                // Recover a dropped link using only GETs. Never re-run the interrupted action.
                perform("Reconnecting", loadOptional = true) {
                    check(!paused && visible && protocol == null && state.value.selected == selected)
                    ensureConnected(setOf(Feature.NOISE))
                }
                return@launch
            }
        }
    }

    private fun startEnrichment() {
        val connected = protocol ?: return
        enrichmentJob?.cancel()
        _state.update { it.copy(enriching = true) }
        enrichmentJob = scope.launch {
            try {
                val report = connected.enrich(onlyMissing = true)
                if (report.failed.isNotEmpty()) {
                    delay(1_500)
                    if (visible && protocol === connected) connected.enrich(onlyMissing = true)
                }
            }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                if (protocol === connected) _state.update { it.copy(error = error.message ?: "Some settings could not be loaded") }
            } finally {
                if (protocol === connected) _state.update { it.copy(enriching = false) }
            }
        }
    }
    private fun cancelEnrichment() {
        enrichmentJob?.cancel()
        enrichmentJob = null
        _state.update { if (it.enriching) it.copy(enriching = false) else it }
    }

    private fun closeSession() {
        enrichmentJob?.cancel(); enrichmentJob = null
        val current = protocol
        protocol = null
        observer?.cancel(); observer = null
        failureObserver?.cancel(); failureObserver = null
        current?.session?.close()
        _state.update { it.copy(connection = Connection.DISCONNECTED, headphone = HeadphoneState(), enriching = false,
            retained = (current?.state?.value ?: it.headphone).withPrevious(it.retained)) }
    }
    private suspend fun perform(label: String, loadOptional: Boolean = false, resumeOptional: Boolean = true,
                                sliderRequest: SliderRequest? = null, modeUpdate: ModeUpdate = ModeUpdate.NONE,
                                action: suspend () -> Unit): Boolean =
        performResult(label, loadOptional, resumeOptional, sliderRequest, modeUpdate, action).outcome == Outcome.CONFIRMED

    private suspend fun performResult(label: String, loadOptional: Boolean = false, resumeOptional: Boolean = true,
                                      sliderRequest: SliderRequest? = null, modeUpdate: ModeUpdate = ModeUpdate.NONE,
                                      action: suspend () -> Unit): RemoteReply {
        // A single user action may join a visibility read. Never queue behind another action.
        if (!requests.tryLock()) return RemoteReply(state.value, Outcome.BUSY, "Another control update is in progress.")
        try { operations.lock() } catch (e: Throwable) { requests.unlock(); throw e }
        val started = System.nanoTime()
        val previous = protocol
        val loadingDetails = enrichmentJob?.takeIf { it.isActive }
        var outcome = Outcome.CONFIRMED
        activeOperation = currentCoroutineContext()[Job]
        _state.update { it.copy(pending = label, error = null, sliderRequest = sliderRequest, modeUpdate = modeUpdate) }
        try {
            try {
                withTimeout(40_000) {
                    loadingDetails?.cancelAndJoin()
                    if (loadingDetails != null) check(previous != null && previous === protocol && previous.session.failure.value == null) {
                        "Connection lost while loading settings. Reconnect before trying again."
                    }
                    load()
                    action()
                }
                val current = protocol
                val selected = state.value.selected
                if (current != null && selected != null) {
                    try {
                        persistConfirmed(selected, current.state.value)
                        _state.update {
                            if (protocol !== current) it else it.copy(headphone = current.state.value,
                                savedNoise = saved.noise, savedListening = saved.listening)
                        }
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        _state.update { it.copy(error = "Headphones confirmed the change, but local settings could not be saved.") }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                val access = devices.access()
                val uncertainMutation = (protocol ?: previous)?.mutationPendingConfirmation == true
                // Setup/read timeouts happen before any mutation and are safe to retry.
                // A command still awaiting readback is UNKNOWN and must not be replayed.
                outcome = (e as? ProtocolOperationException)?.outcome?.toWearOutcome()
                    ?: if (uncertainMutation) Outcome.UNKNOWN
                    else Outcome.REJECTED
                if (access != Access.READY) closeSession()
                val affectedMode = modeUpdate == ModeUpdate.NOISE || modeUpdate == ModeUpdate.LISTENING
                val recover = outcome == Outcome.UNKNOWN && affectedMode && visible && !paused &&
                    access == Access.READY && previous != null && protocol === previous &&
                    (uncertainMutation || previous.session.failure.value != null ||
                        previous.state.value.unavailable.keys.any { it in modeFeatures })
                val message = when {
                    recover -> recoverUnansweredModes(modeUpdate)
                    uncertainMutation -> "No confirmation. Refresh before trying again; the command was not replayed."
                    e is TimeoutCancellationException -> "Headphones did not respond. Try connecting again."
                    else -> e.message ?: "Unable to update headphones"
                }
                val currentAccess = if (recover) devices.access() else access
                _state.update { it.copy(error = message, access = currentAccess) }
            }

            // Capture the hardware reading before closing a temporary session, and
            // finish the whole reply before another operation can acquire the gate.
            val reading = protocol?.state?.value ?: state.value.headphone
            if (!keepOpen) closeSession()
            _state.update { it.copy(pending = null, sliderRequest = null, tileConfirmed = false, modeUpdate = ModeUpdate.BOTH) }
            val result = state.value.copy(headphone = reading)
            if (visible && result.connection == Connection.CONNECTED &&
                (loadOptional || (previous !== protocol || loadingDetails != null) && resumeOptional)) startEnrichment()
            return RemoteReply(result, outcome, result.error)
        } finally {
            _state.update { it.copy(pending = null, sliderRequest = null, tileConfirmed = false, modeUpdate = ModeUpdate.BOTH) }
            if (!keepOpen && protocol != null) closeSession()
            activeOperation = null
            operations.unlock()
            requests.unlock()
            runCatching { timing.record(ControlStage.CONTROLLER_RESULT, (System.nanoTime() - started).coerceAtLeast(0)) }
        }
    }
    private suspend fun persistConfirmed(device: PairedHeadphone, snapshot: HeadphoneState) {
        persistence.withLock {
            val noise = snapshot.noise?.takeIf { Feature.NOISE !in snapshot.unavailable }
            val listening = snapshot.listeningMode?.takeIf { snapshot.listeningAvailable }
            if (noise == null && listening == null) return
            if (persistedAddress == device.address && persistedNoise == noise && persistedListening == listening) return
            store.saveState(device, snapshot)
            saved = store.load()
            persistedAddress = device.address
            persistedNoise = noise
            persistedListening = listening
        }
    }
    private fun ChangeOutcome.toWearOutcome() = when (this) {
        ChangeOutcome.CONFIRMED -> Outcome.CONFIRMED
        ChangeOutcome.REJECTED -> Outcome.REJECTED
        ChangeOutcome.UNKNOWN -> Outcome.UNKNOWN
    }
    private suspend fun change(label: String, sliderRequest: SliderRequest? = null, modeUpdate: ModeUpdate = ModeUpdate.NONE,
                               action: suspend SonyProtocol.() -> Unit): Boolean {
        return perform(label, sliderRequest = sliderRequest, modeUpdate = modeUpdate) {
            check(devices.access() == Access.READY) { devices.access().explanation }
            val current = protocol ?: error("Connect to your headphones first.")
            current.action()
        }
    }
    suspend fun noise(mode: NoiseMode, level: Int? = null) = change("Updating noise control", level?.let(SliderRequest::Ambient), ModeUpdate.NOISE) {
        if (level == null) setNoise(mode) else setNoise(mode, level)
    }
    suspend fun listening(mode: ListeningMode, room: Room? = null) = change("Updating listening mode", modeUpdate = ModeUpdate.LISTENING) {
        if (room == null) setListening(mode) else setListening(mode, room)
    }
    suspend fun equalizer(eq: Equalizer, band: Int? = null) = change("Updating equalizer",
        SliderRequest.Band(band, band?.let { eq.bands[it] } ?: eq.clearBass)) { setEqualizer(eq) }
    suspend fun preset(id: Int) = change("Updating preset") { setPreset(id) }
    suspend fun readEqualizer() = change("Reading equalizer") { refreshEqualizer() }
    suspend fun dsee(value: Boolean) = change("Updating DSEE Extreme") { setDsee(value) }
    suspend fun speak(value: Boolean) = change("Updating Speak-to-Chat") { setSpeak(value) }
    suspend fun adaptive(value: Boolean) = change("Updating Adaptive Volume") { setAdaptive(value) }
    suspend fun autoOff(value: AutoPowerOff) = change("Updating auto power off") { setAutoOff(value) }
    suspend fun powerOff() = change("Turning off headphones") {
        require(state.value.powerOffSupported) { "Power off is unavailable." }
        pauseReconnect(true)
        try { this.powerOff() } finally { closeSession() }
    }
    suspend fun pairing(enabled: Boolean) = change("Updating pairing") { setPairing(enabled) }
    suspend fun hostConnection(address: String, connected: Boolean) = change("Updating connected devices") {
        check(Feature.DEVICES in refresh(setOf(Feature.DEVICES)).received) { "Could not check connected devices." }
        updateConnection(this, address, connected)
    }
    private suspend fun updateConnection(current: SonyProtocol, address: String, connected: Boolean) {
        val host = current.state.value.hosts?.firstOrNull { it.address == address }
        check(host != null && Feature.DEVICES !in current.state.value.unavailable) { "Check the device list." }
        if (host.connected == connected) return
        // Android does not expose a reliable local MAC. Even a successful reply
        // can precede this phone losing its link, so arm the guard before SET.
        val wasPaused = paused
        pauseReconnect(!connected)
        try { current.setHostConnected(address, connected) }
        catch (e: ProtocolOperationException) {
            if (e.outcome == ChangeOutcome.REJECTED) pauseReconnect(wasPaused)
            throw e
        }
    }
    suspend fun playbackHost(address: String) = change("Switching playback device") { setPlaybackHost(address) }
    /** Captures confirmed values while the temporary RFCOMM session is still alive. */
    suspend fun remote(command: io.github.oescal.sony.wear.Command): RemoteReply {
        if (command.action == io.github.oescal.sony.wear.Action.REFRESH && command.refreshScope == RefreshScope.MODES) {
            command.validate(System.currentTimeMillis())
            return readModes(command.target)
        }
        var conflict = false
        val requiredFeatures = when (command.action) {
            io.github.oescal.sony.wear.Action.REFRESH -> when (command.refreshScope) {
                RefreshScope.NOISE -> setOf(Feature.NOISE)
                RefreshScope.LISTENING -> setOf(Feature.BGM, Feature.CINEMA)
                RefreshScope.DEVICES -> setOf(Feature.DEVICES)
                RefreshScope.MODES -> error("Handled by the read-only mode check")
                null -> setOf(Feature.BATTERY, Feature.NOISE, Feature.BGM, Feature.CINEMA, Feature.DEVICES)
            }
            io.github.oescal.sony.wear.Action.NOISE, io.github.oescal.sony.wear.Action.AMBIENT_LEVEL -> setOf(Feature.NOISE)
            io.github.oescal.sony.wear.Action.LISTENING, io.github.oescal.sony.wear.Action.ROOM -> setOf(Feature.BGM, Feature.CINEMA)
            io.github.oescal.sony.wear.Action.HOST, io.github.oescal.sony.wear.Action.PLAYBACK -> setOf(Feature.DEVICES)
        } + buildSet {
            if (command.displayedNoise != null) add(Feature.NOISE)
            if (command.displayedListening != null) addAll(setOf(Feature.BGM, Feature.CINEMA))
        }
        val modeUpdate = when (command.action) {
            io.github.oescal.sony.wear.Action.NOISE, io.github.oescal.sony.wear.Action.AMBIENT_LEVEL -> ModeUpdate.NOISE
            io.github.oescal.sony.wear.Action.LISTENING, io.github.oescal.sony.wear.Action.ROOM -> ModeUpdate.LISTENING
            else -> ModeUpdate.NONE
        }
        val result = performResult("Watch: ${command.action.name.lowercase()}", modeUpdate = modeUpdate) {
            command.validate(System.currentTimeMillis())
            check(command.target == state.value.selected?.address ||
                (command.action == io.github.oescal.sony.wear.Action.REFRESH && command.target == null)) {
                "Selected headphones changed. Refresh on the watch."
            }
            if (command.refreshScope != null && protocol == null) {
                check(!paused) { "Disconnected by request. Pull down to connect." }
            }
            if (command.refreshScope == null && command.action != io.github.oescal.sony.wear.Action.HOST)
                pauseReconnect(false)
            val initial = ensureConnected(requiredFeatures)
            val current = protocol!!
            val report = initial ?: current.refresh(requiredFeatures)
            if (command.action == io.github.oescal.sony.wear.Action.REFRESH) {
                report.requireComplete()
                return@performResult
            }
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
                io.github.oescal.sony.wear.Action.HOST -> updateConnection(current, command.host!!, command.connected!!)
                io.github.oescal.sony.wear.Action.PLAYBACK -> current.setPlaybackHost(command.host!!)
            }
        }
        return if (conflict) result.copy(outcome = Outcome.CONFLICT,
            message = "Changed on another device. Check the updated state and tap again.") else result
    }
    suspend fun toggle(toggle: HeadphoneToggle): Boolean {
        val required = if (toggle.listening != null) setOf(Feature.BGM, Feature.CINEMA) else setOf(Feature.NOISE)
        return perform("Updating ${toggle.label.lowercase()}",
            modeUpdate = if (toggle.noise != null) ModeUpdate.NOISE else ModeUpdate.LISTENING) {
            pauseReconnect(false)
            val initial = ensureConnected(required)
            val current = protocol!!
            if (initial == null) current.refresh(required)
            val snapshot = current.state.value
            if (toggle.listening != null) {
                require(snapshot.listeningAvailable) { "Listening mode could not be refreshed. Open the app to retry." }
                check(toggle.listening in snapshot.listeningModes) { "${toggle.label} is not supported by these headphones." }
                current.setListening(if (toggle.active(snapshot)) ListeningMode.STANDARD else toggle.listening, freshlyRead = true)
            } else {
                require(Feature.NOISE !in snapshot.unavailable) { "Noise control could not be refreshed. Open the app to retry." }
                check(snapshot.noise != null) { "Noise control is not supported by these headphones." }
                current.setNoise(if (toggle.active(snapshot)) NoiseMode.OFF else requireNotNull(toggle.noise))
            }
            // Publish readback immediately, before preferences I/O and socket teardown.
            val actual = current.state.value
            _state.update { it.copy(headphone = if (protocol === current) actual else it.headphone,
                savedNoise = actual.noise?.mode?.label ?: it.savedNoise,
                savedListening = actual.listeningMode?.label ?: it.savedListening, tileConfirmed = true) }
        }
    }
}
data class RemoteReply(val state: AppState, val outcome: io.github.oescal.sony.wear.Outcome, val message: String?)
