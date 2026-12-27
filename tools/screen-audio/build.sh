#!/usr/bin/env bash
set -euo pipefail
here=$(cd -- "$(dirname -- "$0")" && pwd)
work=${1:?Pass an output directory}
mkdir -p "$work"
compiler=g++
[[ ${MSYSTEM:-} != CLANGARM64 ]] || compiler=clang++
"$compiler" -std=c++17 -O2 -s -shared -static -Wall -o "$work/cms-screen-audio.dll" "$here/screen_audio.cpp" \
    -lmmdevapi -lole32 -luuid
