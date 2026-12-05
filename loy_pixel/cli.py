"""
LOY Pixel command line.

    loy-pixel serve                 # start the web UI + local API (default command)
    loy-pixel scan                  # list nearby LOY displays (Bluetooth)
    loy-pixel status                # what the running app is showing
    loy-pixel connect [ADDRESS]     # connect the running app (no address: last display; --mock: simulator)
    loy-pixel gif FILE_OR_PACK_NAME # send a GIF (a path, or a name from `loy-pixel gifs`)
    loy-pixel image PATH            # send a photo / PNG
    loy-pixel text "HELLO"          # scrolling text
    loy-pixel notify TITLE [SUB]    # temporary alert, then back to what was showing
    loy-pixel brightness 0-15
    loy-pixel power on|off
    loy-pixel clock [SHAPE]         # hardware-ticking clock face
    loy-pixel gifs                  # list the built-in GIF pack

Every command except `serve` and `scan` talks to a running LOY Pixel (desktop app or `loy-pixel serve`)
on this computer, so uploads use the same safe double-buffered path as the UI.
"""
from __future__ import annotations

import argparse
import asyncio
import base64
import json
import sys
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any, Dict, List, Optional

from loy_pixel import __version__

DEFAULT_URL = "http://127.0.0.1:18430"


class CliError(Exception):
    pass


def _call(base: str, path: str, body: Optional[Dict[str, Any]] = None, timeout: float = 120.0) -> Dict[str, Any]:
    data = None if body is None else json.dumps(body).encode("utf-8")
    req = urllib.request.Request(base.rstrip("/") + path, data=data, method="POST" if data is not None else "GET",
                                 headers={"Content-Type": "application/json", "X-LOY-Source": "CLI"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return json.loads(resp.read().decode("utf-8") or "{}")
    except urllib.error.HTTPError as exc:
        try:
            msg = json.loads(exc.read().decode("utf-8")).get("error")
        except Exception:
            msg = None
        raise CliError(msg or f"HTTP {exc.code}") from None
    except urllib.error.URLError:
        raise CliError(f"LOY Pixel is not running at {base}. Start the app or run `loy-pixel serve`.") from None


def _scan(timeout: float, include_all: bool) -> int:
    from loy_pixel.protocol import BleTransport

    devices = asyncio.run(BleTransport.scan(timeout=timeout, include_all=include_all))
    if not devices:
        print("No displays found. Check USB power and close the LOY phone app.")
        return 1
    for d in devices:
        print(f"{d.name or '(no name)':<20} {d.address}  {d.rssi} dBm")
    return 0


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="loy-pixel", description="LOY Pixel: control 64x64 LOY Bluetooth LED displays.")
    p.add_argument("--version", action="version", version=f"LOY Pixel {__version__}")
    p.add_argument("--url", default=DEFAULT_URL, help=f"Running LOY Pixel to talk to (default {DEFAULT_URL})")
    sub = p.add_subparsers(dest="cmd")

    sub.add_parser("serve", help="Start the web UI and local API (see `loy-pixel serve -h`)")

    s = sub.add_parser("scan", help="List nearby displays")
    s.add_argument("--timeout", type=float, default=5.0)
    s.add_argument("--all", action="store_true", help="Show every Bluetooth device")

    sub.add_parser("status", help="Show connection and what is playing")
    s = sub.add_parser("connect", help="Connect the running app to a display")
    s.add_argument("address", nargs="?", default="")
    s.add_argument("--mock", action="store_true", help="Use the simulator")
    sub.add_parser("disconnect", help="Disconnect from the display")

    s = sub.add_parser("gif", help="Send a GIF file or a pack GIF by name")
    s.add_argument("target")
    s = sub.add_parser("image", help="Send an image file")
    s.add_argument("path")
    s.add_argument("--fit", choices=["cover", "contain", "stretch"], default="cover")
    s = sub.add_parser("text", help="Send text")
    s.add_argument("text")
    s.add_argument("--color", default="#ffd23f")
    s.add_argument("--scroll", choices=["left", "right", "up", "static"], default="left")
    s = sub.add_parser("notify", help="Show a temporary alert")
    s.add_argument("title")
    s.add_argument("subtitle", nargs="?", default="")
    s.add_argument("--style", choices=["success", "info", "warning", "error"], default="info")
    s.add_argument("--seconds", type=float, default=10)
    s = sub.add_parser("brightness", help="Set brightness 0-15")
    s.add_argument("level", type=int)
    s = sub.add_parser("power", help="Turn the display on or off")
    s.add_argument("state", choices=["on", "off"])
    s = sub.add_parser("clock", help="Show a hardware-ticking clock")
    s.add_argument("shape", nargs="?", default="hw_neon_ring")
    s.add_argument("--color", default="#05d9e8")
    s.add_argument("--accent", default="#ff2a6d")
    sub.add_parser("gifs", help="List the built-in GIF pack")
    return p


def run(argv: Optional[List[str]] = None) -> int:
    argv = list(sys.argv[1:] if argv is None else argv)
    if not argv or (argv[0].startswith("--") and argv[0] not in ("--version", "--help", "--url")):
        argv = ["serve", *argv]  # `loy-pixel --lan` == `loy-pixel serve --lan`
    if argv[0] == "serve":
        from loy_pixel import server

        server.main(argv[1:])
        return 0
    args = build_parser().parse_args(argv)
    if args.cmd == "scan":
        return _scan(args.timeout, args.all)
    base = args.url
    try:
        if args.cmd == "status":
            st = _call(base, "/api/status")
            np_ = st.get("now_playing") or {}
            print(f"LOY Pixel {st.get('app_version')}")
            print(f"Connected: {'yes' if st.get('connected') else 'no'} ({st.get('mode') or '-'}) {st.get('device_name') or ''}")
            print(f"Brightness: {st.get('brightness')}  Power: {'on' if st.get('power_on') is not False else 'off'}")
            print(f"Showing: {np_.get('title') or '-'}")
        elif args.cmd == "connect":
            body: Dict[str, Any] = {"mock": True} if args.mock else ({"address": args.address} if args.address else {})
            st = _call(base, "/api/connect", body)
            print(f"Connected: {st.get('device_name') or st.get('address') or 'display'}")
        elif args.cmd == "disconnect":
            _call(base, "/api/disconnect", {})
            print("Disconnected")
        elif args.cmd == "gif":
            path = Path(args.target).expanduser()
            if path.is_file():
                _call(base, "/api/upload_media", {"data_b64": base64.b64encode(path.read_bytes()).decode(), "passthrough_gif": True})
            else:
                _call(base, "/api/gif_pack/send", {"file": args.target})
            print("Sent")
        elif args.cmd == "image":
            path = Path(args.path).expanduser()
            if not path.is_file():
                raise CliError(f"No such file: {path}")
            _call(base, "/api/process_image", {"data_b64": base64.b64encode(path.read_bytes()).decode(), "fit": args.fit, "send": True})
            print("Sent")
        elif args.cmd == "text":
            _call(base, "/api/send_text", {"text": args.text, "color": args.color, "scroll": args.scroll})
            print("Sent")
        elif args.cmd == "notify":
            _call(base, "/api/notify", {"title": args.title, "subtitle": args.subtitle, "style": args.style, "duration_s": args.seconds})
            print("Shown")
        elif args.cmd == "brightness":
            if not 0 <= args.level <= 15:
                raise CliError("Brightness must be 0-15")
            _call(base, "/api/control", {"action": "brightness", "level": args.level})
            print(f"Brightness {args.level}")
        elif args.cmd == "power":
            _call(base, "/api/control", {"action": "power", "on": args.state == "on"})
            print(f"Power {args.state}")
        elif args.cmd == "clock":
            _call(base, "/api/hw_text_clock", {"shape": args.shape, "color": args.color, "accent": args.accent})
            print(f"Clock {args.shape} sent")
        elif args.cmd == "gifs":
            for g in _call(base, "/api/gif_pack").get("gifs", []):
                print(f"{g['file']:<36} {g['label']}")
    except CliError as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 2
    return 0


def main() -> None:
    sys.exit(run())


if __name__ == "__main__":
    main()
