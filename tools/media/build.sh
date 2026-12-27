#!/usr/bin/env bash
set -euo pipefail

platform=${1:?Expected OS-architecture}
sdk=${MEDIA_BUILD_DIR:-build/media}/sdk
out=${MEDIA_BUILD_DIR:-build/media}/runtime/ffmpeg
compiler=g++
extra=()
case $platform in
    windows-*)
        if [[ $platform == windows-aarch64 ]]; then compiler=clang++; fi
        flags=(-shared -s -o "$out/cms-media.dll")
        if [[ -n ${GITHUB_ENV:-} ]]; then
            echo "NATIVE_PREFIX=$(cygpath -m "$MINGW_PREFIX")" >> "$GITHUB_ENV"
        fi
        ;;
    linux-*)
        extra=(-lsystemd)
        flags=(-shared -fPIC -s '-Wl,-rpath,$ORIGIN' -o "$out/libcms-media.so")
        ;;
    macos-*)
        compiler=clang++
        extra=(-framework CoreFoundation -framework IOKit -framework DiskArbitration)
        flags=(-dynamiclib -mmacosx-version-min=12.0 -Wl,-rpath,@loader_path -o "$out/libcms-media.dylib")
        ;;
esac
"$compiler" -std=c++17 -O2 -fvisibility=hidden -Wall "${flags[@]}" -I"$sdk/include" tools/media/media.cpp tools/media/drive.cpp tools/media/player.cpp \
    -L"$sdk/lib" -lavfilter -lavformat -lavcodec -lavutil -lswresample -lswscale "${extra[@]}"
