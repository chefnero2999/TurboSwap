#!/usr/bin/env bash
# Builds and runs tests/engine_test.cpp on the host, not on a phone.
#
# Why this exists: that test file was committed and never compiled by anything. A test no
# build step runs is not a safety net — it is a file that rots silently and cannot fail. This
# compiles the same C++ engine sources the APK uses, against the host toolchain, and runs the
# assertions. It needs no Android SDK, no device and no emulator.
#
# It does not prove anything about GLES output — that needs a GPU. It proves the maths
# (alignment, pose, blend) still does what the asserts say.
set -euo pipefail
cd "$(dirname "$0")/.."

CXX_BIN="${CXX:-}"
if [ -z "$CXX_BIN" ]; then
  for c in clang++ g++ c++; do
    if command -v "$c" >/dev/null 2>&1; then CXX_BIN="$c"; break; fi
  done
fi
if [ -z "$CXX_BIN" ]; then
  echo "run_native_tests: no C++ compiler found (tried clang++, g++, c++)." >&2
  exit 2
fi

ENGINE=android/app/src/main/cpp/engine
OUT="${TMPDIR:-/tmp}/turboswap_engine_test"

echo "Compiling tests/engine_test.cpp with $CXX_BIN ..."
"$CXX_BIN" -std=c++17 -O1 -w \
  -Iandroid/app/src/main/cpp \
  tests/engine_test.cpp \
  "$ENGINE/swap_engine.cpp" \
  "$ENGINE/face_mesh_3d.cpp" \
  "$ENGINE/hybrid_aligner.cpp" \
  "$ENGINE/pose_solver_3d.cpp" \
  "$ENGINE/relight_and_blend.cpp" \
  -o "$OUT"

echo "Running ..."
"$OUT"
echo "Native engine tests passed."
