"""As much of a Jellyfin server as the app uses, with its field names (FakeJellyfin.kt)."""
import http.server
import json
import threading
import time
from urllib.parse import parse_qs, urlsplit


class FakeJellyfin:
    def __init__(self, video=b"", picture=b"", old=False, seconds=1440):
        self.video, self.picture, self.old, self.token, self.sign_ins, self.requests = video, picture, old, "t1", 0, []
        self.slow = 0            # seconds it takes to answer what was watched
        self.episode = {"Id": "e1", "Name": "Pilot & more", "Type": "Episode", "MediaType": "Video", "IsFolder": False, "SeriesName": "Show", "SeriesId": "s1",
                        "SeriesPrimaryImageTag": "st", "ParentIndexNumber": 1, "IndexNumber": 2, "RunTimeTicks": seconds * 10_000_000,
                        "UserData": {"PlaybackPositionTicks": seconds * 5_000_000, "Played": False, "LastPlayedDate": "2026-01-02T03:04:05.1234567Z"}}
        test = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def answer(self):
                test.answer(self)
            do_GET = do_POST = do_DELETE = answer

            def log_message(self, *_):
                pass
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.address = f"http://127.0.0.1:{self.server.server_port}/jf"

    def close(self):
        self.server.shutdown()
        self.server.server_close()

    def said(self, part):
        return [r for r in self.requests if part in r[1]]

    def answer(self, x):
        parts = urlsplit(x.path)
        path, query = parts.path.removeprefix("/jf"), {k: v[0] for k, v in parse_qs(parts.query).items()}
        body = json.loads(x.rfile.read(int(x.headers.get("Content-Length") or 0)) or "null")
        self.requests.append((x.command, path, body))
        auth = x.headers.get("Authorization") or ""
        if "/Sessions/" in path:
            time.sleep(self.slow)
        if path.endswith("/Images/Primary"):
            return self.reply(x, 200, self.picture)
        if path.endswith("/stream"):
            start = int((x.headers.get("Range") or "bytes=0-")[6:].split("-")[0])
            size = len(self.video)
            return self.reply(x, 206, self.video[start:], {"Content-Range": f"bytes {start}-{size - 1}/{size}", "Content-Type": "video/x-matroska"})
        if path == "/Users/AuthenticateByName":
            if body["Pw"] != "right" or "DeviceId=" not in auth:
                return self.reply(x, 401)
            self.sign_ins += 1
            return self.reply(x, 200, {"User": {"Id": "u1"}, "AccessToken": self.token})
        if f'Token="{self.token}"' not in auth:
            return self.reply(x, 401)
        found = None if self.old and path.startswith(("/UserViews", "/UserItems", "/UserPlayedItems")) else self.find(x.command, path, query)
        self.reply(x, 404 if found is None else 200, found or b"")

    def find(self, method, path, query):
        def items(*rows, total=None):
            return {"Items": rows, "TotalRecordCount": len(rows) if total is None else total}
        if method != "GET":
            return {"ok": True}
        if path in ("/UserViews", "/Users/u1/Views"):
            return items({"Id": "lib1", "Name": "Shows", "Type": "CollectionFolder", "IsFolder": True, "CollectionType": "tvshows"},
                         {"Id": "lib2", "Name": "Films", "Type": "CollectionFolder", "IsFolder": True, "CollectionType": "movies", "ImageTags": {"Primary": "x"}},
                         {"Id": "lib3", "Name": "Songs", "Type": "CollectionFolder", "IsFolder": True, "CollectionType": "music"})
        if path.endswith(("/Resume", "/NextUp")):
            return items(self.episode)
        if path == "/Items" and query["parentId"] == "lib2":
            start = int(query["startIndex"])
            return items(*({"Id": f"f{i}", "Name": f"Film {i}", "Type": "Movie", "MediaType": "Video", "IsFolder": False, "ProductionYear": 2021, "RunTimeTicks": 60_000_000_000,
                            "ImageTags": {"Primary": "tag"}, "UserData": {"PlaybackPositionTicks": i * 20_000_000_000, "Played": i == 0, "LastPlayedDate": "2026-01-02T03:04:05Z"}}
                           for i in range(start, min(start + 2, 3))), total=3)
        if path == "/Items" and query["parentId"] == "lib1":
            return items({"Id": "s1", "Name": "Show", "Type": "Series", "IsFolder": True, "ImageTags": {"Primary": "tag"}, "UserData": {"UnplayedItemCount": 7}})
        if path == "/Items":
            return items(self.episode, {"Id": "e9", "Name": "Missing", "Type": "Episode", "MediaType": "Video", "LocationType": "Virtual", "IsFolder": False})
        return self.episode if path.endswith("/Items/e1") else None

    @staticmethod
    def reply(x, code, body=b"", headers=None):
        data = body if isinstance(body, bytes) else json.dumps(body).encode()
        x.send_response(code)
        for key, value in {"Content-Type": "application/json", **(headers or {}), "Content-Length": str(len(data))}.items():
            x.send_header(key, value)
        x.end_headers()
        try:
            x.wfile.write(data)
        except OSError:
            pass
