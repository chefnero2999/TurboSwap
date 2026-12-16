#!/usr/bin/env bash
# Build 114 release APK - one shot, no polling.
#
# Why this script exists: doing "flutter build bundle" and then "gradlew assembleRelease"
# as two separate steps left the Flutter frontend server (753 MB) and gen_snapshot
# processes resident. The sandbox only has 1.9 GB, so the Gradle JVM got OOM-killed and
# printed "Gradle build daemon disappeared unexpectedly", which looks like a compiler bug
# but is memory pressure. Sweeping stale processes first, and keeping this serial, is the
# difference between a 3 minute build and a 2 hour wild goose chase.
set -o pipefail
cd /home/user || exit 1

echo "=== [1/4] sweeping stale Dart/Flutter/JDK processes ==="
pkill -9 -f "dart:frontend_server" 2>/dev/null
pkill -9 -f "gen_snapshot"        2>/dev/null
pkill -9 -f "dart:flutter_tools"  2>/dev/null
pkill -9 -f "KotlinCompileDaemon" 2>/dev/null
pkill -9 -f "GradleDaemon"        2>/dev/null
sleep 4
free -m | sed -n '1,2p'

source /home/user/scripts/v2_build_environment.sh >/dev/null 2>&1
chmod +x android/gradlew

echo "=== [2/4] flutter pub get ==="
flutter pub get 2>&1 | tail -2 || exit 1

echo "=== [3/4] skipping the separate bundle build ==="
# Gradle runs :app:compileFlutterBuildRelease itself, so a separate `flutter build bundle` was
# (a) redundant and (b) left a 700 MB dartaotruntime behind that competed with the Gradle JVM.
# Letting Gradle own the Flutter compile keeps one AOT process alive at a time.
free -m | sed -n '1,2p'

echo "=== [4/4] gradlew :app:assembleRelease ==="
cd /home/user/android || exit 1
bash gradlew :app:assembleRelease --console=plain --max-workers=1 2>&1 | tail -25
echo "GRADLE_EXIT=${PIPESTATUS[0]}"

echo "=== result ==="
ls -l /home/user/build/app/outputs/flutter-apk/app-release.apk 2>&1 | tail -2
