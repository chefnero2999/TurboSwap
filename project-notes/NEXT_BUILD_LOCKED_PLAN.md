# Next build — locked plan

Everything approved in the brainstorm of 2026-12-05, and the state of each item. This file is
the record so an item cannot quietly disappear between builds.

## Done in build 100

| # | Item | Where |
|---|---|---|
| 1 | **V2 goes import-only.** Downloader deleted, anon.cat URL gone, channel method refuses with IMPORT_ONLY, button removed, copy rewritten, test flipped to assert the button is absent. | `V2ModelManager`, `MainActivity`, `models_hub_screen`, `models_hub_v2_test` |
| 2 | **Full third-party notices.** Every runtime, every model family, upstream project per family, and an explicit statement that a notice is not a permission. | `assets/licenses/THIRD_PARTY_NOTICES.txt` |
| 3 | **Runtime credits in About.** Flutter/Dart, ONNX Runtime, ML Kit, AndroidX, Material, kotlinx.coroutines — each with its actual licence. | `about_screen.dart` |
| 4 | **Synthetic-media disclosure.** EU AI Act Art. 50 / store-policy style statement, plus a consent warning. Tested that it renders, not just exists. | `about_screen.dart` |
| 5 | **Free-space check before the render, sized to the job.** Replaces a flat 110 MB floor that could not tell a short clip from a long one. | `VideoSwapEngine.estimateOutputBytes` |
| 6 | **Run summary on V2.** "Most of the time went to: …" ranked from the timings, so the answer to "what should I change" is on screen. | `v2_swap_screen._stageSplitLine` |

## Locked, not started — in the order I would do them

### A. Pixel conversion (8.2 s of a 47 s render)
The largest remaining block with no quality trade-off. `V2Yuv420.convert` is a scalar loop
that **reuses chroma rows across two luma rows** (`lastChromaRow`), so it cannot simply be
split across threads — parallelising means decomposing that dependency first. Two viable
routes: (a) process N luma rows per iteration with the chroma row loaded once per pair, then
split the frame into horizontal bands, one per core; (b) move to `RenderScript`-free NEON
intrinsics in the existing native library. (a) is Dart-adjacent and testable; (b) is faster and
riskier. Requires a reference-image equality test before anything else: the output must be
bit-identical, and that is the acceptance criterion.

### B. Mask-edge temporal smoothing
Average the mask **edge band only** across two frames. Interior untouched. Targets the flicker
`preserve model mask gaps` causes. Risk: latency on fast motion — needs a motion check or it
smears on head turns.

### C. Per-frame colour match
If skin match is computed once at setup, lighting changes mid-clip do not track. Establish
whether it is per-frame today before changing anything.

### D. "Render from here" + remembered trim window
Set the playhead, render forward N seconds. Trim window remembered per video URI. Both ride on
the trim machinery already shipped.

### E. Detection every other frame
Cuts ~7 s of the 13.9 s detection block. **Same family as the change that made V2 drop faces.**
Only acceptable with the ambiguity counter proving no faces are skipped, and a before/after
report on the same clip.

### F. Batch queue
Queue several clips, walk away. Currently one job at a time.

### G. Crash-safe renders
Write frames to a temp file and resume after a background kill. Real work; pays off on a phone
that also receives calls.

## Deliberately not in the plan

- New models (model set is closed).
- Further accelerator tuning (trace showed the accelerator does nothing on the test device;
  more inference from timings is guessing).
- Beauty filters, or anything not about swapping faces.

## Standing risk to record plainly

Model weights carry unverified redistribution rights. Notices and credits are now complete,
which addresses attribution. **Attribution is not permission.** Publishing still requires
either provable rights per weight or a distribution model that never ships weights — which is
what the import-only change moves toward.
