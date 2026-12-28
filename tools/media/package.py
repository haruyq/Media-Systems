"""Collect shared libraries from verified upstream distributions, at build time only."""
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys

platform = sys.argv[1]
work = Path(os.environ.get("MEDIA_BUILD_DIR", "build/media"))
runtime = work / "runtime"
licenses = runtime / "licenses"
arm = platform.endswith("aarch64")
if platform not in {f"{system}-{arch}" for system in ("windows", "linux", "macos") for arch in ("x86_64", "aarch64")}:
    raise ValueError(f"Unknown platform: {platform}")

def copy(source, target):
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, target)


def digest(file):
    return hashlib.sha256(file.read_bytes()).hexdigest()


def windows():
    prefix = Path(os.environ["NATIVE_PREFIX"])
    objdump = "llvm-objdump" if arm else "objdump"
    if not arm and os.environ.get("INCLUDE_SOURCES", "1") == "1":
        for package, source in (("libx264", "x264"), ("libvpl", "libvpl")):
            package_version = subprocess.check_output(
                ["pacman", "-Q", "mingw-w64-ucrt-x86_64-" + package], text=True).split()[1]
            name = f"mingw-w64-{source}-{package_version}.src.tar.zst"
            subprocess.run(["curl", "-fsSL", "--retry", "3", "https://repo.msys2.org/mingw/sources/" + name,
                            "-o", str(work / "sources" / name)], check=True)
    for group in ("ffmpeg", "audio"):
        directory = runtime / group
        pending = list(directory.glob("*.dll"))
        while pending:
            info = subprocess.check_output([objdump, "-p", pending.pop()], text=True, errors="replace")
            for dll in re.findall(r"DLL Name:\s*(\S+)", info):
                if "dvdcss" in dll.lower():
                    raise ValueError(f"Unexpected dependency: {dll}")
                source = prefix / "bin" / dll
                if source.is_file() and not (directory / dll).exists():
                    copy(source, directory / dll)
                    pending.append(directory / dll)
                    location = "/" + prefix.name.lower() + "/bin/" + dll
                    package = subprocess.check_output(["pacman", "-Qqo", location], text=True).strip()
                    for notice in (prefix / "share/licenses" / package.split("-", 4)[-1]).glob("*"):
                        if notice.is_file():
                            copy(notice, licenses / package / (notice.name + ".txt"))


def linux():
    files = []
    system = re.compile(r"(lib(c|dl|pthread|m|rt|resolv|util|gcc_s|stdc\+\+|anl|mvec)\.so\.|ld-linux)")
    for group in ("audio", "ffmpeg"):
        directory = runtime / group
        for file in list(directory.rglob("*.so*")):
            if group == "ffmpeg" and file.name != "libcms-media.so":
                continue
            info = subprocess.check_output(["ldd", file], text=True)
            if "not found" in info:
                raise ValueError(info)
            for name, location in re.findall(r"(\S+) => (/\S+)", info):
                if not system.match(name) and not (directory / name).exists():
                    copy(Path(location), directory / name)
                    files.append(Path(location))
        for file in directory.rglob("*.so*"):
            if group == "ffmpeg" and file.name.startswith(("libav", "libsw", "libcms")):
                continue
            rpath = "$ORIGIN" + "/.." * (len(file.relative_to(directory).parts) - 1)
            subprocess.run(["patchelf", "--set-rpath", rpath, file], check=True)
    paths = {str(file.resolve()) for file in files}
    paths.update({str(file) for file in files})
    owners = subprocess.run(["dpkg-query", "-S", *sorted(paths)], text=True, stdout=subprocess.PIPE,
                            stderr=subprocess.DEVNULL)
    packages = sorted({line.split(":")[0] for line in owners.stdout.splitlines()})
    for package in packages:
        notice = Path("/usr/share/doc", package, "copyright")
        if notice.is_file():
            copy(notice, licenses / f"{package}.txt")
    sources = subprocess.check_output(
        ["dpkg-query", "-W", "-f", "${Package} ${Version} https://launchpad.net/ubuntu/+source/${source:Package}/${source:Version}\n",
         *packages])
    (licenses / "linux-packages.txt").write_bytes(sources)
    (work / "sources" / f"{platform}.txt").write_bytes(sources)

if platform.startswith("windows"):
    windows()
elif platform.startswith("linux"):
    linux()

for group in ("audio", "ffmpeg"):
    directory = runtime / group
    entries = [f"{digest(file)}  {file.relative_to(directory).as_posix()}\n"
               for file in sorted(directory.rglob("*")) if file.is_file() and file.name != "SHA256SUMS"]
    (directory / "SHA256SUMS").write_text("".join(entries), encoding="utf-8", newline="\n")
    print(group, len(entries), "libraries")
destination_root = Path(os.environ.get("MEDIA_NATIVES_DIR", "build/media-natives")).resolve()
destination = destination_root / platform
if destination.resolve().parent != destination_root:
    raise ValueError(f"Invalid destination: {destination}")
if destination.exists():
    shutil.rmtree(destination)
shutil.copytree(runtime, destination)
