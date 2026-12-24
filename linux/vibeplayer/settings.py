"""The settings pages with the Android app's order and texts (SettingsScreen.kt). What Linux has no counterpart for is left out."""
import json
import os
import time

from gi.repository import Gio, GLib, Gtk

from . import VERSION, hardware, policy
from .page import Page
from .panels import times
from .player import SUB_COLORS, SUB_OUTLINES
from .widgets import CENTER, END, H, V, Rows, box, button, empty_state, group, icon, icon_tile, label, scroller, text_button

PAGES = {
    "playback": ("Playback", "Quality mode, decoders, auto-play, background audio", "video-settings"),
    "controls": ("Gestures and controls", "Swipes, double tap, hold speed", "gesture"),
    "audio": ("Audio", "Languages, night mode, volume boost", "volume-up"),
    "subtitles": ("Subtitles", "Languages, size and look, folders, encoding", "subtitles"),
    "picture": ("Picture", "Shaders, debanding, saved frames", "palette"),
    "library": ("Library and backup", "Hidden folders, back up and restore", "library-books"),
}
MODES = {False: ("Efficient", "Hardware decoding, lowest battery"), True: ("Quality", "Copy-back decoding for custom shaders and high quality scaling")}
SUBTITLE_MODES = {
    "FORCED_ONLY": ("Forced / Signs & Songs only", "Only show forced or signs/songs subtitles when audio is in a preferred language"),
    "FULL": ("Full subtitles", "Always show full subtitles in the preferred language"),
    "OFF": ("Off", "Turn off subtitles when audio is in a preferred language"),
}
SHADERS = {
    "NONE": ("None", "No post-processing shaders"),
    "ANIME4K_A": ("Anime4K A (Fast)", "Restore CNN + Upscale CNN x2 for fast perceptual anime upscaling (Quality mode)"),
    "ANIME4K_B": ("Anime4K B (Fast)", "Restore CNN Soft + Upscale CNN x2 for softer line reconstruction (Quality mode)"),
    "ANIME4K_C": ("Anime4K C (Fast)", "Upscale Denoise + Upscale CNN x2 for sharp high-detail anime (Quality mode)"),
    "SNAPDRAGON_GSR": ("Snapdragon GSR", "Qualcomm Snapdragon Game Super Resolution spatial upscaler (Quality mode only)"),
    "FSRCNNX": ("FSRCNNX x2", "Small neural-network upscaler, best on live action; heavier than GSR (Quality mode)"),
    "RAVU": ("RAVU Lite", "Fast learned prescaler with anti-ringing, for sharper lines at low cost (Quality mode)"),
}
ENCODINGS = {"": "Automatic", "windows-1252": "Western (Windows-1252)", "windows-1256": "Arabic (Windows-1256)", "windows-1251": "Cyrillic (Windows-1251)",
             "windows-1250": "Central European (Windows-1250)", "windows-1253": "Greek (Windows-1253)", "windows-1254": "Turkish (Windows-1254)",
             "windows-1255": "Hebrew (Windows-1255)", "GB18030": "Chinese Simplified (GB18030)", "Big5": "Chinese Traditional (Big5)",
             "Shift_JIS": "Japanese (Shift_JIS)", "EUC-KR": "Korean (EUC-KR)"}


def _names(table):
    return {k: v[0] for k, v in table.items()}


def _notes(table):
    return {k: v[1] for k, v in table.items()}


class Settings:
    """Builds the groups of a page; [changed] draws it again after a choice."""

    def __init__(self, window, changed, query=""):
        self.window, self.store, self.changed = window, window.store, changed
        self.query = query
        self.rows = Rows(window, query)

    def _set(self, key, redraw=True):
        def action(value):
            self.store[key] = value
            self.store.save()
            self.window.player.apply()
            if redraw:
                self.changed()
        return action

    def _switch(self, title, key, description=None, redraw=False):
        return self.rows.switch(title, description, self.store[key], self._set(key, redraw))

    def _choice(self, title, key, table, description=None, **more):
        pairs = isinstance(next(iter(table.values())), tuple)
        return self.rows.choice(title, _names(table) if pairs else table, self.store[key], self._set(key), description, _notes(table) if pairs and "details" not in more else None, **more)

    def _languages(self, title, key, description):
        def edit():
            field = Gtk.Entry(text=", ".join(self.store[key]))

            def save():
                self._set(key)([p.strip() for p in field.get_text().split(",") if p.strip()] or ["en"])
            self.window.dialog(title, box(V, label("Language codes separated by commas, the most wanted first:", "body-m", "muted", wrap=True), field, spacing=8),
                               [("Cancel", None), ("Save", save)])
        return self.rows.click(title, edit, ", ".join(self.store[key]), description)

    def _list(self, title, items, text, remove, add=None):
        """A dialog with things that each can be taken off."""
        body = box(V)
        close = None

        def take(item):
            remove(item)
            close()
            self.changed()
        for item in items:
            body.append(box(H, label(os.path.basename(item) or item, "body-m", hexpand=True), text_button(text, lambda i=item: take(i))))
        close = self.window.dialog(title, body, [("Close", None), ("Add folder", add)] if add else [("Done", None)])

    def _pick_folder(self, action):
        def done(dialog, result):
            try:
                path = dialog.select_folder_finish(result).get_path()
            except GLib.Error:
                return
            if path:
                action(path)
                self.store.save()
                self.changed()
        Gtk.FileDialog(title="Add folder").select_folder(self.window, None, done)

    def playback(self):
        s, r, w = self.store, self.rows, self.window

        def mode(quality):
            w.player.set_quality(quality)
            s.save()
            self.changed()
        yield group("Engine", [r.choice("Playback mode", _names(MODES), s["quality"], mode, MODES[s["quality"]][1], _notes(MODES))])
        rows = [r.click("This phone", None, w.phone, "Video through mpv and V4L2")]
        for codec, title in hardware.CODECS.items():
            d = w.decoders.get(codec)
            if not d:
                rows.append(r.click(f"{title} decoder", None, "Software", f"This phone has no hardware decoder for {title}"))
                continue
            if d.stateless and not w.reads_frames:
                rows.append(r.click(f"{title} decoder", None, "Software", f"The chip decodes {title}, but the FFmpeg of this system cannot use it"))
                continue

            def choose(way, codec=codec):
                s.choose_decoder(codec, way)
                s.save()
                self.changed()
            size = f"Hardware: up to {d.max_width}x{d.max_height}" if d.max_width else "Hardware"
            if codec in hardware.OLD:
                rows.append(r.choice(f"{title} decoder", {policy.SOFTWARE: "Software", policy.COPY: "Hardware"}, s.decoder_for(codec), choose,
                                     f"Old format, easy for the processor. {size}",
                                     {policy.SOFTWARE: "Plays everything correctly",
                                      policy.COPY: "May save battery. Go back to Software if the picture is broken"}))
                continue
            rows.append(r.choice(f"{title} decoder", policy.CHOICES, s.decoder_for(codec), choose,
                                 size,
                                 {policy.HARDWARE: "Smoothest and saves battery. Videos it cannot decode still use software",
                                  policy.COPY: "For a green, broken or black picture with Hardware. Needs a little more battery; not for 4K",
                                  policy.SOFTWARE: "The processor decodes. Needs more battery; for videos the hardware shows wrongly"}))
        if s.samples:
            def forget():
                s.samples.clear()
                s.save()
                self.changed()
            rows.append(r.click("Forget playback measurements", forget, None, "The app remembers which settings play smoothly on this phone. This starts over"))
        yield group("Video decoders", rows)
        yield group("While watching", [
            self._switch("Background audio", "background_audio", "Keep playing the sound when the app is minimized or the screen is off"),
            self._switch("Auto-play next", "auto_next", "When a video ends, play the next one in the folder. Queued videos always play", redraw=True),
            self._choice("Next video countdown", "countdown", {0: "Off (play at once)", 5: "5 s", 10: "10 s", 15: "15 s"},
                         'Shows an "Up next" card with Play now and Cancel before the next file starts') if s["auto_next"] else None,
            self._switch("Auto-skip openings and endings", "auto_skip",
                         "Jump past chapters named Opening, OP, Intro, Ending, ED or Credits as soon as they start (once per file)")])

    def controls(self):
        yield group(None, [
            self._switch("Touch gestures", "gestures", "Swipe for volume, brightness and seeking"),
            self._choice("Double tap skips", "skip_seconds", {n: f"{n} seconds" for n in (5, 10, 15, 30)}, "How far a double tap on the left or right side jumps"),
            self._choice("Hold speed", "hold_speed", {n: times(n) for n in (1.5, 2.0, 3.0, 4.0)}, "Speed while pressing and holding the right half of the video"),
            self._switch("Headset buttons skip", "headset_skips", "Next and previous on earbuds jump as far as a double tap instead of changing the video"),
            self._switch("Show the time left", "show_remaining",
                         "The time at the right of the seek bar counts down instead of showing the length; tapping it switches too")])

    def audio(self):
        yield group(None, [
            self._languages("Preferred audio languages", "audio_languages", "Which audio track to pick, for example ja, en"),
            self._switch("Night mode", "night_mode", "Even out loud music and quiet dialogue; also in the player's audio menu"),
            self._choice("Volume boost", "volume_max", {100: "Off", 150: "Up to 150 %", 200: "Up to 200 %"},
                         "Lets the volume swipe go past 100 %", note="Loud: can distort on the phone speaker")])

    def subtitles(self):
        s, r = self.store, self.rows
        yield group("Which subtitles", [
            self._languages("Preferred subtitle languages", "subtitle_languages", "Which subtitle track to pick, for example en, ja"),
            self._choice("Subtitle mode", "subtitle_mode", SUBTITLE_MODES, SUBTITLE_MODES[s["subtitle_mode"]][1])])

        def add():
            self._pick_folder(lambda path: path in s["sub_folders"] or s["sub_folders"].append(path))
        position = lambda v: "Bottom" if v >= 100 else "Top" if v <= 0 else f"{round(v)} %"  # noqa: E731
        yield group("Look", [
            None if self.query else self._preview(),
            r.slider("Subtitle size", 0.6, 2.0, s["sub_scale"], 0.1, lambda v: f"{v:.1f}x", lambda _: None, lambda v: self._set("sub_scale")(round(v, 2))),
            r.slider("Subtitle position", 0, 100, s["sub_pos"], 1, position, lambda _: None, lambda v: self._set("sub_pos")(round(v))),
            self._choice("Subtitle color", "sub_color", _names(SUB_COLORS), "For plain subtitles (SRT, VTT); styled ASS keeps its own unless Override ASS style is on"),
            self._choice("Subtitle outline", "sub_outline", _names(SUB_OUTLINES)),
            self._switch("Subtitle background box", "sub_box", "A dark box behind plain subtitles, easier to read on bright scenes", redraw=True),
            self._switch("Bold subtitles", "sub_bold", redraw=True),
            self._switch("Override ASS style", "sub_ass", "Off keeps styled (ASS) subtitles exactly as authored. On applies the look above to them too.")])
        folders = s["sub_folders"]
        yield group("Subtitle files", [
            r.click("Subtitle folders", (lambda: self._list("Subtitle folders", folders, "Remove", lambda f: (folders.remove(f), s.save()), add)) if folders else add,
                    ", ".join(os.path.basename(f) for f in folders) or "None",
                    "Subtitle files named like the video in these folders load on their own, e.g. Ep01.srt or Ep01.en.ass for Ep01.mkv"),
            self._choice("Subtitle encoding", "sub_encoding", ENCODINGS, "For external subtitle files that are not UTF-8 (garbled letters in old SRT files)",
                         note="UTF-8 files are always read as they are.")])

    def _preview(self):
        s = self.store
        text = Gtk.Label(label="This is how subtitles look", valign=END, vexpand=True, halign=CENTER, margin_bottom=12)
        color = SUB_COLORS[s["sub_color"]][1]
        blur = {"NONE": 0, "THIN": 2, "NORMAL": 4, "THICK": 7}[s["sub_outline"]]
        css = Gtk.CssProvider()
        css.load_from_data(f"label {{ color: {color}; font-size: {17 * s['sub_scale']:.1f}px; font-weight: {700 if s['sub_bold'] else 500}; padding: 2px 8px;"
                           f" background: {'rgba(0,0,0,.7)' if s['sub_box'] else 'none'};"
                           f" text-shadow: {f'0 0 {blur}px black, 0 0 {blur}px black' if blur and not s['sub_box'] else 'none'}; }}", -1)
        text.get_style_context().add_provider(css, Gtk.STYLE_PROVIDER_PRIORITY_USER)
        return box(V, text, css=("preview",), margin_start=16, margin_end=16, margin_top=8, margin_bottom=8)

    def picture(self):
        s = self.store
        waiting = ". Waiting: shaders run in Quality mode only" if s["shader"] != "NONE" and not s["quality"] else ""
        yield group("Shaders", [
            self._choice("Shader preset", "shader", SHADERS, SHADERS[s["shader"]][1] + waiting, note="Shaders run in Quality mode only."),
            self._switch("Deband", "deband", "Smooths colour banding in dark scenes and gradients (adds a light grain). Quality mode only; off costs nothing")])
        yield group("Saved frames", [
            self._choice("Picture format", "frames_png", {False: ("AVIF", "Much smaller, looks the same"), True: ("PNG", "Exact and large, opens everywhere")},
                         "For More > Save this frame. PNG is used where AVIF cannot be written")])

    def library(self):
        s, r, w = self.store, self.rows, self.window

        def show(folder):
            s.hidden.remove(folder)
            s.save()

        def add():
            self._pick_folder(lambda path: (path in s.folders or s.folders.append(path), w.reload()))

        def drop(folder):
            s.folders.remove(folder)
            s.save()
            w.reload()
        yield group("Library", [
            r.click("Video folders", (lambda: self._list("Video folders", s.folders, "Remove", drop, add)) if s.folders else add,
                    ", ".join(["Videos", *(os.path.basename(f) for f in s.folders)]), "Your Videos folder is always searched; add others here"),
            r.click("Hidden folders", (lambda: self._list("Hidden folders", s.hidden, "Show", show)) if s.hidden else None,
                    ", ".join(os.path.basename(f) for f in s.hidden) or "None", "Long-press a folder on the home screen to hide it; show it again here")])
        yield group("Backup", [
            r.click("Back up history and settings", self._back_up, None, "Saves positions, tracks, bookmarks, folder settings and app settings to a file you choose", "backup"),
            r.click("Restore from a backup", self._restore, None, "Replaces the current history and settings", "history")])

    def _back_up(self):
        def done(dialog, result):
            try:
                path = dialog.save_finish(result).get_path()
            except GLib.Error:
                return
            try:
                with open(path, "w", encoding="utf-8") as f:
                    json.dump(self.store.dump(), f, ensure_ascii=False)
                self.window.dialog(None, "Backup saved", [("OK", None)])
            except (OSError, TypeError) as e:
                self.window.dialog(None, f"Backup failed: {e}", [("OK", None)])
        Gtk.FileDialog(title="Back up", initial_name=time.strftime("vibeplayer-backup-%Y-%m-%d.json")).save(self.window, None, done)

    def _restore(self):
        w = self.window

        def restore(data):
            try:
                w.restore(data)
            except ValueError as e:
                w.dialog(None, f"Cannot restore: {e}", [("OK", None)])

        def done(dialog, result):
            try:
                path = dialog.open_finish(result).get_path()
            except GLib.Error:
                return
            try:
                with open(path, encoding="utf-8") as f:
                    data = json.load(f)
            except (OSError, ValueError, TypeError):
                w.dialog(None, "Cannot restore: this is not a Vibe Player backup", [("OK", None)])
                return
            w.dialog("Restore this backup?", "Your current history, bookmarks and settings are replaced by the ones in the backup.",
                     [("Cancel", None), ("Restore", lambda: restore(data))])
        files = Gio.ListStore()
        only = Gtk.FileFilter(name="Vibe Player backup")
        only.add_suffix("json")
        files.append(only)
        Gtk.FileDialog(title="Restore", filters=files).open(w, None, done)


class SettingsPage(Page):
    def __init__(self, window, kind=None):
        super().__init__(window, PAGES[kind][0] if kind else "Settings", "Search settings")
        self.kind = kind
        self.bar.add("search", "Search", self.bar.start_search)
        self.refresh()

    def search(self, query):
        if query and query.strip():
            self._query = query
            self._fill([g for kind in PAGES for g in getattr(Settings(self.window, lambda: self.search(self._query), query), kind)() if g],
                       empty_state("search", f'No setting matches "{query.strip()}"'))
        else:
            self.refresh()

    def _fill(self, groups, empty=None):
        old = self._body.get_first_child()
        at = old.get_vadjustment().get_value() if isinstance(old, Gtk.ScrolledWindow) else 0
        if not groups and empty:
            self.show(empty)
            return
        scroll = scroller(box(V, *groups, margin_bottom=24))
        self.show(scroll)
        GLib.idle_add(lambda: scroll.get_vadjustment().set_value(at) and False)

    def refresh(self):
        if self.kind:
            self._fill([g for g in getattr(Settings(self.window, self.refresh), self.kind)() if g])
            return
        rows = []
        for kind, (title, summary, symbol) in PAGES.items():
            text = box(V, label(title, "body-l", "medium"), label(summary, "body-s", "muted", wrap=True), spacing=2, hexpand=True, valign=CENTER)
            rows.append(button(box(H, icon_tile(symbol), text, icon("chevron-right", 20, "muted"), spacing=16, margin_start=16, margin_end=16, margin_top=10, margin_bottom=10,
                                   height_request=44), lambda k=kind: self.window.nav.push(SettingsPage(self.window, k)), tip=title))
        self._fill([group(None, rows), label(f"Vibe Player {VERSION}", "body-m", "muted", xalign=0.5, margin_top=12)])
