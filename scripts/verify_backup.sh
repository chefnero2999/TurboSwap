#!/data/data/com.termux/files/usr/bin/bash
# ---------------------------------------------------------------------------
# Verify a TurboSwap source backup, on the phone, in Termux.
#
# It does not trust file counts and it does not trust folder names. It checks
# that the files which cannot be recreated are actually present AND that their
# contents are byte-identical to the originals, using hashes.
#
# USAGE (Termux):
#   termux-setup-storage      # once, grants /sdcard access
#   bash verify_backup.sh
#
# Edit BACKUP if your folder or zip is somewhere else.
# ---------------------------------------------------------------------------

BACKUP="${1:-/sdcard/Download/TurboSwapSource8_12_2026}"

FAIL=0
WARN=0
ok()   { printf '  \033[32mOK\033[0m    %s\n' "$1"; }
bad()  { printf '  \033[31mFAIL\033[0m  %s\n' "$1"; FAIL=$((FAIL+1)); }
warn() { printf '  \033[33mWARN\033[0m  %s\n' "$1"; WARN=$((WARN+1)); }
note() { printf '        %s\n' "$1"; }

# Hashes taken from the live workspace on 2026-12-08. These are the files that
# cannot be rebuilt: the signing key decides whether an update installs over the
# old app, and the APKs are the only copies that exist for those builds.
expect_hash() {  # path, expected-sha256, label
  local p="$1" want="$2" label="$3"
  if [ ! -f "$p" ]; then
    bad "$label  (missing: $p)"
    return
  fi
  local got
  got=$(sha256sum "$p" 2>/dev/null | cut -d' ' -f1)
  if [ "$got" = "$want" ]; then
    ok "$label  (hash matches)"
  else
    bad "$label  (hash differs)"
    note "expected ${want:0:16}...  got ${got:0:16}..."
    note "a truncated copy or a re-zipped file will do this"
  fi
}

echo "=============================================================="
echo " TurboSwap backup check"
echo " target: $BACKUP"
echo "=============================================================="

if [ ! -d "$BACKUP" ]; then
  echo
  echo "That folder does not exist."
  echo "Pass the right path, for example:"
  echo "  bash verify_backup.sh /sdcard/Download/TurboSwapSource8_12_2026"
  exit 2
fi
cd "$BACKUP" || exit 2

# ---------------------------------------------------------------------------
echo
echo "[1] Are the files that cannot be recreated actually here?"
# ---------------------------------------------------------------------------
expect_hash "android/turboswap-debug.keystore" \
  164db0f0ebac2b505f161135b0ea2ecfede1babf8a9f88e9932fe92deb2931fa \
  "signing key (live, used by the build)"

expect_hash "SIGNING_KEY_BACKUP/turboswap-debug.keystore" \
  164db0f0ebac2b505f161135b0ea2ecfede1babf8a9f88e9932fe92deb2931fa \
  "signing key (backup copy)"

expect_hash "releases/TurboSwap-build107-1.1.0.27-arm64.apk" \
  7494c678532ba5369d870d3f1cf1f80d3cdbedb6f89eaef4a176feaf6ed0275a \
  "APK 1.1.0.27 (current)"

expect_hash "releases/TurboSwap-build106-1.1.0.26-arm64.apk" \
  0cf3b08e0390d85937b123c68d23d0aef9ff60e58c4d9233fcc9bb367734cb35 \
  "APK 1.1.0.26"

expect_hash "releases/TurboSwap-build100-1.1.0.25-arm64.apk" \
  946c3575d5ad1daea32dbe89ae138fb065202bb3bc3c76fd2aecd6c1251c76d9 \
  "APK 1.1.0.25"

# ---------------------------------------------------------------------------
echo
echo "[2] Are the things needed to rebuild it here?"
# ---------------------------------------------------------------------------
for f in \
  version.properties \
  pubspec.yaml \
  pubspec.lock \
  analysis_options.yaml \
  lib/main.dart \
  lib/services/engine_bridge.dart \
  lib/widgets/app_lock_gate.dart \
  android/app/build.gradle.kts \
  android/settings.gradle.kts \
  android/gradle.properties \
  scripts/preflight.sh \
  scripts/v2_restore_build_tools.sh \
  BUILD_LEDGER.md \
  CHANGELOG.md \
  AGENTS.md \
  LICENSE
do
  [ -f "$f" ] && ok "$f" || bad "$f  (missing)"
done

# ---------------------------------------------------------------------------
echo
echo "[3] Is the source complete, or just partly there?"
# ---------------------------------------------------------------------------
DART=$(find lib -name '*.dart' 2>/dev/null | wc -l | tr -d ' ')
KOT=$(find android/app/src/main -name '*.kt' 2>/dev/null | wc -l | tr -d ' ')
TST=$(find test -name '*_test.dart' 2>/dev/null | wc -l | tr -d ' ')
KTST=$(find android/app/src/test -name '*Test.kt' 2>/dev/null | wc -l | tr -d ' ')
LIC=$(find android/app/src/main/assets/licenses -name '*.txt' 2>/dev/null | wc -l | tr -d ' ')
FONT=$(find assets/fonts -name '*.ttf' 2>/dev/null | wc -l | tr -d ' ')

check_count() {  # label, got, want-min
  if [ "$2" -ge "$3" ]; then ok "$1: $2"; else bad "$1: $2 (expected at least $3)"; fi
}
check_count "Dart files in lib/"          "$DART" 30
check_count "Kotlin files (main)"         "$KOT"  74
check_count "Flutter test files"          "$TST"  16
check_count "Kotlin test files"           "$KTST" 65
check_count "licence files"               "$LIC"  14
check_count "fonts shipped"               "$FONT" 12

# ---------------------------------------------------------------------------
echo
echo "[4] Did caches or build output sneak in? (they should not)"
# ---------------------------------------------------------------------------
for d in build .dart_tool .dartServer .m2 __pycache__ .pub-cache; do
  if [ -e "$d" ]; then
    warn "$d present -- harmless, but it is not source and it wastes space"
  fi
done
[ -d .git ] && ok ".git present (history, though it stops at build 20)" \
            || warn ".git absent -- fine for a source backup, you lose the old history"

# ---------------------------------------------------------------------------
echo
echo "[5] Totals"
# ---------------------------------------------------------------------------
ALL=$(find . -type f 2>/dev/null | wc -l | tr -d ' ')
SRC=$(find . -type f -not -path './.git/*' \
        -not -path './build/*' -not -path './.dart_tool/*' -not -path './.dartServer/*' \
        -not -path './.m2/*' -not -path '*/__pycache__/*' 2>/dev/null | wc -l | tr -d ' ')
echo "  total files:        $ALL"
echo "  excluding .git:     $SRC"
echo "  a full backup taken 2026-12-08 has ~472 source files (~844 including .git)"
if [ "$SRC" -ge 470 ]; then
  ok "file count is in the expected range"
elif [ "$SRC" -ge 440 ]; then
  warn "slightly fewer files than expected -- check the list above for what is missing"
else
  bad "far fewer files than expected -- this extraction looks incomplete"
fi

# ---------------------------------------------------------------------------
echo
echo "=============================================================="
if [ "$FAIL" -eq 0 ]; then
  echo " RESULT: PASS -- $WARN warning(s)"
  echo " The key, the APKs and the source all match."
  echo "=============================================================="
  exit 0
else
  echo " RESULT: FAIL -- $FAIL problem(s), $WARN warning(s)"
  echo " Fix the FAIL lines above before trusting this backup."
  echo "=============================================================="
  exit 1
fi
