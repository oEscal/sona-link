package io.github.oescal.sonydevicecenter.wear

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.*
import androidx.wear.compose.material3.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import io.github.oescal.sony.wear.*

private const val READING_FRESH_MS = 30_000L
internal const val DISPLAY_SKEW_MS = 5_000L

internal fun Snapshot.staleScope(screen: String, now: Long): RefreshScope? {
    fun fresh(at: Long) = at > 0 && at in (now - READING_FRESH_MS)..(now + DISPLAY_SKEW_MS)
    return when (screen) {
        "noise" -> RefreshScope.NOISE.takeUnless {
            noise != null && "NOISE" !in unavailable && fresh(noiseObservedAt)
        }
        "listening" -> RefreshScope.LISTENING.takeUnless {
            listening != null && "BGM" !in unavailable && "CINEMA" !in unavailable && fresh(listeningObservedAt)
        }
        "devices" -> RefreshScope.DEVICES.takeUnless {
            hosts != null && "DEVICES" !in unavailable && fresh(hostsObservedAt)
        }
        else -> null // Home displays the phone's published snapshot.
    }
}

@Composable
fun WatchApp(state: WatchState, initialScreen: String="home", onCommand: (Command)->Unit,
    command: (Action)->Command) {
    var screen by rememberSaveable { mutableStateOf(initialScreen) }
    var now by remember(state.snapshot.revision) { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycleOwner=LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, state.snapshot.revision) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while(true) { now=System.currentTimeMillis(); delay(60_000) }
        }
    }
    val activity=LocalActivity.current
    val back={ if(screen=="home") activity?.finish() else screen="home"; Unit }
    BackHandler { back() }
    val latest by rememberUpdatedState(state)
    var userRequests by remember { mutableIntStateOf(0) }
    LaunchedEffect(lifecycleOwner, screen, state.reachable, state.snapshot.target) {
        if (!state.reachable || screen == "home") return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val before = userRequests
            // Let an existing operation finish and give a direct tap priority.
            // Abandon the read on navigation, backgrounding or a competing tap.
            snapshotFlow { latest.busy }.first { !it }
            delay(400)
            if (before == userRequests && !latest.busy && latest.snapshot.pending == null) {
                latest.snapshot.staleScope(screen, System.currentTimeMillis())?.let {
                    onCommand(command(Action.REFRESH).copy(refreshScope = it))
                }
            }
        }
    }
    MaterialTheme {
        val content: @Composable ()->Unit = {
            AppScaffold {
                val scroll=rememberTransformingLazyColumnState()
                LaunchedEffect(screen) { scroll.scrollToItem(0) }
                ScreenScaffold(scrollState=scroll) { padding ->
                    WatchControls(screen,state,{ userRequests++; onCommand(it) },command,scroll,padding,now) { screen=it }
                }
            }
        }
        if(Build.VERSION.SDK_INT>=36) content() else key(screen) {
            SwipeToDismissBox(onDismissed=back,modifier=Modifier.fillMaxSize()) { background ->
                if(background) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                else content()
            }
        }
    }
}
@Composable
internal fun WatchControls(screen: String,state: WatchState,onCommand:(Command)->Unit,command:(Action)->Command,
    scroll: TransformingLazyColumnState=rememberTransformingLazyColumnState(), padding: PaddingValues=PaddingValues(),
    now:Long=System.currentTimeMillis(),
    navigate:(String)->Unit={}) {
    val s=state.snapshot
    var ambient by rememberSaveable(s.target,s.ambient) { mutableIntStateOf(s.ambient ?: 10) }
    val observed=when(screen) {
        "noise" -> s.noiseObservedAt.takeIf { it>0 } ?: s.observedAt
        "listening" -> s.listeningObservedAt.takeIf { it>0 } ?: s.observedAt
        "devices" -> s.hostsObservedAt.takeIf { it>0 } ?: s.observedAt
        else -> s.observedAt
    }
    val enabled=state.canChange
    val refresh by rememberUpdatedState {
        if (!state.busy) onCommand(command(Action.REFRESH))
    }
    var pulling by remember { mutableStateOf(false) }
    TransformingLazyColumn(state=scroll,modifier=Modifier.fillMaxSize().testTag("watch-controls")
        .background(MaterialTheme.colorScheme.background)
        .semantics { customActions=listOf(CustomAccessibilityAction("Refresh") { refresh(); true }) }
        .pointerInput(scroll) {
            // Observe vertical pulls without consuming horizontal swipe-to-dismiss or rotary scrolling.
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed=false,pass=PointerEventPass.Initial)
                if (scroll.canScrollBackward) return@awaitEachGesture
                try {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                        val delta = change.position - first.position
                        if (delta.y < -8.dp.toPx() || kotlin.math.abs(delta.x) > 32.dp.toPx()) break
                        pulling = delta.y >= 56.dp.toPx()
                        if (!change.pressed) {
                            if (pulling && !scroll.canScrollBackward) refresh()
                            break
                        }
                    }
                } finally { pulling = false }
            }
        },
        contentPadding=PaddingValues(start=16.dp,end=16.dp,top=padding.calculateTopPadding()+8.dp,
            bottom=padding.calculateBottomPadding()+24.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        item {
            Label(when(screen) {
                "home" -> s.target?.name ?: "Headphones"
                "noise" -> "Noise"
                "listening" -> "Listening"
                else -> "Devices"
            })
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
                val color = if (state.reachable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                Canvas(Modifier.size(7.dp).semantics {
                    contentDescription = if(state.reachable) "Phone available" else "Phone offline"
                }) { drawCircle(color) }
                if (pulling || state.busy || s.pending != null) {
                    Text(if (pulling) "Release to sync" else "Syncing…",style=MaterialTheme.typography.bodySmall)
                } else {
                    if (screen == "home" || (state.reachable && s.connected && "BATTERY" !in s.unavailable)) s.battery?.let {
                        ChargeIcon(it,MaterialTheme.colorScheme.primary)
                        Text("$it%",style=MaterialTheme.typography.bodySmall)
                    }
                    val status = when {
                        !state.reachable -> {
                            val at = if (screen == "home" && s.batteryObservedAt > 0) s.batteryObservedAt else observed
                            if (at == 0L) "Offline" else "Offline · " + readingAge(at,now).removePrefix("Saved ")
                        }
                        screen == "home" && (!s.connected || "BATTERY" in s.unavailable) ->
                            readingAge(s.batteryObservedAt.takeIf { it > 0 } ?: observed, now)
                        !s.connected -> readingAge(observed,now)
                        screen == "home" && s.battery == null -> "Connected"
                        else -> null
                    }
                    if (status != null) Text(status,style=MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (s.target == null) item { Info("Select headphones on phone") }
        if(screen=="home") {
            item { Control("Noise control",true,navigation=true) { navigate("noise") } }
            item { Control("Listening mode",true,navigation=true) { navigate("listening") } }
            item { Control("Connected devices",true,navigation=true) { navigate("devices") } }
        } else if(screen=="noise") {
            NoiseMode.entries.forEach { mode -> item {
                ModeButton(mode.label(),s.noise==mode,enabled && s.noise!=null && s.noise!=mode && "NOISE" !in s.unavailable) {
                    onCommand(command(Action.NOISE).copy(noise=mode))
                }
            } }
            if(s.noise==NoiseMode.AMBIENT) {
                item { Label("Ambient level $ambient of 20") }
                item { Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    Button(onClick={ambient--},enabled=enabled && "NOISE" !in s.unavailable && ambient>1,modifier=Modifier.weight(1f)
                        .semantics { contentDescription="Decrease ambient level" }) { Text("−") }
                    Button(onClick={ambient++},enabled=enabled && "NOISE" !in s.unavailable && ambient<20,modifier=Modifier.weight(1f)
                        .semantics { contentDescription="Increase ambient level" }) { Text("+") }
                } }
                item { Control("Apply level $ambient",enabled && "NOISE" !in s.unavailable && ambient!=s.ambient) {
                    onCommand(command(Action.AMBIENT_LEVEL).copy(level=ambient))
                } }
            }

            s.unavailable["NOISE"]?.let { item { Info(it) } }
        } else if(screen=="listening") {
            s.modes.ifEmpty { ListeningMode.entries.toSet() }.forEach { mode -> item {
                ModeButton(mode.label(),s.listening==mode,enabled && mode in s.modes && s.listening!=null && s.listening!=mode && "BGM" !in s.unavailable && "CINEMA" !in s.unavailable) {
                    onCommand(command(Action.LISTENING).copy(listening=mode))
                }
            } }
            if(s.listening==ListeningMode.BACKGROUND && ListeningMode.BACKGROUND in s.modes) {
                item { Label("Room") }
                Room.entries.forEach { room -> item {
                    ModeButton(room.label(),s.room==room,enabled && s.room!=room && "BGM" !in s.unavailable && "CINEMA" !in s.unavailable) {
                        onCommand(command(Action.ROOM).copy(room=room))
                    }
                } }
            }
            listOf("BGM","CINEMA").mapNotNull { s.unavailable[it] }.distinct().forEach { item { Info(it) } }
        } else {
            if(s.hosts==null) item { Info("Pull down to sync") }
            s.hosts?.forEach { host ->
                item { SwitchButton(checked=host.connected,onCheckedChange={ value ->
                    onCommand(command(Action.HOST).copy(host=host.address,connected=value))
                },enabled=enabled && "DEVICES" !in s.unavailable,modifier=Modifier.fillMaxWidth(),
                    label={ Text(host.name.ifBlank { "Saved host" }) },
                    secondaryLabel={ Text(if(host.playback) "Audio source" else if(host.connected) "Connected" else "Saved host") }) }
                if(host.connected && !host.playback) item { Control("Use ${host.name} for audio",enabled && "DEVICES" !in s.unavailable) {
                    onCommand(command(Action.PLAYBACK).copy(host=host.address))
                } }
            }
            s.unavailable["DEVICES"]?.let { item { Info(it) } }
        }
        val issue = s.accessError ?: state.message?.takeUnless { it in setOf("Confirmed", "Refreshed") } ?: s.error
        if (issue != null) item { Info(issue) }
        if(screen!="home") item { Control("Back",true) { navigate("home") } }
    }
}
internal fun readingAge(observed: Long, now: Long): String {
    val minutes = (now - observed) / 60_000
    return when {
        observed == 0L -> "No saved reading"
        observed > now + DISPLAY_SKEW_MS -> "Saved reading"
        minutes == 0L -> "Saved just now"
        minutes < 60 -> "Saved ${minutes}m ago"
        minutes < 1440 -> "Saved ${minutes / 60}h ago"
        else -> "Saved ${compactSavedAge(observed,now)}"
    }
}
fun NoiseMode.label()=when(this) { NoiseMode.ANC->"Noise cancelling"; NoiseMode.AMBIENT->"Ambient"; NoiseMode.OFF->"Off" }
fun ListeningMode.label()=when(this) { ListeningMode.STANDARD->"Standard"; ListeningMode.BACKGROUND->"Background music"; ListeningMode.CINEMA->"Cinema" }
fun Room.label()=when(this) { Room.MY_ROOM->"My Room"; Room.LIVING_ROOM->"Living Room"; Room.CAFE->"Café" }
@Composable private fun Label(text:String)=Text(text,modifier=Modifier.fillMaxWidth(),textAlign=TextAlign.Center,style=MaterialTheme.typography.titleMedium)
@Composable private fun Info(text:String)=Text(text,modifier=Modifier.fillMaxWidth().semantics { liveRegion=LiveRegionMode.Polite },textAlign=TextAlign.Center,style=MaterialTheme.typography.bodySmall)
@Composable private fun Control(label:String,enabled:Boolean,navigation:Boolean=false,onClick:()->Unit) {
    Button(onClick=onClick,enabled=enabled,modifier=Modifier.fillMaxWidth(),
        colors=ButtonDefaults.filledTonalButtonColors()) {
        Text(label, modifier=Modifier.weight(1f))
        if (navigation) Text("›")
    }
}
@Composable private fun ModeButton(label:String,selected:Boolean,enabled:Boolean,onClick:()->Unit) {
    Button(onClick=onClick,enabled=enabled,modifier=Modifier.fillMaxWidth().semantics { this.selected=selected },
        colors=if(selected) ButtonDefaults.buttonColors(
            disabledContainerColor=MaterialTheme.colorScheme.primary,
            disabledContentColor=MaterialTheme.colorScheme.onPrimary) else ButtonDefaults.filledTonalButtonColors()) {
        if (selected) {
            val ink = MaterialTheme.colorScheme.onPrimary
            Canvas(Modifier.size(16.dp)) {
                val mid = Offset(size.width * .4f, size.height * .76f)
                drawLine(ink, Offset(1f, center.y), mid, 2.dp.toPx(), StrokeCap.Round)
                drawLine(ink, mid, Offset(size.width, size.height * .18f), 2.dp.toPx(), StrokeCap.Round)
            }
            Spacer(Modifier.width(6.dp))
        }
        Text(label, maxLines=2, overflow=TextOverflow.Ellipsis)
    }
}
