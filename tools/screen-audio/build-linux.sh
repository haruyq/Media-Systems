#!/usr/bin/env bash
set -euo pipefail
here=$(cd -- "$(dirname -- "$0")" && pwd)
work=${1:?Pass an output directory}
mkdir -p "$work"
g++ -std=c++17 -O2 -s -shared -fPIC -fvisibility=hidden -Wall -o "$work/libcms-screen-audio.so" \
    "$here/screen_audio_linux.cpp" -lpulse -lxcb
