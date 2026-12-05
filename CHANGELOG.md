# Changelog

## 1.1.0-beta.1 (2026-12-05)

**New**
- **Android app (beta):** a native app that controls the display directly over Bluetooth, no computer
  needed. Download `LOY-Pixel-Android.apk` from the release. Tested with its simulator and unit tests only.
- **macOS DMG** downloads, and an Intel Mac build when the CI runner is available.
- **Home → Quick start:** one tap sends a clock or a popular animation right after you connect.
- Product website: https://wahdanz.github.io/loy-pixel/

**Fixed**
- Your own GIFs (`/user_gifs/…`) were readable by any device on your Wi-Fi when remote access was on.
  They now need the remote-access password like everything else.
- After an update, a browser could keep running the old interface from its cache. App files now always
  revalidate.
- The app now says when it cannot reach its own server and retries with backoff instead of failing silently.
- Library names no longer run into their emoji.

**Changed**
- Remote access shows a clear warning that it is unencrypted HTTP for trusted home networks only.
- macOS CI builds moved from the retired `macos-14` runner to `macos-latest`.


## 1.0.0-beta.1 (2026-12-05)

First release of LOY Pixel as its own app, extracted from LOY Studio.

**New**
- New interface: Home, Displays, Library, Studio, Clocks, Schedule, Settings, Developer; onboarding,
  dark/light/system themes, phone layout, keyboard and screen-reader labels.
- Playlist: rotate GIFs and clocks while no schedule rule is active (10-minute minimum).
- Favorites, saved artwork editing, frame-by-frame animation with onion skin and preview.
- *Developer → Programs*: read which slots hold content and the play queue (unverified on hardware).
- Compatibility database with evidence levels; capability markers parsed from `dev_info`.
- Command line: `loy-pixel scan | status | connect | gif | image | text | notify | brightness | power | clock`.
- Update check that only tells you about new releases (off by default, never installs anything).
- New icon and branding.

**Kept from LOY Studio** (unchanged hardware paths): BLE transport with stop-and-wait only, slot 1↔2
double buffering, RAM alert slot, Repair display, hardware RTC clocks, weather clock, weekly schedule,
GIF/photo/video/text/QR/effects, games and timers, LAN password access, packet monitor, benchmark.

**Removed**: Desk OS, Android StandBy and phone surfaces, Mac remote deck, multi-display orchestration,
developer workspace, AI assistant, audio/meeting tools, calendar and Mac context automation, desk
notifications, Matter bridge, self-installing updater.

**Known limits**: desktop builds are unsigned (Windows) or ad-hoc signed (macOS, not notarized). This
release was tested with the simulator; real-display testing of the LOY Pixel builds is pending.
