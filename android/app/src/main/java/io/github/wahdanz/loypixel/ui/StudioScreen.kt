package io.github.wahdanz.loypixel.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.wahdanz.loypixel.LoyPixelApp
import io.github.wahdanz.loypixel.display.DisplayController
import io.github.wahdanz.loypixel.display.NowPlaying
import io.github.wahdanz.loypixel.protocol.Commands
import io.github.wahdanz.loypixel.protocol.Rgb
import io.github.wahdanz.loypixel.render.TextRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun StudioScreen() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val s by DisplayController.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            listOf("Draw", "Text", "Photo").forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
        }
        s.transfer?.let { Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { TransferBar(it, DisplayController::cancelTransfer) } }
        when (tab) {
            0 -> EditorScreen()
            1 -> TextTab()
            else -> PhotoTab()
        }
    }
}

private fun stamp() = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())

@Composable
private fun TextTab() {
    var text by rememberSaveable { mutableStateOf("Hello!") }
    var scroll by rememberSaveable { mutableStateOf(true) }
    var native by rememberSaveable { mutableStateOf(false) }
    var fg by rememberSaveable { mutableIntStateOf(0x3DD6F5) }
    var bg by rememberSaveable { mutableIntStateOf(0x000000) }
    var speed by rememberSaveable { mutableFloatStateOf(60f) }
    var big by rememberSaveable { mutableStateOf(true) }
    var rendered by remember { mutableStateOf<TextRenderer.Frames?>(null) }
    LaunchedEffect(text, scroll, fg, bg, speed, big) {
        rendered = withContext(Dispatchers.Default) { TextRenderer.render(text, fg, bg, scroll, scale = if (big) 2 else 1, speedMs = speed.toInt()) }
    }
    val unsupported = TextRenderer.unsupported(text)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rendered?.let { NowPlayingPreview(NowPlaying("Text", frames = it.frames, delaysMs = List(it.frames.size) { _ -> it.delayMs }), Modifier.width(200.dp)) }
        OutlinedTextField(text, { text = it.take(200) }, label = { Text("Text") }, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = scroll, onClick = { scroll = true }, label = { Text("Scrolling") })
            FilterChip(selected = !scroll, onClick = { scroll = false }, label = { Text("Static") })
            FilterChip(selected = big, onClick = { big = !big }, label = { Text("Large") })
        }
        Text("Text colour")
        ColorRow(fg, { fg = it })
        Text("Background")
        ColorRow(bg, { bg = it })
        if (scroll) {
            Text("Speed")
            Slider(value = 140f - speed, onValueChange = { speed = 140f - it }, valueRange = 0f..120f)
        }
        Text("Font", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = !native, onClick = { native = false }, label = { Text("Pixel font (drawn on phone)") })
            FilterChip(selected = native, onClick = { native = true }, label = { Text("Display's own font") })
        }
        if (native) {
            Hint("Sends a native text program; the display renders the text itself (supports more characters). Built into display; may not exist on every firmware, and not verified on hardware by LOY Pixel. The preview is approximate.")
        } else if (unsupported.isNotEmpty()) {
            Hint("The pixel font cannot draw: ${unsupported.joinToString(" ")}. Try the display's own font.")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val r = rendered ?: return@Button
                val delays = List(r.frames.size) { r.delayMs }
                if (native) {
                    val np = NowPlaying("Text: ${text.take(24)}", "Display font", r.frames, delays)
                    DisplayController.sendProgram(np) { slot, sno ->
                        Commands.textProgramFrames(
                            text, 64, 64, color = Rgb.ofArgb(fg), bgColor = Rgb.ofArgb(bg), fontSize = if (big) 16 else 12,
                            scroll = if (scroll) "left" else "static", programId = slot, startSno = sno, showNow = false, dataSave = 0,
                        )
                    }
                } else {
                    Send.frames("Text: ${text.take(24)}", "Pixel font", r.frames, delays)
                }
            }) { Text("Send to display") }
            OutlinedButton(enabled = !native, onClick = {
                val r = rendered ?: return@OutlinedButton
                LoyPixelApp.instance.library.save(Send.toGif(r.frames, List(r.frames.size) { r.delayMs }), "Text: ${text.take(24)}", "text")
                DisplayController.toast("Saved to Library > Mine")
            }) { Text("Save") }
        }
    }
}

@Composable
private fun PhotoTab() {
    val ctx = LocalContext.current
    var uri by remember { mutableStateOf<Uri?>(null) }
    var crop by rememberSaveable { mutableStateOf(true) }
    var result by remember { mutableStateOf<MediaImport.Imported?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) uri = u }
    LaunchedEffect(uri, crop) {
        val u = uri ?: return@LaunchedEffect
        loading = true
        error = null
        val r = withContext(Dispatchers.Default) { runCatching { MediaImport.load(ctx, u, crop) } }
        result = r.getOrNull()
        error = r.exceptionOrNull()?.message
        loading = false
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Hint("Pick a photo or GIF. The system picker gives LOY Pixel only the file you choose; no storage permission is needed.")
        Button(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
            Text(if (uri == null) "Choose a photo or GIF" else "Choose another")
        }
        if (loading) Text("Preparing…")
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        result?.let { r ->
            NowPlayingPreview(NowPlaying("Photo", frames = r.frames, delaysMs = r.delaysMs), Modifier.width(220.dp))
            Hint(if (r.animated) "Animated: ${r.frames.size} frames" else "Still picture, sent with exact colours")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = crop, onClick = { crop = true }, label = { Text("Crop to fill") })
                FilterChip(selected = !crop, onClick = { crop = false }, label = { Text("Fit whole picture") })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { Send.frames("Photo", stamp(), r.frames, r.delaysMs) }) { Text("Send to display") }
                OutlinedButton(onClick = {
                    LoyPixelApp.instance.library.save(Send.toGif(r.frames, r.delaysMs), "Photo ${stamp()}", "photo")
                    DisplayController.toast("Saved to Library > Mine")
                }) { Text("Save") }
            }
        }
    }
}
