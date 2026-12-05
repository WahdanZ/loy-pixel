#!/usr/bin/env python3
"""
Build a self-contained LOY Pixel desktop app with PyInstaller.

    python build_portable.py

macOS: dist/LOY Pixel.app (ad-hoc signed only, NOT notarized: first launch needs right-click → Open).
Windows: dist/LOY Pixel.exe (unsigned: SmartScreen may warn).
"""
from __future__ import annotations

import plistlib
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
SEP = ";" if sys.platform == "win32" else ":"
NAME = "LOY Pixel"
BUNDLE_ID = "io.github.wahdanz.loypixel"
VERSION = (ROOT / "loy_pixel" / "VERSION").read_text(encoding="utf-8").strip()

cmd = [
    sys.executable, "-m", "PyInstaller", "--noconfirm", "--clean", "--windowed", "--name", NAME,
    "--add-data", f"{ROOT / 'loy_pixel' / 'static'}{SEP}loy_pixel/static",
    "--add-data", f"{ROOT / 'loy_pixel' / 'gifs'}{SEP}loy_pixel/gifs",
    "--add-data", f"{ROOT / 'loy_pixel' / 'VERSION'}{SEP}loy_pixel",
    "--collect-submodules", "loy_pixel",
    "--collect-data", "certifi",
    "--hidden-import", "bleak", "--hidden-import", "aiohttp", "--hidden-import", "PIL",
    "--hidden-import", "qrcode", "--hidden-import", "truststore", "--hidden-import", "certifi",
]

if sys.platform == "win32":
    cmd += ["--onefile", "--icon", str(ROOT / "assets" / "app_icon.ico"), "--hidden-import", "bleak.backends.winrt"]
elif sys.platform == "darwin":
    cmd += ["--icon", str(ROOT / "assets" / "app_icon.icns"), "--osx-bundle-identifier", BUNDLE_ID,
            "--hidden-import", "bleak.backends.corebluetooth", "--hidden-import", "PyObjCTools.AppHelper"]
else:
    cmd += ["--hidden-import", "bleak.backends.bluezdbus"]

cmd.append(str(ROOT / "desktop_app.py"))
print("Running:", " ".join(cmd))
subprocess.check_call(cmd, cwd=str(ROOT))

if sys.platform == "darwin":
    bundle = ROOT / "dist" / f"{NAME}.app"
    plist_path = bundle / "Contents" / "Info.plist"
    with plist_path.open("rb") as f:
        plist = plistlib.load(f)
    plist.update({
        "CFBundleDisplayName": NAME,
        "CFBundleIdentifier": BUNDLE_ID,
        # Apple wants numbers only here; the full version (with -beta.N) stays in the app itself.
        "CFBundleShortVersionString": VERSION.split("-")[0],
        "CFBundleVersion": VERSION.split("-")[0],
        "NSBluetoothAlwaysUsageDescription": "LOY Pixel uses Bluetooth to connect to your LED pixel display.",
        "NSBluetoothPeripheralUsageDescription": "LOY Pixel uses Bluetooth to connect to your LED pixel display.",
        "NSLocalNetworkUsageDescription": "LOY Pixel lets your phone on the same Wi-Fi control the display, only if you turn this on.",
        "LSApplicationCategoryType": "public.app-category.utilities",
    })
    with plist_path.open("wb") as f:
        plistlib.dump(plist, f)
    # Ad-hoc signature only (keeps macOS from treating the bundle as damaged). Not Developer ID, not notarized.
    subprocess.run(["codesign", "--force", "--deep", "--sign", "-", str(bundle)], check=False)
    print(f"Patched Info.plist for {NAME} {VERSION}")

print("Build complete: see dist/")
