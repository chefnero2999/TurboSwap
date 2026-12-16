<!-- SUPERSEDED — kept for history only, not current fact.

     This file describes an architecture TurboSwap does not have: it is titled "Zero-ONNX" but
     the app ships ONNX Runtime 1.32.0 as its engine, and its headline techniques (a 1,500-2,500
     vertex Z-buffered mesh, spherical-harmonics relighting, a Gauss-Newton 3D PnP solver) are
     not in the codebase. It was written as a plan, and the plan was not followed.

     It was moved out of the repository root on 2026-12-06 because a roadmap at the top of a
     public repo reads as a description of what exists. For what the app actually does, read
     README.md. -->

# Master Engineering Roadmap — TurboSwap Zero-ONNX Hybrid Engine

**Package ID:** `com.neroturbo.swap` · **App Name:** `TurboSwap`  
**App Target:** Android 11 (API 30) – Android 17 (API 37) · `arm64-v8a` only  
**Hardware Matrix:** Minimum 4 GB RAM · Qualcomm Snapdragon · MediaTek · Samsung Exynos  
**Speed Goal:** Always-warm engine · **< 2 seconds** end-to-end upon pressing **Generate** (target: `200–450 ms`)  
**Repo Size & Build Discipline:** Keep workspace `< 128 MB`; isolate Android SDK/NDK/Gradle caches outside `/home/user` during APK builds; tune Gradle/Clang for `~1.98 GB` sandbox RAM.

---

## Core Architectural Breakthroughs (Locked In)

1. **Hybrid Alignment + Custom 3D Math (Zero ONNX)**
   - **Coarse Rotation Pyramid (`< 3 ms`)**: Tests rotated thumbnails (`0°, ±45°, ±90°, ±135°, 180°`) + skin-cluster principal axis so tilted, sideways, and upside-down faces lock reliably.
   - **Hybrid Anchor Lock**: Uses ultra-lightweight non-ONNX landmarks combined with classical C++ contour/edge refinement and confidence scoring.
   - **3-Point Manual Rescue (10% Visibility Fallback)**: When extreme side angles or heavy occlusion leave only a sliver of face visible and auto-confidence drops, the user taps 3 visible anchors (e.g., eye corner, nose tip, lip corner) and our Gauss-Newton 3D PnP solver locks the full skull orientation in `< 2 ms`.

2. **True 3D Z-Buffered Warping + UV Symmetry (Not Flat 2D Copy-Paste)**
   - Maps the source face onto a canonical **3D facial mesh** (`~1,500–2,500` vertices) with anatomical region IDs and UV symmetry mapping.
   - Rotates the mesh in 3D space to match steep target yaw/pitch/roll; GPU hardware **depth buffering (Z-test)** naturally hides occluded self-features (like the far eye behind the nose bridge).
   - **UV Symmetry Mirroring + Optional Multi-Angle Source Slot** fills missing grazing-angle side pixels cleanly.

3. **Zero-Ghosting Target Eraser + Frequency-Separated Skin Match**
   - **Pass 1 (Target Feature Suppression)**: Fills the target's inner eyes, brows, nostrils, and mouth with smooth low-frequency surrounding skin *before* compositing—preventing dark underlying target features from bleeding through.
   - **Pass 2 (3D Spherical Harmonics Relighting)**: Extracts 9-coefficient 3D lighting from target surface normals (`< 1 ms`) and relights the source 3D mesh to match directional shadows and highlights.
   - **Pass 3 (Frequency Separation + Foreground Shield)**: Transfers target `CIELAB / YCbCr` skin tone onto the low-frequency layer while preserving crisp source high-frequency pores, lashes, and brow texture; detects non-skin sharp edges (hair, glasses, hands) so foreground objects stay in front.
   - **Pass 4 (4-Level GPU Laplacian Pyramid Blend)**: Seamless boundary fusion in `< 4 ms` on mobile GPU.

4. **Hot-Standby 3-Stage Execution (< 2s "Generate" Guarantee)**
   - **Launch Pre-Warm**: Native C++ memory pool, offscreen `EGLContext`, compiled GLSL shaders, and 3D base mesh load once at app start.
   - **Pick-Time Pre-Analysis**: Source UV + frequency split runs immediately when Source is picked; Target pose + SH lighting runs silently when Target is picked.
   - **On "Generate" Tap**: Executes final fit + 4-pass GPU shader pipeline and writes result in **`~200–450 ms`**.

5. **Chipset & 4 GB RAM Engineering**
   - **Snapdragon (Adreno)**: Compact `RGB10_A2`/`RGBA16F` GMEM-friendly FBOs, minimal render target switches.
   - **MediaTek (Mali / Immortalis)**: `vec4`-packed uniforms, zero dependent-loop texture fetches, ARMv8 NEON CPU solver offload.
   - **Samsung Exynos (Xclipse / Mali)**: Unified GLES 3.0 standard-precision fallback path + driver-safe shader precision qualifiers.
   - **Memory Ceiling**: Zero-copy `AHardwareBuffer` / native ring buffer pool keeping peak RAM `< 220 MB` on 4 GB phones.

---

## Phased Execution Plan

### Phase 0 — Legal, Versioning, Docs & Workspace Setup (`v0.1.0`, Build 1) ✅
- [x] `ROADMAP.md`, `README.md`, `CHANGELOG.md`, `version.properties`.
- [x] Credits, copyright, and license framework scoped strictly to `README.md` and in-app **About** screen.
- [x] Automated SemVer + `+1` `versionCode` bump system (`bumpPatch` / `bumpMinor`).

### Phase 1 — Hybrid Core Math & 3D C++17 Engine (`v0.2.0`)
- [ ] Embedded lightweight 3D canonical head mesh + UV layout + anatomical zone masks + symmetry table.
- [ ] Coarse rotation pyramid + classical edge/skin refinement + hybrid landmark adapter interface.
- [ ] Fast Gauss-Newton 3D PnP pose/expression solver + 3-Point Manual Rescue solver.
- [ ] 2-layer Frequency Separation + YCbCr/CIELAB skin transfer + 9-band Spherical Harmonics solver.
- [ ] Host `g++` unit test binary proving math accuracy & `< 15 ms` CPU solve latency right inside sandbox.

### Phase 2 — OpenGL ES 3.0 GPU Pipeline & Native JNI Bridge (`v0.3.0`)
- [ ] Android NDK CMake setup (`arm64-v8a`, `-O3`, NEON, LTO-safe flags).
- [ ] Hot-standby `EngineManager` (persistent `EGLContext`, shader cache, native ring-buffer pool).
- [ ] SoC detector (Snapdragon / MediaTek / Exynos) + 4 GB RAM & Android 11–17 capability check.
- [ ] 4-pass GLSL ES 3.00 shaders (Target Eraser → 3D Z-Render + SH Relight → Freq-Sep + Occlusion Shield → 4-Level Laplacian Blend).

### Phase 3 — Android App UI & Seamless User Flow (`v0.4.0`)
- [ ] Kotlin + Jetpack Compose Material 3 single-activity app (`minSdk 30`, `targetSdk 37`).
- [ ] Source (single + optional side-angle slot) & Target pickers with background pre-analysis status.
- [ ] Instant **Generate** button, Before/After split slider, fine-tune sliders, and **3-Point Manual Rescue** overlay.
- [ ] **About Screen**: Credits, Copyright, License text, SoC/RAM hardware telemetry, and live `changelog.json` viewer.
- [ ] Gradle `bumpPatch` / `bumpMinor` tasks updating `version.properties`, `CHANGELOG.md`, and `changelog.json`.

### Phase 4 — Benchmark Harness & APK Build Optimization (`v0.5.0`)
- [ ] Built-in timing telemetry (Pre-analysis ms, Generate ms, Peak RAM MB, SoC tag) for direct comparison against ONNX app.
- [ ] Sandbox-safe APK build pipeline:
  - Install JDK 17 + minimal Android SDK (`platforms;android-37` / `build-tools;36+` / `ndk`) into `/tmp/android-env` (zero bloat in `/home/user` 128 MB snapshot).
  - Configure `gradle.properties` for ~1.5 GB available RAM (`org.gradle.jvmargs=-Xmx768m -XX:MaxMetaspaceSize=256m`, `org.gradle.workers.max=1`, `org.gradle.daemon=false`, `android.enableR8.fullMode=true`).
- [x] Compile debug & release APKs, catch and fix all Kotlin/CMake/GLSL/Gradle errors, bump patch versions (`0.5.x`) cleanly for any fixes, and verify final APK output.

### Phase 5 — Feature-Only 33-Anchor Engine & Clean Auto-Tuned Studio UI (`v0.6.0`, Build 7) ✅
- [x] Expand `FaceMesh3D` (`29x33`), `HybridAligner`, `PoseSolver3D` (Gaussian RBF deformation), and `HybridLandmarkBridge` to 33 anatomical feature anchors.
- [x] Exclude head oval/hairline/jawline from `innerMask`, add `featureCore` target-skin low-frequency anchoring, and widen target-feature suppression blur in GLES 3.0 & CPU renderers.
- [x] Remove broken homepage sliders, lock optimal auto-calibrated engine constants in background, and ship a cleaner TurboSwap Studio UI.

### Phase 6 — Direct-ROI Delaunay Warp + CIELAB 2D Lighting Plane + 5-Level GPU Laplacian Pyramid (`v0.7.0`, Build 10) ✅
- [x] Complete engine rewrite eliminating intermediate UV atlas resampling (`103` canonical vertices, `190` fixed Bowyer-Watson Delaunay triangles, direct bilinear sampling from Source).
- [x] Masked pure-skin `CIELAB` transfer + 2D illumination plane + Target-skin `L*a*b*` distance foreground guard + Target feature suppression.
- [x] True 5-level Burt–Adelson Laplacian Pyramid in GLES 3.0 (ROI-scoped) and CPU fallback, plus rotated-face ML Kit retry (`±45°, ±90°, ±135°, 180°`).

### Phase 7 — Hybrid ONNX + GLES 3.0 Studio, Models Hub, Multi-Source/Batch & Anti-Mosaic (`v0.8.0`–`v0.10.0`, Builds 11–13) ✅
- [x] Flutter Material 3 Studio, downloadable 13-model Hub (HF / mirror / local `.onnx`), dedicated Settings tab (Dark/Light themes, 6 accents, 5 offline fonts), 3-slide Onboarding, and cyber-teal dual-face prism launcher icon.
- [x] Multi-Source + Multi-Side identity fusion, Target Queue + Batch (`Fused` & `1-to-1`) + `Swap All Faces`, Undo/Redo, Quick Save, Clear All, and Mitchell-Netravali anti-mosaic + cached masks.
- **Engine Lock Note:** Core C++ / GLES 3.0 / ONNX swap engine is locked in its current stable state—no major engine-level rewrites planned.

---

## Current Build — `v0.11.0` (Build 14): Dedicated Video Face Swap Tab & Engine ✅
- [x] Preserve `v0.10.0` photo swap engine (`relight_and_blend`, `gl_renderer`, `NeuralFaceEngine` photo pipeline, `SwapController`) intact.
- [x] Added C++ JNI fast YUV420-to-Bitmap (with rotation) + similarity template matrix helpers (`nativeYuv420ToBitmap`, `nativeComputeTemplateMats`).
- [x] Added `VideoSwapEngine.kt` with hardware `MediaExtractor` + `MediaCodec` decode/encode (EGL `InputSurface` + `eglPresentationTimeANDROID`), audio track passthrough (`MediaMuxer`), One-Euro/EMA temporal `kps5` smoothing, **Adaptive Keyframe Neural + GLES 3.0 Warp**, and **Turbo 3D Video** mode.
- [x] Added dedicated **Video** tab (`lib/screens/video_swap_screen.dart`).

---

## Completed Release — `v0.12.0`–`v0.12.1` (Builds 15–16): Video Upgrades, App Gallery Vault, Tab Fix & Studio Polish ✅
- [x] **Video Tab Upgrades:** Multi-source + side-face fusion on Video tab, trim presets (`3s`, `5s`, `10s`, `15s`, `Full`) + `RangeSlider`, mid-render Live Preview / Metrics & Logic / ArcFace Match % toggles, and clean partial MP4 finalization on cancel.
- [x] **App-Only Gallery Vault (`Gallery` Tab):** App-private storage (`filesDir/vault/`) for all completed & partial photos/videos with filters, zoom lightbox, playback, share, Send to Studio, and explicit Android Gallery export.
- [x] **Studio Polish & Bug Fixes:** Fixed split-screen post-batch glitch (`ScreenAlignedSplitClipper`), added `1×–8×` `ZoomLightboxPage`, Quick Look Presets, Enhance-Only mode, Saved Face Personas, Group per-face assignment, and fixed `v0.12.1` tab-switching deadlock (`IndexedStack` + single `FadeTransition`/`SlideTransition`).

---

## Safe Working Checkpoint — `v0.12.1` (Build 16) 🔒
- **APK Backup:** `releases/TurboSwap-v0.12.1-build16-arm64.apk` (`32M`, V2 signed, `arm64-v8a`, `0` `.onnx`) preserved intact.
- **Git Tag:** `v0.12.1-build16` committed on `main` before starting major Swiss-Knife upgrades.

## Locked Master Scope — All **420** Items Locked (`O1–O95`, `V1–V116`, `S1–S116`, `G1–G93`) 🔒
- [x] **Engine & Speed (`O1–O95`, all 95 locked):** Zero-copy `SurfaceTexture -> GLES FBO -> Encoder`, Cropped-ROI `160–192px` ML Kit tracker, GPU-resident neural patch cache, Lucas-Kanade optical flow, Dual-thread async decode+track, ORT `.ort` graph cache + big-core pinning, `HyperSwap` direct fast-path, `RGBA16F` FBOs, fused GLSL post-swap LUT/vignette/sharpen, Turbo 3D overhaul (`nativePrepareSource` + affine pre-norm + zero eye/mouth blur halos + YCoCg bridge + micro-pore sharpen), NEON SIMD `YCoCg`/`CIELAB`/`RGBA`, VFR PTS drift corrector, foreground render service + thermal/battery/storage guards, and zero-alloc ring buffers.
- [x] **Video Tab & Pro Editor (`V1–V116`, all 116 locked):** Clear Video + Save to App Gallery, True Turbo 3D fix, Speed (`0.5×–2×` + ramps), Crop (`9:16/16:9/1:1/4:5` + auto face-centered crop + blurred pad), Rotate/Flip/Keystone, Multi-segment Cut/Split/Join, Frame stepper + waveform + beat-snap, Video Color Grading + 5-band tone + Cinematic LUTs + FX (VHS/Halation/Glitch/Ken Burns/Bokeh), Multi-face lock + Dual-Face 2-Person Swap + Dual-Face Cross-Swap, Morph reveal curve + Identity Morph A→B, Custom BGM + pitch-preserved speed + voice FX + audio ducking + SRT captions, 2s preview snippet, Split-Screen Before/After MP4, GIF/WebP export, Privacy blur bystanders, Batch Queue, and Crash-Resume checkpoints.
- [x] **Studio Photo Suite (`S1–S116`, all 116 locked):** Clear Target + Undo Clear toast, Instant Post-Swap Tone/Curves/8-Band HSL/Split-Tone/Clarity/Dehaze, Precision Mask Expand/Erode + Finger Brush + Eraser, Portrait Bokeh/Backdrop Replace/B&W Pop, Cross-Swap 2 Faces, Dual-Source Mixer (`0–100%`) + Per-Source Weights, Face Polish (`De-shine`, `Jaw`, `Eyes`, `Teeth`, `Blemish Heal`, `Neck Bridge`), Studio Lighting Presets + Neon Ambient Cast, 3× Inspector Loupe + A/B Blink + Flicker + 3-Up Swapper Grid + Wireframe/Mask overlays, One-Tap Avatar/Passport/Collage/Wipe-MP4/PNG-Sticker, Double-Swap Chaining, Saved Recipes + Quick History Strip, and Batch Contact-Sheet/ZIP.
- [x] **Navigation, App Gallery, Models & Settings (`G1–G93`, all 93 locked):** Swipe Left/Right `PageView` tabs + smart gesture yield, Remove Settings "Interaction & Smoothness" toggles (always ON), Tablet two-pane + Predictive Back + Android Share-to-TurboSwap + Clipboard Paste, Gallery Collections/Favorites/Trash/Search/Carousel/Inline Player/PDF/ZIP/`.tsvault` Encrypted Lock, Models Hub Benchmark/Bundle Packs/Parallel Queue/Latency Ping, and Deep Settings (Search, Power Profiles, Separate Photo/Video Model Overrides, Execution Provider `XNNPACK`/`NNAPI`/`NEON`, Threads, Thermal, Bitrate, OLED Black & Custom Hue/Fonts).

### Phased Execution Plan (Protecting `v0.12.1-build16` Baseline at Every Step)
1. **Milestone 1 — `v0.13.0` (Build 17): Core Speed, Turbo 3D Fix, Essential UX & Architecture Foundation**
   - **C++/GLES:** Fix Turbo 3D (`nativePrepareSource` + affine pre-align + zero eye blur + YCoCg Poisson + micro-pore sharpen), GPU-resident neural patch cache + ROI scissor + fused LUT/vignette/sharpen shader + 4-tap Mitchell + NEON helpers.
   - **Video Engine:** Cropped-ROI ML Kit `160–192px` tracker, zero-copy/low-copy pipeline, expression/scene-cut keyframes, dual-thread decode+track, VFR PTS drift fix, Foreground Service + thermal/storage guard.
   - **UI & Navigation:** `PageView` left/right swipe with smart gesture yield, Clear Target / Clear Video (+ 5s Undo), Save to App Gallery button, remove Settings "Interaction & Smoothness" toggles while keeping behavior always ON, deep Engine/Settings tweaks (`XNNPACK/NNAPI/NEON`, thread cap, tracker mode, bitrate), inline Gallery video player + favorites/sort/multi-select, Studio Tone Lab + Mask/Bokeh/Recipes + Clear/Nudge/Loupe.
2. **Milestone 2 — `v0.14.0` (Build 18): Swiss-Knife Video Editor & Dual-Face Video Engine**
   - **Video Editor Suite:** Multi-segment cut/split/join, frame stepper, speed (`0.5×–2×` + ramps), aspect crop + smart face-centered `9:16` + blur/solid pad, rotate/flip/keystone, 5-band tone + LUTs + FX (VHS/halation/Ken Burns/bokeh/privacy blur), custom BGM/ducking/voice FX/EQ, SRT captions, 2s preview snippet, GIF/WebP, Split-Screen Before/After MP4, Dual-Face 2-Person & Cross-Swap, Identity Morph A→B, Video Batch Queue, and checkpoint resume.
3. **Milestone 3 — `v0.15.0` (Build 19): Pro Studio Darkroom, Multi-Face Lab & Gallery Vault Pro**
   - **Studio Darkroom:** RGB curves, 8-band HSL, split toning, frequency-sep skin airbrush, blemish heal, neck tone bridge, facial polish (`jaw/eyes/teeth/lip/brow/catchlight`), Cross-Swap 2 faces, Dual-Source live mixer, finger brush mask & pixel eraser, 3-up swapper comparison grid, PNG sticker cutout, animated wipe clip, batch contact sheet & `.zip`.
   - **Gallery, Models & System:** Custom folders, Trash bin, encrypted `.tsvault`, PDF lookbook, inline before/after lightbox, Models benchmark + 1-tap bundle packs + parallel queue, Settings search + power profiles, OLED theme + custom hue, Android Share-to-TurboSwap intent, App Shortcuts, and Clipboard image paste.


