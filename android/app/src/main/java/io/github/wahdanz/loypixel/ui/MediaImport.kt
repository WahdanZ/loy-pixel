package io.github.wahdanz.loypixel.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import io.github.wahdanz.loypixel.protocol.GifDecoder
import io.github.wahdanz.loypixel.protocol.ImageCodec
import io.github.wahdanz.loypixel.protocol.startsWith
import io.github.wahdanz.loypixel.render.PixelCanvas

/**
 * Turns a picture from the system photo picker into 64x64 frames. The picker grants access to that
 * one file, so no storage permission is needed. Stills are scaled with filtering (photos look
 * smoother); GIF frames keep nearest-neighbour sampling (pixel art stays crisp).
 */
object MediaImport {
    data class Imported(val frames: List<PixelCanvas>, val delaysMs: List<Int>, val animated: Boolean)

    private const val MAX_BYTES = 20 * 1024 * 1024
    private const val MAX_FRAMES = 120

    fun load(context: Context, uri: Uri, crop: Boolean, size: Int = 64): Imported {
        val bytes = context.contentResolver.openInputStream(uri)?.use { s ->
            val buf = s.readBytes()
            require(buf.size <= MAX_BYTES) { "That file is too large (over 20 MB)." }
            buf
        } ?: throw IllegalArgumentException("Could not open that file.")
        if (bytes.startsWith("GIF".toByteArray())) {
            val gif = GifDecoder.decode(bytes, maxFrames = MAX_FRAMES)
            if (gif.frames.size > 1) {
                val frames = gif.frames.map { PixelCanvas.fromRgb(fitRgb(it, gif.width, gif.height, crop, size), size, size) }
                return Imported(frames, gif.delaysMs, true)
            }
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        require(opts.outWidth > 0) { "This file is not a picture LOY Pixel can read." }
        var sample = 1
        while (opts.outWidth / (sample * 2) >= size * 4 && opts.outHeight / (sample * 2) >= size * 4) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalArgumentException("This file is not a picture LOY Pixel can read.")
        return Imported(listOf(scaleBitmap(bmp, crop, size)), listOf(1000), false)
    }

    private fun fitRgb(rgb: ByteArray, w: Int, h: Int, crop: Boolean, size: Int): ByteArray {
        if (!crop) return ImageCodec.fitFrame(rgb, w, h, size, size, keepAspect = true)
        val side = minOf(w, h)
        val ox = (w - side) / 2
        val oy = (h - side) / 2
        val sq = ByteArray(side * side * 3)
        for (y in 0 until side) System.arraycopy(rgb, ((oy + y) * w + ox) * 3, sq, y * side * 3, side * 3)
        return ImageCodec.resizeNearest(sq, side, side, size, size)
    }

    private fun scaleBitmap(src: Bitmap, crop: Boolean, size: Int): PixelCanvas {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(android.graphics.Color.BLACK)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        if (crop) {
            val side = minOf(src.width, src.height)
            val sx = (src.width - side) / 2
            val sy = (src.height - side) / 2
            c.drawBitmap(src, Rect(sx, sy, sx + side, sy + side), Rect(0, 0, size, size), paint)
        } else {
            val scale = minOf(size.toFloat() / src.width, size.toFloat() / src.height)
            val w = maxOf(1, (src.width * scale).toInt())
            val h = maxOf(1, (src.height * scale).toInt())
            val l = (size - w) / 2
            val t = (size - h) / 2
            c.drawBitmap(src, Rect(0, 0, src.width, src.height), Rect(l, t, l + w, t + h), paint)
        }
        val px = IntArray(size * size)
        out.getPixels(px, 0, size, 0, 0, size, size)
        return PixelCanvas(size, size).also { pc -> for (i in px.indices) pc.pixels[i] = px[i] and 0xFFFFFF }
    }
}
