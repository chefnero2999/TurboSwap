# v0.18.9+34 phone feedback — two matched-input runs

User pasted copyable reports for the same source image and 5.016 s, 544×736, 60 FPS, 301-frame AVC video without audio. No visual-quality comments, device identity, temperature, repeated trials, or playback/restart/partial-save checks reported yet. Both used four CPU threads, lock OFF and live preview ON. The runs changed several settings simultaneously, so attribution and causal claims are not warranted.

## Run 1: accurate detector, mask gaps OFF, target mouth OFF

```text
V2 video (video)
301 frames · V2

[V2 Render Report]
  Report schema: 1
  Run ID: 1f1ac421-ad3b-4d4e-a714-e61fe2ec9775
  App version: 0.18.9+34
  Status: Completed
  Estimated output duration (ms): 5016
  Source photos: 1
  Source handling: Original photos decoded sequentially; 12 megapixels maximum per photo
  Input size (before rotation): 544x736
  Input rotation (degrees): 0
  Input duration (ms): 5016
  Input video codec: video/avc
  Input nominal FPS: 60
  Output video codec: AVC/H.264
  Output size: 544x736
  Input audio track present: OFF
  Audio handling: No input audio track
  Audio samples written: 0
  Detector: Accurate
  First-face lock: OFF
  Lock behavior: Largest face selected independently per frame
  Model CPU threads: 4
  Preserve mask gaps (experimental): OFF
  Keep target mouth (experimental): OFF
  Live preview enabled: ON
  Preview updates: 89
  Preview generation errors: 0
  Preview thumbnail work (ms): 470
  Frames processed: 301
  Frames swapped: 301
  Frames unchanged: 0
  Swap coverage (%): 100
  Face lock lost at completion: OFF
  Render elapsed (ms): 103077
  Processed FPS: 2.92
  Save time (ms): Not recorded in this report
  Timing note: Detector subtimings are inside detection; alignment/model/blend are inside processing; blend subtimings are inside blend; conversion/codec wait/frame clear are inside decode/other. Do not add nested values.
  Setup (ms): 1967
  Detection (ms): 60242
    Detector bitmap creation (ms): 339
    ML Kit call and wait (ms): 59422
    Detector result extraction (ms): 52
  Processing (ms): 31973
    Alignment (ms): 4243
    Model inference (ms): 9282
    Blending (ms): 10707
      Blend RGB preparation (ms): 3059
      Blend mask preparation (ms): 2601
      Blend bounds and copy (ms): 303
      Blend warp and pixel mixing (ms): 4735
  Decode/other (ms): 5928
    Pixel conversion (ms): 4608
    Codec wait (ms): 159
    Frame clearing (ms): 265
  Encoding (ms): 1758
  Finish/audio (ms): 24
  Gallery file copy (ms): 9
```

## Run 2: fast detector, mask gaps ON, target mouth ON

```text
V2 video (video)
301 frames · V2

[V2 Render Report]
  Report schema: 1
  Run ID: d41e65bd-d1cc-4e5c-9ef4-93f9a1236b76
  App version: 0.18.9+34
  Status: Completed
  Estimated output duration (ms): 5016
  Source photos: 1
  Source handling: Original photos decoded sequentially; 12 megapixels maximum per photo
  Input size (before rotation): 544x736
  Input rotation (degrees): 0
  Input duration (ms): 5016
  Input video codec: video/avc
  Input nominal FPS: 60
  Output video codec: AVC/H.264
  Output size: 544x736
  Input audio track present: OFF
  Audio handling: No input audio track
  Audio samples written: 0
  Detector: Fast
  First-face lock: OFF
  Lock behavior: Largest face selected independently per frame
  Model CPU threads: 4
  Preserve mask gaps (experimental): ON
  Keep target mouth (experimental): ON
  Live preview enabled: ON
  Preview updates: 76
  Preview generation errors: 0
  Preview thumbnail work (ms): 394
  Frames processed: 301
  Frames swapped: 300
  Frames unchanged: 1
  Swap coverage (%): 99.67
  Face lock lost at completion: OFF
  Render elapsed (ms): 93689
  Processed FPS: 3.21
  Save time (ms): Not recorded in this report
  Timing note: Detector subtimings are inside detection; alignment/model/blend are inside processing; blend subtimings are inside blend; conversion/codec wait/frame clear are inside decode/other. Do not add nested values.
  Setup (ms): 2103
  Detection (ms): 50610
    Detector bitmap creation (ms): 342
    ML Kit call and wait (ms): 49702
    Detector result extraction (ms): 44
  Processing (ms): 32409
    Alignment (ms): 4124
    Model inference (ms): 8806
    Blending (ms): 12228
      Blend RGB preparation (ms): 2922
      Blend mask preparation (ms): 4209
      Blend bounds and copy (ms): 302
      Blend warp and pixel mixing (ms): 4789
  Decode/other (ms): 5875
    Pixel conversion (ms): 4573
    Codec wait (ms): 186
    Frame clearing (ms): 264
  Encoding (ms): 1710
  Finish/audio (ms): 10
  Gallery file copy (ms): 7
```

## Analysis and limits

- Elapsed 103.077 s versus 93.689 s: 9.388 s lower, about 9.1% faster in elapsed time; processed FPS 2.92 versus 3.21 (~9.9% increase). One paired trial, different settings and possible warm-up/thermal effects; cannot isolate fast detector or options and cannot establish repeatable speedup.
- Detector total 60.242 s versus 50.610 s, ML Kit call/wait 59.422 versus 49.702 s; largest bottleneck in both (~58% and 54% of elapsed). Detection is parent of ML Kit time; do not add. Detection mode changed and conditions uncontrolled.
- Blending 10.707 vs 12.228 s; mask preparation 2.601 vs 4.209 s, options switched simultaneously; cost attribution requires controlled comparison. Processing contains blending and subcomponents; do not add nested timers.
- Swapped coverage 301/301 and 300/301. One unchanged frame may be visible, but no conclusion about its cause, identity correctness or visual quality. Face lock was OFF in both, so no evidence for reliable lock/reacquisition or stable selection among multiple people.
- Preview reports 89 and 76 updates, zero generation errors; generated preview counts do not confirm that the UI was visible/correct. Preview work 470/394 ms is reported thumbnail work, not necessarily total overhead; compare preview ON/OFF to evaluate.
- No audio present, so audio preservation/partial audio remains untested. Completed gallery reports could be copied, but restart persistence has not been tested. Save time says not recorded; gallery file copy (9/7 ms) is not complete save time.
- Ask user whether output appearance, mouth, mask, flicker and matching-frame preview differed and whether the unchanged frame was noticeable, without requesting private media. Controlled follow-up if user willing: identical options and source/video, toggle only detector; repeat in alternating order with similar temperature, then compare coverage, quality and timings. Also later test partial save/audio and restart persistence separately.

## User follow-up: visual quality and source/thread requirements

The user says second/latest render looks a bit better than the first, possibly faster but they are unsure; both still lose some facial expressions and need mouth/expression improvements. They like the simple V2 tab, want further measured render FPS improvements, want access to more than four threads with clear reasons/tradeoffs, and dislike both the four-source and source-image-size limits; they compare it to the normal video tab accepting as many source files as they want. Preserve compact UI. Aim for scalable same-person source selection and memory-bounded sequential/streamed preparation without arbitrary four-image or 12MP rejection, while preserving explicit, honest errors for genuine invalid data or resource limits; do not claim infinitely large files/devices guaranteed. More sources do not ensure better identity, and quality and different-person risks require testing. Decode/downsample must preserve orientation and landmark mapping, report real behavior and avoid silent damaging quality changes.

Code review: V2 UI offers [1,2,3,4] and MainActivity clamps requested modelThreads to 1..4; V2TensorRuntime already validates 1..8 and maps them to ONNX intra-op threads with inter-op 1. No documented benchmark establishing 4 as best or required was identified. Thread setting affects model computation, not ML Kit's detector thread pool directly; ONNX runtime/CPU contention can indirectly affect overall times. In second run model inference 8.806/93.689 s (~9.4%) versus detector 50.610 s, so increasing threads alone cannot reasonably be expected to solve the dominant bottleneck; need controlled tests and thermal/CPU effects. Multi-source cap is structurally present in selection roles, activity arguments, limits and fusion/pipeline. 24 MiB encoded cap and 12MP full-original video source cap both exist (12MP combined still-image cap separately). Up to 1600px preview stored for each selected slot; full original bitmap and ARGB int array are allocated in preparation. Multi-source identity fusion averages normalized embeddings and features, experimental and not established as benefiting quality. Scalable redesign requires bounded per-source state and consistent validation across UI/native/pipeline/tests, not simply removing validation.

## User feedback: initial follow-up proposal not ambitious enough

User replied "Not enough" after a short list of further work. Do not treat incremental diagnostics, thread setting changes, or source-count increases alone as the finished V2 vision. Provide and pursue a broader concrete plan covering measured detection/tracking, per-stage acceleration, adaptive scheduling, quality investigation/reference parity/temporal consistency, scalable source workflow, user-controlled quality/performance, private editor trajectory, reliability and explicit acceptance tests. Prioritize speed while protecting complete frame output, identity and expression quality; do not claim large speedups, tracking, background survival, facial-expression fixes or unlimited resources before tests. Continue to distinguish research candidates and model alternatives with unresolved rights from production features. Keep the existing engine intact; maintain copyable reports, private gallery, matching-frame preview and partial save. One target video, same-person multi-source. Any staged targets are goals, not promised device results; test with saved user reports and ask user for qualitative feedback when needed.
