#!/usr/bin/env bash
# Prove a tempfile.org link really serves the file we uploaded.
#
# Why this exists: until 2026-11-22 `curl -L <downloadUrl>` was enough. It is not any more.
# The `downloadUrl` the upload API prints now points at the file PAGE, whose Download button
# is unlocked by a short-lived code the page fetches after load:
#
#   GET  /<fileId>/                     -> HTML with data-access-token
#   POST /api/access/<fileId>/<token>   -> {code, expiresAt, ttl}
#   GET  /<fileId>/f<code>/download     -> the bytes
#
# Checking the old URL therefore "succeeds" while downloading 30 KB of HTML, which is exactly
# the kind of green tick that proves nothing. This script downloads the bytes and hashes them.
#
# Usage: bash scripts/tempfile_verify.sh <fileId> [expectedSha256]
set -euo pipefail

ID="${1:?usage: tempfile_verify.sh <fileId> [expectedSha256]}"
WANT="${2:-}"
BASE="https://tempfile.org"
TMP=$(mktemp -d /var/tmp/tfverify.XXXXXX)
trap 'rm -rf "$TMP"' EXIT

# curl and grep both fail loudly under `set -e`; capture their status instead of dying
# silently, because "no output at all" is the least useful thing a check can say.
if ! curl -sS -L "$BASE/$ID/" -o "$TMP/page.html"; then
  echo "FAIL   : could not fetch the file page (network or DNS)"; exit 1
fi
# `|| true`: a deleted file's page has no data-access-token, and grep's exit code 1 would
# otherwise abort the script before the explanation is printed.
TOKEN=$(grep -oE 'data-access-token="[^"]+"' "$TMP/page.html" | head -1 | cut -d'"' -f2 || true)
if [ -z "$TOKEN" ]; then
  echo "FAIL   : no access token on the page - the file was deleted, expired, or the link is wrong"
  exit 1
fi

curl -sS -X POST "$BASE/api/access/$ID/$TOKEN" -H 'Accept: application/json' -o "$TMP/access.json"
CODE=$(python3 -c "import json,sys;print(json.load(open(sys.argv[1])).get('code',''))" "$TMP/access.json")
[ -n "$CODE" ] || { echo "no access code: $(cat "$TMP/access.json")"; exit 1; }

curl -sS -L "$BASE/$ID/f$CODE/download" -o "$TMP/file.bin"
SIZE=$(stat -c%s "$TMP/file.bin")
GOT=$(sha256sum "$TMP/file.bin" | cut -d' ' -f1)
echo "file   : $ID"
echo "size   : $SIZE bytes"
echo "sha256 : $GOT"

if [ "$SIZE" -lt 1000000 ]; then
  echo "FAIL   : payload is too small to be an APK - the link served a page, not a file"; exit 1
fi
if [ -n "$WANT" ] && [ "$GOT" != "$WANT" ]; then
  echo "FAIL   : sha256 does not match the uploaded file ($WANT)"; exit 1
fi
echo "OK     : bytes downloaded and hashed${WANT:+ (matches)}"
