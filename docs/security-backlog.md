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
- The updater only checks for releases; it never downloads or installs.

## Deferred
| Item | Why it matters | Notes |
|---|---|---|
| HTTPS for remote access | Wi-Fi traffic (including the login) is plain HTTP | Needs local certificates that phones trust; the UI warns instead |
| Signed desktop builds | macOS builds are ad-hoc signed (not notarized), Windows builds are unsigned | Needs paid Apple Developer ID and a Windows code-signing certificate |
| Android release signing key | Without a stable key, CI signs the APK with a throwaway debug key, so updates may need uninstall + reinstall | Add `LOY_PIXEL_KEYSTORE_B64`, `LOY_PIXEL_KEYSTORE_PASSWORD`, `LOY_PIXEL_KEY_ALIAS`, `LOY_PIXEL_KEY_PASSWORD` repository secrets |
| BLE pairing / panel password | Anyone in Bluetooth range can connect to the display when it is free | The API has a `ble_password` control action, untested on hardware and not shown in the UI |
| Content Security Policy for inline styles | `style-src` allows inline styles used by the UI | Low risk: no user HTML is rendered |
| Locked dependencies | `requirements.txt` sets minimum versions only; release builds take the newest | Consider a lock file with hashes for release builds |
