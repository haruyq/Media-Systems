"""Collect shared libraries from verified upstream distributions, at build time only."""
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tarfile
import zipfile

platform = sys.argv[1]
work = Path("build/media")
runtime = work / "runtime"
licenses = runtime / "licenses"
vlc = runtime / "vlc"
vlc.mkdir(exist_ok=True)
arm = platform.endswith("aarch64")
version = "3.0.24"
base = f"https://download.videolan.org/pub/videolan/vlc/{version}"
skip = {"gui", "visualization", "lua", "access_output", "mux", "services_discovery", "control", "video_splitter"}


def copy(source, target):
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, target)


def digest(file):
    return hashlib.sha256(file.read_bytes()).hexdigest()


def download(name, expected):
    file = work / name.split("/")[-1]
    if not file.exists():
        subprocess.run(["curl", "-fsSL", "--retry", "4", f"{base}/{name}", "-o", str(file)], check=True)
    if digest(file) != expected:
        raise ValueError(f"Wrong checksum for {name}")
    return file


def kept(plugin):
    if plugin.parent.name in skip or plugin.name.startswith(("libaccess_output_", "libmux_", "liblua_",
                                                            "libmacosx_", "libncurses_", "libdvdread_", "libdvdnav_", "libbluray_")):
        return False
    return not plugin.name.startswith("libstream_out_") or plugin.name.startswith(
        ("libstream_out_smem_", "libstream_out_transcode_"))


def windows():
    arch = "winarm64" if arm else "win64"
    archive = download(f"{arch}/vlc-{version}-{arch}.zip",
                       "f096226211f67f8e06e50cd0d6a948d842db128ff22a676dc1ca1cc6114baba5" if arm else
                       "fcf30850371ad10c9373cc4f0f4501e7dee49e3e9ae9f20c72fb2661a1ca6323")
    with zipfile.ZipFile(archive) as files:
        for name in files.namelist():
            path = Path(*Path(name).parts[1:])
            if path.name == "COPYING.txt":
                (licenses / "VLC.txt").write_bytes(files.read(name))
            if path.name in ("libvlc.dll", "libvlccore.dll") or (
                    path.parts and path.parts[0] == "plugins" and path.suffix == ".dll" and kept(path)):
                (vlc / path).parent.mkdir(parents=True, exist_ok=True)
                (vlc / path).write_bytes(files.read(name))

    prefix = Path(os.environ["NATIVE_PREFIX"])
    objdump = "llvm-objdump" if arm else "objdump"
    if not arm:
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


def macos():
    arch = "arm64" if arm else "intel64"
    archive = download(f"macosx/vlc-{version}-{arch}.dmg",
                       "64a89d93cdd30b0e97131743e246373db82d6826ea882d265d46d74b136da2b7" if arm else
                       "1ef6c903e2dc026d4e58ddf7b2a9ed0eb6f8caf80a9a9f46f96490340b962707")
    mount = (work / "mount").absolute()
    subprocess.run(["hdiutil", "attach", "-readonly", "-nobrowse", "-mountpoint", mount, archive], check=True)
    try:
        root = mount / "VLC.app/Contents/MacOS"
        for name in ("libvlc.5.dylib", "libvlccore.9.dylib"):
            copy(root / "lib" / name, vlc / "lib" / re.sub(r"\.\d+\.", ".", name))
        for plugin in (root / "plugins").glob("*.dylib"):
            if kept(plugin):
                copy(plugin, vlc / "plugins" / plugin.name)
        for file in (root.parent / "Resources").glob("COPYING*"):
            copy(file, licenses / "VLC.txt")
    finally:
        subprocess.run(["hdiutil", "detach", mount], check=True)


def linux():
    triple = subprocess.check_output(["gcc", "-dumpmachine"], text=True).strip()
    lib = Path("/usr/lib", triple)
    files = [lib / "libvlc.so.5", lib / "libvlccore.so.9"]
    files += [file for file in (lib / "vlc/plugins").rglob("*_plugin.so") if kept(file)]
    system = re.compile(r"(lib(c|dl|pthread|m|rt|resolv|util|gcc_s|stdc\+\+|anl|mvec)\.so\.|ld-linux)")
    for file in files:
        path = file.relative_to(lib)
        copy(file, vlc / path)
    for group in ("vlc", "audio", "ffmpeg"):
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


if platform.startswith(("windows", "macos")):
    source = download(f"vlc-{version}.tar.xz", "e7cab503d1d7d5849b89d2cf0e1ee60d0ef6d012407791b644b9cfc0cc225fdf")
    with tarfile.open(source) as archive:
        for name in ("COPYING", "COPYING.LIB", "AUTHORS"):
            if f"vlc-{version}/{name}" in archive.getnames():
                (licenses / f"VLC-{name}.txt").write_bytes(archive.extractfile(f"vlc-{version}/{name}").read())
    if platform == "windows-x86_64":
        copy(source, work / "sources" / source.name)

if platform.startswith("windows"):
    windows()
elif platform.startswith("macos"):
    macos()
else:
    linux()

for group in ("vlc", "audio", "ffmpeg"):
    directory = runtime / group
    entries = [f"{digest(file)}  {file.relative_to(directory).as_posix()}\n"
               for file in sorted(directory.rglob("*")) if file.is_file() and file.name != "SHA256SUMS"]
    (directory / "SHA256SUMS").write_text("".join(entries), encoding="utf-8", newline="\n")
    print(group, len(entries), "libraries")
shutil.copytree(runtime, Path("build/media-natives", platform), dirs_exist_ok=True)
