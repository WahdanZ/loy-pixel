# Security

Report vulnerabilities privately through GitHub: **Security → Report a vulnerability** on
https://github.com/WahdanZ/loy-pixel. Please do not open a public issue for security problems.

What LOY Pixel does to protect you:

- Listens on 127.0.0.1 only unless you turn on Wi-Fi access.
- Wi-Fi access needs a password (PBKDF2-hashed, per-device sessions, login rate limit). Plain HTTP:
  use it only on a network you trust.
- Host and Origin checks block other websites (DNS rebinding, cross-site requests).
- Repair, password, sessions, update check and network settings are only accepted from this computer.
- Updates install only on a click on this computer, and only after the Ed25519 signature over
  `SHA256SUMS.txt` and the file's SHA-256 both verify. Downloads come only from GitHub over HTTPS.
- Refuses firmware (OTA) frames and unsafe transfer modes that can damage or freeze a display.
