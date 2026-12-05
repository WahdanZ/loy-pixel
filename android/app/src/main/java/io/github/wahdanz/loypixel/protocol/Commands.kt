package io.github.wahdanz.loypixel.protocol

/**
 * Command builders for the YS / YSTP01 BLE pixel display protocol. Port of
 * loy_pixel/protocol/commands.py and mobile/protocol/commands.js, same names, same defaults.
 * Colors are [Rgb] values. Every builder returns one frame or a list of frames.
 */
data class Rgb(val r: Int, val g: Int, val b: Int) {
    fun bytes(): ByteArray = bytesOf(r and 0xFF, g and 0xFF, b and 0xFF)
    fun argb(): Int = (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    companion object {
        val BLACK = Rgb(0, 0, 0)
        val WHITE = Rgb(255, 255, 255)
        fun ofArgb(c: Int) = Rgb((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)
        fun hex(s: String): Rgb = ofArgb(s.removePrefix("#").toInt(16))
    }
}

/** One region of a multi-region hardware RTC clock (snake_case keys in the Python/JS versions). */
data class ClockRegion(
    val template: String,
    val x: Int = 0,
    val y: Int = 0,
    val w: Int? = null,
    val h: Int? = null,
    val color: Rgb? = null,
    val bgColor: Rgb = Rgb.BLACK,
    val fontSize: Int = 16,
    val scroll: String = "static",
    val alignH: String = "center",
    val alignV: String = "center",
)

object Commands {
    // --- GET (cmd_type 3) -----------------------------------------------------------------------

    /** Query dev_info (10), param_dev (27), power (4) and light (6) in one frame (init command). */
    fun getDevInfoAll(sno: Int = 1, devKey: String = ""): ByteArray = buildFrame(
        concat(
            encodeTlv(Tlv.DEV_INFO, if (devKey.isNotEmpty()) asciiBytes(devKey) else EMPTY),
            encodeTlv(Tlv.PARAM_DEV), encodeTlv(Tlv.POWER), encodeTlv(Tlv.LIGHT),
        ),
        sno, CMD_TYPE_GET,
    )

    fun getDevInfo(sno: Int = 1, devKey: String = ""): ByteArray =
        buildFrame(encodeTlv(Tlv.DEV_INFO, asciiBytes(devKey)), sno, CMD_TYPE_GET)

    fun getParamDev(sno: Int = 1) = buildFrame(encodeTlv(Tlv.PARAM_DEV), sno, CMD_TYPE_GET)
    fun getPower(sno: Int = 1) = buildFrame(encodeTlv(Tlv.POWER), sno, CMD_TYPE_GET)
    fun getLight(sno: Int = 1) = buildFrame(encodeTlv(Tlv.LIGHT), sno, CMD_TYPE_GET)
    fun getRotate(sno: Int = 1) = buildFrame(encodeTlv(Tlv.ROTATE), sno, CMD_TYPE_GET)
    fun getMirror(sno: Int = 1) = buildFrame(encodeTlv(Tlv.MIRROR), sno, CMD_TYPE_GET)

    // --- basic SET (cmd_type 2) -----------------------------------------------------------------

    fun setPower(on: Boolean, sno: Int = 1): ByteArray =
        buildFrame(encodeTlv(Tlv.POWER, bytesOf(0, if (on) 1 else 0)), sno, CMD_TYPE_SET)

    /** Fixed brightness, clamped to 1..15 (0 is not a valid level: use power off). */
    fun setBrightness(level: Int, sno: Int = 1): ByteArray =
        buildFrame(encodeTlv(Tlv.LIGHT, bytesOf(0, level.coerceIn(1, 15))), sno, CMD_TYPE_SET)

    /** Hardware time-based brightness schedule: ("08:00", 12), ("22:00", 2). */
    fun setBrightnessSchedule(entries: List<Pair<String, Int>>, sno: Int = 1): ByteArray {
        require(entries.isNotEmpty()) { "entries must contain at least one (HH:MM, level) pair" }
        val body = arrayListOf(entries.size and 0xFF)
        for ((hhmm, lvl) in entries) {
            val parts = hhmm.trim().split(":")
            require(parts.size == 2) { "Expected HH:MM, got $hhmm" }
            body.add(lvl.coerceIn(1, 15))
            body.add(parts[0].trim().toInt() and 0xFF)
            body.add(parts[1].trim().toInt() and 0xFF)
        }
        return buildFrame(encodeTlv(Tlv.LIGHT, bytesOf(*body.toIntArray())), sno, CMD_TYPE_SET)
    }

    /** Hardware auto power on/off schedule: "08:00-23:00". */
    fun setPowerSchedule(periods: List<String>, sno: Int = 1): ByteArray {
        require(periods.isNotEmpty()) { "periods must contain at least one HH:MM-HH:MM window" }
        val body = arrayListOf(periods.size and 0xFF, 127) // 127 = all 7 days
        for (p in periods) {
            require(p.length == 11 && p[2] == ':' && p[5] == '-' && p[8] == ':') { "Expected HH:MM-HH:MM, got $p" }
            body += listOf(p.substring(0, 2).toInt(), p.substring(3, 5).toInt(), p.substring(6, 8).toInt(), p.substring(9, 11).toInt())
        }
        return buildFrame(encodeTlv(Tlv.POWER, bytesOf(*body.toIntArray())), sno, CMD_TYPE_SET)
    }

    /** Screen rotation (0/90/180/270; other values wrap like Python's floor division). TLV 0x2F. */
    fun setRotation(degrees: Int, sno: Int = 1): ByteArray {
        val step = Math.floorMod(Math.floorDiv(degrees, 90), 4)
        return buildFrame(encodeTlv(Tlv.ROTATE, bytesOf(step)), sno, CMD_TYPE_SET)
    }

    fun setMirror(enabled: Boolean, sno: Int = 1): ByteArray =
        buildFrame(encodeTlv(Tlv.MIRROR, bytesOf(if (enabled) 1 else 0)), sno, CMD_TYPE_SET)

    /** RTC sync. `ms` is milliseconds (Python passes microsecond // 1000). */
    fun syncTime(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, ms: Int, sno: Int = 1): ByteArray =
        buildFrame(
            encodeTlv(Tlv.TIMING, pack("HBBBBBH", maxOf(0, year - 2000), month, day, hour, minute, second, ms)),
            sno, CMD_TYPE_SET,
        )

    fun syncTimeNow(sno: Int = 1, now: java.util.Calendar = java.util.Calendar.getInstance()): ByteArray = syncTime(
        now.get(java.util.Calendar.YEAR), now.get(java.util.Calendar.MONTH) + 1, now.get(java.util.Calendar.DAY_OF_MONTH),
        now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE), now.get(java.util.Calendar.SECOND),
        now.get(java.util.Calendar.MILLISECOND), sno,
    )

    fun deleteAll(sno: Int = 1): ByteArray = buildFrame(encodeTlv(Tlv.DELETE, bytesOf(0, 0xFF)), sno, CMD_TYPE_SET)

    /**
     * Vendor "format flash": TLV 0x08 value 03, a normal SET frame. Erases every stored program;
     * the Repair action (safety rule 6). The UI keeps it behind a destructive confirm dialog.
     */
    fun formatFlash(sno: Int = 1): ByteArray = buildFrame(encodeTlv(Tlv.DELETE, bytesOf(3)), sno, CMD_TYPE_SET)

    /** Delete specific 1-based program ids. */
    fun deletePrograms(programIds1Based: List<Int>, sno: Int = 1): ByteArray =
        buildFrame(encodeTlv(Tlv.DELETE, bytesOf(0, *programIds1Based.map { (it - 1) and 0xFF }.toIntArray())), sno, CMD_TYPE_SET)

    /** Switch to a stored program (1-based id). Only temporary on its own: pair it with [pgmPlay]. */
    fun dispatchProgram(programId: Int, playFixedTime: Int? = null, playLoop: Int? = null, ignorePgmCmd: Int = 0, sno: Int = 1): ByteArray {
        val tail = when {
            playFixedTime != null -> concat(bytesOf(1), pack("H", playFixedTime))
            playLoop != null -> concat(bytesOf(0), pack("H", playLoop))
            else -> bytesOf(0xFF)
        }
        return buildFrame(encodeTlv(Tlv.DISPATCH, concat(bytesOf(2, (programId - 1) and 0xFF, ignorePgmCmd and 0xFF), tail)), sno, CMD_TYPE_SET)
    }

    /** Playlist mode (0 sequence, 1 single, 2 custom). HARDWARE NOTE: model=1 `index` is the LIST POSITION (rule 6). */
    fun pgmPlay(model: Int = 0, index: Int = 0, idsPro: List<Int>? = null, sno: Int = 1): ByteArray {
        val body = arrayListOf(model and 0xFF, index and 0xFF)
        idsPro?.forEach { body.add((it - 1) and 0xFF) }
        return buildFrame(encodeTlv(Tlv.PGM_PLAY, bytesOf(*body.toIntArray())), sno, CMD_TYPE_SET)
    }

    // --- real-time drawing (TLV 0x32) -------------------------------------------------------------

    fun rtDrawRect(x0: Int, y0: Int, x1: Int, y1: Int, color: Rgb, sno: Int = 1, unack: Boolean = false): ByteArray {
        val payload = concat(bytesOf(1), color.bytes(), bytesOf(0), pack("HHHH", x0, y0, x1, y1))
        return buildFrame(encodeTlv(Tlv.RT_DRAW, payload), sno, CMD_TYPE_SET, if (unack) FLAG_NO_ACK else FLAG_DEFAULT)
    }

    fun rtDrawPixels(pixels: List<Pair<Int, Int>>, color: Rgb, sno: Int = 1, unack: Boolean = false): ByteArray {
        require(pixels.isNotEmpty()) { "pixels must not be empty" }
        val x0 = pixels.minOf { it.first }
        val y0 = pixels.minOf { it.second }
        val x1 = pixels.maxOf { it.first }
        val y1 = pixels.maxOf { it.second }
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        val grid = IntArray(w * h)
        for ((x, y) in pixels) grid[(y - y0) * w + (x - x0)] = 1
        val bitmap = ArrayList<Int>()
        for (row in 0 until h) {
            var acc = 0
            var bit = 7
            for (col in 0 until w) {
                acc += grid[row * w + col] shl bit
                if (bit == 0) {
                    bitmap.add(acc); acc = 0; bit = 7
                } else {
                    bit -= 1
                }
            }
            if (bit < 7) bitmap.add(acc)
        }
        val payload = concat(bytesOf(0), color.bytes(), pack("HHHH", x0, y0, x1, y1), bytesOf(*bitmap.toIntArray()))
        return buildFrame(encodeTlv(Tlv.RT_DRAW, payload), sno, CMD_TYPE_SET, if (unack) FLAG_NO_ACK else FLAG_DEFAULT)
    }

    // --- built-in modes (TLV 0x33). These run in firmware; not every firmware has every mode. -------

    /** Built-in clock mode (type 0). Style bytes are only sent when all three are given. */
    fun setClockMode(fmt: Int = 0, clockStyle: Int? = null, dateStyle: Int? = null, color: Rgb? = null, sno: Int = 1): ByteArray {
        var body = bytesOf(0, fmt and 0xFF)
        if (clockStyle != null && dateStyle != null && color != null) {
            body = concat(body, bytesOf(clockStyle and 0xFF, dateStyle and 0xFF), color.bytes())
        }
        return buildFrame(encodeTlv(Tlv.ANI_NUM, body), sno, CMD_TYPE_SET)
    }

    fun setCountdown(hours: Int, minutes: Int, seconds: Int, fmt: Int = 0, sno: Int = 1): ByteArray =
        buildFrame(encodeTlv(Tlv.ANI_NUM, bytesOf(1, fmt and 0xFF, hours and 0xFF, minutes and 0xFF, seconds and 0xFF)), sno, CMD_TYPE_SET)

    fun setScoreboard(scoreRed: Int, scoreBlue: Int, fmt: Int = 0, sno: Int = 1): ByteArray =
        buildFrame(encodeTlv(Tlv.ANI_NUM, pack("BBHH", 3, fmt and 0xFF, scoreRed and 0xFFFF, scoreBlue and 0xFFFF)), sno, CMD_TYPE_SET)

    fun setStopwatch(fmt: Int = 0, sno: Int = 1): ByteArray =
        buildFrame(encodeTlv(Tlv.ANI_NUM, bytesOf(2, fmt and 0xFF)), sno, CMD_TYPE_SET)

    /** Music spectrum (type 4): the display's microphone, or up to 100 bar values from the phone. */
    fun setMusicSpectrum(style: Int = 0, bars: List<Int>? = null, useDeviceMic: Boolean = true, sno: Int = 1, unack: Boolean = false): ByteArray {
        val body = arrayListOf(4, (style and 0x7F) or (if (useDeviceMic) 0x80 else 0))
        if (!useDeviceMic) (bars?.take(100) ?: List(20) { 0 }).forEach { body.add(it.coerceIn(0, 255)) }
        return buildFrame(encodeTlv(Tlv.ANI_NUM, bytesOf(*body.toIntArray())), sno, CMD_TYPE_SET, if (unack) FLAG_NO_ACK else FLAG_DEFAULT)
    }

    /** Ambient / mood light (type 5). styleLight 0 = dynamic, 1 = solid color. */
    fun setAmbientLight(styleLight: Int = 0, styleVal: Int = 0, color: Rgb = Rgb.WHITE, colors: List<Rgb>? = null, speed: Int = 128, sno: Int = 1): ByteArray {
        val sl = if (styleLight == 1) 1 else 0
        val parts = arrayListOf(bytesOf(5, sl, styleVal and 0xFF))
        if (sl == 0) {
            parts.add(bytesOf(speed and 0xFF))
            colors?.take(8)?.forEach { parts.add(it.bytes()) }
        } else {
            parts.add(color.bytes())
        }
        return buildFrame(encodeTlv(Tlv.ANI_NUM, concat(parts)), sno, CMD_TYPE_SET)
    }

    val GAME_OPT_CODES = mapOf("left" to 37, "up" to 38, "right" to 39, "down" to 40, "start" to 115, "pause" to 112, "done" to 100, "exit" to 101)
    const val GAME_EXIT = 101

    /** Launch a built-in game by id (TLV 0x30: id + 128). */
    fun gameLaunch(gameId: Int, sno: Int = 1): ByteArray =
        buildFrame(encodeTlv(Tlv.GAME, bytesOf((gameId + 128) and 0xFF)), sno, CMD_TYPE_SET)

    /** D-pad / control input for a running built-in game; `exit` also leaves clock/timer modes. */
    fun gameAction(opt: String, sno: Int = 1, unack: Boolean = false): ByteArray {
        val code = GAME_OPT_CODES[opt.lowercase()]
            ?: throw IllegalArgumentException("Unknown game opt '$opt'. Valid: ${GAME_OPT_CODES.keys.sorted().joinToString(", ")}")
        return buildFrame(encodeTlv(Tlv.GAME, bytesOf(code)), sno, CMD_TYPE_SET, if (unack) FLAG_NO_ACK else FLAG_DEFAULT)
    }

    /** Global transition animation (TLV 0x38). Negative values leave that field unset. */
    fun setGlobalAni(value: Int = 0, speed: Int = 9, timeStay: Int = 3, disable: Boolean = false, sno: Int = 1): ByteArray {
        if (disable) return buildFrame(encodeTlv(Tlv.GLOBAL_ANI, bytesOf(0)), sno, CMD_TYPE_SET)
        var mask = 0
        var bVal = 0
        var bSpd = 0
        var bStay = 0
        if (value >= 0) { mask = mask or 1; bVal = value and 0xFF }
        if (speed >= 0) { mask = mask or 2; bSpd = speed and 0xFF }
        if (timeStay >= 0) { mask = mask or 4; bStay = timeStay and 0xFF }
        return buildFrame(encodeTlv(Tlv.GLOBAL_ANI, bytesOf(mask, bVal, bSpd, bStay)), sno, CMD_TYPE_SET)
    }

    /** BLE hardware password (TLV 0x37). pwdType: 0 verify, 1 set, 2 clear, 3 query. Not exposed in the UI. */
    fun setBlePassword(pwdType: Int, password: String = "", sno: Int = 1): ByteArray {
        require(pwdType in 0..3) { "pwd_type must be 0..3" }
        return buildFrame(encodeTlv(Tlv.PWD, concat(bytesOf(pwdType), if (pwdType < 2) asciiBytes(password) else EMPTY)), sno, CMD_TYPE_SET)
    }

    // --- multi-frame program uploads ------------------------------------------------------------

    /**
     * TLV 0x16 (PERIOD_PRO) schedule. Kept for byte parity with the Python/JS ports only:
     * on-display schedules are OFF (safety rule 4) and the app never sends one.
     */
    fun encodePeriodProTlv(
        timeWindows: List<String>,
        weekdays: List<Int> = listOf(1, 2, 3, 4, 5, 6, 7),
        startDate: String = "2026-01-01",
        endDate: String = "2099-12-31",
        typePeriod: Int = 0,
    ): ByteArray {
        val (sy, sm, sd) = startDate.split("-").map { it.trim().toInt() }
        val (ey, em, ed) = endDate.split("-").map { it.trim().toInt() }
        var weekMask = 0
        for (d in weekdays) if (d in 1..7) weekMask = weekMask or (1 shl (d - 1))
        if (weekMask == 0) weekMask = 0x7F
        val parts = arrayListOf(bytesOf(typePeriod and 0xFF), pack("HBBHBBBB", sy, sm, sd, ey, em, ed, weekMask, timeWindows.size and 0xFF))
        for (win in timeWindows) {
            val (s, e) = win.trim().split("-")
            val (sh, smin) = s.split(":").map { it.trim().toInt() }
            val (eh, emin) = e.split(":").map { it.trim().toInt() }
            parts.add(bytesOf(sh and 0xFF, smin and 0xFF, eh and 0xFF, emin and 0xFF))
        }
        return encodeTlv(Tlv.PERIOD_PRO, concat(parts))
    }

    private fun programHeaderTlv(
        idPro0: Int, width: Int, height: Int, dataSave: Int = 0, playLoop: Int = 1, playFixedTime: Int? = null,
        typeBg: Int = 0, periodProTlv: ByteArray? = null,
    ): ByteArray {
        val parts = ArrayList<ByteArray>()
        if (idPro0 != 0xFF) parts.add(encodeTlv(Tlv.COVER_PRO, bytesOf(0, idPro0)))
        parts.add(encodeTlv(Tlv.DATA_SAVE, bytesOf(1 - dataSave)))
        parts.add(encodeTlv(Tlv.ID_PRO, bytesOf(idPro0)))
        val fixed = playFixedTime != null && playFixedTime > 0
        parts.add(encodeTlv(Tlv.PRO_PROP, pack("BBHH", typeBg and 0xFF, if (fixed) 1 else 0, if (fixed) playFixedTime!! else playLoop, 3)))
        if (periodProTlv != null && periodProTlv.isNotEmpty()) parts.add(periodProTlv)
        parts.add(encodeTlv(Tlv.ID_RECT, bytesOf(0)))
        parts.add(encodeTlv(Tlv.RECT_POS, pack("HHHHB", 0, 0, width, height, 0)))
        return concat(parts)
    }

    private fun dataChunkTlvs(raw: ByteArray, idPro0: Int, idRect0: Int, idItem0: Int, dataSave: Int, chunkSize: Int): List<ByteArray> {
        val total = maxOf(1, (raw.size + chunkSize - 1) / chunkSize)
        val prefix = concat(
            encodeTlv(Tlv.DATA_SAVE, bytesOf(1 - dataSave)),
            encodeTlv(Tlv.ID_PRO, bytesOf(idPro0)),
            encodeTlv(Tlv.ID_RECT, bytesOf(idRect0)),
            encodeTlv(Tlv.ID_ITEM, bytesOf(idItem0)),
        )
        return (0 until total).map { idx ->
            val chunk = raw.copyOfRange(minOf(raw.size, idx * chunkSize), minOf(raw.size, (idx + 1) * chunkSize))
            concat(prefix, encodeTlv(Tlv.DATA_META, pack("HHHB", total, idx, chunkSize, 0)), encodeTlv(Tlv.DATA_CHUNK, chunk))
        }
    }

    /** One frame if everything fits in [maxSinglePktTlv] bytes, else one frame per bundle (module a829 de()). */
    private fun wrapBundles(bundles: List<ByteArray>, startSno: Int, maxSinglePktTlv: Int = 997): List<ByteArray> {
        if (bundles.sumOf { it.size } <= maxSinglePktTlv) return listOf(buildFrame(concat(bundles), startSno, CMD_TYPE_SET))
        var sno = startSno
        return bundles.map { b -> buildFrame(b, sno, CMD_TYPE_SET).also { sno = (sno + 1) and 0xFFFF } }
    }

    private fun itemHeader(dataSave: Int, idPro0: Int, idRect: Int, typeAni: Int, speed: Int, timeStay: Int, itemCtrl: ByteArray): ByteArray =
        concat(
            encodeTlv(Tlv.DATA_SAVE, bytesOf(1 - dataSave)),
            encodeTlv(Tlv.ID_PRO, bytesOf(idPro0)),
            encodeTlv(Tlv.ID_RECT, bytesOf(idRect)),
            encodeTlv(Tlv.ID_ITEM, bytesOf(0)),
            encodeTlv(Tlv.ANIMATE, bytesOf(typeAni and 0xFF, speed and 0xFF, timeStay and 0xFF)),
            encodeTlv(Tlv.ITEM_CTRL, itemCtrl),
        )

    /**
     * Frames to upload a graphic resource (YSTP01 container or raw GIF bytes).
     * HARDWARE NOTE: live uploads use showNow=false into the hidden slot, then switch (SlotPresenter).
     */
    fun graphicProgramFrames(
        resource: ByteArray, width: Int, height: Int,
        programId: Int = 1, startSno: Int = 1, speed: Int = 9, timeStay: Int = 3, typeAni: Int = 1,
        playLoop: Int = 1, playFixedTime: Int? = null, showNow: Boolean = true, dataSave: Int = 0,
        chunkSize: Int = DEFAULT_DATA_CHUNK_SIZE, periodProTlv: ByteArray? = null,
    ): List<ByteArray> {
        val idPro0 = (programId - 1) and 0xFF
        val fixed = playFixedTime != null && playFixedTime > 0
        val bundles = arrayListOf(programHeaderTlv(idPro0, width, height, dataSave, playLoop, playFixedTime, periodProTlv = periodProTlv))
        val itemCtrl = concat(bytesOf(if (fixed) 1 else 0), pack("H", if (fixed) playFixedTime!! else playLoop), bytesOf(10))
        bundles.add(itemHeader(dataSave, idPro0, 0, typeAni, speed, timeStay, itemCtrl))
        bundles.addAll(dataChunkTlvs(resource, idPro0, 0, 0, dataSave, chunkSize))
        if (showNow) {
            bundles.add(encodeTlv(Tlv.DISPATCH, if (fixed) pack("BBBBH", 2, idPro0, 0, 1, playFixedTime!!) else pack("BBBB", 2, idPro0, 0, 0xFF)))
        }
        return wrapBundles(bundles, startSno)
    }

    val YSTP01_MAGIC = "YSTP01".toByteArray()
    val GIF_MAGIC = "GIF".toByteArray()

    fun imageProgramFrames(
        ystp01: ByteArray, width: Int, height: Int, programId: Int = 1, startSno: Int = 1, playFixedTime: Int? = null,
        showNow: Boolean = true, dataSave: Int = 0, chunkSize: Int = DEFAULT_DATA_CHUNK_SIZE,
    ): List<ByteArray> {
        require(ystp01.startsWith(YSTP01_MAGIC)) { "Payload does not start with YSTP01 magic" }
        return graphicProgramFrames(ystp01, width, height, programId = programId, startSno = startSno, playFixedTime = playFixedTime,
            showNow = showNow, dataSave = dataSave, chunkSize = chunkSize)
    }

    /** Raw GIF via the hardware's native GIF passthrough (timeStay defaults to 0, like Python). */
    fun gifProgramFrames(
        gif: ByteArray, width: Int, height: Int, programId: Int = 1, startSno: Int = 1, speed: Int = 9, timeStay: Int = 0,
        showNow: Boolean = true, dataSave: Int = 0, chunkSize: Int = DEFAULT_DATA_CHUNK_SIZE, periodProTlv: ByteArray? = null,
    ): List<ByteArray> {
        require(gif.startsWith(GIF_MAGIC)) { "Payload does not start with GIF header" }
        return graphicProgramFrames(gif, width, height, programId = programId, startSno = startSno, speed = speed, timeStay = timeStay,
            showNow = showNow, dataSave = dataSave, chunkSize = chunkSize, periodProTlv = periodProTlv)
    }

    private val CLOCK_PLACEHOLDERS: List<Pair<ByteArray, ByteArray>> = listOf(
        "{YYYY}".toByteArray() to bytesOf(6, 4, 0),
        "{YY}".toByteArray() to bytesOf(6, 2, 0),
        "{MM}".toByteArray() to bytesOf(6, 2, 1),
        "{DD}".toByteArray() to bytesOf(6, 2, 2),
        "{hh}".toByteArray() to bytesOf(6, 2, 3),
        "{mm}".toByteArray() to bytesOf(6, 2, 4),
        "{ss}".toByteArray() to bytesOf(6, 2, 5),
        "{w}".toByteArray() to bytesOf(6, 0, 6, 2, 7, 210, 187, 182, 254, 200, 253, 203, 196, 206, 229, 193, 249, 200, 213),
    )

    /** A text_clock template with live firmware RTC opcodes (module a829). */
    fun encodeTextClockPlaceholders(template: String): ByteArray {
        var raw = gbBytes(template)
        for ((token, opcode) in CLOCK_PLACEHOLDERS) raw = replaceAll(raw, token, opcode)
        return raw
    }

    private val ANI_MAP = mapOf("left" to 0, "static" to 1, "up" to 4, "right" to 27)
    private val H_MAP = mapOf("left" to 0, "center" to 1, "right" to 2)
    private val V_MAP = mapOf("top" to 0, "center" to 1, "bottom" to 2)

    private fun textStream(alignV: String, alignH: String, color: Rgb, bgColor: Rgb, fontSize: Int, encoded: ByteArray): ByteArray =
        concat(
            bytesOf(3, 0, V_MAP[alignV] ?: 1, 3, 1, H_MAP[alignH] ?: 1),
            bytesOf(0), color.bytes(), bgColor.bytes(),
            bytesOf(1, 1, 0, fontSize and 0xFF),
            encoded,
        )

    private fun textItemCtrl(fontSize: Int, interval: Int) = pack("BHBBBBBH", 0, 1, 6, 1, 0, fontSize and 0xFF, 0, interval and 0xFFFF)

    /** Standalone hardware-ticking text_clock program. periodProTlv is accepted but not written (like Python). */
    fun textClockProgramFrames(
        template: String, width: Int, height: Int,
        color: Rgb = Rgb(5, 217, 232), bgColor: Rgb = Rgb.BLACK, fontSize: Int = 16, scroll: String = "static",
        speed: Int = 9, timeStay: Int = 3, alignH: String = "center", alignV: String = "center",
        programId: Int = 1, startSno: Int = 1, showNow: Boolean = true, dataSave: Int = 0,
        backgroundResource: ByteArray? = null, bgMode: String = "behind", chunkSize: Int = DEFAULT_DATA_CHUNK_SIZE,
    ): List<ByteArray> {
        val typeAni = ANI_MAP[scroll] ?: 1
        val interval = if (typeAni == 4) height else width
        val hasBg = backgroundResource != null
        val isMask = hasBg && bgMode == "mask"
        val stream = textStream(alignV, alignH, if (isMask) Rgb.WHITE else color, bgColor, fontSize, encodeTextClockPlaceholders(template))
        val idPro0 = (programId - 1) and 0xFF
        var hdr = programHeaderTlv(idPro0, width, height, dataSave, typeBg = if (hasBg) (if (isMask) 1 else 4) else 0)
        if (hasBg) hdr = concat(hdr, encodeTlv(Tlv.ID_RECT, bytesOf(1)), encodeTlv(Tlv.RECT_POS, pack("HHHHB", 0, 0, width, height, 1)))
        val bundles = arrayListOf(hdr)
        bundles.add(itemHeader(dataSave, idPro0, 0, typeAni, speed, timeStay, textItemCtrl(fontSize, interval)))
        bundles.addAll(dataChunkTlvs(stream, idPro0, 0, 0, dataSave, chunkSize))
        if (hasBg) {
            bundles.add(itemHeader(dataSave, idPro0, 1, 1, speed, 0, bytesOf(0, 1, 0, 10)))
            bundles.addAll(dataChunkTlvs(backgroundResource!!, idPro0, 1, 0, dataSave, chunkSize))
        }
        if (showNow) bundles.add(encodeTlv(Tlv.DISPATCH, pack("BBBB", 2, idPro0, 0, 0xFF)))
        return wrapBundles(bundles, startSno)
    }

    /** Multi-region hardware-ticking clock (the panel's RTC keeps it running with the phone away). */
    fun multiRegionHwClockFrames(
        regions: List<ClockRegion>, width: Int, height: Int,
        programId: Int = 1, startSno: Int = 1, showNow: Boolean = true, dataSave: Int = 0,
        backgroundResource: ByteArray? = null, bgMode: String = "behind", chunkSize: Int = DEFAULT_DATA_CHUNK_SIZE,
        periodProTlv: ByteArray? = null,
    ): List<ByteArray> {
        require(regions.isNotEmpty()) { "regions must contain at least one region" }
        val idPro0 = (programId - 1) and 0xFF
        val hasBg = backgroundResource != null
        val isMask = hasBg && bgMode == "mask"
        val hdr = ArrayList<ByteArray>()
        if (idPro0 != 0xFF) hdr.add(encodeTlv(Tlv.COVER_PRO, bytesOf(0, idPro0)))
        hdr.add(encodeTlv(Tlv.DATA_SAVE, bytesOf(1 - dataSave)))
        hdr.add(encodeTlv(Tlv.ID_PRO, bytesOf(idPro0)))
        hdr.add(encodeTlv(Tlv.PRO_PROP, pack("BBHH", if (hasBg) (if (isMask) 1 else 4) else 0, 0, 1, 3)))
        if (periodProTlv != null && periodProTlv.isNotEmpty()) hdr.add(periodProTlv)
        regions.forEachIndexed { i, r ->
            hdr.add(encodeTlv(Tlv.ID_RECT, bytesOf(i)))
            hdr.add(encodeTlv(Tlv.RECT_POS, pack("HHHHB", r.x, r.y, r.w ?: width, r.h ?: height, 0)))
        }
        val bgRect = regions.size
        if (hasBg) {
            hdr.add(encodeTlv(Tlv.ID_RECT, bytesOf(bgRect)))
            hdr.add(encodeTlv(Tlv.RECT_POS, pack("HHHHB", 0, 0, width, height, 1)))
        }
        val bundles = arrayListOf(concat(hdr))
        regions.forEachIndexed { i, r ->
            val rw = r.w ?: width
            val rh = r.h ?: height
            val typeAni = ANI_MAP[r.scroll] ?: 1
            val color = if (isMask) Rgb.WHITE else (r.color ?: Rgb(5, 217, 232))
            val stream = textStream(r.alignV, r.alignH, color, r.bgColor, r.fontSize, encodeTextClockPlaceholders(r.template))
            bundles.add(itemHeader(dataSave, idPro0, i, typeAni, 9, 3, textItemCtrl(r.fontSize, if (typeAni == 4) rh else rw)))
            bundles.addAll(dataChunkTlvs(stream, idPro0, i, 0, dataSave, chunkSize))
        }
        if (hasBg) {
            bundles.add(itemHeader(dataSave, idPro0, bgRect, 1, 9, 0, bytesOf(0, 1, 0, 10)))
            bundles.addAll(dataChunkTlvs(backgroundResource!!, idPro0, bgRect, 0, dataSave, chunkSize))
        }
        if (showNow) bundles.add(encodeTlv(Tlv.DISPATCH, pack("BBBB", 2, idPro0, 0, 0xFF)))
        return wrapBundles(bundles, startSno)
    }

    /** Hardware-rendered text program (the display's own font). scroll: static/left/up/right. */
    fun textProgramFrames(
        text: String, width: Int, height: Int,
        color: Rgb = Rgb.WHITE, bgColor: Rgb = Rgb.BLACK, fontSize: Int = 16, scroll: String = "left",
        speed: Int = 9, timeStay: Int = 3, programId: Int = 1, startSno: Int = 1, showNow: Boolean = true,
        dataSave: Int = 0, chunkSize: Int = DEFAULT_DATA_CHUNK_SIZE,
    ): List<ByteArray> {
        val typeAni = ANI_MAP[scroll] ?: 0
        val interval = if (typeAni == 4) height else width
        val stream = textStream("center", "center", color, bgColor, fontSize, gbBytes(text))
        val idPro0 = (programId - 1) and 0xFF
        val bundles = arrayListOf(programHeaderTlv(idPro0, width, height, dataSave))
        bundles.add(itemHeader(dataSave, idPro0, 0, typeAni, speed, timeStay, textItemCtrl(fontSize, interval)))
        bundles.addAll(dataChunkTlvs(stream, idPro0, 0, 0, dataSave, chunkSize))
        if (showNow) bundles.add(encodeTlv(Tlv.DISPATCH, pack("BBBB", 2, idPro0, 0, 0xFF)))
        return wrapBundles(bundles, startSno)
    }
}
