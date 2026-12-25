"""Network sources: channel lists, web folders and DLNA servers (the rules of app/.../net/*.kt). SFTP, SMB, FTP and WebDAV go through GVfs."""
import re
import socket
import time
import urllib.request
import xml.etree.ElementTree as ET
from base64 import b64encode
from dataclasses import dataclass
from html import unescape
from http.client import HTTPException
from os.path import splitext
from urllib.parse import quote, unquote, urljoin, urlsplit

from .library import SUBTITLE, VIDEO, natural

LIMIT = 20 << 20
TYPES = {"SFTP": "SFTP (SSH)", "SMB": "SMB / Windows share", "FTP": "FTP", "WEBDAV": "WebDAV (Nextcloud, NAS)", "HTTP": "Web folder (HTTP listing)",
         "DLNA": "DLNA / UPnP media server", "M3U": "M3U playlist (IPTV)", "JELLYFIN": "Jellyfin"}
ICONS = {"SFTP": "security", "SMB": "computer", "FTP": "folder-open", "WEBDAV": "cloud", "HTTP": "language", "DLNA": "cell-tower", "M3U": "live-tv", "JELLYFIN": "movie"}
URL_TYPES = ("WEBDAV", "HTTP", "DLNA", "M3U", "JELLYFIN")
PORTS = {"SFTP": 22, "SMB": 445, "FTP": 21}
# mpv also has schemes that run or read local things: only network addresses are opened from a link or a list.
SCHEMES = ("http", "https", "rtsp", "rtsps", "rtmp", "rtmps", "rtp", "udp", "srt", "mms", "ftp", "ftps")
CONTENT_DIRECTORY = "urn:schemas-upnp-org:service:ContentDirectory:"


def failure_text(error, path):
    """mpv's reason for not playing something, in words that help; the same as playErrorText of the Android app."""
    if error == "loading failed":
        online = "/gvfs/" in path or "://" in path and not path.startswith("file:")
        return "The server does not answer, or the video is no longer there" if online else "The file is gone or cannot be read"
    return {"unrecognized file format": "This is not a video, or the file is damaged",
            "no audio or video data played": "There is no picture or sound in this file that can be played"}.get(error, f"Cannot play this: {error}")


@dataclass(frozen=True)
class Watch:
    """What a server knows about how far a video was watched, in seconds; [at] says whether that is newer than this phone's own note."""
    position: float
    duration: float
    played: bool
    at: float


@dataclass(frozen=True)
class Entry:
    name: str
    path: str
    folder: bool = False
    play: str = ""
    size: int = 0
    group: str = ""
    live: bool = False
    agent: str = ""
    referrer: str = ""
    label: str = ""              # a shorter name for the list it is in (an episode without its show)
    detail: str = ""
    picture: str = ""
    poster: bool = False         # the picture is an upright one
    watch: Watch = None


def is_link(text):
    try:
        return "://" in text and urlsplit(text).scheme in SCHEMES
    except ValueError:  # "http://[x"
        return False


class _Redirect(urllib.request.HTTPRedirectHandler):
    """The sign-in stays with the server it is for."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        new = super().redirect_request(req, fp, code, msg, headers, newurl)
        if new is not None and _origin(urlsplit(req.full_url)) != _origin(urlsplit(newurl)):
            new.remove_header("Authorization")
        return new


_opener = urllib.request.build_opener(_Redirect)


def hide_sign_in(text):
    """[text] for the log: user:password@ of an address is left out."""
    return re.sub(r"(://)[^/?#\s'\"]*@", r"\1***@", text)


def open_url(url, data=None, headers=None, method=None):
    """The reply to a web request, still to be read."""
    if urlsplit(url).scheme not in ("http", "https"):
        raise ValueError("only http and https addresses work here")
    headers = {"User-Agent": "VibePlayer", **(headers or {})}
    sign_in, at, server = urlsplit(url).netloc.rpartition("@")
    if at:  # "http://me:secret@host/"
        user, _, password = sign_in.partition(":")
        headers["Authorization"] = "Basic " + b64encode(f"{unquote(user)}:{unquote(password)}".encode()).decode()
        url = urlsplit(url)._replace(netloc=server).geturl()
    try:
        return _opener.open(urllib.request.Request(url, data=data, headers=headers, method=method), timeout=15)
    except HTTPException as e:  # no OSError by itself
        raise OSError(f"the server sent something unreadable: {e!r}") from e


def fetch(url, data=None, headers=None, method=None):
    with open_url(url, data, headers, method) as reply:
        try:
            body = reply.read(LIMIT + 1)
        except HTTPException as e:
            raise OSError("the server broke off in the middle") from e
        if len(body) > LIMIT:
            raise ValueError("the answer is too large")
        try:
            return body.decode(reply.headers.get_content_charset() or "utf-8", "replace")
        except LookupError:  # a character set nobody knows
            return body.decode("utf-8", "replace")


# Channel lists

def is_stream(text):
    """An HLS stream, not a list of channels."""
    return any(line.startswith(("#EXT-X-TARGETDURATION", "#EXT-X-STREAM-INF", "#EXT-X-MEDIA-SEQUENCE")) for line in text.splitlines())


def parse_m3u(text, base=""):
    out, name, group, running, agent, referrer = [], "", "", "", "", ""
    for line in text.replace("\ufeff", "").splitlines():
        line = line.strip()
        upper = line.upper()
        if upper.startswith("#EXTINF"):
            attrs = {k.lower(): v for k, v in re.findall(r'(?<![\w-])([\w-]{1,64})="([^"]*)"', line)}
            # The name is after the last comma outside quotes.
            name = re.sub(r'"[^"]*"', "", line).partition(",")[2].strip() or attrs.get("tvg-name", "")
            group, agent, referrer = attrs.get("group-title", ""), attrs.get("http-user-agent", agent), attrs.get("http-referrer", referrer)
        elif upper.startswith("#EXTGRP:"):
            running = line[8:].strip()
        elif upper.startswith("#EXTVLCOPT:"):
            key, _, value = line[11:].partition("=")
            agent = value if key.strip().lower() == "http-user-agent" else agent
            referrer = value if key.strip().lower() in ("http-referrer", "http-referer") else referrer
        elif line and not line.startswith("#"):
            try:
                url = urljoin(base, line) if base else line
                path = urlsplit(url).path
            except ValueError:  # one bad address does not hide the other channels
                url = path = ""
            if is_link(url):
                live = splitext(path)[1].lower() not in VIDEO - {".ts"}
                out.append(Entry(name or unquote(path.rsplit("/", 1)[-1]) or url, url, play=url, group=group or running, live=live, agent=agent, referrer=referrer))
            name = group = agent = referrer = ""
    return out


# Web folders

def _origin(url):
    return url.scheme, url.hostname, url.port or (443 if url.scheme == "https" else 80)


def parse_index(html, folder):
    """Direct children of [folder] on the same server; hidden files, parent and sort links are dropped."""
    folder = folder.rstrip("/") + "/"
    base = urlsplit(folder)
    out = {}
    for quoted in re.findall(r"""<a\s[^<>]*?href\s*=\s*("[^"]*"|'[^']*')""", html, re.I):
        href = unescape(quoted[1:-1].strip())  # Apache leaves the ' of "It's" as it is and writes & as &amp;
        try:
            url = urljoin(folder, href)
            parts = urlsplit(url)
            here = parts.scheme in ("http", "https") and _origin(parts) == _origin(base) and parts.path.startswith(base.path)
        except ValueError:  # "http://[x": one bad link does not hide the others
            continue
        rest = parts.path[len(base.path):]
        if not href or "?" in href or "#" in href or not here or "/" in rest.rstrip("/"):
            continue
        name, sub = unquote(rest.rstrip("/")), rest.endswith("/")
        if name and not name.startswith(".") and (sub or splitext(name)[1].lower() in VIDEO | SUBTITLE | {".m3u", ".m3u8"}):
            out[url] = Entry(name, url, folder=sub, play="" if sub else url)
    return in_order(out.values())


def in_order(entries):
    return sorted(entries, key=lambda e: (not e.folder, natural(e.name)))


# DLNA

def parse_xml(text):
    """Titles with a bare "&" or a control character are common in the lists of small servers: those are put right."""
    try:
        return ET.fromstring(text)
    except ET.ParseError:
        repaired = re.sub(r"[\x00-\x08\x0b\x0c\x0e-\x1f]", "", re.sub(r"&(?!(?:amp|lt|gt|quot|apos|#\d{1,7}|#x[0-9a-fA-F]{1,6});)", "&amp;", text))
        return ET.fromstring(repaired)


def _tag(element):
    return element.tag.rsplit("}", 1)[-1]


def _find(element, name):
    return next((e for e in element.iter() if _tag(e) == name), None)


def text_of(element, name):
    found = _find(element, name)
    return (found.text or "").strip() if found is not None else ""


def discover():
    """[(name, description address)] of the media servers that answer on this network."""
    return [(name, place) for name, place, _ in search("urn:schemas-upnp-org:device:MediaServer:1", CONTENT_DIRECTORY)]


def search(device, service, seconds=3):
    """[(name, description address, control address)] of the devices of this kind."""
    query = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n"
             f"ST: {device}\r\n\r\n").encode()
    places = []
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        for _ in range(2):  # one may get lost on Wi-Fi
            s.sendto(query, ("239.255.255.250", 1900))
        end = time.monotonic() + seconds
        try:
            while (left := end - time.monotonic()) > 0:  # for all answers together: a device that never stops sending is not waited for
                s.settimeout(left)
                found = re.search(r"(?im)^location:\s*(\S+)", s.recv(4096).decode("utf-8", "replace"))
                if found and found.group(1) not in places:
                    places.append(found.group(1))
        except OSError:
            pass
    out = []
    for place in places:
        try:
            name, control = describe(fetch(place), place, service)
            out.append((name, place, control))
        except (OSError, ValueError, ET.ParseError):
            pass
    return out


def describe(xml, location, kind=CONTENT_DIRECTORY):
    """(name, control address) from a device description. [kind] may end with its version, which is not compared."""
    root = parse_xml(xml)
    for service in root.iter():
        if _tag(service) == "service" and text_of(service, "serviceType").startswith(kind.rstrip("0123456789")):
            return text_of(root, "friendlyName"), urljoin(text_of(root, "URLBase") or location, text_of(service, "controlURL"))
    raise ValueError("this device shares no media")


def parse_browse(soap):
    """(entries, returned, total) of a Browse reply, whose Result is a DIDL-Lite document as text."""
    reply = parse_xml(soap)
    out = []
    didl = text_of(reply, "Result")
    for e in parse_xml(didl) if didl else ():
        if _tag(e) == "container":
            out.append(Entry(text_of(e, "title") or e.get("id", ""), e.get("id", ""), folder=True))
        elif _tag(e) == "item":
            places = [r for r in e if _tag(r) == "res" and (r.text or "").strip()]
            video = next((r for r in places if ((r.get("protocolInfo") or "").split(":") + ["", "", ""])[2].startswith("video/")), None)
            if video is None and places and text_of(e, "class").startswith("object.item.videoItem"):
                video = places[0]
            if video is not None and is_link(video.text.strip()):
                size = video.get("size") or ""
                out.append(Entry(text_of(e, "title"), e.get("id", ""), play=video.text.strip(), size=int(size) if size.isdecimal() else 0))
    return out, int(text_of(reply, "NumberReturned") or 0), int(text_of(reply, "TotalMatches") or 0)


def browse_dlna(location, folder, limit=5000):
    _, control = describe(fetch(location), location)
    out = []
    start = 0
    while start < limit:
        body = (f'<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
                f's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:Browse xmlns:u="{CONTENT_DIRECTORY}1">'
                f'<ObjectID>{folder.replace("&", "&amp;").replace("<", "&lt;")}</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag><Filter>*</Filter>'
                f'<StartingIndex>{start}</StartingIndex><RequestedCount>200</RequestedCount><SortCriteria></SortCriteria></u:Browse></s:Body></s:Envelope>')
        entries, returned, total = parse_browse(fetch(control, body.encode(), {"Content-Type": 'text/xml; charset="utf-8"',
                                                                               "SOAPACTION": f'"{CONTENT_DIRECTORY}1#Browse"'}))
        out += entries
        start += returned
        if not returned or 0 < total <= start:  # a total of 0 is "not known"
            break
    return out


def browse(source, path):
    """The entries of a folder of an HTTP, DLNA or M3U source. Slow: call it off the main thread."""
    kind = source["type"]
    if kind == "DLNA":
        return browse_dlna(source["host"], path or "0")
    if kind == "HTTP":
        return parse_index(fetch(path or source["host"]), path or source["host"])
    address = path or source["host"]
    if "://" in address:
        text = fetch(address)
    else:
        with open(address, encoding="utf-8", errors="replace") as f:
            text = f.read(LIMIT)
    if is_stream(text) and "://" in address:
        return [Entry(source["name"], address, play=address, live=True)]
    return parse_m3u(text, address if "://" in address else "")


def tidied(source):
    """A server name typed as a whole address, "sftp://me:secret@nas:2222/films" or only a part of that, taken apart (NetSource.tidied). Fields that are
    filled in win. The password is dropped: it is asked for when the source opens, and must not be written to the disk."""
    if source["type"] not in PORTS:
        return source
    typed = source["host"].strip()
    if typed.startswith("\\\\"):
        typed = typed.replace("\\", "/")
    scheme = re.match(r"(?:[A-Za-z][A-Za-z0-9+.-]*://)?", typed)[0]
    whole = typed[len(scheme):].lstrip("/")
    sign, _, place = whole.rpartition("@")
    if not sign or "/" in sign and ":" not in sign:
        sign, place = "", whole
    server = place.partition("/")[0]
    path = place[len(server):]
    plain = unquote if scheme else str
    numbered = re.fullmatch(r"(\[[^]]+]|[^:]+):(\d{1,5})", server)
    return {**source, "host": numbered[1] if numbered else server, "port": source.get("port") or (int(numbered[2]) if numbered else 0),
            "path": source.get("path") or (plain(path) if path != "/" else ""), "user": source.get("user") or plain(sign.partition(":")[0])}


def gio_uri(source):
    """The GVfs address of an SFTP, SMB, FTP or WebDAV source."""
    host, user = source["host"].strip(), source.get("user") or ""
    if source["type"] == "WEBDAV":
        parts = urlsplit(host)
        name = f"{quote(user, safe='')}@" if user and "@" not in parts.netloc else ""
        return f"{'davs' if parts.scheme == 'https' else 'dav'}://{name}{parts.netloc}{parts.path}"
    domain, _, user = user.rpartition("\\")
    name = (f"{quote(domain, safe='')};" if domain else "") + (f"{quote(user, safe='')}@" if user else "")
    port = f":{int(source['port'])}" if source.get("port") else ""
    return f"{source['type'].lower()}://{name}{host}{port}/{quote((source.get('path') or '').strip('/'))}"
