#!/usr/bin/env python3
"""Fails if CHANGELOG.md has no entry for the version in version.properties.

Why this exists: three builds (1.1.0.20, .21, .22) shipped with no changelog entry, so the
About screen kept advertising 1.1.0.19 as the newest release and the app looked abandoned.
The About screen reads a changelog generated at build time from CHANGELOG.md; an entry is part
of finishing a build, not an afterthought.

This intentionally does NOT fix anything. It refuses. A generator that invents an entry
("misc fixes") is worse than a missing one, because it makes the screen look correct while
saying nothing.

Usage:  python3 scripts/check_changelog_current.py
Exit 0 = fine, 1 = missing entry.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def main() -> int:
    props = {"REVISION": ""}
    for line in (ROOT / "version.properties").read_text().splitlines():
        if "=" in line:
            k, v = line.split("=", 1)
            props[k.strip()] = v.strip()

    try:
        want = "{MAJOR}.{MINOR}.{PATCH}.{HOTFIX}{REVISION}".format(**props)
        code = int(props["BUILD"])
    except (KeyError, ValueError) as e:
        print(f"check_changelog_current: cannot read version.properties ({e})")
        return 1

    md = (ROOT / "CHANGELOG.md").read_text()
    # Same shape the gradle sync task parses, so if this passes, the app can read it too.
    # Build token accepts an optional revision letter: one-fix-per-build cycles keep BUILD and
    # versionCode fixed and differ only by that letter ("Build 110a").
    pat = re.compile(r"^## \[(.+?)\] - Build (\d+[a-z]?) — ", re.MULTILINE)
    entries = pat.findall(md)

    if not entries:
        print("check_changelog_current: CHANGELOG.md has no parsable entries at all.")
        return 1

    versions = [v for v, _ in entries]
    if want in versions:
        print(f"check_changelog_current: OK — {want} has an entry.")
        return 0

    newest = versions[0]
    print(
        f"check_changelog_current: FAILED — version.properties is {want} (build {code}),\n"
        f"  but the newest CHANGELOG.md entry is {newest}.\n"
        f"  The About screen would advertise {newest} as the current release.\n"
        f"  Add a '## [{want}] - Build {code}{props.get('REVISION', '')} — <date> (<summary>)'"
        f" entry before building."
    )
    return 1


if __name__ == "__main__":
    sys.exit(main())
