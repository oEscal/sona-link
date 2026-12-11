package io.github.oescal.sonydevicecenter.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.oescal.sony.protocol.*
import io.github.oescal.sonydevicecenter.data.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiRenderTest {
    @get:Rule val compose = createComposeRule()
    private val connected = AppState(access = Access.READY, connection = Connection.CONNECTED,
        selected = PairedHeadphone("11:22:33:44:55:66", "WH-1000XM6"),
        headphone = HeadphoneState(model = "WH-1000XM6", firmware = "3.1.5", battery = Battery(main = 82),
            noise = Noise(NoiseMode.ANC, 10), bgm = false, cinema = false,
            equalizer = Equalizer(0xa0, List(10) { listOf(1, 2, 1, 0, -1)[it % 5] }, true),
            presets = listOf(Preset(0, "Off"), Preset(0xa0, "Custom")), dsee = true, speak = false))

    @Test fun permissionScreenRenders() {
        compose.setContent { DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(AppState(), {}) } }
        compose.onNodeWithText("Allow Nearby devices").assertIsDisplayed()
        save("setup-light")
    }
    @Test fun connectedListeningControlDispatchesAction() {
        var action: UiAction? = null
        compose.setContent { DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(connected, { action = it }) } }
        compose.onNodeWithText("Cinema").performScrollTo().performClick()
        compose.runOnIdle { check(action == UiAction.Listening(ListeningMode.CINEMA)) }
        save("connected-light")
    }
    @Test fun backgroundLocksEqualizerInDarkTheme() {
        compose.setContent { DeviceCenterTheme(dark = true, dynamic = false) { DeviceCenterScreen(connected.copy(headphone = connected.headphone.copy(bgm = true)), {}) } }
        compose.onNodeWithText("Café").performScrollTo().assertIsDisplayed()
        save("background-dark")
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("Edit bands"))
        compose.onNodeWithText("Edit bands").assertIsNotEnabled()
        save("locked-eq-dark")
    }
    @Test fun equalizerEditorRendersTenAccessibleBands() {
        compose.setContent { DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(connected, {}) } }
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("Edit bands"))
        compose.onNodeWithText("Edit bands").performClick()
        compose.onNodeWithContentDescription("31 Hz").performScrollTo().assertExists()
        save("equalizer-editor-light")
        compose.onNodeWithContentDescription("16k Hz").performScrollTo().assertExists()
    }
    @Test @Config(qualifiers = "w1000dp-h800dp-land-xhdpi") fun expandedLayoutRenders() {
        compose.setContent { DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(connected, {}) } }
        compose.onNodeWithText("Cinema").assertIsDisplayed()
        compose.onNodeWithText("Noise cancelling").assertIsDisplayed()
        save("expanded-light")
    }
    @Test fun largeTextAndPendingControlsRemainAccessible() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.8f)) {
                DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(connected.copy(pending = "Updating listening mode"), {}) }
            }
        }
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("Updating listening mode…"))
        compose.onNodeWithText("Updating listening mode…").assertIsDisplayed()
        save("large-text-pending")
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("Cinema"))
        compose.onNodeWithText("Cinema").assertIsNotEnabled()
    }
    @Test fun disconnectHasItsOwnFilledColorInDarkTheme() {
        var action: UiAction? = null
        compose.setContent { DeviceCenterTheme(dark = true, dynamic = false) { DeviceCenterScreen(connected, { action = it }) } }
        compose.onNodeWithText("Disconnect").assertIsDisplayed()
        save("disconnect-dark")
        compose.onNodeWithText("Disconnect").performClick()
        compose.runOnIdle { check(action == UiAction.Disconnect) }
    }
    @Test fun connectedHostsExposeConnectionAndPlaybackActions() {
        var action: UiAction? = null
        val hosts = listOf(ConnectedHost("AA:BB:CC:DD:EE:01", "My phone", 1, playback = true),
            ConnectedHost("AA:BB:CC:DD:EE:02", "Work laptop", 2))
        compose.setContent { DeviceCenterTheme(dark = true, dynamic = false) {
            DeviceCenterScreen(connected.copy(headphone = connected.headphone.copy(hosts = hosts)), { action = it })
        } }
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("Connected devices"))
        compose.onNodeWithContentDescription("Work laptop").performScrollTo().assertIsOn().performClick()
        compose.runOnIdle { check(action == UiAction.HostConnection(hosts[1].address, false)) }
        compose.onNodeWithContentDescription("Use Work laptop for audio").performScrollTo().performClick()
        compose.runOnIdle { check(action == UiAction.PlaybackHost(hosts[1].address)) }
        save("connected-devices-dark")
    }
    @Test fun allFourTileAddButtonsDispatchTheirOwnTile() {
        var action: UiAction? = null
        compose.setContent { DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(connected, { action = it }) } }
        for (toggle in HeadphoneToggle.entries) {
            val label = "Add ${toggle.label.lowercase()} tile"
            compose.onNodeWithTag("controls-grid").performScrollToNode(hasText(label))
            compose.onNodeWithText(label).performScrollTo().performClick()
            compose.runOnIdle { check(action == UiAction.AddTile(toggle)) }
        }
        save("four-tiles-light")
    }
    private fun save(name: String) {
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage()
        val bitmap = image.asAndroidBitmap()
        val directory = File("build/ui-previews").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
