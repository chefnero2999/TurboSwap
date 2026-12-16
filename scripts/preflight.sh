#!/usr/bin/env bash
# Preflight: fail fast, with the reason, instead of discovering problems mid-compile.
#
# Written after a session where the same codebase produced a 3-hour build, a 34-minute hang and
# two silent RAM starvations -- all of which looked identical from the outside ("it is just
# slow"). Every check here names the fix rather than only the symptom.
#
# Usage:  bash scripts/preflight.sh          # checks only
#         bash scripts/preflight.sh --build  # checks, then AOT + package
set -uo pipefail
cd "$(dirname "$0")/.." || exit 1

FAIL=0
ok()   { printf '  ok    %s\n' "$1"; }
warn() { printf '  warn  %s\n' "$1"; }
bad()  { printf '  FAIL  %s\n' "$1"; FAIL=1; }

echo "preflight: environment"
TOOLS=/var/tmp/turboswap-tools
[ -x "$TOOLS/flutter/bin/flutter" ] && ok "flutter" || bad "flutter missing -- run: bash scripts/v2_restore_build_tools.sh"
[ -x "$TOOLS/jdk21/bin/java" ]       && ok "jdk21"   || bad "jdk missing -- run: bash scripts/v2_restore_build_tools.sh"
[ -d "$TOOLS/android-sdk/platforms" ] && ok "android sdk" || bad "android sdk missing -- run: bash scripts/v2_restore_build_tools.sh"

echo "preflight: signing key (the one file that cannot be rebuilt)"
KS=android/turboswap-debug.keystore
PINNED=6BEB0829933B281893898F1940B911B5E0F2D10F94BDFFE65ED314163FB9A206
if [ ! -f "$KS" ]; then
  bad "signing key missing at $KS -- do NOT build; restore from your backup"
else
  # Strip the colons: keytool prints AA:BB:CC and the pinned value is bare hex.
  FP=$("$TOOLS/jdk21/bin/keytool" -list -v -keystore "$KS" -storepass android 2>/dev/null \
        | grep -i 'SHA256:' | head -1 | sed 's/.*SHA256: *//' | tr -d ' :\r')
  if [ -z "$FP" ]; then
    bad "signing key cannot be opened with the expected password"
  elif [ "$FP" = "$PINNED" ]; then
    ok "signing key fingerprint matches the shipped APK"
  else
    bad "signing key fingerprint CHANGED: $FP -- stop, this APK will not install over the old one"
  fi
fi

echo "preflight: version"
VER=$(sed -n 's/^HOTFIX=//p' version.properties)
BUILD=$(sed -n 's/^BUILD=//p' version.properties)
case "$BUILD" in
  ''|*[!0-9]*) bad "BUILD is '$BUILD' but it must be a bare integer (versionCode)" ;;
  *) ok "versionName 1.1.0.$VER, versionCode $BUILD" ;;
esac

echo "preflight: memory (the cause of every slow build in this repo)"
AVAIL=$(awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo)
JAVA_COUNT=$(pgrep -f 'jdk21/bin/java' 2>/dev/null | wc -l | tr -d ' ')
if [ "$JAVA_COUNT" -gt 1 ]; then
  bad "$JAVA_COUNT java processes running -- Gradle and the dart frontend must never overlap; kill them first"
elif [ "$AVAIL" -lt 900 ]; then
  bad "only ${AVAIL} MB available -- a build will thrash swap. Close other work first"
else
  ok "${AVAIL} MB available, ${JAVA_COUNT} java process"
fi

echo "preflight: ABI filtering (load-bearing)"
if grep -q 'disable-abi-filtering=false' android/gradle.properties 2>/dev/null; then
  bad "disable-abi-filtering=false -- this ships x86_64 and armeabi-v7a ONNX libs (88 MB APK). Must stay true."
else
  ok "ABI filtering on"
fi

echo "preflight: source"
command -v flutter >/dev/null 2>&1 || export PATH="$TOOLS/flutter/bin:$PATH"
# Keep the package cache out of the workspace: it is a regenerable download that belongs in
# /var/tmp, the same as the SDK and Gradle caches, not in a source backup.
export PUB_CACHE=/var/tmp/turboswap-pub-cache-preflight
# analyze --no-pub needs a resolvable .dart_tool/package_config.json. Without one the
# analyzer cannot resolve package imports and reports thousands of bogus errors, which looks
# like a code failure and is not one. Presence is not resolvability: a config can point at a
# cache that was since deleted, so fetch every time. --offline first keeps it fast and
# works without connectivity; the online run only happens when the cache is genuinely cold.
if flutter pub get --offline >/tmp/pf_pubget 2>&1 || flutter pub get >/tmp/pf_pubget 2>&1; then
  ok "dependencies resolved"
else
  bad "flutter pub get failed -- see /tmp/pf_pubget"
fi
if flutter analyze --no-pub >/tmp/pf_analyze 2>&1; then
  ok "analyze clean"
else
  bad "analyze failed -- see /tmp/pf_analyze"
  grep -m3 'error •' /tmp/pf_analyze | sed 's/^/        /'
fi

echo "preflight: workspace size"
# Measured on source only. `flutter analyze` above recreates .dartServer/.dart_tool (60+ MB)
# and build/ is regenerable, so counting them here reported a ceiling breach that the
# snapshot itself never sees -- and the check that matters is the one you can act on.
SIZE=$(du -sm --exclude=.git --exclude=.dartServer --exclude=.dart_tool \
        --exclude=build --exclude=releases --exclude=.android . 2>/dev/null | cut -f1)
if [ "$SIZE" -gt 128 ]; then
  warn "source is ${SIZE} MB, over the ~128 MB snapshot ceiling -- prune project-notes/, brand-source/ or checkpoints/"
else
  ok "source ${SIZE} MB"
fi
# releases/ holds the handed-out APKs (~106 MB). They are excluded from snapshots and must
# not be deleted: they are the only copies of what was shipped.
[ -d releases ] && warn "$(du -sm releases | cut -f1) MB in releases/ (excluded from snapshots, keep them)"

if [ "$FAIL" -ne 0 ]; then
  echo
  echo "preflight: FAILED. Fix the items above before building."
  exit 1
fi

# --build: the proven sequence. AOT alone, then packaging alone. Never together.
if [ "${1:-}" = "--build" ] && [ "$FAIL" -eq 0 ]; then
  echo
  echo "preflight: building (AOT first, then package -- serialized on purpose)"
  export JAVA_HOME="$TOOLS/jdk21"
  export PATH="$TOOLS/flutter/bin:$JAVA_HOME/bin:$PATH"
  export GRADLE_USER_HOME=/var/tmp/turboswap-gradle
  export ANDROID_SDK_ROOT="$TOOLS/android-sdk"
  CACHE=/var/tmp/turboswap-android-project-gradle-cache

  echo "  [1/2] AOT compile"
  ( cd android && ./gradlew --project-cache-dir "$CACHE" :app:compileFlutterBuildRelease \
      --no-daemon --console=plain ) || { echo "preflight: AOT failed"; exit 1; }

  echo "  [2/2] package"
  # 1100m, not 700m: the project default leaves this task in a GC loop for hours. Measured:
  # same tree, 341m = 3h17m, 700m = thrash, 1100m = 47s.
  ( cd android && ./gradlew --project-cache-dir "$CACHE" :app:assembleRelease \
      -x :app:compileFlutterBuildRelease \
      -Dorg.gradle.jvmargs="-Xmx1100m -XX:MaxMetaspaceSize=420m -XX:ReservedCodeCacheSize=128m -XX:+UseSerialGC -Dfile.encoding=UTF-8" \
      --no-daemon --console=plain ) || { echo "preflight: package failed"; exit 1; }

  APK=build/app/outputs/flutter-apk/app-release.apk
  echo
  echo "preflight: verifying the artifact"
  "$TOOLS/android-sdk/build-tools/37.0.0/aapt2" dump badging "$APK" | grep -E '^package:|native-code'
  "$TOOLS/android-sdk/build-tools/37.0.0/apksigner" verify --print-certs "$APK" | grep -i sha-256
  sha256sum "$APK"
fi
