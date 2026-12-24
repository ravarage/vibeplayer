"""Which audio and subtitle track to pick, which chapters are openings: the rules of the Android app (TrackSelector.kt, ChapterSkip.kt)."""
import re

_CODES = [c.split() for c in (
    "en eng", "ja jpn jp", "es spa", "fr fra fre", "de deu ger", "it ita", "pt por", "ru rus", "zh zho chi", "ko kor", "ar ara", "hi hin", "tr tur",
    "pl pol", "nl nld dut", "sv swe", "no nor nob", "da dan", "fi fin", "cs ces cze", "hu hun", "el ell gre", "he heb", "th tha", "vi vie", "id ind",
    "ms msa may", "uk ukr", "ro ron rum", "bg bul", "hr hrv", "sr srp", "sk slk slo", "fa fas per", "ku kur kmr", "ckb", "ur urd", "bn ben", "ta tam",
    "te tel", "ca cat")]
_LANG = {code: group[0] for group in _CODES for code in group}


def language(code):
    code = re.split(r"[-_]", (code or "").strip().lower())[0]
    return _LANG.get(code, code)


def same_language(a, b):
    return bool(language(a)) and language(a) == language(b)


def after(tracks, current, off):
    """The id of the track that the v and b keys go to; "no" is off, which only subtitles have, after the last one."""
    ids = [t["id"] for t in tracks]
    i = ids.index(current) + 1 if current in ids else 0
    return ids[i] if i < len(ids) else "no" if off or not ids else ids[0]


def label(track):
    name = " ".join(filter(None, ((track.get("lang") or "").upper(), track.get("title")))) or f"#{track['id']}"
    return name[:25].rstrip() + "\u2026" if len(name) > 26 else name


def is_signs(track):
    title = (track.get("title") or "").lower()
    return bool(track.get("forced")) or any(w in title for w in ("sign", "song", "forced", "s&s"))


def _first(tracks, *tests):
    return next((t for test in tests for t in tracks if test(t)), None)


def _title(track):
    return (track.get("title") or "").strip().lower()


def identity(track):
    """What a chosen track is found by again: its number changes when another subtitle file comes next to the video."""
    return [language(track.get("lang")), _title(track)]


def _remembered(tracks, file, key):
    numbered, known = [t for t in tracks if t["id"] == file.get(key)], file.get(key + "_is")
    t = _first(numbered + tracks, lambda t: identity(t) == known) if known and any(known) else None
    return t or (numbered[0] if numbered else None)


def _audio(tracks, file, show, settings):
    if file.get("aid") == "no":
        return "no"
    if t := _remembered(tracks, file, "aid"):
        return t["id"]
    lang, title = show.get("audio_lang"), show.get("audio_title") or ""
    if lang and (t := _first(tracks, lambda t: same_language(t.get("lang"), lang) and _title(t) == title, lambda t: same_language(t.get("lang"), lang))):
        return t["id"]
    for wanted in settings["audio_languages"]:
        if t := _first(tracks, lambda t: same_language(t.get("lang"), wanted)):
            return t["id"]
    t = _first(tracks, lambda t: t.get("selected"), lambda t: True)
    return t["id"] if t else "no"


def _subtitle(tracks, audio, file, show, settings):
    if file.get("sid") == "no":
        return "no"
    if t := _remembered(tracks, file, "sid"):
        return t["id"]
    if show.get("sub_off"):
        return "no"
    lang = show.get("sub_lang")
    if lang and (t := _first(tracks, lambda t: same_language(t.get("lang"), lang) and _title(t) == (show.get("sub_title") or ""),
                             lambda t: same_language(t.get("lang"), lang) and is_signs(t) == bool(show.get("sub_signs")),
                             lambda t: same_language(t.get("lang"), lang))):
        return t["id"]
    # A subtitle file next to the video was put there to be used.
    outside = lambda t: t.get("external") and not t.get("lang")  # noqa: E731
    title = show.get("sub_title")
    if not lang and title is not None and (t := _first(tracks, lambda t: title and not t.get("lang") and _title(t) == title, outside)):
        return t["id"]

    # The first language that has one, whatever the order of the tracks in the file.
    wanted = [lambda t, w=w: same_language(t.get("lang"), w) for w in settings["subtitle_languages"]]
    full = [lambda t, f=f: not is_signs(t) and f(t) for f in wanted] + wanted
    if audio and any(same_language(audio.get("lang"), w) for w in settings["audio_languages"]):
        if settings["subtitle_mode"] == "OFF":
            return "no"
        if settings["subtitle_mode"] == "FORCED_ONLY":
            t = _first(tracks, *(lambda t, f=f: is_signs(t) and f(t) for f in wanted), lambda t: is_signs(t) and same_language(t.get("lang"), audio.get("lang")))
        else:
            t = _first(tracks, *full, outside)
    else:
        t = _first(tracks, *full, outside)
    return t["id"] if t else "no"


def select(tracks, file, show, settings):
    """(aid, sid) for a file: the choice made for it, else for its folder, else the languages in the settings."""
    audio = [t for t in tracks if t.get("type") == "audio"]
    aid = _audio(audio, file, show, settings)
    chosen = next((t for t in audio if t["id"] == aid), None)
    return aid, _subtitle([t for t in tracks if t.get("type") == "sub"], chosen, file, show, settings)


def second_subtitle(tracks, sid, lang):
    if sid in (None, "no") or not lang:
        return "no"
    others = [t for t in tracks if t.get("type") == "sub" and t["id"] != sid and same_language(t.get("lang"), lang)]
    t = _first(others, lambda t: not is_signs(t), lambda t: True)
    return t["id"] if t else "no"


def chapter_kind(title):
    """"opening", "ending" or None, by whole words ("OP2", "Intro", not "Operation")."""
    words = [w for w in re.split(r"[\W_]+", title or "") if w]
    for kind, long, short in (("opening", ("opening", "intro", "introduction"), "op"), ("ending", ("ending", "outro", "credits"), "ed")):
        if any(w.lower() in long or w == short.upper() or re.fullmatch(short + r"\d{1,2}", w.lower()) for w in words):
            return kind
    return None


def chapter_title(chapters, i):
    return chapters[i].get("title") or f"Chapter {i + 1}"
