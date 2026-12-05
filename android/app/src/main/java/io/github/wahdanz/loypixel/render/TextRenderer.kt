package io.github.wahdanz.loypixel.render

/**
 * Renders text into 64x64 frames on the phone with the 5x7 pixel font (crisp on the LED grid), for a
 * GIF upload. Scrolling text moves [step] pixels per frame from the right edge until it has left.
 */
object TextRenderer {
    data class Frames(val frames: List<PixelCanvas>, val delayMs: Int)

    fun render(
        text: String,
        fg: Int,
        bg: Int,
        scroll: Boolean,
        scale: Int = 2,
        speedMs: Int = 60,
        step: Int = 1,
        w: Int = 64,
        h: Int = 64,
        maxFrames: Int = 400,
    ): Frames {
        val font = PixelFont.FONT_5X7
        val clean = text.replace('\n', ' ').ifBlank { " " }
        if (!scroll) {
            // Static: wrap into lines that fit, centred; shrink to scale 1 when it does not fit.
            for (s in listOf(scale, 1).distinct()) {
                val lines = wrap(clean, font, s, w)
                val lineH = (font.glyphH + 2) * s
                if (lines.size * lineH - 2 * s <= h || s == 1) {
                    val c = PixelCanvas(w, h, bg)
                    var y = maxOf(0, (h - (lines.size * lineH - 2 * s)) / 2)
                    for (line in lines) {
                        font.drawCentered(c, line, y, fg, s)
                        y += lineH
                    }
                    return Frames(listOf(c), 1000)
                }
            }
        }
        val tw = font.textWidth(clean, scale)
        val y = (h - font.glyphH * scale) / 2
        val total = w + tw
        val count = minOf(maxFrames, maxOf(1, (total + step - 1) / step))
        val stepEff = if (count == maxFrames) (total + maxFrames - 1) / maxFrames else step
        val frames = (0 until count).map { i ->
            PixelCanvas(w, h, bg).also { font.draw(it, clean, w - i * stepEff, y, fg, scale) }
        }
        return Frames(frames, speedMs)
    }

    fun wrap(text: String, font: PixelFont.Font, scale: Int, width: Int): List<String> {
        val out = ArrayList<String>()
        var line = ""
        for (word in text.split(" ").filter { it.isNotEmpty() }) {
            val candidate = if (line.isEmpty()) word else "$line $word"
            if (font.textWidth(candidate, scale) <= width || line.isEmpty()) line = candidate else {
                out.add(line); line = word
            }
        }
        if (line.isNotEmpty()) out.add(line)
        return out.ifEmpty { listOf("") }
    }

    /** Characters the pixel font cannot draw (the UI suggests the display's own font for those). */
    fun unsupported(text: String): Set<Char> = text.filter { !PixelFont.FONT_5X7.supports(it) && it != '\n' }.toSet()
}
