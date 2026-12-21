<div align="center">

<img src="assets/Melox-icon.png" alt="Melox Miuix icon" width="96"><br>

# Melox Miuix

#### An Android music player fork of <a href="https://github.com/Inefy-03/Melox">Melox (觅律)</a> with <a href="https://github.com/compose-miuix-ui/miuix">Miuix</a> design and NetEase Cloud Music integration

![Android](https://img.shields.io/badge/Android-9%2B-3DDC84?style=flat&logo=android&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-1.13.0-blue?style=flat)
![Miuix](https://img.shields.io/badge/Miuix-0.9.5--rc06-4F6BED?style=flat)
![Media3](https://img.shields.io/badge/Media3-1.12.0--rc01-4F6BED?style=flat)

Language: [中文](./README.md) | **English** | [日本語](./README.ja.md)

</div>

---

## About

Melox Miuix is a fork of [Melox (觅律)](https://github.com/Inefy-03/Melox). It keeps local playback, the player/lyrics screens and the Miuix design system, and adds NetEase Cloud Music features inspired by [MeloX (弥乐)](https://github.com/MeloX-Third/MeloX-Android).

The fork uses its own application ID (`com.milu.music`), so it can be installed alongside the original Melox app without overwriting its data.

## Features

- Local playback: AAC, ALAC, FLAC, M4A, MP3, MP4, WAV and more
- NetEase Cloud Music: QR / phone / web login, search, daily recommendations, new songs, charts, playlists, private roam, radar, podcasts, song radio, heart mode and similar songs
- In-app album details and artist profile pages (popular songs, albums, paginated full song list)
- Cloud playlist management and playlist picker
- Local and cloud lyrics with word timing, translation and romanization
- Custom LX music source scripts
- Miuix home, player and glass UI with performance-optimized custom backgrounds
- `arm64-v8a` only

## Requirements

- Android 9 (API 28) or newer
- Runtime liquid glass effects require Android 13+

## Download

- [Releases](https://github.com/obihs2501/Melox-Miuix/releases)
- APK name: `MiluMiuix-<version>-arm64-v8a-release.apk`
- Current version: `2.1.0`

## Build

CI builds with GitHub Actions (`.github/workflows/milu-baseline.yml`). Locally, with Android SDK 37.2, NDK 30.0.16248370 and JDK 21:

```bash
./gradlew :app:assembleDebug
```

Release builds require signing entries in `local.properties` and a commit message starting with `[milu-release] `.

## Credits

- [Melox (觅律)](https://github.com/Inefy-03/Melox) - base local player and Miuix UI
- [MeloX (弥乐)](https://github.com/MeloX-Third/MeloX-Android) - NetEase Cloud Music integration and home layout reference
- [Miuix](https://github.com/compose-miuix-ui/miuix) - UI components and design system
- [AndroidX Media3](https://developer.android.com/media/media3) - media playback and system media session
- [Salt Player](https://github.com/Moriafly/SaltPlayerSource), [Halcyon](https://github.com/Kifranei/Halcyon), [MeiloX](https://github.com/MeiloX/MeiloX) / [Bell](https://github.com/6xingyv/bell), [accompanist-lyrics-ui](https://github.com/6xingyv/accompanist-lyrics-ui) - UI and playback references

## License

GPLv3, see [LICENSE](./LICENSE). This is a derived fork, not an official upstream release.
