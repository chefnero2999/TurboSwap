#!/usr/bin/env bash
# Build 126: run the Flutter AOT step by itself, before Gradle starts.
#
# Diagnosis (build_126.log + kernel log): the Gradle JVM (~1 GB RSS) was OOM-killed the moment the
# Flutter release AOT (gen_snapshot, ~520 MB) started inside compileFlutterBuildRelease. The box has
# ~1.9 GB and no swap, so the two cannot coexist. This runs the exact `flutter assemble` command
# Gradle would run, alone, so its outputs exist and Gradle's own compileFlutterBuildRelease step
# only has to confirm them. Same arguments as the failing Gradle invocation; no caches removed.
set -o pipefail
cd /home/user || exit 1
LOG=/home/user/project-notes/build-126-aot-prerun.log
MON=/home/user/project-notes/build-126-aot-prerun-mem.log
: > "$LOG"; : > "$MON"

source /home/user/scripts/v2_build_environment.sh >/dev/null 2>&1
export GRADLE_USER_HOME=/var/tmp/turboswap-gradle

# Nothing else may be running: no Gradle JVM, no leftover AOT.
pkill -9 -f gen_snapshot 2>/dev/null
pkill -9 -f "dart:flutter_to" 2>/dev/null
pkill -9 -f "GradleDaemon" 2>/dev/null
sleep 2

(
  while true; do
    printf '%s avail=%sMB dart=%sMB\n' "$(date +%H:%M:%S)" \
      "$(free -m | awk '/^Mem:/{print $7}')" \
      "$(ps -eo rss,comm | awk '/dart|gen_snapshot/{s+=$1} END{printf "%d", s/1024}')" >> "$MON"
    sleep 3
  done
) >/dev/null 2>&1 &
MON_PID=$!
trap 'kill $MON_PID 2>/dev/null' EXIT

START=$(date +%s)
timeout 1000 /var/tmp/turboswap-tools/flutter/bin/flutter --verbose --no-version-check assemble \
  --depfile /home/user/build/app/intermediates/flutter/release/flutter_build.d \
  --output /home/user/build/app/intermediates/flutter/release \
  -dTargetFile=lib/main.dart -dTargetPlatform=android -dBuildMode=release \
  -dTrackWidgetCreation=true -dFlavor= -dAndroidArchs=android-arm64 -dMinSdkVersion=30 \
  android_aot_bundle_release_android-arm64 >> "$LOG" 2>&1
RC=$?
kill $MON_PID 2>/dev/null
echo "AOT_EXIT=$RC after $(( $(date +%s) - START ))s"
echo "min available (MB): $(awk -F'avail=' '{split($2,a,"MB"); print a[1]}' "$MON" | sort -n | head -1)"
echo "peak dart (MB): $(awk -F'dart=' '{split($2,a,"MB"); print a[1]}' "$MON" | sort -n | tail -1)"
tail -3 "$LOG" | cut -c1-200
