# Vibe Player for Linux phones

A separate small app for postmarketOS, Mobian, Ubuntu Touch 24.04 and any other Linux with GTK 4: Python, GTK 4,
libadwaita and libmpv. It has the same screens, texts, colors, icons and gestures as the
Android app, but its own code. Nothing here is part of the Android build.

**Tested only on a PC with a virtual screen, never on a phone.** Hardware decoding in particular is untested.

## Install

- **postmarketOS**: `apk add python3 py3-gobject3 py3-mpv libadwaita mpv-libs gvfs gvfs-fuse libsecret font-roboto make`, then `make install` in this folder. For a
  package use `packaging/alpine/APKBUILD`.
- **Mobian, Debian 13, Ubuntu 24.04**: `make deb`, then `sudo apt install ./dist/vibeplayer_*_all.deb`.
- **Ubuntu Touch**: experimental. GTK 4 apps start since 24.04-1.3. Its system is read-only, so install the `.deb` inside a
  Libertine container. Hardware decoding there goes through Android drivers that mpv cannot use, so expect software only.

No compiling: the same files run on every processor.

## What it has

Everything of the Android app but this:

- One renderer (OpenGL) and one frame rate: no renderer, HDR or refresh rate settings.
- No Rotate button (the phone's shell turns the screen) and no vibration on gestures.
- A saved frame is AVIF where mpv (0.36) and FFmpeg can write it, else PNG. It has the size of the video and no shaders on it; Android saves what the screen shows.
- The mini player stays inside the app instead of floating over others.
- SFTP, SMB, FTP and WebDAV go through GVfs (`gvfs-backends`, `gvfs-fuse`). The system asks for the password and can keep it in its
  keyring; the app never sees it. After a restart, open the server under Network once before continuing one of its videos.
- The Jellyfin password, and one in a link (`http://me:secret@server/`), goes into the keyring through libsecret (`gir1.2-secret-1`, on postmarketOS `libsecret`); without it the app asks
  each time it starts.
- No Quick Settings tile. A backup from Android cannot be restored here, nor the other way round.
- Brightness needs a backlight that systemd-logind can set; otherwise the video itself is darkened.

Only here: Settings > Library and backup > Video folders, and f for full screen.

## Code

`window.py` library, `page.py` app bar and search, `settings.py`, `network.py`, `playerview.py` controls, `gestures.py`, `panels.py`,
`widgets.py` and `theme.py` the Material look, `player.py` mpv, `net.py` server formats, `jellyfin.py`, `downloads.py`, `store.py` history and settings.
When the Android app changes, change this one too. After a changed icon run `python3 tools/make_icons.py`.

## Hardware or software

`vibeplayer --decoders` prints what the phone reports. The app asks the kernel (V4L2) which formats the video chip decodes and up to
which size, so there is no list of phones. When nothing fits, mpv (`auto-safe`) ends in software.

| Chip | Decoder in the kernel | What it needs |
|---|---|---|
| Qualcomm (Venus, Iris) | complete streams | nothing more: `v4l2m2m-copy` |
| Rockchip, Allwinner, NXP i.MX 8M, MediaTek | parsed frames ("stateless") | an FFmpeg built with `--enable-v4l2-request`: `v4l2request` or `drm`. The normal FFmpeg does not have it yet (2026) |
| Any other with a decoder for complete streams | complete streams | `v4l2m2m-copy`, as with Qualcomm |
| Intel, AMD | VA-API | the system's VA-API driver |

Without that FFmpeg the app plays in software and says so in Settings > Playback and in `--decoders`.

When the hardware drops more than 1% of the frames of a kind of video, the next one like it plays in software, and the better of
the two stays. Settings > Playback has a choice for each format (Hardware, Hardware copied, Software); More > Video decoder in the player switches only the current video.

If the app itself closes while a hardware decoder starts, it notices at the next start (`~/.local/state/vibeplayer/decoder.json`). From
then on videos start in software and change to hardware a moment later; a format that closes the app again is set to Software.

## Tests

`make test` for the logic and for differences from the Android app. The whole window, upright and on its side:

    xvfb-run -s "-screen 0 393x873x24" dbus-run-session python3 tests/smoke.py [screenshot folder]
    xvfb-run -s "-screen 0 873x393x24" dbus-run-session python3 tests/smoke.py

(needs ffmpeg, and ImageMagick for screenshots).
