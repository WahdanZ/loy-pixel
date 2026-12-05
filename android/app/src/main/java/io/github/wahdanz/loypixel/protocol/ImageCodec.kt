package io.github.wahdanz.loypixel.protocol

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * YSTP01 image/animation container (port of image_codec.py / imageCodec.js).
 *
 * Header (15 bytes): "YSTP01" | width u16 | height u16 | frame_count u16 | len_valid u16 | bpp u8
 * Palette (bpp <= 8): 3 * (1 << bpp) bytes in first-seen order. Pixels: top-down rows; bpp <= 8 packed
 * LSB-first per row (row padded to whole bytes), bpp 24 = raw R G B. Frames are RGB24 byte arrays.
 */
object ImageCodec {
    fun buildGammaLut(gamma: Double): IntArray = IntArray(256) { a ->
        if (gamma == 1.0) a else (256.0 * StrictMath.pow((a + 0.5) / 256.0, gamma) - 0.5).toInt().coerceIn(0, 255)
    }

    fun encodeYstp01(
        framesRgb: List<ByteArray>, width: Int, height: Int,
        gamma: Double = 1.0, lenValid: Int? = null, forceRgb24: Boolean = false,
    ): ByteArray {
        require(framesRgb.isNotEmpty()) { "framesRgb must contain at least one frame" }
        val expected = width * height * 3
        framesRgb.forEachIndexed { i, f -> require(f.size == expected) { "Frame $i has ${f.size} bytes, expected $expected" } }
        val frames = if (gamma != 1.0) {
            val lut = buildGammaLut(gamma)
            framesRgb.map { f -> ByteArray(f.size) { lut[f[it].toInt() and 0xFF].toByte() } }
        } else {
            framesRgb
        }

        val palette = ArrayList<Int>()
        val paletteMap = HashMap<Int, Int>()
        var bpp = if (forceRgb24) 24 else 1
        if (!forceRgb24) {
            var maxColors = 1 shl bpp
            scan@ for (f in frames) {
                var i = 0
                while (i < expected) {
                    val key = ((f[i].toInt() and 0xFF) shl 16) or ((f[i + 1].toInt() and 0xFF) shl 8) or (f[i + 2].toInt() and 0xFF)
                    i += 3
                    if (key in paletteMap) continue
                    paletteMap[key] = palette.size
                    palette.add(key)
                    if (palette.size > maxColors) {
                        bpp = bpp shl 1
                        if (bpp > 8) {
                            bpp = 24
                            break@scan
                        }
                        maxColors = 1 shl bpp
                    }
                }
            }
        }

        val paletteBytes = if (bpp <= 8) 3 * (1 shl bpp) else 0
        val stride = if (bpp == 24) width * 3 else (width * bpp + 7) / 8
        val out = ByteArray(15 + paletteBytes + stride * height * frames.size)
        YSTP_MAGIC.copyInto(out, 0)
        pack("HHHHB", width, height, frames.size, lenValid ?: width, bpp).copyInto(out, 6)
        if (bpp <= 8) {
            palette.forEachIndexed { idx, key ->
                val off = 15 + 3 * idx
                out[off] = (key shr 16).toByte()
                out[off + 1] = (key shr 8).toByte()
                out[off + 2] = key.toByte()
            }
        }
        var pos = 15 + paletteBytes
        for (f in frames) {
            if (bpp == 24) {
                f.copyInto(out, pos)
                pos += expected
                continue
            }
            for (y in 0 until height) {
                var acc = 0
                var bits = 0
                for (x in 0 until width) {
                    val p = (y * width + x) * 3
                    val key = ((f[p].toInt() and 0xFF) shl 16) or ((f[p + 1].toInt() and 0xFF) shl 8) or (f[p + 2].toInt() and 0xFF)
                    acc = acc or (paletteMap[key]!! shl bits)
                    bits += bpp
                    if (bits == 8) {
                        out[pos++] = acc.toByte()
                        acc = 0
                        bits = 0
                    }
                }
                if (bits > 0) out[pos++] = acc.toByte()
            }
        }
        return out
    }

    private val YSTP_MAGIC = "YSTP01".toByteArray()

    fun encodeSolidColorYstp01(width: Int, height: Int, r: Int, g: Int, b: Int, gamma: Double = 1.0): ByteArray {
        val f = ByteArray(width * height * 3)
        for (i in f.indices step 3) {
            f[i] = r.toByte(); f[i + 1] = g.toByte(); f[i + 2] = b.toByte()
        }
        return encodeYstp01(listOf(f), width, height, gamma = gamma)
    }

    /** Decode YSTP01 back to RGB24 frames (simulator preview and tests). */
    fun decodeYstp01(data: ByteArray): Triple<Int, Int, List<ByteArray>> {
        require(data.startsWith(YSTP_MAGIC) && data.size >= 15) { "Not a YSTP01 payload" }
        val w = data.u16le(6)
        val h = data.u16le(8)
        val n = data.u16le(10)
        val bpp = data.u8(14)
        val palBytes = if (bpp <= 8) 3 * (1 shl bpp) else 0
        val stride = if (bpp == 24) w * 3 else (w * bpp + 7) / 8
        var pos = 15 + palBytes
        val frames = (0 until n).map {
            val f = ByteArray(w * h * 3)
            if (bpp == 24) {
                data.copyInto(f, 0, pos, pos + f.size)
            } else {
                for (y in 0 until h) for (x in 0 until w) {
                    val bit = x * bpp
                    val idx = (data.u8(pos + y * stride + bit / 8) shr (bit % 8)) and ((1 shl bpp) - 1)
                    val o = (y * w + x) * 3
                    f[o] = data[15 + idx * 3]; f[o + 1] = data[16 + idx * 3]; f[o + 2] = data[17 + idx * 3]
                }
            }
            pos += stride * h
            f
        }
        return Triple(w, h, frames)
    }

    /** Pillow's affine nearest sampling (accumulated pixel centres). */
    private fun nearestTable(src: Int, dst: Int): IntArray {
        val scale = src.toDouble() / dst
        var pos = scale * 0.5
        return IntArray(dst) {
            val v = minOf(src - 1, pos.toInt())
            pos += scale
            v
        }
    }

    /** Nearest-neighbour resize of an RGB24 buffer; matches Pillow resize(..., NEAREST). */
    fun resizeNearest(rgb: ByteArray, srcW: Int, srcH: Int, dstW: Int, dstH: Int): ByteArray {
        if (srcW == dstW && srcH == dstH) return rgb.copyOf()
        val xs = nearestTable(srcW, dstW)
        val ys = nearestTable(srcH, dstH)
        val out = ByteArray(dstW * dstH * 3)
        var o = 0
        for (y in 0 until dstH) {
            val row = ys[y] * srcW
            for (x in 0 until dstW) {
                val p = (row + xs[x]) * 3
                out[o++] = rgb[p]; out[o++] = rgb[p + 1]; out[o++] = rgb[p + 2]
            }
        }
        return out
    }

    /** Pillow Image.thumbnail() target size: keeps aspect, never upscales. */
    fun fitThumbnail(srcW: Int, srcH: Int, maxW: Int, maxH: Int): Pair<Int, Int> {
        if (maxW >= srcW && maxH >= srcH) return srcW to srcH
        val aspect = srcW.toDouble() / srcH
        fun roundAspect(number: Double, key: (Int) -> Double): Int {
            val lo = floor(number).toInt()
            val hi = ceil(number).toInt()
            return maxOf(if (key(lo) <= key(hi)) lo else hi, 1)
        }
        var x = maxW
        var y = maxH
        if (x.toDouble() / y >= aspect) {
            val yy = y
            x = roundAspect(yy * aspect) { n -> abs(aspect - n.toDouble() / yy) }
        } else {
            val xx = x
            y = roundAspect(xx / aspect) { n -> if (n == 0) 0.0 else abs(aspect - xx.toDouble() / n) }
        }
        return x to y
    }

    /** Scale one RGB24 frame to width x height. keepAspect: thumbnail-fit and centre on black; else stretch. */
    fun fitFrame(rgb: ByteArray, srcW: Int, srcH: Int, width: Int, height: Int, keepAspect: Boolean = false): ByteArray {
        if (!keepAspect) return resizeNearest(rgb, srcW, srcH, width, height)
        val (tw, th) = fitThumbnail(srcW, srcH, width, height)
        val scaled = resizeNearest(rgb, srcW, srcH, tw, th)
        val canvas = ByteArray(width * height * 3)
        val ox = Math.floorDiv(width - tw, 2)
        val oy = Math.floorDiv(height - th, 2)
        for (y in 0 until th) {
            val dy = oy + y
            if (dy < 0 || dy >= height) continue
            for (x in 0 until tw) {
                val dx = ox + x
                if (dx < 0 || dx >= width) continue
                val s = (y * tw + x) * 3
                val d = (dy * width + dx) * 3
                canvas[d] = scaled[s]; canvas[d + 1] = scaled[s + 1]; canvas[d + 2] = scaled[s + 2]
            }
        }
        return canvas
    }

    data class RgbFrame(val rgb: ByteArray, val width: Int, val height: Int)

    fun framesToYstp01(frames: List<RgbFrame>, width: Int, height: Int, gamma: Double = 1.0, keepAspect: Boolean = false): ByteArray =
        encodeYstp01(frames.map { fitFrame(it.rgb, it.width, it.height, width, height, keepAspect) }, width, height, gamma = gamma)
}
