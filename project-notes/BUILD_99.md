# Build 99 — 1.1.0.18 — compiled only, NO APK

Nothing packaged, nothing uploaded. Say "Go ahead" for the APK.

## The b98 node trace, read back

The user's trace on build 98 settled two things:

| Tier | Nodes | Reading |
|---|---|---|
| neon | 370, all CPU, 2434 ms | finally traced — the ordering fix worked |
| xnnpack | 368 CPU / **12 nodes XNNPACK**, 2 ms | partitioned 1.6% of nodes |
| nnapi | 370, all CPU, 2437 ms | NNAPI still runs nothing |

Tier 1 producing a trace proves the `enableSessionProfiling` ordering fix. The `(0%)` display
bug is gone: XNNPACK now reads `<1%`.

**`QNN-HTP` did not appear this run.** The earlier INFP-8bit sighting came from the trace that
also had the merge/tagging defect, and I had raised HTP-leaking-into-every-tier as a suspicion.
It did not recur, so that suspicion is downgraded, not disproved. Not claiming either way.

## Video tab min/avg/max — the actual bug

`avg` came from the engine as `elapsedMs / processedFrames`. `min`/`max` were accumulated in
`video_swap_screen.dart` from each event's `lastFrameMs`. Different populations, different
moments, no ordering guarantee — so min could exceed avg. Fixed by `lib/models/frame_stats.dart`:
one list of per-frame durations, trimmed extremes (one outlier discarded each end once there
are 8+ samples, raw extremes below that), a median, `avgDisplayed` clamped into the measured
range, and an `isConsistent` invariant with tests. `clocksDisagree` surfaces the case where the
engine figure and the measured mean still differ by more than 10%, instead of hiding it.

## Preview stutter — cause found

`InlineVideoViewFactory` polled `videoView.currentPosition` on `handler.postDelayed(this, 120L)`.
120 ms against a 33 ms frame is every fourth frame, and the timer drifts against the frame
clock, so consecutive samples were 60–180 ms apart. Now `postOnAnimation`, with the old timer
as a fallback only when the surface is not attached. Only the sampling changed; decoding did not.

## Trim, unified

`lib/widgets/trim_bar.dart` used by both tabs. Times on both handles, kept region drawn as a
band, four steppers, "Whole clip" one tap, `TrimBar.clock()` shared. Video tab lost the preset
chips and the unlabelled RangeSlider; V2 lost its two independent sliders.

## Render clock

`lib/widgets/render_clock_bar.dart`, shown before/during/after on both tabs: elapsed, estimate,
remaining, frames, and the finished wall time. V2 measures from the button press (setup
included); Video tab stops on the terminal status. Estimate returns null until 5 frames are
measured — an extrapolation from one frame is a guess in a number's clothing.

## Gates

flutter analyze clean · Dart **77 tests** (8 FrameStats + 11 trim/clock) · `compileDebugKotlin`
OK · `compileFlutterBuildRelease` OK · changelog 6 entries.

**Kotlin unit tests were not re-run this build** (only compiled). The Kotlin changes are the
player sampling and nothing else.

## Open / honest limits

- The frame-paced player has not been watched on a device. It could not be: no emulator here.
- Trimming has still never rendered a frame; in/out on VFR and a non-zero encoder timeline are
  both unverified. Unchanged from build 98.
- The Video tab's "estimate" is derived from `etaSeconds`, whose own accuracy is unmeasured.
- XNNPACK receiving 12 of 368 nodes is a partition, not acceleration. NNAPI receiving none is
  still the open question, and it is not a bug I can fix by reading code.
