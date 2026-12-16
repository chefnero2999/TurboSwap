# Build 96 — 1.1.0.15 — shipped

File: `dist/TurboSwap-build96-1.1.0.15-arm64.apk`
sha256 `0ec031e4ac0d00611e720cd7f575a571514817cc430ed6cf2a7a216c23acc051`
[link deleted]

## Scope
Two things, both requested together: the Studio timing question, and making the ONNX
profiler reachable. No engine, blending, V2 or accelerator change.

## The Studio timing answer
Two clocks were being read as one.

- `Engine N s` is `SwapTelemetry.totalMs` — the native swap's own accounting.
- `Button to result N s` is a Dart `Stopwatch` around the whole `generate()` call.

`runSwapOnTargetBitmap` builds its total from `sum(per-face phase times)`, so it excludes
ML Kit detection, ArcFace (recorded in its own field, never added), engine warm-up on the
first call, bitmap copies, saving/encoding, and the method-channel hop. `Core.count()` is
called once per face, which is why a cold first run carries 1–3 s that never appears in the
engine figure.

That makes "1.5–3 s became 8–13 s" plausibly a change of clock or a cold-vs-warm comparison
rather than a slowdown. **Not proven** — there is no stored per-phase measurement from the
older build to compare against, and I am not going to claim evidence I do not have.

What the build adds: `StudioScreenState.clockGapLine`, a pure function that returns null
under 250 ms of unexplained gap and otherwise names the phases outside the engine clock.
Shown under the headline, not hidden in the collapsed detail. Four tests in
`test/studio_clock_gap_test.dart`.

**Deliberately not changed:** `hdRestore`, mask size, thread counts, restore strength, model
selection. Every one of those would alter output or speed, and the request was to diagnose,
not to retune blind.

## Profiler wiring
- `OnnxProfiler.kt` — trace parser, provider grouping, dominant provider, five slowest ops.
- `NeuralFaceEngine.profileProviders` — one traced swap per tier, sessions rebuilt between.
- `NeuralFaceEngine.enableSessionProfiling` / `endSessionProfiling`, applied in
  `openSessionLocked` because ORT takes the profile name at session creation.
- Channel `profileProviders` in MainActivity, off-thread, isolated per tier.
- Lab tab card "Provider node trace" + `EngineBridge.profileProviders()`.
- `OnnxProfilerTest` 5 cases; new Lab widget test asserts a traceless tier reads
  NOT ATTRIBUTED rather than 0 ms.

## Defect found while doing this
`org.json` is a **stub** in local JVM unit tests — Android's `android.jar` throws `Stub!` on
every call. All three parser tests were failing before the parser was ever reached. Fixed by
adding `testImplementation("org.json:json:20240303")`. Any future unit test that touches
JSON in this project would have hit the same wall.

Also: the Lab screen test viewport was 1400 px, which silently truncated the tool list once
a sixth card existed. Raised to 2600 px.

## Open
`profileProviders` has never run on hardware. If all three tiers report "every node ran on
CPU", that is a profiler failure, not a finding about the accelerators.
