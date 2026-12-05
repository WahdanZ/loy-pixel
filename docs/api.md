# Local API

LOY Pixel runs an HTTP + WebSocket server on `http://127.0.0.1:18430` (this computer only). With Wi-Fi
access turned on (*Settings → Use from your phone*, or `--lan`), other devices need a password session.

Rules for every request:

- JSON bodies with `Content-Type: application/json` (other types get `415`).
- Browsers from other websites are blocked (Host and Origin checks), so a web page cannot drive your display.
- Some paths are only accepted from this computer: `/api/display/repair`, `/api/auth/set_password`,
  `/api/auth/sessions`, `/api/update/*`, and the `lan_enabled` / `update_check` settings.
- Send `X-LOY-Source: <name>` to label where a change came from (shown under *Recently sent*).

## Display

| Method | Path | Body / query | Notes |
|---|---|---|---|
| GET | `/api/status` | | Connection, brightness, now playing, hardware summary |
| GET | `/api/scan` | `?timeout=5&all=0` | Nearby displays |
| POST | `/api/connect` | `{"address": "...", "name": "..."}` or `{"mock": true}` | No address: last display |
| POST | `/api/disconnect` | `{}` | Clean BLE disconnect |
| POST | `/api/control` | `{"action": ...}` | See actions below |
| POST | `/api/display/repair` | `{}` | Format flash and restore (local only) |
| GET | `/api/programs` | `?max=12` | Slot occupancy + play queue (unverified) |
| GET | `/api/transfer` / POST `/api/transfer/cancel` | | Upload progress / cancel |

`/api/control` actions: `power {on}`, `brightness {level 0-15}`, `rotate {degrees}`, `mirror {enabled}`,
`sync_time`, `clock {style}`, `countdown {hours, minutes, seconds}`, `stopwatch`, `scoreboard {red, blue}`,
`game_launch {game_id}`, `game_opt {opt: up|down|left|right|start|pause|exit}`, `delete_all`,
`power_schedule {periods: ["08:00-23:00"]}`, `brightness_schedule {entries: [{time, level}]}`.
Timers, games and text programs come from the vendor app and are untested on hardware (see compatibility).

## Content

| Method | Path | Body |
|---|---|---|
| GET | `/api/gif_pack` | Built-in and saved GIFs with labels |
| POST | `/api/gif_pack/send` | `{"file": "03_matrix_rain.gif"}` |
| POST | `/api/upload_media` | `{"data_b64": "...", "passthrough_gif": true}` |
| POST | `/api/upload_frames` | `{"frames": [base64 RGB 64×64×3], "speed": 9}` |
| POST | `/api/send_text` | `{"text", "color", "bg", "size", "scroll": left|right|up|static, "speed"}` |
| POST | `/api/notify` | `{"title" (≤10), "subtitle", "style": success|info|warning|error, "duration_s"}` |
| POST | `/api/process_image` | `{"data_b64", "fit", "brightness", "contrast", "saturation", "dither", "send"}` |
| POST | `/api/upload_video` | `{"data_b64", "filename", "start_s", "duration_s", "fps", "send"}` (needs ffmpeg) |
| GET/POST | `/api/procedural` | GET lists effects; POST `{"effect", "color1", "color2", "send"}` |
| POST | `/api/qrcode` | `{"text", "fg", "bg", "send"}` |
| POST | `/api/export_gif` | `{"frames", "delay_ms"}` → `gif_b64` |
| GET/POST/DELETE | `/api/library`, `/api/library/{id}` | Saved pixel art |
| GET | `/api/gif_search` | `?q=` (internet: Wikimedia Commons) |
| POST | `/api/gif_fetch_send` | `{"url": "https://...", "send", "save_name"}` |

## Clocks, schedule, settings

| Method | Path | Body |
|---|---|---|
| POST | `/api/hw_text_clock` | `{"shape": "hw_neon_ring", "color", "accent", "bg_gif", "bg_mode": behind|mask}` |
| GET | `/api/hw_clock_preview/{shape}` | PNG preview |
| POST | `/api/weather_clock` | `{"city": "Berlin"}` (internet: open-meteo.com) |
| GET/POST | `/api/work_schedule` | `{"enabled", "rules": [...]}` |
| POST | `/api/work_schedule/apply`, `/test_rule`, `/preset` | |
| POST | `/api/playlist/next` | `{}` |
| GET/POST | `/api/settings` | Partial update; unknown keys rejected |
| GET | `/api/update/check` | Local only; asks GitHub for the newest release |
| POST | `/api/update/install` | Local only; downloads, verifies the signature and checksum, then restarts as the new version (packaged macOS/Windows app) |

## Developer

`GET /api/diagnostics`, `GET /api/packets`, `GET/POST /api/ble_profile`, `POST /api/benchmark {"bytes"}`,
`GET /api/compatibility`.

## WebSocket

`GET /ws` sends `{"event": ..., "data": ...}` messages: `status_update`, `transfer_update`,
`schedule_update`, `settings_update`, `library_update`, `clients_update`. Send `ping` to get `pong`.

## Examples

```bash
curl -X POST http://127.0.0.1:18430/api/notify -H 'Content-Type: application/json' \
  -d '{"title":"BUILD","subtitle":"PASSED","style":"success","duration_s":10}'
```

```bash
loy-pixel notify BUILD PASSED --style success
```
