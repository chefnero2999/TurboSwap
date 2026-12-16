# Current work — build 82 (1.1.0.1) shipped; the colour match is the live change

**State: built, tested, uploaded. Waiting on one phone render.**

Download: none — every upload link was deleted on request (see DELETED-ALL-UPLOADS.md).
36,956,614 B · SHA-256 `2ffa2697…a904a64` · full record in
`project-notes/transfer-records/turboswap-build82-1.1.0.1-upload.txt`


## Where this stands (2026-11-22)
- Build 82 / 1.1.0.1 is what is on the phone. **User verdict: blending and mouth still not fixed; V2 noticeably faster.**
- Nothing has been packaged since. No APK is to be built until the user types exactly `Go ahead`.
- **Prepared in the tree for the next build (1.1.0.2 / 83), untested on any device:**
  - `V2MaskTaper` — the face-mask edge is now a 14% smoothstep ramp instead of a 3 px blur.
    This is the "does it blend into the layer below" fix. New class, 7 tests.
  - Five reference implementations rebased onto it (they had the old edge inlined). Details and
    the honest caveat are in `RESEARCH_MOUTH_AND_BLENDING.md`.
  - Kotlin **183 tests / 51 classes / 0 failures**; Flutter 49/49; analyze clean. Release AOT compiles (`pub get` had to be
    re-run first; `.dart_tool` was deleted in the earlier cleanup).
- **Mask crop shipped to the tree (build 83):** `V2MaskCrop` + four sliders (top/bottom/
  left/right, 0-45% each, 13 px feather) wired through `V2Composite.blendImpl` ->
  `V2StillPipeline.withMaskCrop` -> `V2LocalPipelineFactory` -> `V2VideoJob` ->
  `MainActivity` -> `lib/screens/v2_swap_screen.dart`. The user's own workaround is now a
  button. This is the most likely thing to actually satisfy them, more than any automatic
  mouth restoration.
- **Mouth is still not fixed automatically, and the crop is not a mouth detector.** The research and the ranked plan
  (A taper done, B lip-contour restore, C keep-target-mouth, D BiSeNet, E temporal) are in
  `project-notes/RESEARCH_MOUTH_AND_BLENDING.md`. The finding that matters: reference tools
  fix the mouth by keeping more of the target, not by improving the swapped mouth.
- **Speed is still unexplained.** Colour match should make V2 slower, not faster. Needs the
  same clip twice with the render report's per-stage timings.

## Build 83 / 1.1.0.2 — SHIPPED
Uploaded to tempfile.org, file id `oDgD9KH1FwT`, 36,962,934 bytes,
SHA-256 `664aaaf1…3101865`, versionCode 83, verified round-trip byte-identical.
Two defects were found and fixed during packaging, both mine:
- The changelog asset is **generated from CHANGELOG.md** by `syncChangelogJson`, whose header
  regex requires `## [ver] - Build N — word (title)`. My entry did not match, so build 83 was
  silently dropped from the packaged file and build 82 was still listed first. Caught by
  inspecting the APK, not by trusting a green build.
- Earlier note edits had written the 83 notes into **build 82's** entry; 82's authentic notes
  were recovered intact and the 83 entry was collapsed from three stacked drafts into one.

## Build 83 contents
Mask crop sliders; wider face edge; patch reuse capped at 6 (UI, recipes, native); Optical
Flow 5pt explained; Models-for-this-render rebuilt by stage; shared transport bar + in-app
full-screen playback (V2, inline, gallery) + native tap-to-pause; V2 settings header honesty.
**V2 architecture (confirmed by user + code):** V2 is weight prediction, not an ONNX model
picker. `identity` (209 MB) + `predictor` (83 MB) run **once per source photo** and emit 18
conv weight tensors; `dynamic_swap.onnx` (376 KB) consumes those tensors + a 224px target every
frame. There are no other V2 models and there is nothing to swap a model into. My earlier note
calling the missing swapper list "a limitation that explains the likeness difference" is
**withdrawn** — the likeness difference comes from the architecture's trade, not from a menu.

**Not done:** smoothing/optical flow during preview (analysis written, no code), NPU/NNAPI
(analysis written, no code), open-mouth mouth restoration.

## Next steps
1. Get a device verdict on the taper alone before touching the mouth — if the seam is still
   visible with a 31 px fade, the problem is colour continuity at the boundary, not width.
2. Mouth: implement B or C next, but decide with detection timings in hand.
3. Measure the speed claim on the same clip.
4. Only then: "Go ahead".

## Build 84 / 1.1.0.3 — workspace state (not built)

Six requests from the go-ahead message plus three follow-ups. All code changes are in and
both suites are green (Kotlin 186 / 0 failures / 2 skipped, Flutter 48/48). Nothing packaged.

Done:
1. Video-tab player overlap — player in a Column, exit chip above it.
2. Gallery: single Delete button, 3-way choice (Trash / Delete / Cancel), in the grid and in
   multi-select. Trash tab gained per-item delete and a confirmation on Empty Trash (both were
   destructive-with-no-prompt before).
3. Side menu **removed entirely** — drawer, shell header, reorder UI, settings toggle, Dart and
   Kotlin fields. Bottom bar is the only navigation. Replaced by the existing swipe lock.
4. Diagnostics & Bug Reporting moved to the bottom of Settings.
5. Search highlighting via `HighlightedText` (new public widget in settings_screen.dart); the
   old matcher also required a word boundary, so "gen" could not match "general" — fixed.
6. V2: crop sliders now hold the page still during a drag (`onChangeStart`/`onChangeEnd`) and
   release the lock in the existing `dispose()`. No rendering-path change.

Still open: carrying the Video-tab player to Gallery/V2; app-wide performance panel (deliberately
deferred until the averaged Swap chip on a device says where the time goes).

Tests changed, not deleted:
- `navigation_menu_test.dart` no longer drives a drawer; it now asserts no drawer exists, the
  bottom bar is present on every tab, and no visible text sits under the status bar.
- `settings_screen_test.dart` asserts the removed toggle no longer resolves via search.
- `AppSettingsFontRobolectricTest` no longer asserts the removed field.

Known limit: the small round control in the user's side-menu screenshot was never positively
identified, so I cannot claim that specific overlap is fixed — only that the header that could
cause it is gone.

## Build 84 additions — V2 tab/settings cleanup + inspector bug

**Bug (device-reported, real):** after Inspect photo stages → close, every V2 control stayed
disabled until app restart. Cause: `_inspectPhotoStages` set `_busyRole = 'inspect'` and only
cleared it in a `finally` that ran *after* `await showDialog`. Any unwind out of the dialog
skipped the clear, and `_busyRole != null` gates render/save/inspect/pick on the whole screen.
Native side was fine — `v2RenderBusy` is released in its own `finally`.
Fix: release the role before showing the dialog, plus a safety release in `finally` guarded on
`_busyRole == 'inspect'`. Regression test added and **verified to fail with the fix removed**.

**V2 tab:** "One source. Photos or video." banner deleted (the Video/Photo segmented control
already communicates it). `cs` still used elsewhere in that builder.

**V2 settings:** "Try faster" button + caption deleted (leftover profile switch; fast detection
is default). Models block deleted — heading, install state, Models Hub button, closing
paragraph. `onOpenModelsHub` is still passed from main.dart and still used by the header's
Models entry, so nothing dangles. All 16 subtitles shortened.

Tests updated: 3 in `v2_swap_screen_test.dart` rewritten for the removed UI (not deleted), plus
the new regression test. Flutter now 49 tests, Kotlin 186 / 0 failures / 2 skipped.

## Build 84 / 1.1.0.3 — SHIPPED

Built 36,947,738 B, arm64-v8a, versionCode 84, sha256 `d61cc1e1…9e23bc1`, signer `96a53bc0…ac70`.
Uploaded to tempfile.org file id `SEA26YXQvoN`; re-downloaded and re-hashed identical.
Transfer record: `project-notes/transfer-records/turboswap-build84-1.1.0.3-upload.txt`.

Housekeeping after the build (user asked to reclaim space):
- Deleted all 5 uploaded screenshots from `uploads/`. **Kept** the handoff/suggestion documents
  that share that folder — they are reference material, not attachments.
- Dropped `build/`, `.dart_tool/`, `android/.gradle`, `android/app/.cxx`, `.dartServer`, `.android`.
  All regenerate.
- Deleted superseded APKs (82, 83) from `dist/`; build 84 is the only archive left.
- Workspace went 2,096 MB -> 363 MB, ~1.7 GB freed.

## Build 85 / 1.1.0.4 — workspace state (NOT built, awaiting a "Go ahead")

Scope: player parity + Lab tab + provider self-test.

1. **V2 player gained full screen** (`v2_video_player.dart`). It was the only player without
   it; Gallery and Video already had it. Gallery needed no change.
2. **Lab tab** (`lib/screens/lab_screen.dart`), index 6, before About. `AppTab` went 7 -> 8 tabs;
   `about` moved 6 -> 7. Any stale saved menu order is discarded by `parseMenuOrder`, and the
   launcher `fromLegacyShortcut` map is unchanged and still correct.
3. **Provider self-test** — `NeuralFaceEngine.benchmarkProviders()`. Forces neon/xnnpack/nnapi,
   closes sessions between tiers (holding an NNAPI session open is how you get a silent
   fallback), warm-up run then 3 measured runs at 2 threads, restores the user's settings in a
   `finally`. Returns a conclusion sentence via `summarizeBenchmark`, not raw numbers.
   Reachable from Lab AND the Models Hub app bar, left of Refresh.
4. **LabProbe** draws a synthetic 640px face + 5 landmarks. Deliberate: no third-party face
   shipped in the APK, deterministic so runs are comparable.
5. **Housekeeping**: `clearOrtCache`, `reloadSessions` in the engine; `reloadNeuralSessions`,
   `clearOrtCache`, `vaultDiagnostics`, `runSelfTest` on EngineBridge.

Verification: `flutter analyze` clean, **Flutter 53/53**, **Kotlin 191 / 0 failures / 2 skipped**.
Kotlin compiles. Changelog synced, 1.1.0.4 on top, 6 entries.

Known limit: `benchmarkProviders` is compile- and unit-tested but has never executed on a
device. The synthetic face has never been through the real detector. First device run is the
actual proof, and the summary is worded so a fallback is called out rather than hidden.

## Scope decision — body segmentation and inpainting dropped (recorded deliberately)

Raised by the user: the V2 masking idea was his own, carried from V2 into the deleted Heimdal
tab. On review, the two capabilities that came up — clothing/body segmentation and
object erase/inpaint — are the same mechanism as nudity generation. Decision: **not built,
not kept as roadmap cards.** The `Planned, not built` list in Lab removed both, with a comment
explaining why so a future pass does not quietly re-add them.

What was NOT removed: BiSeNet R18/R34 and XSeg-1 stay in Models Hub. They are face-occlusion
maskers in the live swap path ("semantic guard for glasses, hair & hats"), and deleting them
would break hair/hand masking that works today. The guard is that they act inside the face
crop, and nothing repurposes them past the face.

`project-notes/heimdal-before-nuke.tar.gz` deleted at the user's explicit request. It was the
last copy of that code. Heimdal cost about four days and ~two dozen builds; no trace remains
in the tree.

## V2's loose thread — SCRAPPED at the user's request

`V2ManualProtectionMask.kt` (224x224 single-crop protect/erase strokes) was built, had a
passing test, and was referenced by nothing but that test — no UI, no pipeline, no video
wiring. This matched `V2_BLUEPRINT_CODE_REVIEW.md`'s "built, unreachable".

The user's decision: it was a ghost, not worth another build. **File and test deleted
2026-11-22.** Plans that still told a future pass to wire it up are struck through in
`V2_NO_COLOR_MATCH_FINDING.md` and marked SCRAPPED in `V2_BLUEPRINT_CODE_REVIEW.md`, so no
later session re-opens it by reading a stale TODO.

Why scrapping is the right outcome and not a loss: the mask followed head pose through a
5-point affine, so a stroke painted on one frame is wrong within a second of movement. It
could not honestly have shipped as clip-wide protection, and a single-frame toy was not worth
the maintenance.

## 2026-12-06 — wording pass, compile only (1.1.0.24)

The owner's instruction: *"simplify all the descriptions you wrote in app from settings to
changelogs to about to everywhere … users are autistic kids who want everything to know …
just keep all the descriptions of features and everything in simple lines. Don't overexplain.
Go compile. Compile only don't build apk. And make it a GitHub releasable thing."*

What changed:

- **Every user-facing string over roughly one line was rewritten**, not only the screens he
  named: Settings (accelerator descriptions, thread advice, debug-logging copy), Video (render
  profiles, per-stage model blurbs, mask reuse, optical flow, patch limit), V2 (reset/remove
  dialogs, face-lock warnings, save messages, failure lines), Models Hub (snapshot dialog,
  foreground-model download, storage footnote, V2 import note), Lab (all four tool cards, the
  self-test history line, "moved out" and "planned" blocks), About (synthetic-media notice,
  legal block, credits pointer, logging subtitle), first-run slides, Models Hub self-test
  dialog, Lab tools sheet, storage card, drift card and the result-details sheet.
- **Legal points were not dropped**, only shortened: consent, local-only processing, prohibited
  uses, no warranty, no liability.
- **CHANGELOG.md bodies shortened to one short bullet each** for the six entries About renders
  (1.1.0.19–1.1.0.23), plus a 1.1.0.24 entry. `HOTFIX=24`.
- **Tests updated to the shipped wording** rather than the reverse: `lab_screen_test` no longer
  looks for tools that moved to Settings, `v2_swap_screen_test` models a cancel as two steps.

Verification: `flutter analyze` clean · `flutter test` 76/76 · Kotlin unit tests 250 run,
0 failures, 2 skipped · `:app:compileFlutterBuildRelease` and `:app:compileDebugKotlin` pass ·
`changelog.json` newest entry 1.1.0.24. **No APK was packaged** — that was explicit.

Repo readiness: `.android/`, `.gitconfig` and `android/local.properties` are no longer tracked
(they were committed by mistake and are now ignored). `AGENTS.md` and `README.md` corrected
where they had drifted from the tree: `releases/` not `dist/`, the pinned keystore is gitignored
on purpose, Preflight and Drift are out of Lab, and the repository holds no APK and no model
weights. What is still missing before a push is the owner's decision on the code licence and
his own push (this sandbox cannot push to his account).
