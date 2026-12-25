import errno
import contextlib
import random
import socket
import subprocess
import http.server
import io
import json
import os
import re
import shutil
import sys
import tempfile
import threading
import time
import unittest
import unittest.mock
import urllib.request
import xml.etree.ElementTree as ET
from urllib.error import HTTPError
from xml.sax.saxutils import escape

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "../tools"))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from fake_jellyfin import FakeJellyfin  # noqa: E402
from fake_tv import FakeTv  # noqa: E402
from vibeplayer import downloads, hardware as hw, jellyfin, library, net, passwords, policy, sound, store, theme, thumbs, tracks, tv, zoom  # noqa: E402
from vibeplayer.crashguard import CrashGuard  # noqa: E402
from vibeplayer.policy import Sample  # noqa: E402
from vibeplayer.store import DEFAULTS, Store  # noqa: E402

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../..")


def read(path):
    with open(os.path.join(ROOT, path), encoding="utf-8") as f:
        return f.read()


def fourcc(s):
    return int.from_bytes(s, "little")


def device(caps, output=(), capture=(), size=(3840, 2160), discrete=False):
    """A fake kernel driver: answers the three questions read_device asks."""
    def ioctl(_fd, request, arg):
        if request == hw.QUERYCAP:
            arg.capabilities, arg.device_caps = caps | 0x80000000, caps
        elif request == hw.ENUM_FMT:
            formats = output if arg.type == 10 else ()
            if arg.index >= len(formats):
                raise OSError(errno.EINVAL, "end")
            arg.pixelformat = fourcc(formats[arg.index])
        elif request == hw.ENUM_FRAMESIZES:
            if not size or arg.index > 0:
                raise OSError(errno.EINVAL, "end")
            if discrete:
                arg.type, arg.size[0], arg.size[1] = 1, *size
            else:
                arg.type, arg.size[1], arg.size[4] = 3, *size
    return ioctl


class Hardware(unittest.TestCase):
    def test_ioctl_numbers_match_the_kernel_header(self):
        self.assertEqual((hw.QUERYCAP, hw.ENUM_FMT, hw.ENUM_FRAMESIZES), (0x80685600, 0xC0405602, 0xC02C564A))

    def test_qualcomm_venus(self):
        found = hw.read_device(0, device(0x4000, [b"H264", b"HEVC", b"VP90", b"MPG2"]))
        self.assertEqual([d.codec for d in found], ["h264", "hevc", "vp9", "mpeg2video"])
        self.assertFalse(any(d.stateless for d in found))
        self.assertEqual(policy.hwdec_option({d.codec: d for d in found}), "v4l2m2m-copy,auto-safe")

    def test_stateless(self):
        found = hw.read_device(0, device(0x4000, [b"S264", b"AV1F"], size=(1920, 1088), discrete=True))
        self.assertEqual(found, [hw.Decoder("h264", True, 1920, 1088), hw.Decoder("av1", True, 1920, 1088)])
        self.assertEqual(policy.hwdec_option({d.codec: d for d in found}), "v4l2request,v4l2request-copy,drm,drm-copy,auto-safe")

    def test_ffmpeg_with_the_stateless_decoders(self):
        self.assertTrue(hw.ffmpeg_reads_frames("--enable-gpl --enable-v4l2-request --enable-libdrm"))
        self.assertFalse(hw.ffmpeg_reads_frames("--enable-gpl --enable-v4l2-m2m"))

    def test_cameras_and_encoders_are_not_decoders(self):
        self.assertEqual(hw.read_device(0, device(0x1, [b"H264"])), [])
        self.assertEqual(hw.read_device(0, device(0x4000, [b"NV12"])), [])

    def test_unknown_size_and_upright_clips(self):
        self.assertTrue(hw.Decoder("h264", False).supports(3840, 2160))
        d = hw.Decoder("h264", False, 1920, 1088)
        self.assertTrue(d.supports(1080, 1920))
        self.assertFalse(d.supports(3840, 2160))


class Policy(unittest.TestCase):
    d = {"h264": hw.Decoder("h264", False, 1920, 1088)}

    def pick(self, samples, w=1920, h=1080):
        return policy.choose("c", samples, "h264", w, h, self.d)

    def test_moves_on_when_it_stutters_and_keeps_the_best(self):
        self.assertEqual(self.pick({}), "hw")
        self.assertEqual(self.pick({}, 3840, 2160), "sw")
        self.assertEqual(self.pick({"c|hw": Sample(300, 30)}), "hw")      # too little to judge
        self.assertEqual(self.pick({"c|hw": Sample(300, 100)}), "sw")     # hopeless at once
        self.assertEqual(self.pick({"c|hw": Sample(2000, 100)}), "sw")
        self.assertEqual(self.pick({"c|hw": Sample(2000, 100), "c|sw": Sample(2000, 900)}), "hw")
        self.assertEqual(self.pick({"c|hw": Sample(2000, 5)}), "hw")

    def test_window(self):
        self.assertEqual(policy.window(10, 10, 5, 8, 24, 1.0), (240, 3))
        for bad in ((10, 90, 5, 8, 24, 1.0), (10, 3, 5, 8, 24, 1.0), (10, 10, 8, 5, 24, 1.0), (10, 20, 5, 8, 24, 2.0), (10, 10, 5, 8, None, 1.0)):
            self.assertIsNone(policy.window(*bad))

    def test_a_b_repeat(self):
        """The same cases as AbLoopTest.kt."""
        self.assertEqual(policy.next_loop(None, None, 1), (1, None))
        self.assertEqual(policy.next_loop(1, None, 5), (1, 5))
        self.assertEqual(policy.next_loop(1, 5, 9), (None, None))
        self.assertEqual(policy.next_loop(8, None, 2), (2, 8))
        self.assertEqual(policy.next_loop(3, None, 3), (3, None))

    def test_same_limits_as_android(self):
        path = os.path.join(os.path.dirname(__file__), "../../player/src/main/java/com/vibeplayer/player/PlaybackTuning.kt")
        with open(path) as f:
            text = f.read().replace("_", "")
        for name, value in (("ENOUGHFRAMES", "1500L"), ("FEWFRAMES", "240L"), ("FADEFRAMES", "30000L"), ("HOPELESSRATE", "0.25"), ("GOODRATE", "0.01")):
            self.assertIn(f"{name} = {value}", text)
        self.assertEqual((policy.ENOUGH_FRAMES, policy.FEW_FRAMES, policy.FADE_FRAMES, policy.HOPELESS_RATE, policy.GOOD_RATE), (1500, 240, 30000, 0.25, 0.01))


class Version(unittest.TestCase):
    def test_same_version_as_android(self):
        from vibeplayer import VERSION
        with open(os.path.join(os.path.dirname(__file__), "../../app/build.gradle.kts")) as f:
            self.assertIn(f'versionName = "{VERSION}"', f.read())


class Files(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def test_subtitles_beside_a_network_video(self):
        files = [(n, "http://h/" + n) for n in ("Ep01.en.srt", "ep01.ASS", "Ep01.mkv", "Ep010.srt", "Ep02.mkv", "Movie.2020.mp4", "Movie.2020.vtt", "Ep02.txt", ".srt")]
        self.assertEqual(library.subtitles_beside(files), {"http://h/Ep01.mkv": ["http://h/ep01.ASS", "http://h/Ep01.en.srt"], "http://h/Movie.2020.mp4": ["http://h/Movie.2020.vtt"]})

    def test_order_and_neighbours(self):
        d = self.tmp.name
        for n in ("Ep 10.mkv", "Ep 2.mkv", "Ep 2.srt", ".hidden.mkv", "50% done.mp4"):
            open(os.path.join(d, n), "w").close()
        self.assertEqual([os.path.basename(v) for v in library.videos_in(d)], ["50% done.mp4", "Ep 2.mkv", "Ep 10.mkv"])
        found = library.videos_in(d)
        self.assertTrue(library.neighbour_in(found, os.path.join(d, "Ep 2.mkv"), 1).endswith("Ep 10.mkv"))
        self.assertIsNone(library.neighbour_in(found, os.path.join(d, "Ep 10.mkv"), 1))
        os.symlink(os.path.join(d, "gone.mkv"), os.path.join(d, "link.mkv"))
        os.mkdir(os.path.join(d, "folder.mkv"))
        self.assertEqual(len(library.videos_in(d)), 3, "one that cannot be read does not hide the others")
        self.assertEqual(len(library.scan([d, d])), 1)
        self.assertEqual(library.scan(["/nonexistent"]), [])

    def test_a_server_is_not_asked_whether_a_video_is_there(self):
        d = self.tmp.name
        open(os.path.join(d, "a.mkv"), "w").close()
        os.makedirs(os.path.join(d, "gvfs", "smb-share:server=nas,share=films"))
        there = [p for p in (d + "/a.mkv", d + "/b.mkv", "http://h/c.mkv", d + "/gvfs/smb-share:server=nas,share=films/Kids/d.mkv", d + "/gvfs/sftp:host=away/e.mkv",
                             "/nonexistent/gvfs/sftp:host=nas/f.mkv") if library.present(p)]
        self.assertEqual([os.path.basename(p) for p in there], ["a.mkv", "c.mkv", "d.mkv"])

    def test_log_hides_the_sign_in(self):
        self.assertEqual(net.hide_sign_in("Failed to open https://user:p@w@nas:1/a@b.mkv."), "Failed to open https://***@nas:1/a@b.mkv.")
        self.assertEqual(net.hide_sign_in("Failed to open http://tv/@one/1.m3u8"), "Failed to open http://tv/@one/1.m3u8")

    def test_decoder_ways(self):
        every, two = [policy.HARDWARE, policy.COPY, policy.SOFTWARE], [policy.HARDWARE, policy.SOFTWARE]
        self.assertEqual(policy.ways("drm", policy.HARDWARE, False, 1920 * 1080), every)
        self.assertEqual(policy.ways("drm-copy", policy.COPY, False, 1920 * 1080), every)
        self.assertEqual(policy.ways(None, policy.SOFTWARE, False, 0), every)
        self.assertEqual(policy.ways("v4l2m2m-copy", policy.HARDWARE, False, 1920 * 1080), two)
        self.assertEqual(policy.ways("drm-copy", policy.HARDWARE, True, 1920 * 1080), two)
        self.assertEqual(policy.ways("drm", policy.HARDWARE, False, 3840 * 2160), two)

    def test_store(self):
        path = os.path.join(self.tmp.name, "a", "state.json")
        s = Store(path)
        s.set_position("/v.mkv", 600, 1400)
        s.set_position("/done.mkv", 1390, 1400)
        s.record("c", "hw", 240, 3)
        s.choose_decoder("hevc", policy.COPY)
        self.assertEqual(s.decoder_for("hevc"), policy.COPY)
        s.choose_decoder("hevc", policy.SOFTWARE)
        s.choose_decoder("h264", policy.COPY)
        self.assertEqual([s.decoder_for(c) for c in hw.OLD], [policy.SOFTWARE] * 3)
        s.choose_decoder("vp8", policy.COPY)
        self.assertEqual(s.decoder_for("vp8"), policy.COPY)
        s.choose_decoder("vp8", policy.SOFTWARE)
        self.assertEqual(s.decoder_for("vp8"), policy.SOFTWARE)
        s.choose_decoder("vp8", policy.HARDWARE)
        s.choose("/v.mkv", sid=2)
        s.choose_show("/show/a.mkv", speed=1.5)
        s.toggle_bookmark("/v.mkv", 30)
        s["skip_seconds"] = 15
        s.save()
        again = Store(path)
        self.assertEqual(again.dump(), s.dump())
        self.assertEqual((again.resume_at("/v.mkv"), again.resume_at("/done.mkv"), again.resume_at("/new.mkv")), (600, 0, 0))
        self.assertEqual((again.watched("/done.mkv"), again.watched("/v.mkv")), (True, False))
        self.assertEqual((again.samples, again.software, again.copied), ({"c|hw": Sample(240, 3)}, {"hevc"}, {"h264"}))
        self.assertEqual([again.decoder_for(c) for c in ("hevc", "h264", "vp9")], [policy.SOFTWARE, policy.COPY, policy.HARDWARE])
        self.assertEqual(again.show("/show/b.mkv").get("speed"), 1.5)
        again.renamed("/v.mkv", "/w.mkv")
        self.assertEqual((again.resume_at("/w.mkv"), again.file("/w.mkv")["sid"], again.bookmarks["/w.mkv"]), (600, 2, [30]))
        again.mark("/w.mkv", True)
        self.assertTrue(again.watched("/w.mkv"))
        again.mark("/w.mkv", False)
        self.assertEqual((again.resume_at("/w.mkv"), again.watched("/w.mkv"), again.file("/w.mkv")["sid"], again.marks("/w.mkv")), (0, False, 2, [30]))
        again.forget("/w.mkv")
        self.assertEqual((again.resume_at("/w.mkv"), again.bookmarks.get("/w.mkv")), (0, None))
        with open(path, "w") as f:
            f.write("{broken")
        os.unlink(path + ".old")
        self.assertEqual(Store(path).files, {})
        self.assertTrue(os.path.exists(path + ".bad"))
        store = Store(path)
        store.set_position("/a.mkv", 5, 10)
        store.save()
        self.assertEqual(os.stat(path + ".old").st_mode & 0o777, 0o600)
        store.set_position("/b.mkv", 5, 10)
        store.save()
        open(path, "w").close()  # the phone died while saving
        self.assertEqual(list(Store(path).files), ["/a.mkv"], "from the copy, which is made once a day")

    def test_a_full_disk_keeps_the_last_state_and_leaves_nothing_behind(self):
        with tempfile.TemporaryDirectory() as folder:
            path = os.path.join(folder, "state.json")
            store = Store(path)
            store.save()
            before = read(path)
            store["skip_seconds"] = 30
            with unittest.mock.patch("json.dump", side_effect=OSError(errno.ENOSPC, "No space left on device")):
                store.save()
            self.assertEqual((["state.json", "state.json.old"], before, 30), (sorted(os.listdir(folder)), read(path), store["skip_seconds"]))
            store.save()
            self.assertEqual(30, Store(path)["skip_seconds"])

    def test_a_renamed_video_keeps_its_place(self):
        s = Store(os.path.join(self.tmp.name, "state.json"))
        for path in ("/a", "/new", "/b", "/c"):
            s.set_position(path, len(s.files) + 1, 100)
        s.renamed("/b", "/new")
        self.assertEqual([(p, f["position"]) for p, f in s.files.items()], [("/a", 1), ("/new", 3), ("/c", 4)])

    def test_values_of_a_wrong_kind_are_left_out(self):
        path = os.path.join(self.tmp.name, "state.json")
        with open(path, "w") as f:
            f.write("""{"files": {"/a": {"position": "x"}, "/b": 1, "/c": {"position": 5, "duration": 9}, "/d": {"position": NaN}}, "shows": {"/s": 1},
                        "bookmarks": {"/a": 1, "/c": ["x", 3]}, "hidden": [1, "/h"], "folders": [null], "software": [[]], "samples": {"a": 1, "b": ["x", 2], "c": [3, 4]},
                        "settings": {"audio_languages": [1, "ja"], "eq_gains": ["a", 0, 0, 0, 0, 0, 0, 0, 0, 0]}}""")
        s = Store(path)
        self.assertEqual((s.files, s.shows, s.bookmarks, s.hidden, s.folders, s.software, s.samples, s["audio_languages"]),
                         ({"/c": {"position": 5, "duration": 9}}, {}, {"/c": [3]}, ["/h"], [], set(), {"c": Sample(3, 4)}, ["ja"]))
        self.assertTrue(all(g == 0 for g in s["eq_gains"]))

    def test_a_broken_backup_changes_nothing(self):
        s = Store(os.path.join(self.tmp.name, "state.json"))
        s.set_position("/v.mkv", 600, 1400)
        before = s.dump()
        for bad in ([], {}, {"settings": 1}, "x"):
            with self.assertRaises(ValueError):
                s.restore(bad)
        self.assertEqual(s.dump(), before)
        s.restore({**before, "settings": {"skip_seconds": "many", "unknown": 1, "hold_speed": 3.0}})
        self.assertEqual((s["skip_seconds"], s["hold_speed"], "unknown" in s.settings), (10, 3.0, False))
        s.restore({**before, "links": [5, "http://host/a.mkv"], "sources": [None, {"type": "HTTP"}, {"type": "HTTP", "name": "x", "host": "http://host/"}]})
        self.assertEqual((s.links, [x["name"] for x in s.sources]), (["http://host/a.mkv"], ["x"]))

    def test_a_choice_this_version_does_not_know_is_the_default(self):
        s = Store(os.path.join(self.tmp.name, "state.json"))
        for key, names in store.CHOICES.items():
            self.assertIn(store.DEFAULTS[key], names)
            s.restore({**s.dump(), "settings": {key: "SOMETHING_NEWER"}})
            self.assertEqual(s[key], store.DEFAULTS[key])
            s.restore({**s.dump(), "settings": {key: names[-1]}})
            self.assertEqual(s[key], names[-1])
        self.assertEqual(library.sort([], s["sort"]), [])


class Library(unittest.TestCase):
    def test_the_difference_of_two_lists_is_one_stretch(self):
        for old, new, expected in (("abc", "abc", (3, 0, "")), ("abc", "abxc", (2, 0, "x")), ("abc", "ac", (1, 1, "")), ("", "ab", (0, 0, "ab")),
                                   ("ab", "", (0, 2, "")), ("aa", "aaa", (2, 0, "a")), ("abcd", "axyd", (1, 2, "xy")), ("abc", "cab", (0, 3, "cab"))):
            first, gone, came = library.difference(old, new)
            self.assertEqual((old, new, expected), (old, new, (first, gone, came)))
            self.assertEqual(new, old[:first] + came + old[first + gone:])

    def test_texts(self):
        self.assertEqual((library.clock(1420), library.clock(3725)), ("23:40", "1:02:05"))
        self.assertEqual((library.count(1), library.count(23)), ("1 video", "23 videos"))
        self.assertEqual((library.resolution(1920, 1080), library.file_size(512 << 20)), ("1080p", "512.0 MB"))

    def test_frame_name(self):
        self.assertEqual(library.frame_name("A/B: C.mkv", 3723.9), "A_B_ C 01-02-03")
        self.assertEqual(library.frame_name("Show S01.E02", -1), "Show S01.E02 00-00-00")
        self.assertEqual(library.frame_name("", 0), "Video 00-00-00")

    def test_search_and_sort(self):
        videos = [library.Video("/a/[Group] Frieren_Ep.10.mkv", 5, 1), library.Video("/a/Frieren Ep 2.mkv", 9, 3)]
        self.assertEqual(len(library.search(videos, "frieren ep")), 2)
        self.assertEqual([v.size for v in library.search(videos, "group 10")], [5])
        # As in VideoSearchTest.kt: what looks the same is found, whichever keyboard typed it.
        for name, query in SAME_WORDS:
            self.assertEqual(library.normalize(name), library.normalize(query))
        self.assertEqual([v.size for v in library.sort(videos, "DATE_DESC")], [9, 5])
        self.assertEqual([v.size for v in library.sort(videos, "SIZE_ASC")], [5, 9])


SAME_WORDS = [("\u0643\u0648\u0631\u062f\u064a", "\u06a9\u0648\u0631\u062f\u06cc"), ("\u0628\u0647\u200c", "\u0628\u06d5"), ("\u06a9\u062a\u06ce\u0628\u200c\u0647\u0627", "\u06a9\u062a\u06ce\u0628\u0647\u0627"),
              ("\u0661\u0662", "12"), ("\u06f1\u06f2", "12"), ("\uff21\uff22 \uff11\uff12", "ab 12"), ("\uff76\uff9e", "\u30ac")]


class Tracks(unittest.TestCase):
    tracks = [{"id": 1, "type": "audio", "lang": "eng"}, {"id": 2, "type": "audio", "lang": "jpn"}, {"id": 1, "type": "sub", "lang": "en", "title": "Signs & Songs"},
              {"id": 2, "type": "sub", "lang": "eng", "title": "Full"}, {"id": 3, "type": "sub", "lang": "de"}]

    def pick(self, file=None, show=None, **settings):
        return tracks.select(self.tracks, file or {}, show or {}, {**DEFAULTS, **settings})

    def test_languages_and_modes(self):
        self.assertEqual(self.pick(), (1, 1))                                       # English audio: only signs
        self.assertEqual(self.pick(subtitle_mode="FULL"), (1, 2))
        self.assertEqual(self.pick(subtitle_mode="OFF"), (1, "no"))
        self.assertEqual(self.pick(audio_languages=["ja"], subtitle_languages=["de"]), (2, "no"))
        self.assertEqual(self.pick(audio_languages=["fr"], subtitle_languages=["de"]), (1, 3))
        self.assertEqual(self.pick(audio_languages=["fr"], subtitle_languages=["de", "en"]), (1, 3))   # the user's order, not the file's
        self.assertEqual(self.pick(audio_languages=["fr"], subtitle_languages=["ku", "en", "de"]), (1, 2))

    def test_choices_win(self):
        self.assertEqual(self.pick({"aid": 2, "sid": 3}), (2, 3))
        self.assertEqual(self.pick({"aid": 9}), (1, 1))                             # a track that is gone
        # As in TrackSelectorTest.kt: ar.srt is new, and the chosen file has another number now.
        now = [{"id": i + 1, "type": "sub", "lang": n, "title": n + ".srt", "external": True} for i, n in enumerate(("ar", "de", "en"))]
        for number, name, found in ((2, "en", 3), (2, "de", 2), (2, "", 2)):
            file = {"sid": number, "sid_is": [name, name and name + ".srt"]}
            self.assertEqual(tracks.select(now, file, {}, DEFAULTS)[1], found)
        self.assertEqual(self.pick(show={"audio_lang": "ja", "sub_lang": "en", "sub_title": "full"}), (2, 2))
        self.assertEqual(self.pick(show={"sub_off": True})[1], "no")

    def test_file_without_language(self):
        audio, inside, outside = {"id": 1, "type": "audio", "lang": "eng"}, {"id": 1, "type": "sub", "lang": "ger"}, {"id": 2, "type": "sub", "title": "srt", "external": True}
        chosen = {"sub_title": "srt", "sub_signs": False}
        self.assertEqual(tracks.select([audio, inside, outside], {}, {}, DEFAULTS)[1], "no")
        self.assertEqual(tracks.select([{**audio, "lang": "jpn"}, inside, outside], {}, {}, DEFAULTS)[1], 2)
        self.assertEqual(tracks.select([audio, inside, outside], {}, chosen, DEFAULTS)[1], 2)
        self.assertEqual(tracks.select([audio, inside, {**outside, "title": "x.srt"}], {}, chosen, DEFAULTS)[1], 2)
        self.assertEqual(tracks.select([audio, inside], {}, chosen, DEFAULTS)[1], "no")

    def test_second_subtitle(self):
        self.assertEqual(tracks.second_subtitle(self.tracks, 2, "de"), 3)
        self.assertEqual(tracks.second_subtitle(self.tracks, "no", "de"), "no")

    def test_chapters(self):
        kinds = {t: tracks.chapter_kind(t) for t in ("Opening", "OP2", "Intro", "Operation", "ED", "Ending", "Credits", "Part A", "Edward", None)}
        self.assertEqual(kinds, {"Opening": "opening", "OP2": "opening", "Intro": "opening", "Operation": None, "ED": "ending", "Ending": "ending", "Credits": "ending",
                                 "Part A": None, "Edward": None, None: None})


class SignIns(unittest.TestCase):
    ADDRESS = "https://me:p%40ss@host:81/a@b:c.mkv"
    SHOWN = "https://me@host:81/a@b:c.mkv"

    def setUp(self):
        for patch in (unittest.mock.patch.object(passwords, "Secret", None), unittest.mock.patch.dict(passwords._known, clear=True)):
            patch.start()
            self.addCleanup(patch.stop)

    def test_an_address_and_its_password(self):
        self.assertEqual(passwords.without(self.ADDRESS), self.SHOWN)
        for other in ("https://host/a@b:c.mkv", "/films/me:x@y.mkv", self.SHOWN, "https://host/?mail=a:b@c"):
            self.assertEqual(passwords.without(other), other)
        self.assertEqual([passwords.lacks(a) for a in (self.SHOWN, self.ADDRESS, "https://host/a@b")], [True, False, False])
        self.assertEqual(passwords.given(self.SHOWN, "p@ss"), self.ADDRESS)
        self.assertEqual(passwords.filled(self.SHOWN), self.SHOWN)
        self.assertEqual(passwords.filled(self.ADDRESS), self.ADDRESS)
        self.assertEqual(passwords.filled(self.SHOWN), self.ADDRESS)
        self.assertEqual(passwords.filled("https://me@other/a.mkv"), "https://me@other/a.mkv")
        passwords.forget(self.SHOWN, ["https://you@host:81/", self.SHOWN.rpartition("/")[0] + "/other.mkv"])
        self.assertEqual(passwords.filled(self.SHOWN), self.ADDRESS, "another link needs it")
        passwords.forget(self.SHOWN, ["https://you@host:81/", "/films"])
        self.assertEqual(passwords.filled(self.SHOWN), self.SHOWN)

    def test_no_password_is_written_to_the_disk(self):
        with tempfile.TemporaryDirectory() as folder:
            path = os.path.join(folder, "s.json")
            s = Store(path)
            s.set_position(self.ADDRESS, 60, 600)
            s.choose(self.ADDRESS, sid=2)
            s.toggle_bookmark(self.ADDRESS, 30)
            s.links.append(self.ADDRESS)
            s.sources.append({"type": "HTTP", "name": "x", "host": self.ADDRESS})
            s.save()
            with open(path) as f:
                self.assertNotIn("p%40ss", f.read())
            again = Store(path)
            self.assertEqual((again.resume_at(self.ADDRESS), again.marks(self.ADDRESS), again.links, again.continue_watching()), (60, [30], [self.SHOWN], [self.SHOWN]))

    def test_the_sign_in_of_an_address_is_sent(self):
        seen = []

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                seen.append((self.path, self.headers["Host"], self.headers["Authorization"]))
                self.send_response(200)
                self.end_headers()
                self.wfile.write(b'<a href="b.mkv">b</a>')

            def log_message(self, *_):
                pass
        server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        host = f"127.0.0.1:{server.server_port}"
        found = net.browse({"type": "HTTP", "host": f"http://me:p%40ss@{host}/films/"}, None)
        self.assertEqual(seen, [("/films/", host, "Basic bWU6cEBzcw==")])
        self.assertEqual([e.play for e in found], [f"http://me:p%40ss@{host}/films/b.mkv"])


DIDL = ('<DIDL-Lite xmlns:dc="d" xmlns:upnp="u"><container id="1"><dc:title>F</dc:title></container><item id="2"><dc:title>V</dc:title>'
        '<upnp:class>object.item.videoItem</upnp:class><res size="12" protocolInfo="http-get:*:video/mp4:*">http://h/v.mp4</res></item></DIDL-Lite>')


class SubtitlesFollow(unittest.TestCase):
    """The same case as in VideoFileActionsTest.kt."""

    def test_renamed_and_deleted(self):
        with tempfile.TemporaryDirectory() as top:
            folder, own = os.path.join(top, library.SAVED), os.path.join(top, "Films")
            os.mkdir(folder)
            os.mkdir(own)

            def names():
                return sorted(os.listdir(folder))
            for name in ("New.mkv", "Film.srt", "film.en.srt", "Film.de.srt", "New.de.srt", "Film.Part 2.mkv", "Film.Part 2.srt", "Filmed.srt"):
                with open(os.path.join(folder, name), "w") as f:
                    f.write(name)
            library.subtitles_follow(folder + "/Film.mkv", folder + "/New.mkv")
            left = ["Film.Part 2.mkv", "Film.Part 2.srt", "Film.de.srt", "Filmed.srt"]
            self.assertEqual(names(), left + ["New.de.srt", "New.en.srt", "New.mkv", "New.srt"])
            os.remove(folder + "/New.mkv")
            library.subtitles_follow(folder + "/New.mkv", None)
            self.assertEqual(names(), left)
            with open(own + "/A.srt", "w"):
                pass
            library.subtitles_follow(own + "/A.mkv", None)
            self.assertEqual(os.listdir(own), ["A.srt"])
            # "a.srt" -> "A.srt" on a memory card: the new name "exists", and is the file itself (here a hard link).
            os.link(own + "/A.srt", own + "/a.srt")
            self.assertFalse(library.taken(own + "/a.srt", own + "/A.srt"))
            self.assertFalse(library.taken(own + "/free.srt", own + "/A.srt"))
            self.assertTrue(library.taken(folder + "/Filmed.srt", own + "/A.srt"))


class Rubbish(unittest.TestCase):
    """Servers send all kinds of things: a list with one bad entry still shows the others, and nothing takes for ever."""
    BITS = ['"', "<", ">", "&", "\0", "[", "]", "://", "%", "%zz", "\ud800", "\u0663", "9" * 5000, "\n", "#", "@", ":", "/", "../", "?", "=", "&#0;"]

    def damaged(self, text):
        r, s = self.random, list(text)
        for _ in range(r.randint(1, 6)):
            i, kind = r.randrange(len(s) + 1), r.random()
            if kind < 0.45:
                s.insert(i, r.choice(self.BITS))
            elif kind < 0.75:
                del s[i:i + r.randint(1, 12)]
            else:
                s[i:] = s[i:] + s[:30] if kind < 0.9 else []
        return "".join(s)

    def test_a_link_without_a_file_name_shows_the_server_not_the_password(self):
        self.assertEqual(library.title_of("http://me:s3cret@tv.home:8080/"), "tv.home")
        self.assertEqual(library.title_of("http://me:s3cret@tv.home/Films/A%20b.mkv"), "A b.mkv")

    def test_damaged_text(self):
        self.random = random.Random(5)
        item = {"Type": "Episode", "Id": "x", "MediaType": "Video", "Name": "N", "IndexNumber": 2, "ParentIndexNumber": 1, "SeriesName": "S", "RunTimeTicks": 100,
                "UserData": {"PlaybackPositionTicks": 5, "LastPlayedDate": "2026-01-01T00:00:00"}, "ImageTags": {"Primary": "t"}}
        server = jellyfin.Session({"host": "http://h", "name": "x"}, "")
        lists = {
            self.dlna: DIDL, net.parse_m3u: '#EXTM3U\n#EXTINF:-1 tvg-name="A" group-title="G, x",Name, one\n#EXTVLCOPT:http-user-agent=X\nhttp://h/a.ts\nhttp://[::1]/x\n',
            lambda t: net.parse_index(t, "http://h/f/"): '<a href="Ep%2001.mkv">x</a><A class=x href=\'It%27s &amp; b.mp4\'>y</a><a href="http://h/f/sub/">s</a>',
            library.title_of: "http://me@h:80/a%20b.mkv?x=1", library.natural: "Ep 10", tv.seconds: "1:02:03.5", lambda t: tv.byte_range(t, 100): "bytes=5-10",
            lambda t: downloads.file_name(net.Entry(t, "p", play="http://h/x")): "Ep 1.mkv"}
        for parse, text in lists.items():
            for _ in range(400):
                broken = self.damaged(text)
                with self.subTest(broken[:200]):
                    parse(broken)
        with contextlib.redirect_stdout(io.StringIO()):
            for key in item:
                for value in (None, 1, "x", [], {}, True):
                    self.assertIn("Good", [e.name for e in server._entries({"Items": [{**item, key: value}, {"Id": "g", "MediaType": "Video", "Name": "Good"}]})])
        self.assertEqual(server._entries({"Items": [{**item, "ParentIndexNumber": None}]})[0].label, "S01E02 N")

    @staticmethod
    def dlna(didl):
        try:
            return net.parse_browse(f"<E><Result>{escape(didl)}</Result></E>")[0]
        except (ET.ParseError, ValueError):  # shown as a message
            return None

    def test_a_small_slip_hides_nothing(self):
        self.assertEqual([e.name for e in self.dlna(DIDL.replace(">V<", ">Tom & Jerry\x01<"))], ["F", "Tom & Jerry"])
        self.assertEqual([e.name for e in net.parse_index('<a href="100% done.mp4"><a href="b.mkv">', "http://h/")], ["100% done.mp4", "b.mkv"])

    def test_long_lines_take_no_time(self):
        start = time.monotonic()
        net.parse_m3u("#EXTINF" + "a" * 200000)
        net.parse_index("<a " * 70000, "http://h/")
        self.assertLess(time.monotonic() - start, 2)

    def test_broken_answers(self):
        with socket.create_server(("127.0.0.1", 0)) as s:
            answers = [b"rubbish\r\n\r\n", b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\n",
                       b"HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=nobody-knows\r\nContent-Length: 2\r\n\r\nhi"]

            def serve():
                for answer in answers:
                    c, _ = s.accept()
                    with c:
                        c.recv(4096)
                        c.sendall(answer)
            thread = threading.Thread(target=serve)
            thread.start()
            address = f"http://127.0.0.1:{s.getsockname()[1]}/"
            for _ in answers[:2]:
                with self.assertRaises(OSError):
                    net.fetch(address)
            self.assertEqual(net.fetch(address), "hi")
            thread.join()


class ThumbDetail(unittest.TestCase):
    def test_a_dark_picture_has_little_to_see(self):
        def picture(width, height, light_rows):
            """Lines are padded to 64 bytes, as mpv does it."""
            stride = (width * 4 + 63) // 64 * 64
            line = lambda value: (bytes([value, value, value, 0]) * width).ljust(stride, b"\xff")  # noqa: E731
            return width, height, stride, b"".join(line(200 if y < light_rows else 5) for y in range(height))
        self.assertEqual(thumbs.detail(*picture(90, 90, 0)), 0)
        self.assertEqual(thumbs.detail(*picture(90, 90, 90)), 144)
        self.assertEqual(thumbs.detail(*picture(90, 90, 10)), 16)
        self.assertEqual(thumbs.detail(*picture(1, 1, 1)), 144)

    def test_a_file_that_hangs_the_helper_does_not_stop_the_others(self):
        with tempfile.TemporaryDirectory() as d:
            shelf = thumbs.Thumbs.__new__(thumbs.Thumbs)
            shelf.folder, shelf._helper, start = d, None, subprocess.Popen
            hangs = lambda *_, **more: start(["sleep", "20"], **more)  # noqa: E731
            works = lambda *_, **more: start(["sh", "-c", """read -r line; echo '{"duration": 9, "width": 2, "height": 3}'"""], **more)  # noqa: E731
            with unittest.mock.patch.object(thumbs, "TOO_LONG_S", 0.2):
                for helper, seconds in ((hangs, 0), (works, 9)):
                    with unittest.mock.patch.object(thumbs.subprocess, "Popen", helper):
                        self.assertEqual(shelf._make(f"key{seconds}", library.Video("/a.mkv"))["duration"], seconds)
            shelf._stop_helper()

    def test_damaged_thumbnail_notes(self):
        with tempfile.TemporaryDirectory() as d:
            shelf = thumbs.Thumbs.__new__(thumbs.Thumbs)
            shelf.folder = d
            good = '{"duration": 1, "width": 2, "height": 3}'
            for text, there in ((good, True), ("[]", False), ("{}", False), ("{", False), ("", False), ("7", False)):
                with open(os.path.join(d, "a.json"), "w") as f:
                    f.write(text)
                self.assertEqual(shelf._read("a") is not None, there, text)
            self.assertIsNone(shelf._read("b"))


class Zoom(unittest.TestCase):
    def test_what_is_between_the_fingers_stays_there(self):
        screen = (1920, 1080)
        at = lambda area, spot: (spot + area[1]) * 1920 * 2 ** area[0]  # noqa: E731
        twice = zoom.pinched((0, 0, 0), 2, (480, 0), (480, 0), screen, screen)
        self.assertAlmostEqual(at(twice, 0.25), 480)
        self.assertAlmostEqual(at(zoom.pinched(twice, 1, (0, 0), (100, 0), screen, screen), 0.25), 580)
        self.assertAlmostEqual(zoom.pinched(twice, 1, (0, 0), (5000, 0), screen, screen)[1], 0.25)
        self.assertEqual(zoom.pinched(twice, 1, (0, 0), (0, 90), (1080, 608), (1080, 2400))[2], 0)
        self.assertEqual(zoom.pinched(twice, 0.1, (300, 20), (100, 50), screen, screen), (0, 0, 0))

    def test_the_picture_on_the_screen(self):
        self.assertEqual(zoom.fitted("fit", (1920, 1080), (1080, 2400)), (1080, 607.5))
        self.assertEqual(zoom.fitted("crop", (1920, 1080), (1080, 2160)), (3840, 2160))
        self.assertEqual(zoom.fitted("4:3", (1920, 1080), (2400, 1080)), (1440, 1080))
        self.assertEqual(zoom.fitted("stretch", (1920, 1080), (1080, 2400)), (1080, 2400))
        self.assertEqual(zoom.fitted("fit", (0, 0), (1080, 2400)), (1080, 2400))


class Network(unittest.TestCase):
    def test_playlist(self):
        found = net.parse_m3u("""#EXTM3U
#EXTINF:-1 tvg-name="x" group-title="News, world",Channel, one
#EXTVLCOPT:http-user-agent=Test
http://a.example/live
#EXTINF:0,Film
films/a.mp4
file:///etc/passwd
http://[x/live
""", "http://b.example/list.m3u")
        self.assertEqual([(e.name, e.play, e.group, e.live, e.agent) for e in found],
                         [("Channel, one", "http://a.example/live", "News, world", True, "Test"), ("Film", "http://b.example/films/a.mp4", "", False, "")])
        self.assertTrue(net.is_stream("#EXTM3U\n#EXT-X-TARGETDURATION:6"))

    def test_sign_in_is_not_sent_to_another_server(self):
        seen = {}

        def serve(name, target=None):
            class Handler(http.server.BaseHTTPRequestHandler):
                def do_GET(self):
                    seen[name, self.path] = self.headers.get("Authorization")
                    to = target() if target and self.path == "/away" else "/here" if self.path == "/moved" else None
                    self.send_response(302 if to else 200)
                    if to:
                        self.send_header("Location", to)
                    self.send_header("Content-Length", "0")
                    self.end_headers()

                def log_message(self, *_):
                    pass
            server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
            threading.Thread(target=server.serve_forever, daemon=True).start()
            self.addCleanup(server.server_close)
            self.addCleanup(server.shutdown)
            return f"http://127.0.0.1:{server.server_port}"
        other = serve("other")
        own = serve("own", lambda: other + "/x")
        net.fetch(own + "/moved", headers={"Authorization": "secret"})
        net.fetch(own + "/away", headers={"Authorization": "secret"})
        self.assertEqual(("secret", None), (seen["own", "/here"], seen["other", "/x"]))
        with self.assertRaises(ValueError):
            net.open_url("file:///etc/hostname")

    def test_only_network_links_open(self):
        self.assertTrue(net.is_link("https://a.example/x.mkv"))
        self.assertTrue(net.is_link("RTSP://a.example/x"))
        for bad in ("file:///etc/passwd", "lavfi://testsrc", "/etc/passwd", "av://x11grab:0", "fd://0", "http://[x/a.mkv"):
            self.assertFalse(net.is_link(bad), bad)

    def test_web_folder(self):
        page = """<a href="../">up</a><a href="?C=N">Name</a><a href="Ep%2010.mkv">x</a><a href="Ep%202.mkv">x</a><a href="S2/">x</a><a href=".hidden.mkv">x</a>
                  <a href="http://other.example/v/x.mkv">x</a><a href="/v/readme.txt">x</a>"""
        self.assertEqual([(e.name, e.folder) for e in net.parse_index(page, "http://h.example/v/")], [("S2", True), ("Ep 2.mkv", False), ("Ep 10.mkv", False)])

    def test_web_folder_names(self):
        page = """<a href="It's%20A.mkv">x</a><a href='Tom%20&amp;%20Jerry.mkv'>x</a><a href="http://[x/b.mkv">x</a><a class="n" href="C&#39;s.mkv">x</a><a href="d.mkv?x=1">x</a>"""
        self.assertEqual([(e.name, e.play) for e in net.parse_index(page, "http://h.example/v/")],
                         [("C's.mkv", "http://h.example/v/C's.mkv"), ("It's A.mkv", "http://h.example/v/It's%20A.mkv"),
                          ("Tom & Jerry.mkv", "http://h.example/v/Tom%20&%20Jerry.mkv")])

    def test_dlna(self):
        device = """<root xmlns="urn:schemas-upnp-org:device-1-0"><device><friendlyName>TV</friendlyName><serviceList><service>
            <serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType><controlURL>/ctl</controlURL></service></serviceList></device></root>"""
        self.assertEqual(net.describe(device, "http://h.example:80/d.xml"), ("TV", "http://h.example:80/ctl"))
        didl = """&lt;DIDL-Lite xmlns:dc="d"&gt;&lt;container id="7"&gt;&lt;dc:title&gt;Films&lt;/dc:title&gt;&lt;/container&gt;&lt;item id="8"&gt;&lt;dc:title&gt;A&lt;/dc:title&gt;
            &lt;res protocolInfo="http-get:*:video/mp4:*" size="12"&gt;http://h.example/a.mp4&lt;/res&gt;&lt;/item&gt;&lt;/DIDL-Lite&gt;"""
        reply = f"<e><Result>{didl}</Result><NumberReturned>2</NumberReturned><TotalMatches>2</TotalMatches></e>"
        entries, returned, total = net.parse_browse(reply)
        self.assertEqual([(e.name, e.folder, e.play, e.size) for e in entries], [("Films", True, "", 0), ("A", False, "http://h.example/a.mp4", 12)])
        self.assertEqual((returned, total), (2, 2))

    def test_a_server_name_typed_as_an_address(self):
        """The same cases as SignInsTest.kt."""
        for typed, host, port, path, user in (
                ("nas", "nas", 0, "", ""), ("me:p@ss@nas", "nas", 0, "", "me"), ("sftp://m%20e:se%40cret@nas:2222/my%20films", "nas", 2222, "/my films", "m e"),
                (r"\\nas\Media\Anime", "nas", 0, "/Media/Anime", ""), ("nas/a@b", "nas", 0, "/a@b", ""), ("nas/", "nas", 0, "", ""), ("me:s/e@nas", "nas", 0, "", "me"),
                ("[fe80::1]:22", "[fe80::1]", 22, "", ""), ("fe80::1", "fe80::1", 0, "", ""), (" me@10.0.0.2 ", "10.0.0.2", 0, "", "me"), ("50%@nas", "nas", 0, "", "50%")):
            found = net.tidied({"type": "SFTP", "name": "x", "host": typed})
            self.assertEqual([found[k] for k in ("host", "port", "path", "user")], [host, port, path, user], typed)
            self.assertEqual(net.tidied(found), found)
        filled = {"type": "SMB", "name": "x", "host": "smb://a:b@nas:1/c", "port": 2, "path": "d", "user": "e"}
        self.assertEqual(net.tidied(filled), {**filled, "host": "nas"})
        web = {"type": "WEBDAV", "name": "x", "host": "https://me:x@nas/dav/"}
        self.assertEqual(net.tidied(web), web)
        with tempfile.TemporaryDirectory() as folder:
            path = os.path.join(folder, "s.json")
            with open(path, "w") as f:
                json.dump({"sources": [{"type": "FTP", "name": "x", "host": "me:secret@nas"}]}, f)
            s = Store(path)  # written by an older version
            s.save()
            with open(path) as f:
                self.assertNotIn("secret", f.read())

    def test_server_addresses(self):
        base = {"port": 0, "path": "", "user": ""}
        self.assertEqual(net.gio_uri({**base, "type": "SFTP", "host": "pc", "port": 2222, "path": "/home/me/My Videos", "user": "me"}), "sftp://me@pc:2222/home/me/My%20Videos")
        self.assertEqual(net.gio_uri({**base, "type": "SMB", "host": "nas", "path": "/Media", "user": "WORK\\me"}), "smb://WORK;me@nas/Media")
        self.assertEqual(net.gio_uri({**base, "type": "WEBDAV", "host": "https://c.example/dav/", "user": "me"}), "davs://me@c.example/dav/")


class CrashGuardTest(unittest.TestCase):
    def test_two_crashes_name_the_format(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "new", "decoder.json")
            guard = CrashGuard(path)
            self.assertEqual((guard.careful, guard.crashed), (False, None))
            guard.begin()               # the app is gone here
            guard = CrashGuard(path)
            self.assertEqual((guard.careful, guard.crashed), (True, None))
            guard.begin("hevc")         # and here
            guard = CrashGuard(path)
            self.assertEqual((guard.careful, guard.crashed), (True, "hevc"))
            self.assertIsNone(CrashGuard(path).crashed, "told once")

    def test_a_start_that_went_well_leaves_nothing(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "decoder.json")
            guard = CrashGuard(path)
            guard.begin("h264")
            guard.done()
            self.assertEqual((CrashGuard(path).careful, CrashGuard(path).crashed), (False, None))

    def test_a_broken_note_is_ignored(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "decoder.json")
            for text in ("", "[]", "{", '{"starting": 5}'):
                with open(path, "w") as f:
                    f.write(text)
                self.assertIsNone(CrashGuard(path).crashed, text)


class SameAsAndroid(unittest.TestCase):
    def test_why_a_video_cannot_be_played(self):
        android = read("app/src/main/java/com/vibeplayer/ui/player/PlayErrorText.kt")
        for error in ("loading failed", "unrecognized file format", "no audio or video data played"):
            self.assertIn(f'"{error}"', android)
            for path in ("/home/me/film.mkv", "https://example.org/film.mkv"):
                self.assertIn(f'"{net.failure_text(error, path)}"', android)
        self.assertIn("server", net.failure_text("loading failed", "/run/user/1000/gvfs/sftp:host=nas/film.mkv"))
        self.assertEqual(net.failure_text("something new", ""), "Cannot play this: something new")

    """The two apps look and behave alike: what one changes, the other has to follow."""

    def test_colors(self):
        block = read("app/src/main/java/com/vibeplayer/ui/theme/VibeTheme.kt").split("FallbackColors = darkColorScheme(")[1]
        colors = {k: f"#{v}" for k, v in re.findall(r"(\w+) = Color\(0xFF(\w{6})\)", block)}
        self.assertEqual({k: v for k, v in theme.COLORS.items() if k in colors}, colors)
        self.assertNotRegex(theme.css(), r"\{\w+(/\d+)?\}")

    def test_icons(self):
        import make_icons
        folder = make_icons.TARGET
        here = {}
        for file in os.listdir(folder):
            with open(os.path.join(folder, file), encoding="utf-8") as f:
                here[file] = f.read()
        self.assertEqual(here, make_icons.icons(), "run tools/make_icons.py")
        used = set()
        for file in os.listdir(os.path.join(ROOT, "linux/vibeplayer")):
            if file.endswith(".py"):
                used |= set(re.findall(r'(?:icon|icon_button|empty_state|source_row|icon_tile|self\.bar\.add|symbol=)\(?"([a-z-]+)"', read("linux/vibeplayer/" + file)))
        self.assertGreater(len(used), 20)
        self.assertEqual({n for n in used if f"vp-{n}-symbolic.svg" not in here}, set())

    def test_equalizer(self):
        text = read("player/src/main/java/com/vibeplayer/player/AudioFilters.kt")
        presets = {n: [int(g) for g in gains.split(",")] for n, gains in re.findall(r'"([\w ]+)" to listOf\(([-\d, ]+)\)', text)}
        self.assertEqual({k: v for k, v in sound.PRESETS.items() if k != "Flat"}, {k: v for k, v in presets.items() if k != "Flat"})
        self.assertIn("dynaudnorm=f=150:g=15:p=0.9:m=10", text)

    def test_shaders(self):
        android = set(re.findall(r'"([\w.-]+\.(?:glsl|hook))"', read("player/src/main/java/com/vibeplayer/player/ShaderPreset.kt")))
        linux = set(re.findall(r'"([\w.-]+\.(?:glsl|hook))"', read("linux/vibeplayer/player.py")))
        self.assertEqual(linux, android)
        self.assertLessEqual(linux, set(os.listdir(os.path.join(ROOT, "app/src/main/assets/shaders"))))

    def test_defaults(self):
        block = read("app/src/main/java/com/vibeplayer/data/prefs/AppSettings.kt").split("data class AppSettings(")[1].split("\n)")[0]
        android = dict(re.findall(r"val (\w+): [^=\n]+ = ([^,\n]+)", block))
        for theirs, ours in {"gesturesEnabled": "gestures", "skipSeconds": "skip_seconds", "holdSpeed": "hold_speed", "headsetSkips": "headset_skips", "backgroundAudio": "background_audio",
                             "autoPlayNext": "auto_next", "nextCountdownSeconds": "countdown", "showRemainingTime": "show_remaining", "eqEnabled": "eq_on",
                             "subtitleBox": "sub_box", "subtitleBold": "sub_bold", "subtitlePos": "sub_pos", "subtitleAssOverride": "sub_ass", "framesAsPng": "frames_png"}.items():
            self.assertIn(theirs, android)
            value = DEFAULTS[ours]
            self.assertEqual(android[theirs], str(value).lower() if isinstance(value, bool) else str(value), theirs)

    def test_tv_panel_words(self):
        with open(os.path.join(ROOT, "app/src/main/java/com/vibeplayer/ui/player/TvSheet.kt")) as f:
            android = f.read()
        with open(os.path.join(ROOT, "linux/vibeplayer/panels.py")) as f:
            linux = f.read()
        for words in ("Play on a TV", "Tap to play there", "Continue here", "Search again", "Looking for TVs in your Wi-Fi",
                      "No TV found. It must be on, in the same Wi-Fi, and support DLNA.",
                      "The TV plays the file by itself, so it must know the format. Shaders and picture settings stay here."):
            self.assertIn(f'"{words}"', android)
            self.assertIn(f'"{words}"', linux)

    def test_setting_titles(self):
        """Every setting here has the name it has on Android, but for those only Linux needs."""
        ui = "app/src/main/java/com/vibeplayer/ui/"
        android = "".join(read(f"{ui}settings/{f}") for f in os.listdir(os.path.join(ROOT, ui, "settings"))) + read(ui + "player/MoreSheet.kt")
        page = read("linux/vibeplayer/settings.py")
        titles = set(re.findall(r'(?:_switch|_choice|_languages|\.click|\.slider)\(\s*"([^"]+)"', page)) - {"Video folders"}
        self.assertGreater(len(titles), 25)
        self.assertEqual({t for t in titles if f'"{t}"' not in android}, set())



class DownloadsTest(unittest.TestCase):
    """The same cases as DownloadsTest.kt, with a server that can drop the connection."""

    def setUp(self):
        self.data = bytes(i * 31 % 251 for i in range(1_000_000))
        self.cut, self.ranges, self.honest = 0, [], True
        test = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                at = int(self.headers["Range"][6:-1]) if test.honest else 0
                test.ranges.append(self.headers["Range"])
                self.send_response(206 if test.honest else 200)
                self.send_header("Content-Type", "text/html" if self.path == "/page" else "text/plain" if self.path.endswith(".srt") else "video/x-matroska")
                if test.honest:
                    self.send_header("Content-Range", f"bytes {at}-{len(test.data) - 1}/{len(test.data)}")
                self.send_header("Content-Length", str(len(test.data) - at))
                self.end_headers()
                self.wfile.write(test.data[at:at + test.cut] if test.cut else test.data[at:])

            def log_message(self, *_):
                pass
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.address = f"http://127.0.0.1:{self.server.server_port}"
        self.folder = tempfile.mkdtemp()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        shutil.rmtree(self.folder)

    def save(self, path="/film.mkv", subtitles=()):
        d = downloads.Downloads(self.folder, waits=(0.01, 0.01))
        d.add(net.Entry("A film.mkv", path, play=self.address + path), [net.Entry(n, p, play=self.address + p) for n, p in subtitles])
        end = time.monotonic() + 10
        while d.busy and time.monotonic() < end:
            time.sleep(0.01)
        return d.items[0]

    def saved(self, name="A film.mkv"):
        with open(os.path.join(self.folder, name), "rb") as f:
            return f.read()

    def test_whole(self):
        self.assertEqual(self.save().state, downloads.DONE)
        self.assertEqual((self.saved(), self.ranges), (self.data, ["bytes=0-"]))
        self.save()
        self.assertEqual(self.saved("A film (1).mkv"), self.data)

    def test_subtitles_come_along(self):
        files = (("a film.srt", "/a.srt"), ("A film.en.srt", "/b.srt"))
        self.assertEqual((self.save(subtitles=files).error, self.saved("A film.srt"), self.saved("A film.en.srt")), ("", self.data, self.data))
        item = self.save(subtitles=(*files, ("A film.de.srt", "/page")))
        self.assertEqual((item.state, item.error), (downloads.DONE, "without all subtitles"))
        self.assertEqual(sorted(os.listdir(self.folder)), ["A film (1).en.srt", "A film (1).mkv", "A film (1).srt", "A film.en.srt", "A film.mkv", "A film.srt"])

    def test_dropped_connection_goes_on(self):
        self.cut = 300_000
        self.assertEqual(self.save().state, downloads.DONE)
        self.assertEqual((self.saved(), self.ranges[1]), (self.data, "bytes=300000-"))

    def test_failure_leaves_nothing(self):
        self.cut, self.honest = 300_000, False
        item = self.save()
        self.assertEqual((item.state, item.error, os.listdir(self.folder)), (downloads.FAILED, "the server cannot continue a broken download", []))
        self.honest = True
        self.assertIn("web page", self.save("/page").error)

    def test_what_and_names(self):
        self.assertTrue(downloads.can_save(net.Entry("a.mkv", "sftp://host/a.mkv", play="/run/user/1/gvfs/a.mkv")))
        for bad in (net.Entry("c", "http://x/1", play="http://x/1", live=True), net.Entry("a", "https://x/a.m3u8", play="https://x/a.m3u8?t=1"),
                    net.Entry("a", "rtsp://x/a.mkv", play="rtsp://x/a.mkv"), net.Entry("d", "http://x/d/", folder=True)):
            self.assertFalse(downloads.can_save(bad), bad)
        self.assertEqual(downloads.file_name(net.Entry("a/b.mkv", "")), "a_b.mkv")
        self.assertEqual(downloads.file_name(net.Entry("S1.E2 Name", "", play="http://x/22.webm?a=1")), "S1.E2 Name.webm")
        self.assertEqual(downloads.file_name(net.Entry(".Name", "")), "Name.mp4")
        self.assertEqual(downloads.file_name(net.Entry("\u6620" * 100 + ".mkv", "")), "\u6620" * 66 + ".mkv")



class TvTest(unittest.TestCase):
    def setUp(self):
        self.film = os.urandom(700_000)
        handle, self.path = tempfile.mkstemp(suffix=".mkv")
        os.write(handle, self.film)
        os.close(handle)
        self.ended = []
        self.cast = tv.Cast(lambda: None, self.ended.append, poll=0.01)
        self.addCleanup(os.remove, self.path)

    def until(self, what):
        end = time.monotonic() + 8
        while not what():
            self.assertLess(time.monotonic(), end, "took too long")
            time.sleep(0.005)

    def test_from_the_same_place_and_back(self):
        with FakeTv() as fake:
            found = net.describe(net.fetch(fake.place), fake.place, tv.TRANSPORT)
            self.assertEqual(found, ("Living room", fake.control))
            self.cast.play(*found, tv.Video(self.path, "Fish & <Chips>.mkv", 30))
            self.until(lambda: self.cast.status.started and self.cast.status.position > 30)
            self.assertEqual(fake.fetched, self.film)
            self.assertEqual(fake.calls, ["open Fish & <Chips>.mkv", "play", "seek 0:00:30"])
            self.assertEqual(self.cast.status.duration, 100)
            self.cast.set_playing(False)
            self.until(lambda: fake.state == "PAUSED_PLAYBACK")
            self.cast.seek_to(500)
            self.cast.set_playing(True)
            self.until(lambda: fake.calls[-1] == "play" and "seek 0:01:40" in fake.calls or self.cast.status is None)
            self.cast.stop()
            self.cast.thread.join(5)
            self.assertEqual(fake.calls[-1], "stop")
            self.assertIsNone(self.cast.status)
            self.assertIsNone(self.cast.error)
            self.assertGreater(self.ended[0].position, 30)
            self.assertFalse(self.ended[0].finished)
            with self.assertRaises(OSError):
                net.fetch(fake.uri)

    def test_the_chosen_subtitle_file_goes_along(self):
        srt = "\ufeff1\r\n00:00:01,000 --> 00:00:02,000\r\nHello & bye\r\n".encode()
        with tempfile.NamedTemporaryFile(suffix=".srt") as file, FakeTv() as fake:
            file.write(srt)
            file.flush()
            video = tv.Video(self.path, "a", subtitle=file.name)
            self.cast.play("a", fake.control, video)
            self.until(lambda: self.cast.status.started)
            address = fake.uri.rpartition("/")[0] + "/video.srt"
            item = {e.tag.rpartition("}")[2]: e.text for e in ET.fromstring(fake.metadata).iter()}
            self.assertEqual((item["res"], item["CaptionInfoEx"]), (address, address))
            with urllib.request.urlopen(address) as reply:
                self.assertEqual(reply.read(), srt)
            with urllib.request.urlopen(fake.uri) as reply:
                self.assertEqual(reply.headers["CaptionInfo.sec"], address)
            self.cast.stop()
            self.cast.thread.join(5)
            file.seek(0)
            file.write(b"[Script Info]" * 9)  # styled subtitles are of no use to a TV
            file.flush()
            self.assertIsNone(tv.subtitle_of(video))
            self.assertIsNone(tv.subtitle_of(tv.Video("a", "a", subtitle="/nowhere.srt")))
            text = "1\n00:00:01,000 --> 00:00:02,000\nПривет\n"
            for stored, named in (("utf-8", "windows-1251"), ("utf-16", ""), ("windows-1251", "windows-1251")):
                file.seek(0)
                file.truncate()
                file.write(text.encode(stored))
                file.flush()
                self.assertEqual(tv.subtitle_of(tv.Video("a", "a", subtitle=file.name, encoding=named)), text.encode())
            with unittest.mock.patch("vibeplayer.net.open_url", return_value=io.BytesIO(text.encode())):
                self.assertEqual(tv.subtitle_of(tv.Video("a", "a", subtitle="http://h/a.srt")), text.encode())

    def test_the_end_a_refused_video_and_a_lost_file(self):
        with FakeTv(seconds=8) as fake, FakeTv(plays=False) as poor:
            self.cast.play("a", fake.control, tv.Video(self.path, "a"))
            self.cast.thread.join(8)
            self.assertEqual((self.cast.status, self.cast.error, len(self.ended)), (None, None, 1))
            self.assertTrue(self.ended[0].finished)
            self.cast.play("b", poor.control, tv.Video(self.path, "a"))
            self.cast.thread.join(8)
            self.assertEqual(self.cast.error, "The TV cannot play this video")
            self.cast.play("a", fake.control, tv.Video("/nowhere.mkv", "a"))
            self.cast.thread.join(8)
            self.assertEqual(self.cast.error, "No such file or directory")

    def test_a_stream_goes_there_itself_but_never_a_sign_in(self):
        class Live(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                self.send_response(200)
                self.end_headers()

            def log_message(self, *_):
                pass
        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Live)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        live = f"http://127.0.0.1:{server.server_port}/live"
        with FakeTv(seconds=4) as fake:
            self.cast.play("a", fake.control, tv.Video(live, "News"))
            self.cast.thread.join(8)
            self.assertEqual(fake.uri, live)
            for secret in (tv.Video(live, "News", signed=True), tv.Video(live.replace("//", "//me:pw@"), "News")):
                fake.uri = ""
                self.cast.play("a", fake.control, secret)
                self.cast.thread.join(8)
                self.assertEqual(fake.uri, "")
                self.assertTrue(self.cast.error)

    def test_another_video_takes_over(self):
        with FakeTv() as fake:
            self.cast.play("a", fake.control, tv.Video(self.path, "first", 30))
            self.until(lambda: self.cast.status.position > 30)
            real = fake.action

            def slow(name, call):  # the TV is slow to stop: that must not reach the next video
                if name == "Stop":
                    time.sleep(0.2)
                return real(name, call)
            fake.action = slow
            self.cast.play("a", fake.control, tv.Video(self.path, "second"))
            self.until(lambda: self.cast.status.started)
            self.assertEqual(fake.calls[-3:], ["stop", "open second", "play"])
            self.assertEqual([(s.video.title, s.position > 30, s.finished) for s in self.ended], [("first", True, False)])
            self.assertEqual(self.cast.status.video.title, "second")
            self.cast.stop()
            self.cast.thread.join(5)
            self.assertEqual(len(self.ended), 2)

    def test_renamed_and_deleted_on_the_tv(self):
        with FakeTv() as fake:
            self.cast.play("a", fake.control, tv.Video(self.path, "a"))
            self.until(lambda: self.cast.status.started)
            old, new = self.path, self.path + ".mkv"
            os.rename(old, new)
            self.addCleanup(os.rename, new, old)
            self.cast.renamed(old, new)
            with urllib.request.urlopen(fake.uri) as reply:
                self.assertEqual(reply.read(), self.film)
            self.cast.deleted(old)
            self.assertFalse(self.cast._run[0].is_set())
            self.cast.deleted(new)
            self.cast.thread.join(5)
            self.assertEqual((self.cast.status, self.ended[0].video.path), (None, new))

    def test_only_the_one_file_in_parts(self):
        server = tv.FileServer("127.0.0.1", "Ä film.MKV", "video/x-matroska", lambda: tv.LocalFile(self.path))
        self.addCleanup(server.close)

        def get(url, method="GET", **headers):
            try:
                with net.open_url(url, headers=headers, method=method) as reply:
                    return reply.status, reply.headers, reply.read()
            except HTTPError as e:
                e.close()
                return e.code, e.headers, b""
        status, headers, body = get(server.url, Range="bytes=100-299")
        self.assertEqual((status, headers["Content-Range"], headers["Content-Type"], body), (206, "bytes 100-299/700000", "video/x-matroska", self.film[100:300]))
        self.assertTrue(server.url.endswith("/video.mkv"))
        self.assertEqual(get(server.url, Range="bytes=-10")[2], self.film[-10:])
        self.assertEqual(get(server.url, Range="bytes=700000-")[0], 416)
        self.assertEqual(get(server.url, "HEAD")[1]["Content-Length"], "700000")
        self.assertEqual(get(server.url.rpartition("/")[0] + "/other.mkv")[0], 404)
        self.assertEqual(get(server.url.replace("/video.mkv", "x/video.mkv"))[0], 404)

    def test_ranges_and_clocks(self):
        for header, part in ((None, None), ("bytes=0-1,5-6", None), ("bytes=0-", (0, 99)), ("bytes=5-1000", (5, 99)), ("bytes=-1000", (0, 99)), ("bytes=9-5", False)):
            self.assertEqual(tv.byte_range(header, 100), part, header)
        self.assertEqual(tv.clock(3723.9), "1:02:03")
        self.assertEqual(tv.seconds("1:02:03.5"), 3723.5)
        self.assertIsNone(tv.seconds("NOT_IMPLEMENTED"))


class JellyfinTest(unittest.TestCase):
    """The same cases as JellyfinTest.kt."""

    def setUp(self):
        self.server = FakeJellyfin()
        self.source = {"type": "JELLYFIN", "name": "Home", "host": self.server.address + "/web/", "user": "me", "device": "d"}
        passwords._known[self.server.address, "me"] = "right"

    def tearDown(self):
        self.server.close()

    def test_libraries_and_films(self):
        s = jellyfin.session(self.source)
        self.assertEqual([(e.name, e.path) for e in s.list("")][2:], [("Shows", "tvshows/lib1"), ("Films", "movies/lib2")])
        films = s.list("movies/lib2")
        self.assertEqual([e.name for e in films], ["Film 0 (2021)", "Film 1 (2021)", "Film 2 (2021)"])
        self.assertEqual(films[1].watch, net.Watch(2000.0, 6000.0, False, 1767323045))
        self.assertTrue(films[1].poster and jellyfin.is_picture(films[1].picture))
        self.assertEqual(self.server.sign_ins, 1)

    def test_episodes(self):
        s = jellyfin.session(self.source)
        self.assertEqual(s.list("tvshows/lib1")[0].detail, "7 to watch")
        (e,) = s.list("s1")
        self.assertEqual((e.name, e.label), ("Show S01E02 Pilot & more", "S01E02 Pilot & more"))
        self.assertEqual(library.title_of(e.play), e.name)
        self.assertEqual(jellyfin.video(e.play), (self.server.address, "e1"))
        self.assertEqual(jellyfin.headers_for(e.play), {"Authorization": 'MediaBrowser Token="t1"'})
        self.assertEqual(jellyfin.headers_for("http://elsewhere/film.mkv"), {})
        self.assertTrue(downloads.can_save(e))

    def test_older_server_and_forgotten_token(self):
        self.server.old = True
        s = jellyfin.session(self.source)
        (e,) = s.list("resume")
        self.server.token = "t2"
        jellyfin.set_watched(e.play, [self.source], True)
        self.assertEqual(self.server.requests[-1][:2], ("POST", "/Users/u1/PlayedItems/e1"))
        jellyfin.report(e.play, 62, True, stopped=True)
        jellyfin.flush()
        method, path, body = self.server.requests[-1]
        self.assertEqual((path, body["ItemId"], body["PositionTicks"], self.server.sign_ins), ("/Sessions/Playing/Stopped", "e1", 620_000_000, 2))

    def test_a_slow_server_hears_the_newest_position_next(self):
        (e,) = jellyfin.session(self.source).list("resume")
        self.server.slow = 0.4
        jellyfin.report(e.play, 1, False)
        while not self.server.said("/Sessions/"):
            time.sleep(0.005)
        jellyfin.report(e.play, 2, False)
        jellyfin.report(e.play, 3, False)
        jellyfin.report(e.play, 4, False, stopped=True)
        jellyfin.report(e.play, 5, False)
        jellyfin.flush()
        self.assertEqual([r[2]["PositionTicks"] // 10_000_000 for r in self.server.said("/Sessions/")], [1, 4, 5])

    def test_wrong_password_is_asked_for(self):
        passwords._known[self.server.address, "me"] = "wrong"
        self.assertRaises(jellyfin.NeedsPassword, jellyfin.session, self.source)
        with unittest.mock.patch.object(passwords, "Secret", None):
            jellyfin.keep_password(self.source, "right")
        self.assertEqual(jellyfin.session(self.source).token, "t1")

    def test_the_newer_note_counts(self):
        with tempfile.TemporaryDirectory() as folder:
            store = Store(os.path.join(folder, "s.json"))
            (e,) = jellyfin.session(self.source).list("resume")
            store.files[e.play] = {"position": 5, "duration": 1440, "at": e.watch.at + 1}
            jellyfin.adopt(e.play, store)
            self.assertEqual(store.resume_at(e.play), 5)
            jellyfin.session(self.source).list("resume")
            store.files[e.play]["at"] = e.watch.at - 1
            jellyfin.adopt(e.play, store)
            self.assertEqual(store.resume_at(e.play), 720)


if __name__ == "__main__":
    unittest.main()
