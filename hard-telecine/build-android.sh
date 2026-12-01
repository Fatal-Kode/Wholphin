#!/usr/bin/env bash
set -euo pipefail

root=$(pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
toolchain="$ANDROID_SDK_ROOT/ndk/$NDK_VERSION/toolchains/llvm/prebuilt/linux-x86_64/bin"
prefix="$work/install"

git clone --depth 1 --branch n9.0 https://github.com/FFmpeg/FFmpeg.git "$work/ffmpeg"
cd "$work/ffmpeg"
./configure --prefix="$prefix" --target-os=android --arch=aarch64 --enable-cross-compile \
    --cc="$toolchain/aarch64-linux-android24-clang" --cxx="$toolchain/aarch64-linux-android24-clang++" \
    --ar="$toolchain/llvm-ar" --nm="$toolchain/llvm-nm" --ranlib="$toolchain/llvm-ranlib" \
    --enable-pic --enable-static --disable-shared --disable-programs --disable-doc \
    --disable-everything --disable-autodetect --disable-avformat --disable-swresample \
    --enable-avcodec --enable-avfilter --enable-swscale --enable-decoder=mpeg2video \
    --enable-filter=buffer,buffersink,fieldmatch,bwdif,decimate
make -j"$(nproc)"
make install

output="$root/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$output"
"$toolchain/aarch64-linux-android24-clang++" -std=c++17 -O2 -fPIC -shared -static-libstdc++ \
    -I"$prefix/include" "$root/hard-telecine/HardTelecineDecoder.cpp" "$root/hard-telecine/AndroidBridge.cpp" \
    -L"$prefix/lib" -lavfilter -lavcodec -lswscale -lavutil -landroid -lm -ldl \
    -Wl,--no-undefined -o "$output/libwholphin_ivtc.so"
