@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.oescal.sonydevicecenter.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import io.github.oescal.sony.protocol.*
import io.github.oescal.sonydevicecenter.R
import io.github.oescal.sonydevicecenter.data.*
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface UiAction {
    data object Permission : UiAction
    data object BluetoothSettings : UiAction
    data object Connect : UiAction
    data object Disconnect : UiAction
    data object Refresh : UiAction
    data object DismissError : UiAction
    data class Select(val device: PairedHeadphone) : UiAction
    data class Noise(val mode: NoiseMode, val level: Int? = null) : UiAction
    data class Listening(val mode: ListeningMode, val room: Room? = null) : UiAction
    data class Eq(val value: Equalizer) : UiAction
    data class Preset(val id: Int) : UiAction
    data class Dsee(val enabled: Boolean) : UiAction
    data class Speak(val enabled: Boolean) : UiAction
    data class Adaptive(val enabled: Boolean) : UiAction
    data class AutoOff(val value: AutoPowerOff) : UiAction
    data class AddTile(val toggle: HeadphoneToggle) : UiAction
    data class HostConnection(val address: String, val connected: Boolean) : UiAction
    data class PlaybackHost(val address: String) : UiAction
}

@Composable
fun DeviceCenterScreen(state: AppState, onAction: (UiAction) -> Unit, section: String = "") {
    var picker by rememberSaveable { mutableStateOf(false) }
    var licenses by rememberSaveable { mutableStateOf(false) }
    val grid = rememberLazyGridState()
    val headphone = state.headphone
    val noise = headphone.noise
    val connected = state.connection == Connection.CONNECTED
    val enabled = connected && state.pending == null && state.access == Access.READY
    LaunchedEffect(section, connected) {
        if (section.isNotEmpty() && connected) {
            val index = if (section == "listening") {
                if (headphone.listeningMode != null) 2 else 0
            } else if (headphone.noise != null) 2 + if (headphone.listeningMode != null) 1 else 0 else 0
            grid.animateScrollToItem(index)
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Device Center", fontWeight = FontWeight.SemiBold) }, actions = {
                if (connected) TextButton(onClick = { onAction(UiAction.Refresh) }, enabled = state.pending == null) { Text("Refresh") }
            })
        }
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(360.dp), state = grid,
            modifier = Modifier.fillMaxSize().padding(padding).testTag("controls-grid"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "intro") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("YOUR SOUND, SIMPLIFIED", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text("Make room\nfor your sound.", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
                    if (state.pending != null) Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(20.dp)) {
                        Row(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("${state.pending}…", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (state.error != null) Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(20.dp)) {
                        Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                            Text(state.error, color = MaterialTheme.colorScheme.onErrorContainer)
                            Row {
                                TextButton(onClick = { onAction(UiAction.Refresh) }, enabled = state.pending == null && state.access == Access.READY) { Text("Retry") }
                                TextButton(onClick = { onAction(UiAction.DismissError) }) { Text("Dismiss") }
                            }
                        }
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }, key = "headphones") {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = RoundedCornerShape(32.dp)) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(if (connected) "CONNECTED" else if (state.connection == Connection.CONNECTING) "CONNECTING" else "HEADPHONES", style = MaterialTheme.typography.labelMedium)
                                Text(headphone.model.ifBlank { state.selected?.name ?: "A little more you." }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                                Text(if (connected) "${batteryText(headphone.battery)}${headphone.firmware?.let { "  ·  Firmware $it" }.orEmpty()}"
                                     else "Choose your paired Sony headphones.", style = MaterialTheme.typography.bodyMedium)
                            }
                            Icon(painterResource(R.drawable.ic_headphones), null, Modifier.padding(start = 12.dp).size(72.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        if (state.access != Access.READY) {
                            Text(state.access.explanation, style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = { onAction(if (state.access == Access.PERMISSION) UiAction.Permission else UiAction.BluetoothSettings) }) {
                                Text(if (state.access == Access.PERMISSION) "Allow Nearby devices" else "Bluetooth settings")
                            }
                        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { picker = true }, enabled = state.pending == null) { Text("Choose headphones") }
                            if (state.selected != null) {
                                if (connected) Button(onClick = { onAction(UiAction.Disconnect) }, enabled = state.pending == null,
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer,
                                        contentColor = MaterialTheme.colorScheme.onErrorContainer)) { Text("Disconnect") }
                                else FilledTonalButton(onClick = { onAction(UiAction.Connect) }, enabled = state.pending == null) { Text("Connect") }
                            }
                        }
                    }
                }
            }
            if (connected) {
                if (headphone.listeningMode != null) item(key = "listening") {
                    Section("Listening mode", "A different space for every moment.") {
                        val available = headphone.listeningAvailable
                        ModeChoices(headphone.listeningModes, headphone.listeningMode, { it.label }, enabled && available) { onAction(UiAction.Listening(it)) }
                        if (headphone.listeningMode == ListeningMode.BACKGROUND) {
                            Text("ROOM SIZE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            ModeChoices(Room.entries, headphone.room, { it.label }, enabled && available) { onAction(UiAction.Listening(ListeningMode.BACKGROUND, it)) }
                        }
                        Unavailable(headphone, Feature.BGM, Feature.CINEMA)
                    }
                }
                if (noise != null) item(key = "noise") {
                    Section("Your surroundings", "Let the outside in. Or leave it out.") {
                        ModeChoices(NoiseMode.entries, noise.mode, { it.label }, enabled && Feature.NOISE !in headphone.unavailable) { onAction(UiAction.Noise(it)) }
                        if (noise.mode == NoiseMode.AMBIENT) BandSlider("Ambient level", noise.level, 1..20, enabled && Feature.NOISE !in headphone.unavailable, suffix = "/ 20") {
                            onAction(UiAction.Noise(NoiseMode.AMBIENT, it))
                        }
                        Unavailable(headphone, Feature.NOISE)
                    }
                }
                if (headphone.equalizer != null) item(span = { GridItemSpan(maxLineSpan) }, key = "equalizer") {
                    EqualizerSection(headphone, enabled, onAction)
                }
                headphone.hosts?.let { hosts -> item(key = "hosts") {
                    Section("Connected devices", "Choose the devices your headphones connect to.") {
                        if (hosts.isEmpty()) Text("The headphones have no saved devices.")
                        hosts.forEach { host ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                FeatureSwitch(host.name, "${host.address} · ${if (host.playback) "Audio source" else if (host.connected) "Connected" else "Disconnected"}",
                                    host.connected, enabled && Feature.DEVICES !in headphone.unavailable) {
                                    onAction(UiAction.HostConnection(host.address, it))
                                }
                                if (host.connected && !host.playback) OutlinedButton(
                                    onClick = { onAction(UiAction.PlaybackHost(host.address)) },
                                    enabled = enabled && Feature.DEVICES !in headphone.unavailable,
                                    modifier = Modifier.semantics { contentDescription = "Use ${host.name} for audio" }
                                ) { Text("Use for audio") }
                            }
                        }
                        Text("Disconnecting this phone also closes its control connection.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Unavailable(headphone, Feature.DEVICES)
                    }
                } }
                if (headphone.dsee != null || headphone.speak != null || headphone.adaptive != null || headphone.autoOff != null) item(key = "features") {
                    Section("The finer details", "Small adjustments. Your kind of listening.") {
                        headphone.dsee?.let { FeatureSwitch("DSEE Extreme", if (it) "Auto · restore detail in compressed audio" else "Off · restore detail in compressed audio", it, enabled && Feature.DSEE !in headphone.unavailable) { value -> onAction(UiAction.Dsee(value)) } }
                        headphone.speak?.let { FeatureSwitch("Speak-to-Chat", "Pause for a conversation", it, enabled && Feature.SPEAK !in headphone.unavailable) { value -> onAction(UiAction.Speak(value)) } }
                        headphone.adaptive?.let { FeatureSwitch("Adaptive Volume", "Adjust volume to your surroundings", it, enabled && Feature.ADAPTIVE !in headphone.unavailable) { value -> onAction(UiAction.Adaptive(value)) } }
                        headphone.autoOff?.let { value ->
                            Text("Auto power off", style = MaterialTheme.typography.titleMedium)
                            ModeChoices(headphone.autoOffOptions, value, { it.label }, enabled && Feature.AUTO_OFF !in headphone.unavailable) { onAction(UiAction.AutoOff(it)) }
                            if (headphone.autoOffOptions.size < 2) Text("Only the current option is available. Refresh to load power-off options.", style = MaterialTheme.typography.bodySmall)
                        }
                        Unavailable(headphone, Feature.DSEE, Feature.SPEAK, Feature.ADAPTIVE, Feature.AUTO_OFF)
                    }
                }
                if (headphone.unavailable.isNotEmpty()) item(key = "unavailable") {
                    Section("Some settings are unavailable", "The headphones did not return every setting.") {
                        Text("${headphone.unavailable.keys.joinToString { featureName(it) }}. Refresh to try again.", style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = { onAction(UiAction.Refresh) }, enabled = enabled) { Text("Refresh settings") }
                    }
                }
            } else if (state.pending == null && state.access == Access.READY) item(span = { GridItemSpan(maxLineSpan) }, key = "setup") {
                Section("Ready when you are", "Pair your headphones in Android settings, then choose them above.") {
                    Text("Listening modes, noise control and your equalizer appear once the headphones are connected.", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { onAction(UiAction.BluetoothSettings) }) { Text("Open Bluetooth settings") }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }, key = "tiles") {
                Section("One swipe away", "Add quick controls to your Quick Settings panel.") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HeadphoneToggle.entries.forEach { toggle ->
                            OutlinedButton(onClick = { onAction(UiAction.AddTile(toggle)) }) { Text("Add ${toggle.label.lowercase()} tile") }
                        }
                    }
                    Text("Each tile toggles its mode. Turning it off restores Off or Standard. Long-press to open its controls here.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }, key = "footer") {
                TextButton(onClick = { licenses = true }) { Text("Independent & open source · Licenses", style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
    if (picker) AlertDialog(onDismissRequest = { picker = false }, title = { Text("Your paired headphones") }, text = {
        Column(Modifier.heightIn(max = 400.dp).verticalScrollCompat(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.devices.isEmpty()) Text("No paired devices found. Pair your headphones in Android Bluetooth settings.")
            state.devices.forEach { device ->
                TextButton(onClick = { picker = false; onAction(UiAction.Select(device)) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(device.name, style = MaterialTheme.typography.titleMedium)
                        Text(device.address, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { picker = false; onAction(UiAction.BluetoothSettings) }) { Text("Bluetooth settings") } },
        dismissButton = { TextButton(onClick = { picker = false }) { Text("Close") } })
    if (licenses) {
        val context = LocalContext.current
        val notice by produceState("Loading notices…") {
            value = withContext(Dispatchers.IO) {
                listOf("THIRD_PARTY_NOTICES.md", "LICENSE", "NULLPOINT-LICENSE.txt", "NULLPOINT-NOTICE.txt").joinToString("\n\n") { file ->
                    context.assets.open(file).bufferedReader().use { it.readText() }
                }
            }
        }
        AlertDialog(onDismissRequest = { licenses = false }, title = { Text("Open source licenses") }, text = {
            Text(notice, modifier = Modifier.heightIn(max = 400.dp).verticalScrollCompat(), style = MaterialTheme.typography.bodySmall)
        }, confirmButton = { TextButton(onClick = { licenses = false }) { Text("Close") } })
    }
}

@Composable
private fun Modifier.verticalScrollCompat(): Modifier = this.then(Modifier.verticalScroll(rememberScrollState()))

@Composable
private fun Section(title: String, subtitle: String, content: @Composable ColumnScope.() -> Unit) {
    Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(20.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}

@Composable
private fun <T> ModeChoices(choices: List<T>, selected: T?, label: (T) -> String, enabled: Boolean, change: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (choice in choices) ToggleButton(checked = choice == selected, onCheckedChange = { if (choice != selected) change(choice) }, enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp).semantics { role = Role.RadioButton }) { Text(label(choice)) }
    }
}

@Composable
private fun FeatureSwitch(title: String, subtitle: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = change, enabled = enabled, modifier = Modifier.semantics { contentDescription = title })
    }
}

@Composable
private fun BandSlider(label: String, confirmed: Int, range: IntRange, enabled: Boolean, suffix: String = "dB", commit: (Int) -> Unit) {
    var preview by remember(confirmed) { mutableFloatStateOf(confirmed.toFloat()) }
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text("${preview.roundToInt()} $suffix", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        val sliderState = remember { SliderState(confirmed.toFloat(), (range.last - range.first - 1).coerceAtLeast(0), trackRange = range.first.toFloat()..range.last.toFloat()) }
        LaunchedEffect(confirmed, enabled) { preview = confirmed.toFloat(); sliderState.value = confirmed.toFloat() }
        Slider(state = sliderState, onValueChange = { sliderState.value = it; preview = it }, onValueChangeFinished = { commit(preview.roundToInt()) }, enabled = enabled,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label; stateDescription = "${preview.roundToInt()} $suffix" })
    }
}

@Composable
private fun EqualizerSection(state: HeadphoneState, enabled: Boolean, onAction: (UiAction) -> Unit) {
    val eq = state.equalizer ?: return
    var editing by rememberSaveable { mutableStateOf(false) }
    val locked = state.listeningMode != null && state.listeningMode != ListeningMode.STANDARD
    val available = enabled && !locked && Feature.EQ !in state.unavailable
    Section("Equalizer", if (eq.tenBand) "Ten bands. Every detail, in balance." else "Shape your sound, from bass to treble.") {
        val primary = MaterialTheme.colorScheme.primary
        val track = MaterialTheme.colorScheme.surfaceContainerHighest
        Canvas(Modifier.fillMaxWidth().height(80.dp).semantics { contentDescription = "Current equalizer: ${eq.labels.zip(eq.bands).joinToString { "${it.first} hertz ${it.second} decibels" }}" }) {
            val spacing = size.width / eq.bands.size
            eq.bands.forEachIndexed { index, value ->
                val x = spacing * (index + 0.5f)
                drawLine(track, Offset(x, 8.dp.toPx()), Offset(x, size.height - 8.dp.toPx()), spacing.coerceAtMost(24.dp.toPx()) * 0.55f, StrokeCap.Round)
                val height = ((value - eq.range.first + 1f) / (eq.range.last - eq.range.first + 2f)) * (size.height - 16.dp.toPx())
                drawLine(primary, Offset(x, size.height - 8.dp.toPx()), Offset(x, size.height - 8.dp.toPx() - height), spacing.coerceAtMost(24.dp.toPx()) * 0.55f, StrokeCap.Round)
            }
        }
        ModeChoices(state.presets, state.presets.firstOrNull { it.id == eq.preset }, { it.name }, available) { onAction(UiAction.Preset(it.id)) }
        if (locked) Text("Switch to Standard to adjust the equalizer.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Unavailable(state, Feature.EQ)
        OutlinedButton(onClick = { editing = !editing }, enabled = available) { Text(if (editing) "Close band editor" else "Edit bands") }
        if (editing) {
            if (!eq.tenBand) BandSlider("Clear Bass", eq.clearBass, -10..10, available) { onAction(UiAction.Eq(eq.copy(clearBass = it))) }
            eq.bands.forEachIndexed { index, value ->
                BandSlider("${eq.labels[index]} Hz", value, eq.range, available) { updated ->
                    onAction(UiAction.Eq(eq.copy(bands = eq.bands.mapIndexed { i, old -> if (i == index) updated else old })))
                }
            }
        }
    }
}

@Composable
private fun Unavailable(state: HeadphoneState, vararg features: Feature) {
    if (features.any { it in state.unavailable }) Text("Temporarily unavailable. Refresh to try again.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}
private fun batteryText(value: Battery?): String = when {
    value == null -> "Battery unavailable"
    value.left != null || value.right != null -> "L ${value.left?.let { "$it%" } ?: "—"}  R ${value.right?.let { "$it%" } ?: "—"}${value.case?.let { "  Case $it%" }.orEmpty()}"
    value.main != null -> "${value.main}% battery"
    else -> "Battery unavailable"
}
private fun featureName(value: Feature) = when (value) {
    Feature.BATTERY -> "Battery"; Feature.NOISE -> "Noise control"; Feature.EQ -> "Equalizer"
    Feature.DSEE -> "DSEE Extreme"; Feature.SPEAK -> "Speak-to-Chat"; Feature.ADAPTIVE -> "Adaptive Volume"
    Feature.AUTO_OFF -> "Auto power off"; Feature.BGM -> "Background music"; Feature.CINEMA -> "Cinema"
    Feature.DEVICES -> "Connected devices"
}

@Preview(showBackground = true)
@Composable
private fun DeviceCenterPreview() = DeviceCenterTheme(dynamic = false) {
    DeviceCenterScreen(AppState(access = Access.READY, connection = Connection.CONNECTED,
        headphone = HeadphoneState(model = "WH-1000XM6", firmware = "3.1.5", battery = Battery(main = 82),
            noise = Noise(NoiseMode.ANC, 10), bgm = false, cinema = false,
            equalizer = Equalizer(0xa0, List(10) { listOf(1, 2, 1, 0, -1)[it % 5] }, true),
            presets = listOf(Preset(0, "Off"), Preset(0xa0, "Custom")), dsee = true, speak = false,
            autoOff = AutoPowerOff.WHEN_REMOVED)), {})
}
