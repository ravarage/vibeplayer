# devcheck - on-device regression checks

Run after every merge, with the phone on adb (Wi-Fi or USB, picked by `tools/bin/adb`) and the test clips in
`/sdcard/Movies/vibeplayer-test/`:

    python3 tools/devcheck/run.py                      # everything, ~15-20 min
    python3 tools/devcheck/run.py --only open_h264,pip # a subset
    python3 tools/devcheck/run.py --skip stall --stall-opens 10 --out /tmp/dc1
    python3 tools/devcheck/run.py --list

Needs Python 3 and Pillow. It wakes the phone, records app version / git commit / Vulkan driver hash, runs
the checks, prints a table, writes `summary.md` plus screenshots under `--out` (default
`/tmp/vp_devcheck/<time>`), restores media volume, speed 1x, aspect fit, original track choices, force-stops
the app and presses Home. Exit code 0 only if nothing FAILED (SKIP is not a failure; read the reason).
Look at the screenshots of any check you care about: the pixel test says "something moves", not "it looks right".

Unit tests (no phone): `python3 -m unittest discover tools/devcheck/tests`

The p11_* checks use clips in `/sdcard/Movies/vibeplayer-p11` (not the main test folder, so its order is
unchanged); `tools/phone_check.sh` creates them with ffmpeg, pushes them, builds and installs the app and runs
these checks in one go (`--full` adds the whole regression).

## Safety
`safety.py` filters every adb call (default deny). Only: shell input tap/swipe/keyevent HOME,BACK,WAKEUP,APP_SWITCH,
`am start`/`force-stop` of com.vibeplayer, screencap/uiautomator/cat/rm of `/data/local/tmp/vp_*`, dumpsys of a
fixed list, `cmd media_session volume --stream 3` only, logcat read/clear, `ls` under /sdcard, pull of
`/data/local/tmp/vp_*`. Everything else (uninstall, pm clear, settings put, reboot, other packages, other volume
streams, pipes/redirects) raises `Refused` and the check FAILs.

## Checks and how each decides
| check | PASS when |
|---|---|
| open_h264 / open_hevc10 / open_vp9 / open_av1_4k / open_av1_ass | cold start (force-stop, logcat clear) logs `VP-Perf playback-restart` from the app PID within 25 s, then three screenshots show non-black (>3 %) and a changed-pixel ratio >0.2 % between consecutive shots; no `B-08 watchdog` line. av1_ass also opens the sw-AV1 Clevatess clip; ASS styling itself needs a human look at `open_av1_ass/*_ass.png` |
| hwdec | `onPropertyChange: hwdec-current = X` (debug build) or, as fallback, `Stats: hwdec=X` after a long-press on the title opens the debug overlay; X not in {"", no, none} for H.264, HEVC, VP9. SKIP if neither source exists |
| controls_tap | uiautomator shows/hides the pause button after one tap and the gesture layer logs `TAP` (image-diff fallback if the dump fails) |
| play_pause | `togglePause` logged on button tap, picture static (<0.2 % change) while paused, moving again after the second tap |
| double_tap | `Gesture detected: DOUBLE_TAP_RIGHT/LEFT` and `seekRelative 10 / -10 s` on multi_track.mkv (up to 3 tries each), picture moving |
| swipe_seek | 500 px swipe commits `deltaSec` in [8,24] (expect +20 at 40 ms/px), 300 px back swipe in [-16,-3], picture moving |
| brightness_volume | `LEFT_VERTICAL` / `RIGHT_VERTICAL` logged, music volume (STREAM_MUSIC) changed by the volume swipe, then restored; indicator `NN %` captured via uiautomator when possible (screenshots saved) |
| lock_unlock | lock icon -> `Unlock` button; horizontal swipe while locked produces no `HORIZONTAL` gesture; after Unlock it does |
| orientation_home | screenshot is landscape for the wide clip; Home enters PiP; expanding returns to a landscape moving picture |
| paused_return | A paused video still shows its picture after Home and return |
| pip | Home logs PiP entered; `dumpsys activity activities` has a pinned com.vibeplayer task with bounds; bounds aspect within 10 % of dwidth/dheight; crop of the bounds is non-black and changes between shots; expand (double tap on the window, else `am start` fallback) leaves PiP and picture moves |
| pip_autoadvance | multi_track.mkv seeked near its end, Home to PiP, `Auto-play: ... ended -> <next in natural order>` within 40 s, `playback-restart`, still pinned, PiP crop moving |
| resume | after a periodic `Saved position >= 8 s`, force-stop and relaunch logs `Resume: resuming from N ms` within ~12 s of the saved value and picture moves |
| track_memory | for multi_track.mkv and Case Closed, audio and subtitle: pick another row in the sheet, `Persisted file ...` logged, force-stop, reopen: `Updated tracks ... aid/sid` equals the pick; original choice restored |
| folder_track_memory | choose the other audio language in Case Closed (`Persisted folder audio: lang=L`), then a sibling clip without per-file choice that has audio L opens on a track with lang L. SKIP if no conclusive sibling |
| speed | 1.5x chip logs `setSpeed`/`Persisted speed=1.5`; reopen shows speed 1.5; reset to 1x |
| aspect | five taps give setAspect fit-cycle (crop, stretch, 16:9, 4:3, fit; any rotation accepted), pictures non-black, ends on fit |
| prev_next | next, prev, prev, next from ichiban.mp4: `loadfile res=0 for <expected neighbour>` (natural order of the folder listing), playback-restart, title shows the file name |
| autoplay | swipe-seek to ~4 s before EOF; `Auto-play: X ended -> <next>` and next plays; last file in the folder logs `Auto-play: no next file` and nothing is loaded afterwards |
| browser | Continue Watching header, thumbnails of the test folder (luma mean>20, stddev>14 on >=70 % of rows, waits up to ~25 s), tapping ichiban.mp4 plays a moving picture |
| settings_version | gear opens settings, `Vibe Player <versionName>` (scrolls) matches `dumpsys package` |
| stall | N (default 5, `--stall-opens`) cold opens of ichiban.mp4 each reach playback-restart within 8 s |
| p11_chapters | the 4-chapter clip logs `Updated chapters (4)`; the Chapters panel's Part A row logs `seekToChapter 2 res=0` and VP-Check pos is about 120 s |
| p11_skip | inside the Opening chapter the `skip_chapter` button exists and logs `skipChapter 1 -> 120000 res=0` |
| p11_more | More panel: two A-B taps log `A-B repeat: a=.. b=..` (B after A), a third clears it; loop logs `loop-file true` then `false` |
| p11_frame_step | while paused, `frame_forward` / `frame_back` log `frame step forward=true/false res=0` |
| p11_night_mode | the audio panel's `night_mode` chip logs `setNightMode .. res=0` with no filter error, then is switched back |
| p11_audio_session | `Audio effect session N: OPEN_AUDIO_EFFECT_CONTROL_SESSION` after playback starts (ViPER4Android) |
| p11_anime4k_gles | quality + GLES + Anime4K A: no Anime4K shader is applied (Vulkan-only), no compile error, picture moves |
| p11_anime4k_vulkan | quality + Vulkan + Anime4K A: the chain includes Clamp_Highlights, no compile error, picture moves |
| p11_panels_look | screenshots of the subtitle and speed panels (a human looks: right side, video visible) |
| p12_rotated_clip | A clip filmed upright (stored landscape, rotate=90) opens in portrait (P12, auto-rotate) |
| p12_resume_chip | Reopening a file shows 'Resumed at ... Start over'; Start over goes to 0 (P12-01) |
| p12_up_next | End of a file: 'Up next' card; Cancel stays; the countdown then plays the next file (P12-02) |
| p12_sub_line | Subtitles panel: Previous / Next line jump between subtitle lines (P12) |
| p12_bookmarks | More > Bookmarks: add one here, it is listed, delete removes it (P12-03) |
| p12_folder_speed | Whole folder: 'Use 1.5x for all' gives a file without its own speed 1.5x (P12-04) |
| p12_shader_switch | More > Shaders: pick GSR while playing, Compare bypasses it, the setting is put back (P12-08) |
| p12_folder_lang | Audio language chosen in one file of a folder is used for a new file there (was the skipped folder_track_memory) |
| p13_http_link | A video link (http) plays, with the network cache, and seeking works (Range requests) (P13) |
| p13_hls | An HLS stream (.m3u8, as IPTV and many sites serve) plays (P13) |
| p13_folder_next | Network > web folder link: the folder lists, a file plays, next plays the following file, its subtitle is offered (P13) |
| p13_m3u_channels | Network > M3U link: groups and channels list, a channel plays with its user agent (P13) |
| p14_library | Home switches between grid and list; settings search takes text (P14) |
| p14_second_sub | Subtitles > Second subtitle shows another track at the top; Off removes it (P14) |
| p14_sub_style | Subtitles > Style changes the look on the video at once (P14) |
| p14_time_left | Tapping the length at the seek bar shows the time left (P14) |
| p14_queue | A video queued from the library plays before the next file of the folder (P14) |
| p15_decoder | More > Video decoder switches the playing file to software and back (P15, P28) |
| p19_deinterlace | More > Deinterlace switches on and off while the picture keeps moving (P19) |
| p19_save_frame | More > Save this frame puts a picture into Pictures/Vibe Player (P19; leaves one small picture there) |
| p20_no_video | The player opened without a video goes to the library instead of a test file (P20) |
| no_fatal | no `FATAL EXCEPTION` / `ANR in com.vibeplayer` / native crash seen in logcat or the crash buffer (scanned before every logcat clear and after each check) |

Manual (printed in summary.md, never faked): pinch zoom, haptics, audio quality.

## Known weak spots
The checks up to P13 have run on the POCO X5 Pro 5G; the P14 to P17 ones were written without the phone.
- Double tap uses two concurrent `input tap` processes to land inside the 250 ms window; the gap is not controllable, hence 3 tries.
- Nearly every UI action depends on `uiautomator dump`; it can fail while a SurfaceView updates. The code falls back to dp-based coordinates for the top bar and centre buttons, but track/speed sheet rows and the browser have no fallback (SKIP/FAIL with the reason).
- Compose track rows must appear as clickable nodes in the dump; if they do not, track checks SKIP.
- hwdec, dwidth/dheight, speed and duration come from the debug-only `onPropertyChange` log. On a release build those checks degrade to SKIP or weaker evidence.
- PiP bounds are parsed from several `dumpsys` formats, with the app's own `PiP bounds=` log line as a fallback.
- Brightness is only restored by an opposite swipe (the app-level window brightness is not read back).
- Pixel tests cannot tell correct from wrong colours or ASS styling.

## Hooks implemented to make checks reliable
The app provides the following hooks for devcheck and automated testing, with devcheck keeping fallbacks when running against older builds:
1. A name on interactive controls (`tag()` in `ui/common/Tags.kt`): a resource id for uiautomator; builds before P53 had it as `contentDescription`,
   which now holds words for screen readers:
   - Track-sheet rows: `audio_track_<id>`, `sub_track_<id>`, `audio_track_off`, `sub_track_off`
   - Speed presets: `speed_<x>` (e.g. `speed_1.0`, `speed_1.5`)
   - Play/pause: `play_pause`
   - Previous/next: `prev`, `next`
   - Lock/unlock: `lock`, `unlock`
   - Aspect ratio: `aspect`
   - Mini-player: `pip`
   - Quality-mode button: `quality_mode`
   - Seek bar: `seek_bar`
   - Browser rows: `folder_<name>`, `video_<name>`, `thumb_<name>`
2. A release-safe `VP-Check` log line (tag `VP-Check`, no debug gating) with key=value:
   `state=playing|paused|ended pos_ms= dur_ms= hwdec= speed= aspect= aid= sid= path= pip=true|false renderer=gles|vulkan`
   Emitted on state changes and periodically every 2 s during playback without main-thread mpv queries. Used by devcheck for duration, hwdec, speed, aspect, and track selection.
3. Debug/instrumentation intent extras (active in debug builds):
   - `start_ms` (long): Start playback seeked to the given position in ms after opening.
   - `debug_overlay` (boolean): Force debug performance overlay visible.
4. Debug broadcast receiver (`DebugActionReceiver`, permission-guarded with `DUMP` or registered with `RECEIVER_NOT_EXPORTED`):
   Targeting `com.vibeplayer` (`am broadcast -p com.vibeplayer -a com.vibeplayer.DEBUG_ACTION --es action <action>`), supporting actions:
   - `pause`, `play`, `toggle_pause`, `next`, `prev`, `seek` (`--el pos_ms <ms>`), `aspect`, `speed` (`--ef speed <float>`), `double_tap` (`--es side left|right`), and `shader:<preset>` (`none|anime4k_a|anime4k_b|anime4k_c|snapdragon_gsr|fsrcnnx|ravu`, applied to the running engine without reloading the file; used for the P8-01 same-frame shader check).

5. PiP rectangle logging: logs `PiP bounds=l,t,r,b` and `sourceRectHint` upon PiP param update and enter/exit. Used by devcheck as a fallback when dumpsys bounds parsing fails.
6. Thumbnail bind logging: logs `thumb=ok|black|missing name=` under tag `VP` when thumbnails are loaded or displayed.
