"""In-app updater: signature checks, asset choice, refusal paths. No network: GitHub is faked."""
from __future__ import annotations

import hashlib
import os
import subprocess
import sys
from pathlib import Path

import pytest

from test_server import S, as_lan_client, fresh_server, run  # noqa: F401
from loy_pixel import update_signing as U
from loy_pixel import updater as UPD

ROOT = Path(__file__).resolve().parent.parent


def test_ed25519_rfc8032_vector():
    sk = bytes.fromhex("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60")
    pk = U.public_key(sk)
    assert pk.hex() == "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"
    sig = U.sign(sk, b"")
    assert sig.hex() == ("e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155"
                         "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b")
    assert U.verify(pk, b"", sig) and not U.verify(pk, b"x", sig)


def test_public_key_is_set_so_unsigned_updates_are_refused():
    assert len(U.UPDATE_PUBLIC_KEY_HEX) == 64
    sha = hashlib.sha256(b"app").hexdigest()
    sums = f"{sha}  LOY-Pixel-Windows.exe\n".encode()
    with pytest.raises(ValueError, match="missing"):
        U.verify_release(sums, None, "LOY-Pixel-Windows.exe", sha)


def test_verify_release_paths():
    sk = bytes(range(32))
    pk_hex = U.public_key(sk).hex()
    sha = hashlib.sha256(b"app").hexdigest()
    sums = f"{sha}  LOY-Pixel-macOS.zip\n{'0' * 64}  LOY-Pixel-Windows.exe\n".encode()
    sig_hex = (U.sign(sk, sums).hex() + "\n").encode()
    assert U.verify_release(sums, sig_hex, "LOY-Pixel-macOS.zip", sha, public_key_hex=pk_hex) == {"signed": True}
    with pytest.raises(ValueError, match="does not match"):
        U.verify_release(sums, sig_hex, "LOY-Pixel-macOS.zip", "1" * 64, public_key_hex=pk_hex)
    with pytest.raises(ValueError, match="no entry"):
        U.verify_release(sums, sig_hex, "LOY-Pixel-macOS-Intel.zip", sha, public_key_hex=pk_hex)
    with pytest.raises(ValueError, match="INVALID"):
        U.verify_release(sums.replace(b"Windows", b"Windowz"), sig_hex, "LOY-Pixel-macOS.zip", sha, public_key_hex=pk_hex)
    other = U.sign(bytes(range(1, 33)), sums).hex().encode()  # signed by someone else's key
    with pytest.raises(ValueError, match="INVALID"):
        U.verify_release(sums, other, "LOY-Pixel-macOS.zip", sha, public_key_hex=pk_hex)


def test_asset_matches_os_and_cpu():
    assert UPD.asset_name_for_this_computer("darwin", "arm64") == "LOY-Pixel-macOS.zip"
    assert UPD.asset_name_for_this_computer("darwin", "x64") == "LOY-Pixel-macOS-Intel.zip"
    assert UPD.asset_name_for_this_computer("win32", "x64") == "LOY-Pixel-Windows.exe"
    assert UPD.asset_name_for_this_computer("linux", "x64") is None


def _release(tag, *names, pre=True):
    return {"tag_name": tag, "prerelease": pre, "html_url": f"https://github.com/x/{tag}",
            "assets": [{"name": n, "browser_download_url": f"https://github.com/dl/{n}"} for n in names]}


def test_describe_release_needs_packaged_app_and_signed_files(monkeypatch):
    want = UPD.asset_name_for_this_computer() or "LOY-Pixel-Windows.exe"
    monkeypatch.setattr(UPD, "asset_name_for_this_computer", lambda: want)
    full = _release("v9.0.0-beta.1", want, "SHA256SUMS.txt", "SHA256SUMS.txt.sig")
    monkeypatch.delattr(sys, "frozen", raising=False)
    info = UPD.describe_release(full)
    assert info["update_available"] and not info["can_install"] and "source" in info["install_note"]
    monkeypatch.setattr(sys, "frozen", True, raising=False)
    assert UPD.describe_release(full)["can_install"]
    unsigned = _release("v9.0.0-beta.1", want, "SHA256SUMS.txt")
    info = UPD.describe_release(unsigned)
    assert not info["can_install"] and "signed" in info["install_note"]
    assert "_asset" not in UPD._public(info)


def test_prereleases_only_for_prerelease_users(monkeypatch):
    rels = [_release("v2.0.0", pre=False), _release("v2.1.0-beta.1", pre=True)]
    monkeypatch.setattr(UPD, "APP_VERSION", "1.0.0")
    assert UPD._pick_release(rels)["tag_name"] == "v2.0.0"
    monkeypatch.setattr(UPD, "APP_VERSION", "1.1.0-beta.1")
    assert UPD._pick_release(rels)["tag_name"] == "v2.1.0-beta.1"


def test_download_refuses_hosts_outside_github():
    for url in ("http://github.com/x", "https://evil.example/LOY-Pixel-macOS.zip", "file:///etc/passwd"):
        with pytest.raises(ValueError, match="outside GitHub"):
            UPD._download(url, None, 10)


def test_install_route_is_loopback_only_and_refuses_from_source(as_lan_client, monkeypatch):
    rel = _release("v99.0.0-beta.1", "LOY-Pixel-macOS.zip", "LOY-Pixel-Windows.exe", "SHA256SUMS.txt", "SHA256SUMS.txt.sig")
    monkeypatch.setattr(UPD, "check_latest_release", lambda: UPD.describe_release(rel))
    monkeypatch.delattr(sys, "frozen", raising=False)

    async def body(c):
        assert (await c.post("/api/update/install", json={}, headers=as_lan_client)).status == 403
        r = await c.post("/api/update/install", json={})
        data = await r.json()
        assert r.status == 400 and "source" in data["error"]
        r = await c.get("/api/update/check")
        data = await r.json()
        assert data["update_available"] and data["can_install"] is False and "_asset" not in data
    run(body)


def test_install_refuses_tampered_download(monkeypatch):
    """A file that does not match the signed SHA256SUMS.txt is never installed (nothing is swapped)."""
    sk = bytes(range(32))
    monkeypatch.setattr(U, "UPDATE_PUBLIC_KEY_HEX", U.public_key(sk).hex())
    monkeypatch.setattr(UPD, "verify_release", lambda *a: U.verify_release(*a, public_key_hex=U.public_key(sk).hex()))
    good = hashlib.sha256(b"real app").hexdigest()
    sums = f"{good}  LOY-Pixel-Windows.exe\n".encode()
    sig = U.sign(sk, sums).hex().encode()

    def fake_download(url, dest, max_bytes):
        if url.endswith(".sig"):
            return sig, ""
        if url.endswith("SHA256SUMS.txt"):
            return sums, ""
        dest.write_bytes(b"evil app")
        return b"", hashlib.sha256(b"evil app").hexdigest()

    monkeypatch.setattr(UPD, "_download", fake_download)
    spawned = []
    monkeypatch.setattr(UPD.subprocess, "Popen", lambda *a, **k: spawned.append(a))
    rel = _release("v99.0.0", "LOY-Pixel-Windows.exe", "SHA256SUMS.txt", "SHA256SUMS.txt.sig")
    info = UPD.describe_release(rel)
    info.update(_asset=rel["assets"][0], _sums=rel["assets"][1], _sig=rel["assets"][2])
    import asyncio
    with pytest.raises(ValueError, match="does not match"):
        asyncio.run(UPD._install(info))
    assert spawned == []


def test_sign_release_tool_refuses_without_the_right_key(tmp_path):
    sums = tmp_path / "SHA256SUMS.txt"
    sums.write_text("x  y\n")
    env = {k: v for k, v in os.environ.items() if k != "LOY_PIXEL_UPDATE_SIGNING_KEY"}
    r = subprocess.run([sys.executable, str(ROOT / "tools/sign_release.py"), "sign", str(sums)], env=env, capture_output=True, text=True)
    assert r.returncode == 1 and "unsigned" in r.stderr
    r = subprocess.run([sys.executable, str(ROOT / "tools/sign_release.py"), "sign", str(sums)],
                       env={**env, "LOY_PIXEL_UPDATE_SIGNING_KEY": bytes(range(32)).hex()}, capture_output=True, text=True)
    assert r.returncode == 1 and "does not match" in r.stderr
    assert not (tmp_path / "SHA256SUMS.txt.sig").exists()
