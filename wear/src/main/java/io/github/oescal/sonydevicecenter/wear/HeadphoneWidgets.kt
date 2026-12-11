@file:OptIn(androidx.glance.wear.ExperimentalGlanceWearApi::class)
package io.github.oescal.sonydevicecenter.wear

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.runtime.Composable
import androidx.compose.remote.creation.compose.action.rememberPendingIntentAction
import androidx.compose.remote.creation.compose.layout.*
import androidx.compose.remote.creation.compose.modifier.*
import androidx.compose.remote.creation.compose.state.*
import androidx.compose.ui.graphics.Color
import androidx.compose.remote.creation.compose.text.RemoteTextOverflow
import androidx.glance.wear.*
import androidx.glance.wear.core.*
import androidx.wear.compose.remote.material3.RemoteButton
import androidx.wear.compose.remote.material3.RemoteButtonDefaults
import io.github.oescal.sony.wear.*

enum class WidgetArea(val title:String,val screen:String) {
    NOISE("Noise","noise"), LISTENING("Listening mode","listening"), DEVICES("Devices","devices")
}
abstract class HeadphoneWidget(private val area: WidgetArea):GlanceWearWidget() {
    override suspend fun provideWidgetData(context:Context,params:WearWidgetParams):WearWidgetData {
        val state=(context.applicationContext as WearApplication).repository.state.value
        return WearWidgetDocument(background={ RemoteBox(RemoteModifier.fillMaxSize().background(Color(0xff14231c).rc)) }) {
            WidgetContent(area,state,params.containerType==ContainerInfo.CONTAINER_TYPE_LARGE)
        }
    }
}
class NoiseWidget:HeadphoneWidget(WidgetArea.NOISE)
class ListeningWidget:HeadphoneWidget(WidgetArea.LISTENING)
class DevicesWidget:HeadphoneWidget(WidgetArea.DEVICES)
@AssociateWithGlanceWearWidget(NoiseWidget::class)
class NoiseWidgetService:GlanceWearWidgetService() { override val widget=NoiseWidget() }
@AssociateWithGlanceWearWidget(ListeningWidget::class)
class ListeningWidgetService:GlanceWearWidgetService() { override val widget=ListeningWidget() }
@AssociateWithGlanceWearWidget(DevicesWidget::class)
class DevicesWidgetService:GlanceWearWidgetService() { override val widget=DevicesWidget() }
suspend fun updateWidgets(context:Context) {
    if(android.os.Build.VERSION.SDK_INT<37) return
    for(widget in listOf(NoiseWidget(),ListeningWidget(),DevicesWidget())) runCatching { widget.triggerUpdateAll(context) }
}
@Composable @RemoteComposable
fun WidgetContent(area:WidgetArea,state:WatchState,large:Boolean) {
    val s=state.snapshot
    val enabled=state.canChange
    RemoteColumn(RemoteModifier.fillMaxSize(),verticalArrangement=RemoteArrangement.Center,
        horizontalAlignment=RemoteAlignment.CenterHorizontally) {
        if(large || area==WidgetArea.DEVICES) RemoteButton(modifier=RemoteModifier.fillMaxWidth().height(if(large) 32.rdp else 44.rdp),
            onClick=rememberPendingIntentAction { context ->
                PendingIntent.getActivity(context,area.ordinal,Intent(context,MainActivity::class.java)
                    .setData("sony://controls/${area.screen}".toUri()).putExtra("screen",area.screen),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            }) {
            if(area==WidgetArea.DEVICES && !large) RemoteColumn(horizontalAlignment=RemoteAlignment.CenterHorizontally) {
                RemoteText(("${s.hosts?.count { it.connected } ?: "?"} connected ›").rs,fontSize=12.rsp)
                RemoteText(("Audio: ${s.hosts?.firstOrNull { it.playback }?.name ?: "unknown"}").rs,fontSize=10.rsp,maxLines=1)
                if(!state.reachable || !s.connected) RemoteText(compactSavedAge(s.observedAt).rs,fontSize=10.rsp)
            } else RemoteText("${area.title} ›".rs,maxLines=1)
        }
        if(area==WidgetArea.DEVICES) {
            if(large) RemoteText(("${s.hosts?.count { it.connected } ?: "?"} connected").rs,color=Color.White.rc)
            if(large) RemoteText((s.hosts?.firstOrNull { it.playback }?.name?.let { "Audio: $it" } ?: "Audio source unknown").rs,color=Color.White.rc)
        } else {
            RemoteRow(RemoteModifier.fillMaxWidth(),horizontalArrangement=RemoteArrangement.SpaceEvenly) {
                if(area==WidgetArea.NOISE) {
                    WidgetToggle("ANC",s.noise==NoiseMode.ANC,enabled && s.noise!=null && "NOISE" !in s.unavailable,
                        area,state,NoiseMode.ANC.name,large,RemoteModifier.weight(1.rf))
                    WidgetToggle("Ambient",s.noise==NoiseMode.AMBIENT,enabled && s.noise!=null && "NOISE" !in s.unavailable,
                        area,state,NoiseMode.AMBIENT.name,large,RemoteModifier.weight(1.rf))
                } else {
                    WidgetToggle("Music",s.listening==ListeningMode.BACKGROUND,enabled && ListeningMode.BACKGROUND in s.modes &&
                        "BGM" !in s.unavailable && "CINEMA" !in s.unavailable,area,state,ListeningMode.BACKGROUND.name,large,RemoteModifier.weight(1.rf))
                    WidgetToggle("Cinema",s.listening==ListeningMode.CINEMA,enabled && ListeningMode.CINEMA in s.modes &&
                        "BGM" !in s.unavailable && "CINEMA" !in s.unavailable,area,state,ListeningMode.CINEMA.name,large,RemoteModifier.weight(1.rf))
                }
            }
        }
        if(large) RemoteText((if(state.busy || s.pending!=null) "Updating…" else if(!state.reachable || !s.connected) compactSavedAge(s.observedAt)
            else if(area==WidgetArea.NOISE) s.noise?.label() ?: "Unknown"
            else if(area==WidgetArea.LISTENING) s.listening?.label() ?: "Unknown" else "Via Pixel").rs,color=Color(0xffb6f2ce).rc)
        if(large) RemoteText((state.message?.take(48) ?: if(area==WidgetArea.NOISE && s.noise==NoiseMode.AMBIENT)
            "Level ${s.ambient ?: "?"} / 20" else if(area==WidgetArea.LISTENING && s.listening==ListeningMode.BACKGROUND)
            s.room?.label() ?: "Room unknown" else "Tap heading for controls").rs,color=Color.White.rc,fontSize=10.rsp,maxLines=2)
    }
}
@Composable @RemoteComposable
private fun WidgetToggle(label:String,selected:Boolean,enabled:Boolean,area:WidgetArea,state:WatchState,button:String,large:Boolean,modifier:RemoteModifier) {
    val s=state.snapshot
    RemoteButton(enabled=enabled.rb,modifier=modifier.height(if(large) 40.rdp else 44.rdp).semantics {
        contentDescription=(if(area==WidgetArea.NOISE && button=="ANC") "Noise cancelling" else
            if(area==WidgetArea.LISTENING && button=="BACKGROUND") "Background music" else label).rs
        stateDescription=(if(!state.reachable || !s.connected) "Saved ${if(selected) "on" else "off"}. ${compactSavedAge(s.observedAt)}"
            else if(!enabled) "Unavailable. Confirmed ${if(selected) "on" else "off"}" else if(selected) "On" else "Off").rs
    },
        colors=RemoteButtonDefaults.buttonColors(containerColor=Color(if(selected) 0xffb6f2ce else 0xff334b3d).rc,
            contentColor=Color(if(selected) 0xff11291b else 0xffeeeeee).rc,
            disabledContainerColor=Color(if(selected) 0xff44634f else 0xff26372e).rc,disabledContentColor=Color(0xffcbd6cf).rc),
        onClick=rememberPendingIntentAction { context ->
            val intent=Intent(context,WatchRequestService::class.java).setData("sony://widget/${area.name}/$button/${s.revision}".toUri())
                .putExtra("area",area.name).putExtra("button",button).putExtra("target",s.target?.address)
                .putExtra("displayedNoise",s.noise?.name).putExtra("displayedListening",s.listening?.name)
            PendingIntent.getForegroundService(context,area.ordinal*10+button.hashCode(),intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }) {
            RemoteColumn(horizontalAlignment=RemoteAlignment.CenterHorizontally) {
                RemoteText(label.rs,fontSize=12.rsp,maxLines=1,overflow=RemoteTextOverflow.Ellipsis,
                    color=Color(if(!enabled) 0xffcbd6cf else if(selected) 0xff11291b else 0xffeeeeee).rc)
                if(!large) RemoteText((if(state.busy || s.pending!=null) "Updating…" else if(!state.reachable || !s.connected)
                    compactSavedAge(s.observedAt)
                    else if(!enabled) "Unavailable" else if(state.message!=null && state.message!="Confirmed") "Check app"
                    else if(selected) "On" else "Off").rs,fontSize=10.rsp,maxLines=1,overflow=RemoteTextOverflow.Ellipsis,
                    color=Color(if(!enabled) 0xffcbd6cf else if(selected) 0xff11291b else 0xffeeeeee).rc)
            }
        }
}
fun compactSavedAge(observed:Long,now:Long=System.currentTimeMillis()):String {
    if(observed==0L) return "Saved · ?"
    val minutes=(now-observed).coerceAtLeast(0)/60_000
    return "Saved · "+when { minutes<60 -> "${minutes}m"; minutes<1440 -> "${minutes/60}h"; else -> "${minutes/1440}d" }
}
fun widgetCommand(intent:Intent,repository:WearRepository):Command {
    val area=WidgetArea.valueOf(intent.getStringExtra("area")!!)
    val c=repository.command(if(area==WidgetArea.NOISE) Action.NOISE else Action.LISTENING)
        .copy(target=intent.getStringExtra("target"))
    return if(area==WidgetArea.NOISE) {
        val shown=NoiseMode.valueOf(intent.getStringExtra("displayedNoise")!!)
        c.copy(noise=noiseToggle(shown,NoiseMode.valueOf(intent.getStringExtra("button")!!)),displayedNoise=shown)
    } else {
        val shown=ListeningMode.valueOf(intent.getStringExtra("displayedListening")!!)
        c.copy(listening=listeningToggle(shown,ListeningMode.valueOf(intent.getStringExtra("button")!!)),displayedListening=shown)
    }
}
