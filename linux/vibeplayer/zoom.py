"""Pinch zoom, as in mpv: `zoom` doubles the picture with every 1.0, the pan is a part of the enlarged picture's size (VideoZoom.kt)."""
import math

MAX = 3.0
_RATIOS = {"16:9": 16 / 9, "4:3": 4 / 3}


def fitted(aspect, video, screen):
    """(width, height) of the picture without zoom on a [screen] of that size; larger than the screen for "crop"."""
    if aspect == "stretch" or min(*video, *screen) <= 0:
        return screen
    ratio = _RATIOS.get(aspect) or video[0] / video[1]
    width_leads = screen[0] / screen[1] < ratio
    return (screen[0], screen[0] / ratio) if width_leads != (aspect == "crop") else (screen[1] * ratio, screen[1])


def pinched(area, factor, start, now, picture, screen):
    """[area] is (zoom, pan x, pan y). Two fingers moved from [start] to [now], in pixels from the middle of the screen, and are [factor] times as far
    apart: what was between them stays between them. The edges of a picture larger than the screen stay outside it, a smaller one stays in the middle."""
    zoom = min(max(area[0] + math.log2(max(factor, 0.01)), 0.0), MAX)

    def pan(i):
        enlarged = picture[i] * 2 ** zoom
        if enlarged <= screen[i]:
            return 0.0
        most = (enlarged - screen[i]) / 2 / enlarged
        return min(max(area[i + 1] + now[i] / enlarged - start[i] / (picture[i] * 2 ** area[0]), -most), most)
    return zoom, pan(0), pan(1)
