package io.github.oescal.sonydevicecenter.data

import io.github.oescal.sony.protocol.*

enum class HeadphoneToggle(val label: String, val noise: NoiseMode? = null, val listening: ListeningMode? = null) {
    NOISE_CANCELLING("Noise cancelling", noise = NoiseMode.ANC),
    AMBIENT("Ambient", noise = NoiseMode.AMBIENT),
    BACKGROUND_MUSIC("Background music", listening = ListeningMode.BACKGROUND),
    CINEMA("Cinema", listening = ListeningMode.CINEMA);

    val section: String get() = if (noise != null) "noise" else "listening"
    fun active(state: HeadphoneState): Boolean = if (noise != null) state.noise?.mode == noise
        else state.listeningMode == listening
}
