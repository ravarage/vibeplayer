"""The window: library, folders and search, with the player over them (FolderListScreen, VideoListScreen, ContinueWatching, BrowserActions)."""
import os
import threading
import time

from gi.repository import Adw, Gdk, Gio, GLib, GObject, Gtk

from . import hardware, jellyfin, library, passwords, tv
from .downloads import Downloads
from .library import Video, clock, count, file_size
from .network import NetworkPage, RemotePage
from .page import Page
from .playerview import PlayerView
from .settings import SettingsPage
from .thumb import Thumb
from .thumbs import Thumbs, is_remote
from .widgets import (CENTER, H, START, V, Layers, Ratio, box, button, empty_state, icon, label, name, idle, in_thread, on_hold, password_field, pill,
                      scroller)


def _details(video, info=None):
    size = library.resolution(info["width"], info["height"]) if info and info["width"] else None
    return " · ".join(filter(None, (size, file_size(video.size))))


class _Item(GObject.Object):
    def __init__(self, video):
        super().__init__()
        self.video = video


class Videos(Gtk.ScrolledWindow):
    """Rows or cards. Only the ones on screen exist, so a folder with thousands of videos opens at once."""

    def __init__(self, window, videos, grid, show_folder=False):
        self.window, self.grid, self.show_folder = window, grid, show_folder
        self.videos, self._model = [], Gio.ListStore()
        chosen = Gtk.NoSelection(model=self._model)
        if grid:
            view = Gtk.GridView(model=chosen, min_columns=1, max_columns=12, margin_start=10, margin_end=10)
        else:
            view = Gtk.ListView(model=chosen)
        super().__init__(child=view, hscrollbar_policy=Gtk.PolicyType.NEVER, vexpand=True)
        self._view = view
        self.update(videos)

    def update(self, videos):
        """Shows [videos], and what was watched since, without leaving the place in the list."""
        old, self.videos = self.videos, list(videos)
        first, gone, new = library.difference(old, self.videos)
        if gone or new:
            self._model.splice(first, gone, [_Item(v) for v in new])
        factory = Gtk.SignalListItemFactory()
        factory.connect("setup", self._setup)
        factory.connect("bind", self._bind)
        self._view.set_factory(factory)

    def _setup(self, _, item):
        thumb = Thumb(self.window, 12 if self.grid else 10)
        title, details = label("", "body-m", "semi", lines=2), label("", "body-s", "muted")
        if self.grid:
            content = box(V, Ratio(thumb, 164), title, details, margin_start=6, margin_end=6, margin_top=4, margin_bottom=10)
            title.set_margin_top(6)
        else:
            thumb.set_size_request(124, 70)
            thumb.set_valign(CENTER)
            folder = box(H, icon("folder", 14, "muted"), label("", "body-s", "muted"), spacing=4, visible=self.show_folder)
            content = box(H, thumb, box(V, title, details, folder, spacing=3, hexpand=True, valign=CENTER), spacing=14, margin_start=16, margin_end=16, margin_top=8, margin_bottom=8)
            content.folder = folder
        content.thumb, content.title, content.details = thumb, title, details
        row = button(content, lambda: self.window.play(content.video.path))
        on_hold(row, lambda: self.window.video_actions(content.video))
        item.set_child(row)

    def _bind(self, _, item):
        content, video = item.get_child().get_child(), item.get_item().video
        content.video = video
        content.title.set_label(video.name)
        content.title.set_css_classes(["body-m", "semi"] + (["muted"] if self.window.store.watched(video.path) else []))
        content.details.set_label(_details(video))
        content.thumb.set(video, lambda info: content.video is video and content.details.set_label(_details(video, info)))
        name(item.get_child(), video.name)
        if not self.grid and self.show_folder:
            content.folder.get_last_child().set_label(os.path.basename(video.folder))


def _show_videos(page, videos, grid, empty, show_folder=False, stay=False):
    """[stay]: the same list as before, which may have changed a little."""
    old = page.shown
    if stay and videos and isinstance(old, Videos) and (old.grid, old.show_folder) == (grid, show_folder):
        old.update(videos)
    else:
        page.show(Videos(page.window, videos, grid, show_folder) if videos else empty())


def _show_results(page, videos, query, show_folder=False, stay=False):
    _show_videos(page, library.search(videos, query), False, lambda: empty_state("search", f'No videos match "{query.strip()}"'), show_folder, stay)


class Home(Page):
    is_home = True

    def __init__(self, window):
        super().__init__(window, "Vibe Player", "Search all videos")
        self.bar.add("search", "Search", self.bar.start_search)
        self.view = self.bar.add("view-list", "List or covers", self._switch)
        self.bar.add("language", "Network", lambda: window.nav.push(NetworkPage(window)))
        self.bar.add("settings", "Settings", lambda: window.nav.push(SettingsPage(window)))

    def _switch(self):
        self.window.store["grid_home"] = not self.window.store["grid_home"]
        self.window.store.save()
        self.refresh()

    def search(self, query, stay=False):
        if not query or not query.strip():
            self.refresh()
            return
        everything = library.sort([v for _, videos in self.window.shown_folders() for v in videos], "NAME_ASC")
        _show_results(self, everything, query, True, stay)

    def refresh(self):
        if self.bar.query:
            self.search(self.bar.query, stay=True)
            return
        w = self.window
        grid = w.store["grid_home"]
        self.view.get_child().set_from_icon_name(f"vp-{'view-list' if grid else 'grid-view'}-symbolic")
        if w.folders is None:
            self.show(Gtk.Spinner(spinning=True, halign=CENTER, valign=CENTER, vexpand=True, width_request=48, height_request=48))
            return
        started, folders = w.store.continue_watching()[:50], w.shown_folders()
        if not folders and not started:
            self.show(empty_state("library-books", "No videos on this phone yet", "Copy some over, or play from a server, a link or an IPTV list.",
                                  pill("Scan again", w.reload, "tonal"), pill("Open Network", lambda: w.nav.push(NetworkPage(w)), "tonal")))
            return
        content = box(V, margin_bottom=24)
        if started:
            content.append(label("Continue Watching", "title-m", margin_start=16, margin_top=6, margin_bottom=10))
            cards = box(H, *(self._continue_card(p) for p in started), spacing=12, margin_start=16, margin_end=16)
            content.append(Gtk.ScrolledWindow(child=cards, vscrollbar_policy=Gtk.PolicyType.NEVER, hscrollbar_policy=Gtk.PolicyType.EXTERNAL))
        if folders:
            content.append(label("Folders", "title-m", margin_start=16, margin_top=(22 if grid else 10) if started else 6, margin_bottom=22 if grid else 10))
        if grid:
            flow = Gtk.FlowBox(selection_mode=Gtk.SelectionMode.NONE, homogeneous=True, column_spacing=12, row_spacing=16, min_children_per_line=2, max_children_per_line=8,
                               margin_start=16, margin_end=16, valign=START)
            for f in folders:
                flow.append(self._folder(*f, True))
            content.append(flow)
        else:
            content.append(box(V, *(self._folder(*f, False) for f in folders), spacing=4, margin_start=16, margin_end=16))
        old = self.shown
        at = old.get_vadjustment().get_value() if isinstance(old, Gtk.ScrolledWindow) and getattr(old, "home", False) else 0
        scroll = scroller(content)
        scroll.home = True
        self.show(scroll)
        GLib.idle_add(lambda: scroll.get_vadjustment().set_value(at) and False)

    def _continue_card(self, path):
        w, f = self.window, self.window.store.file(path)
        video = w.video(path)
        thumb = Thumb(w, 14, show_state=False)
        thumb.set(video)
        thumb.add_overlay(box(H, icon("play-arrow", 26, hexpand=True), css=("play-dot",), halign=CENTER, valign=CENTER))
        thumb.set_size_request(208, 117)
        card = box(V, thumb, label(video.name, "body-m", "semi", max_width_chars=1, margin_top=8), label(library.time_left(f["position"], f["duration"]), "body-s", "medium", "muted"),
                   width_request=208)
        b = button(card, lambda: w.play(path), tip=f"Continue {video.name}")

        def remove():
            w.store.choose(path, position=0)
            w.store.save()
            self.refresh()
        return on_hold(b, lambda: w.layers.sheet(video.name, f"{clock(f['position'])} of {clock(f['duration'])}",
                                                 [("play-arrow", "Continue", lambda: w.play(path)), ("close", "Remove from Continue Watching", remove)]))

    def _folder(self, folder, videos, grid):
        w = self.window
        title = os.path.basename(folder) or folder
        new = sum(library.is_new(v, bool(w.store.file(v.path))) for v in videos)
        cover = Thumb(w, 14 if grid else 10, show_state=False)
        cover.symbol.set_from_icon_name("vp-folder-symbolic")
        cover.symbol.set_pixel_size(32)
        cover.symbol.set_css_classes(["folder-icon"])
        found = w.thumbs.get(videos[0], lambda info: cover._fill(info["picture"]))
        if found:
            cover._fill(found["picture"])
        badge = label(f"{new} NEW", "badge", "new", halign=START, valign=START) if new else None
        if grid:
            if badge:
                badge.set_margin_start(6)
                badge.set_margin_top(6)
                cover.add_overlay(badge)
            content = box(V, Ratio(cover, 156), label(title, "body-l", "semi", max_width_chars=1, margin_top=6), label(count(len(videos)), "body-s", "muted"))
        else:
            cover.set_size_request(84, 52)
            if badge:
                badge.set_valign(CENTER)
                badge.set_margin_end(8)
            content = box(H, cover, box(V, label(title, "body-l", "semi"), label(count(len(videos)), "body-s", "muted"), hexpand=True, valign=CENTER, margin_start=14), badge,
                          icon("chevron-right", 20, "muted"), margin_top=6, margin_bottom=6)
        b = button(content, lambda: w.nav.push(FolderPage(w, folder)), tip=title, valign=START)

        def hide():
            w.store.hidden.append(folder)
            w.store.save()
            self.refresh()
        return on_hold(b, lambda: w.layers.dialog(title, "Hide this folder from the list, search and Continue Watching? Settings > Library and backup shows it again.",
                                                  [("Cancel", None), ("Hide", hide)]))


class FolderPage(Page):
    def __init__(self, window, folder):
        title = os.path.basename(folder) or folder
        super().__init__(window, title, f"Search in {title}")
        self.folder = folder
        self.bar.add("search", "Search", self.bar.start_search)
        self.view = self.bar.add("view-list", "List or covers", self._switch)
        self.sort = self.bar.add("sort", "Sort", self._sort_menu)
        self.refresh()

    def videos(self):
        return library.sort(dict(self.window.folders or ()).get(self.folder, ()), self.window.store["sort"])

    def refresh(self, stay=True):
        videos, grid = self.videos(), self.window.store["grid_folder"]
        self.bar.set_subtitle(count(len(videos)))
        self.view.get_child().set_from_icon_name(f"vp-{'view-list' if grid else 'grid-view'}-symbolic")
        if self.bar.query:
            self.search(self.bar.query, stay=True)
        else:
            _show_videos(self, videos, grid, lambda: empty_state("movie", "No videos in this folder"), stay=stay)

    def search(self, query, stay=False):
        if query and query.strip():
            _show_results(self, self.videos(), query, stay=stay)
        else:
            self.refresh(stay=False)

    def _switch(self):
        self.window.store["grid_folder"] = not self.window.store["grid_folder"]
        self.window.store.save()
        self.refresh()

    def _sort_menu(self):
        s = self.window.store
        menu = Gtk.Popover(has_arrow=False, position=Gtk.PositionType.BOTTOM, css_classes=["menu"])

        def choose(order):
            menu.popdown()
            s["sort"] = order
            s.save()
            self.refresh(stay=False)
        rows = box(V)
        for order, text in library.SORTS.items():
            mark = icon("check", 20, "accent", opacity=1 if order == s["sort"] else 0)
            rows.append(button(box(H, mark, label(text, "body-m", hexpand=True), spacing=12, margin_start=12, margin_end=16, height_request=44), lambda o=order: choose(o), tip=text))
        rows.append(Gtk.Separator())
        rows.append(button(box(H, icon("refresh", 20), label("Scan this folder again", "body-m", hexpand=True), spacing=12, margin_start=12, margin_end=16, height_request=44),
                           lambda: (menu.popdown(), self.window.reload()), tip="Scan again"))
        menu.set_child(rows)
        menu.set_parent(self.sort)
        menu.connect("closed", lambda m: GLib.idle_add(m.unparent))
        menu.popup()
        return menu


class Window(Adw.ApplicationWindow):
    def __init__(self, app, store):
        super().__init__(application=app, title="Vibe Player", default_width=420, default_height=860)
        self.store = store
        self.decoders = hardware.decoders()
        self.reads_frames = hardware.ffmpeg_reads_frames()
        self.phone = hardware.phone_name()
        self.folders = None       # [(folder, [Video])] once the first scan is done
        self.thumbs = Thumbs(GLib.idle_add, Gdk.Texture.new_from_filename)
        videos = GLib.get_user_special_dir(GLib.UserDirectory.DIRECTORY_VIDEOS) or os.path.expanduser("~/Videos")
        self.downloads = Downloads(os.path.join(videos, library.SAVED), lambda: idle(self._downloads_changed), lambda: idle(self.reload))
        self.cast = tv.Cast(lambda: idle(self._cast_changed), lambda status: idle(lambda: self.view.continue_from_tv(status)))
        self._scan = None        # the scan that is running
        self._asked = None       # the newest video asked for
        self._awake = 0          # keeps the phone from sleeping while a video is being saved or a TV fetches one
        self.nav = Adw.NavigationView()
        self.home = Home(self)
        self.nav.add(self.home)
        self.nav.connect("popped", lambda *_: self._refresh_page())
        self.view = PlayerView(self)
        self.view.set_visible(False)
        self.player = self.view.player
        over = Gtk.Overlay(child=self.nav)
        over.add_overlay(self.view)
        self.layers = Layers(over)
        self.toasts = Adw.ToastOverlay(child=self.layers)
        self.set_content(self.toasts)
        self.connect("close-request", self._on_close)
        if self.find_property("suspended"):  # GTK 4.12
            self.connect("notify::suspended", lambda *_: self.player.suspend(self.is_suspended()))
        self.connect("notify::is-active", self._back_in_front)
        keys = Gtk.EventControllerKey(propagation_phase=Gtk.PropagationPhase.CAPTURE)
        keys.connect("key-pressed", self._on_key)
        self.add_controller(keys)
        self.home.refresh()
        self.reload()

    # Library

    def reload(self):
        videos = GLib.get_user_special_dir(GLib.UserDirectory.DIRECTORY_VIDEOS)
        roots = [r for r in (videos, *self.store.folders) if r]
        self._scan = scan = object()

        def work():
            found = library.scan(roots)
            idle(lambda: self._scan is scan and self._scanned(found))  # a newer scan may have begun, after a rename for example
        threading.Thread(target=work, daemon=True).start()

    def _scanned(self, folders):
        self._scan = None
        folders = sorted(folders, key=lambda f: library.natural(os.path.basename(f[0])))
        if folders != self.folders:
            self.folders = folders
            page = self.nav.get_visible_page()
            if isinstance(page, (Home, FolderPage)):
                page.refresh()
        return False

    def _back_in_front(self, *_):
        """Files may have come or gone meanwhile; Android tells its app about them."""
        if self.is_active() and self.folders is not None and self._scan is None and (self.view.mini or not self.view.get_visible()):
            self.reload()

    def shown_folders(self):
        return [f for f in self.folders or () if f[0] not in self.store.hidden]

    def video(self, path):
        for folder, videos in self.folders or ():
            if folder == os.path.dirname(path):
                for v in videos:
                    if v.path == path:
                        return v
        try:
            s = None if is_remote(path) else os.stat(path)
        except OSError:
            s = None
        return Video(path, s.st_size, s.st_mtime) if s else Video(path)

    def _refresh_page(self):
        page = self.nav.get_visible_page()
        if isinstance(page, (Home, FolderPage, RemotePage)):
            page.refresh()

    def video_actions(self, video):
        w, store, queue = self, self.store, self.view.queue
        watched = store.watched(video.path)
        found = self.thumbs.get(video, lambda _: None)
        facts = [f"{found['width']}×{found['height']}" if found and found["width"] else None, file_size(video.size),
                 clock(found["duration"]) if found and found["duration"] else None, time.strftime("%x", time.localtime(video.modified))]

        def mark():
            store.mark(video.path, not watched, (found or {}).get("duration"))
            store.save()
            w._refresh_page()
        self.layers.sheet(video.name, " · ".join(filter(None, facts)) + "\n" + video.folder, [
            ("queue-play-next", "Play next", lambda: (queue.insert(0, video.path), w.toast("Plays after the current video"))),
            ("playlist-add", "Add to queue", lambda: (queue.append(video.path), w.toast(f"Added to the queue ({len(queue)})"))),
            ("visibility-off" if watched else "check", "Mark as not watched" if watched else "Mark as watched", mark),
            ("edit", "Rename", lambda: self._rename(video)),
            ("delete", "Delete", lambda: self._delete(video), True)])

    def _rename(self, video):
        stem, end = os.path.splitext(video.name)
        field = Gtk.Entry(text=stem, activates_default=True, margin_top=4, margin_bottom=4)

        def rename():
            new = os.path.join(video.folder, field.get_text().strip().replace("/", "") + end)
            if new == video.path or os.path.basename(new) == end:
                return
            if library.taken(new, video.path):
                self.toast("There is already a video with this name")
                return
            try:
                os.rename(video.path, new)
            except OSError as e:
                self.toast(f"Could not rename {video.name}: {e.strerror}")
                return
            library.subtitles_follow(video.path, new)
            self.store.renamed(video.path, new)
            self.view.renamed(video.path, new)
            self.store.save()
            self.toast(f"Renamed to {os.path.basename(new)}")
            self.reload()
        close = self.layers.dialog("Rename", field, [("Cancel", None), ("Rename", rename)])
        field.connect("activate", lambda *_: (close(), rename()))

    def _delete(self, video):
        def delete():
            try:
                os.remove(video.path)
            except OSError as e:
                self.toast(f"Could not delete {video.name}: {e.strerror}")
                return
            self.view.deleted(video.path)
            library.subtitles_follow(video.path, None)
            self.store.forget(video.path)
            self.store.save()
            self.toast(f"Deleted {video.name}")
            self.reload()
        self.layers.dialog("Delete video?", f"{video.name} is deleted from the phone, with its position and bookmarks.", [("Cancel", None), ("Delete", delete, "error")])

    # Player

    def play(self, path, **more):
        if not path:
            return
        if "://" not in path:
            path = os.path.abspath(path)
        self._asked = asked = object()
        if jellyfin.video(path) and "entry" not in more:  # from the history: it may have been watched further elsewhere
            # A slow server: another video may have been opened meanwhile.
            in_thread(lambda: jellyfin.refresh(path, self.store.sources), lambda *_: self._asked is asked and self.view.play(path, **more))
            return
        self.signed_in(path, lambda address: self._asked is asked and self.view.play(address, **more))

    def signed_in(self, address, then, cancelled=lambda: None):
        """[then] gets [address] with the password that belongs into it; it is asked for when it is not known."""
        if "://" not in address or "@" not in address:
            then(address)
            return

        def found(filled, _):
            if not passwords.lacks(filled or address):
                then(filled)
                return
            cancelled()
            _, user, _, server = passwords.parts(address)
            self.ask_password(user, server, lambda password: self.signed_in(passwords.given(address, password), then))
        in_thread(lambda: passwords.filled(address), found)

    def ask_password(self, user, server, then):
        field = password_field("Password")
        self.dialog("Sign in", box(V, label(f"The password of {user} on {server}", "body-m", "muted", wrap=True), field, spacing=12),
                    [("Cancel", None), ("Sign in", lambda: then(field.get_text()))])

    def player_shown(self, shown):
        """The whole screen on a phone, like Android; a desktop window stays as it is."""
        self.nav.set_can_target(not shown)
        if shown:
            surface = self.get_surface()
            monitor = surface and self.get_display().get_monitor_at_surface(surface)
            if monitor and min(monitor.get_geometry().width, monitor.get_geometry().height) <= 620:
                self.fullscreen()
        else:
            self.unfullscreen()
            self._refresh_page()

    def toggle_fullscreen(self):
        self.unfullscreen() if self.is_fullscreen() else self.fullscreen()

    def restore(self, store_data):
        """A backup takes the place of everything that is open."""
        self.store.restore(store_data)
        self.player.apply()
        self.folders = None
        self.nav.pop_to_page(self.home)
        self.home.refresh()
        self.reload()

    def _on_key(self, _, key, _code, _state):
        if isinstance(self.get_focus(), Gtk.Text) and key not in (Gdk.KEY_Escape, Gdk.KEY_Back):
            return False
        playing = self.view.get_visible() and not self.view.mini
        if key in (Gdk.KEY_Escape, Gdk.KEY_Back):
            if self.layers.close_top():
                return True
            if playing:
                self.view.back()
            elif isinstance(page := self.nav.get_visible_page(), Page) and (page.bar.searching or not page.is_home):
                page.go_back()
            else:
                return False
            return True
        return playing and self.view.key(key)

    def dialog(self, *args):
        return self.layers.dialog(*args)

    def toast(self, text):
        self.toasts.add_toast(Adw.Toast(title=GLib.markup_escape_text(text), timeout=3))

    @property
    def _busy(self):
        return self.downloads.busy or self.cast.status is not None or self.view.next_on is not None

    def _keep_awake(self):
        if self._busy and not self._awake:
            self._awake = self.get_application().inhibit(self, Gtk.ApplicationInhibitFlags.SUSPEND, "Saving or sending a video")
        elif not self._busy and self._awake:
            self.get_application().uninhibit(self._awake)
            self._awake = 0

    def _close_if_done(self):
        if not self._busy and not self.get_visible():
            self.close()

    def _cast_changed(self):
        self._keep_awake()
        panel = self.view.panel
        if panel and panel.kind == "tv" and not (self.view.steering and self.cast.status):
            self.view.refresh_panel()
        self._close_if_done()

    def _downloads_changed(self):
        self._keep_awake()
        page = self.nav.get_visible_page()
        if isinstance(page, NetworkPage):
            page.show_downloads()
        self._close_if_done()

    def _on_close(self, *_):
        if self._busy:  # goes on out of sight, and closes when it is done
            self.view.leave()
            self.set_visible(False)
            return True
        self.view.save_position(stopped=True)
        jellyfin.flush()
        self.view.close()
        self.store.save()
        self.player.shutdown()
        return False
