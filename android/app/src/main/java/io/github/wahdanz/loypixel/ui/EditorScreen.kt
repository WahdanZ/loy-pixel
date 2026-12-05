package io.github.wahdanz.loypixel.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.wahdanz.loypixel.LoyPixelApp
import io.github.wahdanz.loypixel.display.DisplayController
import io.github.wahdanz.loypixel.render.PixelCanvas
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Undo/redo history of whole 64x64 snapshots (cheap: 16 KB each). */
class EditorHistory(private val canvas: PixelCanvas, private val limit: Int = 60) {
    private val undo = ArrayDeque<IntArray>()
    private val redo = ArrayDeque<IntArray>()
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun checkpoint() {
        undo.addLast(canvas.pixels.copyOf())
        if (undo.size > limit) undo.removeFirst()
        redo.clear()
    }

    fun dropLastCheckpoint() {
        undo.removeLastOrNull()?.copyInto(canvas.pixels)
    }

    fun undo() {
        val prev = undo.removeLastOrNull() ?: return
        redo.addLast(canvas.pixels.copyOf())
        prev.copyInto(canvas.pixels)
    }

    fun redo() {
        val next = redo.removeLastOrNull() ?: return
        undo.addLast(canvas.pixels.copyOf())
        next.copyInto(canvas.pixels)
    }
}

enum class Tool(val label: String) { PENCIL("Pencil"), ERASER("Eraser"), FILL("Fill"), PICK("Eyedropper") }

@Composable
fun EditorScreen() {
    val canvas = remember { PixelCanvas(64, 64) }
    val history = remember { EditorHistory(canvas) }
    var version by remember { mutableIntStateOf(0) }
    var tool by remember { mutableStateOf(Tool.PENCIL) }
    var color by remember { mutableIntStateOf(0xFF4F9A) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val image = remember(version) { canvas.toImageBitmap() }
        Canvas(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clipToBounds()
                .background(Color(0xFF05060A))
                .pointerInput(tool, color) {
                    fun cell(p: Offset): Pair<Int, Int> {
                        val side = size.width.toFloat()
                        val x = ((p.x - offset.x) / scale / side * 64).toInt()
                        val y = ((p.y - offset.y) / scale / side * 64).toInt()
                        return x to y
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        history.checkpoint()
                        var last = cell(down.position)
                        var painting = true
                        when (tool) {
                            Tool.PENCIL -> canvas.set(last.first, last.second, color)
                            Tool.ERASER -> canvas.set(last.first, last.second, 0)
                            Tool.FILL -> canvas.floodFill(last.first, last.second, color)
                            Tool.PICK -> {
                                if (last.first in 0..63 && last.second in 0..63) color = canvas[last.first, last.second]
                                history.dropLastCheckpoint()
                                tool = Tool.PENCIL
                                painting = false
                            }
                        }
                        version++
                        do {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                if (painting) {
                                    // Two fingers: this is a zoom, not a stroke. Undo the first dot.
                                    history.dropLastCheckpoint()
                                    painting = false
                                    version++
                                }
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                val newScale = (scale * zoom).coerceIn(1f, 8f)
                                val side = size.width.toFloat()
                                offset = Offset(
                                    (offset.x + pan.x).coerceIn(side - side * newScale, 0f),
                                    (offset.y + pan.y).coerceIn(side - side * newScale, 0f),
                                )
                                scale = newScale
                                event.changes.forEach { it.consume() }
                            } else if (painting && pressed.size == 1 && (tool == Tool.PENCIL || tool == Tool.ERASER)) {
                                val c = cell(pressed[0].position)
                                if (c != last) {
                                    canvas.line(last.first, last.second, c.first, c.second, if (tool == Tool.ERASER) 0 else color)
                                    last = c
                                    version++
                                }
                                pressed[0].consume()
                            }
                        } while (event.changes.any { it.pressed })
                    }
                },
        ) {
            val side = size.width
            translate(offset.x, offset.y) {
                val s = (side * scale).toInt()
                drawImage(image, srcOffset = IntOffset.Zero, srcSize = IntSize(64, 64), dstSize = IntSize(s, s), filterQuality = FilterQuality.None)
                if (scale >= 2.5f) {
                    val step = s / 64f
                    val grid = Color.White.copy(alpha = 0.08f)
                    for (i in 0..64) {
                        drawLine(grid, Offset(i * step, 0f), Offset(i * step, s.toFloat()))
                        drawLine(grid, Offset(0f, i * step), Offset(s.toFloat(), i * step))
                    }
                }
            }
        }
        Hint("Draw with one finger. Pinch with two fingers to zoom and move.")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (t in Tool.entries) FilterChip(selected = tool == t, onClick = { tool = t }, label = { Text(t.label) })
        }
        ColorRow(color, { color = it; if (tool == Tool.ERASER || tool == Tool.PICK) tool = Tool.PENCIL })
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { history.undo(); version++ }, enabled = version >= 0 && history.canUndo) { Text("Undo") }
            TextButton(onClick = { history.redo(); version++ }, enabled = version >= 0 && history.canRedo) { Text("Redo") }
            TextButton(onClick = { history.checkpoint(); canvas.clear(); version++ }) { Text("Clear") }
            TextButton(onClick = { scale = 1f; offset = Offset.Zero }) { Text("Reset zoom") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { Send.frames("Drawing", "Pixel editor", listOf(canvas.copy()), listOf(1000)) }) { Text("Send to display") }
            OutlinedButton(onClick = {
                val label = "Drawing " + SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())
                LoyPixelApp.instance.library.save(Send.toGif(listOf(canvas.copy()), listOf(1000)), label, "drawing")
                DisplayController.toast("Saved to Library > Mine")
            }) { Text("Save") }
        }
    }
}
