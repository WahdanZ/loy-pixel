package io.github.wahdanz.loypixel.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.wahdanz.loypixel.BuildConfig
import io.github.wahdanz.loypixel.data.Prefs
import io.github.wahdanz.loypixel.display.DisplayController

const val LOY_PIXEL_REPO = "https://github.com/WahdanZ/loy-pixel"
const val LOY_STUDIO_REPO = "https://github.com/WahdanZ/loy-studio"

@Composable
fun SettingsScreen(openDiagnostics: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = DisplayController.prefs
    val theme by prefs.theme.collectAsStateWithLifecycle()
    var autoReconnect by remember { mutableStateOf(prefs.autoReconnect) }
    var bgMin by remember { mutableIntStateOf(prefs.backgroundDisconnectMin) }
    fun open(url: String) = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)

        SectionCard("Appearance") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((t, label) in listOf(Prefs.Theme.SYSTEM to "System", Prefs.Theme.DARK to "Dark", Prefs.Theme.LIGHT to "Light")) {
                    FilterChip(selected = theme == t, onClick = { prefs.setTheme(t) }, label = { Text(label) })
                }
            }
        }

        SectionCard("Connection") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Reconnect automatically")
                    Hint("To the last display, at start and when the link drops (with growing pauses between tries).")
                }
                Switch(checked = autoReconnect, onCheckedChange = { autoReconnect = it; prefs.autoReconnect = it })
            }
            Text("Disconnect after the app is in the background for")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((m, label) in listOf(1 to "1 min", 2 to "2 min", 5 to "5 min", 15 to "15 min")) {
                    FilterChip(selected = bgMin == m, onClick = { bgMin = m; prefs.backgroundDisconnectMin = m }, label = { Text(label) })
                }
            }
            Hint("Disconnecting cleanly keeps the display from getting stuck half-connected. The display keeps showing its content.")
        }

        SectionCard("Developer") {
            Row(Modifier.fillMaxWidth().clickable(onClick = openDiagnostics).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Diagnostics", fontWeight = FontWeight.Medium)
                    Hint("Connection, firmware, compatibility, transfer stats, packet log, Repair display")
                }
                Text("Open", color = MaterialTheme.colorScheme.primary)
            }
        }

        SectionCard("Discover LOY Studio") {
            Text(
                "Ready for a smarter desk? LOY Pixel gives you control over your LED display. LOY Studio connects your computer, " +
                    "phones, displays, automations, and workspace into one intelligent, local-first desk ecosystem.",
            )
            OutlinedButton(onClick = { open(LOY_STUDIO_REPO) }) { Text("Learn about LOY Studio") }
        }

        SectionCard("About") {
            Text("LOY Pixel ${BuildConfig.VERSION_NAME}", fontWeight = FontWeight.SemiBold)
            Text("Your pixels. Your rules.", color = MaterialTheme.colorScheme.secondary)
            Hint("Works fully offline: no internet permission, no account, no analytics. Your drawings and settings stay on this phone.")
            Hint("Open source under the MIT License.")
            Hint("LOY Pixel is an independent project. It is not affiliated with, endorsed by, or sponsored by the display's manufacturer or any brand it is sold under.")
            OutlinedButton(onClick = { open(LOY_PIXEL_REPO) }) { Text("Source code on GitHub") }
        }
    }
}
