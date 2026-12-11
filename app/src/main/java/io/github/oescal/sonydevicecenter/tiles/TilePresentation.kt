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
    val unavailable = state.pending != null || state.access == Access.UNSUPPORTED || (connected && (!supported || !live))
    val subtitle = when {
        state.pending != null -> "Updating…"
        state.access == Access.PERMISSION -> "Set up in app"
        state.access == Access.BLUETOOTH_OFF -> "Bluetooth is off"
        state.access == Access.UNSUPPORTED -> "Bluetooth unavailable"
        connected && !supported -> "Not supported"
        connected && !live -> "Refresh in app"
        live -> if (active(state.headphone)) "On" else "Off"
        saved != null -> "Saved · ${if (savedOn) "On" else "Off"}"
        else -> "Tap to connect"
    }
    return TilePresentation(subtitle, when {
        unavailable -> TileStatus.UNAVAILABLE
        live && active(state.headphone) -> TileStatus.ACTIVE
        !connected && savedOn && state.access == Access.READY -> TileStatus.ACTIVE
        else -> TileStatus.INACTIVE
    })
}
