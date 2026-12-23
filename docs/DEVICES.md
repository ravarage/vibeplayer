# How the app chooses settings on each phone (P15)

There is no list of phones to keep up to date. The app reads what the phone can do, starts with the setup that
suits its video decoder and graphics chip, counts dropped frames, and moves to another setup when the first one
stutters. A custom ROM is covered the same way: what counts is what the running system offers.

Only the Snapdragon 778G (Adreno 642L) has been measured. Everything about other chips below is reasoning
from public information, which is why the app checks it on the phone.

## 1. What is read (`DeviceProfiler`, once per ROM build and app version)

- Hardware decoders for H.264, HEVC, VP9 and AV1 with their largest size and 10-bit support (`MediaCodecList`;
  software and secure decoders do not count; with several for one format, 10-bit counts when any of them has it).
- The graphics chip (`GL_RENDERER`), the chip model (`Build.SOC_MODEL`) and the Vulkan version the ROM states.
  That version can be older than the driver on a custom ROM, so it only orders the attempts.

- The Vulkan driver's file (Adreno, Mali, Xclipse, PowerVR, or named after the processor), to notice a new driver and measure again.

## 2. Where it starts (`DevicePolicy`)

| Video | First | Then, if it stutters or fails |
|---|---|---|
| The hardware decoder takes it, up to 1440p | hardware, zero-copy, OpenGL ES | hardware copy on OpenGL ES, hardware copy on Vulkan, software |
| The hardware decoder takes it, above 1440p | hardware, zero-copy, OpenGL ES | software |
| No hardware decoder, Adreno 6xx or newer stating Vulkan 1.2+ | software, Vulkan `gpu` | OpenGL ES, Vulkan `gpu-next` |
| No hardware decoder, other graphics chips (Mali, Immortalis, Xclipse, PowerVR, older Adreno) | software, OpenGL ES | Vulkan `gpu`, Vulkan `gpu-next` |
| Snapdragon 778G / 782G | the measured rows of `format_table.json` | the same alternatives, never H.264 zero-copy (B-08) |

Software decoding (dav1d for AV1) uses every core on every phone. For H.264, HEVC and VP9 the last candidate leaves out the loop
filter on frames no other frame depends on (`vd-lavc-skiploopfilter=nonref`): slightly blockier, less work. It is only reached
when everything before it dropped frames.

Deinterlacing needs the frames in memory. mpv switches it on by itself for software-decoded frames marked as interlaced; MediaCodec
does not pass that mark on, so More > Deinterlace is for hardware decoding, and moves the file from zero-copy to copy-back.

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

## Choosing the decoder

Settings > Playback > Video decoders has a choice for each format the phone decodes in hardware. More > Video decoder in the
player switches only the current video.

- **Hardware**: the setups above, chosen by the app.
- **Hardware, copied** (`mediacodec-copy`): the frames come back through memory. For drivers that show frames green, broken or black
  on the direct way; dropped frames do not reveal that, so the app cannot notice it. Not offered where the frames are copied anyway
  (Quality mode, some rows of the 778G) or above 1440p, where copying is too slow.
- **Software**: the processor decodes. Some decoders of TV boxes (Amlogic, Rockchip, older Mali phones are reported) are wrong both ways.

## Dolby Vision

| Profile | Picture underneath | Plays as |
|---|---|---|
| 7, 8 (HEVC), 9 (H.264), 10 (AV1) | HDR10, HLG or SDR | that codec, in hardware, without Dolby's extra data |
| 5 (streaming services) | none that a normal player can show | software decoding with `gpu-next`, which applies Dolby's data |

FFmpeg's MediaCodec decoder does not pass Dolby's per-frame data on, and mpv's `gpu` output ignores it; either way profile 5 is
green and purple. A local file is recognized before opening, a network file right after (it is opened once more). Checked with a file
that only carries the profile 5 mark; the colors of a real film and the speed in 4K are untested. The Linux app draws through
libmpv, which has no such renderer, and says so. Profile 10 without a normal picture underneath is not recognized.

## Every 64-bit processor in one APK

The APK carries mpv and FFmpeg twice: compiled for ARMv8.2 cores (Cortex-A76, Snapdragon 855 and newer) and for every 64-bit
ARM processor. `NativeLibs` reads the processor's features before loading anything and takes the fast set only when every core
has what it needs. Both sets keep the same names inside the files; Android's linker matches libraries that are already
loaded by that name, so loading them in dependency order is enough. Untested on an older phone.

## Older Android versions

The app installs from Android 8 (SDK 26). Checked with lint, unit tests and all screens drawn on a simulated Android 8; never run on
an older phone.

| Feature | From |
|---|---|
| Video in hardware (direct) or copy-back, gestures, PiP, network, everything not listed below | Android 8 (26) |
| Drawing behind the camera cutout | 9 (28) |
| Slower settings when the phone gets hot; exact list of hardware decoders | 10 (29) |
| Match refresh rate; Process exits; rename and delete without a storage permission | 11 (30) |
| Colors from the wallpaper (older: Android's own blue); PiP by itself when leaving; exact chip name | 12 (31) |
| Performance hints; the resume tile without an extra step | 14 (34) |
| HDR brightness request; power-efficient hint | 15 (35) |
| Collect profiles (debug builds) | 16 (36) |
| Local network permission (older versions do not need it) | 17 (37) |

Settings that cannot work on a version are not shown there. On Android 10 and older, rename and delete ask for the storage
permission.

## Linux phones

`linux/` is a separate app for postmarketOS, Mobian and Ubuntu Touch with the same screens and rules: [linux/README.md](../linux/README.md).
