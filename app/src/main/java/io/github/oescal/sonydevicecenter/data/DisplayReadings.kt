package io.github.oescal.sonydevicecenter.data

import io.github.oescal.sony.protocol.HeadphoneState

/** Presentation only. Never fuse two incomplete listening groups into a new mode. */
internal fun HeadphoneState.withPrevious(old: HeadphoneState): HeadphoneState {
    val savedMode = !listeningAvailable && old.listeningAvailable
    return copy(
        model = model.ifBlank { old.model }, firmware = firmware ?: old.firmware,
        battery = battery ?: old.battery, noise = noise ?: old.noise,
        equalizer = equalizer ?: old.equalizer, presets = presets.ifEmpty { old.presets },
        hosts = hosts ?: old.hosts, autoOff = autoOff ?: old.autoOff,
        autoOffOptions = autoOffOptions.ifEmpty { old.autoOffOptions },
        adaptive = adaptive ?: old.adaptive, dsee = dsee ?: old.dsee, speak = speak ?: old.speak,
        listeningFeatures = if (savedMode) old.listeningFeatures else listeningFeatures,
        bgm = if (savedMode) old.bgm else bgm, cinema = if (savedMode) old.cinema else cinema,
        room = if (savedMode) old.room else room,
        powerOffSupported = powerOffSupported || old.powerOffSupported
    )
}
