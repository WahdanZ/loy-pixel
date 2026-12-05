"""
Build the website and launch-kit images from the app's own GIF pack and icon.

    .venv/bin/python launch/tools/make_images.py

Writes:
  site/assets/gifs/<name>.gif + <name>.png   hero demo GIFs and still posters (reduced motion)
  site/assets/og.png                         1200x630 Open Graph / Twitter card
  site/assets/favicon.png, icon-192.png, icon-512.png
  launch/assets/social-preview.png           1280x640 GitHub social preview
  launch/assets/demo-panel.gif               LED panel cycling through built-in GIFs

Text is drawn with a small 5x7 pixel font defined below, so no font files are needed.
Only Pillow is required. Reads loy_pixel/ (never writes there).
"""

from __future__ import annotations

import shutil
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageSequence

ROOT = Path(__file__).resolve().parents[2]
GIFS = ROOT / "loy_pixel" / "gifs"
STATIC = ROOT / "loy_pixel" / "static"
SITE = ROOT / "site" / "assets"
LAUNCH = ROOT / "launch" / "assets"

# Hero GIFs for the website (keep total under 600 KB).
SITE_GIFS = [
    "42_synthwave_highway.gif",
    "46_northern_lights.gif",
    "43_midnight_campfire.gif",
    "57_koi_pond.gif",
    "52_alien_wave.gif",
    "31_sleeping_cat.gif",
    "44_deep_sea_jellyfish.gif",
    "55_midnight_city.gif",
]
# GIFs cycled in launch/assets/demo-panel.gif
DEMO_GIFS = [
    "42_synthwave_highway.gif",
    "46_northern_lights.gif",
    "43_midnight_campfire.gif",
    "57_koi_pond.gif",
    "52_alien_wave.gif",
]
POSTER_GIF = "42_synthwave_highway.gif"

BG = (10, 12, 16)
BEZEL = (25, 29, 38)
BEZEL_EDGE = (44, 50, 64)
TEXT = (238, 241, 246)
TEXT_2 = (180, 186, 200)
PINK = (255, 79, 163)
CYAN = (45, 226, 230)

# ---------------------------------------------------------------- 5x7 pixel font
_FONT_ROWS = {
    "A": "01110 10001 10001 11111 10001 10001 10001",
    "B": "11110 10001 10001 11110 10001 10001 11110",
    "C": "01110 10001 10000 10000 10000 10001 01110",
    "D": "11110 10001 10001 10001 10001 10001 11110",
    "E": "11111 10000 10000 11110 10000 10000 11111",
    "F": "11111 10000 10000 11110 10000 10000 10000",
    "G": "01110 10001 10000 10111 10001 10001 01111",
    "H": "10001 10001 10001 11111 10001 10001 10001",
    "I": "01110 00100 00100 00100 00100 00100 01110",
    "J": "00111 00010 00010 00010 00010 10010 01100",
    "K": "10001 10010 10100 11000 10100 10010 10001",
    "L": "10000 10000 10000 10000 10000 10000 11111",
    "M": "10001 11011 10101 10101 10001 10001 10001",
    "N": "10001 10001 11001 10101 10011 10001 10001",
    "O": "01110 10001 10001 10001 10001 10001 01110",
    "P": "11110 10001 10001 11110 10000 10000 10000",
    "Q": "01110 10001 10001 10001 10101 10010 01101",
    "R": "11110 10001 10001 11110 10100 10010 10001",
    "S": "01111 10000 10000 01110 00001 00001 11110",
    "T": "11111 00100 00100 00100 00100 00100 00100",
    "U": "10001 10001 10001 10001 10001 10001 01110",
    "V": "10001 10001 10001 10001 10001 01010 00100",
    "W": "10001 10001 10001 10101 10101 10101 01010",
    "X": "10001 10001 01010 00100 01010 10001 10001",
    "Y": "10001 10001 01010 00100 00100 00100 00100",
    "Z": "11111 00001 00010 00100 01000 10000 11111",
    "0": "01110 10001 10011 10101 11001 10001 01110",
    "1": "00100 01100 00100 00100 00100 00100 01110",
    "2": "01110 10001 00001 00010 00100 01000 11111",
    "3": "11111 00010 00100 00010 00001 10001 01110",
    "4": "00010 00110 01010 10010 11111 00010 00010",
    "5": "11111 10000 11110 00001 00001 10001 01110",
    "6": "00110 01000 10000 11110 10001 10001 01110",
    "7": "11111 00001 00010 00100 01000 01000 01000",
    "8": "01110 10001 10001 01110 10001 10001 01110",
    "9": "01110 10001 10001 01111 00001 00010 01100",
    ".": "0 0 0 0 0 1 1",
    ",": "00 00 00 00 01 01 10",
    ":": "0 1 1 0 1 1 0",
    "-": "1111 0000 0000 1111 0000 0000 0000",  # replaced below (centred)
    "/": "001 001 010 010 010 100 100",
    "·": "0 0 0 1 0 0 0",
    "×": "00000 10001 01010 00100 01010 10001 00000",
    " ": "000 000 000 000 000 000 000",
}
_FONT_ROWS["-"] = "0000 0000 0000 1111 0000 0000 0000"
FONT = {ch: [row for row in rows.split()] for ch, rows in _FONT_ROWS.items()}


def text_width(text: str, scale: int) -> int:
    cols = sum(len(FONT[c][0]) + 1 for c in text) - 1
    return cols * scale


def draw_pixel_text(img: Image.Image, xy, text: str, scale: int, color=TEXT, gradient=None, dot=False):
    """Draw text with the 5x7 font. gradient=(c1, c2) runs left to right across the text.
    dot=True draws each font pixel as a rounded LED with a small gap."""
    d = ImageDraw.Draw(img)
    x0, y0 = xy
    total = max(1, text_width(text, scale))
    x = x0
    for ch in text:
        glyph = FONT[ch]
        w = len(glyph[0])
        for ry, row in enumerate(glyph):
            for rx, bit in enumerate(row):
                if bit != "1":
                    continue
                px, py = x + rx * scale, y0 + ry * scale
                if gradient:
                    t = (px - x0) / total
                    c = tuple(int(gradient[0][i] + (gradient[1][i] - gradient[0][i]) * t) for i in range(3))
                else:
                    c = color
                if dot:
                    gap = max(1, scale // 7)
                    d.rounded_rectangle([px + gap, py + gap, px + scale - gap - 1, py + scale - gap - 1],
                                        radius=max(1, scale // 4), fill=c)
                else:
                    d.rectangle([px, py, px + scale - 1, py + scale - 1], fill=c)
        x += (w + 1) * scale
    return x


# ---------------------------------------------------------------- LED helpers
def gif_frames(name: str):
    im = Image.open(GIFS / name)
    frames, durs = [], []
    for f in ImageSequence.Iterator(im):
        frames.append(f.convert("RGB"))
        durs.append(int(f.info.get("duration", 100)) or 100)
    return frames, durs


def led_grid_mask(px: int, cells: int = 64, gap: int = 1, dim: int = 40) -> Image.Image:
    """Multiply mask that darkens the gaps between LEDs (px = pixels per LED)."""
    size = px * cells
    m = Image.new("RGB", (size, size), (255, 255, 255))
    d = ImageDraw.Draw(m)
    for i in range(cells):
        for g in range(gap):
            v = px * i + px - 1 - g
            d.line([(v, 0), (v, size)], fill=(dim, dim, dim))
            d.line([(0, v), (size, v)], fill=(dim, dim, dim))
    return m


def led_frame(frame: Image.Image, px: int, mask: Image.Image) -> Image.Image:
    big = frame.resize((64 * px, 64 * px), Image.NEAREST)
    return ImageChops.multiply(big, mask)


def bezel(canvas: Image.Image, box, radius: int, inner_pad: int):
    """Draw a dark panel bezel at box=(x0, y0, x1, y1); return the screen origin."""
    d = ImageDraw.Draw(canvas)
    x0, y0, x1, y1 = box
    d.rounded_rectangle(box, radius=radius, fill=BEZEL, outline=BEZEL_EDGE, width=2)
    d.rounded_rectangle([x0 + inner_pad - 4, y0 + inner_pad - 4, x1 - inner_pad + 4, y1 - inner_pad + 4],
                        radius=max(2, radius // 3), fill=(0, 0, 0))
    return x0 + inner_pad, y0 + inner_pad


def glow(size, centers):
    """Soft colour glows on the background."""
    layer = Image.new("RGB", size, BG)
    d = ImageDraw.Draw(layer)
    for (cx, cy, r, c) in centers:
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=c)
    return layer.filter(ImageFilter.GaussianBlur(radius=max(size) // 9))


# ---------------------------------------------------------------- cards
def social_card(width: int, height: int) -> Image.Image:
    sx = width / 1200
    img = glow((width, height), [
        (int(140 * sx), int(80 * sx), int(260 * sx), (70, 18, 46)),
        (int(1060 * sx), int(560 * sx), int(300 * sx), (10, 56, 64)),
    ])
    # LED panel on the right
    px = 5 if width < 1250 else 5
    screen = 64 * px
    pad = 26
    bw = screen + pad * 2
    bx1 = width - int(64 * sx)
    bx0 = bx1 - bw
    by0 = (height - bw) // 2
    # glow behind the panel
    halo = Image.new("RGB", (width, height), (0, 0, 0))
    ImageDraw.Draw(halo).rounded_rectangle([bx0 + 10, by0 + 10, bx0 + bw - 10, by0 + bw - 10], radius=30, fill=(90, 30, 80))
    halo = halo.filter(ImageFilter.GaussianBlur(40))
    img = ImageChops.add(img, halo)
    ox, oy = bezel(img, (bx0, by0, bx0 + bw, by0 + bw), radius=28, inner_pad=pad)
    frames, _ = gif_frames(POSTER_GIF)
    img.paste(led_frame(frames[len(frames) // 2], px, led_grid_mask(px)), (ox, oy))

    # Left column
    left = int(72 * sx)
    icon = Image.open(STATIC / "icon-192.png").convert("RGBA").resize((88, 88), Image.LANCZOS)
    img.paste(icon, (left, int(70 * sx)), icon)
    draw_pixel_text(img, (left + 108, int(70 * sx) + 30), "OPEN SOURCE · MIT", 4, color=TEXT_2)

    y = int(214 * sx)
    draw_pixel_text(img, (left, y), "LOY PIXEL", 12, gradient=(PINK, CYAN), dot=True)
    y += 7 * 12 + 34
    draw_pixel_text(img, (left, y), "YOUR PIXELS. YOUR RULES.", 4, color=TEXT)
    y += 7 * 4 + 40
    for line in ("FREE, OFFLINE CONTROLLER", "FOR 64×64 BLUETOOTH LED", "PIXEL DISPLAYS"):
        draw_pixel_text(img, (left, y), line, 3, color=TEXT_2)
        y += 7 * 3 + 14
    draw_pixel_text(img, (left, height - int(70 * sx)), "MACOS · WINDOWS · LINUX · ANDROID BETA", 2, color=(139, 147, 167))
    return img


def demo_panel_gif(out: Path):
    px = 6
    screen = 64 * px  # 384
    pad = 28
    label_h = 34
    W = screen + pad * 2
    H = W + label_h
    mask = led_grid_mask(px)
    base = Image.new("RGB", (W, H), BG)
    ox, oy = bezel(base, (0, 0, W - 1, W - 1), radius=26, inner_pad=pad)
    draw_pixel_text(base, ((W - text_width("LOY PIXEL", 3)) // 2, W + 6), "LOY PIXEL", 3, gradient=(PINK, CYAN))
    frames_out, durs_out = [], []
    for name in DEMO_GIFS:
        frames, durs = gif_frames(name)
        # play each GIF for at least ~3 s
        loops = max(1, round(3000 / max(1, sum(durs))))
        for _ in range(loops):
            for f, d in zip(frames, durs):
                canvas = base.copy()
                canvas.paste(led_frame(f, px, mask), (ox, oy))
                frames_out.append(canvas)
                durs_out.append(max(40, d))
        # short blank between GIFs, like a slot switch
        blank = base.copy()
        frames_out.append(blank)
        durs_out.append(120)
    pal = [f.quantize(colors=128, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.NONE) for f in frames_out]
    pal[0].save(out, save_all=True, append_images=pal[1:], duration=durs_out, loop=0, optimize=True, disposal=1)


def main():
    (SITE / "gifs").mkdir(parents=True, exist_ok=True)
    LAUNCH.mkdir(parents=True, exist_ok=True)

    for name in SITE_GIFS:
        shutil.copyfile(GIFS / name, SITE / "gifs" / name)
        frames, _ = gif_frames(name)
        frames[len(frames) // 2].save(SITE / "gifs" / name.replace(".gif", ".png"), optimize=True)

    for icon in ("favicon.png", "icon-192.png", "icon-512.png"):
        shutil.copyfile(STATIC / icon, SITE / icon)

    social_card(1200, 630).save(SITE / "og.png", optimize=True)
    social_card(1280, 640).save(LAUNCH / "social-preview.png", optimize=True)
    demo_panel_gif(LAUNCH / "demo-panel.gif")

    for p in sorted([*SITE.rglob("*.*"), *LAUNCH.rglob("*.*")]):
        print(f"{p.relative_to(ROOT)}  {p.stat().st_size / 1024:.1f} KB")


if __name__ == "__main__":
    main()
