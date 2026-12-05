"""
Server-level tests: slot/double-buffer invariants, concurrency, LAN auth guards, scheduler,
on-device Flash schedule, updater integrity and graceful BLE shutdown.

Runs fully offline against MockTransport + aiohttp's TestClient (no BLE, no network).
"""

from __future__ import annotations

import asyncio
import base64
import hashlib
import json
import os
import shutil
import sys
import tempfile
from pathlib import Path
from typing import Any, Dict, List, Optional

import aiohttp
import pytest

ROOT = Path(__file__).resolve().parent.parent
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

# Isolate all user data BEFORE importing the server (DATA_DIR is resolved at import time)
# (tests/conftest.py sets it first; this keeps the module runnable on its own.)
_DATA_DIR = Path(os.environ.get("LOY_PIXEL_DATA_DIR") or tempfile.mkdtemp(prefix="loy_pixel_test_"))
os.environ["LOY_PIXEL_DATA_DIR"] = str(_DATA_DIR)

from aiohttp.test_utils import TestClient, TestServer  # noqa: E402

from loy_pixel import server as S  # noqa: E402
from loy_pixel import lan as LAN  # noqa: E402
from loy_pixel import lan_access as ACCESS  # noqa: E402
from loy_pixel import updater as UPD  # noqa: E402
from loy_pixel import work_schedule as WS  # noqa: E402
from loy_pixel.security import LanAuthStore, LoginRateLimiter, host_allowed, same_origin  # noqa: E402
from loy_pixel.storage import read_json  # noqa: E402
from loy_pixel.protocol import TLV, MockTransport, PacketParser  # noqa: E402
from loy_pixel.protocol.framing import decode_tlv_length  # noqa: E402

LIVE = set(S.LIVE_SLOTS)


# ---------------------------------------------------------------------------
# A mock panel that models what is VISIBLE and flags writes to the visible program
# ---------------------------------------------------------------------------

def _tlvs(payload: bytes) -> List[tuple]:
    out, i = [], 0
    while i < len(payload):
        tag = payload[i]
        length, used = decode_tlv_length(payload, i + 1)
        start = i + 1 + used
        out.append((tag, payload[start:start + length]))
        i = start + length
    return out


class PanelMock(MockTransport):
    def __init__(self, *a: Any, **kw: Any) -> None:
        super().__init__(*a, **kw)
        self.visible: Any = None          # 1-based program id, "sequence", or None
        self.writes: List[Dict[str, Any]] = []
        self.violations: List[str] = []
        self.deleted: List[int] = []

    async def send_frame(self, frame: bytes, *, wait_ack: bool = True, timeout: float = 5.0) -> Optional[Dict[str, Any]]:
        pkt = PacketParser().feed(frame)[0]
        tags = dict(_tlvs(pkt.payload))
        if TLV.ID_PRO in tags:
            prog = tags[TLV.ID_PRO][0] + 1
            ram = tags.get(TLV.DATA_SAVE, b"\x01")[0] == 0
            if prog == self.visible:
                self.violations.append(f"wrote to VISIBLE program {prog}")
            if not self.writes or self.writes[-1]["prog"] != prog or self.writes[-1]["sno_end"] != pkt.sno - 1:
                self.writes.append({"prog": prog, "ram": ram, "sno_end": pkt.sno})
            else:
                self.writes[-1]["sno_end"] = pkt.sno
        if TLV.DISPATCH in tags and tags[TLV.DISPATCH][0] == 2 and TLV.ID_PRO not in tags:
            self.visible = tags[TLV.DISPATCH][1] + 1
        if TLV.PGM_PLAY in tags and len(tags[TLV.PGM_PLAY]) >= 2:
            model, index = tags[TLV.PGM_PLAY][0], tags[TLV.PGM_PLAY][1]
            self.visible = index + 1 if model == 1 else ("sequence" if model == 0 else self.visible)
        if TLV.DELETE in tags:
            ids = [b + 1 for b in tags[TLV.DELETE][1:]]
            self.deleted.extend(ids)
            if self.visible in ids:
                self.violations.append(f"deleted VISIBLE program {self.visible}")
        return await super().send_frame(frame, wait_ack=wait_ack, timeout=timeout)


@pytest.fixture(autouse=True)
def fresh_server(monkeypatch: pytest.MonkeyPatch):
    """Fresh data dir + fresh controller state for every test."""
    for p in _DATA_DIR.iterdir():
        shutil.rmtree(p) if p.is_dir() else p.unlink()
    monkeypatch.setattr(S, "state", S.ControllerState())
    monkeypatch.setattr(ACCESS, "LAN_AUTH", LanAuthStore(ACCESS.LAN_AUTH_FILE))
    monkeypatch.setattr(ACCESS, "LOGIN_LIMITER", LoginRateLimiter())
    monkeypatch.setattr(S, "MockTransport", PanelMock)
    WS._schedule_cache.update(mtime=None, data=None)
    yield


def run(coro_fn):
    """Run `coro_fn(client)` against a live test server."""
    async def _main():
        app = S.create_app()
        app.on_startup.clear()  # no background loops in tests
        async with TestClient(TestServer(app)) as client:
            return await coro_fn(client)
    return asyncio.run(_main())


async def _connect(client) -> PanelMock:
    r = await client.post("/api/connect", json={"mock": True})
    assert r.status == 200, await r.text()
    return S.state.transport


FRAME = base64.b64encode(bytes(64 * 64 * 3)).decode()


# ---------------------------------------------------------------------------
# 1. Slot invariants across uploads, alerts and schedule rules
# ---------------------------------------------------------------------------

def test_slot_invariants_uploads_alerts_and_rules():
    async def body(c):
        panel = await _connect(c)
        steps = [
            ("/api/gif_pack/send", {"filename": "10_mode_coding.gif"}),
            ("/api/gif_pack/send", {"filename": "11_mode_on_air_meeting.gif"}),
            ("/api/upload_frames", {"frames": [FRAME], "width": 64, "height": 64}),
            ("/api/hw_text_clock", {"shape": "hw_neon_ring"}),
            ("/api/send_text", {"text": "HELLO"}),
            ("/api/work_schedule/test_rule", {"rule": {"name": "T", "kind": "gif", "target": "13_mode_coffee_break.gif",
                                                       "days": ["mon"], "start": "09:00", "end": "10:00"}}),
        ]
        seen_slots = []
        for path, payload in steps:
            r = await c.post(path, json=payload)
            data = await r.json()
            assert r.status == 200, (path, data)
            assert panel.visible == S.state.active_slot, path
            seen_slots.append(S.state.active_slot)
        assert set(seen_slots) <= LIVE
        assert all(a != b for a, b in zip(seen_slots, seen_slots[1:])), "must ping-pong 1<->2"

        # Alert: RAM slot 3, then automatic restore to the live slot and slot 3 deleted
        live_before = S.state.active_slot
        r = await c.post("/api/notify", json={"title": "BUILD", "duration_s": 1})
        assert r.status == 200
        assert panel.visible == S.ALERT_SLOT and S.state.temp_alert_active
        assert panel.writes[-1] == {**panel.writes[-1], "prog": S.ALERT_SLOT, "ram": True}
        await asyncio.sleep(1.4)
        assert panel.visible == live_before and not S.state.temp_alert_active
        assert S.ALERT_SLOT in panel.deleted

        # Upload while an alert is showing: new content appears, alert removed, no flicker
        await c.post("/api/notify", json={"title": "X", "duration_s": 30})
        r = await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        assert r.status == 200
        assert panel.visible == S.state.active_slot in LIVE and not S.state.temp_alert_active
        assert S.state.notify_restore_task is None

        assert panel.violations == []
        assert all(w["prog"] in LIVE | {S.ALERT_SLOT} for w in panel.writes)
        # mirror kept in sync for every path
        st = await (await c.get("/api/status")).json()
        assert st["now_playing"]["title"] == "Coding"
    run(body)


def test_live_slots_are_always_flash_and_alerts_clear_slot3_first():
    """Hardware finding: RAM over a Flash live slot corrupts the panel's position-based program list."""
    import inspect
    assert "persist" not in inspect.signature(S.present_program).parameters  # no RAM option for live slots

    async def body(c):
        panel = await _connect(c)
        await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        await S._apply_schedule_rule(
            {"id": "a", "name": "auto", "kind": "gif", "target": "13_mode_coffee_break.gif"},
        )
        assert all(not w["ram"] for w in panel.writes if w["prog"] in LIVE)
        before = len(panel.deleted)
        await c.post("/api/notify", json={"title": "X", "duration_s": 30})
        assert panel.deleted[before:] == [S.ALERT_SLOT]  # cleared before the RAM write
        assert [w for w in panel.writes if w["ram"]] and all(w["prog"] == S.ALERT_SLOT for w in panel.writes if w["ram"])
        assert panel.violations == []
    run(body)


def _fake_weather(monkeypatch: pytest.MonkeyPatch, temp: List[int]) -> None:
    monkeypatch.setattr(S, "fetch_open_meteo_weather", lambda city: {"city": city, "temp_c": temp[0], "kind": "cloudy"})


def _program_writes(panel: PanelMock) -> List[int]:
    return [w["prog"] for w in panel.writes if w["prog"] in LIVE]


def test_auto_refresh_skips_unchanged_rtc_clock(monkeypatch: pytest.MonkeyPatch):
    """B1: three identical automatic weather refreshes write Flash once; a change uploads again."""
    temp = [7]
    _fake_weather(monkeypatch, temp)

    async def body(c):
        panel = await _connect(c)
        results = [await S._upload_weather_clock("Berlin", source="Auto", dedupe=True) for _ in range(3)]
        assert [r.get("skipped", False) for r in results] == [False, True, True]
        assert len(_program_writes(panel)) == 1
        assert results[1]["slot"] == results[0]["slot"] == S.state.active_slot == panel.visible
        temp[0] = 8
        r = await S._upload_weather_clock("Berlin", source="Auto", dedupe=True)
        assert not r.get("skipped") and len(_program_writes(panel)) == 2
        assert panel.violations == []
    run(body)


def test_skip_still_syncs_rtc_and_updates_mirror(monkeypatch: pytest.MonkeyPatch):
    _fake_weather(monkeypatch, [7])

    async def body(c):
        panel = await _connect(c)
        await S._upload_weather_clock("Berlin", source="App", dedupe=True)
        sent: List[bytes] = []
        orig = panel.send_frame

        async def spy(frame: bytes, **kw: Any):
            sent.append(frame)
            return await orig(frame, **kw)
        panel.send_frame = spy  # type: ignore[method-assign]
        r = await S._upload_weather_clock("Berlin", source="Auto", dedupe=True)
        assert r["skipped"] and len(sent) == 1  # only the RTC time sync, no program frames
        assert S.state.now_playing["subtitle"].endswith("via Auto")
    run(body)


def test_manual_upload_and_interruptions_never_skip(monkeypatch: pytest.MonkeyPatch):
    """Manual clicks always upload; an alert, other content, manual control or a reconnect invalidate the key."""
    _fake_weather(monkeypatch, [7])

    async def body(c):
        panel = await _connect(c)
        auto = lambda: S._upload_weather_clock("Berlin", source="Auto", dedupe=True)  # noqa: E731
        await auto()
        assert not (await S._upload_weather_clock("Berlin", source="App")).get("skipped")
        n = len(_program_writes(panel))
        assert not (await auto()).get("skipped")  # manual upload carried no key
        assert len(_program_writes(panel)) == n + 1

        # An alert on screen must be replaced, not skipped
        await c.post("/api/notify", json={"title": "X", "duration_s": 30})
        assert not (await auto()).get("skipped") and not S.state.temp_alert_active

        # Other content in between
        await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        assert not (await auto()).get("skipped")

        # Manual control (e.g. delete_slots) and a reconnect drop the fingerprint
        assert (await auto())["skipped"]
        await c.post("/api/control", json={"action": "sync_time"})
        assert not (await auto()).get("skipped")
        await _connect(c)
        assert not (await auto()).get("skipped")
        assert panel.violations == []
    run(body)


def test_after_wipe_slot1_is_written_first():
    """pgm_play selects by list position, so after a wipe Slot 1 must be re-created before Slot 2."""
    async def body(c):
        await _connect(c)
        await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        await c.post("/api/control", json={"action": "delete_all"})
        d = await (await c.post("/api/gif_pack/send", json={"filename": "11_mode_on_air_meeting.gif"})).json()
        assert d["slot"] == S.LIVE_SLOTS[0]
    run(body)


# ---------------------------------------------------------------------------
# 2. Concurrency: simultaneous clients never collide on a slot
# ---------------------------------------------------------------------------

def test_concurrent_uploads_never_hit_the_visible_slot():
    async def body(c):
        panel = await _connect(c)
        reqs = [
            c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"}),
            c.post("/api/gif_pack/send", json={"filename": "11_mode_on_air_meeting.gif"}),
            c.post("/api/upload_frames", json={"frames": [FRAME], "width": 64, "height": 64}),
        ]
        results = await asyncio.gather(*reqs)
        assert all(r.status == 200 for r in results)
        assert panel.violations == []
        assert panel.visible == S.state.active_slot
    run(body)


# ---------------------------------------------------------------------------
# 3. LAN auth / CSRF / DNS-rebinding guards
# ---------------------------------------------------------------------------

@pytest.fixture
def as_lan_client(monkeypatch: pytest.MonkeyPatch):
    """Requests carrying X-Test-LAN: 1 are treated as coming from a phone on Wi-Fi."""
    monkeypatch.setattr(ACCESS, "_is_loopback_req", lambda req: req.headers.get("X-Test-LAN") != "1")
    return {"X-Test-LAN": "1"}


def test_request_guards_block_cross_site_and_rebinding():
    async def body(c):
        assert (await c.get("/api/status", headers={"Host": "evil.example:18420"})).status == 403
        r = await c.post("/api/control", json={"action": "sync_time"}, headers={"Origin": "https://evil.example"})
        assert r.status == 403
        r = await c.post("/api/auth/set_password", data='{"password":""}', headers={"Content-Type": "text/plain"})
        assert r.status == 415
        ws_bad = await c.get("/ws", headers={"Origin": "https://evil.example"})
        assert ws_bad.status == 403
        ok = await c.get("/api/status")
        assert ok.status == 200
        assert "script-src 'self'" in ok.headers["Content-Security-Policy"]
    run(body)
    assert host_allowed("127.0.0.1:18420") and host_allowed("[::1]:1") and host_allowed("my-mac.local:18420")
    assert host_allowed("192.168.1.20:18420") and not host_allowed("attacker.com:18420")
    assert same_origin("http://192.168.1.20:18420", "192.168.1.20:18420")
    assert not same_origin("null", "127.0.0.1:18420")


def test_lan_locked_until_password_then_sessions(as_lan_client):
    lan = as_lan_client

    async def body(c):
        r = await c.post("/api/auth/login", json={"password": "1234"}, headers=lan)
        assert r.status == 403 and (await r.json())["setup_required"]
        assert (await c.get("/api/status", headers=lan)).status == 401
        # Password can only be set from the Mac, and must be long enough
        assert (await c.post("/api/auth/set_password", json={"password": "secret-pw"}, headers=lan)).status == 403
        assert (await c.post("/api/auth/set_password", json={"password": "123"})).status == 400
        assert (await c.post("/api/auth/set_password", json={"password": "secret-pw"})).status == 200

        r = await c.post("/api/auth/login", json={"password": "secret-pw"}, headers=lan)
        token = (await r.json())["token"]
        assert "loy_session" in r.cookies
        c.session.cookie_jar.clear()  # test the header / query paths on their own
        auth = {**lan, "X-LOY-Token": token}
        assert (await c.get("/api/status", headers=auth)).status == 200
        assert (await c.post("/api/update/apply", json={}, headers=auth)).status == 403  # Mac only
        assert (await c.get("/api/status", headers={**lan, "X-LOY-Token": "nope"})).status == 401
        # Query-string tokens only work for the WebSocket
        assert (await c.get(f"/api/status?token={token}", headers=lan)).status == 401

        await c.post("/api/auth/logout", headers=auth)
        assert (await c.get("/api/status", headers=auth)).status == 401

        # Changing the password signs every phone out
        r = await c.post("/api/auth/login", json={"password": "secret-pw"}, headers=lan)
        auth2 = {**lan, "X-LOY-Token": (await r.json())["token"]}
        c.session.cookie_jar.clear()
        await c.post("/api/auth/set_password", json={"password": "another-pw"})
        assert (await c.get("/api/status", headers=auth2)).status == 401
    run(body)


def test_password_change_closes_phone_websockets(as_lan_client):
    lan = as_lan_client

    async def body(c):
        assert (await c.post("/api/auth/set_password", json={"password": "secret-pw"})).status == 200
        r = await c.post("/api/auth/login", json={"password": "secret-pw"}, headers=lan)
        token = (await r.json())["token"]
        phone = await c.ws_connect(f"/ws?token={token}", headers=lan)
        mac = await c.ws_connect("/ws")
        assert (await phone.receive_json())["event"] == "status_update"
        assert (await mac.receive_json())["event"] == "status_update"
        await c.post("/api/auth/set_password", json={"password": "another-pw"})
        while (msg := await phone.receive(timeout=5)).type != aiohttp.WSMsgType.CLOSE:
            assert msg.type == aiohttp.WSMsgType.TEXT, msg
        assert msg.data == 4401
        assert not mac.closed
        await mac.close()
    run(body)


def test_login_rate_limited(as_lan_client):
    lan = as_lan_client

    async def body(c):
        await c.post("/api/auth/set_password", json={"password": "secret-pw"})
        codes = [(await c.post("/api/auth/login", json={"password": "wrong"}, headers=lan)).status for _ in range(7)]
        assert codes[:5] == [401] * 5 and 429 in codes[5:]
        # Even the right password is refused while locked out
        assert (await c.post("/api/auth/login", json={"password": "secret-pw"}, headers=lan)).status == 429
    run(body)


def test_legacy_auth_file_migration(tmp_path: Path):
    import json as _json
    legacy_default = tmp_path / "a.json"
    legacy_default.write_text(_json.dumps({"enabled": True, "salt": "s", "hash": hashlib.sha256(b"s:1234").hexdigest(),
                                           "session_secret": "x", "is_default": True}))
    store = LanAuthStore(legacy_default)
    assert store.password_set is False  # old default "1234" no longer unlocks anything

    legacy_custom = tmp_path / "b.json"
    legacy_custom.write_text(_json.dumps({"enabled": True, "salt": "s", "hash": hashlib.sha256(b"s:hunter22").hexdigest(),
                                          "session_secret": "x", "is_default": False}))
    store2 = LanAuthStore(legacy_custom)
    assert store2.verify_password("hunter22") and not store2.verify_password("nope")
    assert _json.loads(legacy_custom.read_text())["algo"] == "pbkdf2_sha256"  # upgraded on login
    assert LanAuthStore(legacy_custom).verify_password("hunter22")


def test_corrupt_json_is_moved_aside_not_reset(tmp_path: Path):
    f = tmp_path / "x.json"
    f.write_text("{not json")
    assert read_json(f, dict) == {}
    assert not f.exists() and list(tmp_path.glob("x.json.corrupt-*"))


# ---------------------------------------------------------------------------
# 4. Protocol safety through the API
# ---------------------------------------------------------------------------

def test_ble_profile_endpoint_blocks_sliding_window_on_hardware():
    async def body(c):
        S.state.transport = S.BleTransport()  # real transport type (never connected here)
        r = await c.post("/api/ble_profile", json={"profile": "balanced"})
        assert r.status == 400 and "sliding window" in (await r.json())["error"]
        assert (await c.post("/api/ble_profile", json={"profile": "ys_l_fast"})).status == 200
        listing = await (await c.get("/api/ble_profile")).json()
        assert listing["profiles"]["fast"]["blocked_on_hardware"] is True
    run(body)


# ---------------------------------------------------------------------------
# 5. API request shapes from every client + scheduler
# ---------------------------------------------------------------------------

def test_brightness_accepts_every_client_shape():
    async def body(c):
        await _connect(c)
        for payload, want in (({"action": "brightness", "level": 5}, 5),   # web UI
                              ({"action": "brightness", "value": 9}, 9),   # legacy menu bar / scripts
                              ({"action": "brightness", "level": 99}, 15)):
            r = await c.post("/api/control", json=payload)
            assert r.status == 200 and S.state.brightness == want
        assert (await c.post("/api/control", json={"action": "brightness"})).status == 400
    run(body)


def test_schedule_matching_table():
    import datetime as dt
    rules = [
        {"id": "night", "enabled": True, "days": ["mon"], "start": "22:30", "end": "08:00"},
        {"id": "work", "enabled": True, "days": ["mon", "tue"], "start": "09:00", "end": "17:00"},
    ]
    mon = dt.datetime(2026, 11, 23)  # a Monday
    at = lambda d, h, m: S._match_schedule_rule(rules, d + dt.timedelta(hours=h, minutes=m))  # noqa: E731
    assert at(mon, 23, 0)["id"] == "night"
    assert at(mon + dt.timedelta(days=1), 7, 59)["id"] == "night"  # after midnight belongs to Monday's rule
    assert at(mon + dt.timedelta(days=1), 8, 0) is None
    assert at(mon, 9, 0)["id"] == "work" and at(mon, 17, 0) is None


def test_overnight_rule_on_specific_days_splits_into_following_day():
    progs = S._rule_device_programs({"days": ["fri"], "start": "22:00", "end": "06:00"})
    assert progs == [{"days": ["fri"], "windows": ["22:00-23:59"]}, {"days": ["sat"], "windows": ["00:00-06:00"]}]
    every_day = S._rule_device_programs({"days": list(S.DAY_KEYS), "start": "22:00", "end": "06:00"})
    assert len(every_day) == 1 and every_day[0]["windows"] == ["22:00-23:59", "00:00-06:00"]


def test_malformed_rules_rejected_and_never_break_status():
    async def body(c):
        r = await c.post("/api/work_schedule", json={"rules": [{"kind": "gif", "start": "9am"}]})
        assert r.status == 400
        r = await c.post("/api/work_schedule", json={"rules": [{"name": "<img src=x onerror=alert(1)>", "kind": "gif",
                                                                "target": "10_mode_coding.gif", "days": ["mon"],
                                                                "start": "09:00", "end": "10:00"}]})
        assert r.status == 200
        # A hand-edited, broken file must not take /api/status (and every WebSocket) down
        WS.SCHEDULE_FILE.write_text('{"enabled": true, "rules": [{"kind": "gif"}, 42]}')
        WS._schedule_cache.update(mtime=None, data=None)
        assert (await c.get("/api/status")).status == 200
    run(body)


def test_device_schedule_is_off_by_default():
    """Hardware finding: on-device schedules show the logo and disturb switching on EXYC-A."""
    assert S.DEVICE_SCHEDULE_ENABLED is False

    async def body(c):
        await _connect(c)
        r = await c.post("/api/work_schedule/flash_device", json={})
        assert r.status == 409 and (await r.json())["disabled"]
        r = await c.post("/api/work_schedule/device_mode", json={"action": "resume"})
        assert r.status == 409
        # "stop" stays available to clean up panels flashed by older versions
        assert (await c.post("/api/work_schedule/device_mode", json={"action": "stop"})).status == 200
    run(body)


def test_flash_device_uses_schedule_slots_and_survives_live_uploads(monkeypatch: pytest.MonkeyPatch):
    monkeypatch.setattr(S, "DEVICE_SCHEDULE_ENABLED", True)  # experimental opt-in

    async def body(c):
        panel = await _connect(c)
        await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        r = await c.post("/api/work_schedule/flash_device", json={})
        data = await r.json()
        assert r.status == 200, data
        flashed = [f["slot"] for f in data["flashed"]]
        assert flashed and set(flashed) <= set(S.SCHEDULE_SLOTS)
        assert len(data["skipped"]) >= 1 and all(s["reason"] for s in data["skipped"])
        assert panel.visible == "sequence" and S.state.device_schedule_active
        assert set(S.LIVE_SLOTS) <= set(panel.deleted)  # sequence only cycles scheduled programs

        n_writes = len(panel.writes)
        await c.post("/api/gif_pack/send", json={"filename": "11_mode_on_air_meeting.gif"})
        assert all(w["prog"] in LIVE for w in panel.writes[n_writes:]), "live uploads must not touch schedule slots"
        assert not S.state.device_schedule_active

        assert (await c.post("/api/work_schedule/device_mode", json={"action": "resume"})).status == 200
        assert panel.visible == "sequence"
        assert (await c.post("/api/work_schedule/device_mode", json={"action": "stop"})).status == 200
        assert set(S.SCHEDULE_SLOTS) <= set(panel.deleted)
        assert panel.violations == []
    run(body)


# ---------------------------------------------------------------------------
# 6. Updater integrity
# ---------------------------------------------------------------------------

def test_shutdown_ble_disconnects_and_is_idempotent():
    async def body(c):
        panel = await _connect(c)
        await S.shutdown_ble("test")
        assert not panel.is_connected and S.state.auto_reconnect is False
        await S.shutdown_ble("test again")
    run(body)
    assert S._shutdown_ble_hook in S.create_app().on_shutdown


def test_ble_disconnect_still_disconnects_when_stop_notify_fails():
    calls = []

    class FakeClient:
        is_connected = True

        async def stop_notify(self, _uuid):
            calls.append("stop_notify")
            raise RuntimeError("characteristic gone")

        async def disconnect(self):
            calls.append("disconnect")

    t = S.BleTransport()
    t._client = FakeClient()
    asyncio.run(t.disconnect())
    assert calls == ["stop_notify", "disconnect"] and t._client is None


def test_repair_display_formats_and_rebuilds_slot1_first(as_lan_client):
    lan = as_lan_client

    async def body(c):
        panel = await _connect(c)
        await c.post("/api/gif_pack/send", json={"filename": "10_mode_coding.gif"})
        # Destructive + Mac only: a signed-in phone can't trigger it
        assert (await c.post("/api/display/repair", json={}, headers=lan)).status == 403
        r = await c.post("/api/display/repair", json={})
        assert r.status == 200, await r.text()
        formats = [f for f in panel.sent_frames if dict(_tlvs(PacketParser().feed(f)[0].payload)).get(TLV.DELETE) == b"\x03"]
        assert len(formats) == 1
        st = await (await c.get("/api/status")).json()
        assert st["now_playing"]["title"] == "Display repaired"
        d = await (await c.post("/api/gif_pack/send", json={"filename": "11_mode_on_air_meeting.gif"})).json()
        assert d["slot"] == S.LIVE_SLOTS[0]
    run(body)


# ---------------------------------------------------------------------------
# 8. GIF Catalog, /api/gif_pack metadata, and clean Now Playing labels
# ---------------------------------------------------------------------------

def test_gif_catalog_files_exist_and_are_64x64():
    from PIL import Image
    from loy_pixel.catalog import GIF_CATALOG

    gifs_dir = S.GIFS_DIR
    for filename in GIF_CATALOG:
        p = gifs_dir / filename
        assert p.is_file(), f"Missing catalog GIF: {filename}"
        with Image.open(p) as im:
            assert im.size == (64, 64), f"{filename} is {im.size}, expected (64, 64)"


def test_api_gif_pack_returns_labels_and_categories():
    from loy_pixel.catalog import CATEGORIES, GIF_CATALOG

    async def body(c):
        r = await c.get("/api/gif_pack")
        assert r.status == 200
        data = await r.json()
        assert [cat["id"] for cat in data["categories"]] == [cid for cid, _ in CATEGORIES]
        by_file = {g["file"]: g for g in data["gifs"]}
        for fname, meta in GIF_CATALOG.items():
            assert fname in by_file, f"{fname} missing from /api/gif_pack"
            item = by_file[fname]
            assert item["label"] == meta["label"]
            assert item["emoji"] == meta["emoji"]
            assert item["category"] == meta["category"]
            assert item["blurb"] == meta["blurb"]
    run(body)


def test_now_playing_shows_catalog_label_not_filename():
    async def body(c):
        await _connect(c)
        r = await c.post("/api/gif_pack/send", json={"file": "27_mode_ship_it.gif"})
        assert r.status == 200
        st = await (await c.get("/api/status")).json()
        assert st["now_playing"]["title"] == "Ship It"
        assert "27_mode_ship_it" not in st["now_playing"]["title"]

        # Schedule rule also uses catalog label
        await S._apply_schedule_rule(
            {"id": "s1", "name": "Lunch Break", "kind": "gif", "target": "19_mode_lunch.gif"},
            source="Schedule",
        )
        st2 = await (await c.get("/api/status")).json()
        assert st2["now_playing"]["title"] == "Lunch"
        assert "19_mode_lunch" not in st2["now_playing"]["title"]
    run(body)


def test_lan_ip_picker_ignores_vpn_tunnels():
    picked = LAN._pick_best_lan_ip([
        ("utun3", "10.10.4.21"),
        ("utun4", "100.64.12.9"),
        ("lo0", "127.0.0.1"),
        ("en1", "169.254.10.2"),
        ("en0", "192.168.1.42"),
    ])
    assert picked == "192.168.1.42"
    # Still works if physical Wi-Fi itself is on a 10.0.0.x home router
    assert LAN._pick_best_lan_ip([("utun0", "10.10.0.5"), ("en0", "10.0.0.15")]) == "10.0.0.15"


def test_game_launch_blanks_via_slot3_and_exit_restores_live_slot():
    async def body(c):
        panel = await _connect(c)
        await c.post("/api/gif_pack/send", json={"file": "10_mode_coding.gif"})
        live_before = S.state.active_slot
        r = await c.post("/api/control", json={"action": "game_launch", "game_id": 0})
        assert r.status == 200, await r.text()
        assert panel.visible == S.ALERT_SLOT and S.state.in_modal_mode and S.state.temp_alert_active
        assert panel.writes[-1]["prog"] == S.ALERT_SLOT and panel.writes[-1]["ram"] is True
        r2 = await c.post("/api/control", json={"action": "game_opt", "opt": "exit"})
        assert r2.status == 200
        assert panel.visible == live_before and not S.state.in_modal_mode and not S.state.temp_alert_active
        assert panel.violations == []
    run(body)
