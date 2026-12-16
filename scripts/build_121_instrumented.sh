#!/usr/bin/env bash
# Build 121 release APK with instrumentation.
#
# Owner's brief for this build:
#   * preserve existing incremental build artifacts (no flutter clean, no cache deletes)
#   * verbose logging so the ACTUALLY EXECUTING Gradle task is identifiable
#   * monitor memory and surface OOM conditions
#   * record the last 100 lines if progress stops
#   * distinguish Flutter AOT / Kotlin / C++-NDK / D8-R8 / packaging
#   * do not blindly retry
#
# Previously the bottleneck was always the same thing: Flutter's AOT frontend server and the
# Gradle JVM do not both fit in this 1.9 GB sandbox, so the Gradle JVM got OOM-killed and
# printed "Gradle build daemon disappeared unexpectedly", which looks like a compiler bug.
# Diagnosed from dmesg, not guessed. So this script sweeps leftover Dart processes first,
# then lets Gradle own the Flutter compile (one AOT process at a time), and samples memory
# for the whole run so the kill, if it happens, is visible in the log rather than inferred.
set -o pipefail
cd /home/user || exit 1
LOG=/home/user/build_121b.log
MON=/home/user/build_121b_mem.log
: > "$LOG"; : > "$MON"

echo "=== [1/5] sweeping stale Dart/Flutter processes (not caches) ===" | tee -a "$LOG"
pkill -9 -f "dart:frontend_server" 2>/dev/null
pkill -9 -f "gen_snapshot"        2>/dev/null
pkill -9 -f "dart:flutter_tools"  2>/dev/null
pkill -9 -f "KotlinCompileDaemon" 2>/dev/null
pkill -9 -f "GradleDaemon"        2>/dev/null
sleep 3
free -m | sed -n '1,2p' | tee -a "$LOG"

source /home/user/scripts/v2_build_environment.sh >/dev/null 2>&1
export GRADLE_USER_HOME=/var/tmp/turboswap-gradle
chmod +x android/gradlew

echo "=== [2/5] memory sampler ===" | tee -a "$LOG"
# 5 s sampler: total used, and the RSS of the biggest java/dart process. An OOM kill shows up as
# a sudden drop in available memory followed by that process vanishing.
(
  while true; do
    printf '%s avail=%sMB java=%sMB dart=%sMB\n' \
      "$(date +%H:%M:%S)" \
      "$(free -m | awk '/^Mem:/{print $7}')" \
      "$(ps -eo rss,comm | awk '/java/{s+=$1} END{printf "%d", s/1024}')" \
      "$(ps -eo rss,comm | awk '/dart|gen_snapshot/{s+=$1} END{printf "%d", s/1024}')" >> "$MON"
    sleep 5
  done
) &
MON_PID=$!
trap 'kill $MON_PID 2>/dev/null' EXIT

echo "=== [3/5] gradlew :app:assembleRelease --info (verbose; every task is named) ===" | tee -a "$LOG"
cd /home/user/android || exit 1
bash gradlew :app:assembleRelease --info --console=plain --max-workers=1 2>&1 | tee -a "$LOG" | \
  grep -E "^> Task |^:app:|BUILD |FAILED|error:|e: |Execution failed|What went wrong|Caused by" | tail -80
GRADLE_EXIT=${PIPESTATUS[0]}
echo "GRADLE_EXIT=$GRADLE_EXIT" | tee -a "$LOG"

echo "=== [4/5] last 100 lines of build output ===" | tee -a "$LOG"
tail -100 "$LOG" | tee -a "$LOG" >/dev/null
tail -100 "$LOG"

echo "=== [5/5] memory summary ===" | tee -a "$LOG"
echo "--- peak java RSS ---"; sort -t= -k3 -n "$MON" | tail -3
echo "--- minimum available ---"; awk -F'avail=' '{split($2,a,"MB"); print a[1]}' "$MON" | sort -n | head -3
echo "--- dmesg OOM check ---"; dmesg 2>/dev/null | grep -ci "out of memory" || echo "0 (or dmesg unreadable)"

echo "=== result ==="
ls -l /home/user/build/app/outputs/flutter-apk/app-release.apk 2>&1 | tail -2
