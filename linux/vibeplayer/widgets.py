"""The building blocks of the Android app's screens in GTK: icons, chips, rows, the slider, dialogs and bottom sheets."""
import threading

from gi.repository import Gdk, GLib, GObject, Graphene, Gsk, Gtk, Pango

from .theme import COLORS

V, H = Gtk.Orientation.VERTICAL, Gtk.Orientation.HORIZONTAL
START, END, CENTER, FILL = Gtk.Align.START, Gtk.Align.END, Gtk.Align.CENTER, Gtk.Align.FILL


def icon(name, size=24, *css, **props):
    return Gtk.Image(icon_name=f"vp-{name}-symbolic", pixel_size=size, css_classes=list(css), **props)


def label(text, *css, lines=1, wrap=False, xalign=0.0, **props):
    """[lines] with an ellipsis, or all of the text with [wrap]."""
    w = Gtk.Label(label=text, css_classes=list(css), xalign=xalign, **props)
    if wrap or lines > 1:
        w.set_wrap(True)
        w.set_wrap_mode(Pango.WrapMode.WORD_CHAR)
        w.set_natural_wrap_mode(Gtk.NaturalWrapMode.NONE)
    if not wrap:
        w.set_ellipsize(Pango.EllipsizeMode.END)
        w.set_lines(lines)
    return w


def box(orientation, *children, spacing=0, css=(), **props):
    b = Gtk.Box(orientation=orientation, spacing=spacing, css_classes=list(css), **props)
    for child in children:
        if child is not None:
            b.append(child)
    return b


def name(widget, text):
    """What a screen reader says."""
    widget.update_property([Gtk.AccessibleProperty.LABEL], [text])
    return widget


def button(child, action, *css, tip=None, **props):
    # Its own CSS name: the desktop theme's button rules do not apply.
    b = Gtk.Button(css_name="vibe-button", child=child, css_classes=["plain", "tap", *css], **props)
    b.connect("clicked", lambda *_: action())
    if tip:
        name(b, tip)
    return b


def icon_button(symbol, tip, action, size=24, *css):
    return button(icon(symbol, size), action, "icon-button", *css, tip=tip, valign=CENTER, halign=CENTER)


def pill(text, action, *css):
    return button(Gtk.Label(label=text), action, "pill", *css, valign=CENTER)


def text_button(text, action, *css):
    return button(Gtk.Label(label=text), action, "text-button", *css, valign=CENTER)


def icon_tile(symbol):
    return box(H, icon(symbol, 22, hexpand=True), css=("tile",), valign=CENTER, halign=START, hexpand=False)


def on_hold(widget, action):
    """A long press, or the right mouse button."""
    press = Gtk.GestureLongPress()

    def pressed(gesture, *_):
        gesture.set_state(Gtk.EventSequenceState.CLAIMED)
        action()
    press.connect("pressed", pressed)
    # Before the button inside sees the finger, or its click would win.
    press.set_propagation_phase(Gtk.PropagationPhase.CAPTURE)
    widget.add_controller(press)
    click = Gtk.GestureClick(button=3)
    click.connect("pressed", lambda *_: action())
    widget.add_controller(click)
    return widget


def clear(parent):
    while child := parent.get_first_child():
        parent.remove(child)


def scroller(child, **props):
    return Gtk.ScrolledWindow(child=child, hscrollbar_policy=Gtk.PolicyType.NEVER, vexpand=True, **props)


def _let_go(widget):
    while child := widget.get_first_child():
        child.unparent()


class Ratio(Gtk.Widget):
    """Its child as wide as there is room, 16:9."""
    __gtype_name__ = "VibeRatio"

    def __init__(self, child, width=0):
        super().__init__(overflow=Gtk.Overflow.HIDDEN)
        self._child, self._width = child, width
        child.set_parent(self)
        self.connect("destroy", _let_go)

    def do_get_request_mode(self):
        return Gtk.SizeRequestMode.HEIGHT_FOR_WIDTH

    def do_measure(self, orientation, for_size):
        self._child.measure(orientation, -1)
        if orientation == H:
            return self._width, self._width, -1, -1
        height = round((for_size if for_size > 0 else self._width) * 9 / 16)
        return height, height, -1, -1

    def do_size_allocate(self, width, height, baseline):
        self._child.allocate(width, height, baseline, None)


class Wrap(Gtk.Widget):
    """Children in their own width, line after line (Compose's FlowRow; Gtk.FlowBox lines them up in columns)."""
    __gtype_name__ = "VibeWrap"

    def __init__(self, children, spacing=6, **props):
        super().__init__(hexpand=True, **props)
        self._children, self._spacing = [c for c in children if c], spacing
        for child in self._children:
            child.set_parent(self)
        self.connect("destroy", _let_go)

    def do_get_request_mode(self):
        return Gtk.SizeRequestMode.HEIGHT_FOR_WIDTH

    def _lines(self, width):
        x = y = tall = 0
        places = []
        for child in self._children:
            w, h = child.measure(H, -1)[1], child.measure(V, -1)[1]
            w = min(w, width)
            if x and x + w > width:
                x, y, tall = 0, y + tall + self._spacing, 0
            places.append((child, x, y, w, h))
            x, tall = x + w + self._spacing, max(tall, h)
        return places, y + tall

    def do_measure(self, orientation, for_size):
        if orientation == H:
            sizes = [c.measure(H, -1)[1] for c in self._children]
            return min(max(sizes, default=0), 80), sum(sizes) + self._spacing * max(0, len(sizes) - 1), -1, -1
        height = self._lines(for_size if for_size > 0 else 1 << 20)[1]
        return height, height, -1, -1

    def do_size_allocate(self, width, height, baseline):
        for child, x, y, w, h in self._lines(width)[0]:
            child.allocate(w, h, -1, Gsk.Transform().translate(Graphene.Point().init(x, y)))


def _rgba(text):
    c = Gdk.RGBA()
    c.parse(text)
    return c


_ACCENT, _REST, _VIDEO_REST, _TICK = _rgba(COLORS["primary"]), _rgba(COLORS["onSurface"]), _rgba("rgba(255,255,255,.4)"), _rgba("rgba(255,255,255,.8)")
_REST.alpha = 0.2
_ON_ACCENT, _BIG_REST = _rgba(COLORS["onPrimary"]), _rgba(COLORS["secondaryContainer"])


class Slider(Gtk.Widget):
    """Material's slider: a track in two parts with a thin handle between them.

    `moved` while the finger is down, `done` when it is lifted."""
    __gtype_name__ = "VibeSlider"
    __gsignals__ = {"moved": (GObject.SignalFlags.RUN_LAST, None, (float,)), "done": (GObject.SignalFlags.RUN_LAST, None, (float,))}

    def __init__(self, low, high, value, step=0.0, big=False, video=False, scrolls=True, **props):
        super().__init__(hexpand=True, focusable=True, accessible_role=Gtk.AccessibleRole.SLIDER, **props)
        self.low, self.high, self.value, self.step = low, high, value, step
        self.track, self.handle, self.gap = (16, 44, 6) if big else (4, 18, 2)
        self.rest = _VIDEO_REST if video else _BIG_REST if big else _REST
        self.ticks = ()
        self.dragging = self._over = False
        self._scrolls = scrolls
        drag = Gtk.GestureDrag()
        drag.connect("drag-begin", self._begin)
        drag.connect("drag-update", self._update)
        drag.connect("drag-end", self._end)
        drag.connect("cancel", self._cancel)
        self.add_controller(drag)
        keys = Gtk.EventControllerKey()
        keys.connect("key-pressed", self._key)
        self.add_controller(keys)
        self._announce()

    @property
    def fraction(self):
        return (self.value - self.low) / (self.high - self.low) if self.high > self.low else 0.0

    def set(self, value, high=None):
        if high is not None:
            self.high = high
        value = min(max(value, self.low), self.high)
        if value != self.value or high is not None:
            self.value = value
            self._announce()
            self.queue_draw()

    def _announce(self):
        self.update_property([Gtk.AccessibleProperty.VALUE_MIN, Gtk.AccessibleProperty.VALUE_MAX, Gtk.AccessibleProperty.VALUE_NOW],
                             [float(self.low), float(self.high), float(self.value)])

    def _take(self, x):
        room = max(1, self.get_width() - self.handle_width)
        value = self.low + min(max((x - self.handle_width / 2) / room, 0), 1) * (self.high - self.low)
        self.set(round(value / self.step) * self.step if self.step else value)
        self.emit("moved", self.value)

    handle_width = 4

    def _begin(self, gesture, x, _y):
        self._from, self._over = x, False
        if not self._scrolls:  # nothing to scroll here: the first touch counts
            gesture.set_state(Gtk.EventSequenceState.CLAIMED)
            self.dragging = True
            self._take(x)

    def let_go(self):
        """What the finger holds is gone: the rest of this drag does nothing, not even `done`."""
        self.dragging, self._over = False, True

    def _update(self, gesture, dx, dy):
        if self._over:
            return
        if not self.dragging:
            if abs(dy) > 10 and abs(dy) > abs(dx):
                self._over = True  # a scroll of the page; GTK reports its end here all the same
                gesture.set_state(Gtk.EventSequenceState.DENIED)
                return
            if abs(dx) < 6:
                return
            gesture.set_state(Gtk.EventSequenceState.CLAIMED)
            self.dragging = True
        self._take(self._from + dx)

    def _cancel(self, *_):
        self._over = True
        if self.dragging:
            self.dragging = False
            self.emit("done", self.value)

    def _end(self, _, dx, _dy):
        if self._over:
            return
        if not self.dragging:  # a tap on the track
            self._take(self._from + dx)
        self.dragging = False
        self.emit("done", self.value)

    def _key(self, _, key, *_rest):
        way = {Gdk.KEY_Left: -1, Gdk.KEY_Down: -1, Gdk.KEY_Right: 1, Gdk.KEY_Up: 1}.get(key)
        if not way:
            return False
        self.set(self.value + way * (self.step or (self.high - self.low) / 50))
        self.emit("moved", self.value)
        self.emit("done", self.value)
        return True

    def do_measure(self, orientation, for_size):
        return (60, 200, -1, -1) if orientation == H else (max(32, self.handle), max(32, self.handle), -1, -1)

    def _bar(self, snapshot, x, w, h, color, left=None, right=None):
        if w <= 0:
            return
        area = Graphene.Rect().init(x, (self.get_height() - h) / 2, w, h)
        shape = Gsk.RoundedRect()
        round_, corner = min(w, h) / 2, lambda r: Graphene.Size().init(r, r)
        l, r = corner(round_ if left is None else left), corner(round_ if right is None else right)
        shape.init(area, l, r, r, l)
        snapshot.push_rounded_clip(shape)
        snapshot.append_color(color, area)
        snapshot.pop()

    def do_snapshot(self, snapshot):
        width, hw = self.get_width(), self.handle_width
        x = self.fraction * (width - hw)
        self._bar(snapshot, 0, x - self.gap, self.track, _ACCENT, right=2)
        self._bar(snapshot, x + hw + self.gap, width - x - hw - self.gap, self.track, self.rest, left=2)
        for f in self.ticks:
            self._bar(snapshot, hw / 2 + f * (width - hw) - 1, 2, 10, _TICK)
        steps = round((self.high - self.low) / self.step) if self.step and self.track > 10 else 0
        if 1 < steps <= 20:  # Material shows the steps of a slider that has few
            for i in range(steps + 1):
                at = 8 + i / steps * (width - 16)
                if abs(at - x) > 10:
                    self._bar(snapshot, at - 2, 4, 4, _ON_ACCENT if at < x else _ACCENT)
        elif self.track > 10 and x < width - 30:
            self._bar(snapshot, width - 10, 4, 4, _ACCENT)
        self._bar(snapshot, x, hw, self.handle, _ACCENT)


# Settings rows

def texts(title, value=None, description=None):
    return box(V, label(title, "body-l", "medium", wrap=True), label(value, "body-m", "semi", "accent", wrap=True) if value else None,
               label(description, "body-s", "muted", wrap=True) if description else None, spacing=2, hexpand=True, valign=CENTER)


def group(title, rows):
    rows = [r for r in rows if r]
    if not rows:
        return None
    return box(V, label(title, "group-title") if title else None, box(V, *rows, css=("group",)), margin_start=16, margin_end=16, margin_top=4, margin_bottom=8)


class Rows:
    """Makes setting rows; with a search only those that match it."""

    def __init__(self, window, query=""):
        self.window = window
        self.words = query.lower().split()

    def _hidden(self, *parts):
        text = " ".join(p for p in parts if p).lower()
        return not all(w in text for w in self.words)

    def click(self, title, action=None, value=None, description=None, symbol=None):
        if self._hidden(title, value, description):
            return None
        row = box(H, icon(symbol, 24, "accent") if symbol else None, texts(title, value, description), spacing=14)
        return button(row, action, "row", tip=title) if action else box(H, row, css=("row",))

    def switch(self, title, description, checked, action):
        if self._hidden(title, description):
            return None
        switch = Gtk.Switch(active=checked, valign=CENTER)
        switch.connect("notify::active", lambda s, _: action(s.get_active()))
        name(switch, title)
        row = box(H, texts(title, None, description), switch, spacing=16)
        return button(row, lambda: switch.set_active(not switch.get_active()), "row", tip=title)

    def slider(self, title, low, high, value, step, text, moved, done):
        if self._hidden(title):
            return None
        shown = label(text(value), "body-m", "semi", "accent")
        slider = Slider(low, high, value, step, big=True)
        name(slider, title)
        slider.connect("moved", lambda _, v: (shown.set_label(text(v)), moved(v)))
        slider.connect("done", lambda _, v: done(v))
        return box(V, box(H, label(title, "body-l", "medium", hexpand=True), shown), slider, css=("row",), spacing=2)

    def choice(self, title, options, selected, action, description=None, details=None, note=None):
        """[options] is {value: label}; a tap opens them as a radio list."""
        def open_list():
            first = None
            body = box(V, label(note, "body-s", "muted", wrap=True, margin_bottom=8) if note else None)
            for value, text in options.items():
                radio = Gtk.CheckButton(active=value == selected, valign=CENTER, can_target=False, can_focus=False)
                radio.set_group(first)
                first = first or radio
                detail = (details or {}).get(value)
                row = box(H, radio, box(V, label(text, "body-m", "semi", wrap=True), label(detail, "body-s", "muted", wrap=True) if detail else None,
                                        hexpand=True, valign=CENTER), spacing=12)
                body.append(button(row, lambda v=value: (close(), action(v)), "track", tip=text))
            close = self.window.dialog(title, body, [("Close", None)])
        return self.click(title, open_list, options.get(selected, str(selected)), description)


# Player panels

def chip(text, action, on=False, symbol=None, end=False, **props):
    parts = [icon(symbol, 15) if symbol else None, Gtk.Label(label=text)]
    return button(box(H, *(reversed(parts) if end else parts), spacing=5, halign=CENTER), action, "chip", *(("on",) if on else ()), tip=text, valign=CENTER, **props)


def track_row(title, subtitle, on, action, symbol=None, lines=1):
    row = box(H, icon(symbol, 20, margin_end=12) if symbol else None,
              box(V, label(title, "body-m", *(("semi",) if on else ()), lines=lines), label(subtitle, "t11", "muted") if subtitle else None, hexpand=True, valign=CENTER),
              icon("check", 18, "accent") if on else None)
    return button(row, action, "track", *(("on",) if on else ()), tip=title)


def section(text):
    return label(text, "section", hexpand=True)


def slider_row(title, low, high, value, step, text, moved, done, width=76, value_width=36):
    shown = label(text(value), "body-s", "accent" if value else "muted", xalign=1.0)
    shown.set_size_request(value_width, -1)
    head = label(title, "body-s")
    head.set_size_request(width, -1)
    slider = Slider(low, high, value, step)
    name(slider, title)

    def move(_, v):
        shown.set_label(text(v))
        shown.set_css_classes(["body-s", "accent" if v else "muted"])
        moved(v)
    slider.connect("moved", move)
    slider.connect("done", lambda _, v: done(v))
    return box(H, head, slider, shown, margin_start=12, margin_end=8)


def empty_state(symbol, title, text=None, *actions):
    return box(V, icon(symbol, 56, "accent"), label(title, "title-m", wrap=True, xalign=0.5, justify=Gtk.Justification.CENTER),
               label(text, "body-m", "muted", wrap=True, xalign=0.5, justify=Gtk.Justification.CENTER) if text else None,
               box(H, *actions, spacing=8, halign=CENTER) if actions else None, spacing=10, valign=CENTER, halign=CENTER, vexpand=True, hexpand=True,
               margin_start=32, margin_end=32)


class Layers(Gtk.Overlay):
    """Dialogs and bottom sheets over the window's content, one above the other."""

    def __init__(self, child):
        super().__init__(child=child)
        self._open = []

    def close_top(self):
        if self._open:
            self._open[-1]()
            return True
        return False

    def _show(self, content, **place):
        scrim = Gtk.Box(css_classes=["scrim"], hexpand=True, vexpand=True)
        layer = Gtk.Overlay(child=scrim)
        for key, value in place.items():
            content.set_property(key, value)
        reveal = Gtk.Revealer(child=content, transition_type=Gtk.RevealerTransitionType.SLIDE_UP if place.get("valign") == END else
                              Gtk.RevealerTransitionType.CROSSFADE, transition_duration=180, valign=place["valign"], halign=place["halign"])
        layer.add_overlay(reveal)
        layer.set_measure_overlay(reveal, True)
        self.add_overlay(layer)
        focus = self.get_root().get_focus() if self.get_root() else None

        def close():
            if close in self._open:
                self._open.remove(close)
                self.remove_overlay(layer)
                if focus and focus.get_root():
                    focus.grab_focus()
        tap = Gtk.GestureClick()
        tap.connect("released", lambda *_: close())
        scrim.add_controller(tap)
        self._open.append(close)
        reveal.set_reveal_child(True)
        content.child_focus(Gtk.DirectionType.TAB_FORWARD)
        return close

    def dialog(self, title, body, buttons):
        """[body] is a text or a widget; [buttons] are (label, action or None, css...). Returns what closes it."""
        if isinstance(body, str):
            body = label(body, "body-m", "muted", wrap=True)
        body.set_margin_top(16 if title else 0)
        row = box(H, spacing=8, halign=END, margin_top=18)
        scroll = Gtk.ScrolledWindow(child=body, hscrollbar_policy=Gtk.PolicyType.NEVER, propagate_natural_height=True, max_content_height=520)
        content = box(V, label(title, "display", wrap=True) if title else None, scroll, row, css=("dialog",))
        content.set_size_request(280, -1)
        width = self.get_width()
        side = max(24, (width - 560) // 2) if width else 24
        close = self._show(content, valign=CENTER, halign=FILL, margin_start=side, margin_end=side, margin_top=24, margin_bottom=24)
        for text, action, *css in buttons:
            row.append(text_button(text, lambda a=action: (close(), a and a()), *css))
        return close

    def sheet(self, title, subtitle, rows):
        """[rows] are (icon, label, action[, danger])."""
        content = box(V, box(H, css=("handle",), halign=CENTER), label(title, "title-m", "semi", lines=2, margin_start=24, margin_end=24),
                      label(subtitle, "body-s", "muted", wrap=True, margin_start=24, margin_end=24, margin_top=4, margin_bottom=10), css=("sheet",))
        width = self.get_width()
        side = max(0, (width - 640) // 2) if width else 0
        close = self._show(content, valign=END, halign=FILL, margin_start=side, margin_end=side)
        for symbol, text, action, *danger in rows:
            row = box(H, icon(symbol, 22), label(text, "body-l", hexpand=True), spacing=18, margin_start=24, margin_end=24, height_request=52)
            content.append(button(row, lambda a=action: (close(), a()), *(("error",) if danger and danger[0] else ()), tip=text))
        return close


def idle(action, *args):
    GLib.idle_add(lambda: action(*args) and False)


def password_field(hint):
    return Gtk.Entry(placeholder_text=hint, visibility=False, input_purpose=Gtk.InputPurpose.PASSWORD)


def in_thread(work, done):
    """[done] gets (result, error text) on the main thread."""
    def run():
        try:
            result = work(), None
        except Exception as e:  # whatever a server sends must end as a message, not as a spinner that never stops
            result = None, str(getattr(e, "reason", None) or getattr(e, "strerror", None) or e) or type(e).__name__
        GLib.idle_add(lambda: done(*result) and False)
    threading.Thread(target=run, daemon=True).start()
