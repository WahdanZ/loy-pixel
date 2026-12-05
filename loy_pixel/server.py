#!/usr/bin/env python3
"""
LOY Pixel — local BLE gateway and web UI server for programmable LED pixel displays.

Binds to 127.0.0.1 by default. No cloud, no accounts, no analytics. Optional LAN access is
password-protected (see loy_pixel/lan_access.py). Talks to the panel through the clean-room
`loy_pixel.protocol` package (YS framing, YSTP01 images, stop-and-wait BLE transport).
"""

from __future__ import annotations

import argparse
import asyncio
import base64
import datetime
import functools
import hashlib
import io
import json
import logging
import os
import re
import shutil
import socket
import subprocess
import sys
import time
import urllib.parse
from collections import deque
from pathlib import Path
from typing import Any, Callable, Deque, Dict, List, Optional, Set

from aiohttp import WSMsgType, web
from PIL import Image, ImageDraw

from loy_pixel import __version__
from loy_pixel.protocol import (
    ALL_PROFILES,
    EXPERIMENTAL_PROFILES,
    BLE_NOTIFY_CHAR_UUID,
    BLE_SERVICE_UUID,
    BLE_WRITE_CHAR_UUID,
    BleTransport,
    MockTransport,
    build_gif_program_frames,
    build_image_program_frames,
    build_multi_region_hw_clock_frames,
    build_text_clock_program_frames,
    build_text_program_frames,
    cmd_delete_all,
    cmd_delete_programs,
    cmd_format_flash,
    cmd_dispatch_program,
    cmd_game_action,
    cmd_game_launch,
    cmd_get_dev_info_all,
    cmd_pgm_play,
    cmd_rt_draw_pixels,
    cmd_rt_draw_rect,
    cmd_set_ambient_light,
    cmd_set_ble_password,
    cmd_set_brightness,
    cmd_set_brightness_schedule,
    cmd_set_clock_mode,
    cmd_set_countdown,
    cmd_set_global_ani,
    cmd_set_mirror,
    cmd_set_music_spectrum,
    cmd_set_power,
    cmd_set_power_schedule,
    cmd_set_rotation,
    cmd_set_scoreboard,
    cmd_set_stopwatch,
    cmd_sync_time,
    encode_period_pro_tlv,
    encode_ystp01,
    pil_image_to_ystp01,
    recommend_profile,
)
from loy_pixel.alerts import render_notification_gif
from loy_pixel.catalog import CATEGORIES, gif_meta
from loy_pixel import config as settings_store
from loy_pixel.creative import (
    PROCEDURAL_EFFECTS,
    convert_video_to_gif,
    extract_palette,
    frames_to_gif_bytes,
    generate_avatar,
    generate_procedural,
    process_image_studio,
)
from loy_pixel.storage import atomic_write_json, read_json
from loy_pixel.weather import fetch_open_meteo_weather, render_weather_clock_bg_gif
from loy_pixel import updater
from loy_pixel.lan import _detect_lan_ip
from loy_pixel.clock_render import (
    _draw_centered_text,
    _render_custom_clock_frames,
    _frames_rgb_to_gif_bytes,
    _render_hw_clock_shape_pil,
    _render_hw_clock_shape_bg,
    _draw_preview_text,
    _build_hw_clock_regions,
)
from loy_pixel.work_schedule import (
    DAY_KEYS,
    DEFAULT_WORK_SCHEDULE,
    MAX_RULES,
    _normalize_rule,
    _load_work_schedule,
    _save_work_schedule,
    _hhmm_to_min,
    _match_schedule_rule,
    _rule_brief,
    _rule_device_programs,
)
from loy_pixel.web_gifs import _resize_gif_bytes, handle_gif_search, _fetch_public_https
from loy_pixel import lan_access
from loy_pixel.lan_access import WEBVIEW_LOOPBACK_KEY  # noqa: F401  (re-exported for desktop_app)
from loy_pixel.paths import (
    _resolve_gif,
    DISPLAY_STATE_FILE,
    GIFS_DIR,
    LAST_DEVICE_FILE,
    LIBRARY_FILE,
    NOW_PLAYING_FILE,
    STATIC_DIR,
    USER_GIFS_DIR,
)
from loy_pixel.pixel_design import FONT_3X5 as _FONT_3X5
from loy_pixel.hardware import hardware_summary

log = logging.getLogger("loy_pixel.server")

APP_VERSION = __version__

# ---------------------------------------------------------------------------
# Program slot map. The ONLY place slot numbers are defined (docs/hardware/slots.md).
#   1 <-> 2 : live double-buffer (upload the hidden slot, then switch atomically)
#   3       : RAM-only temporary alerts (webhooks) and the blank screen behind built-in games
#   4..8    : experimental on-device Flash schedule programs (TLV 0x16 PERIOD_PRO)
#   9       : RAM-only throughput benchmark scratch slot
# ---------------------------------------------------------------------------
LIVE_SLOTS = (1, 2)
ALERT_SLOT = 3
SCHEDULE_SLOTS = (4, 5, 6, 7, 8)
BENCHMARK_SLOT = 9
# Live Slots 1<->2 MUST stay Flash (data_save=0), automatic refreshes included.
# HARDWARE FINDING (EXYC-A V2.8.7): writing a RAM program (data_save=1) over a slot that holds a
# Flash program leaves a dead entry in the panel's program list. Because pgm_play(model=1, index)
# selects by LIST POSITION, every later switch then plays the wrong program (or nothing) until the
# panel's programs are wiped. RAM is only safe for the alert Slot 3, which is deleted before and
# after each alert. present_program() therefore has no RAM option.
MAX_DIM = 128
MAX_FRAMES = 120
# On-device Flash schedules (TLV 0x16) are OFF by default. HARDWARE FINDING (EXYC-A V2.8.7): after
# flashing two GIF programs with PERIOD_PRO and switching to sequence playback, the panel showed its
# factory logo during an active window, and Slot 2 switching stayed broken even after delete_all
# and a power cycle. Opt in with LOY_EXPERIMENTAL_DEVICE_SCHEDULE=1 only for protocol research.
DEVICE_SCHEDULE_ENABLED = os.environ.get("LOY_EXPERIMENTAL_DEVICE_SCHEDULE", "").strip() == "1"
DEVICE_SCHEDULE_DISABLED_MSG = (
    "On-device schedules are turned off: on tested display firmware they show the startup logo and "
    "disturb normal switching. Use the app schedule instead (it runs while LOY Pixel is open)."
)


def _load_smart_config() -> Dict[str, Any]:
    """Settings (kept under this name for the extracted helpers)."""
    return settings_store.load_settings()


class ControllerState:
    def __init__(self) -> None:
        self.transport: Optional[Any] = None
        self.mode: str = "disconnected"  # "ble" | "mock" | "disconnected"
        self.address: Optional[str] = None
        self.device_name: Optional[str] = None
        self.width: int = 64
        self.height: int = 64
        self.power_on: bool = True
        self.brightness: int = 12
        self.rotation: int = 0
        self.mirror: bool = False
        self.device_info: Dict[str, Any] = {}
        self.packet_log: Deque[Dict[str, Any]] = deque(maxlen=200)
        self.recent_sent: Deque[Dict[str, Any]] = deque(maxlen=12)
        self.now_playing: Dict[str, Any] = {
            "kind": "idle",
            "title": "Ready",
            "subtitle": "Pick a mode, clock, or artwork",
            "active_pin": "",
            "preview_url": "",
            "overlay_clock": False,
            "source": "",
            "ts": 0.0,
        }
        self._load_now_playing()
        self.lock = asyncio.Lock()
        self.ws_clients: Dict[web.WebSocketResponse, Dict[str, Any]] = {}
        self.lan_enabled: bool = False
        self.bound_port: int = 18420
        self.auto_reconnect: bool = False
        self.in_modal_mode: bool = False  # True when panel is in built-in Clock/Timer/Scoreboard/Game mode
        self.active_slot: int = LIVE_SLOTS[0]  # visible live slot (1 <-> 2 ping-pong)
        self.temp_alert_active: bool = False  # RAM Slot 3 alert currently on screen
        self.alert_brightness_changed: bool = False
        self.alert_powered_on: bool = False  # the alert turned the screen on; the restore turns it off again
        self.device_schedule_active: bool = False  # on-device Flash schedule currently driving the panel
        # Fingerprint of what the visible live slot holds, set only by present_program(content_key=...).
        # In memory only: after a restart or anything else touching the panel, the next refresh uploads.
        self.live_content_key: Optional[str] = None
        self.notify_restore_task: Optional[asyncio.Task] = None
        self.weather_cache: Optional[Dict[str, Any]] = None
        self.last_applied_rule_id: Optional[str] = None
        self.last_ble_address: Optional[str] = None
        self.last_ble_name: Optional[str] = None
        self._load_last_device()
        self._load_display_state()

    def _load_display_state(self) -> None:
        """Restore what the panel was showing, so the first upload after a restart never hits the visible slot."""
        d = read_json(DISPLAY_STATE_FILE, dict, validate=lambda x: isinstance(x, dict))
        slot = d.get("active_slot")
        if slot in LIVE_SLOTS:
            self.active_slot = slot
        self.in_modal_mode = bool(d.get("in_modal_mode", False))
        self.temp_alert_active = bool(d.get("temp_alert_active", False))
        self.alert_brightness_changed = bool(d.get("alert_brightness_changed", False))
        self.alert_powered_on = bool(d.get("alert_powered_on", False))
        self.device_schedule_active = bool(d.get("device_schedule_active", False))

    def save_display_state(self) -> None:
        try:
            atomic_write_json(DISPLAY_STATE_FILE, {
                "active_slot": self.active_slot,
                "in_modal_mode": self.in_modal_mode,
                "temp_alert_active": self.temp_alert_active,
                "alert_brightness_changed": self.alert_brightness_changed,
                "alert_powered_on": self.alert_powered_on,
                "device_schedule_active": self.device_schedule_active,
            })
        except OSError:
            log.exception("Could not save display state")

    def _load_last_device(self) -> None:
        if LAST_DEVICE_FILE.exists():
            try:
                d = json.loads(LAST_DEVICE_FILE.read_text(encoding="utf-8"))
                self.last_ble_address = d.get("address")
                self.last_ble_name = d.get("name")
            except Exception:
                pass

    def save_last_device(self, address: str, name: str) -> None:
        self.last_ble_address = address
        self.last_ble_name = name
        try:
            atomic_write_json(LAST_DEVICE_FILE, {"address": address, "name": name}, indent=None)
        except OSError:
            log.exception("Could not save last BLE device")

    async def broadcast(self, event: str, data: Any) -> None:
        if not self.ws_clients:
            return
        payload = json.dumps({"event": event, "data": data}, default=lambda o: getattr(o, "__dict__", str(o)))
        dead: List[web.WebSocketResponse] = []
        for ws in list(self.ws_clients.keys()):
            if ws.closed:
                dead.append(ws)
                continue
            try:
                await ws.send_str(payload)
            except Exception:
                dead.append(ws)
        for ws in dead:
            self.ws_clients.pop(ws, None)

    def broadcast_soon(self, event: str, data: Any) -> None:
        try:
            loop = asyncio.get_running_loop()
            loop.create_task(self.broadcast(event, data))
        except RuntimeError:
            pass

    def clients_list(self) -> List[Dict[str, Any]]:
        return list(self.ws_clients.values())

    def attach_logger(self, transport: Any) -> None:
        def _log(direction: str, raw: bytes, decoded: Optional[Dict[str, Any]]) -> None:
            entry = {
                "ts": round(time.time(), 3),
                "dir": direction,
                "len": len(raw),
                "hex": raw.hex(" "),
                "decoded": json.loads(json.dumps(decoded, default=lambda o: o.__dict__)) if decoded else None,
            }
            self.packet_log.appendleft(entry)
        transport.set_packet_logger(_log)
        transport.set_progress_callback(
            lambda prog: self.broadcast_soon("transfer_update", prog.to_dict())
        )

    def next_back_slot(self) -> int:
        """Hidden back-buffer slot (1 <-> 2). Only call while holding `self.lock`."""
        return LIVE_SLOTS[1] if self.active_slot == LIVE_SLOTS[0] else LIVE_SLOTS[0]

    def _load_now_playing(self) -> None:
        if NOW_PLAYING_FILE.exists():
            try:
                d = json.loads(NOW_PLAYING_FILE.read_text(encoding="utf-8"))
                if isinstance(d, dict) and d.get("title"):
                    self.now_playing.update(d)
            except Exception:
                pass

    def set_now_playing(
        self,
        kind: str,
        title: str,
        *,
        subtitle: str = "",
        active_pin: str = "",
        preview_url: str = "",
        overlay_clock: bool = False,
        source: str = "App",
        record: bool = True,
    ) -> None:
        self.now_playing = {
            "kind": kind,
            "title": title,
            "subtitle": subtitle,
            "active_pin": active_pin,
            "preview_url": preview_url,
            "overlay_clock": overlay_clock,
            "source": source,
            "ts": round(time.time(), 1),
        }
        try:
            atomic_write_json(NOW_PLAYING_FILE, self.now_playing, indent=None)
        except OSError:
            log.exception("Could not save now playing")
        if record:
            tstr = datetime.datetime.now().strftime("%H:%M:%S")
            self.recent_sent.appendleft({"time": tstr, "title": title, "source": source})
        self.broadcast_soon("status_update", self.status_dict())

    def status_dict(self) -> Dict[str, Any]:
        return {
            "connected": bool(self.transport and self.transport.is_connected),
            "app_version": APP_VERSION,
            "mode": self.mode,
            "address": self.address,
            "device_name": self.device_name,
            "width": self.width,
            "height": self.height,
            "power_on": self.power_on,
            "brightness": self.brightness,
            "rotation": self.rotation,
            "mirror": self.mirror,
            "device_info": self.device_info,
            "now_playing": self.now_playing,
            "recent_sent": list(self.recent_sent),
            "schedule_summary": _build_schedule_summary(),
            "capabilities": _server_capabilities(self.lan_enabled),
            "hardware": hardware_summary(self.device_info, self.device_name or "", self.width, self.height, self.mode),
        }

_HAS_FFMPEG = shutil.which("ffmpeg") is not None

def _server_capabilities(lan_enabled: bool) -> Dict[str, bool]:
    return {
        "device_schedule": bool(DEVICE_SCHEDULE_ENABLED),
        "pillow": True,
        "ffmpeg": _HAS_FFMPEG,
        "lan": bool(lan_enabled),
        "update_check": True,
    }

def _detect_req_source(req: Optional[web.Request]) -> str:
    if req is None:
        return "Auto"
    hdr = re.sub(r"[^A-Za-z0-9 ._-]", "", req.headers.get("X-LOY-Source") or "").strip()
    if hdr:
        return hdr[:20]
    ua = (req.headers.get("User-Agent") or "").lower()
    if "iphone" in ua or "ipad" in ua:
        return "iPhone"
    if "android" in ua:
        return "Android"
    if "python-urllib" in ua:
        return "Menu bar"
    if "node" in ua or "undici" in ua or "home-assistant" in ua or "homeassistant" in ua:
        return "Automation"
    if lan_access._is_loopback_req(req):
        return "This computer"
    return "Wi-Fi"

state = ControllerState()

def _parse_hex_rgb(hex_color: str) -> tuple[int, int, int]:
    c = hex_color.strip().lstrip("#")
    if len(c) != 6:
        raise ValueError(f"Invalid hex color: {hex_color}")
    return int(c[0:2], 16), int(c[2:4], 16), int(c[4:6], 16)

def _gif_url(path: Path) -> str:
    return f"/user_gifs/{path.name}" if path.parent == USER_GIFS_DIR else f"/gifs/{path.name}"

def _all_gif_paths() -> List[Path]:
    seen: Dict[str, Path] = {}
    for base in (GIFS_DIR, USER_GIFS_DIR):
        if base.exists():
            for g in sorted(base.glob("*.gif")):
                seen.setdefault(g.name, g)
    return list(seen.values())

async def handle_index(_req: web.Request) -> web.StreamResponse:
    """Serve the LOY Pixel web app (no URL pairing tokens)."""
    return web.FileResponse(STATIC_DIR / "index.html")

CONTENT_SECURITY_POLICY = (
    "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
    "img-src 'self' data: blob: https:; connect-src 'self' ws: wss:; worker-src 'self'; "
    "object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'"
)

@web.middleware
async def errors_and_headers_middleware(req: web.Request, handler):
    """Outermost middleware: map bad input to 400 JSON (no tracebacks) and add security headers."""
    try:
        resp = await handler(req)
    except web.HTTPException as exc:
        resp = exc
    except DisplayNotConnected as exc:
        resp = web.json_response({"error": str(exc)}, status=400)
    except (ValueError, KeyError, TypeError) as exc:
        # json.JSONDecodeError is a ValueError
        log.info("Bad request to %s: %r", req.path, exc)
        msg = f"Missing field: {exc}" if isinstance(exc, KeyError) else str(exc)
        resp = web.json_response({"error": msg or "Bad request"}, status=400)
    except Exception as exc:
        log.exception("Unhandled error in %s %s", req.method, req.path)
        resp = web.json_response({"error": f"Internal error: {exc}"}, status=500)
    if not resp.prepared:
        resp.headers.setdefault("Content-Security-Policy", CONTENT_SECURITY_POLICY)
        resp.headers.setdefault("X-Content-Type-Options", "nosniff")
        resp.headers.setdefault("Referrer-Policy", "no-referrer")
        resp.headers.setdefault("X-Frame-Options", "DENY")
    if isinstance(resp, web.HTTPException):
        raise resp
    return resp

async def _close_phone_sockets() -> None:
    """After a Wi-Fi password change every phone session is revoked: drop their live WebSockets too."""
    for ws, info in list(state.ws_clients.items()):
        if not info.get("loopback"):
            await ws.close(code=4401, message=b"password changed")

async def handle_ws(req: web.Request) -> web.WebSocketResponse:
    ws = web.WebSocketResponse(heartbeat=25.0)
    await ws.prepare(req)
    ua = (req.headers.get("User-Agent") or "Unknown")[:80]
    kind = "Mobile" if any(k in ua for k in ("iPhone", "Android", "iPad", "Mobile")) else "Desktop"
    client_info = {
        "ip": req.remote or "127.0.0.1",
        "kind": kind,
        "loopback": lan_access._is_loopback_req(req),
        "ua": ua,
        "connected_at": datetime.datetime.now().strftime("%H:%M:%S"),
    }
    state.ws_clients[ws] = client_info
    await ws.send_str(json.dumps({"event": "status_update", "data": state.status_dict()}))
    await state.broadcast("clients_update", state.clients_list())
    try:
        async for msg in ws:
            if msg.type == WSMsgType.TEXT and msg.data == "ping":
                await ws.send_str(json.dumps({"event": "pong"}))
    finally:
        state.ws_clients.pop(ws, None)
        await state.broadcast("clients_update", state.clients_list())
    return ws

async def handle_phone_connect(_req: web.Request) -> web.Response:
    """Return the LAN URL (no token), QR PNG (base64), password status, and connected clients."""
    import qrcode

    lan_ip = _detect_lan_ip()
    port = state.bound_port
    url = f"http://{lan_ip}:{port}"
    qr = qrcode.QRCode(border=2, box_size=6)
    qr.add_data(url)
    qr.make(fit=True)
    img = qr.make_image(fill_color="black", back_color="white").convert("RGB")
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    qr_b64 = base64.b64encode(buf.getvalue()).decode("ascii")
    return web.json_response({
        "lan_enabled": state.lan_enabled,
        "lan_ip": lan_ip,
        "port": port,
        "url": url,
        "base_url": url,
        "password_enabled": lan_access.LAN_AUTH.password_set,
        "password_set": lan_access.LAN_AUTH.password_set,
        "is_default_password": False,
        "qr_png_b64": qr_b64,
        "clients": state.clients_list(),
    })

async def handle_status(_req: web.Request) -> web.Response:
    return web.json_response(state.status_dict())

async def handle_packets(_req: web.Request) -> web.Response:
    return web.json_response({"packets": list(state.packet_log)})

_scan_lock = asyncio.Lock()

async def handle_scan(req: web.Request) -> web.Response:
    include_all = req.query.get("all", "0") == "1"
    timeout = max(1.0, min(15.0, float(req.query.get("timeout", "4.0"))))
    if _scan_lock.locked():
        return web.json_response({"error": "A scan is already running", "devices": []}, status=409)
    if state.transport is not None and state.transport.transfer.active:
        return web.json_response({"error": "Wait for the current upload to finish before scanning", "devices": []}, status=409)
    try:
        async with _scan_lock:
            devices = await BleTransport.scan(timeout=timeout, include_all=include_all)
        return web.json_response(
            {
                "devices": [
                    {"name": d.name, "address": d.address, "rssi": d.rssi, "uuids": d.service_uuids}
                    for d in devices
                ]
            }
        )
    except Exception as exc:
        return web.json_response({"error": str(exc), "devices": []}, status=500)

async def handle_connect(req: web.Request) -> web.Response:
    body = await req.json()
    mock = bool(body.get("mock", False))
    address = str(body.get("address") or "")
    if not mock and not address:
        # No address: reconnect to the last display this computer used.
        address = state.last_ble_address or ""
        if not address:
            return web.json_response({"error": "No display address given and no previous display. Scan first."}, status=400)
        body.setdefault("name", state.last_ble_name or address)
    name = body.get("name", "Mock Display" if mock else address)
    width = int(body.get("width", 64))
    height = int(body.get("height", 64))

    async with state.lock:
        if state.transport and state.transport.is_connected:
            await state.transport.disconnect()

        transport = MockTransport(width=width, height=height) if mock else BleTransport()
        state.attach_logger(transport)
        try:
            await transport.connect(address or "MOCK-DISPLAY")
            state.transport = transport
            state.mode = "mock" if mock else "ble"
            state.address = address or "MOCK-DISPLAY"
            state.device_name = name

            # Query initial device info & capabilities (retry once if panel is still waking up)
            resp = None
            for _attempt in range(2):
                try:
                    resp = await transport.send_frame(cmd_get_dev_info_all(sno=transport.next_sno()), timeout=4.0)
                    break
                except TimeoutError:
                    await asyncio.sleep(0.6)
            if resp and resp.get("data"):
                data = resp["data"]
                if "dev_info" in data:
                    state.device_info = data["dev_info"].__dict__
                if "param_dev" in data and data["param_dev"]:
                    state.width = data["param_dev"].width
                    state.height = data["param_dev"].height
                if "power" in data:
                    state.power_on = bool(data["power"].get("on", True))
                if "light" in data:
                    state.brightness = int(data["light"].get("level", 12))
            if not mock:
                rec = recommend_profile(name, state.device_info.get("version", ""))
                transport.set_profile(rec)
                state.auto_reconnect = True
                state.save_last_device(address, name)
            else:
                state.auto_reconnect = False
            await _resync_after_connect()
            state.broadcast_soon("status_update", state.status_dict())
            return web.json_response(state.status_dict())
        except Exception as exc:
            # Never leave a half-open BLE link if the post-connect handshake failed (docs/hardware/safety.md, rule 5)
            try:
                await transport.disconnect()
            except Exception:
                log.exception("Cleanup disconnect after failed connect failed")
            state.transport = None
            state.mode = "disconnected"
            return web.json_response({"error": str(exc)}, status=500)

async def handle_disconnect(_req: web.Request) -> web.Response:
    async with state.lock:
        state.auto_reconnect = False
        if state.transport:
            await state.transport.disconnect()
        state.transport = None
        state.mode = "disconnected"
        state.address = None
        state.device_name = None
        state.device_info = {}
        state.broadcast_soon("status_update", state.status_dict())
        return web.json_response(state.status_dict())

class DisplayNotConnected(RuntimeError):
    """Raised when a display operation needs a connected panel."""

    def __init__(self, msg: str = "Not connected to display") -> None:
        super().__init__(msg)

def _require_transport() -> Any:
    t = state.transport
    if t is None or not t.is_connected:
        raise DisplayNotConnected()
    return t

def _clamp_dims(body: Dict[str, Any]) -> tuple[int, int]:
    w = max(8, min(MAX_DIM, int(body.get("width", state.width))))
    h = max(8, min(MAX_DIM, int(body.get("height", state.height))))
    return w, h

def _decode_frames(frames_b64: Any, width: int, height: int) -> List[bytes]:
    if not isinstance(frames_b64, list) or not frames_b64:
        raise ValueError("No frames provided")
    if len(frames_b64) > MAX_FRAMES:
        raise ValueError(f"Too many frames ({len(frames_b64)} > {MAX_FRAMES})")
    expected = width * height * 3
    out: List[bytes] = []
    for b64 in frames_b64:
        raw = base64.b64decode(b64)
        if len(raw) != expected:
            raise ValueError(f"Frame is {len(raw)} bytes; expected {expected} for {width}x{height} RGB")
        out.append(raw)
    return out

def _cancel_alert_restore() -> None:
    """Cancel the pending alert auto-restore. Call only while holding `state.lock`, so the
    restore task is either sleeping or waiting for the lock (never half-way through BLE frames)."""
    task = state.notify_restore_task
    state.notify_restore_task = None
    if task is not None and not task.done() and task is not asyncio.current_task():
        task.cancel()

async def _exit_modal_mode() -> None:
    """Leave built-in Clock / Countdown / Scoreboard / Game mode. Caller holds `state.lock`."""
    t = state.transport
    if state.in_modal_mode and t is not None and t.is_connected:
        try:
            await t.send_frame(cmd_game_action("exit", sno=t.next_sno()))
        except Exception as exc:
            log.warning("Exiting built-in mode failed: %s", exc)
        state.in_modal_mode = False
        state.save_display_state()

async def _end_temp_alert(*, restore_previous: bool) -> None:
    """
    End the RAM Slot 3 alert. Caller holds `state.lock`.
    restore_previous=True switches back to the visible live slot first, THEN deletes Slot 3,
    so the panel never shows an empty program (zero flicker).
    """
    _cancel_alert_restore()
    if not state.temp_alert_active:
        return
    t = state.transport
    if t is None or not t.is_connected:
        return  # keep the flag; _resync_after_connect() finishes the restore later
    try:
        if state.alert_brightness_changed:
            await t.send_frame(cmd_set_brightness(max(1, min(15, int(state.brightness))), sno=t.next_sno()))
        if restore_previous:
            await t.send_frame(cmd_dispatch_program(state.active_slot, sno=t.next_sno()))
            await t.send_frame(cmd_pgm_play(model=1, index=(state.active_slot - 1) & 0xFF, sno=t.next_sno()))
        await t.send_frame(cmd_delete_programs([ALERT_SLOT], sno=t.next_sno()))
        if restore_previous and state.alert_powered_on:
            await t.send_frame(cmd_set_power(False, sno=t.next_sno()))
            state.power_on = False
            state.broadcast_soon("status_update", state.status_dict())
    except Exception as exc:
        log.warning("Ending temporary alert failed: %s", exc)
    state.temp_alert_active = False
    state.alert_brightness_changed = False
    state.alert_powered_on = False
    state.save_display_state()

async def _ensure_exit_modal_mode(clear_temp_alert: bool = True) -> None:
    """Exit any built-in mode and (optionally) a temporary alert. Caller holds `state.lock`."""
    if clear_temp_alert:
        await _end_temp_alert(restore_previous=True)
    await _exit_modal_mode()

async def _resync_after_connect() -> None:
    """After (re)connecting: finish an alert restore that a disconnect interrupted. Caller holds `state.lock`."""
    state.live_content_key = None  # another controller (e.g. the phone) may have changed the panel meanwhile
    if state.temp_alert_active:
        await _end_temp_alert(restore_previous=True)

def _content_key(*parts: Any) -> str:
    """Stable fingerprint of a program's inputs (bytes, or anything with a stable repr)."""
    h = hashlib.sha256()
    for part in parts:
        h.update(part if isinstance(part, (bytes, bytearray)) else repr(part).encode("utf-8"))
        h.update(b"\x00")
    return h.hexdigest()

def _live_content_matches(content_key: str) -> bool:
    """True when the visible live slot already shows `content_key` and nothing covers it. Caller holds `state.lock`."""
    return (
        state.live_content_key == content_key
        and not state.temp_alert_active
        and not state.in_modal_mode
        and not state.device_schedule_active
        and state.power_on
    )

def _reserve_snos(t: Any, frames: List[bytes]) -> None:
    """Builders number frames start_sno..start_sno+N-1; advance the transport past that block."""
    for _ in range(max(0, len(frames) - 1)):
        t.next_sno()

async def present_program(
    builder: Callable[..., List[bytes]],
    *,
    label: str,
    sync_time: bool = False,
    now_playing: Optional[Dict[str, Any]] = None,
    content_key: Optional[str] = None,
) -> Dict[str, Any]:
    """
    The single path for putting new content on the panel (docs/hardware/safety.md, rule 3):
      1. under `state.lock`: cancel any alert restore and leave built-in modes,
      2. pick the hidden back slot (1 <-> 2) INSIDE the lock (no races between clients),
      3. upload silently (show_now=False) to Flash (live slots are never RAM, constraint 6),
      4. switch atomically: dispatch + pgm_play(model=1),
      5. then delete an alert that was on screen (no intermediate flash),
      6. persist slot state and update the live mirror for every client.

    `builder(program_id=, start_sno=, show_now=, data_save=)` returns the wire frames.

    `content_key` (see `_content_key`) lets automatic refreshes skip a Flash rewrite when the
    visible slot already holds exactly this content and nothing else is on screen. A skip
    sends no program frames; with `sync_time` it still re-syncs the RTC so clocks stay right.
    """
    _require_transport()
    async with state.lock:
        t = _require_transport()
        if content_key is not None and _live_content_matches(content_key):
            if sync_time:
                await t.send_frame(cmd_sync_time(sno=t.next_sno()))
            log.info("Skipped unchanged upload '%s' (slot %s already shows it)", label, state.active_slot)
            skipped = {"ok": True, "slot": state.active_slot, "wire_frames": 0, "skipped": True, "last_ack": None}
        else:
            skipped = None
            result = await _present_locked(t, builder, label=label, sync_time=sync_time, content_key=content_key)
    if now_playing:
        state.set_now_playing(**now_playing)
    return skipped or result

async def _present_locked(
    t: Any, builder: Callable[..., List[bytes]], *, label: str, sync_time: bool, content_key: Optional[str],
) -> Dict[str, Any]:
    """Steps 1-6 of present_program() except the mirror update. Caller holds `state.lock`."""
    alert_was_active = state.temp_alert_active
    _cancel_alert_restore()
    await _exit_modal_mode()
    slot = state.next_back_slot()
    try:
        if sync_time:
            await t.send_frame(cmd_sync_time(sno=t.next_sno()))
        frames = builder(
            program_id=slot,
            start_sno=t.next_sno(),
            show_now=False,
            data_save=0,
        )
        _reserve_snos(t, frames)
        res = await t.send_frames(frames, label=label)
        await t.send_frame(cmd_dispatch_program(slot, sno=t.next_sno()))
        await t.send_frame(cmd_pgm_play(model=1, index=(slot - 1) & 0xFF, sno=t.next_sno()))
    except BaseException:
        # The old content (or alert) is still on screen; put the alert away cleanly.
        if alert_was_active:
            try:
                await _end_temp_alert(restore_previous=True)
            except Exception:
                log.exception("Alert cleanup after failed upload failed")
        state.live_content_key = None  # a half-written back slot may now be the panel's state
        raise
    state.active_slot = slot
    state.live_content_key = content_key
    state.device_schedule_active = False  # a pinned single program overrides the on-device schedule
    if alert_was_active:
        await _end_temp_alert(restore_previous=False)
    state.save_display_state()
    return {"ok": True, "slot": slot, "wire_frames": len(frames), "last_ack": res[-1] if res else None}

async def _present_or_error(builder: Callable[..., List[bytes]], out: Optional[Dict[str, Any]] = None, **kwargs: Any) -> web.Response:
    """Run present_program() and map errors to JSON responses (400 if not connected)."""
    try:
        res = await present_program(builder, **kwargs)
    except DisplayNotConnected as exc:
        return web.json_response({"error": str(exc)}, status=400)
    except Exception as exc:
        log.exception("Upload '%s' failed", kwargs.get("label"))
        return web.json_response({"error": str(exc)}, status=500)
    payload = dict(out or {})
    payload.update(res)
    return web.json_response(payload)

async def handle_control(req: web.Request) -> web.Response:
    if not state.transport or not state.transport.is_connected:
        return web.json_response({"error": "Not connected"}, status=400)
    body = await req.json()
    action = body.get("action")
    async with state.lock:
        t = state.transport
        state.live_content_key = None  # manual control: never skip the next refresh
        try:
            if action == "power":
                on = bool(body["on"])
                res = await t.send_frame(cmd_set_power(on, sno=t.next_sno()))
                state.power_on = on
                state.alert_powered_on = False
            elif action == "power_schedule":
                periods = body.get("periods") or ["08:00-23:00"]
                await t.send_frame(cmd_sync_time(sno=t.next_sno()))
                res = await t.send_frame(cmd_set_power_schedule(periods, sno=t.next_sno()))
            elif action == "brightness":
                # Accept legacy `value` key too (older menu bar and script clients)
                raw_lvl = body.get("level", body.get("value"))
                if raw_lvl is None:
                    return web.json_response({"error": "Missing brightness 'level' (1-15)"}, status=400)
                lvl = max(1, min(15, int(raw_lvl)))
                res = await t.send_frame(cmd_set_brightness(lvl, sno=t.next_sno()))
                state.brightness = lvl
            elif action == "brightness_schedule":
                entries = [(str(e["time"]), int(e["level"])) for e in body["entries"]]
                await t.send_frame(cmd_sync_time(sno=t.next_sno()))
                res = await t.send_frame(cmd_set_brightness_schedule(entries, sno=t.next_sno()))
            elif action == "rotate":
                deg = int(body["degrees"])
                res = await t.send_frame(cmd_set_rotation(deg, sno=t.next_sno()))
                state.rotation = deg
            elif action == "mirror":
                en = bool(body["enabled"])
                res = await t.send_frame(cmd_set_mirror(en, sno=t.next_sno()))
                state.mirror = en
            elif action == "sync_time":
                res = await t.send_frame(cmd_sync_time(sno=t.next_sno()))
            elif action == "clock":
                if body.get("sync_first", True):
                    await t.send_frame(cmd_sync_time(sno=t.next_sno()))
                fmt = int(body.get("style", 0))
                clock_style = body.get("clock_style")
                date_style = body.get("date_style")
                color_hex = body.get("color")
                if clock_style is not None and date_style is not None and color_hex:
                    res = await t.send_frame(
                        cmd_set_clock_mode(
                            fmt=fmt,
                            clock_style=int(clock_style),
                            date_style=int(date_style),
                            color=_parse_hex_rgb(color_hex),
                            sno=t.next_sno(),
                        )
                    )
                else:
                    res = await t.send_frame(cmd_set_clock_mode(fmt=fmt, sno=t.next_sno()))
                state.in_modal_mode = True
                state.save_display_state()
            elif action == "countdown":
                h = max(0, min(99, int(body.get("hours", 0))))
                m = max(0, min(59, int(body.get("minutes", 5))))
                s = max(0, min(59, int(body.get("seconds", 0))))
                res = await t.send_frame(cmd_set_countdown(h, m, s, sno=t.next_sno()))
                state.in_modal_mode = True
                state.save_display_state()
                lbl = f"{h:02d}:{m:02d}:{s:02d}" if h else f"{m:02d}:{s:02d}"
                state.set_now_playing("timer", f"Timer {lbl}", subtitle="Live hardware countdown", source=_detect_req_source(req))
            elif action == "scoreboard":
                res = await t.send_frame(
                    cmd_set_scoreboard(int(body.get("red", 0)), int(body.get("blue", 0)), sno=t.next_sno())
                )
                state.in_modal_mode = True
                state.save_display_state()
            elif action == "delete_all":
                _cancel_alert_restore()
                res = await t.send_frame(cmd_delete_all(sno=t.next_sno()))
                # Next upload must write Slot 1 first so list positions match slot ids
                # (pgm_play selects by position): pretend Slot 2 is "visible".
                state.active_slot = LIVE_SLOTS[1]
                state.temp_alert_active = False
                state.device_schedule_active = False
                state.save_display_state()
                state.set_now_playing("idle", "Display cleared", subtitle="All programs deleted", record=False)
            elif action == "delete_slots":
                ids = [int(x) for x in body["slots"] if 1 <= int(x) <= 255]
                res = await t.send_frame(cmd_delete_programs(ids, sno=t.next_sno()))
                if state.active_slot in ids:
                    state.set_now_playing("idle", "Slot deleted", subtitle=f"Slot {state.active_slot} was removed", record=False)
            elif action == "dispatch_slot":
                slot_n = int(body["slot"])
                if not 1 <= slot_n <= 255:
                    return web.json_response({"error": "slot must be 1..255"}, status=400)
                res = await t.send_frame(cmd_dispatch_program(slot_n, sno=t.next_sno()))
                if slot_n in LIVE_SLOTS:
                    state.active_slot = slot_n
                    state.save_display_state()
            elif action == "pgm_play":
                ids = [int(x) for x in body.get("slots", [])] if body.get("slots") else None
                res = await t.send_frame(
                    cmd_pgm_play(
                        model=int(body.get("model", 0)),
                        index=int(body.get("index", 0)),
                        ids_pro=ids,
                        sno=t.next_sno(),
                    )
                )
            elif action == "stopwatch":
                res = await t.send_frame(cmd_set_stopwatch(fmt=int(body.get("fmt", 0)), sno=t.next_sno()))
            elif action == "game_launch":
                # Blank the background using RAM Slot 3 so the built-in game never renders
                # on top of a running clock/GIF; Exit Game (or any new upload) restores the live slot.
                _cancel_alert_restore()
                await _exit_modal_mode()
                await t.send_frame(cmd_delete_programs([ALERT_SLOT], sno=t.next_sno()))
                black_ystp = pil_image_to_ystp01(
                    Image.new("RGB", (state.width, state.height), (0, 0, 0)),
                    state.width,
                    state.height,
                )
                blank_frames = build_image_program_frames(
                    black_ystp,
                    state.width,
                    state.height,
                    program_id=ALERT_SLOT,
                    start_sno=t.next_sno(),
                    show_now=False,
                    data_save=1,
                )
                _reserve_snos(t, blank_frames)
                await t.send_frames(blank_frames, label="Clear screen for game")
                await t.send_frame(cmd_dispatch_program(ALERT_SLOT, sno=t.next_sno()))
                await t.send_frame(cmd_pgm_play(model=1, index=(ALERT_SLOT - 1) & 0xFF, sno=t.next_sno()))
                state.temp_alert_active = True
                gid = int(body["game_id"])
                res = await t.send_frame(cmd_game_launch(gid, sno=t.next_sno()))
                state.in_modal_mode = True
                state.save_display_state()
                gnames = {0: "Snake", 1: "Blocks", 2: "Breakout", 3: "Arcade"}
                state.set_now_playing("game", f"Game · {gnames.get(gid, f'#{gid}')}", subtitle="Hardware Arcade", source=_detect_req_source(req))
            elif action == "game_opt":
                res = await t.send_frame(cmd_game_action(body["opt"], sno=t.next_sno(), unack=False))
                if body["opt"] == "exit":
                    state.in_modal_mode = False
                    await _end_temp_alert(restore_previous=True)
            elif action == "music_spectrum":
                use_mic = bool(body.get("use_device_mic", True))
                bars = body.get("bars")
                res = await t.send_frame(
                    cmd_set_music_spectrum(
                        style=int(body.get("style", 0)),
                        bars=bars,
                        use_device_mic=use_mic,
                        sno=t.next_sno(),
                        unack=not use_mic,
                    ),
                    wait_ack=use_mic,
                )
            elif action == "ambient_light":
                sl = int(body.get("style_light", 0))
                sv = int(body.get("style_val", 0))
                col = _parse_hex_rgb(body.get("color", "#05d9e8"))
                cols = [_parse_hex_rgb(c) for c in body["colors"]] if body.get("colors") else None
                res = await t.send_frame(
                    cmd_set_ambient_light(
                        style_light=sl,
                        style_val=sv,
                        color=col,
                        colors=cols,
                        speed=int(body.get("speed", 128)),
                        sno=t.next_sno(),
                    )
                )
            elif action == "global_ani":
                res = await t.send_frame(
                    cmd_set_global_ani(
                        val=int(body.get("val", 0)),
                        speed=int(body.get("speed", 9)),
                        time_stay=int(body.get("time_stay", 3)),
                        disable=bool(body.get("disable", False)),
                        sno=t.next_sno(),
                    )
                )
            elif action == "ble_password":
                if not lan_access._is_loopback_req(req):
                    return web.json_response({"error": "BLE password can only be changed on the computer running LOY Pixel."}, status=403)
                res = await t.send_frame(
                    cmd_set_ble_password(
                        pwd_type=int(body.get("pwd_type", 2)),
                        password=str(body.get("password", "")),
                        sno=t.next_sno(),
                    )
                )
            elif action == "rt_pixel":
                pts = [(int(p[0]), int(p[1])) for p in body["pixels"]]
                rgb = _parse_hex_rgb(body["color"])
                res = await t.send_frame(
                    cmd_rt_draw_pixels(pts, rgb, sno=t.next_sno(), unack=True), wait_ack=False
                )
            elif action == "rt_rect":
                rgb = _parse_hex_rgb(body["color"])
                res = await t.send_frame(
                    cmd_rt_draw_rect(
                        int(body["x0"]),
                        int(body["y0"]),
                        int(body["x1"]),
                        int(body["y1"]),
                        rgb,
                        sno=t.next_sno(),
                    )
                )
            else:
                return web.json_response({"error": f"Unknown action: {action}"}, status=400)
            state.broadcast_soon("status_update", state.status_dict())
            return web.json_response({"ok": True, "result": res, "status": state.status_dict()})
        except Exception as exc:
            return web.json_response({"error": str(exc)}, status=500)

async def handle_display_repair(req: web.Request) -> web.Response:
    """
    POST /api/display/repair (this computer only) — "Repair display": run the panel's own Format Flash to
    reset a scrambled program list (symptom: switches show briefly, then jump back). Erases every
    stored program, then resets slot bookkeeping so the next upload re-creates Slot 1 before Slot 2.
    """
    _require_transport()
    async with state.lock:
        t = _require_transport()
        _cancel_alert_restore()
        await _exit_modal_mode()
        state.live_content_key = None
        res = await t.send_frame(cmd_format_flash(sno=t.next_sno()), timeout=30.0)
        if (res or {}).get("status") != "ok":
            log.warning("Format Flash was not acknowledged: %s", res)
            return web.json_response({"error": "The display did not confirm the repair. Try again."}, status=502)
        state.active_slot = LIVE_SLOTS[1]  # next upload writes Slot 1 first (position order)
        state.temp_alert_active = False
        state.alert_brightness_changed = False
        state.device_schedule_active = False
        state.save_display_state()
    sched = _load_work_schedule()
    if sched.get("device_mode") or sched.get("flashed_count"):
        sched.update(device_mode=False, flashed_count=0, flashed_at=None)
        _save_work_schedule(sched)
    state.last_applied_rule_id = None
    src = _detect_req_source(req)
    log.info("Display repaired (Format Flash) via %s", src)
    state.set_now_playing("idle", "Display repaired", subtitle="Stored programs erased · pick something to show", source=src)
    return web.json_response({"ok": True})

async def handle_upload_frames(req: web.Request) -> web.Response:
    """Upload one or more RGB frames from the Pixel Art / Animation Editor."""
    body = await req.json()
    width, height = _clamp_dims(body)
    speed = int(body.get("speed", 9))
    frames_rgb = _decode_frames(body.get("frames"), width, height)
    ystp = encode_ystp01(frames_rgb, width, height)
    try:
        pbuf = io.BytesIO()
        Image.frombytes("RGB", (width, height), frames_rgb[0]).save(pbuf, format="PNG")
        prev_uri = "data:image/png;base64," + base64.b64encode(pbuf.getvalue()).decode("ascii")
    except Exception:
        prev_uri = ""
    src = _detect_req_source(req)
    builder = functools.partial(
        build_image_program_frames, ystp, width, height,
        speed=speed, time_stay=0 if len(frames_rgb) > 1 else 3,
    )
    resp = await _present_or_error(
        builder,
        {"ystp_bytes": len(ystp)},
        label=f"Canvas ({len(frames_rgb)}f)",
        now_playing=dict(
            kind="canvas", title=f"Custom Pixel Art ({len(frames_rgb)}f)",
            subtitle=f"64×64 Canvas · via {src}", preview_url=prev_uri, source=src,
        ),
    )
    return resp

async def handle_upload_media(req: web.Request) -> web.Response:
    """Import PNG/JPG/BMP/GIF file, auto-resize or passthrough GIF, and send to display."""
    body = await req.json()
    raw = base64.b64decode(body["data_b64"])
    passthrough_gif = bool(body.get("passthrough_gif", True))
    w, h = state.width, state.height
    if passthrough_gif and raw.startswith(b"GIF"):
        builder = functools.partial(build_gif_program_frames, raw, w, h)
        preview = "data:image/gif;base64," + base64.b64encode(raw).decode("ascii")
    else:
        with Image.open(io.BytesIO(raw)) as img:
            ystp = pil_image_to_ystp01(img, w, h)
        builder = functools.partial(build_image_program_frames, ystp, w, h)
        preview = ""
    src = _detect_req_source(req)
    return await _present_or_error(
        builder,
        label="Imported media",
        now_playing=dict(kind="canvas", title="Imported Media", subtitle=f"via {src}", preview_url=preview, source=src),
    )

async def handle_send_text(req: web.Request) -> web.Response:
    body = await req.json()
    msg = str(body.get("text", "")).strip()
    if not msg:
        return web.json_response({"error": "Text cannot be empty"}, status=400)
    if len(msg) > 500:
        return web.json_response({"error": "Text is too long (max 500 characters)"}, status=400)
    fg = _parse_hex_rgb(body.get("color", "#ffffff"))
    bg = _parse_hex_rgb(body.get("bg", "#000000"))
    builder = functools.partial(
        build_text_program_frames, msg, state.width, state.height,
        color=fg, bg_color=bg, font_size=int(body.get("size", 16)),
        scroll=body.get("scroll", "left"), speed=int(body.get("speed", 9)),
    )
    src = _detect_req_source(req)
    resp = await _present_or_error(
        builder,
        label="Text",
        now_playing=dict(kind="text", title=msg[:40], subtitle=f"Scrolling text · via {src}", source=src),
    )
    return resp

_library_lock = asyncio.Lock()

def _load_library() -> List[Dict[str, Any]]:
    data = read_json(LIBRARY_FILE, list, validate=lambda d: isinstance(d, list))
    return [x for x in data if isinstance(x, dict) and "id" in x]

async def handle_library_get(_req: web.Request) -> web.Response:
    return web.json_response({"items": _load_library()})

async def handle_library_save(req: web.Request) -> web.Response:
    body = await req.json()
    width, height = _clamp_dims(body)
    _decode_frames(body.get("frames"), width, height)  # validate before persisting
    item = {
        "id": str(body.get("id") or f"art_{int(time.time() * 1000)}")[:64],
        "name": str(body.get("name", "Untitled"))[:80],
        "width": width,
        "height": height,
        "favorite": bool(body.get("favorite", False)),
        "frames": body["frames"],
    }
    async with _library_lock:
        items = [x for x in _load_library() if x["id"] != item["id"]]
        items.insert(0, item)
        atomic_write_json(LIBRARY_FILE, items)
    state.broadcast_soon("library_update", {"count": len(items)})
    return web.json_response({"ok": True, "item": item})

async def handle_library_delete(req: web.Request) -> web.Response:
    item_id = req.match_info["id"]
    async with _library_lock:
        items = [x for x in _load_library() if x["id"] != item_id]
        atomic_write_json(LIBRARY_FILE, items)
    state.broadcast_soon("library_update", {"count": len(items)})
    return web.json_response({"ok": True})

async def handle_export_gif(req: web.Request) -> web.Response:
    """Create a real animated GIF from editor frames, optionally uploading it to the display."""
    body = await req.json()
    width, height = _clamp_dims(body)
    delay_ms = int(body.get("delay_ms", 200))
    send_to_display = bool(body.get("send", False))
    frames_rgb = _decode_frames(body.get("frames"), width, height)

    gif_bytes = _frames_rgb_to_gif_bytes(frames_rgb, width, height, delay_ms=delay_ms)
    resp_payload: Dict[str, Any] = {
        "ok": True,
        "gif_bytes": len(gif_bytes),
        "gif_b64": base64.b64encode(gif_bytes).decode("ascii"),
    }

    if send_to_display:
        src = _detect_req_source(req)
        resp = await _present_or_error(
            functools.partial(build_gif_program_frames, gif_bytes, width, height),
            resp_payload,
            label=f"Animation ({len(frames_rgb)}f)",
            now_playing=dict(
                kind="canvas", title=f"Custom Animation ({len(frames_rgb)}f)",
                subtitle=f"64×64 GIF · via {src}",
                preview_url="data:image/gif;base64," + resp_payload["gif_b64"], source=src,
            ),
        )
        return resp
    return web.json_response(resp_payload)

async def handle_custom_clock(req: web.Request) -> web.Response:
    """Render a custom pixel-art clock (digital, digital_date, analog, neon_bar) as frames/GIF."""
    body = await req.json()
    width, height = _clamp_dims(body)
    design = body.get("design", "digital")
    fg = _parse_hex_rgb(body.get("fg", "#05d9e8"))
    accent = _parse_hex_rgb(body.get("accent", "#ff2a6d"))
    bg = _parse_hex_rgb(body.get("bg", "#000000"))
    use_12h = bool(body.get("use_12h", False))
    blink = bool(body.get("blink", True))
    send = bool(body.get("send", False))

    frames_rgb = _render_custom_clock_frames(
        width, height, design=design, fg=fg, accent=accent, bg=bg, use_12h=use_12h, blink_colon=blink
    )
    gif_bytes = _frames_rgb_to_gif_bytes(frames_rgb, width, height, delay_ms=500)
    out: Dict[str, Any] = {
        "ok": True,
        "width": width,
        "height": height,
        "frames": [base64.b64encode(f).decode("ascii") for f in frames_rgb],
        "gif_b64": base64.b64encode(gif_bytes).decode("ascii"),
        "gif_bytes": len(gif_bytes),
    }

    if send:
        if len(frames_rgb) > 1:
            builder = functools.partial(build_gif_program_frames, gif_bytes, width, height)
        else:
            builder = functools.partial(build_image_program_frames, encode_ystp01(frames_rgb, width, height), width, height)
        src = _detect_req_source(req)
        return await _present_or_error(
            builder, out, label=f"Pixel clock: {design}",
            now_playing=dict(kind="clock", title=f"Pixel Clock ({design})", subtitle=f"Snapshot · via {src}",
                             preview_url="data:image/gif;base64," + out["gif_b64"], source=src),
        )
    return web.json_response(out)

async def handle_gif_pack_list(_req: web.Request) -> web.Response:
    items = []
    for p in _all_gif_paths():
        meta = gif_meta(p.name)
        items.append({
            "file": p.name,
            "url": _gif_url(p),
            "size": p.stat().st_size,
            "user": p.parent == USER_GIFS_DIR,
            "label": meta["label"],
            "emoji": meta["emoji"],
            "category": "mine" if p.parent == USER_GIFS_DIR else meta["category"],
            "blurb": meta["blurb"],
        })
    categories = [{"id": cid, "label": clabel} for cid, clabel in CATEGORIES]
    return web.json_response({"gifs": items, "categories": categories})

async def handle_gif_pack_send(req: web.Request) -> web.Response:
    body = await req.json()
    raw_name = body.get("file") or body.get("filename") or ""
    if not raw_name:
        return web.json_response({"error": "Missing file/filename"}, status=400)
    resp = await present_gif(raw_name, _detect_req_source(req))
    return resp

async def present_gif(raw_name: str, src: str) -> web.Response:
    """Play a bundled or saved GIF on the panel."""
    gif_path = _resolve_gif(raw_name)
    if gif_path is None:
        return web.json_response({"error": f"GIF not found: {Path(str(raw_name)).name}"}, status=404)
    filename = gif_path.name
    raw = gif_path.read_bytes()
    meta = gif_meta(filename)
    pretty = meta["label"]
    pin = f"gif:{filename}"
    return await _present_or_error(
        functools.partial(build_gif_program_frames, raw, state.width, state.height),
        {"file": filename, "label": pretty},
        label=f"GIF: {pretty}",
        now_playing=dict(kind="gif", title=pretty, subtitle=f"64×64 Animated Mode · via {src}",
                         active_pin=pin, preview_url=_gif_url(gif_path), source=src),
    )

async def handle_hw_clock_preview(req: web.Request) -> web.Response:
    """Render a crisp 64x64 live PNG preview of any creative Hardware RTC Clock."""
    shape = req.match_info.get("shape", "hw_neon_ring")
    fg = _parse_hex_rgb(req.query.get("color", "#38bdf8"))
    accent = _parse_hex_rgb(req.query.get("accent", "#f43f5e"))
    bg = _parse_hex_rgb(req.query.get("bg", "#000000"))
    w, h = 64, 64

    img = _render_hw_clock_shape_pil(w, h, shape, fg, accent, bg) or Image.new("RGB", (w, h), bg)
    regions = _build_hw_clock_regions(shape, w, h, fg, accent, bg) or [
        {"template": "{hh}:{mm}", "x": 0, "y": 0, "w": w, "h": h, "color": fg, "font_size": 16}
    ]
    now = datetime.datetime.now()
    for reg in regions:
        txt = (
            reg["template"]
            .replace("{YYYY}", now.strftime("%Y"))
            .replace("{YY}", now.strftime("%y"))
            .replace("{MM}", now.strftime("%m"))
            .replace("{DD}", now.strftime("%d"))
            .replace("{hh}", now.strftime("%H"))
            .replace("{mm}", now.strftime("%M"))
            .replace("{ss}", now.strftime("%S"))
        )
        _draw_preview_text(
            img, txt, int(reg.get("x", 0)), int(reg.get("y", 0)),
            int(reg.get("w", w)), int(reg.get("h", h)),
            tuple(reg.get("color", fg)), int(reg.get("font_size", 16)),
        )
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return web.Response(body=buf.getvalue(), content_type="image/png", headers={"Cache-Control": "no-cache"})

async def handle_hw_text_clock(req: web.Request) -> web.Response:
    """Sync RTC and upload a standalone hardware-ticking `text_clock` shape/program."""
    body = await req.json()
    shape = str(body.get("shape", "custom"))
    template = (body.get("template") or "{hh}:{mm}:{ss}").strip()[:64]
    fg = _parse_hex_rgb(body.get("color", "#05d9e8"))
    accent = _parse_hex_rgb(body.get("accent", "#ff2a6d"))
    bg = _parse_hex_rgb(body.get("bg", "#000000"))
    font_size = int(body.get("size", 16))
    scroll = body.get("scroll", "static")
    bg_mode = str(body.get("bg_mode", "behind"))
    w, h = state.width, state.height

    bg_resource = None
    bg_gif = _resolve_gif(body.get("bg_gif", "")) if body.get("bg_gif") else None
    if bg_gif is not None:
        bg_resource = bg_gif.read_bytes()
    if bg_resource is None:
        bg_resource = _render_hw_clock_shape_bg(w, h, shape, fg, accent, bg)

    regions = _build_hw_clock_regions(shape, w, h, fg, accent, bg)
    if regions is None:
        builder = functools.partial(
            build_text_clock_program_frames, template, w, h, color=fg, bg_color=bg, font_size=font_size,
            scroll=scroll, background_resource=bg_resource, bg_mode=bg_mode,
        )
    else:
        builder = functools.partial(
            build_multi_region_hw_clock_frames, regions, w, h, background_resource=bg_resource, bg_mode=bg_mode,
        )
    src = _detect_req_source(req)
    col_q = urllib.parse.quote(str(body.get("color", "#05d9e8")))
    acc_q = urllib.parse.quote(str(body.get("accent", "#ff2a6d")))
    title = shape.replace("hw_", "").replace("_", " ").title() + " Clock"
    resp = await _present_or_error(
        builder,
        {"shape": shape},
        label=f"Clock: {shape}",
        sync_time=bool(body.get("sync_first", True)),
        now_playing=dict(
            kind="clock", title=title,
            subtitle=f"Panel Clock · via {src}",
            preview_url=f"/api/hw_clock_preview/{urllib.parse.quote(shape)}?color={col_q}&accent={acc_q}",
            source=src,
        ),
    )
    return resp

async def handle_qrcode(req: web.Request) -> web.Response:
    """Generate a crisp QR code 100% locally (no external URL shorteners) and optionally send to display."""
    import qrcode

    body = await req.json()
    text = (body.get("text") or "").strip()
    if not text:
        return web.json_response({"error": "QR content cannot be empty"}, status=400)
    fg = _parse_hex_rgb(body.get("fg", "#000000"))
    bg = _parse_hex_rgb(body.get("bg", "#ffffff"))
    if len(text) > 1000:
        return web.json_response({"error": "QR content is too long (max 1000 characters)"}, status=400)
    width, height = _clamp_dims(body)
    send = bool(body.get("send", False))

    qr = qrcode.QRCode(
        version=None,
        error_correction=qrcode.constants.ERROR_CORRECT_M,
        box_size=1,
        border=2,
    )
    qr.add_data(text)
    qr.make(fit=True)
    qr_img = qr.make_image(fill_color=fg, back_color=bg).convert("RGB")
    side = min(width, height)
    qr_resized = qr_img.resize((side, side), Image.Resampling.NEAREST)
    canvas = Image.new("RGB", (width, height), bg)
    canvas.paste(qr_resized, ((width - side) // 2, (height - side) // 2))
    raw_rgb = canvas.tobytes()

    out: Dict[str, Any] = {
        "ok": True,
        "width": width,
        "height": height,
        "frame_b64": base64.b64encode(raw_rgb).decode("ascii"),
    }
    if send:
        ystp = encode_ystp01([raw_rgb], width, height)
        src = _detect_req_source(req)
        return await _present_or_error(
            functools.partial(build_image_program_frames, ystp, width, height),
            out, label="QR code",
            now_playing=dict(kind="canvas", title="QR Code", subtitle=f"{text[:30]} · via {src}", source=src),
        )
    return web.json_response(out)

async def handle_gif_fetch_send(req: web.Request) -> web.Response:
    """Download a selected GIF URL, resize to display resolution, optionally save locally, and send."""
    body = await req.json()
    url = str(body.get("url") or "").strip()
    if not url.startswith("https://"):
        return web.json_response({"error": "Only https:// GIF URLs are allowed"}, status=400)
    save_name = str(body.get("save_name") or "").strip()
    send = bool(body.get("send", True))
    width, height = _clamp_dims(body)

    try:
        raw = await _fetch_public_https(url)
        resized_gif = await asyncio.to_thread(_resize_gif_bytes, raw, width, height)
    except Exception as exc:
        return web.json_response({"error": f"Failed to download/resize GIF: {exc}"}, status=400)

    saved_file = None
    if save_name:
        safe = "".join(c if c.isalnum() or c in "-_" else "_" for c in save_name)[:40] or f"web_{int(time.time())}"
        if not safe.endswith(".gif"):
            safe += ".gif"
        # Saved into the user's data folder: the app bundle is read-only / code-signed
        USER_GIFS_DIR.mkdir(parents=True, exist_ok=True)
        atomic_write_text_bytes(USER_GIFS_DIR / safe, resized_gif)
        saved_file = safe

    out: Dict[str, Any] = {
        "ok": True,
        "gif_bytes": len(resized_gif),
        "saved_file": saved_file,
        "gif_b64": base64.b64encode(resized_gif).decode("ascii"),
    }
    if send:
        src = _detect_req_source(req)
        return await _present_or_error(
            functools.partial(build_gif_program_frames, resized_gif, width, height),
            out, label="Web GIF",
            now_playing=dict(kind="gif", title=saved_file or "Web GIF", subtitle=f"Online GIF · via {src}",
                             preview_url="data:image/gif;base64," + out["gif_b64"], source=src),
        )
    return web.json_response(out)

def atomic_write_text_bytes(path: Path, data: bytes) -> None:
    tmp = path.with_name(f".{path.name}.tmp")
    tmp.write_bytes(data)
    os.replace(tmp, path)

async def handle_upload_sequence(req: web.Request) -> web.Response:
    """
    Convert an ordered sequence of images (PNG/JPG/BMP/WEBP) into one looping animated GIF.
    `mode="playlist"` is accepted for compatibility and produces the same single program with
    the per-image delay: writing one hardware program per image would collide with the
    reserved slot map (live 1-2, alert 3, schedule 4-8).
    """
    body = await req.json()
    images_b64: List[str] = body.get("images") or []
    if not images_b64:
        return web.json_response({"error": "Select at least one image"}, status=400)
    if len(images_b64) > MAX_FRAMES:
        return web.json_response({"error": f"Too many images (max {MAX_FRAMES})"}, status=400)
    width, height = _clamp_dims(body)
    delay_ms = max(40, min(60000, int(body.get("delay_ms", 400))))
    mode = body.get("mode", "gif")
    send = bool(body.get("send", True))

    frames_rgb: List[bytes] = []
    for b64 in images_b64:
        raw = base64.b64decode(b64)
        with Image.open(io.BytesIO(raw)) as img:
            rgb = img.convert("RGB").resize((width, height), Image.Resampling.BILINEAR)
            frames_rgb.append(rgb.tobytes())

    gif_bytes = _frames_rgb_to_gif_bytes(frames_rgb, width, height, delay_ms=delay_ms)
    out: Dict[str, Any] = {
        "ok": True,
        "count": len(frames_rgb),
        "mode": mode,
        "gif_bytes": len(gif_bytes),
        "gif_b64": base64.b64encode(gif_bytes).decode("ascii"),
        "frames": [base64.b64encode(f).decode("ascii") for f in frames_rgb],
    }
    if send:
        src = _detect_req_source(req)
        return await _present_or_error(
            functools.partial(build_gif_program_frames, gif_bytes, width, height),
            out, label=f"Sequence ({len(frames_rgb)} images)",
            now_playing=dict(kind="canvas", title=f"Image Sequence ({len(frames_rgb)})", subtitle=f"via {src}",
                             preview_url="data:image/gif;base64," + out["gif_b64"], source=src),
        )
    return web.json_response(out)

async def handle_transfer_status(_req: web.Request) -> web.Response:
    if state.transport:
        return web.json_response({"transfer": state.transport.transfer.to_dict()})
    return web.json_response({"transfer": {"active": False, "percent": 0.0}})

async def handle_transfer_cancel(_req: web.Request) -> web.Response:
    if state.transport:
        state.transport.cancel_transfer()
    return web.json_response({"ok": True})

async def handle_ble_profile(req: web.Request) -> web.Response:
    if req.method == "GET":
        cur = state.transport.profile.name if state.transport else "conservative"
        return web.json_response({
            "current": cur,
            "profiles": {
                k: {
                    "name": p.name,
                    "ble_chunk_size": p.ble_chunk_size,
                    "swnd_max": p.swnd_max,
                    "write_delay_s": p.write_delay_s,
                    "write_with_response": p.write_with_response,
                    "estimated_bps": p.estimated_bps,
                    "hardware_verified": p.hardware_verified,
                    "description": p.description,
                    # swnd > 1 wedges the panel's BLE RX buffer: never selectable on real hardware
                    "blocked_on_hardware": k in EXPERIMENTAL_PROFILES,
                }
                for k, p in ALL_PROFILES.items()
            },
        })
    body = await req.json()
    name = str(body.get("profile", "conservative"))
    if name not in ALL_PROFILES:
        return web.json_response({"error": f"Unknown profile: {name}"}, status=400)
    if state.transport:
        try:
            state.transport.set_profile(name)
        except ValueError as exc:
            return web.json_response({"error": str(exc)}, status=400)
    elif name in EXPERIMENTAL_PROFILES:
        return web.json_response(
            {"error": f"Profile '{name}' uses a sliding window > 1 and is blocked on real hardware."},
            status=400,
        )
    return web.json_response({"ok": True, "current": name})

async def handle_benchmark(req: web.Request) -> web.Response:
    if not state.transport or not state.transport.is_connected:
        return web.json_response({"error": "Not connected to display"}, status=400)
    body = await req.json() if req.can_read_body else {}
    size_bytes = max(512, min(16384, int(body.get("bytes", 4096))))
    fake_gif = b"GIF89a" + bytes([i % 256 for i in range(size_bytes - 6)])
    async with state.lock:
        try:
            frames = build_gif_program_frames(
                fake_gif,
                state.width,
                state.height,
                program_id=BENCHMARK_SLOT,
                start_sno=state.transport.next_sno(),
                show_now=False,
                data_save=1,
            )
            t0 = time.monotonic()
            await state.transport.send_frames(frames, label="Throughput Benchmark")
            elapsed = max(0.001, time.monotonic() - t0)
            try:  # free the RAM scratch program
                await state.transport.send_frame(cmd_delete_programs([BENCHMARK_SLOT], sno=state.transport.next_sno()))
            except Exception as exc:
                log.warning("Deleting benchmark slot failed: %s", exc)
            total_wire = sum(len(f) for f in frames)
            return web.json_response({
                "ok": True,
                "mode": state.mode,
                "profile": state.transport.profile.name,
                "payload_bytes": size_bytes,
                "wire_bytes": total_wire,
                "frames": len(frames),
                "elapsed_s": round(elapsed, 4),
                "measured_bps": round(total_wire / elapsed, 1),
                "hardware_measured": state.mode == "ble",
            })
        except Exception as exc:
            return web.json_response({"error": str(exc)}, status=500)

async def handle_diagnostics(_req: web.Request) -> web.Response:
    t = state.transport
    return web.json_response({
        "status": state.status_dict(),
        "uuids": {
            "service": BLE_SERVICE_UUID,
            "notify": BLE_NOTIFY_CHAR_UUID,
            "write": BLE_WRITE_CHAR_UUID,
        },
        "profile": t.profile.name if t else "conservative",
        "negotiated_mtu": t.negotiated_mtu if t else None,
        "last_rssi": t.last_rssi if t else None,
        "last_measured_bps": round(t.last_measured_bps, 1) if t else None,
        "transfer": t.transfer.to_dict() if t else None,
        "transfer_errors": t.transfer_errors if t else [],
        "recent_packets": list(state.packet_log)[:40],
    })

async def handle_procedural(req: web.Request) -> web.Response:
    if req.method == "GET":
        return web.json_response({"effects": PROCEDURAL_EFFECTS})
    body = await req.json()
    effect = body.get("effect", "plasma")
    width, height = _clamp_dims(body)
    c1 = _parse_hex_rgb(body.get("color1", "#05d9e8"))
    c2 = _parse_hex_rgb(body.get("color2", "#ff2a6d"))
    density = float(body.get("density", 0.6))
    n_frames = max(1, min(MAX_FRAMES, int(body.get("frames", 16))))
    delay_ms = int(body.get("delay_ms", 90))
    send = bool(body.get("send", False))

    pil_frames = generate_procedural(effect, width, height, color1=c1, color2=c2, density=density, n_frames=n_frames)
    gif_bytes = frames_to_gif_bytes(pil_frames, delay_ms=delay_ms)
    est_s = state.transport.estimate_transfer_seconds(len(gif_bytes)) if state.transport else round(len(gif_bytes) / 3500.0, 2)
    out: Dict[str, Any] = {
        "ok": True,
        "effect": effect,
        "gif_bytes": len(gif_bytes),
        "estimated_s": est_s,
        "gif_b64": base64.b64encode(gif_bytes).decode("ascii"),
        "frames": [base64.b64encode(f.tobytes()).decode("ascii") for f in pil_frames],
    }
    if send:
        src = _detect_req_source(req)
        return await _present_or_error(
            functools.partial(build_gif_program_frames, gif_bytes, width, height),
            out, label=f"Procedural: {effect}",
            now_playing=dict(kind="gif", title=f"{str(effect).replace('_', ' ').title()} Effect",
                             subtitle=f"Procedural · via {src}",
                             preview_url="data:image/gif;base64," + out["gif_b64"], source=src),
        )
    return web.json_response(out)

async def handle_avatar(req: web.Request) -> web.Response:
    body = await req.json()
    seed = int(body.get("seed", int(time.time()) % 9999))
    width, height = _clamp_dims(body)
    img = generate_avatar(
        seed,
        width=width,
        height=height,
        primary=_parse_hex_rgb(body.get("primary", "#05d9e8")),
        accent=_parse_hex_rgb(body.get("accent", "#ff2a6d")),
        bg=_parse_hex_rgb(body.get("bg", "#0a0e18")),
    )
    raw = img.tobytes()
    out: Dict[str, Any] = {"ok": True, "seed": seed, "frame_b64": base64.b64encode(raw).decode("ascii")}
    if body.get("send"):
        src = _detect_req_source(req)
        return await _present_or_error(
            functools.partial(build_image_program_frames, encode_ystp01([raw], width, height), width, height),
            out, label="Pixel Avatar",
            now_playing=dict(kind="canvas", title=f"Pixel Avatar #{seed}", subtitle=f"via {src}", source=src),
        )
    return web.json_response(out)

async def handle_process_image(req: web.Request) -> web.Response:
    body = await req.json()
    raw = base64.b64decode(body["data_b64"])
    width, height = _clamp_dims(body)
    img = process_image_studio(
        raw,
        width,
        height,
        fit=body.get("fit", "cover"),
        brightness=float(body.get("brightness", 1.0)),
        contrast=float(body.get("contrast", 1.0)),
        saturation=float(body.get("saturation", 1.0)),
        colors=int(body.get("colors", 64)),
        dither=bool(body.get("dither", False)),
        bg=_parse_hex_rgb(body.get("bg", "#000000")),
    )
    rgb = img.tobytes()
    ystp = encode_ystp01([rgb], width, height)
    est_s = state.transport.estimate_transfer_seconds(len(ystp)) if state.transport else round(len(ystp) / 3500.0, 2)
    out: Dict[str, Any] = {
        "ok": True,
        "ystp_bytes": len(ystp),
        "estimated_s": est_s,
        "frame_b64": base64.b64encode(rgb).decode("ascii"),
    }
    if body.get("send"):
        src = _detect_req_source(req)
        return await _present_or_error(
            functools.partial(build_image_program_frames, ystp, width, height),
            out, label="Image Studio",
            now_playing=dict(kind="canvas", title="Photo", subtitle=f"Image Studio · via {src}", source=src),
        )
    return web.json_response(out)

async def handle_upload_video(req: web.Request) -> web.Response:
    body = await req.json()
    raw = base64.b64decode(body["data_b64"])
    filename = Path(str(body.get("filename", "clip.mp4"))).name
    width, height = _clamp_dims(body)
    try:
        gif_bytes = convert_video_to_gif(
            raw,
            filename,
            width,
            height,
            start_s=float(body.get("start_s", 0.0)),
            duration_s=max(0.2, min(15.0, float(body.get("duration_s", 3.0)))),
            fps=max(1, min(25, int(body.get("fps", 10)))),
        )
    except Exception as exc:
        return web.json_response({"error": str(exc)}, status=500)

    est_s = state.transport.estimate_transfer_seconds(len(gif_bytes)) if state.transport else round(len(gif_bytes) / 3500.0, 2)
    out: Dict[str, Any] = {
        "ok": True,
        "gif_bytes": len(gif_bytes),
        "estimated_s": est_s,
        "gif_b64": base64.b64encode(gif_bytes).decode("ascii"),
    }
    if body.get("send"):
        src = _detect_req_source(req)
        return await _present_or_error(
            functools.partial(build_gif_program_frames, gif_bytes, width, height),
            out, label="Video GIF",
            now_playing=dict(kind="gif", title="Video Clip", subtitle=f"{filename} · via {src}",
                             preview_url="data:image/gif;base64," + out["gif_b64"], source=src),
        )
    return web.json_response(out)

async def handle_extract_palette(req: web.Request) -> web.Response:
    body = await req.json()
    raw = base64.b64decode(body["data_b64"])
    colors = extract_palette(raw, n_colors=int(body.get("colors", 12)))
    return web.json_response({"ok": True, "palette": colors})

async def handle_widget_frame(req: web.Request) -> web.Response:
    """Render a connection-dependent local live widget card (Pomodoro, System, Now Playing, Focus, Info)."""
    body = await req.json()
    kind = body.get("kind", "focus")
    width, height = _clamp_dims(body)
    fg = _parse_hex_rgb(body.get("fg", "#38bdf8"))
    accent = _parse_hex_rgb(body.get("accent", "#f43f5e"))
    bg = _parse_hex_rgb(body.get("bg", "#090b10"))

    img = Image.new("RGB", (width, height), bg)
    draw = ImageDraw.Draw(img)

    if kind == "pomodoro":
        rem = max(0, int(body.get("remaining_s", 1500)))
        tot = max(1, int(body.get("total_s", 1500)))
        label = (body.get("label") or "FOCUS").upper()[:10]
        mm, ss = divmod(rem, 60)
        _draw_centered_text(img, label, 8, accent, scale=1)
        _draw_centered_text(img, f"{mm:02d}:{ss:02d}", 24, fg, scale=2 if width >= 48 else 1)
        pct = rem / tot
        draw.rectangle([6, height - 12, width - 7, height - 7], outline=(55, 65, 85))
        draw.rectangle([7, height - 11, 7 + int((width - 15) * pct), height - 8], fill=accent)
    else:
        title = "".join(c for c in (body.get("title") or "FOCUS").upper() if c in _FONT_3X5)[:12]
        subtitle = "".join(c for c in (body.get("subtitle") or "DO NOT DISTURB").upper() if c in _FONT_3X5)[:14]
        draw.rounded_rectangle([2, 2, width - 3, height - 3], radius=6, outline=accent, width=2)
        _draw_centered_text(img, title, height // 2 - 10, fg, scale=1)
        _draw_centered_text(img, subtitle, height // 2 + 4, (220, 230, 245), scale=1)

    raw = img.tobytes()
    out: Dict[str, Any] = {"ok": True, "kind": kind, "frame_b64": base64.b64encode(raw).decode("ascii")}
    if body.get("send"):
        src = _detect_req_source(req)
        pbuf = io.BytesIO()
        img.save(pbuf, format="PNG")
        return await _present_or_error(
            functools.partial(build_image_program_frames, encode_ystp01([raw], width, height), width, height),
            out, label=f"Widget: {kind}",
            now_playing=dict(kind="canvas", title=f"{str(kind).replace('_', ' ').title()} Widget", subtitle=f"via {src}",
                             preview_url="data:image/png;base64," + base64.b64encode(pbuf.getvalue()).decode("ascii"),
                             source=src),
        )
    return web.json_response(out)

async def _auto_reconnect_loop() -> None:
    """Background watchdog: automatically recovers BLE connection after sleep/wake or display power-cycle."""
    while True:
        await asyncio.sleep(6.0)
        if not state.auto_reconnect or not state.last_ble_address:
            continue
        if state.mode == "ble" and state.transport and state.transport.is_connected:
            continue
        async with state.lock:
            if not state.auto_reconnect or (state.transport and state.transport.is_connected):
                continue
            try:
                t = BleTransport()
                state.attach_logger(t)
                await t.connect(state.last_ble_address)
                state.transport = t
                state.mode = "ble"
                state.address = state.last_ble_address
                state.device_name = state.last_ble_name or state.last_ble_address
                resp = await t.send_frame(cmd_get_dev_info_all(sno=t.next_sno()))
                if resp and resp.get("data"):
                    data = resp["data"]
                    if "dev_info" in data:
                        state.device_info = data["dev_info"].__dict__
                    if "param_dev" in data and data["param_dev"]:
                        state.width = data["param_dev"].width
                        state.height = data["param_dev"].height
                t.set_profile(recommend_profile(state.device_name or "", state.device_info.get("version", "")))
                await _resync_after_connect()
                log.info("Auto-reconnected to %s", state.device_name)
                state.broadcast_soon("status_update", state.status_dict())
            except Exception as exc:
                log.warning("Auto-reconnect to %s failed: %s", state.last_ble_address, exc)
                try:
                    await t.disconnect()
                except Exception:
                    log.exception("Cleanup disconnect after failed auto-reconnect failed")
                if state.transport is t:
                    state.transport = None

async def _work_scheduler_tick(failed_rule_id: Optional[str] = None) -> Optional[str]:
    """One pass of the 24h schedule. Returns the id of a rule that failed (logged once), else None."""
    sched = _load_work_schedule()
    if not sched.get("enabled", True) or sched.get("device_mode"):
        return failed_rule_id  # disabled, or the on-device Flash schedule is in charge
    if not state.transport or not state.transport.is_connected:
        return failed_rule_id
    matched = _match_schedule_rule(sched.get("rules", []), datetime.datetime.now())
    if not matched:
        return failed_rule_id
    rule_id = matched.get("id")
    if not rule_id or rule_id == state.last_applied_rule_id:
        return failed_rule_id
    try:
        await _apply_schedule_rule(matched, source="Schedule")
    except DisplayNotConnected:
        return failed_rule_id
    except Exception:
        if failed_rule_id != rule_id:  # log once per rule, retry silently every tick
            log.exception("Applying schedule rule '%s' failed; will retry", matched.get("name"))
        return rule_id
    return None

async def _work_scheduler_loop() -> None:
    """Periodically evaluate the time & day work-mode schedule and auto-switch the display."""
    failed_rule_id: Optional[str] = None
    while True:
        await asyncio.sleep(20.0)
        try:
            failed_rule_id = await _work_scheduler_tick(failed_rule_id)
        except asyncio.CancelledError:
            raise
        except Exception:
            log.exception("Work scheduler tick failed")

def _build_schedule_summary(now: Optional[datetime.datetime] = None) -> Dict[str, Any]:
    """Compute what is scheduled right now and what comes up next for synced display across all devices."""
    now = now or datetime.datetime.now()
    sched = _load_work_schedule()
    rules = sched.get("rules", [])
    active = _match_schedule_rule(rules, now)
    day_key = DAY_KEYS[now.weekday()]
    cur_min = now.hour * 60 + now.minute
    next_rule = None
    best_delta = 10**9
    for r in rules:
        if not r.get("enabled", True) or day_key not in r.get("days", []):
            continue
        s_min = _hhmm_to_min(r.get("start", "00:00"))
        if s_min > cur_min and (s_min - cur_min) < best_delta:
            best_delta = s_min - cur_min
            next_rule = r
    return {
        "enabled": bool(sched.get("enabled", True)),
        "active": _rule_brief(active),
        "next": _rule_brief(next_rule),
        "flashed_at": sched.get("flashed_at"),
        "flashed_count": sched.get("flashed_count", 0),
        "device_mode": bool(sched.get("device_mode", False)),
        "device_schedule_active": state.device_schedule_active,
    }

def _clock_regions_or_default(shape: str, w: int, h: int, fg: tuple, accent: tuple, bg: tuple) -> List[Dict[str, Any]]:
    return _build_hw_clock_regions(shape or "hw_neon_ring", w, h, fg, accent, bg) or [
        {"template": "{hh}:{mm}", "x": 6, "y": 16, "w": w - 12, "h": 21, "color": fg, "bg_color": bg, "font_size": 16},
        {"template": "{MM}/{DD}", "x": 10, "y": 37, "w": w - 20, "h": 16, "color": accent, "bg_color": bg, "font_size": 12},
    ]

async def handle_work_schedule_flash_device(req: web.Request) -> web.Response:
    """
    POST /api/work_schedule/flash_device — store enabled schedule rules in the display's
    on-board Flash (Slots 4..8) with TLV 0x16 (PERIOD_PRO) windows, so the panel switches
    on its own RTC even with the computer offline. Live content (Slots 1-2) and alerts (Slot 3)
    never overlap these slots. Disabled unless DEVICE_SCHEDULE_ENABLED (see its comment).
    """
    if not DEVICE_SCHEDULE_ENABLED:
        return web.json_response({"error": DEVICE_SCHEDULE_DISABLED_MSG, "disabled": True}, status=409)
    body = await req.json() if req.body_exists else {}
    start_date = str(body.get("start_date") or datetime.date.today().isoformat()).strip()
    end_date = str(body.get("end_date") or "2099-12-31").strip()
    try:
        datetime.date.fromisoformat(start_date)
        datetime.date.fromisoformat(end_date)
    except ValueError:
        return web.json_response({"error": "start_date/end_date must be YYYY-MM-DD"}, status=400)
    sched = _load_work_schedule()
    day_to_num = {k: i + 1 for i, k in enumerate(DAY_KEYS)}

    skipped: List[Dict[str, str]] = []
    planned: List[Dict[str, Any]] = []
    for rule in sched.get("rules", []):
        if not rule.get("enabled", True):
            continue
        name = rule.get("name", rule.get("target", "Rule"))
        if rule.get("kind") not in ("gif", "hw_clock"):
            skipped.append({"name": name, "reason": "Power-off rules can't run on-device; use the display's power schedule"})
            continue
        if rule.get("kind") == "gif" and _resolve_gif(rule.get("target", "")) is None:
            skipped.append({"name": name, "reason": "GIF not found"})
            continue
        progs = _rule_device_programs(rule)
        if len(planned) + len(progs) > len(SCHEDULE_SLOTS):
            skipped.append({"name": name, "reason": f"Only {len(SCHEDULE_SLOTS)} on-device slots"})
            continue
        planned.extend({"rule": rule, **prog} for prog in progs)
    if not planned:
        return web.json_response({"error": "No enabled GIF or Clock rules to flash", "skipped": skipped}, status=400)

    flashed: List[Dict[str, Any]] = []
    try:
        _require_transport()
        async with state.lock:
            t = _require_transport()
            await _ensure_exit_modal_mode()
            await t.send_frame(cmd_sync_time(sno=t.next_sno()))
            # Clear stale schedule programs from an earlier flash before writing new ones
            await t.send_frame(cmd_delete_programs(list(SCHEDULE_SLOTS), sno=t.next_sno()))
            for slot, item in zip(SCHEDULE_SLOTS, planned):
                rule = item["rule"]
                weekdays = [day_to_num[d] for d in item["days"]] or list(range(1, 8))
                period_tlv = encode_period_pro_tlv(item["windows"], weekdays=weekdays, start_date=start_date, end_date=end_date)
                if rule["kind"] == "gif":
                    gif_path = _resolve_gif(rule["target"])
                    assert gif_path is not None
                    wire_frames = build_gif_program_frames(
                        gif_path.read_bytes(), state.width, state.height,
                        program_id=slot, start_sno=t.next_sno(), show_now=False, data_save=0,
                        period_pro_tlv=period_tlv,
                    )
                else:
                    fg = _parse_hex_rgb(rule.get("color", "#38bdf8"))
                    accent = _parse_hex_rgb(rule.get("accent", "#ec4899"))
                    bg_res = _render_hw_clock_shape_bg(state.width, state.height, rule["target"], fg, accent, (0, 0, 0))
                    regions = _clock_regions_or_default(rule["target"], state.width, state.height, fg, accent, (0, 0, 0))
                    wire_frames = build_multi_region_hw_clock_frames(
                        regions, state.width, state.height,
                        program_id=slot, start_sno=t.next_sno(), show_now=False, data_save=0,
                        background_resource=bg_res, period_pro_tlv=period_tlv,
                    )
                _reserve_snos(t, wire_frames)
                await t.send_frames(wire_frames, label=f"Flash Slot {slot}: {rule.get('name', rule['target'])}")
                flashed.append({"slot": slot, "name": rule.get("name", rule["target"]), "days": item["days"], "windows": item["windows"]})
            await _start_device_schedule_locked(t)
    except DisplayNotConnected as exc:
        return web.json_response({"error": str(exc)}, status=400)
    except Exception as exc:
        log.exception("Flashing on-device schedule failed")
        return web.json_response({"error": f"Flashing stopped part-way: {exc}", "flashed": flashed, "skipped": skipped}, status=500)

    sched["flashed_at"] = datetime.datetime.now().strftime("%Y-%m-%d %H:%M")
    sched["flashed_count"] = len(flashed)
    sched["device_mode"] = True
    _save_work_schedule(sched)
    state.set_now_playing(
        "schedule", f"On-Device Schedule ({len(flashed)} slots)",
        subtitle=f"{start_date} → {end_date} · Runs offline on display RTC",
        source="Device Flash",
    )
    return web.json_response({"ok": True, "flashed": flashed, "skipped": skipped, "start_date": start_date, "end_date": end_date})

async def _start_device_schedule_locked(t: Any) -> None:
    """Hand the panel to its Flash schedule. Caller holds `state.lock`.
    Live slots are removed so sequence playback (model 0) only cycles the scheduled programs."""
    await _end_temp_alert(restore_previous=False)
    # Switch to sequence playback FIRST, then remove the live slots: deleting the program
    # that is on screen could flash the factory intro (zero-flicker rule).
    await t.send_frame(cmd_pgm_play(model=0, index=0, sno=t.next_sno()))
    await t.send_frame(cmd_delete_programs(list(LIVE_SLOTS), sno=t.next_sno()))
    state.active_slot = LIVE_SLOTS[1]  # next manual upload re-creates Slot 1 first (position order)
    state.live_content_key = None
    state.device_schedule_active = True
    state.save_display_state()

async def handle_work_schedule_device_mode(req: web.Request) -> web.Response:
    """POST {"action": "resume"} hands control back to the on-device schedule;
    {"action": "stop"} deletes it from the panel and returns control to the app scheduler."""
    body = await req.json()
    action = str(body.get("action", ""))
    if action == "resume" and not DEVICE_SCHEDULE_ENABLED:
        return web.json_response({"error": DEVICE_SCHEDULE_DISABLED_MSG, "disabled": True}, status=409)
    sched = _load_work_schedule()
    try:
        _require_transport()
        async with state.lock:
            t = _require_transport()
            await _exit_modal_mode()
            if action == "resume":
                if not sched.get("flashed_count"):
                    return web.json_response({"error": "No on-device schedule has been flashed yet"}, status=400)
                await _start_device_schedule_locked(t)
                sched["device_mode"] = True
            elif action == "stop":
                await t.send_frame(cmd_delete_programs(list(SCHEDULE_SLOTS), sno=t.next_sno()))
                state.device_schedule_active = False
                state.save_display_state()
                sched.update(device_mode=False, flashed_count=0, flashed_at=None)
            else:
                return web.json_response({"error": "action must be 'resume' or 'stop'"}, status=400)
    except DisplayNotConnected as exc:
        return web.json_response({"error": str(exc)}, status=400)
    _save_work_schedule(sched)
    if action == "resume":
        state.set_now_playing("schedule", "On-Device Schedule", subtitle="Runs offline on display RTC", source="Device Flash")
    else:
        state.last_applied_rule_id = None  # let the app scheduler apply the current rule again
        state.broadcast_soon("status_update", state.status_dict())
    return web.json_response({"ok": True, "device_mode": bool(sched.get("device_mode"))})

async def _apply_schedule_rule(
    rule: Dict[str, Any],
    *,
    source: str = "Schedule",
    track: bool = True,
) -> Dict[str, Any]:
    """Apply one schedule/context rule through the double-buffered present_program() path."""
    _require_transport()
    kind = str(rule.get("kind", "gif"))
    target = str(rule.get("target", ""))
    bri = rule.get("brightness")
    name = str(rule.get("name", target))

    async with state.lock:
        t = _require_transport()
        if kind == "power_off":
            await _ensure_exit_modal_mode()
            await t.send_frame(cmd_set_power(False, sno=t.next_sno()))
            state.power_on = False
        else:
            if not state.power_on:
                await t.send_frame(cmd_set_power(True, sno=t.next_sno()))
                state.power_on = True
            if bri is not None:
                lvl = max(1, min(15, int(bri)))
                await t.send_frame(cmd_set_brightness(lvl, sno=t.next_sno()))
                state.brightness = lvl

    if kind == "power_off":
        state.set_now_playing("power", name, subtitle=f"Screen off · via {source}", source=source)
    elif kind == "gif":
        path = _resolve_gif(target)
        if path is None:
            raise FileNotFoundError(f"Scheduled GIF not found: {target}")
        pretty = gif_meta(path.name)["label"]
        await present_program(
            functools.partial(build_gif_program_frames, path.read_bytes(), state.width, state.height),
            label=f"Schedule: {name}",
            now_playing=dict(kind="gif", title=pretty, subtitle=f"{name} · via {source}",
                             preview_url=_gif_url(path), source=source),
        )
    elif kind == "hw_clock":
        w, h = state.width, state.height
        shape = target or "hw_neon_ring"
        fg = _parse_hex_rgb(rule["color"]) if rule.get("color") else (0, 240, 255)
        accent = _parse_hex_rgb(rule["accent"]) if rule.get("accent") else (255, 43, 214)
        bg = (0, 0, 0)
        bg_resource = _render_hw_clock_shape_bg(w, h, shape, fg, accent, bg)
        regions = _clock_regions_or_default(shape, w, h, fg, accent, bg)
        fg_hex = "#%02x%02x%02x" % fg
        acc_hex = "#%02x%02x%02x" % accent
        await present_program(
            functools.partial(build_multi_region_hw_clock_frames, regions, w, h, background_resource=bg_resource),
            label=f"Schedule: {name}", sync_time=True,
            now_playing=dict(
                kind="clock", title=shape.replace("hw_", "").replace("_", " ").title() + " Clock",
                subtitle=f"{name} · via {source}",
                preview_url=f"/api/hw_clock_preview/{shape}?color={urllib.parse.quote(fg_hex)}&accent={urllib.parse.quote(acc_hex)}",
                source=source,
            ),
        )
    else:
        raise ValueError(f"Unknown rule kind: {kind}")

    if track:
        state.last_applied_rule_id = rule.get("id")
    state.broadcast_soon("status_update", state.status_dict())
    state.broadcast_soon("schedule_update", {"active_rule_id": state.last_applied_rule_id, "rule": rule})
    return {"ok": True, "applied": rule}

SCHEDULE_PRESETS: Dict[str, List[Dict[str, Any]]] = {
    "workday": DEFAULT_WORK_SCHEDULE["rules"],
    "minimal_clock": [
        {"id": "mc_day", "enabled": True, "name": "Daytime Live Clock", "days": ["mon", "tue", "wed", "thu", "fri", "sat", "sun"], "start": "08:00", "end": "20:00", "kind": "hw_clock", "target": "hw_neon_ring", "brightness": 12},
        {"id": "mc_eve", "enabled": True, "name": "Evening Dim Clock", "days": ["mon", "tue", "wed", "thu", "fri", "sat", "sun"], "start": "20:00", "end": "23:00", "kind": "hw_clock", "target": "hw_minimal_big", "brightness": 5},
        {"id": "mc_off", "enabled": True, "name": "Night Power Off", "days": ["mon", "tue", "wed", "thu", "fri", "sat", "sun"], "start": "23:00", "end": "08:00", "kind": "power_off", "target": "", "brightness": 2},
    ],
    "creator": [
        {"id": "cr_prep", "enabled": True, "name": "Morning Coffee", "days": ["mon", "tue", "wed", "thu", "fri"], "start": "08:30", "end": "10:00", "kind": "gif", "target": "13_mode_coffee_break.gif", "brightness": 10},
        {"id": "cr_air", "enabled": True, "name": "On Air / Recording", "days": ["mon", "tue", "wed", "thu", "fri"], "start": "10:00", "end": "13:00", "kind": "gif", "target": "11_mode_on_air_meeting.gif", "brightness": 14},
        {"id": "cr_edit", "enabled": True, "name": "Deep Focus Edit", "days": ["mon", "tue", "wed", "thu", "fri"], "start": "13:00", "end": "18:00", "kind": "gif", "target": "09_mode_deep_focus.gif", "brightness": 12},
        {"id": "cr_game", "enabled": True, "name": "Evening Gaming", "days": ["mon", "tue", "wed", "thu", "fri", "sat", "sun"], "start": "18:00", "end": "23:00", "kind": "gif", "target": "15_mode_gaming_chill.gif", "brightness": 11},
        {"id": "cr_night", "enabled": True, "name": "Night / Done", "days": ["mon", "tue", "wed", "thu", "fri", "sat", "sun"], "start": "23:00", "end": "08:30", "kind": "gif", "target": "18_mode_done_offline.gif", "brightness": 2},
    ],
}

def _schedule_response(sched: Dict[str, Any], **extra: Any) -> web.Response:
    now = datetime.datetime.now()
    payload = {
        "enabled": bool(sched.get("enabled", True)),
        "rules": sched.get("rules", []),
        "matched_rule": _match_schedule_rule(sched.get("rules", []), now),
        "active_rule_id": state.last_applied_rule_id,
        "device_mode": bool(sched.get("device_mode", False)),
        "flashed_count": sched.get("flashed_count", 0),
        "device_slots": len(SCHEDULE_SLOTS),
        "now": now.strftime("%a %H:%M"),
        "now_day": DAY_KEYS[now.weekday()],
        "now_minutes": now.hour * 60 + now.minute,
    }
    payload.update(extra)
    return web.json_response(payload)

async def handle_work_schedule(req: web.Request) -> web.Response:
    if req.method == "GET":
        paths = _all_gif_paths()
        return _schedule_response(
            _load_work_schedule(),
            available_gifs=[p.name for p in paths],
            gif_labels={p.name: gif_meta(p.name)["label"] for p in paths},
        )
    body = await req.json()
    sched = _load_work_schedule()
    if "enabled" in body:
        sched["enabled"] = bool(body["enabled"])
    if "rules" in body:
        raw_rules = body["rules"]
        if not isinstance(raw_rules, list):
            return web.json_response({"error": "rules must be a list"}, status=400)
        if len(raw_rules) > MAX_RULES:
            return web.json_response({"error": f"Too many rules (max {MAX_RULES})"}, status=400)
        try:
            sched["rules"] = [_normalize_rule(r, i, strict=True) for i, r in enumerate(raw_rules)]
        except (ValueError, TypeError) as exc:
            return web.json_response({"error": str(exc)}, status=400)
    _save_work_schedule(sched)
    state.broadcast_soon("schedule_update", {"active_rule_id": state.last_applied_rule_id})
    state.broadcast_soon("status_update", state.status_dict())
    return _schedule_response(sched, ok=True)

async def handle_work_schedule_apply(_req: web.Request) -> web.Response:
    sched = _load_work_schedule()
    matched = _match_schedule_rule(sched.get("rules", []))
    if not matched:
        return web.json_response({"error": "No schedule rule matches the current day & time"}, status=404)
    try:
        return web.json_response(await _apply_schedule_rule(matched, source="Schedule"))
    except DisplayNotConnected as exc:
        return web.json_response({"error": str(exc)}, status=400)
    except Exception as exc:
        log.exception("Applying schedule rule failed")
        return web.json_response({"error": str(exc)}, status=500)

async def handle_work_schedule_test_rule(req: web.Request) -> web.Response:
    body = await req.json()
    raw = body.get("rule") if isinstance(body, dict) else None
    if not isinstance(raw, dict):
        return web.json_response({"error": "Missing rule object"}, status=400)
    try:
        rule = _normalize_rule(raw, 0, strict=True)
        return web.json_response(await _apply_schedule_rule(rule, source=_detect_req_source(req), track=False))
    except DisplayNotConnected as exc:
        return web.json_response({"error": str(exc)}, status=400)
    except (ValueError, TypeError, FileNotFoundError) as exc:
        return web.json_response({"error": str(exc)}, status=400)
    except Exception as exc:
        log.exception("Testing schedule rule failed")
        return web.json_response({"error": str(exc)}, status=500)

async def handle_work_schedule_preset(req: web.Request) -> web.Response:
    body = await req.json()
    preset = str(body.get("preset", "workday"))
    if preset not in SCHEDULE_PRESETS:
        return web.json_response({"error": f"Unknown preset: {preset}"}, status=400)
    sched = _load_work_schedule()
    sched["rules"] = [_normalize_rule(r, i, strict=False) for i, r in enumerate(SCHEDULE_PRESETS[preset])]
    _save_work_schedule(sched)
    state.broadcast_soon("schedule_update", {"active_rule_id": state.last_applied_rule_id})
    return _schedule_response(sched, ok=True, preset=preset)

async def _flash_temporary_gif(
    gif_bytes: bytes, label: str, duration_s: float = 10.0, brightness: Optional[int] = None
) -> Dict[str, Any]:
    """
    Show a temporary alert from RAM Slot 3 and restore the visible live slot after `duration_s`
    (duration_s <= 0 keeps the alert until the next upload). The live slots are never touched,
    so restoring is just a switch back + deleting Slot 3.
    """
    _require_transport()
    duration_s = float(duration_s)
    if duration_s > 0:
        duration_s = max(1.0, min(3600.0, duration_s))
    async with state.lock:
        t = _require_transport()
        _cancel_alert_restore()  # safe: we hold the lock, so the old restore is not mid-frame
        await _exit_modal_mode()
        if not state.power_on:
            await t.send_frame(cmd_set_power(True, sno=t.next_sno()))
            state.power_on = True
            state.alert_powered_on = True  # the screen was off (e.g. Night): turn it off again on restore
        if brightness is not None:
            await t.send_frame(cmd_set_brightness(max(1, min(15, int(brightness))), sno=t.next_sno()))
            state.alert_brightness_changed = True  # state.brightness keeps the level to restore
        if state.temp_alert_active:
            # Never rewrite the visible program (the panel may flash its factory screen): step back
            # to the live slot for a moment, then replace the alert.
            await t.send_frame(cmd_dispatch_program(state.active_slot, sno=t.next_sno()))
            await t.send_frame(cmd_pgm_play(model=1, index=(state.active_slot - 1) & 0xFF, sno=t.next_sno()))
        # RAM over a Flash program corrupts the panel's program list (see LIVE_SLOTS notes),
        # so clear Slot 3 (e.g. a leftover from an old on-device schedule) before writing to RAM.
        await t.send_frame(cmd_delete_programs([ALERT_SLOT], sno=t.next_sno()))
        wire_frames = build_gif_program_frames(
            gif_bytes, state.width, state.height, program_id=ALERT_SLOT,
            start_sno=t.next_sno(), show_now=False, data_save=1,
        )
        _reserve_snos(t, wire_frames)
        res = await t.send_frames(wire_frames, label=label)
        await t.send_frame(cmd_dispatch_program(ALERT_SLOT, sno=t.next_sno()))
        await t.send_frame(cmd_pgm_play(model=1, index=(ALERT_SLOT - 1) & 0xFF, sno=t.next_sno()))
        state.temp_alert_active = True
        state.save_display_state()
        if duration_s > 0:
            state.notify_restore_task = asyncio.create_task(_restore_after_alert(duration_s))
    return {"ok": True, "wire_frames": len(wire_frames), "duration_s": duration_s, "last_ack": res[-1] if res else None}

async def _restore_after_alert(delay_s: float) -> None:
    me = asyncio.current_task()
    await asyncio.sleep(delay_s)
    async with state.lock:
        if state.notify_restore_task is not me:
            return  # superseded by a newer alert or an upload
        state.notify_restore_task = None
        try:
            # If BLE is down, the flag stays set and _resync_after_connect() restores on reconnect.
            await _end_temp_alert(restore_previous=True)
        except Exception:
            log.exception("Restoring display after alert failed")

async def handle_notify(req: web.Request) -> web.Response:
    """POST /api/notify — Flash a temporary 64x64 alert on the panel, then restore Slot 1."""
    body = await req.json() if req.can_read_body else {}
    title = str(body.get("title", "DONE")).strip()[:10]
    subtitle = str(body.get("subtitle", "")).strip()[:10]
    style = str(body.get("style", "success")).strip().lower()
    duration_s = float(body.get("duration_s", 10))
    bri = body.get("brightness")
    try:
        gif_bytes = render_notification_gif(title=title, subtitle=subtitle, style=style, size=state.width)
        res = await _flash_temporary_gif(gif_bytes, label=f"Alert: {title}", duration_s=duration_s, brightness=bri)
        return web.json_response(res)
    except Exception as exc:
        return web.json_response({"error": str(exc)}, status=500)

async def _upload_weather_clock(city: str, source: str = "App", *, dedupe: bool = False) -> Dict[str, Any]:
    _require_transport()
    wx = await asyncio.to_thread(fetch_open_meteo_weather, city)
    state.weather_cache = {**wx, "ts": round(time.time(), 1)}
    bg_gif = render_weather_clock_bg_gif(wx["temp_c"], wx["kind"], wx["city"], size=state.width)
    w, h = state.width, state.height
    regions = [
        {"template": "{hh}:{mm}", "x": 4, "y": 4, "w": w - 8, "h": 24, "color": (255, 255, 255), "bg_color": (0, 0, 0), "font_size": 16},
    ]
    b64_prev = "data:image/gif;base64," + base64.b64encode(bg_gif).decode("ascii")
    res = await present_program(
        functools.partial(build_multi_region_hw_clock_frames, regions, w, h, background_resource=bg_gif, bg_mode="behind"),
        label=f"Weather: {wx['city']} {wx['temp_c']}C",
        content_key=_content_key("rtc_clock", w, h, regions, bg_gif) if dedupe else None,
        sync_time=True,
        now_playing=dict(
            kind="clock", title=f"Weather Clock · {wx['city']} {wx['temp_c']}°C",
            subtitle=f"{wx['kind'].replace('_', ' ').title()} · via {source}",
            active_pin="pinWxClock", preview_url=b64_prev, overlay_clock=True, source=source,
        ),
    )
    return {**res, "weather": wx}

async def handle_weather_clock(req: web.Request) -> web.Response:
    body = await req.json() if req.can_read_body else {}
    cfg = _load_smart_config()
    city = str(body.get("city") or cfg.get("weather_city") or "").strip()[:80]
    if not city:
        return web.json_response({"error": "Type a city name first"}, status=400)
    if city != cfg.get("weather_city"):
        settings_store.update_settings({"weather_city": city})
    try:
        res = await _upload_weather_clock(city, source=_detect_req_source(req))
        return web.json_response(res)
    except Exception as exc:
        return web.json_response({"error": str(exc)}, status=500)

class _Ticker:
    """Logs the first failure of a periodic step (and recovery), not every 15 s retry."""

    def __init__(self) -> None:
        self.failing: Set[str] = set()

    async def run(self, name: str, coro: Any) -> bool:
        try:
            await coro
        except DisplayNotConnected:
            return False
        except asyncio.CancelledError:
            raise
        except Exception:
            if name not in self.failing:
                log.exception("Smart watcher step '%s' failed (will keep retrying quietly)", name)
                self.failing.add(name)
            return False
        if name in self.failing:
            log.info("Smart watcher step '%s' recovered", name)
            self.failing.discard(name)
        return True

async def shutdown_ble(reason: str = "shutdown", lock_timeout: float = 8.0) -> None:
    """
    Gracefully disconnect BLE (docs/hardware/safety.md, rule 5). Safe to call more than once.
    Stops auto-reconnect, cancels any in-flight transfer between frames, waits for the BLE
    lock so a frame is never cut in half, then disconnects.
    """
    state.auto_reconnect = False
    t = state.transport
    if t is None:
        return
    t.cancel_transfer()
    acquired = False
    try:
        try:
            await asyncio.wait_for(state.lock.acquire(), timeout=lock_timeout)
            acquired = True
        except asyncio.TimeoutError:
            log.warning("BLE lock still busy after %.1fs during %s; disconnecting anyway", lock_timeout, reason)
        if t.is_connected:
            log.info("Disconnecting BLE (%s)", reason)
            await t.disconnect()
    except Exception:
        log.exception("BLE disconnect during %s failed", reason)
    finally:
        if acquired:
            state.lock.release()

async def _shutdown_ble_hook(_app: web.Application) -> None:
    await _stop_bg_tasks(_app)
    await shutdown_ble("server shutdown")

def _is_port_free(host: str, port: int) -> bool:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            s.bind((host, port))
            return True
        except OSError:
            return False

def _describe_port_owner(port: int) -> str:
    try:
        out = subprocess.check_output(
            ["lsof", "-nP", f"-iTCP:{port}", "-sTCP:LISTEN"],
            stderr=subprocess.DEVNULL,
            text=True,
        ).strip()
        lines = out.splitlines()
        if len(lines) > 1:
            return lines[1]
    except Exception:
        pass
    return "unknown process"

def resolve_port(host: str, requested_port: int, *, strict: bool = False, max_tries: int = 20) -> int:
    if _is_port_free(host, requested_port):
        return requested_port

    owner = _describe_port_owner(requested_port)
    print(f"[!] Port {requested_port} on {host} is already in use ({owner}).", file=sys.stderr)
    if strict:
        raise RuntimeError(f"Port {requested_port} is already in use and --strict-port was specified.")

    for candidate in range(requested_port + 1, requested_port + 1 + max_tries):
        if _is_port_free(host, candidate):
            print(f"[i] Falling back to next free port: {candidate}", file=sys.stderr)
            return candidate
    raise RuntimeError(f"No free port found in range {requested_port}..{requested_port + max_tries}")

# ---------------------------------------------------------------------------
# Settings, favorites and playlist
# ---------------------------------------------------------------------------


async def handle_settings(req: web.Request) -> web.Response:
    if req.method == "GET":
        return web.json_response({
            "settings": settings_store.load_settings(),
            "weather_cache": state.weather_cache,
            "version": APP_VERSION,
            "lan_active": state.lan_enabled,
        })
    body = await req.json()
    if isinstance(body, dict) and ("lan_enabled" in body or "update_check" in body) and not lan_access._is_loopback_req(req):
        return web.json_response({"error": "Network settings can only be changed on the computer running LOY Pixel."}, status=403)
    try:
        cfg = settings_store.update_settings(body)
    except (TypeError, ValueError) as exc:
        return web.json_response({"error": str(exc)}, status=400)
    state.broadcast_soon("settings_update", cfg)
    return web.json_response({"ok": True, "settings": cfg})


_playlist_pos = {"index": 0}


async def _play_playlist_item(item: Dict[str, Any], source: str) -> Dict[str, Any]:
    rule = {
        "id": "playlist", "name": item.get("label") or item.get("target"),
        "kind": item.get("kind", "gif"), "target": item.get("target", ""),
    }
    for key in ("color", "accent"):
        if item.get(key):
            rule[key] = item[key]
    return await _apply_schedule_rule(rule, source=source, track=False)


async def handle_playlist_next(req: web.Request) -> web.Response:
    """POST /api/playlist/next: show the next playlist item now."""
    items = settings_store.playlist_items(settings_store.load_settings())
    if not items:
        return web.json_response({"error": "The playlist is empty"}, status=400)
    idx = _playlist_pos["index"] % len(items)
    _playlist_pos["index"] = idx + 1
    try:
        res = await _play_playlist_item(items[idx], _detect_req_source(req))
    except DisplayNotConnected as exc:
        return web.json_response({"error": str(exc)}, status=400)
    except FileNotFoundError as exc:
        return web.json_response({"error": str(exc)}, status=404)
    return web.json_response({**res, "index": idx})


# ---------------------------------------------------------------------------
# Programs on the panel (read-only inspection + safe delete)
# ---------------------------------------------------------------------------


async def handle_programs(req: web.Request) -> web.Response:
    """
    GET /api/programs — ask the panel which program slots hold content (pgm_key) and what its
    play queue is (pgm_play). Read-only. Evidence level: vendor-app decode by a third party;
    the response says `verified: false` until a LOY Pixel hardware run confirms it.
    """
    from loy_pixel.protocol import cmd_get_pgm_keys, cmd_get_pgm_play

    _require_transport()
    max_id = max(1, min(60, int(req.query.get("max", "12"))))
    async with state.lock:
        t = _require_transport()
        keys_resp = await t.send_frame(cmd_get_pgm_keys(list(range(1, max_id + 1)), sno=t.next_sno()), timeout=4.0)
        play_resp = await t.send_frame(cmd_get_pgm_play(sno=t.next_sno()), timeout=4.0)
    keys = ((keys_resp or {}).get("data") or {}).get("pgm_key") or {}
    play = ((play_resp or {}).get("data") or {}).get("pgm_play")
    roles = {s: "live" for s in LIVE_SLOTS}
    roles[ALERT_SLOT] = "alert"
    roles.update({s: "schedule" for s in SCHEDULE_SLOTS})
    roles[BENCHMARK_SLOT] = "benchmark"
    programs = []
    for row in keys.get("programs", []):
        pid = int(row["id_pro"])
        programs.append({**row, "role": roles.get(pid, "other"), "visible": pid == state.active_slot})
    return web.json_response({
        "programs": programs,
        "play_queue": play,
        "active_slot": state.active_slot,
        "simulated": state.mode == "mock",
        "verified": False,
        "note": "Slot occupancy comes from the panel's pgm_key answer (third-party decode, not yet hardware-verified by LOY Pixel).",
    })


# ---------------------------------------------------------------------------
# Background watcher: weather refresh + playlist rotation
# ---------------------------------------------------------------------------


async def _smart_watcher_loop() -> None:
    last_weather = 0.0
    last_playlist = time.monotonic()
    ticker = _Ticker()
    while True:
        await asyncio.sleep(15.0)
        try:
            if not state.transport or not state.transport.is_connected:
                continue
            cfg = settings_store.load_settings()
            sched = _load_work_schedule()
            if sched.get("device_mode"):
                continue  # the experimental on-device schedule is in charge
            now_mono = time.monotonic()
            schedule_rule_active = bool(sched.get("enabled") and _match_schedule_rule(sched.get("rules", [])))

            # Weather Clock: re-render only while it is what the panel shows.
            city = str(cfg.get("weather_city") or "").strip()
            if (cfg.get("weather_enabled") and city and state.now_playing.get("active_pin") == "pinWxClock"
                    and now_mono - last_weather >= int(cfg.get("weather_refresh_min", 30)) * 60):
                last_weather = now_mono
                await ticker.run("weather", _upload_weather_clock(city, source="Auto", dedupe=True))

            # Playlist: rotate while no schedule rule is active (the schedule wins).
            items = settings_store.playlist_items(cfg)
            if (cfg.get("playlist_enabled") and items and not schedule_rule_active
                    and now_mono - last_playlist >= int(cfg.get("playlist_interval_min", 30)) * 60):
                last_playlist = now_mono
                idx = _playlist_pos["index"] % len(items)
                _playlist_pos["index"] = idx + 1
                await ticker.run("playlist", _play_playlist_item(items[idx], "Playlist"))
        except asyncio.CancelledError:
            raise
        except Exception:
            log.exception("Watcher tick failed")


async def _start_bg_tasks(app: web.Application) -> None:
    app["reconnect_task"] = asyncio.create_task(_auto_reconnect_loop())
    app["scheduler_task"] = asyncio.create_task(_work_scheduler_loop())
    app["smart_task"] = asyncio.create_task(_smart_watcher_loop())


async def _stop_bg_tasks(app: web.Application) -> None:
    for key in ("reconnect_task", "scheduler_task", "smart_task"):
        task = app.get(key)
        if task and not task.done():
            task.cancel()
            try:
                await task
            except asyncio.CancelledError:
                pass


async def handle_compatibility(_req: web.Request) -> web.Response:
    from loy_pixel.hardware import COMPATIBILITY_DB, NOT_COMPATIBLE
    return web.json_response({"displays": COMPATIBILITY_DB, "not_compatible": NOT_COMPATIBLE})


async def handle_manifest_redirect(_req: web.Request) -> web.StreamResponse:
    return web.FileResponse(STATIC_DIR / "manifest.json")


async def handle_service_worker(_req: web.Request) -> web.StreamResponse:
    # Served from / so its scope covers the whole app.
    resp = web.FileResponse(STATIC_DIR / "sw.js")
    resp.headers["Cache-Control"] = "no-cache"
    return resp


async def _cache_headers(req: web.Request, resp: web.StreamResponse) -> None:
    """App files must revalidate (ETag) so an update never runs stale JavaScript; your own GIFs stay private."""
    if "Cache-Control" in resp.headers:
        return
    if req.path.startswith("/user_gifs/"):
        resp.headers["Cache-Control"] = "private, no-cache"
    elif req.path == "/" or req.path.startswith("/static/"):
        resp.headers["Cache-Control"] = "no-cache"


def create_app() -> web.Application:
    app = web.Application(
        client_max_size=32 * 1024 * 1024,
        middlewares=[errors_and_headers_middleware, lan_access.local_auth_middleware],
    )
    app.on_startup.append(_start_bg_tasks)
    # on_shutdown runs for SIGINT/SIGTERM (web.run_app) and AppRunner.cleanup() (desktop app)
    app.on_shutdown.append(_shutdown_ble_hook)
    app.on_cleanup.append(_stop_bg_tasks)
    app.on_response_prepare.append(_cache_headers)
    app[WEBVIEW_LOOPBACK_KEY] = {}
    r = app.router
    r.add_get("/", handle_index)
    r.add_get("/ws", handle_ws)
    r.add_get("/manifest.json", handle_manifest_redirect)
    r.add_get("/sw.js", handle_service_worker)
    r.add_static("/static", STATIC_DIR)
    if GIFS_DIR.exists():
        r.add_static("/gifs", GIFS_DIR)
    USER_GIFS_DIR.mkdir(parents=True, exist_ok=True)
    r.add_static("/user_gifs", USER_GIFS_DIR)
    lan_access.add_routes(r, on_password_changed=_close_phone_sockets)
    updater.add_routes(r)
    # Device
    r.add_get("/api/status", handle_status)
    r.add_get("/api/scan", handle_scan)
    r.add_post("/api/connect", handle_connect)
    r.add_post("/api/disconnect", handle_disconnect)
    r.add_post("/api/control", handle_control)
    r.add_post("/api/display/repair", handle_display_repair)
    r.add_get("/api/programs", handle_programs)
    r.add_get("/api/phone_connect", handle_phone_connect)
    # Content
    r.add_post("/api/upload_frames", handle_upload_frames)
    r.add_post("/api/upload_media", handle_upload_media)
    r.add_post("/api/upload_sequence", handle_upload_sequence)
    r.add_post("/api/process_image", handle_process_image)
    r.add_post("/api/upload_video", handle_upload_video)
    r.add_post("/api/extract_palette", handle_extract_palette)
    r.add_get("/api/procedural", handle_procedural)
    r.add_post("/api/procedural", handle_procedural)
    r.add_post("/api/avatar", handle_avatar)
    r.add_post("/api/widget_frame", handle_widget_frame)
    r.add_post("/api/export_gif", handle_export_gif)
    r.add_post("/api/send_text", handle_send_text)
    r.add_post("/api/qrcode", handle_qrcode)
    r.add_get("/api/gif_search", handle_gif_search)
    r.add_post("/api/gif_fetch_send", handle_gif_fetch_send)
    r.add_get("/api/gif_pack", handle_gif_pack_list)
    r.add_post("/api/gif_pack/send", handle_gif_pack_send)
    r.add_get("/api/library", handle_library_get)
    r.add_post("/api/library", handle_library_save)
    r.add_delete("/api/library/{id}", handle_library_delete)
    # Clocks
    r.add_post("/api/custom_clock", handle_custom_clock)
    r.add_post("/api/hw_text_clock", handle_hw_text_clock)
    r.add_get("/api/hw_clock_preview/{shape}", handle_hw_clock_preview)
    r.add_post("/api/weather_clock", handle_weather_clock)
    # Automation
    r.add_get("/api/work_schedule", handle_work_schedule)
    r.add_post("/api/work_schedule", handle_work_schedule)
    r.add_post("/api/work_schedule/apply", handle_work_schedule_apply)
    r.add_post("/api/work_schedule/test_rule", handle_work_schedule_test_rule)
    r.add_post("/api/work_schedule/preset", handle_work_schedule_preset)
    r.add_post("/api/work_schedule/flash_device", handle_work_schedule_flash_device)
    r.add_post("/api/work_schedule/device_mode", handle_work_schedule_device_mode)
    r.add_post("/api/playlist/next", handle_playlist_next)
    r.add_post("/api/notify", handle_notify)
    r.add_get("/api/settings", handle_settings)
    r.add_post("/api/settings", handle_settings)
    # Developer
    r.add_get("/api/packets", handle_packets)
    r.add_get("/api/transfer", handle_transfer_status)
    r.add_post("/api/transfer/cancel", handle_transfer_cancel)
    r.add_get("/api/ble_profile", handle_ble_profile)
    r.add_post("/api/ble_profile", handle_ble_profile)
    r.add_post("/api/benchmark", handle_benchmark)
    r.add_get("/api/diagnostics", handle_diagnostics)
    r.add_get("/api/compatibility", handle_compatibility)
    return app


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="loy-pixel serve", description="LOY Pixel local server (web UI + API)")
    parser.add_argument("--host", default="127.0.0.1", help="Bind host (default 127.0.0.1, this computer only)")
    parser.add_argument("--lan", action="store_true", help="Allow phones on your Wi-Fi (password protected; binds 0.0.0.0)")
    parser.add_argument("--port", type=int, default=18430, help="Port (default 18430)")
    parser.add_argument("--strict-port", action="store_true", help="Fail instead of picking the next free port")
    return parser


def main(argv: Optional[List[str]] = None) -> None:
    args = build_arg_parser().parse_args(argv)
    lan = args.lan or (args.host == "127.0.0.1" and bool(settings_store.load_settings().get("lan_enabled")))
    host = "0.0.0.0" if lan else args.host
    state.lan_enabled = host != "127.0.0.1"
    port = resolve_port(host, args.port, strict=args.strict_port)
    state.bound_port = port
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    app = create_app()
    print(f"LOY Pixel {APP_VERSION} running at http://127.0.0.1:{port}")
    if state.lan_enabled:
        print(f"Wi-Fi access (password required): http://{_detect_lan_ip()}:{port}")
    web.run_app(app, host=host, port=port, print=None)


if __name__ == "__main__":
    main()
