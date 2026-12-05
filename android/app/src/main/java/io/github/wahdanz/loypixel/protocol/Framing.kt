package io.github.wahdanz.loypixel.protocol

import java.nio.charset.Charset

/*
 * Kotlin port of loy_pixel/protocol (Python) and mobile/protocol (JS): constants, byte helpers,
 * TLV framing, checksum and the streaming notification parser. Golden-tested byte for byte against
 * mobile/test/fixtures/protocol_golden.json (ProtocolGoldenTest).
 *
 * HARDWARE RULES (docs/hardware/safety.md): cmd_type 4 (OTA) is never built (rule 7); uploads are
 * stop-and-wait (StopAndWaitTransport, rule 2); live uploads go to the hidden slot and switch with
 * dispatch + pgm_play (SlotPresenter, rules 3 and 6).
 */

const val BLE_SERVICE_UUID = "0000fff0-0000-1000-8000-00805f9b34fb"
const val BLE_NOTIFY_CHAR_UUID = "0000fff1-0000-1000-8000-00805f9b34fb"
const val BLE_WRITE_CHAR_UUID = "0000fff2-0000-1000-8000-00805f9b34fb"
const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"

/** Advertised name prefixes of YS-protocol panels (module 29a0). */
val DEFAULT_DEVICE_PREFIXES = listOf("YS", "TL")

const val PACKET_MAGIC = 0x55AA
const val PACKET_TARGET_BROADCAST = 0xFFFF
const val FLAG_CHECKSUM = 0x80
const val FLAG_ACK_REQUIRED = 0x40
const val FLAG_VERSION_BIT = 0x01
const val FLAG_DEFAULT = FLAG_CHECKSUM or FLAG_ACK_REQUIRED or FLAG_VERSION_BIT // 0xC1
const val FLAG_NO_ACK = FLAG_CHECKSUM or FLAG_VERSION_BIT // 0x81

const val CMD_TYPE_SET = 2
const val CMD_TYPE_GET = 3
const val CMD_TYPE_UPGRADE = 4 // OTA: never built
const val RESP_TYPE_SET_ACK = 130
const val RESP_TYPE_GET_ACK = 131
const val RESP_TYPE_UPGRADE_ACK = 132
const val RESP_TYPE_UPLOAD = 6

const val DEFAULT_BLE_CHUNK_SIZE = 180
const val DEFAULT_DATA_CHUNK_SIZE = 960

/** cmd_type 4 = firmware UPGRADE/OTA. Never built or sent: it can permanently brick the panel. */
val FORBIDDEN_CMD_TYPES = setOf(CMD_TYPE_UPGRADE)

/** TLV tags recovered from modules a829 and 3341. */
object Tlv {
    const val POWER = 4
    const val TIMING = 5
    const val LIGHT = 6
    const val DELETE = 8
    const val DATA_SAVE = 9
    const val DEV_INFO = 10
    const val ID_PRO = 12
    const val ID_RECT = 13
    const val ID_ITEM = 14
    const val ITEM_CTRL = 17
    const val DATA_META = 18
    const val DATA_CHUNK = 19
    const val ANIMATE = 20
    const val BORDER = 21
    const val PERIOD_PRO = 22
    const val DISPATCH = 24
    const val COVER_PRO = 25
    const val PARAM_DEV = 27
    const val PRO_PROP = 28
    const val RECT_POS = 29
    const val ROTATE = 47
    const val GAME = 48
    const val RT_DRAW = 50
    const val ANI_NUM = 51
    const val PGM_KEY = 53
    const val PGM_PLAY = 54
    const val PWD = 55
    const val GLOBAL_ANI = 56
    const val MIRROR = 58
}

// ---------------------------------------------------------------------------------------------
// Bytes
// ---------------------------------------------------------------------------------------------

val EMPTY = ByteArray(0)

/** Python `bytes([...])`: every value must already be in 0..255. */
fun bytesOf(vararg values: Int): ByteArray {
    val out = ByteArray(values.size)
    for ((i, v) in values.withIndex()) {
        require(v in 0..0xFF) { "bytes must be in range(0, 256), got $v" }
        out[i] = v.toByte()
    }
    return out
}

fun concat(vararg parts: ByteArray): ByteArray {
    val out = ByteArray(parts.sumOf { it.size })
    var off = 0
    for (p in parts) {
        p.copyInto(out, off)
        off += p.size
    }
    return out
}

fun concat(parts: List<ByteArray>): ByteArray = concat(*parts.toTypedArray())

/** Little-endian `struct.pack("<" + fmt, ...)` for the 'B' (uint8) and 'H' (uint16) codes. */
fun pack(fmt: String, vararg values: Int): ByteArray {
    require(fmt.length == values.size) { "pack('$fmt') expects ${fmt.length} values, got ${values.size}" }
    val out = ArrayList<Byte>(fmt.length * 2)
    for ((i, code) in fmt.withIndex()) {
        val v = values[i]
        when (code) {
            'B' -> {
                require(v in 0..0xFF) { "pack('$fmt'): value $v out of range for 'B'" }
                out.add(v.toByte())
            }
            'H' -> {
                require(v in 0..0xFFFF) { "pack('$fmt'): value $v out of range for 'H'" }
                out.add((v and 0xFF).toByte())
                out.add(((v shr 8) and 0xFF).toByte())
            }
            else -> throw IllegalArgumentException("pack: unsupported format code '$code'")
        }
    }
    return out.toByteArray()
}

fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF
fun ByteArray.u16le(i: Int): Int = u8(i) or (u8(i + 1) shl 8)
fun ByteArray.toHex(): String {
    val sb = StringBuilder(size * 2)
    for (b in this) {
        val v = b.toInt() and 0xFF
        sb.append(HEX[v shr 4]).append(HEX[v and 0xF])
    }
    return sb.toString()
}

private val HEX = "0123456789abcdef".toCharArray()

fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0) { "hex string has odd length" }
    return ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

fun ByteArray.startsWith(prefix: ByteArray): Boolean =
    size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

/** Python `str.encode("ascii")`. */
fun asciiBytes(text: String): ByteArray {
    val out = ByteArray(text.length)
    for ((i, c) in text.withIndex()) {
        require(c.code <= 0x7F) { "'ascii' codec can't encode character at position $i" }
        out[i] = c.code.toByte()
    }
    return out
}

/** Python `bytes.decode("ascii", errors="replace")`. */
fun asciiDecodeReplace(bytes: ByteArray): String {
    val sb = StringBuilder(bytes.size)
    for (b in bytes) sb.append(if (b >= 0) b.toInt().toChar() else '�')
    return sb.toString()
}

private val GB18030: Charset? = runCatching { Charset.forName("GB18030") }.getOrNull()

/**
 * Text for hardware text / text_clock programs: Python uses `str.encode("gb18030")`. GB18030 is
 * identical to ASCII below 0x80; the JVM ships the full table, so CJK works like on the desktop.
 * If a platform lacks the charset, non-ASCII becomes '?' like the JS port.
 */
fun gbBytes(text: String): ByteArray {
    GB18030?.let { return text.toByteArray(it) }
    val out = ArrayList<Byte>()
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        out.add(if (cp < 0x80) cp.toByte() else 0x3F)
        i += Character.charCount(cp)
    }
    return out.toByteArray()
}

/** Python `bytes.replace(needle, replacement)` (non-overlapping, left to right). */
fun replaceAll(hay: ByteArray, needle: ByteArray, replacement: ByteArray): ByteArray {
    val parts = ArrayList<ByteArray>()
    var pos = 0
    while (true) {
        val idx = indexOfSeq(hay, needle, pos)
        if (idx < 0) break
        parts.add(hay.copyOfRange(pos, idx))
        parts.add(replacement)
        pos = idx + needle.size
    }
    parts.add(hay.copyOfRange(pos, hay.size))
    return concat(parts)
}

private fun indexOfSeq(hay: ByteArray, needle: ByteArray, from: Int): Int {
    var i = from
    outer@ while (i <= hay.size - needle.size) {
        for (j in needle.indices) if (hay[i + j] != needle[j]) {
            i++
            continue@outer
        }
        return i
    }
    return -1
}

// ---------------------------------------------------------------------------------------------
// Framing
// ---------------------------------------------------------------------------------------------

/** TLV length in the protocol's 1/2/3-byte scheme (module a829 D()). */
fun encodeTlvLength(length: Int): ByteArray = when {
    length < 0 -> throw IllegalArgumentException("TLV length must be non-negative, got $length")
    length < 128 -> bytesOf(length)
    length < 256 -> bytesOf(0x81, length)
    length <= 0xFFFF -> bytesOf(0x82, length and 0xFF, (length shr 8) and 0xFF)
    else -> throw IllegalArgumentException("TLV length exceeds 65535: $length")
}

/** Returns (length, bytesConsumed). */
fun decodeTlvLength(data: ByteArray, offset: Int): Pair<Int, Int> {
    require(offset < data.size) { "Truncated TLV length" }
    return when (data.u8(offset)) {
        0x81 -> {
            require(offset + 1 < data.size) { "Truncated 2-byte TLV length" }
            data.u8(offset + 1) to 2
        }
        0x82 -> {
            require(offset + 2 < data.size) { "Truncated 3-byte TLV length" }
            data.u16le(offset + 1) to 3
        }
        else -> data.u8(offset) to 1
    }
}

fun encodeTlv(tag: Int, value: ByteArray = EMPTY): ByteArray =
    concat(bytesOf(tag and 0xFF), encodeTlvLength(value.size), value)

/** Walk a TLV payload: (tag, value) pairs. Stops at a truncated entry. */
fun parseTlvs(payload: ByteArray): List<Pair<Int, ByteArray>> {
    val out = ArrayList<Pair<Int, ByteArray>>()
    var pos = 0
    while (pos < payload.size) {
        val tag = payload.u8(pos)
        pos += 1
        if (pos >= payload.size) break
        val (len, used) = runCatching { decodeTlvLength(payload, pos) }.getOrNull() ?: break
        pos += used
        out.add(tag to payload.copyOfRange(minOf(pos, payload.size), minOf(payload.size, pos + len)))
        pos += len
    }
    return out
}

/** 16-bit additive checksum modulo 65536. */
fun computeChecksum(bytes: ByteArray, end: Int = bytes.size): Int {
    var sum = 0
    for (i in 0 until end) sum += bytes[i].toInt() and 0xFF
    return sum and 0xFFFF
}

fun verifyChecksum(frame: ByteArray): Boolean =
    frame.size >= 12 && frame.u16le(frame.size - 2) == computeChecksum(frame, frame.size - 2)

/** Thrown instead of ever building a firmware (OTA) frame. */
class ForbiddenCommandException(msg: String) : IllegalStateException(msg)

/**
 * [0..1] AA 55 | [2..3] target | [4..5] body_len | [6..7] sno | [8] flags | [9] cmd_type
 * [10..] TLV payload | [-2..] checksum (uint16 LE, if flags & 0x80)
 */
fun buildFrame(
    tlvPayload: ByteArray,
    sno: Int,
    cmdType: Int,
    flags: Int = FLAG_DEFAULT,
    target: Int = PACKET_TARGET_BROADCAST,
): ByteArray {
    if ((cmdType and 0xFF) in FORBIDDEN_CMD_TYPES) {
        throw ForbiddenCommandException("Refusing to build an OTA/firmware-upgrade frame (cmd_type 4): risk of bricking the panel")
    }
    val hasChecksum = (flags and FLAG_CHECKSUM) != 0
    val bodyLen = tlvPayload.size + (if (hasChecksum) 2 else 0) + 4
    val frame = concat(
        pack("HHHHBB", PACKET_MAGIC, target and 0xFFFF, bodyLen and 0xFFFF, sno and 0xFFFF, flags and 0xFF, cmdType and 0xFF),
        tlvPayload,
    )
    return if (hasChecksum) concat(frame, pack("H", computeChecksum(frame))) else frame
}

fun splitBleWrites(frame: ByteArray, chunkSize: Int = DEFAULT_BLE_CHUNK_SIZE): List<ByteArray> {
    require(chunkSize > 0) { "chunkSize must be > 0" }
    return (frame.indices step chunkSize).map { frame.copyOfRange(it, minOf(frame.size, it + chunkSize)) }
}

class Packet(val sno: Int, val flags: Int, val cmdType: Int, val payload: ByteArray, val raw: ByteArray)

/** Streaming reassembly of FFF1 notifications into frames (same rules as framing.py / framing.js). */
class PacketParser {
    private var buf = EMPTY

    /** Bytes waiting for the rest of a frame (tests compare it with the Python parser). */
    val pending: ByteArray get() = buf.copyOf()

    fun reset() {
        buf = EMPTY
    }

    fun feed(chunk: ByteArray): List<Packet> {
        val packets = ArrayList<Packet>()
        if (chunk.isEmpty()) return packets
        buf = concat(buf, chunk)
        while (buf.size >= 10) {
            val idx = findMagic(buf)
            if (idx < 0) {
                // Keep a trailing 0xAA in case the magic is split across notifications
                buf = if (buf.u8(buf.size - 1) == 0xAA) bytesOf(0xAA) else EMPTY
                break
            }
            if (idx > 0) buf = buf.copyOfRange(idx, buf.size)
            if (buf.size < 10) break
            val totalLen = buf.u16le(4) + 6
            if (totalLen < 10 || totalLen > 4096) {
                buf = buf.copyOfRange(2, buf.size)
                continue
            }
            if (buf.size < totalLen) break
            val raw = buf.copyOfRange(0, totalLen)
            val flags = raw.u8(8)
            val hasChecksum = (flags and FLAG_CHECKSUM) != 0
            if (hasChecksum && !verifyChecksum(raw)) {
                buf = buf.copyOfRange(2, buf.size)
                continue
            }
            buf = buf.copyOfRange(totalLen, buf.size)
            val payload = if (hasChecksum) raw.copyOfRange(10, raw.size - 2) else raw.copyOfRange(10, raw.size)
            packets.add(Packet(raw.u16le(6), flags, raw.u8(9), payload, raw))
        }
        if (buf.size > 4096) buf = EMPTY
        return packets
    }

    private fun findMagic(b: ByteArray): Int {
        for (i in 0 until b.size - 1) if (b.u8(i) == 0xAA && b.u8(i + 1) == 0x55) return i
        return -1
    }
}
