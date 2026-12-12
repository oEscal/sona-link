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
import androidx.compose.remote.creation.compose.shapes.RemoteRoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.remote.creation.compose.text.RemoteTextOverflow
import androidx.glance.wear.*
import androidx.glance.wear.core.*
import androidx.wear.compose.remote.material3.RemoteButton
import androidx.wear.compose.remote.material3.RemoteButtonDefaults
import io.github.oescal.sony.wear.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class WidgetArea(val title:String,val screen:String) {
    NOISE("Noise","noise"), LISTENING("Listening mode","listening"), DEVICES("Devices","devices")
}
abstract class HeadphoneWidget(private val area: WidgetArea):GlanceWearWidget() {
    override suspend fun onEvents(context: Context, events: List<WearWidgetEvent>) {
        if (events.any { it is WearWidgetVisibleEvent }) {
            (context.applicationContext as WearApplication).repository.widgetVisible(area, fromEvent = true)
        }
    }

    override suspend fun provideWidgetData(context:Context,params:WearWidgetParams):WearWidgetData {
        val repository=(context.applicationContext as WearApplication).repository
        repository.widgetVisible(area)
        val state=repository.state.value
        return WearWidgetDocument(background={ WidgetBackground() }) {
            WidgetContent(area, state, params)
        }
    }
}
@androidx.annotation.Keep
class NoiseWidget:HeadphoneWidget(WidgetArea.NOISE)
@androidx.annotation.Keep
class ListeningWidget:HeadphoneWidget(WidgetArea.LISTENING)
@androidx.annotation.Keep
class DevicesWidget:HeadphoneWidget(WidgetArea.DEVICES)
@AssociateWithGlanceWearWidget(NoiseWidget::class)
class NoiseWidgetService:GlanceWearWidgetService() { override val widget=NoiseWidget() }
@AssociateWithGlanceWearWidget(ListeningWidget::class)
class ListeningWidgetService:GlanceWearWidgetService() { override val widget=ListeningWidget() }
@AssociateWithGlanceWearWidget(DevicesWidget::class)
class DevicesWidgetService:GlanceWearWidgetService() { override val widget=DevicesWidget() }
suspend fun updateWidgets(context:Context) {
    if(android.os.Build.VERSION.SDK_INT<37) return
    // A slow host for one provider must not block delivery to the other two.
    coroutineScope {
        for (widget in listOf(NoiseWidget(), ListeningWidget(), DevicesWidget())) launch {
            withTimeoutOrNull(3_000) { runCatching { widget.triggerUpdateAll(context) } }
        }
    }
}
private val mint = Color(0xffa4f5d2)
private val lilac = Color(0xffd5c2ff)
private val ink = Color(0xff101617)
private val surface = Color(0xff23282e)

@Composable @RemoteComposable
internal fun WidgetBackground() {
    RemoteBox(RemoteModifier.fillMaxSize().background(Color.Black.rc))
}

private enum class Dial(val label: String, val button: String, val description: String = label) {
    ANC("ANC", NoiseMode.ANC.name, "Noise cancelling"),
    AMBIENT("Ambient", NoiseMode.AMBIENT.name),
    MUSIC("Music", ListeningMode.BACKGROUND.name, "Background music"),
    CINEMA("Cinema", ListeningMode.CINEMA.name)
}

@Composable @RemoteComposable
fun WidgetContent(area: WidgetArea, state: WatchState, params: WearWidgetParams) {
    val s = state.snapshot
    // Some hosts give a SMALL container the full height of a standalone widget.
    val height = params.heightDp.toInt()
    val large = height >= 100
    val observed = when (area) {
        WidgetArea.NOISE -> s.noiseObservedAt
        WidgetArea.LISTENING -> s.listeningObservedAt
        WidgetArea.DEVICES -> s.hostsObservedAt
    }.takeIf { it > 0 } ?: s.observedAt
    val noise = area == WidgetArea.NOISE
    val selected = if (noise) s.noise?.name else s.listening?.name
    val unavailable = if (noise) "NOISE" in s.unavailable else "BGM" in s.unavailable || "CINEMA" in s.unavailable
    val status = when {
        state.updating(area) -> "Updating…"
        s.target == null -> "Sync"
        s.accessError != null -> "Check phone"
        !state.reachable || !s.connected -> savedWidgetStatus(observed)
        area == WidgetArea.DEVICES -> null
        unavailable || selected == null -> "Sync"
        else -> null
    }
    val open = rememberPendingIntentAction { context ->
        PendingIntent.getActivity(context, area.ordinal, Intent(context, MainActivity::class.java)
            .setData("sony://controls/${area.screen}".toUri()).putExtra("screen", area.screen),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
    if (area == WidgetArea.DEVICES) {
        val audio = s.hosts?.firstOrNull { it.playback }?.name
        val count = s.hosts?.count { it.connected }
        val title = count?.let { "$it connected ›" } ?: "Devices ›"
        RemoteButton(modifier = RemoteModifier.fillMaxWidth().height(height.rdp),
            onClick = open, colors = RemoteButtonDefaults.buttonColors(containerColor = (if (large) Color.Black else surface).rc),
            contentPadding = RemotePaddingValues(0.rdp)) {
            if (!large) WidgetIcon(null, mint, 28)
            RemoteColumn(RemoteModifier.width((params.widthDp - if (large) 12f else 56f).rdp),
                horizontalAlignment = RemoteAlignment.CenterHorizontally) {
                if (large) {
                    val size = minOf(64, height - if (status == null) 44 else 60)
                    RemoteBox(RemoteModifier.size(size.rdp).clip(RemoteRoundedCornerShape(50)).background(mint.rc),
                        contentAlignment = RemoteAlignment.Center) {
                        WidgetIcon(null, ink, size * 3 / 5)
                    }
                }
                RemoteText(title.rs, color = mint.rc, fontSize = (if (large) 16 else 13).rsp, maxLines = 1)
                RemoteText(((if (large) audio else status ?: audio) ?: "Manage audio").rs, color = Color.White.rc,
                    fontSize = 12.rsp, maxLines = 1, overflow = RemoteTextOverflow.Ellipsis)
                if (large && status != null) RemoteText(status.rs, fontSize = 11.rsp, color = mint.rc, maxLines = 1)
            }
        }
        return
    }

    // The launcher supplies the title and safe insets. Size both dials to the remaining chord.
    val diameter = minOf((params.widthDp.toInt() - 6) / 2, height - 44)
    val dials = if (noise) listOf(Dial.ANC, Dial.AMBIENT) else listOf(Dial.MUSIC, Dial.CINEMA)
    // A cached document can remain on screen after the operation finishes.
    // The service and phone gate actual taps. Never bake transient busy into an intent.
    val ready = s.target != null && s.accessError == null && selected != null && !unavailable
    val compactStatus = !large && status != null
    val buttonHeight = if (compactStatus) maxOf(44, height - 14) else height
    val accent = if (noise) mint else lilac
    RemoteColumn(RemoteModifier.fillMaxSize(), verticalArrangement = RemoteArrangement.SpaceEvenly,
        horizontalAlignment = RemoteAlignment.CenterHorizontally) {
        RemoteRow(RemoteModifier.fillMaxWidth(), horizontalArrangement = RemoteArrangement.SpaceEvenly) {
            for (dial in dials) {
                val supported = noise || ListeningMode.valueOf(dial.button) in s.modes
                WidgetToggle(dial, selected == dial.button, ready && supported, area, state, status, accent,
                    if (large) RemoteModifier.size(diameter.rdp)
                    else RemoteModifier.width(((params.widthDp.toInt() - 6) / 2).rdp)
                        .height(buttonHeight.rdp), large, compactStatus && height < 58)
            }
        }
        if (compactStatus && height >= 58) {
            RemoteText(checkNotNull(status).rs, color = accent.rc, fontSize = 11.rsp, maxLines = 1)
        }
        if (large) {
            RemoteButton(modifier = RemoteModifier.width(112.rdp).height(40.rdp),
                onClick = open, contentPadding = RemotePaddingValues(0.rdp),
                colors = RemoteButtonDefaults.buttonColors(containerColor = surface.rc, contentColor = accent.rc)) {
                RemoteText((status ?: "Controls ›").rs, color = accent.rc,
                    fontSize = (if (status == null) 13 else 12).rsp, maxLines = 1)
            }
        }
    }
}

@Composable @RemoteComposable
private fun WidgetToggle(dial: Dial, selected: Boolean, enabled: Boolean, area: WidgetArea, state: WatchState,
    status: String?, accent: Color, modifier: RemoteModifier, large: Boolean, inlineStatus: Boolean) {
    val s = state.snapshot
    val button = dial.button
    val text = if (selected) ink else Color.White
    val label = if (selected && !large) "✓ ${dial.label}" else dial.label
    RemoteButton(modifier = modifier.semantics {
        contentDescription = dial.description.rs
        val reading = if (selected) "On" else if (enabled) "Off" else "Sync controls"
        stateDescription = listOfNotNull(status, reading)
            .joinToString(", ").rs
    }, shape = RemoteRoundedCornerShape(50), contentPadding = RemotePaddingValues(0.rdp),
        colors = RemoteButtonDefaults.buttonColors(containerColor = (if (selected) accent else surface).rc,
            contentColor = text.rc),
        onClick=rememberPendingIntentAction { context ->
            val intent=Intent(context,WatchRequestService::class.java).setData("sony://widget/${area.name}/$button/${s.revision}".toUri())
                .putExtra("readOnly", !enabled).putExtra("area",area.name).putExtra("button",button).putExtra("target",s.target?.address)
                .putExtra("displayedNoise",s.noise?.name).putExtra("displayedListening",s.listening?.name)
            PendingIntent.getForegroundService(context,area.ordinal*10+button.hashCode(),intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }) {
        val tint = if (selected) ink else accent
        if (!large && status != null) {
            RemoteColumn(horizontalAlignment = RemoteAlignment.CenterHorizontally) {
                RemoteRow(verticalAlignment = RemoteAlignment.CenterVertically) {
                    WidgetIcon(dial, tint, 16)
                    RemoteText(label.rs, color = text.rc, fontSize = 11.rsp, maxLines = 1)
                }
                if (inlineStatus) {
                    val short = if (status == "Saved reading") "Saved" else status.removePrefix("Saved ")
                    RemoteText(short.rs, color = text.rc, fontSize = 10.rsp, maxLines = 1)
                }
            }
        } else {
            RemoteColumn(horizontalAlignment = RemoteAlignment.CenterHorizontally) {
                WidgetIcon(dial, tint, if (large) 28 else 21, large && selected)
                RemoteText(label.rs, color = text.rc, fontSize = 12.rsp, maxLines = 1, overflow = RemoteTextOverflow.Ellipsis)
            }
        }
    }
}

// Use scalable strokes in the remote document so icons stay sharp on different watch densities.
@Composable @RemoteComposable
private fun WidgetIcon(dial: Dial?, tint: Color, dp: Int, checked: Boolean = false) {
    val width = if (checked) dp * 3 / 2 else dp
    RemoteCanvas(RemoteModifier.width(width.rdp).height(dp.rdp)) {
        val unit = size.height / 24.rf
        val pen = RemotePaint {
            color = tint.rc
            style = RemotePaintingStyle.Stroke
            strokeWidth = unit * 2.rf
            strokeCap = RemoteStrokeCap.Round
        }
        val fill = RemotePaint { color = tint.rc }
        fun point(x: Int, y: Int) = RemoteOffset(unit * x.rf, unit * y.rf)
        fun line(x: Int, y: Int, endX: Int, endY: Int) = drawLine(pen, point(x, y), point(endX, endY))
        fun frame(x: Int, y: Int, width: Int, height: Int) =
            drawRoundRect(pen, point(x, y), RemoteSize(unit * width.rf, unit * height.rf), point(2, 2))
        if (checked) {
            line(25, 10, 28, 13)
            line(28, 13, 34, 6)
        }
        when (dial) {
            Dial.ANC -> {
                drawArc(pen, 180f.rf, 180f.rf, false, point(3, 3), RemoteSize(unit * 18.rf, unit * 18.rf))
                frame(3, 12, 4, 8)
                frame(17, 12, 4, 8)
                line(10, 17, 14, 11)
            }
            Dial.AMBIENT -> {
                line(3, 10, 3, 14)
                line(7, 6, 7, 18)
                line(12, 3, 12, 21)
                line(17, 7, 17, 17)
                line(21, 10, 21, 14)
            }
            Dial.MUSIC -> {
                line(8, 18, 8, 6)
                line(8, 6, 20, 3)
                line(20, 3, 20, 15)
                line(8, 9, 20, 6)
                drawCircle(fill, unit * 3.rf, point(6, 18))
                drawCircle(fill, unit * 3.rf, point(18, 15))
            }
            Dial.CINEMA -> {
                frame(2, 5, 20, 15)
                line(2, 10, 22, 10)
                line(5, 5, 8, 10)
                line(11, 5, 14, 10)
                line(17, 5, 20, 10)
            }
            null -> {
                frame(2, 3, 8, 17)
                line(5, 17, 7, 17)
                frame(13, 6, 9, 10)
                line(13, 19, 22, 19)
            }
        }
    }
}

internal fun savedWidgetStatus(observed: Long, now: Long = System.currentTimeMillis()): String = when {
    observed <= 0 -> "Sync"
    observed > now + DISPLAY_SKEW_MS -> "Saved reading"
    else -> "Saved ${compactSavedAge(observed, now)}"
}

fun compactSavedAge(observed:Long,now:Long=System.currentTimeMillis()):String {
    if(observed<=0L || observed>now + DISPLAY_SKEW_MS) return "Saved"
    // Keep an absolute calendar date visible inside the narrow round-widget buttons.
    return SimpleDateFormat("yy-MM-dd",Locale.getDefault()).format(Date(observed))
}
fun widgetCommand(intent:Intent,repository:WearRepository):Command {
    val area=WidgetArea.valueOf(intent.getStringExtra("area")!!)
    val displayed = intent.getStringExtra(if (area==WidgetArea.NOISE) "displayedNoise" else "displayedListening")
    if (intent.getBooleanExtra("readOnly", false) || intent.getStringExtra("target") == null || displayed == null)
        return repository.command(Action.REFRESH).copy(refreshScope =
            if (area == WidgetArea.NOISE) RefreshScope.NOISE else RefreshScope.LISTENING)
    val c=repository.command(if(area==WidgetArea.NOISE) Action.NOISE else Action.LISTENING)
        .copy(target=intent.getStringExtra("target"))
    return if(area==WidgetArea.NOISE) {
        val shown=NoiseMode.valueOf(displayed)
        c.copy(noise=noiseToggle(shown,NoiseMode.valueOf(intent.getStringExtra("button")!!)),displayedNoise=shown)
    } else {
        val shown=ListeningMode.valueOf(displayed)
        c.copy(listening=listeningToggle(shown,ListeningMode.valueOf(intent.getStringExtra("button")!!)),displayedListening=shown)
    }
}
