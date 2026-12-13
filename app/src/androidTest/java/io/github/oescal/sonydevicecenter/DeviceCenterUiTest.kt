package io.github.oescal.sonydevicecenter

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import io.github.oescal.sony.protocol.*
import io.github.oescal.sonydevicecenter.data.*
import io.github.oescal.sonydevicecenter.ui.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class DeviceCenterUiTest {
    @get:Rule val compose = createComposeRule()
    private val connected = AppState(access = Access.READY, connection = Connection.CONNECTED,
        selected = PairedHeadphone("11:22:33:44:55:66", "WH-1000XM6"),
        headphone = HeadphoneState(model = "WH-1000XM6", firmware = "3.1.5", battery = Battery(main = 82),
            noise = Noise(NoiseMode.ANC, 10), bgm = false, cinema = false,
            equalizer = Equalizer(0xa0, List(10) { listOf(1, 2, 1, 0, -1)[it % 5] }, true),
            presets = listOf(Preset(0, "Off"), Preset(0xa0, "Custom")), dsee = true, speak = false,
            autoOff = AutoPowerOff.WHEN_REMOVED, autoOffOptions = listOf(AutoPowerOff.NEVER, AutoPowerOff.WHEN_REMOVED)))

    private fun expand(title: String) {
        val tag = "section-$title"
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasTestTag(tag))
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun connectionSetupExplainsNearbyDevicesPermission() {
        compose.setContent { DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(AppState(), {}) } }
        compose.onNodeWithText("Allow Nearby devices").assertIsDisplayed()
        compose.onNodeWithText("Choose headphones").assertDoesNotExist()
        capture("permission-light")
    }
    @Test fun connectedListeningSelectorDispatchesCinema() {
        var action: UiAction? = null
        compose.setContent { DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(connected, { action = it }) } }
        expand("Listening mode")
        compose.onNodeWithText("Cinema").performScrollTo().performClick()
        compose.runOnIdle { check(action == UiAction.Listening(ListeningMode.CINEMA)) }
        capture("connected-light")
    }
    @Test fun backgroundRoomSelectorAndEqLockAreVisible() {
        val state = connected.copy(headphone = connected.headphone.copy(bgm = true))
        compose.setContent { DeviceCenterTheme(dark = true, dynamic = false) { DeviceCenterScreen(state, {}) } }
        expand("Listening mode")
        compose.onNodeWithText("Café").performScrollTo().assertIsDisplayed()
        capture("background-dark")
        expand("Equalizer")
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("Edit bands"))
        compose.onNodeWithText("Edit bands").assertIsNotEnabled()
        compose.onNodeWithText("Switch to Standard to adjust the equalizer.").performScrollTo().assertIsDisplayed()
        capture("equalizer-locked-dark")
    }
    @Test fun largeTextAndPendingStateRemainAccessible() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2.5f, 1.8f)) {
                DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(connected.copy(pending = "Updating listening mode"), {}) }
            }
        }
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("Updating listening mode…"))
        compose.onNodeWithText("Updating listening mode…").assertIsDisplayed()
        expand("Listening mode")
        compose.onNodeWithText("Cinema").performScrollTo().assertIsNotEnabled()
        capture("large-text-pending")
    }
    @Test fun bandEditingExposesTenLabelledSliders() {
        compose.setContent { DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(connected, {}) } }
        expand("Equalizer")
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("Edit bands"))
        compose.onNodeWithText("Edit bands").performClick()
        compose.onNodeWithContentDescription("31 Hz").performScrollTo().assertExists()
        compose.onNodeWithContentDescription("16k Hz").performScrollTo().assertExists()
        capture("equalizer-editor")
    }
    private fun capture(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val file = File(instrumentation.targetContext.getExternalFilesDir(null), "$name.png")
        val bitmap = instrumentation.uiAutomation.takeScreenshot()
        try { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        finally { bitmap.recycle() }
    }
}
