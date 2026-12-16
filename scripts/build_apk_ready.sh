#!/usr/bin/env bash
# One command: AOT + release APK for build 79, then verify version, ABI and signer.
# The tree is kept compiled-ready; this script only does the packaging step.
set -euo pipefail
cd /home/user
source scripts/v2_build_environment.sh
flutter pub get
cd android
bash ./gradlew --project-cache-dir /var/tmp/turboswap-android-project-gradle-cache \
  :app:compileFlutterBuildRelease --no-daemon
bash ./gradlew --project-cache-dir /var/tmp/turboswap-android-project-gradle-cache \
  :app:assembleRelease -x :app:compileFlutterBuildRelease --no-daemon
cd /home/user
cp build/app/outputs/flutter-apk/app-release.apk "TurboSwap-build$(grep '^BUILD=' version.properties | cut -d= -f2)-arm64.apk"
BT=/var/tmp/turboswap-tools/android-sdk/build-tools/37.0.0
APK="TurboSwap-build$(grep '^BUILD=' version.properties | cut -d= -f2)-arm64.apk"
sha256sum "$APK"
"$BT/aapt2" dump badging "$APK" | grep -E "^package:|native-code"
"$BT/apksigner" verify --print-certs "$APK" | grep -i sha-256
