"""Settings, history and measurements in one JSON file under $XDG_STATE_HOME."""
import json
import math
import os
import shutil
import tempfile
import time

from . import hardware, library, policy, sound
from .net import tidied
from .passwords import without
from .policy import Sample

MAX_FILES = 1000
WATCHED = 0.95
OLD_S = 86400
# Same names, choices and defaults as the Android app (AppSettings.kt).
DEFAULTS = {
    "quality": False, "background_audio": False, "auto_next": True, "countdown": 5, "auto_skip": False,
    "gestures": True, "skip_seconds": 10, "headset_skips": False, "hold_speed": 2.0, "show_remaining": False,
    "audio_languages": ["en"], "night_mode": False, "volume_max": 100, "eq_on": False, "eq_gains": sound.FLAT,
    "subtitle_languages": ["en"], "subtitle_mode": "FORCED_ONLY", "sub_scale": 1.0, "sub_pos": 100, "sub_color": "WHITE", "sub_outline": "NORMAL",
    "sub_box": False, "sub_bold": False, "sub_ass": False, "sub_folders": [], "sub_encoding": "", "sub_second": "",
    "shader": "NONE", "deband": False, "frames_png": False, "brightness": 0, "contrast": 0, "saturation": 0, "gamma": 0,
    "grid_home": True, "grid_folder": False, "sort": "DATE_DESC",
}

# The names a setting can have; another one, from a newer version or a changed file, is the default as on Android.
CHOICES = {
    "subtitle_mode": ("FORCED_ONLY", "FULL", "OFF"), "sub_color": ("WHITE", "YELLOW", "CYAN", "GREEN"), "sub_outline": ("NONE", "THIN", "NORMAL", "THICK"),
    "shader": ("NONE", "ANIME4K_A", "ANIME4K_B", "ANIME4K_C", "SNAPDRAGON_GSR", "FSRCNNX", "RAVU"), "sort": tuple(library.SORTS),
}


def state_path():
    base = os.environ.get("XDG_STATE_HOME") or os.path.expanduser("~/.local/state")
    return os.path.join(base, "vibeplayer", "state.json")


def _is(value, kind):
    return value if isinstance(value, kind) else kind()


def _texts(value):
    return [t for t in _is(value, list) if isinstance(t, str)]


def _number(value):
    return isinstance(value, (int, float)) and math.isfinite(value)


class Store:
    def __init__(self, path=None):
        self.path = path or state_path()
        self.load({})
        try:
            self._read(self.path)
        except FileNotFoundError:
            pass
        except (OSError, ValueError):
            # Keep the unreadable file for a look instead of writing over it, and go on from the copy of an earlier day.
            try:
                os.replace(self.path, self.path + ".bad")
            except OSError:
                pass
            try:
                self._read(self.path + ".old")
            except (OSError, ValueError):
                pass

    def _read(self, path):
        with open(path, encoding="utf-8") as f:
            self.load(_is(json.load(f), dict))

    def load(self, data):
        saved = _is(data.get("settings"), dict)
        self.settings = {k: saved[k] if type(saved.get(k)) is type(v) or isinstance(v, float) and isinstance(saved.get(k), int) else
                         (list(v) if isinstance(v, list) else v) for k, v in DEFAULTS.items()}
        for k, names in CHOICES.items():
            if self.settings[k] not in names:
                self.settings[k] = DEFAULTS[k]
        for k in ("audio_languages", "subtitle_languages", "sub_folders"):
            self.settings[k] = _texts(self.settings[k])
        if len(self.settings["eq_gains"]) != len(sound.BANDS) or not all(map(_number, self.settings["eq_gains"])):
            self.settings["eq_gains"] = list(sound.FLAT)
        # path -> {"position", "duration", "at", and what was chosen for this file}; the oldest first.
        # Passwords in addresses are not written here (passwords.py); older files may have some.
        self.files = {without(k): v for k, v in _is(data.get("files"), dict).items() if isinstance(v, dict) and all(_number(v.get(t, 0)) for t in ("position", "duration"))}
        self.shows = {k: v for k, v in _is(data.get("shows"), dict).items() if isinstance(v, dict)}  # folder -> its tracks, speed and skipping
        self.bookmarks = {without(k): [t for t in v if _number(t)] for k, v in _is(data.get("bookmarks"), dict).items() if isinstance(v, list)}  # path -> [seconds]
        self.hidden = _texts(data.get("hidden"))
        self.links = _texts(data.get("links"))
        self.sources = [tidied(s) for s in _is(data.get("sources"), list) if isinstance(s, dict) and all(isinstance(s.get(k), str) for k in ("type", "name", "host"))]
        self.software = set(_texts(data.get("software")))   # codecs always decoded in software
        self.copied = set(_texts(data.get("copied")))       # codecs decoded in hardware by the copying way
        self.folders = _texts(data.get("folders"))
        self.samples = {k: Sample(int(v[0]), int(v[1])) for k, v in _is(data.get("samples"), dict).items()
                        if isinstance(v, list) and len(v) == 2 and all(map(_number, v))}

    def dump(self):
        return {"version": 1, "settings": self.settings, "files": self.files, "shows": self.shows, "bookmarks": self.bookmarks, "hidden": self.hidden,
                "links": [without(a) for a in self.links], "sources": [{**s, "host": without(s.get("host") or "")} for s in self.sources],
                "software": sorted(self.software), "copied": sorted(self.copied), "folders": self.folders,
                "samples": {k: [s.frames, s.drops] for k, s in self.samples.items()}}

    def decoder_for(self, codec):
        """For the old formats COPY is the choice of the hardware, as in the Android app."""
        if codec in hardware.OLD:
            return policy.COPY if codec in self.copied else policy.SOFTWARE
        return policy.SOFTWARE if codec in self.software else policy.COPY if codec in self.copied else policy.HARDWARE

    def choose_decoder(self, codec, choice):
        for way, codecs in ((policy.SOFTWARE, self.software), (policy.COPY, self.copied)):
            (codecs.add if choice == way else codecs.discard)(codec)

    def save(self):
        """A full disk must not stop the player: the app goes on with what it has in memory, and tries again at the next change."""
        folder, tmp = os.path.dirname(self.path), None
        try:
            os.makedirs(folder, exist_ok=True)
            fd, tmp = tempfile.mkstemp(dir=folder)
            with os.fdopen(fd, "w", encoding="utf-8") as f:
                json.dump(self.dump(), f, ensure_ascii=False)
            self._keep_copy(tmp)
            os.replace(tmp, self.path)
        except OSError as e:
            print(f"store: not saved: {e}")
            if tmp:
                os.unlink(tmp)

    def _keep_copy(self, new):
        """Once a day a copy goes all the way to the disk: a phone that dies while saving can leave an empty file behind."""
        old = self.path + ".old"
        try:
            if os.path.exists(old) and 0 <= time.time() - os.path.getmtime(old) < OLD_S:
                return
            shutil.copy(new, old + ".new")  # with its rights: for the user only
            with open(old + ".new", "rb+") as f:
                os.fsync(f.fileno())
            os.replace(old + ".new", old)
        except OSError as e:
            print(f"store: no copy: {e}")
            if os.path.exists(old + ".new"):
                os.unlink(old + ".new")

    def restore(self, data):
        """Takes over a backup; ValueError when it is something else."""
        if not isinstance(data, dict) or data.get("version") != 1 or not isinstance(data.get("settings"), dict):
            raise ValueError("this is not a Vibe Player backup")
        # Measurements belong to this phone.
        self.load({**data, "samples": self.dump()["samples"]})
        self.save()

    def __getitem__(self, key):
        return self.settings[key]

    def __setitem__(self, key, value):
        self.settings[key] = value

    # Files

    def file(self, path):
        return self.files.get(without(path), {})

    def set_position(self, path, position, duration):
        if not duration:
            return
        path = without(path)
        entry = self.files.pop(path, {})
        entry.update(position=round(position, 1), duration=round(duration, 1), at=int(time.time()))
        self.files[path] = entry
        while len(self.files) > MAX_FILES:
            del self.files[next(iter(self.files))]

    def choose(self, path, **values):
        """Something chosen for this file only; None forgets it."""
        entry = self.files.setdefault(without(path), {})
        for key, value in values.items():
            if value is None:
                entry.pop(key, None)
            else:
                entry[key] = value

    def show(self, path):
        return self.shows.get(os.path.dirname(path), {}) if "://" not in path else {}

    def choose_show(self, path, **values):
        if "://" in path:
            return
        entry = self.shows.setdefault(os.path.dirname(path), {})
        for key, value in values.items():
            if value is None:
                entry.pop(key, None)
            else:
                entry[key] = value

    def forget(self, path):
        self.files.pop(without(path), None)
        self.bookmarks.pop(without(path), None)

    def renamed(self, old, new):
        for name in ("files", "bookmarks"):
            table = getattr(self, name)
            if old in table:
                # In its old place: the order is the one of Continue Watching.
                setattr(self, name, {new if k == old else k: v for k, v in table.items() if k != new})

    def mark(self, path, watched, duration=0):
        """Watched: the position goes to the end; not watched: back to the start. Tracks and bookmarks stay."""
        length = self.file(path).get("duration") or duration or 1
        self.set_position(path, length if watched else 0, length)

    def watched(self, path):
        f = self.file(path)
        return bool(f.get("duration")) and f.get("position", 0) >= f["duration"] * WATCHED

    def resume_at(self, path):
        """Seconds to start at; 0 for a new or finished video."""
        return 0 if self.watched(path) else self.file(path).get("position", 0)

    def progress(self, path):
        f = self.file(path)
        return min(f.get("position", 0) / f["duration"], 1.0) if f.get("duration") else 0.0

    def continue_watching(self):
        """Paths started and not finished, the latest first."""
        return [p for p, f in reversed(list(self.files.items())) if f.get("position", 0) > 0 and f.get("duration") and not self.watched(p)
                and os.path.dirname(p) not in self.hidden and library.present(p)]

    def marks(self, path):
        return self.bookmarks.get(without(path), [])

    def toggle_bookmark(self, path, seconds):
        marks = self.bookmarks.setdefault(without(path), [])
        marks.remove(seconds) if seconds in marks else marks.append(seconds)
        marks.sort()

    def record(self, case, way, frames, drops):
        key = f"{case}|{way}"
        self.samples[key] = self.samples.get(key, Sample()).plus(frames, drops)
