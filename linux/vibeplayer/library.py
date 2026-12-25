"""Finds videos; their order, search and labels are the Android app's (VideoSort, VideoSearch, Library, VideoList)."""
import os
import re
import stat
import time
import unicodedata
from dataclasses import dataclass
from urllib.parse import parse_qs, unquote, urlsplit

from .thumbs import is_remote

VIDEO = {".mkv", ".mp4", ".webm", ".m4v", ".mov", ".avi", ".ts", ".m2ts", ".flv", ".wmv", ".mpg", ".mpeg", ".ogv", ".3gp", ".mts", ".vob", ".rmvb"}
SAVED = "Vibe Player"         # the folder for saved network videos
SUBTITLE = {".srt", ".ass", ".ssa", ".vtt", ".sub", ".sup"}
SORTS = {"NAME_ASC": "Name (A-Z)", "NAME_DESC": "Name (Z-A)", "DATE_DESC": "Date (Newest)", "DATE_ASC": "Date (Oldest)",
         "SIZE_DESC": "Size (Largest)", "SIZE_ASC": "Size (Smallest)"}
NEW_DAYS = 7


@dataclass(frozen=True)
class Video:
    path: str
    size: int = 0
    modified: float = 0
    added: float = 0

    @property
    def name(self):
        return title_of(self.path)

    @property
    def folder(self):
        return os.path.dirname(self.path)


def title_of(path):
    if "://" in path:
        try:
            parts = urlsplit(path)
        except ValueError:
            return path
        if parts.path.endswith("/stream") and (named := parse_qs(parts.query).get("name")):
            return named[0]      # Jellyfin
        return unquote(os.path.basename(parts.path.rstrip("/"))) or parts.hostname or path
    return os.path.basename(path)


def natural(name):
    """Ep 2 before Ep 10."""
    return [(0, int(p[:4000]), "") if p.isdecimal() else (1, 0, p) for p in re.split(r"(\d+)", name.casefold()) if p]


def _videos_in(folder):
    out = []
    try:
        with os.scandir(folder) as entries:
            for e in entries:
                if os.path.splitext(e.name)[1].lower() in VIDEO and not e.name.startswith("."):
                    try:
                        s = e.stat()
                    except OSError:  # deleted meanwhile, or a link to nothing: only this one is left out
                        continue
                    if stat.S_ISREG(s.st_mode):
                        out.append(Video(e.path, s.st_size, s.st_mtime, s.st_ctime))
    except OSError:
        pass  # the folder is gone or not ours to read
    return sorted(out, key=lambda v: natural(v.name))


def videos_in(folder):
    return [v.path for v in _videos_in(folder)]


def scan(roots, max_depth=5):
    """[(folder, [Video])] for every folder below [roots] with videos."""
    found = {}
    for root in roots:
        root = os.path.abspath(root)
        for folder, dirs, _ in os.walk(root):
            depth = os.path.relpath(folder, root).count(os.sep) + (folder != root)
            dirs[:] = sorted((d for d in dirs if not d.startswith(".")), key=natural) if depth < max_depth else []
            if folder not in found and (videos := _videos_in(folder)):
                found[folder] = videos
    return list(found.items())


def present(path):
    """
    Whether [path] may still be opened, without asking a server: one that is mounted and out of reach lets every look at its files
    wait for minutes. For those it only counts that the server is mounted, which GVfs knows by itself.
    """
    if "://" in path:
        return True
    if not is_remote(path):
        return os.path.exists(path)
    root, _, rest = path.partition("/gvfs/")
    try:
        return rest.partition("/")[0] in os.listdir(root + "/gvfs")
    except OSError:
        return False


def neighbour_in(paths, path, step):
    if path not in paths:
        return None
    i = paths.index(path) + step
    return paths[i] if 0 <= i < len(paths) else None


def subtitles_beside(files):
    """[files] are (name, address): the addresses of the subtitles of each video, "Ep01.srt" before "Ep01.en.srt"."""
    found = {}
    for name, address in files:
        stem, end = os.path.splitext(name.casefold())
        if end in (".srt", ".ass", ".ssa", ".vtt"):
            start = stem
            while start:
                found.setdefault(start, []).append((stem != start, stem, address))
                start = start.rpartition(".")[0]
    stems = {address: os.path.splitext(name.casefold()) for name, address in files}
    return {address: [s[2] for s in sorted(found[stem])] for address, (stem, end) in stems.items() if end not in SUBTITLE and stem in found}


def own_subtitles(path):
    """The subtitle files next to a video that belong to no other video there (SubtitleMatcher.ownOf)."""
    folder, video = os.path.split(path)
    try:
        names = os.listdir(folder)
    except OSError:
        return []
    stem = os.path.splitext(video.casefold())[0]
    others = {s for n in names if n != video for s, end in [os.path.splitext(n.casefold())] if end in VIDEO and len(s) >= len(stem)}

    def owners(name):
        while name:
            yield name
            name = name.rpartition(".")[0]
    mine = []
    for n in names:
        start, end = os.path.splitext(n.casefold())
        if end in (".srt", ".ass", ".ssa", ".vtt") and stem in owners(start) and not others & set(owners(start)):
            mine.append(n)
    return mine


def difference(old, new):
    """(where, how many are gone there, what came in their place): the one stretch in which two lists differ."""
    shorter = min(len(old), len(new))
    first = next((i for i in range(shorter) if old[i] != new[i]), shorter)
    last = next((i for i in range(shorter - first) if old[-1 - i] != new[-1 - i]), shorter - first)
    return first, len(old) - last - first, new[first:len(new) - last]


def taken(new, old):
    """Another file has the name [new]. "Ep01.mkv" is the same one as "ep01.mkv" on a memory card, which does not tell capitals apart."""
    return os.path.exists(new) and not os.path.samefile(new, old)


def subtitles_follow(old, new):
    """After a video was renamed, or deleted with [new] None: its subtitles too (the deleted ones only in the folder of saved videos)."""
    folder, stem = os.path.dirname(old), len(os.path.splitext(os.path.basename(old))[0])
    if new is None and os.path.basename(folder) != SAVED:
        return
    for name in own_subtitles(old):
        try:
            if new is None:
                os.remove(os.path.join(folder, name))
            elif not taken(target := os.path.splitext(new)[0] + name[stem:], os.path.join(folder, name)):
                os.rename(os.path.join(folder, name), target)
        except OSError as e:
            print("subtitle file:", e)


def sort(videos, order):
    field, _, way = order.partition("_")
    key = {"NAME": lambda v: natural(v.name), "DATE": lambda v: v.modified, "SIZE": lambda v: v.size}[field]
    return sorted(videos, key=key, reverse=way == "DESC")


# As in VideoSearch.kt: the Arabic letters for the Kurdish and Persian ones that look the same (a keyboard has one, a file name the
# other), the digits of both, and signs that only change how a word looks.
_SAME = str.maketrans("\u0643\u064a\u0649" + "".join(chr(zero + i) for zero in (0x660, 0x6f0) for i in range(10)),
                      "\u06a9\u06cc\u06cc" + "0123456789" * 2, "\u200c\u200d\u0640")


def normalize(text):
    text = text.replace("\u0647\u200c", "\u06d5")  # Kurdish e, typed as h and a joiner
    plain = "".join(c for c in unicodedata.normalize("NFKD", text) if unicodedata.category(c) != "Mn").lower().translate(_SAME)
    return re.sub(r"[\W_]+", " ", plain).strip()


def search(items, query, name=lambda v: v.name):
    """Every word must be in the name; names that start with the query first, then the query as a phrase."""
    phrase = normalize(query)
    words = phrase.split()
    names = [(normalize(name(i)), i) for i in items]
    hits = [(n, i) for n, i in names if all(w in n for w in words)]
    return [i for _, i in sorted(hits, key=lambda h: 0 if h[0].startswith(phrase) else 1 if phrase in h[0] else 2)]


def is_new(video, known, now=None):
    return not known and video.added > 0 and 0 <= (now or time.time()) - video.added <= NEW_DAYS * 86400


# Labels

def clock(seconds):
    s = int(max(0, seconds))
    return f"{s // 3600}:{s // 60 % 60:02}:{s % 60:02}" if s >= 3600 else f"{s // 60:02}:{s % 60:02}"


def time_left(position, duration):
    minutes = int(max(0, duration - position) + 59.999) // 60
    return f"{minutes // 60} h {minutes % 60} min left" if minutes >= 60 else f"{minutes} min left"


def file_size(size):
    for unit, name in ((1 << 30, "GB"), (1 << 20, "MB"), (1 << 10, "KB")):
        if size >= unit:
            return f"{size / unit:.1f} {name}"
    return f"{size} B"


def resolution(width, height):
    long, short = max(width, height), min(width, height)
    for low, high, name in ((3800, 4096, "4K"), (2500, 2600, "1440p"), (1900, 2048, "1080p"), (1260, 1300, "720p")):
        if low <= long <= high:
            return name
    return {720: "720p", 480: "480p"}.get(short, f"{width}×{height}")


def count(n):
    return "1 video" if n == 1 else f"{n} videos"


def frame_name(title, seconds):
    """"Movie 01-02-03", as FrameSaver.kt names a saved frame."""
    s = max(int(seconds), 0)
    stem, extension = os.path.splitext(title)
    name = re.sub(r'[\\/:*?"<>|\x00-\x1f\x7f]', "_", stem if extension.lower() in VIDEO else title).strip()[:80] or "Video"
    return f"{name} {s // 3600:02}-{s // 60 % 60:02}-{s % 60:02}"
