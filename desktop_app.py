#!/usr/bin/env python3
"""
LOY Pixel desktop app (macOS and Windows).

Runs the local server in a background thread and opens the UI in a native window (pywebview),
falling back to the default browser. On macOS it also adds a small menu bar item with LED
controls. The server listens on 127.0.0.1 only, unless the user turned on Wi-Fi access in
Settings or passes --lan.
"""
from __future__ import annotations

import argparse
import asyncio
import atexit
import json
import logging
import os
import sys
import threading
import time
import urllib.request
import webbrowser
from pathlib import Path

try:
    import truststore  # type: ignore

    truststore.inject_into_ssl()
except Exception:
    pass

PROJECT_ROOT = Path(__file__).resolve().parent
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from aiohttp import web  # noqa: E402

from loy_pixel import config as settings_store  # noqa: E402
from loy_pixel.server import APP_VERSION, create_app, resolve_port, shutdown_ble, state  # noqa: E402

# Long enough for an in-flight frame plus a graceful BLE disconnect.
SERVER_STOP_TIMEOUT_S = 12.0
log = logging.getLogger("loy_pixel.desktop")


def _run_server_thread(host: str, port: int, ready: threading.Event, stop: threading.Event) -> None:
    loop = asyncio.new_event_loop()
    asyncio.set_event_loop(loop)

    async def runner() -> None:
        state.lan_enabled = host != "127.0.0.1"
        state.bound_port = port
        app_runner = web.AppRunner(create_app())
        await app_runner.setup()
        await web.TCPSite(app_runner, host=host, port=port).start()
        ready.set()
        while not stop.is_set():
            await asyncio.sleep(0.25)
        # Always disconnect cleanly: an abrupt exit can leave the display half-connected.
        await shutdown_ble("desktop app exit")
        await app_runner.cleanup()

    try:
        loop.run_until_complete(runner())
    finally:
        loop.close()


def _stop(stop: threading.Event, thread: threading.Thread) -> None:
    stop.set()
    if thread.is_alive() and thread is not threading.current_thread():
        thread.join(timeout=SERVER_STOP_TIMEOUT_S)


def _post(base: str, path: str, body: dict) -> None:
    def run() -> None:
        try:
            req = urllib.request.Request(base + path, data=json.dumps(body).encode(), method="POST",
                                         headers={"Content-Type": "application/json", "X-LOY-Source": "Menu bar"})
            urllib.request.urlopen(req, timeout=60).read()
        except Exception:
            log.warning("Menu bar action %s failed", path, exc_info=True)

    threading.Thread(target=run, daemon=True).start()


def _status_line(base: str) -> str:
    try:
        with urllib.request.urlopen(f"{base}/api/status", timeout=2) as resp:
            st = json.loads(resp.read().decode())
    except Exception:
        return "○ Starting…"
    if not st.get("connected"):
        return "○ No display connected"
    title = (st.get("now_playing") or {}).get("title") or "Connected"
    who = "Simulator" if st.get("mode") == "mock" else (st.get("device_name") or "Display")
    return f"● {who} · {title}"[:60]


_KEEP: list = []  # keep Cocoa objects alive


def _install_macos_menubar(base: str, win, on_quit) -> None:
    if sys.platform != "darwin":
        return
    try:
        import objc  # type: ignore
        from AppKit import NSApplication, NSMenu, NSMenuItem, NSStatusBar, NSVariableStatusItemLength  # type: ignore
        from Foundation import NSObject  # type: ignore
        from PyObjCTools import AppHelper  # type: ignore
    except Exception:
        return

    actions: dict = {}

    class _Target(NSObject):
        @objc.IBAction
        def handleItem_(self, sender) -> None:
            fn = actions.get(int(sender.tag()))
            if fn:
                fn()

    def build() -> None:
        handler = _Target.alloc().init()
        item = NSStatusBar.systemStatusBar().statusItemWithLength_(NSVariableStatusItemLength)
        item.button().setTitle_("▦ Pixel")
        _KEEP.extend([handler, item])
        menu = NSMenu.alloc().init()
        tag = [100]

        def add(target_menu, title, fn) -> None:
            actions[tag[0]] = fn
            mi = NSMenuItem.alloc().initWithTitle_action_keyEquivalent_(title, "handleItem:", "")
            mi.setTarget_(handler)
            mi.setTag_(tag[0])
            tag[0] += 1
            target_menu.addItem_(mi)

        def submenu(title):
            sub = NSMenu.alloc().initWithTitle_(title)
            mi = NSMenuItem.alloc().initWithTitle_action_keyEquivalent_(title, None, "")
            mi.setSubmenu_(sub)
            menu.addItem_(mi)
            return sub

        status = NSMenuItem.alloc().initWithTitle_action_keyEquivalent_("○ Starting…", None, "")
        status.setEnabled_(False)
        menu.addItem_(status)
        menu.addItem_(NSMenuItem.separatorItem())

        def poll() -> None:
            while True:
                AppHelper.callAfter(status.setTitle_, _status_line(base))
                time.sleep(5.0)

        threading.Thread(target=poll, daemon=True).start()

        def show(route: str = "") -> None:
            NSApplication.sharedApplication().activateIgnoringOtherApps_(True)
            try:
                win.show()
                win.restore()
            except Exception:
                pass
            if route:
                threading.Thread(target=lambda: win.evaluate_js(f"location.hash = {json.dumps('#/' + route)}"), daemon=True).start()

        add(menu, "Open LOY Pixel", lambda: show())
        add(menu, "Library", lambda: show("library"))
        add(menu, "Studio", lambda: show("studio"))
        menu.addItem_(NSMenuItem.separatorItem())
        clocks = submenu("Clocks")
        for label, shape in [("Neon Ring", "hw_neon_ring"), ("Synthwave Sunset", "hw_synthwave_sun"), ("Terminal", "hw_matrix_terminal"), ("Starlit Night", "hw_galaxy_stars"), ("Minimal", "hw_minimal_big")]:
            add(clocks, label, lambda s=shape: _post(base, "/api/hw_text_clock", {"shape": s}))
        add(menu, "Next playlist item", lambda: _post(base, "/api/playlist/next", {}))
        bri = submenu("Brightness")
        for label, lvl in [("Night (2)", 2), ("Low (5)", 5), ("Medium (9)", 9), ("High (12)", 12), ("Max (15)", 15)]:
            add(bri, label, lambda v=lvl: _post(base, "/api/control", {"action": "brightness", "level": v}))
        add(menu, "Display on", lambda: _post(base, "/api/control", {"action": "power", "on": True}))
        add(menu, "Display off", lambda: _post(base, "/api/control", {"action": "power", "on": False}))
        menu.addItem_(NSMenuItem.separatorItem())

        def quit_app() -> None:
            def worker() -> None:
                on_quit()
                AppHelper.callAfter(lambda: NSApplication.sharedApplication().terminate_(None))

            threading.Thread(target=worker, daemon=True).start()

        add(menu, "Quit LOY Pixel", quit_app)
        item.setMenu_(menu)

    AppHelper.callAfter(build)


def _self_test() -> int:
    """Smoke test for packaged builds: imports, routes, bundled assets, writable data folder.
    Never touches Bluetooth, the network or the GUI."""
    from loy_pixel import server as srv
    from loy_pixel.paths import DATA_DIR

    problems = []
    try:
        routes = {r.resource.canonical for r in srv.create_app().router.routes() if r.resource is not None}
        for must in ("/api/status", "/api/connect", "/api/gif_pack", "/ws"):
            if must not in routes:
                problems.append(f"missing route {must}")
    except Exception as exc:  # noqa: BLE001
        problems.append(f"create_app failed: {exc!r}")
    for rel in ("index.html", "js/main.js", "css/app.css"):
        if not (srv.STATIC_DIR / rel).is_file():
            problems.append(f"{rel} not bundled at {srv.STATIC_DIR}")
    if not any(srv.GIFS_DIR.glob("*.gif")):
        problems.append(f"GIF pack not bundled at {srv.GIFS_DIR}")
    try:
        probe = DATA_DIR / ".self_test"
        probe.write_text("ok", encoding="utf-8")
        probe.unlink()
    except OSError as exc:
        problems.append(f"data folder not writable: {exc}")
    print(json.dumps({"ok": not problems, "version": APP_VERSION, "data_dir": str(DATA_DIR), "problems": problems}))
    return 0 if not problems else 1


def main() -> None:
    # Windowed builds on Windows have no console: give print/logging somewhere to write.
    if sys.stdout is None:
        sys.stdout = open(os.devnull, "w")
    if sys.stderr is None:
        sys.stderr = open(os.devnull, "w")
    if "--self-test" in sys.argv:
        sys.exit(_self_test())
    parser = argparse.ArgumentParser(description="LOY Pixel desktop app")
    parser.add_argument("--port", type=int, default=18430)
    parser.add_argument("--lan", action="store_true", help="Allow phones on your Wi-Fi (password protected)")
    parser.add_argument("--browser", action="store_true", help="Open in the default browser instead of a window")
    parser.add_argument("--version", action="version", version=f"LOY Pixel {APP_VERSION}")
    args = parser.parse_args()

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    lan = args.lan or bool(settings_store.load_settings().get("lan_enabled"))
    host = "0.0.0.0" if lan else "127.0.0.1"
    port = resolve_port(host, args.port)
    ready, stop = threading.Event(), threading.Event()
    thread = threading.Thread(target=_run_server_thread, args=(host, port, ready, stop), daemon=True)
    thread.start()
    if not ready.wait(timeout=15.0):
        print("LOY Pixel server did not start", file=sys.stderr)
        sys.exit(1)
    url = f"http://127.0.0.1:{port}"
    stop_server = lambda: _stop(stop, thread)  # noqa: E731
    atexit.register(stop_server)

    if not args.browser:
        try:
            import webview  # type: ignore

            win = webview.create_window("LOY Pixel", url, width=1240, height=840, min_size=(400, 600), background_color="#0a0c10")
            webview.start(func=lambda: _install_macos_menubar(url, win, stop_server))
            stop_server()
            return
        except Exception:
            log.warning("Native window unavailable; opening the browser instead", exc_info=True)

    webbrowser.open(url)
    print(f"LOY Pixel running at {url} (Ctrl+C to quit)")
    try:
        while thread.is_alive():
            time.sleep(0.5)
    except KeyboardInterrupt:
        stop_server()


if __name__ == "__main__":
    main()
