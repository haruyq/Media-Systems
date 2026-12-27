#!/usr/bin/env bash
set -euo pipefail

platform=${1:?Expected OS-architecture}
mkdir -p "${MEDIA_BUILD_DIR:-build/media}"
cd "${MEDIA_BUILD_DIR:-build/media}"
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
    extra+=(--target-os=mingw32 --enable-w32threads --enable-d3d11va --enable-dxva2 --enable-amf --enable-ffnvcodec --enable-nvenc --enable-libvpl --enable-schannel)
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
        extra+=(--enable-videotoolbox --enable-securetransport --install-name-dir=@loader_path)
    else
        triple=$(gcc -dumpmachine)
        export PKG_CONFIG_LIBDIR="$PKG_CONFIG_PATH:/usr/lib/$triple/pkgconfig:/usr/lib/pkgconfig:/usr/share/pkgconfig"
        extra+=(--enable-gnutls --enable-vaapi)
    fi
    if [[ $platform == linux-x86_64 ]]; then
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
    extra+=(--enable-pthreads)
fi

fetch dav1d.tar.gz https://codeload.github.com/videolan/dav1d/tar.gz/refs/tags/1.5.1 \
    fa635e2bdb25147b1384007c83e15de44c589582bb3b9a53fc1579cb9d74b695
fetch libxml2.tar.gz https://codeload.github.com/GNOME/libxml2/tar.gz/refs/tags/v2.14.5 \
    f52638e4d67135c49f676d1c8fcc4f9f35afb7ec9bfb4aee743e2e86d56e006b
fetch freetype.tar.gz https://codeload.github.com/freetype/freetype/tar.gz/refs/tags/VER-2-14-1 \
    44bd69d1f0750603410cfd4f26f1c5523c5a3a087a2dfa8639b757dc7c6677be
fetch harfbuzz.tar.gz https://codeload.github.com/harfbuzz/harfbuzz/tar.gz/refs/tags/11.2.1 \
    057d5754c3ac0c499bbf4d729d52acf134c7bb4ba8868ba22e84ae96bc272816
fetch fribidi.tar.gz https://codeload.github.com/fribidi/fribidi/tar.gz/refs/tags/v1.0.16 \
    5a1d187a33daa58fcee2ad77f0eb9d136dd6fa4096239199ba31e850d397e8a8
fetch libass.tar.gz https://codeload.github.com/libass/libass/tar.gz/refs/tags/0.17.5 \
    fa286fc9ee1ba3b932703a3df7b8474d01dc8abe29ec69b6fa68781dc4bf7acc
dep_prefix=$prefix
if [[ $platform == windows-* ]]; then dep_prefix=$(cygpath -m "$prefix"); fi
deps=(--prefix="$dep_prefix" --libdir=lib --buildtype=release --default-library=static -Db_staticpic=true --wrap-mode=nodownload)
meson setup build-dav1d dav1d-1.5.1 "${deps[@]}" -Denable_tools=false -Denable_tests=false
ninja -C build-dav1d -j"$jobs" install
meson setup build-libxml2 libxml2-2.14.5 "${deps[@]}" -Dminimum=true -Dpython=disabled -Diconv=disabled -Dzlib=disabled -Dlzma=disabled
ninja -C build-libxml2 -j"$jobs" install
meson setup build-freetype freetype-VER-2-14-1 "${deps[@]}" -Dbrotli=disabled -Dbzip2=disabled -Dharfbuzz=disabled -Dpng=disabled -Dzlib=internal
ninja -C build-freetype -j"$jobs" install
meson setup build-harfbuzz harfbuzz-11.2.1 "${deps[@]}" -Dglib=disabled -Dgobject=disabled -Dcairo=disabled -Dchafa=disabled \
    -Dicu=disabled -Dfreetype=enabled -Dtests=disabled -Dutilities=disabled -Ddocs=disabled -Dintrospection=disabled
ninja -C build-harfbuzz -j"$jobs" install
meson setup build-fribidi fribidi-1.0.16 "${deps[@]}" -Ddocs=false -Dbin=false -Dtests=false
ninja -C build-fribidi -j"$jobs" install
fonts=(-Dfontconfig=enabled -Dcoretext=disabled -Ddirectwrite=disabled)
if [[ $platform == macos-* ]]; then fonts=(-Dfontconfig=disabled -Dcoretext=enabled -Ddirectwrite=disabled); fi
if [[ $platform == windows-* ]]; then fonts=(-Dfontconfig=disabled -Dcoretext=disabled -Ddirectwrite=enabled); fi
meson setup build-libass libass-0.17.5 "${deps[@]}" "${fonts[@]}" -Dtest=disabled -Dcompare=disabled -Dprofile=disabled \
    -Dfuzz=disabled -Dcheckasm=disabled -Dlibunibreak=disabled
ninja -C build-libass -j"$jobs" install
cp dav1d-1.5.1/COPYING runtime/licenses/dav1d.txt
cp libxml2-2.14.5/Copyright runtime/licenses/libxml2.txt
cp freetype-VER-2-14-1/docs/FTL.TXT runtime/licenses/freetype.txt
cp harfbuzz-11.2.1/COPYING runtime/licenses/harfbuzz.txt
cp fribidi-1.0.16/COPYING runtime/licenses/fribidi.txt
cp libass-0.17.5/COPYING runtime/licenses/libass.txt
dep_cflags="-I$dep_prefix/include"
if [[ $platform == windows-* ]]; then dep_cflags+=" -DLIBXML_STATIC"; fi
extra+=(--pkg-config-flags=--static --extra-cflags="$dep_cflags" --extra-ldflags="-L$dep_prefix/lib")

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
    --enable-libx264 --enable-libdvdread --enable-libdvdnav --enable-libdav1d --enable-libxml2 --enable-libass --enable-zlib --enable-pic --enable-swscale --enable-swresample \
    --enable-protocol=file,pipe,http,https,tcp,tls,udp,rtp,crypto,data \
    --enable-demuxer=concat,dvdvideo,mxf,mpegts,mpegps,mpegvideo,h264,hevc,vc1,ac3,eac3,dts,aac,pcm_s16le,mov,matroska,hls,dash,rtsp,rtp,ogg,wav,flac,mp3,aiff,avi,asf,flv,live_flv,webvtt,srt,ass,subviewer,microdvd,image2,gif,apng,webp_pipe,amr,au,ape,wv,tta,m4v,mjpeg \
    --enable-muxer=mpegts --enable-bsf=h264_mp4toannexb \
    --enable-parsers --enable-decoder=mpeg1video,mpeg2video,mpeg4,h263,h263i,h263p,h264,hevc,vvc,vc1,wmv1,wmv2,wmv3,msmpeg4v1,msmpeg4v2,msmpeg4v3,vp6,vp6a,vp6f,vp7,vp8,vp9,av1,libdav1d,theora,mjpeg,mjpegb,huffyuv,ffv1,prores,dnxhd,cinepak,indeo3,indeo5,flv1,png,gif,apng,webp,bmp,rawvideo,ac3,eac3,dca,mlp,truehd,mp1,mp2,mp3,aac,aac_fixed,aac_latm,alac,opus,vorbis,flac,ape,wavpack,tta,wmalossless,wmapro,wmav1,wmav2,wmavoice,amrnb,amrwb,speex,pcm*,adpcm*,dvdsub,pgssub,webvtt,subrip,ass,ssa,movtext,text,microdvd,subviewer \
    --enable-hwaccels \
    --enable-encoder=libx264,ac3,h264_nvenc,h264_amf,h264_qsv,h264_videotoolbox \
    --enable-filter=scale,format,pad,hwdownload,gfxcapture,select,aselect,fps,setsar,setpts,asetpts,aresample,atrim,apad,bwdif,trim,aformat,buffer,buffersink,abuffer,abuffersink,ass,subtitles,transpose,hflip,vflip \
    "${extra[@]}" || { tail -120 ffbuild/config.log; exit 1; }
for feature in DVDVIDEO_DEMUXER LIBX264_ENCODER BWDIF_FILTER AC3_ENCODER MOV_DEMUXER MATROSKA_DEMUXER HLS_DEMUXER DASH_DEMUXER RTSP_DEMUXER HTTPS_PROTOCOL LIBDAV1D_DECODER OPUS_DECODER VORBIS_DECODER FLAC_DECODER SUBTITLES_FILTER; do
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
