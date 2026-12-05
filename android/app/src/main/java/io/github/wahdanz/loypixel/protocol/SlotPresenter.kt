package io.github.wahdanz.loypixel.protocol

/** The slot map (docs/hardware/slots.md). Slots 4-8 (schedules) and 9 (benchmarks) are never used here. */
object Slots {
    val LIVE = listOf(1, 2)
    const val ALERT = 3
}

/** What the presenter needs to know about the panel, and keeps up to date. */
data class PanelState(
    var activeSlot: Int = 1,
    var tempAlertActive: Boolean = false,
    var inModalMode: Boolean = false,
    var powerOn: Boolean = true,
    var width: Int = 64,
    var height: Int = 64,
) {
    /** The hidden back-buffer slot (1 <-> 2). */
    val backSlot: Int get() = if (activeSlot == Slots.LIVE[0]) Slots.LIVE[1] else Slots.LIVE[0]
}

/**
 * The one path for live content (safety rule 3), the twin of present_program() in loy_pixel/server.py:
 *  1. leave any built-in (modal) mode,
 *  2. upload silently (showNow=false) to the hidden Flash slot (live slots are never RAM, rule 6),
 *  3. switch with dispatch + pgm_play(model=1, index=slot-1) (pgm_play picks by list position, rule 6),
 *  4. then remove a RAM Slot 3 alert that was on screen, so the panel never flashes.
 * A cancelled or failed upload never switches: the slot on screen stays as it was.
 */
object SlotPresenter {
    fun presentGif(t: StopAndWaitTransport, s: PanelState, gif: ByteArray, cancel: CancelToken? = null, onProgress: ((Int, Int) -> Unit)? = null): Int =
        present(t, s, cancel, onProgress) { slot, startSno ->
            Commands.gifProgramFrames(gif, s.width, s.height, programId = slot, startSno = startSno, showNow = false, dataSave = 0)
        }

    fun presentImage(t: StopAndWaitTransport, s: PanelState, ystp01: ByteArray, cancel: CancelToken? = null, onProgress: ((Int, Int) -> Unit)? = null): Int =
        present(t, s, cancel, onProgress) { slot, startSno ->
            Commands.imageProgramFrames(ystp01, s.width, s.height, programId = slot, startSno = startSno, showNow = false, dataSave = 0)
        }

    fun present(
        t: StopAndWaitTransport,
        s: PanelState,
        cancel: CancelToken? = null,
        onProgress: ((Int, Int) -> Unit)? = null,
        syncTimeFirst: Boolean = false,
        build: (slot: Int, startSno: Int) -> List<ByteArray>,
    ): Int {
        exitModalMode(t, s)
        val alertWasActive = s.tempAlertActive
        val slot = s.backSlot
        try {
            if (syncTimeFirst) t.command(Commands.syncTimeNow(t.nextSno()))
            val frames = build(slot, t.nextSno())
            t.reserveSnos(frames)
            t.sendFrames(frames, cancel = cancel, onProgress = onProgress)
            if (cancel?.isCancelled == true) throw TransferCancelledException()
            t.command(Commands.dispatchProgram(slot, sno = t.nextSno()))
            t.command(Commands.pgmPlay(1, (slot - 1) and 0xFF, sno = t.nextSno()))
        } catch (e: Exception) {
            if (alertWasActive) endTempAlert(t, s, restorePrevious = true)
            throw e
        }
        s.activeSlot = slot
        s.powerOn = true
        if (alertWasActive) endTempAlert(t, s, restorePrevious = false)
        return slot
    }

    /**
     * Show a temporary alert from RAM Slot 3. Never write RAM over a Flash program (rule 6), so Slot 3
     * is deleted first unless it already holds our RAM alert. End it with [endTempAlert].
     */
    fun flashGif(t: StopAndWaitTransport, s: PanelState, gif: ByteArray) {
        exitModalMode(t, s)
        if (!s.tempAlertActive) t.command(Commands.deletePrograms(listOf(Slots.ALERT), t.nextSno()))
        val frames = Commands.gifProgramFrames(gif, s.width, s.height, programId = Slots.ALERT, startSno = t.nextSno(), showNow = false, dataSave = 1)
        t.reserveSnos(frames)
        t.sendFrames(frames)
        t.command(Commands.dispatchProgram(Slots.ALERT, sno = t.nextSno()))
        t.command(Commands.pgmPlay(1, (Slots.ALERT - 1) and 0xFF, sno = t.nextSno()))
        s.tempAlertActive = true
    }

    /** Leave a built-in game / clock / timer mode before showing a program (best effort). */
    fun exitModalMode(t: StopAndWaitTransport, s: PanelState) {
        if (!s.inModalMode) return
        runCatching { t.command(Commands.gameAction("exit", t.nextSno())) }
        s.inModalMode = false
    }

    /** End a RAM Slot 3 alert: switch back first (if asked), then delete Slot 3: no flicker. */
    fun endTempAlert(t: StopAndWaitTransport, s: PanelState, restorePrevious: Boolean) {
        if (!s.tempAlertActive) return
        runCatching {
            if (restorePrevious) {
                t.command(Commands.dispatchProgram(s.activeSlot, sno = t.nextSno()))
                t.command(Commands.pgmPlay(1, (s.activeSlot - 1) and 0xFF, sno = t.nextSno()))
            }
            t.command(Commands.deletePrograms(listOf(Slots.ALERT), t.nextSno()))
        }
        s.tempAlertActive = false
    }

    /** Start a firmware mode (clock, timer, scoreboard, spectrum, game). Leaves the live slots alone. */
    fun startModal(t: StopAndWaitTransport, s: PanelState, frame: ByteArray) {
        if (s.tempAlertActive) endTempAlert(t, s, restorePrevious = true)
        t.command(frame)
        s.inModalMode = true
        s.powerOn = true
    }

    /**
     * Repair (Format Flash, TLV 0x08 value 03): erases every stored program and resets the program
     * list. Afterwards the next upload must re-create Slot 1 before Slot 2 (list position order), so
     * the bookkeeping says Slot 2 is "active".
     */
    fun repair(t: StopAndWaitTransport, s: PanelState) {
        exitModalMode(t, s)
        val r = t.command(Commands.formatFlash(t.nextSno()), timeoutMs = 30_000)
        check(r == null || r.status == "ok") { "The display did not confirm the repair. Try again." }
        s.activeSlot = Slots.LIVE[1]
        s.tempAlertActive = false
    }
}
