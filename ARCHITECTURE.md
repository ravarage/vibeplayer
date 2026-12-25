# ARCHITECTURE

Anything marked **candidate** comes from general mpv/Android knowledge and is not yet checked against
this project's build. The task named next to it verifies it and replaces the text with the result.

## Repository layout
```
native/
  fetch.sh            clone mpv-android at the pinned commit into native/mpv-android (gitignored)
  build.sh            wrap the buildscripts: arm64 only, flags, copy .so into player/src/main/jniLibs
  patches/            patches applied to buildscripts (FFmpeg configure trim, flags); patches/ffmpeg/ and patches/mpv/ to those sources
  check_api.py        fails the build when a library needs a function that Android 8 lacks
app/                  :app    Compose UI, navigation, data layer, service
player/               :player Kotlin engine API + JNI bridge (C) + prebuilt .so (gitignored)
baselineprofile/      :baselineprofile (added in P7)
linux/                app for Linux phones (Python, GTK 4); no part of the Android build
tools/                device checks, benchmarks, release script
docs/                 BENCHMARK (P6/P8/P9 results), DEVICES, HARDWARE, BUILDING, ROADMAP, release notes
```
Application id and base package: `com.vibeplayer`.

## Packages
```
:player  com.vibeplayer.player
  MpvNative        JNI declarations only (thin, 1:1 with libmpv client API)
  PlayerEngine     the only class the app talks to; owns the mpv handle
  PlayerState      immutable state + separate position flow
  PlaybackMode     Efficient | Quality, Renderer: Vulkan | Gles, option tables
:app     com.vibeplayer
  ui.browser       folder list, video list, thumbnails
  ui.player        player screen, controls, gestures, pickers, debug overlay
  ui.settings      settings pages and search (SettingsRows: the row types)
  ui.net           Network screen and the browser of a saved source
  ui.theme         colors (Material You, or a fixed palette before Android 12)
  ui.common        VibeIcon, IconAction, empty states, action rows
  ResumeActivity   "Resume last video" for the app shortcut and the Quick Settings tile
  data.media       MediaStore repository
  data.db          Room database, DAOs, entities
  data.thumbs      thumbnail generator + disk cache
  data.prefs       DataStore settings
  data.subs        subtitle files: encodings, the ones next to a video
  data.backup      backup and restore
  net              P13: SFTP, SMB, FTP, WebDAV, HTTP, DLNA, M3U, Jellyfin; NetFileProvider hands files to mpv; TvRemote, FileServer, TvCast: a DLNA TV
  playback         PlaybackService (P5), MediaSession, queue, format detection, device profile and tuning (P15)
  diagnostics, profiling   how the app ended, ProfilingManager triggers (debug builds)
```

## JNI bridge
- Own small C file `player/src/main/cpp/mpv_jni.c` built with CMake, linking the prebuilt `libmpv.so`. Text goes through `text.h` (real UTF-8 in
  both directions, broken bytes become U+FFFD); `tools/native_test.sh` tests that part on any computer.
  Modelled on mpv-android's `MPVLib`, but handle-based rather than a global singleton so a second
  instance can generate thumbnails.
- Functions: `create`, `setOptionString` (pre-init), `initialize`, `command(String[])`,
  `setProperty*`, `getProperty*`, `observeProperty(name, format)`, `attachSurface(Surface)`,
  `detachSurface`, `destroy`.
- `JNI_OnLoad` passes the JavaVM to FFmpeg (`av_jni_set_java_vm`), required for MediaCodec.
- Surface: a JNI global ref to the `Surface` is passed to mpv through the `wid` option; on detach set
  `vo`/`wid` back so mpv releases it before the ref is deleted. Exact sequence verified in P1-03.
- One native **event thread** per handle loops on `mpv_wait_event` and calls two Kotlin callbacks:
  `onPropertyChange(name, value)` and `onEvent(id)`. No other native-to-Kotlin calls.
- Keep rules for these callbacks and `MpvNative` go in the consumer ProGuard file (needed by P7).

## Activities
- `MainActivity`: browser only (`setContent { BrowserRoot() }`).
- `ui.player.PlayerActivity`: the player. Own activity so PiP, orientation and immersive mode stay
  isolated from the browser. Receives `ACTION_VIEW` for `video/*` and an explicit intent from the
  browser. `configChanges` handles rotation and size changes without recreating the engine.

## Threading model
| Thread | Does | Must never |
|---|---|---|
| Main | Compose, surface callbacks, collects state | call blocking mpv functions (`getProperty`, sync commands). Only exception: `surfaceDestroyed` waits for the detach to finish, at most 1.5 s (`PlayerEngine.detachSurface`); on timeout the detach stays queued on the command thread |
| Player command thread (single-thread dispatcher in `PlayerEngine`) | all `command`/`setProperty` calls, init, destroy | touch UI |
| mpv event thread (native) | reads events, pushes values into `MutableStateFlow`s | call back into mpv synchronously |
| IO dispatcher | Room, MediaStore, thumbnail disk cache; ADPF hint session (P10-06: /proc thread scan, session calls, close) | |
| Thumbnail worker (limited to 2 parallel) | frame extraction | use the playback mpv handle |

**ADPF hint session (P10-06, setting "Performance hints (experimental)", default off).** `PerformanceHintController`
(app, owned by `PlaybackService`) holds one `PerformanceHintManager` session while a file plays and closes it on
pause, stop, file end, setting off and service destroy. Threads are found by `/proc/self/task/*/comm`: mpv names
them without an `mpv/` prefix; the session takes exactly `vo`, `core`, `demux`, `dec/video` plus every
`dav1d-worker` and FFmpeg frame thread `av:<codec>:df<n>` (`AdpfHintPolicy`, player). The set is re-read after
each mpv file-loaded event, also after reconfigure reloads, and each surface attach/detach
(`PlayerEngine.threadChangeSerial`) at 0, 1, 2 and 5 s, then every 10 s; a changed set goes to `setThreads`. Target = 1e9 / container fps
(60 fps fallback). mpv has no cheap per-frame work time, so once per second the controller reports the target,
or 1.5x the target when `frame-drop-count` + `decoder-frame-drop-count` rose (read bounded on the command
executor; no report when mpv does not answer). `setPreferPowerEfficiency(true)` only for zero-copy
`hwdec-current=mediacodec` (HEVC, VP9 rows), false for software (AV1) and copy-back. Overlay row `ADPF`.
Limits of this reporting (prescribed, kept simple): it never reports below the target, so a boost after a drop
second has no "work got cheaper" signal to decay on; and one report per second is far slower than the per-frame
reports HALs expect, so a vendor HAL may treat the session as stale between reports. A null A/B result may come
from this scheme rather than from ADPF itself. Unsupported (no service, null session, 3 throws in a row):
logged once per process (`VP-ADPF`), overlay "unsupported".

**HDR output (P10-09, setting "HDR output (experimental)", default off).** `HdrOutputPolicy.decide(setting, transfer,
renderer, vo)` (pure) is evaluated by `PlayerEngine.evaluateHdr` on the command thread at every load, setting change and
change of mpv `video-params/gamma` (which overrides the MediaExtractor hint in `ClipInfo.hdrTransfer`). Active only for
PQ/HLG on Vulkan + vo=gpu-next (docs/HDR.md); then mpv `target-colorspace-hint=yes`, else `auto` (mpv's default, so nothing
changes). `PlayerEngine.hdrDecision` drives `PlayerActivity.applyHdrWindowMode`: `Window.colorMode` HDR plus
`desiredHdrHeadroom`; SDR/0 when inactive, in PiP and in onDestroy. A Vulkan -> GLES fallback reloads the file, which
re-evaluates to off (renderer GLES). Overlay row `HDR`; logcat tag `VP-HDR`.

## Player state to Compose
- `PlayerEngine.state: StateFlow<PlayerState>` for values that change rarely: paused, duration,
  tracks, selected track ids, video size, speed, `hwdecCurrent`, buffering, error, end of file.
- `PlayerEngine.position: StateFlow<Long>` (ms) is separate, so only the seek bar and time label
  recompose on ticks. Position observation is paused while controls are hidden.
- `PlayerEngine.stats: StateFlow<Stats>` (drop counts, fps) is only observed while the debug overlay
  is open.
- UI sends intents through `PlayerEngine` methods (`play`, `pause`, `seekTo`, `setTrack`, ...). The
  UI never reads mpv properties directly; state is driven by `observeProperty` only.
- Ownership: P1 to P4 a `PlayerViewModel` owns the engine. From P5 the `PlaybackService` owns it and
  the ViewModel binds to the service; the UI contract (the three flows) does not change.

## PiP, Background Audio, and Lifecycle Decisions (P5)
- **Engine & Service Ownership**: From P5, `PlaybackService` is a foreground service (`mediaPlayback`) that owns the `PlayerEngine`, media session, notification, playlist tracking, and position persistence. `PlayerViewModel` binds to the service and proxies flows/actions. When only the browser is open or playback stops and no clients are bound, the service stops itself and releases the engine (no engine alive when idle).
- **PiP vs Background Audio Decision**:
  - **Home gesture / App switch while playing**: Enters Picture-in-Picture automatically via `autoEnterEnabled(!paused && hasDuration)`. The video shrinks into a floating window and continues playing video and audio.
  - **Back gesture / Screen off (leaving player)**:
    - **Background Audio ON**: Playback continues uninterrupted in `PlaybackService`. When the activity stops and the surface is destroyed, `VideoSurface.surfaceDestroyed` calls `PlayerEngine.detachSurface()`, setting mpv property `vo=null` and `wid=0`. Video frame decoding and GPU rendering stop completely (0 GPU overhead), while audio keeps playing via `ao=audiotrack`. The foreground media notification and MediaSession remain active. When the user returns to the player, `surfaceCreated` calls `PlayerEngine.attachSurface()`, re-enabling `vo=gpu` and `vid=auto`, which instantly restores picture without re-seeking or buffering.
    - **Background Audio OFF**: The player pauses on `onStop()`. Unbinding the activity leaves `boundClients == 0`, prompting `PlaybackService` to stop itself, cancel the notification, and release the engine.
  - **PiP Dismissal / Close**: When the user closes the PiP window (via the 'X' button or flinging it away), Android stops the activity while in PiP (`onStop` with `isInPictureInPictureMode == true`). The activity explicitly pauses playback on PiP close. Because playback is paused and unbinds, `PlaybackService` stops itself even if background audio is enabled.
- **Audio Focus & Becoming Noisy**:
  - `PlaybackService` manages `AudioManager` audio focus requests (`AUDIOFOCUS_GAIN`) with media usage and movie content type.
  - Focus loss permanent (`AUDIOFOCUS_LOSS`): pauses playback immediately and drops focus.
  - Focus loss transient (`AUDIOFOCUS_LOSS_TRANSIENT` / `CAN_DUCK`): pauses playback and flags `resumeOnFocusGain = true`. When focus is regained (`AUDIOFOCUS_GAIN`), playback resumes automatically. User-initiated pause/play clears the transient resume flag.
  - Becoming noisy (`ACTION_AUDIO_BECOMING_NOISY`): receiver registered while actively playing pauses playback when headphones or Bluetooth audio disconnects.
- **Task Removal (`onTaskRemoved`)**:
  - Swiping the app away from recent tasks calls `Service.onTaskRemoved`.
  - If background audio is enabled and playback is actively playing, the foreground service and notification persist so the user can continue listening.
  - If background audio is disabled, or if playback is paused / reached EOF, the service saves position snapshot, dismisses the notification, and stops itself to avoid zombie processes.
  - Two cases with background audio on (P43): while Up next counts down the service stays, in the foreground, or Android would not let it
    start the next episode; a video that failed (`PlayerState.error`) counts as ended, because mpv still says "not paused" then.
  - The service may still play the last video while the player opens another: `ShownVideo` keeps the one asked for until it is handed over (P44).
    A player that Android makes anew attaches to the running service, or opens the file saved in its state, never the first intent's video.
  - `FLAG_KEEP_SCREEN_ON` is held while playing and for five minutes of pause, on Linux the idle inhibitor likewise.

## Playback modes
Common options: `ao=audiotrack`, `vd-lavc-threads=0` (auto; P1-07 confirms dav1d uses all 8 cores),
`hwdec-codecs=h264,hevc,vp9`, plus `av1` on phones with a hardware AV1 decoder (P15); elsewhere AV1 decodes in
software with dav1d.

| | Efficient, path A | Efficient, path B | Quality |
|---|---|---|---|
| vo | `mediacodec_embed` | `gpu` | `gpu-next` |
| context | none (decoder renders to the surface) | `gpu-context=android` (GLES) | Vulkan: `gpu-api=vulkan`, `gpu-context=androidvk`; GLES: `gpu-api=opengl`, `gpu-context=android` |
| hwdec | `mediacodec` | `mediacodec` (zero-copy interop) | `mediacodec-copy` |
| scaling | by the system compositor | cheapest: `profile=fast`, no deband, no dither | default or shader presets (P8) |
| shaders | never | never | optional (P8) |

- **Efficient mode candidate paths evaluated (P1-06, P1-10).**
  - Path A (`mediacodec_embed`): lowest overhead for plain hardware streams, but cannot render libass subtitles or OSD, and cannot display software fallback frames (e.g. Hi10P).
  - Path B (`gpu` on GLES): zero-copy interop (`aimagereader` / `mediacodec`) verified on Snapdragon 778G with 0 dropped frames; correctly renders styled ASS subtitles (embedded fonts, positioning, karaoke) and supports seamless in-place software fallback.
- **Default is Path B** (confirmed by P1-06 and P1-10 benchmark results in docs/BENCHMARK.md; ASS subtitles and software fallback are hard requirements).
- **Software fallback**: mpv falls back to software when hwdec init or decoding fails
  (`hwdec-current` becomes `no`) when the vo is `gpu`/`gpu-next` (**candidate**, P1-07). On path A the
  engine must detect the failure and `reconfigure()` onto path B options at the same position.
  The engine exposes the fallback in `PlayerState`.
- **Mode or renderer switch**: `vo`, `gpu-api` and `gpu-context` cannot change on a live output.
  `PlayerEngine.reconfigure()` saves position and tracks, destroys and recreates the handle with the
  new option table, reloads the file and seeks.
  External subtitles added with `sub-add fdclose://N` (P4-14) die with the old handle; the engine keeps
  each one's content URI per file and, at the reload's file-loaded, reopens it through `pathReopener`
  and adds it again (selected only if it was the selected subtitle). A caller that derives a new
  configuration from the current one (thermal step-down) starts from `latestRequestedConfig`, so it
  never undoes a queued Vulkan -> GLES -> software fallback.

## Vulkan status update (2026-10-13)
**User decision 2026-10-14 (supersedes the GLES-default notes below; implemented in P6-07): one phone, so the configuration is chosen BEFORE opening from a per-format table of what was measured best on it (Vulkan where it measured best and is available); fallback chain Vulkan -> OpenGL ES -> software only as a safety net. See TASKS.md P6-07.**

### Other phones (P15)
`FormatProfileTable.resolve` takes its row from `DevicePolicy.candidates`: the measured table on the chip it was
measured on (SM7325), otherwise a list built from this phone's decoders and GPU (`DeviceProfile`, read by the
app's `DeviceProfiler`). With the `default` table, Efficient mode and renderer Auto, `PlaybackTuning` picks from that
list by the dropped frames `PlaybackTuner` counted earlier. With a driver hash that has its own rows nothing is
tuned. `resolve(software = true)` replaces the decoder by the user's choice. docs/DEVICES.md has the rules.

The Linux phone app in `linux/` (P16, P17-02) is separate code (Python, GTK 4, libmpv) with the same screens. `linux/tests/test_logic.py`
compares its limits, version, palette, icons, equalizer presets, shader chains, setting names and defaults with the Kotlin
sources; icons come from the vector drawables through `linux/tools/make_icons.py`. linux/README.md has its modules.

### Android versions (P17-01)
minSdk 26, targetSdk 37. Calls above 26 sit behind `Build.VERSION.SDK_INT` tests or in classes marked `@RequiresApi` that are only
made on a new enough version; lint's NewApi check covers both. `VibeTheme` uses `FallbackColors` below 31. The Linux app has the
same palette. Screens are drawn again at SDK 26 by `OlderAndroidScreensTest`. The list by version: docs/DEVICES.md.

### Per-format best configuration table (P6-07, data since P6-06)
The table was measured on one phone, OS, and GPU (Snapdragon 778G / Adreno 642L). The app identifies the video format cheaply before opening and selects the configuration measured as best.

The table is data, not code: `player/src/main/assets/format_table.json`, generated by `tools/bench/make_table.py` from the benchmark results (the "Power comparison" section of docs/BENCHMARK.md or the runner's `benchmark.csv`) plus `tools/bench/table_notes.json` (rule tolerances, clip -> format, exclusions, rows for formats the benchmark does not cover). It holds one table per Vulkan driver hash (first 16 hex digits of sha256 of `vulkan.adreno.so`) and a `default` table (a copy of the newest measurement) for a driver that matches none. `FormatTableLoader` (app) installs it on a background thread at activity/service start; the driver is hashed once per driver build (`Build.FINGERPRINT` + mtime) and the hash kept in preferences. Constants in `FormatProfileTable` are only the fallback before the install. A new driver build: re-run the benchmark, `make_table.py`, rebuild; no code change.

Rule (user, 2026-10-14): smoothest first (steady drops within 5% of the fewest count as equal, so HEVC's 1241 vs 1207 is a tie and AV1's 385 vs 362 is not), then lowest battery current (within 2% equal), then lowest CPU; ties go to lower power. A row whose renderer is Vulkan also carries a `gles` block, the same rule over the OpenGL ES rows, used when Vulkan is unavailable or the user picks OpenGL ES; `gpu-next` is never carried over to GLES unmeasured.

Shipped table (driver `c0b92d25178c8b21`, P6-08, unplugged, 60 s per row):

| Format | Decode (`hwdec`) | Renderer | `vo` | Without Vulkan | Why (measured) |
|---|---|---|---|---|---|
| H.264 8-bit | copy-back (`mediacodec-copy`) | Vulkan | `gpu-next` | GLES `gpu`, copy-back | 0 drops at 549 mA (GLES zero-copy 637 mA, GLES copy-back 720 mA); zero-copy excluded for start stalls (B-08) |
| H.264 10-bit (Hi10P) | software (`no`) | Vulkan | `gpu` | GLES `gpu`, software | No hardware decoder on the 778G (not re-measured) |
| HEVC 8/10-bit | zero-copy (`mediacodec`) | OpenGL ES | `gpu` | (same) | 1241 drops vs 1207 on Vulkan (equal within 5%) at 604 mA vs 1254 mA, 29% vs 117% CPU |
| VP9 | zero-copy (`mediacodec`) | OpenGL ES | `gpu` | (same) | 0 drops at 339 mA vs 794-1026 mA |
| AV1 (any) | dav1d software, all cores (`no`) | Vulkan | `gpu` | GLES `gpu`, software | Fewest drops: 362 vs 385 (gpu-next) and 918 (GLES) |
| other (network, unknown) | copy-back (`mediacodec-copy`) | OpenGL ES | `gpu` | (same) | Not measured (P15; software before). mpv uses the hardware decoder if the codec has one; above 1440p the engine switches to zero-copy once the size is known |

**Frame rate and priority (P34).** `native/patches/ffmpeg/0001` adds the decoder options `frame_rate` and `priority` to FFmpeg's MediaCodec
wrapper. Phones other than the reference chip get both next to `operating_rate` (`OperatingRate.loadOption`), as Android's own players set them.
On the reference chip they wait for a battery test: `mpv_opts 'vd-lavc-o=operating_rate=60,frame_rate=24,priority=0'` against the default.

**Frames straight to Vulkan (P35).** `native/patches/mpv/0001` adds `hwdec_aimagereader_vk`: the decoder draws into an AImageReader and each
buffer is imported as a Vulkan image. Where the driver names the format (NV12, P010) mpv reads the planes; otherwise a small compute pass turns
them into RGB first. `DecodeMode.MEDIACODEC_VULKAN` is `hwdec=mediacodec,mediacodec-copy`, so a driver without the import copies as before. Used
with renderer Vulkan chosen by hand above 1440p, and as a trial on phones other than the reference chip. Everything else on Vulkan still copies.

**Old formats (P34).** VP8, MPEG-2 and MPEG-4 (`DevicePolicy.OLD_FORMATS`) have built-in rows with software decoding. Choosing the hardware in the
settings is stored as `DecoderChoice.COPY`; only then their codec is added to `hwdec-codecs`, so links and files nobody chose for stay in software.
The Linux app has the same rule (`hardware.OLD`).

**MediaCodec operating-rate hint (P6-08 fix, decision 2026-10-15).** FFmpeg's MediaCodec wrapper sets neither
`frame-rate` nor `operating-rate`, so the vendor codec chooses its own clocks; for HEVC Main10 4K 60 fps that
was far below real time as mpv drives it (1027 VO drops in 25 s), and `vd-lavc-o=operating_rate=120` removed
every drop (docs/BENCHMARK.md, "HEVC 10-bit 4K drops", device A/B). Every row of the table carries an
`operatingRate` policy (`auto` or `off`; `make_table.py` writes `off` for rows that never decode with
MediaCodec, otherwise the policy from `table_notes.json`). With `auto`, every file decoded with
`mediacodec` or `mediacodec-copy` gets the loadfile option `vd-lavc-o=operating_rate=<n>`, file-local, so
the next file never inherits it. The rule is the pure `OperatingRate.hint` (player): n = 2 x the container
frame rate (`MediaExtractor` `KEY_FRAME_RATE`, read by `VideoFormatDetector.detectClip` with the format
detection; rates <= 0 or above 480, i.e. VFR timebases, count as unknown), rounded up and clamped to 60..240;
with an unknown frame rate n = 120 for clips >= 4K (longest side >= 3840) or 10-bit HEVC, otherwise no hint.
The detection result travels with the load request, so reconfigure, Vulkan -> GLES fallback and stall
reloads keep it. **Where the option lands (2026-10-15 source check, after the device log showed
`[vd] AVOption 'operating_rate' not found` twice on an H.264 load):** mpv 0.41 has no per-decoder variant of
`vd-lavc-o`; `init_avctx` applies the whole list to every AVCodecContext it opens (`video/decode/vd_lavc.c:837`):
the first hwdec attempt, each `force_fallback` (665-675, called from `reinit` 696-700, the decode-error path
1293-1303 and the VO format fallback `VDCTRL_FORCE_HWDEC_FALLBACK` 1385), and every `VDCTRL_REINIT` after a
runtime `hwdec`/`hwdec-codecs` change (`player/command.c:7989`). Only FFmpeg n9.0.2's MediaCodec decoders
(`h264/hevc/mpeg2/mpeg4/vp8/vp9/av1_mediacodec`, all compiled in) have the AVOption: `libavcodec/mediacodecdec.c:601-602`,
INT 0..INT_MAX (so 60..240 are all valid; a bad value would print "Could not set AVOption", not "not found"),
read once in `mediacodec_decode_init` (441-442) into the MediaFormat key `operating-rate`. `av_opt_set(..,
AV_OPT_SEARCH_CHILDREN)` searches only the opened codec's own private class (`libavcodec/options.c:51-57`), so the
"not found" line proves that a non-MediaCodec context (software `h264`, `hevc`, `libdav1d`, ...) was opened during
that load. It is not fatal: `mp_set_avopts` (`common/av_common.c:384-392`) only logs and returns -1, and
`init_avctx` ignores the result; the option cannot cause a fallback, it only reports one (or a software
decode). Each software context logs it once, so two lines mean two software opens in that load (for example
MediaCodec failing, then a reinit). The engine therefore sets the option only when mpv will pick MediaCodec
first, decided by the pure `OperatingRate.mediaCodecOpens` from the values **on the mpv handle** (not the
requested profile): `hwdec` last set on the handle (option table at init, `setHwdec` from the `force_hwdec`
extra, B-08 `hwdec=no`), the codec on `hwdec-codecs` (mirror of `hwdec_codec_allowed`, vd_lavc.c:443; the app
sets `h264,hevc,vp9`, and `av1` only where the phone has a decoder), a format with a MediaCodec decoder (not Hi10P, not `other`), and not
plain `mediacodec` on Vulkan (a driver without the P35 import: "Could not create device", software; `MEDIACODEC_VULKAN` names the copying
decoder too, so it gets the hint). What is left: an
in-file MediaCodec failure (configure/start error, decode errors during probing) still falls back to software,
and that software context logs the line once per open; the line is kept as the visible sign of that fallback.
A debug `mpv_opts`
that sets `vd-lavc-o` disables the per-file hint (device A/B baseline: `vd-lavc-o=operating_rate=0`, which
FFmpeg treats as unspecified). Cost: the hint raises decoder clocks (+9 points app CPU in the A/B); the
battery cost on battery power is not measured yet (TASKS.md P6-08).

A zero-copy row forced onto Vulkan (renderer setting Vulkan) uses copy-back up to 1440p and the direct Vulkan way above it (P35). The P6-08 section does not record the runner mode; copy-back rows most likely ran with the runner's default `mode=quality` (no `profile=fast`). Efficient mode keeps `profile=fast`, so the H.264 Vulkan row in efficient mode is that configuration plus `profile=fast` (cheaper; to be confirmed by the device pass).

- **Quality mode override**: Overrides the renderer column with `gpu-next` on Vulkan (else GLES) and copy-back for hardware formats; the table only drives efficient mode.
- **Copy-back size limit** (2026-10-23): with renderer Auto or OpenGL ES, a copy-back decode of a clip above 2560x1440
  (size from format detection) becomes zero-copy on OpenGL ES (`gpu-next` in Quality mode), in both modes. Copy-back
  cannot carry 4K: `hevc10_4k.mp4` (4K 60 fps 10-bit, Quality, 40 s) dropped 47.8 frames/s on Vulkan, 24.9 on GLES,
  0.0 zero-copy on GLES `gpu-next` (app CPU 39 % vs 123 %); 30 min runs 48.5 and 29.9/s. Renderer set to Vulkan keeps
  copy-back. Vulkan-only shaders (Anime4K, FSRCNNX, RAVU) are off for such clips; they upscale, and these sources are
  larger than the screen. Frame rate does not save copy-back at 4K (generated clips, 30 s): HEVC 10-bit 4K24
  2.4 drops/s on Vulkan copy-back (CPU 91 %) vs 0 zero-copy (17 %); H.264 4K30 8.8/s (101 %) vs 0.1/s (22 %). So the rule
  is by size, not pixel rate; experimental HDR output (Vulkan only) therefore needs renderer Vulkan for 4K clips, and
  plays with those drops. H.264 4K zero-copy start stalls (B-08 concern): 0 of 20 cold opens (tools/stall_test.sh).
- **Fast format detection**: `VideoFormatDetector` uses Android `MediaExtractor` off the main thread in parallel with engine initialization (`Dispatchers.IO`), extracting MIME, profile, and bit depth under ~5-15 ms (well within the 50 ms budget). Falls back to `other` on error or timeout.
- **Vulkan driver availability**: Probed and cached per driver build (`Build.FINGERPRINT` + `vulkan.adreno.so` mtime; never the 1.1 feature flag). Reset on driver update.
- **Safety net chain**: Vulkan -> OpenGL ES -> software (`hwdec=no`) at the exact same position with one short on-screen message (`_onScreenMessage`), `VULKAN-FAIL` / `GLES-FAIL` log lines, and remembered format failures on this driver build so subsequent opens of that format immediately avoid Vulkan.
- **Renderer setting**: `Auto (default)` / `Vulkan` / `OpenGL ES`. One-time DataStore migration moves old default `OPENGL` users to `AUTO`.
- **Debug overlay**: Displays the chosen row description (`ROW: ...`, ending in `[table <driver hash or default>]`) and selection reason (`REASON: ...`).
- **Debug intent extras**: `force_vulkan_failure=true` and `force_gles_failure=true` test the safety chain.

**User note 2026-10-13: the Vulkan 1.3 driver on the phone is the user's own port and is not finished.** Keep Vulkan support in the app and the Vulkan-enabled libraries as the default build, but treat the Vulkan renderer as experimental: OpenGL ES stays the default renderer for every mode unless the P6 benchmark and a stability run show Vulkan is at least as good, the automatic fallback to GLES is mandatory, and a Vulkan failure (init error, device lost, corruption, crash in `vulkan.adreno.so`) is to be reported to the user with the log lines, since it is useful for their driver work, not treated as an app bug to work around silently. The driver may change between sessions: re-read its version (`cmd gpu vkjson`) at the start of any P6 task and record it next to every benchmark number.

**Decision (reviewer, 2026-10-13): Vulkan works on the new driver (P6-00b), so the default libraries in `player/src/main/jniLibs` are now the Vulkan-enabled build** (`native/build.sh` defaults to `VULKAN=1`; the other variants are listed under Native build). Playback options always name `gpu-api` and `gpu-context` explicitly, so GLES modes are unaffected. Which renderer is the default is decided by the P6 benchmark.

The phone's Adreno 642L Vulkan 1.3 driver was re-probed with P6-00b on 2026-10-13. `VULKAN=1
native/build.sh` built mpv v0.41.0/libplacebo v7.360.1 with Vulkan and shaderc at `-O2`; all seven
arm64 libraries total 103,236,584 bytes (98.46 MiB), including a 15,504,848-byte `libmpv.so`.

Both Vulkan outputs initialized and rendered H.264 hardware decode and AV1 software decode:

```
[vo/gpu-next/vulkan] Initializing GPU context 'androidvk'
[vo/gpu-next/libplacebo] GPU 0: Adreno (TM) 642L v1.3.295 (integrated)
[vo/gpu-next/libplacebo] Device Name: Adreno (TM) 642L
[vo/gpu-next/libplacebo] API version: 1.3.295
[vo/gpu-next/libplacebo] Driver name: Qualcomm Technologies Inc. Adreno Vulkan Driver
[vo/gpu-next/libplacebo] Initialized SPIR-V compiler 'shaderc'
[cplayer] VO: [gpu-next] 3840x2160 yuv420p10
[vd] Selected decoder: libdav1d - dav1d AV1 decoder by VideoLAN
[VP] onPropertyChange: hwdec-current = no
```

`vo=gpu` emitted the equivalent `[vo/gpu/vulkan] Initializing GPU context 'androidvk'`, the same
Adreno/API/driver values, and `[cplayer] VO: [gpu] 1920x1080 nv12`. Its H.264 run reported
`hwdec-current = mediacodec-copy`.

The OpenGL control initialized `[vo/gpu-next/opengl]` with `gpu-context=android`; its log reports
`GL_VERSION='OpenGL ES 3.2 V@0530.57 ...'`. All six 20-second media/configuration runs passed
`tools/check_video.py` with a moving picture. Frame drops at the 20-second stats read were:

| `vo` / API / context | H.264 `ichiban.mp4` (`hwdec-current`; drops / decoder drops) | AV1 `av1_4k.mp4` (`hwdec-current`; drops / decoder drops) |
|---|---|---|
| `gpu-next` / Vulkan / `androidvk` | `mediacodec-copy`; 7 / 0 | `no` (`libdav1d`); 517 / 0 |
| `gpu` / Vulkan / `androidvk` | `mediacodec-copy`; 0 / 0 | `no` (`libdav1d`); 359 / 0 |
| `gpu-next` / OpenGL ES / `android` (control) | `mediacodec-copy`; 0 / 0 | `no` (`libdav1d`); 565 / 0 |

`tools/check_video.py` reported `VIDEO VISIBLE` for all six: `gpu-next`/Vulkan H.264 80.0% non-black,
79.7% changed; AV1 64.6% / 51.8%; `gpu`/Vulkan H.264 82.3% / 67.4%, AV1 61.3% / 56.4%; GLES
control H.264 55.4% / 4.8%, AV1 81.8% / 80.6%.

Saved AV1 screenshots (`/tmp/P6-00b_gpu-next-vulkan_av1.png`,
`/tmp/P6-00b_gpu-vulkan_av1.png`, `/tmp/P6-00b_gpu-next-opengl_av1.png`) showed a moving picture with
no clear tearing or black frames. Vulkan AV1 screenshots contain large purple title artwork; it
appears to be part of the clip, but the runs resumed at different positions, so they are not
frame-matched comparisons. Other apps were concurrently using the device and their PiP windows or
controls appear in some captures. The GLES AV1 clip reached EOF after its 20-second sample and
autoplayed another AV1 file; only after that, libplacebo logged `Failed generating/uploading block
offsets LUT!` while opening the next file. No GPU-context initialization failure was seen during the
timed samples.

Keep the system Vulkan feature flag caveat: `android.hardware.vulkan.version` still reports 1.1.0,
so **never gate on `PackageManager.FEATURE_VULKAN_HARDWARE_VERSION`**. Select Vulkan by initializing
the context (cache per driver build) and fall back to GLES if it fails. The driver can change with a
system update, so GLES remains a required fallback. The older section below records the previous
1.1 probe.

## Vulkan status (probe 2026-10-12, task P6-00)
**Decision (reviewer, 2026-10-12): Vulkan is not usable on this device; every mode uses OpenGL ES.** The default native build does not include Vulkan: the patch lives in `native/patches/optional/0004-vulkan-shaderc.patch` and `fetch.sh` does not apply it (it doubles libmpv.so to 15 MB). In the default build `gpu-context` offers only `android` and `gpu-api` only `opengl`; ignore `androidvk`/`vulkan` in the options table below. P6 compares `gpu-next` vs `gpu` on GLES.

Vulkan support was enabled in the native build (libplacebo v7.360.1 + shaderc 2022.3 from NDK r30 + mpv v0.41.0 via patch `0004-vulkan-shaderc.patch`). The built `libmpv` successfully exposes `gpu-context=auto,android,androidvk` and `gpu-api=auto,opengl,vulkan`.

During device probe on redwood (Adreno 642L), `vo=gpu-next` with `gpu-api=vulkan`, `gpu-context=androidvk` failed to initialize because libplacebo requires Vulkan 1.2 minimum, whereas the device driver provides Vulkan 1.1.128:
```
[vo/gpu-next/vulkan] Initializing GPU context 'androidvk'
[vo/gpu-next/libplacebo] Initialized libplacebo v7.360.1 (v7.360.1) (API v360)
[vo/gpu-next/libplacebo] Creating vulkan instance with extensions:
...
[vo/gpu-next/libplacebo] Probing for vulkan devices:
[vo/gpu-next/libplacebo]     GPU 0: Adreno (TM) 642L v1.1.128 (integrated)
[vo/gpu-next/libplacebo]            uuid: 43:51:00:00:05:00:00:00:7B:02:50:00:0A:00:7B:02
[vo/gpu-next/libplacebo] Found no suitable device, giving up.
[vo/gpu-next/libplacebo] Failed initializing vulkan device
[vo/gpu-next] Failed initializing any suitable GPU context!
[cplayer] Error opening/initializing the selected video_out (--vo) device.
```

**Root cause**: In `libplacebo` (`src/include/libplacebo/vulkan.h:27` and `src/vulkan/context.c:1071`), `#define PL_VK_MIN_VERSION VK_API_VERSION_1_2`. During physical device enumeration, devices where `apiVersion < PL_VK_MIN_VERSION` are rejected with `PL_DEBUG(vk, "      -> excluding due to too low API version")`, resulting in `pl_vulkan_choose_device` returning NULL.

**Re-scoping**: Per TASKS.md P6-00, since Vulkan cannot initialize on this device due to the Vulkan 1.1 hardware/driver limitation, tasks P6-02, P6-04, and P6-05 are re-scoped to compare `vo=gpu-next` vs `vo=gpu` on OpenGL ES.
OpenGL ES playback was verified after the rebuild:
- `vo=gpu` (`gpu-api=opengl`, `gpu-context=android`, `hwdec=mediacodec`): functional and smooth.
- `vo=gpu-next` (`gpu-api=opengl`, `gpu-context=android`, `hwdec=mediacodec-copy`): functional and smooth.

**Future Vulkan (user note 2026-10-12):** the phone may later get a driver with Vulkan 1.2 or 1.3. The renderer choice stays in the design: at runtime Vulkan is offered only if the device reports 1.2+ and libmpv was built with it (`VULKAN=1 native/build.sh`). Until then nothing may depend on Vulkan.

## Surface handling (required sequence, from mpv-android)
- Attach: set `wid` to the surface ref, then set property `vo` to the mode's vo (and `force-window=yes`).
- Detach: set property `vo=null` and `force-window=no` **first**, wait for it to take effect, then set
  `wid=0` and delete the global ref. The P0-10 code deletes the ref while the vo may still be drawing;
  P1-03 must fix this.

## Confirmed mpv options
_Filled by P0-09 and updated by P6-00 from the built libmpv._

| Option | Confirmed values / choices | Notes |
|---|---|---|
| `vo` | `gpu-next`, `gpu`, `mediacodec_embed`, `libmpv`, `null`, `image`, `tct`, `kitty`, `lavc` | Primary output is `gpu` or `gpu-next` |
| `hwdec` | `mediacodec`, `mediacodec-copy`, `auto`, `auto-safe`, `auto-copy`, `no` | Confirmed `mediacodec` and `mediacodec-copy` accepted |
| `gpu-context` | `auto`, `android`, `androidvk` | `android` for GLES EGL window context; `androidvk` built & confirmed (requires Vulkan >= 1.2) |
| `gpu-api` | `auto`, `opengl`, `vulkan` | GLES 3.2 on Adreno 642L; Vulkan built & confirmed (requires Vulkan >= 1.2) |
| `ao` | `audiotrack`, `aaudio`, `opensles`, `null`, `pcm`, `lavc` | Native Android audio outputs |

## Decoders and demuxers
_Filled by P0-09 from the built libmpv (`decoder-list`, `demuxer-lavf-list`, `encoder-list`)._

- **Decoders (507 total)**:
  - AV1: `libdav1d` (software via dav1d 1.5.5), `av1_mediacodec` (hardware)
  - Hardware: MediaCodec video decoders (`h264_mediacodec`, `hevc_mediacodec`, `av1_mediacodec`, `vp9_mediacodec`, `vp8_mediacodec`, `mpeg2_mediacodec`, `mpeg4_mediacodec`), audio decoders (`aac_mediacodec`, `mp3_mediacodec`, `amrnb_mediacodec`, `amrwb_mediacodec`)
  - Software video: `h264`, `hevc`, `vp9`, `av1`, `mpeg4`, `mpeg2video`, `vc1`, etc.
  - Software audio: `ac3`, `eac3`, `dca` (DTS), `truehd`, `aac`, `flac`, `opus`, `vorbis`, `mp3`, etc.
  - Subtitles: handled via libass / internal mpv subtitle demuxers.
- **Demuxers (367 total)**:
  - Broad demuxer coverage: `matroska`/`webm`, `mov`/`mp4`/`m4a`/`3gp`, `mpegts`, `avi`, `flv`, `hls`, `dash`, `aac`, `ac3`, `flac`, `mp3`, `ogg`, `srt`, `ass`, `vobsub`, etc.
- **Encoders & Muxers**:
  - `encoder-list`: `[]` (0 encoders)
  - FFmpeg muxers: disabled (0 muxers)

## Keys and saved frames (P19)
- `PlayerActivity.dispatchKeyEvent` asks `PlayerKey.of` before the views see a key, except while a panel is open or the player is
  locked. Arrows of a remote or gamepad belong to the buttons while the controls show. Volume and media keys stay with Android.
- `PlayerActivity` started without a video while nothing plays (an old notification) opens the library and closes (P20).
- `PlayerEngine.copyFrame` reads the surface back with `PixelCopy` (the libmpv build has no image encoders), cropped to the video;
  `FrameSaver` writes it through MediaStore: AVIF from the AV1 encoder of the phone (`AvifFile`, androidx.heifwriter, Android 14 and
  newer; the file is read back before it counts), else PNG. Linux: mpv writes it with the AV1 encoder of FFmpeg, else PNG.

## Saving network videos (P22)
- `Downloads.shared` holds the list; `DownloadService` (foreground, `dataSync`) copies one after the other and stops when none waits.
  Taking an item off the list cancels it. The list lives in memory: a killed app forgets it, and MediaStore drops the pending file.
- Bytes come through `RandomReader`: the same readers as playback for SFTP, SMB and FTP, `HttpFile` for addresses (Range requests).
  `Downloads.copy` tries again where it stopped; a server without ranges or without a size fails rather than leave a wrong file.
- `VideoTarget` writes to Movies/Vibe Player (MediaStore, a hidden `.part` file before Android 10). Linux: `downloads.py`.

## Jellyfin and network pictures (P23, P24)
- `SignIns`: an address with a sign-in is written to the disk without its password (`computeKey`, recent links); that is encrypted in its own
  preferences file, which is not in the backup, and put back in `NetLauncher.resume` and "Open a link". `Http.open` sends it, mpv does it itself.
  Linux: `passwords.py` (keyring), `Window.signed_in`.
- `com.vibeplayer.player.Log` is the only way to the log: it takes the user and password out of every address in a line.
- `Jellyfin.Session` signs in with the stored (encrypted) password, keeps the token in memory and signs in again when it is refused.
  Checked against a real 12.4 server; addresses that moved in 10.9 fall back to the old ones.
- A video's address is `<server>/Videos/<id>/stream?static=true&name=<title>`: no secret in it, so it can be the history key; the server
  ignores `name`. `NetRepository` finds the source again from it.
- Watched state: a `WatchState` from the server and this phone's `file_settings` row both have a time; the newer one counts, in the list
  (`Watched.of`) and when a video opens. Each position save is reported (`Sessions/Playing/Progress`, `Stopped` when leaving); a failed
  report is not repeated. A mark removed on another device has no time there, so this phone's own note stays.
- `NetPictures` puts posters and frames through the library's `ThumbnailCache`; failures are not kept on disk. Frames come from
  Android's retriever only, so a format it cannot read keeps its icon. Linux: `jellyfin.py`, `thumb.py`, passwords in the keyring (libsecret).

## Playing on a TV (P36)
`TvRemote` steers a DLNA MediaRenderer (AVTransport over SOAP), `FileServer` hands it the one open file over HTTP with byte ranges, `TvCast` runs
both and follows the TV's position once a second; `TvService` (foreground, mediaPlayback) keeps that alive with the app closed. The file server
listens only while a TV plays, only on the address towards the TV, and only answers for a path with 128 random bits. The file is read
through `RandomReader`, so SFTP, SMB, FTP and signed-in web sources pass through the phone and no password leaves it. A stream without a size is
fetched by the TV itself, and refused when its address or headers hold a sign-in. A TV can seek only once it plays, so the start position is sent
then. An SRT file chosen in the player is read at the start (2 MB at most) and served next to the video (P38). `PlaybackService` does not stop itself meanwhile, so that it can save where the TV stopped.
When the TV stopped at the end (`Status.atEnd`, not somewhere in the middle by its own remote), `PlaybackService.nextForTv` opens the next video here,
paused, and `TvService` sends that one: tracks, subtitle and history follow the same way as on the phone. Linux: `tv.py`, the same rules; the window hides
instead of closing while a TV plays.

## Straight to the screen (P37)
`DecoderChoice.DIRECT` is path A of the table above, off by default and by the user's choice only, in Efficient mode and for videos the hardware decodes.
The surface keeps a fixed size (`setFixedSize`) and Android scales it to the view: with a surface that changed size under the decoder, the
picture kept its old width and was cut off (seen on Android 14).
The surface then holds the bare video, so the app does what mpv's renderer did: `VideoSurface` gives the surface the shape, zoom and position of
the picture (`DirectOutput.place`), and `PlainSubtitles` draws mpv's `sub-text` and `secondary-sub-text` without their styles. Whatever else needs the
graphics chip (`DirectOutput.problem`) goes back to path B for this file through `PlayerEngine.checkDirect`, with a message.
Not in the Linux app: there mpv always draws into the app's own OpenGL area.

## Data layer
- **MediaStore** (`data.media`): query `MediaStore.Video.Media` (id, data path, bucket id/name,
  duration, size, date modified, resolution). Folders are buckets. A `ContentObserver` refreshes.
- **Room** (`data.db`), file key = `path + size`:
  - `FileSettings`: position, length, chosen tracks (id, title, language), speed, aspect, delays, external subtitle, last played.
  - `FolderSettings` (tracks, speed and auto-skip of a folder), `Bookmark`, `NetSource` (saved servers and lists).
  - History is `FileSettings` ordered by `lastPlayedAt`; no separate table.
  - Every change goes through `FileSettingsDao.edit` / `editOrCreate` (one transaction): the position save, track,
    speed and delay choices run at the same time and must not write over each other. What a position save may
    fill in is in `SavedPosition.merge`. `FolderSettingsDao.edit` does the same for a folder.
- **Library** (`data.media.Library`): built off the main thread from MediaStore, history, hidden folders and saved
  sources; Continue Watching, history per video and new counts. The browser reads only this.
- **PlayQueue** (`playback`): in memory, ahead of NetPlaylist and FolderPlaylist for Up next and skip forward.
- **Settings changes** use `AppSettingsRepository.update { it.copy(...) }`, applied to the stored values.
- **DataStore** (`data.prefs`): all settings (`AppSettings`), sort order and layout of the library, hidden folders.
- **Android's own backup** (`res/xml/backup_rules.xml`, `data_extraction_rules.xml`) carries history, settings and sources to a new
  phone, not what was measured on this one (decoder profile, driver cache, start hints). Network passwords do not decrypt there.
- **Thumbnails** (`data.thumbs`): `MediaMetadataRetriever` first; if it fails, a second mpv handle
  (`vo=null`, `ao=null`) with `screenshot-raw`. Encoded with `Bitmap.compress` (FFmpeg has no
  encoders). Disk cache key = `path + size + mtime`, plus an in-memory LRU.

## Native build
- mpv-android buildscripts download their own SDK (Android SDK cmdline-tools 11076708, platform 37.2 since 2026-12-23, build-tools 36.0.0), NDK (r30 / 30.0.16248370) and all dependency sources into `native/mpv-android/buildscripts/{sdk,deps}` (confirmed by P0-04). The Gradle build uses that same SDK through `local.properties`.
- `native/build.sh` builds the default libraries (tuned flags, Vulkan) into `player/src/main/jniLibs/arm64-v8a`. `TUNED=0` and
  `VULKAN=0` build the other variants into `native/out/<variant>/arm64-v8a`; the table is in docs/BUILDING.md.
- The APK carries the default set and the `TUNED=0` set (as `libX_generic.so`, `native/pack_generic.sh`); `NativeLibs` picks one.
- Every invocation cleans the shared dependency build directories and prefix before building, so objects and archives from another flag or Vulkan selection are not reused. Variant outputs are separate; `native/out/` and `player/src/main/jniLibs/` are gitignored.
- Native builds are arm64-v8a only. `fetch.sh` applies `native/patches/*.patch` to a fresh checkout; `build.sh` adds or removes the Vulkan patch.

### Engine update to mpv 0.42 (P26, 2026-12-23)
Versions are in PROGRESS.md. What the sources say about this app (measurements above are from mpv 0.41 unless they name a date later):
- `libcurl` is left out (`native/patches/0002`): network videos go through FFmpeg as before, with the same reconnect options.
- `tls-verify=no` is set in `PlaybackConfig`: FFmpeg 9.1 would check certificates by default and this build has no list of authorities.
- `flatten-editions=yes`: 0.42 splits HLS variants and MPEG-TS programs into editions, which the app has no screen for.
- `deinterlace=auto` keeps the filter it has. After "yes" that is one that deinterlaces everything, so switching it off by hand sets
  "no" and the next file starts with "auto" (`PlayerEngine.applyDeinterlace`; the Linux app does the same).
- The zero-copy MediaCodec path (`hwdec_aimagereader.c`) holds 3 images instead of 5 and no longer reports a frame released twice;
  FFmpeg 9.1 returns ENOENT for that. After a seek the hardware decoder waits for the first keyframe.
- Still true in the new sources: thread names (`AdpfHintPolicy`), libplacebo's messages (`VulkanFailureClassifier`) and Vulkan 1.2 minimum,
  the `operating_rate` option, every option and property name the app uses.

### Recovery and fallback, as found on an emulator (P27)

- An abandoned handle (B-08) may come back. Its command thread then destroys it as its last act (`CommandExecutor.onTerminated`),
  otherwise two engines play at once. A core that never returns is still leaked until the process ends.
- A surface attached between `loadfile` and the file's start sets `vid=auto` too early: the load's own `vid=no` wins.
  `file-loaded` sets it again.
- A SurfaceView that replaces another gets its Surface in the window's next draw, so the view asks for one when it is attached.
- mpv sets `vid=no` when a VO fails. The Vulkan check therefore looks for a video track in the file, not at `vid` alone.

### Decoder choice, Dolby Vision, certificates, fonts (P28)

- `DecoderChoice` (AUTO, COPY, SOFTWARE) replaces the software flag of `FormatProfileTable.resolve`. COPY is one fixed setup without
  trials; dropped frames cannot show that a picture is green.
- `PlaybackConfig.voList` gives mpv `gpu-next,gpu` on OpenGL ES, so a driver that refuses the first still shows a picture. Vulkan keeps
  its own check (`checkVulkanVoInitialization`), which changes the renderer.
- `PlayerEngine` hands zoom, chapters, sound, looks, shaders, HDR output, tracks and subtitle files to `VideoZoom`, `ChapterControl`, `SoundControl`, `PictureControl`, `ShaderControl`, `HdrControl`,
  `TrackControl` (P29, P32, P33) and `ExternalSubtitles` (P47). They see mpv only as `Mpv`, on
  the command thread and only while there is a handle, so they are tested with a fake (`EnginePartsTest`). Its `init` is the last thing in
  the class: the command thread uses all fields at once.
- More parts of `PlayerEngine` (P89): `SeekControl`, `SpeedControl` (with the hold), `RepeatControl` (A-B, loop), `DecoderControl` (what the handle decodes with,
  and what is changed for one file only), `LoadOptions` (what `loadfile` is told), `VideoOutput` (does mpv show a picture), `FrameCopy`, and `Observed`, the list
  of properties mpv reports. What stays is the handle itself: surface, load, reconfigure and the B-08 recovery, which share one state and one lock.
- Live channels often send the picture first. mpv 0.42 turns on a sound track that comes later when `aid` is still "auto", whatever its
  language, so `track-list/count` is observed and the usual rules choose (`TrackControl.onTracksChanged`, P86). The Linux app sets
  `aid` itself, to "no" for a file without sound, and has to choose in any case.
- `OpenPlan` holds what `openVideo` decides from the stored rows: start, speed, tracks (P57).
- `OpenRequest` is what the player is asked to open (screen, queue, playlist, TV); `openVideo` adds what is remembered and gives the engine a
  `LoadRequest`, which is also what is loaded again on another mpv handle (P79). A new value of either goes into that class, not into parameters.
- `ShaderFiles` unpacks the shaders from the assets, once for each version of the app (P67).
- `TrackMemory` writes down a chosen track for the file and its folder; the track is read before the write is started, as the next video numbers its tracks anew (P63).
- `PlaybackService` leaves focus, ducking and unplugged headphones to `AudioFocus` (it sees the player only as `FocusedPlayer`, see
  `AudioFocusTest`), the notification to `PlaybackNotification`, and the "Up next" countdown
  and the sleep timer to `NextAndSleep` (P31, P32). `PlayPauseTurns` tells it when playing starts or stops (from "paused", so the first
  video asks for the audio focus too), and `LateOpen` drops a slow network open once a newer video was asked for (P44).
- More parts of `PlaybackService` (P89): `ForegroundControl`, `WatchHistory` (saves the position, tells the server), `NextVideo` (queue, network list, folder),
  `SubtitleLoader`, `Bookmarks` and `ShowSettings`. The service keeps the open video, Android's calls and the media session.
- A live stream has no length: whether a video is open is `tracks.isNotEmpty()`, never `durationMs > 0` (P44).
- `PlaybackService.openVideo`: `OpenFactsReader` reads all that is known about the video side by side (history, folder, settings, format, Vulkan),
  `OpenPlan` decides from it, the service hands the result to the engine (P82).
- B-08: whatever waits behind a stuck command thread, a new video or a surface, is watched by `PlayerEngine.watchQueued`; it replaces the handle.
- Parts of the engine with their own tests: `FallbackBadge` (software although hardware was asked for), `PlayerStats.read` (overlay numbers),
  `CheckLog` (the `VP-Check` line), `MpvLog` (why Vulkan failed) (P81).
- mpv 0.42 keeps a first picture that lies after the sound until the sound gets there; paused that is never. So `attachSurface` seeks to the
  current place when the video is paused or silent (`placeOfNewPicture`, P90). Drawing again does not help: there is no picture yet.
- `HttpIndex.origin` (scheme, host, port) decides whether a sign-in may go along; `NetOptions.isUrl` decides what a list from outside may
  name. `formatTime` and `formatFileSize` write every time and size (P90).
- `PlayerScreen` draws the player, `PlayerScreenState` is what it and the activity share (locked, controls, mini player, rotation); the activity
  keeps the window, intents, keys, receivers and permissions (P80).
- `PlayerActivity` hands the volume to `VolumeControl`, the setup from settings and intent to
  `PlaybackSetup` and the debug commands to `PlayerDebugReceiver` (P33). `StartupHints` keeps last time's settings for the first mpv handle;
  the engine's `handle` is a `CurrentHandle`: an abandoned command thread (B-08) reads 0 there, so nothing it still does reaches the new handle;
  `data.media.ContentFile` names and opens `content://` files for the player, the service and the subtitles (P70).
- `PlayerEngine.prepareFor` is the way to a new file: a new handle when `sameSetup` says no, otherwise only the new file's `formatProfile`.
- `PlaybackConfig.isOutdatedBy`: `PlayerActivity` picks a setup before the service has looked at the file. The service keeps that one unless
  its own look found a known format where the first found none or another, or Dolby Vision that needs software.
- `ThermalDecisionHelper` never steps down the output of a video with `needsSoftware`.
- `HeadsetButtons` takes next and previous from media button events when `headsetSkips` is on; lock screen and notification buttons reach
  the player as session commands and are not touched. On Linux MPRIS cannot tell them apart, so the setting covers both.
- `ClipInfo.needsDolbyReshaping` (profile 5) comes before every table row, mode and choice: software with `gpu-next`. Local files say it in
  `MediaExtractor` (`video/dolby-vision` and its profile bit); for the rest `PlayerEngine.switchForDolbyVision` asks mpv's track list at
  `file-loaded` and opens the file again.
- `tls-verify=yes` is a per-file option for https addresses with a sign-in (`NetOptions.needsCertificateCheck`), with
  `CertificateList`'s PEM copy of Android's system authorities. FFmpeg refuses the whole file when mbedTLS cannot read one entry, so only
  RSA and EC keys go in. Without a readable list playback goes on unchecked, as before.
- fontconfig's built-in cache folder does not exist on Android: `VibePlayerApp` points `XDG_CACHE_HOME` to the app's cache.
- `mpv_jni.c` reports an `end-file` with an error as the property `end-file-error`; `PlayerState.error`, shown by `PlayerNotice` until the next load, which also draws the ring while `opening` or `buffering`. It also takes `user:password@` out
  of mpv's log lines. `ytdl=no`: mpv would otherwise look for youtube-dl after every failed address. mpv's built-in Lua
  scripts are off (`without_scripts` in `mpv_jni.c` and `thumbs.py`): nothing in the app calls them.

## Versions
See the Versions table in PROGRESS.md and the dependency policy in AGENT_RULES.md.

## Device facts
_Filled by P0-02._

| Fact | Value |
|---|---|
| `ro.product.device` | redwood |
| `ro.build.version.sdk` | 37 (Android 17) |
| Vulkan version / features | 1.1.128 (apiVersion 4198528 / 0x401080, Adreno 642L), level 1, compute, samplerYcbcrConversion |
| GLES version | OpenGL ES 3.2 V@0530.57 (ro.opengles.version 196610, Adreno 642L) |
