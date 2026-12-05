#!/usr/bin/env python3
"""
Release signing for the LOY Pixel in-app updaters (desktop and Android).

  python tools/sign_release.py keygen
      Prints a new Ed25519 key pair. Put the SECRET (hex) in the GitHub Actions secret
      `LOY_PIXEL_UPDATE_SIGNING_KEY` and the PUBLIC key in loy_pixel/update_signing.py and
      android/app/build.gradle.kts (UPDATE_PUBLIC_KEY_HEX). Never commit the secret.

  LOY_PIXEL_UPDATE_SIGNING_KEY=<hex> python tools/sign_release.py sign <dir>/SHA256SUMS.txt
      Writes <dir>/SHA256SUMS.txt.sig (hex Ed25519 signature). Fails if the key is missing or does
      not match the public key built into the apps: an unsigned release would be refused by every
      updater, so it must never be published.
"""

from __future__ import annotations

import os
import secrets
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from loy_pixel.update_signing import UPDATE_PUBLIC_KEY_HEX, public_key, sign, verify  # noqa: E402


def main(argv: list[str]) -> int:
    if not argv:
        print(__doc__)
        return 2
    if argv[0] == "keygen":
        sk = secrets.token_bytes(32)
        print("SECRET (GitHub secret LOY_PIXEL_UPDATE_SIGNING_KEY):", sk.hex())
        print("PUBLIC (UPDATE_PUBLIC_KEY_HEX):", public_key(sk).hex())
        return 0
    if argv[0] == "sign" and len(argv) == 2:
        key_hex = os.environ.get("LOY_PIXEL_UPDATE_SIGNING_KEY", "").strip()
        if not key_hex:
            print("LOY_PIXEL_UPDATE_SIGNING_KEY is not set: refusing to publish an unsigned release", file=sys.stderr)
            return 1
        sk = bytes.fromhex(key_hex)
        if public_key(sk).hex() != UPDATE_PUBLIC_KEY_HEX:
            print("Signing key does not match UPDATE_PUBLIC_KEY_HEX in loy_pixel/update_signing.py", file=sys.stderr)
            return 1
        sums = Path(argv[1])
        data = sums.read_bytes()
        sig = sign(sk, data)
        assert verify(public_key(sk), data, sig)
        sums.with_name(sums.name + ".sig").write_text(sig.hex() + "\n", encoding="utf-8")
        print(f"Signed {sums.name} with public key {UPDATE_PUBLIC_KEY_HEX}")
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
