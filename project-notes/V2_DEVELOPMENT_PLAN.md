# TurboSwap V2 — development plan

## Product direction

V2 is a separate, offline-first creative editing system, not merely a second face-swap button. Priorities include face and outfit editing, photos and video, privacy, and practical on-device performance. Do not imply that any unimplemented capability works, that all edits will be possible on a particular phone, or that one successful clip validates all devices and media. Use only subjects and source material the user has permission to edit; evaluate new model licensing and provenance independently.

## Confirmed phone result

User tested v0.18.6: an 854 × 480 video with audio rendered and saved to Android Gallery. They reported that the mouth looked good enough when a finger made a shushing gesture, and that audio and sync were well aligned. The render was slower than desired. This is one clip, not a comprehensive benchmark; the exact elapsed time, frame rate, hardware and clip length are not recorded.

## Priority 1 — private App Gallery first

- Automatically save each successfully completed V2 video into TurboSwap's existing app-private App Gallery, as the existing video workflow does. Device Gallery export must be a separate, explicit user action; never publish automatically.
- Preserve a usable private temporary output and offer a clear retry if App Gallery saving fails. Never report a save as successful before it finishes. Keep cancellation and incomplete output semantics explicit; avoid exposing source photos or identity data in gallery metadata.
- Important existing vault behavior: `VaultManager` caps its index at 120 items and `trimOverflowLocked` deletes the oldest files when a new item exceeds the cap. V2 integration must not silently delete an existing item to make room; implement a safe atomic capacity check or another non-destructive policy, without changing the existing engine's behavior unexpectedly. Consider existing index atomicity, failed-copy cleanup, concurrency and process interruption.
- Test video playback, thumbnail handling, private-storage location, explicit export, gallery refresh, failure/full storage, lifecycle and cancellation. App-private storage is not a claim of encryption or guaranteed secure deletion.
- The previously exported phone-gallery video remains there unless the user removes it; changing the app won't retroactively make it private.

## Priority 2 — measurable speed and reliability

- Add low-overhead local job-level timings: model/session setup, decoding, face detection, model inference, blending, encoding/audio remux and total; show frames, swaps, elapsed time and average processing rate. No media uploads or per-frame log dumps. Distinguish cold and warm runs.
- Establish a baseline on the same short clip and phone, preserving resolution, frame rate, audio, output quality and privacy. Compare repeat runs, heat and memory.
- Profile before optimizing: investigate reusing model sessions across jobs, smaller face-region processing, preallocated buffers, fewer full-frame copies, efficient detector/tracker scheduling, and suitable hardware execution providers only if compatible. Changes to inference precision, frame reuse or detection frequency must be optional experiments until identity, expression, motion and finger/foreground occlusion quality are tested.
- The earlier host constant-weight optimization is experimental only; Android performance, numerical accuracy, memory, privacy and identity switching are unproven. Do not persist identity-derived graphs or weights without review. No promised speed multiplier.
- Maintain audio sync, rotation, variable frame timestamps, cancellation and existing V2/current-engine separation. Add tests for difficult motion, scene cuts, missing faces and interrupted or low-storage jobs.

## Priority 3 — V2 features and controls

- Multiple source photos: user confirmed several photos of the same person as the source. Design multi-image selection, face-quality checks and an evidence-based identity-fusion strategy appropriate to the model, with clear/remove, privacy, mismatch handling and quality tests. The current V2 model may not support simple embedding averaging; establish correctness before exposing it. This is not currently implemented.
- Bring across useful existing video and photo capabilities deliberately, not by assuming the old engine's options already work in V2: trimming and short previews, target-face selection/tracking, progress/cancel, output review, private saves, and selective editing controls. Agree on priorities and verify each feature separately.
- Outfit/dress editing: plan a reference-outfit-to-person workflow for photos first, then temporal consistency for video. Confirm source inputs and desired controls before model selection. Existing face-swap models do not perform garment replacement; new compatible models and preprocessing/compositing are needed. Assess offline RAM, storage, performance, licensing, occlusion and consent.
- The user also hints at adult-oriented editing such as removing or changing clothing. Treat this as a possible planned feature, not an implemented capability. Limit any intimate use to consenting adults and permitted source material. Assess feasibility of a separate local generative/inpainting workflow, starting with stills and then investigating video consistency; synthetic anatomy is a generated approximation, not a recovery of the real body. Assess model licenses, on-device memory/storage, runtime, privacy and quality before selecting or shipping a model. Additional edits still need concrete inputs and outputs. Keep inference local after explicitly requested model acquisition.

## Delivery and safeguards

- Keep existing engine/state and installed phone models separate and intact. Preserve v0.17.2 and v0.18.0 fallbacks, source checkpoints, and the existing Android signing key. Use a debug test build signed with the existing key unless the user changes that request.
- Ask the user for a mutually accessible storage method before any external APK upload; no unsolicited cloud hosting. Verify signature and package, and disclose what was and was not device-tested. Stop build servers, tunnels and ADB after delivery as instructed.
- GoFile support accepted the removal request for the earlier APK; removal is not confirmed. No background inbox monitoring is available. Ask the user to share any support reply.
