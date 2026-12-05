"""
In-app updates for the desktop app.

- Checking is opt-in ("Check for new releases" in Settings, off by default) or a button press. It
  asks api.github.com for the newest release of WahdanZ/loy-pixel. Prereleases are offered only to
  people already running a prerelease.
- Installing always needs a click ("Install update") on this computer (the routes are loopback-only).
  It downloads the file for this OS and CPU, plus SHA256SUMS.txt and SHA256SUMS.txt.sig, and installs
  nothing unless the Ed25519 signature and the file hash both verify (see update_signing.py).
- It then disconnects the display gracefully (hardware rule 5), hands a small swap script the paths
  as arguments, quits, and the script replaces the app and starts the new version.
- Running from source (not the packaged app) or on Linux, it only links to the release page.
"""
from __future__ import annotations

import asyncio
import hashlib
import json
import logging
import os
import platform
import shutil
import subprocess
import sys
import tempfile
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

from aiohttp import web

from loy_pixel import __version__ as APP_VERSION
from loy_pixel.paths import DATA_DIR
from loy_pixel.update_signing import verify_release
from loy_pixel.weather import _build_ssl_context

log = logging.getLogger("loy_pixel.updater")

GITHUB_REPO = "WahdanZ/loy-pixel"
RELEASES_URL = f"https://github.com/{GITHUB_REPO}/releases"
SUMS_NAME = "SHA256SUMS.txt"
SIG_NAME = SUMS_NAME + ".sig"
MAX_DOWNLOAD = 400 * 1024 * 1024
# Only these hosts may serve update files (the API, then GitHub's release CDN after a redirect).
_ALLOWED_HOSTS = ("api.github.com", "github.com", "objects.githubusercontent.com",
                  "release-assets.githubusercontent.com", "github-releases.githubusercontent.com")


def _parse_semver(v: str) -> tuple:
    """(major, minor, patch, is_final, prerelease) so that 1.0.0-beta.1 < 1.0.0-beta.2 < 1.0.0."""
    raw = str(v or "").strip().lstrip("v").split("+")[0]
    core, _, pre = raw.partition("-")
    nums = []
    for part in core.split("."):
        try:
            nums.append(int(part))
        except ValueError:
            nums.append(0)
    nums = (nums + [0, 0, 0])[:3]
    pre_key = tuple(int(x) if x.isdigit() else x for x in pre.split(".")) if pre else ()
    return (*nums, 0 if pre else 1, tuple((0, x) if isinstance(x, int) else (1, x) for x in pre_key))


def is_prerelease(v: str) -> bool:
    return "-" in str(v or "").split("+")[0]


def is_newer(latest: str, current: str) -> bool:
    return _parse_semver(latest) > _parse_semver(current)


def _machine_arch() -> str:
    m = platform.machine().lower()
    return "arm64" if m in ("arm64", "aarch64") else "x64"


def asset_name_for_this_computer(plat: Optional[str] = None, arch: Optional[str] = None) -> Optional[str]:
    """The release file that replaces this app, or None where auto-install is not supported."""
    plat = plat or sys.platform
    arch = arch or _machine_arch()
    if plat == "darwin":
        return "LOY-Pixel-macOS.zip" if arch == "arm64" else "LOY-Pixel-macOS-Intel.zip"
    if plat == "win32":
        return "LOY-Pixel-Windows.exe"
    return None


def _pick_release(releases: List[Dict[str, Any]]) -> Optional[Dict[str, Any]]:
    allow_pre = is_prerelease(APP_VERSION)
    candidates = [r for r in releases if not r.get("draft") and (allow_pre or not r.get("prerelease"))]
    return max(candidates, key=lambda r: _parse_semver(str(r.get("tag_name") or "")), default=None)


def _assets(release: Dict[str, Any]) -> Dict[str, Dict[str, Any]]:
    return {str(a.get("name")): a for a in (release.get("assets") or [])}


def check_latest_release() -> Dict[str, Any]:
    req = urllib.request.Request(
        f"https://api.github.com/repos/{GITHUB_REPO}/releases?per_page=10",
        headers={"Accept": "application/vnd.github+json", "User-Agent": f"LOY-Pixel/{APP_VERSION}"},
    )
    with urllib.request.urlopen(req, timeout=8, context=_build_ssl_context()) as resp:
        releases = json.loads(resp.read().decode("utf-8"))
    return describe_release(_pick_release(releases))


def describe_release(best: Optional[Dict[str, Any]]) -> Dict[str, Any]:
    latest = str((best or {}).get("tag_name") or "").lstrip("v")
    assets = _assets(best or {})
    want = asset_name_for_this_computer()
    frozen = bool(getattr(sys, "frozen", False))
    can_install = bool(frozen and want and want in assets and SUMS_NAME in assets and SIG_NAME in assets)
    return {
        "current": APP_VERSION,
        "latest": latest,
        "update_available": bool(latest) and is_newer(latest, APP_VERSION),
        "release_url": (best or {}).get("html_url") or RELEASES_URL,
        "name": (best or {}).get("name") or latest,
        "notes": str((best or {}).get("body") or "")[:4000],
        "asset_name": want,
        "can_install": can_install,
        "install_note": None if can_install else (
            "Running from source: update with git pull, or download the app from the release page." if not frozen
            else "Automatic install is available for the macOS and Windows apps." if not want
            else "This release has no signed download for this computer: download it from the release page."),
        "_asset": assets.get(want or ""),
        "_sums": assets.get(SUMS_NAME),
        "_sig": assets.get(SIG_NAME),
    }


def _public(info: Dict[str, Any]) -> Dict[str, Any]:
    return {k: v for k, v in info.items() if not k.startswith("_")}


def _download(url: str, dest: Optional[Path], max_bytes: int) -> Tuple[bytes, str]:
    """Fetch a release asset over HTTPS from GitHub only. Returns (data or b'', sha256 hex)."""
    if urllib.parse.urlsplit(url).scheme != "https" or urllib.parse.urlsplit(url).hostname not in _ALLOWED_HOSTS:
        raise ValueError("Refusing to download an update from outside GitHub")
    req = urllib.request.Request(url, headers={"Accept": "application/octet-stream", "User-Agent": f"LOY-Pixel/{APP_VERSION}"})
    h = hashlib.sha256()
    buf = bytearray()
    total = 0
    with urllib.request.urlopen(req, timeout=120, context=_build_ssl_context()) as r:
        final_host = urllib.parse.urlsplit(r.geturl()).hostname
        if final_host not in _ALLOWED_HOSTS:
            raise ValueError(f"Update download was redirected to an unexpected host ({final_host})")
        out = dest.open("wb") if dest else None
        try:
            for chunk in iter(lambda: r.read(1 << 20), b""):
                total += len(chunk)
                if total > max_bytes:
                    raise ValueError("Download is larger than expected")
                h.update(chunk)
                if out:
                    out.write(chunk)
                else:
                    buf.extend(chunk)
        finally:
            if out:
                out.close()
    return bytes(buf), h.hexdigest()


def _asset_url(asset: Dict[str, Any]) -> str:
    return str(asset.get("browser_download_url") or "")


# Swap scripts receive every path as a positional argument (never interpolated into shell code).
# They wait for this process to exit, swap atomically with a backup, and relaunch.
_MAC_SWAP_SH = r'''#!/bin/sh
LOG="$1"; OLD_PID="$2"; NEW_APP="$3"; TARGET="$4"; TMP_DIR="$5"
STAGE="$TARGET.new"; BACKUP="$TARGET.old"
echo "=== LOY Pixel update started $(date) ===" > "$LOG"
i=0
while kill -0 "$OLD_PID" 2>/dev/null && [ $i -lt 120 ]; do sleep 0.25; i=$((i + 1)); done
sleep 0.4
rm -rf "$STAGE" "$BACKUP" >> "$LOG" 2>&1
if ! ditto "$NEW_APP" "$STAGE" >> "$LOG" 2>&1; then echo "ERROR: ditto failed" >> "$LOG"; exit 1; fi
xattr -cr "$STAGE" >> "$LOG" 2>&1 || true
if [ -e "$TARGET" ]; then
  if ! mv "$TARGET" "$BACKUP" >> "$LOG" 2>&1; then echo "ERROR: could not move the old app aside" >> "$LOG"; rm -rf "$STAGE"; exit 1; fi
fi
if ! mv "$STAGE" "$TARGET" >> "$LOG" 2>&1; then
  echo "ERROR: could not move the new app into place; restoring the old one" >> "$LOG"
  [ -e "$BACKUP" ] && mv "$BACKUP" "$TARGET" >> "$LOG" 2>&1
  open "$TARGET" >> "$LOG" 2>&1
  exit 1
fi
rm -rf "$BACKUP" >> "$LOG" 2>&1 || true
open -n "$TARGET" >> "$LOG" 2>&1 || open "$TARGET" >> "$LOG" 2>&1
rm -rf "$TMP_DIR" >> "$LOG" 2>&1 || true
echo "=== Update complete $(date) ===" >> "$LOG"
'''

_WIN_SWAP_BAT = (
    "@echo off\r\n"
    "setlocal\r\n"
    'set "NEW_EXE=%~1"\r\n'
    'set "TARGET=%~2"\r\n'
    'set "TMP_DIR=%~3"\r\n'
    'set "OLD_PID=%~4"\r\n'
    "set /a TRIES=0\r\n"
    ":waitloop\r\n"
    'tasklist /FI "PID eq %OLD_PID%" 2>nul | find "%OLD_PID%" >nul\r\n'
    "if not errorlevel 1 (\r\n"
    "  set /a TRIES+=1\r\n"
    "  if %TRIES% GEQ 60 goto giveup\r\n"
    "  timeout /t 1 /nobreak >nul\r\n"
    "  goto waitloop\r\n"
    ")\r\n"
    'copy /y "%NEW_EXE%" "%TARGET%.new" >nul\r\n'
    "if errorlevel 1 goto giveup\r\n"
    'move /y "%TARGET%" "%TARGET%.old" >nul\r\n'
    'move /y "%TARGET%.new" "%TARGET%" >nul\r\n'
    "if errorlevel 1 (\r\n"
    '  move /y "%TARGET%.old" "%TARGET%" >nul\r\n'
    "  goto giveup\r\n"
    ")\r\n"
    'del /q "%TARGET%.old" >nul 2>&1\r\n'
    'start "" "%TARGET%"\r\n'
    'rmdir /s /q "%TMP_DIR%" >nul 2>&1\r\n'
    "exit /b 0\r\n"
    ":giveup\r\n"
    'start "" "%TARGET%"\r\n'
    "exit /b 1\r\n"
)

_update_lock = asyncio.Lock()


def _mac_target(app_bundle: Path, new_app_name: str) -> Path:
    """Replace the running app in place, or install to Applications if it runs translocated/read-only."""
    if "/AppTranslocation/" not in str(app_bundle) and os.access(app_bundle.parent, os.W_OK):
        return app_bundle
    for apps in (Path("/Applications"), Path.home() / "Applications"):
        try:
            apps.mkdir(parents=True, exist_ok=True)
        except OSError:
            continue
        if os.access(apps, os.W_OK):
            return apps / new_app_name
    raise OSError("No writable Applications folder")


async def _install(info: Dict[str, Any]) -> Dict[str, Any]:
    from loy_pixel.server import shutdown_ble  # late import: server imports this module

    asset, sums_a, sig_a = info.get("_asset"), info.get("_sums"), info.get("_sig")
    if not (asset and sums_a and sig_a):
        raise ValueError(info.get("install_note") or "This release cannot be installed automatically")
    name = str(asset["name"])
    tmp = Path(tempfile.mkdtemp(prefix="loy_pixel_update_"))
    try:
        sums, _ = await asyncio.to_thread(_download, _asset_url(sums_a), None, 64 * 1024)
        sig, _ = await asyncio.to_thread(_download, _asset_url(sig_a), None, 4096)
        dl = tmp / Path(name).name
        _, sha = await asyncio.to_thread(_download, _asset_url(asset), dl, MAX_DOWNLOAD)
        verify_release(sums, sig, name, sha)  # raises unless the signature AND the hash match
        log.info("Update %s %s verified (sha256 %s)", info.get("latest"), name, sha)

        log_path = DATA_DIR / "update.log"
        pid = os.getpid()
        if sys.platform == "darwin":
            exe = Path(sys.executable).resolve()
            bundle = next((p for p in exe.parents if p.suffix == ".app"), None)
            if not bundle:
                raise ValueError("Could not find the running LOY Pixel.app")
            extract = tmp / "extracted"
            extract.mkdir()
            await asyncio.to_thread(subprocess.check_call, ["ditto", "-x", "-k", str(dl), str(extract)])
            new_app = next(extract.glob("*.app"), None)
            if not new_app:
                raise ValueError("The download did not contain LOY Pixel.app")
            target = _mac_target(bundle, new_app.name)
            script = tmp / "swap.sh"
            script.write_text(_MAC_SWAP_SH, encoding="utf-8")
            script.chmod(0o700)
            await shutdown_ble("in-app update")
            subprocess.Popen(["/bin/sh", str(script), str(log_path), str(pid), str(new_app), str(target), str(tmp)],
                             stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                             start_new_session=True)
        elif sys.platform == "win32":
            target = Path(sys.executable).resolve()
            script = tmp / "swap.bat"
            script.write_text(_WIN_SWAP_BAT, encoding="utf-8")
            await shutdown_ble("in-app update")
            subprocess.Popen(["cmd", "/c", str(script), str(dl), str(target), str(tmp), str(pid)],
                             stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                             creationflags=0x00000008)  # DETACHED_PROCESS
        else:
            raise ValueError("Automatic install is available for the macOS and Windows apps")
    except Exception:
        shutil.rmtree(tmp, ignore_errors=True)
        raise
    # Quit right after answering so the swap script can replace the app and start the new one.
    asyncio.get_running_loop().call_later(0.8, lambda: os._exit(0))
    return {"ok": True, "restarting": True, "latest": info.get("latest"), "install_path": str(target)}


async def handle_update_check(_req: web.Request) -> web.Response:
    try:
        return web.json_response(_public(await asyncio.to_thread(check_latest_release)))
    except Exception as exc:  # offline, rate-limited, no release yet
        return web.json_response(
            {"current": APP_VERSION, "update_available": False, "can_install": False,
             "release_url": RELEASES_URL, "error": str(exc)},
            status=200,
        )


async def handle_update_install(_req: web.Request) -> web.Response:
    """Loopback-only (lan_access.LOOPBACK_ONLY_PREFIXES covers /api/update/)."""
    if _update_lock.locked():
        return web.json_response({"ok": False, "error": "An update is already being installed"}, status=409)
    async with _update_lock:
        try:
            info = await asyncio.to_thread(check_latest_release)
        except Exception as exc:
            return web.json_response({"ok": False, "error": f"Could not check for updates: {exc}"}, status=502)
        if not info["update_available"]:
            return web.json_response({"ok": False, "error": "You already have the newest version"}, status=409)
        if not info["can_install"]:
            return web.json_response({"ok": False, "error": info["install_note"], "release_url": info["release_url"]}, status=400)
        try:
            return web.json_response(await _install(info))
        except Exception as exc:
            log.warning("Update not installed: %s", exc)
            return web.json_response({"ok": False, "error": f"Update not installed: {exc}", "release_url": info["release_url"]}, status=500)


def add_routes(router: web.UrlDispatcher) -> None:
    router.add_get("/api/update/check", handle_update_check)
    router.add_post("/api/update/install", handle_update_install)
