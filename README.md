<p align="center"><img src="branding/icon.svg" width="128" alt="Kei Player icon"></p>

<h1 align="center">Kei Player</h1>

<p align="center">
  <img alt="License: GPL-3.0-or-later" src="https://img.shields.io/badge/license-GPL--3.0--or--later-blue">
  <img alt="Platform: Android 8 and newer, arm64" src="https://img.shields.io/badge/platform-Android%208%2B%20%7C%20arm64--v8a-green">
  <img alt="Version 0.10.0" src="https://img.shields.io/badge/version-0.10.0-orange">
</p>

<p align="center">
  <a href="https://ravarage.xyz/keiplayer">Website</a> ·
  <a href="https://ravarage.xyz/keiplayer/privacy">Privacy Policy</a> ·
  <a href="https://github.com/ravarage/keiplayer/releases/latest">Latest Release</a>
</p>

Kei Player is a personal Android video player built on libmpv, with MX Player-style touch gestures, styled ASS subtitles,
hardware decoding where the phone supports it and software AV1 where it does not. It works on every 64-bit
ARM phone with Android 8 or newer and picks the best settings for each. Linux phones have
their own [experimental app](linux/README.md). Reports from any phone are welcome.

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/p14/home_grid_kei.png" width="200" alt="Library"><br>Library</td>
    <td align="center"><img src="docs/screenshots/p14/videos_list.png" width="200" alt="Folder"><br>Folder</td>
    <td align="center"><img src="docs/screenshots/p14/settings_start_kei.png" width="200" alt="Settings"><br>Settings</td>
  </tr>
</table>
<table>
  <tr>
    <td align="center"><img src="docs/screenshots/p14/player_land.png" width="400" alt="Player controls"><br>Player</td>
    <td align="center"><img src="docs/screenshots/p14/panel_subtitle_style.png" width="400" alt="Subtitle style"><br>Subtitle style</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/p14/panel_queue.png" width="400" alt="Queue"><br>Queue</td>
    <td align="center"><img src="docs/screenshots/subtitles.png" width="400" alt="Subtitles on the phone"><br>Subtitles (on the phone, 0.9.0)</td>
  </tr>
</table>

Except for the last one these are drawn by the UI tests with made-up videos, not taken on a phone. The last one shows
[Sintel](https://durian.blender.org/) (© Blender Foundation, CC BY 3.0).

## Features

0.10.0 passed the device checks on a phone with Android 17. Open checks are in
[docs/ROADMAP.md](docs/ROADMAP.md).

**Playing**
- Gestures: brightness and volume (vertical swipes), seek (horizontal swipe), double-tap skip, pinch zoom and pan, hold for fast
  playback, lock, haptics
- Speed 0.25x to 4x with pitch correction; aspect modes (fit, crop, stretch, 16:9, 4:3); frame step, A-B repeat, loop, rotate, sleep timer
- Keyboard, gamepad and remote control; save a frame as a picture (**new**)
- Next file with an "Up next" countdown, and a play queue (**new**)
- Chapters with skip opening / ending (also automatic), resume with Start over, bookmarks
- Position, tracks, speed, aspect and delays remembered per file; tracks, speed and auto-skip per folder
- Mini player (picture-in-picture) and background playback with a media notification

**Picture**
- H.264, HEVC and VP9 in hardware through MediaCodec; AV1 in hardware where the phone can (**new**), otherwise with dav1d on all cores
- The setup for each format is chosen before opening, and corrected by the dropped frames the app counts (**new**); hardware or
  software can be chosen per format and per video (**new**)
- Efficient mode, and Quality mode with shaders: Anime4K (A, B, C), FSRCNNX, RAVU and Snapdragon GSR, switchable while watching and
  comparable with the original
- Deinterlacing for TV recordings and channels (**new**)
- Brightness, contrast, saturation and gamma; experimental HDR output on Vulkan
- Renderer: Auto, OpenGL ES or Vulkan (experimental), with a Vulkan -> OpenGL ES -> software fallback

**Subtitles and sound**
- Styled ASS with embedded fonts (libass); size, height, color, outline and box for plain subtitles, set while watching (**new**)
- A second subtitle at the top (**new**); previous / next line; subtitle and audio delay in 50 ms steps
- Subtitle files loaded by hand or automatically from chosen folders, in Unicode and legacy encodings (Arabic, Cyrillic, CJK and others)
- Volume boost to 200 %, night mode, 10-band equalizer; ViPER4Android and equalizer apps see the player's audio

**Library**
- Folders and videos as covers or lists (**new**), thumbnails also for AV1 and 10-bit video, Continue Watching, watched and NEW marks
- Search across all videos, hide folders, rename and delete; resume shortcut and Quick Settings tile (**new**)
- **Play on a TV** in the same Wi-Fi (DLNA): the video goes on there, and back here from where the TV stopped
- Network: links (http, https, HLS, DASH, RTSP, UDP and more), SFTP, SMB, FTP, WebDAV, web folders, DLNA servers and M3U / IPTV
  playlists; passwords are encrypted with the Android Keystore
- Jellyfin with posters and the watched state both ways (**new**); network videos saved to the phone for offline watching (**new**)
- Backup and restore of history, bookmarks and settings in one file

**Android**
- One APK for Android 8 and newer on every 64-bit ARM processor (**new**); what needs a newer Android is listed in
  [docs/DEVICES.md](docs/DEVICES.md)
- Matches the display refresh rate to the video, steps down when the phone gets hot, draws behind the camera cutout, predictive back

**Measured on a mid-range phone** (release build, before 0.10.0)
- Starts playing in about 0.9 s (median 882 ms for 1080p H.264)
- About 216 MB of memory while playing 1080p H.264, about 110 MB in the library after closing the player
- 0 to 0.5 % janky frames on fast folder scrolls

### Format and renderer table

Other phones: the app reads their decoders and graphics chip and corrects its choice by the dropped frames it
counts ([docs/DEVICES.md](docs/DEVICES.md)).

What Auto picks on the reference phone (`player/src/main/assets/format_table.json`, Vulkan driver
`c0b92d25178c8b21`; on another driver of the same chip they are the starting point). Numbers are from 60 s runs on
battery ([docs/BENCHMARK.md](docs/BENCHMARK.md), "Power comparison").

| Format | Renderer | `vo` | Decoder | Without Vulkan | Why |
|---|---|---|---|---|---|
| H.264 8-bit | Vulkan | `gpu-next` | MediaCodec copy-back | OpenGL ES `gpu`, copy-back | 0 drops, 549 mA (lowest); zero-copy excluded for start stalls (B-08) |
| HEVC (8/10-bit) | OpenGL ES | `gpu` | MediaCodec zero-copy | (same) | 604 mA vs 1254 mA on Vulkan, drops equal within 5% |
| VP9 | OpenGL ES | `gpu` | MediaCodec zero-copy | (same) | 0 drops, 339 mA vs 794-1026 mA |
| AV1 | OpenGL ES | `gpu` | Software (dav1d) | (same) | 1080p60: 7-16 drops in 15 s vs 275-305 on Vulkan (2026-12-29); Quality mode uses Vulkan up to 30 fps and 1440p |
| H.264 10-bit (Hi10P) | Vulkan | `gpu` | Software | OpenGL ES `gpu`, software | no hardware decoder on this phone |
| Other, network | OpenGL ES | `gpu` | MediaCodec copy-back (zero-copy above 1440p) | (same) | format not known before opening; not measured |

**Fallback chain**: if Vulkan fails to start or fails at runtime, playback continues on OpenGL ES; if the
hardware decoder fails on OpenGL ES, it continues with software decoding. The position is kept and a short
notice is shown.

## Linux phones

[linux/](linux/README.md) has a separate app for postmarketOS, Mobian and Ubuntu Touch (GTK 4 and libmpv) with the same
screens, gestures and settings. Experimental, never run on a phone yet.

## Requirements and compatibility

Android 8 (SDK 26) or newer on an arm64-v8a device; OpenGL ES 3.x. The Vulkan renderer needs Vulkan 1.2 or newer
(libplacebo); otherwise the app uses OpenGL ES. Tested on a phone with Android 17;
older versions were checked with simulated screens, not on a phone. See [docs/HARDWARE.md](docs/HARDWARE.md) for the
reference device, measured numbers, what might work elsewhere and what will not.

## Known issues

- **Start stall (B-08)**: MediaCodec sometimes never delivers the first frame of an H.264 file (1 in 10 to 1 in
  20 cold opens on the default row). A watchdog recovers it within 6 to 10 seconds; it never stays black.
- **Anime4K, FSRCNNX and RAVU are Vulkan-only**: on OpenGL ES these presets are off with a short notice (the Adreno compiler
  rejects the Anime4K passes). Snapdragon GSR works on both renderers.
- **External subtitles**: `.srt` / `.ass` files next to a video in shared storage load by
  themselves only from folders chosen in Settings > Subtitles > Subtitle folders, because the app only asks for access
  to videos. "Load subtitle file…" in the player opens any other one.
- **Vulkan is experimental**: it depends on the owner's unfinished Vulkan 1.3 driver port.

## Download

Releases and pre-built APKs are available on the [GitHub Releases](https://github.com/ravarage/keiplayer/releases) page.

## Install

1. Download `KeiPlayer-<version>-arm64.apk` and `SHA256SUMS` from the [latest release](https://github.com/ravarage/keiplayer/releases/latest).
2. Verify the SHA-256 checksum:
   ```sh
   sha256sum -c SHA256SUMS
   ```
3. Install the APK via adb:
   ```sh
   adb install -r KeiPlayer-<version>-arm64.apk
   ```

The APK is signed with the developer's debug key, so it updates in place only over builds signed with the same key; builds from
source signed with your own key must be uninstalled first (this deletes app data). Releases up to 0.9.0 need Android 17.

## Building from source

See [docs/BUILDING.md](docs/BUILDING.md): the native libraries are built from pinned sources with
`native/fetch.sh` and `native/build.sh`, the app with `./gradlew :app:assembleRelease`.

## How it was developed

A human owner directed AI coding agents. Claude acted as architect and reviewer (plus helper agents); Google
Antigravity CLI (agy, Gemini) and OpenAI Codex were the implementing agents. They worked from
[SPEC.md](SPEC.md), [ARCHITECTURE.md](ARCHITECTURE.md) and [TASKS.md](TASKS.md) with one commit per task, rules in
[AGENT_RULES.md](AGENT_RULES.md), and a progress log in [PROGRESS.md](PROGRESS.md) and
[BLOCKERS.md](BLOCKERS.md). Changes were verified on the phone with screenshot-based checks
(`tools/check_video.py`) and a regression suite (`tools/devcheck`). The planning files are part of the repository.

## Roadmap

See [docs/ROADMAP.md](docs/ROADMAP.md): the remaining device checks, known issues and ideas.

## License

Copyright (C) 2026 Ravyar Tahir ([ravarage](https://ravarage.xyz/)).

GPL-3.0-or-later; see [LICENSE](LICENSE). The app is GPL because FFmpeg is built with GPL options
(`--enable-gpl --enable-version3`), which makes the bundled libmpv binaries GPL. Third-party components and
how to get the corresponding source are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Contact

Ravyar Tahir ([ravarage on GitHub](https://github.com/ravarage), [ravarage.xyz](https://ravarage.xyz/)): ravyar.tahir@ravarage.xyz

## Acknowledgements

[mpv](https://mpv.io), [mpv-android](https://github.com/mpv-android/mpv-android), [FFmpeg](https://ffmpeg.org),
[dav1d](https://code.videolan.org/videolan/dav1d), [libass](https://github.com/libass/libass),
[libplacebo](https://code.videolan.org/videolan/libplacebo), [Anime4K](https://github.com/bloc97/Anime4K),
Qualcomm Snapdragon Game Super Resolution (mpv port by agyild). MX Player was the inspiration for the touch
interface; Kei Player is not affiliated with or endorsed by MX Player or any other project named here.
