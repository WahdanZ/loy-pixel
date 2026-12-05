# Show HN

HN rules: the project must be something people can try; the author posts it; no voting rings; reply to
comments. Post the GitHub link (or the website) as the URL and put the text below as the first comment, or as
the post text if submitting without a URL. No marketing language: HN rewards plain facts and trade-offs.

**Title** (≤ 80 characters):

```
Show HN: LOY Pixel – offline, open-source controller for 64x64 Bluetooth LED panels
```

**URL:** https://github.com/WahdanZ/loy-pixel

**Text / first comment:**

```
Hi HN, I'm the author. LOY Pixel is a free, MIT-licensed app for 64x64 Bluetooth LE LED pixel
displays that use the YS / YSTP01 protocol (EXYC-A; I use a LOY 64x64 desk display, and other
LOY SPACE / LOY PLAY products are reported to speak the same protocol). It talks to the display
directly over BLE: no account, no cloud, no telemetry.

What it does: send GIFs (57 built-in pixel animations, or your own GIF/photo/video), a pixel editor
with animation, text, QR codes, 16 clock faces that run on the panel's own RTC (they keep ticking
when the computer is off), a weekly schedule and playlist, and developer tools (packet log,
diagnostics, local REST API, a CLI).

It runs on macOS, Windows and Linux (Python + aiohttp + bleak, plain HTML/CSS/JS UI with no build
step), in any browser on your LAN with a password, and there is a native Android app in beta.

A few things I learned about the hardware, all from running it on a real display (EXYC-A firmware
V2.8.7):
- Pixels are write-only; there is no framebuffer readback, so the "live preview" is just what we
  last sent.
- Stop-and-wait only. Sending the next packet before the ack (sliding window > 1) froze the
  panel's BLE receiver until a power cycle, so the code refuses it on real hardware.
- Uploading straight to the visible program makes the panel flash its factory logo. Writing to a
  hidden slot and then switching (slot 1 <-> 2 double buffering) avoids that.
- pgm_play selects by list position, not slot id, so a stray RAM program can shift every later
  switch. The panel's own Format Flash command recovers it ("Repair display").
- The app never sends firmware/OTA commands.

Honest status: only that one display/firmware is verified by me. Other models are reported by
other open-source projects (credited in the repo) but untested here, and the LOY Pixel builds
themselves have been tested against the simulator. The macOS build is not notarized and the
Windows exe is not code-signed, so you'll see OS warnings; running from source works too.

Not affiliated with the display maker. Feedback and hardware reports very welcome.

Website: https://wahdanz.github.io/loy-pixel/
```
