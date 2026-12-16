#!/usr/bin/env bash
# Build 134: every gate in order, fail-fast, one heavy process at a time.
#   restore tools -> pub get -> analyze -> Dart tests -> Java lock tests -> debug Flutter assemble
#   -> Kotlin targeted tests (Gradle) -> changelog guard -> AOT pre-run -> release build
#   -> verify -> rename -> upload -> download check -> remove local copies.
set -o pipefail
cd /home/user || exit 1
LOG=/home/user/project-notes/build-134-chain.log
: > "$LOG"
VER=1.1.0.45
BUILD=134
NAME="turboswap-${VER}-b${BUILD}-arm64.apk"
step() { echo "=== $1 ===" | tee -a "$LOG"; }
fail() { echo "FAILED: $1" | tee -a "$LOG"; exit 1; }

# A leftover Dart frontend_server (from flutter tool runs) held ~800 MB and got the Gradle daemon
# OOM-killed in Build 134's first attempt. Stop stray Dart/Flutter helpers before every heavy step.
sweep() {
  pkill -f 'frontend_server|dartaotruntime|dartvm' 2>/dev/null
  sleep 3
  echo "sweep: avail $(free -m | awk '/^Mem:/{print $7}') MB" | tee -a "$LOG"
}

step "restore tools (only if missing)"
chmod +x android/gradlew
if [ ! -x /var/tmp/turboswap-tools/flutter/bin/flutter ]; then
  bash scripts/v2_restore_build_tools.sh >> "$LOG" 2>&1 || fail restore
fi
source scripts/v2_build_environment.sh >/dev/null 2>&1

step "pub get"
flutter pub get >> "$LOG" 2>&1 || fail pubget

step "analyze changed files (errors fail)"
flutter analyze lib/widgets/video_face_lock.dart lib/screens/video_swap_screen.dart lib/screens/v2_swap_screen.dart lib/services/engine_bridge.dart > project-notes/build-134-analyze.log 2>&1
cat project-notes/build-134-analyze.log >> "$LOG"
if grep -q " error " project-notes/build-134-analyze.log; then fail analyze; fi

step "dart tests (lock helpers)"
flutter test test/video_face_lock_test.dart >> "$LOG" 2>&1 || fail darttest

step "java lock tracker tests"
L=tools/lib; O=/tmp/b130/tests; rm -rf $O; mkdir -p $O
JAVA_BIN=$(dirname "$(command -v javac)")
$JAVA_BIN/javac -nowarn -d $O -cp $L/junit-4.13.2.jar:$L/hamcrest-core-1.3.jar \
  android/app/src/main/java/com/neroturbo/swap/v2/FaceLockTracker.java \
  android/app/src/test/java/com/neroturbo/swap/v2/FaceLockTrackerTest.java >> "$LOG" 2>&1 || fail javac
$JAVA_BIN/java -cp $O:$L/junit-4.13.2.jar:$L/hamcrest-core-1.3.jar org.junit.runner.JUnitCore com.neroturbo.swap.v2.FaceLockTrackerTest >> "$LOG" 2>&1 || fail javatest

step "debug flutter assemble (alone, before Gradle)"
bash scripts/build_127_flutter_debug_assemble.sh >> "$LOG" 2>&1 || fail debugassemble

step "kotlin targeted tests (gradle)"
sweep
bash scripts/build_127_targeted_kotlin_tests.sh >> "$LOG" 2>&1
grep -q "TEST_EXIT=0" "$LOG" || fail kotlintests

step "changelog guard"
bash scripts/check_changelog.sh >> "$LOG" 2>&1 || fail changelog

step "AOT pre-run (alone)"
bash scripts/build_126_aot_prerun.sh >> "$LOG" 2>&1 || fail aot

step "release build"
sweep
bash scripts/build_126_instrumented.sh >> "$LOG" 2>&1 || fail release
A=build/app/outputs/flutter-apk/app-release.apk
[ -f "$A" ] || fail "no apk"

step "verify"
B=/var/tmp/turboswap-tools/android-sdk/build-tools/37.0.0
"$B/aapt2" dump badging "$A" | grep -o "versionCode='[0-9]*' versionName='[^']*'" | tee -a "$LOG"
"$B/apksigner" verify -v "$A" 2>&1 | grep "v2 scheme" | tee -a "$LOG"
unzip -l "$A" | grep -ci "\.onnx" | sed 's/^/onnx files: /' | tee -a "$LOG"
SUM=$(sha256sum "$A" | cut -d' ' -f1); echo "sha256 $SUM" | tee -a "$LOG"

step "rename and upload as $NAME"
cp "$A" "/tmp/$NAME"
R=$(curl -s -m 300 -F "file=@/tmp/$NAME" -F "expire=172800" https://tmpfiles.org/api/v1/upload)
echo "$R" | tee -a "$LOG"
URL=$(echo "$R" | python3 -c 'import json,sys; print(json.load(sys.stdin)["data"]["url"])' 2>/dev/null)
[ -n "$URL" ] || fail upload
PAGE=$(curl -s -m 120 -L "$URL" | grep -io 'href="https://tmpfiles.org/dl/[^"]*"' | head -1 | sed 's/^href="//; s/"$//')
echo "DOWNLOAD=$PAGE" | tee -a "$LOG"
curl -s -m 300 -L -o "/tmp/chk_$NAME" "$PAGE"
DL=$(sha256sum "/tmp/chk_$NAME" | cut -d' ' -f1)
echo "DOWNLOAD_SHA=$DL" | tee -a "$LOG"
[ "$DL" = "$SUM" ] || fail "download hash mismatch"

step "clean local copies"
rm -f "/tmp/$NAME" "/tmp/chk_$NAME" "$A" build/app/outputs/apk/release/app-release.apk
echo "CHAIN_DONE" | tee -a "$LOG"
