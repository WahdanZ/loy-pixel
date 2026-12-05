package io.github.wahdanz.loypixel.render

import io.github.wahdanz.loypixel.protocol.ClockRegion
import io.github.wahdanz.loypixel.protocol.ImageCodec
import io.github.wahdanz.loypixel.protocol.Rgb
import java.util.Calendar

/**
 * Hardware RTC clocks (port of loy_pixel/clock_render.py): each shape is a set of text regions the
 * panel ticks itself from its real-time clock, over an optional YSTP01 bezel picture drawn here.
 * Once uploaded the clock keeps running with the phone gone.
 */
object ClockShapes {
    data class Shape(val id: String, val label: String)

    val ALL = listOf(
        Shape("hw_minimal", "Minimal"),
        Shape("hw_seconds", "With seconds"),
        Shape("hw_date_time", "Date and time"),
        Shape("hw_stacked", "Stacked"),
        Shape("hw_neon_ring", "Neon ring"),
        Shape("hw_flip_cards", "Flip cards"),
        Shape("hw_cyber_frame", "Cyber frame"),
        Shape("hw_retro_hud", "Retro HUD"),
        Shape("hw_matrix_terminal", "Terminal"),
        Shape("hw_galaxy_stars", "Galaxy"),
        Shape("hw_arcade_cabinet", "Arcade"),
        Shape("hw_heart_bezel", "Heartbeat"),
    )

    private fun c(r: Int, g: Int, b: Int) = PixelCanvas.rgb(r, g, b)
    private fun Rgb.i() = PixelCanvas.rgb(r, g, b)
    private fun dim(x: Rgb) = c(maxOf(20, x.r / 3), maxOf(20, x.g / 3), maxOf(20, x.b / 3))

    /** The bezel picture behind the regions, or null for plain shapes. */
    fun background(shape: String, w: Int, h: Int, fg: Rgb, accent: Rgb, bg: Rgb): PixelCanvas? {
        val img = PixelCanvas(w, h, bg.i())
        when (shape) {
            "hw_neon_ring" -> {
                val cx = w / 2
                val cy = h / 2
                val r = minOf(w, h) / 2 - 2
                img.ellipse(cx - r, cy - r, cx + r, cy + r, accent.i(), width = 2)
                img.ellipse(cx - r + 3, cy - r + 3, cx + r - 3, cy + r - 3, dim(fg))
            }
            "hw_flip_cards" -> {
                val mid = w / 2
                img.roundRect(2, 8, mid - 2, h - 10, 4, dim(fg), c(18, 24, 40))
                img.roundRect(mid + 2, 8, w - 3, h - 10, 4, dim(fg), c(18, 24, 40))
                val hy = (8 + h - 10) / 2
                img.line(2, hy, w - 3, hy, bg.i())
            }
            "hw_cyber_frame" -> {
                val b = maxOf(6, w / 6)
                corners(img, w, h, b, accent.i(), 2)
                img.rect(4, 4, w - 5, h - 5, dim(fg))
            }
            "hw_retro_hud" -> {
                val hud = c(20, 220, 110)
                val hudDim = c(8, 70, 35)
                img.rect(2, 6, w - 3, h - 3, hudDim)
                img.line(4, 4, w - 5, 4, hud)
                var tx = 6
                while (tx < w - 5) { img.line(tx, 2, tx, 5, if (tx % 12 == 0) hud else hudDim); tx += 6 }
                for ((x0, y0, x1) in listOf(Triple(1, 7, 9), Triple(w - 10, 7, w - 2), Triple(1, h - 2, 9), Triple(w - 10, h - 2, w - 2))) {
                    img.line(x0, y0, x1, y0, hud, 2)
                }
                img.line(6, h / 2 + 5, w - 7, h / 2 + 5, hudDim)
            }
            "hw_matrix_terminal" -> {
                img.roundRect(2, 2, w - 3, h - 3, 4, c(25, 120, 65), c(4, 10, 8))
                img.line(3, 11, w - 4, 11, c(25, 120, 65))
                img.fillRect(6, 5, 8, 7, c(255, 75, 85))
                img.fillRect(11, 5, 13, 7, c(255, 200, 50))
                img.fillRect(16, 5, 18, 7, c(40, 220, 110))
                img.line(23, 6, w - 8, 6, c(18, 65, 38))
            }
            "hw_galaxy_stars" -> {
                img.clear(c(2, 4, 14))
                val stars = listOf(6 to 7, 16 to 5, 29 to 9, 42 to 6, 8 to 22, 56 to 20, 5 to 44, 14 to 55, 34 to 58, 52 to 54, 58 to 38, 22 to 49)
                stars.forEachIndexed { i, (sx, sy) -> img.set(sx, sy, if (i % 3 == 0) c(255, 250, 200) else c(130, 175, 255)) }
                img.ellipse(w - 16, 4, w - 5, 15, c(255, 225, 110), filled = true)
                img.ellipse(w - 13, 3, w - 3, 13, c(2, 4, 14), filled = true)
            }
            "hw_arcade_cabinet" -> {
                img.rect(1, 1, w - 2, h - 2, c(255, 200, 30), 2)
                img.rect(4, 4, w - 5, h - 5, c(5, 217, 232))
                for ((cx0, cy0) in listOf(2 to 2, w - 8 to 2, 2 to h - 8, w - 8 to h - 8)) {
                    for (dy in 0 until 6 step 2) for (dx in 0 until 6 step 2) {
                        if (((dx + dy) / 2) % 2 == 0) img.fillRect(cx0 + dx, cy0 + dy, cx0 + dx + 1, cy0 + dy + 1, c(255, 42, 109))
                    }
                }
                img.line(6, h - 20, w - 7, h - 20, c(255, 42, 109))
            }
            "hw_heart_bezel" -> {
                val heart = listOf(1 to 0, 3 to 0, 0 to 1, 1 to 1, 2 to 1, 3 to 1, 4 to 1, 1 to 2, 2 to 2, 3 to 2, 2 to 3)
                for ((hx, hy) in listOf(4 to 4, w - 10 to 4, 4 to h - 9, w - 10 to h - 9)) heart.forEach { (dx, dy) -> img.set(hx + dx, hy + dy, accent.i()) }
                val my = h / 2 + 4
                img.polyline(listOf(4 to my, 18 to my, 22 to my - 5, 26 to my + 6, 30 to my - 8, 34 to my + 4, 38 to my, w - 5 to my), dim(accent))
            }
            else -> return null
        }
        return img
    }

    private fun corners(img: PixelCanvas, w: Int, h: Int, b: Int, color: Int, width: Int) {
        img.polyline(listOf(1 to b, 1 to 1, b to 1), color, width)
        img.polyline(listOf(w - 1 - b to 1, w - 2 to 1, w - 2 to b), color, width)
        img.polyline(listOf(1 to h - 1 - b, 1 to h - 2, b to h - 2), color, width)
        img.polyline(listOf(w - 1 - b to h - 2, w - 2 to h - 2, w - 2 to h - 1 - b), color, width)
    }

    /** Text regions (same layouts as _build_hw_clock_regions). */
    fun regions(shape: String, w: Int, h: Int, fg: Rgb, accent: Rgb, bg: Rgb): List<ClockRegion> = when (shape) {
        "hw_minimal" -> listOf(ClockRegion("{hh}:{mm}", 0, 0, w, h, fg, bg, if (w >= 64) 24 else 16))
        "hw_seconds" -> listOf(
            ClockRegion("{hh}:{mm}", 0, 4, w, h / 2, fg, bg, if (w >= 64) 20 else 12),
            ClockRegion("{ss}", 0, h / 2, w, h / 2 - 4, accent, bg, if (w >= 64) 16 else 12),
        )
        "hw_date_time" -> listOf(
            ClockRegion("{MM}/{DD}", 0, 4, w, h / 3, accent, bg, 12),
            ClockRegion("{hh}:{mm}:{ss}", 0, h / 3, w, (h * 2) / 3 - 4, fg, bg, 16),
        )
        "hw_stacked" -> listOf(
            ClockRegion("{hh}", 0, 0, w, h / 2, fg, bg, if (w >= 64) 24 else 16),
            ClockRegion("{mm}", 0, h / 2, w, h / 2, accent, bg, if (w >= 64) 24 else 16),
        )
        "hw_neon_ring" -> listOf(
            ClockRegion("{hh}:{mm}", 6, h / 4, w - 12, h / 3, fg, bg, 16),
            ClockRegion("{MM}/{DD}", 10, (h * 7) / 12, w - 20, h / 4, accent, bg, 12),
        )
        "hw_flip_cards" -> {
            val mid = w / 2
            listOf(
                ClockRegion("{hh}", 3, 10, mid - 6, h - 22, fg, Rgb(18, 24, 40), if (w >= 64) 20 else 12),
                ClockRegion("{mm}", mid + 3, 10, mid - 6, h - 22, accent, Rgb(18, 24, 40), if (w >= 64) 20 else 12),
            )
        }
        "hw_cyber_frame" -> listOf(
            ClockRegion("{hh}:{mm}:{ss}", 6, 12, w - 12, h / 2 - 4, fg, bg, 16),
            ClockRegion("{YYYY}-{MM}-{DD}", 6, h / 2 + 6, w - 12, h / 3, accent, bg, 12),
        )
        "hw_retro_hud" -> listOf(
            ClockRegion("{hh}:{mm}:{ss}", 4, 13, w - 8, 22, Rgb(50, 255, 130), bg, 16),
            ClockRegion("{YYYY}-{MM}-{DD}", 4, 40, w - 8, 18, Rgb(20, 200, 100), bg, 12),
        )
        "hw_matrix_terminal" -> listOf(
            ClockRegion("{hh}:{mm}:{ss}", 5, 17, w - 10, 22, Rgb(60, 255, 140), Rgb(4, 10, 8), 16),
            ClockRegion("{MM}/{DD}", 5, 41, w - 10, 16, Rgb(5, 217, 232), Rgb(4, 10, 8), 12),
        )
        "hw_galaxy_stars" -> listOf(
            ClockRegion("{hh}:{mm}", 4, 17, w - 8, 22, Rgb(255, 235, 150), Rgb(2, 4, 14), 16),
            ClockRegion("{MM}/{DD}", 8, 41, w - 16, 14, Rgb(155, 190, 255), Rgb(2, 4, 14), 12),
        )
        "hw_arcade_cabinet" -> listOf(
            ClockRegion("{hh}:{mm}", 6, 14, w - 12, 24, Rgb(255, 215, 45), bg, 16),
            ClockRegion("{ss}s", 8, 45, w - 16, 13, Rgb(5, 230, 255), bg, 12),
        )
        "hw_heart_bezel" -> listOf(
            ClockRegion("{hh}:{mm}", 6, 11, w - 12, 20, fg, bg, 16),
            ClockRegion("{MM}/{DD}", 10, 42, w - 20, 15, accent, bg, 12),
        )
        else -> listOf(ClockRegion("{hh}:{mm}", 0, 0, w, h, fg, bg, 16))
    }

    /** YSTP01 bezel resource for the program, or null. */
    fun backgroundResource(shape: String, w: Int, h: Int, fg: Rgb, accent: Rgb, bg: Rgb): ByteArray? =
        background(shape, w, h, fg, accent, bg)?.let { ImageCodec.encodeYstp01(listOf(it.toRgb()), w, h) }

    /** Phone-side preview (the panel draws the digits with its own font; this is an approximation). */
    fun preview(shape: String, fg: Rgb, accent: Rgb, now: Calendar = Calendar.getInstance(), w: Int = 64, h: Int = 64): PixelCanvas {
        val bg = Rgb.BLACK
        val img = background(shape, w, h, fg, accent, bg) ?: PixelCanvas(w, h)
        for (r in regions(shape, w, h, fg, accent, bg)) {
            val txt = r.template
                .replace("{YYYY}", "%04d".format(now.get(Calendar.YEAR)))
                .replace("{YY}", "%02d".format(now.get(Calendar.YEAR) % 100))
                .replace("{MM}", "%02d".format(now.get(Calendar.MONTH) + 1))
                .replace("{DD}", "%02d".format(now.get(Calendar.DAY_OF_MONTH)))
                .replace("{hh}", "%02d".format(now.get(Calendar.HOUR_OF_DAY)))
                .replace("{mm}", "%02d".format(now.get(Calendar.MINUTE)))
                .replace("{ss}", "%02d".format(now.get(Calendar.SECOND)))
            val rw = r.w ?: w
            val rh = r.h ?: h
            val font = PixelFont.FONT_3X5
            val scale = if (r.fontSize >= 16 && txt.length * 8 <= rw + 2) 2 else 1
            val tw = font.textWidth(txt, scale)
            font.draw(img, txt, r.x + maxOf(0, (rw - tw) / 2), r.y + maxOf(0, (rh - 5 * scale) / 2), (r.color ?: fg).let { PixelCanvas.rgb(it.r, it.g, it.b) }, scale)
        }
        return img
    }
}
