"""What this phone decodes in hardware, asked from the kernel (V4L2). Nothing here is a list of phones."""
import ctypes
import fcntl
import glob
import os
from dataclasses import dataclass

CODECS = {"h264": "H.264", "hevc": "HEVC", "vp9": "VP9", "av1": "AV1", "vp8": "VP8",
          "mpeg2video": "MPEG-2", "mpeg4": "MPEG-4"}
# Easy for any processor, while the hardware for them is often missing or faulty: software unless the user picks the hardware.
OLD = ("vp8", "mpeg2video", "mpeg4")

# Coded formats of videodev2.h: complete streams ("stateful", Qualcomm Venus) and parsed frames ("stateless",
# Hantro, Rockchip, MediaTek, Allwinner). mpv reaches the two through different decoders.
STATEFUL = {b"H264": "h264", b"HEVC": "hevc", b"VP90": "vp9", b"AV01": "av1", b"VP80": "vp8", b"MPG2": "mpeg2video", b"MPG4": "mpeg4"}
STATELESS = {b"S264": "h264", b"S265": "hevc", b"VP9F": "vp9", b"AV1F": "av1", b"VP8F": "vp8", b"MG2S": "mpeg2video"}

_CAP_M2M = 0x4000 | 0x8000
_CAP_DEVICE_CAPS = 0x80000000
_BUF_OUTPUT, _BUF_OUTPUT_MPLANE = 2, 10


class _Capability(ctypes.Structure):
    _fields_ = [("driver", ctypes.c_char * 16), ("card", ctypes.c_char * 32), ("bus_info", ctypes.c_char * 32),
                ("version", ctypes.c_uint32), ("capabilities", ctypes.c_uint32), ("device_caps", ctypes.c_uint32),
                ("reserved", ctypes.c_uint32 * 3)]


class _FmtDesc(ctypes.Structure):
    _fields_ = [("index", ctypes.c_uint32), ("type", ctypes.c_uint32), ("flags", ctypes.c_uint32),
                ("description", ctypes.c_char * 32), ("pixelformat", ctypes.c_uint32),
                ("mbus_code", ctypes.c_uint32), ("reserved", ctypes.c_uint32 * 3)]


class _FrmSize(ctypes.Structure):
    _fields_ = [("index", ctypes.c_uint32), ("pixel_format", ctypes.c_uint32), ("type", ctypes.c_uint32),
                ("size", ctypes.c_uint32 * 6), ("reserved", ctypes.c_uint32 * 2)]


def _ioc(direction, number, struct):
    return (direction << 30) | (ctypes.sizeof(struct) << 16) | (ord("V") << 8) | number


QUERYCAP = _ioc(2, 0, _Capability)
ENUM_FMT = _ioc(3, 2, _FmtDesc)
ENUM_FRAMESIZES = _ioc(3, 74, _FrmSize)


@dataclass(frozen=True)
class Decoder:
    """One codec the video hardware takes; a size of 0 means that the driver does not say."""
    codec: str
    stateless: bool
    max_width: int = 0
    max_height: int = 0

    def supports(self, width, height):
        if not (self.max_width and self.max_height and width and height):
            return True
        # An upright clip needs the same decoder as a landscape one.
        return (max(width, height) <= max(self.max_width, self.max_height)
                and min(width, height) <= min(self.max_width, self.max_height))


def _max_size(fd, pixelformat, ioctl):
    best = (0, 0)
    for index in range(64):
        s = _FrmSize(index=index, pixel_format=pixelformat)
        try:
            ioctl(fd, ENUM_FRAMESIZES, s)
        except OSError:
            break
        size = (s.size[0], s.size[1]) if s.type == 1 else (s.size[1], s.size[4])
        best = max(best, size, key=lambda wh: wh[0] * wh[1])
        if s.type != 1:
            break
    return best


def read_device(fd, ioctl=fcntl.ioctl):
    """The decoders of one opened /dev/video node; empty for cameras and encoders."""
    cap = _Capability()
    try:
        ioctl(fd, QUERYCAP, cap)
    except OSError:
        return []
    caps = cap.device_caps if cap.capabilities & _CAP_DEVICE_CAPS else cap.capabilities
    if not caps & _CAP_M2M:
        return []
    found = []
    for buf_type in (_BUF_OUTPUT_MPLANE, _BUF_OUTPUT):  # a decoder takes the coded stream on its output queue
        for index in range(64):
            f = _FmtDesc(index=index, type=buf_type)
            try:
                ioctl(fd, ENUM_FMT, f)
            except OSError:
                break
            fourcc = int(f.pixelformat).to_bytes(4, "little")
            codec = STATEFUL.get(fourcc) or STATELESS.get(fourcc)
            if codec:
                found.append(Decoder(codec, fourcc in STATELESS, *_max_size(fd, f.pixelformat, ioctl)))
    return found


def decoders(paths=None):
    """Best hardware decoder per codec."""
    best = {}
    for path in sorted(glob.glob("/dev/video*")) if paths is None else paths:
        try:
            fd = os.open(path, os.O_RDWR | os.O_NONBLOCK | os.O_CLOEXEC)
        except OSError:
            continue
        try:
            for d in read_device(fd):
                old = best.get(d.codec)
                if old is None or d.max_width * d.max_height > old.max_width * old.max_height:
                    best[d.codec] = d
        finally:
            os.close(fd)
    return best


def ffmpeg_reads_frames(configuration=None):
    """Whether the FFmpeg in use has the stateless decoders. The normal one does not (2026); some distributions add them."""
    if configuration is None:
        try:
            with open("/proc/self/maps") as f:  # the library mpv has loaded, not just any on this system
                path = next(line.split(None, 5)[5].strip() for line in f if "/libavcodec.so" in line)
            ask = ctypes.CDLL(path).avcodec_configuration
            ask.restype = ctypes.c_char_p
            configuration = ask().decode(errors="replace")
        except (OSError, StopIteration, AttributeError):
            return True  # not known: try it, mpv falls back to software
    return "--enable-v4l2-request" in configuration.split()


def phone_name():
    for path in ("/proc/device-tree/model", "/sys/class/dmi/id/product_name"):
        try:
            with open(path, "rb") as f:
                name = f.read().rstrip(b"\0\n").decode(errors="replace")
            if name:
                return name
        except OSError:
            pass
    return "This device"
