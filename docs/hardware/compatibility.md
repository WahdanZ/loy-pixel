# Compatibility

LOY Pixel speaks the YS / YSTP01 Bluetooth LE protocol (GATT service `FFF0`, write `FFF2`, notify `FFF1`,
frames starting `AA 55 FF FF`). The live list is in the app under *Developer → Compatibility* and in
`loy_pixel/hardware.py`.

**Evidence levels**

- **verified**: a maintainer ran it on that exact firmware.
- **reported**: another open-source project reports it on its own hardware. Not tested by LOY Pixel.
- **static**: only known from reading the vendor app. Not tested anywhere we know of.
- **broken**: tested and known not to work.

| Display | Firmware | Status | Notes |
|---|---|---|---|
| LOY 64×64 desk display (EXYC-A) | V2.8.7 | verified | Connect, brightness, power, time sync, GIF/image upload, hardware clocks, double buffer, Repair (format flash), stop-and-wait. Sliding window and on-display schedules: **broken**. Text programs, built-in games, music spectrum, power/brightness timers: static only. |
| LOY SPACE / LOY PLAY panel (EXYC-A) | V2.8.8 | reported | GIF upload, program-key and play-queue queries (popledder). |
| LOY SPACE LED backpacks (Nyan Gear, LOY bags, other rebrands) | various | reported | Same framing (loy-space-protocol, nyan-led-skills, loy-backpack). Some backpack firmware uses a legacy 196-byte chunk layout that LOY Pixel does **not** implement. |

**Not compatible** (look similar, different protocol): iDotMatrix (`IDM-*`; boards sold as "iDot" pair with
the iDotMatrix app and belong here; we found no LOY-branded "iDot 1/2/3" product to test), iPixel Color / BK Light,
Ulanzi / AWTRIX clocks (Wi-Fi ESP32 firmware).

**About this release.** LOY Pixel 1.x (beta) reuses the transfer and slot code that was verified on
EXYC-A V2.8.7 in LOY Studio. The LOY Pixel builds themselves (desktop and Android) were tested against the simulator only.
If you try it on real hardware, please report what you see (include *Developer → Diagnostics → Copy for a bug report*).

## Tests that need a real display

Automated tests use `MockTransport`. These need a person and a display:

1. Scan finds the display; connect shows model and firmware in *Displays*.
2. Send a pack GIF, then another: no factory logo between them (double buffer).
3. Send a hardware clock; quit LOY Pixel; the clock keeps ticking.
4. Quick alert from *Studio → Text*: shows, then returns to the previous content.
5. Quit LOY Pixel and reopen: the display is found again without a USB power cycle (clean disconnect).
6. *Developer → Programs*: slots 1/2 report content (first hardware check of `pgm_key`).
7. *Displays → Repair display*: content comes back.

Run the server from a normal terminal for these. On macOS a process without Bluetooth permission is
stopped by the system as soon as it touches Bluetooth.
