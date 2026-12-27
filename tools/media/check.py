"""Load the staged libraries without accessing a screen, microphone or network."""
import ctypes as c
import os
from pathlib import Path
import sys

platform = sys.argv[1]
root = Path("build/media-natives", platform).resolve()
if platform.startswith("windows"):
    prefix, suffix, player = "", ".dll", "libvlc.dll"
elif platform.startswith("macos"):
    prefix, suffix, player = "lib", ".dylib", "lib/libvlc.dylib"
    core = c.CDLL(str(root / "vlc/lib/libvlccore.dylib"), mode=c.RTLD_GLOBAL)
    os.environ["VLC_PLUGIN_PATH"] = str(root / "vlc/plugins")
else:
    prefix, suffix, player = "lib", ".so", "libvlc.so.5"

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
vlc = c.CDLL(str(root / "vlc" / player))
vlc.libvlc_get_version.restype = c.c_char_p
print(platform, vlc.libvlc_get_version(), len(ts), "bytes")
assert vlc.libvlc_get_version().startswith(b"3.")
vlc.libvlc_new.restype = c.c_void_p
args = (c.c_char_p * 2)(b"--no-plugins-cache", b"--quiet")
instance = vlc.libvlc_new(2, args)
assert instance
vlc.libvlc_release(c.c_void_p(instance))
