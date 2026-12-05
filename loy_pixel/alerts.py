"""
Temporary pixel alert GIFs for `POST /api/notify` (local webhooks): success, error, warning, info.
"""

from __future__ import annotations

import io
import math
from typing import Dict, List, Tuple

from PIL import Image, ImageDraw

from loy_pixel.pixel_design import (
    draw_pixel_circle,
    draw_pixel_line,
    draw_text_3x5,
    draw_text_5x7,
    led_palette,
)

RGB = Tuple[int, int, int]


def draw_bitmap_str(img: Image.Image, text: str, y: int, color: RGB, *, center: bool = True, x: int = 2) -> None:
    draw_text_5x7(img, text, y, color, center=center, x=x, max_chars=10)


def _frames_to_gif(frames: List[Image.Image], duration_ms: int = 100) -> bytes:
    pal = [f.convert("P", palette=Image.Palette.ADAPTIVE, colors=48, dither=Image.Dither.NONE) for f in frames]
    buf = io.BytesIO()
    pal[0].save(
        buf, format="GIF", save_all=True, append_images=pal[1:],
        duration=duration_ms, loop=0, disposal=2, optimize=True,
    )
    return buf.getvalue()


_PAL = led_palette("dark")


STYLE_THEMES: Dict[str, Tuple[RGB, RGB]] = {
    "success": (_PAL["green"], (22, 68, 50)),
    "error":   (_PAL["red"], (82, 24, 22)),
    "warning": (_PAL["amber"], (82, 58, 24)),
    "meeting": (_PAL["red"], (82, 24, 22)),
    "water":   (_PAL["blue"], (22, 52, 76)),
    "info":    (_PAL["blue"], (22, 52, 76)),
}


def render_notification_gif(
    title: str = "ALERT",
    subtitle: str = "",
    style: str = "info",
    size: int = 64,
) -> bytes:
    """Generate a calm, crisp 10-frame animated 64x64 alert GIF for `POST /api/notify`."""
    return _frames_to_gif(render_notification_frames(title, subtitle, style, size), duration_ms=110)


def render_notification_frames(
    title: str = "ALERT",
    subtitle: str = "",
    style: str = "info",
    size: int = 64,
) -> List[Image.Image]:
    """The RGB frames of render_notification_gif() using Track 01 borderless calm LED grammar."""
    fg, dim = STYLE_THEMES.get(style, STYLE_THEMES["info"])
    primary_txt = _PAL["fg"]
    muted_txt = _PAL["muted"]
    frames: List[Image.Image] = []
    n = 10
    for f in range(n):
        img = Image.new("RGB", (size, size), (0, 0, 0))
        d = ImageDraw.Draw(img)
        pulse = 0.5 + 0.5 * math.sin(2 * math.pi * (f / n))
        ring_col = tuple(min(255, int(dim[i] + (fg[i] - dim[i]) * (0.45 + 0.55 * pulse))) for i in range(3))
        cx, cy = size // 2, 21

        if style == "success":
            draw_pixel_circle(img, cx, cy, 15, ring_col, ring_width=2)
            draw_pixel_line(img, cx - 7, cy, cx - 2, cy + 5, fg, width=3)
            draw_pixel_line(img, cx - 2, cy + 5, cx + 8, cy - 5, fg, width=3)
        elif style == "error":
            draw_pixel_circle(img, cx, cy, 15, ring_col, ring_width=2)
            draw_pixel_line(img, cx - 6, cy - 6, cx + 6, cy + 6, fg, width=3)
            draw_pixel_line(img, cx + 6, cy - 6, cx - 6, cy + 6, fg, width=3)
        elif style == "warning":
            # 8-ray calm attention spark (matches Track 01 Agent Attention)
            r_in = 6
            r_out = 13 + int(round(pulse * 2))
            for k in range(8):
                ang = k * math.pi / 4.0
                x0, y0 = round(cx + r_in * math.cos(ang)), round(cy + r_in * math.sin(ang))
                x1, y1 = round(cx + r_out * math.cos(ang)), round(cy + r_out * math.sin(ang))
                draw_pixel_line(img, x0, y0, x1, y1, fg if k % 2 == 0 else ring_col, width=2)
        elif style == "meeting":
            # Live broadcast dot + subtle pulsing ring
            draw_pixel_circle(img, cx, cy, 7, fg)
            draw_pixel_circle(img, cx, cy, 12 + int(round(pulse * 2)), ring_col, ring_width=1)
        elif style == "water":
            dy = (f % 4)
            d.polygon([(cx, cy - 11 + dy), (cx - 7, cy + 1 + dy), (cx + 7, cy + 1 + dy)], fill=fg)
            d.ellipse([cx - 7, cy - 3 + dy, cx + 7, cy + 8 + dy], fill=fg)
        else:
            r = 10 + int(round(pulse * 2))
            draw_pixel_circle(img, cx, cy, r, ring_col, ring_width=2)
            draw_pixel_circle(img, cx, cy, 3, primary_txt)

        t_clean = str(title or "").strip().upper()
        s_clean = str(subtitle or "").strip().upper()
        if s_clean:
            if len(t_clean) <= 9:
                draw_text_5x7(img, t_clean, 41, primary_txt if style != "success" else muted_txt, center=True, max_chars=9)
            else:
                draw_text_3x5(img, t_clean[:14], 42, primary_txt, center=True)
            if len(s_clean) <= 9:
                draw_text_5x7(img, s_clean, 52, fg, center=True, max_chars=9)
            else:
                draw_text_3x5(img, s_clean[:14], 53, fg, center=True)
        else:
            if len(t_clean) <= 9:
                draw_text_5x7(img, t_clean, 46, primary_txt, center=True, max_chars=9)
            else:
                draw_text_3x5(img, t_clean[:14], 47, primary_txt, center=True)
        frames.append(img)
    return frames

