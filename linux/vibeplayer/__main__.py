import locale
import os
import sys

import gi

gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, Gdk, Gio, GLib, Gtk  # noqa: E402

from . import APP_ID, VERSION, theme  # noqa: E402


class App(Adw.Application):
    def __init__(self):
        super().__init__(application_id=APP_ID, flags=Gio.ApplicationFlags.HANDLES_OPEN)

    def do_startup(self):
        Adw.Application.do_startup(self)
        # libmpv refuses to start when numbers are written with a comma.
        locale.setlocale(locale.LC_NUMERIC, "C")
        # A video player is always dark, like on Android.
        self.get_style_manager().set_color_scheme(Adw.ColorScheme.FORCE_DARK)
        Gtk.IconTheme.get_for_display(Gdk.Display.get_default()).add_search_path(os.path.join(os.path.dirname(os.path.abspath(__file__)), "icons"))
        css = Gtk.CssProvider()
        css.load_from_data(theme.css(), -1)
        Gtk.StyleContext.add_provider_for_display(Gdk.Display.get_default(), css, Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION)

    def window(self):
        from .store import Store
        from .window import Window
        return next(iter(self.get_windows()), None) or Window(self, Store())

    def do_activate(self):
        self.window().present()

    def do_open(self, files, _count, _hint):
        window = self.window()
        window.present()
        window.play(files[0].get_path() or files[0].get_uri())


def main():
    if "--version" in sys.argv:
        print(VERSION)
        return 0
    if "--decoders" in sys.argv:
        from . import hardware, policy
        import mpv  # noqa: F401  loads the FFmpeg that is asked below
        found = hardware.decoders()
        print(hardware.phone_name())
        for codec, name in hardware.CODECS.items():
            print(f"{name}: {found.get(codec, 'software')}")
        print(f"mpv hwdec={policy.hwdec_option(found)}")
        if any(d.stateless for d in found.values()) and not hardware.ffmpeg_reads_frames():
            print("The FFmpeg of this system was built without --enable-v4l2-request: these decoders stay unused")
        return 0
    GLib.set_application_name("Vibe Player")
    return App().run(sys.argv)


if __name__ == "__main__":
    sys.exit(main())
