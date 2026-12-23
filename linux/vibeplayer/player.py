"""mpv drawn into a GTK GLArea, and the choice between hardware and software decoding."""
import ctypes
import ctypes.util
import time

import mpv
from gi.repository import GLib, GObject, Gtk

from . import policy

_GL_DRAW_FRAMEBUFFER_BINDING = 0x8CA6
_SETTLE_S = 5
_TICK_S = 10

_egl = ctypes.CDLL(ctypes.util.find_library("EGL") or "libEGL.so.1")
_egl.eglGetProcAddress.restype = ctypes.c_void_p
_egl.eglGetProcAddress.argtypes = [ctypes.c_char_p]


class Player(Gtk.GLArea):
    """Signals come on the main thread; mpv's own thread only schedules them."""
    __gsignals__ = {
        "changed": (GObject.SignalFlags.RUN_LAST, None, ()),   # pause, tracks, decoder, duration
        "loaded": (GObject.SignalFlags.RUN_LAST, None, ()),
        "ended": (GObject.SignalFlags.RUN_LAST, None, ()),
        "failed": (GObject.SignalFlags.RUN_LAST, None, (str,)),
    }

    def __init__(self, store, decoders):
        super().__init__(hexpand=True, vexpand=True, auto_render=False)
        self.store = store
        self.decoders = decoders
        self.hwdec = policy.hwdec_option(decoders)
        self.path = None
        self.way = policy.HARDWARE
        self.case = None
        self._forced = None      # the user's choice for this file only
        self._context = None
        self._pending = None     # (path, start) until there is a GL context
        self._mark = None        # (clock, position, drops) of the last look at the counters
        self._generation = 0
        self._change_queued = False
        self.mpv = mpv.MPV(
            vo="libmpv", profile="fast", hwdec=self.hwdec, keep_open="yes", ytdl=False, osc=False, input_default_bindings=False,
            input_vo_keyboard=False, sub_auto="fuzzy", audio_client_name="Vibe Player", video_timing_offset=0,
            log_handler=lambda level, prefix, text: print(f"mpv {prefix}: {text.strip()}"), loglevel="warn")
        for name in ("pause", "duration", "track-list", "hwdec-current", "speed"):
            self.mpv.observe_property(name, self._queue_change)
        self.mpv.observe_property("eof-reached", lambda _, v: v and GLib.idle_add(self._emit_once, "ended", self._generation))
        self.mpv.event_callback("file-loaded")(lambda _: GLib.idle_add(self._on_loaded, self._generation))
        self.mpv.event_callback("end-file")(self._on_end_file)
        self.connect("realize", self._on_realize)
        self.connect("unrealize", self._on_unrealize)
        self.connect("render", self._on_render)
        GLib.timeout_add_seconds(_TICK_S, self._measure)

    # Playback

    def open(self, path, start=0):
        self.path = path
        self.case = None
        self._forced = None
        self._mark = None
        self._generation += 1
        if self._context is None:
            self._pending = (path, start)
            return
        self._set_decoder(policy.HARDWARE)
        self.mpv.pause = False
        self.mpv.speed = 1.0
        self.mpv.loadfile(path, start=str(start))

    def stop(self):
        self._pending = None
        self._mark = None
        self._generation += 1
        self.path = None
        self.mpv.command("stop")

    def seek_by(self, seconds):
        self._mark = None
        if self.path and self.duration:
            self.mpv.seek(max(-self.position, min(seconds, self.duration - self.position)), "relative+exact")

    def seek_to(self, seconds):
        self._mark = None
        if self.path and self.duration:
            self.mpv.seek(max(0, min(seconds, self.duration)), "absolute")

    @property
    def position(self):
        return self.mpv.time_pos or 0.0

    @property
    def duration(self):
        return self.mpv.duration or 0.0

    @property
    def ended(self):
        return bool(self.mpv.eof_reached)

    # Decoder

    @property
    def in_hardware(self):
        return (self.mpv.hwdec_current or "no") != "no"

    def _set_decoder(self, way):
        self.way = way
        # A codec the user keeps in software is taken off the list, so it holds for links as well.
        self.mpv["hwdec-codecs"] = ",".join(["mpeg2video", "vc1"] + [c for c in ("h264", "hevc", "vp9", "av1", "vp8") if c not in self.store.software])
        self.mpv.hwdec = "no" if way == policy.SOFTWARE else self.hwdec

    def set_software(self, software):
        """This file only; the next one is chosen again."""
        self._forced = software
        self._mark = None
        self._set_decoder(policy.SOFTWARE if software else policy.HARDWARE)
        if not software:
            self.mpv["hwdec-codecs"] = "all"

    def _video_track(self):
        return next((t for t in self.mpv.track_list or [] if t.get("type") == "video" and t.get("selected") and not t.get("albumart")), None)

    def _on_loaded(self, generation):
        if generation != self._generation or not self.path:
            return
        track = self._video_track()
        if track and self._forced is None:
            codec, w, h = track.get("codec", ""), track.get("demux-w"), track.get("demux-h")
            self.case = policy.case_key(codec, w, h, track.get("demux-fps"))
            way = policy.choose(self.case, self.store.samples, codec, w, h, self.decoders)
            if codec in self.store.software:
                self.case = None
            elif way != self.way:
                self._set_decoder(way)
            print(f"{codec} {w}x{h}: {way}, hwdec={self.mpv.hwdec}")
        self._mark = None
        self.emit("loaded")

    def _measure(self):
        """Every ten seconds: dropped frames of the setup in use."""
        if not self.path or not self.case or self._forced is not None or self.mpv.pause or self.ended:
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
        self.emit("changed")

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
        if self._context:
            self._on_unrealize(None)
        self.mpv.terminate()
