package io.github.wahdanz.loypixel.protocol

/** dev_info as the panel reports it: "id,FAMILY,Vx.y.z,model,expend,cid,[diy],markers..." */
data class DeviceInfo(
    val idDev: String,
    val version: String,
    val model: String,
    val expend: String = "",
    val cid: String = "",
    val diy: String = "",
    val other: List<String> = emptyList(),
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id_dev" to idDev, "version" to version, "model" to model, "expend" to expend, "cid" to cid, "diy" to diy, "other" to other,
    )
}

/**
 * A decoded device -> host frame. [data] keeps the Python/JS keys (snake_case) and value shapes so the
 * golden tests compare it directly; typed accessors below are what the app reads.
 */
data class Response(
    val sno: Int,
    val cmdType: Int,
    /** "ok", "failed" or "unknown" (decoder.py). */
    val status: String,
    val rawHex: String,
    val errcode: Int? = null,
    val data: Map<String, Any?>? = null,
    val unsolicited: Boolean = false,
    val payloadHex: String? = null,
) {
    @Suppress("UNCHECKED_CAST")
    private fun sub(key: String): Map<String, Any?>? = data?.get(key) as? Map<String, Any?>

    val powerOn: Boolean? get() = sub("power")?.get("on") as? Boolean
    val brightness: Int? get() = sub("light")?.get("level") as? Int
    val width: Int? get() = sub("param_dev")?.get("width") as? Int
    val height: Int? get() = sub("param_dev")?.get("height") as? Int
    val rotation: Int? get() = data?.get("rotate") as? Int

    @Suppress("UNCHECKED_CAST")
    val deviceInfo: DeviceInfo?
        get() = sub("dev_info")?.let {
            DeviceInfo(
                it["id_dev"] as String, it["version"] as String, it["model"] as String, it["expend"] as String,
                it["cid"] as String, it["diy"] as String, it["other"] as List<String>,
            )
        }
}

private fun decodeTlvValue(tag: Int, v: ByteArray): Map<String, Any?> = when {
    tag == Tlv.DEV_INFO -> {
        val text = asciiDecodeReplace(v)
        val parts = text.split(",")
        if (parts.size >= 4) {
            var diy = ""
            val other = ArrayList<String>()
            for (extra in parts.drop(6)) if (extra.endsWith("]")) diy = extra else other.add(extra)
            val info = DeviceInfo(
                idDev = parts[0], version = "${parts[1]}_${parts[2]}", model = parts[3],
                expend = parts.getOrElse(4) { "" }, cid = parts.getOrElse(5) { "" }, diy = diy, other = other,
            )
            mapOf("dev_info" to info.toMap())
        } else {
            mapOf("dev_info_raw" to text)
        }
    }
    tag == Tlv.PARAM_DEV -> when {
        v.size >= 5 -> {
            val w = v.u16le(1)
            val h = v.u16le(3)
            if (v.u8(0) == 0 && v.size >= 16) {
                mapOf("param_dev" to mapOf("width" to w, "height" to h, "type_color" to maxOf(1, v.u8(7)), "gray" to v.u8(8) - 1))
            } else {
                mapOf("param_dev" to mapOf("width" to w, "height" to h, "type_color" to null, "gray" to null))
            }
        }
        else -> mapOf("param_dev" to null)
    }
    tag == Tlv.POWER -> if (v.size >= 2 && v.u8(0) == 0) mapOf("power" to mapOf("on" to (v.u8(1) != 0), "type" to v.u8(1))) else mapOf("power_raw" to v.toHex())
    tag == Tlv.LIGHT -> if (v.size >= 2 && v.u8(0) == 0) mapOf("light" to mapOf("level" to v.u8(1))) else mapOf("light_raw" to v.toHex())
    tag == Tlv.ROTATE && v.isNotEmpty() -> mapOf("rotate" to v.u8(0) * 90)
    tag == Tlv.MIRROR && v.isNotEmpty() -> mapOf("mirror" to (v.u8(0) != 0))
    tag == Tlv.PGM_PLAY && v.size >= 2 -> mapOf(
        "pgm_play" to mapOf("model" to v.u8(0), "index" to v.u8(1), "ids_pro" to (2 until v.size).map { v.u8(it) + 1 }),
    )
    else -> mapOf("tlv_$tag" to v.toHex())
}

/** Decode a parsed packet (port of decoder.py decode_response). */
fun decodeResponse(pkt: Packet): Response {
    val raw = pkt.raw.toHex()
    return when (pkt.cmdType) {
        RESP_TYPE_SET_ACK, RESP_TYPE_UPGRADE_ACK -> when {
            pkt.payload.isEmpty() -> Response(pkt.sno, pkt.cmdType, "failed", raw, errcode = 255)
            pkt.payload.u8(0) == 0 -> Response(pkt.sno, pkt.cmdType, "ok", raw)
            else -> Response(pkt.sno, pkt.cmdType, "failed", raw, errcode = pkt.payload.u8(0))
        }
        RESP_TYPE_GET_ACK, RESP_TYPE_UPLOAD -> {
            val items = LinkedHashMap<String, Any?>()
            val p = pkt.payload
            var pos = 0
            while (pos < p.size) {
                val tag = p.u8(pos)
                pos += 1
                if (pos >= p.size) break
                val (len, used) = decodeTlvLength(p, pos)
                pos += used
                val value = p.copyOfRange(minOf(pos, p.size), minOf(p.size, pos + len))
                pos += len
                items.putAll(decodeTlvValue(tag, value))
            }
            Response(pkt.sno, pkt.cmdType, "ok", raw, data = items, unsolicited = pkt.cmdType == RESP_TYPE_UPLOAD)
        }
        else -> Response(pkt.sno, pkt.cmdType, "unknown", raw, payloadHex = pkt.payload.toHex())
    }
}

/** Capability markers in dev_info `other` (port of capabilities_from_dev_info). */
data class Capabilities(
    val blePassword: Boolean,
    val remoteControl: Boolean,
    val highSpeedStream: Boolean,
    val fonts: List<String>,
    val clock: List<String>,
    val raw: List<String>,
) {
    companion object {
        fun from(info: DeviceInfo?): Capabilities {
            val other = info?.other?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
            return Capabilities(
                blePassword = "pwd" in other, remoteControl = "remote" in other, highSpeedStream = "HS" in other,
                fonts = other.filter { it.startsWith("FONT:") }.map { it.substring(5) },
                clock = other.filter { it.startsWith("CLOCK:") }.map { it.substring(6) },
                raw = other,
            )
        }
    }
}
