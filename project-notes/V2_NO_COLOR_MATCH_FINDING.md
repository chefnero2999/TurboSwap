# The "peel-off mask" had a concrete cause: no colour match at all

Recorded 2026-11-22. Applies to builds up to and including 1.1.0 / build 81.

## What was found
`V2Composite` pastes the swapped face into the target frame with a feathered mask and
nothing else. There is no step anywhere in the V2 path that compares the swapped face's
colour to the face already in the frame:

    grep -i 'lab|colour|color match|histogram|skin' V2Composite.java V2StillJob.kt
    -> only a code comment, no implementation

So the crop arrives carrying the *source photo's* lighting and white balance, and is
blended into a target lit differently. The only thing joining the two is a blur.

That is what a peel-off mask looks like: the edge is soft, the face inside it is the wrong
colour. Widening the feather cannot fix it, and neither can more morph passes — a soft edge
around a mismatched patch still reads as a patch. The defect was the missing colour step,
not the seam width.

## What was changed
- New `V2ColorMatch`: measures the swapped face against the target face on the masked
  overlap (inner 80% of the crop), then applies a per-channel gain that centres the swapped
  face's mean and spread on the target's. Gain only, clamped 0.7..1.4, no offset, so a gain
  of exactly 1 leaves every pixel untouched.
- Declines to act when the measurement cannot be trusted: fewer than 400 sampled pixels, a
  mask covering under 55% of the window (it would otherwise sample hair or background and
  smear that onto the face), or a target with almost no texture (it would flatten the face
  rather than match it).
- Wired into `V2StillPipeline`, which both V2 photo and V2 video use. Default on. Off is
  still reachable via the new `open(...)` overload so the effect can be measured against.
- A failure inside the colour step falls back to the uncorrected frame: polish must never
  cost a frame.
- `V2Composite.N` made package-visible (was private) so the crop size has one definition.

## Tests
`V2ColorMatchTest`, 8 tests: a dark face is gained up; an already-matching face is returned
as the *same array* with gain exactly 1; a flat target is left alone; too few masked pixels
does nothing; a thin crescent mask does nothing; gain stays inside its safety range; output
stays in 0..1; malformed input is rejected.

Several of these failed first, and each failure was mine, not the product's:
- `crop` was computed as `n * 2 * INTERIOR / 100` = 358 on a 224 grid, so the sampling
  window started at a negative index.
- Fixtures whose inner face was smaller than the sampling window.
- An equality check for gain == 1 that floating point could never satisfy.

Full Kotlin suite: 165 tests, 0 failures.

## Not yet true
- No phone has rendered anything with this. Whether it removes the peel-off look is a
  device-and-eyeball question, and the answer may be no.
- It is a per-frame colour transfer, not a relighting solve. A shadow falling across half
  the target face will not be reproduced.
- The face/detection cadence and mouth handling are untouched by this step.

## Still to do, in the order agreed
1. Seam: re-check the feather now that colour matches, and the mouth interior.
2. Speed: stop re-detecting every frame; the last phone report had 57.3 s of 122.2 s in
   detection across 124 frames.
3. ~~Wire the manual protection brush (`V2ManualProtectionMask`) to a UI.~~ **Dropped: scrapped, file deleted.** The code was unreachable and the owner chose not to develop it.
4. The same two fixes on the original Video tab and Studio.
