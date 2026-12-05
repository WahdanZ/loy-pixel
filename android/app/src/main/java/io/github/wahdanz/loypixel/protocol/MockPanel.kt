package io.github.wahdanz.loypixel.protocol

import java.util.concurrent.Executors

/**
 * A simulated 64x64 panel behind the [BleLink] interface: the app's demo mode and the unit tests.
 * It reassembles every frame, ACKs it like the real display (async, split notifications), and keeps
 * the state that matters for the slot rules, including the program LIST ORDER that pgm_play(model=1)
 * indexes (safety rule 6). It never pretends to be verified hardware.
 */
class MockPanel(
    private val latencyMs: Long = 0,
    override val mtu: Int? = 247,
    private val deviceInfo: String = "SIM00001,SIM,V0.0.0,64x64,0,LOYPIXEL",
    /** Start like a panel that has been used: Slots 1 and 2 already lead the program list. */
    preloaded: Boolean = false,
) : BleLink {
    @Volatile override var isConnected = true

    /** Where the transport's onNotify goes. */
    @Volatile var notify: ((ByteArray) -> Unit)? = null

    /** Frames to leave unanswered (tests: lost ACKs). */
    @Volatile var dropAcks = 0

    /** Non-zero: reject every SET frame with this error code. */
    @Volatile var rejectWith = 0

    class Program(val id: Int, var ram: Boolean) {
        val chunks = HashMap<Int, java.util.TreeMap<Int, ByteArray>>() // rect -> idx -> bytes
        fun resource(rect: Int = 0): ByteArray = concat(chunks[rect]?.values?.toList() ?: emptyList())
    }

    /** Program ids (1-based) in the panel's internal list order. */
    val programList = ArrayList<Int>()
    val programs = HashMap<Int, Program>()
    var playingId: Int? = null
        private set
    var powerOn = true
    var brightness = 10
    var rotation = 0
    var modal: String? = null
    val received = ArrayList<Packet>()
    var formatCount = 0
    var otaFramesSeen = 0

    private val parser = PacketParser()

    init {
        if (preloaded) for (id in Slots.LIVE) {
            programs[id] = Program(id, false)
            programList.add(id)
        }
        if (preloaded) playingId = Slots.LIVE[0]
    }
    private val replies = Executors.newSingleThreadExecutor { r -> Thread(r, "mock-panel").apply { isDaemon = true } }

    override fun write(chunk: ByteArray, withResponse: Boolean) {
        check(isConnected) { "Not connected" }
        val pkts = synchronized(this) { parser.feed(chunk) }
        for (pkt in pkts) {
            val reply = synchronized(this) { handle(pkt) } ?: continue
            if (dropAcks > 0) {
                dropAcks--
                continue
            }
            replies.execute {
                if (latencyMs > 0) Thread.sleep(latencyMs)
                val n = notify ?: return@execute
                n(reply.copyOfRange(0, minOf(5, reply.size)))
                if (reply.size > 5) n(reply.copyOfRange(5, reply.size))
            }
        }
    }

    fun disconnect() {
        isConnected = false
    }

    fun reconnect() {
        isConnected = true
        synchronized(this) { parser.reset() }
    }

    /** The resource of the program on screen (GIF or YSTP01 bytes), if any. */
    @Synchronized
    fun screenResource(): ByteArray? = playingId?.let { programs[it]?.resource() }

    private fun handle(pkt: Packet): ByteArray? {
        received.add(pkt)
        if (pkt.cmdType == CMD_TYPE_UPGRADE) otaFramesSeen++
        if (pkt.flags and FLAG_ACK_REQUIRED == 0 && pkt.cmdType != CMD_TYPE_GET) {
            apply(pkt)
            return null
        }
        return when (pkt.cmdType) {
            CMD_TYPE_GET -> buildFrame(getReply(pkt.payload), pkt.sno, RESP_TYPE_GET_ACK, FLAG_NO_ACK)
            CMD_TYPE_SET -> {
                if (rejectWith != 0) return buildFrame(bytesOf(rejectWith), pkt.sno, RESP_TYPE_SET_ACK, FLAG_NO_ACK)
                apply(pkt)
                buildFrame(bytesOf(0), pkt.sno, RESP_TYPE_SET_ACK, FLAG_NO_ACK)
            }
            else -> buildFrame(bytesOf(1), pkt.sno, RESP_TYPE_SET_ACK, FLAG_NO_ACK)
        }
    }

    private fun getReply(payload: ByteArray): ByteArray {
        val parts = ArrayList<ByteArray>()
        for ((tag, _) in parseTlvs(payload)) {
            when (tag) {
                Tlv.DEV_INFO -> parts.add(encodeTlv(Tlv.DEV_INFO, deviceInfo.toByteArray()))
                Tlv.PARAM_DEV -> parts.add(encodeTlv(Tlv.PARAM_DEV, concat(bytesOf(0), pack("HH", 64, 64), bytesOf(0, 0, 3, 9), ByteArray(7))))
                Tlv.POWER -> parts.add(encodeTlv(Tlv.POWER, bytesOf(0, if (powerOn) 1 else 0)))
                Tlv.LIGHT -> parts.add(encodeTlv(Tlv.LIGHT, bytesOf(0, brightness)))
                Tlv.ROTATE -> parts.add(encodeTlv(Tlv.ROTATE, bytesOf(rotation / 90)))
            }
        }
        return concat(parts)
    }

    private fun apply(pkt: Packet) {
        var idPro: Int? = null
        var ram = false
        var rect = 0
        var meta: Pair<Int, Int>? = null
        for ((tag, v) in parseTlvs(pkt.payload)) {
            when (tag) {
                Tlv.POWER -> if (v.size == 2 && v.u8(0) == 0) powerOn = v.u8(1) != 0
                Tlv.LIGHT -> if (v.size == 2 && v.u8(0) == 0) brightness = v.u8(1)
                Tlv.ROTATE -> rotation = v.u8(0) * 90
                Tlv.DELETE -> when {
                    v.size == 1 && v.u8(0) == 3 -> { // Format Flash
                        programList.clear(); programs.clear(); playingId = null; formatCount++
                    }
                    v.size == 2 && v.u8(0) == 0 && v.u8(1) == 0xFF -> {
                        programList.clear(); programs.clear(); playingId = null
                    }
                    v.isNotEmpty() && v.u8(0) == 0 -> for (i in 1 until v.size) {
                        val id = v.u8(i) + 1
                        programList.remove(id); programs.remove(id)
                        if (playingId == id) playingId = programList.firstOrNull()
                    }
                }
                Tlv.COVER_PRO -> {
                    val id = v.u8(1) + 1
                    programs[id] = Program(id, ram)
                    if (id !in programList) programList.add(id)
                }
                Tlv.DATA_SAVE -> ram = v.u8(0) == 0
                Tlv.ID_PRO -> {
                    idPro = v.u8(0) + 1
                    programs[idPro]?.ram = ram
                }
                Tlv.ID_RECT -> rect = v.u8(0)
                Tlv.DATA_META -> meta = v.u16le(0) to v.u16le(2)
                Tlv.DATA_CHUNK -> {
                    val p = idPro?.let { programs[it] } ?: continue
                    val idx = meta?.second ?: 0
                    p.chunks.getOrPut(rect) { java.util.TreeMap() }[idx] = v
                }
                Tlv.DISPATCH -> {
                    val id = v.u8(1) + 1
                    if (id in programs) playingId = id
                    modal = null
                }
                Tlv.PGM_PLAY -> if (v.u8(0) == 1) {
                    // Picks by LIST POSITION, not id (rule 6).
                    playingId = programList.getOrNull(v.u8(1))
                    modal = null
                }
                Tlv.ANI_NUM -> modal = when (v.u8(0)) {
                    0 -> "clock"; 1 -> "countdown"; 2 -> "stopwatch"; 3 -> "scoreboard"; 4 -> "spectrum"; 5 -> "ambient"; else -> "mode ${v.u8(0)}"
                }
                Tlv.GAME -> modal = if (v.u8(0) == Commands.GAME_EXIT) null else if (v.u8(0) >= 128) "game ${v.u8(0) - 128}" else modal
            }
        }
    }
}
