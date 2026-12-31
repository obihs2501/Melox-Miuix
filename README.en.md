<div align="center">

<img src="assets/Melox-icon.png" alt="Melox Miuix icon" width="96"><br>

# Melox Miuix

#### An Android music player fork of <a href="https://github.com/Inefy-03/Melox">Melox (觅律)</a> with <a href="https://github.com/compose-miuix-ui/miuix">Miuix</a> design and multi-provider streaming (NetEase Cloud Music, QQ Music, Kugou Concept, Kuwo, Bodian, Bilibili)

![Android](https://img.shields.io/badge/Android-9%2B-3DDC84?style=flat&logo=android&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-1.13.0-blue?style=flat)
![Miuix](https://img.shields.io/badge/Miuix-0.9.5--rc08-4F6BED?style=flat)
![Media3](https://img.shields.io/badge/Media3-1.12.0--rc01-4F6BED?style=flat)

Language: [中文](./README.md) | **English** | [日本語](./README.ja.md)

</div>

---

## About

Melox Miuix is a fork of [Melox (觅律)](https://github.com/Inefy-03/Melox). It keeps the player/lyrics screens and the Miuix design system, and builds a multi-provider online music experience inspired by [MeloX (弥乐)](https://github.com/MeloX-Third/MeloX-Android), AuraPlayer and AliveSmusic. It streams online catalogues rather than scanning local device media (downloads and local playlists are supported).

The fork uses its own application ID (`com.milu.music`), so it can be installed alongside the original Melox app without overwriting its data.

## Supported Providers

Switch the main provider from the top-right selector; a separate **ASMR space** (AList sources) is also available. Switching providers stops playback and clears the previous queue, and the selected provider is remembered across launches.

| Provider | Login | Home / Discover | Account playback & VIP | Highlights |
| --- | --- | --- | --- | --- |
| NetEase Cloud Music | QR / phone / web | Daily picks, new songs, charts, playlists, private roam, radar, podcasts | Account-first stream resolution | Album/artist pages, cloud playlists, likes, translated & word-timed lyrics |
| QQ Music | App QR / Cookie / web | Recommendations, playlists, charts, categories | Green Diamond / Super VIP account first | "I like" favorite, add to QQ playlists, album/singer track dialogs |
| Kugou Concept | Concept App QR / Cookie | Recommendations, charts, playlists | Concept VIP account first | Daily free VIP claim (auto switch / manual), likes, cloud playlists |
| Kuwo Music | QR / Cookie | Recommendations, charts, playlists | Login VIP badge | Search, streaming, VIP track resolution |
| Bodian Music | QR / Cookie | Recommendations, categories, charts | Bodian account catalogue | Search and in-app playback |
| Bilibili | App QR / Cookie / web | Recommendations, music partition, trending | Annual/Premium badge | **Multi-P videos expand into per-part queue items (song title + artist per P)**, CC subtitle / matched lyrics, Bilibili favorite folders |

## Features

### Unified cross-platform search & strict fallback
- **One merged search list** aggregating NetEase, QQ, Kugou Concept, Kuwo, Bodian and Bilibili results with a platform label on every row.
- **Original-recording ranking**: scores title match, cross-platform artist consensus and version markers so the original artist ranks first and cover variants (女声版, 童声, 钢琴版, DJ, Live, cover) are demoted.
- **Strict cross-source fallback**: when a provider cannot play a track due to licensing, other music platforms are searched for an exact title + artist + duration match (never substituting a different singer or cover). Only if that fails are user-imported **LX custom sources** tried.

### Rich online track action sheet (`⋮`)
Available from the player's bottom-right `⋮` menu and search result rows, adapted from AliveSmusic / AuraPlayer action sheets:
- **Platform favorite**: QQ Music "I like" and Kugou Concept "I like".
- **Add to platform playlists / Bilibili favorites**: QQ user playlists, Kugou Concept cloud playlists, Bilibili favorite folders via official write APIs.
- **Local playlists & queue**: add to local playlists (built-in picker + create new playlist, works without NetEase login), add to queue, play next. Online tracks in local playlists are directly playable.
- **Download**: saves audio to `Music/Melox` via MediaStore (no storage permission needed on Android 10+) with a sidecar `.lrc` file.
- **Album / artist**: QQ albums and top songs open in an in-app playable dialog; other providers search the artist's catalogue.
- **Lyric offset calibration**: adjust lyric timing in ±100 ms / ±500 ms steps (or reset to zero), persisted per track and applied live on the player lyrics screen (useful for Bilibili CC subtitles or matched lyrics).
- **Copy lyrics / song info / open official page / share**.

### Accounts & membership
- Settings → Platform Accounts shows each provider's nickname with its **VIP badge** (QQ Green Diamond / Luxury Green Diamond / Super VIP, NetEase Cloud VIP / SVIP, Bilibili Premium, Kugou Concept VIP / SVIP with expiry date, Kuwo VIP).
- Tapping a provider opens its account dialog with detailed membership status, re-login, Cookie import and sign-out.
- **Kugou Concept daily VIP claim** lives inside the Kugou account dialog (switch off by default, plus a manual "claim now" button).

### Playback & UI
- Audio cache with configurable limit (including unlimited) and one-tap clearing.
- Lyrics: cloud lyrics, Bilibili CC subtitles and cross-platform lyric matching, word timing, translation and romanization, per-track lyric offset.
- Miuix `0.9.5-rc08` home/player, liquid glass, custom backgrounds, and bottom clearance above the floating mini player.
- `arm64-v8a` only.

## Requirements

- Android 9 (API 28) or newer
- Runtime liquid glass effects require Android 13+

## Download

- Releases: [Releases](https://github.com/obihs2501/Melox-Miuix/releases) (`MiluMiuix-<version>-arm64-v8a-release.apk` for signed release builds triggered by commit messages starting with `[milu-release] `).
- CI debug builds: every push to `main` runs `.github/workflows/milu-baseline.yml` and publishes an artifact named **`MiluMiuix-main-<short7>-debug`** on the workflow run page.
- Current version: `2.2.1`

## Build

CI builds with GitHub Actions (JVM unit tests, protected-tree/source checks and APK ABI/manifest/signing checks). Locally, with Android SDK 37.2, NDK 30.0.16248370 and JDK 21:

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Release builds require signing entries in `local.properties` and a commit message starting with `[milu-release] `.

## Notes & Compliance

- No DRM circumvention or paid/membership bypass is included; VIP tracks are played through your own signed-in membership.
- Temporary signed stream URLs stay in memory only and are never written into persisted queue snapshots; cookies, tokens and signed URLs are never logged.

## Credits

- [Melox (觅律)](https://github.com/Inefy-03/Melox) - base player and Miuix UI
- [MeloX (弥乐)](https://github.com/MeloX-Third/MeloX-Android) - NetEase Cloud Music integration and home layout reference
- [AuraPlayer](https://github.com/ColdP/AuraPlayer) / [AliveSmusic](https://github.com/1989930042-pixel/AliveSmusic) - multi-provider protocols, Kugou Concept, QQ / Kuwo / Bodian adapters and track action menus (AGPL-3.0-or-later)
- [MeiloB](https://github.com/Alittlejelly/MeiloB) - Bilibili playback and multi-P reference
- [HyperSona](https://github.com/TerryMifan0406/HyperSona-bdmusic) - top-right provider switcher reference
- [Miuix](https://github.com/compose-miuix-ui/miuix) - UI components and design system
- [AndroidX Media3](https://developer.android.com/media/media3) - media playback and system media session
- [Salt Player](https://github.com/Moriafly/SaltPlayerSource), [Halcyon](https://github.com/Kifranei/Halcyon), [MeiloX](https://github.com/MeiloX/MeiloX) / [Bell](https://github.com/6xingyv/bell), [accompanist-lyrics-ui](https://github.com/6xingyv/accompanist-lyrics-ui) - UI and playback references

## License

AGPL-3.0-or-later, see [LICENSE](./LICENSE). This is a derived fork, not an official upstream release. Parts of the platform adapters are adapted from AuraPlayer / AliveSmusic and other AGPL-3.0-or-later projects; per-file references are preserved and summarized in [NOTICE](./NOTICE).
