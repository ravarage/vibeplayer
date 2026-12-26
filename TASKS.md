# TASKS

## USER FEEDBACK
_Only the user writes here. Agents: read before every session; this outranks task text._

-

---

Format: **ID Title** — description. *Files*: likely touched. *Accept*: checks on the device.
Clips are in `/sdcard/Movies/vibeplayer-test/` (SPEC.md). Tasks are sequential unless marked
**[parallel safe]**. "Overlay" means the debug overlay from P1-08.

## Parallel tracks
- **Main track** (`main`, /home/rava/vibeplayer): all tasks in order, skipping tasks done by a track below.
- **App track** (`par/app`, /home/rava/vibeplayer-worktrees/app) **[parallel safe]**: P0-07, P2-01..P2-09,
  P4-01, P4-08. Touches only Gradle files, `app/`, `player/build.gradle.kts` and its PROGRESS.md rows;
  nothing under `native/` or `player/src/main/cpp`. Uses the SDK at `~/Android/Sdk` via `local.properties`.
  Where an acceptance item needs playback, skip that item and say so in the note.
- **Platform track** (`par/platform`, /home/rava/vibeplayer-worktrees/platform) **[parallel safe]**: P10-01..P10-05.
  Platform features from the Android 17 research (Surface.setFrameRate, thermal adaptation, display cutout,
  back handling audit, exit diagnostics).
- **ADPF track** (`par/adpf`, /home/rava/vibeplayer-worktrees/adpf) **[parallel safe]**: P10-06. Touches
  player/.../PlayerEngine.kt, PlayerState.kt, the new AdpfHintPolicy.kt (+ test), app/.../playback/PlaybackService.kt,
  the new playback/PerformanceHintController.kt, data/prefs/AppSettings.kt, ui/settings/SettingsScreen.kt,
  ui/player/DebugOverlay.kt, ARCHITECTURE.md, docs/ROADMAP.md, TASKS.md and its PROGRESS.md row. No phone.
- **Background-audio track** (`par/bgaudio`, /home/rava/vibeplayer-worktrees/bgaudio) **[parallel safe]**: P10-10.
  Touches playback/PlaybackService.kt, PlaybackLifecyclePolicy.kt, VibePlayerAdapter.kt, their tests, docs/BG_AUDIO.md,
  TASKS.md and its PROGRESS.md row. No phone.
- **HDR output track** (`par/hdr`, /home/rava/vibeplayer-worktrees/hdr) **[parallel safe]**: P10-09. Touches
  player/.../HdrOutputPolicy.kt (+ test), PlayerEngine.kt, PlayerState.kt, OperatingRate.kt (ClipInfo),
  app/.../playback/VideoFormatDetector.kt, PlaybackService.kt, data/prefs/AppSettings.kt,
  ui/settings/SettingsScreen.kt, ui/player/PlayerActivity.kt, DebugOverlay.kt, ARCHITECTURE.md, TASKS.md and its
  PROGRESS.md row. No phone.
- **Profiling & HDR track** (`par/prof`, /home/rava/vibeplayer-worktrees/prof) **[parallel safe]**: P10-07, P10-08.
  ProfilingManager triggers (API 37) and HDR output spike research. Touches app/src/main/java/com/vibeplayer/profiling/*,
  app/src/debug/*, data/prefs/AppSettings.kt, ui/settings/SettingsScreen.kt, VibePlayerApp.kt, docs/HDR.md, TASKS.md and PROGRESS.md. No phone.


## P0 Native build and first playback

**P0-01 Toolchain and build JDK** — Record host tool versions. Locate Android Studio and point Gradle
at its bundled JetBrains Runtime (`org.gradle.java.home` in the user-level gradle.properties, not in
the repo). *Files*: PROGRESS.md (Versions). *Accept*: JBR path and version recorded; if Android Studio
is not installed, BLOCKERS entry asking the user to install it.

**P0-02 Device check and clip mapping** — Confirm the device over adb and record facts. The user's
clips in `/sdcard/Movies/vibeplayer-test/` keep their own file names: probe each one (codec, bit depth,
resolution, audio and subtitle tracks) and replace the file column of SPEC.md's test clip table with
the real names. *Files*: ARCHITECTURE.md (device facts), SPEC.md (test clips). *Accept*: `adb devices`
shows redwood; SDK level, Vulkan and GLES versions recorded; every clip mapped; purposes with no
matching clip listed in a BLOCKERS entry (non-blocking: continue with the next task).

**P0-03 Fetch mpv-android and bump native versions** — `native/fetch.sh` clones mpv-android at a
pinned commit. Look up the latest stable releases of mpv, FFmpeg, dav1d, libass, libplacebo, freetype,
harfbuzz, fribidi and patch the buildscripts' version pins to them. *Files*: native/fetch.sh,
native/patches/*, .gitignore, PROGRESS.md (Versions). *Accept*: fresh run reproduces the same tree;
every native version recorded with its source; no alpha/beta/RC/nightly.

**P0-04 Download SDK, NDK, deps** — Run the buildscripts' download step; confirm what it fetches.
*Files*: native/build.sh (download stage), ARCHITECTURE.md. *Accept*: SDK, NDK and all dependency
sources present at the recorded versions; latest stable NDK and CMake recorded; the "candidate" note in Native build replaced by facts.

**P0-05 FFmpeg trim** — Patch the FFmpeg configure flags per SPEC (disable programs, doc, encoders,
muxers, devices, avdevice; libdav1d on; decoders/demuxers stay broad). Confirm mpv builds without
avdevice. *Files*: native/patches/*. *Accept*: patch applies cleanly on a fresh fetch; FFmpeg
configure output shows no encoders/muxers and libdav1d enabled.

**P0-06 Build native for arm64** — `native/build.sh` builds everything arm64-only at `-O2` and copies
the `.so` files to `player/src/main/jniLibs/arm64-v8a/`. *Files*: native/build.sh, AGENT_RULES.md
(commands). *Accept*: `libmpv.so` is aarch64 (`readelf -h`); no libavdevice; a second run is a fast
no-op; build time noted; any fallback to a previous stable version noted in PROGRESS.md.

**P0-07 Gradle skeleton** — Look up and record latest stable AGP, Gradle, Kotlin, Compose BOM and
AndroidX versions, then create `:app` and `:player` with a version catalog, Compose,
`abiFilters arm64-v8a`, compileSdk/targetSdk = latest stable API, minSdk = device SDK, empty
MainActivity. *Files*: settings/build gradle files, gradle/libs.versions.toml, app/, player/,
PROGRESS.md (Versions). *Accept*: `./gradlew :app:assembleDebug` succeeds on the JBR; app installs and
shows a blank Compose screen; versions recorded.

**P0-08 JNI bridge minimal** — `mpv_jni.c` + `MpvNative`: create, setOptionString, initialize,
command, destroy; JavaVM handed to FFmpeg; mpv log to logcat tag `mpv`. *Files*: player/src/main/cpp/*,
player/.../MpvNative.kt. *Accept*: on launch logcat shows the mpv version string; no crash on exit.

**P0-09 Verify mpv options and codecs** — Dump `vo`, `hwdec`, `gpu-context`, `gpu-api`, `ao` help and
the decoder/demuxer lists from the built libmpv. *Files*: ARCHITECTURE.md (Confirmed mpv options,
Playback modes). *Accept*: confirmed option table written; every codec/demuxer in SPEC's minimum list
is present; any gap becomes a BLOCKERS entry.

**P0-10 Play one file** — MainActivity with a SurfaceView plays `h264_1080p.mp4` (storage permission
requested). *Files*: app/.../MainActivity.kt, manifest. *Accept*: video and audio play to the end;
`ao` is audiotrack in the log.

## P1 Player core

_Reviewer notes on P1-01/P1-02 (commits 1f6cf15, 749ce1a). Fix in the task named:_
- _P1-04: `time-pos` is observed as DOUBLE and logged on every change, i.e. a JNI call, a boxed Double
  and a logcat line per video frame. Remove the per-update logs (pause/duration/position/eof). Forward
  `time-pos` from C only when it moved by 100 ms or more, and `observeProperty`/unobserve it with
  controls visibility (ARCHITECTURE.md: no position updates while controls are hidden). Add
  `unobserveProperty` to the bridge._
- _P1-06: the option table is hard-coded in `PlayerEngine.initHandle()`; move it to `PlaybackMode`._
- _P1-07: `fallback` is set whenever `hwdec-current` is `no`, which is also true before any file is
  loaded and for AV1 (software by design). Report fallback only when a file is playing, its video codec
  is in `hwdec-codecs`, and `hwdec-current` is `no`._

_**Reviewer finding 2026-10-12, fix before anything else: the player shows a BLACK SCREEN with audio**
(the user saw it; `tools/check_video.py` confirms 0% non-black). Log: `[vo/gpu] Failed initializing any
suitable GPU context!` then `Error opening/initializing the selected video_out (--vo) device.` at file
load, before `Surface attached`. Cause: the handle starts with `vo=gpu` and the file is loaded before
the surface exists, so vo init fails and mpv drops the video track; the later attach never brings it
back. Required behaviour: initialise with `vo=null` and `force-window=no`; the vo for the mode is set
only in attach (after `wid`), and attach must also restore video if it was dropped (`vid=auto` unless
the user chose none). Loading before or after the surface exists must both end with a picture. Every
earlier "verified, no black screen" note was log-based and is void: re-verify P1-03 with
`tools/check_video.py` (see AGENT_RULES.md, "Checking video on the device") after start, after 5
rotations and after home/return._

_Reviewer notes on P1-03 (commit 97054a8). Fix first in P1-04, before the player screen work:_
- _`PlayerEngine.detachSurface()` only posts to the command thread, so `surfaceDestroyed` returns
  while mpv may still be drawing; Android destroys the Surface as soon as that callback returns.
  Make detach block the caller until the native detach has finished (run it on the command thread and
  wait, with a timeout of about 2 s and a log line if it expires). This is the one permitted blocking
  call on the main thread. Order attach/detach/setSurfaceSize strictly: a detach must never be
  overtaken by a queued attach of the old surface._
- _`usleep(20000)` in `attachSurface`/`detachSurface` is a guess. Replace it with a real wait: after
  setting `vo=null`, poll `current-vo` (or `vo-configured`) until it is empty, bounded to 500 ms._
- _Re-verify on the device: 20 rotations and 20 home/return cycles and screen off/on during playback,
  logcat free of EGL/`BufferQueue has been abandoned` errors._

**P1-01 Event thread and state** — Native event loop, `observeProperty`, `PlayerState`, separate
position flow. *Files*: mpv_jni.c, PlayerEngine.kt, PlayerState.kt. *Accept*: logcat shows pause,
duration and position changes arriving as flow updates.

**P1-02 PlayerEngine API** — `load`, `play`, `pause`, `seekTo`, `release` on a single command thread.
*Files*: PlayerEngine.kt. *Accept*: no mpv call on main (StrictMode or thread assert); load/seek/release
100 times in a loop without crash or leak.

**P1-03 PlayerActivity and surface lifecycle** — Move playback out of MainActivity into
`ui.player.PlayerActivity` (ARCHITECTURE.md, Activities); MainActivity keeps only a trivial launcher
until the browser branch is merged. Implement the attach/detach sequence from ARCHITECTURE.md
(Surface handling). Survive rotate, home and return, screen off and on. *Files*: PlayerActivity.kt,
PlayerEngine.kt, mpv_jni.c, ui/player/VideoSurface.kt, manifest. *Accept*: 10 rotations and 10
home/return cycles, playback continues, no crash, no black screen, no native crash in logcat.

**P1-04 Player screen** — Compose controls over the surface: play/pause, time labels, seek bar, title,
back; auto-hide after 3 s; immersive fullscreen; keep screen on. *Files*: ui/player/*.
*Accept*: controls work and hide; system bars hidden during playback.

**P1-05 Scrubbing** — Fast keyframe seeks while dragging, exact seek on release; position label
follows the thumb. *Files*: ui/player/SeekBar.kt, PlayerEngine.kt. *Accept*: dragging across a 4K
file stays responsive; released position is exact within 1 s.

**P1-06 Efficient mode candidates** — Implement both efficient paths from ARCHITECTURE.md behind a
debug switch; play `h264_1080p.mp4` 5 minutes on each and record power and drops. *Files*:
PlaybackMode.kt, docs/BENCHMARK.md. *Accept*: `hwdec-current` is a mediacodec variant for the H.264,
HEVC and VP9 clips on each working path; numbers recorded. Path B is the default.

**P1-07 Software fallback and dav1d threads** — Detect and expose fallback; confirm AV1 uses dav1d on
all cores. *Files*: PlayerEngine.kt, PlayerState.kt. *Accept*: `av1_1080p.mkv` plays with
`hwdec-current=no`; `top -H` shows 8 busy decoder threads on `av1_4k.mkv`; forcing a hwdec failure
still plays.

**P1-08 Debug overlay** — Toggle (long-press title) showing vo, hwdec-current, mode, resolution, fps,
both drop counters. Stats flow observed only while open. *Files*: ui/player/DebugOverlay.kt.
*Accept*: values update live; closed overlay causes no stats updates in logcat.

**P1-09 Open-with intent** — Handle `ACTION_VIEW` for `video/*` (file and content URIs); orientation
follows video aspect. *Files*: manifest, PlayerActivity.kt, ui/player/*. *Accept*: the "Play a test
clip" command in AGENT_RULES.md works (targets PlayerActivity); opening from a file manager works.

**P1-10 ASS subtitles on both efficient paths** — Check styled ASS (embedded fonts) and software
fallback on both efficient paths; record results next to the P1-06 numbers. Path B stays the default
(ARCHITECTURE.md); do not block. *Files*: docs/BENCHMARK.md, ARCHITECTURE.md. *Accept*: per-path result
for the Bocchi clip (fonts, positions, karaoke) recorded; path B renders it correctly.

## P2 Browser and thumbnails

**P2-01 MediaStore repository** — `READ_MEDIA_VIDEO` permission flow; query videos; group by bucket.
*Files*: data/media/*. *Accept*: logcat lists folders and counts matching the device gallery.

**P2-02 Folder list screen** — Folders with name, video count. *Files*: ui/browser/FolderList.kt.
*Accept*: all video folders shown, including `vibeplayer-test`.

**P2-03 Video list screen** — Videos in a folder with title, duration, size, resolution; tap plays.
*Files*: ui/browser/VideoList.kt. *Accept*: tap opens the player; back returns to the list.

**P2-04 Navigation and refresh** — Nav graph (folders → videos → player); ContentObserver refresh;
sort by name/date/size (saved in DataStore). *Files*: ui/Nav.kt, data/prefs/*. *Accept*: a file
pushed with adb appears without restart; sort order survives restart.

**P2-05 Thumbnail generator** — Background extraction (retriever first, mpv `screenshot-raw`
fallback), max 2 parallel, cancelled when scrolled away. *Files*: data/thumbs/ThumbnailGenerator.kt.
*Accept*: thumbnails for all 7 clips including AV1; scrolling stays smooth while generating.

**P2-06 Thumbnail cache** — Disk cache keyed by path+size+mtime, memory LRU, shown in both lists.
*Files*: data/thumbs/ThumbnailCache.kt, ui/browser/*. *Accept*: second launch shows thumbnails
instantly with no extraction in logcat; replacing a file regenerates its thumbnail.

**P2-07 Launch player from browser** — onPlayVideo starts an explicit ACTION_VIEW intent (file Uri,
type video/*) for class name "com.vibeplayer.ui.player.PlayerActivity" via setClassName; catch exception
and show Toast if missing. *Files*: ui/browser/*. *Accept*: log shows the intent being fired with the right Uri.

**P2-08 Thumbnail robustness** — Negative cache with marker file (version constant); investigate
MediaMetadataRetriever failures on hevc10_4k.mp4 and AV1 clips; non-blocking sends in ContentObserver;
decode disk-cache bitmaps at display size. *Files*: data/thumbs/*, data/media/MediaRepository.kt.
*Accept*: second launch does no extraction attempts at all (logcat); list scroll stays smooth.

**P2-09 Settings screen scaffold** — ui/settings/SettingsScreen reachable from a gear icon in browser
top bar; DataStore-backed preferences for playback mode, renderer, gestures, skip seconds, background audio,
shader preset; exposed as AppSettings Flow. *Files*: ui/settings/*, data/prefs/*. *Accept*: values survive app restart.

**P2-10 Thumbnails for every video (software fallback)** — **User request (2026-10-12): low priority,
but required. Do after P5, before P7.** `MediaMetadataRetriever` returns nothing for AV1 10-bit, 4K AV1
and 10-bit HEVC on this phone, so those files show a placeholder. Replace the placeholder
`MpvFallbackFrameExtractor` with a real one: a second mpv handle (never the playback handle) with
`vo=null`, `ao=null`, `aid=no`, `sid=no`, `hwdec=no`, `pause=yes`, `start=10%` (not a black first
frame), `vd-lavc-threads=2`, `vd-lavc-skiploopfilter=all`, `vd-lavc-fast=yes`, `hr-seek=no`; load the
file, wait for the first frame, grab it with `screenshot-raw` scaled to the thumbnail size
(`vf=scale=320:-2` or equivalent), convert BGR0 to a `Bitmap`, destroy the handle. Add the JNI call
needed to return the `screenshot-raw` node (width, height, stride, byte array). One extraction at a
time on the thumbnail worker, cancellable, with a 10 s timeout that writes the negative-cache marker;
bump `NEGATIVE_CACHE_VERSION` so files that failed before are retried. Must not run while a video is
playing in the player (pause the queue), and must not make scrolling the list janky.
*Files*: mpv_jni.c, MpvNative.kt, a small ThumbnailEngine in :player, data/thumbs/*.
*Accept*: every clip in the test folder shows a real picture (screenshot of the list, no placeholders),
including `av1_4k.mp4`, `hevc10_4k.mp4`, Bocchi, Clevatess and Bad Girl; time per software thumbnail
logged under `VP-Perf`; `dumpsys gfxinfo` shows no jank spike while they generate; no leaked handles
after 50 generations.

**P2-11 Storage access scoping** — Restrict app storage access to video files only. Remove
`MANAGE_EXTERNAL_STORAGE` (all-files access) from the manifest and any permission checking/requesting
code; retain `READ_MEDIA_VIDEO` and `READ_EXTERNAL_STORAGE` (maxSdkVersion 32). Verify that the file
browser and playlist only list video files (no audio or image files). Auto-loading external subtitle
files (`.srt`/`.ass` next to a video, P4-04) relies on mpv's `sub-auto=fuzzy` which cannot read non-media
files in arbitrary shared directories on Android 13+ without all-files access; record this limitation
where applicable.
*Files*: app/src/main/AndroidManifest.xml, PROGRESS.md, TASKS.md.
*Accept*: builds without `MANAGE_EXTERNAL_STORAGE`, browser lists only videos, unit tests pass.

## P3 Gestures

**P3-01 Gesture layer** — One `pointerInput` layer with zones (left half, right half, horizontal),
direction lock after slop; single tap toggles controls. *Files*: ui/player/Gestures.kt.
*Accept*: logcat shows the correct gesture type for each motion; controls still clickable.

**P3-02 Brightness** — Left vertical swipe sets window brightness, with indicator. *Accept*: full
swipe covers min to max; resets on leaving the player. *Files*: ui/player/Gestures.kt, Indicators.kt.

**P3-03 Volume** — Right vertical swipe sets media volume, with indicator. *Files*: same.
*Accept*: tracks hardware volume keys both ways.

**P3-04 Swipe seek** — Horizontal swipe seeks with a "+00:15 / 12:34" overlay; applied on release
with keyframe preview during the drag. *Files*: same. *Accept*: works paused and playing.

**P3-05 Double tap skip** — Double tap left/right skips 10 s with ripple and accumulating "+20 s".
*Files*: same. *Accept*: repeated taps accumulate; a single tap is not delayed noticeably.

**P3-06 Pinch zoom** — Pinch sets `video-zoom`, two-finger drag pans; double pinch-out or button
resets. *Files*: Gestures.kt, PlayerEngine.kt. *Accept*: smooth zoom on 4K; reset restores fit.

**P3-07 Lock** — Lock button disables all gestures and controls except unlock. *Files*: ui/player/*.
*Accept*: locked screen ignores taps, swipes and back; unlock restores.

**P3-08 Haptics** — Haptic tick on skip, on swipe-seek steps and at seek bar ends. *Files*: same.
*Accept*: felt on device; none while locked.

**P3-09 Hold for fast playback** — **User request (2026-10-14).** Press and hold on the right half
of the video: playback runs at the "hold speed" while the finger stays down and returns to the file's
own speed on release (YouTube / MX Player style). Setting "Hold speed" in the gestures section
(1.5x, 2x default, 3x, 4x). While held: a small pill at the top centre ("2x" with a fast-forward
icon), one haptic tick on start, pitch correction stays on, audio keeps playing. Does not persist
as the file's speed, does not count as a speed change for P4-07, is ignored while locked, in the
mini player and while a sheet is open. Must not break the other gestures: a hold that turns into a
vertical drag stays a volume swipe (decide by slop before the long-press timeout), a horizontal drag
stays a swipe seek, single and double tap unchanged, and the hold does not show the controls.
*Files*: ui/player/Gestures.kt, Indicators.kt, PlayerEngine.kt (a temporary speed override that
does not touch the saved speed), data/prefs/AppSettings.kt, ui/settings/SettingsScreen.kt.
*Accept*: on the device, `adb shell input swipe x y x y 3000` (a 3 s hold at one point on the right
half) shows the pill, `speed` reads the hold speed during the hold and the file's speed after;
time-pos advances about twice as fast during a 2x hold; a vertical swipe on the right still changes
volume; setting the hold speed to 3x takes effect; nothing is persisted for the file.

## P4 Tracks and per-file memory

**P4-01 Room setup** — Database, `FileSettings` entity and DAO per ARCHITECTURE. *Files*: data/db/*.
*Accept*: insert/read round trip logged on device; schema exported.

_**Reviewer findings on P3 and P4-02..05 (2026-10-12), fix first, commit as `P4-02 fix: ...`:**_
- _**Stale position.** `time-pos` is unobserved while the controls are hidden, but
  `PlayerViewModel.saveCurrentPosition()`, swipe seek and double-tap skip all read
  `playerEngine.position.value`. With controls hidden (the normal case) resume saves the position from
  the last time the controls were visible, and swipe seek starts from it. Fix: add
  `suspend fun currentPositionMs(): Long` to `PlayerEngine` that reads `time-pos` on the command thread;
  use it for saving. Make swipe seek and double-tap skip use relative seeks (`seek <delta> relative`),
  with the overlay's base position taken from `currentPositionMs()` at gesture start. Verify: play with
  controls hidden for 40 s, press back, reopen: it must resume within 10 s of where it stopped; a
  swipe seek with hidden controls must land at old position + delta._
- _**Whole player recomposes on every tick.** `PlayerActivity` collects `playerEngine.position` at the
  root of `setContent` and passes `positionMs` down. Pass the `StateFlow` (or a lambda) instead and
  collect it only inside the seek bar and time labels._
- _`saveCurrentPosition(forceSync = true)` in `onCleared` uses `runBlocking` on the main thread: also
  save in `onStop` asynchronously so `onCleared` rarely has anything left to write; keep the blocking
  save bounded (timeout 500 ms)._

_Reviewer notes from the P1 review (2026-10-12):_
- _P4-02: restore the position with the `start=<seconds>` per-file option of `loadfile`, not with a
  `seek` sent right after `loadfile` (the file is not loaded yet, so that seek is lost).
  `PlayerEngine.reconfigure()` has the same bug: fix it there too._
- _P6-02: keep `Renderer.VULKAN`. Offer it when a one-time runtime probe succeeds (create the Vulkan
  context once at first use and cache the result keyed by `Build.FINGERPRINT` + the Vulkan driver
  version; **not** `FEATURE_VULKAN_HARDWARE_VERSION`, which still reports 1.1 on this phone although
  the driver is 1.3) and the loaded libmpv lists `vulkan` in its `gpu-api` choices. If Vulkan init
  fails at playback time, fall back to GLES automatically with a log line and a note in the debug
  overlay._
- _P7: `libdav1d: Error parsing OBU data` is logged once at the start of every AV1 file; find out
  whether it is harmless (extradata probe) or costs start time._

**P4-02 Resume position** — Save on pause, every 10 s and on exit; restore on open; restart from 0 if
within the last 5%. *Files*: PlayerViewModel.kt, data/db/*. *Accept*: force-stop mid-file, reopen,
resumes within 10 s.

**P4-03 Audio track picker** — Sheet listing audio tracks (language, codec, channels).
*Files*: ui/player/TrackSheet.kt, PlayerState.kt. *Accept*: switching on `multi_track.mkv` changes
audio; AC3/EAC3/DTS track plays.

**P4-04 Subtitle picker** — Subtitle tracks plus Off; auto-load external subs next to the file.
*Files*: same. *Accept*: ASS, SRT and PGS tracks render; Off hides them.

**P4-05 Speed** — Speed control 0.25x to 4x with pitch correction. *Files*: ui/player/SpeedSheet.kt.
*Accept*: audio stays in sync at 2x.

**P4-06 Aspect ratio** — Cycle fit, crop, stretch, 16:9, 4:3 with a toast-style label.
*Files*: ui/player/*, PlayerEngine.kt. *Accept*: each mode visibly correct on a 4:3 and a 21:9 source.

**P4-07 Persist per-file choices** — **User request (2026-10-12): when a file is resumed, the
selected audio track and subtitle track (or subtitles off) must come back.** Save audio track,
subtitle track/off, speed and aspect whenever they change and on exit; restore them when the file is
opened, before or together with the first frame (pass `aid`/`sid`/`speed` as per-file `loadfile`
options next to `start`, not as late property sets). Match tracks by id and fall back to language +
title if the id no longer exists. *Files*: PlayerViewModel.kt, PlayerEngine.kt, data/db/*.
*Accept*: on `multi_track.mkv` and the Case Closed clip pick a non-default audio and subtitle track,
exit, force-stop, reopen: both are selected again (check `aid`/`sid` and the picker sheet screenshot);
another file is unaffected.

**P4-10 Default languages and per-folder track memory** — **User request (2026-10-12).** Do right
after P4-07; it extends the same code.
- Settings (DataStore, shown in the settings screen under "Languages"): preferred audio languages
  (ordered list, default `en`), preferred subtitle languages (default `en`), and subtitle behaviour
  when the audio is in a preferred language: `Forced / Signs & Songs only` (default), `Full subtitles`,
  `Off`. When the audio is not in a preferred language: full subtitles in the preferred subtitle
  language.
- Track choice when a file opens, first match wins:
  1. the per-file choice saved by P4-07;
  2. the folder choice (below);
  3. the language defaults from settings;
  4. mpv's default.
- A track counts as "Forced / Signs & Songs" if mpv marks it forced (`track-list/N/forced`) or its
  title matches, case-insensitive, `sign`, `song`, `forced`, `s&s`. A full-dialogue track is one that
  is not. Language codes: treat 2- and 3-letter forms as equal (`en`/`eng`, `ja`/`jpn`/`jp`).
- Folder memory: when the user picks an audio or subtitle track by hand, store for the file's parent
  folder the choice as (language, title, forced/signs kind, or "off"), not as a track id. Other files
  in that folder that have no per-file choice select the best matching track: same language and title,
  else same language and kind, else fall through to rule 3. New Room table `FolderSettings(folderPath,
  audioLang, audioTitle, subLang, subTitle, subKind, subEnabled, updatedAt)` with a proper migration
  (schema v2 exported; existing history must survive).
- Selection logic lives in a pure Kotlin class (`player` or `data` module, no Android types) with unit
  tests for: English audio + signs track present, Japanese-only audio, folder choice overriding the
  defaults, file choice overriding the folder, track missing in the next file.
- Apply the choice as the file loads (per-file `loadfile` options when the ids are known from the
  folder/file record, otherwise right at `file-loaded` before the first subtitle shows).
*Files*: data/db/*, data/prefs/AppSettings.kt, ui/settings/*, PlayerViewModel.kt, a new TrackSelector.kt
and its test. *Accept*: unit tests pass; on the Case Closed clip (eng + jpn audio, 2 ASS tracks) with
defaults, English audio is selected and the signs/songs subtitle if one exists, else none; switching to
Japanese audio + full subtitles on one file in a folder makes another file in that folder open the
same way (use copies of a test clip in a second folder if needed); the picker sheet screenshot shows
the selected rows.

**P4-11 Review fixes (correctness)** — Fix the correctness defects from `docs/REVIEW_UI_2026-10-12.md`.
Confirm each one in the code first (the review was by reading only), then fix:
item 1 (volume indicator pops up on every recomposition), item 3 (gesture layer uses stale zoom /
brightness / volume / duration state: zoom snaps back after reset, swipe seek clamps to the old file's
duration), item 4 (`RejectedExecutionException` after `release()`: crash when leaving the player with
the debug overlay open), item 5 (blocking save on the main thread in `onStop`/`onCleared`), item 6
(single tap delayed 200 ms; double-tap window mismatch), item 13 (resume and folder keys for
`content://` files are built from a file-descriptor number), item 14 (`time-pos` observed twice /
left on in the mini player), item 16 (two quick opens can load the wrong file or save under the wrong
key), and the three "unverified" notes in item 20 if they turn out to be real.
*Files*: ui/player/*, PlayerViewModel.kt, PlayerEngine.kt. *Accept*: for each item a line in the
PROGRESS.md note saying "fixed", "not a bug because ..." or "could not reproduce"; on the device:
zoom, reset, zoom again keeps working; swipe seek on a second file opened from the mini player uses
the new duration; leaving the player with the debug overlay open does not crash (20 times); a
`content://` video resumes after reopen; mini player and all gestures still pass their checks.

**P4-12 Auto-play next file in the folder** — **User request (2026-10-12, important). Core done by the
reviewer.** When a file ends, the next video file of the same folder (natural name order) starts from
the beginning; setting "Auto-play Next" (default on). `FolderPlaylist.kt`, `PlayerViewModel.onPlaybackEnded`
and `skipToNeighbour(forward)` exist. Remaining for an agent: previous/next buttons in the controls
calling `skipToNeighbour`; the title in the controls and the mini player aspect must follow the new
file; a short "Next: <name>" hint in the last seconds is optional. *Accept*: on the device a short
clip ends and the next file plays with picture (also inside the mini player and with the screen
locked controls); the last file in a folder just stops; with the setting off nothing advances;
next/previous buttons work; folder track memory (P4-10) applies to the auto-played file.

**P4-13 Subtitle and audio sync, subtitle style** — MX Player parity (reviewer addition 2026-10-14,
the user asked for more work). In the player: subtitle delay and audio delay in 50 ms steps (a small
sheet with -/+ buttons and reset, mpv `sub-delay` / `audio-delay`), saved per file with the other
per-file choices (Room migration), subtitle size (`sub-scale`) and vertical position (`sub-pos`)
as global settings, and "override ASS style" off by default (styled anime subtitles must keep their
look; when on, `sub-ass-override=force` with the chosen size). *Files*: ui/player/*, PlayerEngine.kt,
data/db/*, data/prefs/*, ui/settings/*. *Accept*: a delay change visibly moves subtitles on the
device, is restored after reopen, another file is unaffected; size/position change SRT subtitles;
Bocchi's styled ASS is unchanged with override off.

**P4-14 Load subtitle file via SAF** — "Load subtitle file" through the Storage Access Framework.
Since P2-11 the app only has READ_MEDIA_VIDEO, so .srt/.ass/.ssa/.vtt/.sub files next to a video are no longer auto-loaded.
Add a "Load subtitle file…" row at the top of the subtitle sheet that opens ACTION_OPEN_DOCUMENT (any file type; text/*
and subtitle types preferred). On result: take a persistable read permission, open the URI as a file descriptor on IO
and pass it to mpv with `sub-add` using `fdclose://<fd>` (mpv owns and closes the fd) with the display name as the title,
select it, and remember it per file in Room (store the content URI string; new column + MIGRATION_4_5, exported schema 5.json;
existing history must survive) so reopening the video re-adds it automatically (if the permission is gone, skip quietly and log).
P4-13 sync and style settings must apply to it. No mpv call on the main thread; engine commands through PlayerEngine/PlaybackService.
*Files*: ui/player/*, PlayerEngine.kt, data/db/*, playback/PlaybackService.kt.
*Accept*: external subtitle file (.srt/.ass) loaded via SAF sheet row appears with display name in picker sheet and renders; sync/style settings apply; reopening video re-adds it automatically; revoked permission skips quietly without crash; existing history survives.

**P4-08 History in browser** — Progress bar on thumbnails, "Continue watching" row.
*Files*: ui/browser/*. *Accept*: partially watched clips show progress; row order = most recent first.

**P4-09 Name, icon and version** — App label "Vibe Player" (launcher, recents, settings title, browser
top bar). Launcher icon from `branding/icon.svg` (512 px artwork with its own rounded background):
build an adaptive icon (`mipmap-anydpi-v26/ic_launcher.xml` with foreground and background layers, the
play mark inside the 66% safe zone, plus a monochrome layer for themed icons) and legacy PNG mipmaps;
use it for `android:icon` and `android:roundIcon`. `rootProject.name = "VibePlayer"`. Version scheme:
`versionName` = `0.<highest finished phase>.<patch>` (now `0.4.0`; `1.0.0` when P9 is done),
`versionCode` increases by 1 with every versionName change; show "Vibe Player 0.4.0" in the settings
screen from `BuildConfig`. Keep `applicationId` and package `com.vibeplayer`. *Files*: app/build.gradle.kts,
settings.gradle.kts, res/mipmap-*, res/values/strings.xml, manifest, ui/settings/*. *Accept*: screenshot
of the launcher shows the new icon and the name "Vibe Player"; settings shows the version.

**P4-15 Chapters** (user request 2026-10-17: "some mkv files have chapters") — Show and use the chapters
mpv reads from the file (MKV, MP4).
- Engine: after file load (and on mpv `chapter-list` change), read `chapter-list/count` and
  `chapter-list/N/title`, `chapter-list/N/time` with the existing getProperty calls (same pattern as the
  track-list reader, off the main thread) into `PlayerState.chapters: List<Chapter(index, title, startMs)>`
  (title may be empty: show "Chapter N"). Observe `chapter` (INT64) into `PlayerState.currentChapter`
  (-1 before the first chapter). Commands through PlayerEngine: `seekToChapter(index)` (set `chapter`),
  `nextChapter()` / `previousChapter()` (`add chapter 1` / `add chapter -1`; mpv's previous goes to the
  start of the current chapter first). Empty list and -1 when the file has none; reset on each new file.
- Seek bar: small tick marks at each chapter start (not at 0), drawn in the existing SeekBar canvas,
  without extra recomposition per position update (ticks depend only on chapters + duration).
  While scrubbing, the time label also shows the chapter title under the thumb.
- Controls: a "Chapters" button (only visible when the file has 2+ chapters) opens a bottom sheet like
  TrackSheet: list of chapters with title and start time, the current one highlighted; tapping seeks there
  and closes the sheet. Current chapter title shown small next to the file title in the top bar.
- No new gestures; double-tap and swipe seeking are unchanged. Back closes the sheet (predictive back as
  the other sheets). No mpv call on the main thread.
- Tests: unit test for the chapter parsing/mapping (empty titles, unsorted or zero-length entries kept in
  mpv order, count 0).
*Files*: PlayerEngine.kt, PlayerState.kt, ui/player/SeekBar.kt, PlayerControls.kt, a new ChapterSheet.kt,
PlayerViewModel.kt. *Accept*: on the device, an MKV with chapters (make one with ffmpeg + an ffmetadata
chapter file if none exists; remove it afterwards) shows ticks on the seek bar, the Chapters sheet lists
all chapters with titles, tapping one seeks to its start (logged time-pos within 1 s), the top bar shows
the current chapter, and a file without chapters shows no button and no ticks; unit tests pass;
RecompositionTracker shows SeekControls no worse than P7-03 (about 1 per second while playing).

## P5 PiP and background

**P5-01 PlaybackService** — Move engine ownership into a foreground service; ViewModel binds to it.
*Files*: playback/PlaybackService.kt, PlayerViewModel.kt, manifest. *Accept*: all P1 to P4 behaviour
unchanged; rotation does not restart playback.

**P5-02 MediaSession and notification** — Session with metadata, play/pause/seek/skip actions.
*Files*: playback/*. *Accept*: notification and lock screen controls work; headset button works.

**P5-03 Background audio** — Setting to continue audio when leaving the player; video output
detached while in background; audio focus and unplug (becoming noisy) handled. *Files*: playback/*.
*Accept*: audio continues with screen off; pauses on call or unplug; video returns on reopen.

**P5-04 Mini player (picture-in-picture)** — **User priority (2026-10-12): do this right after P4-07,
before P5-01; it must not depend on the service.** The user watches video in a floating mini player
while playing games and using other apps. Use Android picture-in-picture on `PlayerActivity`
(`supportsPictureInPicture`, `resizeableActivity`): it floats over games and other apps, the user can
drag it anywhere and pinch or double-tap to resize it, and the system keeps the aspect ratio.
- Enter by a mini-player button in the controls and automatically on home / app switch while playing
  (`setAutoEnterEnabled(true)`); not when paused.
- Aspect ratio = the video's display aspect (`dwidth`/`dheight`), clamped to the range Android allows
  (1:2.39 to 2.39:1); update the params when the video size or file changes. Set `sourceRectHint` to
  the video rectangle and `setSeamlessResizeEnabled(true)` so entering and resizing are smooth.
- Playback and audio continue without a restart or black frame when entering, resizing and leaving;
  `onPause` must not pause playback while in PiP; `onStop` in PiP (window dismissed) stops playback
  and saves the position.
- In PiP: all controls, gestures, indicators and sheets are hidden, only video and subtitles show.
  Remote actions: rewind 10 s, play/pause, forward 10 s (icons update with the pause state).
- Tapping the expand button returns to the full player in the same state.
*Files*: ui/player/PlayerActivity.kt, ui/player/PipHelper.kt, manifest. *Accept*: screenshots show the
mini player over the home screen and over another app with the video's aspect (test a 16:9, a 4:3 and
a vertical clip); `tools/check_video.py` is not usable for a small window, so crop the screenshot to
the PiP bounds (`dumpsys activity activities | grep -i pip` / `dumpsys window`) and show it changes
between two captures; actions work via `adb shell` broadcast or `input tap` on them; the full player
returns with playback continuing.

_Reviewer notes on P5-04 (commit 55e6192), fix in P5-05:_
- _`pipReceiver` and `volumeReceiver` are registered `RECEIVER_EXPORTED`: any app can send the
  play/pause/skip broadcasts. Register `RECEIVER_NOT_EXPORTED` and give the PiP `PendingIntent`s
  `setPackage(packageName)`._
- _`onStop` outside PiP (screen off or another app on top while the full player is playing) leaves
  playback running. Until P5-03 adds the background-audio setting, pause in `onStop` when not in PiP;
  after P5-03, pause only if background audio is off._

_Reviewer decisions after the CLAUDE-H review of par/p5 (2026-10-14), to do before the P5 device pass ends:_
- _Paused from the notification with no activity open: keep the media notification (it leaves the
  foreground, stays swipe-dismissable, play resumes from it) and stop the service only after 10
  minutes paused or when the user dismisses it; this is what MX Player and YouTube do._
- _While the surface is detached for background audio, also set `vid=no` (restore the previous `vid`
  on re-attach) so video is not decoded with the screen off; measure CPU before/after._
- _AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK: lower mpv `volume` to about 30% and restore it on gain
  instead of pausing (add a small PlayerEngine.setDuck(Boolean))._
- _Ask for POST_NOTIFICATIONS once (remember the denial); content-URI titles use the display name._

**P5-05 Lifecycle edge cases** — PiP ↔ fullscreen, PiP close, swipe from recents, opening a new file
while playing. *Files*: playback/*. *Accept*: none of these crash or leave a stale notification.

## P6 Quality mode and renderer benchmark

**P6-00 Vulkan-enabled native build** — Enable Vulkan in libplacebo and mpv (and what they need, e.g.
shaderc/glslang, Vulkan headers from the NDK) via a new patch; rebuild; probe on the device with
`gpu-api=vulkan`, `gpu-context=androidvk`, `vo=gpu-next`. *Files*: native/patches/*, native/build.sh,
ARCHITECTURE.md (Vulkan status, Confirmed mpv options). *Accept*: either a clip plays through Vulkan
(overlay/log shows the Vulkan context), or the exact failure (e.g. device Vulkan 1.1 below the required
version) is recorded in ARCHITECTURE.md and a non-blocking BLOCKERS entry, and P6-02/P6-04/P6-05 are
re-scoped to `gpu-next` vs `gpu` on GLES. GLES playback must still work after the rebuild.

**P6-00b Vulkan re-probe on the 1.3 driver** — The phone now reports Vulkan 1.3.295 (ARCHITECTURE.md,
"Vulkan status update"). Build `VULKAN=1 native/build.sh` (in a worktree with its own
`native/mpv-android`: the build wipes the shared prefix), probe `vo=gpu-next`, `gpu-api=vulkan`,
`gpu-context=androidvk` with `hwdec=mediacodec-copy` and with software AV1, and also `vo=gpu` with
Vulkan. *Accept*: a clip plays through Vulkan with a visible picture (`tools/check_video.py`) and the
log shows the Vulkan context and device; or the exact failure is recorded. If it works, the Vulkan
build becomes the default libraries in `player/src/main/jniLibs` (default variant = with Vulkan), the
P6 tasks compare Vulkan vs GLES as SPEC.md originally says, and the renderer setting offers both.

**P6-07 Best configuration per format, chosen before opening** — **User decision (2026-10-14).** The app
targets one phone, one OS, one GPU, so it does not guess at runtime: before `loadfile` it identifies
the video format and picks the configuration measured as best for that format on this phone, from a
table in the player module. Identify the format cheaply before the engine loads the file (Android
`MediaExtractor` track MIME + profile/bit depth, or a header read; must cost well under 50 ms and run
off the main thread, in parallel with engine init: see P7-02). Initial table from the measurements we
have (docs/BENCHMARK.md, BLOCKERS.md B-08), to be refined by the P6 benchmark:

| Format | Decode | Renderer | Why (measured) |
|---|---|---|---|
| H.264 8-bit | MediaCodec copy-back (`mediacodec-copy`) | Vulkan if available, else OpenGL ES | zero-copy stalled 12/40 and 5/60 opens; copy-back 0/80 on GLES, 5/80 on Vulkan |
| H.264 10-bit (Hi10P) | software | Vulkan, else OpenGL ES | no hardware decoder on the 778G |
| HEVC 8/10-bit | MediaCodec zero-copy (efficient) | OpenGL ES | 0/20 stalls zero-copy; lowest power path |
| VP9 | MediaCodec zero-copy (efficient) | OpenGL ES | 0/20 stalls |
| AV1 (any) | dav1d software, all cores | Vulkan `vo=gpu`, else OpenGL ES | fewest drops in the 4K test (359 vs 517/565) |
| other | software | OpenGL ES | safe default |

Quality mode overrides the renderer column with gpu-next on Vulkan (else GLES). "Vulkan if available"
= libmpv has `vulkan` in `gpu-api` and the device's Vulkan driver started once on this driver build
(cached per Build.FINGERPRINT + vulkan.adreno.so mtime; never the 1.1 feature flag).
The fallback chain stays only as a safety net for when the driver changes or a file misbehaves:
Vulkan -> OpenGL ES -> software, at the same position, one short message, VULKAN-FAIL log lines, and a
failure for a format on this driver build is remembered so the table entry is skipped next time.
Applies everywhere: every open path (player, mini player, auto-play next, previous/next,
notification/MediaSession, re-attach after background audio, reconfigure on mode switch, the benchmark
runner default) and the docs (ARCHITECTURE.md, README.md, docs/HARDWARE.md, docs/ROADMAP.md).
Settings: Renderer = Auto (the table; default) / Vulkan / OpenGL ES; old default users move to Auto.
The debug overlay shows the chosen row and the reason. *Accept*: on the phone each test clip opens
with its table configuration (overlay + log), first frame time is not worse than before (VP-Perf),
forced Vulkan failure lands on GLES, forced GLES failure on software; unit tests for the table lookup,
format detection parsing and the chain.

_User goal for choosing configurations (2026-10-14): smoothest playback first, then lowest battery,
then lowest CPU. Per format, whichever of OpenGL ES or Vulkan measures better on those criteria wins;
no renderer is preferred on principle. The user's Vulkan driver is maturing (they report Vulkan felt
smoother and used less battery today), so the decision must follow measurements per driver build:
the P6-04 matrix covers every table row on both renderers (incl. HEVC/VP9/H.264 hardware decode with
Vulkan copy-back vs OpenGL ES zero-copy) and records dropped and mistimed frames, frame-time
variance, battery current (unplugged), app CPU and temperature. P6-06 turns the results into the
P6-07 table; keep the table as data (an asset generated from the benchmark CSV, keyed by the Vulkan
driver hash) so a new driver build can be re-benchmarked and the table regenerated without code
changes. Ties go to the lower-power option._

**P6-08 Quick re-check on today's driver (fill-in task)** — **User request (2026-10-14): run in free
phone time between other tasks, not as a priority.** The formats where OpenGL ES measured better or was
assumed better: H.264 8-bit (ichiban.mp4), HEVC 10-bit 4K (hevc10_4k.mp4), VP9 (vp9_1080p.webm).
For each, 60 s with the benchmark runner (P6-03, per-second samples, auto-play off) on: OpenGL ES
zero-copy (`vo=gpu`, `hwdec=mediacodec`), OpenGL ES copy-back, Vulkan `vo=gpu` copy-back, Vulkan
`vo=gpu-next` copy-back. Record steady dropped/mistimed frames, frame-time variance, app CPU, battery
current (mark "charging" if plugged in: then current is not comparable) and temperature, with the
Vulkan driver hash. Plus 20 cold opens of ichiban.mp4 per configuration for the start stall. Write a
short table in docs/BENCHMARK.md "Quick re-check (driver <hash>)" and one line of conclusion per format;
append the Vulkan rows to vulkan.txt. About 25 minutes of phone time; can be split.
_Open after the P6-08 fix (2026-10-15, MediaCodec operating-rate hint, ARCHITECTURE.md): the battery cost
of the higher decoder clock must be measured on battery power (unplugged), before the hint counts as
settled: HEVC 10-bit 4K, H.264 1080p (ichiban.mp4, hint 60) and VP9 1080p, 60 s each, with the hint
(default) and without it (`--es mpv_opts 'vd-lavc-o=operating_rate=0'`), interleaved; compare steady
drops, battery current and app CPU. If a 30 fps clip shows 0 drops either way and a clear current increase
with the hint, set that row's policy to `off` (table_notes.json "operatingRate.formats") or raise the
threshold, and regenerate the table._

**P6-01 Quality mode** — Quality option table; mode setting and in-player toggle using
`reconfigure()`. *Files*: PlaybackMode.kt, PlayerEngine.kt, ui/settings/*. *Accept*: overlay shows
`gpu-next` and `mediacodec-copy`; switching mid-file keeps position and tracks.

**P6-02 Renderer switch** — Vulkan / OpenGL ES setting for quality mode. *Files*: same.
*Accept*: both renderers play all clips; overlay shows the active API.

**P6-03 Benchmark harness** — Debug-only runner: plays a clip for N seconds and writes a CSV row
(drops, decoder drops, app CPU %, GPU busy if readable, average battery current, temperature).
*Files*: app/src/debug/.../Benchmark.kt. *Accept*: one adb command produces a CSV on the device.

_Reviewer notes for P6-03/P6-04 (from a review of the P6-00b numbers, 2026-10-13). The earlier 20 s
numbers are not reliable enough to decide anything; the harness and the matrix must do this:_
- _**Sample stats while the clip is playing.** The P6-00b "last stats line" for the GLES AV1 run was
  taken after the file had ended (`drops=0 fps=0.0`, empty hwdec). The harness records the counters
  at a fixed time before the end of the run and also once per second, with timestamps, so a row can be
  re-derived from the log. Never read counters after EOF or after auto-play has switched file (turn
  auto-play next off for benchmark runs)._
- _**Time of each drop.** Log `frame-drop-count` every second. If all drops of a run fall in the
  first one or two seconds they are shader compilation at start: report them separately as "startup
  drops". Set `gpu-shader-cache-dir` (and `icc-cache-dir` is not needed) to a directory in the app
  cache so libplacebo/mpv reuse compiled shaders on later plays, and measure cold and warm start._
- _**AV1 4K is not yet attributed.** av1_4k.mp4 is 4K 10-bit 60 fps decoded on the CPU; mpv counts
  late frames as output drops even when slow decoding caused them, so output drops do not prove a
  GPU limit. Separate the two: (a) an AV1 1080p60 clip and an AV1 4K 30 fps clip (make them with
  the reviewer made them from av1_4k.mp4 with SVT-AV1 at bitrates proportional to the original's
  40 Mbit/s and pushed them to `/sdcard/Movies/vibeplayer-bench/`: `av1_1080p60_10bit.mp4` (10M),
  `av1_4k30_10bit.mp4` (20M), `av1_4k60_8bit.mp4` (40M); the original stays in the test folder): if drops mostly go,
  CPU decode is the limit; (b) `gpu-next` with `profile=fast` versus plain `gpu-next` versus `gpu`:
  if fast brings gpu-next down to gpu's level it is per-frame GPU work, not the driver; (c) record
  per-core CPU load and `decoder-frame-drop-count`, `frame-drop-count`, `mistimed-frame-count`,
  `vo-delayed-frame-count`, `estimated-vf-fps` and the display fps._
- _**Identify the driver build.** The Vulkan driver is the user's own port and changes between
  sessions while still reporting API 1.3.295 / driverVersion 2151018497: record
  `sha256sum /vendor/lib64/hw/vulkan.adreno.so` (first 16 hex digits) and its date with every row.
  Build at 2026-10-13 21:09: `c0b92d25178c8b21`._

**P6-04 Benchmark: short matrix** — {Vulkan, GLES} × {H.264 1080p, HEVC 4K, AV1 1080p} × 5 min,
unplugged, fixed brightness. Commit after each row so a resumed agent continues mid-matrix.
*Files*: docs/BENCHMARK.md. *Accept*: 6 result rows. Needs the user to set up wireless adb, otherwise
BLOCKERS.

**P6-05 Benchmark: stability** — 30 min run of `hevc10_4k.mkv` on each renderer; note crashes, drops,
temperature. *Files*: docs/BENCHMARK.md. *Accept*: 2 rows plus a written recommendation.

**P6-06 Default renderer** — Set the default per the benchmark; record the decision.
*Files*: PlaybackMode.kt, ARCHITECTURE.md. *Accept*: fresh install uses the chosen renderer.

## P7 Performance pass (release builds only)

**P7-01 Release build** — mpv log level `warn` in release (P0 sets `all=v`, which costs CPU); R8 full mode, resource shrinking, local signing config, keep rules for JNI.
*Files*: app/build.gradle.kts, proguard files, AGENT_RULES.md (commands). *Accept*: release APK
installs and passes a smoke test of P1 to P5 features.

**P7-02 Start time** — `VP-Perf` timestamps from tap/intent to `playback-restart`; optimise (preinit
engine, lazy UI, no blocking IO). *Files*: PlayerEngine.kt, ui/player/*. *Accept*: median of 10 cold
opens of `h264_1080p.mp4` under 1000 ms.

**P7-03 Recomposition** — _Start from `docs/REVIEW_UI_2026-10-12.md` items 2, 7, 12 and 19._ Verify only the seek bar and time label recompose on position ticks; fix
unstable parameters. *Files*: ui/player/*. *Accept*: recomposition counts (Layout Inspector or
logged) for other controls stay flat during 60 s playback.

**P7-04 Baseline Profile** — `:baselineprofile` module covering launch, browse, open video.
*Files*: baselineprofile/*, app/build.gradle.kts. *Accept*: profile generated on device and packaged;
cold start improves or stays equal (numbers in docs/BENCHMARK.md).

**P7-05 Browser smoothness** — _Start from `docs/REVIEW_UI_2026-10-12.md` items 9, 10, 11, 15, 17 and 19._ Fix list jank (image decoding off main, stable keys).
*Files*: ui/browser/*. *Accept*: `dumpsys gfxinfo` janky frames under 5% for a fast scroll of a
100+ item folder.

**P7-06 Idle cost** — _Start from `docs/REVIEW_UI_2026-10-12.md` items 8, 14 and 18._ No position/stat updates or recomposition while controls are hidden.
*Files*: PlayerEngine.kt, ui/player/*. *Accept*: efficient-mode power for a 10 min clip is not higher
than the P1-06 figure.

**P7-07 Memory budget** — Reviewer measurement 2026-10-13: playing a 1080p H.264 file the app uses
428 MB PSS, of which 253 MB is native heap (mpv) and 78 MB graphics. For local files mpv's default
read-ahead cache (150 MiB forward, 50 MiB back) buys nothing. Set for local files
`demuxer-max-bytes` about 32 to 48 MiB and `demuxer-max-back-bytes` about 8 to 16 MiB (keep seeking
back by 10 s instant: measure), check `cache`/`demuxer-readahead-secs`, the libass font cache, the
thumbnail memory LRU (1/8 of the heap today) and that the thumbnail mpv instance is really gone after
use. Release memory when the player is closed (the browser alone should be small) and trim on
`onTrimMemory`. *Files*: PlaybackMode.kt, PlayerEngine.kt, data/thumbs/*. *Accept*: `dumpsys meminfo
com.vibeplayer` TOTAL PSS recorded in docs/BENCHMARK.md before and after for: browser idle, 1080p
H.264 playing 2 min, 4K AV1 playing 2 min, mini player; 1080p playback at or under 220 MB without new
dropped frames or slower double-tap seeks; browser idle after closing the player at or under 150 MB.

## P8 Optional shaders (quality mode only)

**P8-01 Shader plumbing** — Ship shaders as assets, copy to files dir, apply via `glsl-shaders`;
ignored in efficient mode. *Files*: PlaybackMode.kt, assets. *Accept*: a test shader visibly applies
and is removable at runtime.

**P8-02 Anime4K light presets** — Fast presets (A, B, C) selectable in settings. *Files*: assets,
ui/settings/*. *Accept*: each preset loads without shader errors in the mpv log on both renderers.

**P8-03 Snapdragon GSR** — Add GSR upscaling shader with a toggle. *Files*: same.
*Accept*: visible sharpening on 720p content; no errors.

**P8-04 Shader benchmark** — Run the P6 harness 5 min per preset (3 Anime4K + GSR) on the default
renderer with a 1080p clip; commit after each row. *Files*: docs/BENCHMARK.md, ui/settings/*.
*Accept*: 4 rows recorded; presets that drop frames are labelled "heavy" in settings.

## P9 Optional native tuning

**P9-01 Tuned build** — `TUNED=1 native/build.sh` uses `-O2 -mcpu=cortex-a78 -flto=thin`.
*Files*: native/build.sh, native/patches/*. *Accept*: builds; all 7 clips play; no `-O3`/`-Ofast`
anywhere in the build flags.

**P9-02 Tuned vs baseline** — Benchmark AV1 4K software decode and a 30 min stability run.
*Files*: docs/BENCHMARK.md. *Accept*: results recorded; tuned build kept only if stable and not slower.

## Phase 10: platform features (from the Android 17 research, 2026-10-15)

**P10-01 Surface.setFrameRate** — in the video surface code (app/src/main/java/com/vibeplayer/ui/player/VideoSurface.kt or wherever the SurfaceView's Surface is created), when a file's container fps is known (engine state/stats; use the exact value e.g. 23.976), call surface.setFrameRate(fps, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS) once per file (not per frame), and setFrameRate(0f, ...) on pause, stop, surface destroy and when leaving the player. Guard against invalid fps (0, NaN, >240). Add a setting toggle "Match display refresh rate" (default on) in the existing settings store. Pure helper for the fps decision with unit tests. *Files*: ui/player/VideoSurface.kt, data/prefs/AppSettings.kt, ui/settings/SettingsScreen.kt, test files. *Accept*: log line shows the call, `adb shell dumpsys SurfaceFlinger | grep -i 'frame rate'` shows the vote (device check open).

**P10-02 Thermal adaptation** — register PowerManager.addThermalStatusListener while playing (unregister on stop). Expose thermal status in the stats overlay. At THERMAL_STATUS_MODERATE or higher, step quality down one notch via the existing quality-mode/renderer/shader machinery (e.g. drop shaders first, then gpu-next→gpu), show a short toast/OSD "Reduced quality (device hot)", never step back up within the same file. Decision logic as a pure function with unit tests (including no oscillation). Never touch the safety chain Vulkan→GLES→software ordering. *Files*: playback/PlaybackService.kt, ui/player/DebugOverlay.kt, PlayerEngine.kt, test files. *Accept*: device check open.

**P10-03 Display cutout** — set window.attributes.layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS in PlayerActivity so video in zoom/fill aspect modes can use the punch-hole area; make sure the controls still respect the cutout insets (WindowInsets displayCutout padding on the controls layer only, not on the video). *Files*: ui/player/PlayerActivity.kt, ui/player/PlayerControls.kt. *Accept*: device check open (user).

**P10-04 Back handling audit for targetSdk 37** — KEYCODE_BACK and onBackPressed are not delivered. Check PlayerActivity.onKeyDown and every back path (lock state, open sheets, PiP, settings, browser); make sure all use BackHandler/OnBackPressedDispatcher; add android:enableOnBackInvokedCallback="true" to the application in the manifest if missing. Fix whatever depends on KEYCODE_BACK. *Files*: AndroidManifest.xml, ui/player/PlayerActivity.kt, ui/player/PlayerControls.kt, ui/browser/BrowserActivity.kt, etc. *Accept*: predictive back and gestures work on Android 17 without KEYCODE_BACK dependencies.

**P10-05 Exit diagnostics** — on app start, read ActivityManager.getHistoricalProcessExitReasons(packageName, 0, 5); for exits since the last check (store the last seen timestamp), log reason, description (Android 17 memory limiter shows "MemoryLimiter:AnonSwap"), pss/rss and timestamp to logcat with tag VibeExit, and show them in the existing diagnostics/about/stats screen if there is one. IO off the main thread. *Files*: diagnostics/ExitDiagnostics.kt, data/prefs/AppSettings.kt, ui/settings/SettingsScreen.kt, MainActivity.kt. *Accept*: logged to logcat with tag VibeExit, visible in about/diagnostics screen (device check open).

**P10-06 ADPF performance hint session** — behind a setting "Performance hints (experimental)" (default off, existing settings store and Settings screen). While a file plays, create a PerformanceHintManager session for the app's playback threads, found by name in /proc/self/task/*/comm (IO dispatcher); refresh the tid set when a file loads and call setThreads if it changed. Target duration 1e9 / container fps (fallback 60). Report actual work once per second: the target when no frame drops were added that second, 1.5x the target when the drop count increased. setPreferPowerEfficiency(true) for zero-copy hardware decode (HEVC, VP9 rows), false for software AV1. Close the session on pause, stop and file end; null-safe when unsupported (log once, tag VP-ADPF). Overlay shows "ADPF: on (n threads)". Pure logic in a helper with unit tests. *Files*: see the ADPF track. *Accept*: setting on, AV1 4K plays, `adb shell dumpsys performance_hint` shows the session; A/B of drops and battery current with the setting off and on (device check open).

**P10-07 ProfilingManager triggers (API 37)** — register system-triggered profiling (android.os.ProfilingManager, addProfilingTriggers with ProfilingTrigger types available in API 37, e.g. anomaly / ANR / app-fully-drawn as the SDK offers; check the android-37 android.jar under the SDK in local.properties for the exact class and constant names with javap before writing code) behind a setting "Collect system profiles" default OFF; register a result callback (registerForAllProfilingResults) that logs tag VP-Prof with the result file path and error code, on a background executor. Also add a debug-only adb broadcast action to request a 10 s system trace (requestProfiling with PROFILING_TYPE_SYSTEM_TRACE) for stall investigations. Pure logic in a helper with unit tests. *Files*: app/src/main/java/com/vibeplayer/profiling/*, data/prefs/AppSettings.kt, ui/settings/SettingsScreen.kt, VibePlayerApp.kt, app/src/debug/*, test files. *Accept*: unit tests pass; setting toggle persists and registers/clears triggers; debug broadcast requests 10 s system trace (device check open).

**P10-08 HDR output spike** — determine from the sources under /home/rava/vibeplayer/native/mpv-android/buildscripts/deps (mpv 0.41 video/out/opengl/context_android.c, video/out/vulkan/context_android.c, libplacebo swapchain code) whether mpv on Android can output HDR (PQ/HLG/extended-range) on GLES or Vulkan (VK_EXT_swapchain_colorspace, EGL_EXT_gl_colorspace_bt2020_pq, target-colorspace-hint, Android SurfaceView dataspace), what app-side APIs would be needed (Window.setColorMode(COLOR_MODE_HDR), setDesiredHdrHeadroom), and write the findings with file:line citations and a go/no-go recommendation plus a concrete device test plan to docs/HDR.md. Do not guess: mark anything not seen in the sources as unverified. *Files*: docs/HDR.md, TASKS.md, PROGRESS.md. *Accept*: comprehensive report in docs/HDR.md with file:line citations, go/no-go recommendation, and device test plan.

**P10-10 Android 17 background-audio hardening** — audit every path that starts or resumes audio or requests
audio focus while the app may be in the background against https://developer.android.com/about/versions/17/changes/bg-audio
(needs a visible activity or a non-short-service foreground service, with while-in-use capability for targetSdk 37);
fix non-compliant paths (foreground service up before focus request/resume); audit table and device test plan in
docs/BG_AUDIO.md. *Files*: playback/PlaybackService.kt, PlaybackLifecyclePolicy.kt, VibePlayerAdapter.kt, tests,
docs/BG_AUDIO.md. *Accept*: unit tests pass; device check open (`cmd audio set-enable-hardening throw`).
**P10-09 HDR output on Vulkan gpu-next** — behind a setting "HDR output (experimental)" (default off). When the setting is on, the file is HDR (PQ or HLG: MediaExtractor KEY_COLOR_TRANSFER before the open, mpv `video-params/gamma` once known) and the effective config is Vulkan + vo=gpu-next (docs/HDR.md), set mpv `target-colorspace-hint=yes` and request `Window.colorMode = COLOR_MODE_HDR` plus `desiredHdrHeadroom`; revert to `auto` / SDR color mode when the file is not HDR, in PiP and on exit. Otherwise change nothing (tone mapping to SDR as today). Pure decision logic with unit tests (HdrOutputPolicy); overlay row "HDR: on/off (reason)". The Vulkan -> GLES -> software fallback chain is untouched. *Files*: see the HDR output track. *Accept*: unit tests and assembleDebug pass; device check per docs/HDR.md section 6 (open).

## Phase 11: player extras (user request 2026-10-20)

Built in a cloud session without the phone; each needs its device check. All settings are in the
existing store and Settings screen.

**P11-01 Skip opening / ending** — chapter titles classified by whole word (Opening, OP, OP2, Intro / Ending,
ED, Outro, Credits; `ChapterSkip`). A "Skip opening" / "Skip ending" button for 10 s after such a chapter starts
and while the controls are up; it seeks to the next chapter start, or to the end for the last chapter. Setting
"Auto-skip openings and endings" (default off): each chapter once per file, with an on-screen notice.
*Accept*: on an MKV with an "Opening" chapter the button appears, skips to the next chapter start (time-pos
within 1 s); with the setting on the opening is skipped once and plays when sought back into; an ending as the
last chapter goes to the end and auto-play next starts the next file.

**P11-02 Volume boost** — setting "Volume boost" (Off / 150 % / 200 %). The volume swipe and the volume keys use
one scale: media volume, then mpv `volume` above 100 (`volume-max` 200) once the media volume is at its maximum;
indicator in orange above 100 %. Media volume turned down elsewhere ends the boost; a lower setting applies at
once; an audio-focus duck keeps the boost (`VolumeBoost`). *Accept*: at full media volume a further swipe up shows
101 to 200 % and is audibly louder (mpv `volume` in the log); swiping down returns to 100 % then lowers the media
volume; setting Off at 180 % drops to 100 %; a notification duck and unduck return to the boosted volume.

**P11-03 Night mode** — `af=@night:lavfi=[dynaudnorm=...]` (`AudioFilters`), saved setting, toggled at the top of
the audio sheet or in Settings; applied to every file and a new handle. *Accept*: on toggling, the mpv log shows
the af change without an error and quiet dialogue is louder against music; survives a quality toggle and the
next file; no new dropped frames on 1080p H.264.

**P11-04 Subtitle folders and encoding** — "Subtitle folders" grants folders with OPEN_DOCUMENT_TREE (persisted);
subtitle files with the video's name (`SubtitleMatcher`: Ep01.srt, Ep01.en.ass) in that folder are added after
the file loads, the last chosen one selected. mpv has no iconv, so external files that are UTF-16 or a legacy code
page are converted to a UTF-8 copy in the cache (`SubtitleCharset`, setting "Subtitle encoding", default
Windows-1252) for the picker, the remembered subtitle, auto-load and a reload on a new handle. *Accept*: with
Movies granted, Ep01.srt next to Ep01.mkv shows in the subtitle sheet without picking it; a Windows-1256 Arabic
SRT shows correct letters with the encoding set to Arabic; a UTF-8 file is passed as fdclose:// (log).

**P11-05 More sheet** — "⋮" in the top bar: sleep timer (15 to 90 min or end of this video; in PlaybackService, so
it works with the screen off; end of video stops auto-play next), A-B repeat (mpv ab-loop, `AbLoop`), loop this
video (loop-file), Rotate (Auto / Landscape / Portrait, `RotationMode`). A-B and loop are kept over a reload of the
same file and cleared by a new one. *Accept*: a 1 min timer pauses with the screen off; end of video pauses at the
end without the next file; A-B loops between the two points; loop restarts the file; Rotate turns a landscape
video to portrait and back; the top bar still fits in portrait (check: one more button).

**P11-06 Frame step** — while paused, two buttons between the time labels (frame-back-step / frame-step).
*Accept*: each tap moves time-pos by about one frame (1/fps) on H.264 and AV1.

**P11-07 Browser search** — a search button on the folder screen (all videos) and in a folder (that folder); every
word of the query must appear, ignoring case, accents and punctuation (`VideoSearch`). *Accept*: "bocchi 01" finds
the Bocchi file; typing in the 925-video WhatsApp folder stays smooth (gfxinfo janky frames no worse than P7-05).

**P11-08 Compact player panels** — the track, speed, sync, chapter and More sheets become one PlayerPanel: a
360 dp side panel in landscape (video stays visible), a bottom panel of at most 60 % height in portrait; 44 dp
rows; slimmer brightness/volume/seek/aspect popups. In portrait the top bar keeps back, title, audio,
subtitles, More and lock; the rest are chips in More. *Accept*: `p11_panels_look` screenshots look right; the
existing track_memory and speed checks still pass; the portrait bar does not overlap.

**P11-09 Effect apps (ViPER4Android)** — one audio session id per service passed to mpv
(`audiotrack-session-id`) and announced with ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION (CLOSE on service end).
*Accept*: `p11_audio_session` passes; with ViPER4Android installed its effects are audible on Vibe Player.

**P11-10 Picture adjustments** — brightness, contrast, saturation, gamma (-100..100) in the More panel, live while
dragging, saved on release, applied to every file and a new handle (mpv video equalizer; GPU renderer paths).
*Accept*: each slider visibly changes the picture on H.264 (Efficient) and AV1 (Quality); Reset restores it;
values survive the next file and a quality toggle.

**P11-11 Subtitle text style** — Settings: colour, outline (none / thin / normal = mpv 1.65 / thick), background box
(`sub-border-style=background-box`), bold, for plain-text subtitles; ASS untouched unless Override ASS style.
*Accept*: an SRT shows the chosen colour, outline, box and bold; Bocchi's ASS looks unchanged.

**P11-12 Equalizer** — 🎚 EQ chip in the audio panel: on/off, presets, 10 bands 31 Hz to 16 kHz, -12..+12 dB
(FFmpeg equalizer in the af chain before night mode, pre-cut by the largest boost). *Accept*: Bass boost is
audibly stronger in the bass without clipping; the mpv log shows the af change with no error; survives the next file.

**P11-13 Browser extras** — folder name in search results, ✓ badge for watched files (WatchProgress, the resume
rule), results ranked prefix / phrase / rest. *Accept*: a finished episode shows ✓ in the folder and search;
"bocchi the rock" lists names that start with it first.

## Phase 12: watching series (user request 2026-10-20)

Built in a cloud session without the phone; `tools/shower_check.sh` runs the device checks (checks_p12.py) and
`tools/overnight.sh` the long runs (P6-05, P8-04, full regression).

**P12-01 Resume chip** — after a file opens at its saved position, "Resumed at 12:30 / Start over" for 8 s (bottom
left); Start over seeks to 0. *Accept*: `p12_resume_chip` passes.

**P12-02 Up next countdown** — at the end of a file with Auto-play next on, an "Up next" card with the next file's
name counts down (Settings: Off, 5, 10, 15 s; default 5) with Play now and Cancel; seeking back or opening another
file drops it; in PiP the card is hidden and the countdown still runs. *Accept*: `p12_up_next`, `autoplay` and
`pip_autoadvance` pass.

**P12-03 Bookmarks** — Room 6 `bookmarks` (file key, position, chapter label); More > Bookmarks: + Here, tap to
jump, x to delete. *Accept*: `p12_bookmarks` passes; an update install over 0.7.0 keeps the history.

**P12-04 Per-show settings** — folder_settings gains speed and autoSkipChapters. More > Whole folder: use the
current speed for every file of the folder that has no speed of its own; auto-skip App / On / Off for the folder.
*Accept*: `p12_folder_speed` and `p12_folder_lang` pass.

**P12-05 Rename and delete** — long-press a video (folder view, search): Rename or Delete through MediaStore write /
delete requests (the app only reads media); history and bookmarks move with a rename and go with a delete.
*Accept*: by hand (MANUAL p12_browser_tools).

**P12-06 Hidden folders** — long-press a folder > Hide; hidden folders are left out of the list, search and Continue
Watching; Settings > Library > Hidden folders shows them again. *Accept*: by hand (MANUAL p12_browser_tools).

**P12-07 Small fixes** — the engine reports the video size after the container rotation (`video-out-params/rotate`),
so clips filmed upright open in portrait with a portrait PiP; Previous / Next line in the Subtitles panel (mpv
`sub-seek`). *Accept*: `p12_rotated_clip`, `p12_sub_line` pass.

**P12-08 Shaders in the player** — More > Shaders: Off / Anime4K A / B / C / GSR chips (saved as the setting, applied
live by the service after the shader files are unpacked); Compare bypasses the chain (`glsl-shaders` empty) until
tapped again or the next file; notes when Quality mode or Vulkan is needed, with Switch to Quality. *Accept*:
`p12_shader_switch` passes; Compare visibly shows the unprocessed picture.

**P12-09 Stats overlay** — adds VIDEO (size, codec), PIXFMT (hardware / software), COLOR (primaries / transfer),
SHADERS (preset and passes, or bypassed / not active), A/V SYNC and CACHE. *Accept*: the rows read right on an
H.264 file and on HEVC 10-bit (yuv420p10, bt.2020 / pq).

**P12-10 Backup and restore** — Settings > Library: one zip (Room database after a WAL checkpoint, the two
DataStore files); restore checks the zip (allowed names only, SQLite header, database version not newer than the
app), replaces the files and restarts the process. *Accept*: by hand: back up, change a setting and a position,
restore: both come back; a zip from elsewhere is refused with a reason.

Considered and left out (2026-10-20 review of an outside feature list): network streaming and playlists (SPEC
non-goals), AI upscaling, frame interpolation, plugins, cloud sync. Deferred: showing a shader's compile error on
screen (needs the mpv log hook in mpv_jni.c, built on the owner's PC), custom shader import, a scaler choice for
Quality mode.

## Phase 13: network playback (user request 2026-10-21; SPEC.md "Network playback")

Built in a cloud session without the phone. `tools/network_check.sh` runs the automatic part with a test
server on the PC reached through `adb reverse`; the rest is by hand (devcheck MANUAL p13_*).

**P13-01 Links** — http, https, HLS, DASH, ftp, rtsp, rtmp, udp, rtp, srt open in the player (FFmpeg with
mbedtls), from Network > Open a link (recent links kept) and Open with (intent filters). Per-file mpv options:
`cache=yes`, `network-timeout=30`, FFmpeg http reconnect, sign-in headers, user agent and referrer (NetOptions,
%length% quoting); credentials hidden in logs; no MediaExtractor probe over the network. *Accept*:
`p13_http_link` (seek through Range) and `p13_hls` pass; Open with from a browser plays.

**P13-02 Saved sources** — Room 7 `network_sources`; passwords AES-GCM with an Android Keystore key. SFTP
(JSch, host key accept-new), SMB 2/3 (smbj, share first in the path), FTP (Commons Net) read through
NetFileProvider (proxy file descriptors, seekable); WebDAV (PROPFIND over a socket), HTTP listings, DLNA (SSDP,
ContentDirectory Browse) and M3U played by URL with the sign-in header. *Accept*: by hand for each type.

**P13-03 Network UI** — 🌐 in the library: Network screen (link, recent, saved with edit/delete, DLNA search
and save), add/edit dialog per type, remote browser (folders in place, search in long lists, M3U groups as
folders). Android 17 ACCESS_LOCAL_NETWORK asked on first visit. *Accept*: `p13_folder_next`, `p13_m3u_channels`.

**P13-04 Playlists and subtitles** — NetPlaylist: next / previous, the notification and Up next follow the
network listing; subtitle files with the video's name are offered (provider files converted to UTF-8, URLs
read by mpv). *Accept*: `p13_folder_next` (next and the subtitle).

## Phase 14: new look, queue, second subtitle (user request 2026-12-22)

Built in a cloud session without the phone. `tools/shower_check.sh` runs the p14 checks; the rest is by hand
(devcheck MANUAL p14_*).

**P14-01 Icons** — Material round vector drawables instead of emoji and glyphs in every screen; the content
descriptions the device harness uses stay. *Accept*: devcheck still finds every button; nothing looks cut off.

**P14-02 Library** — folder covers or list, video list or grid (both remembered), NEW marks, Continue Watching
with network items and without finished ones, long-press menus, sort menu with "Scan this folder again", search
off the main thread. *Accept*: `p14_library`, `browser`; scan again finds a newly copied file; typing in search
in a 900-video folder is smooth (P11-07 measured 61 ms at the 99th percentile before).

**P14-03 Settings** — pages with a search; transactional updates. *Accept*: `p14_library`, `settings_version`;
backup and restore rows by hand.

**P14-04 Queue** — Play next / Add to queue in the library, Queue panel in the player, ahead of the folder and
network order. *Accept*: `p14_queue`.

**P14-05 Subtitles in the player** — style panel with live result; second subtitle (`secondary-sid`), language
remembered. *Accept*: `p14_second_sub`, `p14_sub_style`.

**P14-06 Shortcuts and small things** — Resume last video (app shortcut, tile), time left, blocked network
notice. *Accept*: `p14_time_left`; the rest by hand.

## Phase 15: best settings on every phone (user request 2026-12-23)

Built in a cloud session without a phone. Rules and reasons: docs/DEVICES.md.

**P15-01 Device profile and starting setup** — decoders, GPU and chip read at runtime; `DevicePolicy` lists setups per
format; AV1 in hardware where the phone has it. *Accept*: on the reference phone the format table rows are unchanged
(`p15_decoder` and the renderer checks pass); on another phone MANUAL `p15_devices`.

**P15-02 Self-tuning** — dropped frames per setup, next setup at the next open. *Accept*: on another phone a stuttering
setup is left after a minute of video; no tuning line in the log with driver `c0b92d25178c8b21`.

**P15-03 Hardware / software choice** — per format in Settings, per video in More. *Accept*: `p15_decoder`.

**P15-04 Network files in hardware** — unknown formats use copy-back, zero-copy above 1440p. *Accept*: `p13_http_link`
shows a mediacodec decoder; a 4K network file plays without heavy drops.

**P15-05 Every 64-bit processor in one APK** — tuned and generic libraries, chosen by `NativeLibs`. *Accept*: log
`Native libraries: tuned` on the reference phone; plays on a Snapdragon 845 class phone with `generic`.

## Phase 16: Linux phones (user request 2026-12-23)

**P16-01 Linux app** — `linux/`: GTK 4, libadwaita, libmpv, Python; V4L2 decoder detection, hardware / software choice and
self-correction as on Android; `.deb` and APKBUILD. Independent of the Android build. *Accept*: installs and plays on a
postmarketOS phone, `vibeplayer --decoders` lists its decoders and mpv uses one; the same on Ubuntu Touch in software.

## Phase 17: older Android and the same look on Linux (user request 2026-12-23)

**P17-01 Android 8 and newer** — minSdk 26; what needs a newer Android is used and shown only there; Android 17 behaves as
before. *Accept*: `tools/shower_check.sh` passes on the reference phone; on a phone with an older Android the library, playback,
PiP, background audio, rename and delete work.

**P17-02 Linux app with the Android app's screens** — library, folders, search, settings, network, player, panels, gestures and
indicators as on Android. *Accept*: `linux/tests/smoke.py` passes in both orientations; side by side on a Linux phone the two apps
look and work alike.

## Phase 18: cleanup (user request 2026-12-23)
**P18-01 Docs, code and packaging tidy** — every Markdown file matches the code; unused code, imports and leftovers removed; no
change in behavior on Android 12 and newer. *Accept*: all checks pass; `tools/shower_check.sh` shows no difference on the phone.

## Phase 19: missing features and acceleration (user request 2026-12-23)
**P19-01 Deinterlacing** — automatic for software decoding, More > Deinterlace for hardware. *Accept*: a 1080i clip shows no comb
lines and drops no frames on the reference phone.

**P19-02 Save a frame** — the picture with subtitles as PNG in Pictures/Vibe Player. *Accept*: `p19_save_frame`; also on Android 9.

**P19-03 Keyboard, gamepad, remote** — the keys in `PlayerKeys.kt`, the same on Linux. *Accept*: a Bluetooth keyboard connected while
a video plays does not restart it, and controls it.

**P19-04 Lighter software decoding** — last candidate of the self-tuning. *Accept*: on a slow phone a Hi10P clip that drops frames
with every other setup drops fewer.

## Phase 20: recheck (user request 2026-12-23)
**P20-01 Recheck of the code** — no test file as the player's default video, old self-tests out of the player screen, chapter keys on
both apps, a frame that could not be written says so. *Accept*: `p20_no_video`; page up and down change the chapter.

**P20-02 Saved frames as AVIF** (user request 2026-12-23) — default AVIF, PNG by choice or where AVIF cannot be written.
*Accept*: `p19_save_frame` reports AVIF on the reference phone; Gallery opens the file with the right colors.

## Phase 22: open points that need no phone (user request 2026-12-23)
**P22-01 Save network videos to the phone** — long-press in a network folder. *Accept*: a file of 1 GB or more from SMB or SFTP and one
from a web address arrive whole with the app closed; Wi-Fi off and on in between; cancel leaves nothing behind; it shows in the library.

**P22-02 Remembered deinterlacing** — kept per file and channel. *Accept*: a channel switched to Deinterlace has it on the next visit.

**P23-01 Jellyfin** — a saved source with its own API. *Accept*: libraries and posters show; a film started here shows its position on
the server and the other way round; watched to the end is watched on both; the next episode plays; Wi-Fi off does not lose the position here.

**P24-01 Pictures in network folders** — on request, Wi-Fi only. *Accept*: SMB or SFTP folder: the picture button fills the rows; on
mobile data it says why not; scrolling stays smooth.

## Phase 25: review without a phone (user request 2026-12-23)
**P25-01 Review, library updates, documents** — code review of the network, download and saving code; libraries and Gradle at the newest
versions that build with SDK 37.0; the engine (mpv, FFmpeg) stays until a phone is at hand. *Accept*: all checks pass, every drawn
screen is the same as before; on the phone `tools/shower_check.sh` passes.

## Phase 26: newest video engine and toolchain (user request 2026-12-23)
**P26-01 mpv 0.42, FFmpeg 9.1, libplacebo 7.387, SDK 37.2, Compose 2026.12, Kotlin 2.5** — *Accept*: both library sets build from
`native/` and the release APK builds with them; all checks pass; on the phone `tools/shower_check.sh` passes, `hevc10_4k` drops no more
frames than 0.9.0, and an https address, an IPTV list and a Jellyfin film play.

### Phase 27: Emulator run
**P27-01 Recovery and fallback keep the picture** — *Accept*: after a B-08 recovery the picture returns without a touch and only one sound
plays; when Vulkan cannot start, playback goes on with OpenGL ES at the same position and the failure is remembered.

### Phase 28: review, decoders, Dolby Vision (user request 2026-12-23)
**P28-01 Dolby Vision** — profile 5 in software with gpu-next, the others as their base codec. *Accept*: a real profile 5 film has natural
colors on the phone, from storage and from a network address; a profile 8 film still plays in hardware.

**P28-02 Three decoder choices** — Hardware, Hardware copied, Software, per format and per video, on both apps. *Accept*: `p15_decoder`;
the choice in Settings holds for the next video.

**P28-03 Certificates and fonts** — an https video that gets a sign-in is played only from a server with a valid certificate; the font
list is kept between starts. *Accept*: a Jellyfin film over https plays; the same address with a wrong certificate does not.

**P28-04 Waiting and failing** — a ring while a video opens or buffers for longer than 0.8 s, and a lasting message when it cannot be
played. *Accept*: a slow address shows the ring until the picture comes; a dead one shows the message; local files show neither.

**P28-05 Headset buttons and one skip length** — earbuds' next and previous can skip in the video; notification and mini player use the
double-tap length. *Accept*: with the setting on, the earbuds skip and the lock screen still changes the video; with it off, as before.

**P29-01 Engine in parts** — zoom, chapters and sound leave `PlayerEngine`; each file's format reaches the engine also when the setup stays.
*Accept*: tools/devcheck p11_chapters, p11_skip and the night mode, zoom and volume boost checks pass on the phone as before; ducking for a
notification sound works, also right after switching the decoder.

**P29-02 Linux: crashing decoder** — a format whose hardware decoder closes the app twice is set to Software. *Accept*: on a phone with a
V4L2 decoder, videos play and `decoder.json` says `"starting": null` afterwards; killing the app while a video starts, twice, has the effect.

**P29-03 All chip makers** — Vulkan driver file of every maker; Linux stateless decoders as `v4l2request` too, and a message when FFmpeg lacks
them. *Accept*: on a Mali, Xclipse or PowerVR phone a driver update starts the measurements over; a Linux phone with a stateless decoder
plays in hardware with a patched FFmpeg, and Settings > Playback explains the software decoding with a normal one.

**P30-01 Weak and split decoders** — software after all hardware setups, 10-bit from any decoder of the format. *Accept*: on a phone that is not a
778G, a video that stutters in hardware ends in the setup with the fewest dropped frames; the 778G plays as before.

**P31-01 Service in parts, clearer errors** — audio focus and notification leave `PlaybackService`; mpv's error texts in plain words.
*Accept*: a call pauses and resumes, a notification sound lowers the volume for a moment, unplugging headphones pauses, all notification
buttons work, as before; a deleted file and a switched-off server give their own message.

**P31-02 Sleep timer between episodes** — *Accept*: with the timer running out during the "Up next" countdown, the next episode does not start;
running out during a call, the video stays paused when the call ends.

**P32-01 Second subtitle survives a new setup** — *Accept*: pick a second subtitle by hand, switch to Quality mode and back: it is still shown;
the next video chooses by language again. Countdown, Play now, Cancel, sleep timer, picture settings and subtitle style work as before.

**P33-01 Tracks, volume and setup in their own classes** — *Accept*: audio and subtitle choice by language and by hand, volume swipe, keys and boost,
the Quality and Efficient setups and `tools/devcheck.py` work as before.

**P34-01 Decoder hints on other phones** — *Accept*: log shows `vd-lavc-o=%..%operating_rate=..,frame_rate=..,priority=0` on a phone without a 778G and no
"AVOption not found" for the MediaCodec decoder; the 778G loads files with the same options as before. Open: battery A/B on the 778G.

**P34-02 Old formats in hardware by choice** — *Accept*: with Hardware chosen for MPEG-2, VP8 or MPEG-4 the player shows a MediaCodec decoder and a correct
picture; with Software (default) nothing changed.

**P35-01 Frames straight to Vulkan** — *Accept*: 4K HEVC with renderer Vulkan shows `hwdec-current` = mediacodec (not mediacodec-copy), the right colors
(compare with OpenGL ES, 8-bit, 10-bit and HDR), and fewer dropped frames than copy-back in docs/BENCHMARK.md.

**P35-02 Starts on Android 8** — *Accept*: `native/check_api.py` passes on both library sets; the player opens a file on Android 8 or 8.1.

**P36-01 Play on a TV** — *Accept*: with a real DLNA TV, or Kodi with "Allow remote control via UPnP": More > Play on a TV finds it, an MP4 plays there from the
same place, pause and seeking work from the panel and the notification, it goes on for 10 minutes with the screen off, and Continue here goes on from
the TV's position. Also from an SFTP or Jellyfin source.

**P37-01 Straight to the screen** — *Accept*: with HEVC set to "Straight to the screen" a 1080p film plays with the right shape in portrait, landscape and
mini player, zoom and subtitles work, a PGS subtitle or a changed picture setting goes back to the graphics chip at the same place, and an HDR film shows
as HDR. The battery use against Hardware over 20 minutes each is in docs/BENCHMARK.md.

**P38-01 Subtitle file on the TV** — *Accept*: with an SRT file chosen in the player, a real TV (note brand and year) or Kodi shows it, or offers it in its
subtitle menu.

**P38-02 Next episode on the TV** — *Accept*: with the app closed and the screen off, the next episode of a folder starts on the TV within 20 seconds of the end,
the first one is marked as watched, the phone stays silent, and stopping with the TV's own remote starts nothing.

**P39-01 "Straight to the screen" keeps the shape** — *Accept*: with the decoder on "Straight to the screen", go through all aspects, turn the phone, zoom
and enter picture-in-picture: the whole picture is there in the right shape each time, and subtitles stay sharp.

**P39-02 Keys for tracks** — *Accept*: on a keyboard V goes through the subtitles and off, B through the audio tracks, each with a message.

**P40-01 List of keys** — *Accept*: Meta + / on a keyboard shows the player's keys in Android's list; ? shows the same in the Linux app.

**P40-02 Subtitle files without a language** — *Accept*: two episodes with "E1.srt" and "E2.srt" beside them: subtitle chosen in the first, on in the second,
also on a TV.

**P40-03 Opened paused stays paused** — *Accept*: the next episode on a TV never starts on the phone, also when the old player core hangs.

**P41-01 Debug build opens videos again** — *Accept*: `tools/shower_check.sh` gets past its first check.

**P42-01 Upright clips no longer turn to landscape first** — *Accept*: a clip filmed upright opens in portrait without a
landscape moment, an ordinary film turns to landscape as early as before (`p12_rotated_clip` passes).

**P43-01 Next episode in the background** — *Accept*: with Background audio and Auto-play next on, leave the player with Back: the
next episode follows after the countdown. When it cannot be opened, the notification goes away within a few seconds and other apps get the sound back.

**P43-02 Screen off on a long pause** — *Accept*: paused for more than five minutes the screen goes off by the phone's own time; while
playing it stays on.

**P44-01 The right video after the background** — *Accept*: with Background audio on, leave video A with Back and open video B from the library, ten
times: B plays each time. Go to the next episode, change the text size in Android's settings and come back: the same episode, at its place.

**P44-02 Mini player details** — *Accept*: mini player, screen off and on: no buttons of the big player in it. On Android 8 to 11 choosing a subtitle
file or answering the notification question does not shrink the video.

**P44-03 Play at the end** — *Accept*: let the last video of a folder end and press Play, in the player, in the notification and on a headset: it starts over.

**P44-04 Leaving while it opens** — *Accept*: with Background audio off, tap a video on a network source and press Home at once: no sound; back in the
player it stands paused. With the player open, open another video from a file manager: it plays and is not paused after a second.

**P44-05 Zoom ends with the video** — *Accept*: zoom in and move the picture, go to the next video: whole picture; the first pinch starts in the middle.

**P44-06 The network source form keeps its text** — *Accept*: Network > Add, type a name and an address, change the phone's font size in the quick settings: the form is still open with the text; the password field is empty.

**P44-07 The newest open wins** — *Accept*: in a folder on a slow network source press Next and open a local video at once: the local one plays on.

**P44-08 Audio focus from the first video on** — *Accept*: swipe the app away, open a video from another app: `requestAudioFocus: granted=true` in the log; unplugging headphones pauses it, and so does music started in another app.

**P44-09 Focus lost during a call** — *Accept*: a call pauses the video, start music in another app after it, press Play in Vibe Player: the music stops.

**P44-10 Live streams on the lock screen** — *Accept*: a live channel with Background audio on: the lock screen and the notification show Pause, and it works; no seek bar. Home while it plays starts the mini player.

**P45-01 A paused picture fits** — *Accept*: pause, turn the phone both ways, open and close the mini player: the whole picture each time, within a moment.

**P45-02 Restore keeps what is there** — *Accept*: back up, change something, restore: the old state is back after the restart.

**P45-03 Network folders after a break** — *Accept*: open an SFTP, SMB or FTP folder, leave the phone for 20 minutes, open a folder in it: no error.

**P45-04 Wi-Fi away while an SFTP video plays** — *Accept*: Wi-Fi off for a minute, on again, seek: it plays on.

**P45-05 Rename with a dot** — *Accept*: rename a copy of a video to "Dr. Who": it is "Dr. Who.mkv" and still in the library.

**P45-07 Network lists of real servers** — *Accept*: a web folder on Apache with "It's A.mkv" and "Tom & Jerry.mkv": both are listed and play.

**P46-01 Pinch around the fingers** — *Accept*: pinch on a face near the edge: it stays between the fingers, also while both move; no black gap at an
edge of an enlarged picture. The same with "Straight to the screen".

**P49-01 Library while Android scans** — *Accept*: copy a folder with a few hundred videos to the phone and open the app at once: folders appear while the
scan goes on.

**P49-02 Text between mpv and Java** — *Accept*: a video with an emoji in its file name, a chapter title and a subtitle opens, and all three are shown.

**P49-03 Video without sound** — *Accept*: a screen recording without sound: lock the screen in the middle and unlock: paused at the same place, Play goes on.
The same with Background audio on. Let it end, lock, unlock, Play: from the start.

**P92-01 The gesture layer in parts** — *Accept*: `tools/shower_check.sh` passes, with `gestures` and the swipe seek; by hand tap, double tap and more taps
on the same side, sideways swipe, brightness, volume, pinch and hold work as before.

**P91-01 One check mark in the audio panel** — *Accept*: on a file with two sound tracks, choose the second: only that row has the check mark, also after
closing and opening the file.

**P91-02 Less code, same behaviour** — *Accept*: `tools/shower_check.sh` passes; thumbnails appear, also of files that only mpv can read (WMV, FLV).

**P90-01 A paused picture that comes back** — *Accept*: pause a video, press Home, open the player again, three times: the picture is there each time,
at the same place. `tools/devcheck` checks it (`paused_return`), as part of `tools/shower_check.sh`.

**P90-02 Sign-in stays with its server** — *Accept*: a web folder with a user name still opens and plays. A folder that sends the app on to another
server is not given the user name and password.

**P90-03 One way to write times and sizes** — *Accept*: `tools/shower_check.sh` passes. By hand: lengths and sizes in the library, a folder, a network folder and
the player read well; Settings > choices (languages, decoder, renderer) are as they were.

**P89-01 Engine and service in smaller parts** — *Accept*: `tools/shower_check.sh` passes. By hand: hold for double speed and let go, swipe to seek, frame
step, A-B repeat, deinterlacing on and off, a bookmark, speed for the whole folder, "Up next", a subtitle file beside the video, Home and back: all as before.

**P88-01 Permission questions that get no answer** — *Accept*: new install, a video opened before the library was ever shown: wait ten seconds
before allowing the videos: the video plays, and the question about notifications still comes, then or with the next video.

**P87-01 Smaller player screen class** — *Accept*: `tools/shower_check.sh` passes. On a new install: a video opened before the library was ever shown asks
for the videos permission, plays after "Allow", and the question about notifications comes once.

**P86-01 Sound that starts later than the picture** — *Accept*: a live TV channel (IPTV) that shows its picture first has sound without opening the
audio panel, in the language of the settings when there are several. With the sound switched off for that channel it stays off. `tools/shower_check.sh` passes.

**P85-01 The same code only once** — *Accept*: `tools/shower_check.sh` passes, which also runs the shared `tools/phone_lib.sh`. By hand: a video keeps its
chosen audio and subtitle, also in the next episode; the sliders of Picture, Equalizer and Subtitle style work; the search works in the library, a folder and the settings.

**P84-01 One thumbnail cache without leftovers** — *Accept*: `tools/shower_check.sh` passes. By hand: the library and a folder show their pictures, scroll
as smoothly as before, and show them at once after the app was closed.

**P83-01 Player controls in parts** — *Accept*: `tools/shower_check.sh` passes (its own scripts changed as well). By hand: every button of the player
once, upright and wide; the controls hide after three seconds and stay while a panel is open.

**P82-01 Opening a video, in two parts** — *Accept*: `tools/shower_check.sh` passes. By hand: a video goes on where it was left with its speed, tracks,
aspect and subtitle file; a folder's speed is used; next and previous; stop from the notification.
A video that hangs while the player is left and opened again goes on (debug build: `debug_stall`).

**P81-01 Smaller engine, and a picture that is whole after turning** — *Accept*: `tools/shower_check.sh` passes; the statistics overlay shows its
numbers; "SW FALLBACK" does not flash during seeks. Turning the phone and pausing in the same moment leaves a whole picture; so does
coming back from background audio and pausing at once.

**P80-01 The player screen in its own file** — *Accept*: `tools/shower_check.sh` passes. By hand: lock and unlock, the aspect button, the volume and
brightness swipes, the rotate button, loading a subtitle file, the buttons of the mini player.

**P79-01 One description of what is opened** — *Accept*: `tools/shower_check.sh` passes. By hand: open a half-watched video with its own speed, tracks, delays and
aspect ratio, switch between Efficient and Quality: all of it stays. The mini player's buttons work and it grows out of the picture's place.

**P77-01 Jellyfin on a slow connection** — *Accept*: watch from a Jellyfin server over a slow connection, jump around and close the player: the server
shows the position you left at.

**P76-01 Next in the mini player (Linux)** — *Accept*: with the small player over the library, "next" on the lock screen or a headset plays the next video
small.

**P75-01 The place in a long folder (Linux)** — *Accept*: on a Linux phone, play a video far down in a long folder and close it: the list is where it was.

**P74-01 The screen turns once** — *Accept*: a wide video and one filmed upright each turn the screen at most once when they open, and after going
to the home screen and back.

**P73-01 Rename and leave** — *Accept*: rename a half-watched video, allow it and press Back at once: under the new name it still has its position and
bookmarks.

**P72-01 Brightness from where it is** — *Accept*: system brightness very low, automatic brightness once on and once off: the first small swipe up at the
left makes the screen a little brighter, without a jump. After the swipe, leave and open a video again: it starts from the system's brightness.

**P72-02 Speed slider** — *Accept*: drag the speed slider quickly and let go, leave the video and open it again: the same speed as shown when letting go.

**P71-01 One look at the file** — *Accept*: on a cold start from the library the log has one `Format detection for` line, and the time from `intent-received` to
`playback-restart` is not longer than in 0.9.0 (docs/BENCHMARK.md).

**P71-02 A finger on the seek bar** — *Accept*: hold the seek bar at the end of an episode until the next one starts, then let go: the next one
plays from its own saved position. With Accessibility, "Time to take action" set to 30 seconds, the controls stay for 30 seconds.

**P70-01 Files from other apps and SFTP** — *Accept*: open a video from a file manager or a chat app: its real name shows and it plays; add a subtitle file with the picker: its name shows.
An SFTP video plays, seeks, and goes on after Wi-Fi was off for a moment.

**P70-02 A slow engine that was replaced** — *Accept*: `tools/stall_test.sh` passes; in a log with "abandoning the stuck handle", the video is loaded once by the new handle and plays, also from a file manager.

**P69-01 The moment after a change of video** — *Accept*: next, next, back within a second or two, then Home: every video resumes where it was (or at its start), its own tracks and
chapters show, subtitle files beside it load once.

**P68-01 Sliders and Resume** — *Accept*: Linux app: scrolling the subtitle settings with the finger on a slider changes nothing, a tap and a drag on it do. Android: the
"Resume video" tile, with the phone turned while it opens, plays the last video.

**P67-01 Taps, swipes, shaders** — *Accept*: double taps at both sides, three quick taps (20 s), swipe seek as before; a shader preset in Quality mode shows (its files
are unpacked by `ShaderFiles` now); the sound goes on or stops as set when the app is left.

**P66-01 A NAS out of reach, Linux phone** — *Accept*: play a video of an SFTP or SMB source, leave the Wi-Fi, open the app: the home screen shows at once and scrolls.

**P65-01 Refused access** — *Accept*: take the access to videos away in Android's settings, open the app, refuse twice: "Open settings" leads to the app's page; after
allowing it there and coming back, the library shows by itself.

**P64-01 Thumbnails** — *Accept*: the library shows its pictures as before, also after the app was closed and opened again; a video opened from the file manager
and one from the library both play (`PlayerViewModel` opens them in a simpler way).

**P63-01 Chosen tracks** — *Accept*: choose another audio track and subtitle in one episode: the next episode and the same one again use them; "Off" stays off
(`TrackMemory` came out of `PlaybackService`). Linux phone: A-B repeat with B before A; "End of video" while the video repeats.

**P62-01 Cut-off gestures** — *Accept*: swipe sideways, up and down on both halves, pinch, hold for fast playback: displays come and go as before. Linux phone: jump
in a video with the bar and with a double tap: the lock screen shows the new place.

**P61-01 A whole address as the server name** — *Accept*: add an SFTP source and type "sftp://user:password@server:port/folder" as the server name: it opens, and
Edit shows server, port, folder and user in their fields. Open a video with a subtitle file loaded by hand twice: the subtitle is there again (`openVideo` changed).

**P60-01 The TV and other videos** — *Accept*: with a real TV: play a video there, open another one on the phone, tap Stop in the TV notification: Continue
Watching has the first one where the TV was. Send a second video while the first plays there: the TV changes to it and keeps playing. Rename a copy while the TV
plays it, then seek: it plays on. Delete that copy: the TV stops.

**P59-01 Delete the playing video** — *Accept*: play a copy of a video, make it small, delete it in its folder: the mini player and the notification go, and it
is not in Continue Watching.

**P58-01 Settings pages in their own files** — *Accept*: Settings > Playback, Subtitles, Library and backup look and work as before (no change is meant).

**P57-01 Backup while playing** — *Accept*: with a video in the mini player, Settings > Library > Back up; restore that file: history, bookmarks and settings
are back. Also open a half-watched video and one from a folder with its own speed: place, speed and tracks as before (`OpenPlan` came out of `openVideo`).

**P56-01 The chosen subtitle stays** — *Accept*: choose the second of two saved subtitles, put another file before them (its name sorts first), open the video
again: the chosen one shows.

**P55-02 Library beside the mini player** — *Accept*: open a video from a file manager, press Home (mini player), tap the app's icon: the library fills the
screen and the video plays on in the small window. The notification still opens the same player.

**P55-01 Subtitles once** — *Accept*: give the app the folder Movies/Vibe Player as a subtitle folder and open a video saved with subtitles: each is listed once.

**P54-01 Rename while playing** — *Accept*: play a video, make it small (mini player), rename it in its folder, play on for a while and close it: Continue
Watching has it once, under the new name, at the new position.

**P53-01 TalkBack** — *Accept*: with TalkBack on, go through the library, the player's buttons and one panel: every button has a name in words.
`tools/shower_check.sh` still finds everything (the names are resource ids now).

**P52-01 Subtitles follow** — *Accept*: rename the saved video of P51-01: it still has its subtitles. Delete it: nothing is left in Movies/Vibe Player.

**P51-01 Subtitles come along** — *Accept*: save a network video that has "Name.srt" and "Name.en.ass" next to it, turn the network off, play it from
Movies/Vibe Player: both are in the subtitle list.

**P50-01 Lists of real servers again** — *Accept*: open the DLNA, WebDAV, web folder and Jellyfin sources in use: the same folders and videos as before.

**P48-01 Back while a server opens a video** — *Accept*: open a video on a slow SFTP or SMB server and press Back at once, a few times: the next one opens as fast as ever.

**P48-02 Swipes from the edge** — *Accept*: while a video plays, pull the notifications down from the top and go Back from both sides: brightness, volume and
the place in the video stay. A swipe that begins further in works as before.

**P48-03 Unlock button hides** — *Accept*: lock the screen: the button is gone after 3 seconds, a touch or Back shows it, and it unlocks.

**P47-01 Live channels and the seek bar** — *Accept*: on a live channel, touch the seek bar and press "previous" in the notification: it plays on.

**P47-03 Subtitle files next to a network video** — *Accept*: open a video from a WebDAV or web folder with two `.srt` files beside it and choose one. Change the
decoder: both are still listed and the chosen one is on. Leave and open the video from the folder again: it is on again.

**P47-02 Renamed video in the queue** — *Accept*: add a video to the queue, rename it, let the current video end: the renamed one plays.

**P47-04 Paused stays paused** — *Accept*: play music in another app, open a video paused, switch Efficient/Quality: the video stays paused at
its place and the music plays on.

**P46-03 Swipe to seek** — *Accept*: swipe slowly while it plays: it goes on from the time shown. A sideways swipe on a live channel changes nothing.

**P46-02 No password in the history** — *Accept*: open `http://me:secret@server/film.mkv`, leave, open it from Continue Watching and from the recent
links: it plays, and neither shows the password. A backup made then does not contain it.

**P45-06 Linux: hidden window, Up next, slow Jellyfin** — *Accept*: the smoke test's checks for these pass; on a phone, minimize during "Up next": the next
video waits, with its picture when you come back.
