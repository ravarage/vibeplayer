"""Saving network videos to the phone, one after the other (Downloads.kt, DownloadService.kt)."""
import os
import re
import shutil
import threading
import time
from os.path import splitext
from urllib.parse import urlsplit

from . import jellyfin, net
from .library import SUBTITLE, VIDEO

FOLDER = "Vibe Player"
WAITING, RUNNING, DONE, FAILED = "waiting", "running", "done", "failed"
RETRY_S = (2, 5, 15, 30, 60)
SUBTITLE_LIMIT = 16 << 20
RESERVE = 300 << 20
_STREAMS = {".m3u8", ".m3u", ".mpd"}


def _is_web(address):
    return address.startswith(("http://", "https://"))


def can_save(entry):
    """A file, not a channel or an address that only leads to a stream."""
    address = entry.play if _is_web(entry.play) else entry.path
    ends = {splitext(entry.name)[1].lower(), splitext(urlsplit(address).path)[1].lower()}
    schemes = ("http", "https", "sftp", "smb", "smb-share", "ftp", "dav", "davs", "file")
    return not entry.folder and not entry.live and bool(entry.play) and not ends & (_STREAMS | SUBTITLE) and urlsplit(address).scheme in schemes


def _shortened(name):
    """File names end at 255 bytes, and a Japanese letter takes three. Leaves room for what is added to it."""
    return name.encode(errors="ignore")[:200].decode(errors="ignore")


def file_name(entry):
    name = re.sub(r'[\\/:*?"<>|\x00-\x1f\x7f]', "_", entry.name).strip().lstrip(".") or "Video"
    stem, end = splitext(name)
    if end.lower() in VIDEO:
        return _shortened(stem) + end
    end = splitext(urlsplit(entry.play).path)[1].lower()
    return _shortened(name) + (end if end in VIDEO else ".mp4")


def subtitle_name(saved, video, subtitle):
    """What [subtitle] is called next to [saved]: what it has more than [video]'s name (".en.srt") stays."""
    return splitext(saved)[0] + re.sub(r'[\\/:*?"<>|\x00-\x1f\x7f]', "_", subtitle[len(splitext(video)[0]):])


def free_name(folder, name):
    stem, end = splitext(name)
    n, path = 0, os.path.join(folder, name)
    while os.path.exists(path):
        n += 1
        path = os.path.join(folder, f"{stem} ({n}){end}")
    return path


def open_web(entry, offset, text=False):
    """(stream, size of the whole file)"""
    headers = {"User-Agent": entry.agent or "VibePlayer", "Range": f"bytes={offset}-", "Accept-Encoding": "identity"}
    headers.update(jellyfin.headers_for(entry.play))
    if entry.referrer:
        headers["Referer"] = entry.referrer
    reply = net.open_url(entry.play, headers=headers)
    kind = reply.headers.get_content_type()
    given = reply.headers.get("Content-Range") or ""
    error = None
    if reply.headers.get("Content-Type") and (kind.startswith("text/") and not (text and kind != "text/html") or "mpegurl" in kind or "dash+xml" in kind):
        error = "this is a stream or a web page, not a file"
    elif offset and not given.startswith(f"bytes {offset}-"):
        error = "the server cannot continue a broken download"
    size = given.rpartition("/")[2] if reply.status == 206 else reply.headers.get("Content-Length") or ""
    if not error and not (size.isdecimal() and int(size)):
        error = "the server does not say how large the file is"
    if error:
        reply.close()
        raise ValueError(error)
    return reply, int(size)


def open_mounted(entry, offset):
    from gi.repository import Gio  # the tests of this file run without it
    file = Gio.File.new_for_uri(entry.path)
    size = file.query_info("standard::size", Gio.FileQueryInfoFlags.NONE, None).get_size()
    stream = file.read(None)
    if offset:
        stream.seek(offset, 0, None)  # GLib.SeekType.CUR is 0: from the start of a new stream

    class Reader:
        def read(self, n):
            return stream.read_bytes(n, None).get_data()

        def close(self):
            stream.close(None)
    return Reader(), size


class Item:
    def __init__(self, entry, subtitles=()):
        self.subtitles = subtitles
        self.entry, self.state, self.done, self.size, self.error, self.gone = entry, WAITING, 0, max(entry.size, 0), "", False

    @property
    def fraction(self):
        return self.done / self.size if self.size else 0.0


class Downloads:
    """[changed] is called from the working thread, [saved] after each finished file as well."""

    def __init__(self, folder, changed=lambda: None, saved=lambda: None, waits=RETRY_S):
        self.folder, self.changed, self.saved, self.waits = folder, changed, saved, waits
        self.items = []
        self._lock = threading.Lock()
        self._thread = None

    @property
    def busy(self):
        return any(i.state in (WAITING, RUNNING) for i in self.items)

    def add(self, entry, subtitles=()):
        """[subtitles] are its files on the server, saved next to it. False when it is already waiting or running."""
        with self._lock:
            same = [i for i in self.items if (i.entry.path, i.entry.play) == (entry.path, entry.play)]
            if any(i.state in (WAITING, RUNNING) for i in same):
                return False
            self.items = [i for i in self.items if i not in same] + [Item(entry, subtitles)]
        self._start()
        return True

    def remove(self, item):
        """Cancels one, or takes a finished one off the list."""
        with self._lock:
            item.gone = True
            self.items = [i for i in self.items if i is not item]
        self.changed()

    def retry(self, item):
        with self._lock:
            item.state, item.done, item.error = WAITING, 0, ""
        self._start()

    def _start(self):
        with self._lock:
            if self._thread is None:
                self._thread = threading.Thread(target=self._run, daemon=True)
                self._thread.start()
        self.changed()

    def _run(self):
        while True:
            with self._lock:
                item = next((i for i in self.items if i.state == WAITING), None)
                if item is None:
                    self._thread = None
                    break
                item.state = RUNNING
            self.changed()
            try:
                finished = self._save(item)
                item.state = DONE
            except Exception as e:  # whatever a server or GVfs sends must not stop the ones after it
                print("download:", e)
                item.state, item.error, finished = FAILED, str(getattr(e, "message", None) or getattr(e, "strerror", None) or e), False
            self.changed()
            if finished:
                self.saved()
        self.changed()

    def _save(self, item):
        os.makedirs(self.folder, exist_ok=True)
        opener = open_web if _is_web(item.entry.play) else open_mounted
        name = file_name(item.entry)
        part = os.path.join(self.folder, f".{name}.part")
        stream, item.size = opener(item.entry, 0)
        try:
            free = shutil.disk_usage(self.folder).free
            if item.size + RESERVE > free:
                raise ValueError(f"not enough space: {item.size >> 20} MB needed, {free >> 20} MB free")
            tries, shown = 0, 0
            with open(part, "wb") as out:
                while item.done < item.size and not item.gone:
                    try:
                        if stream is None:
                            stream = opener(item.entry, item.done)[0]
                        data = stream.read(256 << 10)
                        if not data:
                            raise OSError("the file ended early")
                    except Exception:
                        if stream is not None:
                            self._close(stream)
                            stream = None
                        if tries == len(self.waits):
                            raise
                        self._pause(item, self.waits[tries])
                        tries += 1
                        continue
                    out.write(data)
                    item.done += len(data)
                    tries = 0
                    if time.monotonic() - shown > 0.7:
                        shown = time.monotonic()
                        self.changed()
            if not item.gone:
                saved = free_name(self.folder, name)
                os.rename(part, saved)
                self._save_subtitles(item, saved)
            return not item.gone
        finally:
            if stream is not None:
                self._close(stream)
            if os.path.exists(part):
                os.remove(part)

    def _save_subtitles(self, item, video):
        """A video without its subtitles is still worth having: a failure is only said."""
        for s in item.subtitles:
            target = subtitle_name(video, item.entry.name, s.name)
            try:
                if os.path.exists(target):
                    continue
                stream, size = open_web(s, 0, text=True) if _is_web(s.play) else open_mounted(s, 0)
                data = bytearray()
                try:
                    while len(data) < min(size, SUBTITLE_LIMIT) and (more := stream.read(256 << 10)):
                        data += more
                finally:
                    self._close(stream)
                if len(data) != size:
                    raise ValueError("it is too large or ended early")
                with open(target, "wb") as out:
                    out.write(data)
            except Exception as e:
                print("download: a subtitle file:", e)
                item.error = "without all subtitles"

    @staticmethod
    def _close(stream):
        try:
            stream.close()
        except Exception:
            pass

    @staticmethod
    def _pause(item, seconds):
        end = time.monotonic() + seconds
        while time.monotonic() < end and not item.gone:
            time.sleep(min(0.2, seconds))
