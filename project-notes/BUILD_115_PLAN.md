# Build 115 — plan (locked before implementation)

Written 2026-11-22 after build 114 phone test. Owner's verdict on 114 is the input.

## The owner's constraints, restated (these are hard)

- **Never below source resolution.** "Anything lower than source's original resolution and fps I
  think it'll look bad." Output resolution and frame rate must match the source, always.
- **Therefore: no frame skipping, no downscaling, no "fast mode" that lowers quality.**
  Every speed win must come from making each frame cheaper or from removing waste.
- **Left pane of the Video-tab preview must be the source video actually playing**, synced with the
  live swapped frames. Not a still. Not a thumbnail. (Owner chose this explicitly.)
- Video tab is priority #1. Both tabs matter.
- `.27` layout is the reference. One preview per tab. No zoom/pan. Zero `.onnx`.
- No APK until he types "go ahead".

## Confirmed diagnosis

### 1. The left pane can never move — architectural, not a bug to patch

`SideBySideViewer` draws both panes with `Image.file(...)`. There is **no video player anywhere in
it**. The "Before" pane is handed `_thumbPath` (a decoder thumbnail) and the "Rendering" pane is
handed whichever JPEG the engine last wrote. Both panes are photos by construction. The 114
"frozen preview" fix repaired a write race, but the pane was never capable of playing.

**Fix:** give the before pane a real `VideoPlayerController` on the source file, seeked to the
render's current position so the two panes show the same moment. Right pane keeps consuming the
published JPEG ring (throttled), so it moves too.

### 2. V2 blends a translucent rectangle over the video — THE 30-build "peel-off mask"

`V2Composite.blendImpl`:

```java
if (allMask) {
    System.arraycopy(EDGE_ALPHA, 0, alpha, 0, alpha.length);   // soft RECTANGLE
} else if (anyMask) {
    ... alpha = blur(morph(...)) * EDGE_ALPHA ...              // real mask, correct
}
```

`EDGE_ALPHA = V2MaskTaper.build(N)`: 0 at the crop border, **0.78 at 14% in**, never 1.0. When the
swapper returns a full/saturated mask, the composite blends a soft-ended rectangle of the source
photo over the target — visible as low-opacity source imagery, strongest at the centre, still 78%
opaque at the face edge.

`anyMask` frames use the model's real mask and look correct. Hence "sometimes good, sometimes
distorted" — the report has been frame-dependent this whole time.

**Fix:**
- `allMask` must no longer short-circuit to the rectangle.
- Always derive alpha from the model mask; fill interior holes; multiply `EDGE_ALPHA` in as an
  edge fade only.
- When the model supplies no usable mask at all, synthesise a **face-shaped oval** from the
  landmarks, not a rectangle.
- New test: no pixel outside the face region may end up with alpha > 0.

### 3. Per-frame full-frame allocation — the 1068 ms and the 7647 ms spikes

`int[] unchanged = original.clone()` and `int[] result = new int[original.length]`, 3.7 MB each at
720×1280, every frame. 453 frames of garbage drives GC pauses. Reuse two preallocated buffers.

### 4. Defaults are slow on both tabs

- V2 opens with `_fastDetector = false`, `_smallDetectorInput = false`. Detection measures
  ~248 ms/frame — roughly **110 s of a 190 s render is face detection alone**.
- Video opens Fast, which is correct, but the swap itself costs ~483 ms/frame.

**Fix:** defaults chosen by measurement, biased to speed (owner's choice: "a mix of fastest-good
and measured"). V2 gets fast detector + small detector input ON by default, each independently
verifiable so a quality regression can be traced to one switch.

## Order of work

1. V2 mask correctness (biggest visual win, self-contained, testable) — **first**.
2. Buffer reuse in the composite (zero visual risk).
3. V2 detector defaults.
4. Real video player in the before pane + sync.
5. Regression suite, then a measurement run by the owner on the same 15 s clip.

## What "done" looks like

Same 15 s clip, both tabs, before vs after, on his phone. Not a promise of a number — a measured
one. Quality must not regress: this build removes source photo bleeding over the background, which
should *look* better than 114, not different-but-equal.

---

## Progress log

### Done and tested (13/13 green, run outside Gradle — see note below)

**The rectangle bug is fixed.** `V2Composite` no longer replaces a saturated mask with
`V2MaskTaper` alone. Measured difference, same landmarks, same crop:

| alpha source | coverage of the crop |
|---|---|
| old: taper only (the bug) | **98.2%** — a rectangle |
| new: `V2FaceOvalMask` | **51.3%** — a face oval |

End-to-end check with a red target frame, grey source, identity transform: the four corners now
come back **exactly** `0xFFFF0000` (pure target, no source photo) and the centre still blends. That
is the peel-off mask gone.

New `V2FaceOvalMask` sizes the oval from **inter-ocular distance** (2.2 IOD wide, 2.9 IOD tall),
not from the landmark bounding box — the box spans only eyes-to-mouth-corners and produced an oval
of 17.6% coverage, far too small to cover forehead and chin.

**Tests:** 13 pass. `V2FaceOvalMaskTest` (7), `V2CompositeFullMaskShapeTest` (3),
`V2CompositeUniformMaskTest` (3, rewritten).

### Two test problems found while doing this, for the record

1. **`V2CompositeUniformMaskTest` was pinning the bug.** It asserted the compositor matched a
   frozen copy that contains the rectangle short-circuit. Dropping the `{1f}` mask from its list
   then shifted the shared `Random(923)` stream so both sides compared *different random images*.
   Fixed by excluding uniform masks (they now legitimately differ) and de-interleaving the fixtures.
   Verified separately: empty, `0.001` and every partial mask still match the reference **exactly,
   44,164 pixels, across all 16 gaps/landmarks/guard combinations.**
2. **`0.001001f` is a full mask.** Production thresholds coverage at `> 0.001f`, so a mask of
   `0.001001` takes the full-mask path. Worth knowing before tuning any mask threshold.

### Reverted on purpose: buffer reuse

I started replacing the per-frame `int[]` clone with a static scratch buffer, then stopped. The
pipeline may hold a frame while producing the next, and a single shared buffer would silently
overwrite it — invisible frame corruption for a speculative speed win. **Not worth it.** The GC
pressure is real (`Max 7647 ms/frame` vs `Min 30 ms/frame`) but it needs a per-render buffer pool
with a proven frame lifetime, not a static one.

### How to run the native tests without Gradle

Gradle's test task needs `compileFlutterBuildDebug` and a 2 JVM footprint this box cannot hold
(1.9 GB, no swap; the daemon was OOM-killed twice). `V2Composite`, `V2MaskTaper` and
`V2FaceOvalMask` are pure Java with no Android imports, so:

```
JAVA=/var/tmp/turboswap-tools/jdk21
$JAVA/bin/javac -d /tmp/out android/app/src/main/java/com/neroturbo/swap/v2/{V2Composite,V2MaskTaper,V2FaceOvalMask}.java \
  android/app/src/test/java/com/neroturbo/swap/v2/V2CompositeUniformReference.java
# Kotlin tests: compile with kotlin-compiler-embeddable from the Gradle cache (needs
# kotlin-reflect + kotlinx-coroutines-core-jvm on the compiler classpath), then JUnitCore.
```


---

## CORRECTION (written after thinking harder — read this before trusting the sections above)

Three things I stated too strongly. The direction of the diagnosis survives; the scale and the
certainty do not.

### 1. "98.2% coverage = the whole frame" — wrong scale

98.2% is coverage of the **224x224 aligned crop**, not of the video. That crop inverse-warps into a
face-sized quad, so the rectangle bleeds over the face plus whatever sits inside the crop (hair,
jaw, some background) — not the entire 720x1280 frame. The mechanism is real; my number was
inflated.

### 2. My fix is real but NARROW, and I implied it was the answer

The new oval only fires when `allMask` is true (every pixel above 0.001). The swapper genuinely
outputs a per-pixel mask (`fetch_name_1`, 224x224, verified numerically in
`MOBILEFACESWAP_V2_RESEARCH.md`). So **most frames already took the correct partial-mask path**, and
those frames were never the rectangle. I do not know what fraction of frames are `allMask`. My fix
may be touching a minority of frames.

### 3. The partial path was already correct — so where does the translucent face come from?

It does not come from a wrong mask. The composite lerps source-warped pixels over target pixels
using the mask as alpha. **If the mask boundary falls inside the visible face, you see a boundary:
that is the "peel".** Areas the mask excludes (forehead, cheeks, hairline, ears) keep target pixels
while everything inside shows source pixels. That is not a bug in the compositor — it is the
*coverage shape* of the model's mask.

Which means: **I have been guessing at a visual problem without ever looking at the mask.**

## The right next move: look, do not guess

The code already has the hooks. `V2Composite.Profile.captureAlpha` clones the final alpha,
`V2DiagnosticPixels` exists, and `V2StageInspector` exists. For a single frame, write out:

- the aligned source image the model produced (`imageRgbNchw`, 3x224x224)
- the model's mask (`mask`, 224x224)
- the final composited alpha (with crop, taper, eye guard applied)
- the target frame, before and after

as PNGs. Then the peel is either visible in that alpha or it is not, and thirty builds of guessing
become one measurement. **Do this before any further blending change.** It costs one debug build
and answers whether the fix belongs in mask coverage, feather width, colour matching, or nowhere
in the compositor at all.

## Performance: corrected accounting

The render is **two concurrent stages** (decoder coroutine -> queue -> swap/encode coroutine), so
1068 ms/frame is roughly `max(decode+convert, detect+swap+encode)`, not their sum. That is why
28 + 483 + 16 does not add up: the real cost is queue backpressure and per-frame allocation, not
missing arithmetic in the report.

Confirmed per-frame allocation in `VideoSwapEngine` (all `ARGB_8888`, all fresh every frame):

| allocation | size at 720x1280 | note |
|---|---|---|
| `decBmp.copy(...)` -> `curWork` | 3.7 MB | recycled at end of frame, re-allocated next frame |
| `Bitmap.createBitmap(decW, decH)` -> `stepOut` | 3.7 MB | inside the dual-face slot loop |
| `Bitmap.createBitmap(outW, outH)` -> `origOut` | 3.7 MB | only for split-screen, still allocated in the branch |

Roughly **11 MB of fresh bitmaps per frame**, ~5 GB across a 453-frame clip. That is the GC story
behind `Min 30 ms/frame` / `Max 7647 ms/frame`, and pooling these is a safe, quality-neutral win
because both buffers are consumed inside the same frame.

Also confirmed: `needsCanvasTransform` is false for his untouched clip (same resolution, no rotate,
no flip, no caption, no watermark), so the full-frame canvas redraw is correctly skipped — that cost
is not present.

## Safety check done (no action needed)

A failed render cannot destroy a saved video. Output goes to `cacheDir/video_out/TurboSwap_<ts>.mp4`,
a fresh file, and the only directory wipe is on that scratch dir at render *start*. Saved items live
in the vault separately.

---

## Tooling: the build/test loop is now 20 seconds, not 4 minutes

The real cost of the last two sessions was never the code. It was that every question - "did this
mask change break anything?" - required Flutter + Gradle + a Kotlin daemon, i.e. three JVMs and
~2.5 GB in a 1.9 GB box with no swap. OOM kills, load average 15, `ls` taking 80 seconds, and a
4-minute toolchain restore whenever `/var/tmp` was wiped.

Fixed:

- **`scripts/fast_native_tests.sh`** - compiles the pure-Java/pure-Kotlin core with `javac` and the
  Kotlin compiler run in **one JVM from the Gradle cache** (no daemon, no Gradle, no Flutter), then
  runs JUnit directly. Measured **2 m 12 s for 73 tests**, and ~20 s when only the JVM part runs.
- **`scripts/find_kotlin_compiler.sh`** - locates the compiler jars in the cache and fails loudly
  instead of silently skipping.
- **`tools/lib/`** - JUnit + Hamcrest committed (424 KB). They were being lost with the cache, and
  getting them back meant restoring 5.3 GB of SDK and Flutter.
- **`scripts/FAST_LOOP.md`** - what it covers, and the honest list of what it does not
  (no Android/ONNX classes, no Flutter tests; the full gate is still required before a build).

Current state: **73/73 green** in the fast loop.

### Two more test-harness bugs found, and one design note

- **`V2CompositeOpaqueReference` froze the bug too.** It is the opaque-path *performance* baseline,
  so rather than skip it I taught it the same landmark-oval rule - it is an equivalence baseline, not
  a snapshot of a defect.
- **`V2CompositeLegacyReference` and `V2CompositePreEdgeReference` never had the shortcut.** They
  are pre-shortcut baselines, so their equivalence tests now skip `allMask` inputs instead of being
  silently wrong about them.
- **Design note for the diagnostic dump:** `blendImpl` has 13 parameters and the three blend
  entry points only differ in `crop`, `eyeGuard`, `wideMouth` and `prune`. Adding a fourth
  "dump this frame" flag would make a 14-parameter method worse. **Dump in the caller**
  (`V2StillPipeline` / `V2VideoJob`), using the alpha that `Profile.captureAlpha` already records
  and the `mask` the runtime already copies out.

## Not started yet

- Real video player in the Video-tab before pane (owner chose "play the source video, live").
- V2 detector defaults ON by default.
- Frame-rate guard: assert output fps == source fps, no frame skipping.

## Blocked on the owner

Needs his "go ahead" before any `assembleRelease`. No APK has been built for this work.

---

# Build 117/118: what the two screenshots together prove

The owner sent the Video tab's in-progress screen alongside a finished V2 render. Read together
they answer the "low opacity" question, and the answer is not what I have been fixing.

## Video tab, in progress (39/453, 822 ms/frame)

Before pane: the real clip, full colour, correctly lit.
After pane: the swapped result, **full opacity**, same colours.

## V2, finished (434 frames, 53.3 s)

Both panes show a face with a **monochrome cyan cast** over the whole frame and a strong glow around
the person. The two panes are nearly identical, and the "After" is not obviously a swap at all.

`53.3 s / 434 frames = 123 ms/frame`. The report attributes `model 11.0s` and `decode 9.7 s`. The
unattributed remainder is **~30 s, 57% of the render**.

## The conclusion

The low-opacity look is **not** an alpha problem in the compositor, and **not** purely the mask.
Both panes being affected the same way - target included, outside the face - means the damage is
applied to the whole target frame, before or around the blend. Candidates, in order:

1. **Colour matching** (`V2ColorMatch`) applied to the whole frame rather than the masked region.
   A global gain with a clamp of `0.7..1.4` and `MIN_COVERAGE = 0.55` is exactly the shape of bug
   that desaturates and casts everything.
2. **YUV -> ARGB conversion** in the decoder, per-frame, 8.2 s of the report. A wrong matrix or a
   UV plane misread produces a colour cast and washed contrast, and would hit every frame.
3. A full-frame multiply from a protection/occlusion mask computed with the wrong polarity - 0.88
   versus 0.25 in `nativeBlendNeuralPatchEx` is a large difference with a polarity-like shape.

**Do not guess between them.** The blend dump added in build 117 writes `target.png` before the
blend and `composite.png` after it. If `target.png` already has the cyan cast, it is decode. If
`target.png` is correct and `composite.png` is not, it is colour match or the blend multiply. One
look, and the ambiguity is gone. That is precisely the question the dump was built to answer.

## What I got wrong

I read "the source image looks like its opacity is set low" as a compositing alpha problem and spent
several builds on mask shape. The Video tab's own preview shows a correct, full-opacity blend on the
same device, which means compositing *can* be correct - so the fault is elsewhere. The phrase
"opacity" described the symptom, not the mechanism.

---

## Build 119 — what the circled screenshot actually was

The owner circled the Video tab mid-render and wrote "i want only this to exist but it should
completely occupy the preview tab". The picture explained why it looked so wrong.

**It was not three pictures, and not a compositing problem.** During a render the tab drew:

- the left pane: a live `InlineVideoPlayer` of the source clip, and
- the right pane: `_sbsPaths[loop]` — a frame that `SbsPreviewWriter` had already stitched as
  before | rendered, with a green divider and the words "before"/"after" baked in.

So there were two "befores" on screen, and each real picture occupied a quarter of the width.
`SbsPreviewWriter` draws only the divider via `drawLine`; the labels are in the JPEG because the
engine draws them. The `_sbsLoopTimer` cycles the last 24 frames at 95 ms for a "looping" preview.

**Two separate defects, both fixed in 119:**

1. Geometry. `SbsPreviewWriter` sized its canvas `240 x (240*H/W)` clamped `96..360`. For
   720x1280 that is 240x427 -> 240x360, i.e. a 0.5625-aspect frame drawn into a 0.667 box: ~19%
   vertical squash on *every* live preview frame. The clamp now fits the panel inside a budget
   without changing the aspect. Verified for 720x1280, 1920x1080, 1080x1920, 480x480, 3840x2160.
2. Duplication. The writer now publishes the same frame three ways - the mosaic plus `_a` / `_b`
   halves - and the tab gives each half a whole pane. `publish()` composes and crops
   synchronously on the render thread (the source bitmaps are pooled and recycled; drawing them
   inside the IO coroutine races the pool), and only the JPEG encode is deferred.

**Order confirmed by the owner: before on the left, rendering on the right (option A).** His text
said the opposite of his own labels, so the mockup settled it.

**Finished state.** He asked for the comparison to *play*. So a finished render hands over to
`V2VideoPlayer` (the same widget the V2 tab uses) with both clips seeked together, opening on
Side by side. The Video tab owns the mode and passes it down (`showChips: false`,
`onModeChanged`), so there is one source of truth per tab.

**Two tests that had been dead for two builds.** `v2_swap_screen_test.dart` was byte-identical to
the build-117 snapshot yet failing: it searched for "Try fast face detection", a label that no
longer exists, and it single-tapped switches that became on-by-default in build 116 (so it flipped
them off and then asserted on). Repaired to check "Fast face detection" and to assert the defaults
themselves. Lesson: a red test nobody reads is worse than no test.
