"""What fingers and the mouse do on the video: the gestures of Gestures.kt."""
import math
import time

from gi.repository import Gdk, GLib, Gtk

from . import zoom
from .library import clock
from .panels import times
from .system import Backlight

STREAK_MS = 700
EDGE = 24                  # a swipe that begins this close to an edge of the screen is the system's
SECONDS_PER_PIXEL = 0.1    # Android: 40 ms for each physical pixel of a 2.5x screen


class Gestures:
    def __init__(self, view):
        self.view = view
        self.light = Backlight()
        self.drag = None          # where a finger went down, and what its swipe does
        self.streak = None        # double taps on one side that follow each other
        self.normal_speed = None  # of the video, while a finger holds it faster
        self.zoom = None          # as it was when two fingers came down
        self.mouse_at = None
        self.shade_level = 1.0    # stands in for the backlight where there is none
        click = Gtk.GestureClick()
        click.connect("released", self.tapped)
        drag = Gtk.GestureDrag()
        drag.connect("drag-begin", lambda _, x, y: setattr(self, "drag", {"x": x, "y": y, "kind": None}))
        drag.connect("drag-update", self.dragged)
        drag.connect("drag-end", self.drag_ended)
        drag.connect("cancel", self.drag_cancelled)
        press = Gtk.GestureLongPress()
        press.connect("pressed", self.held)
        press.connect("end", lambda *_: self.released())
        press.connect("cancel", lambda *_: self.released())
        pinch = Gtk.GestureZoom()
        pinch.connect("begin", lambda g, _: setattr(self, "zoom", (*self.view.player.zoom, g.get_bounding_box_center()[1:])))
        pinch.connect("scale-changed", self.zoomed)
        pinch.connect("end", lambda *_: self.view.player.zoom[0] < 0.05 and self.view.reset_zoom())
        for g in (click, drag, press, pinch):
            view.add_controller(g)
        move = Gtk.EventControllerMotion()
        move.connect("motion", self.mouse)
        view.add_controller(move)

    @property
    def off(self):
        view = self.view
        return view.mini or view.locked or view.panel or not view.store["gestures"]

    def mouse(self, controller, x, y):
        """A mouse brings the controls up by moving; a finger only by a tap."""
        device = controller.get_current_event_device()
        if device and device.get_source() == Gdk.InputSource.MOUSE and not self.view.mini and not self.view.panel and (x, y) != self.mouse_at:
            if self.mouse_at and not self.view.controls:
                self.view.show_controls(True)
            self.mouse_at = (x, y)

    def tapped(self, _, presses, x, y):
        if self.drag and self.drag["kind"] or self.normal_speed is not None:
            return
        if self.view.mini:
            self.view.expand()
            self.view.show_controls(True)
            return
        if self.view.locked:
            self.view.show_controls(not self.view.unlock.get_visible())
            return
        side = "left" if x < self.view.size[0] / 2 else "right"
        now = time.monotonic()
        streak = self.streak if self.streak and self.streak["side"] == side and now - self.streak["at"] < STREAK_MS / 1000 else None
        if presses < 2 and not streak:
            self.streak = None
            self.view.show_controls(not self.view.controls)
            return
        step = self.view.store["skip_seconds"]
        self.streak = {"side": side, "at": now, "sum": (streak["sum"] if streak else 0) + step}
        self.view.player.seek_by(-step if side == "left" else step)
        w, text = self.view.sides[side]
        text.set_label(f"{'-' if side == 'left' else '+'}{self.streak['sum']} s")
        self.view.sides["right" if side == "left" else "left"][0].set_visible(False)
        self.view.flash(w, STREAK_MS)

    def dragged(self, gesture, dx, dy):
        d, p = self.drag, self.view.player
        if not d or self.off or self.normal_speed is not None or not p.path:
            return
        width, height = self.view.size
        if d["kind"] is None:
            if math.hypot(dx, dy) < 12:
                return
            if min(d["x"], d["y"], width - d["x"], height - d["y"]) < EDGE:
                d["kind"] = "edge"
                return
            d["kind"] = "seek" if abs(dx) > abs(dy) else "light" if d["x"] < width / 2 else "volume"
            gesture.set_state(Gtk.EventSequenceState.CLAIMED)
            d.update(position=p.position, volume=p.mpv.volume or 0, light=self.brightness())
        if d["kind"] == "seek" and p.duration:
            d["target"] = min(max(d["position"] + dx * SECONDS_PER_PIXEL, 0), p.duration)
            moved = int(d["target"] - d["position"])
            self.view.osd.set_label(f"{'-' if moved < 0 else '+'}{abs(moved) // 60:02}:{abs(moved) % 60:02} / {clock(d['target'])}")
            self.view.osd.set_visible(True)
        elif d["kind"] == "volume":
            top = self.view.store["volume_max"]
            self.view.set_volume(d["volume"] - dy / height * top)
        elif d["kind"] == "light":
            level = min(max(d["light"] - dy / height, 0.01), 1)
            self.set_brightness(level)
            self.view.show_level(self.view.brightness, level, round(level * 100))

    def drag_ended(self, *_):
        d = self.drag
        if d and "target" in d:
            self.view.player.seek_to(d["target"])
            self.view.cancel_next()
            self.view.flash(self.view.osd, 800)
        # The tap that ends with this drag looks at it first.
        GLib.idle_add(lambda: setattr(self, "drag", None))

    def let_go(self):
        """Another video opens under the finger: lifting it must not seek there, nor give it the speed of this one."""
        self.normal_speed = None
        self.drag_cancelled()

    def drag_cancelled(self, *_):
        if self.drag and "target" in self.drag:
            self.view.osd.set_visible(False)
        self.drag = None

    def brightness(self):
        level = self.light.level
        return self.shade_level if level is None else level

    def set_brightness(self, level):
        def darken():
            self.light.name = None
            self.shade_level = level
            self.view.dark.set_visible(level < 1)
            self.view.dark.set_opacity(min(0.85, 1 - level))
        darken() if self.light.level is None else self.light.set(level, darken)

    def held(self, gesture, x, _y):
        if x < self.view.size[0] / 2 or self.off or self.view.player.paused or (self.drag and self.drag["kind"]):
            return
        gesture.set_state(Gtk.EventSequenceState.CLAIMED)
        self.normal_speed = self.view.player.speed
        self.view.player.mpv.speed = self.view.store["hold_speed"]
        self.view.hold_text.set_label(times(self.view.store["hold_speed"]))
        self.view.hold.set_visible(True)

    def released(self):
        if self.normal_speed is not None:
            self.view.player.mpv.speed, speed = self.normal_speed, self.normal_speed
            self.view.hold.set_visible(False)
            GLib.idle_add(lambda: setattr(self, "normal_speed", None) if self.normal_speed == speed else None)

    def zoomed(self, gesture, scale):
        if self.off:
            return
        gesture.set_state(Gtk.EventSequenceState.CLAIMED)
        *area, start = self.zoom
        width, height = self.view.size

        def from_middle(point):
            return point[0] - width / 2, point[1] - height / 2
        m = self.view.player.mpv
        picture = zoom.fitted(self.view.player.aspect, (m.dwidth or 0, m.dheight or 0), self.view.size)
        self.view.player.set_zoom(*zoom.pinched(area, scale, from_middle(start), from_middle(gesture.get_bounding_box_center()[1:]), picture, self.view.size))
        self.view.show_zoom()
