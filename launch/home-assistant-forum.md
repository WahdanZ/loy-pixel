# Home Assistant Community forum post

Prepared, not posted. Category: **Share your Projects!** (or *Third party integrations* only once a real
integration exists). Read the forum's rules on self-promotion first and disclose authorship.

**Title:** LOY Pixel: local API + CLI for 64×64 Bluetooth LED pixel displays (no HA integration yet)

---

Hi all, I'm the author of **LOY Pixel**, a free, open-source (MIT) and offline controller for 64×64 Bluetooth LE
LED pixel displays that use the YS / YSTP01 protocol (EXYC-A). It talks to the display directly over Bluetooth:
no account, no cloud, no telemetry.

**Up front: there is no Home Assistant integration.** I'm posting because the app has a local REST API and a
command line, and I'd like to know what HA users would actually want before building anything.

### What exists today

- A local HTTP + WebSocket API on `http://127.0.0.1:18430` (this computer only by default)
- A `loy-pixel` command line that talks to the running app
- Temporary alerts that go to a separate slot and then return to whatever the display was showing
- Hardware clocks that keep ticking on the display itself

API reference: https://github.com/WahdanZ/loy-pixel/blob/main/docs/api.md

### Examples

Show an alert for 10 seconds, then go back to the previous content:

```bash
curl -X POST http://127.0.0.1:18430/api/notify -H 'Content-Type: application/json' \
  -d '{"title":"BUILD","subtitle":"PASSED","style":"success","duration_s":10}'
```

Send a built-in GIF:

```bash
curl -X POST http://127.0.0.1:18430/api/gif_pack/send -H 'Content-Type: application/json' \
  -d '{"file":"03_matrix_rain.gif"}'
```

Set brightness and turn the display off:

```bash
curl -X POST http://127.0.0.1:18430/api/control -H 'Content-Type: application/json' \
  -d '{"action":"brightness","level":6}'
curl -X POST http://127.0.0.1:18430/api/control -H 'Content-Type: application/json' \
  -d '{"action":"power","on":false}'
```

Show a clock that runs on the display's own clock:

```bash
curl -X POST http://127.0.0.1:18430/api/hw_text_clock -H 'Content-Type: application/json' \
  -d '{"shape":"hw_neon_ring"}'
```

Read status:

```bash
curl http://127.0.0.1:18430/api/status
```

The same from the CLI:

```bash
loy-pixel notify BUILD PASSED --style success
loy-pixel gif 03_matrix_rain.gif
loy-pixel brightness 6
loy-pixel clock hw_synthwave_sun
```

Requests need `Content-Type: application/json`, and you can add an `X-LOY-Source: home-assistant` header so the
app shows where a change came from.

### Limits, honestly

- The API listens on localhost. Other machines (for example a Home Assistant OS box) need LAN mode, which uses a
  password session over **plain HTTP**: trusted home networks only. A clean token flow for automations is one of
  the things I'd like input on.
- LOY Pixel needs a computer (or the Android beta app) with Bluetooth near the display. It is not an ESPHome or
  Wi-Fi device.
- Verified hardware: one LOY 64×64 desk display with EXYC-A firmware V2.8.7. Other LOY SPACE / LOY PLAY
  devices are reported by other projects but untested by me. iDotMatrix, iPixel and AWTRIX are not compatible.

### Questions for you

1. Would you prefer a custom integration (HACS), MQTT, or just documented `rest_command` examples?
2. What would you show: alerts, presence/meeting status, clocks, sensor values?
3. Would a token for automations (instead of the browser password session) be enough for LAN use?

Project: https://github.com/WahdanZ/loy-pixel · Website: https://wahdanz.github.io/loy-pixel/

LOY Pixel is independent and not affiliated with the display maker.
