package io.github.wahdanz.loypixel.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.wahdanz.loypixel.display.ClockPreview
import io.github.wahdanz.loypixel.display.DisplayController
import io.github.wahdanz.loypixel.display.NowPlaying
import io.github.wahdanz.loypixel.protocol.Commands
import io.github.wahdanz.loypixel.protocol.Rgb
import io.github.wahdanz.loypixel.render.ClockShapes
import io.github.wahdanz.loypixel.render.PixelCanvas
import io.github.wahdanz.loypixel.render.PixelFont
import kotlinx.coroutines.delay

private const val BUILT_IN_NOTE = "Built into display; may not exist on every firmware."

@Composable
fun ClocksScreen() {
    val s by DisplayController.state.collectAsStateWithLifecycle()
    var shape by rememberSaveable { mutableStateOf("hw_neon_ring") }
    var fg by rememberSaveable { mutableIntStateOf(0x3DD6F5) }
    var accent by rememberSaveable { mutableIntStateOf(0xFF4F9A) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Clocks", style = MaterialTheme.typography.headlineSmall)
        s.transfer?.let { TransferBar(it, DisplayController::cancelTransfer) }
        SectionCard("Display clock") {
            Hint("These clocks tick on the display's own real-time clock, so they keep running with the phone away. The time is synced from this phone first.")
            val previews = remember(fg, accent, tick) {
                ClockShapes.ALL.associate { it.id to ClockShapes.preview(it.id, Rgb.ofArgb(fg), Rgb.ofArgb(accent)).toImageBitmap() }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(ClockShapes.ALL) { sh ->
                    Column(Modifier.width(96.dp).clickable { shape = sh.id }) {
                        PixelImage(
                            previews[sh.id],
                            Modifier.fillMaxWidth().border(
                                if (shape == sh.id) 3.dp else 1.dp,
                                if (shape == sh.id) MaterialTheme.colorScheme.primary else Color.DarkGray, RoundedCornerShape(10.dp),
                            ),
                        )
                        Text(sh.label, style = MaterialTheme.typography.bodySmall, fontWeight = if (shape == sh.id) FontWeight.Bold else null)
                    }
                }
            }
            Text("Main colour")
            ColorRow(fg, { fg = it })
            Text("Accent colour")
            ColorRow(accent, { accent = it })
            Hint("The preview is drawn on the phone; the display renders the digits with its own font.")
            Button(onClick = { sendClock(shape, fg, accent) }) { Text("Send clock") }
        }
        BuiltInModes(s.connected)
    }
}

private fun sendClock(shape: String, fg: Int, accent: Int) {
    val label = ClockShapes.ALL.first { it.id == shape }.label
    val f = Rgb.ofArgb(fg)
    val a = Rgb.ofArgb(accent)
    val np = NowPlaying("$label clock", "Ticks on the display's clock", clock = ClockPreview(shape, fg, accent))
    DisplayController.sendProgram(np, syncTimeFirst = true) { slot, sno ->
        val w = 64
        val h = 64
        Commands.multiRegionHwClockFrames(
            ClockShapes.regions(shape, w, h, f, a, Rgb.BLACK), w, h,
            programId = slot, startSno = sno, showNow = false, dataSave = 0,
            backgroundResource = ClockShapes.backgroundResource(shape, w, h, f, a, Rgb.BLACK), bgMode = "behind",
        )
    }
}

/** A label-only preview for firmware modes (the phone cannot see what the firmware draws). */
private fun labelPreview(title: String, line: String): NowPlaying {
    val c = PixelCanvas(64, 64)
    PixelFont.FONT_3X5.drawCentered(c, line.uppercase().take(15), 29, 0x3DD6F5)
    return NowPlaying(title, BUILT_IN_NOTE, listOf(c), listOf(1000))
}

@Composable
private fun BuiltInModes(connected: Boolean) {
    var clockFmt by rememberSaveable { mutableIntStateOf(0) }
    var minutes by rememberSaveable { mutableFloatStateOf(5f) }
    var red by rememberSaveable { mutableIntStateOf(0) }
    var blue by rememberSaveable { mutableIntStateOf(0) }
    var spectrum by rememberSaveable { mutableIntStateOf(0) }
    var game by rememberSaveable { mutableIntStateOf(0) }
    val games = listOf("Snake", "Blocks", "Breakout", "Arcade")

    SectionCard("Built into the display") {
        Hint("$BUILT_IN_NOTE These modes are drawn by the display firmware (known from the vendor app, not verified on hardware by LOY Pixel). Sending anything else leaves them.")

        Text("Firmware clock", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in 0..3) FilterChip(selected = clockFmt == i, onClick = { clockFmt = i }, label = { Text("Style ${i + 1}") })
        }
        OutlinedButton(enabled = connected, onClick = {
            DisplayController.startBuiltIn("Firmware clock", labelPreview("Firmware clock", "Clock"), syncTimeFirst = true) { sno -> Commands.setClockMode(clockFmt, sno = sno) }
        }) { Text("Show firmware clock") }

        Text("Countdown: ${minutes.toInt()} min", fontWeight = FontWeight.SemiBold)
        Slider(value = minutes, onValueChange = { minutes = it }, valueRange = 1f..120f)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = connected, onClick = {
                val m = minutes.toInt()
                DisplayController.startBuiltIn("Countdown", labelPreview("Countdown", "%d:%02d:00".format(m / 60, m % 60))) { sno ->
                    Commands.setCountdown(m / 60, m % 60, 0, sno = sno)
                }
            }) { Text("Start countdown") }
            OutlinedButton(enabled = connected, onClick = {
                DisplayController.startBuiltIn("Stopwatch", labelPreview("Stopwatch", "00:00")) { sno -> Commands.setStopwatch(0, sno) }
            }) { Text("Stopwatch") }
        }

        Text("Scoreboard  $red : $blue", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalButton(onClick = { red++ }) { Text("Red +1") }
            FilledTonalButton(onClick = { blue++ }) { Text("Blue +1") }
            OutlinedButton(onClick = { red = 0; blue = 0 }) { Text("Reset") }
        }
        OutlinedButton(enabled = connected, onClick = {
            DisplayController.startBuiltIn("Scoreboard", labelPreview("Scoreboard", "$red : $blue")) { sno -> Commands.setScoreboard(red, blue, sno = sno) }
        }) { Text("Show scoreboard") }

        Text("Music spectrum (display microphone)", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in 0..3) FilterChip(selected = spectrum == i, onClick = { spectrum = i }, label = { Text("Style ${i + 1}") })
        }
        OutlinedButton(enabled = connected, onClick = {
            DisplayController.startBuiltIn("Music spectrum", labelPreview("Music spectrum", "Spectrum")) { sno -> Commands.setMusicSpectrum(spectrum, sno = sno) }
        }) { Text("Start spectrum") }

        Text("Games", fontWeight = FontWeight.SemiBold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(games.indices.toList()) { i -> FilterChip(selected = game == i, onClick = { game = i }, label = { Text(games[i]) }) }
        }
        OutlinedButton(enabled = connected, onClick = { DisplayController.launchGame(game, games[game]) }) { Text("Start ${games[game]}") }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((key, label) in listOf("left" to "◀", "up" to "▲", "down" to "▼", "right" to "▶")) {
                FilledTonalButton(enabled = connected, onClick = { DisplayController.gameKey(key) }) { Text(label) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            FilledTonalButton(enabled = connected, onClick = { DisplayController.gameKey("start") }) { Text("Start") }
            FilledTonalButton(enabled = connected, onClick = { DisplayController.gameKey("pause") }) { Text("Pause") }
            OutlinedButton(enabled = connected, onClick = DisplayController::exitBuiltIn) { Text("Exit") }
        }
    }
}
