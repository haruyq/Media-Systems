import hashlib
import io
from pathlib import Path
import re
import struct
import sys
import zipfile


distribution = sys.argv[2] if len(sys.argv) > 2 else "curseforge"
if distribution not in ("github", "curseforge"):
    raise SystemExit("Distribution must be github or curseforge")

github_only = ("org/haruyq/mediasystems/client/CookieReceiver", "org/haruyq/mediasystems/client/PoTokenProvider")


def shared_library(file, name, system, arch):
    head = file.read(4096)
    arm = arch == "aarch64"
    if head.startswith(b"MZ"):
        offset = struct.unpack_from("<I", head, 60)[0]
        machine = struct.unpack_from("<H", head, offset + 4)[0]
        return (system == "windows" and machine == (0xaa64 if arm else 0x8664)
                and name.endswith(".dll") and head[offset:offset + 4] == b"PE\0\0"
                and struct.unpack_from("<H", head, offset + 22)[0] & 0x2000)
    if head.startswith(b"\x7fELF"):
        if system != "linux" or head[4:6] != b"\x02\x01" or struct.unpack_from("<H", head, 18)[0] != (183 if arm else 62):
            return False
        order = "<"
        if not re.search(r"\.so(\.\d+)*$", name) or struct.unpack_from(order + "H", head, 16)[0] != 3:
            return False
        pos = struct.unpack_from("<Q", head, 32)[0]
        step, count = struct.unpack_from("<HH", head, 54)
        return not any(struct.unpack_from(order + "I", head, pos + i * step)[0] == 3 for i in range(count))
    if head[:4] in (b"\xcf\xfa\xed\xfe", b"\xce\xfa\xed\xfe"):
        return (system == "macos" and name.endswith(".dylib") and struct.unpack_from("<I", head, 12)[0] == 6
                and struct.unpack_from("<I", head, 4)[0] == (0x100000c if arm else 0x1000007))
    return False


def verify_media(jar):
    for system, prefix, suffix in (("windows", "", ".dll"),
                                  ("linux", "lib", ".so"),
                                  ("macos", "lib", ".dylib")):
        for arch in ("x86_64", "aarch64"):
            root = f"media_systems/natives/{system}-{arch}/"
            for group, required in (("audio", f"{prefix}cms-screen-audio{suffix}"),
                                    ("ffmpeg", f"{prefix}cms-media{suffix}")):
                base = root + group + "/"
                entries = set()
                for line in jar.read(base + "SHA256SUMS").decode().splitlines():
                    checksum, name = line.split("  ", 1)
                    if name in entries or name.startswith("/") or ".." in name or "dvdcss" in name.lower():
                        raise SystemExit(f"Invalid native library name {base}{name}")
                    entries.add(name)
                    with jar.open(base + name) as file:
                        if not shared_library(file, name.lower(), system, arch):
                            raise SystemExit(f"Invalid shared library {base}{name}")
                    with jar.open(base + name) as file:
                        if hashlib.file_digest(file, "sha256").hexdigest() != checksum:
                            raise SystemExit(f"Wrong library checksum for {base}{name}")
                packaged = {n[len(base):] for n in jar.namelist() if n.startswith(base) and not n.endswith("/")}
                if required not in entries or entries | {"SHA256SUMS"} != packaged:
                    raise SystemExit(f"Incomplete library set: {base}")
                if group == "ffmpeg":
                    for lib in ("avformat", "avfilter", "avcodec", "avutil", "swscale", "swresample"):
                        if not any(name.startswith(prefix + lib) for name in entries):
                            raise SystemExit(f"Missing {lib} in {base}")
            if root + "licenses/FFmpeg-GPLv3.txt" not in jar.namelist():
                raise SystemExit(f"Missing library notices: {root}")


def check_class(name, code, location):
    if b"--cookies-from-browser" in code:
        raise SystemExit(f"Unexpected direct browser cookie access in {location}")
    if distribution != "curseforge":
        return
    outer = name.removesuffix(".class").split("$", 1)[0]
    if any(outer == cls.lower() or cls.encode() in code for cls in github_only):
        raise SystemExit(f"Unexpected GitHub-only YouTube integration in {location}")
    if any(marker in code for marker in (b"/api/youtube-cookies", b"bgutil-ytdlp-pot-provider",
                                         b"bgutil-pot-", b"--plugin-dirs")):
        raise SystemExit(f"Unexpected cookie receiver or provider setup in {location}")
    if (b".cms-managed-yt-dlp" in code or b"\x01\x00\x02-U" in code
            or name.startswith("org/haruyq/mediasystems/client/tooldistribution$")):
        raise SystemExit(f"Unexpected tool installer or updater in {location}")
    if name == "org/haruyq/mediasystems/client/tooldistribution.class" and any(
            forbidden in code for forbidden in (b"java/lang/ProcessBuilder", b"java/net/")):
        raise SystemExit(f"Unexpected tool download or process execution in {location}")


def check(archive, label):
    with zipfile.ZipFile(archive) as jar:
        for entry in jar.infolist():
            if entry.is_dir():
                continue
            name = entry.filename.lower()
            location = f"{label}!{entry.filename}"
            with jar.open(entry) as file:
                magic = file.read(4)
            if name.startswith("org/haruyq/mediasystems/") and name.endswith(".class"):
                check_class(name, jar.read(entry), location)
            if "/vlc/" in name or "libvlc" in name:
                raise SystemExit(f"Unexpected VLC library in {location}")
            if (name.endswith((".exe", ".bat", ".cmd", ".com", ".msi", ".ps1", ".vbs", ".sh"))
                    or name.startswith("media_systems/screen-audio/")
                    or magic.startswith(b"MZ") and not name.endswith(".dll")
                    or magic == b"\x7fELF" and not re.search(r"\.so(\.\d+)*$", name)
                    or magic in (b"\xcf\xfa\xed\xfe", b"\xce\xfa\xed\xfe") and not name.endswith(".dylib")):
                raise SystemExit(f"Unexpected executable in {location}")
            if magic == b"PK\x03\x04" or name.endswith((".jar", ".zip")):
                check(io.BytesIO(jar.read(entry)), location)
        return set(jar.namelist())


targets = tuple(sys.argv[3:]) or ("1.21.1-neoforge", "1.21.1-fabric", "1.20.1-forge", "1.20.1-fabric")
for target in targets:
    path = Path("build/distributions") / distribution / f"media_systems-{sys.argv[1]}+mc{target}.jar"
    names = check(path, path.name)
    with zipfile.ZipFile(path) as jar:
        if jar.read("media_systems/distribution.txt").decode().strip() != distribution:
            raise SystemExit(f"Wrong distribution in {path}")
        marker = f"Media-Systems-Distribution: {distribution}"
        if marker not in jar.read("META-INF/MANIFEST.MF").decode():
            raise SystemExit(f"Wrong manifest distribution in {path}")
        backend = jar.read("org/haruyq/mediasystems/client/ToolDistribution.class")
        if distribution == "github" and b".cms-managed-yt-dlp" not in backend:
            raise SystemExit(f"Missing GitHub tool setup in {path}")
        if distribution == "github":
            for cls in github_only:
                if cls + ".class" not in names:
                    raise SystemExit(f"Missing {cls} in {path}")
        verify_media(jar)
    for os, arches, prefix, ext in (("windows", ("x86_64", "aarch64"), "", "dll"),
                                   ("linux", ("x86_64", "aarch64", "aarch32"), "lib", "so"),
                                   ("macos", ("x86_64", "aarch64"), "lib", "dylib")):
        for arch in arches:
            platform = f"{os}-{arch}"
            lib = f"media_systems/webrtc/{platform}/{prefix}webrtc-java-{platform}.{ext}"
            if lib not in names:
                raise SystemExit(f"Missing {lib} in {path}")
    print(hashlib.sha256(path.read_bytes()).hexdigest(), path.name)
