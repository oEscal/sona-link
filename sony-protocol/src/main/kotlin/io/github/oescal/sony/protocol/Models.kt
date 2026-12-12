package io.github.oescal.sony.protocol

enum class Generation(val service: String) {
    V1("96cc203e-5068-46ad-b32d-e316f5e069ba"),
    V2("956c7b26-d49a-4ba8-b03f-b17d393cb6e2")
}

data class Profile(val model: String, val generation: Generation, val tenBand: Boolean = false,
                   val noiseType: Int = 0x17, val earbuds: Boolean = false) {
    companion object {
        private val profiles = listOf(
            Profile("WH-1000XM6", Generation.V2, true, 0x19),
            Profile("WH-1000XM5", Generation.V2),
            Profile("WH-1000XM4", Generation.V1),
            Profile("WH-1000XM3", Generation.V1),
            Profile("WF-1000XM4", Generation.V2, noiseType = 0x15, earbuds = true),
            Profile("WF-1000XM5", Generation.V2, earbuds = true),
            Profile("WF-1000XM6", Generation.V2, earbuds = true),
            Profile("WH-CH720N", Generation.V2), Profile("WH-ULT900N", Generation.V2),
            Profile("ULT WEAR", Generation.V2), Profile("LinkBuds S", Generation.V2, earbuds = true),
            Profile("WF-LS900N", Generation.V2, earbuds = true)
        )
        fun named(name: String): Profile? = profiles.firstOrNull {
            name.uppercase().replace("-", "").contains(it.model.uppercase().replace("-", ""))
        }
        fun select(name: String, services: Set<String>): Profile {
            val known = named(name)
            val advertised = services.map { it.lowercase() }.toSet()
            // A known model never changes generation because an unrelated service is present.
            if (known != null) return known
            val generation = Generation.entries.firstOrNull { it.service in advertised }
                ?: error("No supported Sony control service. Select a supported headset and try again.")
            return Profile(name, generation)
        }
    }
}

enum class NoiseMode(val label: String) { ANC("Noise cancelling"), AMBIENT("Ambient"), OFF("Off") }
enum class ListeningMode(val label: String) { STANDARD("Standard"), BACKGROUND("Background music"), CINEMA("Cinema") }
enum class Room(val label: String) { MY_ROOM("My Room"), LIVING_ROOM("Living Room"), CAFE("Café") }
enum class Feature { BATTERY, NOISE, EQ, DSEE, SPEAK, ADAPTIVE, AUTO_OFF, BGM, CINEMA, DEVICES }
data class ConnectedHost(val address: String, val name: String, val slot: Int,
                         val deviceClass: Int = 0xffffff, val playback: Boolean = false) {
    val connected: Boolean get() = slot > 0
}
enum class AutoPowerOff(val label: String, val first: Int, val second: Int) {
    NEVER("Never", 0x11, 0), FIVE_MIN("5 minutes", 0, 0), FIFTEEN_MIN("15 minutes", 4, 4), THIRTY_MIN("30 minutes", 1, 1),
    ONE_HOUR("1 hour", 2, 2), THREE_HOURS("3 hours", 3, 3), WHEN_REMOVED("When taken off", 0x10, 0)
}
data class Battery(val main: Int? = null, val left: Int? = null, val right: Int? = null, val case: Int? = null)
data class Noise(val mode: NoiseMode, val level: Int, val voice: Boolean = false,
                 val wind: Int? = null, val adaptation: List<Int> = emptyList())
data class Preset(val id: Int, val name: String)
data class Equalizer(val preset: Int, val bands: List<Int>, val tenBand: Boolean,
                     val clearBass: Int = 0) {
    val range: IntRange get() = if (tenBand) -6..6 else -10..10
    val labels: List<String> get() = if (tenBand) listOf("31", "63", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
                                   else listOf("400", "1k", "2.5k", "6.3k", "16k")
}
data class HeadphoneState(
    val model: String = "", val firmware: String? = null, val battery: Battery? = null,
    val noise: Noise? = null, val equalizer: Equalizer? = null,
    val presets: List<Preset> = emptyList(), val dsee: Boolean? = null,
    val speak: Boolean? = null, val adaptive: Boolean? = null, val autoOff: AutoPowerOff? = null,
    val autoOffOptions: List<AutoPowerOff> = emptyList(),
    val bgm: Boolean? = null, val cinema: Boolean? = null, val room: Room = Room.LIVING_ROOM,
    val hosts: List<ConnectedHost>? = null,
    val unavailable: Map<Feature, String> = emptyMap(),
    /** Features that the device advertised (or that must be treated as possible when discovery failed). */
    val listeningFeatures: Set<Feature>? = null,
    /** Wall-clock time of the last valid device value, independent of UI or publication updates. */
    val observedAt: Long = 0,
    val batteryObservedAt: Long = 0,
    val noiseObservedAt: Long = 0,
    val listeningObservedAt: Long = 0,
    val devicesObservedAt: Long = 0,
    val powerOffSupported: Boolean = false, val pairing: Boolean? = null
) {
    private val requiredListeningFeatures: Set<Feature>
        get() = listeningFeatures ?: buildSet {
            if (bgm != null || Feature.BGM in unavailable) add(Feature.BGM)
            if (cinema != null || Feature.CINEMA in unavailable) add(Feature.CINEMA)
        }
    val listeningMode: ListeningMode? get() = when {
        requiredListeningFeatures.isEmpty() -> null
        requiredListeningFeatures.any { it in unavailable || when (it) {
            Feature.BGM -> bgm == null
            Feature.CINEMA -> cinema == null
            else -> true
        } } -> null
        bgm == true && cinema == true -> null
        bgm == true -> ListeningMode.BACKGROUND
        cinema == true -> ListeningMode.CINEMA
        else -> ListeningMode.STANDARD
    }
    val listeningModes: List<ListeningMode> get() = buildList {
        val features = requiredListeningFeatures
        if (features.isNotEmpty()) add(ListeningMode.STANDARD)
        if (Feature.BGM in features) add(ListeningMode.BACKGROUND)
        if (Feature.CINEMA in features) add(ListeningMode.CINEMA)
    }
    val listeningAvailable: Boolean get() = listeningMode != null
}

internal fun bytes(vararg values: Int): ByteArray = values.map(Int::toByte).toByteArray()
internal fun Byte.u(): Int = toInt() and 0xff
