@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package io.github.oescal.sonydevicecenter.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import io.github.oescal.sony.protocol.*
import io.github.oescal.sonydevicecenter.R
import io.github.oescal.sonydevicecenter.firmware.FirmwareStatus
import io.github.oescal.sonydevicecenter.data.*
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface UiAction {
    data class DiscardFirmware(val shown: FirmwareStatus) : UiAction
    data class ReleaseNotes(val model: String) : UiAction
    data object CheckFirmware : UiAction
    data object SoundConnect : UiAction
    data object EnableAlerts : UiAction
    data object Permission : UiAction
    data object BluetoothSettings : UiAction
    data object Connect : UiAction
    data object PowerOff : UiAction
    data class Pairing(val enabled: Boolean) : UiAction
    data object Disconnect : UiAction
    data object Cancel : UiAction
    data object Refresh : UiAction
    data object ReadEqualizer : UiAction
    data object DismissError : UiAction
    data class Select(val device: PairedHeadphone) : UiAction
    data class Noise(val mode: NoiseMode, val level: Int? = null) : UiAction
    data class Listening(val mode: ListeningMode, val room: Room? = null) : UiAction
    data class Eq(val value: Equalizer, val band: Int? = null) : UiAction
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
fun DeviceCenterScreen(state: AppState, onAction: (UiAction) -> Unit, section: String = "",
                       firmware: FirmwareStatus? = null) {
    var showUpdate by rememberSaveable(firmware?.address) { mutableStateOf(false) }
    val banner = firmware?.banner == true
    var picker by rememberSaveable { mutableStateOf(false) }
    var details by rememberSaveable { mutableStateOf(false) }
    var expandedHosts by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var licenses by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val grid = rememberLazyGridState()
    val live = state.headphone
    val headphone = live.withPrevious(state.retained)
    var confirm by remember(state.selected) { mutableStateOf<UiAction?>(null) }
    val placeholder = if (state.enriching || state.pending != null) "Syncing…" else "No reading"
    fun summary(text: String?, current: Boolean) = when {
        text == null -> placeholder
        current && state.connection == Connection.CONNECTED -> text
        else -> "Saved · $text"
    }
    val noise = headphone.noise
    val connected = state.connection == Connection.CONNECTED
    val reconnecting = state.pending == "Reconnecting"
    // Preserve card size, disclosure and scroll position across an automatic reconnect.
    // Only the live connection may enable a control.
    val compactHeader = connected || reconnecting
    val showReadIssues = connected && state.pending == null && !state.enriching
    val enabled = connected && state.pending == null && state.access == Access.READY
    val hasListening = headphone.listeningMode != null || headphone.listeningFeatures?.isNotEmpty() == true
    LaunchedEffect(section, banner) {
        // The lazy grid anchors the previously visible card when a new first item arrives.
        if (banner && (section == "firmware" || grid.firstVisibleItemIndex <= 1)) grid.scrollToItem(0)
    }
    LaunchedEffect(section, compactHeader, noise != null, hasListening, banner) {
        if (compactHeader) when {
            section == "listening" && hasListening -> grid.animateScrollToItem(if (banner) 3 else 2)
            section == "noise" && noise != null -> grid.animateScrollToItem(if (banner) 2 else 1)
        }
    }
    LaunchedEffect(state.error) {
        state.error?.let { message ->
            if (snackbar.showSnackbar(message, actionLabel = if (connected) "Refresh" else null,
                    withDismissAction = true, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
                onAction(UiAction.Refresh)
            else onAction(UiAction.DismissError)
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(stringResource(R.string.app_name), fontWeight = FontWeight.SemiBold) }, actions = {
                if (state.selected != null) IconButton(onClick = { confirm = UiAction.PowerOff },
                    enabled = enabled && live.powerOffSupported) {
                    Icon(painterResource(R.drawable.ic_power), "Power off")
                }
            })
        }, snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        val refresh = {
            if (state.pending == null && state.selected != null && state.access == Access.READY) onAction(UiAction.Refresh)
        }
        PullToRefreshBox(isRefreshing = state.pending == "Refreshing", onRefresh = refresh,
            modifier = Modifier.fillMaxSize().padding(padding)) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(360.dp), state = grid,
            modifier = Modifier.fillMaxSize().testTag("controls-grid").semantics {
                if (state.selected != null) customActions = listOf(CustomAccessibilityAction("Refresh") { refresh(); true })
            },
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (firmware != null && banner) item(span = { GridItemSpan(maxLineSpan) }, key = "firmware-alert") {
                FirmwareBanner(firmware, { showUpdate = true }, { onAction(UiAction.DiscardFirmware(firmware)) })
            }
            if (!connected && state.selected == null) item(span = { GridItemSpan(maxLineSpan) }, key = "intro") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("YOUR SOUND, SIMPLIFIED", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(if (state.connection == Connection.CONNECTING) "Connecting to your headphones" else "Make room for your sound.",
                        style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
                    if (state.pending != null) Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("${state.pending}…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }, key = "headphones") {
                var expanded by rememberSaveable(compactHeader, state.access) { mutableStateOf(!compactHeader) }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = RoundedCornerShape(if (compactHeader) 24.dp else 32.dp)) {
                    Column(Modifier.padding(if (compactHeader) 16.dp else 24.dp), verticalArrangement = Arrangement.spacedBy(if (compactHeader) 10.dp else 16.dp)) {
                        Row(Modifier.disclosure("Headphones", expanded) { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(when {
                                    reconnecting -> "RECONNECTING"
                                    connected -> "CONNECTED"
                                    state.connection == Connection.CONNECTING -> "CONNECTING"
                                    state.selected != null -> "DISCONNECTED"
                                    else -> "HEADPHONES"
                                }, style = MaterialTheme.typography.labelMedium)
                                Text(headphone.model.ifBlank { state.selected?.name ?: "Sony headphones" },
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold)
                                if (state.selected != null) BatteryIndicator(headphone.battery,
                                    !connected || live.battery == null || Feature.BATTERY in live.unavailable)
                                else Text("Choose your paired Sony headphones.", style = MaterialTheme.typography.bodyMedium)
                                if (connected && state.enriching) Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                    Text("Loading other settings…", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Icon(painterResource(R.drawable.ic_headphones), null,
                                Modifier.padding(start = 8.dp).size(36.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Chevron(expanded)
                        }
                        if (state.connection == Connection.CONNECTING && state.pending != null && !reconnecting)
                            HeadphoneCardButton("Cancel") { onAction(UiAction.Cancel) }
                        if (expanded) {
                            if (state.access != Access.READY) {
                                Text(state.access.explanation, style = MaterialTheme.typography.bodyMedium)
                                Button(onClick = { onAction(if (state.access == Access.PERMISSION) UiAction.Permission else UiAction.BluetoothSettings) }) {
                                    Text(if (state.access == Access.PERMISSION) "Allow Nearby devices" else "Bluetooth settings")
                                }
                            } else if (compactHeader) {
                                HeadphoneCardButton("Device details", enabled = state.pending == null) { details = true }
                            } else if (state.connection != Connection.CONNECTING) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { picker = true }, enabled = state.pending == null) { Text("Choose headphones") }
                                if (state.selected != null) FilledTonalButton(onClick = { onAction(UiAction.Connect) }, enabled = state.pending == null) { Text("Connect") }
                            }
                        }
                    }
                }
            }
            if (connected || state.selected != null) {
                item(key = "noise") {
                    Section("Noise control", summary(noise?.mode?.label ?: state.savedNoise,
                        live.noise != null && Feature.NOISE !in live.unavailable), initiallyExpanded = section != "listening",
                        pending = state.pending?.takeIf { it.contains("noise", true) }) {
                        ModeChoices(NoiseMode.entries, noise?.mode, { it.label }, enabled && live.noise != null && Feature.NOISE !in headphone.unavailable) { onAction(UiAction.Noise(it)) }
                        if (noise?.mode == NoiseMode.AMBIENT) BandSlider("Ambient level", noise.level, 1..20,
                            enabled && live.noise != null && Feature.NOISE !in headphone.unavailable, suffix = "/ 20",
                            requestValue = (state.sliderRequest as? SliderRequest.Ambient)?.level, requestedLabel = "Requested ambient level",
                            targetKey = state.selected?.address.orEmpty()) {
                            onAction(UiAction.Noise(NoiseMode.AMBIENT, it))
                        }
                        if (showReadIssues) Unavailable(headphone, Feature.NOISE)
                    }
                }
                item(key = "listening") {
                    Section("Listening mode", summary(headphone.listeningMode?.label ?: state.savedListening, live.listeningAvailable), initiallyExpanded = section == "listening",
                        pending = state.pending?.takeIf { it.contains("listening", true) }) {
                        val available = live.listeningAvailable
                        ModeChoices(headphone.listeningModes.ifEmpty { ListeningMode.entries }, headphone.listeningMode, { it.label }, enabled && available) { onAction(UiAction.Listening(it)) }
                        if (headphone.listeningMode == ListeningMode.BACKGROUND) {
                            Text("ROOM SIZE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            ModeChoices(Room.entries, headphone.room, { it.label }, enabled && available) { onAction(UiAction.Listening(ListeningMode.BACKGROUND, it)) }
                        }
                        if (showReadIssues) Unavailable(headphone, Feature.BGM, Feature.CINEMA)
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }, key = "equalizer") {
                    val liveMode = live.listeningFeatures?.isEmpty() == true || live.listeningAvailable
                    EqualizerSection(headphone, enabled && liveMode && (live.equalizer != null || headphone.equalizer == null),
                        state.enriching, state.pending?.takeIf { it.contains("equalizer",true) || it == "Updating preset" },
                        state.sliderRequest as? SliderRequest.Band, state.selected?.address.orEmpty(), onAction,
                        saved = live.equalizer == null && headphone.equalizer != null)
                }
                item(key = "hosts") {
                    val hosts = headphone.hosts.orEmpty()
                    Section("Connected devices", summary(headphone.hosts?.let { "${hosts.count { it.connected }} connected" },
                        live.hosts != null && Feature.DEVICES !in live.unavailable),
                        pending = state.pending?.takeIf { it.contains("device", true) || it.contains("pairing") }) {
                        val pairing = live.pairing == true
                        FilledTonalButton(onClick = {
                            if (pairing) onAction(UiAction.Pairing(false)) else confirm = UiAction.Pairing(true)
                        }, enabled = enabled && live.hosts != null && Feature.DEVICES !in live.unavailable) {
                            Text(if (pairing) "Stop pairing" else "Pair new device")
                        }
                        if (pairing) Text("Select the headphones in the other device’s Bluetooth settings.")
                        if (live.hosts == null && hosts.isNotEmpty()) Text("Saved devices", style = MaterialTheme.typography.labelMedium)
                        if (hosts.isEmpty()) Text(if (live.hosts == null) placeholder else "No saved devices.")
                        hosts.forEach { host ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                val deviceUnavailable = live.hosts == null || Feature.DEVICES in headphone.unavailable
                                FeatureSwitch(host.name.ifBlank { "Saved device" },
                                    if (host.playback) "Connected · Audio source" else if (host.connected) "Connected" else "Saved host",
                                    host.connected, enabled && !deviceUnavailable,
                                    disabledReason = switchDisabledReason(state, deviceUnavailable, "Refresh connected devices")) {
                                    onAction(UiAction.HostConnection(host.address, it))
                                }
                                TextButton(onClick = {
                                    expandedHosts = if (host.address in expandedHosts) expandedHosts - host.address else expandedHosts + host.address
                                }) { Text(if (host.address in expandedHosts) "Hide address" else "Device address") }
                                if (host.address in expandedHosts) Text(host.address, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (host.connected && !host.playback) OutlinedButton(
                                    onClick = { onAction(UiAction.PlaybackHost(host.address)) },
                                    enabled = enabled && live.hosts != null && Feature.DEVICES !in headphone.unavailable,
                                    modifier = Modifier.semantics { contentDescription = "Use ${host.name.ifBlank { "saved device" }} for audio" }
                                ) { Text("Use for audio") }
                            }
                        }
                        Text("Disconnecting this phone also closes its control connection.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (showReadIssues) Unavailable(headphone, Feature.DEVICES)
                    }
                }
                item(key = "features") {
                    Section("Audio features", listOfNotNull(headphone.dsee?.let { "DSEE" }, headphone.speak?.let { "Speak-to-Chat" },
                        headphone.adaptive?.let { "Adaptive Volume" }, headphone.autoOff?.let { "Auto power off" }).joinToString(" · ").ifBlank { placeholder },
                        pending = state.pending?.takeIf { text -> listOf("DSEE", "Speak", "Adaptive", "auto power").any { text.contains(it, true) } }) {
                        if (live.dsee != headphone.dsee || live.speak != headphone.speak ||
                            live.adaptive != headphone.adaptive || live.autoOff != headphone.autoOff)
                            Text("Saved settings", style = MaterialTheme.typography.labelMedium)
                        if (headphone.dsee == null && headphone.speak == null && headphone.adaptive == null && headphone.autoOff == null) Text(placeholder)
                        headphone.dsee?.let { value ->
                            val unavailable = live.dsee == null || Feature.DSEE in headphone.unavailable
                            FeatureSwitch("DSEE Extreme", if (value) "Auto · restore detail in compressed audio" else "Off · restore detail in compressed audio",
                                value, enabled && !unavailable, switchDisabledReason(state, unavailable, "Refresh this setting")) { onAction(UiAction.Dsee(it)) }
                        }
                        headphone.speak?.let { value ->
                            val unavailable = live.speak == null || Feature.SPEAK in headphone.unavailable
                            FeatureSwitch("Speak-to-Chat", "Pause for a conversation", value, enabled && !unavailable,
                                switchDisabledReason(state, unavailable, "Refresh this setting")) { onAction(UiAction.Speak(it)) }
                        }
                        headphone.adaptive?.let { value ->
                            val unavailable = live.adaptive == null || Feature.ADAPTIVE in headphone.unavailable
                            FeatureSwitch("Adaptive Volume", "Adjust volume to your surroundings", value, enabled && !unavailable,
                                switchDisabledReason(state, unavailable, "Refresh this setting")) { onAction(UiAction.Adaptive(it)) }
                        }
                        headphone.autoOff?.let { value ->
                            Text("Auto power off", style = MaterialTheme.typography.titleMedium)
                            ModeChoices(headphone.autoOffOptions, value, { it.label }, enabled && live.autoOff != null && Feature.AUTO_OFF !in headphone.unavailable) { onAction(UiAction.AutoOff(it)) }
                            if (headphone.autoOffOptions.size < 2) Text("Only the current option is available. Refresh to load power-off options.", style = MaterialTheme.typography.bodySmall)
                        }
                        if (showReadIssues) Unavailable(headphone, Feature.DSEE, Feature.SPEAK, Feature.ADAPTIVE, Feature.AUTO_OFF)
                    }
                }
            } else if (state.pending == null && state.access == Access.READY) item(span = { GridItemSpan(maxLineSpan) }, key = "setup") {
                Section("Ready when you are", "Pair your headphones in Android settings, then choose them above.") {
                    Text("Listening modes, noise control and your equalizer appear once the headphones are connected.", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { onAction(UiAction.BluetoothSettings) }) { Text("Open Bluetooth settings") }
                }
            }
            if (firmware != null) item(key = "firmware") {
                Section("Firmware", firmware.summary) { FirmwareDetails(firmware, onAction) }
            }
            item(span = { GridItemSpan(maxLineSpan) }, key = "tiles") {
                Section("Quick Settings", "Add headphone tiles") {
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
    }
    confirm?.let { action ->
        val power = action == UiAction.PowerOff
        AlertDialog(onDismissRequest = { confirm = null }, title = {
            Text(if (power) "Turn off headphones?" else "Start pairing?")
        }, text = { Text(if (power) "This disconnects all devices. Use the headphone power button to turn them on again."
            else "Nearby devices will be able to discover these headphones. Select them in the other device’s Bluetooth settings.") },
            confirmButton = { Button(enabled = enabled, onClick = { confirm = null; onAction(action) }) {
                Text(if (power) "Turn off" else "Start pairing")
            } }, dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } })
    }
    if (showUpdate && firmware != null) AlertDialog(
        onDismissRequest = { showUpdate = false }, title = { Text("Firmware") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { FirmwareDetails(firmware, onAction) } },
        confirmButton = { TextButton(onClick = { showUpdate = false }) { Text("Close") } })
    if (details && state.selected != null) AlertDialog(onDismissRequest = { details = false },
        title = { Text("Device details") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${state.selected.name}\n${state.selected.address}", style = MaterialTheme.typography.bodyMedium)
                Text("Firmware · ${headphone.firmware ?: if (state.enriching) "Loading…" else "Unavailable"}",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { details = false; picker = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Change headphones")
                }
                if (connected) Button(onClick = { details = false; onAction(UiAction.Disconnect) }, enabled = state.pending == null,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer)) { Text("Disconnect") }
            }
        }, confirmButton = { TextButton(onClick = { details = false }) { Text("Close") } })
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
private fun HeadphoneCardButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // Invert the card's paired colors, even when dynamic primary and primaryContainer look alike.
    Button(onClick = onClick, enabled = enabled, colors = ButtonDefaults.buttonColors(
        containerColor = colors.onPrimaryContainer,
        contentColor = colors.primaryContainer,
        disabledContainerColor = colors.primaryContainer,
        disabledContentColor = colors.onPrimaryContainer
    )) { Text(label) }
}

@Composable
private fun Modifier.verticalScrollCompat(): Modifier = this.then(Modifier.verticalScroll(rememberScrollState()))

private fun Modifier.disclosure(title: String, expanded: Boolean, toggle: () -> Unit) =
    fillMaxWidth().heightIn(min = 48.dp).testTag("section-$title")
        .clickable(role = Role.Button, onClickLabel = if (expanded) "Collapse" else "Expand", onClick = toggle)
        .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }

@Composable
private fun Chevron(expanded: Boolean) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.padding(start = 12.dp).size(24.dp)) {
        val edge = size.height * if (expanded) .62f else .38f
        val center = Offset(size.width / 2, size.height - edge)
        for (x in listOf(.25f, .75f))
            drawLine(color, Offset(size.width * x, edge), center, 2.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun Section(title: String, subtitle: String, initiallyExpanded: Boolean = false, pending: String? = null,
                    content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable(title, initiallyExpanded) { mutableStateOf(initiallyExpanded) }
    Card(shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.animateContentSize()) {
            Row(Modifier.disclosure(title, expanded) { expanded = !expanded }.padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    if (pending != null) PendingControl(pending)
                    else if (!expanded && subtitle.isNotBlank())
                        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Chevron(expanded)
            }
            if (expanded) Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
        }
    }
}

@Composable
private fun <T> ModeChoices(choices: List<T>, selected: T?, label: (T) -> String, enabled: Boolean, change: (T) -> Unit) {
    FlowRow(modifier = Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (choice in choices) ToggleButton(checked = choice == selected, onCheckedChange = { if (choice != selected) change(choice) }, enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp).semantics {
                role = Role.RadioButton
                this.selected = choice == selected
            }) { Text(label(choice)) }
    }
}

@Composable
private fun switchDisabledReason(state: AppState, unavailable: Boolean, unavailableReason: String) = when {
    state.pending != null -> "Another control update is in progress"
    unavailable -> unavailableReason
    else -> null
}

@Composable
private fun FeatureSwitch(title: String, subtitle: String, checked: Boolean, enabled: Boolean,
    disabledReason: String? = null, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = change, enabled = enabled, modifier = Modifier.semantics {
            contentDescription = title
            stateDescription = if (enabled) if (checked) "On" else "Off"
                else "${disabledReason ?: "Unavailable"} · ${if (checked) "On" else "Off"}"
        })
    }
}

@Composable
private fun BandSlider(label: String, confirmed: Int, range: IntRange, enabled: Boolean, suffix: String = "dB",
    requestValue: Int? = null, requestedLabel: String = "Requested value", targetKey: String = "", commit: (Int) -> Unit) {
    val identity = "$targetKey/$label/$range"
    var draft by remember(identity) { mutableStateOf<Float?>(null) }
    val preview = draft ?: requestValue?.toFloat() ?: confirmed.toFloat()
    // Keep the Material slider's extended semantics within the draggable track.
    Column(Modifier.fillMaxWidth().clipToBounds()) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(if (requestValue != null)
                "$requestedLabel $requestValue $suffix · Waiting" else "${preview.roundToInt()} $suffix",
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        val sliderState = remember(targetKey, label, range.first, range.last) {
            SliderState(confirmed.toFloat(), (range.last - range.first - 1).coerceAtLeast(0), trackRange = range.first.toFloat()..range.last.toFloat())
        }
        LaunchedEffect(identity, confirmed, requestValue, draft == null) {
            if (draft == null) sliderState.value = (requestValue ?: confirmed).toFloat()
        }
        Slider(state = sliderState, onValueChange = { sliderState.value = it; draft = it }, onValueChangeFinished = {
            val requested = sliderState.value.roundToInt()
            draft = null
            // Only an admitted operation owns a waiting value. A fast failure
            // may start and finish between two frames.
            sliderState.value = confirmed.toFloat()
            if (requested != confirmed) commit(requested)
        }, enabled = enabled,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = label
                stateDescription = if (requestValue != null)
                    "$requestValue $suffix requested; waiting for confirmation"
                else "${preview.roundToInt()} $suffix"
            })
    }
}

@Composable
private fun PendingControl(text: String) {
    Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Text("$text…", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun EqualizerSection(state: HeadphoneState, enabled: Boolean, enriching: Boolean, pending: String?, request: SliderRequest.Band?,
                             targetKey: String, onAction: (UiAction) -> Unit, saved: Boolean = false) {
    val eq = state.equalizer
    var editing by rememberSaveable { mutableStateOf(false) }
    var presetMenu by remember { mutableStateOf(false) }
    val noListeningEffects = state.listeningFeatures?.isEmpty() == true
    val locked = !noListeningEffects && (!state.listeningAvailable || state.listeningMode != ListeningMode.STANDARD)
    val canEdit = !locked && Feature.EQ !in state.unavailable
    val available = enabled && canEdit
    val presetName = eq?.let { current -> state.presets.firstOrNull { it.id == current.preset }?.name ?: Commands.presetName(current.preset) }
    val summary = when {
        eq == null -> if (enriching) "Reading settings…" else "Settings unavailable"
        Feature.EQ in state.unavailable -> "Refresh required"
        locked -> "Switch to Standard to edit"
        else -> "$presetName · ${if (eq.tenBand) "10 bands" else "5 bands + Clear Bass"}"
    }
    Section("Equalizer", if (saved) "Saved · $summary" else summary, pending = pending) {
        if (saved) Text("Saved equalizer", style = MaterialTheme.typography.labelMedium)
        if (eq == null) {
            Text("Check that listening mode is Standard, then read the equalizer from your headphones.")
            OutlinedButton(onClick = { onAction(UiAction.ReadEqualizer) }, enabled = enabled) { Text("Read equalizer") }
            return@Section
        }
        val primary = MaterialTheme.colorScheme.primary
        val track = MaterialTheme.colorScheme.surfaceContainerHighest
        if (eq.bands.isNotEmpty()) Canvas(Modifier.fillMaxWidth().height(88.dp).semantics { contentDescription = "Current equalizer: ${eq.labels.zip(eq.bands).joinToString { "${it.first} hertz ${it.second} decibels" }}" }) {
            val spacing = size.width / eq.bands.size
            val zeroY = size.height / 2f
            drawLine(track, Offset(0f, zeroY), Offset(size.width, zeroY), 1.5.dp.toPx())
            eq.bands.forEachIndexed { index, value ->
                val x = spacing * (index + 0.5f)
                val magnitude = maxOf(kotlin.math.abs(eq.range.first), kotlin.math.abs(eq.range.last)).coerceAtLeast(1)
                val endY = zeroY - (value.toFloat() / magnitude) * (size.height / 2f - 10.dp.toPx())
                drawLine(track, Offset(x, 8.dp.toPx()), Offset(x, size.height - 8.dp.toPx()), spacing.coerceAtMost(24.dp.toPx()) * 0.45f, StrokeCap.Round)
                drawLine(primary, Offset(x, zeroY), Offset(x, endY), spacing.coerceAtMost(24.dp.toPx()) * 0.55f, StrokeCap.Round)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Preset · $presetName",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Box {
                OutlinedButton(onClick = { presetMenu = true }, enabled = available && state.presets.isNotEmpty()) { Text("Choose") }
                DropdownMenu(expanded = presetMenu, onDismissRequest = { presetMenu = false }) {
                    state.presets.forEach { preset -> DropdownMenuItem(text = { Text(preset.name) },
                        enabled = preset.id != 0xa0 || eq.bands.isNotEmpty(),
                        onClick = { presetMenu = false; if (preset.id != eq.preset) onAction(UiAction.Preset(preset.id)) }) }
                }
            }
        }
        if (eq.bands.isEmpty()) {
            Text("The headphones reported a preset without band levels. Choose a preset or read the levels again to edit bands.")
            OutlinedButton(onClick = { onAction(UiAction.ReadEqualizer) }, enabled = enabled) { Text("Read equalizer") }
        } else Text("0 dB · Center line", style = MaterialTheme.typography.labelSmall)
        if (eq.bands.isNotEmpty()) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = 5) {
            eq.labels.zip(eq.bands).forEach { (frequency, value) ->
                Column(Modifier.widthIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(frequency, style = MaterialTheme.typography.labelSmall)
                    Text("${if (value > 0) "+" else ""}$value dB", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (locked) {
            Text("Switch to Standard to adjust the equalizer.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.listeningAvailable) OutlinedButton(onClick = { onAction(UiAction.Listening(ListeningMode.STANDARD)) },
                enabled = enabled) { Text("Switch to Standard") }
        }
        if (!enriching && pending == null) Unavailable(state, Feature.EQ)
        if (eq.bands.isNotEmpty()) OutlinedButton(onClick = { editing = !editing }, enabled = canEdit) { Text(if (editing) "Close band editor" else "Edit bands") }
        if (editing && eq.bands.isNotEmpty()) {
            if (!eq.tenBand) BandSlider("Clear Bass", eq.clearBass, -10..10, available, requestValue = request?.takeIf { it.index == null }?.value,
                requestedLabel = "Requested Clear Bass", targetKey = targetKey) { onAction(UiAction.Eq(eq.copy(clearBass = it))) }
            eq.bands.forEachIndexed { index, value ->
                BandSlider("${eq.labels[index]} Hz", value, eq.range, available, requestValue = request?.takeIf { it.index == index }?.value,
                    requestedLabel = "Requested ${eq.labels[index]} Hz", targetKey = targetKey) { updated ->
                    onAction(UiAction.Eq(eq.copy(bands = eq.bands.mapIndexed { i, old -> if (i == index) updated else old }), index))
                }
            }
        }
    }
}

@Composable
private fun Unavailable(state: HeadphoneState, vararg features: Feature) {
    if (features.any { it in state.unavailable }) Text("Pull down to reload this setting.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
@Composable
private fun BatteryIndicator(value: Battery?, saved: Boolean) {
    val levels = if (value?.main != null) listOf("" to value.main) else
        listOf("L" to value?.left, "R" to value?.right, "Case" to value?.case).filter { it.second != null }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (levels.isEmpty()) Text("Battery —")
        else if (saved) Text("Saved")
        levels.forEach { (name, level) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (name.isNotEmpty()) Text(name)
                ChargeIcon(level!!, MaterialTheme.colorScheme.onPrimaryContainer)
                Text("$level%")
            }
        }
    }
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
