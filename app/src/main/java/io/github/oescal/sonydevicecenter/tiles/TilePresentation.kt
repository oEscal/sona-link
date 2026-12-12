package io.github.oescal.sonydevicecenter.tiles

import io.github.oescal.sony.protocol.Feature
import io.github.oescal.sonydevicecenter.data.*

internal enum class TileStatus { ACTIVE, INACTIVE, UNAVAILABLE }
internal data class TilePresentation(val subtitle: String, val status: TileStatus)

internal fun HeadphoneToggle.presentation(state: AppState): TilePresentation {
    val connected = state.connection == Connection.CONNECTED
    val supported = if (noise != null) state.headphone.noise != null else listening in state.headphone.listeningModes
    val live = connected && state.access == Access.READY && supported && if (noise != null) Feature.NOISE !in state.headphone.unavailable
        else state.headphone.listeningAvailable
    val saved = if (noise != null) state.savedNoise else state.savedListening
    val savedOn = saved == (noise?.label ?: listening?.label)
    // Never cache STATE_UNAVAILABLE for an in-flight command or a failed GET.
    // The controller serializes taps and refreshes the group before a SET.
    val unsupported = connected && listening != null && state.headphone.listeningFeatures != null && !supported
    val group = if (noise != null) ModeUpdate.NOISE else ModeUpdate.LISTENING
    val updating = state.pending != null && !state.tileConfirmed &&
        (state.modeUpdate == group || state.modeUpdate == ModeUpdate.BOTH)
    val missing = if (noise != null) state.headphone.noise == null && Feature.NOISE !in state.headphone.unavailable
        else !state.headphone.listeningAvailable && Feature.BGM !in state.headphone.unavailable && Feature.CINEMA !in state.headphone.unavailable
    val cached = (!connected || missing) && saved != null && state.access == Access.READY
    val subtitle = when {
        updating -> "Updating…"
        state.access == Access.PERMISSION -> "Set up in app"
        state.access == Access.BLUETOOTH_OFF -> "Bluetooth is off"
        state.access == Access.UNSUPPORTED -> "Bluetooth unavailable"
        unsupported -> "Not supported"
        live -> if (active(state.headphone)) "On" else "Off"
        cached -> "Saved · ${if (savedOn) "On" else "Off"}"
        connected -> "Tap to check"
        else -> "Tap to connect"
    }
    return TilePresentation(subtitle, when {
        state.access == Access.UNSUPPORTED || unsupported -> TileStatus.UNAVAILABLE
        updating -> TileStatus.INACTIVE
        live && active(state.headphone) -> TileStatus.ACTIVE
        cached && savedOn -> TileStatus.ACTIVE
        else -> TileStatus.INACTIVE
    })
}
