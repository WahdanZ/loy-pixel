package io.github.wahdanz.loypixel.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Stop-and-wait transport against a fake GATT (the simulated panel), and the slot rules. */
class TransportAndSlotTest {
    private fun setup(panel: MockPanel = MockPanel(), retries: Int = 3): Pair<MockPanel, StopAndWaitTransport> {
        val t = StopAndWaitTransport(panel, BleProfile("test", 0, false, retries, "test"), retryBackoffMs = 1)
        panel.notify = t::onNotify
        return panel to t
    }

    private fun gif(n: Int) = concat("GIF89a".toByteArray(), ByteArray(n) { (it * 13).toByte() })

    /** Wire log of the SET frames, as (tag list) per frame, skipping data chunks. */
    private fun tlvTags(p: Packet) = parseTlvs(p.payload).map { it.first }

    // --- transport ------------------------------------------------------------------------------

    @Test
    fun oneFrameInFlightAndAnAckForEach() {
        val (panel, t) = setup(MockPanel(latencyMs = 2))
        val inFlight = AtomicInteger(0)
        var maxInFlight = 0
        t.onPacket = { dir, _, _ ->
            if (dir == "TX") maxInFlight = maxOf(maxInFlight, inFlight.incrementAndGet()) else inFlight.decrementAndGet()
        }
        val frames = Commands.gifProgramFrames(gif(4000), 64, 64, programId = 2, startSno = t.nextSno(), showNow = false)
        t.reserveSnos(frames)
        val acks = t.sendFrames(frames)
        assertEquals(frames.size, acks.size)
        assertTrue(acks.all { it!!.status == "ok" })
        assertEquals("stop-and-wait: never more than one unacknowledged frame", 1, maxInFlight)
        assertEquals(frames.map { it.toHex() }, panel.received.map { it.raw.toHex() })
        assertEquals(frames.last().u16le(6) + 1, t.nextSno())
    }

    @Test
    fun chunksFollowTheMtu() {
        val panel = MockPanel(mtu = 63)
        val writes = ArrayList<Int>()
        val spy = object : BleLink by panel {
            override fun write(chunk: ByteArray, withResponse: Boolean) {
                writes.add(chunk.size); panel.write(chunk, withResponse)
            }
        }
        val t = StopAndWaitTransport(spy, BleProfile("t", 0, false, 3, ""))
        panel.notify = t::onNotify
        t.sendFrames(Commands.gifProgramFrames(gif(2000), 64, 64, startSno = t.nextSno(), showNow = false))
        assertTrue(writes.all { it <= 60 })
    }

    @Test
    fun retriesAfterALostAck() {
        val (panel, t) = setup()
        panel.dropAcks = 1
        val r = t.sendFrames(listOf(Commands.setBrightness(9, t.nextSno())), timeoutMs = 100)
        assertEquals("ok", r.single()!!.status)
        assertEquals(2, panel.received.size)
        assertEquals(1L, t.stats.retries)
        assertEquals(9, panel.brightness)
    }

    @Test
    fun timesOutAfterTheLastRetry() {
        val (panel, t) = setup(retries = 2)
        panel.dropAcks = 99
        try {
            t.command(Commands.setPower(true, t.nextSno()), timeoutMs = 50)
            fail("expected a timeout")
        } catch (e: AckTimeoutException) {
            assertEquals(2, panel.received.size)
        }
    }

    @Test
    fun aRejectedFrameStopsTheUpload() {
        val (panel, t) = setup()
        panel.rejectWith = 3
        val frames = Commands.gifProgramFrames(gif(3000), 64, 64, startSno = t.nextSno(), showNow = false)
        try {
            t.sendFrames(frames)
            fail("expected a rejection")
        } catch (e: AckFailedException) {
            assertEquals(3, e.response.errcode)
            assertEquals(1, panel.received.size) // nothing more after the rejected frame
        }
    }

    @Test
    fun cancelStopsBetweenWholeFrames() {
        val (panel, t) = setup()
        val cancel = CancelToken()
        val frames = Commands.gifProgramFrames(gif(6000), 64, 64, startSno = t.nextSno(), showNow = false)
        assertTrue(frames.size > 4)
        try {
            t.sendFrames(frames, cancel = cancel) { done, _ -> if (done == 2) cancel.cancel() }
            fail("expected cancel")
        } catch (e: TransferCancelledException) {
            assertEquals(2, panel.received.size)
            // Every frame the panel saw is complete and valid.
            panel.received.forEachIndexed { i, p -> assertEquals(frames[i].toHex(), p.raw.toHex()) }
        }
    }

    @Test
    fun refusesWhenDisconnectedOrOta() {
        val (panel, t) = setup()
        val ota = concat(Commands.setPower(true).copyOfRange(0, 9), bytesOf(4), Commands.setPower(true).copyOfRange(10, 16))
        try {
            t.sendFrame(ota); fail("OTA frame sent")
        } catch (e: IllegalStateException) {
            assertEquals(0, panel.otaFramesSeen)
        }
        panel.disconnect()
        try {
            t.sendFrame(Commands.setPower(true)); fail("sent while disconnected")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Not connected"))
        }
    }

    @Test
    fun recommendedProfilesAreStopAndWait() {
        assertEquals("ys_l_fast", BleProfile.recommend("YS1234L").name)
        assertEquals("conservative", BleProfile.recommend("YS1234").name)
        assertEquals(3, BleProfile.ALL.size) // no sliding-window profile exists in this app
    }

    @Test
    fun devInfoHandshakeDecodes() {
        val (_, t) = setup()
        val r = t.command(Commands.getDevInfoAll(t.nextSno()))!!
        assertEquals(64, r.width)
        assertEquals(true, r.powerOn)
        assertEquals("SIM00001", r.deviceInfo!!.idDev)
        assertNull(Compatibility.match(r.deviceInfo!!.model, r.deviceInfo!!.version))
        assertEquals("exyc-a-2.8.7", Compatibility.match("EXYC-A", "EXYC-A_V2.8.7")!!.id)
    }

    // --- slot presenter (safety rules 3 and 6) ----------------------------------------------------

    @Test
    fun uploadGoesToTheHiddenSlotThenSwitches() {
        val (panel, t) = setup()
        val s = PanelState(activeSlot = 1)
        val slot = SlotPresenter.presentGif(t, s, gif(2500))
        assertEquals(2, slot)
        assertEquals(2, s.activeSlot)
        val sets = panel.received
        // Upload frames: program 2, Flash (data_save byte 1), no DISPATCH inside the upload.
        val upload = sets.dropLast(2)
        assertTrue(upload.none { Tlv.DISPATCH in tlvTags(it) })
        val cover = parseTlvs(upload.first().payload).first { it.first == Tlv.COVER_PRO }.second
        assertArrayEquals(bytesOf(0, 1), cover) // id 2 -> 0-based 1
        assertTrue(upload.all { p -> parseTlvs(p.payload).filter { it.first == Tlv.DATA_SAVE }.all { it.second.u8(0) == 1 } })
        // Then exactly: dispatch(2), pgm_play(model 1, index 1).
        assertEquals(Commands.dispatchProgram(2, sno = sets[sets.size - 2].sno).toHex(), sets[sets.size - 2].raw.toHex())
        assertEquals(Commands.pgmPlay(1, 1, sno = sets.last().sno).toHex(), sets.last().raw.toHex())
        // Ping-pong back to slot 1.
        assertEquals(1, SlotPresenter.presentGif(t, s, gif(100)))
    }

    @Test
    fun pgmPlayIndexIsTheListPosition() {
        val (panel, t) = setup()
        val s = PanelState(activeSlot = 2) // after a repair: Slot 1 is written first
        val a = gif(300)
        val b = gif(400)
        SlotPresenter.presentGif(t, s, a)
        SlotPresenter.presentGif(t, s, b)
        assertEquals(listOf(1, 2), panel.programList)
        assertEquals(2, panel.playingId)
        assertArrayEquals(b, panel.screenResource())
        SlotPresenter.presentGif(t, s, a)
        assertEquals(1, panel.playingId)
        assertArrayEquals(a, panel.screenResource())
    }

    @Test
    fun cancelledUploadLeavesTheActiveSlotOnScreen() {
        val (panel, t) = setup()
        val s = PanelState(activeSlot = 2)
        val first = gif(500)
        SlotPresenter.presentGif(t, s, first)
        assertEquals(1, s.activeSlot)
        val sentBefore = panel.received.size
        val cancel = CancelToken()
        try {
            SlotPresenter.presentGif(t, s, gif(8000), cancel) { done, _ -> if (done == 1) cancel.cancel() }
            fail("expected cancel")
        } catch (e: TransferCancelledException) {
            // no switch was sent, the panel still shows slot 1 with the first GIF
        }
        val after = panel.received.drop(sentBefore)
        assertTrue(after.none { Tlv.DISPATCH in tlvTags(it) || Tlv.PGM_PLAY in tlvTags(it) })
        assertEquals(1, s.activeSlot)
        assertEquals(1, panel.playingId)
        assertArrayEquals(first, panel.screenResource())
    }

    @Test
    fun alertUsesRamSlot3AndIsRemovedAfterTheNextSwitch() {
        val (panel, t) = setup()
        val s = PanelState(activeSlot = 2)
        SlotPresenter.presentGif(t, s, gif(200)) // slot 1
        SlotPresenter.presentGif(t, s, gif(210)) // slot 2: both live slots lead the list
        SlotPresenter.flashGif(t, s, gif(150))
        assertTrue(s.tempAlertActive)
        assertEquals(3, panel.playingId)
        assertTrue(panel.programs[3]!!.ram)
        assertFalse(panel.programs[1]!!.ram)
        SlotPresenter.presentGif(t, s, gif(250))
        assertFalse(s.tempAlertActive)
        assertEquals(listOf(1, 2), panel.programList)
        assertEquals(1, panel.playingId)
    }

    @Test
    fun builtInModeIsExitedBeforeAnUpload() {
        val (panel, t) = setup()
        val s = PanelState()
        SlotPresenter.startModal(t, s, Commands.setClockMode(0, sno = t.nextSno()))
        assertEquals("clock", panel.modal)
        assertTrue(s.inModalMode)
        SlotPresenter.presentGif(t, s, gif(100))
        assertFalse(s.inModalMode)
        assertNull(panel.modal)
        val exit = panel.received.first { p -> parseTlvs(p.payload).any { it.first == Tlv.GAME } }
        assertEquals(Commands.GAME_EXIT, parseTlvs(exit.payload).single().second.u8(0))
    }

    @Test
    fun repairFormatsFlashAndRestartsAtSlot1() {
        val (panel, t) = setup()
        val s = PanelState(activeSlot = 1)
        SlotPresenter.presentGif(t, s, gif(100))
        SlotPresenter.repair(t, s)
        assertEquals(1, panel.formatCount)
        assertTrue(panel.programList.isEmpty())
        assertEquals(1, SlotPresenter.presentGif(t, s, gif(100)))
        assertEquals(listOf(1), panel.programList)
    }

    @Test
    fun stillImagesUseYstp01() {
        val (panel, t) = setup()
        val s = PanelState(activeSlot = 2)
        val frame = ByteArray(64 * 64 * 3) { (it % 7 * 30).toByte() }
        SlotPresenter.presentImage(t, s, ImageCodec.encodeYstp01(listOf(frame), 64, 64))
        val (_, _, frames) = ImageCodec.decodeYstp01(panel.screenResource()!!)
        assertArrayEquals(frame, frames.single())
    }
}
