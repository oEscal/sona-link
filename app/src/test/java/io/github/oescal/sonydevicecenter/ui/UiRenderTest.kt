package io.github.oescal.sonydevicecenter.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.core.graphics.ColorUtils
import androidx.test.platform.app.InstrumentationRegistry
import io.github.oescal.sony.protocol.*
import io.github.oescal.sonydevicecenter.data.*
import io.github.oescal.sonydevicecenter.firmware.FirmwareStatus
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiRenderTest {
    @Test fun firmwareNoticeShowsDetailsAndDiscardKeepsCardAccessible() {
        val device = connected.copy(headphone = connected.headphone.copy(firmware = "3.0.0"))
        var firmware by mutableStateOf(FirmwareStatus(
            device.selected!!.address, "WH-1000XM6", "3.0.0",
            FirmwareRelease("WH-1000XM6", "3.1.5", java.time.LocalDate.of(2026, 6, 30)), notifications = true))
        val actions = mutableListOf<UiAction>()
        var loaded by mutableStateOf(false)
        compose.setContent { DeviceCenterTheme(dark = true, dynamic = false) {
            DeviceCenterScreen(device, {
                actions += it
                if (it is UiAction.DiscardFirmware) firmware = firmware.copy(dismissed = true)
            }, firmware = if (loaded) firmware else null)
        } }
        compose.onNodeWithText("Discard").assertDoesNotExist()
        compose.runOnIdle { loaded = true }
        compose.onNodeWithText("Firmware 3.1.5 available").assertIsDisplayed()
        save("firmware-banner")
        compose.onNodeWithText("View update").performClick()
        compose.onNodeWithText("Latest listed · 3.1.5").assertIsDisplayed()
        compose.onNodeWithText("Open Sound Connect").performClick()
        compose.onNodeWithText("Sony release notes").performClick()
        compose.onNodeWithText("Check for updates").performClick()
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.onNodeWithText("View update").assertDoesNotExist()
        toggleCard("Firmware")
        compose.onNodeWithText("Latest listed · 3.1.5").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Check for updates").performScrollTo().assertIsDisplayed()
        save("firmware-details")
        assertEquals(listOf(UiAction.SoundConnect, UiAction.ReleaseNotes("WH-1000XM6"), UiAction.CheckFirmware,
            UiAction.DiscardFirmware(firmware.copy(dismissed = false))), actions)
    }
    @get:Rule val compose = createComposeRule()
    private val connected = AppState(access = Access.READY, connection = Connection.CONNECTED,
        selected = PairedHeadphone("11:22:33:44:55:66", "WH-1000XM6"),
        headphone = HeadphoneState(model = "WH-1000XM6", firmware = "3.1.5", battery = Battery(main = 82),
            powerOffSupported = true, noise = Noise(NoiseMode.ANC, 10), bgm = false, cinema = false,
            equalizer = Equalizer(0xa0, List(10) { listOf(1, 2, 1, 0, -1)[it % 5] }, true),
            presets = listOf(Preset(0, "Off"), Preset(0xa0, "Custom")), dsee = true, speak = false))

    private fun toggleCard(title: String) {
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasTestTag("section-$title"))
        compose.onNodeWithTag("section-$title").performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun listeningRecoveryKeepsCardsStableAndQuiet() {
        var current by mutableStateOf(connected)
        compose.setContent { DeviceCenterTheme(dark = true, dynamic = false) { DeviceCenterScreen(current, {}) } }
        toggleCard("Listening mode")
        compose.runOnIdle {
            current = connected.copy(pending = "Updating listening mode", retained = connected.headphone,
                headphone = connected.headphone.copy(unavailable = mapOf(Feature.CINEMA to "Missing")))
        }
        compose.onNodeWithText("Cinema").assertIsNotEnabled()
        compose.onNodeWithText("Temporarily unavailable", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Pull down to reload", substring = true).assertDoesNotExist()
        compose.runOnIdle {
            current = connected.copy(connection = Connection.CONNECTING, pending = "Reconnecting",
                retained = connected.headphone, headphone = HeadphoneState())
        }
        compose.onNodeWithText("Choose headphones").assertDoesNotExist()
        compose.onNodeWithText("Cancel").assertDoesNotExist()
        compose.onNodeWithText("Cinema").assertIsDisplayed()
        save("quiet-reconnect")
        compose.runOnIdle { current = connected.copy(headphone = connected.headphone.copy(cinema = true)) }
        compose.onNodeWithText("Cinema").assertIsSelected().assertIsEnabled()
        compose.onNodeWithText("Reconnected", substring = true).assertDoesNotExist()
    }

    @Test fun pullToRefreshAndPowerOffConfirmation() {
        val actions = mutableListOf<UiAction>()
        compose.setContent { DeviceCenterTheme(dynamic=false) { DeviceCenterScreen(connected, actions::add) } }
        compose.onNodeWithTag("controls-grid").performTouchInput { swipeDown() }
        compose.onNodeWithContentDescription("Power off").performClick()
        compose.runOnIdle { assertEquals(listOf(UiAction.Refresh), actions) }
        compose.onNodeWithText("Turn off").performClick()
        compose.runOnIdle { assertEquals(listOf(UiAction.Refresh, UiAction.PowerOff), actions) }
    }

    @Test fun pairingNeedsConfirmationAndCanBeStopped() {
        val actions = mutableListOf<UiAction>()
        var h by mutableStateOf(connected.headphone.copy(hosts=emptyList(), pairing=false))
        compose.setContent { DeviceCenterTheme(dynamic=false) { DeviceCenterScreen(connected.copy(headphone=h), actions::add) } }
        toggleCard("Connected devices")
        compose.onNodeWithText("Pair new device").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(emptyList<UiAction>(), actions) }
        compose.onNodeWithText("Start pairing").performClick()
        compose.runOnIdle { h=h.copy(pairing=true) }
        compose.onNodeWithText("Stop pairing").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(UiAction.Pairing(true), UiAction.Pairing(false)), actions) }
    }

    @Test fun disconnectedControlsKeepTheirPlacesAndCannotWriteSavedValues() {
        val state = connected.copy(connection=Connection.DISCONNECTED, retained=connected.headphone, headphone=HeadphoneState())
        compose.setContent { DeviceCenterTheme(dynamic=false) { DeviceCenterScreen(state, {}) } }
        compose.onNodeWithText("Ambient").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Power off").assertIsNotEnabled()
        compose.onNodeWithText("Saved · Standard").assertExists()
        toggleCard("Connected devices")
        compose.onNodeWithText("Pair new device").assertIsNotEnabled()
    }

    @Test fun cardsCollapseIndependentlyAndKeepTheSelectedSummary() {
        compose.setContent { DeviceCenterTheme(dynamic=false) { DeviceCenterScreen(connected, {}) } }
        compose.onNodeWithText("Cinema").assertDoesNotExist()
        compose.onNodeWithText("Edit bands").assertDoesNotExist()
        toggleCard("Noise control")
        compose.onNodeWithText("Ambient").assertDoesNotExist()
        compose.onNodeWithText("Noise cancelling").assertExists()
        toggleCard("Listening mode")
        compose.onNodeWithText("Cinema").assertIsDisplayed()
        compose.onNodeWithText("Ambient").assertDoesNotExist()
        toggleCard("Listening mode")
        compose.onNodeWithText("Cinema").assertDoesNotExist()
        toggleCard("Noise control")
        compose.onNodeWithText("Ambient").assertIsDisplayed()
    }
    @Test fun missingXm6EqualizerOffersAReadAndPresetOnlyReplyHasNoInventedCurve() {
        var current by mutableStateOf(connected.copy(headphone=connected.headphone.copy(equalizer=null)))
        val actions=mutableListOf<UiAction>()
        compose.setContent { DeviceCenterTheme(dynamic=false) { DeviceCenterScreen(current,{actions+=it}) } }
        toggleCard("Equalizer")
        compose.onNodeWithText("Read equalizer").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf(UiAction.ReadEqualizer),actions)
            current=connected.copy(headphone=connected.headphone.copy(equalizer=Equalizer(0,emptyList(),true),
                presets=listOf(Preset(0,"Off"),Preset(0x31,"Clear"),Preset(0xa0,"Custom"))))
        }
        compose.onNodeWithText("Edit bands").assertDoesNotExist()
        compose.onNodeWithText("Choose").performScrollTo().performClick()
        compose.onNodeWithText("Custom").assertIsNotEnabled()
        compose.onNodeWithText("Clear").performClick()
        compose.runOnIdle { assertEquals(UiAction.Preset(0x31),actions.last()) }
    }

    @Test fun permissionScreenRenders() {
        compose.setContent { DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(AppState(), {}) } }
        compose.onNodeWithText("Allow Nearby devices").assertIsDisplayed()
        save("setup-light")
    }
    @Test fun connectedListeningControlDispatchesAction() {
        var action: UiAction? = null
        compose.setContent { DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(connected, { action = it }) } }
        toggleCard("Listening mode")
        compose.onNodeWithText("Cinema").performScrollTo().performClick()
        compose.runOnIdle { check(action == UiAction.Listening(ListeningMode.CINEMA)) }
        save("connected-light")
    }
    @Test fun controlsAnnounceSelectionAndWhySwitchesAreDisabled() {
        val state=connected.copy(pending="Updating DSEE Extreme")
        compose.setContent { DeviceCenterTheme(dynamic=false) { DeviceCenterScreen(state,{}) } }
        val mode=compose.onNodeWithText("Noise cancelling").fetchSemanticsNode().config
        assertEquals(Role.RadioButton,mode[SemanticsProperties.Role])
        assertEquals(true,mode[SemanticsProperties.Selected])
        toggleCard("Audio features")
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("DSEE Extreme"))
        val dsee=compose.onNodeWithContentDescription("DSEE Extreme").fetchSemanticsNode().config
        assertEquals("Another control update is in progress · On",dsee[SemanticsProperties.StateDescription])
    }
    @Test fun backgroundLocksEqualizerInDarkTheme() {
        compose.setContent { DeviceCenterTheme(dark = true, dynamic = false) { DeviceCenterScreen(connected.copy(headphone = connected.headphone.copy(bgm = true)), {}) } }
        toggleCard("Listening mode")
        compose.onNodeWithText("Café").performScrollTo().assertIsDisplayed()
        save("background-dark")
        toggleCard("Equalizer")
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("Edit bands"))
        compose.onNodeWithText("Edit bands").assertIsNotEnabled()
        save("locked-eq-dark")
    }
    @Test fun equalizerEditorRendersTenAccessibleBands() {
        compose.setContent { DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(connected, {}) } }
        toggleCard("Equalizer")
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("Edit bands"))
        compose.onNodeWithText("Edit bands").performScrollTo().performClick()
        compose.onNodeWithContentDescription("31 Hz").performScrollTo().assertExists()
        save("equalizer-editor-light")
        compose.onNodeWithContentDescription("16k Hz").performScrollTo().assertExists()
    }
    @Test @Config(qualifiers = "w1000dp-h800dp-land-xhdpi") fun expandedLayoutRenders() {
        compose.setContent { DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(connected, {}) } }
        toggleCard("Listening mode")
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
        toggleCard("Listening mode")
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("Cinema"))
        compose.onNodeWithText("Cinema").assertIsNotEnabled()
    }
    @Test fun immediateFailureWithoutAPendingFrameRestoresAmbientAndEq() {
        var current by mutableStateOf(connected.copy(headphone=connected.headphone.copy(noise=Noise(NoiseMode.AMBIENT,10))))
        val actions=mutableListOf<UiAction>()
        compose.setContent { DeviceCenterTheme(dynamic=false) { DeviceCenterScreen(current,{ actions+=it }) } }
        val ambient=compose.onNodeWithContentDescription("Ambient level").performScrollTo()
        ambient.performTouchInput { swipeRight() }
        compose.runOnIdle { current=current.copy(error="Headphones rejected this level.") }
        compose.onNodeWithText("Requested ambient level",substring=true).assertDoesNotExist()
        assertEquals(10f,ambient.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
        compose.runOnIdle { current=current.copy(error=null) }
        toggleCard("Equalizer")
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("Edit bands"))
        compose.onNodeWithText("Edit bands").performScrollTo().performClick()
        val slider=compose.onNodeWithContentDescription("31 Hz").performScrollTo()
        slider.performTouchInput { swipeRight() } // Busy admission can leave state entirely unchanged.
        compose.onNodeWithText("Requested 31 Hz",substring=true).assertDoesNotExist()
        assertEquals(1f,slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
        assertEquals(2,actions.size)
        assertEquals(0,(actions.last() as UiAction.Eq).band)
    }
    @Test fun ambientSliderKeepsRequestedValueVisibleWhenPendingStarts() {
        var current by mutableStateOf(connected.copy(headphone=connected.headphone.copy(noise=Noise(NoiseMode.AMBIENT,10))))
        val actions=mutableListOf<UiAction>()
        compose.setContent { DeviceCenterTheme(dynamic=false) { DeviceCenterScreen(current,{ actions+=it }) } }
        compose.onNodeWithContentDescription("Ambient level").performScrollTo().performTouchInput { swipeRight() }
        compose.runOnIdle {
            check(actions.size==1)
            check(actions.single() is UiAction.Noise)
            current=current.copy(pending="Updating noise control",sliderRequest=SliderRequest.Ambient((actions.single() as UiAction.Noise).level!!))
        }
        compose.onNodeWithText("Requested ambient level",substring=true).assertIsDisplayed()
        save("ambient-request-pending")
        val requested=(actions.single() as UiAction.Noise).level!!
        compose.runOnIdle { current=current.copy(headphone=current.headphone.copy(noise=Noise(NoiseMode.AMBIENT,5))) }
        val slider=compose.onNodeWithContentDescription("Ambient level")
        assertEquals(requested.toFloat(),slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
        compose.runOnIdle { current=current.copy(pending=null,sliderRequest=null,error="Headphones rejected this level.") }
        compose.onNodeWithText("Requested ambient level",substring=true).assertDoesNotExist()
        assertEquals(5f,slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
        assertEquals(1,actions.size)
    }
    @Test fun changingHeadphonesClearsDraftAndUnchangedLevelDoesNotDispatch() {
        var current by mutableStateOf(connected.copy(headphone=connected.headphone.copy(noise=Noise(NoiseMode.AMBIENT,20))))
        val actions=mutableListOf<UiAction>()
        compose.setContent { DeviceCenterTheme(dynamic=false) { DeviceCenterScreen(current,{ actions+=it }) } }
        val slider=compose.onNodeWithContentDescription("Ambient level").performScrollTo()
        slider.performTouchInput { click(centerRight) }
        compose.runOnIdle { assertEquals(emptyList<UiAction>(),actions) }
        slider.performTouchInput { swipeLeft() }
        compose.runOnIdle {
            check(actions.size==1)
            current=current.copy(pending="Updating noise control",sliderRequest=SliderRequest.Ambient((actions.single() as UiAction.Noise).level!!))
        }
        compose.onNodeWithText("Requested ambient level",substring=true).assertIsDisplayed()
        compose.runOnIdle {
            current=current.copy(pending=null,sliderRequest=null,selected=PairedHeadphone("AA:BB:CC:DD:EE:02","WH-1000XM5"),
                headphone=current.headphone.copy(noise=Noise(NoiseMode.AMBIENT,7)))
        }
        compose.onNodeWithText("Requested ambient level",substring=true).assertDoesNotExist()
        assertEquals(7f,slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
    }
    @Test fun equalizerShowsOnlyItsOwnProgressAndRollsBackOnUncertainty() {
        var current by mutableStateOf(connected.copy(pending="Updating noise control"))
        val actions=mutableListOf<UiAction>()
        compose.setContent { DeviceCenterTheme(dynamic=false) { DeviceCenterScreen(current,{ actions+=it }) } }
        val grid=compose.onNodeWithTag("controls-grid")
        grid.performScrollToNode(hasText("Equalizer"))
        compose.onNodeWithText("Updating equalizer…").assertDoesNotExist()
        compose.runOnIdle { current=connected }
        toggleCard("Equalizer")
        grid.performScrollToNode(hasText("Edit bands"))
        compose.onNodeWithText("Edit bands").performScrollTo().performClick()
        val slider=compose.onNodeWithContentDescription("31 Hz").performScrollTo()
        slider.performTouchInput { swipeRight() }
        compose.runOnIdle {
            check(actions.single() is UiAction.Eq)
            val eq=actions.single() as UiAction.Eq
            current=current.copy(pending="Updating equalizer",sliderRequest=SliderRequest.Band(eq.band,eq.value.bands.first()))
        }
        compose.onNodeWithText("Requested 31 Hz",substring=true).assertIsDisplayed()
        compose.onNodeWithText("Updating equalizer…").assertExists()
        compose.runOnIdle { current=current.copy(pending=null,sliderRequest=null,error="No confirmation. Refresh to check the current setting.") }
        compose.onNodeWithText("Requested 31 Hz",substring=true).assertDoesNotExist()
        assertEquals(1f,slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
        compose.onNodeWithText("No confirmation.",substring=true).assertIsDisplayed()
        save("scrolled-eq-error")
        compose.onAllNodesWithText("Refresh").onLast().performClick()
        compose.runOnIdle { assertEquals(listOf(actions.first(),UiAction.Refresh),actions) }
    }
    @Test @Config(qualifiers="w320dp-h690dp-xhdpi") fun narrowFiveBandLargeTextAndLongHost() {
        val name="Alex’s very long living room audio laptop with Bluetooth"
        val host=ConnectedHost("AA:BB:CC:DD:EE:03",name,1)
        val fixture=connected.copy(headphone=connected.headphone.copy(
            equalizer=Equalizer(0xa0,listOf(-10,-5,0,5,10),false),hosts=listOf(host)))
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,1.5f)) {
                DeviceCenterTheme(dynamic=false) { DeviceCenterScreen(fixture,{}) }
            }
        }
        val grid=compose.onNodeWithTag("controls-grid")
        toggleCard("Equalizer")
        grid.performScrollToNode(hasText("Edit bands"))
        compose.onNodeWithText("Edit bands").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Clear Bass").performScrollTo().assertIsDisplayed()
        save("narrow-five-band-editor")
        compose.onNodeWithContentDescription("400 Hz").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("16k Hz").performScrollTo().assertIsDisplayed()
        toggleCard("Connected devices")
        compose.onNodeWithContentDescription("Use $name for audio").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(host.address).assertDoesNotExist()
        save("narrow-long-host")
        compose.onNodeWithText("Device address").performClick()
        compose.onNodeWithText(host.address).performScrollTo().assertIsDisplayed()
    }
    @Test @Config(qualifiers="w320dp-h690dp-xhdpi") fun narrowTenBandEditorAtLargeText() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,1.8f)) {
                DeviceCenterTheme(dynamic=false) { DeviceCenterScreen(connected,{}) }
            }
        }
        toggleCard("Equalizer")
        compose.onNodeWithTag("controls-grid").performScrollToNode(hasText("Edit bands"))
        compose.onNodeWithText("Edit bands").performScrollTo().performClick()
        compose.onNodeWithText("0 dB · Center line").performScrollTo().assertIsDisplayed()
        save("narrow-ten-band-editor")
        for (frequency in connected.headphone.equalizer!!.labels) {
            compose.onNodeWithContentDescription("$frequency Hz").performScrollTo().assertIsDisplayed()
        }
    }
    @Test @Config(qualifiers="w320dp-h690dp-xhdpi") fun offlinePhoneOffersBluetoothSettings() {
        compose.setContent { DeviceCenterTheme(dynamic=false) {
            DeviceCenterScreen(AppState(access=Access.BLUETOOTH_OFF),{})
        } }
        compose.onNodeWithText("Bluetooth settings").assertIsDisplayed()
        save("narrow-bluetooth-off")
    }
    @Test fun headphoneCardActionsStayLegibleInLightAndDarkThemes() {
        var dark by mutableStateOf(false)
        var state by mutableStateOf(connected)
        compose.setContent { DeviceCenterTheme(dark = dark, dynamic = false) { DeviceCenterScreen(state, {}) } }
        toggleCard("Headphones")
        for (night in listOf(false, true)) {
            compose.runOnIdle { dark = night }
            assertButtonContrast("Device details")
            save("headphone-details-${if (night) "dark" else "light"}")
        }
        compose.runOnIdle { state = connected.copy(pending = "Refreshing") }
        compose.onNodeWithText("Device details").assertIsNotEnabled()
        assertButtonContrast("Device details")
        compose.runOnIdle { state = connected.copy(connection = Connection.CONNECTING, pending = "Connecting") }
        assertButtonContrast("Cancel")
        save("headphone-cancel-dark")
        compose.runOnIdle { dark = false }
        assertButtonContrast("Cancel")
    }

    private fun assertButtonContrast(label: String) {
        val image = compose.onNodeWithText(label).assertIsDisplayed().captureToImage().asAndroidBitmap()
        // Sample only the label and its fill, excluding the rounded edges and surrounding card.
        val fill = image.getPixel(image.width / 2, image.height / 4)
        val contrast = (image.height * 2 / 5..image.height * 3 / 5).maxOf { y ->
            (image.width / 4..image.width * 3 / 4).maxOf { x ->
                ColorUtils.calculateContrast(image.getPixel(x, y), fill)
            }
        }
        check(contrast >= 4.5) { "$label contrast was $contrast:1" }
    }

    @Test fun connectingCanBeCancelledWithoutADeviceRejection() {
        var action:UiAction?=null
        val connecting=AppState(access=Access.READY,selected=PairedHeadphone("11:22:33:44:55:66","WH-1000XM6"),
            connection=Connection.CONNECTING,pending="Connecting")
        compose.setContent { DeviceCenterTheme(dynamic=false) { DeviceCenterScreen(connecting,{action=it}) } }
        save("connecting")
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { check(action==UiAction.Cancel) }
    }
    @Test fun disconnectHasItsOwnFilledColorInDarkTheme() {
        var action: UiAction? = null
        compose.setContent { DeviceCenterTheme(dark = true, dynamic = false) { DeviceCenterScreen(connected, { action = it }) } }
        toggleCard("Headphones")
        compose.onNodeWithText("Device details").performClick()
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
        toggleCard("Connected devices")
        compose.onNodeWithContentDescription("Work laptop").performScrollTo().assertIsOn().performClick()
        compose.runOnIdle { check(action == UiAction.HostConnection(hosts[1].address, false)) }
        compose.onNodeWithContentDescription("Use Work laptop for audio").performScrollTo().performClick()
        compose.runOnIdle { check(action == UiAction.PlaybackHost(hosts[1].address)) }
        save("connected-devices-dark")
    }
    @Test fun allFourTileAddButtonsDispatchTheirOwnTile() {
        var action: UiAction? = null
        compose.setContent { DeviceCenterTheme(dynamic = false) { DeviceCenterScreen(connected, { action = it }) } }
        toggleCard("Quick Settings")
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
