"""mpv drawn into a GTK GLArea: playback, the user's settings as mpv properties, and the choice between hardware and software decoding."""
import ctypes
import ctypes.util
import os
import time

import mpv
from gi.repository import GLib, GObject, Gtk

from . import crashguard, hardware, jellyfin, library, net, policy, sound, tracks
from .crashguard import CrashGuard
from .passwords import without
from .thumbs import without_scripts

_GL_DRAW_FRAMEBUFFER_BINDING = 0x8CA6
_SETTLE_S = 5
_STARTED_S = 4   # a decoder that is going to crash has done so by then
_TICK_S = 10
SUB_COLORS = {"WHITE": ("White", "#FFFFFF"), "YELLOW": ("Yellow", "#FFE14D"), "CYAN": ("Cyan", "#7FE8FF"), "GREEN": ("Green", "#9CFF8A")}
SUB_OUTLINES = {"NONE": ("None", 0), "THIN": ("Thin", 1.0), "NORMAL": ("Normal", 1.65), "THICK": ("Thick", 3.0)}
_ANIME = ("Anime4K_AutoDownscalePre_x2.glsl", "Anime4K_AutoDownscalePre_x4.glsl", "Anime4K_Upscale_CNN_x2_S.glsl")
SHADERS = {  # ShaderPreset.kt
    "NONE": (),
    "ANIME4K_A": ("Anime4K_Clamp_Highlights.glsl", "Anime4K_Restore_CNN_M.glsl", "Anime4K_Upscale_CNN_x2_M.glsl", *_ANIME),
    "ANIME4K_B": ("Anime4K_Clamp_Highlights.glsl", "Anime4K_Restore_CNN_Soft_M.glsl", "Anime4K_Upscale_CNN_x2_M.glsl", *_ANIME),
    "ANIME4K_C": ("Anime4K_Clamp_Highlights.glsl", "Anime4K_Upscale_Denoise_CNN_x2_M.glsl", *_ANIME),
    "SNAPDRAGON_GSR": ("SGSR.glsl",), "FSRCNNX": ("FSRCNNX_x2_8-0-4-1.glsl",), "RAVU": ("ravu-lite-ar-r4.hook",),
}
_NOTHING_PLAYED = "no audio or video data played"  # mpv's words
ASPECTS = ("fit", "crop", "stretch", "16:9", "4:3")


def shader_folder():
    """Installed next to this file; in a source checkout they are the Android app's."""
    here = os.path.dirname(os.path.abspath(__file__))
    installed = os.path.join(here, "shaders")
    return installed if os.path.isdir(installed) else os.path.normpath(os.path.join(here, "../../app/src/main/assets/shaders"))


_egl = ctypes.CDLL(ctypes.util.find_library("EGL") or "libEGL.so.1")
_egl.eglGetProcAddress.restype = ctypes.c_void_p
_egl.eglGetProcAddress.argtypes = [ctypes.c_char_p]


class Player(Gtk.GLArea):
    """Signals come on the main thread; mpv's own thread only schedules them."""
    __gsignals__ = {
        "notice": (GObject.SignalFlags.RUN_LAST, None, (str,)),
        "changed": (GObject.SignalFlags.RUN_LAST, None, ()),   # pause, tracks, decoder, duration
        "loaded": (GObject.SignalFlags.RUN_LAST, None, ()),
        "moved": (GObject.SignalFlags.RUN_LAST, None, ()),     # a jump is done: the position is the new one
        "ended": (GObject.SignalFlags.RUN_LAST, None, ()),
        "failed": (GObject.SignalFlags.RUN_LAST, None, (str,)),
    }

    def __init__(self, store, decoders):
        super().__init__(hexpand=True, vexpand=True, auto_render=False)
        self.store = store
        self.decoders = decoders
        self.guard = CrashGuard(os.path.join(os.path.dirname(store.path), "decoder.json"))
        if self.guard.crashed:
            store.choose_decoder(self.guard.crashed, policy.SOFTWARE)
            store.save()
        self.path = None
        self.ready = False       # mpv is at [path]: for a moment after `open` it still tells of the video before
        self.way = policy.HARDWARE
        self.case = None
        self._forced = None      # the user's choice for this file only
        self._start = 0
        self._suspended = False
        self.aspect = "fit"
        self.original = False    # "Compare": the picture without shaders
        self.deinterlace = False # switched on by hand, remembered for this file
        self.failure = None      # why this file cannot be played, until the next one opens
        self.beside = {}         # address of a network video -> its subtitle files there; mpv looks beside local ones itself
        self._context = None
        self._pending = None     # (path, start) until there is a GL context
        self.ab = None, None     # the A-B repeat, in seconds
        self._mark = None        # (clock, position, drops) of the last look at the counters
        self._generation = 0
        self._change_queued = False
        self._silent = False     # the video that plays came without a sound track
        self.mpv = mpv.MPV(
            vo="libmpv", profile="fast", hwdec=self.hwdec, volume_max=200, keep_open="yes", keep_open_pause="no", osc=False, input_default_bindings=False,
            input_vo_keyboard=False, sub_auto="fuzzy", audio_client_name="Vibe Player", video_timing_offset=0,
            **without_scripts(mpv), log_handler=lambda level, prefix, text: print(f"mpv {prefix}: {net.hide_sign_in(text.strip())}"), loglevel="warn")
        for name in ("pause", "duration", "track-list", "hwdec-current", "speed", "chapter", "chapter-list", "loop-file"):
            self.mpv.observe_property(name, self._queue_change)
        if self.mpv.option_info("flatten-editions"):  # mpv 0.42: every quality and language of a stream in one list, as before
            self.mpv["flatten-editions"] = "yes"
        self._knows_auto = "auto" in (self.mpv.option_info("deinterlace") or {}).get("choices", ())
        if not self._knows_auto:
            self.mpv.observe_property("video-frame-info/interlaced", self._interlaced)
        self.mpv.observe_property("eof-reached", lambda _, v: v and GLib.idle_add(self._emit_once, "ended", self._generation))
        self.mpv.event_callback("file-loaded")(lambda _: GLib.idle_add(self._on_loaded, self._generation))
        self.mpv.event_callback("playback-restart")(lambda _: GLib.idle_add(self._emit_once, "moved", self._generation))
        self.mpv.event_callback("end-file")(self._on_end_file)
        self.connect("realize", self._on_realize)
        self.connect("unrealize", self._on_unrealize)
        self.connect("render", self._on_render)
        GLib.timeout_add_seconds(_TICK_S, self._measure)
        self.apply()

    # Playback

    @property
    def hwdec(self):
        """Quality mode and the deinterlacer copy the picture back, so shaders and filters get at it; or the user chose it."""
        names = policy.hwdec_option(self.decoders).split(",")
        if self.copies or self.way == policy.COPY:
            names = list(dict.fromkeys("auto-copy-safe" if n == "auto-safe" else n if n.endswith("-copy") else n + "-copy" for n in names))
        return ",".join(names)

    @property
    def copies(self):
        """The frames are copied in any case, so there is nothing to choose."""
        return bool(self.store["quality"] or self.deinterlace)

    def open(self, path, start=0, agent="", referrer=""):
        self.path = path
        self.ready = False
        self.source = agent, referrer
        self.case = None
        self._forced = None
        self.failure = None
        self._mark = None
        self._generation += 1
        self._start = start
        self.original = False
        self.deinterlace = bool(self.store.file(path).get("deinterlace"))
        if self._context is None:
            self._pending = (path, start, agent, referrer)
            return
        m, mine = self.mpv, self.store.file(path)
        self._set_decoder(policy.SOFTWARE if self.guard.careful else policy.HARDWARE)
        self._apply_deinterlace()
        m.pause = self._suspended and not self.store["background_audio"]  # "Up next" ran out while nobody looked
        m.speed = mine.get("speed") or self.store.show(path).get("speed") or 1.0
        self.stop_loops()
        m["secondary-sid"] = "no"
        m["sub-delay"], m["audio-delay"] = mine.get("sub_delay", 0) / 1000, mine.get("audio_delay", 0) / 1000
        m["user-agent"], m["referrer"] = agent or "VibePlayer", referrer
        sign_in = jellyfin.headers_for(path)
        m["sub-files"] = self.beside.get(without(path), [])
        m["http-header-fields"] = [f"{k}: {v}" for k, v in sign_in.items()]
        # A server that gets a password or token must have a valid certificate; many channel servers have an expired one.
        m["tls-verify"] = bool(sign_in) or "@" in path.partition("://")[2].partition("/")[0]
        self.set_aspect(mine.get("aspect", "fit"))
        self.reset_zoom()
        self._apply_picture()
        # Not loadfile(path, start=...): mpv 0.38 moved the options of that command, older python-mpv sends them in the old place.
        m["start"] = str(start)
        if self._suspended and self.store["background_audio"] and m["vid"]:  # the one before was silent, so it only paused
            m.command("stop")  # first: without its picture mpv would call that one failed
            m["vid"] = "no"
        m.command("loadfile", path)

    def stop(self):
        self._pending = None
        self._mark = None
        self._generation += 1
        self.path = None
        self.ready = False
        self.mpv.command("stop")
        self.guard.done()

    def seek_by(self, seconds):
        self._mark = None
        if self.path and self.duration:
            self.mpv.seek(max(-self.position, min(seconds, self.duration - self.position)), "relative+exact")

    def seek_to(self, seconds, exact=True):
        self._mark = None
        if self.path and self.duration:
            self.mpv.seek(max(0, min(seconds, self.duration)), "absolute+exact" if exact else "absolute+keyframes")

    @property
    def position(self):
        return self.mpv.time_pos or 0.0

    @property
    def duration(self):
        return self.mpv.duration or 0.0

    @property
    def paused(self):
        return bool(self.mpv.pause) or self.ended

    @property
    def waiting(self):
        """Opening or buffering."""
        m = self.mpv
        return bool(self.path and not self.failure and not self._suspended and m.core_idle and not m.pause and not m.eof_reached)

    @property
    def speed(self):
        return self.mpv.speed or 1.0

    @property
    def ended(self):
        return bool(self.mpv.eof_reached)

    @property
    def tracks(self):
        return self.mpv.track_list or []

    @property
    def silent(self):
        """Open and nothing to hear."""
        found = self.tracks
        return bool(found) and not any(t.get("type") == "audio" and t.get("selected") for t in found)

    @property
    def subtitle_file(self):
        """The chosen subtitle when it is a file of its own, else ""."""
        return next((t.get("external-filename") or "" for t in self.tracks if t.get("type") == "sub" and t.get("selected") and t.get("external")
                     and t.get("id") == self.mpv.sid), "")

    @property
    def chapters(self):
        """Read from mpv each time: take it once and use that, the next read may be another video's."""
        return self.mpv.chapter_list or []

    @property
    def chapter(self):
        c = self.mpv.chapter
        return -1 if c is None else c

    def step_chapter(self, by):
        # Past the last chapter mpv would end the file.
        self._mark = None
        if self.chapters and (by < 0 or self.chapter < len(self.chapters) - 1):
            self.mpv.command("add", "chapter", by)

    def selected(self, kind):
        """The id of the track in use, or "no"."""
        return next((t["id"] for t in self.tracks if t.get("type") == kind and t.get("selected") and t.get("main-selection", 0) == 0), "no")

    def second_subtitle(self):
        return next((t["id"] for t in self.tracks if t.get("type") == "sub" and t.get("main-selection") == 1), "no")

    def frame_step(self, forward):
        self._mark = None
        self.mpv.command("frame-step" if forward else "frame-back-step")

    def cycle_ab(self):
        self._set_ab(*policy.next_loop(*self.ab, self.position))

    def _set_ab(self, a=None, b=None):
        """mpv hears of A only with B: with A alone it would loop to the end of the file, and the video would never be over."""
        self.ab = a, b
        self.mpv["ab-loop-a"], self.mpv["ab-loop-b"] = (a, b) if b is not None else ("no", "no")
        self._queue_change()

    def loop(self, on):
        self.mpv["loop-file"] = "inf" if on else "no"

    def stop_loops(self):
        self._set_ab()
        self.loop(False)

    @property
    def looping(self):
        return self.mpv["loop-file"] not in (False, "no", None, 0)

    # Settings

    def apply(self):
        """Every setting that belongs to mpv; harmless while a video plays."""
        s, m = self.store, self.mpv
        m["af"] = sound.filters(s["night_mode"], s["eq_on"], s["eq_gains"])
        m["sub-scale"], m["sub-pos"], m["sub-bold"] = s["sub_scale"], s["sub_pos"], s["sub_bold"]
        m["sub-ass-override"] = "force" if s["sub_ass"] else "no"
        m["sub-color"] = SUB_COLORS.get(s["sub_color"], SUB_COLORS["WHITE"])[1]
        # The outline's names changed in mpv 0.39.
        self._set_first(("sub-outline-size", "sub-border-size"), SUB_OUTLINES.get(s["sub_outline"], SUB_OUTLINES["NORMAL"])[1])
        self._set_first(("sub-border-style",), "background-box" if s["sub_box"] else "outline-and-shadow")
        m["sub-back-color"] = "#B0000000"
        m["sub-file-paths"] = list(s["sub_folders"])
        m["sub-codepage"] = s["sub_encoding"] or "auto"
        if m.volume > s["volume_max"]:
            m.volume = s["volume_max"]
        self._apply_picture()

    def _set_first(self, names, value):
        for name in names:
            try:
                self.mpv[name] = value
                return
            except (AttributeError, ValueError, TypeError, RuntimeError, SystemError):
                continue

    def _apply_picture(self):
        s, m = self.store, self.mpv
        for name in ("brightness", "contrast", "saturation", "gamma"):
            m[name] = s[name]
        quality = s["quality"]
        m.command("apply-profile", "high-quality" if quality and s["shader"] == "NONE" else "fast")
        m["deband"] = quality and s["deband"]
        folder = shader_folder()
        files = [os.path.join(folder, f) for f in SHADERS.get(s["shader"], ())] if quality and not self.original else []
        m["glsl-shaders"] = [f for f in files if os.path.exists(f)]

    def compare(self, original):
        self.original = original
        self._apply_picture()

    def set_deinterlace(self, on):
        """For what the automatic does not see: hardware decoding, or a file that does not say it is interlaced."""
        self.deinterlace = on
        self._mark = None
        if self.way != policy.SOFTWARE:
            self.mpv.hwdec = self.hwdec
        self._apply_deinterlace(off="no")

    def _apply_deinterlace(self, off="auto"):
        """off: "auto" for a new file, "no" for one that plays (mpv 0.42 keeps the deinterlacer it has when it goes to "auto")."""
        self.mpv["deinterlace"] = "yes" if self.deinterlace else off if self._knows_auto else "no"

    def _interlaced(self, _, interlaced):
        """mpv before 0.38 has no deinterlace=auto: the first frame that says it is interlaced switches it on."""
        if interlaced:
            GLib.idle_add(lambda path: path == self.path and self.mpv.__setitem__("deinterlace", "yes"), self.path)

    def save_frame(self, path, png):
        """The current frame with its subtitles, as AVIF, or as PNG where mpv or FFmpeg cannot write that. Slow: call it off the main thread."""
        # mpv before 0.36 would write a JPEG under the name.
        if not png and "avif" in (self.mpv.option_info("screenshot-format") or {}).get("choices", ()):
            try:
                self.mpv["screenshot-avif-opts"] = "usage=allintra,crf=18,cpu-used=8,tune=ssim"
                self.mpv.command("screenshot-to-file", path + ".avif", "subtitles")
                return
            except (OSError, RuntimeError, SystemError, ValueError) as e:
                print("no AVIF:", e)
        self.mpv.command("screenshot-to-file", path + ".png", "subtitles")

    def set_quality(self, quality):
        self.store["quality"] = quality
        self._mark = None
        self._apply_picture()
        if self.path:
            self._set_decoder(self.way)
            self.emit("changed")

    def set_aspect(self, aspect):
        self.aspect = aspect if aspect in ASPECTS else "fit"
        self.mpv["keepaspect"] = self.aspect != "stretch"
        self.mpv["video-aspect-override"] = self.aspect if ":" in self.aspect else "no"
        self.mpv["panscan"] = 1.0 if self.aspect == "crop" else 0.0

    def set_zoom(self, zoom, x, y):
        m = self.mpv
        m["video-zoom"], m["video-pan-x"], m["video-pan-y"] = min(max(zoom, 0), 3), min(max(x, -1.5), 1.5), min(max(y, -1.5), 1.5)

    def reset_zoom(self):
        self.set_zoom(0, 0, 0)

    @property
    def zoom(self):
        return self.mpv["video-zoom"] or 0.0, self.mpv["video-pan-x"] or 0.0, self.mpv["video-pan-y"] or 0.0

    def suspend(self, suspended):
        """Out of sight: only the sound goes on, or nothing (setting "Background audio")."""
        if suspended == self._suspended:
            return
        self._suspended = suspended
        self._mark = None
        if not suspended:
            self.mpv["vid"] = "auto"  # also without a video: the next one needs its picture
            if self.failure == _NOTHING_PLAYED:  # opened out of sight, and it has no sound
                self.open(self.path, self._start, *self.source)
        elif self.store["background_audio"] and not self.silent:  # without sound mpv would call it ended
            self.mpv["vid"] = "no"
        elif self.path:
            self.mpv.pause = True

    # Decoder

    @property
    def in_hardware(self):
        return (self.mpv.hwdec_current or "no") != "no"

    def _set_decoder(self, way, codec=crashguard.UNKNOWN):
        self.way = way
        if way == policy.SOFTWARE:
            self.guard.done()
        else:
            self.guard.begin(codec)
        # A codec the user keeps in software is taken off the list, so it holds for links as well.
        self.mpv["hwdec-codecs"] = ",".join(["vc1"] + [c for c in hardware.CODECS if self.store.decoder_for(c) != policy.SOFTWARE])
        self.mpv.hwdec = "no" if way == policy.SOFTWARE else self.hwdec

    def _watch_start(self):
        """From the moment the file is there: a slow address takes its time before any decoder starts."""
        GLib.timeout_add_seconds(_STARTED_S, self._started, self._generation)

    def _started(self, generation):
        if generation == self._generation:
            self.guard.done()

    @property
    def choice(self):
        return policy.SOFTWARE if not self.in_hardware else policy.COPY if self.way == policy.COPY else policy.HARDWARE

    @property
    def ways(self):
        return policy.ways(self.mpv.hwdec_current, self.way, self.copies, (self.mpv.width or 0) * (self.mpv.height or 0))

    def choose(self, way):
        """This file only; the next one is chosen again."""
        self._forced = way
        self._mark = None
        self._set_decoder(way, (self._video_track() or {}).get("codec") or crashguard.UNKNOWN)
        self._watch_start()
        if way != policy.SOFTWARE:
            self.mpv["hwdec-codecs"] = "all"

    def _video_track(self):
        return next((t for t in self.mpv.track_list or [] if t.get("type") == "video" and t.get("selected") and not t.get("albumart")), None)

    def add_subtitle(self, file):
        """The number of the subtitle track of [file], added if it is not there yet; None if it cannot be read."""
        def there():
            return next((t["id"] for t in self.tracks if t.get("type") == "sub" and t.get("external-filename") == file), None)
        if there() is None:
            try:
                self.mpv.command("sub-add", file, "auto")
            except (SystemError, OSError, ValueError):
                return None
        return there()

    def _on_loaded(self, generation):
        if generation != self._generation or not self.path:
            return
        self.ready = True
        loaded = self.store.file(self.path).get("sub_file")
        if loaded and library.present(loaded):
            self.add_subtitle(loaded)
        aid, sid = tracks.select(self.tracks, self.store.file(self.path), self.store.show(self.path), self.store.settings)
        self.mpv["aid"], self.mpv["sid"] = aid, sid
        self._silent = not self._has_sound()
        self.mpv["secondary-sid"] = tracks.second_subtitle(self.tracks, sid, self.store["sub_second"])
        track = self._video_track()
        if track and self._forced is None:
            codec, w, h = track.get("codec", ""), track.get("demux-w"), track.get("demux-h")
            self.case = policy.case_key(codec, w, h, track.get("demux-fps")) + ("/q" if self.store["quality"] else "")
            way = policy.choose(self.case, self.store.samples, codec, w, h, self.decoders)
            chosen = self.store.decoder_for(codec)
            if chosen == policy.COPY and (w or 0) * (h or 0) > policy.COPY_LIMIT:
                chosen = policy.HARDWARE
            if chosen != policy.HARDWARE:
                self.case = None
                way = chosen
                if chosen == policy.COPY:
                    self._set_decoder(way, codec)
            elif way != self.way:
                self._set_decoder(way, codec)
            print(f"{codec} {w}x{h}: {way}, hwdec={self.mpv.hwdec}")
        self._mark = None
        self._watch_start()
        if self.guard.crashed:
            self.emit("notice", f"The app closed while decoding {self.guard.crashed} in hardware: it is on Software now (Settings > Playback)")
            self.guard.crashed = None
        if track and track.get("dolby-vision-profile") == 5:
            self.emit("notice", "Dolby Vision profile 5: this app cannot show its colors correctly")
        self.emit("loaded")

    def _measure(self):
        """Every ten seconds: dropped frames of the setup in use."""
        if not self.path or not self.case or self._forced is not None or self.deinterlace or self.mpv.pause or self.ended:
            self._mark = None
            return True
        drops = (self.mpv.frame_drop_count or 0) + (self.mpv.decoder_frame_drop_count or 0)
        now, position = time.monotonic(), self.position
        if self._mark and position > _SETTLE_S:
            fps = self.mpv.container_fps
            seen = policy.window(now - self._mark[0], position - self._mark[1], self._mark[2], drops, fps, self.mpv.speed)
            if seen:
                # "Hardware" that mpv could not open plays in software: count it where it belongs.
                self.store.record(self.case, policy.HARDWARE if self.in_hardware else policy.SOFTWARE, *seen)
        self._mark = (now, position, drops)
        return True

    # Events

    def _queue_change(self, *_):
        if not self._change_queued:
            self._change_queued = True
            GLib.idle_add(self._emit_change)

    def _emit_change(self):
        self._change_queued = False
        if self.ready and self._silent and self._has_sound():
            # A live channel whose sound starts later than its picture: `aid` is "no" since it loaded, so mpv leaves it off.
            self._silent = False
            self.mpv["aid"], _ = tracks.select(self.tracks, self.store.file(self.path), self.store.show(self.path), self.store.settings)
        self.emit("changed")

    def _has_sound(self):
        return any(t.get("type") == "audio" for t in self.tracks)

    def _emit_once(self, signal, generation):
        if generation == self._generation and self.path:
            self.emit(signal)

    def _on_end_file(self, event):
        data = event.as_dict() if hasattr(event, "as_dict") else event
        reason = data.get("reason")
        if reason in (b"error", "error", 4):
            text = data.get("file_error") or b"unknown error"
            GLib.idle_add(self._fail, self._generation, text.decode() if isinstance(text, bytes) else str(text))

    def _fail(self, generation, text):
        if generation == self._generation and self.path:
            self.failure = text
            self.guard.done()
            self.emit("failed", text)

    # Drawing

    def _on_realize(self, _):
        self.make_current()
        if self.get_error():
            self.emit("failed", self.get_error().message)
            return
        self._proc = mpv.MpvGlGetProcAddressFn(lambda _, name: _egl.eglGetProcAddress(name) or 0)
        get = _egl.eglGetProcAddress(b"glGetIntegerv")
        self._gl_get = ctypes.CFUNCTYPE(None, ctypes.c_uint, ctypes.POINTER(ctypes.c_int))(get)
        self._context = mpv.MpvRenderContext(self.mpv, "opengl", opengl_init_params={"get_proc_address": self._proc})
        self._context.update_cb = lambda: GLib.idle_add(self._draw_if_needed, priority=GLib.PRIORITY_HIGH)
        if self._pending:
            pending, self._pending = self._pending, None
            self.open(*pending)

    def _on_unrealize(self, _):
        self.guard.done()
        if self._context:
            self.make_current()
            self._context.free()
            self._context = None

    def _draw_if_needed(self):
        if self._context and self._context.update():
            self.queue_render()

    def _on_render(self, *_):
        if self._context:
            fbo = ctypes.c_int()
            self._gl_get(_GL_DRAW_FRAMEBUFFER_BINDING, ctypes.byref(fbo))
            scale = self.get_scale_factor()
            self._context.render(flip_y=True, opengl_fbo={"w": self.get_width() * scale, "h": self.get_height() * scale, "fbo": fbo.value})
        return True

    def shutdown(self):
        self.path = None
        self._generation += 1
        if self._context:
            self._on_unrealize(None)
        self.mpv.terminate()
