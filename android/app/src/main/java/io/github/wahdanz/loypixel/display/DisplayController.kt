package io.github.wahdanz.loypixel.display

import android.content.Context
import android.util.Log
import io.github.wahdanz.loypixel.ble.GattLink
import io.github.wahdanz.loypixel.data.Prefs
import io.github.wahdanz.loypixel.protocol.BleLink
import io.github.wahdanz.loypixel.protocol.BleProfile
import io.github.wahdanz.loypixel.protocol.CancelToken
import io.github.wahdanz.loypixel.protocol.Capabilities
import io.github.wahdanz.loypixel.protocol.Commands
import io.github.wahdanz.loypixel.protocol.Compatibility
import io.github.wahdanz.loypixel.protocol.DeviceInfo
import io.github.wahdanz.loypixel.protocol.MockPanel
import io.github.wahdanz.loypixel.protocol.PanelState
import io.github.wahdanz.loypixel.protocol.SlotPresenter
import io.github.wahdanz.loypixel.protocol.StopAndWaitTransport
import io.github.wahdanz.loypixel.protocol.TransferCancelledException
import io.github.wahdanz.loypixel.protocol.TransferStats
import io.github.wahdanz.loypixel.protocol.toHex
import io.github.wahdanz.loypixel.render.PixelCanvas
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

enum class ConnState { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING }

/** What the app last sent: the live preview (pixels are write-only, safety rule 1). */
data class NowPlaying(
    val title: String,
    val subtitle: String = "",
    val frames: List<PixelCanvas> = emptyList(),
    val delaysMs: List<Int> = emptyList(),
    /** A hardware clock: the preview re-renders every second. */
    val clock: ClockPreview? = null,
)

data class ClockPreview(val shape: String, val fg: Int, val accent: Int)

data class Transfer(val label: String, val done: Int, val total: Int, val cancelling: Boolean = false)

data class LogLine(val time: String, val dir: String, val hex: String, val note: String)

data class DisplayUiState(
    val conn: ConnState = ConnState.DISCONNECTED,
    val name: String? = null,
    val address: String? = null,
    val simulated: Boolean = false,
    val info: DeviceInfo? = null,
    val width: Int = 64,
    val height: Int = 64,
    val powerOn: Boolean = true,
    val brightness: Int = 10,
    val rotation: Int = 0,
    val rssi: Int? = null,
    val mtu: Int? = null,
    val profile: String = BleProfile.CONSERVATIVE.name,
    val activeSlot: Int = 1,
    val modal: String? = null,
    val nowPlaying: NowPlaying? = null,
    val transfer: Transfer? = null,
    val busy: String? = null,
    val reconnectAttempt: Int = 0,
) {
    val connected get() = conn == ConnState.CONNECTED
    val compatibility: Compatibility.Entry? get() = info?.let { Compatibility.match(it.model, it.version) }
    val capabilities: Capabilities get() = Capabilities.from(info)
}

/**
 * The app's one link to the panel (it accepts a single connection). Every operation runs on ONE
 * worker thread, so frames never interleave and stop-and-wait holds (safety rule 2). All live
 * content goes through [SlotPresenter] (rules 3 and 6). Disconnects are always graceful (rule 5):
 * on user request, after the app has been in the background for a while, and when the activity
 * finishes.
 */
object DisplayController {
    private const val TAG = "LoyPixel"

    private lateinit var appContext: Context
    lateinit var prefs: Prefs
        private set

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "loy-display").apply { isDaemon = true } }
    private val ops = worker.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + ops)

    private val _state = MutableStateFlow(DisplayUiState())
    val state: StateFlow<DisplayUiState> = _state

    private val _log = MutableStateFlow<List<LogLine>>(emptyList())
    val log: StateFlow<List<LogLine>> = _log

    private val _stats = MutableStateFlow(TransferStats())
    val stats: StateFlow<TransferStats> = _stats

    /** One-line messages for a snackbar. */
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events

    private var link: BleLink? = null
    private var gatt: GattLink? = null
    private var mock: MockPanel? = null
    private var transport: StopAndWaitTransport? = null
    private var panel = PanelState()
    @Volatile private var cancelToken: CancelToken? = null
    @Volatile private var userDisconnect = false
    private var reconnectJob: Job? = null
    private var backgroundJob: Job? = null
    @Volatile private var disconnectedForBackground = false
    @Volatile private var lastContent: NowPlaying? = null

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        prefs = Prefs(appContext)
    }

    val mockPanel: MockPanel? get() = mock

    // --- connection ------------------------------------------------------------------------------

    fun connect(address: String, name: String?) {
        reconnectJob?.cancel()
        scope.launch { connectNow(address, name, reconnecting = false) }
    }

    fun connectDemo() {
        reconnectJob?.cancel()
        scope.launch {
            closeLink()
            val m = MockPanel(latencyMs = 8, preloaded = true)
            mock = m
            link = m
            val t = newTransport(m, BleProfile.CONSERVATIVE)
            m.notify = t::onNotify
            panel = PanelState()
            userDisconnect = false
            _state.value = DisplayUiState(conn = ConnState.CONNECTING, name = "LOY Pixel simulator", address = "SIMULATOR", simulated = true)
            handshake(t)
            _events.tryEmit("Simulator connected: nothing is sent over Bluetooth")
        }
    }

    private suspend fun connectNow(address: String, name: String?, reconnecting: Boolean): Boolean {
        closeLink()
        userDisconnect = false
        _state.update {
            DisplayUiState(conn = if (reconnecting) ConnState.RECONNECTING else ConnState.CONNECTING, name = name, address = address,
                nowPlaying = it.nowPlaying.takeIf { _ -> it.address == address }, reconnectAttempt = it.reconnectAttempt)
        }
        val g = GattLink(appContext, ::onNotify, ::onDropped)
        return try {
            g.connect(address)
            gatt = g
            link = g
            val t = newTransport(g, BleProfile.recommend(name))
            panel = prefs.panelState(address)
            prefs.lastAddress = address
            prefs.lastName = name
            handshake(t)
            true
        } catch (e: Exception) {
            Log.w(TAG, "connect failed: ${e.message}")
            runCatching { g.disconnect() }
            gatt = null
            link = null
            if (!reconnecting) {
                _state.update { it.copy(conn = ConnState.DISCONNECTED) }
                _events.tryEmit(friendly(e))
            }
            false
        }
    }

    private fun newTransport(l: BleLink, profile: BleProfile): StopAndWaitTransport {
        val t = StopAndWaitTransport(l, profile)
        t.onPacket = { dir, raw, note -> addLog(dir, raw, note) }
        transport = t
        return t
    }

    /** dev_info + param_dev + power + light in one GET (the vendor app's init command). */
    private fun handshake(t: StopAndWaitTransport) {
        val r = runCatching { t.command(Commands.getDevInfoAll(t.nextSno())) }.getOrNull()
        panel.width = r?.width?.takeIf { it in 8..256 } ?: 64
        panel.height = r?.height?.takeIf { it in 8..256 } ?: 64
        r?.powerOn?.let { panel.powerOn = it }
        _state.update {
            it.copy(
                conn = ConnState.CONNECTED, info = r?.deviceInfo, width = panel.width, height = panel.height,
                powerOn = panel.powerOn, brightness = r?.brightness ?: it.brightness, mtu = link?.mtu, profile = t.profile.name,
                activeSlot = panel.activeSlot, reconnectAttempt = 0,
            )
        }
        refreshStats()
    }

    private fun onNotify(data: ByteArray) {
        transport?.onNotify(data)
    }

    /** The link dropped without the user asking: reconnect with backoff if allowed. */
    private fun onDropped() {
        transport?.failPending(IllegalStateException("Bluetooth link dropped"))
        cancelToken?.cancel()
        val address = _state.value.address ?: return
        val name = _state.value.name
        _state.update { it.copy(conn = ConnState.DISCONNECTED, transfer = null, busy = null) }
        if (userDisconnect || !prefs.autoReconnect || _state.value.simulated) {
            _events.tryEmit("Display disconnected")
            return
        }
        startReconnect(address, name)
    }

    private fun startReconnect(address: String, name: String?) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            val backoff = listOf(2_000L, 4_000L, 8_000L, 15_000L, 30_000L, 30_000L)
            for ((i, wait) in backoff.withIndex()) {
                _state.update { it.copy(conn = ConnState.RECONNECTING, reconnectAttempt = i + 1) }
                delay(wait)
                if (userDisconnect) return@launch
                if (connectNow(address, name, reconnecting = true)) {
                    _events.tryEmit("Reconnected")
                    return@launch
                }
            }
            _state.update { it.copy(conn = ConnState.DISCONNECTED, reconnectAttempt = 0) }
            _events.tryEmit("Could not reconnect. Is the display on and nearby?")
        }
    }

    /** Graceful disconnect (safety rule 5). */
    fun disconnect() {
        userDisconnect = true
        reconnectJob?.cancel()
        cancelToken?.cancel()
        scope.launch {
            closeLink()
            _state.update { it.copy(conn = ConnState.DISCONNECTED, transfer = null, busy = null, rssi = null) }
        }
    }

    /** For Activity.onDestroy(isFinishing): disconnect now, waiting (briefly) for it to finish. */
    fun disconnectBlocking(timeoutMs: Long = 2500) {
        userDisconnect = true
        reconnectJob?.cancel()
        cancelToken?.cancel()
        runCatching {
            runBlocking {
                kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
                    withContext(ops) { closeLink() }
                }
            }
        }
        _state.update { it.copy(conn = ConnState.DISCONNECTED, transfer = null, busy = null) }
    }

    private fun closeLink() {
        val addr = _state.value.address
        if (addr != null && gatt != null) prefs.savePanelState(addr, panel)
        transport?.failPending(IllegalStateException("Disconnected"))
        runCatching { gatt?.disconnect() }
        mock?.disconnect()
        gatt = null
        mock = null
        link = null
        transport = null
    }

    // --- app lifecycle (MainActivity / ProcessLifecycleOwner) ------------------------------------

    fun onAppBackground() {
        backgroundJob?.cancel()
        val minutes = prefs.backgroundDisconnectMin
        if (minutes <= 0) return
        backgroundJob = CoroutineScope(SupervisorJob()).launch {
            delay(minutes * 60_000L)
            while (_state.value.transfer != null) delay(1000) // never cut an upload
            if (_state.value.connected || _state.value.conn == ConnState.RECONNECTING) {
                disconnectedForBackground = _state.value.address != null && !_state.value.simulated
                disconnect()
            }
        }
    }

    fun onAppForeground() {
        backgroundJob?.cancel()
        if (disconnectedForBackground) {
            disconnectedForBackground = false
            val a = prefs.lastAddress ?: return
            connect(a, prefs.lastName)
        }
    }

    /** At app start: quietly reconnect to the last display (if permitted and wanted). */
    fun autoConnectLastIfPermitted() {
        if (!prefs.autoReconnect || _state.value.conn != ConnState.DISCONNECTED) return
        if (!io.github.wahdanz.loypixel.ui.BlePermissions.granted(appContext) || !io.github.wahdanz.loypixel.ui.BlePermissions.bluetoothOn(appContext)) return
        val a = prefs.lastAddress ?: return
        connect(a, prefs.lastName)
    }

    // --- operations ----------------------------------------------------------------------------------

    private fun requireTransport(): StopAndWaitTransport =
        transport?.takeIf { link?.isConnected == true } ?: throw IllegalStateException("Connect a display first.")

    /** Run one panel operation on the worker thread; errors become a snackbar message. */
    private fun op(label: String, block: (StopAndWaitTransport) -> Unit) {
        if (!_state.value.connected) {
            _events.tryEmit("Connect a display first (or try the simulator).")
            return
        }
        scope.launch {
            _state.update { it.copy(busy = label) }
            try {
                block(requireTransport())
            } catch (e: TransferCancelledException) {
                _events.tryEmit("Cancelled. The display keeps showing what it had.")
            } catch (e: Exception) {
                Log.w(TAG, "$label failed", e)
                _events.tryEmit(friendly(e))
            } finally {
                savePanel()
                _state.update { it.copy(busy = null, transfer = null, activeSlot = panel.activeSlot, powerOn = panel.powerOn) }
                refreshStats()
            }
        }
    }

    private fun savePanel() {
        val addr = _state.value.address ?: return
        if (!_state.value.simulated) prefs.savePanelState(addr, panel)
    }

    fun setPower(on: Boolean) = op(if (on) "Turning on" else "Turning off") { t ->
        t.command(Commands.setPower(on, t.nextSno()))
        panel.powerOn = on
        _state.update { it.copy(powerOn = on) }
    }

    /** 0 turns the screen off (the protocol's brightness is 1..15); 1..15 sets the level. */
    fun setBrightness(level: Int) = op("Brightness") { t ->
        if (level <= 0) {
            t.command(Commands.setPower(false, t.nextSno()))
            panel.powerOn = false
            _state.update { it.copy(powerOn = false, brightness = 0) }
            return@op
        }
        if (!panel.powerOn) {
            t.command(Commands.setPower(true, t.nextSno()))
            panel.powerOn = true
        }
        t.command(Commands.setBrightness(level, t.nextSno()))
        _state.update { it.copy(brightness = level.coerceIn(1, 15), powerOn = true) }
    }

    fun setRotation(degrees: Int) = op("Rotation") { t ->
        t.command(Commands.setRotation(degrees, t.nextSno()))
        _state.update { it.copy(rotation = degrees) }
    }

    fun syncTime() = op("Syncing time") { t ->
        t.command(Commands.syncTimeNow(t.nextSno()))
        _events.tryEmit("Display clock set to this phone's time")
    }

    /** Upload a GIF through the slot presenter, with progress and Cancel. */
    fun sendGif(gif: ByteArray, preview: NowPlaying) = upload(preview) { t, cancel, progress ->
        SlotPresenter.presentGif(t, panel, gif, cancel, progress)
    }

    /** Upload a still picture (YSTP01, exact colours). */
    fun sendImage(ystp01: ByteArray, preview: NowPlaying) = upload(preview) { t, cancel, progress ->
        SlotPresenter.presentImage(t, panel, ystp01, cancel, progress)
    }

    /** Any program builder (text, hardware clock), always into the hidden slot. */
    fun sendProgram(preview: NowPlaying, syncTimeFirst: Boolean = false, build: (slot: Int, startSno: Int) -> List<ByteArray>) =
        upload(preview) { t, cancel, progress ->
            SlotPresenter.present(t, panel, cancel, progress, syncTimeFirst, build)
        }

    private fun upload(preview: NowPlaying, run: (StopAndWaitTransport, CancelToken, (Int, Int) -> Unit) -> Int) {
        if (!_state.value.connected) {
            _events.tryEmit("Connect a display first (or try the simulator).")
            return
        }
        if (_state.value.transfer != null) {
            _events.tryEmit("Another upload is running. Wait or cancel it first.")
            return
        }
        val cancel = CancelToken()
        cancelToken = cancel
        _state.update { it.copy(transfer = Transfer(preview.title, 0, 1)) }
        op("Sending ${preview.title}") { t ->
            run(t, cancel) { done, total ->
                _state.update { s -> s.copy(transfer = s.transfer?.copy(done = done, total = total)) }
            }
            lastContent = preview
            _state.update { it.copy(nowPlaying = preview, modal = null, powerOn = true) }
        }
    }

    /** Stop the running upload between two frames; the slot on screen is left as it was. */
    fun cancelTransfer() {
        cancelToken?.cancel()
        _state.update { s -> s.copy(transfer = s.transfer?.copy(cancelling = true)) }
    }

    /** A firmware mode (built-in clock, timer, scoreboard, spectrum, game). */
    fun startBuiltIn(label: String, preview: NowPlaying, syncTimeFirst: Boolean = false, frame: (sno: Int) -> ByteArray) = op(label) { t ->
        if (syncTimeFirst) t.command(Commands.syncTimeNow(t.nextSno()))
        SlotPresenter.startModal(t, panel, frame(t.nextSno()))
        _state.update { it.copy(modal = label, nowPlaying = preview, powerOn = true) }
    }

    /** Controls for a running built-in game (no state change). */
    fun gameKey(key: String) = op("Game") { t -> t.command(Commands.gameAction(key, t.nextSno())) }

    fun exitBuiltIn() = op("Leaving built-in mode") { t ->
        panel.inModalMode = true
        SlotPresenter.exitModalMode(t, panel)
        if (panel.tempAlertActive) {
            SlotPresenter.endTempAlert(t, panel, restorePrevious = true) // the blank game background in RAM Slot 3
        } else {
            t.command(Commands.dispatchProgram(panel.activeSlot, sno = t.nextSno()))
            t.command(Commands.pgmPlay(1, (panel.activeSlot - 1) and 0xFF, sno = t.nextSno()))
        }
        _state.update { it.copy(modal = null, nowPlaying = lastContent ?: it.nowPlaying) }
    }

    /**
     * Built-in game, like the desktop app: blank the screen from RAM Slot 3 first (so the game never
     * draws over a running GIF), then launch. Leaving the game restores the live slot.
     */
    fun launchGame(id: Int, name: String) = op("Starting $name") { t ->
        SlotPresenter.exitModalMode(t, panel)
        val black = io.github.wahdanz.loypixel.protocol.GifEncoder.encode(listOf(ByteArray(panel.width * panel.height * 3)), panel.width, panel.height, 1000)
        SlotPresenter.flashGif(t, panel, black)
        t.command(Commands.gameLaunch(id, t.nextSno()))
        panel.inModalMode = true
        _state.update { it.copy(modal = name, nowPlaying = NowPlaying(name, "Built-in game, playing on the display")) }
    }

    /** Repair display: Format Flash (erases every stored program). Called only after a confirm dialog. */
    fun repair() = op("Repairing display") { t ->
        SlotPresenter.repair(t, panel)
        _state.update { it.copy(nowPlaying = NowPlaying("Display repaired", "Stored programs erased. Pick something to show."), modal = null) }
        _events.tryEmit("Repair done: every stored program was erased")
    }

    fun refreshRssi() {
        val g = gatt ?: return
        scope.launch { _state.update { it.copy(rssi = g.readRssi(), mtu = g.mtu) } }
    }

    fun setProfile(p: BleProfile) {
        transport?.profile = p
        _state.update { it.copy(profile = p.name) }
    }

    // --- diagnostics ---------------------------------------------------------------------------------

    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private fun addLog(dir: String, raw: ByteArray, note: String) {
        val hex = if (raw.size > 48) raw.copyOfRange(0, 48).toHex() + "… (${raw.size} B)" else raw.toHex()
        val line = LogLine(timeFmt.format(Date()), dir, hex, note)
        _log.update { (it + line).takeLast(200) }
    }

    /** A short message for the snackbar. */
    fun toast(msg: String) {
        _events.tryEmit(msg)
    }

    fun clearLog() {
        _log.value = emptyList()
    }

    private fun refreshStats() {
        transport?.let { _stats.value = it.stats }
    }

    private fun friendly(e: Exception): String {
        val m = e.message ?: return "Something went wrong. Try again."
        return when {
            m.contains("turned off", true) -> "Bluetooth is off. Turn it on, then try again."
            m.contains("not found", true) || m.contains("timed out", true) -> "Display not found. Is it on, nearby, and not connected to another app?"
            else -> m
        }
    }
}
