"""LOY Pixel: an open-source, offline controller and creative studio for programmable LED pixel displays."""
from __future__ import annotations

from pathlib import Path


def _read_version() -> str:
    for cand in (Path(__file__).resolve().parent / "VERSION", Path(__file__).resolve().parent.parent / "VERSION"):
        try:
            v = cand.read_text(encoding="utf-8").strip()
            if v:
                return v
        except OSError:
            continue
    return "0.0.0"


__version__ = _read_version()
