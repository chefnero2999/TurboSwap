#!/usr/bin/env bash
# Upload a file to tempfile.org and print the share link.
#
# Build 80 is 70 MB, which is over tempfile.org's 50 MB single-payload limit, so this
# uses their chunked endpoint. Their old POST /api/upload returns 404 now; the browser
# client (js/main.js) is the only documentation, and this mirrors it exactly:
#
#   POST /api/upload/chunk/init           JSON {fileName,fileSize,chunkSize,totalChunks,mimeType}
#        -> {success, uploadId, expiresAt, ...}
#   POST /api/upload/chunk/<uploadId>      header X-Chunk-Index, optional X-Chunk-Hash (sha256 hex),
#        body = raw bytes of that chunk    Content-Type: application/octet-stream
#   POST /api/upload/chunk/<uploadId>/complete    JSON {expiryHours, clientIP}
#        -> {success, file:{id,...}, downloadUrl, expiresAt, ...}
#
# Usage: bash scripts/tempfile_upload.sh <file> [expiryHours]
set -euo pipefail

FILE="${1:?usage: tempfile_upload.sh <file> [expiryHours]}"
HOURS="${2:-48}"
BASE="https://tempfile.org"
CHUNK=$((1024 * 1024))
SIZE=$(stat -c%s "$FILE")
NAME=$(basename "$FILE")
TOTAL=$(((SIZE + CHUNK - 1) / CHUNK))

echo "file   : $NAME"
echo "size   : $SIZE bytes"
echo "chunks : $TOTAL x 1 MiB"

INIT=$(curl -sS -X POST "$BASE/api/upload/chunk/init" \
  -H 'Content-Type: application/json' \
  -d "{\"fileName\":\"$NAME\",\"fileSize\":$SIZE,\"chunkSize\":$CHUNK,\"totalChunks\":$TOTAL,\"mimeType\":\"application/vnd.android.package-archive\"}")
echo "init   : $INIT"
UPLOAD_ID=$(printf '%s' "$INIT" | python3 -c 'import sys,json;print(json.load(sys.stdin)["uploadId"])')
[ -n "$UPLOAD_ID" ] || { echo "no uploadId"; exit 1; }

for ((i = 0; i < TOTAL; i++)); do
  START=$((i * CHUNK))
  dd if="$FILE" of=/var/tmp/tfchunk bs=1M skip="$i" count=1 status=none
  HASH=$(sha256sum /var/tmp/tfchunk | cut -d' ' -f1)
  RESP=$(curl -sS -X POST "$BASE/api/upload/chunk/$UPLOAD_ID" \
    -H "X-Chunk-Index: $i" \
    -H "X-Chunk-Hash: $HASH" \
    -H 'Content-Type: application/octet-stream' \
    --data-binary @/var/tmp/tfchunk)
  case "$RESP" in
    *'"success":true'*) printf '  chunk %d/%d ok\n' "$((i + 1))" "$TOTAL" ;;
    *) echo "  chunk $i FAILED: $RESP"; exit 1 ;;
  esac
done
rm -f /var/tmp/tfchunk

DONE=$(curl -sS -X POST "$BASE/api/upload/chunk/$UPLOAD_ID/complete" \
  -H 'Content-Type: application/json' \
  -d "{\"expiryHours\":$HOURS,\"clientIP\":\"browser\"}")
echo "complete: $DONE"
printf '%s' "$DONE" > /var/tmp/tf_result.json
python3 - <<'PY'
import json
d = json.load(open("/var/tmp/tf_result.json"))
f = d.get("file") or {}
fid = f.get("id") or d.get("id")
print()
print("Download :", d.get("downloadUrl") or f"https://tempfile.org/{fid}/download")
print("File id  :", fid)
print("Expires  :", d.get("expiresAt") or f.get("expiresAt"))
print("Delete   : curl -X DELETE https://tempfile.org/api/file/%s" % fid)
PY
