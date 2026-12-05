# GitHub release: v1.1.0-beta.1

Paste the block below into the release notes. Check every line against CHANGELOG.md before publishing and
delete anything that did not ship. Keep "beta" in the title.

---

**Title:** LOY Pixel 1.1.0-beta.1: Android app (beta), macOS DMG and a website

LOY Pixel is a free, open-source, offline controller for 64×64 Bluetooth LED pixel displays.
Website: https://wahdanz.github.io/loy-pixel/

### New

- **Android app (beta).** A native app that connects to the display over Bluetooth by itself, so no computer is
  needed. It is sideloaded: download `LOY-Pixel-Android.apk` below and allow the install when Android asks.
  Please report what works on your phone and display.
- **macOS DMG.** `LOY-Pixel-macOS.dmg` alongside the `.zip`: open it and drag LOY Pixel to Applications.
- **Website** with downloads, install steps, supported hardware and FAQ: https://wahdanz.github.io/loy-pixel/
- **Quick start on Home:** one tap sends a popular animation or clock right after you connect.

### Security

- Saved user GIFs now require the LAN password when LOY Pixel is used from another device on your network.
  If you turned on *Use from your phone*, update to this release.

### Improvements

- Interface polish and smaller fixes across the app.

### Downloads

| File | Platform | Notes |
|---|---|---|
| `LOY-Pixel-macOS.dmg` / `LOY-Pixel-macOS.zip` | macOS, Apple Silicon | Ad-hoc signed, **not notarized**: right-click → Open the first time, or System Settings → Privacy & Security → Open Anyway |
| `LOY-Pixel-macOS-Intel.dmg` / `.zip` | macOS, Intel | Only if listed below. Otherwise run from source |
| `LOY-Pixel-Windows.exe` | Windows x64 | Portable, **not code-signed**: SmartScreen → More info → Run anyway |
| `LOY-Pixel-Android.apk` | Android | **Beta**, sideloaded |
| Source | Linux and any OS | `pip install .` then `loy-pixel serve`, open http://127.0.0.1:18430 |

Checksums are in `SHA256SUMS.txt`.

### Hardware status (unchanged)

- Verified by the maintainer: LOY 64×64 desk display, EXYC-A firmware V2.8.7 (the same transfer code runs in
  LOY Studio on that display).
- LOY Pixel builds are tested with the built-in simulator. Other LOY SPACE / LOY PLAY panels and backpacks are
  reported by other projects but untested here. iDotMatrix, iPixel and AWTRIX are not compatible.
- Tried it on your display? Please send a
  [compatibility report](https://github.com/WahdanZ/loy-pixel/issues/new?template=compatibility.md).

### Privacy (unchanged)

No account, telemetry, ads or cloud. Network calls only when you use the weather clock, GIF web search or the
update check (off by default).

LOY Pixel is an independent project, not affiliated with the display maker. MIT license.
