# Research: mouth rendering and face blending — what the field actually does

Gathered 2026-11-22 from FaceFusion (docs + `face_masker.py`), FaceFusion Mobile, VisoMaster,
deep_faceswap (Rust), iRoopDeepFaceCam, and Faceswap forum threads. Purpose: find the smallest
set of changes that could fix *our* two real complaints — mouth, and the face not sitting in
the layer below it. No build yet: build 82's rule stands, nothing is packaged until "Go ahead".

## The single most useful finding

**FaceFusion's default face mask is a 512-side box that is faded at its borders, and it does
not include a mouth step at all.** Mouth problems are handled separately, by one of:

- `create_mouth_mask`: a convex hull through 68 landmarks (jaw closure + outer lips),
  eroded 21x3 and blurred anisotropically (sigmaX=1, sigmaY=15). It is used to *restore the
  target's mouth* over the swap.
- A BiSeNet region mask with the `mouth` class **excluded** from the swap region.
- A landmark "area mask" limited to `lower-face`, or the box padded at the bottom so the
  target's chin and mouth are simply never swapped.

Three different mechanisms, one conclusion: **the mouth is fixed by keeping more of the target,
not by making the swapped mouth better.** We currently swap the mouth and try to mend it
afterwards. That is backwards.

### FaceFusion's exact numbers, for reference
```
blur_amount = int(crop_size[0] * 0.5 * face_mask_blur)   # 512 * 0.5 * 0.3 = 76
blur_area   = max(blur_amount // 2, 1)                    # 38 px border faded to zero
box_mask    = GaussianBlur(box_mask, (0,0), blur_amount * 0.25)   # sigma 19
occlusion   = (GaussianBlur(m, sigma 5).clip(0.5,1) - 0.5) * 2    # renormalised soft edge
region      = same renormalise, applied to a semantic mask
```

## What we do today, and why it explains both complaints

- `V2Composite`: 3-pass morphology (dilate 5, erode 5, erode 5) then a **single box blur,
  radius 3**, on a **224** crop. FaceFusion fades roughly 38 px of a 512 crop (~17%); we fade
  3 px of 224 (~1.3%). Our seam is an order of magnitude tighter than the reference.
  A tight edge around a face whose colour differs slightly is *precisely* "not blending into
  the layer below".
- Mouth: `preserveTargetMouth` is **off by default**, and when on it is a geometric ellipse
  through M/L mouth landmarks only, multiplied straight into alpha. Even at its widest it is
  an ellipse — not a mouth shape — so it can eat the philtrum and miss the chin shadow.
- Our detector runs `CONTOUR_MODE_NONE`, so **we have no lip contour**. ML Kit can give
  `FaceContour.UPPER_LIP_TOP/BOTTOM`, `LOWER_LIP_TOP/BOTTOM`, `UPPER_LIP`, `LOWER_LIP` and a
  full `FACE` oval. The engine tab's `HybridLandmarkBridge` already uses `CONTOUR_MODE_ALL`;
  V2 does not.

## Ranked options for us, cheapest first

### A. Widen and soften the face mask (no new model, no new landmark)
Replace the fixed radius-3 box blur with a blur proportional to the crop, and renormalise the
soft edge the way FaceFusion does. Costs nothing at runtime (the mask prep is per-frame, but
it is O(N²) on 224² = 50k cells, not on the frame). Risk: too soft and the far nose/ear bleed
into the swap. This is the single cheapest change that attacks "doesn't blend".

### B. Real mouth restoration from ML Kit lip contours
`CONTOUR_MODE_ALL`, read the lips, build a filled shape (convex hull of the lip contour is
enough; a true polygon fill is better), blur it anisotropically as FaceFusion does, and use it
to restore target pixels *inside* the swap. This turns our ellipse into an actual mouth and
stops it touching the philtrum. Cost: `CONTOUR_MODE_ALL` makes detection slower — and
detection is already the biggest stage (57.3 s of 122.2 s). Mitigation: contours are needed
only for bones we already track; if we move to tracking (see below), the cost is paid once per
re-detection, not per frame.

### C. Keep the mouth by never swapping it
The FaceFusion default. Either pad the mask at the bottom so the chin/mouth region is
excluded, or subtract the lip+hull region from the mask before blending. Cheapest of all and
robust to an open mouth, at the cost of the source's mouth shape never appearing — which for
a *face swap* (identity, not expression) is the trade most tools accept by default.

### D. Semantic mask (BiSeNet 18/34 + XSeg)
The heavy, correct answer: BiSeNet gives skin/hair/eyes/mouth/lips/glasses classes at 512²,
XSeg gives occlusion. It is also the fix for hands, hair and glasses, not just the mouth.
Against it: two more models (~30-60 MB), and our mobile runtime is already ONNX Runtime on
CPU. `bisenet_resnet_18/34.onnx` and `xseg_1.onnx` are **already in our model inventory and
already supported by the engine tab** (`NeuralFaceEngine` has `bisenet18Session`,
`bisenet34Session`), so this is a wiring job for V2, not a new dependency. Best done after
A-C, and measured on a phone before it becomes default.

### E. Temporal stability (video only)
Two independent sources make the same point: per-frame independent inference makes texture
"boil" (grain that shifts frame to frame), and teeth that keep a constant shape while the
mouth opens are *the* tell in talking-head swaps. Fixes: anchor texture to a reference frame,
and reuse the mask while nothing in front of the face changes. FaceFusion Mobile's "Smart
speed" does exactly the second thing and reports byte-identical output.

## On the speed win the user noticed

Nothing in build 82 was intended to speed V2 up; the colour match *adds* a per-frame pass
(O(50k) sampled pixels, plus a full-plane multiply only when a correction is actually
applied). So either:

1. the improvement is day-to-day variance (different clip, length, resolution, phone
   temperature), or
2. removing the Compose/TensorFlow Lite stack changed startup and memory pressure enough to
   matter — plausible, unmeasured, or
3. fewer models are resident, so ONNX Runtime has more headroom.

**Do not claim a speedup until it is measured on the same clip with the reported timings.**
The render report already prints per-stage times; the honest test is two runs of the same
clip, before/after, same phone and settings.

## Sources
- FaceFusion face masker docs: https://docs.facefusion.io/usage/cli-arguments/face-masker
- `face_masker.py` (mask maths, above): huggingface.co/spaces/Nikhil-4brains/Facefusion
- VisoMaster-Fusion user manual (mask types, mouth protection, restore-mouth controls)
- deep_faceswap (Rust): `--mouth-mask` via 106-point landmarks, `--preserve-foreground` via XSeg
- FaceFusion Mobile release notes (occlusion + "keep original mouth inside", smart speed)
- iRoopDeepFaceCam wiki: "Mouth Masking: how it works" (lower-lip-weighted mask, feathering)
- dev.to: "What video face swaps still can't fake: blink, jaw, teeth, boil"

## What was actually changed (build 83, prepared not built)

Only option **A** — the edge taper — is in the tree. Mouth is untouched.

| | before | after |
|---|---|---|
| taper shape | 10 px hard border, `blur(radius 3)` | smoothstep ramp, 14% of crop |
| edge width at N=224 | ~3 px (1.3%) | 31 px (14%) |
| compared to FaceFusion 512 | 17% faded | 14% faded |
| code | inline in `V2Composite` | `V2MaskTaper`, 7 tests |

Why A and not B/C/D yet: A is pure maths, costs nothing extra per frame (the mask is built
once, statically), and is the only one of the four that can be judged from a single render.
B and C both hinge on `CONTOUR_MODE_ALL`, which trades detection time — and detection is
already 57 s of a 122 s export, the largest single stage. That trade should be decided with
timings in hand, not guessed.

### The test fallout, recorded honestly
Changing the taper broke 6 compositor tests. They were not catching a bug: three reference
implementations (`V2CompositeOpaqueReference`, `V2CompositePreWarpReference`,
`V2CompositeUniformReference`) and two more (`V2CompositePreEdgeReference`,
`V2CompositeLegacyReference`) had the old edge baked in inline. Their job is to verify the
blend/warp maths against an independent implementation, so they were rebased onto
`V2MaskTaper.build(N)` with a comment. That means those five can no longer detect a taper
regression — `V2MaskTaperTest` is now the only place the edge shape is pinned, which is why it
tests monotonicity and symmetry rather than just the numbers.

## Correction from the user, and what it changes

The user uses FaceFusion and RoopUnleashed on PC and reports that their mouth-saving features
only save about 60% of the mouth — "another 40% still renders off" — and that what actually
works in practice is the **mask crop**: dragging the bottom slider down so the mouth and
everything below it is not rendered.

That is a direct hit on option **C** in the ranked list above, but with a detail I had wrong:
I described C as a *fixed* exclusion, the way FaceFusion's default does it. What the user
actually uses is a *manual four-way crop*. That is strictly better for us because:

- it needs no lip contour, no BiSeNet and no extra detection time — the exact thing we were
  about to spend on `CONTOUR_MODE_ALL`;
- it is predictable and inspectable while scrubbing, which a mouth segmentation is not;
- the user already knows how to drive it, because it is the same control they use now.

**So C is implemented, as `V2MaskCrop` + four sliders.** A, the taper, is also in. B (lip
contour) and D (BiSeNet) stay on the shelf: they are the answer to "the mouth looks wrong
automatically", and this is the answer to "let me just not render it", and the user asked for
the second.

### Honest limits of the crop, recorded so nobody oversells it
- It is a **fixed box in the aligned-crop frame**. Because the alignment tracks the target's
  eyes and mouth, the box moves with the head, which is what we want — but it cannot follow a
  mouth that opens and closes. A closed mouth gets a clean cut; an open mouth can end up with
  the lips trimmed or with a static patch of the target mouth.
- It cuts the *source* contribution, so whatever was behind the target's chin is not revealed
  — the original pixels are restored, exactly like FaceFusion's box.
- The feather is 13 px at 224. Narrower (7 px) read as a hard line in test; that measurement
  is the reason for the number.

### Numbers worth keeping
- Slider range 0-45% per side; combinations below 15% retained area are rejected with a
  message rather than rendering an empty face.
- The crop multiplies on **last**, after the model mask and after mouth preservation, so it
  can trim either. Cost: one multiply over 50,176 floats per frame, no reductions.

---

# Answers to the follow-up questions (2026-11-22)

## 1. "Optical Flow 5pt" — what it is
Nothing to do with smoothing or blur. It is a **tracking** shortcut from
`VideoSwapEngine` → `NativeEngine.nativeTrackKps5OpticalFlow` (Lucas–Kanade).

Normally each frame runs detection to find the face. With optical flow on, the engine takes
last frame's five landmark points and estimates where they moved to, which is much cheaper
than a full detection. What it buys: speed. What it costs: it *assumes* the motion continues,
so it cannot notice that the face left the frame, turned away, or was covered — it will drift
or hold onto a position for a few frames. That is why the default is off and the single-face
mode turns it off.

It is **not** the smoothing you are asking for. Neither is it temporal smoothing of the output.

## 2. Smoothing during the side-by-side preview — what would actually be done
The honest statement first: **this is not implemented, and it is not a small job.**

The preview today is a JPEG thumbnail (`V2LivePreview`, 320 px longest side, at most one
capture every 1 s) pushed to Flutter and shown with `MemoryImage`. So it is already a
slideshow, not a video. "Smoothing" it means making it look continuous, and there are three
different things that could mean:

| meaning | mechanism | cost | what it cannot fix |
|---|---|---|---|
| smooth the *display* | exponentially interpolate picture position between snapshots | free | the low rate itself |
| optical flow, *display side* | estimate motion between two preview frames, warp the older one forward | real CPU/GPU per preview frame, on top of the render | occlusion, new areas entering frame |
| optical flow, *render side* | per-frame motion estimation to stabilise landmarks and texture | adds a stage to every frame, and `V2VideoJob` already spends 57 s of 122 s on detection | still not a fix for wrong identity or a bad mask |

My recommendation, if we do it: **display-side only, and only in the preview.** Interpolate
the position, cross-fade between neighbours, and never let it touch the rendered output — a
preview that lies about the output is worse than a preview that stutters. Building the render
side one means a new stage with its own timings, and it competes with the face-edge and mouth
work for the same 2 GB test phone.

## 3. NPU / NNAPI — WITHDRAWN, do not implement
**I checked the codebase after writing this and the section below is wrong.** Two facts that
were already in the project contradict it:
- `AppSettings.kt`: `// "auto" | "xnnpack" | "neon" (NNAPI removed)` — NNAPI was deliberately
  removed, and line 189 has a **migration that rewrites a saved `nnapi` to `auto`** for
  existing users.
- The user reports **XNNPACK itself crashed and made the app very laggy** on this phone.

So the answer to "can we force NPU" is: it was tried, it is gone, and re-adding a provider is
not on the table. V2 stays on plain CPU sessions. The analysis below is kept only as a
description of why accelerators are hard, not as a plan. See `PERFORMANCE_RESEARCH.md` for the
full withdrawal.

### (withdrawn) original text
Facts about our build:
- Both engines already run ONNX Runtime **1.32.0** (`onnxruntime-android`, the CPU/XNNPACK
  AAR). XNNPACK + ARM64 NEON, 1-8 threads, in both `NeuralFaceEngine` and `V2TensorRuntime`.
- The NPU is reachable in two ways. NNAPI is a *provider*: both Android AARs contain it, so
  `opts.addNnapi()` can be tried with no new dependency. QNN (Hexagon NPU) and vendor delegates
  need a **different AAR**.
- The catch that matters: NNAPI support is model-*and*-device specific. Ops the accelerator
  cannot run fall back to the CPU **per node**, and the round trips between accelerator and CPU
  can make a model *slower* than plain XNNPACK. Our three V2 models are 209 MB identity,
  83 MB predictor and a 367 KB dynamic swap — the big fixed-shape graphs are exactly where
  NNAPI partitioning goes wrong.

So: worth a **guarded experiment**, never a silent default. Concretely: try NNAPI, warm up,
time N frames, compare against XNNPACK on the same frames, and keep whichever wins — with the
choice printed in the render report. A first-run benchmark screen is the cheapest way to find
out whether this phone's NPU helps at all before spending a build on it.

## 4. Why results "look better" in the small player and worse in another app
Two real causes, both of which we can act on:
- **Scale hides seams.** A soft edge, a slight colour mismatch and a small mouth error are all
  sub-pixel-ish at 220 px tall, and obvious at full screen. The player being small was doing
  quality control for us. This is an argument for the new full-screen player, not against it.
- **Different player, different colour handling.** Our in-app player is an Android
  `VideoView`; another app may apply a different colour space or tone-mapping path, and any
  banding or brightness mismatch in the output shows up there. Comparing the same file in both
  is a legitimate diagnostic: if it looks worse *only* outside the app, suspect colour profile
  and encoder settings, not the swap.

## 5. V2 settings tab — does it use anything new?
No new model, and the UI now says so. V2 has its own three-model set (`v2_models/identity.onnx`
209 MB, `predictor.onnx` 83 MB, `dynamic_swap.onnx` 367 KB, all hashed and version-pinned in
`V2ModelManager`). The settings sheet only changes *how those are driven*: detection mode,
detector input size, thread count, occlusion model from Models Hub, landmark smoothing and
recovery, lock/reacquire. Build 83 adds the mask crop, which is geometry, not a model.

One thing worth adding later: the sheet has no *swap model* choice, because V2's `dynamic_swap`
is a single fixed model. That is a real limitation compared with the Video tab's HiFiFace /
HyperSwap / SimSwap list, and it is the reason V2 likeness and Video-tab likeness can differ.

## CORRECTION — V2's model count and why there is no swapper list (user, 2026-11-22)

I previously wrote that V2's lack of a swap-model choice was "a real limitation" that
"explains why V2 and Video-tab likeness differ". **That was wrong in an important way and is
withdrawn.** The user's account, confirmed against the code:

- V2 is **not** a set of interchangeable ONNX swap models. It is a **weight-prediction**
  architecture. 209 MB `identity` and 83 MB `predictor` look at the source photo **once**, and
  the predictor emits 18 convolution weight tensors (the `PARAMS` in
  `V2TensorRuntime.validateContracts`: `4x4` and `3x3` kernels across 32-512 channels, plus
  `1x1` channel mixes). Those 18 tensors are the swapped face generator, generated per source.
- The only file that touches each frame is `dynamic_swap.onnx`, **376 KB**, fed
  `data 1x3x224x224` plus the 18 tensors, returning an image and a 224x224 mask.
- A HiFiFace / HyperSwap / SimSwap checkpoint is a *fixed* set of weights that would have to
  replace that per-source contract. There is nothing in V2 to swap a model *into* — the
  choice would mean a different architecture, not a different file.
- The user also states there are **no other V2 models** than the ones already running. Treat
  the V2 model set as closed.

### What this explains, and what is still unexplained
The architecture makes the speed completely expected: the expensive work happens **once per
source**, and a 376 KB graph runs per frame, so V2 has almost nothing to do at frame time
compared with the Video tab's 256-pixel swapper + optional masker + optional restorer. That
also devalues my earlier "why did 82 get fast?" puzzle — some of the speed is not a regression
or an accident, it is the design.

It does **not** explain why 82 felt faster *than 81*. That still needs the same measurement,
and the colour-match change still should have cost something, not gained.

The "sometimes renders a little off the face" trade is the honest cost of the same design: the
per-source predictor can produce a generator that is slightly wrong for a target with a very
different pose, lighting or expression, and no second model exists to fall back to.

### Consequence for the settings sheet
It stays a *driving* panel, not a model picker, and now says so. Do not add a swapper dropdown
to V2 — there is nothing to list. If likeness is the complaint, the levers are mask crop,
colour match, the taper, and landmark/tracking behaviour, not a model choice.
