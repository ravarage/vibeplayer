# AGENT RULES

For every implementing agent. Read this file, then SPEC.md, ARCHITECTURE.md, PROGRESS.md and the
USER FEEDBACK section of TASKS.md before touching anything.

## Start of every session
1. Run `git status` and `git log -5`.
2. If there are uncommitted changes or a task marked IN PROGRESS in PROGRESS.md, another agent was
   interrupted. Inspect with `git diff`, read the task's notes in PROGRESS.md, and **finish that task
   first**. Do not throw away work (no `git reset --hard`, `git checkout .`, `git clean`, `git stash drop`).
3. Check BLOCKERS.md. If an open blocker covers the next task, stop and report it.

## Working a task
- Only one agent works at a time unless TASKS.md marks tasks as parallel safe.
- Parallel agents: the main line runs in `/home/rava/vibeplayer` on `main`. A parallel agent works
  only in its own git worktree and branch (`par/<name>`), takes only the tasks listed for that track
  in TASKS.md, never commits to `main` and never edits files outside its track's paths (PROGRESS.md
  rows for its own tasks excepted). The reviewer merges the branch.
- Work one task at a time, in order (lowest unfinished ID first).
- Before starting, set the task to `IN PROGRESS` with your agent name in PROGRESS.md.
- Build after every task. A task is done only when it builds **and** meets its acceptance criteria
  on the device.
- One final commit per task; its message starts with the task ID: `P1-03: attach surface lifecycle`.
- Commit often enough that an interruption loses little work. Intermediate commits use
  `P1-03 wip: <what works>` and update the task's PROGRESS.md note with **the next step**.
  WIP commits must compile unless the note says otherwise.
- Update PROGRESS.md after each task (status `DONE`, agent, notes) and commit it together with the
  task. Write `pending` in the Commit column; never amend to insert a hash. The next session's first
  commit (or the reviewer) replaces `pending` with the real short hash.
- Agent column: the name given in your prompt: `AGY-1`, `AGY-2` or `CODEX`.
- Statuses: `TODO`, `IN PROGRESS`, `DONE`, `BLOCKED`. Only the reviewer edits "Last reviewed commit".
- Stay inside the task. Ideas and follow-ups go in the PROGRESS.md note, not into code.

## Checking video on the device
Log lines do not prove a picture is on screen. Any acceptance item that involves video being shown
(playback, rotation, resume, fallback, subtitles, zoom, PiP) must pass `tools/check_video.py` while the
clip plays (`--still` when paused): it screencaps the phone and fails on a black or frozen screen.
State its output line in the PROGRESS.md note. Before every on-device check run `tools/wake.sh`: on battery the screen turns off after 30 s of idle and the phone locks, which is not a blocker. Use `tools/bin/adb` (first in PATH) so USB or Wi-Fi is picked automatically. For subtitles, overlays and UI, also save a screenshot
(`adb exec-out screencap -p > /tmp/x.png`) and look at it. Leave media volume as you found it.

The phone is the user's daily phone and its alarm must ring. Only the media stream (STREAM_MUSIC) may
be changed. Never change alarm, ring or notification volume, ringer mode, Do Not Disturb, the clock
app or its alarms, system settings, or reboot the phone.

## The user may be using the phone
Before every on-device step run `tools/phone_idle.sh`. Exit 1 means the user is using the phone (screen
on with another app in front): do not touch it; wait, re-checking every 60 s, and do phone-free work in
the meantime. Never take the phone away from the user, never close their apps.

## Bugs you notice (user rule, 2026-10-15)
If you see or experience a bug while doing anything (a crash, ANR, wrong behaviour, a log error, a flaky
check that turns out to be an app problem), fix it right away in your task's branch, with a test where
possible and a separate commit "fix: ...", unless the fix is large or belongs to a file another agent owns:
then record it in BLOCKERS.md or PROGRESS.md so the reviewer assigns it. When your task is finished, spend
the remaining time reviewing the code you touched and its neighbours for bugs, and fix those too.

## Hard limits
- Never change the fixed tech decisions in SPEC.md. If something seems wrong, write it in BLOCKERS.md,
  set the task to `BLOCKED` and stop.
- Never edit acceptance criteria to make a task pass. Never mark a task DONE that was not run on the device.
- Never paste long build logs into files. Summarise errors in a few lines.
- No `-O3` or `-Ofast`; the native flags are fixed in SPEC.md.
- Do not add dependencies beyond what the task needs; note every new one in the PROGRESS.md note.
- Needs sudo or a missing device: add a BLOCKERS.md entry and stop. A design decision: the user
  is away, so pick the option that best fits SPEC.md, record it as a non-blocking BLOCKERS entry for
  the reviewer, and continue. Do not work around it.
- Do not edit the USER FEEDBACK section; only the user writes there. Feedback there outranks task text.

## Dependency policy
Latest stable versions everywhere.
- During P0, look up the current latest stable version of each of these from official sources and
  record them in PROGRESS.md (Versions table) before using them: Android Gradle Plugin, Gradle,
  Kotlin, Compose BOM, AndroidX libraries (Room, Media/MediaSession, Activity, Lifecycle,
  Navigation), Baseline Profile / Macrobenchmark, NDK, CMake, mpv, FFmpeg, dav1d, libass, libplacebo,
  freetype, harfbuzz, fribidi.
- compileSdk and targetSdk: the latest stable Android API (the device runs Android 17).
- Build JDK: the JetBrains Runtime bundled with Android Studio.
- Do not use alpha, beta, RC or nightly versions unless a task explicitly says so. If the latest
  stable version of something fails to build, try the previous stable version and note it in
  PROGRESS.md.
- The mpv-android buildscripts pin library versions; bump them to the latest stable releases and
  record the final versions used.
- Once a version is recorded and working, do not change it again outside a task that says so.

## Commands
Filled in and kept current by the tasks that create them (P0-06, P0-07).

| Purpose | Command |
|---|---|
| Fetch native sources | `native/fetch.sh` |
| Build native (only if `native/` changed) | `native/build.sh` |
| Build debug app | `./gradlew :app:assembleDebug` |
| Build release app | `./gradlew :app:assembleRelease` (publish: `tools/release.sh` on the PC, on main) |
| Install | `adb install -r app/build/outputs/apk/debug/app-debug.apk` |
| Install release | `adb install -r app/build/outputs/apk/release/app-release.apk` |
| Launch | `adb shell am start -n com.vibeplayer/.MainActivity` |
| Play a test clip | `adb shell am start -a android.intent.action.VIEW -d file:///sdcard/Movies/vibeplayer-test/h264_1080p.mp4 -t video/* com.vibeplayer` |
| Regression check on the phone (after every merge; `--only a,b`, `--skip a,b`, `--out DIR`, `--stall-opens N`) | `python3 tools/devcheck/run.py` (details: tools/devcheck/README.md; unit tests: `python3 -m unittest discover tools/devcheck/tests`) |
| Logs | `adb logcat -s VP VP-Perf mpv` |
| Run benchmark (P6-03) | `adb shell am broadcast -a com.vibeplayer.BENCHMARK -n com.vibeplayer/.BenchmarkReceiver [--es path <path>] [--ei seconds 15] [--es mode quality\|efficient] [--es renderer gles\|vulkan] [--es vo gpu-next\|gpu] [--es shader none\|...] [--ez cold true\|false] [--es profile fast\|default] [--es decoder auto\|software]` |
| Run benchmark matrix (P6-03) | `python3 tools/bench/run_matrix.py [--matrix short\|av1_attribution\|stability\|shaders] [--allow-charging]` |
| Is video really visible? | `tools/check_video.py` (exit 0 = visible, 1 = black/frozen) |
| P4-15 / P11 / P8-02 device checks in one go (owner, no agent needed; `--full`, `--no-build`) | `tools/phone_check.sh` |
| P12 and later device checks in one go, about 25 min (owner; `--no-build`, `--no-network`) | `tools/shower_check.sh` |
| Linux app logic tests (no phone, no GTK) | `python3 linux/tests/test_logic.py` |
| P13 network checks with a PC test server via adb reverse, about 5 min (owner; `--no-build`) | `tools/network_check.sh` |
| Long runs overnight, phone charging: P6-05, P8-04, full regression (owner; `--no-build`) | `tools/overnight.sh` |
| Publish a release from main (owner's PC, signing key) | `tools/release.sh` |

## Code conventions
- Follow ARCHITECTURE.md for packages, threading and state flow. If the code must deviate, update
  ARCHITECTURE.md in the same commit and say so in the note.
- Log tags: `VP` (app), `VP-Perf` (timings), `mpv` (engine log).
- Never call blocking mpv functions on the main thread.
