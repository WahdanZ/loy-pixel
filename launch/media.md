# Media

All paths are relative to the repository root.

## Ready-made assets

| Asset | Path | Size | Use |
|---|---|---|---|
| Open Graph / Twitter card | `site/assets/og.png` | 1200×630 | Link previews for the website (already referenced in `site/index.html`) |
| GitHub social preview | `launch/assets/social-preview.png` | 1280×640 | *Settings → General → Social preview* |
| Animated LED panel demo | `launch/assets/demo-panel.gif` | 440×474, ~0.7 MB | Reddit, LinkedIn, README, release notes. Cycles 5 built-in GIFs in an LED-panel bezel |
| Hero GIFs | `site/assets/gifs/*.gif` (+ `.png` stills) | 64×64 | Website demo; scale up with nearest-neighbour only |
| App icon | `assets/app_icon.png` | 1024×1024 | Avatars, store-style listings |

Regenerate the og/social/demo images after changing the GIF pack or icon:

```bash
.venv/bin/python launch/tools/make_images.py
```

## Screenshots

Same files in two places; keep them in sync when the UI changes.

| Screen | Docs | Website |
|---|---|---|
| Home (with Quick start) | `docs/screenshots/home.jpg` | `site/assets/screens/home.jpg` |
| Library | `docs/screenshots/library.jpg` | `site/assets/screens/library.jpg` |
| Clocks | `docs/screenshots/clocks.jpg` | `site/assets/screens/clocks.jpg` |
| Studio | `docs/screenshots/studio.jpg` | `site/assets/screens/studio.jpg` |
| Phone layout | `docs/screenshots/mobile.jpg` | `site/assets/screens/mobile.jpg` |

Desktop screenshots are 800×500; the phone screenshot is 450×974. The screenshots come from the simulator and
show the "Simulated: nothing is sent over Bluetooth" badge, which is accurate. If you post them as a hardware
demo, use photos or video of the real panel instead.

## Recording a demo of the real panel

A 15–30 second clip of the real display is the most convincing thing you can post.

1. **Set up:** display on a plain dark background, room lights dimmed, brightness around 6–8 (full brightness
   blows out phone cameras). Clean desk, no personal items or screens with private data in frame.
2. **Camera:** phone on a stand, straight on, about 30–50 cm away. Lock exposure and focus on the panel (tap and
   hold on iPhone / Android) and lower exposure until colours look right. Record at 30 fps; 60 fps if the
   camera shows rolling bands (LED refresh).
3. **Script:**
   - 0–5 s: the panel showing a built-in GIF (Synthwave Highway or Northern Lights).
   - 5–15 s: tap two or three GIFs from the app (laptop or phone visible at the edge of the frame); point out
     there is no factory logo between switches.
   - 15–25 s: send a hardware clock, then close the app: the clock keeps ticking.
   - Optional: a quick alert from *Studio → Text* that returns to the previous content.
4. **Screen recording of the app:** macOS `Cmd+Shift+5`, Windows `Win+Alt+R` (Game Bar) or OBS. Use the simulator
   or a real display; hide the menu bar clock and notifications.
5. **Export:** MP4 (H.264), 1080p or 720p, under 30 s, no music needed. For a GIF version:

   ```bash
   ffmpeg -i demo.mp4 -vf "fps=15,scale=480:-1:flags=lanczos,split[a][b];[a]palettegen[p];[b][p]paletteuse" demo.gif
   ```

6. **Before posting:** check the frame for Bluetooth addresses, serial numbers, file paths, notifications or
   anything personal.
