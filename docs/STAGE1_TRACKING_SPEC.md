# Stage 1 — Tracking hold and honest counting

**No APK. No layout changes. Code + tests only.**
Scope is fixes 1–4 from the investigation. Colour matching (fix 5) is Stage 2 and is not touched here.

Owner decisions locked: rename `framesWithFace` → `framesProcessed` · hold 300 / 120 ms ·
**the render is never stopped by the engine.**

---

## The problem being fixed

All three symptoms the owner sees come from one chain:

```
fast pan / motion
   -> detector read rejected or missing
   -> V2FaceTracker returns null            (maxMissing = 8 frames)
   -> V2VideoFrames encodes the ORIGINAL frame
   -> and the same catch block closes the pipeline permanently
```

Meanwhile the count that is meant to expose this is wrong:

```
frameCount++                     // every frame
if (frame.swapped) swapped++     // swapped = changedPixels(...) > 0, i.e. ONE pixel
"framesWithFace" to frameCount   // a lie: it is not frames-with-a-face
```

and the Dart report panel reads four keys (`unchanged_NO_FACE`, `unchanged_COMPOSITE_EMPTY`,
`unchanged_COMPOSITE_UNCHANGED`, `unchanged_UNKNOWN`) that **exist nowhere in native code**.

---

## S1.1 — Hold time becomes adaptive and time-based

### Today
`V2FaceTracker(maxMissing: Int = 8)`. Eight frames is 0.27 s at 30 fps and 0.13 s at 60 fps.
The hold is therefore different on every clip, and nobody chose those numbers.

### Change
Replace the frame budget with a **time budget**, decided per attempt:

| Situation | Signal | Hold |
|---|---|---|
| Face **was seen**, read rejected (ambiguous, implausible geometry) | `candidates.isNotEmpty()` | **300 ms** |
| **Nothing** matched (face may have left frame) | `candidates.isEmpty()` | **120 ms** |

```kotlin
internal class V2FaceTracker(
    private val holdSeenMs: Long = 300,
    private val holdGoneMs: Long = 120,
    private val startUs: Long = 0L,          // explicit, tests need it
    private val clock: () -> Long = { System.nanoTime() / 1000 },
    val allowReacquire: Boolean = false,
)
```

`startUs` is a constructor argument rather than something the tracker learns from its
first frame. Reason: an existing test calls `select()` twice with no time in between,
so a tracker that only starts its clock on the first frame would never expire and that
test would encode today's bug as correct behaviour. Explicit is testable.

### The one diagnostic that decides the design
Add `seenSinceLastMiss: Boolean`. When a candidate existed but was rejected
(`rejects > misses`), movement alone proves the face is there. **Motion prediction stays
valid through that whole hold.** When nothing matched (`misses > rejects`), the face may
have left — prediction stops growing immediately, but the held pose is still used.

Without this the fix holds the pose but projects it forward with a velocity learned
before the miss, which is how you ghost a face onto the background.

---

## S1.2 — A held frame must move, and must not freeze the mask

`HELD` returns the **previous landmarks, projected along the current velocity decayed
by elapsed time**, not the literal previous pose. `V2LandmarkSmoother` additionally gets a
**decay instead of a reset** on discontinuity:

```kotlin
// today: reset()  -> full state loss -> landmark pop -> mask edge jump
// now:   filtered[i] = 0.5f * filtered[i] + 0.5f * raw[i]   and keep previousTimeUs
```

This is the fix for (c): the mask edge followed the pop.

**Guard:** if a discontinuity repeats for more than 4 consecutive frames, reset anyway.
A persistently discontinuous read is a different face or a broken detection, and
decaying toward it would morph one face into another.

---

## S1.3 — A bad frame stops being fatal, and the render NEVER stops

`V2VideoFrames.process()` currently does:

```kotlin
} catch (t: Throwable) {
    val shouldClosePipeline = !closed
    closed = true          // every later frame fails check(!closed)
    ...
    throw t
}
```

### New rule

A per-frame rendering failure (bad landmarks, composite threw, oversized or non-opaque
frame) is **recorded as `unchanged_UNKNOWN` and the next frame processes normally.**

The pipeline is **not** torn down. `closed` is not set. Nothing throws.

### What still stops, and why that is not "stopping the render"

| Condition | Behaviour | Why |
|---|---|---|
| `CancellationException` | stops | the owner pressed Cancel — that path already exists |
| `isSourceCurrent()` false | stops | the source photo changed mid-render; output would be mixed identity |
| Pipeline object itself destroyed / `closed` already true | stops | nothing left to render with; every frame would fail identically |
| **A frame fails** | **continues** | owner decision: never stop |

### The honesty problem this creates, and how it is solved without stopping

If the pipeline is genuinely broken, the render now finishes and *looks* successful while
part of it was never swapped. That must not happen silently.

So instead of aborting, the render **labels itself**:

- `degradedFrames` counts every `UNKNOWN`.
- The report and the Status panel carry one line:
  **"N frames could not be processed — this render is incomplete."**
- If `degradedFrames > 0`, the result is flagged `degraded = true`, and the summary cannot
  claim a clean swap.
- `onProgress` reports the running `degradedFrames`, so the number climbs on screen during
  the render instead of appearing at the end.

**The render always runs to completion. The failure is always visible.** That is the
replacement for aborting — the owner keeps their footage, and a broken pipeline still
cannot hide.

---

## S1.4 — The count tells the truth

`V2VideoFrame` gains a reason:

```kotlin
enum class UnchangedReason { NONE, NO_FACE, COMPOSITE_EMPTY, COMPOSITE_UNCHANGED, UNKNOWN }

val swapped: Boolean get() = unchangedReason == UnchangedReason.NONE
```

Emitted keys, matching exactly what the Dart panel already expects:

| Key | Meaning |
|---|---|
| `unchanged_NO_FACE` | nothing detected, hold expired |
| `unchanged_COMPOSITE_EMPTY` | pipeline ran, mask covered nothing |
| `unchanged_COMPOSITE_UNCHANGED` | blended, but under the coverage floor |
| `unchanged_UNKNOWN` | per-frame failure (S1.3), reason lost |

`framesWithFace` **is renamed** to `framesProcessed` (confirmed). `framesSwapped` keeps its
name because it now means what it says. `V2RenderReport` line 57's
`"Frames unchanged" to (frames - swapped)` stays correct once both numbers are honest.

**Delete** the dead `val swapped = points != null` at `V2VideoFrames.kt:151`.

---

## S1.5 — "Swapped" means visible change

`changedPixels(before, after) > 0` counts **one pixel** as a swap. Replace with coverage:

```kotlin
val coverage = changedPixels(pixels, rendered).toDouble() / pixels.size
val changed = points != null && coverage >= MIN_SWAP_COVERAGE   // 0.0005 = 0.05% of frame
```

0.05% of a 720x1280 frame is ~460 pixels — far below any real swap, far above
compression noise that slips through a strict inequality.

New counters `heldFrames` and `degradedFrames` appear in the report, so the owner can see
the hold and the damage working rather than being asked to trust them.

---

## What this does not fix

- **The mask seam.** That is colour matching (Stage 2).
- **Occlusion.** A hand crossing the face still wins, because the tracker is geometry-only.

---

## Files touched

| File | Change |
|---|---|
| `V2FaceTracker.kt` | time budgets, `seenSinceLastMiss`, timed `select(candidates, nowUs)` |
| `V2VideoJob.kt` | pass frame PTS as the clock, `HELD` path, new counters, `degraded` flag |
| `V2VideoFrames.kt` | reason enum, non-fatal per-frame failure, coverage test, dead `swapped` removed |
| `V2LandmarkSmoother.kt` | decay instead of reset, 4-frame reset guard |
| `V2RenderReport.kt` | `framesProcessed` rename, degraded line |
| Tests | see below |

`select()` has **32 call sites** across main and test. The timed signature keeps the old
one as an overload so tests that do not care about time compile unchanged.

---

## Tests to add or update

1. `V2FaceTrackerHoldTest` — 300 ms hold after a rejected read; 120 ms after nothing seen;
   expiry encodes the original frame exactly once at the boundary.
2. `V2LandmarkSmootherDecayTest` — discontinuity decays rather than resets; 4 consecutive
   discontinuities do reset; a single one does not lose the pose.
3. `V2VideoFramesReasonTest` — the four reasons are produced by their four conditions.
4. `V2VideoFramesFailureTest` — **20 consecutive per-frame throws, then a good frame: all 20
   are `UNKNOWN`, the good frame swaps, the processor is still open, nothing threw.**
5. `V2SwapCoverageTest` — one-pixel change is *not* a swap; a real swap is.
6. `V2VideoJobCountTest` — `framesProcessed` equals frames processed; the four
   `unchanged_*` keys sum with `framesSwapped` to `framesProcessed`; `degraded` is true when
   `degradedFrames > 0`.

**Every existing tracker test must still pass unchanged.** If one fails, the hold time is
wrong, not the test.

---

## Not doing

- No APK.
- No layout work, no section bar, no colour matching.
- No apology-and-rebuild loop: I run the tests here, and if they fail you get the failing
  test output, not a new build.
