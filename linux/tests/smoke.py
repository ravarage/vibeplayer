"""Runs the real window with generated clips: library, settings, playing, gestures, panels, the next video, resuming.

    xvfb-run -s "-screen 0 393x873x24" dbus-run-session python3 linux/tests/smoke.py [screenshot-dir]

Needs ffmpeg for the clips; with a directory it also saves screenshots (ImageMagick `import`).
A second word, library or player, runs only that half."""
import http.server
import os
import shutil
import subprocess
import sys
import tempfile
import threading
import time

shots = sys.argv[1] if len(sys.argv) > 1 else None
half = sys.argv[2] if len(sys.argv) > 2 else None
home = tempfile.mkdtemp()
os.environ.update(XDG_STATE_HOME=home + "/state", XDG_CONFIG_HOME=home + "/config", XDG_CACHE_HOME=home + "/cache", HOME=home)
videos, movies = home + "/Videos/Anime", home + "/Videos/Movies"
for folder in (videos, movies, home + "/config"):
    os.makedirs(folder)
if half != "library":  # that half runs like a phone that has no special folders set up
    with open(home + "/config/user-dirs.dirs", "w") as f:
        f.write('XDG_VIDEOS_DIR="$HOME/Videos"\nXDG_PICTURES_DIR="$HOME/Pictures"\n')
with open(home + "/ep.srt", "w") as f:
    f.write("1\n00:00:00,000 --> 00:00:59,000\nSubtitle line\n")
with open(home + "/meta", "w") as f:
    f.write(";FFMETADATA1\n")
    for start, end, title in ((0, 10, "Opening"), (10, 40, "Part A"), (40, 60, "Part B")):
        f.write(f"[CHAPTER]\nTIMEBASE=1/1\nSTART={start}\nEND={end}\ntitle={title}\n")
for n, name in enumerate((f"{videos}/Ep 2", f"{videos}/Ep 10", f"{movies}/A Film")):
    subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", f"testsrc2=s=640x360:r=24:d=60,hue=h={n * 70}", "-f", "lavfi", "-i", "sine=d=60", "-i", home + "/ep.srt",
                    "-i", home + "/ep.srt", "-i", home + "/meta", "-map", "0:v", "-map", "1:a", "-map", "2:s", "-map", "3:s", "-map_metadata", "4", "-c:v", "libx264",
                    "-preset", "ultrafast", "-c:a", "aac", "-metadata:s:a:0", "language=jpn", "-metadata:s:s:0", "language=eng", "-metadata:s:s:0", "title=Full",
                    "-metadata:s:s:1", "language=ger", "-t", "60", name + ".mkv"], check=True)

# A clip that says it is interlaced, like a TV recording.
subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=s=720x576:r=50:d=20", "-vf", "interlace", "-c:v", "libx264", "-preset", "ultrafast",
                "-flags", "+ilme+ildct", home + "/tv.mkv"], check=True)

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
from vibeplayer.__main__ import App, GLib  # noqa: E402
from gi.repository import Gdk, Gtk  # noqa: E402
from vibeplayer import library, network, playerview, policy, store  # noqa: E402
from vibeplayer.network import NetworkPage, RemotePage, SourceDialog  # noqa: E402
from vibeplayer import player as vp_player  # noqa: E402
from vibeplayer.settings import PAGES, SUBTITLE_MODES, SettingsPage  # noqa: E402
from vibeplayer.thumb import Thumb  # noqa: E402
from vibeplayer.widgets import Slider  # noqa: E402
from vibeplayer.window import FolderPage  # noqa: E402

for key, known in (("shader", vp_player.SHADERS), ("sub_color", vp_player.SUB_COLORS), ("sub_outline", vp_player.SUB_OUTLINES), ("subtitle_mode", SUBTITLE_MODES)):
    assert set(store.CHOICES[key]) == set(known), key

app = App()
app.register(None)
Gtk.Settings.get_default().set_property("gtk-decoration-layout", "appmenu:")  # like a phone shell: no window buttons
app.activate()
win = app.props.active_window
view, player, store = win.view, win.player, win.store
player.mpv["ao"] = "null"  # test machines have no sound card
screen = win.get_display().get_monitors()[0].get_geometry()
win.remove_css_class("csd"), win.remove_css_class("solid-csd")  # the shadow around a window nobody manages
win.set_default_size(screen.width, screen.height)
context = GLib.MainContext.default()
errors = []
sys.excepthook = lambda kind, e, trace: (errors.append(e), sys.__excepthook__(kind, e, trace))


def wait(what, condition, seconds=15):
    end = time.monotonic() + seconds
    while not condition():
        if errors:
            sys.exit(f"FAILED: an error before: {what}")
        if time.monotonic() > end:
            sys.exit(f"FAILED: {what}")
        while context.pending():
            context.iteration(False)
        time.sleep(0.005)
    print("ok:", what)


def pause_for(seconds):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        while context.pending():
            context.iteration(False)
        time.sleep(0.005)


def late_sound():
    """A live channel whose sound track starts after its picture."""
    parts = []
    for i, sound in enumerate(([], ["-f", "lavfi", "-i", "sine=440"])):
        parts.append(f"{home}/live{i}.ts")
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=25", *sound, "-t", "9", "-c:v", "libx264", "-preset", "ultrafast", "-g", "25",
                        "-pix_fmt", "yuv420p", "-c:a", "aac", "-output_ts_offset", str(9 * i), "-mpegts_start_pid", "256", parts[-1]], check=True)
    playing = threading.Event()

    class Channel(http.server.BaseHTTPRequestHandler):
        def log_message(self, *_):
            pass

        def do_GET(self):
            self.send_response(200)
            self.send_header("Content-Type", "video/mp2t")
            self.end_headers()
            for part in parts:
                with open(part, "rb") as f:
                    self.wfile.write(f.read())
                self.wfile.flush()
                playing.wait(20)

    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Channel)
    server.daemon_threads = True
    threading.Thread(target=server.serve_forever, daemon=True).start()
    win.play(f"http://127.0.0.1:{server.server_port}/live.ts")
    kinds = lambda: [t["type"] for t in player.tracks]
    wait("a live channel starts with its picture alone", lambda: player.ready and player.position > 0.3 and kinds() == ["video"], 25)
    playing.set()
    wait("its sound is turned on when it comes", lambda: kinds() == ["video", "audio"] and player.selected("audio") == 1, 25)
    server.shutdown()


silent = {}


def spoken(screen):
    """Every button, field and slider on screen has words for a screen reader: a text inside or a name."""
    for kind in (Gtk.Button, Gtk.Switch, Gtk.CheckButton, Slider):
        for w in mapped(kind):
            if w.get_parent().__gtype__.name == "AdwToastWidget":
                continue  # libadwaita's own close button
            if not Gtk.test_accessible_has_property(w, Gtk.AccessibleProperty.LABEL) and not any(t.get_label() for t in mapped(Gtk.Label, w)):
                inside = [i.get_icon_name() for i in mapped(Gtk.Image, w)]
                silent.setdefault(f"{type(w).__name__} {w.get_css_classes()} {inside}", screen)


def shot(name, settle=0.6):
    if shots:
        pause_for(settle)
        spoken(name)
        subprocess.run(["import", "-window", "root", os.path.join(shots, f"linux_{name}.png")], check=True)


def mapped(kind, widget=None):
    """The widgets of this kind on the screen, the last one on top."""
    widget = widget or win
    found, child = [widget] if isinstance(widget, kind) and widget.get_mapped() else [], widget.get_first_child()
    while child:
        found += mapped(kind, child)
        child = child.get_next_sibling()
    return found


def password_fields():
    return [e for e in mapped(Gtk.Entry) if not e.get_visibility()]


def back_home():
    win.nav.pop_to_page(win.home)
    pause_for(0.4)


wait("library shows the folders", lambda: win.folders and [len(v) for _, v in win.folders] == [2, 1])
first, second = (v.path for v in library.sort(dict(win.folders)[videos], "NAME_ASC"))
store.set_position(first, 20, 60)

if half != "player":
    # Library
    win.home.refresh()
    wait("thumbnails are made", lambda: win.thumbs.get(win.video(first), lambda _: None), 30)
    shot("home_grid", 2)
    win.home._switch()
    shot("home_list")
    win.home._switch()
    win.home.bar.start_search()
    win.home.bar.field.set_text("ep")
    shot("search")
    win.home.go_back()
    win.nav.push(FolderPage(win, videos))
    shot("videos_list", 1)
    menu = win.nav.get_visible_page()._sort_menu()
    shot("sort")
    menu.popdown()
    pause_for(0.1)
    win.nav.get_visible_page()._switch()
    shot("videos_grid")
    win.nav.get_visible_page()._switch()
    win.is_active = lambda: True
    shown = win.nav.get_visible_page()._body.get_first_child()
    win._back_in_front()
    wait("looks for new files when it comes to the front, and keeps the list without any", lambda: win._scan is None and win.nav.get_visible_page()._body.get_first_child() is shown)
    added = videos + "/New one.mkv"
    os.link(second, added)
    win._back_in_front()
    wait("a file that came meanwhile is there", lambda: [v.name for v in win.nav.get_visible_page().videos()].count("New one.mkv") == 1 and [v.name for v in shown.videos].count("New one.mkv") == 1)
    os.remove(added)
    win._back_in_front()
    wait("and gone when it is", lambda: len(dict(win.folders)[videos]) == 2)
    many = [f"{videos}/Ep 3{n:02}.mkv" for n in range(40)]
    for path in many:
        os.link(second, path)
    win._back_in_front()
    page = win.nav.get_visible_page()
    wait("a long folder", lambda: len(page.shown.videos) == 42)
    pause_for(0.5)
    page.shown.get_vadjustment().set_value(900)
    pause_for(0.5)
    seen = mapped(Thumb, page.shown)[4].video.path
    store.mark(seen, True, 60)
    win.player_shown(False)
    pause_for(0.5)
    wait("closing a video stays at its place in the folder", lambda: abs(page.shown.get_vadjustment().get_value() - 900) < 2)
    wait("and shows that it was watched", lambda: [t.video.path for t in mapped(Thumb, page.shown) if t.tick.get_visible()] == [seen])
    page.bar.start_search()
    page.bar.field.set_text("Ep 3")
    wait("searched", lambda: len(page.shown.videos) == 40)
    os.rename(many[5], videos + "/Ep 3 other.mkv")
    win._back_in_front()
    wait("a renamed file has its new name among the results", lambda: "Ep 3 other.mkv" in [v.name for v in page.shown.videos] and len(page.shown.videos) == 40)
    page.bar.stop_search()
    for path in [*many, videos + "/Ep 3 other.mkv"]:
        if os.path.exists(path):
            os.remove(path)
    store.forget(seen)
    win._back_in_front()
    wait("the long folder is short again", lambda: len(page.shown.videos) == 2)
    del win.is_active
    win.video_actions(win.video(first))
    shot("actions")
    win.layers.close_top()
    back_home()

    # Settings
    win.nav.push(SettingsPage(win))
    shot("settings_start")
    for kind in PAGES:
        win.nav.push(SettingsPage(win, kind))
        shot(f"settings_{kind}")
        if kind == "subtitles":
            pause_for(0.3)
            size, finger = mapped(Slider)[0], Gtk.GestureDrag()
            now = size.value
            size._begin(finger, 5, 10)
            size._update(finger, 1, 40)
            size._end(finger, 1, 40)  # GTK reports the end of a refused drag too
            wait("a scroll that begins on a slider leaves it alone", lambda: size.value == now)
            size._begin(finger, 5, 10)
            size._end(finger, 0, 0)
            wait("a tap on a slider sets it", lambda: abs(size.value - size.low) < 0.01)
            size.set(now)
            size.emit("done", now)
        win.nav.pop()
    page = win.nav.get_visible_page()
    page.bar.start_search()
    page.bar.field.set_text("subtitle")
    shot("settings_search")
    back_home()

    # Network: a web folder served from here
    handler = type("Quiet", (http.server.SimpleHTTPRequestHandler,), {"log_message": lambda *_: None, "__init__": lambda self, *a: http.server.SimpleHTTPRequestHandler.__init__(
        self, *a, directory=videos)})
    server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    address = f"http://127.0.0.1:{server.server_port}/"
    store.sources.append({"type": "HTTP", "name": "Test folder", "host": address, "port": 0, "path": "", "user": ""})
    win.nav.push(NetworkPage(win))
    shot("network")
    page, discover = win.nav.get_visible_page(), network.net.discover
    network.net.discover = lambda: time.sleep(0.3) or [("A server", "http://192.168.1.9/d.xml")]
    page.link.set_text("https://half.typ")
    page._discover()
    wait("a half-typed link stays while media servers are looked for", lambda: page.servers and page.link.get_mapped() and page.link.get_text() == "https://half.typ")
    network.net.discover = discover
    win.nav.get_visible_page()._edit(None)
    shot("network_add")
    win.layers.close_top()
    for file in ("Ep 2.en.srt", "Ep 10.srt"):
        shutil.copy(home + "/ep.srt", os.path.join(videos, file))
    remote = RemotePage(win, store.sources[0])
    win.nav.push(remote)
    wait("a web folder is listed", lambda: [e.name for e in remote.entries] == ["Ep 2.en.srt", "Ep 2.mkv", "Ep 10.mkv", "Ep 10.srt"])
    shot("remote")
    remote._actions(remote.entries[1])
    shot("remote_actions")
    win.layers.close_top()
    assert [s.name for s in remote._subtitles_of(remote.entries[1])] == ["Ep 2.en.srt"]
    win.downloads.add(remote.entries[1], remote._subtitles_of(remote.entries[1]))
    copy = home + "/Videos/Vibe Player/Ep 2.mkv"
    wait("a network video is saved to the phone", lambda: not win.downloads.busy and os.path.getsize(copy) == os.path.getsize(videos + "/Ep 2.mkv"))
    win.nav.pop()
    pause_for(0.5)
    win.nav.get_visible_page().show_downloads()
    shot("network_saved")
    assert os.path.getsize(copy[:-4] + ".en.srt") == os.path.getsize(home + "/ep.srt")
    os.remove(copy)
    os.remove(copy[:-4] + ".en.srt")
    win.nav.push(remote)
    remote._enter(remote.entries[1])
    wait("a network video plays", lambda: player.path and player.path.startswith("http") and player.position > 0.5)
    wait("the next one of the network folder is known", lambda: (view.next_path() or "").endswith("Ep%2010.mkv"))
    wait("the subtitle file next to it is offered", lambda: [t["external-filename"] for t in player.tracks if t.get("external")] == [address + "Ep%202.en.srt"])
    view.leave()
    for file in ("Ep 2.en.srt", "Ep 10.srt"):
        os.remove(os.path.join(videos, file))
    wait("pictures are offered for a folder without any", lambda: remote.pictures.get_visible())
    remote._switch_frames()
    wait("a frame of a network video is its picture", lambda: win.thumbs.get(library.Video(remote.entries[1].play), lambda _: None))
    shot("remote_pictures")
    from vibeplayer import widgets
    said, name = {}, widgets.name
    widgets.name = network.name = lambda w, text: (said.__setitem__(w, text), name(w, text))[1]
    inside = RemotePage(win, remote.source, frames=True)
    assert said[inside.pictures] == "Hide pictures", "a folder opened with pictures on offers to hide them"
    inside._switch_frames()
    assert said[inside.pictures] == "Load pictures", "and to load them once they are hidden"
    widgets.name = network.name = name

    # An address with a user: the password is asked for, and written nowhere
    from vibeplayer import passwords
    win.nav.push(NetworkPage(win))
    win.nav.get_visible_page()._open(address.replace("//", "//me@"))
    wait("the password of the address is asked for", password_fields)
    shot("address_password")
    password_fields()[0].set_text("p@ss")
    mapped(Gtk.Button)[-1].emit("clicked")
    signed = win.nav.get_visible_page()
    wait("the folder is listed with it", lambda: [e.name for e in signed.entries] == ["Ep 2.mkv", "Ep 10.mkv"])
    assert "me:p%40ss@" in signed.entries[0].play and "p%40ss" not in str(store.dump()) and passwords.find(address[:-1], "me") == "p%40ss"
    store.links.clear()
    win.nav.pop()

    # Jellyfin
    from fake_jellyfin import FakeJellyfin
    from vibeplayer import jellyfin
    poster = home + "/poster.jpg"
    subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", "mandelbrot=s=240x360", "-frames:v", "1", poster], check=True)
    with open(videos + "/Ep 2.mkv", "rb") as clip, open(poster, "rb") as image:
        jf = FakeJellyfin(clip.read(), image.read(), seconds=60)
    source = {"type": "JELLYFIN", "name": "Living room", "host": jf.address, "port": 0, "path": "", "user": "me"}
    store.sources.append(source)
    page = RemotePage(win, source)
    win.nav.push(page)
    wait("the password is asked for", lambda: win.layers.close_top())
    passwords._known[jf.address, "me"] = "right"
    page.load()
    wait("libraries", lambda: [e.name for e in page.entries][2:] == ["Shows", "Films"])
    page._enter(page.entries[3])
    films = win.nav.get_visible_page()
    wait("films", lambda: len(films.entries) == 3)
    wait("posters", lambda: win.thumbs.get(library.Video(films.entries[0].picture), lambda _: None))
    shot("jellyfin_films")
    films._actions(films.entries[1])
    shot("jellyfin_actions")
    win.layers.close_top()
    page._enter(page.entries[0])
    resume = win.nav.get_visible_page()
    wait("started elsewhere", lambda: len(resume.entries) == 1)
    resume._enter(resume.entries[0])
    wait("it goes on where the other device stopped", lambda: player.path == resume.entries[0].play and player.position > 30)
    view.leave()
    wait("the server knows how far", lambda: any(b["PositionTicks"] > 300_000_000 for _, _, b in jf.said("/Sessions/Playing/Stopped")))
    refresh, answered = jellyfin.refresh, []
    jellyfin.refresh = lambda *_: (time.sleep(1.5), answered.append(True))
    win.play(resume.entries[0].play)
    win.play(first)
    wait("a slow server does not replace a newer video", lambda: answered and player.path == first and player.position > 0.3)
    pause_for(0.5)
    assert player.path == first, player.path
    jellyfin.refresh = refresh
    view.leave()
    store.forget(first)
    back_home()
    edit = SourceDialog(win, source, lambda: None)
    edit.fields["user"].set_text("you")
    edit._save()
    win.layers.close_top()
    wait("another user in a source: the old password is not kept", lambda: store.sources[-1]["user"] == "you" and (jf.address, "me") not in passwords._known)

if half != "library":
    # Player
    win.play(first)
    wait("resumes and plays", lambda: player.path == first and player.position > 21)
    wait("a frame is drawn", lambda: (player.mpv.estimated_frame_number or 0) > 20)
    wait("the preferred tracks are on", lambda: player.selected("sub") == 1 and player.selected("audio") == 1)
    shot("player")
    player.mpv.pause = True
    for kind in ("subtitles", "audio", "speed", "sync", "chapters", "bookmarks", "queue", "equalizer", "style", "more"):
        view.open_panel(kind)
        shot(f"panel_{kind}")
    view.open_panel("bookmarks")
    opened = player.position
    player.seek_to(opened + 5)
    wait("five seconds on", lambda: player.position > opened + 4)
    view.panel.head.get_first_child().emit("clicked")
    wait("a bookmark is where the video is now", lambda: any(at > opened + 3 for at in store.marks(first)))
    for at in list(store.marks(first)):
        store.toggle_bookmark(first, at)
    player.seek_to(opened)
    view.close_panel()
    player.mpv.pause = False
    # On a TV and back
    from fake_tv import FakeTv
    with FakeTv() as tv:
        view.tvs = [("Living room TV", tv.control)]
        view.open_panel("tv")
        shot("panel_tv")
        player.mpv.command("sub-add", home + "/ep.srt", "select")
        wait("a subtitle file is on", lambda: player.subtitle_file == home + "/ep.srt")
        view.play_on_tv(*view.tvs[0])
        wait("the TV plays from the same place", lambda: win.cast.status and win.cast.status.started and win.cast.status.position > 22)
        wait("the TV got the whole file", lambda: len(tv.fetched) == os.path.getsize(first))
        wait("the subtitle file went along", lambda: "/video.srt" in tv.metadata)
        player.mpv.command("sub-remove")
        shot("panel_tv_playing")
        win.cast.seek_to(5)
        wait("the TV obeys", lambda: tv.calls[-1] == "seek 0:00:05" and player.paused)
        win.cast.stop()
        wait("it goes on here where the TV was", lambda: win.cast.status is None and 4 < player.position < 15)
    # The next episode follows on the TV, not after a stop in the middle
    with FakeTv(seconds=60) as tv:
        here = player.path
        view.play_on_tv("Living room TV", tv.control)
        wait("the TV plays again", lambda: win.cast.status and win.cast.status.started)
        tv.state = "STOPPED"
        wait("stopped with the TV's remote: nothing follows", lambda: win.cast.status is None and view.next_on is None and player.path == here)
        view.play_on_tv("Living room TV", tv.control)
        wait("the TV plays once more", lambda: win.cast.status and win.cast.status.started)
        win.cast.seek_to(57)
        wait("the next episode follows on the TV", lambda: player.path != here and win.cast.status and win.cast.status.started and win.cast.status.video.path == player.path, 40)
        wait("this app only shows it", lambda: player.mpv.pause)
        wait("the episode before is watched", lambda: win.store.file(here)["position"] > 50)
        win.cast.stop()
        wait("the TV is done", lambda: win.cast.status is None)
        win.play(here, playlist=view.playlist)
        wait("back at the first episode", lambda: player.path == here and player.duration)
    view.close_panel()
    player.mpv.pause = False
    view.load_subtitle(home + "/ep.srt")
    wait("a subtitle file picked by hand is on", lambda: player.subtitle_file == home + "/ep.srt")
    for path in (second, first):
        win.play(path, playlist=view.playlist)
        wait(f"open: {os.path.basename(path)}", lambda: player.path == path and player.duration and player.selected("video"))
    wait("the subtitle file came back with its video", lambda: player.subtitle_file == home + "/ep.srt")
    view.choose_subtitle(2)
    wait("the other subtitle is on", lambda: player.selected("sub") == 2)
    player.seek_to(30)
    wait("seeks", lambda: 29 < player.position < 33)
    view.show_controls(False)
    width = view.size[0]
    for _ in range(2):
        view.fingers.tapped(None, 2, width - 20, 200)
    wait("double tap skips and adds up", lambda: "20" in view.sides["right"][1].get_label() and 49 < player.position < 54)
    player.seek_to(20)
    wait("seeks back", lambda: 19 < player.position < 23)
    wait("the lock screen knows the length", lambda: view.lock_screen._value("Metadata").unpack()["mpris:length"] > 0 and view.lock_screen._value("CanSeek").get_boolean())
    store["headset_skips"] = True
    view.lock_screen._step(1)
    wait("earbuds skip in the video when asked to", lambda: player.path == first and 29 < player.position < 33)
    store["headset_skips"] = False
    told, tell = [], view.lock_screen.seeked
    view.lock_screen.seeked = lambda: (told.append(player.position), tell())
    view.key(Gdk.KEY_Right)
    wait("the lock screen hears where a jump went", lambda: told and abs(told[-1] - 40) < 3)
    view.lock_screen.seeked = tell
    player.seek_to(20)
    wait("and back", lambda: 19 < player.position < 23)
    view.fingers.held(type("G", (), {"set_state": lambda *_: None}), width - 20, 300)
    wait("holding plays faster", lambda: player.speed == store["hold_speed"])
    view.fingers.released()
    wait("letting go plays at the old speed", lambda: player.speed == 1.0 and view.fingers.normal_speed is None)
    player.mpv.pause = True
    player.cycle_ab()
    if player.ab[0] is None or player.mpv["ab-loop-a"] not in ("no", False):
        raise SystemExit(f"FAILED: with A alone mpv repeats already: {player.ab}, {player.mpv['ab-loop-a']}")
    at = player.ab[0]
    player.seek_to(at - 5)
    wait("before A", lambda: abs(player.position - at + 5) < 1)
    player.cycle_ab()
    wait("B before A changes places with it", lambda: 0 < player.mpv["ab-loop-a"] < player.mpv["ab-loop-b"] and player.ab[1] == at)
    player.loop(True)
    wait("the video repeats", lambda: player.looping)
    view.set_sleep("end")
    wait("the sleep timer at the end needs an end", lambda: not player.looping and player.ab == (None, None) and player.mpv["ab-loop-b"] in ("no", False))
    view.set_sleep(None)
    player.mpv.pause = False
    view.set_speed(1.5)
    view.fingers.held(type("G", (), {"set_state": lambda *_: None}), width - 20, 300)
    view.fingers.drag = {"x": width - 100, "y": 250, "kind": "seek", "target": 30}
    view.osd.set_visible(True)
    seek_finger, sought, seek_to = Gtk.GestureDrag(), [], player.seek_to
    view.seek._begin(seek_finger, 10, 5)
    held = player.path
    win.play(held)
    kept, told = dict(store.file(held)), type(player).duration
    type(player).duration = property(lambda _: 4242.0)  # what mpv tells for a moment: still the video before
    view.save_position()
    type(player).duration = told
    if player.ready or store.file(held) != kept:
        raise SystemExit(f"FAILED: the new video got the place of the one before: {store.file(held)}")
    wait("another video starts under the finger", lambda: player.path == held and player.duration and view.fingers.normal_speed is None and not view.osd.get_visible())
    player.seek_to = lambda *a, **k: sought.append(a)
    view.seek._update(seek_finger, 40, 0)
    view.seek._end(seek_finger, 40, 0)
    player.seek_to = seek_to
    if sought or view.seek.dragging or view.scrub_label.get_opacity():
        raise SystemExit(f"FAILED: a finger on the seek bar moved the new video: {sought}")
    player.mpv.speed = 1.25
    view.fingers.released()
    pause_for(0.1)
    if player.speed != 1.25:
        raise SystemExit(f"FAILED: letting go set the speed of the new video to {player.speed}")
    view.set_speed(1.0)
    fingers = type("G", (), {"set_state": lambda *_: None, "get_bounding_box_center": lambda *_: (True, view.size[0] * 0.75, view.size[1] / 2)})()
    before = player.mpv.volume
    for x, y, moved in ((width - 100, 5, False), (width - 100, 250, True)):  # from the edge: the system's own swipe
        view.fingers.drag = {"x": x, "y": y, "kind": None}
        view.fingers.dragged(fingers, 0, 60)
        view.fingers.drag_ended()
        if (player.mpv.volume != before) != moved:
            raise SystemExit(f"FAILED: a swipe from {x},{y} set the volume to {player.mpv.volume}")
    player.mpv.volume = before
    print("ok a swipe from the edge changes nothing")
    view.fingers.zoom = (*player.zoom, fingers.get_bounding_box_center()[1:])
    view.fingers.zoomed(fingers, 2)
    wait("a pinch enlarges what is between the fingers", lambda: player.zoom[0] == 1 and -0.26 < player.zoom[1] < -0.05 and view.zoom_button.get_visible())
    view.reset_zoom()
    view.set("night_mode", True)
    view.set("eq_on", True)
    wait("the equalizer and night mode are heard", lambda: player.mpv.af)
    view.set("sub_encoding", "windows-1256")
    view.set("sub_encoding", "")
    view.set("night_mode", False)
    view.set("eq_on", False)
    view.toggle_quality()
    view.set("shader", "SNAPDRAGON_GSR")
    wait("a shader runs in Quality mode", lambda: player.mpv.glsl_shaders)
    at = player.position
    wait("plays on with it", lambda: player.position > at + 0.5)
    view.toggle_quality()
    wait("no shader in Efficient mode", lambda: not player.mpv.glsl_shaders)
    view.choose_decoder(policy.SOFTWARE)
    wait("software chosen", lambda: player.mpv.hwdec in ("no", ["no"]) and not player.in_hardware)
    view.choose_decoder(policy.COPY)
    wait("copying chosen", lambda: player.way == policy.COPY and "copy" in str(player.mpv.hwdec) and "auto-safe" not in str(player.mpv.hwdec))
    view.choose_decoder(policy.HARDWARE)
    at = player.position
    wait("plays on after the switch", lambda: player.position > at + 1)
    path, at = player.path, player.position
    view.play("/nonexistent/film.mkv")
    wait("says that a video cannot be played", lambda: view.failure.get_visible() and "file is gone" in view.failure.get_label() and not view.ring.get_visible())
    shot("failed")
    view.play(path, start=at)
    wait("the next video plays without the message", lambda: player.position > at + 0.5 and not view.failure.get_visible() and not player.waiting)
    held, app = set(), view.window.get_application()  # there is no session manager here to ask
    app.inhibit, app.uninhibit = lambda *_: held.add(7) or 7, held.remove

    def awake():
        return bool(held)
    view._changed()
    wait("the screen is kept on", lambda: awake() and "awake" not in view._timers)
    playerview.SCREEN_ON_WHILE_PAUSED_MS = 600
    view.toggle_pause()
    wait("a pause keeps it on for a while", lambda: awake() and "awake" in view._timers)
    wait("then the screen may go off", lambda: not awake())
    view.toggle_pause()
    wait("and stays on again while playing", awake)
    player.guard.careful = True
    view.play(path, start=at)
    wait("after a crash a video starts in software and changes to hardware", lambda: player.position > at + 0.5 and player.way == "hw" and player.guard._starting)
    wait("the note goes when the decoder runs", lambda: not player.guard._starting)
    player.guard.careful = False
    view.set_locked(True)
    shot("locked")
    view.set_locked(False)
    view.shrink()
    shot("mini")
    at = player.position
    wait("plays on in the mini player", lambda: player.position > at + 0.5)
    here, there = player.path, os.path.join(os.path.dirname(player.path), "Other name.mkv")

    def rename(old, new):
        win._rename(win.video(old))
        pause_for(0.3)
        field = mapped(Gtk.Entry)[-1]
        field.set_text(os.path.splitext(os.path.basename(new))[0])
        field.emit("activate")
        pause_for(0.3)
        view.save_position()
    rename(here, there)
    wait("a renamed video keeps its position while it plays", lambda: player.path == there and store.file(there).get("position", 0) > 0 and here not in store.files)
    rename(there, here)
    wait("and gets its old name back", lambda: player.path == here and os.path.exists(here) and there not in store.files)
    shutil.copy(here, there)
    win.reload()
    win.play(there)
    wait("a copy plays", lambda: player.path == there and player.position > 1)
    view.shrink()
    view.save_position()
    win._delete(win.video(there))
    pause_for(0.3)
    next(b for b in mapped(Gtk.Button) if any(w.get_text() == "Delete" for w in mapped(Gtk.Label, b))).emit("clicked")
    wait("a deleted video stops in the mini player", lambda: player.path is None and not os.path.exists(there))
    pause_for(0.5)
    assert there not in store.files, "its history stays deleted"
    win.play(here)
    wait("the first one again", lambda: player.path == here and player.position > 0.3)
    view.shrink()
    view.lock_screen.view.go(1)
    wait("the next video asked for from the lock screen plays small too", lambda: player.path == second and player.position > 0.3 and view.mini and not view.controls)
    view.go(-1)
    wait("and the one before", lambda: player.path == here and player.position > 0.3 and view.mini)
    view.expand()
    view.toggle_pause()
    wait("pauses", lambda: player.mpv.pause)
    shot("paused")
    view.toggle_pause()
    player.seek_to(2)
    wait("the skip button shows in an opening", view.skip_button.get_visible)
    view._skip_chapter()
    wait("skips the opening", lambda: 9.9 < player.position < 13)
    player.seek_to(57)
    wait("offers the next video at the end", lambda: view.next_card.get_visible(), 20)
    shot("up_next")
    view.sleep = time.monotonic()
    wait("the sleep timer also stops the countdown", lambda: view.sleep is None and view._next is None and player.mpv.pause)
    player.seek_to(57)
    player.mpv.pause = False
    wait("and once more", lambda: view.next_card.get_visible(), 20)
    player.mpv.video_zoom = 1
    view.shrink()
    small = view.next_card.get_visible() or view.zoom_button.get_visible()
    view.expand()
    wait("made large again it shows what is next and the zoom", lambda: not small and view.next_card.get_visible() and view.zoom_button.get_visible())
    view.reset_zoom()
    player.seek_by(-6)
    wait("a key that goes back stops the countdown", lambda: view._next is None and not view.next_card.get_visible())
    view._skippable = "ending"
    wait("the countdown comes again after going back", lambda: view.next_card.get_visible(), 20)
    player.suspend(True)
    wait("the next one waits while the window is hidden", lambda: player.path == second and player.duration and player.mpv.pause, 20)
    assert view._skippable != "ending", "the last video's skip button"
    player.suspend(False)
    view.toggle_pause()
    wait("and plays when asked to", lambda: player.path == second and 0.3 < player.position < 20, 20)
    view.queue += [videos + "/deleted.mkv", movies + "/Old name.mkv"]
    view.renamed(movies + "/Old name.mkv", movies + "/A Film.mkv")
    view.go(1)
    wait("the queue comes before the folder, without files that are gone", lambda: player.path.endswith("A Film.mkv") and player.position > 0.3 and not view.queue)
    view.leave()
    wait("back in the library", lambda: player.path is None and not view.get_visible())
    shot("home_after")
    wait("a finished video is watched", lambda: store.watched(first))
    fps = lambda: player.mpv.estimated_vf_fps or 0
    store["background_audio"] = True
    player.suspend(True)
    player.suspend(False)
    store["background_audio"] = False
    win.play(home + "/tv.mkv")
    wait("an interlaced video is deinterlaced by itself", lambda: player.path.endswith("tv.mkv") and 45 < fps() < 55)
    store["background_audio"] = True
    player.suspend(True)
    wait("a video without sound waits while the window is hidden", lambda: player.mpv.pause)
    pause_for(0.5)
    assert not player.ended and player.path.endswith("tv.mkv"), "hidden without sound is not the end"
    player.suspend(False)
    win.play(first)
    wait("one with sound goes on", lambda: player.path == first and player.position > 0.5)
    player.suspend(True)
    player.open(home + "/tv.mkv")
    wait("opened out of sight there is nothing to play", lambda: player.failure)
    player.suspend(False)
    wait("but it plays when the window comes back", lambda: not player.failure and player.path.endswith("tv.mkv") and player.position > 0.3)
    store["background_audio"] = False
    late_sound()
    win.play(first)
    wait("others are left alone", lambda: player.path == first and player.position > 0.5 and 20 < fps() < 28)
    player.set_deinterlace(True)
    wait("deinterlacing by hand", lambda: fps() > 40)
    store.choose(first, deinterlace=True)
    win.play(second)
    wait("not for another file", lambda: player.path == second and player.position > 0.5 and 20 < fps() < 28)
    win.play(first)
    wait("remembered for this file", lambda: player.path == first and player.deinterlace and fps() > 40)
    store.choose(first, deinterlace=None)
    player.set_deinterlace(False)
    wait("and off again", lambda: 20 < fps() < 28)
    view.key(Gdk.KEY_c)
    pictures = home + "/Pictures/Vibe Player"
    wait("saves a frame", lambda: os.path.isdir(pictures) and [f for f in os.listdir(pictures) if f.startswith("Ep 2 00-00-") and f.endswith(".avif") and os.path.getsize(f"{pictures}/{f}") > 1000])
    shots and subprocess.run(["cp", "-r", pictures, shots])
    store["frames_png"] = True
    view.save_frame()
    wait("or as PNG", lambda: any(f.endswith(".png") for f in os.listdir(pictures)))
    store["frames_png"] = False
    before = player.mpv.volume
    view.key(Gdk.KEY_Down)
    view.key(Gdk.KEY_bracketright)
    wait("keys change volume and speed", lambda: player.mpv.volume == before - 5 and player.mpv.speed == 1.25)
    chosen = player.selected("sub"), player.selected("audio")
    round_trip = []
    for _ in range(sum(t["type"] == "sub" for t in player.tracks) + 1):
        view.key(Gdk.KEY_v)
        pause_for(0.2)
        round_trip.append(player.selected("sub"))
    print("subtitles with v:", chosen[0], round_trip)
    wait("v goes through the subtitles and off", lambda: player.selected("sub") == chosen[0] and "no" in round_trip and len(set(round_trip)) == len(round_trip))
    view.key(Gdk.KEY_question)
    wait("? lists the keys", lambda: view.panel and view.panel.kind == "keys")
    shot("keys")
    view.key(Gdk.KEY_question)
    wait("and puts the list away", lambda: view.panel is None)
    view.key(Gdk.KEY_b)
    wait("b goes to an audio track", lambda: player.selected("audio") != "no")
    view.choose_audio(chosen[1])
    view.key(Gdk.KEY_bracketleft)
    player.seek_to(0)
    wait("at the start", lambda: player.chapter == 0)
    view.key(Gdk.KEY_Page_Down)
    # mpv names the new chapter at once; a seek before it got there would leave it without one.
    wait("a key goes to the next chapter", lambda: player.chapter == 1 and player.position > 10.2)
    player.seek_to(player.chapters[-1]["time"] + 0.5)
    wait("in the last chapter", lambda: player.chapter == len(player.chapters) - 1)
    view.key(Gdk.KEY_Page_Down)
    pause_for(0.5)
    wait("and stays in the last one", lambda: player.path == first and player.chapter == len(player.chapters) - 1)
    win.play(videos + "/missing.mkv")
    pause_for(1)
    win.play(first)
    wait("plays after a file that does not exist", lambda: player.path == first and player.position > 0.3)

backup = store.dump()
win.restore(backup)
wait("a backup restores", lambda: store.dump() == backup and win.folders)
win.close()
pause_for(0.3)
if silent:
    sys.exit("FAILED: a screen reader has no words for " + "; ".join(f"{k} on {v}" for k, v in silent.items()))
if errors:
    sys.exit("FAILED: errors were printed above")
print("smoke test passed")
