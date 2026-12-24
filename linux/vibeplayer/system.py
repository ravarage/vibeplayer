"""The parts of the phone around the player: the screen's brightness, and the controls on the lock screen (MPRIS)."""
import os

from gi.repository import Gio, GLib

from . import APP_ID


class Backlight:
    """Through logind, which lets the person at the screen change it without any setup. `level` is None without a backlight."""

    def __init__(self, root="/sys/class/backlight"):
        self.name, self.top, self._before = None, 0, None
        try:
            for device in sorted(os.listdir(root)):
                with open(os.path.join(root, device, "max_brightness")) as f:
                    self.name, self.top, self._file = device, int(f.read()), os.path.join(root, device, "brightness")
        except (OSError, ValueError):
            pass

    @property
    def level(self):
        if not self.name or not self.top:
            return None
        try:
            with open(self._file) as f:
                return int(f.read()) / self.top
        except (OSError, ValueError):
            return None

    def set(self, level, failed=lambda: None):
        if self._before is None:
            self._before = self.level
        self._send(level, failed)

    def _send(self, level, failed):
        def done(bus, result):
            try:
                bus.call_finish(result)
            except GLib.Error as e:
                print(f"brightness: {e.message}")
                failed()
        try:
            bus = Gio.bus_get_sync(Gio.BusType.SYSTEM)
        except GLib.Error as e:
            print(f"brightness: {e.message}")
            failed()
            return
        bus.call("org.freedesktop.login1", "/org/freedesktop/login1/session/auto", "org.freedesktop.login1.Session", "SetBrightness",
                 GLib.Variant("(ssu)", ("backlight", self.name, max(1, round(level * self.top)))), None, Gio.DBusCallFlags.NONE, 2000, None, done)

    def restore(self):
        """As it was before the video, like leaving the player on Android."""
        if self._before is not None:
            self._send(self._before, lambda: None)
            self._before = None


_XML = """<node><interface name="org.mpris.MediaPlayer2"><method name="Raise"/><method name="Quit"/>
<property name="CanQuit" type="b" access="read"/><property name="CanRaise" type="b" access="read"/><property name="HasTrackList" type="b" access="read"/>
<property name="Identity" type="s" access="read"/><property name="DesktopEntry" type="s" access="read"/>
<property name="SupportedUriSchemes" type="as" access="read"/><property name="SupportedMimeTypes" type="as" access="read"/></interface>
<interface name="org.mpris.MediaPlayer2.Player"><method name="Next"/><method name="Previous"/><method name="Pause"/><method name="PlayPause"/><method name="Stop"/>
<method name="Play"/><method name="Seek"><arg direction="in" type="x"/></method>
<method name="SetPosition"><arg direction="in" type="o"/><arg direction="in" type="x"/></method><signal name="Seeked"><arg type="x"/></signal>
<property name="PlaybackStatus" type="s" access="read"/><property name="Rate" type="d" access="read"/><property name="Metadata" type="a{sv}" access="read"/>
<property name="Volume" type="d" access="read"/><property name="Position" type="x" access="read"/><property name="MinimumRate" type="d" access="read"/>
<property name="MaximumRate" type="d" access="read"/><property name="CanGoNext" type="b" access="read"/><property name="CanGoPrevious" type="b" access="read"/>
<property name="CanPlay" type="b" access="read"/><property name="CanPause" type="b" access="read"/><property name="CanSeek" type="b" access="read"/>
<property name="CanControl" type="b" access="read"/></interface></node>"""
_PLAYER = "org.mpris.MediaPlayer2.Player"
_PATH = "/org/mpris/MediaPlayer2"


class LockScreen:
    """[view] has the player and what its buttons do; the name is on the bus only while something plays."""

    def __init__(self, view):
        self.view, self._bus, self._owner, self._ids = view, None, 0, []

    def show(self, playing):
        if playing and not self._owner:
            self._owner = Gio.bus_own_name(Gio.BusType.SESSION, f"org.mpris.MediaPlayer2.{APP_ID}", Gio.BusNameOwnerFlags.NONE, self._on_bus, None, None)
        elif not playing and self._owner:
            for i in self._ids:
                self._bus.unregister_object(i)
            self._ids = []
            Gio.bus_unown_name(self._owner)
            self._owner = 0

    def _on_bus(self, bus, _):
        self._bus = bus
        self._ids = [bus.register_object(_PATH, i, self._call, self._get, None) for i in Gio.DBusNodeInfo.new_for_xml(_XML).interfaces]

    def changed(self):
        if self._ids:
            changes = {k: self._value(k) for k in ("PlaybackStatus", "Metadata", "Rate", "CanSeek", "CanGoNext", "CanGoPrevious")}
            self._bus.emit_signal(None, _PATH, "org.freedesktop.DBus.Properties", "PropertiesChanged", GLib.Variant("(sa{sv}as)", (_PLAYER, changes, [])))

    def seeked(self):
        """The player is at another place, by whatever way."""
        if self._ids:
            self._bus.emit_signal(None, _PATH, _PLAYER, "Seeked", GLib.Variant("(x)", (int(self.view.player.position * 1e6),)))

    def _get(self, _bus, _sender, _path, _interface, key):
        return self._value(key)

    def _value(self, key):
        v, p = self.view, self.view.player
        if key == "Metadata":
            data = {"mpris:trackid": GLib.Variant("o", "/org/vibeplayer/video"), "xesam:title": GLib.Variant("s", v.name)}
            if p.duration > 0:  # a live stream has none
                data["mpris:length"] = GLib.Variant("x", int(p.duration * 1e6))
            return GLib.Variant("a{sv}", data)
        kind, value = {
            "PlaybackStatus": ("s", "Stopped" if not p.path else "Paused" if p.paused else "Playing"), "Rate": ("d", p.speed),
            "Position": ("x", int(p.position * 1e6)), "Volume": ("d", 1.0), "MinimumRate": ("d", 0.25), "MaximumRate": ("d", 4.0),
            "CanGoNext": ("b", v.store["headset_skips"] or bool(v.next_path())),
            "CanGoPrevious": ("b", v.store["headset_skips"] or bool(v.previous_path())), "Identity": ("s", "Vibe Player"),
            "DesktopEntry": ("s", APP_ID), "SupportedUriSchemes": ("as", []), "SupportedMimeTypes": ("as", []),
            "CanSeek": ("b", p.duration > 0), "CanQuit": ("b", False), "HasTrackList": ("b", False)}.get(key, ("b", True))
        return GLib.Variant(kind, value)

    def _step(self, direction):
        """The desktop hands over earbuds and its own buttons alike."""
        if self.view.store["headset_skips"]:
            self.view.player.seek_by(direction * self.view.store["skip_seconds"])
        else:
            self.view.go(direction)

    def _call(self, _bus, _sender, _path, _interface, method, args, reply):
        v = self.view
        actions = {"Raise": lambda: v.window.present(), "Next": lambda: self._step(1), "Previous": lambda: self._step(-1), "PlayPause": v.toggle_pause,
                   "Play": lambda: v.set_paused(False), "Pause": lambda: v.set_paused(True), "Stop": lambda: v.set_paused(True),
                   "Seek": lambda: v.player.seek_by(args[0] / 1e6), "SetPosition": lambda: v.player.seek_to(args[1] / 1e6)}
        if v.player.path and method in actions:
            actions[method]()
        reply.return_value(None)
