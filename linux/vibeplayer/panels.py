"""The panels over the video: subtitles, audio, speed, more and so on, with the texts and order of the Android app's sheets.

Each takes the player view and returns (title, widgets for the header, rows)."""
import os

from gi.repository import Gio, GLib, Gtk

from . import policy, sound, tracks
from .library import clock, title_of
from .player import SUB_COLORS, SUB_OUTLINES
from .widgets import CENTER, H, V, Slider, Wrap, box, button, chip, icon_button, label, name, section, slider_row, track_row

SPEEDS = (0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0, 2.5, 3.0, 4.0)
SLEEP = (15, 30, 45, 60, 90)
SHADER_NAMES = {"NONE": "Off", "ANIME4K_A": "Anime4K A", "ANIME4K_B": "Anime4K B", "ANIME4K_C": "Anime4K C", "SNAPDRAGON_GSR": "GSR", "FSRCNNX": "FSRCNNX",
                "RAVU": "RAVU"}
CHANNELS = {1: "Mono", 2: "Stereo", 6: "5.1", 8: "7.1"}
SUB_CODECS = {"subrip": "SRT", "ass": "ASS", "ssa": "SSA", "hdmv_pgs_subtitle": "PGS", "pgssub": "PGS", "vtt": "VTT", "webvtt": "VTT"}


def times(speed):
    return f"{speed:g}x"


def _chips(*children):
    return Wrap(children, margin_start=8, margin_end=8, margin_top=4, margin_bottom=4)


def _signed(v):
    return f"+{round(v)}" if v > 0 else f"{round(v)}"


def _reset(action):
    return button(label("Reset", "body-s", "medium", "accent", margin_start=8, margin_end=8, margin_top=4, margin_bottom=4), action, "track-reset", tip="Reset", valign=CENTER)


def subtitles(view):
    p = view.player
    subs = [t for t in p.tracks if t.get("type") == "sub"]
    sid = p.selected("sub")
    rows = []
    if sid != "no":
        rows.append(_chips(chip("Previous line", lambda: p.mpv.command("sub-seek", -1), symbol="previous"),
                           chip("Next line", lambda: p.mpv.command("sub-seek", 1), symbol="next", end=True)))
    rows.append(track_row("Off", "", sid == "no", lambda: view.choose_subtitle("no")))
    for t in subs:
        codec = t.get("codec") or ""
        details = [(t.get("lang") or "").upper(), SUB_CODECS.get(codec.lower(), codec.upper()), "Forced" if t.get("forced") else "", "External" if t.get("external") else ""]
        rows.append(track_row(t.get("title") or f"Subtitle #{t['id']}", " · ".join(filter(None, details)), t["id"] == sid, lambda i=t["id"]: view.choose_subtitle(i)))
    others = [t for t in subs if t["id"] != sid]
    if sid != "no" and others:
        second = p.second_subtitle()
        rows.append(section("Second subtitle, at the top"))
        rows.append(_chips(chip("Off", lambda: view.choose_second("no"), second == "no"),
                           *(chip(_short(t), lambda i=t["id"]: view.choose_second(i), t["id"] == second) for t in others)))
    head = [chip("Style", lambda: view.open_panel("style"), symbol="palette"), chip("Sync", lambda: view.open_panel("sync"), symbol="timer"),
            chip("Load", lambda: _load_subtitle(view), symbol="folder-open")]
    return "Subtitles", head, rows


def _short(t):
    text = " ".join(filter(None, ((t.get("lang") or "").upper(), t.get("title")))) or f"#{t['id']}"
    return text[:25].rstrip() + "…" if len(text) > 26 else text


def _load_subtitle(view):
    def done(dialog, result):
        try:
            path = dialog.open_finish(result).get_path()
        except GLib.Error:
            return
        if path and view.player.path:
            view.load_subtitle(path)
    dialog = Gtk.FileDialog(title="Load a subtitle file")
    if view.player.path and "://" not in view.player.path:
        dialog.set_initial_folder(Gio.File.new_for_path(os.path.dirname(view.player.path)))
    view.close_panel()
    dialog.open(view.window, None, done)


def audio(view):
    p, s = view.player, view.store
    aid = p.selected("audio")
    rows = []
    for t in p.tracks:
        if t.get("type") == "audio":
            channels = t.get("demux-channel-count") or t.get("audio-channels")
            details = [(t.get("lang") or "unknown").upper(), (t.get("codec") or "").upper(), CHANNELS.get(channels, f"{channels} ch") if channels else ""]
            rows.append(track_row(t.get("title") or f"Track #{t['id']}", " · ".join(filter(None, details)), t["id"] == aid, lambda i=t["id"]: view.choose_audio(i)))
    rows.append(track_row("Mute / Off", "", aid == "no", lambda: view.choose_audio("no")))
    head = [chip("Equalizer", lambda: view.open_panel("equalizer"), sound.active(s["eq_on"], s["eq_gains"]), "equalizer"),
            chip("Night", lambda: view.set("night_mode", not s["night_mode"]), s["night_mode"], "nightlight")]
    return "Audio Tracks", head, rows


def speed(view):
    now = view.player.speed
    shown = Gtk.Label(label=f"{now:.2f}x", css_classes=["body-m", "bold", "accent", "numeric"])
    slider = Slider(0.25, 4.0, now, 0.05, margin_start=6, margin_end=6)
    name(slider, "Playback Speed")
    slider.connect("moved", lambda _, v: (shown.set_label(f"{v:.2f}x"), view.set_speed(v, keep=False)))
    slider.connect("done", lambda _, v: view.set_speed(v))

    def step(by):
        return button(Gtk.Label(label="+" if by > 0 else "−"), lambda: (view.set_speed(min(max(round(view.player.speed + by, 2), 0.25), 4.0)), view.refresh_panel()),
                      "round-step", tip="Faster" if by > 0 else "Slower", valign=CENTER)
    grid = Gtk.Grid(column_spacing=6, row_spacing=6, column_homogeneous=True, margin_start=4, margin_end=4, margin_top=4, margin_bottom=4)
    for i, v in enumerate(SPEEDS):
        grid.attach(chip(times(v), lambda v=v: (view.set_speed(v), view.close_panel()), abs(now - v) < 0.02), i % 4, i // 4, 1, 1)
    return "Playback Speed", [shown], [box(H, step(-0.1), slider, step(0.1), margin_start=4, margin_end=4), grid]


def sync(view):
    def delay(title, key, prop):
        value = view.store.file(view.player.path).get(key, 0)

        def change(ms):
            ms = min(max(ms, -30000), 30000)
            view.player.mpv[prop] = ms / 1000
            view.store.choose(view.player.path, **{key: ms or None})
            view.refresh_panel()
        return box(V, box(H, section(title), _reset(lambda: change(0)) if value else None, margin_end=8),
                   box(H, chip("−50", lambda: change(value - 50)), label(f"+{value} ms" if value > 0 else f"{value} ms", "t15", "bold", *(("accent",) if value else ()),
                                                                           xalign=0.5, hexpand=True), chip("+50", lambda: change(value + 50)), spacing=6, margin_start=8, margin_end=8),
                   margin_start=4, margin_end=4, margin_top=6, margin_bottom=6)
    return "Sync", [], [delay("Subtitle delay", "sub_delay", "sub-delay"), delay("Audio delay", "audio_delay", "audio-delay")]


def chapters(view):
    p = view.player
    chapters = p.chapters
    return "Chapters", [], [track_row(tracks.chapter_title(chapters, i), clock(c.get("time", 0)), i == p.chapter,
                                      lambda i=i: (view.go_to_chapter(i), view.close_panel())) for i, c in enumerate(chapters)]


def _chapter_at(player, seconds):
    chapters = player.chapters
    i = max((i for i, c in enumerate(chapters) if c.get("time", 0) <= seconds), default=None)
    return "" if i is None else tracks.chapter_title(chapters, i)


def bookmarks(view):
    path = view.player.path
    marks = view.store.marks(path)

    def toggle(at):
        view.store.toggle_bookmark(path, at)
        view.refresh_panel()
    rows = [box(H, track_row(clock(at), _chapter_at(view.player, at), False, lambda at=at: (view.player.seek_to(at), view.close_panel())),
                icon_button("close", f"Delete {clock(at)}", lambda at=at: toggle(at), 16, "small", "muted")) for at in marks]
    for row in rows:
        row.get_first_child().set_hexpand(True)

    def here():
        at = int(view.player.position)  # of the tap, not of when the panel was opened
        if at not in marks:
            toggle(at)
    return "Bookmarks", [chip("Here", here, symbol="add")], rows or [section("No bookmarks yet: tap Here to save this spot")]


def queue(view):
    items = view.queue

    def change(action):
        action()
        view.refresh_panel()
    rows = []
    for i, path in enumerate(items):
        row = track_row(title_of(path), "Next" if i == 0 else "", False, lambda i=i: (view.close_panel(), view.play_queued(i)), lines=2)
        row.set_hexpand(True)
        up = icon_button("swap-vert", "Earlier", lambda i=i: change(lambda: items.insert(i - 1, items.pop(i))), 20, "small", "muted") if i else None
        rows.append(box(H, row, up, icon_button("close", "Remove", lambda i=i: change(lambda: items.pop(i)), 18, "small", "muted")))
    head = [chip("Clear", lambda: (items.clear(), view.close_panel()))] if items else []
    return "Queue", head, rows or [section("Nothing queued. Long-press a video in the library to add it.")]


def equalizer(view):
    s = view.store
    gains = list(s["eq_gains"])
    on = Gtk.Switch(active=s["eq_on"], valign=CENTER, css_classes=["panel-switch"])
    name(on, "Equalizer")
    on.connect("notify::active", lambda w, _: (view.set("eq_on", w.get_active())))
    preset = next((n for n, g in sound.PRESETS.items() if g == gains), None)

    def use(values, keep=True):
        s["eq_on"], s["eq_gains"] = True, list(values)
        view.player.apply()
        if keep:
            s.save()
            view.refresh_panel()
    rows = [_chips(*(chip(n, lambda g=g: use(g), s["eq_on"] and preset == n) for n, g in sound.PRESETS.items()),
                   chip("Custom", lambda: None, True) if s["eq_on"] and preset is None else None)]
    for i, hz in enumerate(sound.BANDS):
        def moved(v, i=i):
            gains[i] = round(v)
            use(gains, keep=False)
        rows.append(slider_row(f"{hz // 1000}k" if hz >= 1000 else str(hz), -12, 12, gains[i], 1, lambda v: f"{_signed(v)} dB", moved, lambda _: use(gains), 40, 48))
    return "Equalizer", [on], rows


def style(view):
    s = view.store
    changed = any(s[k] != d for k, d in _STYLE.items())
    height = lambda v: "Bottom" if v <= 0 else f"+{round(v)}"  # noqa: E731

    def live(key, value):
        s[key] = value
        view.player.apply()

    def done(_):
        s.save()
        view.refresh_panel()

    def reset():
        s.settings.update(_STYLE)
        view.player.apply()
        done(None)
    rows = [slider_row("Size", 0.6, 2.0, s["sub_scale"], 0.05, lambda v: f"{v:.2f}x", lambda v: live("sub_scale", round(v, 2)), done, 56, 52),
            slider_row("Height", 0, 100, 100 - s["sub_pos"], 1, height, lambda v: live("sub_pos", 100 - round(v)), done, 56, 52),
            section("Color"), _chips(*(chip(n, lambda k=k: view.set("sub_color", k), s["sub_color"] == k) for k, (n, _) in SUB_COLORS.items())),
            section("Outline"), _chips(*(chip(n, lambda k=k: view.set("sub_outline", k), s["sub_outline"] == k) for k, (n, _) in SUB_OUTLINES.items())),
            section("More"), _chips(*(chip(n, lambda k=k: view.set(k, not s[k]), s[k]) for n, k in (("Bold", "sub_bold"), ("Dark box", "sub_box"),
                                                                                                    ("Also styled (ASS)", "sub_ass")))),
            None if s["sub_ass"] else label("Styled (ASS) subtitles keep their own look", "t11", "muted", margin_start=12, margin_top=4)]
    return "Subtitle style", [chip("Reset", reset)] if changed else [], rows


_STYLE = {"sub_scale": 1.0, "sub_pos": 100, "sub_color": "WHITE", "sub_outline": "NORMAL", "sub_box": False, "sub_bold": False, "sub_ass": False}


def more(view):
    p, s, path = view.player, view.store, view.player.path
    rows = []
    if view.compact:
        rows.append(_chips(chip(f"Speed {times(p.speed)}", lambda: view.open_panel("speed"), p.speed != 1.0),
                           chip("Chapters", lambda: view.open_panel("chapters")) if len(p.chapters) > 1 else None,
                           chip(f"Aspect: {p.aspect}", lambda: (view.cycle_aspect(), view.refresh_panel())),
                           chip("Mini player", view.shrink),
                           chip("Quality" if s["quality"] else "Efficient", view.toggle_quality, s["quality"])))
    rows.append(section("Sleep timer: " + view.sleep_text()))
    rows.append(_chips(chip("Off", lambda: view.set_sleep(None), not view.sleep), *(chip(f"{m} min", lambda m=m: view.set_sleep(m)) for m in SLEEP),
                       chip("End of video", lambda: view.set_sleep("end"), view.sleep == "end")))
    a, b = p.ab
    text = "Tap to set A here" if a is None else f"A at {clock(a)}: tap to set B" if b is None else f"{clock(a)} to {clock(b)}: tap to stop"
    rows.append(track_row("A-B repeat", text, a is not None, lambda: (p.cycle_ab(), view.refresh_panel()), "timer"))
    loop = p.looping
    rows.append(track_row("Loop this video", "On" if loop else "Off", loop, lambda: (p.loop(not loop), view.refresh_panel()), "replay"))
    rows.append(track_row("Save this frame", "As a picture, with the subtitles on it", False, view.save_frame, "photo-camera"))
    playing = view.window.cast.status
    rows.append(track_row("Play on a TV", f"Playing on {playing.tv}" if playing else "On a TV in your Wi-Fi (DLNA)", bool(playing), lambda: view.open_panel("tv"), "cell-tower"))
    marks = len(s.marks(path))
    rows.append(track_row("Bookmarks", f"{marks} saved" if marks else "Save spots in this video", False, lambda: view.open_panel("bookmarks"), "bookmarks"))
    n = len(view.queue)
    if n:
        rows.append(track_row("Queue", "1 video plays after this one" if n == 1 else f"{n} videos play after this one", False, lambda: view.open_panel("queue"), "playlist-play"))
    rows.append(section("Video decoder: try another if the picture is wrong"))
    choice = p.choice
    rows.append(_chips(*(chip(policy.CHOICES[way], lambda way=way: view.choose_decoder(way), way == choice) for way in p.ways)))
    if max(p.mpv.width or 0, p.mpv.height or 0) <= 1920:
        rows.append(track_row("Deinterlace", "On: for TV recordings and channels" if p.deinterlace else "Automatic: turn on if you see comb lines", p.deinterlace,
                              lambda: (p.set_deinterlace(not p.deinterlace), view.store.choose(p.path, deinterlace=p.deinterlace or None), view.refresh_panel()), "live-tv"))
    if "://" not in path:
        rows += _folder(view, path)
    rows += _shaders(view)
    names = ("brightness", "contrast", "saturation", "gamma")

    def reset():
        s.settings.update(dict.fromkeys(names, 0))
        p.apply()
        s.save()
        view.refresh_panel()
    rows.append(box(H, section("Picture"), _reset(reset) if any(s[k] for k in names) else None, margin_end=8))
    for key in names:
        rows.append(slider_row(key.capitalize(), -100, 100, s[key], 5, _signed, lambda v, key=key: (s.__setitem__(key, round(v)), p.mpv.__setitem__(key, round(v))),
                               lambda _: (s.save(), view.refresh_panel())))
    return "More", [], rows


def tv(view):
    cast = view.window.cast
    now = cast.status
    title = "Play on a TV"
    if now:
        def seek(to):
            view.steering = False
            cast.seek_to(to)

        def move(_):
            view.steering = True  # the row stays as it is under the finger
        return title, [], [
            track_row(now.video.title, f"{'On' if now.started else 'Starting on'} {now.tv}", False, lambda: None, "live-tv", lines=2),
            slider_row("", 0, max(now.duration, now.position, 1), now.position, 1, lambda v: f"{clock(v)} / {clock(now.duration)}", move, seek, 0, 110),
            _chips(chip("−30 s", lambda: seek(now.position - 30)),
                   chip("Pause" if now.playing else "Play", lambda: cast.set_playing(not now.playing), True, "pause" if now.playing else "play-arrow"),
                   chip("+30 s", lambda: seek(now.position + 30)), chip("Continue here", cast.stop))]
    if view.tvs is None:
        view.find_tvs()
    if view.tvs is None:
        return title, [], [section("Looking for TVs in your Wi-Fi")]
    note = view.tv_problem or cast.error or (None if view.tvs else "No TV found. It must be on, in the same Wi-Fi, and support DLNA.")

    def again():
        view.tvs = None
        cast.error = None
        view.refresh_panel()
    rows = [label(note, "section", wrap=True) if note else None, *(track_row(name, "Tap to play there", False, lambda c=control, n=name: view.play_on_tv(n, c), "live-tv") for name, control in view.tvs),
            label("The TV plays the file by itself, so it must know the format. Shaders and picture settings stay here.", "section", wrap=True) if view.tvs else None]
    return title, [chip("Search again", again, symbol="refresh")], rows


def _folder(view, path):
    s, now = view.store, view.player.speed
    show = s.show(path)
    speed_all = show.get("speed")

    def choose(**values):
        s.choose_show(path, **values)
        s.save()
        view.refresh_panel()
    if speed_all and speed_all == now:
        first = chip(f"Speed {times(now)} for all", lambda: choose(speed=None), True, "check")
    elif now != 1.0:
        first = chip(f"Use {times(now)} for all", lambda: choose(speed=now))
    elif speed_all:
        first = chip(f"Folder speed {times(speed_all)}: clear", lambda: choose(speed=None))
    else:
        first = label("Change the speed, then use it for every file here", "t11", "muted", margin_start=4)
    skip = show.get("skip")
    return [section(f"Whole folder: {os.path.basename(os.path.dirname(path)) or 'this folder'}"), _chips(first),
            box(H, label("Auto-skip intro", "body-s", hexpand=True), *(chip(n, lambda v=v: choose(skip=v), skip is v) for n, v in (("App", None), ("On", True), ("Off", False))),
                spacing=6, margin_start=12, margin_end=8, margin_top=6)]


def _shaders(view):
    p, s = view.player, view.store
    used = s["shader"] != "NONE"
    rows = [section("Shaders"), _chips(*(chip(n, lambda k=k: view.set("shader", k), s["shader"] == k) for k, n in SHADER_NAMES.items()),
                                       chip("Showing original" if p.original else "Compare", lambda: (p.compare(not p.original), view.refresh_panel()), p.original, "compare")
                                       if used and s["quality"] else None)]
    if used and not s["quality"]:
        rows.append(box(H, label("Shaders run in Quality mode only", "t11", "muted", hexpand=True), chip("Switch to Quality", view.toggle_quality), margin_start=12, margin_end=8,
                        margin_top=4))
    return rows


# The first ones are listed in PlayerKeys.kt too.
KEYS = (
    ("Play or pause", "Space or K"),
    ("Back / forward", "← → or J L"),
    ("Volume", "↑ ↓"),
    ("Previous / next video", "P N"),
    ("Previous / next chapter", "Page Up, Page Down"),
    ("One frame back / forward", ", ."),
    ("Slower / faster", "[ ]"),
    ("Next subtitle, or off", "V"),
    ("Next audio track", "B"),
    ("Aspect ratio", "A"),
    ("Save this frame", "C"),
    ("Show or hide the controls", "Enter"),
    ("Full screen", "F"),
    ("These keys", "? or F1"),
)


def keys(_):
    # Not label(): one that may shorten its text gets a pixel too little in this style, and shows only "…".
    return "Keyboard", [], [box(H, label(what, "body-m", hexpand=True), Gtk.Label(label=which, css_classes=["body-s", "muted"], margin_end=4),
                                spacing=12, css=("track",)) for what, which in KEYS]


PANELS = {"subtitles": subtitles, "audio": audio, "speed": speed, "sync": sync, "chapters": chapters, "bookmarks": bookmarks, "queue": queue,
          "equalizer": equalizer, "style": style, "more": more, "tv": tv, "keys": keys}


class Panel(Gtk.Overlay):
    """A sheet from the bottom, or at the right side when the window is wide."""

    def __init__(self, view, kind):
        self.view, self.kind = view, kind
        scrim = Gtk.Box(css_classes=["panel-scrim"], hexpand=True, vexpand=True)
        super().__init__(child=scrim)
        tap = Gtk.GestureClick()
        tap.connect("pressed", lambda g, *_: g.set_state(Gtk.EventSequenceState.CLAIMED))
        tap.connect("released", lambda *_: view.close_panel())
        scrim.add_controller(tap)
        self.head = box(H, spacing=6)
        self.title = label("", "panel-title", hexpand=True)
        self.rows = box(V, spacing=2, margin_start=8, margin_end=8, margin_bottom=12)
        self.scroll = Gtk.ScrolledWindow(child=self.rows, hscrollbar_policy=Gtk.PolicyType.NEVER, propagate_natural_height=True)
        top = box(H, self.title, self.head, icon_button("close", "Close", view.close_panel, 18, "small", "muted"), spacing=6, margin_start=16, margin_end=8, margin_top=12,
                  margin_bottom=6)
        self.sheet = box(V, top, self.scroll, css=("panel",))
        hold = Gtk.GestureClick()  # taps between the rows stay in the panel
        hold.connect("pressed", lambda g, *_: g.set_state(Gtk.EventSequenceState.CLAIMED))
        self.sheet.add_controller(hold)
        self.reveal = Gtk.Revealer(child=self.sheet, transition_duration=200)
        self.add_overlay(self.reveal)
        self.place()
        self.fill()
        GLib.idle_add(lambda: self.reveal.set_reveal_child(True) and False)

    def place(self):
        width, height = self.view.size
        side = width > height
        self.sheet.set_css_classes(["panel", "side"] if side else ["panel"])
        self.reveal.set_transition_type(Gtk.RevealerTransitionType.SLIDE_LEFT if side else Gtk.RevealerTransitionType.SLIDE_UP)
        self.reveal.set_halign(Gtk.Align.END if side else Gtk.Align.FILL)
        self.reveal.set_valign(Gtk.Align.FILL if side else Gtk.Align.END)
        self.sheet.set_size_request(int(min(360, width * 0.45)) if side else -1, -1)
        self.scroll.set_vexpand(side)
        self.scroll.set_max_content_height(-1 if side else max(100, int(height * 0.6) - 60))

    def fill(self):
        title, head, rows = PANELS[self.kind](self.view)
        self.title.set_label(title)
        at = self.scroll.get_vadjustment().get_value()
        for parent, children in ((self.head, head), (self.rows, rows)):
            while child := parent.get_first_child():
                parent.remove(child)
            for child in children:
                if child is not None:
                    parent.append(child)
        GLib.idle_add(lambda: self.scroll.get_vadjustment().set_value(at) and False)


