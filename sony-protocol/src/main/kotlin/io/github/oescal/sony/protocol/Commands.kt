package io.github.oescal.sony.protocol

/** Wire layouts ported from Sony Device Center/SonyHub. See THIRD_PARTY_NOTICES.md. */
class Commands(val profile: Profile) {
    val v2 get() = profile.generation == Generation.V2
    var noiseType: Int = if (v2) profile.noiseType else 2
    var eqType: Int = if (!v2) 1 else if (profile.tenBand) 4 else 0
    var bgmType: Int = 9
    fun batteryGet(type: Int = 0) = bytes(if (v2) 0x22 else 0x10, type)
    fun noiseGet() = bytes(0x66, noiseType)
    fun eqGet() = bytes(0x56, eqType)

    fun decodeNoise(p: ByteArray): Noise {
        require(p.size >= 2 && p[1].u() == noiseType)
        if (!v2) {
            require(p.size == 8 && p[7].u() <= 20)
            val mode = if (p[2].u() == 0) NoiseMode.OFF else if (p[4].u() == 0) NoiseMode.AMBIENT else NoiseMode.ANC
            return Noise(mode, p[7].u(), p[6].u() == 1)
        }
        val wind = noiseType == 0x15
        val level = if (wind) 7 else 6
        require(p.size >= level + 1 && p[2].u() == 1) { "Noise control is still changing" }
        require(p[3].u() in 0..1 && p[4].u() in 0..1 && p[level].u() <= 20)
        if (noiseType == 0x19) require(p.size >= 9)
        val mode = if (p[3].u() == 0) NoiseMode.OFF else if (p[4].u() == 1) NoiseMode.AMBIENT else NoiseMode.ANC
        return Noise(mode, p[level].u(), p[level - 1].u() == 1,
            if (wind) p[5].u() else null,
            if (noiseType == 0x19) p.drop(7).map { it.u() } else emptyList())
    }
    fun noiseSet(noise: Noise): ByteArray {
        val ambient = noise.mode == NoiseMode.AMBIENT
        val level = noise.level.coerceIn(1, 20)
        if (!v2) return bytes(0x68, 2, if (noise.mode == NoiseMode.OFF) 0 else 0x11,
            1, if (ambient || noise.mode == NoiseMode.OFF) 0 else 2, 1,
            if (noise.voice) 1 else 0, if (ambient) level else 0)
        // XM6 uses the standard SET path; its extra noise-adaptation values remain untouched.
        val base = bytes(0x68, if (noiseType == 0x19) 0x17 else noiseType, 1,
            if (noise.mode == NoiseMode.OFF) 0 else 1, if (ambient) 1 else 0,
            if (noise.voice) 1 else 0, level)
        return if (noiseType == 0x15) {
            require(noise.wind != null) { "Read the wind setting before changing noise control" }
            base.take(5).toByteArray() + noise.wind.toByte() + base.drop(5).toByteArray()
        } else base
    }
    fun decodeEq(p: ByteArray, tenBandModel: Boolean = profile.tenBand): Equalizer {
        require(p.size >= 4 && p[1].u() == eqType)
        val count = p[3].u()
        // A preset-only reply conveys the preset, never a flat or cached curve.
        if (v2 && tenBandModel && count == 0 && p.size == 4 && p[2].u() != 0xff)
            return Equalizer(p[2].u(), emptyList(), tenBand = true)
        require(count == 6 || count == 10) { "Unsupported equalizer layout ($count bands)" }
        require(p.size >= 4 + count)
        val ten = count == 10
        val offset = if (ten) 6 else 10
        val values = p.slice(4 until 4 + count).map { it.u() - offset }
        val range = if (ten) -6..6 else -10..10
        require(values.all { it in range })
        return Equalizer(p[2].u(), if (ten) values else values.drop(1), ten, if (ten) 0 else values[0])
    }
    fun eqSet(eq: Equalizer): ByteArray {
        require(eq.bands.size == if (eq.tenBand) 10 else 5)
        require(eq.bands.all { it in eq.range } && eq.clearBass in -10..10)
        val values = if (eq.tenBand) eq.bands.map { it + 6 } else (listOf(eq.clearBass) + eq.bands).map { it + 10 }
        return bytes(0x58, eqType, if (v2) 0xa0 else 0xff, values.size) + values.map(Int::toByte).toByteArray()
    }
    fun presetSet(preset: Int) = bytes(0x58, eqType, preset, 0)
    fun bgmSet(enabled: Boolean, room: Room) = bytes(0xe8, bgmType, if (enabled) 0 else 1, room.ordinal)
    fun cinemaSet(enabled: Boolean) = bytes(0xe8, 4, if (enabled) 0 else 1)
    fun listeningWrites(mode: ListeningMode, room: Room, hasBgm: Boolean, hasCinema: Boolean): List<ByteArray> {
        require(mode != ListeningMode.BACKGROUND || hasBgm)
        require(mode != ListeningMode.CINEMA || hasCinema)
        val bgm = if (hasBgm) bgmSet(mode == ListeningMode.BACKGROUND, room) else null
        val cinema = if (hasCinema) cinemaSet(mode == ListeningMode.CINEMA) else null
        return if (mode == ListeningMode.BACKGROUND) listOfNotNull(cinema, bgm) else listOfNotNull(bgm, cinema)
    }
    fun speakWrites(enabled: Boolean): List<ByteArray> = if (v2) listOf(bytes(0xf8, 0x0c, if (enabled) 0 else 1, 1))
        else buildList {
            if (enabled) add(bytes(0xfc, 5, 0, 0, 0, 1))
            add(bytes(0xf8, 5, 1, if (enabled) 1 else 0))
        }
    fun decodePresets(p: ByteArray): List<Preset> {
        require(p.size >= 5)
        var index = 5
        return List(p[4].u()) {
            require(index + 2 <= p.size)
            val id = p[index++].u()
            val size = p[index++].u()
            require(index + size <= p.size)
            val name = p.copyOfRange(index, index + size).toString(Charsets.UTF_8).trimEnd('\u0000')
            index += size
            Preset(id, name.ifBlank { presetName(id) })
        }.distinctBy { it.id }
    }
    companion object {
        fun presetName(id: Int) = when (id) {
            0 -> "Off"; 0x10 -> "Bright"; 0x11 -> "Excited"; 0x12 -> "Mellow"; 0x13 -> "Relaxed"
            0x14 -> "Vocal"; 0x15 -> "Treble boost"; 0x16 -> "Bass boost"; 0x17 -> "Speech"
            0x20 -> "Gaming"; 0x30 -> "Heavy"; 0x31 -> "Clear"; 0x32 -> "Hard"; 0x33 -> "Soft"
            0xa0 -> "Custom"; 0xa1 -> "Custom 1"; 0xa2 -> "Custom 2"
            else -> "Preset ${id.toString(16).uppercase()}"
        }
    }
}
