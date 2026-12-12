package io.github.oescal.sony.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

enum class ChangeOutcome { CONFIRMED, REJECTED, UNKNOWN }
/** Evidence from one read pass. Cached values and unsolicited notifications don't count. */
data class RefreshReport(val received: Set<Feature>, val failed: Set<Feature>)
class ProtocolOperationException(
    val outcome: ChangeOutcome,
    message: String,
    cause: Throwable? = null
) : IllegalStateException(message, cause)

class SonyProtocol(val session: SonySession, val profile: Profile, private var ambientLevel: Int = 10,
                   private val timing: ControlTiming = ControlTiming.None) {
    val commands = Commands(profile)
    private val _state = MutableStateFlow(HeadphoneState(model = profile.model))
    val state = _state.asStateFlow()
    private var functions: Set<Int>? = null
    private var lastAutoOffTimer: Int = 0
    private val confirmed = ConcurrentHashMap.newKeySet<Feature>()
    /** True between mutation dispatch and a readback that resolves its outcome. */
    @Volatile var mutationPendingConfirmation: Boolean = false
        private set
    private val peripheral = PeripheralCommands()
    private var table2Supported = false
    private val isXm6 get() = commands.v2 && Profile.named(state.value.model)?.tenBand == true
    init {
        session.onPayload = ::accept
        session.onFrame = { frame ->
            if (frame.type == 14 && table2Supported) runCatching { acceptDevices(frame.payload) }
        }
    }

    suspend fun initialize(
        requiredFeatures: Set<Feature> = Feature.entries.toSet(),
        includeMetadata: Boolean = true,
        includePresets: Boolean = true,
        discoverCapabilities: Boolean = requiredFeatures.any { it in setOf(Feature.BGM, Feature.CINEMA) } || requiredFeatures.size > 1
    ): RefreshReport {
        if (commands.v2) {
            val started = System.nanoTime()
            val info = query(0x00, 0, 0x01)
            record(ControlStage.HANDSHAKE, started)
            require(info.size >= 8 && info[6].u() == 0) { "Unsupported Sony protocol response" }
            table2Supported = info[7].u() == 0
            // An unfamiliar V2 model has no profile defaults to authorize a targeted GET.
            if (discoverCapabilities || Profile.named(profile.model) == null) optional { discoverFunctions() }
        }
        if (commands.v2 && functions == null) {
            // Without a capability bitmap, a failed read cannot distinguish an
            // unsupported effect from an active effect that failed to answer.
            _state.update { it.copy(listeningFeatures = setOf(Feature.BGM, Feature.CINEMA)) }
        } else if (!commands.v2) {
            _state.update { it.copy(listeningFeatures = emptySet()) }
        }
        if (Profile.named(profile.model) == null) {
            // Unknown model packet layouts must be verified before sending model-specific settings.
            val model = readString(query(4, 1, 5))
            require(model.isNotBlank()) { "Could not identify this headset safely." }
            if (model.isNotBlank()) {
                val detected = Profile.named(model)
                require(detected == null || detected.generation == profile.generation)
                if (detected?.tenBand == true) commands.eqType = 4
                if (detected != null && detected.noiseType != 0x17) commands.noiseType = detected.noiseType
                _state.update { it.copy(model = model) }
            }
        }
        if (includeMetadata && Profile.named(profile.model) != null) optional {
            val model = readString(query(4, 1, 5))
            if (model.isNotBlank()) {
                val detected = Profile.named(model)
                require(detected == null || detected.generation == profile.generation)
                if (detected?.tenBand == true) commands.eqType = 4
                if (detected != null && detected.noiseType != 0x17) commands.noiseType = detected.noiseType
                _state.update { it.copy(model = model) }
            }
        }
        if (includeMetadata) readFirmware()
        val report = refresh(requiredFeatures)
        if (includePresets) refreshPresets()
        require(confirmed.isNotEmpty()) { "The headset did not answer supported control requests. Another app may hold its control connection." }
        return report
    }

    private suspend fun readFirmware() = optional {
        // StateFlow.update can retry its lambda when a notification arrives.
        val firmware = readString(query(4, 2, 5))
        _state.update { it.copy(firmware = firmware) }
    }

    suspend fun enrich(excluding: Set<Feature> = emptySet(), onlyMissing: Boolean = false) = withContext(OptionalReads()) {
        if (commands.v2 && functions == null) optional { discoverFunctions() }
        if (state.value.firmware == null) readFirmware()
        val requested = Feature.entries.toSet() - excluding
        val report = refresh(if (onlyMissing) requested - confirmed else requested)
        refreshPresets()
        report
    }

    private suspend fun discoverFunctions() {
        val p = query(6, 0, 7)
        require(p.size >= 3 && p.size >= 3 + p[2].u() * 2)
        functions = (0 until p[2].u()).map { p[3 + it * 2].u() }.toSet()
        val listening = buildSet {
            if (functions!!.any { it in setOf(0xe6, 0xeb) }) add(Feature.BGM)
            if (0xe5 in functions!!) add(Feature.CINEMA)
        }
        _state.update { it.copy(listeningFeatures = listening) }
        if (0x6d in functions!!) commands.noiseType = 0x19
    }

    /** Explicit read-only recovery for the known XM6 layout on incomplete bitmaps. */
    suspend fun refreshEqualizer() {
        require(isXm6 || candidate(Feature.EQ)) { "Equalizer support is unavailable." }
        check(readFeature(Feature.EQ)) { "The headphones did not return the equalizer. Check Standard mode and try again." }
        refreshPresets()
    }

    suspend fun refreshPresets() {
        if (state.value.equalizer != null) optional {
            val p = session.request(bytes(0x50, commands.eqType, 1), 0x51, commands.eqType)
            val presets = commands.decodePresets(p)
            if (presets.isNotEmpty()) _state.update { it.copy(presets = presets) }
        }
    }

    private fun candidate(feature: Feature): Boolean {
        if (feature == Feature.DEVICES) return commands.v2 && table2Supported
        if (feature in confirmed) return true
        if (!commands.v2) return when (feature) {
            Feature.BATTERY, Feature.NOISE -> true
            Feature.EQ -> Profile.named(state.value.model)?.model == "WH-1000XM4"
            Feature.SPEAK -> Profile.named(state.value.model)?.model == "WH-1000XM4"
            else -> false
        }
        val codes = when (feature) {
            Feature.BATTERY -> setOf(0x20, 0x21, 0x28)
            Feature.NOISE -> setOf(0x62, 0x64, 0x68, 0x6b, 0x6d)
            Feature.EQ -> setOf(0x50, 0x51, 0x52, 0x53, 0x54)
            Feature.DSEE -> setOf(0xe2)
            Feature.SPEAK -> setOf(0xfc)
            Feature.ADAPTIVE -> setOf(0xfa)
            Feature.AUTO_OFF -> setOf(0x25)
            Feature.BGM -> setOf(0xe6, 0xeb)
            Feature.CINEMA -> setOf(0xe5)
            Feature.DEVICES -> emptySet()
        }
        functions?.let { return it.any { code -> code in codes } }
        // Safe generation is already established; GET readback is the fallback for known profiles.
        return Profile.named(state.value.model) != null
    }

    suspend fun refresh() {
        refresh(Feature.entries.toSet())
    }
    suspend fun refresh(features: Set<Feature>): RefreshReport {
        if (commands.v2 && functions == null && features.any { it in setOf(Feature.BGM, Feature.CINEMA) })
            optional { discoverFunctions() }
        val received = mutableSetOf<Feature>()
        val failed = mutableSetOf<Feature>()
        for (feature in Feature.entries) if (feature in features && candidate(feature)) {
            if (readFeature(feature)) received.add(feature) else failed.add(feature)
        }
        return RefreshReport(received, failed)
    }
    suspend fun refreshModes() {
        for (feature in listOf(Feature.NOISE, Feature.BGM, Feature.CINEMA)) {
            if (candidate(feature)) readFeature(feature)
        }
    }
    private suspend fun readFeature(feature: Feature): Boolean {
        val started = System.nanoTime()
        try {
            when (feature) {
                Feature.BATTERY -> {
                    val types = if (profile.earbuds || functions?.contains(0x21) == true) listOf(if (commands.v2) 9 else 1, if (commands.v2) 10 else 2) else listOf(0)
                    var received = 0
                    for (type in types) optional {
                        session.request(commands.batteryGet(type), if (commands.v2) 0x23 else 0x11, type).also(::acceptChecked)
                        received++
                    }
                    require(received > 0)
                }
                Feature.NOISE -> session.request(commands.noiseGet(), 0x67, commands.noiseType).also(::acceptChecked)
                Feature.EQ -> {
                    if (isXm6 && feature !in confirmed && functions?.contains(0x50) == true && functions?.contains(0x54) != true)
                        commands.eqType = 0
                    val primary = commands.eqType
                    try { session.request(commands.eqGet(), 0x57, commands.eqType).also(::acceptChecked) }
                    catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        if (e is CancellationException && e !is TimeoutCancellationException) throw e
                        if (!isXm6 || feature in confirmed) throw e
                        commands.eqType = if (primary == 4) 0 else 4
                        try { session.request(commands.eqGet(), 0x57, commands.eqType).also(::acceptChecked) }
                        catch (fallback: Exception) { commands.eqType = primary; throw fallback }
                    }
                }
                Feature.DSEE -> query(0xe6, 1, 0xe7).also(::acceptChecked)
                Feature.SPEAK -> query(0xf6, if (commands.v2) 0x0c else 5, 0xf7).also(::acceptChecked)
                Feature.ADAPTIVE -> query(0xf6, 0x0a, 0xf7).also(::acceptChecked)
                Feature.AUTO_OFF -> {
                    optional {
                        val cap = query(0x20, 5, 0x21)
                        require(cap.size >= 3 && cap.size >= 3 + cap[2].u())
                        val codes = cap.drop(3).take(cap[2].u()).map { it.u() }
                        val options = AutoPowerOff.entries.filter { it.first in codes }
                        require(options.isNotEmpty())
                        _state.update { it.copy(autoOffOptions = options) }
                    }
                    query(0x26, 5, 0x27).also(::acceptChecked)
                }
                Feature.BGM -> {
                    if (functions?.contains(0xeb) == false && functions?.contains(0xe6) == true) commands.bgmType = 3
                    try { query(0xe6, commands.bgmType, 0xe7).also(::acceptChecked) }
                    catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        if (e is CancellationException && e !is TimeoutCancellationException) throw e
                        if (feature in confirmed || functions != null) throw e
                        val previous = commands.bgmType
                        commands.bgmType = if (previous == 9) 3 else 9
                        try { query(0xe6, commands.bgmType, 0xe7).also(::acceptChecked) }
                        catch (fallback: Exception) { commands.bgmType = previous; throw fallback }
                    }
                }
                Feature.CINEMA -> query(0xe6, 4, 0xe7).also(::acceptChecked)
                Feature.DEVICES -> {
                    try { readDevices() }
                    catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        if (feature in confirmed || peripheral.listType == 0) throw e
                        peripheral.listType = 0
                        try { readDevices() }
                        catch (fallback: Exception) { peripheral.listType = 2; throw fallback }
                    }
                }
            }
            confirmed.add(feature)
            _state.update { it.copy(unavailable = it.unavailable - feature) }
            return true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            _state.update { it.copy(unavailable = it.unavailable + (feature to "Headphones did not return this setting. Try refreshing.")) }
            return false
        } finally {
            record(ControlStage.FEATURE_GET, started)
        }
    }

    private suspend fun readDevices() {
        val reply = session.request(peripheral.get(), 0x37, peripheral.listType, dataType = 14)
        acceptDevices(reply)
    }
    private fun acceptDevices(p: ByteArray) {
        if (p.size < 2 || p[0].u() !in listOf(0x37, 0x39) || p[1].u() !in listOf(0, 2)) return
        val hosts = peripheral.decode(p)
        // A notification can use the other list layout. Keep the subtype that
        // answered our GET for subsequent connection commands and reply matching.
        confirmed.add(Feature.DEVICES)
        val observed=System.currentTimeMillis()
        _state.update { it.copy(hosts = hosts, unavailable = it.unavailable - Feature.DEVICES,
            observedAt=observed,devicesObservedAt=observed) }
    }
    suspend fun setHostConnected(address: String, connected: Boolean) = updateHost(address, connected)
    suspend fun setPlaybackHost(address: String) = updateHost(address, null)
    private suspend fun updateHost(address: String, connected: Boolean?) {
        require(candidate(Feature.DEVICES) && Feature.DEVICES in confirmed) { "Connected device management is unavailable." }
        check(Feature.DEVICES !in state.value.unavailable) { "Refresh connected devices before changing them." }
        val host = state.value.hosts?.firstOrNull { it.address.equals(address, ignoreCase = true) }
            ?: error("This device is no longer paired with the headphones. Refresh and try again.")
        if (connected == null) require(host.connected) { "Connect this device before selecting it for playback." }
        val write = if (connected == null) peripheral.playback(host.address) else peripheral.connect(host.address, connected)
        fun matches(): Boolean {
            val current = state.value.hosts?.firstOrNull { it.address.equals(host.address, ignoreCase = true) }
                ?: return false
            return if (connected == null) current.playback else current.connected == connected
        }
        mutationPendingConfirmation = true
        try {
            try {
                val reply = session.request(write, 0x3d, if (connected == null) 1 else peripheral.listType, dataType = 14) {
                    peripheral.matchesResult(it, host.address, connected)
                }
                try { peripheral.checkResult(reply, connected) }
                catch (e: IllegalStateException) {
                    throw ProtocolOperationException(ChangeOutcome.REJECTED, e.message ?: "The headphones refused the device change.", e)
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (e is CancellationException && e !is TimeoutCancellationException) throw e
                if (e is ProtocolOperationException && e.outcome == ChangeOutcome.REJECTED) throw e
                reconcileHost(address, connected, e)
                mutationPendingConfirmation = false
                return
            }
            // Connecting an idle host can take several seconds after IN_PROGRESS.
            // Poll only the list; never resend the connection command.
            repeat(20) { attempt ->
                if (attempt > 0) delay(500)
                readFeature(Feature.DEVICES)
                if (Feature.DEVICES !in state.value.unavailable && matches()) {
                    mutationPendingConfirmation = false
                    return
                }
            }
            val unavailable = Feature.DEVICES in state.value.unavailable || state.value.hosts == null
            throw ProtocolOperationException(if (unavailable) ChangeOutcome.UNKNOWN else ChangeOutcome.REJECTED,
                if (unavailable) "The device change was sent, but its result could not be confirmed. Refresh before trying again."
                else "The headphones did not accept the device change. Current devices have been refreshed.")
        } catch (e: Throwable) {
            if (e is ProtocolOperationException) mutationPendingConfirmation = false
            throw e
        }
    }
    private suspend fun reconcileHost(address: String, connected: Boolean?, cause: Throwable) {
        repeat(3) { attempt ->
            readFeature(Feature.DEVICES)
            val hosts = state.value.hosts
            val current = hosts?.firstOrNull { it.address.equals(address, ignoreCase = true) }
            if (Feature.DEVICES !in state.value.unavailable && current != null &&
                (if (connected == null) current.playback else current.connected == connected)) return
            if (attempt < 2) delay(if (attempt == 0) 75 else 150)
        }
        val unavailable = Feature.DEVICES in state.value.unavailable || state.value.hosts == null
        throw ProtocolOperationException(if (unavailable) ChangeOutcome.UNKNOWN else ChangeOutcome.REJECTED,
            if (unavailable) "The device change was sent, but its result could not be confirmed. Refresh before trying again."
            else "The headphones did not accept the device change. Current devices have been refreshed.", cause)
    }

    private suspend fun query(opcode: Int, subtype: Int, reply: Int) = session.request(bytes(opcode, subtype), reply, subtype)
    private fun readString(p: ByteArray): String {
        require(p.size >= 3 && p.size >= 3 + p[2].u())
        return p.copyOfRange(3, 3 + p[2].u()).toString(Charsets.UTF_8).trimEnd('\u0000')
    }
    private suspend fun optional(block: suspend () -> Unit) {
        try { block() } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
        }
    }
    private fun accept(p: ByteArray) { runCatching { acceptChecked(p) } }
    private fun acceptChecked(p: ByteArray) {
        require(p.size >= 2)
        val opcode = p[0].u()
        val type = p[1].u()
        when (opcode) {
            0x67, 0x69 -> {
                val noise = commands.decodeNoise(p)
                if (noise.mode == NoiseMode.AMBIENT && noise.level in 1..20) ambientLevel = noise.level
                _state.update { it.copy(noise = noise.copy(level = ambientLevel)) }
            }
            0x57, 0x59 -> {
                val eq = commands.decodeEq(p, isXm6)
                _state.update { old ->
                    val presets = if (old.presets.isNotEmpty()) old.presets else {
                        val ids = when {
                            eq.tenBand && Profile.named(old.model)?.tenBand == true -> listOf(0, 0x30, 0x31, 0x32, 0x33, 0xa0)
                            eq.tenBand -> listOf(0, 0xa0)
                            else -> listOf(0) + (0x10..0x17) + 0xa0
                        }
                        ids.map { Preset(it, Commands.presetName(it)) }
                    }
                    old.copy(equalizer = eq, presets = if (presets.any { it.id == eq.preset }) presets else presets + Preset(eq.preset, Commands.presetName(eq.preset)))
                }
            }
            0xe7, 0xe9 -> {
                require(p.size >= 3 && p[2].u() in 0..1)
                when (type) {
                    1 -> _state.update { it.copy(dsee = p[2].u() == 1) }
                    3, 9 -> {
                        require(p.size >= 4 && p[3].u() in 0..2)
                        commands.bgmType = type
                        _state.update { it.copy(bgm = p[2].u() == 0, room = Room.entries[p[3].u()]) }
                    }
                    4 -> _state.update { it.copy(cinema = p[2].u() == 0) }
                }
            }
            0xf7, 0xf9 -> {
                require(p.size >= 3)
                when (type) {
                    0x0a -> { require(p[2].u() in 0..1); _state.update { it.copy(adaptive = p[2].u() == 0) } }
                    0x0c -> { require(p[2].u() in 0..1); _state.update { it.copy(speak = p[2].u() == 0) } }
                    5 -> if (!commands.v2) {
                        require(p.size >= 4)
                        _state.update { it.copy(speak = p[2].u() == 2 || p[3].u() == 1) }
                    }
                }
            }
            0x27, 0x29 -> {
                require(commands.v2 && type == 5 && p.size >= 4)
                val value = AutoPowerOff.entries.firstOrNull { it.first == p[2].u() }
                    ?: error("Unknown auto power off option")
                require(AutoPowerOff.entries.any { it.first == p[3].u() })
                lastAutoOffTimer = p[3].u()
                _state.update { it.copy(autoOff = value, autoOffOptions = (it.autoOffOptions + value).distinct()) }
            }
            0x23, 0x25, 0x11, 0x13 -> {
                if (opcode in listOf(0x23, 0x25) != commands.v2) return
                require(p.size >= 4)
                val old = _state.value.battery ?: Battery()
                val next = when (type) {
                    0 -> { require(p[2].u() <= 100); old.copy(main = p[2].u()) }
                    9, 1 -> { require(p.size >= 6 && p[2].u() <= 100 && p[4].u() <= 100); old.copy(left = p[2].u(), right = p[4].u()) }
                    10, 2 -> { require(p[2].u() <= 100); old.copy(case = p[2].u()) }
                    else -> return
                }
                _state.update { it.copy(battery = next) }
            }
        }
        val feature = when (opcode) {
            0x67, 0x69 -> Feature.NOISE
            0x57, 0x59 -> Feature.EQ
            0xe7, 0xe9 -> when (type) { 1 -> Feature.DSEE; 3, 9 -> Feature.BGM; 4 -> Feature.CINEMA; else -> null }
            0xf7, 0xf9 -> when (type) { 0x0a -> Feature.ADAPTIVE; 0x0c -> Feature.SPEAK; 5 -> if (!commands.v2) Feature.SPEAK else null; else -> null }
            0x27, 0x29 -> Feature.AUTO_OFF
            0x23, 0x25, 0x11, 0x13 -> Feature.BATTERY
            else -> null
        }
        if (feature != null) {
            val observed=System.currentTimeMillis()
            confirmed.add(feature)
            _state.update { old -> old.copy(unavailable = old.unavailable - feature, observedAt=observed,
                batteryObservedAt=if(feature==Feature.BATTERY) observed else old.batteryObservedAt,
                noiseObservedAt=if(feature==Feature.NOISE) observed else old.noiseObservedAt,
                listeningObservedAt=if(feature==Feature.BGM || feature==Feature.CINEMA) observed else old.listeningObservedAt) }
        }
    }

    private suspend fun reconcile(
        features: Set<Feature>, label: String, matches: (HeadphoneState) -> Boolean, cause: Throwable? = null
    ) {
        repeat(3) { attempt ->
            val started = System.nanoTime()
            try { refresh(features) } finally { record(ControlStage.READBACK, started) }
            val snapshot = state.value
            if (features.none { it in snapshot.unavailable } && matches(snapshot)) return
            if (attempt < 2) delay(if (attempt == 0) 75 else 150)
        }
        val unavailable = features.any { it in state.value.unavailable }
        throw ProtocolOperationException(
            if (unavailable) ChangeOutcome.UNKNOWN else ChangeOutcome.REJECTED,
            if (unavailable) "$label was sent, but the headphones' current state could not be confirmed. Refresh before trying again."
            else "The headphones did not accept $label. Their current setting has been restored.", cause
        )
    }
    private suspend fun change(feature: Feature, writes: List<ByteArray>, matches: (HeadphoneState) -> Boolean) {
        require(feature in confirmed) { "This control has not been confirmed by the headphones" }
        check(feature !in state.value.unavailable) { "Refresh this setting before changing it" }
        mutationPendingConfirmation = true
        try {
            try {
                for (write in writes) {
                    val started = System.nanoTime()
                    try { session.send(write) } finally { record(ControlStage.SET_ACK, started) }
                }
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                reconcile(setOf(feature), "the change", matches, error)
                mutationPendingConfirmation = false
                return
            }
            reconcile(setOf(feature), "the change", matches)
            mutationPendingConfirmation = false
        } catch (error: Throwable) {
            if (error is ProtocolOperationException) mutationPendingConfirmation = false
            throw error
        }
    }
    suspend fun setNoise(mode: NoiseMode, level: Int = state.value.noise?.level ?: ambientLevel) {
        val current = state.value.noise ?: error("Noise control is unavailable")
        val wanted = current.copy(mode = mode, level = level.coerceIn(1, 20))
        change(Feature.NOISE, listOf(commands.noiseSet(wanted))) {
            it.noise?.mode == mode && (mode != NoiseMode.AMBIENT || it.noise.level == wanted.level)
        }
    }
    suspend fun setEqualizer(eq: Equalizer) {
        check(equalizerModeConfirmed()) { "Confirm Standard mode before adjusting EQ" }
        val current = state.value.equalizer
        check(current != null && current.bands.isNotEmpty() && current.tenBand == eq.tenBand) {
            "Read the current equalizer bands before editing."
        }
        change(Feature.EQ, listOf(commands.eqSet(eq))) {
            it.equalizer?.bands == eq.bands && (eq.tenBand || it.equalizer.clearBass == eq.clearBass)
        }
    }
    suspend fun setPreset(id: Int) {
        check(equalizerModeConfirmed()) { "Confirm Standard mode before adjusting EQ" }
        require(state.value.presets.any { it.id == id })
        val eq = state.value.equalizer ?: error("Equalizer is unavailable")
        check(id != 0xa0 || eq.bands.isNotEmpty()) { "Read the current bands before selecting Custom." }
        val write = if (id == 0xa0) commands.eqSet(eq) else commands.presetSet(id)
        change(Feature.EQ, listOf(write)) { it.equalizer?.preset == id }
    }
    private fun equalizerModeConfirmed(): Boolean {
        val snapshot = state.value
        val supported = snapshot.listeningFeatures
        return (supported != null && supported.isEmpty()) ||
            (snapshot.listeningAvailable && snapshot.listeningMode == ListeningMode.STANDARD)
    }
    suspend fun setListening(mode: ListeningMode, room: Room = state.value.room) {
        require(mode in state.value.listeningModes)
        val before = state.value
        val features = before.listeningFeatures ?: buildSet {
            if (before.bgm != null || Feature.BGM in before.unavailable) add(Feature.BGM)
            if (before.cinema != null || Feature.CINEMA in before.unavailable) add(Feature.CINEMA)
        }
        require(features.isNotEmpty()) { "Listening modes are not supported by these headphones." }
        require(features.none { it in before.unavailable } && features.all {
            when (it) { Feature.BGM -> before.bgm != null; Feature.CINEMA -> before.cinema != null; else -> false }
        }) { "Refresh every supported listening mode before changing it" }
        mutationPendingConfirmation = true
        try {
            try {
                for (write in commands.listeningWrites(mode, room, before.bgm != null, before.cinema != null)) {
                    val started = System.nanoTime()
                    try { session.send(write) } finally { record(ControlStage.SET_ACK, started) }
                }
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                reconcile(features, "the listening mode", { actual ->
                    actual.listeningMode == mode && (mode != ListeningMode.BACKGROUND || actual.room == room) &&
                        !(actual.bgm == true && actual.cinema == true)
                }, error)
                mutationPendingConfirmation = false
                return
            }
            reconcile(features, "the listening mode", { actual ->
                actual.listeningMode == mode && (mode != ListeningMode.BACKGROUND || actual.room == room) &&
                    !(actual.bgm == true && actual.cinema == true)
            })
            mutationPendingConfirmation = false
        } catch (error: Throwable) {
            if (error is ProtocolOperationException) mutationPendingConfirmation = false
            throw error
        }
    }
    suspend fun setDsee(enabled: Boolean) = change(Feature.DSEE, listOf(bytes(0xe8, 1, if (enabled) 1 else 0))) { it.dsee == enabled }
    suspend fun setSpeak(enabled: Boolean) = change(Feature.SPEAK, commands.speakWrites(enabled)) { it.speak == enabled }
    suspend fun setAdaptive(enabled: Boolean) = change(Feature.ADAPTIVE, listOf(bytes(0xf8, 0x0a, if (enabled) 0 else 1))) { it.adaptive == enabled }
    suspend fun setAutoOff(value: AutoPowerOff) {
        require(value in state.value.autoOffOptions) { "This power-off option has not been advertised by the headphones" }
        val timer = if (value.first <= 4) value.first else lastAutoOffTimer
        change(Feature.AUTO_OFF, listOf(bytes(0x28, 5, value.first, timer))) { it.autoOff == value }
    }
    private fun record(stage: ControlStage, startedNanos: Long) {
        runCatching { timing.record(stage, (System.nanoTime() - startedNanos).coerceAtLeast(0)) }
    }
}
