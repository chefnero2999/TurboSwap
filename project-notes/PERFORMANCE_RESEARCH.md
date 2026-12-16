# CORRECTION AND WITHDRAWAL — read this first (2026-11-22)

The first version of this file recommended two things that **contradict decisions this project
already made**. Both are withdrawn. I am recording the evidence so a future session cannot
repeat the mistake.

## Withdrawn: "add XNNPACK to V2" (was item 2 of the ranked plan)
The user reports that **XNNPACK caused crashes and a very laggy app** on this phone. Cause not
diagnosed by them ("maybe bad implementation or optimisation"), but the effect is real and the
report stands on its own. V2 is therefore to stay on plain CPU sessions.

Likely mechanism, for the record and **unverified**: `NeuralFaceEngine.openSessionLocked`
tries `xnnpack` first whenever the accelerator mode is anything but `neon` (`auto` is the
default), so every model the Video tab loads spins up an XNNPACK thread pool. V2 runs three
sessions plus a detector plus codec work on a memory-tight device; more thread pools competing
for cores is a plausible source of both lag and thermal throttling, and thermal throttling is
what users experience as "the app got laggy".

## Withdrawn: "try NNAPI" (was item 5, and also appeared in RESEARCH_MOUTH_AND_BLENDING.md)
This was a bad suggestion for a reason that was already written into the codebase:
- `AppSettings.kt` line 26 comment: `// "auto" | "xnnpack" | "neon" (NNAPI removed)`
- `AppSettings.kt` line 189: a **migration that rewrites any saved `nnapi` to `auto`**.

So NNAPI was deliberately removed, with a migration to clean up users' saved settings. That is
upstream of my note, and I proposed re-adding it. Do not.

## What stays true
Everything else in this file that is about *work being done that changes no pixels* is still
the honest direction, but it is **V2 code**, and V2 is not to be touched without the user
saying so explicitly. The prerequisite written months ago in
`V2_ACCELERATION_AND_MEASUREMENT.md` still applies: `V2VideoFrames` relies on
`blendImpl` cloning the frame, and the borrowed-passthrough path depends on that ownership. A
"reusable scratch buffer" needs a real allocation/ownership design with tests before it is
anything but a way to corrupt frames. It is not a free one-liner, and this file implied it was.

## Standing rule from now on
No provider or accelerator changes anywhere — no `addXnnpack`, no `addNnapi`, no QNN — unless
the user asks for exactly that, and then only behind an experiment that can be switched off.
Video-tab work is free to proceed; the accelerator tier list in `NeuralFaceEngine` is not.

---

## Original research (keep for the analysis, not for the plan)

Asked 2026-11-22. No APK was built for this. Everything below is either measured from the
code in this repo, or read from external projects and named as such. Findings that need a
phone to confirm are labelled **unverified**.

## The honest framing

"Faster without losing quality" splits into three different things, and only two of them are
free:

1. **Wasted work** — work done per frame that changes no pixels. Removing it is free speed.
2. **Algorithms with accuracy on the table** — approximate colours, skip redundant checks.
   Here speed costs a measurable, usually small accuracy, and should be measured both ways.
3. **Better hardware use** — different execution provider, different threads. Quality is
   unchanged *if the provider really supports the ops*; otherwise it silently degrades.

Nearly all of our headroom is in (1). That is the good news: it needs no quality trade.

## What V2 actually costs per frame (from the code)

The 376 KB `dynamic_swap` graph is the cheapest part of a frame. Around it:

| Stage | Work | Verdict |
|---|---|---|
| `V2Yuv420.convert` | YUV -> ARGB for the **whole frame**, one `IntArray` per frame | necessary (once/frame) |
| `V2VideoFrames.process` input check | `pixels.all { alpha == 255 }` — full-frame scan | **removable** |
| same, output check | `rendered.all { alpha == 255 }` — second full-frame scan | **removable** |
| `V2Composite.blendImpl` | `byte[] rgb` conversion of the 224 crop, + `alpha` 224x224 + `original.clone()` of the **whole frame** | clone is removable; the 224 work is small |
| `V2DetectorScale` / alignment | resample for a 112 px face crop | small |
| `dynamic_swap` inference | 224 px target, 18 weight tensors, **411,664 floats = 1.65 MB** fed every frame | see below |
| `V2VideoEncoder` | encode + `frame.clear` after each frame | necessary |

At 1080p that is roughly **8.3 M pixel touches per frame before any swap maths**, and a
`IntArray` allocation of ~8 MB per frame (the YUV output buffer). On a phone in the ₹15-20k
class this allocations-every-frame pattern is a garbage-collection problem as much as a CPU one.

### Free wins, in the order I would do them

1. **Remove both full-frame opacity scans.** Move the alpha guarantee into `V2Yuv420.convert`
   (it already builds every pixel) and keep a debug-only assertion. Saves two full-frame
   passes per frame, changes no pixel.
2. **Stop cloning the whole frame per frame.** `blendImpl` clones `original` so untouched
   pixels stay put. A reusable scratch buffer passed in from the decoder loop does the same
   job without allocating 8 MB every frame. (Careful: the borrowed-passthrough path relies on
   the clone today — this needs its own tests.)
3. **Reuse the ONNX input tensor.** `V2TensorRuntime.swap` wraps a `FloatBuffer` in a new
   `OnnxTensor` every frame. ORT can copy into a preallocated buffer; this is the standard
   "io-binding" win.
4. **Reuse the 18 parameter `OnnxTensor`s.** They are constant for the whole job and are
   currently re-wrapped into the feed map per frame. (Cheap, but it is per-frame object churn
   on the GC's critical path.)
5. **Avoid the full-frame `IntArray` per frame in the decoder** if frames are never retained:
   an `ImageReader`-backed path or a two-buffer pool removes the 8 MB/frame churn.

None of 1-5 touches a single output pixel. Together they are the best available speedup that
cannot hurt quality. **Unverified until measured on the phone**, but the code paths are
unambiguous.

## Lazy evaluation and content-defined scheduling

The rest of the speed question is: *how often does the swap actually need to change a pixel?*

- **Frame reuse on unchanged frames.** If detection returns the same landmarks and the target
  crop is (near-)identical, the swap output is identical. V2 currently recomputes it anyway.
  A cheap content-defined skip — hash the 224 crop, skip the inference when the hash is equal
  — is exact, not approximate, and the saved work is proportional to how static the clip is.
- **The Video tab already does this** with its Neural Patch Reuse Limit (now capped at 6), and
  V2 does not. That is the asymmetry behind "V2 is much faster" being untrue for a static
  clip's worth of work and true for a moving one.

## Execution provider: the one real hardware lever

- Engine tab: XNNPACK + ARM64 NEON, `ALL_OPT`, ORT 1.32.0.
- **V2: no XNNPACK and no NNAPI — plain CPU `setIntraOpNumThreads`.** This is a genuine,
  untested gap. Adding `opts.addXnnpack(...)` to `V2TensorRuntime.open` is the same one-line
  change the engine tab already uses, and quality is unchanged because XNNPACK is a CPU
  backend with the same numerics contract (fp32, no quantisation).
- NNAPI *could* be much faster on this phone, but the usual failure is per-node fallback, and
  the 209 MB identity + 83 MB predictor graphs are exactly where partitioning goes wrong. If
  it is tried, it must be measured per model and defaulted only where it wins.

## What the external projects do (research, not our measurements)

- **Weight-only quantisation of the swapper** is the single biggest documented win:
  `inswapper_128` int8 on the Neural Engine went **120 ms -> 48 ms** with a mean output
  difference of **0.003** (invisible), and a 6-bit palette variant gave **39 ms** at 0.009.
  The stated reason is bandwidth: ~250 MB of weights per inference means the model is
  memory-bound, and halving the weight size roughly halves the time. Source: bullo95/face_swap.
- **Pipelining detection for frame N+1 with the swap for frame N** measured **+19%**
  (17 -> 20 fps). Same source.
- **Keep the accelerator busy**: letting it idle between swaps raised per-swap time from
  49 ms to 65-76 ms. Same source. (Directly relevant to our one-frame-at-a-time loop.)
- **The source embedding is computed once** — we already do this in the 209 MB identity pass.
- **Detection size does not change output quality**, only how reliably the face is found.
  Source: cwabid/FaceSwap. This is the argument for our fast/480px detector modes.
- **Restoration (GFPGAN) is the most expensive stage of all** — +270 ms, i.e. ~3 fps versus
  ~15.5 fps in that project. Our Video tab's restorer is in the same position: it is the first
  thing to turn off for speed, and it is a *quality* switch, not a neutral one.
- **Landmark interpolation** can skip detection on frames between detections, at the cost of
  drift on fast motion. That is what our "Optical Flow 5pt" does.

### Where our situation differs from all of the above
Our V2 per-frame model is **376 KB and 1.65 MB of weights**, not 554 MB. Weight quantization
and memory-bandwidth tricks barely apply to V2 — those numbers are for `inswapper_128`, which
is the *Video tab's* class of model, not V2's. For V2 the wins are the per-frame overheads in
the table above, not the network. **Do not let a Video-tab result be quoted as a V2 result.**

## Ranked plan

1. Remove the two opacity scans and the per-frame full-frame clone (V2). Free, no quality change.
2. Add XNNPACK to the V2 sessions. Same numerics, one line, needs measuring.
3. Reuse the frame buffers and the ONNX input tensors (io-binding + buffer pool).
4. Content-defined skip: hash the 224 crop, skip the swap when it is unchanged. Exact.
5. Try NNAPI as a guarded experiment with per-model timing, default-on only where it wins.
6. Video tab only: restorer is the expensive stage; patch reuse already capped at 6.

Anything that reduces pixel count, resolution, or detection frequency is *not* on this list,
because that is the quality trade the question rules out.

---

# Video-tab findings (allowed area), measured from the code

Checked after the withdrawal above, and it changes the plan again — in a good way.

## The Video tab is already well built in the places I was about to attack
- **The restorer does not run every frame.** `NeuralFaceEngine.runFaceRestore` sits *inside*
  the `needNeuralKeyframe` branch (line 1497), so it inherits patch reuse. With the reuse limit
  now back at 6, the most expensive stage runs once per ~6 frames, not per frame. Nothing to
  fix.
- **The frame buffers are already pooled and preallocated**: a `freeBmps` pool, plus one
  `swapOutBmp`, `finalOutBmp` and `thumbSnapBmp` allocated per job (line 1080-1083). My
  earlier "stop allocating per frame" advice was written for V2 and does **not** apply here.
  Good thing it was never applied.

## The real per-frame cost in the Video tab
`NativeEngine.nativeGenerate(decBmp, swapOutBmp, skinMatch, relight, 1.0f, feather, 0.82f)` runs
on **every frame**, outside the keyframe branch (line 1544). It carries `skinMatch` (default
0.94) and `relight` (default 0.85). So per frame we always pay: warp + blend + skin colour match
+ relighting, at full decoded resolution.

That is where the remaining time goes, and every option there is a **quality** trade, not a
free win:
- turning `relight` down changes how the face sits in the scene lighting;
- turning `skinMatch` down reintroduces the colour seam;
- `feather` is the same lever as the V2 taper we just widened.

So for the Video tab I will **not** quietly lower any of these. The honest options are:
1. show the per-frame cost of `nativeGenerate` in the render report (it is already timed as
   `swapMs`) so we can decide with a number instead of a guess;
2. let patch reuse cover *more* of the warp when the head is static — already what the reuse
   limit does;
3. a genuine algorithmic win inside the native generate pass, which is a separate piece of
   work with its own measurements.

## Consequence for build 83
Nothing in the Video tab is changed for speed in this build. The only Video-tab change is the
reuse cap back to 6, which is a quality guard, not a speed change. I am not shipping an
unmeasured speed experiment in the same build as the mask-crop work.

---

# VERIFIED: XNNPACK was never removed, and the thread slider is not a placebo

Rechecked at the user's request, 2026-11-22, by tracing every hop from the UI to ONNX Runtime.

## The user's two claims, tested

**"I removed XNNPACK" — not true, and this is the important finding.**
`NeuralFaceEngine.openSessionLocked` still contains a live `addXnnpack(...)` call
(line 259), and the tier order is `listOf("xnnpack", "neon")` for every accelerator mode
except exactly `"neon"`. `AppSettings` maps everything else, including the default `"auto"`, to
`"auto"`, which means XNNPACK-first. There is no "off" state. What was removed was NNAPI (with
a settings migration), not XNNPACK.

`addXnnpack` is also *not* a try/catch-guarded call by itself — if the provider fails to
register, `createSession` throws and the engine silently retries on plain NEON. So a phone
where XNNPACK misbehaves can spend the whole session in the fallback branch and nobody is told.

**"The thread slider is a placebo named ONNX CPU / XNNPACK Threads" — the opposite is true.**
The value is real and load-bearing: `onnxThreads` -> `lastThreadCount` -> `setIntraOpNumThreads`
for all ten `ensureSlotLocked` slots (arcface, hyperswap, simswap, hififace, xseg, bisenet34,
bisenet18, gfpgan, gpen512, gpen256, span). Changing it genuinely changes CPU thread counts.
The **name** is the lie: with `acceleratorMode = "auto"` the same number is also passed to
`addXnnpack(intra_op_num_threads = n)`, so the setting drives both, and the label claims
XNNPACK is part of the story while the UI offers no way to turn it off.

## Consequence
Every "turn XNNPACK off and measure" experiment is impossible from the UI today. The user
believes they are running NEON-only; they are most likely running XNNPACK with a NEON fallback.
Both the lag complaint and the earlier "XNNPACK crashed" report are consistent with that.

**Do not fix this by guesswork and do not add a new provider.** The honest options, in order:
1. Report which tier each session actually opened on, in the render report. Today
   `executionModeLabel` is set at open time and surfaced, but the per-session fallback path is
   only in the app log. Making it visible costs nothing and ends the guessing.
2. Make `"neon"` reachable from the UI as a real switch (the engine already supports it and
   labels it correctly). That is a *removal* path, not a new provider, and it is the only way
   to test the user's own hypothesis.
3. Rename the slider to what it is until (2) exists.

Item 1 and 3 are safe and small. Item 2 changes behaviour, so it needs the user's explicit
go-ahead.

---

# CORRECTION TO MY OWN CORRECTION (user memory + git history, 2026-11-22)

I told the user "XNNPACK was never removed". **That was too strong, and partly wrong.**
Verified against the git history rather than the current tree only:

## What the user actually removed, and they are right
The control that existed was a **`NNAPI Hardware Acceleration (FP16)` switch** — not a three-way
CPU / NNAPI / XNNPACK chooser. Its subtitle said, verbatim:

> `Runs supported ops on NPU/DSP; auto-falls back to XNNPACK if unsupported`

So NNAPI and XNNPACK were presented as one feature. Turning NNAPI off was the only
accelerator action the UI ever offered, and it was removed later with a settings migration that
rewrites saved `nnapi` to `auto`. **That is the "safer fallback" the user remembers**, and the
removal was deliberate, reasoned and correct.

## Where my claim was right, and it matters
- No version of the UI, in any commit, ever wrote `acceleratorMode = "neon"`. The engine's
  `"neon"` string existed but **was never reachable from the UI**.
- Therefore `lastAccelMode` is always `"auto"` unless someone edits settings by hand, and
  `"auto"` still gives `order = ["xnnpack", "neon"]`.
- `addXnnpack(...)` is still live at `NeuralFaceEngine.kt:259`.

Net: the **NNAPI** path is gone (correct, the user's doing), but the **XNNPACK provider is
still the first thing tried for every Video-tab model session**, silently falling back to plain
NEON if it throws. So:
- "XNNPACK was never removed" — **true for the provider code**.
- "You removed XNNPACK" — **also effectively true for the user's purposes**, because what they
  turned off was NNAPI, and the label on the remaining slider kept claiming XNNPACK.

## What is still unknown, and I should not assert it
Does XNNPACK actually *initialise* on this phone? Two possibilities, and they look different:
1. It initialises, and the lag came from XNNPACK running the models.
2. It throws during `createSession` and every session is already on plain NEON — in which case
   the lag came from something else entirely (thread count at 6, thermal, model size).

The app log line `ORT: Lazy-loaded <slot> via <label>` distinguishes them, but the label is
built from the *tier variable*, not from a successful-provider query, so it can only be trusted
where the `xnnpack` tier did not throw. Making that distinction visible is the whole point of
recommendation (1) below, and it is the only way to settle this without guessing.

## Unchanged conclusions
- Do not add providers. Do not "just try" NNAPI or QNN.
- The label fix already made ("ONNX CPU Threads") stands and is now better justified.
- Recommendation (1) — report the tier each session actually opened on — is now the highest
  value, lowest risk item in this whole file.

---

# IMPLEMENTED: explicit Execution Provider setting (user-authorised, 2026-11-22)

The user authorised bringing XNNPACK and NNAPI back, on the condition that they are a **new,
explicit setting under Neural Pipeline & Performance**, with strict-but-toggleable controls, and
that **V2 is a fork of MobileFaceSwap and must not be touched**.

## What was built
`AppSettings` (native): `acceleratorMode` = `auto | neon | xnnpack | nnapi`, plus
`xnnpackThreads` (1-8), `nnapiFp16`, `nnapiStrict`. All four go through `toMap`, `load`,
`patchSettings` and change detection, so changing them reloads sessions.

`NeuralFaceEngine`:
- `"auto"` is an alias for `"xnnpack"`, so an install that never touches the control behaves
  exactly as it did before this existed.
- One provider per attempt, chosen explicitly — the old code registered XNNPACK whenever the
  mode was not `"neon"`, which is why the user could not turn it off.
- (`addNnapi(EnumSet)` with `USE_NCHW` always, `USE_FP16` only if allowed, `CPU_DISABLED` only
  in strict mode. API confirmed against the 1.32.0 AAR with javap, not guessed.)
- `openedTier[slotId]` records the tier that **actually created each session**, published as
  `openedTiers` in `modelStatus`. This is the evidence that finally distinguishes "user chose
  NEON" from "XNNPACK threw and we silently fell back".

Settings UI: a `CPU Only | XNNPACK | NNAPI` segmented control under Neural Pipeline &
Performance, with a plain-language description of each, a separate **XNNPACK Threads** slider
(only visible when an accelerator is selected), and two NNAPI-only switches (FP16, forbid CPU
fallback) that only appear while NNAPI is chosen. Nothing invisible is ever active.

## V2 boundary — enforced, not promised
No accelerator code or setting lookup exists anywhere in `v2/`. `V2AcceleratorBoundaryTest`
now asserts that in three ways: no `addXnnpack`/`addNnapi`/`addQnn` in `v2/`, no
`acceleratorMode` reference in `v2/`, and `V2TensorRuntime` still owning its own
`setIntraOpNumThreads` without reading `onnxThreads`.

The test was verified to actually fail: a planted `addXnnpack` call in `V2MaskCrop.java` was
caught and the failure named the file. A boundary test that cannot fail is decoration.

## Lineage note (user)
The Video-tab pipeline is a fork of **MobileFaceSwap**. That is exactly why the accelerator
setting is a Video-tab-only concern and why V2, with its different model contract (generated
weights, 376 KB per-frame graph), must stay separate.

## Validation
Kotlin **186 tests / 52 classes / 0 failures**; Flutter 49/49; analyze clean; release AOT
compiles. Nothing built into an APK, nothing tested on a phone.

## What is still unknown
Whether NNAPI or XNNPACK actually *run* on the Poco is still unmeasured. The difference is that
the app can now report it per slot instead of nobody knowing, and the user can switch providers
without a rebuild.

---

# Device test of the Execution Provider setting (user, 2026-11-22) — the result is "no effect"

Same clip, Video tab, three modes:

| mode | setting | best per-frame |
|---|---|---|
| CPU Only | ONNX threads 6 | **1300 ms/f** |
| XNNPACK | 4 threads | **1240 ms/f** |
| NNAPI | 4 threads, then FP16 allowed, then CPU-fallback forbidden | **1250 ms/f** |

Spread across all three: 4.6%. That is inside run-to-run noise for a phone doing thermal
throttling on a 2 GB-free device.

## Why this result is credible, not a failed experiment
The per-frame timer (`tFrame0` -> `frameMs`) covers decode-consume, detection, ML Kit, the
native swap/generate pass, and encode. The provider only touches the ONNX sessions, which is a
*middle slice* of that. A provider that made inference 30% faster would move the total by a
few percent at most, and the measurement noise is larger than that. So the honest conclusion
is **not** "the providers do not work" — it is **"ms/f cannot resolve them, and the provider is
not the bottleneck."**

Two supporting observations:
- NNAPI produced no crash and no lag with `CPU fallback forbidden`, which is the first evidence
  that NNAPI either (a) genuinely runs or (b) is failing cleanly and falling back. The
  `openedTiers` map now in the render report is what distinguishes those, and it should be
  read before drawing a conclusion either way.
- The user reports the render *looks* a bit better on the Video tab in this build. That is
  consistent with the changes that do not involve providers at all: reuse capped at 6 (less
  stale-patch drift) and the relabelled thread control.

## What was added because of this test (build 84, not packaged)
- **Min / Avg / Max ms/f** in the Video tab metric row, instead of a single average. An average
  cannot show throttling, a scene cut or a keyframe spike, and those are exactly where a
  provider difference would hide.
- **Detect / Swap / Encode now show the average over timed frames**, not the last frame's value
  as before. `swapMs` is the closest thing we have to "inference time", so it is the number
  that should move if a provider is doing anything.
- Counters reset at the start of every render, so a second render is not polluted by the first.

## What to look at next time, specifically
If `Swap` (the averaged `swapMs`) is materially different between CPU Only and NNAPI while
`Avg ms/f` is not, the provider is working and the pipeline is bounded elsewhere — decode and
encode, which no provider touches. That would be a genuinely useful result and it is one render
away, with no new code.

If `Swap` is also flat, then the session is almost certainly on the fallback path, and
`openedTiers` in the report will say so directly.

---

# Build 84 scope note

The user asked for six UI work items in the same message as the "go-ahead". One of them,
"better app-wide performance settings", is too vague to build honestly in one pass: a slider
added without a measured bottleneck is exactly the placebo the user just spent three renders
discovering. The execution-provider and thread controls already exist, and the new
min/avg/max + per-stage metrics are what make a new setting *testable*.

Decision: build 84 ships the five items that are unambiguous (player overlap, gallery delete
confirmations, side-menu layout, diagnostics ordering, search highlighting) plus the metrics
from the previous message. Performance settings get their own pass once the Swap-stage average
tells us where the time actually goes.
