import errno
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from vibeplayer import hardware as hw, library, policy  # noqa: E402
from vibeplayer.policy import Sample  # noqa: E402
from vibeplayer.store import Store  # noqa: E402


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
        self.assertEqual([d.codec for d in found], ["h264", "hevc", "vp9"])
        self.assertFalse(any(d.stateless for d in found))
        self.assertEqual(policy.hwdec_option({d.codec: d for d in found}), "v4l2m2m-copy,auto-safe")

    def test_stateless(self):
        found = hw.read_device(0, device(0x4000, [b"S264", b"AV1F"], size=(1920, 1088), discrete=True))
        self.assertEqual(found, [hw.Decoder("h264", True, 1920, 1088), hw.Decoder("av1", True, 1920, 1088)])
        self.assertEqual(policy.hwdec_option({d.codec: d for d in found}), "drm,drm-copy,auto-safe")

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

    def test_order_and_neighbours(self):
        d = self.tmp.name
        for n in ("Ep 10.mkv", "Ep 2.mkv", "Ep 2.srt", ".hidden.mkv", "50% done.mp4"):
            open(os.path.join(d, n), "w").close()
        self.assertEqual([os.path.basename(v) for v in library.videos_in(d)], ["50% done.mp4", "Ep 2.mkv", "Ep 10.mkv"])
        self.assertTrue(library.neighbour(os.path.join(d, "Ep 2.mkv"), 1).endswith("Ep 10.mkv"))
        self.assertIsNone(library.neighbour(os.path.join(d, "Ep 10.mkv"), 1))
        self.assertEqual(len(library.scan([d, d])), 1)
        self.assertEqual(library.scan(["/nonexistent"]), [])

    def test_store(self):
        path = os.path.join(self.tmp.name, "a", "state.json")
        s = Store(path)
        s.set_position("/v.mkv", 600, 1400)
        s.set_position("/done.mkv", 1390, 1400)
        s.record("c", "hw", 240, 3)
        s.software.add("hevc")
        s.save()
        s = Store(path)
        self.assertEqual((s.resume_at("/v.mkv"), s.resume_at("/done.mkv"), s.resume_at("/new.mkv")), (600, 0, 0))
        self.assertEqual((s.samples, s.software), ({"c|hw": Sample(240, 3)}, {"hevc"}))
        with open(path, "w") as f:
            f.write("{broken")
        self.assertEqual(Store(path).positions, {})
        self.assertTrue(os.path.exists(path + ".bad"))


if __name__ == "__main__":
    unittest.main()
