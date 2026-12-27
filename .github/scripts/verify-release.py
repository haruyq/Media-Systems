import hashlib
import io
from pathlib import Path
import sys
import zipfile


def check(archive, label):
    with zipfile.ZipFile(archive) as jar:
        for entry in jar.infolist():
            if entry.is_dir():
                continue
            name = entry.filename.lower()
            location = f"{label}!{entry.filename}"
            with jar.open(entry) as file:
                magic = file.read(4)
            if (name.endswith((".exe", ".bat", ".cmd", ".com", ".msi", ".ps1", ".vbs", ".sh"))
                    or name.startswith("media_systems/screen-audio/")
                    or magic.startswith(b"MZ") and not name.endswith(".dll")
                    or magic == b"\x7fELF" and not name.endswith(".so")
                    or magic in (b"\xcf\xfa\xed\xfe", b"\xce\xfa\xed\xfe") and not name.endswith(".dylib")):
                raise SystemExit(f"Unexpected executable in {location}")
            if magic == b"PK\x03\x04" or name.endswith((".jar", ".zip")):
                check(io.BytesIO(jar.read(entry)), location)
        return set(jar.namelist())


for target in ("1.21.1-neoforge", "1.21.1-fabric", "1.20.1-forge", "1.20.1-fabric"):
    path = Path("versions") / target / "build/libs" / f"media_systems-{sys.argv[1]}+mc{target}.jar"
    names = check(path, path.name)
    for os, arches, prefix, ext in (("windows", ("x86_64", "aarch64"), "", "dll"),
                                   ("linux", ("x86_64", "aarch64", "aarch32"), "lib", "so"),
                                   ("macos", ("x86_64", "aarch64"), "lib", "dylib")):
        for arch in arches:
            platform = f"{os}-{arch}"
            lib = f"media_systems/webrtc/{platform}/{prefix}webrtc-java-{platform}.{ext}"
            if lib not in names:
                raise SystemExit(f"Missing {lib} in {path}")
    print(hashlib.sha256(path.read_bytes()).hexdigest(), path.name)
