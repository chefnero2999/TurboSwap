# TurboSwap V2 — complete ideas, implementation and performance dump

**Snapshot:** current source / debug build **0.18.8+33**, with later phone feedback. This is a working document, not a claim that every idea is implemented. **No new APK is created by this document.**

## Reading the status labels

- **IN BUILD:** code is included in v0.18.8+33. This does not automatically mean proven on every device.
- **PARTIAL:** present but restricted, experimental, or not sufficient for the requested feature.
- **PROPOSED:** idea / possible implementation, not yet integrated or validated.
- **OPEN:** known limitation or unanswered question.
- **MEASURED:** specific test result only; not a guarantee of speed or visual quality.

Older planning notes in this workspace sometimes describe earlier versions or list ambitions as if settled. This document uses the current V2 source and the latest phone feedback as the baseline. The old `ROADMAP.md`, `project-notes/v0.13.0_FEATURE_CHECKLIST.md`, and legacy feature lists are historical plans, **not a reliable checklist of V2 features that work today**.

---

# 1. What we are trying to build

A private, predominantly offline V2 creative workspace that:

1. Shows a usable video preview first, with one target video, and lets the user choose multiple photos of the **same source person**.
2. Maintains a lean interface rather than making the user scroll through a wall of controls.
3. Produces a believable face that retains identity, natural expression and a well-integrated edge; handles lips, teeth, open-mouth motion, glasses, hair, hands and other foreground items as reliably as practical.
4. Tracks the intended person across the video, including temporary exits, occlusion, crossings and shot changes, without silently switching the swap to somebody else.
5. Runs faster, with honest, useful progress and no hidden reduction of output resolution, quality or processed frames.
6. Allows real background rendering with a foreground-service notification, robust cancellation and clear recovery behavior.
7. Saves the finished V2 video to the app's private gallery first; exporting to the phone gallery remains an explicit action.
8. Keeps the existing engine and installed models separate. Runs a locally selected video without requiring user media to be uploaded.
9. Later, after face quality, speed and stability improve: selectable people and editable body/clothing/hand regions, then carefully evaluated offline outfit and other consensual adult creative-editing tools.

**Important:** V2 is an alternative experimental engine, not automatically better than the existing Video tab. Neither frame counts nor a model name proves quality. User media need not be shared for development; synthetic/consented public fixtures plus optional local phone testing can be used.

---

# 2. Latest phone evidence: what the numbers actually say

## A. Latest 0.18.8 render with lost face lock

- 301 processed; **32 swapped and 269 unchanged**; 64.8 seconds; displayed 4.64 processed frames/second.
- Detection 50.2 s; processing 4.2 s; encoding 1.8 s; setup 2.1 s; decode/other 5.9 s, of which conversion 4.6 s.
- Inside processing: alignment 0.4 s, model 0.9 s, blend 1.2 s.
- Face lock was lost; the rest passed through. The FPS number mostly measures unchanged frames and **is not a fair measure of full-swap speed**.
- Current geometry tracker becomes permanently lost after more than eight consecutive missing/ambiguous matches. It deliberately avoids guessing another person; it does not currently reacquire.
- Source inspection shows detection continues even once the tracker is permanently lost. That is a possible area for avoiding wasted work, but changes must preserve the chosen safety behavior and be measured.

## B. Separate 0.18.8 render

- 260 processed; **233 swapped, 27 unchanged**; 131.9 s; 1.97 processed FPS. App reported saved to App Gallery.
- Detection **64.4 s**; processing **50.7 s**; encoding 2.3 s; setup 2.1 s; decode/other 11.3 s; finish/audio 0.1 s.
- Within processing: alignment 3.2 s, model inference 6.6 s, blending **34.3 s**. Conversion 9.6 s is inside decode/other.
- This makes **detection and blending the strongest measured optimization candidates for this run**. Approximate averages are 248 ms detection per processed frame and 147 ms blend per swapped frame. These averages are not independent guarantees and can vary with face size and scene.
- User clarified they used **four model CPU threads**. Those control ONNX Runtime intra-op threads; they do not directly configure the ML Kit detector or Java compositor.
- User says the face and mouth sometimes look good and sometimes like a mask / distorted. The metric screens cannot establish the visual cause. Video preview actually plays; black appearing in screenshots was not evidence of broken playback.

## C. Other reported renders

- Earlier same 124-frame clip: 122.2 s and 112.9 s in two individual runs, ~9.3 s / 7.6% difference. Not enough controlled repeats to attribute speedup to a particular change.
- Older 1920×1080, 300-frame video: 1480.6 s and foreground/mouth/flicker complaints. The clips and settings differ, so do not compare its total to the 260-frame video as if it were a benchmark.
- One two-source attempt showed a generic render failure. **Cause unknown.** The 12 MP combined-source cap is one possibility, not a diagnosis. The user does not know source dimensions and cannot share the source photos or video.

**Measurement warning:** Stage times are approximate. Substages such as blend are part of processing, and conversion is part of decode/other; never add them to their parent totals. Same clip, same inputs, same settings, device state and output behavior are needed to compare.

---

# 3. Current V2 pipeline and implementation map

## 3.1 Source photo selection and preparation — IN BUILD / PARTIAL

- `V2SelectionStore.kt`: four named source slots and one separate still-photo target slot. Sources must be portraits of the same consenting person; selection currently uses largest detected face.
- The selector creates a display preview limited to 1600 pixels on the longest side, stores selection metadata and a file digest, and reopens the original at render time. Selection thumbnails are not the full-resolution source used for the render.
- Each image has a **24 MiB encoded-byte limit**. For video, **12,000,000 original source pixels combined** are allowed. For a still render the still target also counts. This is a pixel/memory limit, not a 12 MB file-size cap. A single 4000×3000 image already accounts for all 12 MP; a larger single image can also fail. Video frames have separate limits.
- Original source images are decoded to bitmaps and pixel arrays and, for multi-source, are held together. This is why the conservative cap exists. It does not mean four is a fundamental limit of the underlying single-source model.
- `V2Alignment.java` aligns five landmarks, generates a 112×112 source model input and 224×224 target input. Preview/full-image landmark mapping and EXIF orientation are checked. Degenerate landmarks are rejected.
- Model identity processing is kept separate from the legacy engine. The pretrained V2 models are separately installed, verified by expected size/hash at use, and not shipped as large model weights in the APK. Three tiny synthetic device-check graphs are bundled; they are test fixtures, not trained face-swap weights.

## 3.2 Multi-source identity fusion — IN BUILD / EXPERIMENTAL

- `V2StillPipeline.java`, `V2TensorRuntime.java`: 1–4 same-person photos. For multiple sources, the code computes per-photo identity results, normalizes/averages identity embeddings and averages feature tensors before running the predictor. One photo follows the single-source path.
- The four-source cap is an explicit implementation and validation boundary. It is **not** evidence that the model inherently accepts exactly four photos.
- Fusion is not reference-proven; more images may help or hurt identity or pose. Images of different people must not be advertised as a supported mix. No claim of improved likeness until real-model visual comparisons are done.
- User-selected CPU threads are 1–4; 2 is the normal default. These set ONNX Runtime intra-op threads, not a global detector/compositor speed switch.

## 3.3 Video stages — IN BUILD / PARTIAL

1. `V2VideoDecoder.kt` inspects and decodes one selected local video. `V2Yuv420.kt` converts supported decoded YUV layouts to upright ARGB.
2. `V2VideoDetector.kt` runs ML Kit face detection and five landmarks on every processed frame. Default is accurate mode; an explicit fast-mode experiment may change detection and landmark quality.
3. `V2FaceTracker.kt`, if first-face lock is enabled, follows a face by geometry. Without lock, the largest face can be selected independently on each frame. Neither approach is selected-person identity recognition.
4. `V2VideoFrames.kt`, `V2StillPipeline.java`, `V2TensorRuntime.java`: align target face, run the prepared source-conditioned model, produce a face patch and mask. If no usable face is selected, the original frame is copied.
5. `V2Composite.java`: threshold/morphology/blur on model mask, face-region reverse warp and blend into the original ARGB frame. The region-pruned path still falls back to full-frame work if bounds are unsafe.
6. `V2VideoEncoder.kt`, `V2EncoderSurface.kt`: encode supported video and remux original audio; original timestamps are handled by the existing V2 pipeline. Some codecs, HDR, protected media, dimensions and audio cases can fail.
7. `V2VideoJob.kt` returns a private temporary output; `VaultManager.saveV2VideoWithoutEviction` attempts an App Gallery save. Phone-gallery export is separate.

No promise is made that all frames have a face, all detected faces are the right person, all media/codec/color profiles work, or every device maintains audio sync. Finish and saving are separate phases.

## 3.4 Workspace and previews — IN BUILD / PARTIAL

- `lib/screens/v2_swap_screen.dart`: preview-first compact tab. Source control left; strictly one target-video control right; render button; one progress card; additional controls in settings sheet.
- Source sheet contains four separate slots. Still-photo tools and model settings are tucked away.
- `lib/widgets/v2_video_player.dart` uses native inline players: Before / After / Side by side after a completed output exists, with coordinated seeking and drift correction. Only one track is audible in comparison. Synchronization is **approximate**, not guaranteed frame-accurate.
- User confirmed normal video playback. The current comparison is tied to the temporary current-session output and is not a live processed render preview. It still needs device tests for codec, timestamps, synchronization and lifecycle edge cases.
- During rendering the preview area displays a rendering placeholder, not output frames. Optional live/periodically refreshed render preview is **not implemented**.

## 3.5 Render progress and gallery — IN BUILD / PARTIAL

- Counts processed, swapped and unchanged frames; elapsed time; processed FPS; approximate video-position percentage; aggregate stages and alignment/model/blend timings. Face lock loss is reported.
- Counts are not quality scores. Processed FPS can look high when most frames pass through unchanged. Position percentage is approximate progress through video time, not percentage of frames swapped.
- Video is saved to private App Gallery first. V2's save helper refuses a full gallery rather than silently evicting older items; save failure offers a retry while the temporary result remains available.
- Known risks: a failed gallery index commit may leave an unindexed file; activity destruction may remove the temporary retry output. Private app storage is not automatically encryption or guaranteed secure deletion.
- The explicit V2 still-photo PNG export currently goes to the phone's public gallery, not the private App Gallery. Do not conflate that path with V2 video saving.

## 3.6 Background rendering — PARTIAL, IMPORTANT

- `V2RenderNotification.kt` posts best-effort notifications when permission allows. It is **not** a foreground service for the V2 job.
- The render job and selection store are activity-owned; Flutter screen disposal and Android activity destruction can cancel/lose work. Leaving the UI or Android closing the app is not guaranteed safe.
- The legacy app has a foreground service, but its existence is not evidence V2 owns its work through that service.

---

# 4. Improvements already coded; what they do and do not prove

## 4.1 Row-bulk YUV conversion — IN BUILD

- Reuses chroma rows and bulk-reads rows rather than doing every byte read separately. The arithmetic is intended to be unchanged; synthetic parity covers rotations, layouts, strides, ranges and matrices.
- Host-only synthetic 1080p test: about 43.03 ms old vs 40.82 ms new. Not a phone or end-to-end speed claim. Correctness across real hardware codecs still needs testing.
- Added conversion, codec wait and cleanup timing. These are subsets of decode/other.

## 4.2 Conservative composite ROI — IN BUILD

- Computes a conservative transformed face support rectangle and blends only within it; output starts from a clone of the original. Full-frame fallback handles numerically unsafe cases.
- Synthetic tests compare output pixel-for-pixel with a full-frame reference. Prior host-only benchmark at 960×540 reported ~22.50 vs ~14.63 ms on a small run; not a phone figure.
- Despite that optimization, the latest phone's blending remains large, so more profiling is warranted. ROI bounds, mask/feather support and extreme transforms must remain safe.

## 4.3 Sliding morphology and box blur — IN BUILD

- The mask's binary morphology and blur were changed from repeated window scans to sliding-window calculations. Independent legacy-reference synthetic tests report exact pixels for tested inputs.
- A host C1-only test reported roughly 29.456 ms old vs 12.434 ms optimized in 25 paired runs; this tests only a synthetic host compositor, not a phone video or end-to-end swap. Default output intentionally stays the same, so this alone cannot fix the mask-like face.

## 4.4 Target-only alignment preparation — IN BUILD

- Target video frames no longer generate the source-normalization tensor that they do not need. Synthetic target tensors and transforms matched the original path.
- A host-only test reported 5.910 vs 5.274 ms per full/target-only preparation. No phone speedup has been established.

## 4.5 Optional quality heuristics — IN BUILD / UNPROVEN

- **Preserve model-mask gaps:** preserves gaps already represented by the model mask. It does not detect or recognize hands, objects, hair or microphones; it can introduce holes or flicker.
- **Keep target mouth:** uses a soft geometric region around mouth landmarks to retain part of the original target mouth. It does not supply the source mouth, and can mismatch lips, teeth, expression or motion. It is not semantic mouth segmentation.
- Both are off by default and tested synthetically, not verified fixes on the user's footage. Default output remains the default model/compositing behavior.

---

# 5. Performance ideas — complete menu, with implementation paths and risks

## 5.1 First: trustworthy baseline and metrics — PROPOSED

**Goal:** avoid declaring a faster result when fewer faces were swapped, quality fell or the clip differed.

- Show processed frames, swapped frames, unchanged frames and a clear **swap coverage** percentage together; keep approximate input-time progress distinct.
- Report processed FPS and, separately, average processing time per **swapped** frame. Avoid labeling either as quality. For complete comparison include total wall time and actual number of swaps.
- Preserve nested timing: model/alignment/blend inside processing; conversion inside decode. Add explicit output-save time and optionally first-frame/setup, queue waiting and memory/thermal signals where reliable.
- Compare identical clip, source(s), output resolution, codec, detector mode, thread count, lock state and quality settings; do repeated runs when possible and record warm/cold state and throttling. Do not send media or sensitive metadata to telemetry.
- Device trace or locally collected aggregate profiler data could reveal CPU hotspots, allocations and waits; keep private diagnostics opt-in and export only if the user chooses.

## 5.2 Blending — highest-value candidate from latest run — PROPOSED

1. Break blend time into mask preparation, bounds, sampling/warp, per-channel blending, full-frame clone/clear and temporary allocations.
2. Inspect ROI size and pixels touched per frame; a large face can still make ROI work expensive even when bounds are correct.
3. Replace repeated division, floor/modulo, bounds checks and redundant samples with mathematically equivalent incremental fixed-point coordinates and well-tested interpolation tables; preserve existing quantization and rounding semantics.
4. Precompute static edge masks/kernel values and reuse bounded scratch arrays where ownership and privacy permit. Avoid leaking data across jobs; zero/release on cancellation.
5. Prototype C++/ARM64 NEON SIMD for the hot interpolation/composite loop or an isolated GLES path. Keep the current implementation as a reference/fallback, and compare exact or explicitly bounded per-pixel differences across rotations, ROI edges, quantization and alpha.
6. For GPU approaches account for texture upload/readback, synchronization, precision and driver behavior. A faster shader alone may be slower end-to-end. Preserve output dimensions, feather support, color behavior and original-frame regions.
7. Test face small/large, multiple transforms, extreme crops and rotations, motion, no-face, out-of-bounds coordinates and alpha/masks. Measure real phone totals and visual differences.

**Not yet implemented beyond existing ROI and sliding-window changes.** Do not promise a speedup until the same phone/clip/settings and swapped coverage show one.

## 5.3 Face detection and tracking — PROPOSED

- Profile bitmap creation, ML Kit work, landmark extraction and thread dispatch separately; reuse safe objects/buffers where supported.
- Compare accurate versus explicit fast detector mode on the same permitted fixtures and phone: latency, missed faces, landmark jitter, mouth alignment and target identity. Fast is not automatically equivalent.
- Investigate a conservative face-region search based on tracking, with generous bounds and full-frame fallback when confidence drops. Detector input crop changes what it can see; validate against the full-frame path and multi-person scenes. It must not silently lower rendered output resolution.
- Investigate detector/tracker scheduling and optical flow **only as explicit experiments**: still produce every output frame, measure swapped coverage, handle motion/expression/occlusion/scene cuts, and compare to per-frame detection. Frame/landmark reuse can harm quality or swap the wrong person. No silent skipping of requested swaps or hidden quality downgrade.
- After truly permanent lock loss, stop running a detector only if no reacquisition policy needs it, disclose pass-through, and consider allowing cancel/retry. A future reacquisition mode needs to keep looking; do not disable its detector just to inflate FPS.
- Avoid expensive blocking calls on UI threads; tune thread scheduling after measurement, not by blindly increasing the ONNX setting.

## 5.4 Model inference and preparation — PROPOSED

- Profile actual model inference, source identity extraction, prediction, session creation, input/output tensor copies and setup separately. The latest phone run's model stage was smaller than detection/blending, so optimize according to current evidence.
- Benchmark 1, 2, 3 and 4 intra-op threads on identical runs. More threads can lose to overhead, memory pressure or thermal throttling; never assume 4 is fastest.
- Reuse model sessions and prepared source identity only where source version, lifecycle, memory and privacy are controlled. No stale identity after switching sources or errors.
- Evaluate supported CPU execution providers or hardware acceleration only after checking device compatibility, operator coverage, fallback behavior, precision, power and memory. Do not silently introduce remote inference. Optional providers/conversion/quantization require explicit validation and reversible settings; no claim of equivalent quality without evidence.
- Reduce tensor copies and avoid needless tensor creation where ORT ownership rules allow. Avoid persistent derived identity artifacts unless separately designed/approved.
- Evaluate model size, graph optimization and warm-start separately. Setup acceleration does not imply higher sustained FPS.

## 5.5 Decode, conversion, encoding and memory — PROPOSED

- Revisit row-bulk YUV on Android codec layouts; profile copying, rotation, conversion, buffer access and allocations. Maintain exact range, matrix, crop, stride, orientation and timestamps.
- Consider native/NEON conversion and buffer reuse with bit-exact parity or documented acceptable error, and explicit color tests. No silent output color/range change.
- Evaluate lower-copy Android hardware buffers / Surface/GLES pipelines, but ensure detector and model still receive correct pixels. Be cautious of CPU↔GPU transfers and vendor quirks; preserve timestamps and audio.
- Investigate reuse/pools for frame arrays, bitmaps, masks and scratch buffers; enforce bounded capacity, ownership, synchronization and cleanup on every failure/cancel path.
- Profile encoding, muxer, save and storage independently. Encoder configuration and bitrate are part of output quality—do not lower bitrate/resolution/frame rate silently to create a speed claim.
- Consider a bounded pipeline with overlap of decode, detection, inference, blending and encoding. Preserve original order, timestamps, tracking state and bounded RAM. Aggregated stage durations may overlap and no longer sum to wall time.
- Reduce UI update / notification frequency if it has measurable overhead while keeping final, failure and cancellation updates immediate.

## 5.6 Quality-changing acceleration choices — explicitly optional only

Reduced precision, alternate models, lower detector input size, frame inference reuse, interpolated landmarks, or lower preview resolution can trade quality or detection robustness for speed. Any such mode must say what changes, default to the validated path unless the user opts in, preserve full output settings unless explicitly selected, and be measured for identity, temporal quality, misses and speed. Do not market skipped swaps as a performance win.

---

# 6. Face appearance, mouth, foreground and flicker: everything to investigate

## 6.1 Diagnose the pasted-on / mask look — PROPOSED

**Potential contributors, not diagnoses:** model output detail; source/target pose mismatch; landmark fit; mask threshold and shape; hard edge or overly broad mask; mismatched color, exposure, white balance and lighting; texture/frequency differences; occlusion; or temporal jumps.

Possible implementation experiments:
- Inspect aligned face, original, model patch, raw mask, postprocessed mask and final composite on consented or synthetic fixtures. Diagnostic views should be optional and local.
- Improve landmark/transform stability, affine distortion handling and validation. Evaluate additional landmarks/pose where feasible rather than assuming five points cover mouth shape.
- Experiment with edge feathering, boundary placement and mask morphology while explicitly preserving interior features and model holes when reliable. Never blur the whole face as a substitute for a natural seam.
- Evaluate bounded skin-tone / color-statistic matching over trustworthy skin pixels, and conservative exposure/white-balance matching. Exclude eyes, mouth, hair, glasses and foreground; smoothing across time can reduce flicker but can lag lighting changes.
- Compare multiband / frequency-domain blending or local light matching against the existing alpha composite; budget the extra CPU/GPU time and avoid halos, waxiness and loss of identity. Optional controls can be hidden under settings, not exposed as a wall of sliders.
- Characterize output at different source angles, lighting, skin tones, head pose and face sizes; preserve identity and natural texture. No universal skin classifier or naive face-wide color transfer should be assumed correct.

## 6.2 Mouth and expression — PROPOSED

- Separate problems: wrong alignment, poor generated mouth, lips/teeth mismatches, low resolution, target mouth being painted over, and an object occluding the mouth may need different solutions.
- Evaluate mouth-specific landmarks/segmentation and expression-aware blending or an alternate local model, with explicit temporal tests for speaking, smiling, teeth and open mouths.
- Existing **Keep target mouth** is an optional rough geometry experiment. A more refined target-mouth option could improve motion for some scenes but inherently retains target rather than source identity; it can create seams. It is not a general mouth fix.
- Consider confidence-based fallback/review when the mouth is obscured or landmarks fail, rather than fabricating confidence. No promise that a numeric benchmark alone validates natural speech.

## 6.3 Foreground protection — PROPOSED

- Separate face mask from **foreground occlusion**. The current model mask plus gap option does not recognize arbitrary hands, fingers, glasses, microphones or other objects.
- Evaluate locally runnable face parsing and occlusion-aware segmentation, person/hand models and possibly depth cues. Ordinary semantic segmentation or a face mask does not guarantee correct front/back ordering.
- Combine a foreground protection mask with the swap alpha; allow inspectable overlay and, later, optional manual correction (brush/add/remove, feather and tracking) where useful.
- Test stationary and moving objects, fine edges, face partly covered, glass reflections, shadows and multi-person overlaps; fail safely on low confidence. Different models add latency, memory, licensing and download requirements.
- Existing `V2RegionMasks` is only a bounded connected-component helper given externally supplied confidence/subject/protection masks. It is **not** a segmentation or object-recognition model.

## 6.4 Temporal stability and flicker — PROPOSED

- Investigate landmark, transform, alpha-mask and color-statistic jitter separately. Stabilize with confidence-aware filtering and motion compensation; avoid smearing during fast motion or blurring expressions.
- Handle shot cuts, rapid head turns, partial occlusion, disappearance and re-entry. Reset temporal history where necessary; avoid smoothing across different people or scenes.
- Track frame-to-frame quality and report uncertain spans for review, rather than hiding pass-through frames.
- Evaluate optical flow, cached mask propagation or temporal models only after testing actual visual stability, latency and identity safety. No claim they are already integrated.

---

# 7. Tracking, person choice and safe reacquisition

## Current behavior — IN BUILD / OPEN

- First-face lock is geometric and chooses the first usable largest face. It does not prove identity and can lose/switch; after more than eight consecutive missing/ambiguous matches it remains lost for the job.
- Without lock, largest detected face can change between frames. Both behaviors need clear UI explanations and swap coverage.

## Proposed robust design

1. Let the user select a person from a frame and show which person will be tracked. Keep automatic first-face selection as a clearly named convenience, not a promise.
2. Use explicit track states: uninitialized → locked → temporarily missing/occluded → searching/reacquiring → confirmed or ambiguous/lost. Report affected spans.
3. Combine bounding-box motion, size/pose, landmarks, overlap, temporal continuity and, if appropriate/available, an on-device identity descriptor. Use calibrated confidence and a margin between candidates. Geometry alone is not identity.
4. Require conservative reacquisition confirmation across multiple consistent observations; avoid treating the largest new face as the selected person by default. At scene cuts or crossings, prefer pass-through or ask for correction when identity is uncertain.
5. An **explicitly chosen single-person reacquire mode** might allow less conservative automatic matching when the user knows the video contains only the intended person. Explain switching risks; do not enable it silently for multi-person clips.
6. Offer alternatives for lost tracking: continue unchanged and report, pause for correction, cancel, or restart with another policy. Do not silently call unchanged frames swapped.
7. Synthetic tests for entry/exit, prolonged loss, similar faces, swaps/crossings, occlusion, shot cuts, changing size/rotation, false detection and identity collisions; then consenting real-device tests. No algorithm can guarantee perfect identity selection.

---

# 8. More source photos and removal of the painful combined cap

## Current limits and why they exist

- Four source-photo slots are deliberately hard-coded in the UI, selection store, still/video processor and fusion contracts. It is an engineering/validation cap, not a demonstrated inherent model maximum.
- The **combined 12 MP** original-pixel cap prevents excessive simultaneous full-resolution source allocation. **24 MiB per encoded image** is a separate cap. A thumbnail can look fine even when the original exceeds the render limit.
- The two-photo failure may be the pixel cap or another issue. The current generic error prevents diagnosis.

## Proposed implementation path — not yet done

1. Show each accepted photo's dimensions/pixel contribution and the reason a limit is reached **before rendering**, without revealing paths or requiring the user to know dimensions. Display encoded MiB and megapixels distinctly. Report which stage failed without leaking private media names.
2. Replace simultaneous source image loading with sequential full-resolution decode → verify digest/orientation → align/crop → extract source identity data → release original bitmap/arrays → next source. This can reduce **peak combined full-image RAM**, without intentionally downscaling output or source geometry.
3. Accumulate the same normalized embeddings and feature data in a bounded way. Preserve single-source behavior, ordering/equal weights, numerical accuracy, version checks, cancellation and privacy cleanup. Compare existing and streaming fusion on identical fixtures.
4. Keep sensible **per-image encoded size, pixel, dimension and memory guards**. Streaming does not mean a 100 MP image or enormous encoded file is automatically safe. Large images may require region decoding or an explicit, clearly disclosed alternative; test orientation, precise crops, landmark mapping, color, alpha and edge pixels before relying on it.
5. Only after safe memory bounds and real-device tests, lift or raise the source-count cap. More sources increase setup time and may make identity worse; offer selection/weights later only after testing. Do not promise unlimited photos or better results just from quantity.
6. If an image changes or becomes inaccessible, explain which selection needs to be re-picked; do not silently use an old identity or only the first photo.

---

# 9. Compact workspace, preview and metrics roadmap

## Current desired layout

```text
┌─────────────────────────┐
│  Video preview          │
│  Before / After / Side  │
│  Play + scrub           │
└─────────────────────────┘
┌───────────┐ ┌───────────┐
│ SOURCE    │ │ TARGET    │
│ photos    │ │ one video │
└───────────┘ └───────────┘
[ Settings ]      [ Render ]
Progress: stage, coverage, timing, cancel
```

**IN BUILD:** the core preview-first structure, source/target side by side, single render action and a progress card. Settings are in a sheet. User confirms video playback.

**PROPOSED refinements:**
- Keep the core screen usable on small phones; avoid a full editing feature dump. Reduce duplicate success/status messages if they add clutter.
- Source previews, add/remove/reorder, per-photo status and optional quality hint; strictly one video target. Show unsupported/rejected sources clearly.
- Put only meaningful default controls on the main screen. Model manager, face lock/reacquisition policy, detector mode, threads and experimental quality tweaks stay in settings.
- Distinguish idle, preparing source, detecting, swapping/blending, encoding, finishing, saving, saved, failure and cancelled. Stage labels should reflect actual work, not guessed progress.
- Separate processed and swapped/unchanged counts, coverage and timings. If an ETA is added, label it as an estimate based on observed throughput, handle early/variable-speed frames and omit rather than invent when unreliable.
- Better warnings for lost tracking, long unsupported intervals, low storage, model download and permission failures.

## Before / After / Side by side

- **IN BUILD:** before/after/comparison after current-session output, coordinated seeking and approximate drift correction; comparison audio from one player.
- **OPEN:** two Android players may drift or fail to initialize, can have different start timestamp offsets, and need real-device testing. It is not frame-accurate, durable after activity loss, or live processing.
- **PROPOSED:** measure timestamps and offsets precisely; investigate one shared playback clock or a single compositing renderer and synchronize decoder seeks; mark out-of-sync or unsupported media. Test VFR, clips with non-zero initial PTS, rotation, audio, seeking and repeated switches.

## Live processed preview

- **NOT IMPLEMENTED.** Consider an optional periodically updated preview generated from already-processed output frames using a bounded memory-only buffer at a measured interval. Label it delayed/approximate; do not mistake input playback for output.
- Test overhead, thread/ownership safety, lifecycle, privacy, cancellation and whether preview changes render speed. Keep it optional and make resource costs explicit. Avoid skipping real render frames or lowering final quality to make preview appear smooth.

---

# 10. Real background rendering, lifecycle and recovery

## Needed architecture — PROPOSED

- Move V2 render ownership out of the Activity and Flutter widget into an application-level job controller and a real Android foreground service, following supported Android foreground-service types and current OS restrictions. Use a clearly visible private notification with phase, progress and cancellation.
- Start under valid foreground conditions; handle notification permission separately from whether the service may run. Do not claim the notification alone keeps a job alive.
- Reconnect a new Activity/Flutter view to job state after navigation or recreation. Do not bind the job's lifetime to a screen widget or an outstanding method-channel result.
- Define lifetime of the selected content URI: ensure approved permission is usable by the job/service while running; test revoked permissions and source changes. Avoid persisting sensitive paths/permissions longer than necessary.
- Job state machine: pending → preparing → processing → finishing → saving privately → completed, cancelled or failed. Report meaningful stage errors, and make cancellation safe between blocking model calls and during decode/encode. Do not interrupt a gallery index transaction midway.
- Preserve temp output until save commit succeeds where safe; handle full storage, gallery full, process kill, source access loss, service timeout, app update, reboot and explicit cancellation. Clean orphaned files without deleting valid or recoverable gallery items.
- Test start, home/other apps, activity recreation, lock screen, permission denied, Android service restrictions, low memory, process kill, save failure and notification actions on actual target Android devices.
- A foreground service makes continuation more robust, **not guaranteed** through force-stop, reboot, OS kill or every vendor's battery policy. Any resume/checkpoint feature is a separate problem.

## Crash / interruption recovery — FUTURE, HIGH COMPLEXITY

- Long-render checkpoints or bounded segments may recover work but require correct frame order, timestamps, tracking history, encoder continuity, scene boundaries and audio. Extra storage and joining artifacts are possible.
- This is not a separate image-by-image video mode (previously rejected). Do not assume segmenting makes processing faster. Approve/test a recovery design before implementation.

---

# 11. Errors, reliability, privacy and model handling

## Better errors — PROPOSED

Replace the catch-all 'could not be completed' with privacy-safe stages and actionable causes where reliably known: selected photo unavailable/changed; encoded bytes too large; combined/per-image pixel or memory budget; unsupported transparency; invalid face landmarks; incompatible model; detector failure; decoder/color/rotation; encoder/audio; storage/gallery capacity; cancellation. Avoid showing raw file paths, names, stack traces or personal data. Unknown failures must remain honestly unknown. Keep technical diagnostics opt-in.

## Preserve files and models — REQUIREMENT

- Keep V2 and legacy engine paths separate. Preserve phone-installed models and data when upgrading; do not bundle huge model weights by default.
- Keep existing debug signing key. Never ask the user to uninstall just to update; a downgrade may require uninstall and can erase app-private data, so it requires backup and explicit caution.
- Preserve existing checkpoint archives and the retained v0.17.2/v0.18.0 fallback APKs unless the user explicitly authorizes deletion.
- V2 video is private App Gallery-first; phone gallery export must remain an explicit user action. Avoid implicit eviction of existing items.
- Output failure: distinguish temp output, App Gallery commit and phone-gallery export. No false 'saved' state.

## Privacy and rights — OPEN

- User media do not need to be uploaded for development or diagnostics. User permits only metric screenshots; delete user screenshots from workspace as previously requested. Do not invent screenshots or infer output appearance from timing screens.
- In-memory clearing is best-effort; Java/native runtime buffers, OS caches and flash backups cannot be promised to be securely erased. App-private storage is not the same thing as encryption.
- Existing V2 pretrained model rights/provenance are unresolved. The user previously chose to proceed experimentally, but that is not confirmation of permission or a release license. Review exact model weights, source, dependencies and terms before distribution/release or integrating new models.
- If trying new local models, make download, storage size, permissions, provenance, consent and offline behavior explicit. Do not send private images to a remote model or service.
- Earlier GoFile support accepted a deletion request for an old upload, but deletion was not confirmed. No mailbox or background monitoring is available; a support response would need to be supplied by the user.

---

# 12. Longer-term creative features — proposals, not current V2 capabilities

Priority remains **face quality, tracking and speed first**. Later options:

1. **Selected-person tracking:** select one person and keep them associated across video; review ambiguous segments.
2. **Automatic editable region masks:** detect/preview person, face, hair, skin, garment and hand regions with an appropriate local model; tap, brush, add/remove, expand/shrink and feather. Generic semantic masks may not distinguish overlapping people or every object.
3. **Foreground depth/order:** protect hands, accessories and objects; review boundaries and temporal coherence. This requires more than the existing mask helper.
4. **Outfit editing for still images:** evaluate local garment/reference/inpainting models, quality, size, peak RAM, model and code rights, device compatibility and editable selection. No current implementation.
5. **Video outfit editing:** requires a separate temporal workflow, shot handling, motion, hands, identity and foreground stability; do not assume a still-image model automatically works for video.
6. **Consensual adult creative editing:** offline where feasible, limited to consenting adults and permitted source material. Generated anatomy is synthetic; it is not evidence of a person's hidden appearance. No guarantee of exact identity or realism.
7. **User-friendly later controls:** editable masks, selected-person correction, privacy blur for uninvolved bystanders, short local output preview, optional comparison export, and non-destructive history, only when they solve real needs and do not turn the V2 workspace into a feature dump.

Research candidates recorded in `V2_REGION_AND_OUTFIT_RESEARCH.md` include MediaPipe segmentation / pose, MobileSAM and Mobile-VTON. They are research candidates only: exact artifact rights, operators, mobile deployment, size, speed and quality remain unverified. Mobile-VTON's linked code/checkpoints were reported as CC BY-NC-SA 4.0; confirm current terms and dependencies before use. No such model is integrated into V2 by these notes.

---

# 13. Verification, acceptance and build plan

## A. Automated checks

- Unit tests: memory/pixel boundaries; invalid/changed files; sequential identity fusion parity and cleanup; detector/tracker ambiguity/reacquisition; ROI and mask math; alpha and pixel parity; actual frame timing propagation; cancellation and stale-source rejection.
- Widget tests: compact layout at narrow sizes; correct source/target counts; setting labels and defaults; readiness and errors; progress, cancellation and retry; accessibility and navigation; player coordination with mocked platform views.
- Android instrumentation on real hardware: picker permissions, actual ML Kit and model/provider behavior, preview playback and side-by-side seeking, MediaCodec formats, rotation, color, sync, background service lifecycle, gallery transactions, storage and cancellation. Compiling instrumentation tests is not the same as running them.
- Synthetic/reference fixtures: public/fictional/consented faces, different poses, lighting, motion, mouth states, objects, scene cuts and crowded frames. Inspect visuals as well as numeric results. Test no-face and multi-person safety.

## B. Local phone comparison, if the user chooses

- Same short clip, source photos, settings, device and similar temperature for paired runs. Record processed, swapped, unchanged, elapsed, stage times, output settings and subjective quality. Four threads versus two needs controlled comparison; it only changes ONNX intra-op threading.
- Check output locally, including mouth, edge, occlusion, flicker and audio. No video or source photo needs to be shared. Metric screenshots are optional; user previously asked that sent screenshots be deleted from workspace.
- Test a quality change on several short cases rather than declaring success from one. Distinguish user's observation from independently verified claims.

## C. Gates for an honest new APK

1. Explain exactly which engine and UI changes are actually included, what remains optional and what remains broken.
2. Run Flutter analysis/tests and Android host tests; compile instrumentation and separately state whether device tests ran.
3. Use a clearly incremented version and existing debug signing key; do not bundle large V2 model weights or overwrite the existing engine.
4. Verify ZIP, package/version, arm64/min SDK, signature certificate and shipped Flutter assets; record SHA-256 and test results. No promise of speed or quality without phone evidence.
5. Build within workspace/RAM limits: checkpoint first, constrained workers/Gradle RAM, separate Flutter compilation if needed, and do not repeat an unchanged timed-out build. Stop build, download server, tunnel and ADB processes before delivery.
6. For user-approved external delivery, upload only the intended debug APK, verify downloaded bytes against local hash, record deletion information, and delete/verify after the user confirms download. No assumptions about backups or other copies.

## Most recent test/build status

- v0.18.8+33: Flutter analysis and 9 widget tests passed; Android 59 JVM tests, 0 failures, 1 skipped; instrumentation compiled only. User subsequently ran actual V2 video renders and confirmed preview playback, but the broad device matrix and quality fixes remain unvalidated.
- Debug APK SHA-256: `1c15ce36d8614814652470e73e9f3cf662e673b4f8565f7ea200f34924d8e2cc`; matching debug certificate as prior builds. The TempFile copy was deleted after confirmed download and its endpoints no longer served it.
- Current source checkpoint: `checkpoints/TurboSwap-v0188-preview-engine-source.tar.gz`, SHA-256 `3ebb369876980409491e32dc17ce2cca82fe130201de73c06baad61877b74965`.

---

# 14. Suggested implementation order and release gates

## Phase 1 — correctness, useful diagnosis and measurable speed

1. Fix misleading interpretation of FPS/coverage and provide actionable multi-source failure reasons. Make source pixel/file limits visible.
2. Profile and optimize CPU blending on the phone; preserve default output exactly or within an explicitly tested bound. Measure same-video gains and unchanged frame counts.
3. Profile detector cost; evaluate safe, explicit fast mode and alternatives without silently skipping faces. Report performance with coverage and visual tradeoffs.
4. Improve selected-person tracking and cautious reacquisition; test identity ambiguity before enabling automatic reacquisition. Avoid showing a pass-through result as a completed successful swap.

## Phase 2 — quality and usable source handling

5. Stream source preparation sequentially with safe per-image limits; lift the four-photo cap only as validated. Improve messages and source status.
6. Iterate on mouth, seam/color/lighting and foreground protection using locally reviewed test fixtures. Test temporal stability and visual quality, not just compile/synthetic parity. Retain default/reference paths until improvements are supported by evidence.
7. Validate the completed-result comparison player on real Android devices and improve timestamp synchronization.

## Phase 3 — reliable workflow

8. Build the actual V2 foreground-service job ownership, notification, cancellation, reattachment and private save semantics; device test lifecycle failures. Optional live output preview only if overhead/privacy are acceptable.
9. Later: editable person/region masks and offline outfit/creative editing after model, licensing, feasibility and temporal research.

**Dependencies and judgment:** UI status and tracking failure should not wait for every visual model. Performance investigations and background-service architecture can proceed in parallel if bounded and testable, but each must pass its own correctness and device gates. There is no fixed calendar or guaranteed speed target without measurement.

---

# 15. Workspace references and historical material

- Latest phone evidence and exact caveats: `project-notes/V2_V0188_PHONE_FEEDBACK.md`.
- Earlier timings and YUV investigation: `project-notes/V2_PHONE_RENDER_FINDINGS.md`.
- Current work, checkpoint and explicit remaining gaps: `project-notes/V2_CURRENT_WORK.md`.
- Actual APK identity, verification and deletion record: `project-notes/V2_LAST_DEBUG_APK.md`.
- Model/source fusion research: `project-notes/V2_MULTISOURCE_FEASIBILITY.md` (some header status is historical; current fusion exists in 0.18.8).
- Segmentation and clothing candidates: `project-notes/V2_REGION_AND_OUTFIT_RESEARCH.md`.
- Previous ideas / legacy engine performance proposals: `project-notes/TURBOSWAP_IDEA_NOTES.md`, `project-notes/VIDEO_ENGINE_OPTIMIZATION_PLAN.md`.
- Broader historical backlog: `ROADMAP.md`, `project-notes/v0.13.0_FEATURE_CHECKLIST.md`, `project-notes/V2_NEXT_BUILD_AND_ENGINE_PLAN.md`, `project-notes/V2_DEVELOPMENT_PLAN.md`. Their older implementation-status statements can be stale; use current code and this snapshot instead.
- Source: `android/app/src/main/java/com/neroturbo/swap/v2/`, `android/app/src/main/java/com/neroturbo/swap/MainActivity.kt`, `lib/screens/v2_swap_screen.dart`, `lib/widgets/v2_video_player.dart`.
- Tests: `android/app/src/test/java/com/neroturbo/swap/v2/`, Android instrumentation under `android/app/src/androidTest/`, and Flutter tests under `test/`.
- Logs: `project-notes/build-logs/v0188-android-checks.log`, `v0188-flutter-checks.log`, `v0188-debug-build.log`, `v2-composite-host-benchmark.log`, `v2-alignment-host-benchmark.log`.

**Bottom line:** There is useful V2 code and actual phone feedback, but the request for dependable face quality, robust reacquisition, reliable background work and proven faster full swaps remains open. This document catalogs ideas and next steps; it does not implement or certify them.
