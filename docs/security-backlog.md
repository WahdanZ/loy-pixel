# Security backlog (deferred work)

LOY Pixel is a local app. The baseline below is in place; the items after it are known gaps that were
deliberately left for later. Report vulnerabilities as described in [SECURITY.md](../SECURITY.md).

## In place
- Remote (Wi-Fi) access is **off by default**, needs a password (PBKDF2), per-device sessions, login rate
  limiting, Host/Origin checks against DNS rebinding and cross-site requests.
- Settings that open the network (`lan_enabled`, `update_check`) can only be changed on the computer itself.
- Your own GIFs and artwork need the password over Wi-Fi (fixed in 1.1.0-beta.1).
- Destructive display actions (Repair / Format Flash, Delete all programs, deleting library items) ask first.
- No OTA firmware commands can be built (`cmd_type 4` raises). No telemetry, accounts or cloud.
- Updates (desktop and Android) install only on a click/tap and only after the Ed25519 signature over
  `SHA256SUMS.txt` and the file hash verify; the Android installer also checks the APK's signing key.

## Deferred
| Item | Why it matters | Notes |
|---|---|---|
| HTTPS for remote access | Wi-Fi traffic (including the login) is plain HTTP | Needs local certificates that phones trust; the UI warns instead |
| Signed desktop builds | macOS builds are ad-hoc signed (not notarized), Windows builds are unsigned | Needs paid Apple Developer ID and a Windows code-signing certificate |
| BLE pairing / panel password | Anyone in Bluetooth range can connect to the display when it is free | The API has a `ble_password` control action, untested on hardware and not shown in the UI |
| Content Security Policy for inline styles | `style-src` allows inline styles used by the UI | Low risk: no user HTML is rendered |
| Locked dependencies | `requirements.txt` sets minimum versions only; release builds take the newest | Consider a lock file with hashes for release builds |
