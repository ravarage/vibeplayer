import unittest
from _path import *  # noqa
from devcheck.phone import Phone
from devcheck.ctx import Ctx, Fail, controls_shown, file_uri, folder_order, natural_cmp, need
from devcheck.safety import Refused


class FakePhone(Phone):
    """Phone whose adb transport records commands (the safety filter still runs)."""

    def __init__(self, answers=None):
        self.calls_log = []
        self.answers = answers or {}
        super().__init__(runner=self._run)

    def _run(self, args, timeout):
        self.calls_log.append(args)
        text = " ".join(args)
        for k, v in self.answers.items():
            if k in text:
                return 0, v, ""
        return 0, "", ""


class PhoneTests(unittest.TestCase):
    def test_every_helper_passes_the_filter(self):
        p = FakePhone({"dumpsys power": "mWakefulness=Awake"})
        self.assertTrue(p.wake())
        p.key("KEYCODE_HOME"); p.tap(1, 2); p.double_tap(3, 4); p.swipe(1, 2, 3, 4, 300)
        p.long_press(5, 5); p.pids(); p.force_stop(); p.logcat_clear(); p.logcat_dump(); p.crash_buffer()
        p.start_activity(".ui.player.PlayerActivity", data=file_uri("/sdcard/Movies/vibeplayer-test/[Ironclad] a b.mkv"))
        p.start_activity(".MainActivity")
        p.ui_xml(); p.density_dp(); p.wm_size(); p.listing("/sdcard/Movies/vibeplayer-test")
        p.app_info(); p.vulkan_hash(); p.music_volume(); p.set_music_volume(5)
        self.assertGreater(len(p.calls_log), 20)

    def test_refuses_dangerous(self):
        p = FakePhone()
        for cmd in ("pm clear com.vibeplayer", "settings put system x 1", "reboot",
                    "cmd media_session volume --stream 2 --set 0", "am force-stop com.android.settings"):
            with self.assertRaises(Refused):
                p.sh(cmd)
        with self.assertRaises(Refused):
            p.run(["uninstall", "com.vibeplayer"])

    def test_volume_parse(self):
        p = FakePhone({"--get": "volume is 9 in range [0..15]"})
        self.assertEqual(p.music_volume(), 9)
        p = FakePhone({"dumpsys audio": "- STREAM_RING:\n Current: 3\n- STREAM_MUSIC:\n   Muted: false\n   streamVolume: 6\n"})
        self.assertEqual(p.music_volume(), 6)

    def test_density_and_size(self):
        p = FakePhone({"wm density": "Physical density: 420\n", "wm size": "Physical size: 1080x2400\n"})
        self.assertAlmostEqual(p.density_dp(), 2.625)
        self.assertEqual(p.wm_size(), (1080, 2400))

    def test_launch_uri_is_quoted_and_encoded(self):
        p = FakePhone()
        p.start_activity(".ui.player.PlayerActivity", data=file_uri("/sdcard/a b/[x].mkv"))
        cmd = p.calls_log[-1][1]
        self.assertIn("file:///sdcard/a%20b/%5Bx%5D.mkv", cmd)


class OrderTests(unittest.TestCase):
    def test_natural(self):
        names = ["ep 10.mkv", "ep 2.mkv", "B.mp4", "a.mp4", "[x] z.mkv", "notes.txt"]
        self.assertEqual(folder_order(names), ["[x] z.mkv", "a.mp4", "B.mp4", "ep 2.mkv", "ep 10.mkv"])
        self.assertLess(natural_cmp("a01", "a2"), 0)

    def test_need(self):
        with self.assertRaises(Fail):
            need(False, "x")


class TapTests(unittest.TestCase):
    """A button is tapped where the UI dump has it, or at its fixed place when there is no dump."""

    SHOWN = ('<hierarchy><node text="" content-desc="" resource-id="" clickable="false" bounds="[0,0][2400,1080]"/>'
             '<node text="" content-desc="Lock" resource-id="lock" clickable="true" bounds="[2200,60][2300,160]"/>'
             '<node text="" content-desc="Play or pause" resource-id="play_pause" clickable="true" bounds="[1100,440][1300,640]"/></hierarchy>')

    def ctx(self, *dumps):
        phone = FakePhone({"wm density": "Physical density: 400\n", "wm size": "Physical size: 1080x2400\n"})
        left, taps = list(dumps), []
        phone.ui_xml = lambda: left.pop(0) if len(left) > 1 else left[0]
        phone.tap = lambda x, y: taps.append((x, y))
        return Ctx(phone, "/nonexistent", sleep=lambda _: None), taps

    def test_a_button_of_the_dump(self):
        ctx, taps = self.ctx(self.SHOWN)
        self.assertTrue(controls_shown(ctx.nodes()))
        self.assertEqual(ctx.tap_top("lock"), "ui")
        self.assertEqual(taps, [(2250, 110)])

    def test_hidden_controls_are_shown_first(self):
        hidden = '<hierarchy><node text="" content-desc="" resource-id="" clickable="false" bounds="[0,0][2400,1080]"/></hierarchy>'
        ctx, taps = self.ctx(hidden, self.SHOWN)
        self.assertEqual(ctx.tap_top("lock"), "ui")
        self.assertEqual(taps, [(1200, 360), (2250, 110)])

    def test_fixed_places_without_a_dump(self):
        ctx, taps = self.ctx("")
        self.assertEqual(ctx.tap_top("lock"), "fixed-xy")
        for which in ("prev", "pause", "next"):
            ctx.tap_center_button(which)
        taps = [t for t in taps if t != (1200, 270)]  # shows the controls before looking for the button
        self.assertEqual(taps, [(2400 - 92, 112), (1200 - 210, 540), (1200, 540), (1200 + 210, 540)])


class CrashTests(unittest.TestCase):
    def test_a_crash_counts_once_for_each_check(self):
        crash = "E AndroidRuntime: FATAL EXCEPTION: main\nE AndroidRuntime: Process: com.vibeplayer, PID: 5\n"
        ctx = Ctx(FakePhone({"crash": crash}), "/nonexistent", sleep=lambda _: None)
        for name in ("one", "one", "two"):
            ctx.cur = name
            ctx.scan_crash()
        self.assertEqual(ctx.crashes, ["[one] FATAL EXCEPTION in com.vibeplayer", "[two] FATAL EXCEPTION in com.vibeplayer"])


if __name__ == "__main__":
    unittest.main()
