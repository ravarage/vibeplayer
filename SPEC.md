# SPEC

## Goal
A personal Android video player with MX Player style UI/UX and the best possible performance on the reference phone:
**POCO X5 Pro 5G (redwood)**, Snapdragon 778G, Adreno GPU, Android 17, arm64. Since P15 it also adapts to other 64-bit
phones, and since P16 there is an app for Linux phones. Published on GitHub as is, not in a store.

## Fixed tech decisions (never change; see AGENT_RULES.md)
- Kotlin + Jetpack Compose UI. SurfaceView for video output.
- libmpv engine built from mpv-android buildscripts, **arm64-v8a only**.
- FFmpeg with libdav1d for AV1; dav1d uses all CPU cores.
- Two playback modes, both with automatic software fallback:
  - **Efficient**: direct MediaCodec hardware path for H.264/HEVC/VP9 (and AV1 where the phone has a decoder), lowest battery, no shaders.
  - **Quality**: GPU renderer with copy-back hardware decoding so shaders apply.
- Both Vulkan (gpu-next) and OpenGL ES output supported; the default is chosen by on-device benchmark
  (P6), with a setting to switch.
- `ao=audiotrack` so system Dolby effects apply.
- MediaStore for finding videos. Room for watch history and per-file settings.
- Keep libass, freetype, harfbuzz, fribidi: anime ASS subtitles must render correctly.
- FFmpeg trimming: disable programs, doc, encoders, muxers, devices, avdevice. Keep decoders and
  demuxers broad (no whitelist-only configure). Minimum that must be present:
  - video: h264, hevc, vp9, mpeg4, libdav1d
  - audio: aac, opus, flac, mp3, vorbis, ac3, eac3, dts, truehd
  - demuxers: matroska, mov, mpegts, avi, webm
  - subtitles: ass, subrip, hdmv_pgs_subtitle, dvd_subtitle
  - plus required parsers and bsfs
- Native flags: `-O2 -mcpu=cortex-a78 -flto=thin` (P9-01), and plain `-O2` for the second set for older processors (P15-05).
  Never `-O3` or `-Ofast`.
- mpv option names must be verified against the built mpv version before use (task P0-09).

## Features by phase
| Phase | Scope |
|---|---|
| P0 | libmpv + FFmpeg + dav1d build for arm64; minimal app that plays one file |
| P1 | Player core: SurfaceView, play/pause, seek bar, efficient mode with fallback |
| P2 | Folder based browser via MediaStore; background thumbnails with disk cache |
| P3 | MX gestures: left swipe brightness, right swipe volume, horizontal swipe seek, double tap skip 10 s, pinch zoom, lock button, haptics on seek and skip |
| P4 | Audio and subtitle track picker, speed, aspect ratio; resume position and chosen tracks per file (Room) |
| P5 | Picture-in-picture; background audio with MediaSession notification controls |
| P6 | Quality mode; Vulkan vs OpenGL ES benchmark and default selection |
| P7 | Performance pass: Baseline Profiles, R8, minimal recomposition, start under 1 s, release builds only |
| P8 | Optional shaders in quality mode: Anime4K light presets, Snapdragon GSR; toggle in settings |
| P9 | Optional native tuning with the final compile flags |
| P10 to P12 | Android 17 integration, player extras, watching series (TASKS.md) |
| P13 | Network playback (owner's decision 2026-10-21, see "Network playback" below) |
| P14 | New library, settings and player look; play queue, second subtitle, resume shortcut (TASKS.md) |
| P15 to P17 | Other phones, Linux phones, older Android versions (TASKS.md) |

## Android versions (owner's decision 2026-12-23)
minSdk is 26 (Android 8); compileSdk and targetSdk stay the latest. It was 37 until then. A feature that needs a newer
Android is shown and used only there (list in docs/DEVICES.md); nothing is taken away from Android 17 for older versions.

## Linux phones (owner's decision 2026-12-23)
`linux/` may use its own code but must look and work like the Android app: same screens, texts, colors, icons, gestures
and defaults. A change to one is made in the other too; `linux/tests/test_logic.py` compares what can be compared.

## Network playback (P13)
Added at the owner's request on 2026-10-21; it was a non-goal until then.
- **Links**: http, https, HLS (.m3u8), DASH, FTP, RTSP, RTMP, UDP / RTP multicast and SRT, opened in the
  player directly (FFmpeg with mbedtls), from Network > Open a link or Open with from another app.
- **Saved sources**: Jellyfin (posters, watched state both ways), SFTP, SMB 2/3, FTP, WebDAV (Nextcloud, NAS), HTTP folder listings, DLNA / UPnP media
  servers (found on the Wi-Fi) and M3U / M3U8 playlists (IPTV, with groups, logos, user agent and referrer).
  Passwords are encrypted with an Android Keystore key and never put in URLs or logs: SFTP, SMB and FTP files
  reach mpv through the app's own content provider as seekable file descriptors.
- Next / previous, Up next and subtitles next to a video work within the network folder or channel list.
- Permissions: INTERNET, and Android 17's ACCESS_LOCAL_NETWORK for the home network (asked on the Network
  screen). The app sends nothing anywhere unless a network source or link is opened.
- **Play on a TV** (owner's decision 2026-12-24, a non-goal before): the open video plays on a DLNA TV or box in the same Wi-Fi, from the same
  place, and goes on here from where the TV stopped. The TV plays the file itself: no shaders, and only formats it knows.
- Not included: Chromecast, EPG / TV guide, recording, transcoding, cloud accounts.

## Non-goals
- Tuning by hand for other devices, 32-bit or x86 processors, tablets, TV, Play Store release, localisation, accessibility polish.
- Chromecast (its library is closed source, which the GPL build cannot include), audio-only library, online subtitle download, EPG / recording. (Network streaming, DLNA as a
  client and M3U playlists moved into scope as P13, playing on a DLNA TV as P36.)
- Screenshots and any transcoding (FFmpeg encoders and muxers are disabled).
- DRM content.

## Quality bar
- Every task builds and is checked on the real device against its acceptance criteria.
- No crash or ANR in the flows a task touches (rotate, home and return, screen off and on).
- Efficient mode: H.264/HEVC/VP9 test clips decode in hardware with 0 dropped frames in 60 s of
  steady playback.
- AV1 1080p plays in software (dav1d) on the reference phone without sustained drops.
- `anime_ass.mkv` renders styled ASS (fonts, positioning, karaoke) correctly.
- From P7 on: tap to first frame under 1 s on a local 1080p file, measured on a release build.

## Test clips
Provided by the user and the reviewer on the device in `/sdcard/Movies/vibeplayer-test/` (task P0-02 checks them):

| File | Purpose |
|---|---|
| `ichiban.mp4` | H.264 8-bit, AAC |
| `hevc10_4k.mp4` | HEVC 10-bit 4K |
| `vp9_1080p.webm` | VP9, Opus (video only) |
| `[Ironclad] Clevatess - S02E01 [WEB.1080p.AV1].mkv` | AV1 software decode |
| `av1_4k.mp4` | AV1 10-bit 4K stress test (video only) |
| `[denisplay] Bocchi the Rock! - S01E01.mkv` | heavily styled ASS, embedded fonts |
| `multi_track.mkv` | H.264 + AC3, E-AC3, DTS, TrueHD 5.1 (synthetic tones) + PGS and SRT subtitles |
| `Case Closed - 001 - The Big Shrink.mkv` | AV1 8-bit 1440x1080, 2 audio (eng/jpn), 2 ASS tracks, fonts |

## Measurement methods
- **Hardware decode**: mpv property `hwdec-current` (shown in the debug overlay, task P1-08).
- **Dropped frames**: mpv `frame-drop-count` (output) and `decoder-frame-drop-count`.
- **Start time**: logcat timestamp of the tap/intent to mpv `playback-restart` event, tag `VP-Perf`.
- **UI jank**: `adb shell dumpsys gfxinfo com.vibeplayer`.
- **Power**: average `BatteryManager.BATTERY_PROPERTY_CURRENT_NOW` over a fixed clip and duration,
  screen brightness fixed, device unplugged (wireless adb).
