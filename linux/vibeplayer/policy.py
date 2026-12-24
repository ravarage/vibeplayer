"""Hardware or software decoding, corrected by dropped frames.

Same rules as the Android app (docs/DEVICES.md, PlaybackTuning.kt): a setup is good at up to 1 % dropped frames, judged
after 1500 frames, or after 240 when more than a quarter are dropped. Nothing changes while a video plays."""
from dataclasses import dataclass, replace

ENOUGH_FRAMES = 1500
FEW_FRAMES = 240
FADE_FRAMES = 30000
HOPELESS_RATE = 0.25
GOOD_RATE = 0.01
HARDWARE, SOFTWARE = "hw", "sw"
COPY = "copy"   # only by choice: hardware, with the frames copied through memory, for drivers that show the direct way wrongly
COPY_LIMIT = 2560 * 1440   # pixels; copying larger frames is too slow
CHOICES = {HARDWARE: "Hardware", COPY: "Hardware, copied", SOFTWARE: "Software"}


def next_loop(a, b, at):
    """The points of the A-B repeat after a tap at [at]: A, then B, then none (AbLoop.kt). B before A swaps them; B at A is ignored."""
    if a is None:
        return at, None
    if b is None:
        return (a, None) if at == a else (min(a, at), max(a, at))
    return None, None


@dataclass(frozen=True)
class Sample:
    frames: int = 0
    drops: int = 0

    @property
    def rate(self):
        return self.drops / self.frames if self.frames else 0.0

    @property
    def conclusive(self):
        return self.frames >= ENOUGH_FRAMES or (self.frames >= FEW_FRAMES and self.rate > HOPELESS_RATE)

    def plus(self, frames, drops):
        s = replace(self, frames=self.frames + frames, drops=self.drops + drops)
        return Sample(s.frames // 2, s.drops // 2) if s.frames > FADE_FRAMES else s


def hwdec_option(decoders):
    """mpv's `hwdec` list. `auto-safe` never tries v4l2m2m (Qualcomm phones), so it is named when the phone has it."""
    names = []
    if any(d.stateless for d in decoders.values()):
        names += ["v4l2request", "v4l2request-copy", "drm", "drm-copy"]  # the newer and the older name of the same FFmpeg addition
    if any(not d.stateless for d in decoders.values()):
        names.append("v4l2m2m-copy")
    return ",".join(names + ["auto-safe"])


def case_key(codec, width, height, fps):
    pixels = (width or 0) * (height or 0)
    size = ("any" if not pixels else "hd" if pixels <= 1280 * 736 else "fhd" if pixels <= 1920 * 1200
            else "qhd" if pixels <= 2560 * 1440 else "uhd")
    return f"{codec}/{size}/{60 if (fps or 0) > 35 else 30}"


def choose(case, samples, codec, width, height, decoders):
    """HARDWARE or SOFTWARE for a file nobody made a choice for."""
    decoder = decoders.get(codec)
    if decoder and not decoder.supports(width, height):
        return SOFTWARE
    rated = []
    for way in (HARDWARE, SOFTWARE):
        s = samples.get(f"{case}|{way}", Sample())
        if not s.conclusive or s.rate <= GOOD_RATE:
            return way
        rated.append((s.rate, way))
    return min(rated)[1]


def ways(current, way, copied_anyway, pixels):
    """What there is to choose from: no copying where the frames are copied anyway or are too large for it."""
    copies = copied_anyway or (way != COPY and (current or "").endswith("-copy"))
    return [w for w in CHOICES if w != COPY or not (copies or pixels > COPY_LIMIT)]


def window(elapsed, moved, drops_before, drops_now, fps, speed):
    """(frames, drops) of a stretch of normal playback; None after a seek, a pause, buffering or at another speed."""
    if elapsed <= 0 or speed != 1.0 or not fps or fps < 10 or drops_now < drops_before or abs(moved - elapsed) > 1.0:
        return None
    frames = int(elapsed * fps)
    return frames, min(drops_now - drops_before, frames)
