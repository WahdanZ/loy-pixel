package io.github.wahdanz.loypixel.protocol

import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** The radio side of the transport: one GATT write to FFF2. Blocking; throws on failure. */
interface BleLink {
    val isConnected: Boolean

    /** Negotiated ATT MTU, or null if unknown (then 180-byte chunks are used). */
    val mtu: Int?

    fun write(chunk: ByteArray, withResponse: Boolean)
}

class AckTimeoutException(val sno: Int) : Exception("The display did not answer (sno $sno). Is it still nearby and switched on?")

class AckFailedException(val response: Response) :
    Exception("The display rejected the command (error ${response.errcode}).")

/** A transfer stopped by the user between two frames. Nothing half-written was switched to. */
class TransferCancelledException : Exception("Cancelled")

/** Cooperative cancel flag, checked only BETWEEN whole frames, never inside one. */
class CancelToken {
    private val flag = AtomicBoolean(false)
    val isCancelled: Boolean get() = flag.get()
    fun cancel() = flag.set(true)
}

/** Stop-and-wait pacing. swnd is 1 in every profile: a sliding window wedges the panel (safety rule 2). */
data class BleProfile(val name: String, val writeDelayMs: Long, val writeWithResponse: Boolean, val retries: Int, val description: String) {
    companion object {
        val CONSERVATIVE = BleProfile("conservative", 15, false, 3, "180 B chunks, 15 ms pacing, stop-and-wait (verified 1953 B/s on EXYC-A)")
        val YS_L_FAST = BleProfile("ys_l_fast", 2, false, 3, "180 B chunks, 2 ms pacing, stop-and-wait (verified 1800 B/s on EXYC-A)")
        val SAFE_ACK = BleProfile("safe_ack", 25, true, 4, "Write-with-response fallback for strict Bluetooth stacks (not hardware verified)")
        val ALL = listOf(CONSERVATIVE, YS_L_FAST, SAFE_ACK)

        /** Same rule as recommendProfile() in transport.js: YS*L names take the fast verified profile. */
        fun recommend(deviceName: String?): BleProfile = if (deviceName.orEmpty().endsWith("L")) YS_L_FAST else CONSERVATIVE
    }
}

/** Running totals for the diagnostics screen. */
data class TransferStats(
    val framesSent: Long = 0,
    val bytesSent: Long = 0,
    val acks: Long = 0,
    val retries: Long = 0,
    val timeouts: Long = 0,
    val rejected: Long = 0,
    val lastUploadBytes: Int = 0,
    val lastUploadMs: Long = 0,
) {
    val lastBytesPerSecond: Int get() = if (lastUploadMs > 0) (lastUploadBytes * 1000L / lastUploadMs).toInt() else 0
}

/**
 * Stop-and-wait sender (port of BleTransport in transport.py / transport.js): one frame in flight,
 * wait for its ACK by sno, retry on timeout. There is no window setting at all (safety rule 2).
 *
 * Feed every FFF1 notification to [onNotify]. One sender at a time: DisplayController runs every
 * operation on a single thread.
 */
class StopAndWaitTransport(
    private val link: BleLink,
    var profile: BleProfile = BleProfile.CONSERVATIVE,
    private val retryBackoffMs: Long = 150,
    firstSno: Int = 30000,
) {
    private val parser = PacketParser()
    private val pending = ConcurrentHashMap<Int, CompletableFuture<Response>>()
    private var sno = firstSno

    @Volatile var stats = TransferStats()
        private set

    /** Responses nobody waits for (late ACKs, RESP_TYPE_UPLOAD events). */
    @Volatile var onUnsolicited: ((Response) -> Unit)? = null

    /** Packet log hook: ("TX" | "RX", raw frame, note). */
    @Volatile var onPacket: ((String, ByteArray, String) -> Unit)? = null

    val chunkSize: Int
        get() {
            val mtu = link.mtu
            return if (mtu != null && mtu > 23) minOf(DEFAULT_BLE_CHUNK_SIZE, maxOf(20, mtu - 3)) else DEFAULT_BLE_CHUNK_SIZE
        }

    @Synchronized
    fun nextSno(): Int {
        val v = sno
        sno = (sno % 65535) + 1
        return v
    }

    /** Reserve the snos a multi-frame builder used, so the next command never reuses one. */
    @Synchronized
    fun reserveSnos(frames: List<ByteArray>) {
        if (frames.isEmpty()) return
        sno = (frames.last().u16le(6) % 65535) + 1
    }

    fun onNotify(data: ByteArray) {
        val packets = synchronized(parser) { parser.feed(data) }
        for (pkt in packets) {
            val resp = decodeResponse(pkt)
            onPacket?.invoke("RX", pkt.raw, resp.status)
            val waiter = pending.remove(pkt.sno)
            if (waiter != null) waiter.complete(resp) else onUnsolicited?.invoke(resp)
        }
    }

    fun reset() {
        synchronized(parser) { parser.reset() }
        failPending(IllegalStateException("Transport reset"))
    }

    fun failPending(err: Throwable) {
        val waiters = pending.values.toList()
        pending.clear()
        waiters.forEach { it.completeExceptionally(err) }
    }

    /** Send one frame; returns its decoded ACK (null if the frame does not ask for one). */
    fun sendFrame(frame: ByteArray, waitAck: Boolean = true, timeoutMs: Long = 5000): Response? {
        check(link.isConnected) { "Not connected to the display" }
        check((frame.u8(9)) !in FORBIDDEN_CMD_TYPES) { "Refusing to send a firmware (OTA) frame" }
        val frameSno = frame.u16le(6)
        val expectsAck = waitAck && (frame.u8(8) and FLAG_ACK_REQUIRED) != 0
        val future = if (expectsAck) CompletableFuture<Response>().also { pending[frameSno] = it } else null
        try {
            val chunks = splitBleWrites(frame, chunkSize)
            for ((i, chunk) in chunks.withIndex()) {
                link.write(chunk, profile.writeWithResponse)
                if (i + 1 < chunks.size && profile.writeDelayMs > 0) Thread.sleep(profile.writeDelayMs)
            }
        } catch (e: Exception) {
            pending.remove(frameSno)
            throw e
        }
        onPacket?.invoke("TX", frame, "sno $frameSno")
        stats = stats.copy(framesSent = stats.framesSent + 1, bytesSent = stats.bytesSent + frame.size)
        if (future == null) return null
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS).also { stats = stats.copy(acks = stats.acks + 1) }
        } catch (e: TimeoutException) {
            pending.remove(frameSno)
            stats = stats.copy(timeouts = stats.timeouts + 1)
            throw AckTimeoutException(frameSno)
        } catch (e: java.util.concurrent.ExecutionException) {
            throw (e.cause ?: e)
        }
    }

    private fun sendWithRetry(frame: ByteArray, timeoutMs: Long): Response? {
        var last: Exception? = null
        for (attempt in 1..profile.retries) {
            try {
                return sendFrame(frame, true, timeoutMs)
            } catch (e: Exception) {
                last = e
                if (!link.isConnected || e is IllegalStateException) break // a dropped link will not come back by retrying
                if (attempt < profile.retries) {
                    stats = stats.copy(retries = stats.retries + 1)
                    Thread.sleep(retryBackoffMs * attempt)
                }
            }
        }
        throw last!!
    }

    /**
     * Send frames stop-and-wait; throws if any ACK reports failure. [cancel] is checked between frames
     * only, so a frame is never cut in half. [onProgress] gets (framesDone, framesTotal).
     */
    fun sendFrames(
        frames: List<ByteArray>,
        timeoutMs: Long = 5000,
        cancel: CancelToken? = null,
        onProgress: ((Int, Int) -> Unit)? = null,
    ): List<Response?> {
        val started = System.currentTimeMillis()
        val out = ArrayList<Response?>(frames.size)
        for ((i, f) in frames.withIndex()) {
            if (cancel?.isCancelled == true) throw TransferCancelledException()
            val resp = sendWithRetry(f, timeoutMs)
            if (resp != null && resp.status == "failed") {
                stats = stats.copy(rejected = stats.rejected + 1)
                throw AckFailedException(resp)
            }
            out.add(resp)
            onProgress?.invoke(i + 1, frames.size)
        }
        if (frames.size > 1) {
            stats = stats.copy(lastUploadBytes = frames.sumOf { it.size }, lastUploadMs = System.currentTimeMillis() - started)
        }
        return out
    }

    /** One command with retries; throws if the display rejects it. */
    fun command(frame: ByteArray, timeoutMs: Long = 5000): Response? = sendFrames(listOf(frame), timeoutMs).first()
}
