#!/usr/bin/env bash
# Build 127: full chain from a clean sandbox. Restore tools, pub get, changelog guard,
# AOT pre-run, release build, verify, upload to tmpfiles.org (48 h).
set -o pipefail
cd /home/user || exit 1
LOG=/home/user/project-notes/build-129-release-chain.log
: > "$LOG"
step() { echo "=== $1 ===" | tee -a "$LOG"; }

step "restore tools"
chmod +x android/gradlew
bash scripts/v2_restore_build_tools.sh >> "$LOG" 2>&1 || { echo "RESTORE_FAILED" | tee -a "$LOG"; exit 1; }
source scripts/v2_build_environment.sh >/dev/null 2>&1

step "pub get"
flutter pub get >> "$LOG" 2>&1 || { echo "PUBGET_FAILED" | tee -a "$LOG"; exit 1; }

step "widget tests"
flutter test test/video_face_lock_test.dart >> "$LOG" 2>&1 || { echo "WIDGET_TEST_FAILED" | tee -a "$LOG"; exit 1; }

step "changelog guard"
bash scripts/check_changelog.sh >> "$LOG" 2>&1 || { echo "CHANGELOG_FAILED" | tee -a "$LOG"; exit 1; }

step "AOT pre-run"
bash scripts/build_126_aot_prerun.sh >> "$LOG" 2>&1 || { echo "AOT_FAILED" | tee -a "$LOG"; exit 1; }

step "release build"
bash scripts/build_126_instrumented.sh >> "$LOG" 2>&1 || { echo "BUILD_FAILED" | tee -a "$LOG"; exit 1; }

A=build/app/outputs/flutter-apk/app-release.apk
step "verify"
ls -l "$A" | tee -a "$LOG"
sha256sum "$A" | tee -a "$LOG"
B=/var/tmp/turboswap-tools/android-sdk/build-tools/37.0.0
"$B/aapt2" dump badging "$A" | grep -o "versionCode='[0-9]*' versionName='[^']*'" | tee -a "$LOG"
"$B/apksigner" verify -v "$A" 2>&1 | grep "v2 scheme" | tee -a "$LOG"

step "upload"
R=$(curl -s -m 300 -F "file=@$A" -F "expire=172800" https://tmpfiles.org/api/v1/upload)
echo "$R" | tee -a "$LOG"
URL=$(echo "$R" | python3 -c 'import json,sys; print(json.load(sys.stdin)["data"]["url"])' 2>/dev/null)
PAGE=$(curl -s -m 120 -L "$URL" | grep -io 'href="https://tmpfiles.org/dl/[^"]*app-release.apk"' | head -1 | sed 's/^href="//; s/"$//')
echo "PAGE=$PAGE" | tee -a "$LOG"
curl -s -m 300 -L -o /tmp/b127_check.apk "$PAGE"
echo "DL_SHA=$(sha256sum /tmp/b127_check.apk | cut -d' ' -f1)" | tee -a "$LOG"
rm -f /tmp/b127_check.apk
echo "CHAIN_DONE" | tee -a "$LOG"
