"""The picture of a video in the library and in network folders (VideoThumb.kt, NetPicture.kt)."""
from gi.repository import Gtk

from . import library
from .library import Video, clock
from .widgets import CENTER, END, H, START, box, icon, label


def watched_of(entry, store):
    """(progress, watched): this phone's note or the server's, whichever is newer."""
    mine, server = store.file(entry.play) if entry.play else {}, entry.watch
    if server and (not mine or server.at > mine.get("at", 0)):
        return (0.0 if server.played or not server.duration else min(server.position / server.duration, 1.0)), server.played
    done = bool(mine) and store.watched(entry.play)
    return (0.0 if done or not mine else store.progress(entry.play)), done


class Thumb(Gtk.Overlay):
    """A video's picture with its length, progress, watched tick and NEW label."""

    def __init__(self, window, corner=12, show_state=True):
        self.picture = Gtk.Picture(content_fit=Gtk.ContentFit.COVER, can_shrink=True)
        self.symbol = icon("movie", 28, "dim", halign=CENTER, valign=CENTER)
        super().__init__(child=self.picture, css_classes=["thumb", f"r{corner}"], overflow=Gtk.Overflow.HIDDEN)
        self.window, self._states = window, show_state
        self.length = label("", "badge", "numeric", halign=END, valign=END, margin_end=4, margin_bottom=4, visible=False)
        self.new = label("NEW", "badge", "new", halign=START, valign=START, margin_start=4, margin_top=4, visible=False)
        self.tick = box(H, icon("check", 13, hexpand=True), css=("watched",), halign=END, valign=START, margin_end=4, margin_top=4, visible=False)
        self.progress = Gtk.ProgressBar(css_classes=["watch"], valign=END, visible=False)
        for w in (self.symbol, self.length, self.new, self.tick, self.progress):
            self.add_overlay(w)
        self.video = None

    def set(self, video, info=None):
        """[info] is called when the length and size are known."""
        self.video = video
        store = self.window.store
        watched, progress = store.watched(video.path), store.progress(video.path)
        self.tick.set_visible(self._states and watched)
        self.progress.set_visible(progress > 0 and not watched)
        self.progress.set_fraction(progress)
        self.length.set_margin_bottom(7 if progress > 0 and not watched else 4)
        self.new.set_visible(self._states and library.is_new(video, bool(store.file(video.path))))
        remote = "://" in video.path
        self.symbol.set_from_icon_name(f"vp-{'cloud' if remote else 'movie'}-symbolic")
        self._fill(None)
        if remote:
            self._length(store.file(video.path).get("duration", 0))
            return

        def known(found):
            if self.video is video:
                self._fill(found["picture"])
                self._length(found["duration"])
                if info:
                    info(found)
        found = self.window.thumbs.get(video, known)
        if found:
            known(found)

    def show_entry(self, entry, symbol, address):
        """A row of a network source: [address] is its poster's, or the video's own; "" shows the icon."""
        self.video = video = Video(address, entry.size)
        self.symbol.set_from_icon_name(f"vp-{symbol}-symbolic")
        progress, watched = watched_of(entry, self.window.store)
        self.tick.set_visible(watched)
        self.progress.set_visible(progress > 0)
        self.progress.set_fraction(progress)
        self.length.set_margin_bottom(7 if progress > 0 else 4)
        self._length(entry.watch.duration if entry.watch and not entry.folder else 0)

        def known(found):
            if self.video is video:
                self._fill(found["picture"])
                if found["duration"]:
                    self._length(found["duration"])
        if address and (found := self.window.thumbs.get(video, known)):
            known(found)

    def _fill(self, texture):
        self.picture.set_paintable(texture)
        self.symbol.set_visible(texture is None)

    def _length(self, seconds):
        self.length.set_label(clock(seconds))
        self.length.set_visible(seconds > 0)
