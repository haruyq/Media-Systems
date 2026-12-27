#!/usr/bin/env bash
set -euo pipefail

platform=${1:?Expected OS-architecture}
mkdir -p build/media
cd build/media
work=$PWD
prefix=$work/sdk
mkdir -p sources sdk runtime/ffmpeg runtime/licenses
jobs=${JOBS:-4}

fetch() {
    local archive=$1 url=$2 hash=$3
    if [[ ! -f sources/$archive ]]; then
        curl -fsSL --retry 3 "$url" -o "sources/$archive"
    fi
    if command -v sha256sum >/dev/null; then
        echo "$hash  sources/$archive" | sha256sum -c -
    else
        echo "$hash  sources/$archive" | shasum -a 256 -c -
    fi
    tar -xf "sources/$archive"
}

fetch ffmpeg.tar.gz https://codeload.github.com/FFmpeg/FFmpeg/tar.gz/refs/tags/n9.0.2 \
    6e374ed621e48faa40639307dff48ba6fe574a509977956d2cce9669b7cc27e9
cp FFmpeg-n9.0.2/COPYING.GPLv3 runtime/licenses/FFmpeg-GPLv3.txt
fetch dvdread.tar.xz https://download.videolan.org/pub/videolan/libdvdread/7.1.1/libdvdread-7.1.1.tar.xz \
        a0d47876548bec806774bbf8dbf20bb19ba139464383156b32eb8e59915b90a9
fetch dvdnav.tar.xz https://download.videolan.org/pub/videolan/libdvdnav/7.0.0/libdvdnav-7.0.0.tar.xz \
        a2a18f5ad36d133c74bf9106b6445806fa253b09141a46392550394b647b221e
opts=(--prefix="$prefix" --libdir=lib --buildtype=release -Db_staticpic=true -Denable_docs=false)
extra=()
if [[ $platform == windows-* ]]; then
    extra+=(--target-os=mingw32 --enable-w32threads --enable-d3d11va --enable-dxva2 --enable-amf --enable-ffnvcodec --enable-nvenc --enable-libvpl)
    if [[ $platform == windows-aarch64 ]]; then
        extra+=(--arch=aarch64 --cc=clang --cxx=clang++ --ar=llvm-ar --ranlib=llvm-ranlib --strip=llvm-strip --nm=llvm-nm)
    else
        extra+=(--arch=x86_64 --cc=gcc --cxx=g++)
    fi
    opts=(--prefix="$(cygpath -m "$prefix")" --libdir=lib --buildtype=release --default-library=shared -Denable_docs=false)
    export PKG_CONFIG_PATH="$(cygpath -m "$prefix")/lib/pkgconfig"
    pacman -Q > runtime/licenses/windows-packages.txt
else
    export PKG_CONFIG_PATH="$prefix/lib/pkgconfig"
    export PKG_CONFIG_LIBDIR="$PKG_CONFIG_PATH"
    if [[ $platform == macos-* ]]; then
        export MACOSX_DEPLOYMENT_TARGET=12.0
        extra+=(--enable-videotoolbox --install-name-dir=@loader_path)
    elif [[ $platform == linux-x86_64 ]]; then
        fetch nv-codec-headers.tar.gz https://codeload.github.com/FFmpeg/nv-codec-headers/tar.gz/refs/tags/n12.2.72.0 \
            dbeaec433d93b850714760282f1d0992b1254fc3b5a6cb7d76fc1340a1e47563
        make -C nv-codec-headers-n12.2.72.0 install PREFIX="$prefix" LIBDIR=lib
        extra+=(--enable-ffnvcodec --enable-nvenc)
    fi
    fetch x264.tar.gz https://codeload.github.com/mirror/x264/tar.gz/31e19f92f00c7003fa115047ce50978bc98c3a0d \
        d053c9d86988d6bc78237ca5205865c5ddf99c98ef4cd9927eec8f6d388f6dd9
    opts+=(--default-library=static)
    (
        cd x264-31e19f92f00c7003fa115047ce50978bc98c3a0d
        ./configure --prefix="$prefix" --enable-static --enable-pic --disable-cli --disable-opencl \
            --disable-lavf --disable-swscale --disable-ffms --disable-gpac --disable-lsmash
        make -j"$jobs" install-lib-static
    )
    cp x264-*/COPYING runtime/licenses/x264.txt
    extra+=(--enable-pthreads --pkg-config-flags=--static --extra-cflags="-I$prefix/include" --extra-ldflags="-L$prefix/lib")
fi

meson setup build-dvdread libdvdread-7.1.1 "${opts[@]}" -Dlibdvdcss=disabled
ninja -C build-dvdread install
meson setup build-dvdnav libdvdnav-7.0.0 "${opts[@]}" -Denable_examples=false
ninja -C build-dvdnav install
cp libdvdread-7.1.1/COPYING runtime/licenses/dvdread.txt
cp libdvdnav-7.0.0/COPYING runtime/licenses/dvdnav.txt

mkdir -p compile
cd compile
../FFmpeg-n9.0.2/configure --prefix="$prefix" --disable-autodetect --disable-programs --disable-static --enable-shared \
    --disable-doc --disable-debug --disable-avdevice --disable-everything --enable-gpl --enable-version3 \
    --enable-libx264 --enable-libdvdread --enable-libdvdnav --enable-pic --enable-swscale --enable-swresample \
    --enable-protocol=file,pipe,http,tcp \
    --enable-demuxer=concat,dvdvideo,mxf,mpegts,mpegps,mpegvideo,h264,hevc,vc1,ac3,eac3,dts,aac,pcm_s16le \
    --enable-muxer=mpegts --enable-bsf=h264_mp4toannexb \
    --enable-parsers --enable-decoder=mpeg1video,mpeg2video,mpeg4,h264,hevc,vc1,wmv3,ac3,eac3,dca,mlp,truehd,mp1,mp2,mp3,aac,aac_latm,pcm*,dvdsub,pgssub \
    --enable-encoder=libx264,ac3,h264_nvenc,h264_amf,h264_qsv,h264_videotoolbox \
    --enable-filter=scale,format,pad,hwdownload,gfxcapture,select,aselect,fps,setsar,setpts,asetpts,aresample,atrim,apad,bwdif,trim,aformat,buffer,buffersink,abuffer,abuffersink \
    "${extra[@]}"
for feature in DVDVIDEO_DEMUXER LIBX264_ENCODER BWDIF_FILTER AC3_ENCODER; do
    grep -q "^#define CONFIG_$feature 1" config_components.h || { echo "Missing $feature"; exit 1; }
done
if [[ $platform == windows-* ]]; then
    grep '^#define CONFIG_GFXCAPTURE_FILTER 1' config_components.h
fi
make -j"$jobs" install-libs install-headers
grep "^#define FFMPEG_CONFIGURATION " config.h > ../runtime/licenses/ffmpeg-config.txt
cd ..
case $platform in
    windows-*)
        cp sdk/bin/*.dll runtime/ffmpeg/
        ;;
    linux-*)
        for lib in sdk/lib/*.so; do
            name=$(patchelf --print-soname "$lib")
            cp -L "$lib" "runtime/ffmpeg/$name"
            patchelf --set-rpath '$ORIGIN' "runtime/ffmpeg/$name"
        done
        ;;
    macos-*)
        for lib in sdk/lib/*.dylib; do
            if [[ $lib =~ \.[0-9]+\.dylib$ && ! $lib =~ \.[0-9]+\.[0-9]+\.dylib$ ]]; then
                cp -L "$lib" runtime/ffmpeg/
            fi
        done
        ;;
esac
