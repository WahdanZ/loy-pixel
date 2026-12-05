# Research notes (experimental)

Background research behind LOY Pixel's protocol code. Nothing here is a product feature.

- **What it is:** notes from static analysis of the vendor Android app (LOY PLAY 1.7.15), BLE captures
  summarised as tables, and hardware runs on one display (EXYC-A V2.8.7).
- **What it is not:** no vendor APKs, firmware images or raw packet captures are included or distributed.
  Secrets found in the vendor app are redacted.
- **Evidence labels:** `VERIFIED RUNTIME` (seen on hardware), `VERIFIED STATIC` (read in the app's code,
  not run), `UNTESTED`. Only runtime results count as compatibility.

| File | Topic |
|---|---|
| [protocol-specification.md](protocol-specification.md) | Frame format, TLVs, responses |
| [command-reference.md](command-reference.md) | Command table with evidence level |
| [image-format.md](image-format.md) | YSTP01 image/GIF encoding |
| [ble-analysis.md](ble-analysis.md) | GATT layout, scan, handshake |
| [dynamic-testing.md](dynamic-testing.md) | Hardware test procedure |
| [hardware-compatibility.md](hardware-compatibility.md) | OEM family and other projects |
| [related-projects.md](related-projects.md) | What other open-source projects found, with licenses |
| [privacy-audit.md](privacy-audit.md), [network-endpoints.md](network-endpoints.md) | What the vendor app sends to the cloud |
| [application-analysis.md](application-analysis.md), [evidence-log.md](evidence-log.md), [open-questions.md](open-questions.md) | Method and open items |
| [firmware/](firmware/README.md) | Firmware notes (read-only research, no flashing) |
