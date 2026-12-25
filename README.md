<p align="center"><img src="assets/app_icon.png" width="120" alt="LOY Pixel icon"></p>

<h1 align="center">LOY Pixel</h1>
<p align="center"><b>Your pixels. Your rules.</b><br>
Free, open-source, offline controller for 64×64 Bluetooth LED pixel displays (LOY PLAY / LOY SPACE, YS / EXYC-A).<br>
Send GIFs, draw pixel art, show clocks that keep ticking, and schedule your display: no account, no cloud, no tracking.</p>

<p align="center">
<a href="https://github.com/WahdanZ/loy-pixel/releases/tag/v1.1.0-beta.1"><img alt="Latest release" src="https://img.shields.io/github/v/release/WahdanZ/loy-pixel?include_prereleases&label=download"></a>
<a href="https://github.com/WahdanZ/loy-pixel/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/WahdanZ/loy-pixel/actions/workflows/ci.yml/badge.svg"></a>
<a href="LICENSE"><img alt="MIT license" src="https://img.shields.io/badge/license-MIT-blue"></a>
</p>

<p align="center">
<a href="https://pixel.wahdanz.com/">Website</a> ·
<a href="https://pixel.wahdanz.com/#download">Download</a> ·
<a href="#features">Features</a> ·
<a href="#compatibility">Compatibility</a> ·
<a href="#install">Install</a> ·
<a href="#troubleshooting">Troubleshooting</a> ·
<a href="docs/api.md">API</a>
</p>

![LOY Pixel home screen showing a neon ring clock on the display preview](docs/screenshots/home.jpg)

## Download

| Platform | File (on the [v1.1.0-beta.1](https://github.com/WahdanZ/loy-pixel/releases/tag/v1.1.0-beta.1)) | Notes |
|---|---|---|
| macOS, Apple Silicon | [`LOY-Pixel-macOS.dmg`](https://github.com/WahdanZ/loy-pixel/releases/download/v1.1.0-beta.1/LOY-Pixel-macOS.dmg) (or [`.zip`](https://github.com/WahdanZ/loy-pixel/releases/download/v1.1.0-beta.1/LOY-Pixel-macOS.zip)) | Ad-hoc signed, not notarized: right-click → Open the first time |
| macOS, Intel | [`LOY-Pixel-macOS-Intel.dmg`](https://github.com/WahdanZ/loy-pixel/releases/download/v1.1.0-beta.1/LOY-Pixel-macOS-Intel.dmg) (or [`.zip`](https://github.com/WahdanZ/loy-pixel/releases/download/v1.1.0-beta.1/LOY-Pixel-macOS-Intel.zip)) | Ad-hoc signed, not notarized |
| Windows x64 | [`LOY-Pixel-Windows.exe`](https://github.com/WahdanZ/loy-pixel/releases/download/v1.1.0-beta.1/LOY-Pixel-Windows.exe) | Portable, no installer. Not code-signed: SmartScreen → More info → Run anyway |
| Android 8+ (beta) | [`LOY-Pixel-Android.apk`](https://github.com/WahdanZ/loy-pixel/releases/download/v1.1.0-beta.1/LOY-Pixel-Android.apk) | Talks to the display directly over Bluetooth; temporary debug signing key |
| Linux / any OS | from source | Python 3.10+, see [Install](#install) |

Install → connect your display (or try the simulator) → tap something on *Home* → it's on your display.

## Why LOY Pixel

The official LOY PLAY phone app needs an account, contacts vendor cloud servers, and (per our
[privacy audit](docs/research/privacy-audit.md) of version 1.7.15) uploads device and location data.
LOY Pixel controls the same display directly over Bluetooth from your computer, and nothing leaves your
machine unless you ask for it.

## Features

**Displays**
- Scan, connect, auto-reconnect to the last display, clean disconnect on quit
- Power, brightness, rotation, mirror, time sync
- Model, firmware and compatibility status; *Repair display* for a stuck program list
- Upload progress with cancel; built-in simulator to try everything without hardware

**Library**
- 50+ original animated GIFs in categories, favorites, one-tap send
- Send any GIF, PNG or JPEG; optional Wikimedia Commons GIF search
- Your saved pixel art, editable later

**Studio**
- 64×64 pixel editor: pen, eraser, fill, picker, palette, undo, image import
- Animation: frames, onion skin, preview, frame delay, export as GIF
- Text with emoji and scrolling; quick alerts that return to what was showing
- Photo (fit, brightness, contrast, saturation, dither) and video clip to animation (ffmpeg)
- Procedural effects (fire, plasma, starfield, snow…), QR codes
- Built-in games with on-screen and keyboard controls, countdown, stopwatch, scoreboard

**Clocks**
- 16 clock faces that keep ticking on the display itself, even with your computer off
- Colours and animated backgrounds; the display's built-in clock; optional weather clock

**Schedule**
- Weekly rules (GIF, clock or display off, with brightness), overnight rules, presets, *Try now*
- Playlist rotation when no rule is active
- On-display power and brightness timers (experimental)

**Developer**
- Packet monitor, diagnostics, program slot inspector, transfer profiles, benchmark
- Compatibility database with evidence levels
- [Local HTTP + WebSocket API](docs/api.md), a CLI, and a JavaScript protocol port for Web Bluetooth

**Everywhere**
- macOS and Windows desktop app, any browser, and your phone on the same Wi-Fi (password protected)
- Dark, light and system themes; works on phones; keyboard and screen-reader friendly

| Library | Clocks |
|---|---|
| ![GIF library](docs/screenshots/library.jpg) | ![Clock faces](docs/screenshots/clocks.jpg) |
| **Studio** | **Phone** |
| ![Pixel editor](docs/screenshots/studio.jpg) | ![Phone layout](docs/screenshots/mobile.jpg) |

## Compatibility

| Display | Firmware | Status |
|---|---|---|
| LOY 64×64 desk display (EXYC-A, names `YS…`) | V2.8.7 | ✅ verified by the maintainer (core features) |
| LOY SPACE / LOY PLAY panels (EXYC-A) | V2.8.8 | 🟡 reported by another project, untested here |
| LOY SPACE backpacks (Nyan Gear, LOY bags, rebrands) | various | 🟡 reported; some use an older upload format that is not supported |
| iDotMatrix (also sold as "iDot", names `IDM-…`), iPixel / BK Light, Ulanzi / AWTRIX | | ❌ different protocol |

Per-feature details, evidence levels and the manual hardware test list are in
[docs/hardware/compatibility.md](docs/hardware/compatibility.md).

> **Release status:** 1.x is a beta built on the transfer code verified on EXYC-A V2.8.7. Reports from
> your display are welcome: [open a compatibility report](https://github.com/WahdanZ/loy-pixel/issues/new?template=compatibility.md).

## Install

### macOS
1. Download [`LOY-Pixel-macOS.zip`](https://github.com/WahdanZ/loy-pixel/releases/download/v1.1.0-beta.1/LOY-Pixel-macOS.zip) and unzip it.
2. Move **LOY Pixel.app** to Applications.
3. The app is not notarized by Apple: the first time, right-click it → **Open** → **Open**.
4. Allow Bluetooth when asked.

### Windows
1. Download [`LOY-Pixel-Windows.exe`](https://github.com/WahdanZ/loy-pixel/releases/download/v1.1.0-beta.1/LOY-Pixel-Windows.exe).
2. The file is not code-signed, so SmartScreen may warn: **More info → Run anyway**.

### From source (macOS, Windows, Linux)
```bash
git clone https://github.com/WahdanZ/loy-pixel.git
```
```bash
cd loy-pixel && python3 -m venv .venv && .venv/bin/pip install -r requirements.txt
```
```bash
.venv/bin/python desktop_app.py
```
Or run the server only and open http://127.0.0.1:18430 in any browser:
```bash
.venv/bin/python -m loy_pixel serve
```

### Android (beta)
1. Download [`LOY-Pixel-Android.apk`](https://github.com/WahdanZ/loy-pixel/releases/download/v1.1.0-beta.1/LOY-Pixel-Android.apk) on your phone.
2. Open it and allow installing from your browser or file manager when Android asks.
3. Open LOY Pixel, allow *Nearby devices* (Bluetooth), and connect your display.
4. Close the official LOY app first: the display accepts one connection at a time.

Details: [android/README.md](android/README.md).

### iPhone or any phone through your computer
Turn on *Settings → Use from your phone*, set a password, restart LOY Pixel, then scan the QR code on
your phone. Your computer does the Bluetooth part. This uses plain, unencrypted HTTP: only turn it on
on a home network you trust, and never expose LOY Pixel to the internet.

## Command line

```bash
loy-pixel scan
loy-pixel gif 03_matrix_rain.gif
loy-pixel text "HELLO" --color "#ffd23f"
loy-pixel notify BUILD PASSED --style success
loy-pixel clock hw_synthwave_sun
loy-pixel brightness 6
```
(`pip install .` adds the `loy-pixel` command; otherwise use `python -m loy_pixel`.) Commands other
than `scan` and `serve` talk to the running app.

## Privacy

- No account, analytics, telemetry or ads. No feature is locked.
- Internet only when you ask: weather clock (city name → open-meteo.com), GIF web search (search words →
  Wikimedia Commons), optional update check (api.github.com, off by default). Updates install only when you click
  *Install update*, and only after the release's Ed25519 signature and checksum verify.
- Data lives in your user folder: `~/Library/Application Support/LOY Pixel` (macOS),
  `%APPDATA%\LOY Pixel` (Windows), `~/.local/share/loy-pixel` (Linux).

## Troubleshooting

| Problem | Fix |
|---|---|
| Display not found | Give it USB power. Close the LOY phone app (one connection at a time). On macOS allow Bluetooth for LOY Pixel in System Settings → Privacy & Security. Still nothing: unplug the display for 3 seconds. |
| Factory logo appears or switching is stuck | *Displays → Repair display* |
| Uploads take a few seconds | Normal. LOY Pixel waits for the display to confirm each packet; faster modes freeze this display. |
| "Address already in use" | Another copy is running. LOY Pixel picks the next free port automatically. |
| Video conversion fails | Install ffmpeg (`brew install ffmpeg` / `winget install ffmpeg`). |

## For developers

- [Hardware safety rules](docs/hardware/safety.md) · [Slot map](docs/hardware/slots.md) · [Flash wear](docs/hardware/flash-wear.md)
- [Local API](docs/api.md) · [Protocol research](docs/research/README.md) · [Related projects](docs/research/related-projects.md)
- Layout: `loy_pixel/protocol/` (BLE protocol, transport, simulator), `loy_pixel/server.py` (API),
  `loy_pixel/static/` (UI, no build step), `mobile/protocol/` (JS port with golden fixtures),
  `android/` (native Android app, Kotlin + Compose), `site/` (website), `tests/`.

```bash
.venv/bin/pip install -r requirements-dev.txt && .venv/bin/pytest -q
```
```bash
cd mobile && node --test test/
```

See [CONTRIBUTING.md](CONTRIBUTING.md), [SECURITY.md](SECURITY.md) and the [security backlog](docs/security-backlog.md).

## Ready for a smarter desk?

LOY Pixel gives you control over your LED display.
[LOY Studio](https://studio.wahdanz.com/) connects your computer, phones, displays,
automations, and workspace into one intelligent, local-first desk ecosystem. LOY Pixel does not need it.

## License and disclaimer

MIT, see [LICENSE](LICENSE) and [NOTICE.md](NOTICE.md) for provenance and credits.
LOY Pixel is an independent project. It is not affiliated with, endorsed by, or supported by the
display's manufacturer or the LOY brands. Use at your own risk.
