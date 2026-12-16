# TurboSwap 0.18.0 — working plan

Status: planning only. The installed v0.17.3 test build runs and the user reports successful photo and video face swaps. The user has not supplied private clips and does not want to share the described clip. No new APK has been built under this plan. Existing v0.17.2 APK is the retained fallback; create a fresh source safety checkpoint before risky engine changes. Do not claim the user tested black exports unless confirmed.

## User-reported issues
1. Photo swap output is picture-perfect but generation takes approximately 10–13 seconds. Whether first run and consecutive runs differ is not yet known. Preserve current quality and investigate existing stage telemetry and end-to-end time before optimizing.
2. Video at reuse settings 6 and 20 showed little apparent speed difference. The single-face setting is a maximum reuse limit, and motion, expression and scene-cut logic may trigger earlier neural refresh; this is a plausible explanation, not a measured cause. Compare the same clip/settings with keyframe percentage, end-to-end FPS and stage timings. Separate startup, live-preview and device thermal effects where practical. Other modes can behave differently.
3. Unwanted mouth/object overlaps occur when a banana crosses the lips moving in and out. The user cannot share that clip. Do not assume the issue affects all food. Investigate object occlusion and lip motion automatically using neutral synthetic or appropriately licensed and consented surrogate material; the user can validate privately. Protect identity and mouth motion, do not add directional mouth or mask sliders, and do not replace the entire mouth with the original as a blanket fix. Put any risky change behind a source checkpoint and test for regressions before exposing it. No guarantee of a fix.
4. Selective black H.264 exports were previously observed and an EGL thread-affinity hypothesis was addressed in v0.17.3, but actual saved-file validation has not been confirmed. Validate completed and cancelled files and distinguish black encoded frames from player incompatibility. The post-save layout change also needs device confirmation where relevant.

## Separate V2 Swap
- Product-facing UI, model names, generated metadata, in-app logs and changelogs should call the feature V2 Swap; do not include the original research model name as product branding. Keep required license and provenance records; verify any attribution obligations before distributing code or weights.
- Keep V2 controls, state, runtime logic and metrics separate from the current engine. Current V2 screen is a disabled placeholder, not inference. Host-only synthetic conversion parity is promising but no real-face or Android inference has been validated.
- Next gates: reference outputs and visually meaningful tests with suitable permitted examples; rights and provenance for each model; preprocessing/alignment/normalization, dynamic identity weights, swap image/mask output, blending, Android operator/provider and identity-switch correctness; device memory/latency/quality tests. Do not bundle or ship weights without confirming applicable rights. Enable a render button only once supported tests pass. No guaranteed FPS or integration completion date.

## Optional local info agent
Only if included in the approved scope: opt-in and lightweight job-level summaries, using existing aggregate measurements where possible; no additional inference, per-frame writes, uploaded images/videos, or automatic model selection. Separate completed/cancelled runs, comparable conditions and sample counts, speed versus quality, bounded/clearable storage, and actual overhead testing. No multi-agent system.

## Safety and build process
- Preserve gallery privacy FLAG_SECURE, existing data/preferences, current engine, and the v0.17.2 fallback APK. Do not weaken security for performance; production signing/security work stays for final build.
- Proposed next version 0.18.0+25. Do not compile until explicit go-ahead. No promise to deliver V2 operational or all fixes without validating them.
- Tell the user what is happening throughout the work: progress updates at investigation, source changes, tests, compilation, packaging and verification, plus meaningful problems and deviations. Long tool calls can only be reported at their start/end; do not imply continuous live streaming or background notifications.
- Confirm test/build results honestly: host tests are not phone tests. Record SHA-256, signing certificate and fallback status if an APK is delivered.
