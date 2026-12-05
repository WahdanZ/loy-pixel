# Contributing

Thanks for helping. Bug reports with *Developer → Diagnostics → Copy for a bug report* output are the
most useful thing you can send, especially for displays or firmware we have not tested.

## Set up

```bash
python3 -m venv .venv
.venv/bin/pip install -r requirements-dev.txt
.venv/bin/pytest -q
(cd mobile && node --test test/)
.venv/bin/python -m loy_pixel serve
```

Open http://127.0.0.1:18430 and use *Try the simulator* to work without a display.

## Rules

- Read [docs/hardware/safety.md](docs/hardware/safety.md) first. Pull requests that add sliding-window
  transfers on hardware, firmware flashing, or bypass `present_program()` will not be merged.
- Claims about hardware need a hardware run. Mark anything else as reported or static.
- No vendor APKs, firmware, raw captures, Bluetooth addresses, serial numbers or personal data in commits.
- If you change `loy_pixel/protocol/`, update the JS port in `mobile/protocol/` and run
  `python tools/gen_js_fixtures.py` so both stay byte-identical.
- No telemetry, accounts or network calls the user did not ask for.
- Keep dependencies few. The UI is plain HTML/CSS/JS modules with no build step.
