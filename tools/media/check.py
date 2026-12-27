"""Load the staged libraries without accessing a screen, microphone or network."""
import ctypes as c
import os
from pathlib import Path
import sys
import tempfile

platform = sys.argv[1]
root = Path(os.environ.get("MEDIA_NATIVES_DIR", "build/media-natives"), platform).resolve()
if platform.startswith("windows"):
    prefix, suffix = "", ".dll"
    search = os.add_dll_directory(str(root / "ffmpeg"))
elif platform.startswith("macos"):
    prefix, suffix = "lib", ".dylib"
else:
    prefix, suffix = "lib", ".so"

audio = c.CDLL(str(root / "audio" / (prefix + "cms-screen-audio" + suffix)))
assert audio.cms_audio
media = c.CDLL(str(root / "ffmpeg" / (prefix + "cms-media" + suffix)))
assert media.cms_screen
if not platform.startswith("windows"):
    assert media.cms_eject
ts = bytearray()


@c.CFUNCTYPE(c.c_int, c.c_int, c.c_void_p, c.c_int)
def receive(kind, data, size):
    if kind == 1:
        ts.extend(c.string_at(data, size))
    return 1


samples = bytes(44100 * 4)
error = c.create_string_buffer(1024)
media.cms_disc.argtypes = [c.c_int, c.c_char_p, c.c_int, c.c_char_p, c.c_int, c.c_char_p, *([c.c_int] * 6),
                           c.c_double, c.c_int, c.c_int, c.c_int, type(receive), c.c_char_p, c.c_int]
if media.cms_disc(1, b"", -1, samples, len(samples), b"ac3", 0, 0, 0, 0, -1, 0, 1., 0, 0, 2,
                  receive, error, len(error)):
    raise RuntimeError(error.value)
assert len(ts) > 20000 and len(ts) % 188 == 0 and set(ts[::188]) == {0x47}
formats = c.CDLL(str(next((root / "ffmpeg").glob(prefix + "avformat*" + suffix + "*"))))
formats.av_find_input_format.argtypes = [c.c_char_p]
formats.av_find_input_format.restype = c.c_void_p
for name in (b"mov", b"matroska", b"hls", b"dash", b"rtsp", b"ogg", b"flac", b"wav", b"mp3"):
    assert formats.av_find_input_format(name), name
formats.avio_enum_protocols.argtypes = [c.POINTER(c.c_void_p), c.c_int]
formats.avio_enum_protocols.restype = c.c_char_p
protocols = set()
state = c.c_void_p()
while protocol := formats.avio_enum_protocols(c.byref(state), 0):
    protocols.add(protocol)
assert {b"http", b"https", b"file", b"tcp"} <= protocols, protocols
print(platform, len(ts), "bytes", sorted(protocols))

media.cms_player_create.restype = c.c_void_p
media.cms_player_open.argtypes = [c.c_void_p, *([c.c_char_p] * 5), c.c_int, c.c_int, c.c_int, c.POINTER(c.c_int64)]
media.cms_player_next.argtypes = [c.c_void_p, c.POINTER(c.c_int64), c.POINTER(c.c_void_p)]
media.cms_player_release.argtypes = [c.c_void_p]
with tempfile.TemporaryDirectory() as directory:
    file = Path(directory, "sample.ts")
    file.write_bytes(ts)
    player = media.cms_player_create()
    assert player
    try:
        duration = c.c_int64()
        assert media.cms_player_open(player, str(file).encode("utf-8"), None, None, None, None, 0, 0, 200,
                                     c.byref(duration)) >= 0
        total = 0
        for _ in range(10000):
            info = (c.c_int64 * 3)()
            data = c.c_void_p()
            status = media.cms_player_next(player, info, c.byref(data))
            assert status >= 0
            if status == 0:
                break
            assert status == 1 and data and info[1] > 0
            total += info[1]
        else:
            raise AssertionError("Player did not reach EOF")
        assert total >= 40000, total
        print(platform, total, "decoded audio frames")
    finally:
        media.cms_player_release(player)
