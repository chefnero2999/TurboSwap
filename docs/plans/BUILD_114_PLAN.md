# Build 114 — full plan

Everything the owner asked for, in one build. Written against line numbers read in this tree,
not from memory.

**Baseline before any change:** Flutter 113/113 passing, native 286 run / 0 failed / 2 skipped,
analyzer 0 errors / 0 warnings. Rollback point if 114 turns bad:
`snapshots/source-1.1.0.32-b113.tar.gz` (2,952,987 B, sha `128c289d…`).

---

## Scope lock

| # | Item | Owner's words |
|---|---|---|
| 1 | Frozen live previews — fix the race | *"these two pseudo previews which does nothing they just stay frozen"* |
| 2 | One preview per tab, occupying the whole section | *"one side by side live preview to occupy the whole video section"* |
| 3 | Delete the trim-scrub preview from both tabs | *"too big. delete this trim scrub preview thing"* |
| 4 | Post-render text overlapping the preview | *"text overlapping … forbids user from pressing play button"* |
| 5 | Eye band off by default, label corrected | *"i want it at least out coz it only makes matters worse"* |
| 6 | Scroll-free workspace on Video and V2 | *"why doesn't video and v2 have those without breaking anything"* |
| 7 | Changelog entries that actually ship | *"why aren't you updating inapp changelog"* |

---

## 1. Frozen live previews — a write race, fixed in two places

**Cause.** `VideoSwapEngine.kt:1840-1850` records the JPEG's path *before* the bytes exist:

```kotlin
sbsRingPaths.add(sbsFile.absolutePath)       // path recorded now
launch(Dispatchers.IO) { FileOutputStream(sbsFile).use { ... } }   // written later
```

`video_swap_screen.dart:722` then refuses anything not yet on disk, and falls back to
`_livePreviewPath` — which is `paths.last()`, the same unwritten file. Every 95 ms tick mostly
lands on an unfinished entry, so the panes keep the old picture.

**Change.**
- Native: `sbsRingPaths.add(...)` moves **inside** the IO lambda, after a successful write. On a
  failed write the path is never added, so the ring can no longer contain a phantom.
- Flutter: drop the `existsSync()` gate entirely. `Image.file(..., gaplessPlayback: true)` already
  holds the previous picture until the next decodes; the check only ever threw frames away.

**Test.** Native: a ring-fill test asserting no path is published before its file length is > 0.
Flutter: a widget test that pumps three successive `previewPath` events and asserts the third
file is what is being drawn.

**Risk:** low. Two small edits, both provable.

---

## 2 + 6. One preview, scroll-free workspace, tap-only

These are one change. Doing them separately means building twice.

### Current reality

The workspace widget exists and is used by **exactly one screen**:

```
lib/widgets/sectioned_workspace.dart  →  imported only by studio_screen.dart:9
video_swap_screen.dart:785            →  body: ListView(
v2_swap_screen.dart:2030              →  _videoBody() → return ListView(
```

Studio's comment at `studio_screen.dart:1855` claims Video and V2 already use it. They do not, and
never did. That comment gets corrected too.

### Why not simply drop `SectionedWorkspace` in

It is a `PageView`, and it swipes. Two blockers:

1. **`1.1.0.29c` exists specifically because tabs must stop swiping.** Reinventing that is not an
   option.
2. **Native surfaces.** Both tabs hold `AndroidView` platform views —
   `V2VideoPlayer` (`v2_video_player.dart:297`) and `InlineVideoPlayer`
   (`inline_video_player.dart:121`), each with `onPlatformViewCreated` and a player behind it.
   A `PageView` disposes off-screen pages, so switching panels would tear down and rebuild the
   platform view: playhead, seek position and sometimes the whole picture are lost. Studio is
   immune only because its preview is a `Bitmap` in an `Image`, not a native surface.

### Design: sticky bar + `IndexedStack`

```
┌─ pinned preview (exactly one per tab, full width) ─┐
├─ sticky tap-only bar: Engine │ Quality │ Faces │ Trim │ Status
├─ IndexedStack (all panels alive, one visible) ──────┤
└─ footer: the primary action, always reachable ──────┘
```

`IndexedStack` keeps every panel in the tree, so no platform view is ever destroyed on a switch.
No swipe gesture anywhere; the bar is tap-only.

### Section inventory, mapped to the code that exists

Every widget already exists as a method. Nothing is rewritten — things are only *placed*.

**Video tab** (`video_swap_screen.dart`)

| Panel | Built from | Line |
|---|---|---|
| Engine | `_qualitySection()` — "Swap Engine, Resolution & Tracking" (profiles, CPU/XNNPACK/NNAPI, threads) + "Blend, Mask Expand & Anti-Mosaic" | 1204 |
| Quality | export format, resolution, keyframe interval, anti-mosaic knobs | 1204 (split) |
| Faces | `_sourceSection()` | 1516 |
| Trim | `_trimSection()` — handles only, **scrub picture deleted** | 1772 |
| Status | `_statusSection()` — only when it has something to report | 2374 |
| footer | `_renderFooter()` | 805 |

**V2 tab, video** (`v2_swap_screen.dart`)

| Panel | Built from | Line |
|---|---|---|
| Render | `_renderSection()` — source + target buttons, Remove clip | 2283 |
| Faces | `_sourceSection()` | 2435 |
| Quality | `_qualitySection()` — crop sliders + eye band | 2474 |
| Trim | `_trimSection()` → `_trimCard()` — handles only, **preview deleted** | 2468 |
| Status | `_progressSection()` — per-stage breakdown | 2519 |
| footer | `_renderFooter()` | 2080 |

**V2 tab, photo** keeps its own shorter bar: `Render │ Faces │ Quality`, same mechanism.

### The preview, in one place per tab

- Video: `_previewCard()` (907), given the full content width. Sized by the clip's aspect ratio,
  capped at **38% of the available height** so a portrait 720×1280 clip cannot swallow the screen.
- V2: `_videoPreview()` (2109) loses its `ConstrainedBox(maxWidth: 300, maxHeight: 260)`
  (`:2038`). That 260 px cap and the missing clip are what let the completed-state column paint
  outside its box — item 4.
- Exactly one preview widget in each tree. A widget test asserts the count.

**Risk:** medium. This touches two 2,500-line screens and is the item most likely to produce "the
preview disappeared". Mitigations: `IndexedStack` not `PageView`; every panel is an existing
method; the preview stays above the stack, untouched by panel switching; and a widget test that
fails if either tab renders two previews or zero.

---

## 3. Delete the trim-scrub preview

| Tab | Deleted |
|---|---|
| Video | `_previewSection()` — `video_swap_screen.dart:1006-1100`: chevrons, slider, `_scrubThumbPath` still, "Frame at 00:00" |
| V2 | `_trimCard()`'s preview block — `v2_swap_screen.dart:1645-1690`: the 120 px `Image.memory(_trimPreview)`, "Frame at …", both placeholder branches |

Also removed: `_requestTrimPreview()`, `_trimPreview`, `_trimPreviewBusy`, `_scrubThumbPath`,
`_stepFrame()`, and the native `seek_*` / `vid_thumb_*` JPEG writers once nothing else calls them.

**Kept:** the trim handles and their readout. They decide what gets rendered; only the frozen
picture goes. This is also what frees the vertical space item 6 needs.

**Test.** A widget test asserting neither tab contains a `Slider` labelled scrub inside the preview
area, and that `TrimBar` is still present and still emits `onChanged`.

---

## 4. Post-render text overlapping the preview — an overflow bug, not styling

Two defects stacked:

1. **No clip.** `_videoPreview()` returns a `Column` (mode pills + Freeze + two panes) inside a
   260 px `ConstrainedBox` with no clipping, so the completed-state column paints *outside* its
   box, over whatever renders below it.
2. **No background.** `_withMessage()` (`v2_swap_screen.dart:2161`) draws the render summary as
   bare `Text` widgets — no `Card`, no `ColoredBox` — so white text lands directly on video, over
   the play button.

**Change.** Clip the preview box; give the status block an opaque `Material`/`ColoredBox` surface;
and since item 6 puts Status on its own panel, the summary gets room instead of being wedged under
the picture.

**Test.** Widget test: after a completed render, `hitTest` at the play button's centre reaches the
button, and the status block's background is not fully transparent.

**Risk:** low, and this is the one bug with a physical symptom you can check by thumb.

---

## 5. Eye band — off by default, label corrected, finally tested

- `_eyeGuard = true` (`v2_swap_screen.dart:96`) → **false**; native default
  `MainActivity.kt:465` and `:614` flip with it so an untouched install does not enable it.
- The label says *"Video only: the single-photo render has no eye band to hand back."* That is
  false: `:465` passes `eyeGuard` into `V2ExperimentalRender.run`, which builds the same guard.
  Text corrected to describe real behaviour.
- **New native test** — `V2EyeBandMask` has zero tests today, which is how a face-pipeline switch
  shipped unmeasured. The test composites with the guard on and off and reports what fraction of
  face alpha the band consumes.

Measured for the record: band is y 82→110, x 68→156 of the 224 aligned crop — **4.9% of the face**,
brow line to lower lashes.

**Risk:** low. One default, one string, one test.

---

## 6b. Dead comments that lie — corrected in passing

- `studio_screen.dart:1855` — "the same SectionedWorkspace as Video and V2". Not true.
- `V2EyeBandMask` javadoc — claims the mask is delivered "so the compositor, the colour matcher and
  the tests all keep working unchanged". There were no tests.
- `V2Composite` crop/guard comment — describes a bug it says is fixed; the arithmetic agrees it is,
  but it was never verified because no test covers it.

---

## 7. Changelog

- `1.1.0.31` / 112 and `1.1.0.32` / 113 entries already written into
  `android/app/src/main/assets/changelog.json` (they were missing).
- **114's entry** added in the same commit as the version bump.
- `bash scripts/check_changelog.sh` must pass before the build. It fails on a missing entry or a
  build-number mismatch; both cases tested.

---

## Test plan for 114

| Test | Guards |
|---|---|
| Widget: exactly one preview per tab | item 2 |
| Widget: three successive preview events draw the newest | item 1 |
| Widget: play button hit-testable after a completed render | item 4 |
| Widget: status block background is opaque | item 4 |
| Widget: no scrub slider on either tab; `TrimBar` still live | item 3 |
| Widget: panel switch keeps both panels mounted (`IndexedStack`) | item 6 |
| Native: `V2EyeBandMask` alpha-consumption, on vs off | item 5 |
| Native: no ring path published before its file is non-empty | item 1 |
| Flutter suite: all pre-existing 113 still pass | no regressions |
| `scripts/check_changelog.sh` | item 7 |

---

## Build and delivery

1. `bash scripts/check_changelog.sh` → must pass.
2. `version.properties` → `HOTFIX=33`, `BUILD=114`.
3. `flutter analyze`, `flutter test`, native tests via Gradle.
4. `flutter build bundle --release --target-platform android-arm64`, then
   `bash gradlew :app:assembleRelease --no-daemon`.
5. Verify: `versionCode=114`, `versionName=1.1.0.33`, cert
   `6beb0829…`, **0 `.onnx`**, size, sha256.
6. Upload to **tmpfiles.org only** — gofile is banned, tempfile.org cannot be opened by the owner.
7. Download it back to prove the link works, then confirm the delete endpoint returns `404`, then
   report. Four steps, in that order — the step I skipped on every previous handover.
8. `rm -rf build .dart_tool/flutter_build`; write `RELEASES.md`; snapshot the source.

---

## Explicitly NOT in 114

- **Zoom/pan.** Must not exist on either tab. The `InteractiveViewer`s in `_liveComparison()`
  (`v2_swap_screen.dart:1723`) stay only for the frozen-compare path that is already there; no new
  zoom is introduced.
- **The `.27` copy.** Restoring old wording is a separate job and mixing it into a six-item fix
  build makes every regression ambiguous.
- **QNN/NNAPI changes, model handling, render engine.** 114 is layout, one race, one default, and
  the changelog. The 966 ms/frame number is untouched.

---

## Honest risk statement

Items 1, 4, 5 and 7 are near-certain: small, mechanism-known, independently testable.
Items 2, 3 and 6 are one layout change across two large screens and carry real risk of a build
that comes back as "the preview is gone" or "a slider vanished". The mitigations are structural
(`IndexedStack`, existing methods only, preview kept outside the stack) and the widget tests are
written to fail loudly on exactly those two outcomes rather than silently.
