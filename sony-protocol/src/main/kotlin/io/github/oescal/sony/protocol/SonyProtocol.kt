package io.github.oescal.sony.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

class SonyProtocol(val session: SonySession, val profile: Profile, private var ambientLevel: Int = 10) {
    val commands = Commands(profile)
    private val _state = MutableStateFlow(HeadphoneState(model = profile.model))
    val state = _state.asStateFlow()
    private var functions: Set<Int>? = null
    private var lastAutoOffTimer: Int = 0
    private val confirmed = ConcurrentHashMap.newKeySet<Feature>()
    private val peripheral = PeripheralCommands()
    private var table2Supported = false
    init {
        session.onPayload = ::accept
        session.onFrame = { frame ->
            if (frame.type == 14 && table2Supported) runCatching { acceptDevices(frame.payload) }
        }
    }

    suspend fun initialize() {
        if (commands.v2) {
            val info = query(0x00, 0, 0x01)
            require(info.size >= 8 && info[6].u() == 0) { "Unsupported Sony protocol response" }
            table2Supported = info[7].u() == 0
            optional {
                val p = query(6, 0, 7)
                require(p.size >= 3 && p.size >= 3 + p[2].u() * 2)
                functions = (0 until p[2].u()).map { p[3 + it * 2].u() }.toSet()
            }
            if (functions?.contains(0x6d) == true) commands.noiseType = 0x19
        }
        optional {
            val model = readString(query(4, 1, 5))
            if (model.isNotBlank()) {
                val detected = Profile.named(model)
                require(detected == null || detected.generation == profile.generation)
                if (detected?.tenBand == true) commands.eqType = 4
                if (detected != null && detected.noiseType != 0x17) commands.noiseType = detected.noiseType
                _state.update { it.copy(model = model) }
            }
        }
        optional { _state.update { it.copy(firmware = readString(query(4, 2, 5))) } }
        refresh()
        if (state.value.equalizer != null) optional {
            val p = session.request(bytes(0x50, commands.eqType, 1), 0x51, commands.eqType)
            val presets = commands.decodePresets(p)
            if (presets.isNotEmpty()) _state.update { it.copy(presets = presets) }
        }
        require(confirmed.isNotEmpty()) { "The headset did not answer supported control requests. Another app may hold its control connection." }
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
        for (feature in Feature.entries) if (candidate(feature)) readFeature(feature)
    }
    suspend fun refreshModes() {
        for (feature in listOf(Feature.NOISE, Feature.BGM, Feature.CINEMA)) {
            if (candidate(feature)) readFeature(feature)
        }
    }
    private suspend fun readFeature(feature: Feature) {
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
                    try { session.request(commands.eqGet(), 0x57, commands.eqType).also(::acceptChecked) }
                    catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        if (e is CancellationException && e !is TimeoutCancellationException) throw e
                        if (!commands.v2 || commands.eqType != 4 || feature in confirmed) throw e
                        commands.eqType = 0
                        try { session.request(commands.eqGet(), 0x57, 0).also(::acceptChecked) }
                        catch (fallback: Exception) { commands.eqType = 4; throw fallback }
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
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            _state.update { it.copy(unavailable = it.unavailable + (feature to "Headphones did not return this setting. Try refreshing.")) }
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
        _state.update { it.copy(hosts = hosts, unavailable = it.unavailable - Feature.DEVICES) }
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
        try {
            val reply = session.request(write, 0x3d, if (connected == null) 1 else peripheral.listType, dataType = 14) {
                peripheral.matchesResult(it, host.address, connected)
            }
            peripheral.checkResult(reply, connected)
            // Connecting an idle host can take several seconds after IN_PROGRESS.
            // Poll only the list; never resend the connection command.
            repeat(20) {
                delay(500)
                readFeature(Feature.DEVICES)
                val actual = state.value.hosts?.firstOrNull { it.address == host.address }
                if (Feature.DEVICES !in state.value.unavailable && actual != null &&
                    (if (connected == null) actual.playback else actual.connected == connected)) return
            }
            error("The device connection could not be confirmed. Current devices have been refreshed.")
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            readFeature(Feature.DEVICES)
            throw e
        }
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
                val eq = commands.decodeEq(p)
                _state.update { old ->
                    val presets = if (old.presets.isNotEmpty()) old.presets else {
                        val ids = if (eq.tenBand) listOf(0, 0xa0) else listOf(0) + (0x10..0x17) + 0xa0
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
            confirmed.add(feature)
            _state.update { it.copy(unavailable = it.unavailable - feature) }
        }
    }

    private suspend fun change(feature: Feature, writes: List<ByteArray>, matches: (HeadphoneState) -> Boolean) {
        require(feature in confirmed) { "This control has not been confirmed by the headphones" }
        check(feature !in state.value.unavailable) { "Refresh this setting before changing it" }
        try {
            for (write in writes) session.send(write)
            // Some DSP operations take time. Poll only GETs; never replay SETs after uncertainty.
            repeat(3) {
                delay(120)
                readFeature(feature)
                if (feature !in state.value.unavailable && matches(state.value)) return
            }
            error("The headphones did not accept the change. Their current setting has been restored.")
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            readFeature(feature)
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
        check(state.value.listeningMode in listOf(null, ListeningMode.STANDARD)) { "Switch to Standard to adjust EQ" }
        change(Feature.EQ, listOf(commands.eqSet(eq))) {
            it.equalizer?.bands == eq.bands && (eq.tenBand || it.equalizer.clearBass == eq.clearBass)
        }
    }
    suspend fun setPreset(id: Int) {
        check(state.value.listeningMode in listOf(null, ListeningMode.STANDARD)) { "Switch to Standard to adjust EQ" }
        require(state.value.presets.any { it.id == id })
        val eq = state.value.equalizer ?: error("Equalizer is unavailable")
        val write = if (id == 0xa0) commands.eqSet(eq) else commands.presetSet(id)
        change(Feature.EQ, listOf(write)) { it.equalizer?.preset == id }
    }
    suspend fun setListening(mode: ListeningMode, room: Room = state.value.room) {
        require(mode in state.value.listeningModes)
        val before = state.value
        val features = buildList { if (before.bgm != null) add(Feature.BGM); if (before.cinema != null) add(Feature.CINEMA) }
        require(features.none { it in before.unavailable }) { "Refresh listening mode before changing it" }
        try {
            for (write in commands.listeningWrites(mode, room, before.bgm != null, before.cinema != null)) session.send(write)
            repeat(3) {
                delay(150)
                for (feature in features) readFeature(feature)
                val now = state.value
                if (features.none { it in now.unavailable } && now.listeningMode == mode &&
                    (mode != ListeningMode.BACKGROUND || now.room == room) && !(now.bgm == true && now.cinema == true)) return
            }
            error("The headphones did not accept the listening mode. Current settings have been refreshed.")
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            for (feature in features) readFeature(feature)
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
}
