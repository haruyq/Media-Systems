#!/usr/bin/env bash
set -euo pipefail
here=$(cd -- "$(dirname -- "$0")" && pwd)
work=${1:?Pass an output directory}
mkdir -p "$work"
out="$work/libcms-screen-audio.dylib"
clang++ -std=c++17 -dynamiclib -fobjc-arc -O2 -Wall -mmacosx-version-min=12.0 \
    -o "$out" "$here/screen_audio_macos.mm" \
    -framework Foundation -framework CoreAudio -framework AudioToolbox \
    -framework CoreMedia -framework CoreGraphics -weak_framework ScreenCaptureKit
strip -x "$out"
codesign --force --sign - "$out"
