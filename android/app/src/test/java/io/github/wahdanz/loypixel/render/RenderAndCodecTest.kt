package io.github.wahdanz.loypixel.render

import io.github.wahdanz.loypixel.data.Catalog
import io.github.wahdanz.loypixel.protocol.Commands
import io.github.wahdanz.loypixel.protocol.GifDecoder
import io.github.wahdanz.loypixel.protocol.GifEncoder
import io.github.wahdanz.loypixel.protocol.ImageCodec
import io.github.wahdanz.loypixel.protocol.MockPanel
import io.github.wahdanz.loypixel.protocol.PanelState
import io.github.wahdanz.loypixel.protocol.Rgb
import io.github.wahdanz.loypixel.protocol.SlotPresenter
import io.github.wahdanz.loypixel.protocol.StopAndWaitTransport
import io.github.wahdanz.loypixel.protocol.BleProfile
import io.github.wahdanz.loypixel.protocol.toHex
import io.github.wahdanz.loypixel.ui.EditorHistory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RenderAndCodecTest {
    private fun frame(seed: Int, colors: Int) = ByteArray(64 * 64 * 3).also { f ->
        for (i in 0 until 64 * 64) {
            val k = (i * 7 + seed * 13) % colors
            f[i * 3] = (k * 37).toByte(); f[i * 3 + 1] = (k * 91).toByte(); f[i * 3 + 2] = (k * 53 + seed).toByte()
        }
    }

    @Test
    fun gifRoundTripKeepsExactColours() {
        val frames = listOf(frame(0, 40), frame(1, 40), frame(2, 40))
        val gif = GifEncoder.encode(frames, 64, 64, 120)
        val d = GifDecoder.decode(gif)
        assertEquals(3, d.frames.size)
        assertEquals(64, d.width)
        frames.forEachIndexed { i, f -> assertEquals("frame $i", f.toHex(), d.frames[i].toHex()) }
        assertEquals(listOf(120, 120, 120), d.delaysMs)
    }

    @Test
    fun photosWithManyColoursAreQuantisedTo256() {
        val photo = ByteArray(64 * 64 * 3) { (it * 31 + it / 3).toByte() }
        val d = GifDecoder.decode(GifEncoder.encode(listOf(photo), 64, 64, 100))
        val distinct = (0 until 64 * 64).map { i -> d.frames[0].copyOfRange(i * 3, i * 3 + 3).toHex() }.toSet()
        assertTrue(distinct.size in 2..256)
    }

    @Test
    fun everyBuiltInGifDecodesAt64x64() {
        val dir = File(System.getProperty("loy.gifs") ?: "../../loy_pixel/gifs")
        val gifs = dir.listFiles { f -> f.name.endsWith(".gif") }.orEmpty()
        assertTrue("expected the GIF pack in $dir", gifs.size >= 50)
        for (f in gifs) {
            val bytes = f.readBytes()
            val d = GifDecoder.decode(bytes)
            assertEquals(f.name, 64, d.width)
            assertEquals(f.name, 64, d.height)
            assertTrue(f.name, d.frames.isNotEmpty())
            // The raw file is what gets uploaded: it must start with the GIF magic the builder checks.
            assertTrue(Commands.gifProgramFrames(bytes, 64, 64, showNow = false).isNotEmpty())
        }
    }

    @Test
    fun builtInGifReachesTheSimulatedPanelByteForByte() {
        val dir = File(System.getProperty("loy.gifs") ?: "../../loy_pixel/gifs")
        val gif = dir.listFiles { f -> f.name.endsWith(".gif") }!!.minByOrNull { it.name }!!.readBytes()
        val panel = MockPanel(preloaded = true)
        val t = StopAndWaitTransport(panel, BleProfile("t", 0, false, 3, ""), retryBackoffMs = 1)
        panel.notify = t::onNotify
        val s = PanelState()
        SlotPresenter.presentGif(t, s, gif)
        assertEquals(2, panel.playingId)
        assertArrayEquals(gif, panel.screenResource())
    }

    @Test
    fun floodFillAndLines() {
        val c = PixelCanvas()
        c.rect(10, 10, 20, 20, 0xFF0000)
        assertEquals(9 * 9, c.floodFill(15, 15, 0x00FF00))
        assertEquals(0x00FF00, c[15, 15])
        assertEquals(0xFF0000, c[10, 15])
        assertEquals(0, c[5, 5])
        assertEquals(0, c.floodFill(15, 15, 0x00FF00))
        c.line(0, 0, 63, 63, 0xFFFFFF)
        assertEquals(0xFFFFFF, c[63, 63])
        assertEquals(0xFFFFFF, c[32, 32])
    }

    @Test
    fun undoRedoRestoresSnapshots() {
        val c = PixelCanvas()
        val h = EditorHistory(c)
        h.checkpoint(); c.set(1, 1, 0xABCDEF)
        h.checkpoint(); c.set(2, 2, 0x123456)
        h.undo()
        assertEquals(0, c[2, 2])
        assertEquals(0xABCDEF, c[1, 1])
        h.undo()
        assertEquals(0, c[1, 1])
        h.redo(); h.redo()
        assertEquals(0x123456, c[2, 2])
        assertTrue(!h.canRedo)
    }

    @Test
    fun scrollingTextLeavesTheScreen() {
        val r = TextRenderer.render("HI", 0xFFFFFF, 0, scroll = true, scale = 2)
        assertEquals(64 + PixelFont.FONT_5X7.textWidth("HI", 2), r.frames.size)
        assertTrue("starts off-screen", r.frames.first().pixels.all { it == 0 })
        assertTrue(r.frames[40].pixels.any { it == 0xFFFFFF })
        val still = TextRenderer.render("HELLO WORLD", 0xFF0000, 0, scroll = false)
        assertEquals(1, still.frames.size)
        assertTrue(still.frames[0].pixels.any { it == 0xFF0000 })
        assertEquals(setOf('中'), TextRenderer.unsupported("A中B"))
    }

    @Test
    fun everyClockShapeBuildsAProgram() {
        for (shape in ClockShapes.ALL) {
            val fg = Rgb(5, 217, 232)
            val acc = Rgb(255, 42, 109)
            val regions = ClockShapes.regions(shape.id, 64, 64, fg, acc, Rgb.BLACK)
            for (r in regions) {
                assertTrue(shape.id, r.x + (r.w ?: 64) <= 64 && r.y + (r.h ?: 64) <= 64)
            }
            val bg = ClockShapes.backgroundResource(shape.id, 64, 64, fg, acc, Rgb.BLACK)
            if (shape.id in setOf("hw_minimal", "hw_seconds", "hw_date_time", "hw_stacked")) assertNull(bg) else assertNotNull(shape.id, bg)
            val frames = Commands.multiRegionHwClockFrames(regions, 64, 64, programId = 2, showNow = false, backgroundResource = bg)
            assertTrue(frames.isNotEmpty())
            assertTrue(ClockShapes.preview(shape.id, fg, acc).pixels.any { it != 0 })
        }
    }

    @Test
    fun ystp01StillsKeepTheirPixels() {
        val c = PixelCanvas()
        c.fillRect(0, 0, 31, 63, 0x3DD6F5)
        val (_, _, frames) = ImageCodec.decodeYstp01(ImageCodec.encodeYstp01(listOf(c.toRgb()), 64, 64))
        assertArrayEquals(c.toRgb(), frames[0])
    }

    @Test
    fun catalogFallbackNamesMatchPython() {
        assertEquals("Deep Focus", Catalog.prettyName("09_mode_deep_focus.gif"))
        assertEquals("My Cat", Catalog.prettyName("my_cat.gif"))
    }
}
