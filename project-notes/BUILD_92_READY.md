# Build 92 — compiled, NOT packaged

State: source complete, compiles, tested. No APK produced (no "go ahead" given).

## Verification actually run
- flutter analyze: clean
- flutter test: 53/53
- :app:compileDebugKotlin: BUILD SUCCESSFUL
- :app:testDebugUnitTest: 210 tests, 0 failures
- :app:compileFlutterBuildRelease: BUILD SUCCESSFUL (AOT compile, not packaging)

## NNAPI — the finding
The official ORT 1.32.0 Android AAR ships BOTH providers:
  NnapiExecutionProvider  (17 symbol hits)
  XnnpackExecutionProvider (8 symbol hits)
So packaging was never the problem.

The bug: openSessionLocked always created NNAPI with
  EnumSet.of(NNAPIFlags.USE_NCHW)
The runtime contains the string "NCHW layout is not supported for android feature level:"
and rejects the provider when the device is below that level. That rejection failed the
whole NNAPI tier, so it fell back to CPU or failed outright on every build from the
beginning. USE_NCHW is now a separate `lastNnapiNchw` flag, default false, so the first
attempt passes no flags at all.

XNNPACK: no offending flag found in the same way. It may genuinely be failing at session
creation for a different reason — which is now reported verbatim instead of "did not run".

## Added
engine/MaskInspector.kt      face masker -> mask.png + overlay.png + coverage + ms
engine/IdentityBlendLab.kt   6 blend weights, cosine similarity to source
NeuralFaceEngine.runMaskOnly()
NeuralFaceEngine.blendScore() + lastBlendedEmb capture
LabProbe.frameFromUri()      MediaMetadataRetriever frame + landmarks
MainActivity: inspectMask, identityBlendLab handlers (Dispatchers.IO)
lib/widgets/lab_tools_sheet.dart   shared sheet
video_swap_screen + v2_swap_screen: flask icon in header opens the sheet
Lab planned list: two cards removed, note added pointing at the new location

## Scope note
Both tools use the face maskers only and output PNGs/numbers. Neither writes to a clip,
neither segments beyond the face.

## Next
Say "go ahead" to package. Expected on device: the log line gains stage numbers and, for
the first time, a real reason next to NNAPI if it still fails.
