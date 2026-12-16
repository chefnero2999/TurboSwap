#!/usr/bin/env bash
# One command to a verified APK. Restores the tooling if the sandbox reset it,
# then analyzes, tests, builds, and checks the artifact. Stops on the first failure.
set -euo pipefail
cd "$(dirname "$0")/.."

TOOLS=/var/tmp/turboswap-tools
[ -x "$TOOLS/flutter/bin/flutter" ] || bash scripts/v2_restore_build_tools.sh
source scripts/v2_build_environment.sh

# The single biggest cause of dead builds on this 2 GB box is a leftover AOT
# compiler holding ~860 MB. Kill it before Gradle asks for the same memory.
pkill -9 -f frontend_server_aot 2>/dev/null || true
pkill -9 -f GradleDaemon 2>/dev/null || true

flutter pub get >/dev/null
flutter analyze --no-pub lib test
flutter test --no-pub
python3 scripts/check_changelog_current.py
flutter build apk --release --target-platform android-arm64 --no-pub

BT=$(ls -d $TOOLS/android-sdk/build-tools/* | tail -1)
APK=build/app/outputs/flutter-apk/app-release.apk
$BT/aapt2 dump badging "$APK" | head -1
$BT/apksigner verify --print-certs "$APK" | grep "SHA-256 digest" | head -1
sha256sum "$APK"
echo "APK ready: $APK"
