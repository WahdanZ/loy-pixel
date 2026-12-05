package io.github.wahdanz.loypixel.render

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A small 0xRRGGBB raster with crisp (non anti-aliased) drawing: the pixel editor, clock bezels and
 * text frames all draw here. Pure Kotlin, so it is unit tested on the JVM.
 */
class PixelCanvas(val width: Int = 64, val height: Int = 64, fill: Int = 0) {
    val pixels = IntArray(width * height) { fill and 0xFFFFFF }

    operator fun get(x: Int, y: Int): Int = pixels[y * width + x]

    fun set(x: Int, y: Int, c: Int) {
        if (x in 0 until width && y in 0 until height) pixels[y * width + x] = c and 0xFFFFFF
    }

    fun copy(): PixelCanvas = PixelCanvas(width, height).also { pixels.copyInto(it.pixels) }

    fun clear(c: Int = 0) = pixels.fill(c and 0xFFFFFF)

    fun fillRect(x0: Int, y0: Int, x1: Int, y1: Int, c: Int) {
        for (y in minOf(y0, y1)..maxOf(y0, y1)) for (x in minOf(x0, x1)..maxOf(x0, x1)) set(x, y, c)
    }

    fun rect(x0: Int, y0: Int, x1: Int, y1: Int, c: Int, width: Int = 1) {
        for (i in 0 until width) {
            line(x0 + i, y0 + i, x1 - i, y0 + i, c); line(x0 + i, y1 - i, x1 - i, y1 - i, c)
            line(x0 + i, y0 + i, x0 + i, y1 - i, c); line(x1 - i, y0 + i, x1 - i, y1 - i, c)
        }
    }

    fun line(x0: Int, y0: Int, x1: Int, y1: Int, c: Int, width: Int = 1) {
        var x = x0
        var y = y0
        val dx = abs(x1 - x0)
        val dy = -abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        var err = dx + dy
        while (true) {
            if (width <= 1) set(x, y, c) else fillRect(x, y, x + width - 1, y + width - 1, c)
            if (x == x1 && y == y1) break
            val e2 = 2 * err
            if (e2 >= dy) { err += dy; x += sx }
            if (e2 <= dx) { err += dx; y += sy }
        }
    }

    fun polyline(points: List<Pair<Int, Int>>, c: Int, width: Int = 1) {
        for (i in 0 until points.size - 1) line(points[i].first, points[i].second, points[i + 1].first, points[i + 1].second, c, width)
    }

    /** Ellipse inside the box (inclusive), outline or filled. */
    fun ellipse(x0: Int, y0: Int, x1: Int, y1: Int, c: Int, filled: Boolean = false, width: Int = 1) {
        val cx = (x0 + x1) / 2.0
        val cy = (y0 + y1) / 2.0
        val rx = (x1 - x0) / 2.0
        val ry = (y1 - y0) / 2.0
        if (rx <= 0 || ry <= 0) return
        for (y in y0..y1) for (x in x0..x1) {
            val nx = (x - cx) / (rx + 0.5)
            val ny = (y - cy) / (ry + 0.5)
            val d = nx * nx + ny * ny
            if (d > 1.0) continue
            if (filled) {
                set(x, y, c)
            } else {
                val ix = (x - cx) / maxOf(0.5, rx + 0.5 - width)
                val iy = (y - cy) / maxOf(0.5, ry + 0.5 - width)
                if (ix * ix + iy * iy > 1.0) set(x, y, c)
            }
        }
    }

    /** Arc of a circle centred at (cx, cy), degrees clockwise from 3 o'clock (PIL convention). */
    fun arc(cx: Int, cy: Int, r: Int, startDeg: Int, endDeg: Int, c: Int) {
        var a = startDeg.toDouble()
        while (a <= endDeg) {
            val rad = Math.toRadians(a)
            set((cx + r * cos(rad)).roundToInt(), (cy + r * sin(rad)).roundToInt(), c)
            a += 1.5
        }
    }

    fun roundRect(x0: Int, y0: Int, x1: Int, y1: Int, radius: Int, outline: Int?, fill: Int? = null) {
        val r = radius.coerceAtMost(minOf(x1 - x0, y1 - y0) / 2)
        for (y in y0..y1) for (x in x0..x1) {
            val inside = cornerInside(x, y, x0, y0, x1, y1, r, 0)
            if (!inside) continue
            val edge = !cornerInside(x, y, x0 + 1, y0 + 1, x1 - 1, y1 - 1, maxOf(0, r - 1), 0)
            if (edge && outline != null) set(x, y, outline) else if (fill != null) set(x, y, fill)
        }
    }

    private fun cornerInside(x: Int, y: Int, x0: Int, y0: Int, x1: Int, y1: Int, r: Int, pad: Int): Boolean {
        if (x < x0 - pad || x > x1 + pad || y < y0 - pad || y > y1 + pad) return false
        val cx = when { x < x0 + r -> x0 + r; x > x1 - r -> x1 - r; else -> return true }
        val cy = when { y < y0 + r -> y0 + r; y > y1 - r -> y1 - r; else -> return true }
        val dx = x - cx
        val dy = y - cy
        return dx * dx + dy * dy <= r * r + r
    }

    /** 4-way flood fill (paint bucket). Returns the number of pixels changed. */
    fun floodFill(x: Int, y: Int, c: Int): Int {
        if (x !in 0 until width || y !in 0 until height) return 0
        val target = this[x, y]
        val color = c and 0xFFFFFF
        if (target == color) return 0
        var n = 0
        val stack = ArrayDeque<Int>()
        stack.add(y * width + x)
        while (stack.isNotEmpty()) {
            val i = stack.removeLast()
            if (pixels[i] != target) continue
            pixels[i] = color
            n++
            val px = i % width
            val py = i / width
            if (px > 0) stack.add(i - 1)
            if (px < width - 1) stack.add(i + 1)
            if (py > 0) stack.add(i - width)
            if (py < height - 1) stack.add(i + width)
        }
        return n
    }

    fun blit(src: PixelCanvas, ox: Int, oy: Int, transparent: Int? = null) {
        for (y in 0 until src.height) for (x in 0 until src.width) {
            val c = src[x, y]
            if (c != transparent) set(ox + x, oy + y, c)
        }
    }

    fun toRgb(): ByteArray {
        val out = ByteArray(pixels.size * 3)
        for (i in pixels.indices) {
            out[i * 3] = (pixels[i] shr 16).toByte(); out[i * 3 + 1] = (pixels[i] shr 8).toByte(); out[i * 3 + 2] = pixels[i].toByte()
        }
        return out
    }

    companion object {
        fun fromRgb(rgb: ByteArray, w: Int = 64, h: Int = 64): PixelCanvas {
            val c = PixelCanvas(w, h)
            for (i in 0 until w * h) {
                c.pixels[i] = ((rgb[i * 3].toInt() and 0xFF) shl 16) or ((rgb[i * 3 + 1].toInt() and 0xFF) shl 8) or (rgb[i * 3 + 2].toInt() and 0xFF)
            }
            return c
        }

        fun rgb(r: Int, g: Int, b: Int) = ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }
}
