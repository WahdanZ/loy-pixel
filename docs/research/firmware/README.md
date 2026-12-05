# Firmware research (experimental, read-only)

LOY Pixel **does not** flash firmware and has no plan to. This folder only records what is known.

- The protocol has an OTA command type (`cmd_type = 4`). Sending it could brick a display, so both the
  Python and JavaScript frame builders refuse to build it (safety rule 7) and tests check that.
- Firmware versions seen: `V2.8.7` (EXYC-A, maintainer hardware), `V2.8.8` (reported by popledder).
  The version string comes from the `dev_info` reply (TLV `0x0A`).
- Behaviour differences seen on V2.8.7: sliding-window transfers freeze the receiver; flash PERIOD_PRO
  schedules break slot switching. Unknown whether later firmware fixes either.
- Some backpack firmware uses an older upload layout (196-byte chunks). Unknown which versions.

**Not in this repository, on purpose:** firmware images, vendor APKs, raw captures with device serials or
Bluetooth addresses. Please do not add them in pull requests.
