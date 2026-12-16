#!/usr/bin/env bash
# Research instrumentation test library only. Does not build or modify the app APK.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_SDK_ROOT:=/var/tmp/turboswap-tools/android-sdk}"
NDK="$ANDROID_SDK_ROOT/ndk/28.2.13676358/toolchains/llvm/prebuilt/linux-x86_64"
OUT='android/app/src/androidTest/jniLibs/arm64-v8a/libv2neon_test.so'
mkdir -p "$(dirname "$OUT")"
"$NDK/bin/aarch64-linux-android30-clang++" -shared -fPIC -O3 -std=c++17 -Wall -Wextra \
  experiments/v2_neon/yuv_frame_jni.cpp -o "$OUT"
printf 'Built test-only JNI library %s\n' "$OUT"
sha256sum "$OUT"
