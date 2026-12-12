package io.github.oescal.sonydevicecenter.wear

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.glance.wear.tooling.preview.*
import androidx.wear.compose.material3.MaterialTheme
import io.github.oescal.sony.wear.*
import org.junit.*
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

object WatchFixtures {
    val snapshot=Snapshot(target=Headphone("AA:BB:CC:DD:EE:01","WH-1000XM6"),battery=82,connected=true,
        noise=NoiseMode.AMBIENT,ambient=17,listening=ListeningMode.BACKGROUND,room=Room.CAFE,
        modes=ListeningMode.entries.toSet(),hosts=listOf(Host("AA:BB:CC:DD:EE:11","Example phone",true,true),
            Host("AA:BB:CC:DD:EE:12","Example laptop",true,false)),revision=10,observedAt=1_800_000)
    val state=WatchState(snapshot,reachable=true)
    fun command(action:Action)=Command(id="fixture-request",target=snapshot.target!!.address,createdAt=1_800_000,action=action)
}
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class,qualifiers="w227dp-h227dp-round-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WatchRenderTest {
    @get:Rule val compose=createComposeRule()
    private fun screen(page:String,state:WatchState=WatchFixtures.state,action:(Command)->Unit={}) {
        compose.setContent { MaterialTheme { WatchControls(page,state,action,WatchFixtures::command) } }
    }
    @Test fun staleScreenReadsOnlyItsGroupOnceAndFreshReentryIsQuiet() {
        var state by mutableStateOf(WatchFixtures.state)
        val requests = mutableListOf<Command>()
        compose.setContent { WatchApp(state,"noise",{ requests += it },WatchFixtures::command) }
        compose.mainClock.advanceTimeBy(600)
        compose.runOnIdle {
            check(requests.single().refreshScope == RefreshScope.NOISE)
            state = state.copy(snapshot = state.snapshot.copy(noiseObservedAt = System.currentTimeMillis()))
        }
        compose.onNodeWithTag("watch-controls").performScrollToNode(hasText("Back"))
        compose.onNodeWithText("Back").performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("Noise control").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.runOnIdle { check(requests.size == 1) }
    }

    @Test fun immediateUserActionSupersedesAutomaticRead() {
        val requests = mutableListOf<Command>()
        compose.setContent { WatchApp(WatchFixtures.state,"noise",{ requests += it },WatchFixtures::command) }
        compose.onNodeWithText("Noise cancelling").performScrollTo().performClick()
        compose.mainClock.advanceTimeBy(600)
        compose.runOnIdle { check(requests.single().noise == NoiseMode.ANC) }
    }
    @Test fun savedReadingAgeUsesFeatureTimeAndUpdatesWithoutARequest() {
        var clock by androidx.compose.runtime.mutableLongStateOf(1_800_000L)
        val state=WatchFixtures.state.copy(snapshot=WatchFixtures.snapshot.copy(connected=false,noiseObservedAt=1_500_000L))
        compose.setContent { MaterialTheme { WatchControls("noise",state,{ error("Unexpected command") },
            WatchFixtures::command,now=clock) } }
        compose.onNodeWithText("Saved 5m ago").assertExists()
        compose.runOnIdle { clock+=60_000L }
        compose.onNodeWithText("Saved 6m ago").assertExists()
    }
    @Test fun topPullRequestsOneRefreshWithoutChangingMode() {
        val actions = mutableListOf<Command>()
        screen("noise") { actions += it }
        compose.onNodeWithTag("watch-controls").performTouchInput { swipeDown() }
        compose.runOnIdle { check(actions.single().action == Action.REFRESH) }
    }
    @Test fun homeShowsBattery() {
        screen("home")
        compose.onNodeWithText("82%").assertExists()
        save("watch-home")
    }
    @Test fun smallWidgetSavedLabelUsesAbsoluteDate() {
        val now=System.currentTimeMillis()
        assertTrue(compactSavedAge(now,now).matches(Regex("\\d{2}-\\d{2}-\\d{2}")))
        assertTrue(compactSavedAge(0,now).startsWith("Saved"))
    }
    @Test fun noiseRendersAndDispatchesConfirmedMode() {
        var action:Command?=null
        screen("noise") { action=it }
        compose.onNodeWithText("Noise cancelling").performScrollTo().performClick()
        compose.runOnIdle { check(action?.noise==NoiseMode.ANC) }
        save("watch-noise")
    }
    @Test fun ambientPreviewDoesNotWriteUntilApply() {
        var action:Command?=null
        screen("noise") { action=it }
        compose.onNodeWithTag("watch-controls").performScrollToNode(hasContentDescription("Increase ambient level"))
        compose.onNodeWithContentDescription("Increase ambient level").performScrollTo().performClick()
        compose.runOnIdle { check(action==null) }
        compose.onNodeWithText("Apply level 18").performScrollTo().performClick()
        compose.runOnIdle { check(action?.level==18) }
    }
    @Test fun listeningRendersAndKeepsCafeRoom() {
        screen("listening")
        compose.onNodeWithText("Background music").performScrollTo().assertIsSelected()
        save("watch-listening")
        compose.onNodeWithTag("watch-controls").performScrollToNode(hasText("Café"))
        compose.onNodeWithText("Café").assertIsSelected()
    }
    @Test fun devicesRenderAudioSourceAndConnectionSwitch() {
        var action:Command?=null
        screen("devices") { action=it }
        compose.onNodeWithText("Example phone").performScrollTo().assertExists()
        save("watch-devices")
        compose.onNodeWithText("Example laptop").performScrollTo().performClick()
        compose.runOnIdle { check(action?.action==Action.HOST && action?.connected==false) }
    }
    @Test @Config(qualifiers="w192dp-h192dp-round-xhdpi") fun offlineLargeTextDisablesMutations() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,1.5f)) {
                MaterialTheme { WatchControls("noise",WatchFixtures.state.copy(reachable=false),{},WatchFixtures::command) }
            }
        }
        compose.onNodeWithText("Offline · ",substring=true).assertExists()
        compose.onNodeWithText("Noise cancelling").performScrollTo().assertIsNotEnabled()
        save("watch-offline-large-text")
    }
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun ancIndicator() =
        widget(WidgetArea.NOISE,true,RoundLargeWidgetPreviewParams(),state=bothActive(),capture="widget-active-anc")
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun cinemaIndicator() =
        widget(WidgetArea.LISTENING,true,RoundLargeWidgetPreviewParams(),state=bothActive(),capture="widget-active-cinema")
    private fun bothActive()=WatchFixtures.state.copy(snapshot=WatchFixtures.snapshot.copy(
        noise=NoiseMode.ANC,listening=ListeningMode.CINEMA))
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun widgetNoiseSmall()=widget(WidgetArea.NOISE,false)
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun widgetNoiseLarge()=widget(WidgetArea.NOISE,true)
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun widgetListeningSmall()=widget(WidgetArea.LISTENING,false)
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun widgetListeningLarge()=widget(WidgetArea.LISTENING,true)
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun widgetDevicesSmall()=widget(WidgetArea.DEVICES,false)
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun widgetDevicesLarge()=widget(WidgetArea.DEVICES,true)
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun roundSmallOfflineWidget()=
        widget(WidgetArea.NOISE,false,RoundSmallWidgetPreviewParams(),WatchFixtures.state.copy(reachable=false,
            snapshot=WatchFixtures.snapshot.copy(observedAt=System.currentTimeMillis()-300_000)))
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun roundSavedAncAheadOfWatch() =
        widget(WidgetArea.NOISE, true, state = bothActive().copy(snapshot = bothActive().snapshot.copy(
            connected = false, noiseObservedAt = System.currentTimeMillis() + 120_000)), capture = "widget-anc-saved")
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun compactPendingAmbient() =
        widget(WidgetArea.NOISE, false, SquircleSmallWidgetPreviewParams(), WatchFixtures.state.copy(busy = true),
            capture = "widget-ambient-pending")
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun roundLargePendingWidget()=
        widget(WidgetArea.LISTENING,true,RoundLargeWidgetPreviewParams(),WatchFixtures.state.copy(busy=true))
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun squircleSmallDevicesWidget()=
        widget(WidgetArea.DEVICES,false,SquircleSmallWidgetPreviewParams())
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun squircleLargeNoiseWidget()=
        widget(WidgetArea.NOISE,true,SquircleLargeWidgetPreviewParams())
    @Test @Config(qualifiers="w240dp-h240dp-round-xhdpi") fun largeRoundWatchLayout() {
        screen("noise")
        // A selected mode is intentionally not an action; this prevents duplicate
        // commands while keeping the confirmed selection visible to the user.
        compose.onNodeWithText("Ambient").performScrollTo().assertIsSelected().assertIsNotEnabled()
        save("watch-large-round")
    }
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun rectangularLargeWidget() =
        widget(WidgetArea.LISTENING, true, RectangularLargeWidgetPreviewParams())
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun rectangularSmallWidget() =
        widget(WidgetArea.NOISE, false, RectangularSmallWidgetPreviewParams())
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun longDeviceOfflineWidget() =
        widget(WidgetArea.DEVICES, true, RoundLargeWidgetPreviewParams(), WatchFixtures.state.copy(reachable = false,
            snapshot = WatchFixtures.snapshot.copy(hosts = listOf(Host("AA:BB:CC:DD:EE:11", "Long example device name", true, true)),
                observedAt = 1_768_800_000_000L)), capture = "widget-devices-saved")
    private fun widget(area:WidgetArea,large:Boolean,
        provider:BaseWidgetPreviewParams=if(large) RoundLargeWidgetPreviewParams() else RoundSmallWidgetPreviewParams(),
        state:WatchState=WatchFixtures.state, capture:String?=null) {
        val params=provider.values.first()
        compose.setContent {
            Box(Modifier.background(Color.Black)) {
                WearWidgetPreview(params=params,background={ WidgetBackground() }) { WidgetContent(area,state,params) }
            }
        }
        val suffix=if(state == WatchFixtures.state && (provider is RoundSmallWidgetPreviewParams || provider is RoundLargeWidgetPreviewParams)) "" else "-"+provider.previewPrefix
        save(capture ?: "widget-${area.name.lowercase()}-${if(large) "large" else "small"}$suffix")
    }
    private fun save(name:String) {
        compose.waitForIdle()
        val bitmap=compose.onRoot().captureToImage().asAndroidBitmap()
        val directory=File("build/ui-previews").apply { mkdirs() }
        File(directory,"$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
}
