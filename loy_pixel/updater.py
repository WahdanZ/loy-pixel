"""
Update check (opt-in, check only).

LOY Pixel never downloads or installs anything by itself. When the user turns on
"Check for updates" (or presses the button), it asks GitHub for the latest release of
WahdanZ/loy-pixel and shows a link to the release page. Installing stays a manual step,
so no signing key or self-replacing code is involved.
"""
from __future__ import annotations

import asyncio
import json
import urllib.request
from typing import Any, Dict

from aiohttp import web

from loy_pixel import __version__ as APP_VERSION
from loy_pixel.weather import _build_ssl_context

GITHUB_REPO = "WahdanZ/loy-pixel"
RELEASES_URL = f"https://github.com/{GITHUB_REPO}/releases"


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


def check_latest_release() -> Dict[str, Any]:
    """Newest published release. Prereleases are offered only to people already on a prerelease."""
    req = urllib.request.Request(
        f"https://api.github.com/repos/{GITHUB_REPO}/releases?per_page=10",
        headers={"Accept": "application/vnd.github+json", "User-Agent": f"LOY-Pixel/{APP_VERSION}"},
    )
    with urllib.request.urlopen(req, timeout=8, context=_build_ssl_context()) as resp:
        releases = json.loads(resp.read().decode("utf-8"))
    allow_pre = is_prerelease(APP_VERSION)
    candidates = [r for r in releases if not r.get("draft") and (allow_pre or not r.get("prerelease"))]
    best = max(candidates, key=lambda r: _parse_semver(str(r.get("tag_name") or "")), default=None)
    latest = str((best or {}).get("tag_name") or "").lstrip("v")
    return {
        "current": APP_VERSION,
        "latest": latest,
        "update_available": bool(latest) and is_newer(latest, APP_VERSION),
        "release_url": (best or {}).get("html_url") or RELEASES_URL,
        "name": (best or {}).get("name") or latest,
    }


async def handle_update_check(_req: web.Request) -> web.Response:
    try:
        return web.json_response(await asyncio.to_thread(check_latest_release))
    except Exception as exc:  # offline, rate-limited, no release yet
        return web.json_response(
            {"current": APP_VERSION, "update_available": False, "release_url": RELEASES_URL, "error": str(exc)},
            status=200,
        )


def add_routes(router: web.UrlDispatcher) -> None:
    router.add_get("/api/update/check", handle_update_check)
