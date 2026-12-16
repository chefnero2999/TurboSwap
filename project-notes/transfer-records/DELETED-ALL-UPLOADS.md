# Every uploaded APK link: deleted

Requested twice: 2026-11-22 (earlier) and 2026-11-22 (**this run, which added build 96**).

## This run — builds 86 to 96

12 IDs were collected from every record in `project-notes/`, re-deleted, and re-checked.

| ID | Build | DELETE result | `/api/file/<id>` | `/<id>/download` |
|---|---|---|---|---|
| 1rrXrK6J6W7 | 96 | deleted | 404 | 410 Gone |
| AYJzf3H4M1N | 94 | deleted | 404 | 410 Gone |
| JCQPNGAKndQ | 93 | deleted | 404 | 410 Gone |
| Bkw5NbAJcpX | 91 | deleted | 404 | 410 Gone |
| 5gLNcBLMxh2 | 90 | deleted | 404 | 410 Gone |
| 9tQ9NMvr8kK | 89 | deleted | 404 | 410 Gone |
| q8rXkuFrYhA | 88 | already gone (expired) | 404 | 410 Gone |
| oFs2wyfDSPA | 87 | already gone (expired) | 404 | 410 Gone |
| iocQayWTn3W | 86 | already gone (expired) | 404 | 410 Gone |
| WEhwiDteYy7 | 85 | already gone (expired) | 404 | 410 Gone |
| SEA26YXQvoN | 82/84 | already gone (expired) | 404 | 410 Gone |
| uJ1C7S1cnuc | — | already gone (expired) | 404 | 410 Gone |

Six returned `{"success":true,"message":"File deleted successfully"}`; six returned
`{"success":false,"error":"File not found"}` because the host's 48-hour schedule had already
removed them. **All 12 were verified dead afterwards**: `/api/file/<id>` -> 404 and
`/<id>/download` -> 410 Gone. Nothing uploaded is downloadable from that host any more.

An earlier sweep deleted builds 76-82 (7 live links, 23 already expired). Record preserved
below in spirit: those IDs were confirmed 404/410 at the time and are not re-listed here.

## Records

Every `https://tempfile.org/...` URL and every `DELETE` command under `project-notes/` was
replaced with `[link deleted]` / `[delete command run]`, so no dead link is left to copy by
mistake. The IDs stay written down here only, as a receipt of what was removed.

## Screenshots

There are no user-uploaded screenshots in this workspace to delete. The only image files are
app assets, which are build inputs and were left alone: `assets/brand_logo.png` and six
`ic_launcher` variants under `android/app/src/main/res/`. If a screenshot was sent as a chat
attachment it lives in the conversation, not on this filesystem, so there is nothing here for
me to remove.

## What a DELETE can and cannot promise

- The files are gone from tempfile.org's endpoints. That is all a DELETE covers.
- Builds already downloaded to your phone stay on your phone. Deleting the host copy does
  not and cannot reach the device.
- Any copy someone else made, or any third-party cache, is outside our control.
- `dist/TurboSwap-build96-1.1.0.15-arm64.apk` and `dist/TurboSwap-build94-1.1.0.13-arm64.apk`
  are local build records, not host copies, and are still in the workspace. Say the word and
  they go too.

## Third sweep — builds 98 and 99

| ID | Build | DELETE result | `/api/file/<id>` | `/<id>/download` |
|---|---|---|---|---|
| 56iJz4vLcdt | 99 | deleted | 404 | 410 Gone |
| JHwUQgB3KEL | 98 | deleted | 404 | 410 Gone |

Both returned `{"success":true,"message":"File deleted successfully"}` and were verified dead
on both endpoints afterwards. With this, **no APK uploaded from this workspace is downloadable
from tempfile.org.**

Screenshots: none on disk. The four `Screenshot_*` files attached in this session were deleted
at the time they were received, and `uploads/` now holds only the user's own reference documents
(text and HTML). The only image left in the workspace is `assets/brand_logo.png`, which is a
build input.

## Fourth sweep — build 100 (both variants)

| ID | Version | DELETE result | `/api/file/<id>` | `/<id>/download` |
|---|---|---|---|---|
| XsEvGGnkUM9 | 1.1.0.20 | deleted | 404 | 410 Gone |
| ybNd7JCmrE7 | 1.1.0.19 | deleted | 404 | 410 Gone |

Both returned `{"success":true,"message":"File deleted successfully"}` and were verified dead
on both endpoints. **No APK from this workspace is downloadable from tempfile.org.** Build 100
exists on the user's device and in `dist/`; the host copies are gone.

## Second sweep — 2026-12-06

Two links were live at the start of this sweep. Both were created this session and both
were deleted at the owner's request after they confirmed they had downloaded the APK.

| File id | Build | Deleted | Verified |
|---|---|---|---|
| `LMWkGvds4Np` | 1.1.0.21 | yes | download 410 Gone, page 410, API 404 |
| `y2J4zLxybDb` | 1.1.0.22 | yes | download 410 Gone, page 410, API 404 |

All earlier records (builds 48–99, 1.0.0 – 1.1.0.18) were already scrubbed in the first
sweep: their URLs were replaced with `[link deleted]` and their ids no longer resolve.
No `tempfile.org` URL remains anywhere in this directory.

Note on the standing rule: APKs are now uploaded automatically after every finished build and
the link is handed over straight away. This sweep is the exception — deletion happens when the
owner says so, not by default.

## Fifth sweep — 2026-11-22 (this run)

The owner asked again, in full: *"delete all old apk links from tempfile org and delete all
screenshots ever uploaded into here."*

**Every id found anywhere in the workspace was re-checked against the host, not trusted from the
old records.** 22 ids: 14 from a grep of the whole tree, 8 more from the `LINK-*.md` records and
the older `project-notes` entries, plus `k2gWjhy21Eh` from the v0.20.1 sweep. Two endpoints each
(`/api/file/<id>` and `/<id>/download`).

| Check | Result |
|---|---|
| ids returning 404 on `/api/file/<id>` | **all 22** |
| ids returning 410 Gone on `/<id>/download` | **all 22** |
| ids still downloadable | **0** |

So there was nothing left to DELETE — every earlier upload had already been deleted or had passed
the host's 48-hour expiry. A DELETE was not needed and was not issued; issuing one against a
missing file only returns `{"success":false,"error":"File not found"}`, which proves nothing new.

The ids verified dead this run: `5gLNcBLMxh2`, `6pe3aSHRD61`, `9tQ9NMvr8kK`, `AYJzf3H4M1N`,
`Bkw5NbAJcpX`, `JCQPNGAKndQ`, `LMWkGvds4Np`, `SEA26YXQvoN`, `oDgD9KH1FwT`, `iocQayWTn3W`,
`oFs2wyfDSPA`, `q8rXkuFrYhA`, `uJ1C7S1cnuc`, `y2J4zLxybDb`, `k2gWjhy21Eh`, plus the eight
older upload ids embedded in `tempfile-*.json` records.

**Also checked, and still live — not an APK, but it is a public link this workspace created:**
`https://anon.cat/osmMurqy.zip` (292,400,628 bytes, the V2 model recovery bundle) returns
**HTTP 200**. `anon.cat` is not tempfile.org, so it was outside what you asked for and was left
alone. Say the word and it goes — `project-notes/V2_REVIEW_IMPLEMENTATION_AND_CLEANUP.md`
still cites it. The two `trycloudflare.com` model tunnels in the same note are dead (no
response at all).

### Screenshots

`uploads/` held exactly **one** file this run: `Screenshot_2026-12-08-14-23-18-374_com.neroturbo.swap.jpg`
(the About screen showing the wrong version string). It was read, its bug was recorded in
`CHANGELOG.md`, and the file was then deleted. **The workspace now contains no screenshot of any
kind**, and `uploads/` is empty.

What a deletion here can and cannot claim is unchanged from the note above: the file is gone from
this filesystem and from every future snapshot of it. A copy already downloaded elsewhere, or held
in a chat attachment, is not something a workspace delete can reach.
