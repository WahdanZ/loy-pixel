# LOY Pixel for Android

A native Android app that controls 64x64 Bluetooth LED pixel displays (the `YS…` / EXYC-A family, YSTP01 protocol) straight from your phone. Controlling the display needs no server, no internet connection and no account. The only network use is an optional update check, off by default (see [Privacy and updates](#privacy-and-updates)). It speaks the same protocol as the LOY Pixel desktop tool, ported to Kotlin byte for byte.

- Package: `io.github.wahdanz.loypixel`
- Version: 1.1.0-beta.2 (versionCode 10102)
- Android 8.0 (API 26) or newer, with Bluetooth Low Energy
- Licence: MIT. LOY Pixel is an independent project. It is not affiliated with, endorsed by, or sponsored by the display's manufacturer or any brand it is sold under.

## Install (sideload)

1. Download `LOY-Pixel-Android.apk` from a release, or from the `Android` workflow run's artifacts.
2. Open it on the phone and allow "Install unknown apps" for your browser or file manager when Android asks.
3. Open LOY Pixel and follow the two onboarding screens.

If you are updating from a build signed with a different key, uninstall the old one first. Android refuses updates that are signed with a different key. Builds before 1.1.0-beta.2, and any build made without the release key, are signed with a debug key; release builds from CI are signed with the LOY Pixel release key.

After that, the app can update itself if you turn on **Settings › Updates** (see below).

## Permissions

| Android version | Permission | Why |
|---|---|---|
| 12+ (API 31+) | Nearby devices (`BLUETOOTH_SCAN` with `neverForLocation`, `BLUETOOTH_CONNECT`) | To find and talk to the display. Location is not used. |
| 8 to 11 (API 26–30) | Location (`ACCESS_FINE_LOCATION`) | Older Android versions require it for any Bluetooth scan. The app does not read your location. |
| All | Internet (`INTERNET`) | Used only by the optional update check and download (Settings › Updates). Nothing else in the app uses the network. |
| All | Install unknown apps (`REQUEST_INSTALL_PACKAGES`) | Lets you install a verified LOY Pixel update. Android asks you to allow it for LOY Pixel the first time, and asks you to confirm every install. |

Photos come through the system photo picker, so the app needs no storage permission. If you deny Bluetooth access, you can still use the simulator, and Settings has an "Open app settings" shortcut.

## Features

- **Connect**: scan for nearby displays (FFF0 service or a `YS`/`TL` name), connect, and reconnect automatically to the last display, with growing pauses between attempts. The app disconnects cleanly after a set time in the background (1, 2, 5 or 15 minutes) and when it closes.
- **Quick controls**: power, brightness (0–15; 0 turns the display off), rotation, and syncing the time from the phone.
- **Library**: the 57 built-in animations from `loy_pixel/gifs`, plus your own saved drawings and imports. Filter by category, favorites, or your own items. A send shows progress and can be cancelled.
- **Studio**:
  - pixel editor: pencil, eraser, fill and eyedropper, undo and redo, pinch-zoom with a grid
  - text: the pixel font as an animation, or the display's own font as a native text program
  - photo or GIF import, with crop or fit
- **Clocks**: 12 clock designs that tick on the display's own real-time clock, so they keep running when the phone leaves. The time is synced first.
- **Built into the display**: firmware clock, countdown, stopwatch, scoreboard, music spectrum, and the games Snake, Blocks, Breakout and Arcade with a D-pad. These are labelled "Built into display; may not exist on every firmware."
- **Diagnostics**:
  - connection, signal (RSSI), MTU and firmware details
  - compatibility verdict
  - transfer profile and statistics
  - a packet log of the last 200 frames
  - **Repair display**: the display's own Format Flash, which erases every stored program, behind a confirmation
- **Simulator**: try everything without a display. A simulated panel answers the real protocol.
- **Settings**: theme (system, dark or light), auto-reconnect, background disconnect time, opt-in updates, About, and a "Discover LOY Studio" card.

## Privacy and updates

- The display is controlled over Bluetooth only. There is no account, no analytics and no tracking, and your drawings and settings stay on the phone (backups are off).
- The app touches the network only for updates, and only in two cases. Either you turned on **Check for updates** in Settings › Updates (off by default), and then it checks at most once per app start and once every 12 hours. Or you tapped **Check now** or **Install update**. With the switch off and no tap, it makes no network requests.
- A check is one request to `api.github.com` for the latest releases of `WahdanZ/loy-pixel`, with the user agent `LOY-Pixel-Android/<version>`. Prereleases are offered only if you are running a prerelease.
- **Nothing is installed without your tap.** Install update downloads `LOY-Pixel-Android.apk`, `SHA256SUMS.txt` and `SHA256SUMS.txt.sig` over HTTPS. Downloads come only from GitHub hosts (every redirect is checked) and are capped at 100 MB. Then:
  1. the Ed25519 signature in `SHA256SUMS.txt.sig` must verify over `SHA256SUMS.txt` against the public key built into the app (the same key the desktop app uses);
  2. the APK's SHA-256 must match its line in `SHA256SUMS.txt`;
  3. the APK must be LOY Pixel itself and newer than the running version.
  If any check fails, the file is deleted and the reason is shown. Otherwise the display is disconnected cleanly and Android's own installer asks you to confirm. Android also refuses an update signed with a different key than the installed app.

### Hardware safety rules the app enforces

These follow `docs/hardware/safety.md` and `docs/hardware/slots.md`:

- Stop-and-wait only: one frame in flight, waiting for its ACK (`swnd = 1`).
- Normal uploads go silently to the hidden Flash slot (1 or 2, whichever is not playing). The app then switches with `dispatch_program(slot)` plus `pgm_play(model=1, index=slot-1)`, so there is no flicker and no factory intro.
- Slot 3 is RAM only. The app uses it only for the blank screen behind a built-in game.
- Slots 4–8 (on-device schedules) are never written.
- OTA firmware frames (`cmd_type 4`) cannot be built: `buildFrame` and the transport both refuse them.
- Cancelling a transfer stops between frames, so the display keeps playing what it showed before.

## Verified vs simulated

- **Not tested on real hardware.** No physical display has been driven by this Android app. Everything was developed against the shared protocol test fixtures and the built-in simulator.
- **Byte-exact with the reference implementation.** Every command, program and image case in `mobile/test/fixtures` (generated from the Python library) is checked by the JVM unit tests, together with the decoder and parser cases.
- **Behaviour on a real panel** (slot switching by list position, Format Flash recovery) was verified only on EXYC-A V2.8.7 with LOY Studio. LOY Pixel Android follows the same rules but has not repeated those checks.
- The built-in firmware modes and games come from the vendor app's protocol and have not been verified on hardware.
- The Android emulator has no Bluetooth LE, so emulator checks cover only the UI and the simulator.
- The updater's checks are unit-tested: the RFC 8032 test vector, a vector made by the desktop signer, and tampered sums, signature, hash and key. A full download and install of a newer signed release has not been exercised yet, because no such release exists so far.

## Build

Requirements: JDK 17 and the Android SDK (platform 35). Gradle is provided by the wrapper.

```bash
cd android
./gradlew :app:testDebugUnitTest   # JVM unit tests (golden fixtures are read from ../mobile/test/fixtures)
./gradlew :app:assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease     # app/build/outputs/apk/release/app-release.apk
```

The build reads `../loy_pixel/gifs/*.gif` and `../loy_pixel/catalog.py` from the repository and packs them into the APK's assets, so build from a full checkout.

CI uses this single command, in both `.github/workflows/android.yml` and the tag job in `ci.yml`:

```bash
cd android && ./gradlew --no-daemon :app:testDebugUnitTest :app:assembleRelease
```

Output: `android/app/build/outputs/apk/release/app-release.apk`.

### Release signing

The release build is signed from these environment variables (GitHub secrets in CI):

| Variable | Content |
|---|---|
| `LOY_PIXEL_KEYSTORE_B64` | The keystore file, base64-encoded |
| `LOY_PIXEL_KEYSTORE_PASSWORD` | Keystore password |
| `LOY_PIXEL_KEY_ALIAS` | Key alias |
| `LOY_PIXEL_KEY_PASSWORD` | Key password |

The in-app updater does not depend on the APK signing key; it trusts only the separate Ed25519 key that signs `SHA256SUMS.txt` in CI (`UPDATE_PUBLIC_KEY_HEX` in `app/build.gradle.kts`). Android adds its own check: an update must carry the same APK signing certificate as the installed copy.

If `LOY_PIXEL_KEYSTORE_B64` is not set, the release APK is signed with the local **debug key**. That is fine for sideloading tests, but such builds cannot be updated by a properly signed build without uninstalling first. Never commit a keystore: `*.jks` and `*.keystore` are git-ignored.

## Layout

```
app/src/main/java/io/github/wahdanz/loypixel/
  protocol/   frames, TLVs, commands, decoder, YSTP01 + GIF codecs, stop-and-wait transport, slot presenter, compatibility DB, simulated panel
  ble/        GATT link and scanner
  display/    DisplayController (connection, reconnect, uploads, built-in modes, repair, packet log)
  render/     pixel canvas, bitmap fonts, clock designs, text renderer
  data/       preferences, built-in catalog, local library
  update/     opt-in updater: GitHub release check, Ed25519 (RFC 8032) verify, SHA256SUMS check, PackageInstaller
  ui/         Compose screens
app/src/test/ golden-fixture, transport/slot, render/codec and updater tests
```
