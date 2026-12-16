# TurboSwap idea notebook

**Status:** Brainstorm only. Nothing here is approved for implementation or building. Preserve the current working APK and source checkpoint before any experiment. Measure against the existing engine and keep quality, audio sync, cancellation and security intact.

## 1. Warm pit stop — shorter wait before the first frame

When Android's photo/video picker briefly takes focus, investigate whether the app can safely retain the already-loaded sessions needed for the next render, instead of unloading and reopening them. Still release them when memory is low or the app is genuinely left idle.

- **Possible benefit:** Quicker start after picking media.
- **Important limit:** This targets startup time, not necessarily sustained frames per second. We first need to verify that picker-related session unloading is happening on the phone.
- **Risks:** Higher RAM use; lifecycle and low-memory edge cases. Needs a straightforward fallback to existing behavior.
- **Risk level:** Low to medium, after measurement.

## 2. Paint only the affected area — less work per frame

Investigate whether parts of blending or full-frame bitmap copying can be limited to the face region plus a generous feathering margin, while leaving the model and output resolution unchanged. Our engine already has GPU patch reuse and some ROI handling; this is a review of remaining work, not a claim that nothing is optimized.

- **Possible benefit:** Less pixel work, especially when the face is small in a large frame.
- **Important limit:** If model inference dominates, the speedup could be minor.
- **Risks:** Seams, clipped masks, flicker and incorrect output with multiple faces. Requires pixel/visual comparisons across motion and occlusion before it can replace existing behavior.
- **Risk level:** Medium; use an isolated experiment and retain the original path.

## 3. Solve the v0.16 versus v0.17 mystery

Compare the same clip, models and settings on the same phone, separating the wait before the first frame from warmed-up frame processing. Investigate the v0.17 changes to lazy session loading, execution-provider choice and CPU affinity only where measurements point to them.

- **Possible benefit:** Find an actual regression instead of guessing at one.
- **Risks:** Changing thread/provider or affinity settings without evidence could make heat, battery use, UI smoothness or speed worse. Diagnostics may have a small overhead while enabled; they need not be a permanent app feature.
- **Risk level:** Low for measurement; any follow-up change needs its own review.
- **Safety:** Android may reject a downgrade. Uninstalling can erase app-private data, so back up before testing an older APK.

## 4. Source-angle coach — better input without extra inference

Use face landmarks already obtained during source-image analysis to provide a gentle, optional hint when a side portrait is not detected or looks too frontal. Clearly distinguish a detection warning from proof of identity or quality. Don't prevent the user from proceeding.

- **Possible benefit:** Help users choose useful side-angle pictures without introducing a new model.
- **Risks:** Landmarks may be unreliable at extreme angles; a hint could be wrong. Any extra calculation must be measured, and inference must not be repeated just to display the hint.
- **Risk level:** Low to medium; user-interface idea, not an automatic quality guarantee.

## 5. Protect difficult mouth movement — optional research path

Investigate whether existing landmark and mask information can help keep the original mouth region more naturally during difficult motion or foreground occlusion. No new directional mask sliders and no claim that all objects or expressions can be preserved.

- **Possible benefit:** Reduce visible mouth distortion in some clips.
- **Risks:** May suppress the swapped identity, cause flicker or increase processing time. Cases such as hands, microphones and extreme mouth motion remain difficult.
- **Risk level:** Medium to high. Only consider as an explicitly approved, default-off experiment with the current engine as the untouched fallback.

## 6. Safer long-render recovery — an idea, not a speed claim

Explore whether a long render can recover useful progress after an interruption without asking the phone to run many chunks at once. This is **not** the scrapped image-by-image video mode and would not be expected to reduce total render time.

- **Possible benefit:** Less work lost after interruption.
- **Risks:** Correctly preserving timestamps, audio, encoder state, face tracking, masks and seamless boundaries is complex. Joining segments can create artifacts or sync problems; storage overhead can also be significant.
- **Risk level:** High. Defer unless reliability becomes a priority and the user explicitly approves a design.

## Ground rules

- No NNAPI/QNN reintroduction, model conversion, external PC framework imports or speculative keyframe changes as part of these ideas.
- Do not silently reduce output quality, resolution, frame rate or requested features for speed.
- Treat these as proposals, not measured improvements. Discuss and approve each separately before implementation.
