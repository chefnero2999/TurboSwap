# TurboSwap V2 — next-build and major engine plan

**Status: original proposal, now partially implemented in source. No APK has been built or delivered for these changes. See `V2_INTEGRATION_NOTES.md` for exact current status and testing; the milestones below remain a plan, not a list of completed features.**

## 1. Direction and current baseline

V2 is a separate, offline-oriented creative editing engine for still images and video. The goal includes strong face identity, outfit changes and potentially adult-oriented editing involving consenting adults and permitted source material. The current V2 build is an experimental **face-swap** implementation, not a clothing or body editing system. More ambitious capabilities need separate models and design; no universal capability, guaranteed realism or speed is promised.

The user reports that v0.18.6 successfully rendered and saved one 854 × 480 video: audio/sync were good, and the mouth looked good enough with a finger making a shushing gesture. It took longer than desired. This is one phone result, not a general codec, occlusion, privacy or performance certification.

Current constraints observed in source:
- V2 has one source photo slot; choosing another replaces it. User wants **several photos of the same person**. The model prepares one identity per video; multi-photo fusion is not implemented.
- Video detection presently picks the largest face in each frame; it is **not** a stable selected-person tracker. It can switch subjects when faces cross or sizes change. A frame with no usable landmarks passes through unchanged.
- V2 video is rendered to private temporary storage, then explicitly exported to the phone gallery; it is not currently saved to the private App Gallery.
- V2 photo preview is capped at 1600 pixels on the longest side; a separate explicit PNG export preserves the rendered dimensions. This does not increase model-generated face detail.
- Real V2 models are stored separately and must not be bundled into APKs by default. The user's existing installed models and signing key must be preserved. Existing and V2 engines stay separate.

## 2. Next build: practical V2 foundation

### A. Video into private App Gallery first — highest priority

- After successful render, save the video into the existing app-private App Gallery automatically, as requested. Mark it complete only after the file copy and gallery registration have succeeded. Phone-gallery export remains explicit through the existing App Gallery interface.
- Show distinct states: rendering, saving privately, saved, or save failed. Keep a recoverable private temporary result where feasible on save failure and offer retry. Do not claim a failed copy succeeded or publish to Android Gallery as fallback.
- Protect the user's existing gallery items. The current `VaultManager` caps the index at 120 items and silently deletes the oldest on overflow. V2 must never invoke that deletion implicitly. Implement a capacity check within the same lock/transaction as insertion, or a non-destructive capacity policy. If full, warn and require user action. Avoid changing existing-engine behavior unexpectedly.
- Review atomic index writes, concurrent saves, cleanup on failure, lifecycle/cancellation, low storage and thumbnail extraction. App-private does not mean guaranteed encryption or secure deletion. Existing Android Gallery exports remain there until the user removes them.
- Photo App Gallery integration is a separate follow-up: existing vault photo saving is JPEG, whereas V2 currently promises full-resolution PNG. Do not silently change format or resolution.

### B. Make the video flow clear

- Clearly distinguish photo rendering from video rendering and group video source, selection, status, render, cancel and saved-result actions. If disabled, explain the missing requirement.
- Display selected video dimensions and audio detection; show processed and swapped frame counts, elapsed time and honest status. Low/no-face outcomes should be visible, not presented as proof of a successful swap.
- Continue to pass through unmatched frames unless and until a different documented behavior is approved. No claim of stable person tracking in this build.

### C. Local measurements before speed changes

- Add low-overhead per-job aggregate timings where practical: setup/model preparation, decode, detection, inference/blend, encode/audio remux, private save, and end-to-end time. Measurements must not store media, identify people, call cloud services, or log each frame.
- Establish cold/warm baselines on the same phone and same short clip: input length/FPS/resolution, processing time, frames and swaps, peak memory if reliably measurable, thermal conditions and audio/sync. Record unknown values as unknown.
- Investigate bottlenecks; a faster setting must not silently lower the output dimensions, frame rate, swap frequency or quality. Memory observations alone do not establish speed or quality.

### D. Multi-source same-person design/prototype

- Design an interface for adding/removing several same-person portraits and showing per-image detection/quality feedback. Do not advertise fusion unless inference actually uses all accepted inputs.
- Inspect the current model's identity representation to establish whether combining inputs or derived parameters is meaningful and safe. Compare candidate fusion against each individual source and against A→B→A identity changes with permitted/synthetic material. Reject malformed or no-face images and avoid persisting identity-derived data unless explicitly designed and approved.
- **Scope gate:** if correctness is not established for the next build, leave fusion out or clearly mark the prototype unavailable; never silently use only the first photo while implying multi-source fusion.

### Next-build acceptance gates

1. Unit/widget tests for button readiness, state changes, timing formatting and error messages.
2. Android tests for private save, gallery listing/playback, full-capacity and failed-copy behavior, no implicit public export, concurrency and retention of existing vault items. Compile-only tests do not count as device passes.
3. Real-device regression: short video and still, audio/no-audio, sync, orientation, cancelled job and a no-face clip. User can test private clips locally; no need to upload them.
4. Preserve installed models, source checkpoints and existing engine behavior; compare signature when a future build is requested. Performance claims require measured before/after results.

## 3. Later engine milestones

### Milestone 1 — stable selected-person tracking

- User selects a person/face from a video frame. Track that specific subject through frames rather than reselecting the largest face. Use confidence and scene-cut detection, test crossings, partial occlusion, disappearance and re-entry.
- When identity is ambiguous, pause/flag the affected region or pass it through according to a clearly disclosed mode; do not silently switch to another person. Evaluate detector/tracker accuracy on-device before default enablement.

### Milestone 2 — photo region selection and foreground protection

- Evaluate locally runnable person segmentation, human parsing, garment segmentation and interactive tap selection models. Determine model source/terms, on-device support, RAM, latency and accuracy before committing to one.
- Tap a person/garment; display an editable overlay. Add/remove taps and optional brush, expand/shrink and feather adjustments. Preserve foreground hands, hair and objects via separate masks and compositing. Person parsing and depth order are approximations, not perfect recognition of everything.
- Test sleeves, edges, complex clothing, fine details, overlapping people, hands, lighting and difficult backgrounds. Never imply a selection is accurate without review.

### Milestone 3 — offline still-image generation

- Outfit replacement: evaluate a local garment-reference workflow, integrating mask, pose, generated result and foreground compositing. Confirm user controls and input format first.
- If pursued, adult-oriented edits must involve consenting adults and permitted source material. Investigate suitable licensed local generation/inpainting models; generated anatomy is synthetic, not a recovery of a real person's hidden body. Product behavior must not promise perfect results or infer consent automatically.
- Prototype separately from face-swap sessions and models. Prioritize one image, one person, one edit; inspect quality, edge artifacts, identity preservation, latency, memory and failure modes before broader UI integration.

### Milestone 4 — temporal editing for video

- Use selected-subject tracking, stable masks, pose/occlusion estimates and a reference result. Research temporal generation/propagation, shot boundaries and re-initialization, moving foreground restoration and lighting/color consistency.
- Preview a short segment first; flag uncertain frames and allow review/correction. Maintain timestamps and audio, avoid hidden frame drops, and measure flicker and identity changes. No assumption that a still-image model automatically works well on video.

### Milestone 5 — evidence-based speed improvements

- Based on the measured bottleneck, investigate session reuse, identity preparation, buffer reuse, face-region work and supported execution providers. The earlier host-only constant-weight experiment is not deployed or validated on Android.
- Treat frame reuse, reduced precision, skipping detection/inference and GPU acceleration as opt-in experiments until quality, identity consistency, hand occlusion, power, heat, memory and device compatibility pass paired comparisons. Preserve a safe baseline and rollback.

## 4. Privacy, model sourcing and delivery

- Fully offline **inference** is the goal; verify actual runtime behavior, including model initialization and dependencies, rather than assuming. Models must be obtained separately through an explicitly approved source and checked for provenance, terms and integrity. Existing V2 pretrained-model rights remain unresolved.
- Private app storage and gallery visibility are different from encryption. Avoid persisting source portraits, identity embeddings, masks or generated content outside the intended lifecycle; define deletion and failure cleanup honestly.
- No APK is to be built or uploaded at this planning stage. When a future build is requested, use the existing debug signing identity, retain the requested fallbacks and checkpoints, stop temporary services/ADB after delivery, and ask the user for a mutually accessible cloud/storage method before any external upload.
- The earlier GoFile removal request was accepted by support; deletion is still unconfirmed. There is no background email monitoring; the user can share a reply.

## 5. Review points before implementation

- Confirm or reorder next-build priorities. Proposed order: private video gallery → clear V2 video status and metrics → multi-source feasibility → measured speed experiments.
- Whether same-person multi-source should prioritize identity fidelity, pose coverage, or an explicit user-controlled weighting is still undecided. Any actual fusion must be proven compatible with the model.
- Choose how a full App Gallery should be handled: block new saves with a clear message (the safe default) or another explicitly approved non-destructive approach.
- New segmentation/generation models and any cloud storage require separate source and licensing decisions. No additional model downloads or APK delivery are authorized by this plan alone.
