"""Pictures, lengths and sizes of videos. A helper process (this file) does the decoding: a broken file can only take the helper down."""
import hashlib
import json
import os
import subprocess
import sys
import threading
import urllib.request

WIDTH = 480
KEEP = 3000
IDLE_S = 20
TOO_LONG_S = 60                # a file that hangs the helper must not keep the others waiting
PLACES = (10, 25, 50, 75)      # percent of the video; the first one that is not dark
USABLE = 7                     # points of `detail`


def cache_folder():
    return os.path.join(os.environ.get("XDG_CACHE_HOME") or os.path.expanduser("~/.cache"), "vibeplayer", "thumbs")


def without_scripts(mpv):
    """Options for a new `mpv.MPV`: its built-in scripts (menus, console, statistics page) take a thread and an interpreter each, and are for its own window."""
    names = ["scripts", "stats_overlay", "auto_profiles", "osd_console"]
    if mpv._mpv_client_api_version() >= (2, 6):  # mpv 0.42; those before have fewer
        names = names[:3] + ["console", "select", "positioning", "commands", "context_menu"]
    return {"ytdl": False, **{"load_" + name: "no" for name in names}}


def is_remote(path):
    return "://" in path or "/gvfs/" in path


class Thumbs:
    """`get` answers from memory or calls back on the main thread later: the last one asked for comes first, as it is on screen."""

    def __init__(self, idle, load, folder=None):
        self.folder = folder or cache_folder()
        self._idle = idle          # runs a function on the main thread
        self._load = load          # picture file -> what the window shows
        self._known = {}
        self._wanted = {}          # key -> (video, callbacks), the newest last
        self._wake = threading.Condition()
        self._paused = False
        self._helper = None
        threading.Thread(target=self._run, daemon=True).start()

    @staticmethod
    def key(video):
        return hashlib.sha1(f"{video.path}|{video.size}|{int(video.modified)}".encode("utf-8", "surrogateescape")).hexdigest()

    def get(self, video, done):
        """{"picture", "duration", "width", "height"} or None; then [done] gets it."""
        key = self.key(video)
        if key in self._known:
            return self._known[key]
        with self._wake:
            callbacks = self._wanted.pop(key, (video, []))[1]
            self._wanted[key] = (video, callbacks + [done])
            self._wake.notify()
        return None

    def pause(self, paused):
        """While a video plays every bit of the processor is for it."""
        with self._wake:
            self._paused = paused
            self._wake.notify()

    def _run(self):
        self._prune()
        while True:
            with self._wake:
                while not self._wanted or self._paused:
                    if not self._wake.wait(IDLE_S):
                        self._stop_helper()
                key, (video, callbacks) = self._wanted.popitem()
            info = self._read(key) or self._make(key, video)
            picture = os.path.join(self.folder, key + ".jpg")
            try:
                info["picture"] = self._load(picture) if os.path.exists(picture) else None
            except Exception as e:  # a damaged picture file: show the plain icon
                print(f"thumbnail {picture}: {e}")
                info["picture"] = None
            self._idle(self._deliver, key, info, callbacks, bool(info["picture"]) or not is_remote(video.path))

    def _deliver(self, key, info, callbacks, keep=True):
        if keep:
            self._known[key] = info
        if len(self._known) > 400:
            self._known.pop(next(iter(self._known)))
        for done in callbacks:
            done(info)
        return False

    def _read(self, key):
        try:
            with open(os.path.join(self.folder, key + ".json"), encoding="utf-8") as f:
                info = json.load(f)
        except (OSError, ValueError):
            return None
        return info if isinstance(info, dict) and {"duration", "width", "height"} <= info.keys() else None

    def _make(self, key, video):
        info = {"duration": 0, "width": 0, "height": 0}
        try:
            os.makedirs(self.folder, exist_ok=True)
        except OSError as e:  # a full or read-only disk: no pictures, and tried again for the next one
            print("thumbnails:", e)
            return info
        if "/Images/Primary?" in video.path:
            self._fetch(video.path, os.path.join(self.folder, key + ".jpg"))
            return info
        try:
            if self._helper is None or self._helper.poll() is not None:
                self._helper = subprocess.Popen([sys.executable, os.path.abspath(__file__)], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
            limit = threading.Timer(TOO_LONG_S, self._helper.kill)
            limit.start()
            try:
                self._helper.stdin.write(json.dumps([video.path, os.path.join(self.folder, key + ".jpg")]) + "\n")
                self._helper.stdin.flush()
                info = json.loads(self._helper.stdout.readline())
            finally:
                limit.cancel()
        except (OSError, ValueError):  # it died on this file: remembered as one without a picture
            self._stop_helper()
        if not info["width"] and is_remote(video.path):
            return info          # the server may only be away: tried again next time
        try:
            with open(os.path.join(self.folder, key + ".json"), "w", encoding="utf-8") as f:
                json.dump(info, f)
        except OSError:
            pass
        return info

    @staticmethod
    def _fetch(address, target):
        """A poster, which is a picture already."""
        try:
            with urllib.request.urlopen(address, timeout=15) as reply:
                data = reply.read(4 << 20)
            with open(target + ".part", "wb") as f:
                f.write(data)
            os.replace(target + ".part", target)
        except (OSError, ValueError) as e:
            print("poster:", e)

    def _stop_helper(self):
        if self._helper:
            self._helper.kill()
            self._helper.wait()
            self._helper = None

    def _prune(self):
        try:
            files = sorted((e.stat().st_mtime, e.path) for e in os.scandir(self.folder))
        except OSError:
            return
        for _, path in files[:max(0, len(files) - 2 * KEEP)]:
            try:
                os.remove(path)
            except OSError:
                pass


def detail(width, height, stride, data):
    """How many of 16 x 9 points are not black (thumbnailDetail in Android); [data] has 4 bytes for a pixel, blue first."""
    seen = 0
    for row in range(9):
        for column in range(16):
            at = (2 * row + 1) * height // 18 * stride + (2 * column + 1) * width // 32 * 4
            blue, green, red = data[at:at + 3]
            seen += (red * 299 + green * 587 + blue * 114) // 1000 > 18
    return seen


def helper():
    import locale
    import mpv
    locale.setlocale(locale.LC_NUMERIC, "C")
    os.nice(10)
    changed = threading.Event()
    state = {}
    m = mpv.MPV(vo="null", ao="null", aid="no", sid="no", hwdec="no", pause=True, start=f"{PLACES[0]}%", keep_open="yes", **without_scripts(mpv),
                vf="lavfi=[scale=%d:-2]" % WIDTH, vd_lavc_threads=2, vd_lavc_skiploopfilter="all", audio_display="no", screenshot_format="jpg",
                screenshot_jpeg_quality=80, cover_art_auto="no", sub_auto="no", audio_file_auto="no")
    m.event_callback("playback-restart")(lambda _: (state.update(ok=True), changed.set()))
    m.event_callback("end-file")(lambda _: changed.set())
    for line in sys.stdin:
        path, picture = json.loads(line)
        info = {"duration": 0, "width": 0, "height": 0}
        m.command("stop")
        while changed.wait(0.05):
            changed.clear()
        state.clear()
        m.command("loadfile", path)  # see player.py
        changed.wait(15)
        track = next((t for t in m.track_list or [] if t.get("type") == "video"), None)
        if state.get("ok") and track:
            info = {"duration": m.duration or 0, "width": track.get("demux-w") or 0, "height": track.get("demux-h") or 0}
            best = 0
            for percent in PLACES:
                if percent != PLACES[0]:  # black there: a fade, or a film that begins in the dark
                    changed.clear()
                    m.command("seek", percent, "absolute-percent+keyframes")
                    if not info["duration"] or not changed.wait(5):
                        break
                try:
                    raw = m.command("screenshot-raw", "video")
                    found = detail(raw["w"], raw["h"], raw["stride"], raw["data"])
                    if found > best or percent == PLACES[0]:
                        m.command("screenshot-to-file", picture, "video")
                        best = found
                except Exception as e:
                    print(f"no picture of {os.path.basename(path)}: {e}", file=sys.stderr)
                    break
                if best >= USABLE:
                    break
        print(json.dumps(info), flush=True)


if __name__ == "__main__":
    helper()
