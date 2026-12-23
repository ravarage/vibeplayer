"""A Jellyfin server through its own API: libraries, posters, watched state both ways (Jellyfin.kt). Passwords live in the
phone's keyring, or only until the app closes when there is none; never in the app's own files."""
import json
import platform
import queue
import re
import threading
import urllib.error
from calendar import timegm
from time import strptime
from urllib.parse import quote, quote_plus

from .net import Entry, Watch, fetch

try:
    import gi
    gi.require_version("Secret", "1")
    from gi.repository import Secret
    _SCHEMA = Secret.Schema.new("io.github.vibeplayer.Jellyfin", Secret.SchemaFlags.NONE,
                                {"server": Secret.SchemaAttributeType.STRING, "user": Secret.SchemaAttributeType.STRING})
except (ImportError, ValueError):
    Secret = None

STREAM = re.compile(r"^(https?://.+)/Videos/([0-9a-fA-F-]+)/stream\?static=true&name=")
RESUME, NEXT = "resume", "nextup"
NOT_VIDEO = ("music", "books", "photos", "livetv")
TICKS = 10_000_000
PAGE, LIMIT = 500, 20_000

_passwords = {}                  # (server, user) -> password, while the app runs
_sessions = {}                   # server -> the session used last
_known = {}                      # address -> Watch, what the listings said
_reports = queue.Queue()


class NeedsPassword(Exception):
    """There is no password yet, or the server refused it."""


def base_of(source):
    return source["host"].strip().rstrip("/").removesuffix("/web")


def _attributes(source):
    return {"server": base_of(source), "user": source.get("user") or ""}


def keep_password(source, password):
    """Slow: the keyring may ask to be unlocked."""
    a = _attributes(source)
    _passwords[a["server"], a["user"]] = password
    _sessions.pop(a["server"], None)
    if Secret:
        try:
            Secret.password_store_sync(_SCHEMA, a, Secret.COLLECTION_DEFAULT, f"Vibe Player: {a['server']}", password, None)
        except Exception as e:  # no keyring runs: asked for again next time
            print("keyring:", e)


def _password(source):
    a = _attributes(source)
    found = _passwords.get((a["server"], a["user"]))
    if found is None and Secret:
        try:
            found = Secret.password_lookup_sync(_SCHEMA, a, None)
        except Exception as e:
            print("keyring:", e)
    if found is None:
        raise NeedsPassword("The password is needed")
    _passwords[a["server"], a["user"]] = found
    return found


def video(address):
    """(server address, item id) of a video address made by `entry`, or None."""
    m = STREAM.match(address or "")
    return m and (m[1], m[2])


def is_picture(address):
    return "/Images/Primary?" in address


def headers_for(address):
    """The sign-in of the server [address] belongs to, if there is one in this run."""
    found = video(address)
    session = _sessions.get(found[0]) if found else None
    return session.headers() if session and session.token else {}


def _date(text):
    try:
        return timegm(strptime((text or "")[:19], "%Y-%m-%dT%H:%M:%S"))
    except ValueError:
        return 0


def entry(o, base):
    """One BaseItemDto as a row; None for what this player cannot show."""
    kind, folder, item = o.get("Type"), bool(o.get("IsFolder")), o.get("Id")
    if not item or not folder and (o.get("MediaType") != "Video" or o.get("LocationType") == "Virtual"):
        return None
    plain, episode = o.get("Name") or "Video", kind == "Episode"
    number = f"S{o.get('ParentIndexNumber', 1):02d}E{o['IndexNumber']:02d} " if episode and o.get("IndexNumber") is not None else ""
    year = f" ({o['ProductionYear']})" if kind == "Movie" and o.get("ProductionYear") and f"({o['ProductionYear']})" not in plain else ""
    name = " ".join(filter(None, (o.get("SeriesName") if episode else "", number + plain + year)))
    data, own = o.get("UserData") or {}, (o.get("ImageTags") or {}).get("Primary")
    tag, owner = (own, item) if own else (o.get("SeriesPrimaryImageTag") if episode else None, o.get("SeriesId"))
    left = data.get("UnplayedItemCount") or 0
    return Entry(name, item, folder, "" if folder else f"{base}/Videos/{item}/stream?static=true&name={quote_plus(name)}",
                 label=number + plain if episode else "", detail=f"{left} to watch" if folder and left else "",
                 picture=f"{base}/Items/{owner}/Images/Primary?maxHeight=360&quality=80&format=Jpg&tag={tag}" if tag else "",
                 poster=kind in ("Movie", "Series", "Season", "BoxSet"),
                 watch=Watch((data.get("PlaybackPositionTicks") or 0) / TICKS, (o.get("RunTimeTicks") or 0) / TICKS, bool(data.get("Played")), _date(data.get("LastPlayedDate"))))


class Session:
    def __init__(self, source, password):
        self.base, self._user, self._password = base_of(source), source.get("user") or "", password
        device = re.sub(r'[^ !#-+\--\[\]-~]', "", platform.node()) or "Linux"
        self._client = f'MediaBrowser Client="Vibe Player", Device="{device}", DeviceId="{source.get("device") or "vibeplayer"}", Version="1"'
        self.token, self._id = "", ""
        self._lock = threading.Lock()

    def headers(self):
        return {"Authorization": f'MediaBrowser Token="{self.token}"'}

    def sign_in(self, refused=None):
        with self._lock:
            if self.token and self.token != refused:
                return
            try:
                reply = fetch(self.base + "/Users/AuthenticateByName", json.dumps({"Username": self._user, "Pw": self._password}).encode(),
                              {"Authorization": self._client, "Content-Type": "application/json"})
            except urllib.error.HTTPError as e:
                if e.code in (401, 403):
                    raise NeedsPassword("Sign-in refused; check the user and password") from None
                raise
            try:
                answer = json.loads(reply)
                self.token, self._id = answer["AccessToken"], answer["User"]["Id"]
            except (ValueError, KeyError, TypeError):
                raise ValueError("This address does not answer like a Jellyfin server") from None

    def _send(self, method, path, body=None):
        self.sign_in()
        for again in (True, False):
            token = self.token
            try:
                return fetch(self.base + path.format(u=self._id), json.dumps(body).encode() if body is not None else None,
                             {"Authorization": f'{self._client}, Token="{token}"', "Content-Type": "application/json"}, method)
            except urllib.error.HTTPError as e:
                if e.code != 401 or not again:
                    raise
                self.sign_in(refused=token)

    def _first(self, method, *paths):
        """The first address the server has: Jellyfin 10.9 moved some of them."""
        for path in paths:
            try:
                return self._send(method, path)
            except urllib.error.HTTPError as e:
                if e.code != 404 or path is paths[-1]:
                    raise

    def _entries(self, reply):
        out = [e for e in (entry(o, self.base) for o in reply.get("Items") or ()) if e]
        _known.update((e.play, e.watch) for e in out if e.play)
        return out

    def list(self, path):
        if not path:
            views = json.loads(self._first("GET", "/UserViews?userId={u}", "/Users/{u}/Views")).get("Items") or ()
            return [Entry("Continue watching", RESUME, True), Entry("Next up", NEXT, True)] + [
                Entry(o["Name"], f"{o.get('CollectionType') or 'folder'}/{o['Id']}", True, picture=e.picture)
                for o in views if o.get("CollectionType") not in NOT_VIDEO and (e := entry(o, self.base))]
        if path == RESUME:
            return self._entries(json.loads(self._first("GET", "/UserItems/Resume?userId={u}&mediaTypes=Video&limit=50", "/Users/{u}/Items/Resume?mediaTypes=Video&limit=50")))
        if path == NEXT:
            return self._entries(json.loads(self._send("GET", "/Shows/NextUp?userId={u}&limit=50")))
        # A library lists its films or shows whatever folders they are in; anything else lists what is directly in it.
        kind = {"movies": "Movie", "tvshows": "Series"}.get(path.split("/")[0])
        query = f"&recursive=true&includeItemTypes={kind}&sortBy=SortName" if kind else "&sortBy=ParentIndexNumber,IndexNumber,SortName"
        out, start = [], 0
        while start < LIMIT:
            page = json.loads(self._send("GET", f"/Items?userId={{u}}&parentId={quote(path.split('/')[-1])}{query}&sortOrder=Ascending&startIndex={start}&limit={PAGE}"))
            count = len(page.get("Items") or ())
            out += self._entries(page)
            start += count
            if not count or start >= page.get("TotalRecordCount", 0):
                break
        return out

    def item(self, item):
        return json.loads(self._first("GET", f"/Items/{item}?userId={{u}}", f"/Users/{{u}}/Items/{item}"))

    def report(self, item, seconds, paused, stopped):
        """The server marks a video watched by itself when it stops near the end."""
        self._send("POST", "/Sessions/Playing/Stopped" if stopped else "/Sessions/Playing/Progress", {
            "ItemId": item, "MediaSourceId": item.replace("-", ""), "PositionTicks": int(seconds * TICKS), "IsPaused": paused, "CanSeek": True, "PlayMethod": "DirectPlay"})

    def set_watched(self, item, watched):
        self._first("POST" if watched else "DELETE", f"/UserPlayedItems/{item}?userId={{u}}", f"/Users/{{u}}/PlayedItems/{item}")


def session(source):
    """Signed in; the same one for browsing, playing and downloads. Slow, and raises NeedsPassword."""
    base, user = base_of(source), source.get("user") or ""
    s = _sessions.get(base)
    if s is None or s._user != user:
        s = Session(source, _password(source))
        s.sign_in()
        _sessions[base] = s
    return s


def _for(address, sources):
    base, item = video(address)
    if base not in _sessions:
        source = next((s for s in sources if s["type"] == "JELLYFIN" and base_of(s) == base), None)
        if source is None:
            return None, item
        session(source)
    return _sessions[base], item


def refresh(address, sources):
    """Signs in and asks how far a video from the history was watched elsewhere."""
    s, item = _for(address, sources)
    if s and (e := entry(s.item(item), s.base)):
        _known[address] = e.watch


def set_watched(address, sources, watched):
    s, item = _for(address, sources)
    if s:
        s.set_watched(item, watched)


def adopt(address, store):
    """What the server knows takes the place of this phone's note when it is newer."""
    w = _known.pop(address, None)
    if w and w.duration and w.at > store.file(address).get("at", 0):
        store.set_position(address, w.duration if w.played else w.position, w.duration)


def report(address, seconds, paused, stopped=False):
    """Tells the server in the background, one at a time; other addresses are left alone."""
    found = video(address)
    s = _sessions.get(found[0]) if found else None
    if s:
        _reports.put((s, found[1], seconds, paused, stopped))


def flush(seconds=3):
    """Before the app closes: the last report still goes out."""
    done = threading.Event()
    _reports.put(done)
    done.wait(seconds)


def _reporter():
    while True:
        job = _reports.get()
        if isinstance(job, threading.Event):
            job.set()
            continue
        try:
            job[0].report(*job[1:])
        except Exception as e:  # it stays in this phone's own history
            print("Jellyfin was not told the position:", e)


threading.Thread(target=_reporter, daemon=True).start()
