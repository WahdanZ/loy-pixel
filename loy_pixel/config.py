"""
LOY Pixel settings: one validated JSON file in the user's data folder.

Everything here is local. The only settings that ever cause network traffic are opt-in:
`weather_enabled` / the Weather Clock (sends the city name to open-meteo.com) and
`update_check` (asks api.github.com for the latest LOY Pixel release).
"""
from __future__ import annotations

import re
from typing import Any, Dict, List

from loy_pixel.paths import SETTINGS_FILE
from loy_pixel.storage import atomic_write_json, read_json

PLAYLIST_KINDS = ("gif", "hw_clock")
MAX_PLAYLIST = 30
MAX_FAVORITES = 60
_HEX = re.compile(r"#?[0-9a-fA-F]{6}")

DEFAULT_SETTINGS: Dict[str, Any] = {
    "onboarding_done": False,
    "theme": "dark",  # dark | light | system
    # Weather Clock (opt-in): re-render every `weather_refresh_min` while it is on the panel
    "weather_enabled": False,
    "weather_city": "",
    "weather_refresh_min": 30,
    # Playlist: rotate through items while no schedule rule is active. Each step is one Flash write,
    # so the interval has a floor (see docs/hardware/flash-wear.md).
    "playlist_enabled": False,
    "playlist_interval_min": 30,
    "playlist_items": [],
    "favorites": [],
    # Network (read at start-up by the desktop app / CLI)
    "lan_enabled": False,
    "update_check": False,
}

_BOUNDS = {
    "weather_refresh_min": (10, 720),
    "playlist_interval_min": (10, 1440),
}


def _clean_item(raw: Any) -> Dict[str, Any]:
    if not isinstance(raw, dict):
        raise ValueError("Each item must be an object")
    kind = str(raw.get("kind", "gif"))
    if kind not in PLAYLIST_KINDS:
        raise ValueError(f"kind must be one of {', '.join(PLAYLIST_KINDS)}")
    target = str(raw.get("target", "")).strip()[:120]
    if not target:
        raise ValueError("Item target is empty")
    out: Dict[str, Any] = {"kind": kind, "target": target, "label": str(raw.get("label") or target)[:60]}
    for key in ("color", "accent"):
        val = raw.get(key)
        if isinstance(val, str) and _HEX.fullmatch(val.strip()):
            out[key] = "#" + val.strip().lstrip("#")
    return out


def coerce(key: str, value: Any) -> Any:
    """Validate one setting. Raises ValueError/TypeError for bad input."""
    default = DEFAULT_SETTINGS[key]
    if key in ("playlist_items", "favorites"):
        if not isinstance(value, list):
            raise ValueError(f"{key} must be a list")
        limit = MAX_PLAYLIST if key == "playlist_items" else MAX_FAVORITES
        return [_clean_item(v) for v in value[:limit]]
    if key == "theme":
        v = str(value)
        if v not in ("dark", "light", "system"):
            raise ValueError("theme must be dark, light or system")
        return v
    if isinstance(default, bool):
        return bool(value)
    if isinstance(default, int):
        lo, hi = _BOUNDS.get(key, (0, 10**6))
        return max(lo, min(hi, int(value)))
    return str(value or "").strip()[:120]


def load_settings() -> Dict[str, Any]:
    cfg = dict(DEFAULT_SETTINGS)
    saved = read_json(SETTINGS_FILE, dict, validate=lambda d: isinstance(d, dict))
    for k, v in saved.items():
        if k in cfg:
            try:
                cfg[k] = coerce(k, v)
            except (TypeError, ValueError):
                pass
    return cfg


def update_settings(changes: Dict[str, Any]) -> Dict[str, Any]:
    """Apply a partial update (unknown keys are rejected) and persist it."""
    if not isinstance(changes, dict):
        raise ValueError("Settings must be an object")
    unknown = [k for k in changes if k not in DEFAULT_SETTINGS]
    if unknown:
        raise ValueError(f"Unknown setting(s): {', '.join(sorted(unknown))}")
    cfg = load_settings()
    for k, v in changes.items():
        cfg[k] = coerce(k, v)
    atomic_write_json(SETTINGS_FILE, cfg)
    return cfg


def playlist_items(cfg: Dict[str, Any]) -> List[Dict[str, Any]]:
    return list(cfg.get("playlist_items") or [])
