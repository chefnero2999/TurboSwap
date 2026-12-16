# Build 97 — 1.1.0.16 — compiled only, no APK

No `assembleRelease` was run. Nothing was uploaded, so no link exists to delete.

## What the device trace proved (build 96 running on the user's phone)

| Tier | Trace | Reading |
|---|---|---|
| neon | no trace | **our bug** — see below |
| xnnpack | 24 of 760 nodes, 4 ms | partitioned a rounding error; CPU 4888 ms |
| nnapi | 740 nodes, all CPU, 4874 ms | NNAPI ran **nothing**, even strict |

Real attribution confirmed: NNAPI is a CPU fallback on this device, not a slow accelerator.

Render result confirmed by the user: 424/424 frames, 9.02 fps, 100% coverage, 0 unchanged.
Blending dropped 151 -> 10 ms/frame vs the V0190 report, which is where the gain came from.

## Four defects fixed

1. **Tier 1 could never trace.** Profiling is a session-creation option; sessions were warmed
   *before* `enableSessionProfiling`, so no session was created with it. Now: warm, discard
   with `closeAllSessionsLocked()`, then enable, then run — the traced run rebuilds models.
2. **`(0%)` for real work.** 4 ms of 4888 ms rounds to 0%. `pct()` now prints `<1%` below a
   percent. Two tests pin it.
3. **Per-model attribution.** A swap opens several models. `endSessionProfiling` now ends
   every traced session, tags each event with `nr_slot`, and merges. `Result.byModel` plus
   lab line "which model: swapper 900 ms (78%) · masker 250 ms (22%)".
4. **Provider normalisation.** `INFP-8bit` / `HTP` -> `QNN-HTP`, so the one backend that
   measurably ran nodes is no longer an unrecognised string.

Also: `profiledSessions` is a per-slot map, not one field that kept only the last session, and
`closeAllSessionsLocked` clears it so `endProfiling` never touches a closed session.

## FP16

Switch kept, **default now true** in `AppSettingsData`, in the prefs read, and in the Dart
model (`m['nnapiFp16'] != false`, so a stored `false` is still honoured). Settings subtitle
rewritten — the old text framed it as a risk, which no longer matches the default.

Rationale, stated honestly: giving a mobile NPU only full-float operators lets it refuse the
graph and fall back to CPU, which is exactly the failure the trace shows. FP16 is what these
NPUs accelerate. This is a reasoned default, **not a measured speedup** — NNAPI still ran
nothing on the device, so the flag is currently inert there.

## Gates

flutter analyze clean · Dart **58** · Kotlin **230 tests, 0 failures** (9 in OnnxProfilerTest)
· `compileDebugKotlin` OK · `compileFlutterBuildRelease` OK · changelog 6 entries synced.

## Open

- The trace has never been re-run with these fixes; "neon produces a trace" is unverified.
- QNN-HTP appearing under all three tiers suggests the HTP backend is registered regardless
  of tier, i.e. tier isolation may leak. Needs one more trace run to confirm or dismiss.
- Absolute trace times are inflated by per-node event overhead. Use them for *who ran what*,
  never for "how fast".
