# Third-party notices

Vibe Player, Copyright (C) 2026 Ravyar Tahir (ravarage), is licensed under GPL-3.0-or-later (see `LICENSE`). It bundles the
components below, each under its own licence.
Versions are the ones recorded in `PROGRESS.md` (Versions table) and in
`native/mpv-android/buildscripts/include/depinfo.sh` after `native/fetch.sh` has run.
Licences were stated from each project's published licensing; the full texts are in each project's
source repository (and are not reproduced here except for the two shader licences, which also live in
`app/src/main/assets/shaders/`).

## Native libraries (arm64-v8a, `player/src/main/jniLibs/arm64-v8a`)

The release contains seven shared libraries: `libmpv.so`, `libavcodec.so`, `libavfilter.so`,
`libavformat.so`, `libavutil.so`, `libswresample.so`, `libswscale.so` (plus the app's own JNI bridge).
Most dependencies are linked statically into these.

| Component | Version | Licence as built | Source |
|---|---|---|---|
| mpv | v0.42.0 | GPL-2.0-or-later (mpv is LGPL-2.1-or-later by default, but this build links FFmpeg configured with GPL options, so the combined work is GPL) | https://github.com/mpv-player/mpv |
| MediaCodec frames on Vulkan (`hwdec_aimagereader_vk.c`, inside mpv) | commit 0cd1cd3bf, 2026 | LGPL-2.1-or-later, copyright Quven contributors | https://github.com/quventv/mpv |
| FFmpeg | n9.1 | GPL-3.0-or-later as configured (`--enable-gpl --enable-version3`) | https://github.com/FFmpeg/FFmpeg |
| dav1d | 1.5.5 | BSD-2-Clause | https://code.videolan.org/videolan/dav1d |
| libass | 0.17.5 | ISC | https://github.com/libass/libass |
| libplacebo | v7.387.0 | LGPL-2.1-or-later | https://github.com/haasn/libplacebo |
| FreeType | 2.15.0 | FreeType License (FTL) or GPL-2.0, at the recipient's option. This work is distributed under GPL-3.0-or-later, so FreeType is used under the FTL (which is GPLv3-compatible; it is not compatible with GPLv2) | https://gitlab.freedesktop.org/freetype/freetype |
| HarfBuzz | 15.2.0 | MIT (Old MIT) | https://github.com/harfbuzz/harfbuzz |
| FriBidi | 1.0.18 | LGPL-2.1-or-later | https://github.com/fribidi/fribidi |
| libunibreak | 8.0.1 | zlib-style licence | https://github.com/adah1972/libunibreak |
| libxml2 | 2.15.4 | MIT | https://gitlab.gnome.org/GNOME/libxml2 |
| Fontconfig | 2.18.4 | MIT-style (HPND-like) | https://gitlab.freedesktop.org/fontconfig/fontconfig |
| Mbed TLS | 3.6.8 | Apache-2.0 OR GPL-2.0-or-later | https://github.com/Mbed-TLS/mbedtls |
| Lua | 5.2.4 | MIT | https://www.lua.org/ |
| LLVM libc++ (`libc++_shared.so`, from the NDK) | NDK r30 | Apache-2.0 WITH LLVM-exception | https://libcxx.llvm.org/ |
| shaderc | 2022.3 (from Android NDK r30) | Apache-2.0 | https://github.com/google/shaderc |
| glslang, SPIRV-Tools, SPIRV-Headers (inside shaderc) | as shipped in NDK r30 | glslang: BSD-3-Clause and others; SPIRV-Tools and SPIRV-Headers: Apache-2.0 / MIT-style | https://github.com/KhronosGroup/glslang, https://github.com/KhronosGroup/SPIRV-Tools |
| mpv-android build scripts | commit 2353421a51399e751780e90ef594dd72f781ef26 (+ patches in `native/patches/`) | MIT | https://github.com/mpv-android/mpv-android |

Notes:
- shaderc, glslang and SPIRV-Tools are only linked in the Vulkan-enabled build, which is the default build
  of `native/build.sh` (`VULKAN=1`).
- Checked on the shipped binaries (2026-10-14, `readelf -d` and `strings`): `libmpv.so` links FFmpeg's
  libraries dynamically and contains libass, FreeType, HarfBuzz, FriBidi, Fontconfig, libxml2,
  libunibreak, Lua, Mbed TLS, libplacebo and shaderc/glslang/SPIRV-Tools statically; it also needs the
  NDK's `libc++_shared.so`. curl is built by the mpv-android scripts but is not linked into the shipped
  libraries, so it is not listed.
- The licence of each component was not re-verified against its tag's `COPYING` files for this document.

## Bundled shaders (`app/src/main/assets/shaders/`)

| Component | Licence | Notes |
|---|---|---|
| Anime4K v4.0.1 (bloc97) | MIT, Copyright (c) 2019 bloc97 | https://github.com/bloc97/Anime4K ; licence in `LICENSE_Anime4K` |
| FSRCNNX x2 8-0-4-1 (igv), release 1.1 | LGPL-3.0-or-later, Copyright (C) 2017-2021 igv | https://github.com/igv/FSRCNN-TensorFlow ; licence in `LICENSE_FSRCNNX` |
| RAVU-Lite-AR r4 (bjin, mpv-prescalers) | LGPL-3.0-or-later | https://github.com/bjin/mpv-prescalers ; licence in `LICENSE_RAVU` |
| Snapdragon Game Super Resolution v1, mpv GLSL port by agyild | BSD-3-Clause, Copyright (c) 2023, Qualcomm Innovation Center, Inc. | https://gist.github.com/agyild/7715b6b1f38427839d58f80884902cab (commit 0ac71744883918af581f0824435e46b3b364a0d0); licence in `LICENSE_GSR` |

## Android libraries (Maven)

Apache-2.0, from Google (https://maven.google.com, https://developer.android.com/jetpack):
AndroidX Activity, Lifecycle, Navigation, Core, Jetpack Compose (BOM 2026.12.00), Room 2.8.5,
DataStore 1.3.0, Media3 (media session) 1.11.2, Profile Installer 1.4.1. Kotlin and kotlinx libraries
(Apache-2.0, https://github.com/JetBrains/kotlin). Exact artifacts: `gradle/libs.versions.toml`.

For the network sources, directly or through the libraries above:

| Component | Version | Licence | Source |
|---|---|---|---|
| JSch (mwiede fork) | 2.28.10 | BSD-3-Clause, parts ISC | https://github.com/mwiede/jsch |
| smbj | 0.15.0 | Apache-2.0 | https://github.com/hierynomus/smbj |
| asn-one | 0.6.0 | Apache-2.0 | https://github.com/hierynomus/asn-one |
| MBassador | 1.3.2 | MIT | https://github.com/bennidi/mbassador |
| Bouncy Castle provider | 1.85.2 | Bouncy Castle Licence (MIT style) | https://www.bouncycastle.org |
| SLF4J API | 2.0.18 | MIT | https://www.slf4j.org |
| Apache Commons Net / Commons IO | 3.13.0 / 2.21.0 | Apache-2.0 | https://commons.apache.org |
| Guava, Okio, JSpecify | 33.3.1, 3.9.1, 1.0.0 | Apache-2.0 | https://github.com/google/guava, https://github.com/square/okio, https://jspecify.dev |

## Icons

Most of the icons in `app/src/main/res/drawable/ic_*.xml` are Google's Material Icons (round), Apache-2.0,
https://github.com/google/material-design-icons, taken from the npm package `@material-design-icons/svg` 0.14.15 and
converted to Android vector drawables.

## Linux app

The package in `linux/` contains the same icons (as SVG) and the shaders above. Everything else comes from the
distribution's own packages (Python, GTK 4, libadwaita, libmpv, python-mpv, GVfs) and is not bundled.

## Corresponding source

The binaries in the release APK are built entirely from this repository plus the pinned upstream sources.
To obtain the complete corresponding source of the native libraries and rebuild them:

1. Check out the tag of the release (for example `v0.9.0`) of this repository. It contains the app and
   JNI sources (`app/`, `player/`), the build scripts (`native/fetch.sh`, `native/build.sh`) and all
   patches (`native/patches/*.patch`, `native/patches/optional/`).
2. `native/fetch.sh` clones https://github.com/mpv-android/mpv-android.git, checks out the pinned commit
   `2353421a51399e751780e90ef594dd72f781ef26` and applies `native/patches/*.patch`. These patches pin
   mpv v0.42.0, FFmpeg n9.1, dav1d 1.5.5, libass 0.17.5, libplacebo v7.387.0, HarfBuzz 15.2.0 and the
   other versions listed above, trim and configure FFmpeg, and set the optimisation level.
3. `native/build.sh` downloads the pinned dependency sources (`buildscripts/download.sh`) and builds the
   libraries (default: arm64-v8a, Vulkan-enabled, `-O2 -mcpu=cortex-a78 -flto=thin`). `TUNED=0` builds the second
   set for older processors (plain `-O2`), which the APK carries as `libX_generic.so` since 0.10.0.
4. The default build produces the seven `.so` files that go into `player/src/main/jniLibs/arm64-v8a`.

The FFmpeg configure options are in `native/mpv-android/buildscripts/scripts/ffmpeg.sh` after step 2 and in
`native/patches/0002-ffmpeg-trim-and-disable-avdevice.patch`. Anyone who received the APK may request or
obtain this source from the repository's GitHub page, which satisfies the source obligations of the GPL
for the binaries distributed in the release. See `docs/BUILDING.md` for details.

Vibe Player is not affiliated with MX Player, mpv, Qualcomm or Anime4K; names are used only to
credit or describe.
