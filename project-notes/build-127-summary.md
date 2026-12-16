# Build 126 candidate (1.1.0.45): identity-based hard face lock, Video + V2

Scope (owner): change only the face lock. Video tab and V2 tab. Studio tab not touched in this round.

## What changed
- Hard lock by ArcFace identity. The picked face's 512-d embedding is captured from the picker frame.
  A face is swapped only when its embedding matches (cosine >= 0.35). If the picked person is absent,
  nothing is swapped, even if a stranger stands where they were. The lock resumes when they return.
- Video: `VideoSwapEngine` lock branch embeds every face per frame and matches to the reference.
  `probeFacesAt` returns `identity` plus per-face `emb`. Start is refused without an embedding.
- V2: `V2FaceTracker.select(faces, frameWidthPx, embeddings)` identity branch; `V2VideoDetector.identityEmbeddings`
  embeds from the full-resolution frame (candidate coordinates match); `V2VideoJob` passes the seed embedding.
- Dart: `FaceLockChoice.embedding`, `FaceLockFrame.embeddings`; Lock button stays off without an embedding;
  `lockFaceEmbedding` passed in `EngineBridge.startVideoSwap` and V2 `renderVideo`.
- Position-only fallback kept for trackers built without an embedding.

## Gates
- JUnit `FaceLockTrackerTest`: 11/11 OK (direct JUnitCore, log `build-127-*`; not in fast loop).
- Gradle `scripts/build_127_targeted_kotlin_tests.sh`: TEST_EXIT=0, BUILD SUCCESSFUL.
  V2FaceTrackerSeedTest 4/4, V2FaceTrackerTest 6/6, V2FaceTrackerIdentityTest 6/6 (new).
- Previous targeted run failed: its script excluded `compileFlutterBuildDebug`/`copyFlutterAssetsDebug`,
  which the unit-test task needs. Fixed by running `scripts/build_127_flutter_debug_assemble.sh` alone
  first, then Gradle with no exclusions and `-Xmx640m`. A daemon OOM occurred when the two ran together.
- `flutter test` full: 129/129 pass (`build-127-flutter-test.log`).
- `flutter analyze` on changed files: 0 errors, infos only (pre-existing).
- `check_changelog.sh`: OK (1.1.0.45 / build 126).
- Release: AOT pre-run OK (34 s); `assembleRelease` BUILD SUCCESSFUL.
- `fast_native_tests.sh`: exit 0, 73 OK.

## APK (candidate, not yet installed or delivered)
- `build/app/outputs/flutter-apk/app-release.apk`
- 36,802,327 B; sha256 `8bc99f1af7c6ba11f958edf003a08dd6794fc88a34525ead0d36358669eedffb`
- versionCode 126, versionName 1.1.0.45, arm64-v8a only, 0 `.onnx`
- apksigner v2 verified; V2 signer SHA-256 `6beb0829933b281893898f1940b911b5e0f2d10f94bdffe65ed314163fb9a206`
- Contains `selectByIdentity` / `identityEmbeddings` in classes.dex and the new changelog text.

## Not verified yet
- On-device behaviour (lock hold through absence, speed of per-frame embedding). Not run on a phone.
- dmesg OOM line seen after the build is from the earlier Kotlin test daemon (pid 2686), not this build.

## Open
- Studio (image) tab lock: not in this round (owner said only Video and V2). Still listed in the original request.
- No upload made. Offer a tmpfiles link if the owner wants the APK.
