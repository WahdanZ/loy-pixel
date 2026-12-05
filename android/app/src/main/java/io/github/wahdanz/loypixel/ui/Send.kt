package io.github.wahdanz.loypixel.ui

import io.github.wahdanz.loypixel.LoyPixelApp
import io.github.wahdanz.loypixel.data.GifItem
import io.github.wahdanz.loypixel.data.LocalLibrary
import io.github.wahdanz.loypixel.display.DisplayController
import io.github.wahdanz.loypixel.display.NowPlaying
import io.github.wahdanz.loypixel.protocol.GifDecoder
import io.github.wahdanz.loypixel.protocol.GifEncoder
import io.github.wahdanz.loypixel.protocol.ImageCodec
import io.github.wahdanz.loypixel.render.PixelCanvas

/** Shared "send this to the display" helpers. Stills go as YSTP01 (exact colours), animations as GIF. */
object Send {
    fun preview(title: String, subtitle: String, gif: ByteArray): NowPlaying = runCatching {
        val g = GifDecoder.decode(gif)
        NowPlaying(title, subtitle, g.frames.map { PixelCanvas.fromRgb(it, g.width, g.height) }, g.delaysMs)
    }.getOrDefault(NowPlaying(title, subtitle))

    fun builtIn(item: GifItem) {
        val gif = LoyPixelApp.instance.catalog.bytes(item.file)
        DisplayController.sendGif(gif, preview(item.label, "Library", gif))
    }

    fun saved(item: LocalLibrary.Item) {
        val gif = item.file.readBytes()
        val p = preview(item.label, "My library", gif)
        if (p.frames.size == 1) {
            DisplayController.sendImage(ImageCodec.encodeYstp01(listOf(p.frames[0].toRgb()), 64, 64), p)
        } else {
            DisplayController.sendGif(gif, p)
        }
    }

    fun frames(title: String, subtitle: String, frames: List<PixelCanvas>, delaysMs: List<Int>) {
        val np = NowPlaying(title, subtitle, frames, delaysMs)
        if (frames.size == 1) {
            DisplayController.sendImage(ImageCodec.encodeYstp01(listOf(frames[0].toRgb()), 64, 64), np)
        } else {
            DisplayController.sendGif(toGif(frames, delaysMs), np)
        }
    }

    fun toGif(frames: List<PixelCanvas>, delaysMs: List<Int>): ByteArray =
        GifEncoder.encode(frames.map { it.toRgb() }, frames[0].width, frames[0].height, delaysMs.ifEmpty { List(frames.size) { 100 } })
}
