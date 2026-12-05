"""
Generate the LOY Pixel icon set from code (no external art): a rounded dark tile with a
pixel-art "P" whose pixels fade from pink to cyan, like an LED matrix.

    python tools/generate_app_icon.py

Writes loy_pixel/static/{favicon,icon-192,icon-512}.png, assets/app_icon.ico and, on macOS,
assets/app_icon.icns (via iconutil).
"""
from __future__ import annotations

import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent

# 12x12 glyph, 1 = lit pixel
GLYPH = [
    "000000000000",
    "011111110000",
    "011111111100",
    "011000001110",
    "011000000110",
    "011000001110",
    "011111111100",
    "011111110000",
    "011000000000",
    "011000000000",
    "011000000000",
    "000000000000",
]
PINK = (255, 79, 154)
CYAN = (61, 214, 245)


def _mix(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def render(size: int) -> Image.Image:
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    pad = round(size * 0.04)
    d.rounded_rectangle((pad, pad, size - pad - 1, size - pad - 1), radius=round(size * 0.22), fill=(12, 14, 20, 255))
    grid = len(GLYPH)
    inner = size - 2 * round(size * 0.16)
    cell = inner / grid
    off = (size - inner) / 2
    dot = max(1.0, cell * 0.78)
    for y, row in enumerate(GLYPH):
        for x, ch in enumerate(row):
            cx, cy = off + x * cell + cell / 2, off + y * cell + cell / 2
            if ch == "1":
                col = _mix(PINK, CYAN, (x + y) / (2 * (grid - 1)))
                d.rounded_rectangle((cx - dot / 2, cy - dot / 2, cx + dot / 2, cy + dot / 2), radius=dot * 0.25, fill=col + (255,))
            elif size >= 128:
                d.rounded_rectangle((cx - dot / 2, cy - dot / 2, cx + dot / 2, cy + dot / 2), radius=dot * 0.25, fill=(28, 32, 42, 255))
    return img


def main() -> None:
    static = ROOT / "loy_pixel" / "static"
    assets = ROOT / "assets"
    assets.mkdir(exist_ok=True)
    render(64).save(static / "favicon.png")
    render(192).save(static / "icon-192.png")
    render(512).save(static / "icon-512.png")
    render(256).save(assets / "app_icon.ico", sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
    render(1024).save(assets / "app_icon.png")
    if sys.platform == "darwin" and shutil.which("iconutil"):
        with tempfile.TemporaryDirectory() as tmp:
            iconset = Path(tmp) / "app_icon.iconset"
            iconset.mkdir()
            for s in (16, 32, 128, 256, 512):
                render(s).save(iconset / f"icon_{s}x{s}.png")
                render(s * 2).save(iconset / f"icon_{s}x{s}@2x.png")
            subprocess.run(["iconutil", "-c", "icns", str(iconset), "-o", str(assets / "app_icon.icns")], check=True)
    print("Icons written to", static, "and", assets)


if __name__ == "__main__":
    main()
