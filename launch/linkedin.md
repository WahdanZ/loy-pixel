# LinkedIn post

Prepared, not posted. Attach `launch/assets/demo-panel.gif` (LinkedIn shows GIFs as images; a short MP4 of
the real panel works better, see [media.md](media.md)). Put links in the post or in the first comment.

---

I just released LOY Pixel, a free and open-source app for 64×64 Bluetooth LED pixel displays.

I have one of these little panels on my desk. I wanted to control it without creating an account or sending
anything to a cloud, so I wrote my own controller and published it under the MIT license.

What it does:
• Sends GIFs, photos and video clips, or one of 57 built-in pixel animations
• Pixel editor with animation, text, QR codes and effects
• 16 clock faces that run on the display's own clock, so they keep ticking with the computer off
• Weekly schedule and playlist
• Local REST API and a command line for developers
• macOS, Windows, Linux, any browser on your home network, and an Android app (beta)

No account, no telemetry, no ads. It only goes online when you ask, for example for the weather clock.

Some things I learned working directly with the Bluetooth protocol: the panel can't report what it shows, it
freezes if you send packets faster than it acknowledges them, and writing to a hidden slot and then switching
avoids the factory logo flashing between uploads. All of that is documented in the repository.

It's a beta: verified on one display and firmware so far, and it's an independent project, not affiliated with
the display maker. Hardware reports and feedback are very welcome.

Website: https://wahdanz.github.io/loy-pixel/
Code: https://github.com/WahdanZ/loy-pixel

#opensource #pixelart #bluetooth #privacy #python #android
