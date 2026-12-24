"""A TV as the app sees one: calls in, the file fetched over HTTP. Its clock moves one second per question."""
import http.server
import threading
import urllib.request
import xml.etree.ElementTree as ET
from html import escape

from vibeplayer import net, tv


class FakeTv:
    def __init__(self, plays=True, seconds=100):
        self.plays, self.seconds = plays, seconds
        self.calls, self.fetched, self.uri, self.metadata, self.at, self.state = [], b"", "", "", 0, "NO_MEDIA_PRESENT"
        fake = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def _answer(self, code, text):
                self.send_response(code)
                self.send_header("Content-Length", str(len(text.encode())))
                self.end_headers()
                self.wfile.write(text.encode())

            def do_GET(self):
                self._answer(200, '<root xmlns="urn:schemas-upnp-org:device-1-0"><device><friendlyName>Living room</friendlyName><serviceList>'
                                  '<service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType><controlURL>/rc</controlURL></service>'
                                  f'<service><serviceType>{tv.TRANSPORT}</serviceType><controlURL>/av</controlURL></service></serviceList></device></root>')

            def do_POST(self):
                body = self.rfile.read(int(self.headers["Content-Length"])).decode()
                self._answer(*fake.action(self.headers["SOAPACTION"].strip('"').rpartition("#")[2], ET.fromstring(body)))
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.place = f"http://127.0.0.1:{self.server.server_port}/d.xml"
        self.control = f"http://127.0.0.1:{self.server.server_port}/av"

    def __enter__(self):
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        return self

    def __exit__(self, *_):
        self.server.shutdown()
        self.server.server_close()

    def action(self, name, call):
        out = ""
        if name == "SetAVTransportURI":
            self.uri, self.at, self.state = net.text_of(call, "CurrentURI"), 0, "STOPPED"
            self.metadata = net.text_of(call, "CurrentURIMetaData")
            self.calls.append("open " + net.text_of(ET.fromstring(net.text_of(call, "CurrentURIMetaData")), "title"))
        elif name == "Play":
            self.calls.append("play")
            if self.plays:
                if self.state == "STOPPED":
                    with urllib.request.urlopen(self.uri, timeout=5) as reply:
                        self.fetched = reply.read()
                self.state = "PLAYING"
        elif name == "Pause":
            self.calls.append("pause")
            self.state = "PAUSED_PLAYBACK"
        elif name == "Stop":
            self.calls.append("stop")
            self.state = "STOPPED"
        elif name == "Seek":
            if self.state not in ("PLAYING", "PAUSED_PLAYBACK"):
                return 500, f"<e><errorDescription>{escape('Transition not available')}</errorDescription></e>"
            self.calls.append("seek " + net.text_of(call, "Target"))
            self.at = int(tv.seconds(net.text_of(call, "Target")))
        elif name == "GetTransportInfo":
            if self.state == "PLAYING":
                self.at += 1
                if self.at >= self.seconds:
                    self.state = "STOPPED"
            out = f"<CurrentTransportState>{self.state}</CurrentTransportState>"
        elif name == "GetPositionInfo":
            out = f"<TrackDuration>{tv.clock(self.seconds)}</TrackDuration><RelTime>{tv.clock(self.at)}</RelTime>"
        return 200, f'<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:R xmlns:u="{tv.TRANSPORT}">{out}</u:R></s:Body></s:Envelope>'
