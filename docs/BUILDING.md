# Building from source

## Prerequisites

- A Linux host (developed on Arch-based Linux; other distributions untested). The native scripts use bash,
  git, meson, ninja, cmake, nasm, python3, curl, wget, unzip, autoconf, libtool, pkg-config, gperf and
  standard build tools. Versions used are in `PROGRESS.md`.
- A JDK 17 or newer with `javac` (the project used Android Studio's JetBrains Runtime 25). `native/build.sh`
  uses `$JAVA_HOME` if set, otherwise the Android Studio JBR under `~/.local/share/JetBrains/Toolbox`,
  otherwise the `javac` on `PATH`. Gradle needs a JDK too.
- The Android SDK (platform 37.2) and NDK r30 (30.0.16248370). The native build scripts download the NDK and the
  dependency sources themselves; the NDK lands next to the SDK, not inside it, so Gradle needs both paths in
  `local.properties` in the project root:

  ```properties
  sdk.dir=<repo>/native/mpv-android/buildscripts/sdk/android-sdk-linux
  ndk.dir=<repo>/native/mpv-android/buildscripts/sdk/android-ndk-r30
  ```

  The scripts install SDK platform 37.2 (`platforms;android-37.2`; sdkmanager has no `android-37`). Gradle may still
  download platform-tools or build-tools on the first build.
- Disk space and time: the first native build downloads and compiles all dependencies.

## Native libraries

```sh
native/fetch.sh     # clones mpv-android, checks out the pinned commit, applies native/patches/*.patch
native/build.sh     # downloads the dependencies, builds arm64-v8a, writes player/src/main/jniLibs/arm64-v8a
```

The built libraries are not committed (`player/src/main/jniLibs/` and `native/out/` are gitignored), so this step is
required before the app build. Variants:

| Command | Result | Output |
|---|---|---|
| `native/build.sh` | default: `-O2 -mcpu=cortex-a78 -flto=thin` with Vulkan (libplacebo and shaderc) | `player/src/main/jniLibs/arm64-v8a` |
| `TUNED=0 native/build.sh` | plain `-O2` for older processors, with Vulkan | `native/out/generic/arm64-v8a` |
| `VULKAN=0 native/build.sh` | default flags, OpenGL ES only | `native/out/tuned-gles/arm64-v8a` |
| `TUNED=0 VULKAN=0 native/build.sh` | plain `-O2`, OpenGL ES only | `native/out/gles/arm64-v8a` |

Each build cleans the shared prefix first. All of them download the pinned dependencies on the first run and again after
`native/` changed (new versions or patches). `native/out/<variant>/SOURCES` says what a set was built from.

## The app

```sh
./gradlew :app:assembleRelease      # app/build/outputs/apk/release/
./gradlew :app:assembleDebug
```

The APK can carry a second set of libraries for processors older than Cortex-A76 (Snapdragon 845 and older): run
`TUNED=0 native/build.sh` once, and every later build includes them as `libX_generic.so` (`native/pack_generic.sh`).
`NativeLibs` picks the set at start. `native/build.sh update` builds a set only when it is missing or `native/`
changed; `tools/release.sh` and the phone checks call it, so an APK never mixes two versions of the engine. A build
without them works on Snapdragon 855 and newer only and says so elsewhere.

compileSdk is 37.2, targetSdk 37, minSdk 26, and the ABI filter is arm64-v8a, so the APK installs on 64-bit ARM
phones with Android 8 and newer. `:app:lintDebug` fails the check when a call needs a newer Android without a version test.

## Signing

`app/build.gradle.kts` defines a signing config called `local` that reads the developer's keystore
(`~/.android/debug.keystore`), used for both debug and release builds so that updates install in place.
That key is not in the repository and must not be reused: create your own keystore and change the
`signingConfigs` block, or the build will fail or sign with a different key (an APK signed with another key
cannot update over one signed with the original; uninstall first, which deletes app data).

## Test tooling

Requires adb and a connected device with the test clips in `/sdcard/Movies/vibeplayer-test/` (see `SPEC.md`).

- `tools/check_video.py`: takes screenshots over adb and reports whether a moving picture is visible
  (non-black and changed percentages).
- `tools/devcheck/`: on-device regression suite (`python3 tools/devcheck/run.py`, see its `README.md`).
- `tools/bench/run_matrix.py`: benchmark matrices for renderer and shader comparisons (see `docs/BENCHMARK.md`).
- Unit tests (no device): `./gradlew :player:testDebugUnitTest :app:testDebugUnitTest`, `python3 linux/tests/test_logic.py`,
  `python3 -m unittest discover tools/devcheck/tests`.

The agent rules for contributors (human or AI) are in `AGENT_RULES.md`.
