"""Settings, positions and measurements in one small JSON file under $XDG_STATE_HOME."""
import json
import os
import tempfile

from .policy import Sample

MAX_POSITIONS = 500


def state_path():
    base = os.environ.get("XDG_STATE_HOME") or os.path.expanduser("~/.local/state")
    return os.path.join(base, "vibeplayer", "state.json")


class Store:
    def __init__(self, path=None):
        self.path = path or state_path()
        data = {}
        try:
            with open(self.path, encoding="utf-8") as f:
                data = json.load(f)
        except FileNotFoundError:
            pass
        except (OSError, ValueError):
            # Keep the unreadable file for a look instead of writing over it.
            try:
                os.replace(self.path, self.path + ".bad")
            except OSError:
                pass
        if not isinstance(data, dict):
            data = {}
        self.positions = dict(data.get("positions") or {})  # path -> [position, duration]
        self.software = set(data.get("software") or [])
        self.folders = list(data.get("folders") or [])
        self.samples = {k: Sample(int(v[0]), int(v[1])) for k, v in (data.get("samples") or {}).items()}

    def save(self):
        folder = os.path.dirname(self.path)
        os.makedirs(folder, exist_ok=True)
        fd, tmp = tempfile.mkstemp(dir=folder)
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump({"positions": self.positions, "software": sorted(self.software), "folders": self.folders,
                       "samples": {k: [s.frames, s.drops] for k, s in self.samples.items()}}, f)
        os.replace(tmp, self.path)

    def set_position(self, path, position, duration):
        if not duration:
            return
        self.positions.pop(path, None)
        self.positions[path] = [round(position, 1), round(duration, 1)]
        while len(self.positions) > MAX_POSITIONS:
            del self.positions[next(iter(self.positions))]

    def resume_at(self, path):
        """Seconds to start at; 0 for a new or finished video."""
        position, duration = self.positions.get(path, (0, 0))
        return position if position > 10 and position < duration * 0.95 else 0

    def progress(self, path):
        position, duration = self.positions.get(path, (0, 0))
        return min(position / duration, 1.0) if duration else 0.0

    def record(self, case, way, frames, drops):
        key = f"{case}|{way}"
        self.samples[key] = self.samples.get(key, Sample()).plus(frames, drops)
