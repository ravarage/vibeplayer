# Where the project stands (2026-12-24)

Short summary for whoever goes on, person or agent. Details: PROGRESS.md (state of each task), TASKS.md (acceptance), ARCHITECTURE.md
(how it works), CHANGELOG.md (what users get), docs/ROADMAP.md (ideas).

## State
- 0.10.0 (versionCode 8) is not released: a beta. It becomes a release candidate once `tools/shower_check.sh` passes on the POCO.
- P15 to P44 are merged into `main`. The next round is P45.
- mpv 0.42.0, FFmpeg 9.1 and libplacebo 7.387.0 are new; 1f11a64 is the last commit with the old engine.
- Built and tested without a phone: unit tests, lint, release APK, an Android 14 emulator, the Linux app under Xvfb.

## Never tried
Any real phone since P15, Mali / Xclipse / PowerVR chips, a real TV, Android 8, a real Dolby Vision film, hardware decoding on Linux,
Bluetooth buttons, phone calls. The emulator is too slow for the timed checks of `tools/devcheck`; its results there mean little.

## To do with the phone and PC
1. `tools/shower_check.sh`, then by hand, with the first video after swiping the app away (P44-08): a phone call, music in another app after the call and then Play (P44-09), unplugging headphones, the notification buttons.
2. Background audio: leave the player with Back, the next episode must follow (P43-01). Pause for over five minutes: the screen goes off (P43-02).
   Open another video while one plays in the background (P44-01); mini player with the screen off and on (P44-02).
   Zoom in, go to the next video (P44-05); let the last video end and press Play (P44-03); tap a network video and press Home at once (P44-04);
   change the font size while the network source form is open (P44-06); Next on a slow source, then a local video at once (P44-07); pause a live channel from the lock screen, and Home while it plays: the mini player (P44-10).
   Pause and turn the phone both ways, and once into the mini player: the whole picture (P45-01). Back up and restore once (P45-02). A network folder again after a film (P45-03); Wi-Fi off and on during an SFTP video, then seek (P45-04). Rename a copy of a video to "Dr. Who" (P45-05). Pinch near an edge (P46-01); a link with a password, twice (P46-02); swipe to seek, also on a live channel (P46-03). The seek bar on a live channel (P47-01); rename a queued video (P47-02); subtitle files next to a video on a server: change the decoder, then open it again (P47-03). Music in another app, a paused video, switch Efficient/Quality (P47-04). Back at once while a server opens a video (P48-01); notifications and Back swipes during a video (P48-02); lock, wait, touch, unlock (P48-03). The library while many files are scanned (P49-01); a video with an emoji in its name (P49-02); a video without sound, locked and unlocked (P49-03). The network sources in use list the same as before (P50-01); a video saved from one has its subtitles offline (P51-01), also after a rename (P52-01); TalkBack for a minute (P53-01); a rename during the mini player (P54-01); saved subtitles listed once (P55-01), the chosen one stays (P56-01), a backup made while a video plays (P57-01), the settings pages (P58-01), deleting the playing video (P59-01), the app icon while a video from a file manager is in the mini player (P55-02). With a real TV: another video meanwhile, a rename, a delete (P60-01). A server typed as sftp://user:password@server (P61-01). All gestures once (P62-01). Another audio track and subtitle, then the next episode (P63-01). Thumbnails after a restart (P64-01). Access to the videos refused twice (P65-01). Double taps, a shader preset (P67-01). Resume tile while turning the phone (P68-01). Next, next, back quickly, then Home (P70-02). One `Format detection for` line per open (P71-01); hold the seek bar at the end of an episode until the next one starts (P71-02). The first brightness swipe in the dark (P72-01), the speed slider (P72-02). Rename a half-watched video and press Back at once (P73-01). Open a wide and an upright video: the screen turns at most once (P74-01). Watch from Jellyfin over a slow connection and close: the server has the last position (P77-01). Linux phone: closing a video far down in a long folder keeps the place (P75-01), and "next" on the lock screen keeps the mini player small (P76-01).
3. An upright clip opens in portrait at once, a film turns to landscape as early as before (P42-01).
4. Play on a TV with a real TV or Kodi, with subtitles and the next episode (P36-01, P38-01, P38-02).
5. "Straight to the screen" with battery use (P37-01, P39-01); 4K with the renderer Vulkan (P35-01).
6. Battery A/B: `mpv_opts 'vd-lavc-o=operating_rate=60,frame_rate=24,priority=0'`.
7. Keyboard keys (P39-02, P40-01), subtitles named `E1.srt`, `E2.srt` (P40-02), second subtitle while switching to Quality mode.
8. Linux app on a real Linux phone: `vibeplayer --decoders`.
9. `tools/release.sh` on `main` (rebuilds the libraries, since `native/` changed). Releases are built and signed on the PC only.

## Rules that are easy to miss
- The owner's phone (Snapdragon 778G) must not get slower; Android and Linux keep the same UI and behaviour.
- No task is DONE before it ran on the device. CI runs on tags only. Passwords never in plain text.

## Ideas left
Split `PlayerEngine` and `PlaybackService` further; wait for the decoder's fence on OpenGL ES (measure on the 778G first).
