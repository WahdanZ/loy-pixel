"""
Where LOY Pixel's files live: bundled assets (read-only) and the user's data folder.

The data folder is LOY Pixel's own and is never shared with LOY Studio:
  - macOS:   ~/Library/Application Support/LOY Pixel
  - Windows: %APPDATA%\\LOY Pixel
  - Linux:   $XDG_DATA_HOME/loy-pixel (default ~/.local/share/loy-pixel)
`LOY_PIXEL_DATA_DIR` overrides all of them (tests, portable installs).
"""
from __future__ import annotations

import os
import sys
from pathlib import Path
from typing import Optional

PACKAGE_DIR = Path(__file__).resolve().parent
# PyInstaller unpacks data files under sys._MEIPASS and keeps the package layout there.
BUNDLE_PACKAGE_DIR = Path(getattr(sys, "_MEIPASS", PACKAGE_DIR.parent)) / "loy_pixel"
STATIC_DIR = BUNDLE_PACKAGE_DIR / "static"
GIFS_DIR = BUNDLE_PACKAGE_DIR / "gifs"

APP_DIR_NAME = "LOY Pixel"


def _resolve_data_dir() -> Path:
    override = os.environ.get("LOY_PIXEL_DATA_DIR", "").strip()
    if override:
        target = Path(override).expanduser()
    elif sys.platform == "darwin":
        target = Path.home() / "Library" / "Application Support" / APP_DIR_NAME
    elif sys.platform == "win32":
        target = Path(os.environ.get("APPDATA") or (Path.home() / "AppData" / "Roaming")) / APP_DIR_NAME
    else:
        base = os.environ.get("XDG_DATA_HOME", "").strip() or str(Path.home() / ".local" / "share")
        target = Path(base) / "loy-pixel"
    target.mkdir(parents=True, exist_ok=True)
    return target


DATA_DIR = _resolve_data_dir()
LIBRARY_FILE = DATA_DIR / "library.json"
LAST_DEVICE_FILE = DATA_DIR / ".last_device.json"
SCHEDULE_FILE = DATA_DIR / "schedule.json"
SETTINGS_FILE = DATA_DIR / "settings.json"
LAN_AUTH_FILE = DATA_DIR / ".lan_auth.json"
NOW_PLAYING_FILE = DATA_DIR / ".now_playing.json"
DISPLAY_STATE_FILE = DATA_DIR / ".display_state.json"
USER_GIFS_DIR = DATA_DIR / "user_gifs"  # GIFs the user saved (never inside the read-only app bundle)


def _resolve_gif(name: str) -> Optional[Path]:
    """Find a GIF by bare file name in the bundled pack or the user's saved GIFs (no path traversal)."""
    fname = Path(str(name or "")).name
    if not fname:
        return None
    for base in (GIFS_DIR, USER_GIFS_DIR):
        cand = base / fname
        if cand.is_file():
            return cand
    return None
