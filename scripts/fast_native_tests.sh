#!/usr/bin/env bash
# Fast native test loop for V2's pure-Java core.
#
# Why this exists. The full chain (:app:testDebugUnitTest) needs a Flutter debug AOT build plus a
# Gradle daemon and a Kotlin compiler daemon. On this machine that is three JVMs and ~2.5 GB of
# process memory in a 1.9 GB box with no swap. It gets OOM-killed, or it takes minutes when it does
# work. Every "did my mask change break anything" question was costing a full rebuild, which is how
# a 10-minute fix turned into a 2-hour session.
#
# The compositor, the mask builders and their references are pure Java - no android.*, no
# ai.onnxruntime.*. They can be compiled with javac in under two seconds and run under JUnit with
# no Gradle at all. This script does that.
#
# What it does NOT cover: anything importing android.* or ONNX Runtime (V2StillPipeline,
# V2TensorRuntime, V2OcclusionRuntime, the Kotlin pipeline classes, and all Flutter tests). Those
# still need Gradle. This is the fast inner loop, not a replacement for the gate.
#
# Usage:
#   scripts/fast_native_tests.sh                 # run every test class it can reach
#   scripts/fast_native_tests.sh V2FaceOvalMask  # run one class
set -o pipefail
cd "$(dirname "$0")/.." || exit 1

SRC=android/app/src/main/java/com/neroturbo/swap/v2
TEST=android/app/src/test/java/com/neroturbo/swap/v2
OUT=build/fast-tests
LIB=tools/lib

# Prefer the restored JDK 21; fall back to the system JDK so this still runs with no toolchain.
if [ -x /var/tmp/turboswap-tools/jdk21/bin/javac ]; then
  JAVA=/var/tmp/turboswap-tools/jdk21/bin
else
  JAVA=$(dirname "$(command -v javac)")
fi

if [ ! -f "$LIB/junit-4.13.2.jar" ] || [ ! -f "$LIB/hamcrest-core-1.3.jar" ]; then
  echo "FATAL: JUnit jars missing from $LIB. They are committed (424 KB) on purpose so this script"
  echo "never depends on the Gradle cache surviving."
  exit 1
fi

CP="$LIB/junit-4.13.2.jar:$LIB/hamcrest-core-1.3.jar"
rm -rf "$OUT" && mkdir -p "$OUT"

echo "== javac ($("$JAVA/javac" -version 2>&1)) =="
# Pure-Java production sources only: anything importing android.* or ai.onnxruntime.* is skipped
# and reported, rather than failing the compile with 200 missing-symbol errors.
PURE=()
for f in "$SRC"/*.java; do
  if grep -qE "^import (android|ai\.onnxruntime)" "$f"; then
    continue
  fi
  PURE+=("$f")
done
echo "   pure sources: ${#PURE[@]}"

# Reference implementations the tests compare against.
REFS=()
for f in "$TEST"/*Reference.java; do
  [ -e "$f" ] || continue
  if grep -qE "^import (android|ai\.onnxruntime)" "$f"; then continue; fi
  REFS+=("$f")
done
echo "   reference sources: ${#REFS[@]}"

if ! "$JAVA/javac" -nowarn -d "$OUT" "${PURE[@]}" "${REFS[@]}" 2>&1 | head -20; then
  echo "FATAL: production/reference compile failed"
  exit 1
fi
[ -d "$OUT/com" ] || { echo "FATAL: nothing compiled"; exit 1; }

# ---- Kotlin, compiled straight from the Gradle cache (no daemon, one JVM) ----
# Two passes. First the production Kotlin that has no Android/ONNX/coroutines imports, so tests
# that reference it can compile. Then the test sources.
if KCP=$(bash scripts/find_kotlin_compiler.sh 2>/dev/null); then
  KC="${KCP%%|*}"; KSTD="${KCP##*|}"
  # -nowarn and a log file: a Kotlin warning was previously reaching the script's final pipe and
  # being misread as "no classes found".
  KLOG="$OUT/kotlin-compile.log"
  kcompile() { "$JAVA/java" -cp "$KC" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
      -no-stdlib -no-reflect -nowarn -cp "$OUT:$CP:$KSTD" -d "$OUT" "$@" >"$KLOG" 2>&1; }

  MAIN_KT=()
  for f in "$SRC"/*.kt; do
    [ -e "$f" ] || continue
    grep -qE "^import (android|androidx|ai\.onnxruntime|org\.robolectric|kotlinx\.coroutines)" "$f" && continue
    MAIN_KT+=("$f")
  done
  if [ ${#MAIN_KT[@]} -gt 0 ]; then
    echo "   kotlin sources: ${#MAIN_KT[@]} (some reference Android-only classes; failures ignored)"
    kcompile "${MAIN_KT[@]}" || true
  fi

  # One compiler pass for all tests first - a fresh Kotlin compiler JVM per file cost ~4 s each.
  # Only if that fails do we fall back to per-file, so one unrelated broken test cannot hide the
  # rest. The common case (everything compiles) is a single invocation.
  # Only include tests whose referenced production classes actually compiled. A test for a
  # production class we had to skip (one importing android.*) can never compile here, and retrying
  # it per file was 26 compiler startups of pure waste.
  KT_FILES=()
  SKIPPED_KT=()
  for f in "$TEST"/*Test.kt; do
    [ -e "$f" ] || continue
    grep -qE "^import (android|androidx|ai\.onnxruntime|org\.robolectric|kotlinx\.coroutines)" "$f" && continue
    base=$(basename "$f" Test.kt)
    # FooTest usually targets Foo, but not always (V2CompositeFullMaskShapeTest targets
    # V2Composite). Accept a test if its name prefix, or any production class it references,
    # compiled. Otherwise it can only fail for dependency reasons and costs a compiler startup.
    found=""
    if [ -f "$OUT/com/neroturbo/swap/v2/$base.class" ]; then
      found="1"
    else
      for cls in $(grep -oE "\bV2[A-Za-z0-9]+\b" "$f" | sort -u); do
        if [ -f "$OUT/com/neroturbo/swap/v2/$cls.class" ]; then found="1"; break; fi
      done
    fi
    if [ -n "$found" ]; then KT_FILES+=("$f"); else SKIPPED_KT+=("$base"); fi
  done
  [ ${#SKIPPED_KT[@]} -gt 0 ] && echo "   tests skipped (target class not compiled): ${SKIPPED_KT[*]}"
  KT_FAILED=0
  if kcompile "${KT_FILES[@]}"; then
    KT_OK=${#KT_FILES[@]}
  else
    echo "   single-pass compile failed; retrying per file to isolate it"
    KT_OK=0
    for f in "${KT_FILES[@]}"; do
      if kcompile "$f"; then KT_OK=$((KT_OK+1))
      else
        KT_FAILED=$((KT_FAILED+1))
        echo "   SKIP $(basename "$f"): $(grep -m1 'error:' "$KLOG" | sed 's/^.*error: //')"
      fi
    done
  fi
  echo "   kotlin tests compiled: $KT_OK"
else
  echo "   kotlin SKIPPED: compiler jars not in cache - needs a Gradle build"
fi

RUN=()
if [ -n "$1" ]; then
  CLASSES=$(ls "$OUT"/com/neroturbo/swap/v2/ 2>/dev/null | grep -E "${1}.*Test\.class$" | sed 's/\.class$//')
else
  CLASSES=$(ls "$OUT"/com/neroturbo/swap/v2/ 2>/dev/null | grep -E "Test\.class$" | sed 's/\.class$//')
fi
for c in $CLASSES; do
  RUN+=("com.neroturbo.swap.v2.$c")
done

if [ ${#RUN[@]} -eq 0 ]; then
  echo "FATAL: no compiled test classes found in $OUT"
  exit 1
fi

RUNTIME_KSTD=""
if KCP=$(bash scripts/find_kotlin_compiler.sh 2>/dev/null); then RUNTIME_KSTD=":${KCP##*|}"; fi
echo "== JUnit: ${#RUN[@]} class(es) =="
"$JAVA/java" -cp "$OUT:$CP$RUNTIME_KSTD" org.junit.runner.JUnitCore "${RUN[@]}" >"$OUT/junit.log" 2>&1
FULL=$?
# Compact failure list: class :: method, then a one-line reason each.
grep -E "^[0-9]+\) " "$OUT/junit.log" | sed -E 's/^[0-9]+\) ([A-Za-z0-9_]+)\(com\.neroturbo\.swap\.v2\.([A-Za-z0-9]+)\)/  \2 :: \1/'
grep -E "^(Tests run|OK \()" "$OUT/junit.log"
STATUS=${PIPESTATUS[0]}
echo
echo "classes: ${RUN[*]}"
exit $STATUS
