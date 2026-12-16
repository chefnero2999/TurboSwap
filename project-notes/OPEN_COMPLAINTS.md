# Open complaints — logged, not yet fixed

> **Item 1–4 of this file are scheduled into the next build.** The hard plan — with the confirmed
> cause, the exact change, the tests and the traps — is `project-notes/NEXT_BUILD_PLAN.md`
> (build 121 / 1.1.0.40, five items in one build). This file stays as the record of what he said
> in his own words; that one is the executable plan.


Recorded at the owner's request when build **120 (1.1.0.39)** was locked as the acknowledged
baseline: *"Lock the current build it's good for some extent and note these complaints down for
next."* Nothing below is fixed in 120. Do not treat 120 as complete.

---

## 1. No way to stop the Video-tab preview looping

**His words:** *"Video tab post rendering or partial cancelling or target video loading there's no
such video player buttons to stop the video from continuously playing in loop."*

**Confirmed in code.** In `lib/widgets/side_by_side_viewer.dart` the before pane is:

```dart
InlineVideoPlayer(
  source: videoSource,
  trimStartMs: videoStartMs,
  loop: true,
  autoPlay: true,
  height: double.infinity,
  expandable: false,
  chromeless: true,
)
```

`chromeless: true` removes the transport bar entirely, `loop: true` makes it loop forever, and
`expandable: false` removes the full-screen button. So there is no pause, no stop, no scrub —
the clip just runs.

Two further problems on the same path:

- Once there **is** an output, `_previewCard` sets `onTap: !_running && hasOutput ? _playOutput :
  null`, and `_playOutput()` opens the full-screen/gallery player. So on a finished render a tap
  on the picture *navigates away* instead of pausing anything.
- `InlineVideoPlayer`'s docstring claims the platform view toggles play on tap natively, but with
  the tap handler above overridden and no visible control, that is undiscoverable at best. His
  words are "no such buttons", and he is describing the UI, not the plumbing.

**States this affects:** idle (target video loaded), post-render, and after a partial cancel.

**Where to fix:** `side_by_side_viewer.dart` (it is the widget that forces `chromeless`/`loop`) and
`video_swap_screen.dart` `_previewCard` (the tap wiring). The V2 tab already has a proper
`VideoTransportBar` via `V2VideoPlayer`; the Video tab's idle state should use the same control
rather than a bare looping surface. Do NOT reintroduce zoom/pan (explicitly banned) — this is
transport only.

---

## 2. Blend/mask sliders: the same percentage does not sit at the same place

**His words:** *"in blending and masking stuffs not all sliders are tuned right in sliding stuffs
like 1 thing can at 65% on slider but the just below slider at 65% will be just further or backward
to the above one."*

**Confirmed in code.** `_slider()` in `video_swap_screen.dart` prints `'${(val * 100).round()}%'`
from the **raw value**, but two of the six sliders have a shifted range:

| Slider             | min   | max  | printed at left end |
|--------------------|-------|------|---------------------|
| Anti-Mosaic        | 0.00  | 1.00 | 0%                  |
| Identity Blend     | **0.35** | 1.00 | **35%**            |
| Skin Color Match   | 0.00  | 1.00 | 0%                  |
| 3D Relight Match   | 0.00  | 1.00 | 0%                  |
| Edge Feather       | **0.15** | 1.00 | **15%**            |
| Mask Expand/Shrink | **-0.25** | 0.25 | **-25%**           |

So the number is a value, while the slider *position* is `(val - min) / (max - min)`. Two sliders
showing "65%" sit at different points on the track, and Mask Expand prints a negative percentage
at its left end. That is exactly the mismatch he describes.

**Decision needed before fixing** (pick one, do not do both):

1. **Make the printed number the position on the track** (`(val-min)/(max-min)`) so identical
   percentages sit at identical positions — simple, matches his expectation, but "170% of the
   default" style readings get lost.
2. **Keep the semantic value and show the range** — e.g. label the ends of the two offset sliders,
   or print the real value (0.35 … 1.0) instead of a percentage for those.

Recommendation: option 1 for consistency with the complaint, but only if `_maskExpand`'s negative
range can be shown as a centre-origin slider (which is what it actually is) rather than being
flattened into a 0-100% track.

---

## Standing item, still open from earlier

**The low-opacity look.** Unchanged. Needs `target.png` from the blend dump
(`filesDir/blend_dump/frame_NN/`, export → `Downloads/TurboSwapBlendDump/`) before any code
changes. The decision rule: cast present in `target.png` ⇒ decode/YUV; clean `target.png` with a
cast in `composite.png` ⇒ `V2ColorMatch` or the protection multiply. Do not guess a third time.

Also still unaddressed: **Video-tab warp accumulation**.

---

## 3. V2 cancel does nothing and the button stays greyed out forever

**His words:** *"I forgot to mentioned v2 cancelling is same. Once you try to cancel (pure cancel)
it doesn't cancel and just stay greyed out forever."*

**Confirmed in code — this is a missing call, not a flaky cancel.**

`MainActivity.kt`, the `"cancelVideo"` branch, does this:

```kotlin
val active = v2VideoJob != null
if (active) {
    v2CancelDuringSave = v2VideoProgress["phase"] == "saving"
    v2VideoJob?.cancel()          // coroutine cancel ONLY
    uiScope.launch { repeat(6) { delay(1200); ... job.cancel() } }
}
```

It never calls **`v2StopRequest?.request()`**. That is the cooperative flag every frame loop polls:

- `V2VideoJob.kt:119` — `currentCoroutineContext().ensureActive()` (this one *is* coroutine cancel)
- `V2VideoJob.kt:193` — `if (stop.isRequested() && frameCount >= 2) throw V2StopAtFrame()`

Compare with `"stopAndSaveVideo"` a few lines above, which does it correctly:
`v2StopRequest?.request()`.

Why the difference matters. Coroutine cancellation cannot break out of the codec callbacks:
`MediaCodec.dequeueInputBuffer` / `dequeueOutputBuffer` block for seconds, and the whole render
runs inside `V2VideoDecoder.decode(...)` whose body holds `NonCancellable` resource cleanup. The
comment at line 191 says it outright: *"Controlled stop is deliberately not coroutine cancellation:
the encoder must drain and the muxer must finalize before the partial file is usable."* The
`V2StopRequest` flag exists for exactly this, and pure cancel forgets to set it.

**Observable chain:** `cancelVideo` returns `{requested: true}` immediately → Dart sets
`_cancellingVideo = true` → the button reads "Cancelling…" and is disabled (`onPressed:
_cancellingVideo ? null : ...`) → the render keeps going to the end → `_cancellingVideo` is only
cleared when `await _channel.invokeMapMethod('renderVideo')` returns (in `_renderVideo`'s `finally`).
So the button is greyed out for the remainder of a full render, which on a 14.5 s clip at ~1.2 s per
frame is minutes. That is the "forever".

**Fix:** add `v2StopRequest?.request()` to the `cancelVideo` branch alongside `cancel()`, and keep
`cancel()` as a secondary nudge rather than the primary mechanism. `stopAndSaveVideo` shows the
intended shape. Note both paths go through the same `V2StopAtFrame` → `partial = true` behaviour, so
distinguishing "cancel" from "stop and save part" has to happen where the final result is built,
not in the stop mechanism.

---

## 4. Background / screen-off behaviour (question, answered — 120 baseline)

Asked: does the app keep rendering if you go to the launcher or turn the screen off, and is there
any performance gain from doing so? Answered from the code, not from folklore.

**What exists in build 120**

- **Video tab (old engine):** `VideoSwapEngine` starts a real foreground service —
  `SwapForegroundService.start(appCtx, ...)` (VideoSwapEngine.kt:773) with
  `android:foregroundServiceType="dataSync"`, plus `FOREGROUND_SERVICE` and
  `FOREGROUND_SERVICE_DATA_SYNC` permissions, and posts progress via `updateProgress` every 15
  frames. A foreground service is what keeps a process alive and out of Android's freezer, so the
  Video tab render is **designed** to survive leaving the app and the screen going off.
- **V2 tab:** `V2RenderNotification` is explicitly *"Best-effort progress notification only. The
  activity still owns the V2 job."* It is a plain `NotificationManager.notify()` — **not** a
  foreground service. The job runs on `MainActivity`'s `uiScope`
  (`CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)`), which is process-scoped and is
  **not cancelled in onDestroy** — but that is an accident of how it was written, not a guarantee:
  it depends on Android not killing or freezing the process for a background app with no
  foreground service. The notification text itself says "keep the app open".
- **No wake lock anywhere.** `grep` for `WAKE_LOCK` / `PARTIAL_WAKE_LOCK` returns nothing, and
  there is no `FLAG_KEEP_SCREEN_ON` on the window. Nothing keeps the CPU awake or the screen on.

**Consequences**

- Screen off ⇒ CPU goes into deep sleep. With no partial wake lock, **work stops between frames**;
  the render is not lost but stalls until the device wakes, so a 10-minute render becomes much
  longer in wall clock. Leaving the app is friendlier than turning the screen off.
- The Video tab is protected by its foreground service; **V2 is the fragile one** — and V2 is the
  tab he uses most. Making V2 start a foreground service (reusing `SwapForegroundService` or giving
  `V2RenderNotification` a foreground component) is the fix, and it also removes the "keep the app
  open" caveat.

**Performance answer: no gain, and it is the wrong lever.** There is no thermal or clock mechanism
in Android that makes a backgrounded app run the engine faster; the opposite is usual (big-core
affinity prefers the foreground, and background jobs are rate-limited). The 57%-unattributed time
in the V2 report is a *measurement* gap, not a scheduling one — it lives in the per-frame path
(decode, detection, pixel conversion), and hiding the UI does not touch it. Any battery-saver or
"HarmonyOS-style" background tuning is likewise irrelevant to the per-frame cost.

**Steal-from-what-exists note:** `SwapForegroundService` already implements start / updateProgress
/ stop, so extending it to V2 is a wiring job, not new machinery.
