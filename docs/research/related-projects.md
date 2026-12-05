# Related projects (checked December 2026)

LOY Pixel uses **facts** (byte layouts, command numbers, behaviour reports) from these projects. No code
was copied from them. Licenses were checked on each repository; a fact is not copyrightable, but the
projects deserve credit.

| Project | License | What we learned | How LOY Pixel uses it |
|---|---|---|---|
| [insanemal/popledder](https://github.com/insanemal/popledder) | Apache-2.0 | `pgm_key` (TLV `0x35`) returns 21-byte rows per slot, a non-zero key means the slot holds content; `pgm_play` GET (TLV `0x36`) returns the play queue; `dev_info` trailing markers (`pwd`, `remote`, `HS`, `FONT:`, `CLOCK:`); programs uploaded by third-party tools are not shown in the official app; reports EXYC-A V2.8.8 | Read-only *Developer → Programs*, capability parsing, compatibility entry. Marked unverified. |
| [samrodrigues/loy-space-protocol](https://github.com/samrodrigues/loy-space-protocol) | GPL-3.0 | Same `AA 55 FF FF` framing on LOY SPACE backpacks; canvas (real-time draw) mode entered with TLV `0x30` value `0x90`, left with `0x65`; fill-rectangle draw command | `cmd_canvas_mode()` (facts only; no GPL code). Unverified. |
| [stared/nyan-led-skills](https://github.com/stared/nyan-led-skills) | No license file | Independent confirmation of the GATT layout and checksum on Nyan Gear backpacks | Compatibility notes only |
| [Dujonkev/loy-backpack](https://github.com/Dujonkev/loy-backpack) | MIT | Some backpack firmware uses a legacy upload (196-byte chunks, bare finalize) | Documented as not supported |
| [IOKernel/idotmatrix-api-client](https://github.com/IOKernel/idotmatrix-api-client) | GPL-3.0 | iDotMatrix uses a different service and framing | Listed as not compatible |
| [derkalle4/python3-idotmatrix-library](https://github.com/derkalle4/python3-idotmatrix-library) (checked by search only) | see repository | Boards sold as "iDot" pair with the iDotMatrix app and advertise as `IDM-*` | Listed as not compatible; no LOY-branded "iDot 1/2/3" product was found |
| [Blueforcer/awtrix3](https://github.com/Blueforcer/awtrix3) | Custom terms (GitHub shows NOASSERTION) | Ulanzi/AWTRIX clocks are Wi-Fi ESP32 devices | Listed as not compatible |
| [wled/WLED](https://github.com/wled/WLED) | EUPL-1.2 | Wi-Fi LED firmware, different device class | Not applicable |

No compatibility is claimed from these sources alone. See [../hardware/compatibility.md](../hardware/compatibility.md).
