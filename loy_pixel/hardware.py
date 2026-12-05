"""
Hardware compatibility database and capability summary.

Every entry states HOW we know: `verified` means a LOY Pixel / LOY Studio maintainer ran it on that
exact panel; `reported` means a third-party project reports it on its own hardware; `static` means
it is only known from reading the vendor app. Nothing is promoted without a hardware run.
See docs/hardware/compatibility.md for the human-readable matrix.
"""
from __future__ import annotations

from typing import Any, Dict, List

from loy_pixel.protocol import capabilities_from_dev_info

VERIFIED = "verified"
REPORTED = "reported"
STATIC = "static"
BROKEN = "broken"

#: Features per firmware family. Keys are matched against the dev_info model / version strings.
COMPATIBILITY_DB: List[Dict[str, Any]] = [
    {
        "id": "exyc-a-2.8.7",
        "match_model": "EXYC-A",
        "match_version": "V2.8.7",
        "name": "LOY 64x64 desk display (EXYC-A, firmware V2.8.7)",
        "resolution": "64x64",
        "status": VERIFIED,
        "features": {
            "connect_handshake": VERIFIED,
            "brightness": VERIFIED,
            "power": VERIFIED,
            "rtc_sync": VERIFIED,
            "gif_upload": VERIFIED,
            "hardware_rtc_clock": VERIFIED,
            "slot_double_buffer": VERIFIED,
            "format_flash_repair": VERIFIED,
            "stop_and_wait_transfer": VERIFIED,
            "sliding_window_transfer": BROKEN,
            "on_device_schedule": BROKEN,
            "text_program": STATIC,
            "builtin_games": STATIC,
            "music_spectrum": STATIC,
            "brightness_schedule_on_display": STATIC,
            "power_schedule_on_display": STATIC,
            "program_key_query": REPORTED,
            "canvas_mode": REPORTED,
        },
        "notes": "Sliding-window transfers (swnd > 1) wedge the BLE receiver until a USB power cycle. "
                 "PERIOD_PRO on-device schedules showed the factory logo and broke Slot 2 switching.",
    },
    {
        "id": "exyc-a-2.8.8",
        "match_model": "EXYC-A",
        "match_version": "V2.8.8",
        "name": "LOY SPACE / LOY PLAY panel (EXYC-A, firmware V2.8.8)",
        "resolution": "64x64",
        "status": REPORTED,
        "features": {
            "gif_upload": REPORTED,
            "program_key_query": REPORTED,
            "play_queue_query": REPORTED,
        },
        "notes": "Reported by insanemal/popledder (Apache-2.0). Not tested by LOY Pixel maintainers.",
    },
    {
        "id": "loy-space-backpack",
        "match_model": "",
        "match_version": "",
        "name": "LOY SPACE LED backpacks (Nyan Gear, LOY Bags, Gelrova and other rebrands)",
        "resolution": "64x64 (some 32x32)",
        "status": REPORTED,
        "features": {
            "gif_upload": REPORTED,
            "brightness": REPORTED,
            "power": REPORTED,
            "canvas_mode": REPORTED,
        },
        "notes": "Same aa55ffff framing reported by samrodrigues/loy-space-protocol, stared/nyan-led-skills and "
                 "Dujonkev/loy-backpack. Some backpack firmwares use a different, legacy chunk layout "
                 "(196-byte chunks, bare finalize) that LOY Pixel does not implement.",
    },
]

#: Displays that look similar but speak a different protocol. LOY Pixel does not support them.
NOT_COMPATIBLE = [
    {"name": "iDotMatrix / \"iDot\" boards (IDM-*)", "reason": "Different GATT service and framing"},
    {"name": "iPixel Color / BK Light", "reason": "Different UUIDs and framing"},
    {"name": "Ulanzi / AWTRIX clocks", "reason": "Wi-Fi ESP32 firmware, no BLE YS protocol"},
]


def match_firmware(model: str, version: str) -> Dict[str, Any] | None:
    m, v = (model or "").upper(), (version or "").upper()
    for entry in COMPATIBILITY_DB:
        if entry["match_model"] and entry["match_model"] in m and entry["match_version"] and entry["match_version"] in v:
            return entry
    return None


def hardware_summary(device_info: Dict[str, Any], device_name: str, width: int, height: int, mode: str) -> Dict[str, Any]:
    """What the UI shows under "Display details": identity, matched DB entry and reported features."""
    info = device_info or {}
    entry = match_firmware(str(info.get("model", "")), str(info.get("version", "")))
    return {
        "simulated": mode == "mock",
        "model": info.get("model", ""),
        "firmware": info.get("version", ""),
        "resolution": f"{width}x{height}",
        "capabilities": capabilities_from_dev_info(info),
        "compatibility": {
            "id": entry["id"],
            "name": entry["name"],
            "status": entry["status"],
            "features": entry["features"],
            "notes": entry["notes"],
        } if entry else None,
        "high_speed_name": (device_name or "").endswith("L"),
    }
