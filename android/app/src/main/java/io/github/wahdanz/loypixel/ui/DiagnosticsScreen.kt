package io.github.wahdanz.loypixel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.wahdanz.loypixel.display.DisplayController
import io.github.wahdanz.loypixel.protocol.BleProfile
import io.github.wahdanz.loypixel.protocol.Compatibility
import kotlinx.coroutines.delay

@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val s by DisplayController.state.collectAsStateWithLifecycle()
    val stats by DisplayController.stats.collectAsStateWithLifecycle()
    val log by DisplayController.log.collectAsStateWithLifecycle()
    var confirmRepair by remember { mutableStateOf(false) }
    LaunchedEffect(s.connected) {
        while (s.connected && !s.simulated) {
            DisplayController.refreshRssi()
            delay(3000)
        }
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row {
                TextButton(onClick = onBack) { Text("‹ Settings") }
            }
            Text("Diagnostics", style = MaterialTheme.typography.headlineSmall)
        }
        item {
            SectionCard("Connection") {
                KeyValue("State", s.conn.name.lowercase() + if (s.simulated) " (simulator)" else "")
                KeyValue("Display", s.name ?: "-")
                KeyValue("Address", s.address ?: "-")
                KeyValue("Signal (RSSI)", s.rssi?.let { "$it dBm" } ?: if (s.simulated) "n/a" else "-")
                KeyValue("MTU", s.mtu?.toString() ?: "-")
                KeyValue("Resolution", "${s.width}x${s.height}")
                KeyValue("Live slot", "${s.activeSlot} (uploads go to slot ${if (s.activeSlot == 1) 2 else 1})")
                KeyValue("Built-in mode", s.modal ?: "none")
            }
        }
        item {
            SectionCard("Firmware") {
                val info = s.info
                KeyValue("Device id", info?.idDev ?: "-")
                KeyValue("Firmware", info?.version ?: "-")
                KeyValue("Model", info?.model ?: "-")
                val caps = s.capabilities
                KeyValue("Markers", caps.raw.joinToString(", ").ifBlank { "-" })
                if (caps.fonts.isNotEmpty()) KeyValue("Fonts", caps.fonts.joinToString(", "))
            }
        }
        item {
            SectionCard("Compatibility") {
                val entry = s.compatibility
                if (s.simulated) {
                    Hint("Simulator: no real hardware involved.")
                } else if (entry == null) {
                    Text("Unknown firmware", fontWeight = FontWeight.SemiBold)
                    Hint("This model/firmware is not in the compatibility list. Uploads use the same safe stop-and-wait rules, but nothing is verified for it. Only EXYC-A V2.8.7 has been tested on hardware (with LOY Studio).")
                } else {
                    Text("${entry.name}: ${entry.status}", fontWeight = FontWeight.SemiBold)
                    for ((k, v) in entry.features) KeyValue(k.replace('_', ' '), v)
                    Hint(entry.notes)
                }
                Hint("Look-alikes that are NOT supported: " + Compatibility.NOT_COMPATIBLE.joinToString("; ") { "${it.first} (${it.second})" })
            }
        }
        item {
            SectionCard("Transfer") {
                KeyValue("Profile", s.profile + " (stop-and-wait, one frame in flight)")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (p in BleProfile.ALL) FilterChip(selected = s.profile == p.name, onClick = { DisplayController.setProfile(p) }, label = { Text(p.name) })
                }
                Hint(BleProfile.ALL.first { it.name == s.profile }.description)
                KeyValue("Frames sent", stats.framesSent.toString())
                KeyValue("Bytes sent", stats.bytesSent.toString())
                KeyValue("ACKs", stats.acks.toString())
                KeyValue("Retries / timeouts", "${stats.retries} / ${stats.timeouts}")
                KeyValue("Rejected", stats.rejected.toString())
                KeyValue("Last upload", if (stats.lastUploadBytes > 0) "${stats.lastUploadBytes} B in ${stats.lastUploadMs} ms (${stats.lastBytesPerSecond} B/s)" else "-")
            }
        }
        item {
            SectionCard("Repair display") {
                Hint("If switching content shows briefly and then jumps back, the display's program list is scrambled. Repair runs the display's own Format Flash: it erases every stored program. Your library on this phone is not touched.")
                Button(
                    enabled = s.connected && s.transfer == null, onClick = { confirmRepair = true },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Repair display…") }
            }
        }
        item {
            Row {
                Text("Packet log (last ${log.size} of 200)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = DisplayController::clearLog) { Text("Clear") }
            }
        }
        items(log.asReversed()) { line ->
            Text(
                "${line.time} ${line.dir} ${line.note}\n${line.hex}",
                fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp,
                color = if (line.dir == "TX") MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
            )
        }
        item { Text(" ") }
    }

    if (confirmRepair) {
        AlertDialog(
            onDismissRequest = { confirmRepair = false },
            title = { Text("Erase everything on the display?") },
            text = { Text("Repair sends Format Flash: every program stored on the display is erased and cannot be recovered. Afterwards, send something new from the Library. Continue only if switching content is broken.") },
            confirmButton = {
                TextButton(onClick = { confirmRepair = false; DisplayController.repair() }) {
                    Text("Erase and repair", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmRepair = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun KeyValue(k: String, v: String) {
    Row {
        Text(k, Modifier.width(140.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Text(v, style = MaterialTheme.typography.bodySmall)
    }
}
