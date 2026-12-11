package io.github.oescal.sonydevicecenter.wear

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.remote.creation.compose.layout.RemoteBox
import androidx.compose.remote.creation.compose.modifier.*
import androidx.compose.remote.creation.compose.state.rc
import androidx.glance.wear.tooling.preview.*
import androidx.wear.compose.material3.MaterialTheme
import io.github.oescal.sony.wear.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

object WatchFixtures {
    val snapshot=Snapshot(target=Headphone("AA:BB:CC:DD:EE:01","WH-1000XM6"),battery=82,connected=true,
        noise=NoiseMode.AMBIENT,ambient=17,listening=ListeningMode.BACKGROUND,room=Room.CAFE,
        modes=ListeningMode.entries.toSet(),hosts=listOf(Host("AA:BB:CC:DD:EE:11","Example Pixel",true,true),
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
        compose.onNodeWithText("Background music · Selected").performScrollTo().assertExists()
        save("watch-listening")
        compose.onNodeWithTag("watch-controls").performScrollToNode(hasText("Café · Selected"))
        compose.onNodeWithText("Café · Selected").assertExists()
    }
    @Test fun devicesRenderAudioSourceAndConnectionSwitch() {
        var action:Command?=null
        screen("devices") { action=it }
        compose.onNodeWithText("Example Pixel").performScrollTo().assertExists()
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
        compose.onNodeWithText("Noise cancelling").performScrollTo().assertIsNotEnabled()
        save("watch-offline-large-text")
    }
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun widgetNoiseSmall()=widget(WidgetArea.NOISE,false)
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun widgetNoiseLarge()=widget(WidgetArea.NOISE,true)
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun widgetListeningSmall()=widget(WidgetArea.LISTENING,false)
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun widgetListeningLarge()=widget(WidgetArea.LISTENING,true)
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun widgetDevicesSmall()=widget(WidgetArea.DEVICES,false)
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun widgetDevicesLarge()=widget(WidgetArea.DEVICES,true)
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun roundSmallOfflineWidget()=
        widget(WidgetArea.NOISE,false,RoundSmallWidgetPreviewParams(),WatchFixtures.state.copy(reachable=false,
            snapshot=WatchFixtures.snapshot.copy(observedAt=System.currentTimeMillis()-300_000)))
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun roundLargePendingWidget()=
        widget(WidgetArea.LISTENING,true,RoundLargeWidgetPreviewParams(),WatchFixtures.state.copy(busy=true))
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun squircleSmallDevicesWidget()=
        widget(WidgetArea.DEVICES,false,SquircleSmallWidgetPreviewParams())
    @Test @Config(qualifiers="w320dp-h240dp-xhdpi") fun squircleLargeNoiseWidget()=
        widget(WidgetArea.NOISE,true,SquircleLargeWidgetPreviewParams())
    @Test @Config(qualifiers="w240dp-h240dp-round-xhdpi") fun largeRoundWatchLayout() {
        screen("noise")
        compose.onNodeWithText("Ambient · Selected").performScrollTo().assertIsEnabled()
        save("watch-large-round")
    }
    private fun widget(area:WidgetArea,large:Boolean,
        provider:BaseWidgetPreviewParams=if(large) RectangularLargeWidgetPreviewParams() else RectangularSmallWidgetPreviewParams(),
        state:WatchState=WatchFixtures.state) {
        val params=provider.values.first()
        compose.setContent {
            WearWidgetPreview(params=params,background={
                RemoteBox(RemoteModifier.fillMaxSize().background(Color(0xff14231c).rc))
            }) { WidgetContent(area,state,large) }
        }
        val suffix=if(provider is RectangularSmallWidgetPreviewParams || provider is RectangularLargeWidgetPreviewParams) "" else "-"+provider.previewPrefix
        save("widget-${area.name.lowercase()}-${if(large) "large" else "small"}$suffix")
    }
    private fun save(name:String) {
        compose.waitForIdle()
        val bitmap=compose.onRoot().captureToImage().asAndroidBitmap()
        val directory=File("build/ui-previews").apply { mkdirs() }
        File(directory,"$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
}
