"""The player screen: controls, gestures, indicators and cards of the Android app (PlayerControls.kt, Gestures.kt, Indicators.kt, PlayerCards.kt)."""
import math
import os
import time

from gi.repository import Gdk, GLib, Gtk

from . import jellyfin, library, net, policy, tracks, tv, zoom
from .library import clock, frame_name, title_of
from .panels import Panel, times
from .player import ASPECTS, Player
from .thumbs import is_remote
from .system import Backlight, LockScreen
from .widgets import CENTER, END, FILL, H, START, V, Slider, box, button, clear, icon, icon_button, in_thread, label, name

HIDE_MS = 3000
RESUME_CHIP_MS = 8000
WAIT_SHOWN_AFTER_S = 0.8
SKIP_BUTTON_MS = 10000
SCREEN_ON_WHILE_PAUSED_MS = 5 * 60000
STREAK_MS = 700
EDGE = 24                  # a swipe that begins this close to an edge of the screen is the system's
SECONDS_PER_PIXEL = 0.1    # Android: 40 ms for each physical pixel of a 2.5x screen


class PlayerView(Gtk.Overlay):
    def __init__(self, window):
        super().__init__(css_classes=["video"])
        self.window, self.store = window, window.store
        self.player = Player(window.store, window.decoders)
        self.set_child(self.player)
        self.size = (420, 760)
        self.name = ""
        self.queue = []
        self.playlist = None      # paths of a network folder or channel list
        self._folder = []         # the videos next to this one, when there is no playlist
        self.sleep = None         # monotonic seconds, "end" or None
        self.locked = self.mini = False
        self.panel = None
        self.light = Backlight()
        self.lock_screen = LockScreen(self)
        self._shade_level = 1.0   # stands in for the backlight where there is none
        self._timers = {}
        self._inhibit = 0
        self.tvs = None           # [(name, control address)] once looked for
        self.tv_problem = None
        self._finding = False
        self.steering = False     # a finger is on the TV's seek bar
        self.next_on = None       # the TV that goes on with the video that opens now
        self._next = None         # (path, at) while "Up next" counts down
        self._chapter = -1
        self._skipped = set()
        self._drag = None
        self._streak = None
        self._normal_speed = None
        self._resume = 0
        self._skippable = None    # "opening", "ending" ... of the current chapter
        self._fresh = False       # its button shows for a while without the controls
        self._mouse_at = None
        self._build()
        self._gestures()
        p = self.player
        self._handlers = [p.connect("notice", lambda _, text: self.window.toast(text)), p.connect("changed", lambda *_: self._changed()), p.connect("loaded", lambda *_: self._loaded()), p.connect("moved", lambda *_: self.lock_screen.seeked()),
                          p.connect("ended", lambda *_: self._ended()),
                          p.connect("failed", lambda *_: (self._show_waiting(), self._changed()))]
        p.connect("resize", lambda *_: GLib.idle_add(self._resized))
        self._clocks = [GLib.timeout_add(250, self._tick), GLib.timeout_add_seconds(10, self.save_position)]

    def close(self):
        """The window closes: nothing may ask the player for anything after this."""
        self.light.restore()
        for handler in self._handlers:
            self.player.disconnect(handler)
        self._set_active(False)
        for source in (*self._clocks, *self._timers.values()):
            GLib.source_remove(source)
        self._timers.clear()
        if self._inhibit:
            self._let_sleep()

    @property
    def compact(self):
        return self.size[0] < 600

    # Layout

    def _layer(self, widget, h=FILL, v=FILL, visible=False, **margins):
        widget.set_halign(h)
        widget.set_valign(v)
        widget.set_visible(visible)
        for side, size in margins.items():
            widget.set_property(f"margin-{side}", size)
        self.add_overlay(widget)
        return widget

    def _build(self):
        self.dark = self._layer(Gtk.Box(css_classes=["shade-level"], can_target=False))
        self.shade = self._layer(Gtk.Box(css_classes=["shade"], can_target=False))
        self.top = self._layer(box(H, css=("top-shade",)), v=START)
        self.previous = button(icon("previous", 34), lambda: self.go(-1), "center-button", tip="Previous video", valign=CENTER)
        self.play_icon = icon("pause", 46)
        self.play_button = button(self.play_icon, self.toggle_pause, "center-button", "big", tip="Play or pause")
        self.next = button(icon("next", 34), lambda: self.go(1), "center-button", tip="Next video", valign=CENTER)
        self.center = self._layer(box(H, self.previous, self.play_button, self.next, spacing=20), CENTER, CENTER)
        self.now, self.end = label("00:00", "time", "numeric"), Gtk.Label(css_classes=["numeric"])
        self.steps = box(H, button(icon("navigate-before", 20), lambda: self._frame(False), "step-button", tip="One picture back"),
                         button(icon("navigate-next", 20), lambda: self._frame(True), "step-button", tip="One picture forward"), spacing=12, halign=CENTER)
        times_row = Gtk.CenterBox(start_widget=self.now, center_widget=self.steps, end_widget=button(self.end, self._toggle_remaining, "time", "end", tip="Time left or length"))
        self.seek = Slider(0, 1, 0, big=True, video=True, scrolls=False)
        name(self.seek, "Position")
        self.seek.connect("moved", self._scrub)
        self.seek.connect("done", self._scrubbed)
        self.scrub_label = label("", "scrub-label", xalign=0.5, halign=START, justify=Gtk.Justification.CENTER, lines=2, opacity=0)
        self.bottom = self._layer(box(V, times_row, self.scrub_label, self.seek, css=("bottom-shade",), spacing=2), v=END)

        self.skip_button = self._layer(button(box(H, label(""), icon("next", 18), spacing=6), self._skip_chapter, "skip-button"), END, END, end=24, bottom=110)
        self.resume_text = label("")
        self.resume_card = self._layer(box(H, self.resume_text, self._card_button("Start over", self._start_over, "replay", True), css=("card", "resume"), spacing=10),
                                       START, END, start=24, bottom=124)
        self.next_when, self.next_title = label("", "body-s", "muted"), label("", "body-m", "semi", lines=2)
        self.next_card = self._layer(box(V, self.next_when, self.next_title, box(H, self._card_button("Play now", self._play_next_now, "play-arrow", True),
                                                                                self._card_button("Cancel", self._cancel_next), spacing=8), css=("card",), spacing=8),
                                     END, END, end=24, bottom=110)
        self.next_card.set_size_request(200, -1)
        self.next_title.set_max_width_chars(34)

        self.brightness, self.volume = self._level("brightness-medium", START), self._level("volume-up", END)
        self.ring = self._layer(Gtk.Spinner(can_target=False, css_classes=["waiting"]), CENTER, CENTER)
        name(self.ring, "Loading")
        self.ring.set_size_request(84, 84)
        self.failure = self._layer(label("", "osd", "small", "failure", xalign=0.5, wrap=True, can_target=False), CENTER, CENTER, top=150, start=24, end=24)
        self._waits_since = None
        self.osd = self._layer(label("", "osd", "numeric", can_target=False), CENTER, CENTER)
        self.aspect_text = self._layer(label("", "osd", "small", can_target=False), CENTER, CENTER)
        self.sides = {}
        for side, symbol, h in (("left", "fast-rewind", START), ("right", "forward", END)):
            text = label("", xalign=0.5)
            self.sides[side] = self._layer(box(H, box(V, icon(symbol, 34), text, spacing=6, hexpand=True, halign=CENTER, valign=CENTER), css=("skip-side", side),
                                               can_target=False), h), text
        self.hold_text = label("")
        self.hold = self._layer(box(H, icon("fast-forward", 18), self.hold_text, css=("osd", "hold"), spacing=6, can_target=False), CENTER, START, top=24)
        self.zoom_text = label("")
        self.zoom_button = self._layer(button(box(H, icon("zoom-in", 16), self.zoom_text, spacing=6), self._reset_zoom, "osd", "zoom", tip="Reset zoom"), CENTER, START, top=110)
        self.unlock = self._layer(button(box(H, icon("lock", 22), label("Unlock"), spacing=8), lambda: self.set_locked(False), "unlock", tip="Unlock"), START, START, top=28, start=28)
        self.mini_buttons = self._layer(box(H, icon_button("play-arrow", "Play or pause", self.toggle_pause), icon_button("close", "Close", self.leave), css=("shade",)), FILL, END)
        self.mini_buttons.set_halign(CENTER)

    def _card_button(self, text, action, symbol=None, accent=False):
        return button(box(H, icon(symbol, 16) if symbol else None, label(text), spacing=5), action, "card-button", *(("on",) if accent else ()), tip=text)

    def _level(self, symbol, side):
        bar = Gtk.LevelBar(orientation=V, inverted=True, height_request=96, halign=CENTER, max_value=1)
        bar.set_size_request(4, 96)
        for offset in ("low", "high", "full"):
            bar.remove_offset_value(offset)
        w = self._layer(box(V, icon(symbol, 20), bar, label("", xalign=0.5), css=("level",), spacing=8, can_target=False), side, CENTER,
                        **{"start" if side == START else "end": 64})
        w.bar = bar
        return w

    def _fill_top(self):
        """Portrait has no room: speed, chapters, aspect and the mini player are in the More panel there."""
        clear(self.top)
        p, wide = self.player, not self.compact
        chapters, at = p.chapters, p.chapter
        chapter = tracks.chapter_title(chapters, at) if 0 <= at < len(chapters) else None
        text = box(V, label(self.name, *(("body-m",) if self.compact else ("title-m",)), "semi", lines=2 if self.compact else 1),
                   label(chapter, "body-s", "muted") if chapter else None, hexpand=True, valign=CENTER, margin_start=8)
        panel = lambda kind: lambda: self.open_panel(kind)  # noqa: E731
        busy = self.sleep or p.ab[0] is not None or p.looping
        for w in (icon_button("arrow-back", "Back", self.leave, 26), text,
                  self._chip("QUALITY" if self.store["quality"] else "EFFICIENT", self.toggle_quality, self.store["quality"]) if wide else None,
                  self._chip(times(p.speed), panel("speed"), p.speed != 1.0) if wide else None,
                  icon_button("toc", "Chapters", panel("chapters")) if wide and len(chapters) > 1 else None,
                  icon_button("audiotrack", "Audio", panel("audio")),
                  icon_button("subtitles", "Subtitles", panel("subtitles"), 24, *(("accent",) if p.selected("sub") != "no" else ())),
                  icon_button("aspect-ratio", "Aspect", self.cycle_aspect) if wide else None,
                  icon_button("pip", "Mini player", self.shrink) if wide else None,
                  icon_button("more-vert", "More", panel("more"), 24, *(("accent",) if busy else ())),
                  icon_button("lock", "Lock", lambda: self.set_locked(True), 22)):
            if w:
                self.top.append(w)

    @staticmethod
    def _chip(text, action, on):
        return button(Gtk.Label(label=text), action, "bar-chip", *(("on",) if on else ()), tip=text, valign=CENTER, margin_start=8)

    def _resized(self):
        size = (self.player.get_width(), self.player.get_height())
        if size != self.size and min(size) > 0:
            self.size = size
            for w, _ in self.sides.values():
                w.set_size_request(int(size[0] * 0.42), -1)
            if self.panel:
                self.panel.place()
            self._fill_top()
        return False

    # Opening and leaving

    def play(self, path, title=None, playlist=None, entry=None, start=None, stay=False):
        """[stay]: the next video of a small player plays small too, also when a headset or the lock screen asks for it."""
        self.save_position(stopped=True)
        jellyfin.adopt(path, self.store)
        self.playlist = playlist
        self._look_around(path)
        self._cancel_next()
        self._skipped.clear()
        self._chapter = -1
        self._skippable = None
        self._normal_speed = None  # a finger may still hold: letting go must not give the new video the speed of this one
        self._drag_cancelled()
        self.seek.let_go()  # or lifting the finger would seek in the new video
        self.scrub_label.set_opacity(0)
        self.seek.ticks = []
        self.name = title or title_of(path)
        self.next_on = None
        at = self.store.resume_at(path) if start is None else start
        self.window.player_shown(False) if stay and self.mini else self.expand()
        for w in (self.resume_card, self.skip_button, self.hold, self.zoom_button):
            w.set_visible(False)
        self._resume = at
        self.set_locked(False)
        self.player.open(path, at, entry.agent if entry else "", entry.referrer if entry else "")
        self.show_controls(True)

    def expand(self):
        self.mini = False
        self.set_css_classes(["video"])
        self.mini_buttons.set_visible(False)
        self.set_property("margin-end", 0)
        self.set_property("margin-bottom", 0)
        self.set_halign(FILL)
        self.set_valign(FILL)
        self.set_size_request(-1, -1)
        self.set_overflow(Gtk.Overflow.VISIBLE)
        self.set_visible(True)
        self.next_card.set_visible(bool(self._next))
        self.zoom_button.set_visible(self.player.zoom[0] > 0.01)
        self.window.player_shown(True)
        self.player.grab_focus()

    def shrink(self):
        """Android's picture-in-picture is a small window over other apps; here it stays over the library."""
        self.close_panel()
        self.show_controls(False)
        self.mini = True
        self.set_css_classes(["video", "mini"])
        self.mini_buttons.set_visible(True)
        self.set_property("margin-end", 16)
        self.set_property("margin-bottom", 16)
        self.set_halign(END)
        self.set_valign(END)
        self.set_size_request(232, 131)
        self.set_overflow(Gtk.Overflow.HIDDEN)
        for w in (self.skip_button, self.resume_card, self.next_card, self.zoom_button):
            w.set_visible(False)
        self.window.player_shown(False)

    def leave(self):
        self.save_position(stopped=True)
        self.close_panel()
        self._cancel_next()
        self.player.stop()
        self.sleep = None
        self.light.restore()
        self.set_visible(False)
        self.mini = False
        self._set_active(False)
        self.store.save()
        self.window.player_shown(False)

    def back(self):
        """Escape and the back key: a panel first, then the player."""
        if self.panel:
            self.close_panel()
        elif not self.locked:
            self.leave()

    def _loaded(self):
        if self._resume:
            self.resume_text.set_label(f"Resumed at {clock(self._resume)}")
            self.resume_card.set_visible(not self.mini)
            self._later("resume", RESUME_CHIP_MS, lambda: self.resume_card.set_visible(False))
        duration = self.player.duration
        self.seek.ticks = [c["time"] / duration for c in self.player.chapters if c.get("time") and duration]
        self._changed()
        if self.next_on:
            self.resume_card.set_visible(False)
            self.play_on_tv(*self.next_on)

    def _start_over(self):
        self.resume_card.set_visible(False)
        self.player.seek_to(0)

    def save_position(self, stopped=False):
        p = self.player
        if p.ready and p.duration:
            self.store.set_position(p.path, p.duration if p.ended else p.position, p.duration)
            jellyfin.report(p.path, p.duration if p.ended else p.position, p.mpv.pause, stopped)
            if not p.mpv.pause:
                self.store.save()
        return True

    # What plays next

    def _look_around(self, path):
        """The videos of the same folder, for the previous and next buttons. In a thread: it may be large, or on a server."""
        self._folder = []
        if self.playlist or "://" in path:
            return

        def found(videos, _):
            if self.player.path == path:
                self._folder = videos or []
                self._changed()
        in_thread(lambda: library.videos_in(os.path.dirname(path)), found)

    def _in_folder(self, step, again=True):
        """[again]: the folder is read once more, as videos may have come or gone; not for one on a server."""
        path = self.player.path
        if not path:
            return None
        if again and not self.playlist and not is_remote(path):
            self._folder = library.videos_in(os.path.dirname(path))
        return library.neighbour_in(self.playlist or self._folder, path, step)

    def queued(self):
        """The next video of the queue; files that are gone by now are dropped, like PlayQueue.peekExisting."""
        while self.queue and not library.present(self.queue[0]):
            self.queue.pop(0)
        return self.queue[0] if self.queue else None

    def renamed(self, old, new):
        self.queue[:] = [new if p == old else p for p in self.queue]
        self.window.cast.renamed(old, new)
        if self.player.path == old:  # its position is saved under the new name from now on
            self.player.path = new
            self.name = title_of(new)
            self._look_around(new)

    def deleted(self, path):
        """The video that plays here is gone: it stops, before its history is forgotten."""
        self.queue[:] = [p for p in self.queue if p != path]
        self.window.cast.deleted(path)
        if self.player.path == path:
            self.leave()

    def next_path(self):
        return self.queued() or self._in_folder(1, again=False)

    def previous_path(self):
        return self._in_folder(-1, again=False)

    def go(self, step):
        if step > 0 and self.queued():
            self.play_queued(0)
        elif other := self._in_folder(step):
            self.play(other, playlist=self.playlist, stay=True)

    def _play_follower(self, path):
        self.play_queued(0) if self.queue and self.queue[0] == path else self.play(path, playlist=self.playlist, stay=True)

    def play_queued(self, i):
        self.play(self.queue.pop(i), stay=True)

    def _follower(self):
        """What plays by itself after this video, or None."""
        if self.sleep == "end":
            self.sleep = None
            return None
        return self.queued() or (self._in_folder(1) if self.store["auto_next"] else None)

    def _ended(self):
        if self.player.looping:
            return
        self.save_position()
        if path := self._follower():
            self._next = (path, time.monotonic() + self.store["countdown"])
            self.next_title.set_label(title_of(path))
            self.next_card.set_visible(not self.mini)
            self._count_down()
            return
        self.show_controls(not self.mini)

    def _count_down(self):
        if self._next:
            left = math.ceil(self._next[1] - time.monotonic())
            self.next_when.set_label(f"Up next in {left} s")
            if left <= 0:
                self._play_next_now()

    def _play_next_now(self):
        path = self._next[0] if self._next else None
        self._cancel_next()
        if path:
            self._play_follower(path)

    def _cancel_next(self):
        self._next = None
        self.next_card.set_visible(False)

    # Controls

    def show_controls(self, visible):
        visible = visible and not self.mini
        if visible and not self.locked:
            self._fill_top()
            self._show_time()
        for w in (self.shade, self.top, self.center, self.bottom):
            w.set_visible(visible and not self.locked)
        self.unlock.set_visible(self.locked and visible)
        self._place_skip()
        if visible:
            self._later("hide", HIDE_MS, self._auto_hide)
        cursor = None if visible or self.mini else Gdk.Cursor.new_from_name("none")
        self.set_cursor(cursor)

    @property
    def controls(self):
        return self.top.get_visible()

    def _auto_hide(self):
        if self.player.paused and not self.locked or self.panel or self.seek.dragging:
            self._later("hide", HIDE_MS, self._auto_hide)
        else:
            self.show_controls(False)

    def _stop_timer(self, key):
        if key in self._timers:
            GLib.source_remove(self._timers.pop(key))

    def _later(self, key, ms, action):
        self._stop_timer(key)

        def run():
            self._timers.pop(key, None)
            action()
            return False
        self._timers[key] = GLib.timeout_add(ms, run)

    def _changed(self):
        paused = self.player.paused
        self.play_icon.set_from_icon_name(f"vp-{'play-arrow' if paused else 'pause'}-symbolic")
        self.mini_buttons.get_first_child().get_child().set_from_icon_name(f"vp-{'play-arrow' if paused else 'pause'}-symbolic")
        self.steps.set_visible(paused)
        self.previous.set_sensitive(bool(self.previous_path()))
        self.next.set_sensitive(bool(self.next_path()))
        self._set_active(bool(self.player.path) and not paused and not self.player.failure)
        self._chapter_changed()
        if self.controls:
            self._fill_top()
        if self.panel and not self.panel.sheet.get_state_flags() & Gtk.StateFlags.ACTIVE and self.panel.kind in ("subtitles", "audio", "chapters", "more"):
            self.panel.fill()
        self.lock_screen.changed()

    def _set_active(self, playing):
        """Keeps the screen on and the thumbnails waiting while a video plays."""
        app = self.window.get_application()
        self.window.thumbs.pause(playing)
        self.lock_screen.show(bool(self.player.path))
        if playing and not self._inhibit:
            self._inhibit = app.inhibit(self.window, Gtk.ApplicationInhibitFlags.IDLE, "Playing a video")
        if playing or not self.player.path:
            self._stop_timer("awake")
        if not playing and self._inhibit:
            if not self.player.path:
                self._let_sleep()
            elif "awake" not in self._timers:  # a pause to look at the picture keeps the screen on, a forgotten player does not
                self._later("awake", SCREEN_ON_WHILE_PAUSED_MS, self._let_sleep)

    def _let_sleep(self):
        self.window.get_application().uninhibit(self._inhibit)
        self._inhibit = 0

    def _tick(self):
        if self._next and not self.player.ended:  # went back, by whatever key or button: this video goes on
            self._cancel_next()
        elif self._next:
            self._count_down()
        if isinstance(self.sleep, float) and time.monotonic() >= self.sleep:
            self.sleep = None
            self._cancel_next()
            self.player.mpv.pause = True
            self.window.cast.set_playing(False)
        if self.controls and not self.seek.dragging:
            self._show_time()
        self._show_waiting()
        return True

    def _show_waiting(self):
        """A ring around the play button while a video opens or buffers; why it cannot be played, until the next one opens."""
        p, now = self.player, time.monotonic()
        self._waits_since = (self._waits_since or now) if p.waiting else None
        ring = self._waits_since is not None and now - self._waits_since >= WAIT_SHOWN_AFTER_S
        if ring != self.ring.get_visible():
            self.ring.set_visible(ring)
            self.ring.set_spinning(ring)
        if p.failure:
            self.next_on = None
            self.failure.set_label(net.failure_text(p.failure, p.path or ""))
        self.failure.set_visible(bool(p.failure) and not self.mini)

    def _show_time(self, at=None):
        p = self.player
        at, duration = p.position if at is None else at, p.duration
        if not self.seek.dragging:
            self.seek.set(at, max(1, duration))
        if clock(at) != self.now.get_label():
            self.seek.update_property([Gtk.AccessibleProperty.VALUE_TEXT], [clock(at)])
        self.now.set_label(clock(at))
        self.end.set_label(f"-{clock(int(duration) - int(at))}" if self.store["show_remaining"] and duration else clock(duration))

    def _toggle_remaining(self):
        self.store["show_remaining"] = not self.store["show_remaining"]
        self._show_time()
        self.show_controls(True)

    def _scrub(self, _, value):
        p = self.player
        if p.duration:
            p.seek_to(value, exact=False)
        self._show_time(value)
        chapters = p.chapters
        i = max((i for i, c in enumerate(chapters) if c.get("time", 0) <= value), default=None)
        self.scrub_label.set_label(clock(value) + (f"\n{tracks.chapter_title(chapters, i)}" if i is not None else ""))
        self.scrub_label.set_opacity(1)
        width, own = self.seek.get_width(), max(64, self.scrub_label.get_width())
        self.scrub_label.set_margin_start(int(min(max(self.seek.fraction * width - own / 2, 0), max(0, width - own))))

    def _scrubbed(self, _, value):
        self.player.seek_to(value)
        self.scrub_label.set_opacity(0)
        self._cancel_next()
        self.show_controls(True)

    def _frame(self, forward):
        self.player.frame_step(forward)
        self.show_controls(True)

    def set_paused(self, paused):
        p = self.player
        if p.ended and not paused:
            self._cancel_next()
            p.seek_to(0)
        p.mpv.pause = paused

    def toggle_pause(self):
        self.set_paused(not self.player.paused)
        self.show_controls(not self.mini)

    def set_locked(self, locked):
        self.locked = locked
        if locked:
            self.close_panel()
        self.show_controls(True)

    # Chapters

    def _chapter_changed(self):
        p = self.player
        if not p.ready or p.chapter == self._chapter:
            return
        self._chapter = p.chapter
        chapters, at = p.chapters, p.chapter
        kind = tracks.chapter_kind(chapters[at].get("title")) if 0 <= at < len(chapters) else None
        self._skippable = kind
        self._fresh = bool(kind)
        if kind:
            skip = self.store.show(p.path).get("skip")
            if (self.store["auto_skip"] if skip is None else skip) and p.chapter not in self._skipped:
                self._skipped.add(p.chapter)
                self._skip_chapter()
                return
            self.skip_button.get_child().get_first_child().set_label(f"Skip {kind}")
            self._later("skip", SKIP_BUTTON_MS, lambda: (setattr(self, "_fresh", False), self._place_skip()))
        self._place_skip()

    def _place_skip(self):
        self.skip_button.set_visible(bool(self._skippable) and (self._fresh or self.controls) and not self.locked and not self.mini)

    def _skip_chapter(self):
        p = self.player
        chapters, at = p.chapters, p.chapter
        later = [c["time"] for c in chapters if c.get("time", 0) > chapters[at].get("time", 0)] if 0 <= at < len(chapters) else []
        p.seek_to(min(later) if later else p.duration)

    def go_to_chapter(self, i):
        chapters = self.player.chapters
        if i < len(chapters):
            self.player.seek_to(chapters[i].get("time", 0))

    # Panels and what they change

    def open_panel(self, kind):
        self.close_panel(show=False)
        self.resume_card.set_visible(False)
        self.panel = Panel(self, kind)
        self.add_overlay(self.panel)
        self.show_controls(False)

    def refresh_panel(self):
        if self.panel:
            self.panel.fill()

    def close_panel(self, show=True):
        if self.panel:
            self.remove_overlay(self.panel)
            self.panel = None
            if show:
                self.show_controls(True)

    def set(self, key, value):
        self.store[key] = value
        self.store.save()
        self.player.apply()
        self.refresh_panel()

    def choose_audio(self, aid):
        p = self.player
        p.mpv["aid"] = aid
        t = next((t for t in p.tracks if t.get("type") == "audio" and t["id"] == aid), None)
        self.store.choose(p.path, aid=aid, aid_is=t and tracks.identity(t))
        if t and t.get("lang"):
            self.store.choose_show(p.path, audio_lang=t["lang"], audio_title=(t.get("title") or "").strip().lower())
        self.close_panel()

    def choose_subtitle(self, sid):
        p = self.player
        p.mpv["sid"] = sid
        t = next((t for t in p.tracks if t.get("type") == "sub" and t["id"] == sid), None)
        self.store.choose(p.path, sid=sid, sid_is=t and tracks.identity(t))
        if sid == "no":
            p.mpv["secondary-sid"] = "no"
            self.store.choose_show(p.path, sub_off=True)
        elif t:
            self.store.choose_show(p.path, sub_off=None, sub_lang=t.get("lang"), sub_title=(t.get("title") or "").strip().lower(), sub_signs=tracks.is_signs(t))
        self.close_panel()

    def load_subtitle(self, file):
        """A file picked by hand: it comes back with this video, as on Android."""
        if (sid := self.player.add_subtitle(file)) is None:
            self.window.toast("This subtitle file cannot be read")
            return
        self.store.choose(self.player.path, sub_file=file)
        self.choose_subtitle(sid)

    def _next_track(self, kind):
        p = self.player
        there = [t for t in p.tracks if t.get("type") == kind]
        if kind == "audio" and not there:
            return
        i = tracks.after(there, p.selected(kind), off=kind == "sub")
        (self.choose_subtitle if kind == "sub" else self.choose_audio)(i)
        self.window.toast(f"{'Subtitle' if kind == 'sub' else 'Audio'}: {next((tracks.label(t) for t in there if t['id'] == i), 'off')}")

    def choose_second(self, sid):
        self.player.mpv["secondary-sid"] = sid
        self.store["sub_second"] = next((t.get("lang") or "" for t in self.player.tracks if t.get("type") == "sub" and t["id"] == sid), "")
        self.store.save()

    def set_speed(self, speed, keep=True):
        self.player.mpv.speed = round(speed, 2)
        if keep:
            show = self.store.show(self.player.path).get("speed")
            self.store.choose(self.player.path, speed=None if speed == (show or 1.0) else round(speed, 2))

    def set_sleep(self, minutes):
        self.sleep = time.monotonic() + minutes * 60.0 if isinstance(minutes, int) else minutes
        if minutes == "end":  # a repeat would keep the video from ever ending
            self.player.stop_loops()
        self.refresh_panel()

    def sleep_text(self):
        if not self.sleep:
            return "Off"
        if self.sleep == "end":
            return "At the end of this video"
        left = max(0, self.sleep - time.monotonic())
        return f"Pauses in {math.ceil(left / 60)} min" if left >= 60 else f"Pauses in 0:{math.ceil(left):02}"

    def toggle_quality(self):
        self.player.set_quality(not self.store["quality"])
        self.store.save()
        self.refresh_panel()
        self.controls and self.show_controls(True)

    def choose_decoder(self, way):
        if way == self.player.choice == self.player.way:
            return
        self.player.choose(way)
        GLib.timeout_add(600, lambda: self.refresh_panel() and False)
        if way != policy.SOFTWARE:
            GLib.timeout_add_seconds(2, lambda: None if self.player.in_hardware else self.window.toast("This phone cannot decode this video in hardware"))

    def find_tvs(self):
        if self._finding:
            return
        self._finding = True

        def done(found, error):
            self._finding, self.tvs, self.tv_problem = False, found or [], error
            if self.panel and self.panel.kind == "tv":
                self.refresh_panel()
        in_thread(tv.discover, done)

    def play_on_tv(self, name, control):
        p = self.player
        self.next_on = None
        if p.path:
            p.mpv.pause = True
            agent, referrer = p.source
            self.window.cast.play(name, control, tv.Video(p.path, self.name, p.position if p.ready else 0.0, p.duration if p.ready else 0.0, agent, referrer, bool(jellyfin.headers_for(p.path)),
                                                         p.subtitle_file, self.store["sub_encoding"]))

    def continue_from_tv(self, status):
        """The TV stopped: go on from there here, and remember it. After the end the next video follows on the TV."""
        here = self.player.path == status.video.path
        if status.started and here:
            self.player.seek_to(status.position)
        if status.started and status.duration and library.present(status.video.path):
            self.store.set_position(status.video.path, status.position, status.duration)
        if status.finished and here and (path := self._follower()):
            self._play_follower(path)
            self.player.mpv.pause = True
            self.next_on = status.tv, status.control
            self.store.set_position(status.video.path, status.position, status.duration)  # play() saved where this app had paused

    def save_frame(self):
        p = self.player
        if not p.path:
            return
        folder = os.path.join(GLib.get_user_special_dir(GLib.UserDirectory.DIRECTORY_PICTURES) or os.path.expanduser("~/Pictures"), "Vibe Player")
        path, png = os.path.join(folder, frame_name(self.name, p.position)), self.store["frames_png"]

        def work():
            os.makedirs(folder, exist_ok=True)
            p.save_frame(path, png)

        def done(_, error):
            if error:
                print("save frame:", error)
            self.window.toast("The frame could not be saved" if error else "Saved to Pictures/Vibe Player")
        in_thread(work, done)

    def _change_speed(self, step):
        speed = min(max((self.player.mpv.speed or 1.0) + step, 0.25), 4.0)
        self.set_speed(speed)
        self.window.toast(f"Speed {times(speed)}")

    def cycle_aspect(self):
        p = self.player
        p.set_aspect(ASPECTS[(ASPECTS.index(p.aspect) + 1) % len(ASPECTS)])
        self.store.choose(p.path, aspect=None if p.aspect == "fit" else p.aspect)
        self.aspect_text.set_label(p.aspect.capitalize())
        self._flash(self.aspect_text, 800)
        self.controls and self.show_controls(True)

    def _flash(self, widget, ms):
        widget.set_visible(not self.mini)
        self._later(f"flash{id(widget)}", ms, lambda: widget.set_visible(False))

    # Gestures

    def _gestures(self):
        click = Gtk.GestureClick()
        click.connect("released", self._tapped)
        drag = Gtk.GestureDrag()
        drag.connect("drag-begin", lambda _, x, y: setattr(self, "_drag", {"x": x, "y": y, "kind": None}))
        drag.connect("drag-update", self._dragged)
        drag.connect("drag-end", self._drag_ended)
        drag.connect("cancel", self._drag_cancelled)
        press = Gtk.GestureLongPress()
        press.connect("pressed", self._held)
        press.connect("end", lambda *_: self._released())
        press.connect("cancel", lambda *_: self._released())
        pinch = Gtk.GestureZoom()
        pinch.connect("begin", lambda g, _: setattr(self, "_zoom", (*self.player.zoom, g.get_bounding_box_center()[1:])))
        pinch.connect("scale-changed", self._zoomed)
        pinch.connect("end", lambda *_: self.player.zoom[0] < 0.05 and self._reset_zoom())
        for g in (click, drag, press, pinch):
            self.add_controller(g)
        move = Gtk.EventControllerMotion()
        move.connect("motion", self._mouse)
        self.add_controller(move)

    def _mouse(self, controller, x, y):
        """A mouse brings the controls up by moving; a finger only by a tap."""
        device = controller.get_current_event_device()
        if device and device.get_source() == Gdk.InputSource.MOUSE and not self.mini and not self.panel and (x, y) != self._mouse_at:
            if self._mouse_at and not self.controls:
                self.show_controls(True)
            self._mouse_at = (x, y)

    def _tapped(self, _, presses, x, y):
        if self._drag and self._drag["kind"] or self._normal_speed is not None:
            return
        if self.mini:
            self.expand()
            self.show_controls(True)
            return
        if self.locked:
            self.show_controls(not self.unlock.get_visible())
            return
        side = "left" if x < self.size[0] / 2 else "right"
        now = time.monotonic()
        streak = self._streak if self._streak and self._streak["side"] == side and now - self._streak["at"] < STREAK_MS / 1000 else None
        if presses < 2 and not streak:
            self._streak = None
            self.show_controls(not self.controls)
            return
        step = self.store["skip_seconds"]
        self._streak = {"side": side, "at": now, "sum": (streak["sum"] if streak else 0) + step}
        self.player.seek_by(-step if side == "left" else step)
        w, text = self.sides[side]
        text.set_label(f"{'-' if side == 'left' else '+'}{self._streak['sum']} s")
        self.sides["right" if side == "left" else "left"][0].set_visible(False)
        self._flash(w, STREAK_MS)

    def _dragged(self, gesture, dx, dy):
        d, p = self._drag, self.player
        if not d or self.mini or self.locked or self.panel or self._normal_speed is not None or not self.store["gestures"] or not p.path:
            return
        width, height = self.size
        if d["kind"] is None:
            if math.hypot(dx, dy) < 12:
                return
            if min(d["x"], d["y"], width - d["x"], height - d["y"]) < EDGE:
                d["kind"] = "edge"
                return
            d["kind"] = "seek" if abs(dx) > abs(dy) else "light" if d["x"] < width / 2 else "volume"
            gesture.set_state(Gtk.EventSequenceState.CLAIMED)
            d.update(position=p.position, volume=p.mpv.volume or 0, light=self._brightness())
        if d["kind"] == "seek" and p.duration:
            d["target"] = min(max(d["position"] + dx * SECONDS_PER_PIXEL, 0), p.duration)
            moved = int(d["target"] - d["position"])
            self.osd.set_label(f"{'-' if moved < 0 else '+'}{abs(moved) // 60:02}:{abs(moved) % 60:02} / {clock(d['target'])}")
            self.osd.set_visible(True)
        elif d["kind"] == "volume":
            top = self.store["volume_max"]
            self._set_volume(d["volume"] - dy / height * top)
        elif d["kind"] == "light":
            level = min(max(d["light"] - dy / height, 0.01), 1)
            self._set_brightness(level)
            self._show_level(self.brightness, level, round(level * 100))

    def _drag_ended(self, *_):
        d = self._drag
        if d and "target" in d:
            self.player.seek_to(d["target"])
            self._cancel_next()
            self._flash(self.osd, 800)
        # The tap that ends with this drag looks at it first.
        GLib.idle_add(lambda: setattr(self, "_drag", None))

    def _drag_cancelled(self, *_):
        if self._drag and "target" in self._drag:
            self.osd.set_visible(False)
        self._drag = None

    def _set_volume(self, volume):
        volume = round(min(max(volume, 0), self.store["volume_max"]))
        self.player.mpv.volume = volume
        self.volume.get_first_child().set_from_icon_name(f"vp-volume-{'off' if volume <= 0 else 'down' if volume < 50 else 'up'}-symbolic")
        self._show_level(self.volume, min(volume / 100, 1), volume)

    def _show_level(self, widget, fraction, percent):
        widget.bar.set_value(fraction)
        widget.get_last_child().set_label(str(percent))
        widget.set_css_classes(["level", "boost"] if percent > 100 else ["level"])
        self._flash(widget, 1000)

    def _brightness(self):
        level = self.light.level
        return self._shade_level if level is None else level

    def _set_brightness(self, level):
        def darken():
            self.light.name = None
            self._shade_level = level
            self.dark.set_visible(level < 1)
            self.dark.set_opacity(min(0.85, 1 - level))
        darken() if self.light.level is None else self.light.set(level, darken)

    def _held(self, gesture, x, _y):
        if x < self.size[0] / 2 or self.mini or self.locked or self.panel or not self.store["gestures"] or self.player.paused or (self._drag and self._drag["kind"]):
            return
        gesture.set_state(Gtk.EventSequenceState.CLAIMED)
        self._normal_speed = self.player.speed
        self.player.mpv.speed = self.store["hold_speed"]
        self.hold_text.set_label(times(self.store["hold_speed"]))
        self.hold.set_visible(True)

    def _released(self):
        if self._normal_speed is not None:
            self.player.mpv.speed, speed = self._normal_speed, self._normal_speed
            self.hold.set_visible(False)
            GLib.idle_add(lambda: setattr(self, "_normal_speed", None) if self._normal_speed == speed else None)

    def _zoomed(self, gesture, scale):
        if self.mini or self.locked or self.panel or not self.store["gestures"]:
            return
        gesture.set_state(Gtk.EventSequenceState.CLAIMED)
        *area, start = self._zoom
        width, height = self.size

        def from_middle(point):
            return point[0] - width / 2, point[1] - height / 2
        m = self.player.mpv
        picture = zoom.fitted(self.player.aspect, (m.dwidth or 0, m.dheight or 0), self.size)
        self.player.set_zoom(*zoom.pinched(area, scale, from_middle(start), from_middle(gesture.get_bounding_box_center()[1:]), picture, self.size))
        level = self.player.zoom[0]
        self.zoom_text.set_label(f"Reset Zoom ({round(2 ** level * 100)}%)")
        self.zoom_button.set_visible(level > 0.01)

    def _reset_zoom(self):
        self.player.reset_zoom()
        self.zoom_button.set_visible(False)

    def key(self, key):
        step = self.store["skip_seconds"]
        volume = self.player.mpv.volume or 0
        # The same keys as PlayerKeys.kt, and f for the window.
        actions = {Gdk.KEY_space: self.toggle_pause, Gdk.KEY_k: self.toggle_pause, Gdk.KEY_AudioPlay: self.toggle_pause,
                   Gdk.KEY_Left: lambda: self.player.seek_by(-step), Gdk.KEY_j: lambda: self.player.seek_by(-step),
                   Gdk.KEY_Right: lambda: self.player.seek_by(step), Gdk.KEY_l: lambda: self.player.seek_by(step),
                   Gdk.KEY_Up: lambda: self._set_volume(volume + 5), Gdk.KEY_Down: lambda: self._set_volume(volume - 5),
                   Gdk.KEY_n: lambda: self.go(1), Gdk.KEY_p: lambda: self.go(-1), Gdk.KEY_f: self.window.toggle_fullscreen,
                   Gdk.KEY_Page_Up: lambda: self.player.step_chapter(-1), Gdk.KEY_Page_Down: lambda: self.player.step_chapter(1),
                   Gdk.KEY_comma: lambda: self._frame(False), Gdk.KEY_period: lambda: self._frame(True),
                   Gdk.KEY_bracketleft: lambda: self._change_speed(-0.25), Gdk.KEY_bracketright: lambda: self._change_speed(0.25),
                   Gdk.KEY_v: lambda: self._next_track("sub"), Gdk.KEY_b: lambda: self._next_track("audio"),
                   Gdk.KEY_a: self.cycle_aspect, Gdk.KEY_c: self.save_frame, Gdk.KEY_Return: lambda: self.show_controls(not self.controls)}
        if key in (Gdk.KEY_question, Gdk.KEY_F1) and not self.locked:
            self.close_panel() if self.panel and self.panel.kind == "keys" else self.open_panel("keys")
            return True
        if key in actions and not self.locked and not self.panel:
            actions[key]()
            return True
        return False
