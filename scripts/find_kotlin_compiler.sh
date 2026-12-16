#!/usr/bin/env bash
# Locate the Kotlin compiler WITHOUT a toolchain restore or Gradle invocation.
#
# Background. The Kotlin daemon and the Gradle daemon are two extra JVMs. On this box (1.9 GB, no
# swap) they are the reason a release build OOM-kills and the reason every "did my change break a
# test" question cost minutes. But the compiler jars are already sitting in the Gradle *cache*,
# which survives turn to turn. So we run the compiler directly, in one JVM, from the cache.
#
# Prints a single line: <compiler-classpath>|<stdlib-jar>
# Exits non-zero if the cache has been evicted (then a real Gradle build is unavoidable).
set -o pipefail
CACHE=${GRADLE_USER_HOME:-/var/tmp/turboswap-gradle}/caches/modules-2/files-2.1

find_one() { find "$CACHE" -name "$1" 2>/dev/null | head -1; }

KC=$(find_one "kotlin-compiler-embeddable-*.jar")
STD=$(find_one "kotlin-stdlib-2.*.jar")
REF=$(find_one "kotlin-reflect-*.jar")
SR=$(find_one "kotlin-script-runtime-*.jar")
DE=$(find_one "kotlin-daemon-embeddable-*.jar")
CO=$(find_one "kotlinx-coroutines-core-jvm-*.jar")
TR=$(find_one "trove4j*.jar")

MISSING=""
for v in KC STD REF SR DE CO; do
  eval "val=\$$v"
  [ -z "$val" ] && MISSING="$MISSING $v"
done
if [ -n "$MISSING" ]; then
  echo "MISSING:$MISSING" >&2
  exit 1
fi

EXTRA=""; [ -n "$TR" ] && EXTRA=":$TR"
echo "$KC:$STD:$REF:$SR:$DE:$CO$EXTRA|$STD"
