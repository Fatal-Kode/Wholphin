#!/usr/bin/env bash
set -euo pipefail

root=$(pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
toolchain="$ANDROID_SDK_ROOT/ndk/$NDK_VERSION/toolchains/llvm/prebuilt/linux-x86_64/bin"

git clone --depth 1 --branch n9.0 https://github.com/FFmpeg/FFmpeg.git "$work/ffmpeg"

build_abi() (
    local abi=$1 arch=$2 triple=$3
    shift 3
    local build="$work/$abi" prefix="$work/$abi/install"
    mkdir -p "$build"
    cd "$build"
    "$work/ffmpeg/configure" --prefix="$prefix" --target-os=android --arch="$arch" --enable-cross-compile \
        --cc="$toolchain/${triple}24-clang" --cxx="$toolchain/${triple}24-clang++" \
        --ar="$toolchain/llvm-ar" --nm="$toolchain/llvm-nm" --ranlib="$toolchain/llvm-ranlib" \
        --enable-pic --enable-static --disable-shared --disable-programs --disable-doc \
        --disable-everything --disable-autodetect --disable-avformat --disable-swresample \
        --enable-avcodec --enable-avfilter --enable-swscale --enable-decoder=mpeg2video \
        --enable-filter=buffer,buffersink,fieldmatch,bwdif,decimate "$@"
    make -j"$(nproc)"
    make install

    local output="$root/app/src/main/jniLibs/$abi"
    mkdir -p "$output"
    "$toolchain/${triple}24-clang++" -std=c++17 -O2 -fPIC -shared -static-libstdc++ \
        -I"$prefix/include" "$root/hard-telecine/HardTelecineDecoder.cpp" "$root/hard-telecine/AndroidBridge.cpp" \
        -L"$prefix/lib" -lavfilter -lavcodec -lswscale -lavutil -landroid -lm -ldl \
        -Wl,--no-undefined -o "$output/libwholphin_ivtc.so"
)

build_abi arm64-v8a aarch64 aarch64-linux-android
build_abi armeabi-v7a arm armv7a-linux-androideabi --cpu=armv7-a
