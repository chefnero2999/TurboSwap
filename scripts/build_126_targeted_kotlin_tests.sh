#!/usr/bin/env bash
# Build 126: targeted Gradle run for the two V2 tracker test classes only.
# Not :app:testDebugUnitTest (that hangs/OOMs on this box). Debug variant (the only one with unit tests). Filter, and exclude the debug Flutter compile and asset copy: their outputs do not exist on this box (only release was built),
# as the build rules require for targeted runs. One Gradle JVM, nothing else running.
set -o pipefail
cd /home/user || exit 1
LOG=/home/user/project-notes/build-126-targeted-kotlin-tests.log
MON=/home/user/project-notes/build-126-targeted-kotlin-tests-mem.log
: > "$LOG"; : > "$MON"
source /home/user/scripts/v2_build_environment.sh >/dev/null 2>&1
export GRADLE_USER_HOME=/var/tmp/turboswap-gradle
(
  while true; do
    printf '%s avail=%sMB java=%sMB\n' "$(date +%H:%M:%S)" \
      "$(free -m | awk '/^Mem:/{print $7}')" \
      "$(ps -eo rss,comm | awk '/java/{s+=$1} END{printf "%d", s/1024}')" >> "$MON"
    sleep 5
  done
) >/dev/null 2>&1 &
MON_PID=$!
trap 'kill $MON_PID 2>/dev/null' EXIT
cd /home/user/android || exit 1
timeout 1200 bash gradlew :app:testDebugUnitTest \
  --tests 'com.neroturbo.swap.v2.V2FaceTrackerSeedTest' \
  --tests 'com.neroturbo.swap.v2.V2FaceTrackerTest' \
  -x :app:compileFlutterBuildDebug -x :app:copyFlutterAssetsDebug --console=plain --max-workers=1 >> "$LOG" 2>&1
RC=$?
kill $MON_PID 2>/dev/null
echo "TEST_EXIT=$RC" | tee -a "$LOG"
echo "min available MB: $(awk -F'avail=' '{split($2,a,"MB"); print a[1]}' "$MON" | sort -n | head -1)"
