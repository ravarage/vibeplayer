"""Network: open a link, saved sources, DLNA servers on this Wi-Fi, and browsing them (NetworkScreen.kt, RemoteBrowserScreen.kt)."""
import os
import uuid
from urllib.error import HTTPError
from urllib.parse import urlsplit

from gi.repository import Gio, GLib, GObject, Gtk

from . import downloads, jellyfin, library, net, passwords
from .net import Entry
from .page import Page
from .thumb import Thumb, watched_of
from .widgets import CENTER, H, V, Wrap, box, button, chip, clear, empty_state, icon, icon_button, icon_tile, in_thread, label, name, on_hold, password_field, pill, scroller, text_button


def _heading(text, *actions):
    return box(H, label(text, "body-m", "semi", "accent", hexpand=True, margin_start=16, margin_top=16, margin_bottom=6), *actions, margin_end=8)


def source_row(symbol, title, subtitle, action, hold=None, picture=None):
    texts = box(V, label(title, "body-l"), label(subtitle, "body-s", "muted") if subtitle else None, hexpand=True, valign=CENTER)
    row = button(box(H, picture or icon_tile(symbol), texts, spacing=14, margin_start=16, margin_end=16, margin_top=10, margin_bottom=10), action or (lambda: None), tip=title, sensitive=bool(action))
    return on_hold(row, hold) if hold else row


class NetworkPage(Page):
    def __init__(self, window):
        super().__init__(window, "Network")
        self.servers = None
        self.searching = False
        self.refresh()

    def refresh(self):
        s = self.window.store
        self.link = Gtk.Entry(placeholder_text="Video, .m3u8, .m3u or rtsp:// link", input_purpose=Gtk.InputPurpose.URL, hexpand=True)
        self.link.connect("activate", lambda *_: self._open(self.link.get_text()))
        content = box(V, margin_bottom=24)
        if not Gio.NetworkMonitor.get_default().get_network_available():
            content.append(box(H, icon("wifi-off"), box(V, label("No network connection", "body-m", "semi"),
                                                        label("Nothing here can open until the phone is back online.", "body-s", wrap=True)),
                               css=("warning",), spacing=14, margin_start=16, margin_end=16, margin_top=8, margin_bottom=8))
        content.append(_heading("Open a link"))
        content.append(box(H, self.link, pill("Open", lambda: self._open(self.link.get_text())), spacing=8, margin_start=16, margin_end=16))
        for link in s.links:
            row = button(box(H, icon("history", 18, "muted"), label(link, "t13", hexpand=True), spacing=12, margin_start=16, height_request=44), lambda u=link: self._open(u), tip=link, hexpand=True)
            content.append(box(H, row, icon_button("close", "Remove this link", lambda u=link: self._forget(u), 18, "muted"), margin_end=4))
        self.saving = box(V)
        content.append(self.saving)
        self.show_downloads()
        add = button(box(H, icon("add", 18), label("Add", "medium"), spacing=4), lambda: self._edit(None), "text-button", tip="Add a source", valign=CENTER)
        content.append(_heading("Saved", add))
        if not s.sources:
            content.append(label("No saved sources. Add an SFTP or SMB server, FTP, WebDAV (Nextcloud), a web folder, a DLNA server or an IPTV playlist.", "body-s", wrap=True,
                                 margin_start=16, margin_end=16))
        for source in sorted(s.sources, key=lambda x: x["name"].casefold()):
            subtitle = f"{net.TYPES[source['type']]} · {source['host']} {source.get('path') or ''}".strip()
            content.append(source_row(net.ICONS[source["type"]], source["name"], subtitle, lambda x=source: self._browse(x), lambda x=source: self._actions(x)))
        self.found = box(V)
        content.append(self.found)
        self.show_servers()
        self.show(scroller(content))

    def show_servers(self):
        """Only this part is drawn again when the search ends: a link may be half typed by then."""
        clear(self.found)
        search = text_button("Searching…" if self.searching else "Search", self._discover)
        search.set_sensitive(not self.searching)
        self.found.append(_heading("Media servers on this Wi-Fi (DLNA)", search))
        if self.searching:
            self.found.append(Gtk.Spinner(spinning=True, width_request=40, height_request=40, margin_top=16))
        elif self.servers == []:
            self.found.append(label("None answered. Is DLNA sharing on in Jellyfin, Plex, Kodi, MiniDLNA or Windows media streaming, on the same Wi-Fi?", "body-s", wrap=True,
                                    margin_start=16, margin_end=16))
        for title, place in self.servers or ():
            source = {"type": "DLNA", "name": title, "host": place}
            self.found.append(source_row("cell-tower", title, place, lambda x=source: self._browse(x), lambda x=source: self._edit(x)))

    def show_downloads(self):
        """Only this part is drawn again while a video is being saved."""
        clear(self.saving)
        items = self.window.downloads.items
        if items:
            self.saving.append(_heading("Downloads"))
        for item in items:
            self.saving.append(self._download_row(item))

    def _download_row(self, item):
        d, running, failed = self.window.downloads, item.state == downloads.RUNNING, item.state == downloads.FAILED
        text = {downloads.WAITING: "Waiting", downloads.DONE: "Saved in Videos/Vibe Player" + (f", {item.error}" if item.error else ""), downloads.FAILED: f"{item.error}. Tap to try again",
                downloads.RUNNING: f"{int(item.fraction * 100)} % of {library.file_size(item.size)}" if item.size else "Connecting"}[item.state]
        texts = box(V, label(item.entry.name, "body-l", lines=2), Gtk.ProgressBar(fraction=item.fraction) if running else None,
                    label(text, "body-s", "error" if failed else "muted", wrap=failed), spacing=4, hexpand=True, valign=CENTER)
        content = box(H, icon_tile("check" if item.state == downloads.DONE else "download"), texts, spacing=14, margin_start=16, margin_top=8, margin_bottom=8)
        row = button(content, lambda: d.retry(item), tip=item.entry.name, hexpand=True) if failed else content
        busy = item.state in (downloads.WAITING, downloads.RUNNING)
        return box(H, row, icon_button("close", "Cancel" if busy else "Remove", lambda: d.remove(item), 18, "muted"), margin_end=4)

    def _browse(self, source):
        self.window.nav.push(RemotePage(self.window, source))

    def _open(self, text):
        url = text.strip()
        if not url:
            return
        if not net.is_link(url):
            self.window.toast("This is not a video link")
            return
        links, shown = self.window.store.links, passwords.without(url)
        if shown in links:
            links.remove(shown)
        links.insert(0, shown)
        del links[10:]
        self.window.store.save()
        self.refresh()
        last = urlsplit(url).path.rsplit("/", 1)[-1]
        if last.lower().endswith(".m3u"):
            self._browse({"type": "M3U", "name": last, "host": url})
        elif url.endswith("/") and url.startswith("http"):
            self._browse({"type": "HTTP", "name": shown, "host": url})
        else:
            self.window.play(url)

    def _forget(self, link):
        self.window.store.links.remove(link)
        forget_password(self.window.store, {"type": "HTTP", "host": link})
        self.window.store.save()
        self.refresh()

    def _discover(self):
        def done(found, _error):
            self.searching, self.servers = False, found or []
            self.show_servers()
        self.searching = True
        self.show_servers()
        in_thread(net.discover, done)

    def _actions(self, source):
        def delete():
            self.window.store.sources.remove(source)
            self.window.store.save()
            forget_password(self.window.store, source)
            self.refresh()
        self.window.dialog(source["name"], f"{net.TYPES[source['type']]}\n{source['host']}", [("Delete", delete, "error"), ("Edit", lambda: self._edit(source))])

    def _edit(self, source):
        SourceDialog(self.window, source, self.refresh)


def forget_password(store, source):
    """[source] is deleted or changed: its password goes, unless a source or link that is left has the same server and user."""
    if source["type"] == "JELLYFIN":
        if not any(s["type"] == "JELLYFIN" and jellyfin.account(s) == jellyfin.account(source) for s in store.sources):
            in_thread(lambda: jellyfin.forget_password(source), lambda *_: None)
        return
    others = [*store.links, *(s["host"] for s in store.sources)]
    in_thread(lambda: passwords.forget(source["host"], others), lambda *_: None)


class SourceDialog:
    HINTS = {"WEBDAV": "https://cloud.example/remote.php/dav/files/me/", "HTTP": "http://192.168.1.10:8000/movies/", "DLNA": "Device description URL (Search finds it)",
             "M3U": "Playlist URL (or pick a file)", "JELLYFIN": "Server address, e.g. http://192.168.1.10:8096"}

    def __init__(self, window, source, saved):
        self.window, self.source, self.saved = window, source, saved
        self.kind = source["type"] if source else "SFTP"
        old = source or {}
        self.fields = {key: Gtk.Entry(text=str(old.get(key) or "")) for key in ("name", "host", "port", "path", "user")}
        self.password = password_field("Password (empty = keep)" if source in window.store.sources else "Password")
        self.body = box(V, spacing=8)
        self._fill()
        stored = source in window.store.sources
        window.dialog("Edit source" if stored else "Add a source", self.body, [("Cancel", None), ("Save", self._save)])

    def _fill(self):
        clear(self.body)
        self.body.append(Wrap([chip(text, lambda k=kind: self._choose(k), kind == self.kind, net.ICONS[kind]) for kind, text in net.TYPES.items()]))
        f, web, share = self.fields, self.kind in net.URL_TYPES, self.kind == "SMB"
        hints = {"name": "Name", "host": self.HINTS[self.kind] if web else "Server name or address", "port": f"Port (empty = {net.PORTS.get(self.kind)})",
                 "path": "Share and folder, e.g. /Movies" if share else "Start folder (optional)", "user": "User (DOMAIN\\user; empty = guest)" if share else "User" if self.kind == "JELLYFIN" else "User (optional)"}
        used = ["name", "host"] + ([] if web else ["port", "path"]) + (["user"] if self.kind in ("SFTP", "SMB", "FTP", "WEBDAV", "JELLYFIN") else [])
        for key in used:
            f[key].set_placeholder_text(hints[key])
            self.body.append(f[key])
        if self.kind == "M3U":
            self.body.append(pill("Pick an .m3u file", self._pick, "tonal"))
        if self.kind == "JELLYFIN":
            self.body.append(self.password)
            self.body.append(label("The password is kept in the phone's keyring." if passwords.Secret else
                                   "This phone has no keyring support (libsecret): the password is asked for again each time the app starts.", "t11", "muted", wrap=True))
        elif "user" in used:
            self.body.append(label("The password is asked for when it opens, and can be kept in the phone's keyring.", "t11", "muted", wrap=True))

    def _choose(self, kind):
        self.kind = kind
        self._fill()

    def _pick(self):
        def done(dialog, result):
            try:
                self.fields["host"].set_text(dialog.open_finish(result).get_path() or "")
            except GLib.Error:
                pass
        Gtk.FileDialog(title="Pick a playlist").open(self.window, None, done)

    def _save(self):
        values = {key: field.get_text().strip() for key, field in self.fields.items()}
        values["port"] = int(values["port"]) if values["port"].isdecimal() else 0
        values = net.tidied({**values, "type": self.kind})
        host = values["host"]
        if not host or self.kind in ("HTTP", "WEBDAV", "DLNA", "JELLYFIN") and not host.startswith(("http://", "https://")) or self.kind == "SMB" and not values["path"].strip("/") or self.kind == "JELLYFIN" and not values["user"]:
            self.window.toast("The address is not complete")
            return
        new = {**values, "name": values["name"] or host.split("://")[-1].split("/")[0].rpartition("@")[2]}
        if self.kind == "JELLYFIN":
            new["device"] = (self.source or {}).get("device") or f"vibeplayer-{uuid.uuid4().hex}"
            if password := self.password.get_text():
                in_thread(lambda: jellyfin.keep_password(new, password), lambda *_: None)
        sources = self.window.store.sources
        if self.source in sources:
            sources[sources.index(self.source)] = new
            forget_password(self.window.store, self.source)
        else:
            sources.append(new)
        self.window.store.save()
        self.saved()


class _Item(GObject.Object):
    def __init__(self, entry):
        super().__init__()
        self.entry = entry


class RemotePage(Page):
    """A folder of a source. SFTP, SMB, FTP and WebDAV are mounted by GVfs, the desktop's own way to servers."""

    def __init__(self, window, source, path=None, title=None, trail=(), frames=False):
        super().__init__(window, title or source["name"])
        self.source, self.path, self.trail = source, path, trail
        self.bar.set_subtitle(" › ".join(trail))
        self.entries = []
        self.rows = None
        # Frames read out of the videos, only when asked for: each one downloads a piece of its file.
        self.frames = frames
        self.pictures = self.bar.add("image", self._pictures_text(), self._switch_frames)
        self.pictures.set_visible(False)
        self.load()

    def _switch_frames(self):
        if not self.frames and Gio.NetworkMonitor.get_default().get_network_metered():
            self.window.toast("Pictures are loaded on Wi-Fi only")
            return
        self.frames = not self.frames
        name(self.pictures, self._pictures_text())
        self.refresh()

    def _pictures_text(self):
        return "Hide pictures" if self.frames else "Load pictures"

    @staticmethod
    def _can_show_frame(e):
        return not e.picture and downloads.can_save(e)

    def refresh(self):
        """Draws the rows on screen again: a video was watched, or pictures are wanted."""
        if self.rows:
            self.rows.set_factory(self._factory())

    def load(self):
        self.show(Gtk.Spinner(spinning=True, halign=CENTER, valign=CENTER, vexpand=True, width_request=48, height_request=48))
        if self.source["type"] in ("HTTP", "DLNA", "M3U"):
            self.window.signed_in(self.source["host"], lambda host: in_thread(lambda: self._browse(host), self._loaded),
                                  lambda: self._loaded(None, "Not signed in"))
            return
        if self.source["type"] == "JELLYFIN":
            in_thread(self._list_jellyfin, lambda found, error: self._loaded(found, error) if error is not None or found is not None else self._ask_password())
            return
        folder = Gio.File.new_for_uri(self.path or net.gio_uri(self.source))

        def mounted(f, result):
            try:
                f.mount_enclosing_volume_finish(result)
            except GLib.Error as e:
                if not e.matches(Gio.io_error_quark(), Gio.IOErrorEnum.ALREADY_MOUNTED):
                    self._loaded(None, "This phone has no support for it: install gvfs-backends" if e.matches(Gio.io_error_quark(), Gio.IOErrorEnum.NOT_SUPPORTED) else e.message)
                    return
            in_thread(lambda: self._list(f), self._loaded)
        if self.path:
            in_thread(lambda: self._list(folder), self._loaded)
        else:
            folder.mount_enclosing_volume(Gio.MountMountFlags.NONE, Gtk.MountOperation(parent=self.window), None, mounted)

    def _browse(self, host):
        try:
            return net.browse({**self.source, "host": host}, self.path)
        except HTTPError as e:
            if e.code == 401:
                passwords.forget(host)
            raise

    def _list_jellyfin(self):
        """None when the password is missing or wrong."""
        try:
            return jellyfin.session(self.source).list(self.path)
        except jellyfin.NeedsPassword:
            return None

    def _ask_password(self):
        self._loaded(None, "Not signed in")
        self.window.ask_password(self.source.get("user"), self.source["name"],
                                 lambda password: in_thread(lambda: jellyfin.keep_password(self.source, password), lambda *_: self.load()))

    @staticmethod
    def _list(folder):
        out = []
        for info in folder.enumerate_children("standard::name,standard::display-name,standard::type,standard::size,standard::is-hidden", Gio.FileQueryInfoFlags.NONE, None):
            name, child = info.get_display_name(), folder.get_child(info.get_name())
            directory = info.get_file_type() in (Gio.FileType.DIRECTORY, Gio.FileType.SHORTCUT, Gio.FileType.MOUNTABLE)
            if name.startswith(".") or not directory and os.path.splitext(name)[1].lower() not in library.VIDEO | library.SUBTITLE:
                continue
            # The FUSE path plays with everything mpv can do; FTP also works as an address.
            out.append(Entry(name, child.get_uri(), directory, "" if directory else child.get_path() or (child.get_uri() if child.get_uri_scheme() == "ftp" else ""), info.get_attribute_uint64("standard::size")))
        return net.in_order(out)

    def _loaded(self, entries, error):
        if error is not None:
            self.show(box(V, label(error, "body-m", wrap=True, xalign=0.5), box(H, pill("Retry", self.load), halign=CENTER), spacing=12, valign=CENTER, vexpand=True,
                          margin_start=24, margin_end=24))
            return
        self.entries = entries
        if not entries:
            self.show(empty_state("folder-open", "Nothing to play here"))
            return
        self.pictures.set_visible(any(map(self._can_show_frame, entries)))
        self.rows = rows = Gtk.ListView(model=Gtk.NoSelection(model=self._model(entries)), factory=self._factory())
        if len(entries) > 12:
            field = Gtk.Entry(placeholder_text=f"Search {len(entries)} items", margin_start=16, margin_end=16, margin_top=8, margin_bottom=8)
            field.connect("changed", lambda f: rows.set_model(Gtk.NoSelection(model=self._model([e for e in entries if f.get_text().strip().casefold() in e.name.casefold()]))))
            self.show(box(V, field, scroller(rows)))
        else:
            self.show(scroller(rows))

    @staticmethod
    def _model(entries):
        model = Gio.ListStore()
        model.splice(0, 0, [_Item(e) for e in entries])
        return model

    def _factory(self):
        factory = Gtk.SignalListItemFactory()
        factory.connect("bind", lambda _, item: item.set_child(self._row(item.get_item().entry)))
        return factory

    def _row(self, e):
        symbol = "folder" if e.folder else "live-tv" if e.live else "movie" if e.play or os.path.splitext(e.name)[1].lower() in library.VIDEO else "subtitles"
        details = " · ".join(filter(None, (e.group, library.file_size(e.size) if e.size > 0 else None, "live" if e.live else None, e.detail)))
        playable = e.play and os.path.splitext(e.name)[1].lower() not in library.SUBTITLE
        hold = (lambda: self._actions(e)) if playable and downloads.can_save(e) else None
        frame, picture = self.frames and self._can_show_frame(e), None
        if e.picture or e.watch or frame:
            picture = Thumb(self.window, 10)
            picture.set_size_request(*((56, 84) if e.poster else (104, 58)))
            picture.set_valign(CENTER)
            picture.show_entry(e, "movie" if e.poster else symbol, e.picture or (e.play if frame else ""))
        return source_row(symbol, e.label or e.name, details, (lambda: self._enter(e)) if e.folder or playable else None, hold, picture)

    def _subtitles_of(self, video):
        beside = library.subtitles_beside([(e.name, i) for i, e in enumerate(self.entries) if not e.folder and e.play])
        return [self.entries[i] for i in beside.get(self.entries.index(video), ())]

    def _actions(self, e):
        def save():
            self.window.toast("Saving to Videos/Vibe Player" if self.window.downloads.add(e, self._subtitles_of(e)) else "Already being saved")

        done = watched_of(e, self.window.store)[1]

        def mark():
            def marked(_, error):
                if error:
                    self.window.toast(error)
                    return
                self.window.store.mark(e.play, not done, e.watch.duration)
                self.window.store.save()
                self.refresh()
            in_thread(lambda: jellyfin.set_watched(e.play, self.window.store.sources, not done), marked)
        self.window.layers.sheet(e.name, library.file_size(e.size) if e.size > 0 else "", [
            ("play-arrow", "Play", lambda: self._enter(e)), ("download", "Save to this phone", save)] + (
            [("visibility-off" if done else "check", "Mark as not watched" if done else "Mark as watched", mark)] if e.watch else []))

    def _enter(self, e):
        w = self.window
        if e.folder:
            w.nav.push(RemotePage(w, self.source, e.path, e.name, (*self.trail, e.name), self.frames))
        elif e.play.lower().split("?")[0].endswith(".m3u"):
            w.nav.push(RemotePage(w, {"type": "M3U", "name": e.name, "host": e.play}))
        else:
            files = [x for x in self.entries if x.play and not x.folder]
            w.player.beside.update({passwords.without(a): s for a, s in library.subtitles_beside([(x.name, x.play) for x in files]).items() if "://" in a})  # mpv looks beside a mounted file itself
            w.play(e.play, title=e.name, entry=e, playlist=[x.play for x in files if os.path.splitext(x.name)[1].lower() not in library.SUBTITLE])
