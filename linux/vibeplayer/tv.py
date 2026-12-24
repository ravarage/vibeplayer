"""Plays a video on a TV in the same network (DLNA): the TV fetches the file from here and is steered from here. The rules of TvRemote, FileServer and
TvCast of the Android app. Without GTK, so the tests run without it."""
import http.server
import os
import queue
import re
import secrets
import socket
import threading
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field, replace
from html import escape
from urllib.error import HTTPError
from urllib.parse import urlsplit

from . import net

RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"
TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
FEATURES = "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
MIMES = {"mkv": "video/x-matroska", "mp4": "video/mp4", "m4v": "video/mp4", "webm": "video/webm", "avi": "video/x-msvideo", "ts": "video/mp2t", "m2ts": "video/mp2t",
         "mov": "video/quicktime", "mpg": "video/mpeg", "mpeg": "video/mpeg", "wmv": "video/x-ms-wmv", "flv": "video/x-flv", "3gp": "video/3gpp"}
CHUNK = 256 << 10
MAX_SUBTITLE = 2 << 20


def discover():
    """[(name, control address)] of the TVs that answer."""
    return [(name, control) for name, _, control in net.search(RENDERER, TRANSPORT)]


def mime(name):
    return MIMES.get(os.path.splitext(name.partition("?")[0])[1][1:].lower(), "video/mp4")


def clock(seconds):
    s = int(seconds)
    return f"{s // 3600}:{s // 60 % 60:02d}:{s % 60:02d}"


def seconds(text):
    """"1:02:03.5" as a number; None for NOT_IMPLEMENTED and the like."""
    found = re.fullmatch(r"(\d{1,6}):(\d{1,2}):(\d{1,2}(?:\.\d+)?)", text.strip())
    return int(found[1]) * 3600 + int(found[2]) * 60 + float(found[3]) if found else None


def byte_range(header, size):
    """(first, last) of a Range header; None for the whole file, False when it asks for bytes that do not exist."""
    found = re.fullmatch(r"bytes=(\d{0,18})-(\d{0,18})", (header or "").replace(" ", ""))
    if not found or found[0] == "bytes=-":
        return None
    if not found[1]:
        return (max(0, size - int(found[2])), size - 1) if int(found[2]) else False
    first, last = int(found[1]), min(int(found[2] or size), size - 1)
    return (first, last) if first <= last else False


class Remote:
    """A TV as something to steer. Every call waits for the TV."""

    def __init__(self, control):
        self.control = control

    def _call(self, action, **arguments):
        body = ('<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
                f's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:{action} xmlns:u="{TRANSPORT}"><InstanceID>0</InstanceID>'
                + "".join(f"<{k}>{escape(v)}</{k}>" for k, v in arguments.items()) + f"</u:{action}></s:Body></s:Envelope>")
        try:
            return ET.fromstring(net.fetch(self.control, body.encode(), {"Content-Type": 'text/xml; charset="utf-8"', "SOAPACTION": f'"{TRANSPORT}#{action}"'}))
        except HTTPError as e:
            found = re.search(r"<errorDescription>([^<]+)<", e.read(net.LIMIT).decode("utf-8", "replace"))
            raise OSError(found[1] if found else f"the TV answered {e.code}") from e
        except ET.ParseError as e:
            raise OSError("the TV sent something unreadable") from e

    def open(self, url, title, kind, subtitle=None):
        """There is no common way to name a subtitle: Samsung's, Panasonic's (also LG and Philips) and a second resource (Kodi and others) are all in it."""
        sub = escape(subtitle or "")
        self._call("SetAVTransportURI", CurrentURI=url, CurrentURIMetaData=(
            '<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" '
            'xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"' + (' xmlns:sec="http://www.sec.co.kr/" xmlns:pv="http://www.pv.com/pvns/"' if sub else "") + '><item id="0" parentID="-1" restricted="1">'
            f'<dc:title>{escape(title)}</dc:title><upnp:class>object.item.videoItem.movie</upnp:class>'
            f'<res protocolInfo="http-get:*:{kind}:{FEATURES}"' + (f' pv:subtitleFileUri="{sub}" pv:subtitleFileType="SRT"' if sub else "") + f'>{escape(url)}</res>'
            + (f'<res protocolInfo="http-get:*:text/srt:*">{sub}</res><sec:CaptionInfoEx sec:type="srt">{sub}</sec:CaptionInfoEx>' if sub else "") + '</item></DIDL-Lite>'))
        self.play()

    def play(self):
        self._call("Play", Speed="1")

    def pause(self):
        self._call("Pause")

    def stop(self):
        self._call("Stop")

    def seek(self, to):
        self._call("Seek", Unit="REL_TIME", Target=clock(to))

    def state(self):
        text = net.text_of(self._call("GetTransportInfo"), "CurrentTransportState")
        return {"PLAYING": "playing", "PAUSED_PLAYBACK": "paused", "STOPPED": "stopped", "NO_MEDIA_PRESENT": "stopped"}.get(text, "busy")

    def position(self):
        """(position, length), None for what the TV does not know."""
        reply = self._call("GetPositionInfo")
        return seconds(net.text_of(reply, "RelTime")), seconds(net.text_of(reply, "TrackDuration")) or None


class _Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    timeout = 15

    def log_message(self, *_):
        pass

    def _head(self, status, **headers):
        self.close_connection = True
        self.send_response(status)
        for k, v in {"Connection": "close", **{k.replace("_", "-"): v for k, v in headers.items()}}.items():
            self.send_header(k, str(v))

    def do_GET(self):
        path = urlsplit(self.path).path if self.path.startswith("http://") else self.path
        if self.server.subtitle and path == self.server.subtitle_path:
            self._head(200, Content_Type="text/srt", Content_Length=len(self.server.subtitle))
            self.end_headers()
            if self.command == "GET":
                self.wfile.write(self.server.subtitle)
            return None
        if path != self.server.path:
            self._head(404, Content_Length=0)
            return self.end_headers()
        with self.server.source() as file:
            size = file.size
            part = byte_range(self.headers.get("Range"), size)
            if part is False:
                self._head(416, Content_Length=0, Content_Range=f"bytes */{size}")
                return self.end_headers()
            first, last = part or (0, size - 1)
            self._head(206 if part else 200, Content_Type=self.server.kind, Accept_Ranges="bytes", Content_Length=last - first + 1)
            if part:
                self.send_header("Content-Range", f"bytes {first}-{last}/{size}")
            if self.server.subtitle:
                self.send_header("CaptionInfo.sec", self.server.subtitle_url)  # Samsung looks for it here
            self.send_header("transferMode.dlna.org", "Streaming")
            self.send_header("contentFeatures.dlna.org", FEATURES)
            self.end_headers()
            if self.command == "HEAD":
                return None
            file.start(first)
            left = last - first + 1
            while left > 0 and (data := file.read(min(CHUNK, left))):
                self.wfile.write(data)
                left -= len(data)
        return None

    do_HEAD = do_GET


class FileServer(http.server.ThreadingHTTPServer):
    """Hands one file (and its subtitle) to the TV, under an address with a random part, until it is closed. [source] is opened once per request."""
    daemon_threads = True

    def __init__(self, address, title, kind, source, subtitle=None):
        self.address_family = socket.AF_INET6 if ":" in address else socket.AF_INET
        super().__init__((address, 0), _Handler)
        end = re.sub(r"[^a-z0-9]", "", os.path.splitext(title)[1].lower())[:5]
        folder = f"/{secrets.token_hex(16)}"
        self.path, self.subtitle_path = f"{folder}/video" + (f".{end}" if end else ""), f"{folder}/video.srt"
        self.kind, self.source, self._clients = kind, source, set()
        host = f"http://{f'[{address}]' if ':' in address else address}:{self.server_address[1]}"
        self.url, self.subtitle, self.subtitle_url = host + self.path, subtitle, host + self.subtitle_path if subtitle else None
        threading.Thread(target=self.serve_forever, kwargs={"poll_interval": 0.1}, daemon=True).start()

    def process_request(self, request, client_address):
        self._clients.add(request)
        super().process_request(request, client_address)

    def shutdown_request(self, request):
        self._clients.discard(request)
        super().shutdown_request(request)

    def handle_error(self, request, client_address):
        """The TV hung up, or the file is gone."""

    def close(self):
        self.shutdown()
        for client in list(self._clients):
            try:
                client.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
        self.server_close()


class LocalFile:
    def __init__(self, path):
        self._file = open(path, "rb")
        self.size = os.fstat(self._file.fileno()).st_size

    def start(self, at):
        self._file.seek(at)

    def read(self, n):
        return self._file.read(n)

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self._file.close()


class WebFile:
    """A video behind a sign-in, or one whose server the TV may not reach: it goes through here."""

    def __init__(self, video):
        from . import downloads
        self._open = lambda at: downloads.open_web(net.Entry(video.title, "", play=video.path, agent=video.agent, referrer=video.referrer), at)
        self._stream, self.size = self._open(0)

    def start(self, at):
        if at:
            self._stream.close()
            self._stream, _ = self._open(at)

    def read(self, n):
        return self._stream.read(n)

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self._stream.close()


@dataclass(eq=False)
class Video:
    path: str                    # changes when the file is renamed: the TV may ask for more of it at any time
    title: str
    position: float = 0.0
    duration: float = 0.0
    agent: str = ""
    referrer: str = ""
    signed: bool = False         # its server knows us: the address alone is of no use, or tells a secret
    subtitle: str = ""           # the subtitle file chosen here
    encoding: str = ""           # of a subtitle file that is not Unicode, when the user named one


@dataclass(frozen=True)
class Status:
    tv: str
    video: Video
    position: float = field(default=0.0)
    duration: float = field(default=0.0)
    playing: bool = False
    started: bool = False
    control: str = ""
    finished: bool = False      # it played to its end; a TV that is told to stop with its own remote is somewhere in the middle

    @property
    def at_end(self):
        return self.started and self.duration > 0 and self.position >= min(self.duration - 10, self.duration * 0.95)


class Refused(OSError):
    def __str__(self):
        return "The TV cannot play this video"


def source_of(video):
    if "://" not in video.path:
        return LocalFile(video.path)
    if video.path.split("://")[0].lower() in ("http", "https"):
        return WebFile(video)
    raise OSError("This kind of address cannot be sent to a TV")


def _utf8(text, encoding):
    """As on Android (SubtitleCharset.kt): Unicode first, [encoding] only for what is clearly not."""
    for mark, name in ((b"\xff\xfe", "utf-16"), (b"\xfe\xff", "utf-16"), (b"", "utf-8"), (b"", encoding)):
        if name and text.startswith(mark):
            try:
                return text.decode(name).encode()
            except (UnicodeDecodeError, LookupError):
                pass
    return text


def subtitle_of(video):
    """The subtitle file as text a TV may know (SRT, in UTF-8); None for others, and when it cannot be read: the video matters more."""
    if not video.subtitle:
        return None
    try:
        # An address: next to a video on a web server.
        with net.open_url(video.subtitle) if "://" in video.subtitle else open(video.subtitle, "rb") as f:
            text = f.read(MAX_SUBTITLE + 1)
    except (OSError, ValueError) as e:
        print("no subtitle for the TV:", e)
        return None
    return _utf8(text, video.encoding) if len(text) <= MAX_SUBTITLE and re.search(rb"\d+:\d\d:\d\d[,.]\d+\s*-->", text[:4096].replace(b"\0", b"")) else None


class Cast:
    """The video on a TV; one at a time. [changed] is called from the working thread, [ended] with the last status when it is over."""
    END, START, FAILURES = 3, 20, 8

    def __init__(self, changed, ended, poll=1.0):
        self._changed, self._ended, self._poll = changed, ended, poll
        self.status = None
        self.error = None
        self.thread = None
        self._run = None         # the stop event and the orders of the video that plays
        self._lock = threading.Lock()

    def play(self, tv, control, video):
        self.stop()
        before = self.thread
        with self._lock:
            left, self.error = self.status, None
            self.status = Status(tv, video, video.position, video.duration, control=control)
            self._run = mine = (threading.Event(), queue.Queue())
        self.thread = threading.Thread(target=self._work, args=(before, control, video, *mine), daemon=True)
        self.thread.start()
        if left:
            self._ended(left)
        self._changed()

    def stop(self):
        """The TV hears of it a little later."""
        if run := self._run:
            run[0].set()
            run[1].put(None)

    def set_playing(self, on):
        if run := self._run:
            self._show(run[0], playing=on)
            run[1].put(lambda r: r.play() if on else r.pause())

    def seek_to(self, to):
        run, status = self._run, self.status
        if run and status:
            to = max(0.0, min(to, status.duration or to))
            self._show(run[0], position=to)
            run[1].put(lambda r: r.seek(to))

    def _show(self, stop, **values):
        """Only the video that plays now may say something."""
        with self._lock:
            if self._run and self._run[0] is stop and self.status:
                self.status = replace(self.status, **values)
        self._changed()

    def renamed(self, old, new):
        if self.status and self.status.video.path == old:
            self.status.video.path = new

    def deleted(self, path):
        if self.status and self.status.video.path == path:
            self.stop()

    def _work(self, before, control, video, stop, orders):
        if before:  # its last word to the TV is "stop", which must not reach the new video
            before.join()
        remote, server, why, last = Remote(control), None, None, None
        try:
            kind = mime(video.path if "." in video.path.rpartition("/")[2] else video.title)
            try:
                with source_of(video):  # says what is wrong here instead of on the TV
                    pass
                server = FileServer(_address_towards(urlsplit(control).hostname), video.title, kind, lambda: source_of(video), subtitle_of(video))
                url = server.url
            except ValueError:  # a stream has no size: the TV fetches it itself, unless that would give the TV a sign-in
                if video.signed or "@" in urlsplit(video.path).netloc:
                    raise
                url = video.path
            remote.open(url, video.title, kind, server.subtitle_url if server else None)
            self._follow(remote, video, stop, orders)
        except (OSError, ValueError) as e:
            why = str(getattr(e, "reason", None) or getattr(e, "strerror", None) or e)
        finally:
            try:
                remote.stop()
            except (OSError, ValueError):
                pass
            if server:
                server.close()
            with self._lock:
                if self._run and self._run[0] is stop:
                    last, self.status, self.error, self._run = self.status, None, None if stop.is_set() else why, None
            if last:
                self._ended(replace(last, finished=last.at_end and not why and not stop.is_set()))
            self._changed()

    def _follow(self, remote, video, stop, orders):
        start, failures, stopped, started = video.position, 0, 0, False
        while not stop.is_set():
            try:
                order = orders.get(timeout=self._poll)
            except queue.Empty:
                order = None
            if stop.is_set():
                return
            try:
                if order:
                    try:
                        order(remote)
                    except OSError as e:  # some TVs refuse to pause or to seek
                        print("TV refused:", e)
                    if not orders.empty():
                        continue
                state = remote.state()
                failures = 0
                if state == "playing" and start > 0:  # before that a TV has nothing to seek in
                    to, start = start, 0
                    try:
                        remote.seek(to)
                    except OSError:
                        pass
                    continue
                if state == "stopped":
                    stopped += 1
                    if stopped < (self.END if started else self.START):
                        continue
                    if not started:
                        raise Refused
                    return
                stopped = 0
                position, duration = remote.position()
                if not orders.empty():  # the user has already moved on
                    continue
                now, known = self.status, position is not None and not start and (position > 0 or started)
                started = started or state == "playing"
                if now:
                    self._show(stop, position=position if known else now.position, duration=duration or now.duration, started=started,
                               playing=now.playing if state == "busy" else state == "playing")
            except Refused:
                raise
            except OSError:
                failures += 1
                if failures >= self.FAILURES:
                    raise


def _address_towards(host):
    """Our address in the network of [host]; nothing is sent."""
    family = socket.getaddrinfo(host, 9, type=socket.SOCK_DGRAM)[0]
    with socket.socket(family[0], socket.SOCK_DGRAM) as s:
        s.connect(family[4])
        return s.getsockname()[0].partition("%")[0]
