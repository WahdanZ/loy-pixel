package io.github.wahdanz.loypixel.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.wahdanz.loypixel.display.NowPlaying
import io.github.wahdanz.loypixel.display.Transfer
import io.github.wahdanz.loypixel.protocol.GifDecoder
import io.github.wahdanz.loypixel.protocol.Rgb
import io.github.wahdanz.loypixel.render.ClockShapes
import io.github.wahdanz.loypixel.render.PixelCanvas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

fun PixelCanvas.toImageBitmap(): ImageBitmap {
    val argb = IntArray(pixels.size) { pixels[it] or (0xFF shl 24) }
    return Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** A crisp, nearest-neighbour picture of a 64x64 frame inside a dark bezel. */
@Composable
fun PixelImage(image: ImageBitmap?, modifier: Modifier = Modifier, corner: Int = 10) {
    Canvas(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(corner.dp))
            .background(Color.Black),
    ) {
        val img = image ?: return@Canvas
        drawImage(img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height), dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.None)
    }
}

/** The live preview: animates what was last sent (or re-renders a hardware clock every second). */
@Composable
fun NowPlayingPreview(np: NowPlaying?, modifier: Modifier = Modifier) {
    val bitmaps = remember(np) { np?.frames?.map { it.toImageBitmap() } ?: emptyList() }
    var index by remember(np) { mutableIntStateOf(0) }
    var clockImage by remember(np) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(np) {
        val clock = np?.clock
        if (clock != null) {
            while (true) {
                clockImage = ClockShapes.preview(clock.shape, Rgb.ofArgb(clock.fg), Rgb.ofArgb(clock.accent)).toImageBitmap()
                delay(1000)
            }
        } else if (bitmaps.size > 1) {
            while (true) {
                delay(np?.delaysMs?.getOrNull(index)?.coerceAtLeast(20)?.toLong() ?: 100L)
                index = (index + 1) % bitmaps.size
            }
        }
    }
    PixelImage(clockImage ?: bitmaps.getOrNull(index), modifier.border(2.dp, MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)))
}

/** First frame of a GIF, decoded off the main thread and cached. */
object ThumbCache {
    private val cache = android.util.LruCache<String, ImageBitmap>(200)
    fun get(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, img: ImageBitmap) = cache.put(key, img)
    fun clear(key: String) = cache.remove(key)
}

@Composable
fun GifThumb(key: String, load: () -> ByteArray, modifier: Modifier = Modifier) {
    var img by remember(key) { mutableStateOf(ThumbCache.get(key)) }
    LaunchedEffect(key) {
        if (img == null) {
            img = withContext(Dispatchers.Default) {
                runCatching {
                    val g = GifDecoder.decode(load(), maxFrames = 1)
                    PixelCanvas.fromRgb(g.frames[0], g.width, g.height).toImageBitmap()
                }.getOrNull()
            }?.also { ThumbCache.put(key, it) }
        }
    }
    PixelImage(img, modifier, corner = 8)
}

@Composable
fun SectionCard(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
fun TransferBar(t: Transfer, onCancel: () -> Unit) {
    SectionCard {
        Text(if (t.cancelling) "Cancelling after this frame…" else "Sending ${t.label}", style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(progress = { if (t.total > 0) t.done.toFloat() / t.total else 0f }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${t.done} / ${t.total} frames", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onCancel, enabled = !t.cancelling) { Text("Cancel") }
        }
    }
}

val PALETTE = listOf(
    0xFFFFFF, 0x000000, 0xFF2A6D, 0xFF4F9A, 0xFF8A00, 0xFFD23F, 0x3DD6F5, 0x05D9E8, 0x2EC4B6, 0x38B000,
    0x8AC926, 0x1982C4, 0x3A0CA3, 0x7209B7, 0xB5179E, 0x9E9E9E, 0x555555, 0x8B4513, 0xF4A261, 0xFFC0CB,
)

/** A row of colour swatches. Values are 0xRRGGBB. */
@Composable
fun ColorRow(selected: Int, onSelect: (Int) -> Unit, colors: List<Int> = PALETTE) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(colors) { c ->
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF000000 or c.toLong()))
                    .border(if (c == selected) 3.dp else 1.dp, if (c == selected) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape)
                    .clickable { onSelect(c) },
            )
        }
    }
}

@Composable
fun GradientButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(onClick = onClick, modifier = modifier, enabled = enabled) { Text(text) }
}

@Composable
fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun Gap(w: Int = 8) = Spacer(Modifier.width(w.dp))
