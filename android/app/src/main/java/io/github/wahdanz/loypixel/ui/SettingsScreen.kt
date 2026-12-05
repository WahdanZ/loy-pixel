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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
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
import io.github.wahdanz.loypixel.update.Updater

const val LOY_PIXEL_REPO = "https://github.com/WahdanZ/loy-pixel"
const val LOY_STUDIO_REPO = "https://github.com/WahdanZ/loy-studio"

@Composable
private fun UpdatesCard(open: (String) -> Unit) {
    val ctx = LocalContext.current
    val prefs = DisplayController.prefs
    val u by Updater.state.collectAsStateWithLifecycle()
    var enabled by remember { mutableStateOf(prefs.updateChecks) }
    var confirmInstall by remember { mutableStateOf(false) }
    var needPermission by remember { mutableStateOf(false) }
    val info = u.info

    SectionCard("Updates") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Check for updates")
                Hint("Asks GitHub for a newer LOY Pixel at most once per app start (and once every 12 hours). When off, the app makes no network requests.")
            }
            Switch(checked = enabled, onCheckedChange = {
                enabled = it
                prefs.updateChecks = it
                if (it) Updater.maybeAutoCheck()
            })
        }
        Hint("Nothing is installed without your tap, and only after its signature verifies.")
        Text("This is version ${Updater.currentVersion}.", style = MaterialTheme.typography.bodySmall)
        u.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        u.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }

        if (u.phase == Updater.Phase.DOWNLOADING || u.phase == Updater.Phase.VERIFYING) {
            val frac = if (u.total > 0) (u.downloaded.toFloat() / u.total).coerceIn(0f, 1f) else null
            if (frac != null) LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "%.1f / %.1f MB".format(u.downloaded / 1048576.0, u.total.coerceAtLeast(u.downloaded) / 1048576.0),
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = Updater::cancel) { Text("Cancel") }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !u.busy, onClick = Updater::checkNow) { Text(if (u.phase == Updater.Phase.CHECKING) "Checking…" else "Check now") }
            if (info != null && info.updateAvailable && info.canInstall && u.phase != Updater.Phase.DONE) {
                Button(enabled = !u.busy, onClick = {
                    if (Updater.canRequestInstalls()) confirmInstall = true else needPermission = true
                }) { Text("Install update") }
            }
        }
        if (info != null && info.updateAvailable) {
            if (info.notes.isNotBlank()) Hint(info.notes.take(600))
            OutlinedButton(onClick = { open(info.pageUrl) }) { Text("View release notes") }
        }
        u.confirmIntent?.let { intent ->
            Button(onClick = { runCatching { ctx.startActivity(intent) } }) { Text("Continue install") }
        }
    }

    if (confirmInstall && info != null) {
        val mb = info.apk?.size?.takeIf { it > 0 }?.let { " (%.1f MB)".format(it / 1048576.0) } ?: ""
        AlertDialog(
            onDismissRequest = { confirmInstall = false },
            title = { Text("Install LOY Pixel ${info.latest}?") },
            text = {
                Text(
                    "LOY Pixel downloads the update$mb from GitHub, checks its signature and SHA-256 hash, and installs nothing if either check fails. " +
                        "The display is disconnected first; Android then asks you to confirm. Your library and settings stay.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmInstall = false; Updater.install() }) { Text("Download and install") } },
            dismissButton = { TextButton(onClick = { confirmInstall = false }) { Text("Not now") } },
        )
    }
    if (needPermission) {
        AlertDialog(
            onDismissRequest = { needPermission = false },
            title = { Text("Allow LOY Pixel to install its updates") },
            text = {
                Text(
                    "Android needs your permission before an app can install anything. Turn on \"Allow from this source\" for LOY Pixel, " +
                        "come back, and tap Install update again. It is only used to install verified LOY Pixel updates, and Android still asks before each install.",
                )
            },
            confirmButton = {
                TextButton(onClick = { needPermission = false; runCatching { ctx.startActivity(Updater.unknownSourcesSettingsIntent()) } }) { Text("Open settings") }
            },
            dismissButton = { TextButton(onClick = { needPermission = false }) { Text("Not now") } },
        )
    }
}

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

        UpdatesCard(::open)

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
            Hint("Works fully offline: no account, no analytics, and the display is controlled over Bluetooth only. The internet permission is used only by the optional update check above. Your drawings and settings stay on this phone.")
            Hint("Open source under the MIT License.")
            Hint("LOY Pixel is an independent project. It is not affiliated with, endorsed by, or sponsored by the display's manufacturer or any brand it is sold under.")
            OutlinedButton(onClick = { open(LOY_PIXEL_REPO) }) { Text("Source code on GitHub") }
        }
    }
}
