# TurboSwap video engine optimization plan

Status: agreed candidates for future implementation; not yet implemented or benchmarked. Preserve output quality and correctness. Keep final anti-tampering, certificate pinning and release signing decisions until last. Don't change security merely for performance.

## Baseline and validation
- Profile same input clip, device, model, settings and output across cold and warm runs; record end-to-end wall time, processed FPS, memory, heat/sustained throughput, output quality, audiovisual synchronization, cancellation, and error handling.
- Existing video telemetry includes detection, swap, encoding and average elapsed time. Add useful aggregate timing for model loading, decode/YUV conversion, tracking, blending and queue waits, accounting for concurrent stages rather than naively summing overlapped times.
- Test single-face and multi-face, motion/occlusion/scene cuts, supported formats, live preview off/on (including toggling during render), background/foreground, cancellation/partial saves, and audio/video sync before and after changes.

## Immediate priorities
- Throttle per-frame UI progress updates while delivering completion, errors and cancellation promptly.
- Review full-frame bitmap copies in multi-face rendering and safely reuse buffers where appropriate; verify ownership and output before changing behavior.
- Correctly propagate decoder errors so incomplete renders are not silently reported as complete.
- Measure existing detection, swap and encoding timings before changing inference or keyframe behavior. Compare against the smooth v0.17 performance-test APK using the same clip and device; do not promise gains before measurement.

## Agreed candidates (measure first, implement cautiously)
1. Review and reduce unnecessary per-frame bitmap copies, conversions, scaling and allocations; pool scratch buffers safely, particularly multi-face path. Avoid use-after-recycle and data races.
2. Throttle/coalesce video progress events to a reasonable interval; ensure final/completion/error events and cancellation are always delivered promptly.
3. Allocate side-by-side preview resources only when needed; support enabling and disabling preview during render, ensure proper cleanup and safe concurrent writer ownership.
4. Report decode producer errors instead of swallowing them; distinguish failures from normal end-of-stream/cancellation and avoid silently succeeding with incomplete output.
5. Benchmark appropriate ONNX CPU thread counts on target devices; do not assume more threads or alternate accelerators are always faster.
6. Review optional preview, restoration, masking and metric costs; retain explicit user control and quality, and do not silently disable requested features.
7. Evaluate adaptive neural/keyframe scheduling, building on the existing keyframe/tracking/cache pipeline. Increase full inference when necessary for motion, scene changes, expressions, occlusion and tracking confidence; validate identity and temporal quality and provide a safe fallback. Do not promise speed-ups without measurement.
8. Profile already-pipelined MediaCodec decode, YUV conversion, neural inference, GLES blending and encoding for further targeted improvements. Avoid unnecessary complexity or regressions to audio/timestamps.

The proposed separate image-by-image video mode was scrapped at the user's request; do not implement it.
