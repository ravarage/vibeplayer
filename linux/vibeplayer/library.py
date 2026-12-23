"""Finds videos and their order."""
import os
import re

VIDEO = {".mkv", ".mp4", ".webm", ".m4v", ".mov", ".avi", ".ts", ".m2ts", ".flv", ".wmv", ".mpg", ".mpeg", ".ogv", ".3gp"}


def natural(name):
    """Ep 2 before Ep 10."""
    return [(0, int(p), "") if p.isdecimal() else (1, 0, p) for p in re.split(r"(\d+)", name.casefold()) if p]


def videos_in(folder):
    try:
        names = [e.name for e in os.scandir(folder)
                 if os.path.splitext(e.name)[1].lower() in VIDEO and not e.name.startswith(".") and e.is_file()]
    except OSError:
        return []
    return [os.path.join(folder, n) for n in sorted(names, key=natural)]


def scan(roots, max_depth=5):
    """[(folder, [videos])] for every folder below [roots] with videos."""
    found = {}
    for root in roots:
        root = os.path.abspath(root)
        for folder, dirs, _ in os.walk(root):
            depth = os.path.relpath(folder, root).count(os.sep) + (folder != root)
            dirs[:] = sorted((d for d in dirs if not d.startswith(".")), key=natural) if depth < max_depth else []
            if folder not in found and (videos := videos_in(folder)):
                found[folder] = videos
    return list(found.items())


def neighbour(path, step):
    """The next or previous video of the same folder, or None."""
    videos = videos_in(os.path.dirname(path))
    if path not in videos:
        return None
    i = videos.index(path) + step
    return videos[i] if 0 <= i < len(videos) else None
