"""Runs the real window with a generated clip: play, seek, pause, decoder switch, next video, resume.

    xvfb-run -s "-screen 0 420x800x24" dbus-run-session python3 linux/tests/smoke.py [screenshot-dir]

Needs ffmpeg for the clips; with a directory it also saves screenshots (ImageMagick `import`)."""
import os
import subprocess
import sys
import tempfile
import time

shots = sys.argv[1] if len(sys.argv) > 1 else None
home = tempfile.mkdtemp()
os.environ.update(XDG_STATE_HOME=home + "/state", XDG_CONFIG_HOME=home + "/config", HOME=home)
videos = home + "/Videos"
os.makedirs(videos)
os.makedirs(home + "/config")
with open(home + "/config/user-dirs.dirs", "w") as f:
    f.write('XDG_VIDEOS_DIR="$HOME/Videos"\n')
with open(home + "/ep.srt", "w") as f:
    f.write("1\n00:00:00,000 --> 00:01:00,000\nSubtitle line\n")
for n in (2, 10):
    subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=s=640x360:r=24:d=60", "-f", "lavfi", "-i", "sine=d=60", "-i", home + "/ep.srt",
                    "-c:v", "libx264", "-preset", "ultrafast", "-c:a", "aac", "-shortest", f"{videos}/Ep {n}.mkv"], check=True)

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
from vibeplayer.__main__ import App, GLib  # noqa: E402

app = App()
app.register(None)
app.activate()
win = app.props.active_window
player = win.player
context = GLib.MainContext.default()


def wait(what, condition, seconds=15):
    end = time.monotonic() + seconds
    while not condition():
        if time.monotonic() > end:
            sys.exit(f"FAILED: {what}")
        while context.pending():
            context.iteration(False)
        time.sleep(0.01)
    print("ok:", what)


def pause_for(seconds):
    end = time.monotonic() + seconds
    wait(f"{seconds} s", lambda: time.monotonic() > end)


def shot(name):
    if shots:
        pause_for(0.7)
        subprocess.run(["import", "-window", "root", os.path.join(shots, name + ".png")], check=True)


wait("library shows the folder", lambda: getattr(win, "folders", None) and len(win.folders[0][1]) == 2)
shot("linux_library")
settings = win._settings()
shot("linux_settings")
settings.close()
first, second = win.folders[0][1]
win.play(first)
wait("plays", lambda: player.position > 1)
wait("a frame is drawn", lambda: (player.mpv.estimated_frame_number or 0) > 20)
shot("linux_player")
win._fill_menu(win.more)
win.more.popup()
shot("linux_menu")
win.more.popdown()
player.seek_to(30)
wait("seeks", lambda: 29 < player.position < 33)
player.set_software(True)
wait("software chosen", lambda: player.mpv.hwdec in ("no", ["no"]) and not player.in_hardware)
player.set_software(False)
at = player.position
wait("plays on after the switch", lambda: player.position > at + 1)
win._toggle_pause()
wait("pauses", lambda: player.mpv.pause)
win._play_neighbour(1)
wait("next video plays", lambda: player.path == second and 0.5 < player.position < 20 and not player.mpv.pause)
player.seek_to(58)
wait("reaches the end", lambda: player.ended, 20)
win.play(first)
wait("resumes where it stopped", lambda: player.path == first and 28 < player.position < 45)
win.nav.pop()
wait("back in the library", lambda: player.path is None)
shot("linux_library_after")
win.play(videos + "/missing.mkv")
pause_for(1)
win.play(first)
wait("plays after a file that does not exist", lambda: 28 < player.position < 50)
win.close()
print("smoke test passed")
