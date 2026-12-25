# Where the project stands (2026-12-25)

Short summary for whoever goes on, person or agent. Details: PROGRESS.md (state of each task), TASKS.md (acceptance), ARCHITECTURE.md
(how it works), CHANGELOG.md (what users get), docs/ROADMAP.md (ideas).

## State
- 0.10.0 (versionCode 8) is not released: a beta. It becomes a release candidate once `tools/shower_check.sh` passes on the POCO.
- Every round is merged into `main`; the newest is the highest P number in PROGRESS.md.
- mpv 0.42.0, FFmpeg 9.1 and libplacebo 7.387.0 are new; 1f11a64 is the last commit with the old engine.
- Built and tested without a phone: unit tests, lint, release APK, an Android 14 emulator, the Linux app under Xvfb.

## Never tried
Any real phone since P15, Mali / Xclipse / PowerVR chips, a real TV, Android 8, a real Dolby Vision film, hardware decoding on Linux,
Bluetooth buttons, phone calls. The emulator is too slow for the timed checks of `tools/devcheck`; its results there mean little.

## To do with the phone and PC
1. `tools/shower_check.sh`, then the list in [PHONE_CHECKS.md](PHONE_CHECKS.md).
2. `tools/release.sh` on `main` (rebuilds the libraries, since `native/` changed). Releases are built and signed on the PC only.

A new round adds its checks to PHONE_CHECKS.md, not here; the tests of `tools/devcheck` fail when an open task is missing there.

## Rules that are easy to miss
- The owner's phone (Snapdragon 778G) must not get slower; Android and Linux keep the same UI and behaviour.
- No task is DONE before it ran on the device. CI runs on tags only. Passwords never in plain text.

## Ideas left
Split `PlayerEngine` and `PlaybackService` further; wait for the decoder's fence on OpenGL ES (measure on the 778G first).
