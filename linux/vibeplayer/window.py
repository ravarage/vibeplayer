"""Library, player and settings. One column that fits a phone held upright."""
import os
import threading

from gi.repository import Adw, Gdk, Gio, GLib, Gtk, Pango

from . import APP_ID, hardware, library
from .player import Player

SEEK_STEP = 10
SPEEDS = (0.5, 0.75, 1.0, 1.25, 1.5, 2.0)


def clock(seconds):
    s = int(max(0, seconds))
    return f"{s // 3600}:{s // 60 % 60:02}:{s % 60:02}" if s >= 3600 else f"{s // 60}:{s % 60:02}"


def _button(icon, tip, action, css="flat"):
    b = Gtk.Button(icon_name=icon, tooltip_text=tip, css_classes=[css, "circular"])
    b.connect("clicked", lambda *_: action())
    return b


class Window(Adw.ApplicationWindow):
    def __init__(self, app, store):
        super().__init__(application=app, title="Vibe Player", default_width=420, default_height=760)
        self.store = store
        self.decoders = hardware.decoders()
        self.phone = hardware.phone_name()
        self._inhibit = 0
        self._hide_id = 0
        self._dragging = False
        self.player = Player(store, self.decoders)
        self.player.connect("changed", lambda *_: self._refresh())
        self.player.connect("loaded", lambda *_: self._on_loaded())
        self.player.connect("ended", lambda *_: self._play_neighbour(1, auto=True))
        self.player.connect("failed", lambda _, text: self._toast(f"Cannot play this: {text}"))
        self.nav = Adw.NavigationView()
        self.nav.add(self._library_page())
        self.player_page = self._player_page()
        self.nav.connect("popped", lambda _, page: page is self.player_page and self._leave_player())
        self.toasts = Adw.ToastOverlay(child=self.nav)
        self.set_content(self.toasts)
        self.connect("close-request", self._on_close)
        keys = Gtk.EventControllerKey()
        keys.connect("key-pressed", self._on_key)
        self.add_controller(keys)
        GLib.timeout_add(500, self._tick)
        GLib.timeout_add_seconds(10, self._save_position)
        self.reload()

    # Library

    def _library_page(self):
        self.list = Adw.PreferencesPage()
        header = Adw.HeaderBar()
        header.pack_start(_button("document-open-symbolic", "Open a file", self._open_file))
        header.pack_start(_button("insert-link-symbolic", "Open a link", self._open_link))
        header.pack_end(_button("emblem-system-symbolic", "Settings", self._settings))
        header.pack_end(_button("view-refresh-symbolic", "Scan again", self.reload))
        self.groups = []
        self.empty = Adw.StatusPage(icon_name="folder-videos-symbolic", title="No videos",
                                    description="Put videos in your Videos folder, or add a folder in Settings.")
        self.stack = Gtk.Stack()
        self.stack.add_named(self.list, "list")
        self.stack.add_named(self.empty, "empty")
        view = Adw.ToolbarView(content=self.stack)
        view.add_top_bar(header)
        return Adw.NavigationPage(title="Vibe Player", child=view, tag="library")

    def reload(self):
        roots = [GLib.get_user_special_dir(GLib.UserDirectory.DIRECTORY_VIDEOS), *self.store.folders]
        threading.Thread(target=lambda: GLib.idle_add(self._show_library, library.scan([r for r in roots if r])), daemon=True).start()

    def _show_library(self, folders):
        self.folders = folders
        for g in self.groups:
            self.list.remove(g)
        self.groups = []
        known = {v for _, videos in folders for v in videos}
        recent = [p for p in reversed(self.store.positions) if p in known and self.store.resume_at(p)][:3]
        if recent:
            self._add_group("Continue watching", recent)
        for folder, videos in folders:
            self._add_group(os.path.basename(folder) or folder, videos, expanded=len(folders) == 1)
        self.stack.set_visible_child_name("list" if folders else "empty")

    def _add_group(self, title, videos, expanded=None):
        group = Adw.PreferencesGroup()
        if expanded is None:
            group.set_title(GLib.markup_escape_text(title))
            for v in videos:
                group.add(self._video_row(v))
        else:
            row = Adw.ExpanderRow(title=GLib.markup_escape_text(title), subtitle=f"{len(videos)} videos")
            # Rows are made when the folder opens: hundreds of them would slow the start on a phone.
            row.connect("notify::expanded", lambda r, _: self._fill(r, videos))
            row.set_expanded(expanded)
            group.add(row)
        self.list.add(group)
        self.groups.append(group)

    def _fill(self, row, videos):
        if row.get_expanded() and not getattr(row, "filled", False):
            row.filled = True
            for v in videos:
                row.add_row(self._video_row(v))

    def _video_row(self, path):
        done = self.store.progress(path)
        text = "Watched" if done >= 0.95 else f"{round(done * 100)}% watched" if done > 0.01 else ""
        row = Adw.ActionRow(title=GLib.markup_escape_text(os.path.splitext(os.path.basename(path))[0]), subtitle=text,
                            title_lines=2, activatable=True)
        row.add_suffix(Gtk.Image(icon_name="media-playback-start-symbolic"))
        row.connect("activated", lambda *_: self.play(path))
        return row

    def _open_file(self):
        dialog = Gtk.FileDialog(title="Open a video")

        def done(d, result):
            try:
                self.play(d.open_finish(result).get_path())
            except GLib.Error:
                pass  # cancelled
        dialog.open(self, None, done)

    def _open_link(self):
        entry = Gtk.Entry(placeholder_text="https://", input_purpose=Gtk.InputPurpose.URL, activates_default=True)
        dialog = Adw.MessageDialog(transient_for=self, heading="Open a link", extra_child=entry, default_response="open", close_response="cancel")
        dialog.add_response("cancel", "Cancel")
        dialog.add_response("open", "Play")
        dialog.set_response_appearance("open", Adw.ResponseAppearance.SUGGESTED)

        def answered(_, response):
            url = entry.get_text().strip()
            if response != "open" or not url:
                return
            # Only network addresses: mpv also has schemes that run or read local things.
            if url.split("://")[0].lower() in ("http", "https", "rtsp", "rtmp", "ftp", "sftp", "smb", "udp", "rtp", "srt") and "://" in url:
                self.play(url)
            else:
                self._toast("This is not a video link")
        dialog.connect("response", answered)
        dialog.present()

    # Player

    def _player_page(self):
        overlay = Gtk.Overlay(child=self.player, css_classes=["player"])
        self.title = Gtk.Label(ellipsize=Pango.EllipsizeMode.END, hexpand=True, xalign=0, css_classes=["heading"])
        self.more = Gtk.MenuButton(icon_name="view-more-symbolic", tooltip_text="Tracks, speed and decoder", css_classes=["flat", "circular"])
        self.more.set_create_popup_func(self._fill_menu)
        self.top = Gtk.Box(spacing=6, valign=Gtk.Align.START, css_classes=["controls"])
        for w in (_button("go-previous-symbolic", "Back", self.nav.pop), self.title,
                  _button("view-fullscreen-symbolic", "Full screen", self._toggle_fullscreen), self.more):
            self.top.append(w)

        self.seek = Gtk.Scale(hexpand=True, draw_value=False, adjustment=Gtk.Adjustment(upper=1, step_increment=5, page_increment=30))
        self.seek.connect("change-value", self._on_seek)
        self.now, self.total = Gtk.Label(css_classes=["numeric"]), Gtk.Label(css_classes=["numeric"])
        bar = Gtk.Box(spacing=6)
        for w in (self.now, self.seek, self.total):
            bar.append(w)
        self.play_button = _button("media-playback-pause-symbolic", "Play or pause", self._toggle_pause, "suggested-action")
        self.play_button.set_size_request(56, 56)
        buttons = Gtk.Box(spacing=12, halign=Gtk.Align.CENTER)
        for w in (_button("media-skip-backward-symbolic", "Previous video", lambda: self._play_neighbour(-1)),
                  _button("media-seek-backward-symbolic", "Back 10 seconds", lambda: self._step(-SEEK_STEP)), self.play_button,
                  _button("media-seek-forward-symbolic", "Forward 10 seconds", lambda: self._step(SEEK_STEP)),
                  _button("media-skip-forward-symbolic", "Next video", lambda: self._play_neighbour(1))):
            w.set_valign(Gtk.Align.CENTER)
            buttons.append(w)
        self.bottom = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=6, valign=Gtk.Align.END, css_classes=["controls"])
        self.bottom.append(bar)
        self.bottom.append(buttons)
        self.osd = Gtk.Label(halign=Gtk.Align.CENTER, valign=Gtk.Align.CENTER, visible=False, can_target=False, css_classes=["osd-text"])
        for w in (self.top, self.bottom, self.osd):
            overlay.add_overlay(w)

        tap = Gtk.GestureClick()
        tap.connect("released", self._on_tap)
        self.player.add_controller(tap)
        drag = Gtk.GestureDrag()
        drag.connect("drag-begin", self._on_drag_begin)
        drag.connect("drag-update", self._on_drag)
        drag.connect("drag-end", self._on_drag_end)
        self.player.add_controller(drag)
        # No swipe back: it would fight with seeking.
        return Adw.NavigationPage(title="Player", child=overlay, tag="player", can_pop=True)

    def play(self, path):
        if not path:
            return
        if "://" not in path:
            path = os.path.abspath(path)
        self._save_position()
        self.title.set_text(os.path.basename(path.split("?")[0]) or path)
        if self.nav.get_visible_page() is not self.player_page:
            self.nav.push(self.player_page)
        self.player.open(path, self.store.resume_at(path))
        self._show_controls(True)

    def _on_loaded(self):
        start = self.store.resume_at(self.player.path)
        if start:
            self._show_osd(f"Resumed at {clock(start)}")
        self._refresh()

    def _leave_player(self):
        self._save_position()
        self.player.stop()
        self._set_inhibit(False)
        self.unfullscreen()
        self.store.save()
        self._show_library(getattr(self, "folders", []))

    def _play_neighbour(self, step, auto=False):
        path = self.player.path
        other = library.neighbour(path, step) if path and "://" not in path else None
        if other:
            self.play(other)
        elif auto:
            self._show_controls(True)
        else:
            self._toast("No more videos in this folder")

    def _toggle_pause(self):
        p = self.player
        if p.ended:
            p.seek_to(0)
            p.mpv.pause = False
        else:
            p.mpv.pause = not p.mpv.pause
        self._show_controls(True)

    def _step(self, seconds):
        self.player.seek_by(seconds)
        self._show_osd(f"{'+' if seconds > 0 else '-'}{abs(seconds)} s")
        self._show_controls(self.top.get_visible())

    def _on_seek(self, _, _scroll, value):
        self.player.seek_to(value)
        self.now.set_text(clock(value))
        self._show_controls(True)
        return False

    def _on_tap(self, gesture, presses, x, _y):
        third = self.player.get_width() / 3
        if presses == 1:
            self._show_controls(not self.top.get_visible())
        elif presses % 2 == 0:
            if x < third:
                self._step(-SEEK_STEP)
            elif x > 2 * third:
                self._step(SEEK_STEP)
            else:
                self._toggle_pause()

    def _on_drag_begin(self, _, x, _y):
        self._drag = {"x": x, "axis": None, "position": self.player.position, "volume": self.player.mpv.volume or 0}

    def _on_drag(self, _, dx, dy):
        d = self._drag
        if d["axis"] is None and max(abs(dx), abs(dy)) > 24:
            d["axis"] = "seek" if abs(dx) > abs(dy) else "volume"
        if d["axis"] == "seek" and self.player.duration:
            # A full swipe is two minutes, whatever the length.
            d["target"] = max(0, min(self.player.duration, d["position"] + dx / max(1, self.player.get_width()) * 120))
            self._show_osd(f"{clock(d['target'])} / {clock(self.player.duration)}")
        elif d["axis"] == "volume":
            volume = max(0, min(100, d["volume"] - dy / max(1, self.player.get_height()) * 100))
            self.player.mpv.volume = volume
            self._show_osd(f"Volume {round(volume)}%")

    def _on_drag_end(self, *_):
        if self._drag["axis"] == "seek" and "target" in self._drag:
            self.player.seek_to(self._drag["target"])

    def _on_key(self, _, key, _code, _state):
        if self.nav.get_visible_page() is not self.player_page:
            return False
        actions = {Gdk.KEY_space: self._toggle_pause, Gdk.KEY_Left: lambda: self._step(-SEEK_STEP), Gdk.KEY_Right: lambda: self._step(SEEK_STEP),
                   Gdk.KEY_f: self._toggle_fullscreen, Gdk.KEY_n: lambda: self._play_neighbour(1), Gdk.KEY_p: lambda: self._play_neighbour(-1),
                   Gdk.KEY_Escape: self.nav.pop, Gdk.KEY_AudioPlay: self._toggle_pause}
        if key not in actions:
            return False
        actions[key]()
        return True

    def _toggle_fullscreen(self):
        self.unfullscreen() if self.is_fullscreen() else self.fullscreen()

    def _show_controls(self, visible):
        self.top.set_visible(visible)
        self.bottom.set_visible(visible)
        if self._hide_id:
            GLib.source_remove(self._hide_id)
            self._hide_id = 0
        if visible:
            self._tick()
            self._hide_id = GLib.timeout_add_seconds(4, self._auto_hide)

    def _auto_hide(self):
        if self.player.mpv.pause or self.player.ended or self.more.get_active():
            return True
        self._hide_id = 0
        self._show_controls(False)
        return False

    def _show_osd(self, text):
        self.osd.set_text(text)
        self.osd.set_visible(True)
        self._osd_serial = getattr(self, "_osd_serial", 0) + 1
        GLib.timeout_add(1000, lambda s: self.osd.set_visible(s != self._osd_serial and self.osd.get_visible()), self._osd_serial)

    def _refresh(self):
        playing = bool(self.player.path) and not self.player.mpv.pause and not self.player.ended
        self.play_button.set_icon_name("media-playback-pause-symbolic" if playing else "media-playback-start-symbolic")
        self._set_inhibit(playing)

    def _tick(self):
        # Nothing to update while the controls are hidden.
        if self.player.path and self.top.get_visible():
            self.seek.set_range(0, max(1, self.player.duration))
            self.seek.set_value(self.player.position)
            self.now.set_text(clock(self.player.position))
            self.total.set_text(clock(self.player.duration))
        return True

    def _set_inhibit(self, playing):
        """Keeps the screen on while a video plays."""
        app = self.get_application()
        if playing and not self._inhibit:
            self._inhibit = app.inhibit(self, Gtk.ApplicationInhibitFlags.IDLE | Gtk.ApplicationInhibitFlags.SUSPEND, "Playing a video")
        elif not playing and self._inhibit:
            app.uninhibit(self._inhibit)
            self._inhibit = 0

    def _save_position(self):
        p = self.player
        if p.path and p.duration:
            self.store.set_position(p.path, p.duration if p.ended else p.position, p.duration)
            if not p.mpv.pause:
                self.store.save()
        return True

    # The player's menu

    def _fill_menu(self, button):
        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=12, margin_top=6, margin_bottom=6, margin_start=6, margin_end=6)
        m = self.player.mpv
        tracks = m.track_list or []
        for kind, title, prop in (("sub", "Subtitles", "sid"), ("audio", "Audio", "aid")):
            options = [("Off", "no")] if kind == "sub" else []
            options += [(self._track_name(t), t["id"]) for t in tracks if t.get("type") == kind]
            if len(options) > 1:
                current = next((t["id"] for t in tracks if t.get("type") == kind and t.get("selected")), "no")
                box.append(self._choice(title, options, current, lambda v, prop=prop: m.__setitem__(prop, v)))
        box.append(self._choice("Speed", [(f"{s:g}x", s) for s in SPEEDS], m.speed, lambda v: setattr(m, "speed", v)))
        if self.player.in_hardware or self.player.mpv.hwdec == "no" or self.decoders:
            box.append(self._choice("Video decoder", [("Hardware", False), ("Software", True)], not self.player.in_hardware, self._choose_decoder))
        scroll = Gtk.ScrolledWindow(child=box, propagate_natural_height=True, propagate_natural_width=True, max_content_height=460,
                                    hscrollbar_policy=Gtk.PolicyType.NEVER)
        button.set_popover(Gtk.Popover(child=scroll))

    def _choose_decoder(self, software):
        self.player.set_software(software)
        if not software:
            GLib.timeout_add_seconds(2, lambda: None if self.player.in_hardware else self._toast("This phone cannot decode this video in hardware"))

    @staticmethod
    def _track_name(t):
        return " ".join(str(x) for x in (t.get("lang"), t.get("title")) if x) or f"Track {t['id']}"

    def _choice(self, title, options, current, action):
        group = Adw.PreferencesGroup(title=title)
        first = None
        for label, value in options:
            check = Gtk.CheckButton(active=value == current)
            if first:
                check.set_group(first)
            first = first or check
            check.connect("toggled", lambda c, v=value: c.get_active() and action(v))
            row = Adw.ActionRow(title=GLib.markup_escape_text(label), activatable_widget=check)
            row.add_prefix(check)
            group.add(row)
        return group

    # Settings

    def _settings(self):
        window = Adw.PreferencesWindow(transient_for=self, modal=True, search_enabled=False, title="Settings")
        page = Adw.PreferencesPage()
        group = Adw.PreferencesGroup(title="Video decoders", description=GLib.markup_escape_text(
            f"{self.phone}. Hardware saves battery; choose software for a format that shows errors."))
        for codec, name in hardware.CODECS.items():
            d = self.decoders.get(codec)
            if d:
                size = f"Hardware, up to {d.max_width}x{d.max_height}" if d.max_width else "Hardware"
                row = Adw.SwitchRow(title=f"{name} in hardware", subtitle=size, active=codec not in self.store.software)
                row.connect("notify::active", lambda r, _, c=codec: self._set_codec(c, r.get_active()))
            else:
                row = Adw.ActionRow(title=name, subtitle="Software: no hardware decoder found for it")
            group.add(row)
        page.add(group)
        folders = Adw.PreferencesGroup(title="Folders", description="Besides your Videos folder")
        for folder in self.store.folders:
            row = Adw.ActionRow(title=GLib.markup_escape_text(folder))
            row.add_suffix(_button("user-trash-symbolic", "Remove from the library", lambda f=folder: (self.store.folders.remove(f), self.store.save(), self.reload(), window.close())))
            folders.add(row)
        add = Adw.ActionRow(title="Add a folder", activatable=True)
        add.add_prefix(Gtk.Image(icon_name="list-add-symbolic"))
        add.connect("activated", lambda *_: self._add_folder(window))
        folders.add(add)
        page.add(folders)
        if self.store.samples:
            reset = Adw.PreferencesGroup()
            row = Adw.ActionRow(title="Forget playback measurements", subtitle="The app remembers what plays smoothly here", activatable=True)
            row.connect("activated", lambda *_: (self.store.samples.clear(), self.store.save(), window.close()))
            reset.add(row)
            page.add(reset)
        window.add(page)
        window.present()
        return window

    def _set_codec(self, codec, in_hardware):
        (self.store.software.discard if in_hardware else self.store.software.add)(codec)
        self.store.save()

    def _add_folder(self, window):
        def done(d, result):
            try:
                path = d.select_folder_finish(result).get_path()
            except GLib.Error:
                return
            if path and path not in self.store.folders:
                self.store.folders.append(path)
                self.store.save()
                self.reload()
            window.close()
        Gtk.FileDialog(title="Add a folder").select_folder(window, None, done)

    def _toast(self, text):
        self.toasts.add_toast(Adw.Toast(title=GLib.markup_escape_text(text), timeout=4))

    def _on_close(self, *_):
        self._save_position()
        self.store.save()
        self.player.shutdown()
        return False
