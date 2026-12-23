"""Remembers across a crash that a hardware decoder was just being started.

Some FFmpeg versions crash inside the V4L2 decoders of phones, and the app with them, on every video. A note on disk stays
behind then. After the first crash (which format it was is not known that early) videos start in software and change to
hardware once their format is known; a format that crashes the app again is to stay in software."""
import json
import os

UNKNOWN = "?"


class CrashGuard:
    def __init__(self, path):
        self.path = path
        try:
            with open(path, encoding="utf-8") as f:
                data = json.load(f)
        except (OSError, ValueError):
            data = {}
        if not isinstance(data, dict):
            data = {}
        left = data.get("starting")
        self.careful = bool(data.get("careful")) or bool(left)
        self.crashed = left if isinstance(left, str) and left != UNKNOWN else None   # the format to keep in software
        self._starting = left
        self.done()

    def begin(self, codec=UNKNOWN):
        self._write(codec)

    def done(self):
        """It runs, or nobody tries any more."""
        if self._starting:
            self._write(None)

    def _write(self, starting):
        self._starting = starting
        try:
            os.makedirs(os.path.dirname(self.path), exist_ok=True)
            with open(self.path, "w", encoding="utf-8") as f:
                json.dump({"careful": self.careful, "starting": starting}, f)
        except OSError:
            pass  # a full disk is no reason not to play
