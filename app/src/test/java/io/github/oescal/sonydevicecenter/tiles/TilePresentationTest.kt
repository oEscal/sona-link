package io.github.oescal.sonydevicecenter.tiles

import io.github.oescal.sony.protocol.*
import io.github.oescal.sonydevicecenter.data.*
import org.junit.Assert.*
import org.junit.Test

class TilePresentationTest {
    private val connected = AppState(access = Access.READY, connection = Connection.CONNECTED)
    @Test fun noiseTilesAreMutuallyExclusiveAndOffDeactivatesBoth() {
        for (mode in NoiseMode.entries) {
            val state = connected.copy(headphone = HeadphoneState(noise = Noise(mode, 17)))
            assertEquals(mode == NoiseMode.ANC, HeadphoneToggle.NOISE_CANCELLING.presentation(state).status == TileStatus.ACTIVE)
            assertEquals(mode == NoiseMode.AMBIENT, HeadphoneToggle.AMBIENT.presentation(state).status == TileStatus.ACTIVE)
        }
    }
    @Test fun listeningTilesAreMutuallyExclusiveAndStandardDeactivatesBoth() {
        for (mode in ListeningMode.entries) {
            val state = connected.copy(headphone = HeadphoneState(bgm = mode == ListeningMode.BACKGROUND, cinema = mode == ListeningMode.CINEMA))
            assertEquals(mode == ListeningMode.BACKGROUND, HeadphoneToggle.BACKGROUND_MUSIC.presentation(state).status == TileStatus.ACTIVE)
            assertEquals(mode == ListeningMode.CINEMA, HeadphoneToggle.CINEMA.presentation(state).status == TileStatus.ACTIVE)
        }
    }
    @Test fun cachedValuesRemainClearlyLabelledAndKeepTheOppositeTileOff() {
        val saved = AppState(access = Access.READY, savedNoise = "Ambient", savedListening = "Cinema")
        assertEquals(TilePresentation("Saved · On", TileStatus.ACTIVE), HeadphoneToggle.AMBIENT.presentation(saved))
        assertEquals(TilePresentation("Saved · Off", TileStatus.INACTIVE), HeadphoneToggle.NOISE_CANCELLING.presentation(saved))
        assertEquals(TilePresentation("Saved · On", TileStatus.ACTIVE), HeadphoneToggle.CINEMA.presentation(saved))
        assertEquals(TilePresentation("Saved · Off", TileStatus.INACTIVE), HeadphoneToggle.BACKGROUND_MUSIC.presentation(saved))
    }
    @Test fun independentModesStayHighlightedDuringOtherChanges() {
        val both = connected.copy(headphone = HeadphoneState(noise = Noise(NoiseMode.ANC, 10), bgm = false, cinema = true),
            pending = "Updating", modeUpdate = ModeUpdate.NOISE)
        assertEquals(TileStatus.ACTIVE, HeadphoneToggle.CINEMA.presentation(both).status)
        assertEquals(TileStatus.ACTIVE, HeadphoneToggle.NOISE_CANCELLING.presentation(both.copy(modeUpdate = ModeUpdate.LISTENING)).status)
        val partial = both.copy(headphone = both.headphone.copy(bgm=null, cinema=null), savedListening="Cinema")
        assertEquals(TilePresentation("Saved · On", TileStatus.ACTIVE), HeadphoneToggle.CINEMA.presentation(partial))
    }

    @Test fun cinemaColorsOnlyAfterReadbackEvenWhileSaving() {
        val pending = connected.copy(headphone = HeadphoneState(bgm = false, cinema = true), pending = "Updating cinema")
        assertEquals(TileStatus.INACTIVE, HeadphoneToggle.CINEMA.presentation(pending).status)
        val saving = pending.copy(tileConfirmed = true)
        assertEquals(TilePresentation("On", TileStatus.ACTIVE), HeadphoneToggle.CINEMA.presentation(saving))
        assertEquals(TileStatus.INACTIVE, HeadphoneToggle.BACKGROUND_MUSIC.presentation(saving).status)
    }
    @Test fun pendingUnsupportedAndFailedReadbackCannotLookActive() {
        val live = connected.copy(headphone = HeadphoneState(noise = Noise(NoiseMode.ANC, 10), bgm = true, cinema = null))
        assertEquals(TileStatus.INACTIVE, HeadphoneToggle.CINEMA.presentation(live).status)
        assertEquals(TileStatus.UNAVAILABLE, HeadphoneToggle.CINEMA.presentation(live.copy(
            headphone = HeadphoneState(listeningFeatures = emptySet()))).status)
        assertEquals(TileStatus.INACTIVE, HeadphoneToggle.NOISE_CANCELLING.presentation(live.copy(pending = "Updating")).status)
        assertEquals(TileStatus.INACTIVE, HeadphoneToggle.NOISE_CANCELLING.presentation(live.copy(
            headphone = live.headphone.copy(unavailable = mapOf(Feature.NOISE to "Timed out")))).status)
        assertEquals("Bluetooth is off", HeadphoneToggle.AMBIENT.presentation(AppState(access = Access.BLUETOOTH_OFF)).subtitle)
    }
}
