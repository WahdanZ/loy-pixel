"""
LOY Pixel additions: settings, playlist, program inspection, capability parsing, the
compatibility database and the check-only updater. Offline (MockTransport + TestClient).
"""
from __future__ import annotations

import asyncio

import pytest

from test_server import S, _connect, as_lan_client, fresh_server, run  # noqa: F401,F811
from loy_pixel import config as CFG
from loy_pixel import hardware as HW
from loy_pixel import updater as UPD
from loy_pixel.protocol import (
    MockTransport,
    PacketParser,
    capabilities_from_dev_info,
    cmd_canvas_mode,
    cmd_get_pgm_keys,
    cmd_get_pgm_play,
)


# ---------------------------------------------------------------- settings

def test_settings_defaults_validation_and_unknown_keys():
    cfg = CFG.load_settings()
    assert cfg["theme"] == "dark" and cfg["lan_enabled"] is False and cfg["update_check"] is False
    cfg = CFG.update_settings({"theme": "light", "playlist_interval_min": 1})
    assert cfg["theme"] == "light"
    assert cfg["playlist_interval_min"] == 10, "interval has a Flash-wear floor"
    with pytest.raises(ValueError):
        CFG.update_settings({"bogus": 1})
    with pytest.raises(ValueError):
        CFG.update_settings({"theme": "neon"})
    with pytest.raises(ValueError):
        CFG.update_settings({"playlist_items": [{"kind": "shell", "target": "rm"}]})
    cfg = CFG.update_settings({"playlist_items": [{"kind": "gif", "target": "03_matrix_rain.gif", "color": "ff0000"}]})
    assert cfg["playlist_items"][0]["color"] == "#ff0000"


def test_settings_api_and_network_keys_are_loopback_only(as_lan_client):
    async def body(c):
        r = await c.get("/api/settings")
        data = await r.json()
        assert r.status == 200 and data["settings"]["theme"] == "dark" and data["version"]
        r = await c.post("/api/settings", json={"theme": "light"})
        assert r.status == 200 and (await r.json())["settings"]["theme"] == "light"
        r = await c.post("/api/settings", json={"nope": True})
        assert r.status == 400
        # a phone on Wi-Fi (after login) cannot switch LAN or update checks
        assert (await c.post("/api/auth/set_password", json={"password": "correct horse"})).status == 200
        login = await c.post("/api/auth/login", json={"password": "correct horse", "device": "phone"}, headers=as_lan_client)
        assert login.status == 200, await login.text()
        r = await c.post("/api/settings", json={"lan_enabled": True}, headers=as_lan_client)
        assert r.status == 403
    run(body)


# ---------------------------------------------------------------- playlist

def test_playlist_next_rotates_through_items():
    CFG.update_settings({"playlist_items": [
        {"kind": "gif", "target": "03_matrix_rain.gif"},
        {"kind": "gif", "target": "04_retro_fire.gif"},
    ]})
    S._playlist_pos["index"] = 0

    async def body(c):
        r = await c.post("/api/playlist/next")
        assert r.status == 400, "not connected yet"
        S._playlist_pos["index"] = 0
        panel = await _connect(c)
        idx = []
        for _ in range(3):
            r = await c.post("/api/playlist/next")
            assert r.status == 200, await r.text()
            idx.append((await r.json())["index"])
        assert idx == [0, 1, 0]
        assert not panel.violations
    run(body)


def test_playlist_empty_is_an_error():
    async def body(c):
        await _connect(c)
        r = await c.post("/api/playlist/next")
        assert r.status == 400
    run(body)


# ---------------------------------------------------------------- programs

def test_program_queries_are_well_formed_get_frames():
    for frame in (cmd_get_pgm_play(sno=1), cmd_get_pgm_keys([1, 2, 3], sno=2)):
        pkt = PacketParser().feed(frame)[0]
        assert pkt.cmd_type == 3
    assert PacketParser().feed(cmd_get_pgm_keys([], sno=1))[0].cmd_type == 3  # timestamp query
    with pytest.raises(ValueError):
        cmd_get_pgm_keys([0], sno=1)
    with pytest.raises(ValueError):
        cmd_get_pgm_keys(list(range(1, 62)), sno=1)
    enter, leave = cmd_canvas_mode(True, sno=1), cmd_canvas_mode(False, sno=2)
    assert enter != leave and PacketParser().feed(enter)[0].cmd_type == 2


def test_mock_tracks_uploaded_programs_and_api_reports_them():
    async def body(c):
        panel = await _connect(c)
        r = await c.post("/api/gif_pack/send", json={"filename": "03_matrix_rain.gif"})
        assert r.status == 200, await r.text()
        assert panel.programs, "mock should remember the uploaded program"
        r = await c.get("/api/programs?max=10")
        data = await r.json()
        assert r.status == 200, data
        assert data["verified"] is False and data["simulated"] is True
        occupied = {p["id_pro"]: p for p in data["programs"] if p["occupied"]}
        assert S.state.active_slot in occupied
        assert occupied[S.state.active_slot]["role"] == "live"
        assert occupied[S.state.active_slot]["visible"] is True
    run(body)


def test_pgm_key_decoder_handles_timestamp_and_rows():
    t = MockTransport()

    async def go():
        await t.connect()
        ts = await t.send_frame(cmd_get_pgm_keys([1, 2], sno=t.next_sno()))
        return ts
    resp = asyncio.run(go())
    rows = resp["data"]["pgm_key"]["programs"]
    assert [r["id_pro"] for r in rows] == [1, 2]
    assert all(r["occupied"] is False for r in rows)


# ---------------------------------------------------------------- capabilities & compatibility

def test_capabilities_from_dev_info_markers():
    caps = capabilities_from_dev_info({"other": ["pwd", "HS", "FONT:en_US04", "CLOCK:3", "zz"]})
    assert caps["ble_password"] is True and caps["high_speed_stream"] is True
    assert caps["remote_control"] is False and caps["clock"] == ["3"] and "zz" in caps["raw"]
    assert capabilities_from_dev_info({"other": "pwd,HS"})["ble_password"] is True
    assert caps["fonts"] == ["en_US04"]
    assert capabilities_from_dev_info({})["ble_password"] is False


def test_compatibility_db_matching_and_summary():
    entry = HW.match_firmware("EXYC-A", "V2.8.7")
    assert entry and entry["status"] == HW.VERIFIED
    assert entry["features"]["sliding_window_transfer"] == HW.BROKEN
    assert HW.match_firmware("EXYC-A", "V9.9.9") is None
    assert HW.match_firmware("", "") is None
    s = HW.hardware_summary({"model": "EXYC-A", "version": "V2.8.7"}, "YS1234L", 64, 64, "ble")
    assert s["compatibility"]["id"] == "exyc-a-2.8.7" and s["high_speed_name"] and not s["simulated"]
    assert HW.hardware_summary({}, "", 64, 64, "mock")["compatibility"] is None
    for e in HW.COMPATIBILITY_DB:
        assert set(e["features"].values()) <= {HW.VERIFIED, HW.REPORTED, HW.STATIC, HW.BROKEN}


def test_status_includes_hardware_summary():
    async def body(c):
        await _connect(c)
        data = await (await c.get("/api/status")).json()
        assert data["hardware"]["simulated"] is True
        assert "capabilities" in data["hardware"]
    run(body)


# ---------------------------------------------------------------- updater (check only)

def test_semver_compare():
    assert UPD.is_newer("1.0.1", "1.0.0")
    assert UPD.is_newer("v1.10.0", "1.9.9")
    assert not UPD.is_newer("1.0.0", "1.0.0")
    assert not UPD.is_newer("garbage", "1.0.0")
    assert UPD.is_newer("1.0.0", "1.0.0-beta.1")
    assert UPD.is_newer("1.0.0-beta.2", "1.0.0-beta.1")
    assert UPD.is_newer("1.0.0-rc.1", "1.0.0-beta.9")
    assert not UPD.is_newer("1.0.0-beta.1", "1.0.0")
    assert UPD.is_prerelease("1.0.0-beta.1") and not UPD.is_prerelease("1.0.0")


def test_update_check_is_loopback_only(as_lan_client):
    async def body(c):
        r = await c.get("/api/update/check", headers=as_lan_client)
        assert r.status in (401, 403)
    run(body)


# ---------------------------------------------------------------- nothing desk-related ships

def test_removed_features_have_no_routes():
    app = S.create_app()
    paths = {getattr(r.resource, "canonical", "") for r in app.router.routes()}
    for gone in ("/api/desk", "/api/transit", "/api/calendar", "/api/hydration", "/api/system_stats", "/display"):
        assert not any(p.startswith(gone) for p in paths), gone


def test_user_gifs_need_lan_password(as_lan_client):
    """Your own GIFs are private: phones on Wi-Fi must log in before they can fetch them."""
    lan = as_lan_client
    S.USER_GIFS_DIR.mkdir(parents=True, exist_ok=True)
    (S.USER_GIFS_DIR / "mine.gif").write_bytes(b"GIF89a")

    async def body(c):
        assert (await c.get("/user_gifs/mine.gif")).status == 200  # this computer
        assert (await c.get("/user_gifs/mine.gif", headers=lan)).status == 401
        assert (await c.get("/gifs/" + next(S.GIFS_DIR.glob("*.gif")).name, headers=lan)).status == 200
        assert (await c.post("/api/auth/set_password", json={"password": "secret-pw"})).status == 200
        r = await c.post("/api/auth/login", json={"password": "secret-pw"}, headers=lan)
        assert r.status == 200
        tok = (await r.json()).get("token") or r.cookies["loy_session"].value
        assert (await c.get("/user_gifs/mine.gif", headers={**lan, "X-LOY-Token": tok})).status == 200

    run(body)


def test_app_files_revalidate_so_updates_never_run_stale_js():
    async def body(c):
        r = await c.get("/static/js/main.js")
        assert r.status == 200 and r.headers.get("Cache-Control") == "no-cache"
        assert (await c.get("/")).headers.get("Cache-Control") == "no-cache"
    run(body)
