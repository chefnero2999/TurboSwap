#!/usr/bin/env bash
# Build 127: produce the debug Flutter outputs ALONE (no Gradle running), so the unit-test
# task's copyFlutterAssetsDebug input exists. Run before build_127_targeted_kotlin_tests.sh.
set -o pipefail
source /home/user/scripts/v2_build_environment.sh >/dev/null 2>&1
LOG=/home/user/project-notes/build-127-flutter-debug-assemble.log
: > "$LOG"
cd /home/user || exit 1
flutter assemble --no-version-check --output=build/app/intermediates/flutter/debug \
  -dTargetPlatform=android-arm64 -dBuildMode=debug -dTrackWidgetCreation=true \
  debug_android_application >> "$LOG" 2>&1
RC=$?
echo "ASSEMBLE_EXIT=$RC" | tee -a "$LOG"
exit $RC
