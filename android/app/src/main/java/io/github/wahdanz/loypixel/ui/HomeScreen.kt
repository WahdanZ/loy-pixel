package io.github.wahdanz.loypixel.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.wahdanz.loypixel.ble.Scanner
import io.github.wahdanz.loypixel.display.ConnState
import io.github.wahdanz.loypixel.display.DisplayController
import io.github.wahdanz.loypixel.display.DisplayUiState

@Composable
fun HomeScreen(openLibrary: () -> Unit) {
    val s by DisplayController.state.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("LOY Pixel", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        ConnectionCard(s)
        s.transfer?.let { TransferBar(it, DisplayController::cancelTransfer) }
        SectionCard("Now playing") {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                NowPlayingPreview(s.nowPlaying, Modifier.width(150.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(s.nowPlaying?.title ?: "Nothing sent yet", style = MaterialTheme.typography.titleMedium)
                    s.nowPlaying?.subtitle?.takeIf { it.isNotBlank() }?.let { Hint(it) }
                    Hint("The display cannot be read back: this preview shows what LOY Pixel last sent.")
                    if (s.modal != null) {
                        OutlinedButton(onClick = DisplayController::exitBuiltIn, enabled = s.connected) { Text("Leave ${s.modal}") }
                    }
                    if (s.nowPlaying == null) TextButton(onClick = openLibrary) { Text("Open the library") }
                }
            }
        }
        if (s.connected) QuickControls(s)
    }
}

@Composable
private fun ConnectionCard(s: DisplayUiState) {
    val ctx = LocalContext.current
    val scanner = remember { Scanner(ctx.applicationContext) }
    val found by scanner.results.collectAsStateWithLifecycle()
    val scanning by scanner.scanning.collectAsStateWithLifecycle()
    var problem by remember { mutableStateOf<String?>(null) }
    var blocked by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { scanner.stop() } }

    fun startScan() {
        problem = null
        when {
            !BlePermissions.hasBluetooth(ctx) -> problem = "This phone has no Bluetooth LE. The simulator still works."
            !BlePermissions.bluetoothOn(ctx) -> problem = "Bluetooth is off."
            !scanner.start() -> problem = "Could not start scanning. On Android 11 and older, also turn on Location."
        }
    }

    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (BlePermissions.bluetoothOn(ctx)) startScan()
    }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (BlePermissions.granted(ctx)) {
            blocked = false
            startScan()
        } else {
            blocked = ctx.findActivity()?.let(BlePermissions::permanentlyDenied) == true
            problem = "LOY Pixel needs Bluetooth access to find your display."
        }
    }

    SectionCard {
        when (s.conn) {
            ConnState.CONNECTED -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.name ?: "Display", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Hint(
                            if (s.simulated) "Simulator: nothing is sent over Bluetooth"
                            else listOfNotNull("Connected", s.info?.version, s.compatibility?.status?.let { "compatibility: $it" }).joinToString(" · "),
                        )
                    }
                    OutlinedButton(onClick = DisplayController::disconnect) { Text("Disconnect") }
                }
                s.busy?.let { Hint("$it…") }
            }
            ConnState.CONNECTING, ConnState.RECONNECTING -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Text(
                        if (s.conn == ConnState.RECONNECTING) "Reconnecting to ${s.name ?: "display"} (try ${s.reconnectAttempt})…"
                        else "Connecting to ${s.name ?: "display"}…",
                        Modifier.weight(1f),
                    )
                    TextButton(onClick = DisplayController::disconnect) { Text("Stop") }
                }
            }
            ConnState.DISCONNECTED -> {
                Text("No display connected", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Hint("Switch the display on, keep it close, and close other apps that may be connected to it.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        if (!BlePermissions.granted(ctx)) perms.launch(BlePermissions.required)
                        else if (!BlePermissions.bluetoothOn(ctx)) runCatching { enableBt.launch(BlePermissions.enableBluetoothIntent) }
                        else startScan()
                    }) { Text(if (scanning) "Scanning…" else "Scan for displays") }
                    OutlinedButton(onClick = { scanner.stop(); DisplayController.connectDemo() }) { Text("Simulator") }
                }
                val last = DisplayController.prefs.lastAddress
                if (last != null && found.none { it.address == last }) {
                    AssistChip(onClick = {
                        if (BlePermissions.granted(ctx)) DisplayController.connect(last, DisplayController.prefs.lastName)
                        else perms.launch(BlePermissions.required)
                    }, label = { Text("Reconnect to ${DisplayController.prefs.lastName ?: last}") })
                }
                problem?.let { p ->
                    Text(p, color = MaterialTheme.colorScheme.error)
                    if (p == "Bluetooth is off.") TextButton(onClick = { runCatching { enableBt.launch(BlePermissions.enableBluetoothIntent) } }) { Text("Turn on Bluetooth") }
                    if (blocked) TextButton(onClick = { BlePermissions.openAppSettings(ctx) }) { Text("Open app settings") }
                }
                if (found.isNotEmpty()) HorizontalDivider()
                for (d in found) {
                    Row(
                        Modifier.fillMaxWidth().clickable { scanner.stop(); DisplayController.connect(d.address, d.name) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(d.name, fontWeight = FontWeight.Medium)
                            Hint("${d.address} · ${d.rssi} dBm${if (d.hasService) " · FFF0" else ""}")
                        }
                        Text("Connect", color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (scanning && found.isEmpty()) Hint("Looking for displays named YS… or advertising service FFF0…")
            }
        }
    }
}

@Composable
private fun QuickControls(s: DisplayUiState) {
    var bright by remember(s.brightness, s.powerOn) { mutableFloatStateOf(if (s.powerOn) s.brightness.toFloat() else 0f) }
    SectionCard("Quick controls") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Screen on", Modifier.weight(1f))
            Switch(checked = s.powerOn, onCheckedChange = { DisplayController.setPower(it) }, enabled = s.busy == null)
        }
        Text("Brightness: ${bright.toInt()}${if (bright.toInt() == 0) " (off)" else ""}")
        Slider(
            value = bright, onValueChange = { bright = it }, valueRange = 0f..15f, steps = 14,
            onValueChangeFinished = { DisplayController.setBrightness(bright.toInt()) },
        )
        Text("Rotation")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (deg in listOf(0, 90, 180, 270)) {
                FilterChip(selected = s.rotation == deg, onClick = { DisplayController.setRotation(deg) }, label = { Text("$deg°") })
            }
        }
        OutlinedButton(onClick = DisplayController::syncTime) { Text("Sync time with this phone") }
    }
}
