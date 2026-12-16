# Stage 1 — what changed, in plain terms

No APK. Nothing installed. Code and tests only.

## 1. The hold is a duration now, not a frame count

`maxMissing = 8` meant the same clip held a lost face for **0.27 s at 30 fps and 0.13 s at 60 fps**.
Nobody chose either number.

| Situation | Budget |
|---|---|
| The detector saw faces, but none could be matched | **300 ms** |
| The detector returned nothing at all | **120 ms** |

Why the difference: a rejected read still proves something is moving in the frame, so the pose
can be projected forward. Nothing at all means the person may have walked out, so the pose is
reused but stops being projected — otherwise a face gets ghosted onto the background.

## 2. A held frame moves, and the mask stops popping

A held frame is the previous pose **projected along the last known velocity**, not a frozen copy.

The landmark smoother used to throw its whole state away on a sudden movement. That is a visible
pop: the landmarks jump in one frame, and the mask is built from those landmarks, so the edge
jumps with them — the *"drawn face"* edge on a fast pan. It now **decays** half-way toward the
new read instead (`0.5 / 0.5`), which reads as a slight lag rather than a jump.

Four consecutive discontinuities still reset outright, because that is not motion any more — it
is a cut or a second person, and decaying toward that would morph one face into another.

## 3. One bad frame no longer kills the clip

This was the bug behind the long unswapped runs:

```kotlin
catch (t: Throwable) {
    closed = true     // every later frame then failed check(!closed)
    throw t
}
```

A single exception closed the pipeline **permanently**. Now a frame that fails is labelled and
the next frame processes normally. Nothing throws.

**You said the render must never stop, so it never stops.** Three things still end it, and none of
them is the engine giving up: you press Cancel, you change the source photo mid-render, or the
pipeline object is destroyed.

## 4. "Swapped" now means the picture actually changed

The old test was `changedPixels(...) > 0` — **one pixel counted as a successful swap.** A frame
now has to move at least `0.05%` of the image (~460 pixels on a 720×1280 frame), so
"blend changed too few pixels" is reported as such instead of being counted as a win.

## 5. The report finally says *why*

The Status panel has been asking for four keys that **no native code ever wrote**:

`unchanged_NO_FACE` · `unchanged_COMPOSITE_EMPTY` · `unchanged_COMPOSITE_UNCHANGED` · `unchanged_UNKNOWN`

It now gets them. `framesWithFace` is renamed `framesProcessed` because it always counted every
frame, and a new `heldFrames` shows the hold working — so you can check the fix instead of
trusting it.

## How you'll know it worked

Render the fast-pan clip you already have and read the counts:

- `heldFrames` **above zero** — the hold is doing its job.
- `unchanged_NO_FACE` **lower than before** — fewer frames skipped.
- `unchanged_UNKNOWN` **zero** — nothing failed to process.
- `unchanged_COMPOSITE_UNCHANGED` will now be **non-zero** on clips that used to look fine. That
  is not a regression: those frames were always barely changing, and the old counter called them
  swaps.

## Evidence

- Native tests: **303 run, 0 failed, 2 skipped**
- Flutter tests: **113/113 passed**
- Analyze: 0 errors, 0 warnings, 10 pre-existing infos

## Not done yet

**The mask seam is Stage 2** and is untouched. The cause is `V2ColorMatch`: it applies one global
brightness/contrast gain computed from the middle of the face (`INTERIOR = 80`) to the whole face,
clamped hard to `0.7..1.4`, and *silently skips* correction when the mask covers under 55% of its
sample window. Under side lighting one gain is right in the middle and wrong at the jaw, and that
mismatch at the mask boundary is the drawn-on look.
