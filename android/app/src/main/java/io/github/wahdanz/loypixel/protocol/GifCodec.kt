package io.github.wahdanz.loypixel.protocol

import java.io.ByteArrayOutputStream

/**
 * Minimal animated GIF89a writer for the panel's native GIF passthrough (from LOY Studio's
 * GifEncoder.kt). One global palette: the frames' exact colours when there are 256 or fewer (pixel
 * art survives unchanged); otherwise the 256 most used colours of a 5-5-5 reduced histogram, with
 * nearest-colour mapping (photos). Infinite loop, disposal 2.
 */
object GifEncoder {
    fun encode(frames: List<ByteArray>, width: Int, height: Int, delayMs: Int): ByteArray =
        encode(frames, width, height, List(frames.size) { delayMs })

    fun encode(frames: List<ByteArray>, width: Int, height: Int, delaysMs: List<Int>): ByteArray {
        require(frames.isNotEmpty()) { "No frames" }
        frames.forEach { require(it.size == width * height * 3) { "Frame must be RGB ${width}x$height" } }

        val exact = LinkedHashMap<Int, Int>()
        outer@ for (f in frames) for (i in 0 until width * height) {
            val c = rgbAt(f, i)
            if (c !in exact) {
                if (exact.size == 256) {
                    exact.clear()
                    break@outer
                }
                exact[c] = exact.size
            }
        }
        val palette: IntArray = if (exact.isNotEmpty()) exact.keys.toIntArray() else quantize(frames, width * height)
        val cache = HashMap<Int, Int>()
        fun indexOf(c: Int): Int = exact[c] ?: cache.getOrPut(c) { nearest(palette, c) }

        val bits = maxOf(2, 32 - Integer.numberOfLeadingZeros(maxOf(1, palette.size - 1)))
        val tableSize = 1 shl bits
        val out = ByteArrayOutputStream()
        out.write("GIF89a".toByteArray())
        le16(out, width)
        le16(out, height)
        out.write(0x80 or ((bits - 1) shl 4) or (bits - 1))
        out.write(0)
        out.write(0)
        for (i in 0 until tableSize) {
            val c = if (i < palette.size) palette[i] else 0
            out.write((c shr 16) and 0xFF); out.write((c shr 8) and 0xFF); out.write(c and 0xFF)
        }
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B))
        out.write("NETSCAPE2.0".toByteArray())
        out.write(byteArrayOf(0x03, 0x01, 0x00, 0x00, 0x00))
        for ((fi, f) in frames.withIndex()) {
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 0x04, (2 shl 2).toByte()))
            le16(out, maxOf(2, (delaysMs[fi] + 5) / 10))
            out.write(byteArrayOf(0x00, 0x00))
            out.write(0x2C)
            le16(out, 0); le16(out, 0); le16(out, width); le16(out, height)
            out.write(0)
            val indices = ByteArray(width * height) { i -> indexOf(rgbAt(f, i)).toByte() }
            out.write(bits)
            writeSubBlocks(out, lzw(indices, bits))
        }
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun quantize(frames: List<ByteArray>, n: Int): IntArray {
        val counts = HashMap<Int, Int>()
        val sumR = HashMap<Int, Long>()
        val sumG = HashMap<Int, Long>()
        val sumB = HashMap<Int, Long>()
        for (f in frames) for (i in 0 until n) {
            val c = rgbAt(f, i)
            val key = (((c shr 19) and 31) shl 10) or (((c shr 11) and 31) shl 5) or ((c shr 3) and 31)
            counts[key] = (counts[key] ?: 0) + 1
            sumR[key] = (sumR[key] ?: 0) + ((c shr 16) and 0xFF)
            sumG[key] = (sumG[key] ?: 0) + ((c shr 8) and 0xFF)
            sumB[key] = (sumB[key] ?: 0) + (c and 0xFF)
        }
        return counts.entries.sortedByDescending { it.value }.take(256).map { (k, cnt) ->
            ((sumR[k]!! / cnt).toInt() shl 16) or ((sumG[k]!! / cnt).toInt() shl 8) or (sumB[k]!! / cnt).toInt()
        }.toIntArray()
    }

    private fun nearest(palette: IntArray, c: Int): Int {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        var best = 0
        var bestD = Int.MAX_VALUE
        for ((i, p) in palette.withIndex()) {
            val dr = r - ((p shr 16) and 0xFF)
            val dg = g - ((p shr 8) and 0xFF)
            val db = b - (p and 0xFF)
            val d = 2 * dr * dr + 4 * dg * dg + 3 * db * db
            if (d < bestD) { bestD = d; best = i }
        }
        return best
    }

    private fun rgbAt(f: ByteArray, i: Int) =
        ((f[i * 3].toInt() and 0xFF) shl 16) or ((f[i * 3 + 1].toInt() and 0xFF) shl 8) or (f[i * 3 + 2].toInt() and 0xFF)

    private fun le16(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v shr 8) and 0xFF)
    }

    private fun writeSubBlocks(out: ByteArrayOutputStream, data: ByteArray) {
        var i = 0
        while (i < data.size) {
            val n = minOf(255, data.size - i)
            out.write(n)
            out.write(data, i, n)
            i += n
        }
        out.write(0)
    }

    /** Variable-width LZW as GIF requires (codes up to 12 bits, clear when the table is full). */
    private fun lzw(indices: ByteArray, minCodeSize: Int): ByteArray {
        val clear = 1 shl minCodeSize
        val eoi = clear + 1
        val out = ByteArrayOutputStream()
        var bitBuf = 0L
        var bitCount = 0
        var codeSize = minCodeSize + 1
        fun emit(code: Int) {
            bitBuf = bitBuf or (code.toLong() shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                out.write((bitBuf and 0xFF).toInt())
                bitBuf = bitBuf shr 8
                bitCount -= 8
            }
        }
        val table = HashMap<Int, Int>()
        var next = eoi + 1
        emit(clear)
        var prefix = indices[0].toInt() and 0xFF
        for (k in 1 until indices.size) {
            val c = indices[k].toInt() and 0xFF
            val key = (prefix shl 8) or c
            val found = table[key]
            if (found != null) {
                prefix = found
                continue
            }
            emit(prefix)
            if (next < 4096) {
                if (next == (1 shl codeSize) && codeSize < 12) codeSize++
                table[key] = next
                next++
            } else {
                emit(clear)
                table.clear()
                next = eoi + 1
                codeSize = minCodeSize + 1
            }
            prefix = c
        }
        emit(prefix)
        if (next == (1 shl codeSize) && codeSize < 12) codeSize++
        emit(eoi)
        if (bitCount > 0) out.write((bitBuf and 0xFF).toInt())
        return out.toByteArray()
    }
}

/** A decoded GIF: full-canvas RGB24 frames with their delays. */
class DecodedGif(val width: Int, val height: Int, val frames: List<ByteArray>, val delaysMs: List<Int>)

/**
 * Small pure-Kotlin GIF decoder (no Android APIs, so it runs in unit tests): used for the live
 * preview, library thumbnails, editing saved drawings and importing GIFs from the photo picker.
 * Handles global/local palettes, interlacing, transparency and disposal 1/2.
 */
object GifDecoder {
    fun decode(data: ByteArray, maxFrames: Int = 300): DecodedGif {
        require(data.size >= 13 && data.startsWith("GIF".toByteArray())) { "Not a GIF file" }
        val w = data.u16le(6)
        val h = data.u16le(8)
        require(w in 1..4096 && h in 1..4096) { "Unsupported GIF size ${w}x$h" }
        val packed = data.u8(10)
        val bgIndex = data.u8(11)
        var pos = 13
        var globalPal: IntArray? = null
        if (packed and 0x80 != 0) {
            val n = 1 shl ((packed and 7) + 1)
            globalPal = IntArray(n) { i -> rgb(data, pos + i * 3) }
            pos += n * 3
        }
        val canvas = IntArray(w * h) // 0xRRGGBB, starts black like the panel
        val frames = ArrayList<ByteArray>()
        val delays = ArrayList<Int>()
        var delay = 100
        var transparent = -1
        var disposal = 0
        while (pos < data.size && frames.size < maxFrames) {
            when (data.u8(pos)) {
                0x21 -> {
                    val label = data.u8(pos + 1)
                    pos += 2
                    if (label == 0xF9 && pos + 5 < data.size) {
                        val p = data.u8(pos + 1)
                        disposal = (p shr 2) and 7
                        delay = data.u16le(pos + 2) * 10
                        transparent = if (p and 1 != 0) data.u8(pos + 4) else -1
                    }
                    pos = skipSubBlocks(data, pos)
                }
                0x2C -> {
                    val fx = data.u16le(pos + 1)
                    val fy = data.u16le(pos + 3)
                    val fw = data.u16le(pos + 5)
                    val fh = data.u16le(pos + 7)
                    val fp = data.u8(pos + 9)
                    pos += 10
                    var pal = globalPal
                    if (fp and 0x80 != 0) {
                        val n = 1 shl ((fp and 7) + 1)
                        pal = IntArray(n) { i -> rgb(data, pos + i * 3) }
                        pos += n * 3
                    }
                    val minCode = data.u8(pos)
                    pos += 1
                    val blockStart = pos
                    pos = skipSubBlocks(data, pos)
                    val lzwData = collectSubBlocks(data, blockStart)
                    val indices = lzwDecode(lzwData, minCode, fw * fh)
                    val before = if (disposal == 3) canvas.copyOf() else null
                    val rows = if (fp and 0x40 != 0) interlacedRows(fh) else IntArray(fh) { it }
                    val p = pal ?: IntArray(256) { (it shl 16) or (it shl 8) or it }
                    for (row in 0 until fh) {
                        val y = fy + rows[row]
                        if (y !in 0 until h) continue
                        for (x in 0 until fw) {
                            val cx = fx + x
                            if (cx !in 0 until w) continue
                            val idx = indices[row * fw + x].toInt() and 0xFF
                            if (idx == transparent || idx >= p.size) continue
                            canvas[y * w + cx] = p[idx]
                        }
                    }
                    frames.add(toRgb(canvas))
                    delays.add(if (delay <= 10) 100 else delay)
                    when (disposal) {
                        2 -> {
                            val bg = if (transparent >= 0 || globalPal == null || bgIndex >= globalPal.size) 0 else globalPal[bgIndex]
                            for (y in fy until minOf(h, fy + fh)) for (x in fx until minOf(w, fx + fw)) canvas[y * w + x] = bg
                        }
                        3 -> before?.copyInto(canvas)
                    }
                    transparent = -1
                    disposal = 0
                    delay = 100
                }
                0x3B -> break
                else -> pos++ // stray byte: resync
            }
        }
        require(frames.isNotEmpty()) { "GIF has no frames" }
        return DecodedGif(w, h, frames, delays)
    }

    private fun rgb(d: ByteArray, o: Int) = (d.u8(o) shl 16) or (d.u8(o + 1) shl 8) or d.u8(o + 2)

    private fun toRgb(c: IntArray): ByteArray {
        val out = ByteArray(c.size * 3)
        for (i in c.indices) {
            out[i * 3] = (c[i] shr 16).toByte(); out[i * 3 + 1] = (c[i] shr 8).toByte(); out[i * 3 + 2] = c[i].toByte()
        }
        return out
    }

    private fun interlacedRows(h: Int): IntArray {
        val rows = ArrayList<Int>(h)
        for ((start, step) in listOf(0 to 8, 4 to 8, 2 to 4, 1 to 2)) {
            var y = start
            while (y < h) { rows.add(y); y += step }
        }
        return rows.toIntArray()
    }

    private fun skipSubBlocks(d: ByteArray, start: Int): Int {
        var p = start
        while (p < d.size) {
            val n = d.u8(p)
            p += 1 + n
            if (n == 0) break
        }
        return p
    }

    private fun collectSubBlocks(d: ByteArray, start: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var p = start
        while (p < d.size) {
            val n = d.u8(p)
            if (n == 0) break
            out.write(d, p + 1, minOf(n, d.size - p - 1))
            p += 1 + n
        }
        return out.toByteArray()
    }

    private fun lzwDecode(data: ByteArray, minCode: Int, pixels: Int): ByteArray {
        val out = ByteArray(pixels)
        val clear = 1 shl minCode
        val eoi = clear + 1
        val prefix = IntArray(4096)
        val suffix = ByteArray(4096)
        val firstChar = ByteArray(4096)
        for (i in 0 until clear) { suffix[i] = i.toByte(); firstChar[i] = i.toByte(); prefix[i] = -1 }
        val stack = ByteArray(4097)
        var codeSize = minCode + 1
        var next = eoi + 1
        var old = -1
        var bitBuf = 0
        var bitCount = 0
        var op = 0
        var dp = 0
        while (op < pixels) {
            while (bitCount < codeSize) {
                if (dp >= data.size) return out
                bitBuf = bitBuf or ((data[dp++].toInt() and 0xFF) shl bitCount)
                bitCount += 8
            }
            val code = bitBuf and ((1 shl codeSize) - 1)
            bitBuf = bitBuf ushr codeSize
            bitCount -= codeSize
            if (code == clear) {
                codeSize = minCode + 1; next = eoi + 1; old = -1
                continue
            }
            if (code == eoi) break
            var sp = 0
            var c: Int
            if (old == -1) {
                if (code >= next) break
                out[op++] = suffix[code]
                old = code
                continue
            }
            if (code < next) {
                c = code
            } else {
                stack[sp++] = firstChar[old]
                c = old
            }
            while (c >= clear && sp < 4096) {
                stack[sp++] = suffix[c]
                c = prefix[c]
            }
            stack[sp++] = suffix[c]
            val first = suffix[c]
            if (next < 4096) {
                prefix[next] = old
                suffix[next] = first
                firstChar[next] = firstChar[old]
                next++
                if (next == (1 shl codeSize) && codeSize < 12) codeSize++
            }
            while (sp > 0 && op < pixels) out[op++] = stack[--sp]
            old = code
        }
        return out
    }
}
