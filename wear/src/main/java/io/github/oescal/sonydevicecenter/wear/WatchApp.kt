package io.github.oescal.sonydevicecenter.wear

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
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
import io.github.oescal.sony.wear.*

@Composable
fun WatchApp(state: WatchState, initialScreen: String="home", onCommand: (Command)->Unit,
    command: (Action)->Command) {
    var screen by rememberSaveable { mutableStateOf(initialScreen) }
    val activity=LocalActivity.current
    val back={ if(screen=="home") activity?.finish() else screen="home"; Unit }
    BackHandler { back() }
    LaunchedEffect(screen) { onCommand(command(Action.REFRESH)) }
    MaterialTheme {
        val content: @Composable ()->Unit = {
            AppScaffold {
                val scroll=rememberTransformingLazyColumnState()
                LaunchedEffect(screen) { scroll.scrollToItem(0) }
                ScreenScaffold(scrollState=scroll) { padding ->
                    WatchControls(screen,state,onCommand,command,scroll,padding) { screen=it }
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
    navigate:(String)->Unit={}) {
    val s=state.snapshot
    var ambient by rememberSaveable(s.target,s.ambient) { mutableIntStateOf(s.ambient ?: 10) }
    val enabled=state.canChange
    TransformingLazyColumn(state=scroll,modifier=Modifier.fillMaxSize().testTag("watch-controls").background(MaterialTheme.colorScheme.background),
        contentPadding=PaddingValues(start=16.dp,end=16.dp,top=padding.calculateTopPadding()+8.dp,
            bottom=padding.calculateBottomPadding()+24.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
        item { Label(if(screen=="home") "Sony Device Center" else when(screen) {
            "noise"->"Noise control"; "listening"->"Listening mode"; else->"Connected devices"
        }) }
        item { Info(s.target?.name ?: "Select headphones on your Pixel") }
        item { Info(if(state.busy || s.pending!=null) "Updating… Waiting for confirmation" else
            if(!state.reachable) savedAge(s.observedAt) else if(s.connected) "Connected via Pixel · ${s.battery?.let { "$it%" } ?: "Battery unknown"}"
            else "${compactSavedAge(s.observedAt)} · Pixel available") }
        if(state.message!=null) item { Info(state.message) }
        s.error?.let { item { Info(it) } }
        s.accessError?.let { item { Info("$it Open the phone app to recover.") } }
        if(screen=="home") {
            item { Control("Noise control",true) { navigate("noise") } }
            item { Control("Listening mode",true) { navigate("listening") } }
            item { Control("Connected devices",true) { navigate("devices") } }
        } else if(screen=="noise") {
            if(s.noise!=null) {
                NoiseMode.entries.forEach { mode -> item {
                    ModeButton(mode.label(),s.noise==mode,enabled && "NOISE" !in s.unavailable) {
                        onCommand(command(Action.NOISE).copy(noise=mode))
                    }
                } }
                if(s.noise==NoiseMode.AMBIENT) {
                    item { Label("Ambient level $ambient of 20") }
                    item { Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        Button(onClick={ambient--},enabled=enabled && ambient>1,modifier=Modifier.weight(1f)
                            .semantics { contentDescription="Decrease ambient level" }) { Text("−") }
                        Button(onClick={ambient++},enabled=enabled && ambient<20,modifier=Modifier.weight(1f)
                            .semantics { contentDescription="Increase ambient level" }) { Text("+") }
                    } }
                    item { Control("Apply level $ambient",enabled && "NOISE" !in s.unavailable && ambient!=s.ambient) {
                        onCommand(command(Action.AMBIENT_LEVEL).copy(level=ambient))
                    } }
                }
            } else item { Info("Noise control support has not been confirmed.") }
            s.unavailable["NOISE"]?.let { item { Info(it) } }
        } else if(screen=="listening") {
            s.modes.forEach { mode -> item {
                ModeButton(mode.label(),s.listening==mode,enabled && "BGM" !in s.unavailable && "CINEMA" !in s.unavailable) {
                    onCommand(command(Action.LISTENING).copy(listening=mode))
                }
            } }
            if(s.modes.isEmpty()) item { Info("Listening mode support has not been confirmed.") }
            if(s.listening==ListeningMode.BACKGROUND && ListeningMode.BACKGROUND in s.modes) {
                item { Label("Room") }
                Room.entries.forEach { room -> item {
                    ModeButton(room.label(),s.room==room,enabled && "BGM" !in s.unavailable) {
                        onCommand(command(Action.ROOM).copy(room=room))
                    }
                } }
            }
            listOf("BGM","CINEMA").mapNotNull { s.unavailable[it] }.distinct().forEach { item { Info(it) } }
        } else {
            if(s.hosts==null) item { Info("Device management support has not been confirmed.") }
            s.hosts?.forEach { host ->
                item { SwitchButton(checked=host.connected,onCheckedChange={ value ->
                    onCommand(command(Action.HOST).copy(host=host.address,connected=value))
                },enabled=enabled && "DEVICES" !in s.unavailable,modifier=Modifier.fillMaxWidth(),
                    label={ Text(host.name.ifBlank { host.address }) },
                    secondaryLabel={ Text(if(host.playback) "Current audio source" else if(host.connected) "Connected" else "Saved host") }) }
                if(host.connected && !host.playback) item { Control("Play on ${host.name}",enabled && "DEVICES" !in s.unavailable) {
                    onCommand(command(Action.PLAYBACK).copy(host=host.address))
                } }
            }
            s.unavailable["DEVICES"]?.let { item { Info(it) } }
            item { Info("Disconnecting this Pixel may end control. Headphone selection stays on the phone.") }
        }
        item { Control(if(state.busy) "Refreshing…" else "Refresh",!state.busy) { onCommand(command(Action.REFRESH)) } }
        if(screen!="home") item { Control("Back",true) { navigate("home") } }
    }
}
fun savedAge(observed:Long,now:Long=System.currentTimeMillis()):String = if(observed==0L) "Offline · No saved reading"
    else "Saved · ${((now-observed).coerceAtLeast(0)/60_000)} min ago · Pixel unreachable"
fun NoiseMode.label()=when(this) { NoiseMode.ANC->"Noise cancelling"; NoiseMode.AMBIENT->"Ambient"; NoiseMode.OFF->"Off" }
fun ListeningMode.label()=when(this) { ListeningMode.STANDARD->"Standard"; ListeningMode.BACKGROUND->"Background music"; ListeningMode.CINEMA->"Cinema" }
fun Room.label()=when(this) { Room.MY_ROOM->"My Room"; Room.LIVING_ROOM->"Living Room"; Room.CAFE->"Café" }
@Composable private fun Label(text:String)=Text(text,modifier=Modifier.fillMaxWidth(),textAlign=TextAlign.Center,style=MaterialTheme.typography.titleMedium)
@Composable private fun Info(text:String)=Text(text,modifier=Modifier.fillMaxWidth().semantics { liveRegion=LiveRegionMode.Polite },textAlign=TextAlign.Center,style=MaterialTheme.typography.bodySmall)
@Composable private fun Control(label:String,enabled:Boolean,onClick:()->Unit) {
    Button(onClick=onClick,enabled=enabled,modifier=Modifier.fillMaxWidth()) { Text(label) }
}
@Composable private fun ModeButton(label:String,selected:Boolean,enabled:Boolean,onClick:()->Unit) {
    Button(onClick=onClick,enabled=enabled,modifier=Modifier.fillMaxWidth().semantics { this.selected=selected },
        colors=if(selected) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors()) {
        Text(if(selected) "$label · Selected" else label)
    }
}
