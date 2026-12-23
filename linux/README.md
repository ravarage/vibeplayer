# Vibe Player for Linux phones

A separate small app for postmarketOS, Mobian, Ubuntu Touch 24.04 and any other Linux with GTK 4: Python, GTK 4,
libadwaita and libmpv. It shares the repository and the rules for choosing a decoder with the Android app, not its code
(the Android app is Kotlin for Android 17). Nothing here is part of the Android build.

**Tested only on a PC with a virtual screen, never on a phone.** Hardware decoding in particular is untested.

## Install

- **postmarketOS**: `apk add python3 py3-gobject3 py3-mpv libadwaita mpv-libs make`, then `make install` in this folder. For a
  package use `packaging/alpine/APKBUILD`.
- **Mobian, Debian 13, Ubuntu 24.04**: `make deb`, then `sudo apt install ./dist/vibeplayer_*_all.deb`.
- **Ubuntu Touch**: experimental. GTK 4 apps start since 24.04-1.3. Its system is read-only, so install the `.deb` inside a
  Libertine container. Hardware decoding there goes through Android drivers that mpv cannot use, so expect software only.

No compiling: the same files run on every processor.

## What it has

Library of the Videos folder and folders you add, Continue watching, resume, next video, links (http, HLS, rtsp, smb),
subtitle and audio tracks, speed, swipe to seek or change the volume, double tap for 10 seconds, screen stays on.

Not there, unlike Android: network servers, equalizer, bookmarks, shaders, picture-in-picture, lock-screen controls.

## Hardware or software

`vibeplayer --decoders` prints what the phone reports. The app asks the kernel (V4L2) which formats the video chip decodes and up to
which size. Qualcomm phones on a mainline kernel use `v4l2m2m-copy`, chips with stateless decoders use `drm`, everything
else is left to mpv (`auto-safe`), which ends in software when nothing fits. When the hardware drops more than 1% of the
frames of a kind of video, the next one like it plays in software, and the better of the two stays. Settings has a switch
for each format; the player's menu switches only the current video.

## Tests

`make test` for the logic. The whole window: `xvfb-run -s "-screen 0 420x800x24" dbus-run-session python3 tests/smoke.py`
(needs ffmpeg).
