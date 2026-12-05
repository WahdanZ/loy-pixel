"""
Opt-in, keyless Open-Meteo weather + an animated 64x64 weather background for the panel's own
hardware RTC clock. Only the city name you type is sent (to open-meteo.com); nothing else.
"""

from __future__ import annotations

import json
import math
import ssl
import urllib.parse
import urllib.request
from typing import Any, Dict, List, Tuple

from PIL import Image, ImageDraw

from loy_pixel.alerts import _PAL, _frames_to_gif
from loy_pixel.pixel_design import (
    draw_pixel_circle,
    draw_pixel_line,
    draw_text_3x5,
)

RGB = Tuple[int, int, int]


def _build_ssl_context() -> ssl.SSLContext:
    """Use OS native trust store (macOS Keychain / Windows Cert Store, including corporate CAs) or bundled certifi."""
    try:
        import truststore  # type: ignore

        return truststore.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    except Exception:
        pass
    try:
        import certifi  # type: ignore

        return ssl.create_default_context(cafile=certifi.where())
    except Exception:
        return ssl.create_default_context()


def fetch_open_meteo_weather(city: str) -> Dict[str, Any]:
    """Fetch current temperature & WMO weather code from keyless Open-Meteo API."""
    ctx = _build_ssl_context()
    q = urllib.parse.quote(city.strip() or "Berlin")
    geo_url = f"https://geocoding-api.open-meteo.com/v1/search?name={q}&count=1&language=en&format=json"
    with urllib.request.urlopen(geo_url, timeout=6, context=ctx) as r:
        geo = json.loads(r.read().decode("utf-8"))
    results = geo.get("results") or []
    if not results:
        raise ValueError(f"City not found: {city}")
    loc = results[0]
    lat, lon = loc["latitude"], loc["longitude"]
    name = loc.get("name", city)

    wx_url = f"https://api.open-meteo.com/v1/forecast?latitude={lat}&longitude={lon}&current=temperature_2m,weather_code,is_day"
    with urllib.request.urlopen(wx_url, timeout=6, context=ctx) as r:
        wx = json.loads(r.read().decode("utf-8"))
    cur = wx.get("current") or {}
    code = int(cur.get("weather_code", 0))
    temp_c = round(float(cur.get("temperature_2m", 20.0)))
    is_day = bool(cur.get("is_day", 1))
    kind = _wmo_to_kind(code, is_day)
    return {"city": name, "temp_c": temp_c, "weather_code": code, "kind": kind, "is_day": is_day}


def _wmo_to_kind(code: int, is_day: bool) -> str:
    if code == 0:
        return "clear_day" if is_day else "clear_night"
    if code in (1, 2, 3, 45, 48):
        return "cloudy"
    if code in (71, 73, 75, 77, 85, 86):
        return "snow"
    if code in (95, 96, 99):
        return "storm"
    return "rain"


def render_weather_clock_bg_gif(temp_c: int, kind: str = "clear_day", city: str = "", size: int = 64) -> bytes:
    """
    Render a calm, bold 12-frame 64x64 animated pixel weather scene in the lower half (y=29..63)
    matching the Track 01/02 Design Lab, leaving y=2..26 clean for autonomous RTC `{hh}:{mm}`.
    """
    frames: List[Image.Image] = []
    n = 12
    temp_str = f"{temp_c:+d}°" if temp_c < 0 else f"{temp_c}°"
    city_short = (city or "").strip()[:12].upper()

    for f in range(n):
        img = Image.new("RGB", (size, size), (0, 0, 0))
        d = ImageDraw.Draw(img)
        t = f / n

        # Subtle Track 01 horizon hairline between top RTC clock and lower weather zone
        d.line([(6, 26), (size - 7, 26)], fill=_PAL["track"])

        # Left side (x=6..28, y=30..50): crisp Track 01 weather icon
        icx, icy = 17, 40
        if kind == "clear_day":
            draw_pixel_circle(img, icx, icy, 6, _PAL["amber"])
            for k in range(8):
                ang = 2 * math.pi * (k / 8.0 + t * 0.25)
                x0, y0 = round(icx + 8 * math.cos(ang)), round(icy + 8 * math.sin(ang))
                x1, y1 = round(icx + 10 * math.cos(ang)), round(icy + 10 * math.sin(ang))
                draw_pixel_line(img, x0, y0, x1, y1, _PAL["amber"], width=1)
        elif kind == "clear_night":
            draw_pixel_circle(img, icx, icy, 7, _PAL["amber"])
            draw_pixel_circle(img, icx + 4, icy - 2, 6, (0, 0, 0))
            if f % 2 == 0:
                img.putpixel((icx - 9, icy - 6), _PAL["fg_secondary"])
                img.putpixel((icx + 8, icy + 6), _PAL["fg"])
        elif kind == "cloudy":
            dx = int(round(math.sin(2 * math.pi * t) * 1.5))
            draw_pixel_circle(img, icx - 2 + dx, icy - 4, 6, _PAL["amber"])
            draw_pixel_circle(img, icx + 2 + dx, icy + 1, 6, _PAL["fg"])
            draw_pixel_circle(img, icx - 6 + dx, icy + 3, 5, _PAL["fg"])
            d.rectangle([icx - 10 + dx, icy + 3, icx + 8 + dx, icy + 7], fill=_PAL["fg"])
        elif kind == "snow":
            draw_pixel_circle(img, icx, icy - 4, 6, _PAL["fg_secondary"])
            d.rectangle([icx - 8, icy - 3, icx + 8, icy + 1], fill=_PAL["fg_secondary"])
            for k, sx in enumerate((icx - 6, icx, icx + 6)):
                sy = icy + 3 + ((f * 2 + k * 3) % 8)
                if sy < 52:
                    d.rectangle([sx, sy, sx + 1, sy + 1], fill=_PAL["fg"])
        elif kind == "storm":
            draw_pixel_circle(img, icx, icy - 4, 6, _PAL["muted"])
            d.rectangle([icx - 8, icy - 3, icx + 8, icy + 1], fill=_PAL["muted"])
            if f % 3 == 0:
                draw_pixel_line(img, icx + 1, icy + 1, icx - 2, icy + 6, _PAL["amber"], width=2)
                draw_pixel_line(img, icx - 2, icy + 6, icx + 2, icy + 10, _PAL["amber"], width=2)
        else:  # rain
            draw_pixel_circle(img, icx, icy - 4, 6, _PAL["fg_secondary"])
            d.rectangle([icx - 8, icy - 3, icx + 8, icy + 1], fill=_PAL["fg_secondary"])
            for k, rx in enumerate((icx - 5, icx, icx + 5)):
                ry = icy + 3 + ((f * 2 + k * 3) % 8)
                if ry < 50:
                    draw_pixel_line(img, rx, ry, rx - 1, min(51, ry + 2), _PAL["blue"], width=1)

        # Right side (x=31..61): bold 3x5 scale=3 (9x15px) or scale=2 temperature
        scale = 3 if len(temp_str) <= 3 else 2
        ty = 32 if scale == 3 else 35
        draw_text_3x5(img, temp_str, ty, _PAL["fg"], scale=scale, center=False, x=32)

        # Bottom centered city caption in calm Track 01 muted/blue
        if city_short:
            draw_text_3x5(img, city_short, 55, _PAL["muted"], scale=1, center=True)

        frames.append(img)
    return _frames_to_gif(frames, duration_ms=120)

