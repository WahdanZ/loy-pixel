# LOY Pixel launch kit

> **Prepared, not posted.** Nothing in this folder has been published anywhere. Every post is a draft
> for the maintainer to review, adjust and post by hand.

## Files

| File | What it is |
|---|---|
| [descriptions.md](descriptions.md) | One-liner, 50-word and 150–200-word descriptions, keywords |
| [github-release-announcement.md](github-release-announcement.md) | Release notes for v1.1.0-beta.1 |
| [show-hn.md](show-hn.md) | Show HN title and text |
| [reddit.md](reddit.md) | Separate posts for r/pixelart, r/LEDs, r/homeassistant, r/opensource, r/selfhosted, r/androidapps |
| [home-assistant-forum.md](home-assistant-forum.md) | Home Assistant Community post (REST API + CLI, no integration yet) |
| [linkedin.md](linkedin.md) | LinkedIn post |
| [media.md](media.md) | Images, GIFs and screenshots to attach, and how to record a demo |
| [assets/social-preview.png](assets/social-preview.png) | 1280×640 GitHub social preview |
| [assets/demo-panel.gif](assets/demo-panel.gif) | Animated LED panel cycling through built-in GIFs |
| [tools/make_images.py](tools/make_images.py) | Regenerates the images above and the website's og.png (needs Pillow) |

## Before posting (checklist)

- [ ] The v1.1.0-beta.1 release is published and every file named in the posts is attached
      (`LOY-Pixel-macOS.dmg` / `.zip`, `LOY-Pixel-Windows.exe`, `LOY-Pixel-Android.apk`; Intel only if built).
- [ ] The website is live at https://wahdanz.github.io/loy-pixel/ (Pages enabled, `Website` workflow green)
      and the og.png preview shows when the link is pasted (check with a link preview tool or a private message to yourself).
- [ ] GitHub social preview uploaded: *Settings → General → Social preview* → `launch/assets/social-preview.png`.
- [ ] Repository description and topics set (see [descriptions.md](descriptions.md)).
- [ ] Re-read every claim against the current README and `docs/hardware/compatibility.md`. Remove anything
      that changed. Hardware wording must stay: verified on EXYC-A V2.8.7 only; LOY Pixel builds tested with
      the simulator; everything else reported or unknown.
- [ ] Replace screenshots if the UI changed (`docs/screenshots/` and `site/assets/screens/`).
- [ ] Be ready to answer comments for the first few hours after each post.

## Community rules (read every time)

- **Read each community's self-promotion rules first.** Many subreddits limit self-promotion (for example a
  "10% rule", weekly showcase threads, required flair, or no links in the post body). If a subreddit only
  allows it in a weekly thread, post there instead. If in doubt, message the moderators first.
- **Disclose authorship** in every post: "I made this" / "I'm the author". Never post as if you were a
  neutral user, and never ask friends to upvote.
- **One community at a time.** Space posts out over days, not minutes. Do not cross-post the same text to many
  subreddits at once: each draft here is tailored for a reason.
- **No vendor bashing.** Say what LOY Pixel does (offline, no account). Do not make claims about the official
  app beyond what is documented in the repository.
- **Be honest about status:** beta, simulator-tested builds, one verified display/firmware, Android is beta and
  sideloaded, macOS not notarized, Windows not code-signed.
- **Not affiliated:** keep the line that LOY Pixel is independent and not affiliated with the display maker.
- Answer questions; do not argue. Turn bug reports into GitHub issues and link them.

## Suggested order

1. GitHub release (v1.1.0-beta.1) + website live.
2. r/opensource or Show HN (pick a weekday morning US time for HN).
3. r/LEDs and r/pixelart (images first, link in comments if the rules prefer it).
4. r/androidapps (only if its rules allow beta/sideloaded APKs from the developer).
5. r/selfhosted, r/homeassistant and the Home Assistant forum (focus on the local API).
6. LinkedIn.
