#!/usr/bin/env bash
# Fails if the changelog About will actually show is missing the current build.
#
# Build 114's first APK shipped with an EMPTY changelog. This tree's app/build.gradle.kts has a
# `syncChangelogJson` task that GENERATES android/app/src/main/assets/changelog.json from
# CHANGELOG.md at preBuild, using a strict header format:
#
#     ## [<version>] - Build <n> — <YYYY-MM-DD> (<title>)
#
# The previous version of this script inspected the committed JSON instead - which is a generated
# file that is overwritten on every build - so it approved a build whose real asset was `[]`.
# This version runs the real generator and fails on an empty, missing or thin result.
set -u
cd "$(dirname "$0")/.." || exit 1

# Run the real generator rather than re-implementing its parser.
#
# Fails closed. An earlier version of this guard silently skipped the generator when Java was not
# on the PATH and then validated the stale JSON, so it approved the exact build it was added to
# prevent. If the generator cannot run, nothing here can be trusted.
if [ -f scripts/v2_build_environment.sh ]; then
  # shellcheck disable=SC1091
  . scripts/v2_build_environment.sh >/dev/null 2>&1 || true
fi
if [ ! -x android/gradlew ]; then
  echo "CHANGELOG UNVERIFIED: android/gradlew is not executable, so the generator cannot run."
  echo "  Run: bash scripts/v2_restore_build_tools.sh && source scripts/v2_build_environment.sh"
  exit 1
fi
gen_out=$( cd android && ./gradlew syncChangelogJson --console=plain --no-daemon 2>&1 )
gen_rc=$?
if [ $gen_rc -ne 0 ] || ! printf '%s' "$gen_out" | grep -q "Synced [0-9]* changelog entries"; then
  echo "CHANGELOG UNVERIFIED: syncChangelogJson did not report a sync (exit $gen_rc)."
  printf '%s\n' "$gen_out" | tail -5
  exit 1
fi

HOTFIX=$(sed -n 's/^HOTFIX=//p' version.properties | tr -d '\r')
BUILD=$(sed -n 's/^BUILD=//p' version.properties | tr -d '\r')
VERSION="1.1.0.${HOTFIX}"

python3 - "$VERSION" "$BUILD" <<'PY'
import json, sys
version, build = sys.argv[1], sys.argv[2]
path = 'android/app/src/main/assets/changelog.json'
try:
    entries = json.load(open(path))
except Exception as e:
    print(f"CHANGELOG UNREADABLE: {path}: {e}")
    sys.exit(1)
if not entries:
    print("CHANGELOG EMPTY: the generated asset has no entries.")
    print("  This is what shipped in the first 114 APK. Check the header format in CHANGELOG.md:")
    print("  ## [<version>] - Build <n> — <YYYY-MM-DD> (<title>)")
    sys.exit(1)
have = [e for e in entries if e.get('version') == version]
if not have:
    print(f"CHANGELOG MISSING: no entry for {version}. Newest generated is {entries[0]['version']}.")
    print("  Check the header format in CHANGELOG.md:")
    print("  ## [<version>] - Build <n> — <YYYY-MM-DD> (<title>)")
    sys.exit(1)
if str(have[0].get('build')) != str(build):
    print(f"CHANGELOG BUILD MISMATCH: entry says {have[0].get('build')}, version.properties says {build}")
    sys.exit(1)
if len(have[0].get('notes', '')) < 200:
    print(f"CHANGELOG TOO THIN: {len(have[0].get('notes',''))} chars - the body did not parse.")
    sys.exit(1)
print(f"changelog OK: {version} / build {build} present, {len(entries)} entries, "
      f"{len(have[0]['notes'])} chars of notes on the top entry")
PY
