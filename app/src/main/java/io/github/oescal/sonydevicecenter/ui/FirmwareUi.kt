package io.github.oescal.sonydevicecenter.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.oescal.sonydevicecenter.R
import io.github.oescal.sonydevicecenter.firmware.FirmwareStatus
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun FirmwareBanner(status: FirmwareStatus, view: () -> Unit, discard: () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(start = 18.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)) {
            Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(painterResource(R.drawable.ic_firmware), null, Modifier.size(28.dp))
                Column {
                    Text("Firmware ${status.release?.version} available", style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold)
                    Text("${status.model} · Last read ${status.installed}", style = MaterialTheme.typography.bodyMedium)
                }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = discard) { Text("Discard") }
                FilledTonalButton(onClick = view) { Text("View update") }
            }
        }
    }
}

@Composable
internal fun FirmwareDetails(status: FirmwareStatus, onAction: (UiAction) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(status.model, style = MaterialTheme.typography.titleMedium)
        Text("Last read · ${status.installed}")
        status.release?.let { release ->
            Text("Latest listed · ${release.version}")
            Text("Released ${release.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))}",
                style = MaterialTheme.typography.bodyMedium)
        }
        if (status.failed) Text("Couldn’t refresh. Showing saved information.", style = MaterialTheme.typography.bodySmall)
        Text("Source: Sony Japan. Check availability for your region in Sony | Sound Connect.",
            style = MaterialTheme.typography.bodySmall)
        if (status.update) Button({ onAction(UiAction.SoundConnect) }, Modifier.fillMaxWidth()) { Text("Open Sound Connect") }
        OutlinedButton({ onAction(UiAction.ReleaseNotes(status.model)) }, Modifier.fillMaxWidth()) { Text("Sony release notes") }
        TextButton({ onAction(UiAction.CheckFirmware) }, Modifier.fillMaxWidth(), enabled = !status.checking) {
            Text(if (status.checking) "Checking…" else "Check for updates")
        }
        if (!status.notifications) TextButton({ onAction(UiAction.EnableAlerts) }, Modifier.fillMaxWidth()) {
            Text("Enable notifications")
        }
    }
}
