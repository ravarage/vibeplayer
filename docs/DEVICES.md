# How the app chooses settings on each phone (P15)

There is no list of phones to keep up to date. The app reads what the phone can do, starts with the setup that
suits its video decoder and graphics chip, counts dropped frames, and moves to another setup when the first one
stutters. A custom ROM is covered the same way: what counts is what the running system offers.

Only the Snapdragon 778G (Adreno 642L) has been measured. Everything about other chips below is reasoning
from public information, which is why the app checks it on the phone.

## 1. What is read (`DeviceProfiler`, once per ROM build and app version)

- Hardware decoders for H.264, HEVC, VP9 and AV1 with their largest size and 10-bit support (`MediaCodecList`;
  software and secure decoders do not count).
- The graphics chip (`GL_RENDERER`), the chip model (`Build.SOC_MODEL`) and the Vulkan version the ROM states.
  That version can be older than the driver on a custom ROM, so it only orders the attempts.

## 2. Where it starts (`DevicePolicy`)

| Video | First | Then, if it stutters or fails |
|---|---|---|
| The hardware decoder takes it, up to 1440p | hardware, zero-copy, OpenGL ES | hardware copy on OpenGL ES, hardware copy on Vulkan |
| The hardware decoder takes it, above 1440p | hardware, zero-copy, OpenGL ES | software |
| No hardware decoder, Adreno 6xx or newer stating Vulkan 1.2+ | software, Vulkan `gpu` | OpenGL ES, Vulkan `gpu-next` |
| No hardware decoder, other graphics chips (Mali, Immortalis, Xclipse, PowerVR, older Adreno) | software, OpenGL ES | Vulkan `gpu`, Vulkan `gpu-next` |
| Snapdragon 778G / 782G | the measured rows of `format_table.json` | the same alternatives, never H.264 zero-copy (B-08) |

Software decoding (dav1d for AV1) uses every core on every phone.

AV1 in hardware is typical for Snapdragon 8 Gen 2 and newer flagships, Dimensity 1000 and newer upper models,
Exynos 2100 / 2200 and newer, and Tensor. Published lists disagree about the middle range, so the app only trusts the phone.

## 3. How it corrects itself (`PlaybackTuning`, `PlaybackTuner`)

- Every 10 seconds of normal playback adds frames and dropped frames to the setup in use, separately for each
  format, size, frame rate and bit depth. Seeks, pauses, other speeds, a warm phone and the first 5 seconds are left out.
- A setup is good at up to 1% dropped frames, judged after 1500 frames (a minute at 24 fps), or after 240 frames
  when more than a quarter are dropped. A stall or a hardware decoder that gives up counts as failed at once.
- The next video of that kind opens with the next setup. If all of them stutter, the one with the fewest drops
  stays. Nothing switches while a video plays.
- Only in Efficient mode with renderer Auto, and never when `format_table.json` has rows measured with exactly
  this phone's Vulkan driver.
- Settings > Playback > Video decoders > Forget playback measurements starts over.

## Choosing software decoding

Settings > Playback > Video decoders has Hardware / Software for each format the phone decodes in hardware. More >
Video decoder in the player switches only the current video.

## Every 64-bit processor in one APK

The APK carries mpv and FFmpeg twice: compiled for ARMv8.2 cores (Cortex-A76, Snapdragon 855 and newer) and for every 64-bit
ARM processor. `NativeLibs` reads the processor's features before loading anything and takes the fast set only when every core
has what it needs. Both sets keep the same names inside the files; Android's linker matches libraries that are already
loaded by that name, so loading them in dependency order is enough. Untested on an older phone.

## Linux phones

`linux/` is a separate app for postmarketOS, Mobian and Ubuntu Touch with the same rules: [linux/README.md](../linux/README.md).
