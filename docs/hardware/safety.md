# Hardware safety rules

These rules come from real runs on a LOY 64×64 display (EXYC-A, firmware V2.8.7). Breaking
them can freeze the display until a USB power cycle, scramble its program list, or worse.
Code and tests refer to them by number.

1. **Pixels are write-only.** The display has no command to read its screen back. The live
   preview in the app is what LOY Pixel last sent (`now_playing`), shared with every open window
   over a WebSocket.
2. **Stop-and-wait only (`swnd = 1`).** Sending the next packet before the display confirms the
   last one (a sliding window, `swnd > 1`) froze the display's Bluetooth receiver until it was
   unplugged. Profiles with a larger window exist only for the simulator; `BleTransport.set_profile()`
   refuses them on real hardware and the API returns an error.
3. **Double-buffered uploads.** Normal uploads go silently (`show_now=False`) into the slot that is
   *not* showing (slot 1 ↔ 2), then the display switches to it with `dispatch_program` +
   `pgm_play(model=1, index=slot-1)`. This avoids the factory intro screen during transfers. All live
   uploads go through `present_program()` in `loy_pixel/server.py`. Temporary alerts use RAM slot 3
   and switch back afterwards. See [slots.md](slots.md).
4. **On-display schedules are off.** Writing PERIOD_PRO schedules (TLV `0x16`) to flash slots 4–8 showed
   the factory logo and broke slot-2 switching on V2.8.7, even after a full delete and power cycle.
   The code stays behind `LOY_EXPERIMENTAL_DEVICE_SCHEDULE=1` for research only.
5. **Always disconnect cleanly.** Killing the app without `transport.disconnect()` can leave the display
   half-connected (it stops advertising) until a 3-second USB power cycle. The desktop app, CLI server
   and tests all go through `shutdown_ble()`.
6. **`pgm_play` picks by list position, not slot id.** `pgm_play(model=1, index)` plays the index-th
   program in the display's internal list. Slots 1 and 2 must stay the first two entries, written in
   that order after any wipe. Never write a RAM program over a slot that holds a flash program: it leaves
   a dead list entry that shifts every later switch. **Recovery:** the display's own Format Flash command
   (TLV `0x08` value `03`), exposed as *Displays → Repair display* (`POST /api/display/repair`), resets
   the list and erases every stored program.
7. **Never send firmware (OTA) commands.** `cmd_type = 4` could brick the display. `build_frame()` raises
   if asked to build one, in both the Python and the JavaScript protocol code. LOY Pixel has no
   firmware-flashing feature and will not add one.
