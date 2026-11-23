# Changelog

All notable changes to this project are documented in this file.

## Versioning & Build Policy
- **Build Number (`versionCode`)**: Auto-incremented by `+1` on **every** build.
- **Major / Milestone Feature Build (`MINOR +1`)**: e.g., `0.1.0 -> 0.2.0` (resets `PATCH` to `0`).
- **Hotfix / Crash Fix / Patch Build (`PATCH +1`)**: e.g., `0.1.0 -> 0.1.1`.
- This changelog is synced into `app/src/main/assets/changelog.json` and displayed inside the app's **About** screen.

---

## [0.16.0] - Build 20 — 2026-11-22 (2-Stage Pipelined Video Engine, Looping Side-by-Side Preview, Settings & Benchmark Fixes, Bug Reporter)
### What's New
- **2-Stage Pipelined Video Engine & Anti-Disfigurement Fixes:** Overlapped `MediaCodec` video decoding + `YUV→ARGB` conversion on a dedicated producer coroutine with `3`-slot zero-copy ping-pong buffers, bypassed redundant full-frame Canvas copies on native-resolution renders, added **LK Optical Flow geometry sanity clamps** (inter-ocular scale & mouth-proportion guards), and added **expression/mouth-aspect keyframe triggers** to prevent warped mouths or blinks during fast motion.
- **Looping Side-by-Side Live Preview:** Added a non-blocking conflated background ring (`ORIGINAL` left | `SWAPPED` right) that continuously previews and loops rendered frames (`0 → N`) during video rendering without slowing down encoding.
- **Streamlined Video Studio & Turbo 3D Labeling:** Removed Aspect Ratio/Framing, Reverse/Boomerang, Caption/Watermark, Color LUT & Film FX, Portrait Bokeh, and Privacy Blur Bystanders from the Video tab while preserving **Trim/Cutouts/Freeze/Stitch + Playback Speed & Ramp**, **Audio Studio**, and **Swap Engine & Tracking**; marked **Turbo 3D** clearly as **Experimental · WIP**.
- **Settings, Benchmark & Privacy Guarantees:** Fixed key mappings so **NNAPI (with FP16)**, **Thermal Throttle Guard**, **Low Battery Guard**, **Big-Core Pinning**, and **Eco / Balanced / Max Turbo** power profiles genuinely apply and persist; fixed **Models Hub Benchmark** response parsing & missing-core reporting (including estimated 10s render time); added **Strict Offline Mode** (zero background traffic guaranteed at all times); added **Diagnostic Debug Logs** toggle + viewer in Settings and a top-right **Bug Report** composer on the **About** tab; and updated the **TurboSwap** launcher icon.

## [0.15.0] - Build 19 — 2026-11-22 (Darkroom Studio FX, Inline Video Player, Bystander Privacy & Swipeable Tabs)
### What's New
- **Photo Studio Darkroom & Polish:** Aligned Pro Color Grade & Film FX indices (`Clarity`, `Vignette`, `Film Grain`), added **Specular De-Shine** (`p[13]`) and C++ **Neck & Chest Tone Bridge** (`p[23]`), upgraded the **Touch-Up Brush** to continuous drag painting with a live preview ring, added **3-Up Swapper Comparison Grid**, a **Visual History Strip**, **Saved Studio Recipes**, and a 5-second **Undo Clear** SnackBar.
- **Video Studio Pro Upgrades:** Added hardware **Inline Trimmed-Loop Video Player** (`PlatformView`), C++ **Privacy Blur Bystanders** (`nativeBlurBystanderFaces`), **Portrait Bokeh** background blur, **ArcFace Drift Re-Lock**, stitched audio concat in `AudioMixerEngine`, and 5-second **Undo Clear**.
- **Vault, Navigation & Settings:** Added **Swipe Left/Right Tab Navigation** (automatically locked during Brush, Rescue, and Split gestures), Vault **Multi-Select** batch export & **Share ZIP**, inline Vault video player with one-tap **Edit in Video Studio**, and **Instant Settings Search**.

## [0.14.0] - Build 18 — 2026-11-22 (Video Pro Playback, Captions, Multi-Clip Stitcher, Studio Brush Fix & Zero-Warning Clean Build)
### What's New
- **Video Pro Playback, Captions & Watermark:** Added **Reverse** and **Boomerang** ping-pong export modes, customizable video **Text/Caption Overlay** (`Top` / `Center` / `Bottom` pill styling), and an optional corner **TurboSwap Watermark** toggle.
- **Multi-Clip Stitcher, Frame Stepper & Studio Bridge:** Added sequential **Multi-Clip Stitcher** (`+ Add Clip` to append extra clips onto your export), frame-by-frame timeline stepper (`◀ 1f` / `1f ▶`), and one-tap **Frame → Studio** extraction to send any video frame directly into Photo Studio.
- **Fixes & Memory Optimization:** Fixed Video cut-out segment logic so marked cut segments are cleanly excluded rather than kept alone; fixed Photo Studio Touch-Up Brush & 3-Point Rescue `BoxFit.contain` + zoom-aware coordinate mapping; upgraded `SPAN ×4` tiled upscaling to auto-downscale `>1024px` inputs within a `4096px` ceiling while pre-allocating a single output buffer; and eliminated all Kotlin compiler warnings.

## [0.13.0] - Build 17 — 2026-11-22 (Offline Video Pro Editor, Studio FX & Brush, Deep Engine Optimization & Encrypted Vault)
### What's New
- **Swiss-Knife Offline Video Editor + Face Swap:** Added Editor-Only (no swap) mode, audio waveform visualization, frame scrub preview, segment cut-outs, freeze-frame holds, aspect ratio presets (`9:16`, `16:9`, `1:1`, `4:5`) with Face Auto-Zoom & blurred canvas pad, rotate/flip, split-screen Before/After, speed & speed-ramp curves, Ken Burns zoom, 24-param Pro Color Grade & retro VHS/halation/glitch FX, offline `AudioMixerEngine` (BGM mixing, auto-ducking, 3-band EQ, Voice FX, WSOLA-lite speed), HEVC H.265 codec & animated GIF89a export, 2s quick preview snippets, and background render foreground progress notifications.
- **Engine Speed & Stability Optimization:** Added 5-point optical flow landmark tracking (`nativeTrackKps5OpticalFlow`), scene-cut detection, 4-tap bicubic GLES neural reuse (`nativeReuseCachedNeuralBlend`), cropped ROI landmark detection, `.ort` compiled model cache, optional NNAPI acceleration, big-core CPU thread pinning, thermal/battery/storage guards, and Turbo 3D eyelid eye-inpaint preservation.
- **Studio Pro Upgrades:** Added multi-source per-face blend weight sliders, Mask Expand/Shrink & Gaze Preserve controls, Group Auto Cross-Swap, Chain Result as New Target, interactive Touch-Up Mask Brush, 24-param C++ Pro Color Grade & Film FX sheet, clipboard paste, and Pro Exports (`2×` collage, `2×2` grid, transparent sticker PNG, wipe-reveal MP4, batch ZIP).
- **Vault Security, Organization & Deep Settings:** Added Vault search, folders, favorites, tags, trash/restore, PDF Lookbook export, AES-256-GCM `.tsvault` encrypted backup/restore, PIN & Biometric lock, Power Profiles (`Eco` / `Balanced` / `Max Turbo`), Model Hub bundle packs, Wi-Fi Only guard, SHA-256 verification, neural benchmark, Android App Shortcuts, and Share-to-TurboSwap.

## [0.12.1] - Build 16 — 2026-11-22 (Smooth Tab Switch Fix & Async Vault Loading)
### Fixed
- **Fixed Tab-Switching Deadlock:** Replaced the `Stack` + `TickerMode` + `AnimatedOpacity` combination (where `TickerMode(enabled: false)` froze higher-index tabs at `opacity: 1.0` when navigating back to lower-index tabs) with a clean single-controller `FadeTransition` + `SlideTransition` wrapping `IndexedStack` so switching across all 6 tabs is instant, non-blocking, and silky smooth.
- **UI & Scroll Smoothness:** Enabled global `BouncingScrollPhysics`, moved `getVaultItems` onto `Dispatchers.IO`, and refined the 6-tab Material 3 `NavigationBar` spacing and typography.

## [0.12.0] - Build 15 — 2026-11-22 (Turbo 3D Fix, Video Upgrades, App-Only Gallery Vault & Studio Polish)
### What's New
- **Turbo 3D Fix & Adaptive Neural Optimization:** Replaced raw edge-ring UV warping in Turbo 3D with dense interior radial skin smoothing, face-centered elliptical feather masking, clamped boundary geometry (`v ∈ [0.10, 0.90]`), and C++ `buildPoissonSeamless` YCoCg chroma-only shading + radial mask cleanup—fixing Turbo 3D artifacts cleanly while speeding up both video modes with `384px` `detectVideoFast` tracking.
- **Upgraded Video Swap Tab:** Added multi-source + side-face identity fusion directly on the Video tab, quick trim presets (`3s`, `5s`, `10s`, `15s`, `Full`) + interactive start/end `RangeSlider`, mid-render toggleable **Live Preview**, **Live Metrics & Logic** (`FPS`, `ms/frame`, Keyframe vs Warp hits, motion shift %, Decode/Swap/Encode breakdown), and **Face Recognition Match %** (ArcFace cosine + landmark confidence), plus clean MP4 finalization (`moov` atom + trimmed AAC audio) when cancelling halfway.
- **App-Private Gallery Tab (`Gallery`):** Dedicated Vault tab storing every completed, cancelled, or partial photo and video strictly inside app-private storage (`filesDir/vault`)—never writing to Android's public MediaStore unless you explicitly tap **Export**—with All / Photos / Videos / Partial filters, Share, Send to Studio, Delete, and built-in media launch.
- **Studio Upgrades & Full-Screen Zoom Lightbox:** Fixed post-batch split-screen coordinate drift with `ScreenAlignedSplitClipper`, added `1×–8×` `ZoomLightboxPage` with double-tap zoom and hold-for-original, added **Quick Look Presets** (defaulting to tuned **Balanced**), **Enhance / 4× Upscale Only** mode, **Saved Face Personas** & group per-face Persona assignment, Before/After card sharing, and smart batch status badges.
- **Settings, About & Smooth UX:** Added Video Engine Defaults, Interaction & Smoothness toggles (silky animated tab transitions, haptics, compact cards), Vault storage cleanup, and expandable Release Notes cards in **About**.

## [0.11.0] - Build 14 — 2026-11-23 (Dedicated Video Face Swap Tab & Adaptive Keyframe Engine)
### What's New
- **Dedicated Video Swap Tab (`Video`):** New navigation tab with MP4/MOV video picker, metadata inspector (resolution, FPS, duration, audio track), dedicated Video Source picker or automatic reuse of Studio's fused Multi-Source + Side-Face identity, live frame-by-frame render preview, ETA/speed telemetry, cancel control, one-tap **Save MP4** (`Movies/TurboSwap`), and built-in **Play Video** launcher.
- **Adaptive Keyframe Neural + GLES 3.0 Video Pipeline (`< 1s/frame`):** Runs neural synthesis on adaptive keyframes (`1–6` frame interval or automatic motion threshold) and warps the cached neural patch onto intermediate frames via `NativeEngine.nativeComputeTemplateMats` + GLES 3.0 5-Level Pyramid blending, cutting average frame time well below `1s` while eliminating inter-frame flicker.
- **Turbo 3D Video Mode & Temporal Anti-Jitter:** Includes an ultra-fast GLES 3.0 3D mesh video mode alongside **One-Euro / EMA temporal `kps5` landmark smoothing**, 3-frame motion-blur drop resilience, C++ rotation-aware `YUV_420_888` decoding (`nativeYuv420ToBitmap`), hardware EGL `InputSurface` H.264 encoding (`eglPresentationTimeANDROID`), and lossless original AAC audio track passthrough.
- **Preserved Photo Studio & Roadmap Locked:** Kept all `v0.10.0` photo swap C++/GLES/ONNX pipelines intact while locking upcoming `v0.12.0` UI/workflow polish items in `ROADMAP.md`.

## [0.10.0] - Build 13 — 2026-11-22 (Multi-Source/Batch Studio, Anti-Mosaic Engine, 13-Model Hub & Settings)
### What's New
- **Multi-Source & Multi-Side Identity Fusion:** Add multiple frontal Source portraits and multiple Side-Face angle photos to fuse into one unified 512-d identity embedding with weighted profile reinforcement (`1.0` frontal / `0.38` profile).
- **Multi-Target Queue, 1-to-1 Batch & Swap All Faces:** Queue multiple Target images in a sleek carousel, choose between **Fused Identity** (one identity across all targets) or **1-to-1 Pairing**, toggle **Swap All Faces** for group shots, and export the whole batch to Gallery with one tap.
- **Studio Workflow Upgrade (Undo/Redo, Quick Save & Clear All):** Instant Undo/Redo history stack, one-tap **Quick Save** post-generation, **Clear All** reset button, and focused tunable parameters (**Identity Blend**, **Skin Match**, **Relight**, **Feather**, **Anti-Mosaic**, **Restore Strength**, plus **HD Restore**, **Keep Occlusions**, **4× Upscale**).
- **Anti-Mosaic & <2s Generation Engine:** Replaced Catmull-Rom + unsharp ringing with **Mitchell-Netravali (`B=1/3, C=1/3`)** bicubic resampling, adaptive flat-skin deblocking, Target-matched skin pore synthesis, and elliptical luma-matched `256`/`512` restorer blending; cached `sideKps5` and `BiSeNet`/`XSeg` occlusion masks plus fast JPEG preview rendering cut generation time substantially.
- **Expanded 13-Model Hub:** Download or import `HyperSwap 1A-256 (FP16)`, `SimSwap 256` + `CrossFace SimSwap`, `BiSeNet ResNet34`, `XSeg-1`, `GPEN-BFR-512`, `GFPGAN v1.4`, and `SPAN Kendata ×4` alongside the core `ArcFace` / `HiFiFace` / `BiSeNet R18` / `GPEN 256` stack.
- **Dedicated Settings Tab, Themes, Fonts & 3-Slide Onboarding:** Persistent **Dark / Light** theme modes, **6 accent palettes** (including Dynamic Material You), **5 offline bundled fonts**, ONNX thread & preview resolution controls, export format/quality settings, new cyber-teal dual-face prism launcher icon, and a 3-slide first-launch onboarding experience.

## [0.9.0] - Build 12 — 2026-11-23 (Flutter Material 3 Studio, Models Hub, Zero-Drift FP16/FP32 Identity & HD Restore)
### Added & Changed
- **Purged Bundled APK Weights + First-Launch & Persistent Models Hub (`ModelHubManager`):** Removed all `.onnx` binaries from the APK to make the installer minimal. Added a First-Launch Setup flow and persistent **Models** tab supporting resumable HTTP `Range` downloads directly from Hugging Face (`facefusion`), custom Release/Mirror URLs, local `.onnx` file import, storage management, and optional Pro Add-ons (`BiSeNet ResNet-18` & `GPEN-BFR-256`).
- **Complete Flutter + Material 3 UI/UX Overhaul (`Studio`, `Models`, `About`):** Replaced Jetpack Compose with a Flutter + Material 3 interface bridged to Android (`MethodChannel` / `EventChannel`), featuring **Dark Obsidian & Teal Studio** and **Dynamic Material You Light/Dark** theme switching, **Pinch-to-Zoom (`1×–5×`) & Pan** with split-compare & hold-to-peek, **Multi-Face Tap-to-Pick** bounding boxes for group photos, expandable **Live Stage Telemetry** (`ML Kit`, `ArcFace`, `HiFiFace`, `BiSeNet`, `GPEN`, `Blend` ms), and clean mode chips (`HD Restore`, `Keep Glasses & Hair`, `Identity Blend`).
- **Zero-Drift Identity & Sub-Pixel Landmarks:** Upgraded `CrossFace` to FP16/FP32 (`crossface_hififace`), protected `ArcFace`'s final projection `Gemm`/`MatMul` from quantization loss, and upgraded `HybridLandmarkBridge` to ML Kit `PERFORMANCE_MODE_ACCURATE` with sub-pixel eye-contour centroids and outer lip-corner contours for `kps5`.
- **16-Tap Catmull-Rom Sharpness, Pore Transfer, BiSeNet Occlusion & Full-Res Export:** Upgraded `kNeuralWarpFS` to 16-tap Catmull-Rom bicubic filtering + luminance-only adaptive micro-sharpening, added `lv=0` skin-gated Target high-frequency pore transfer, pre-smoothed neural masks with border RGB clamping to eliminate halos, integrated `bisenet_resnet_18` semantic occlusion shielding + `gpen_bfr_256` face restoration, and upgraded Gallery export to full native target resolution (up to `4096px`).

## [0.8.0] - Build 11 — 2026-11-23 (Hybrid Quantized Neural HiFiFace-256 + TurboSwap GLES 3.0 ROI Blender)
### Added & Changed
- **Hybrid Quantized Neural Face Synthesis (`NeuralFaceEngine`):** Integrated Microsoft ONNX Runtime (`onnxruntime-android 1.32.0`) with selective-INT8 quantized `arcface_r50_int8.onnx` (`43.8 MB`), `crossface_hififace_int8.onnx` (`5.6 MB`), and `hififace_256_int8.onnx` (`51.2 MB`) bundled completely offline inside the APK (`0` network permissions).
- **Zero-Copy C++ Similarity Alignment & DirectByteBuffer Packing:** Added closed-form 4-DOF 2D similarity alignment (`arcface_112_v2` & `mtcnn_512`) in C++ JNI (`nativeWarpAlignedFace`), supporting upright, tilted, and rotated portraits (`±45°, ±90°, ±135°, 180°`) plus optional multi-angle Side-face identity embedding fusion (`72% / 28%`) and 3-Point Rescue projection (`nativeGetTargetKps5FromProjection`).
- **GLES 3.0 ROI 5-Level Laplacian Pyramid + CIELAB Compositor (`renderNeuralBlendGPU`):** Inverse-warps the `256x256` neural face + learned occlusion mask (preserving bangs, stray hair strands, glasses, and teeth) back onto the Target ROI, matches residual CIELAB skin tone & 2D illumination, and blends seamlessly through the 5-level Burt–Adelson Laplacian Pyramid in OpenGL ES 3.0 (with full CPU fallback).
- **Credits & Licenses:** Documented Microsoft ONNX Runtime (MIT), HiFiFace-256 (GuijiAI), InsightFace ArcFace `w600k_r50` (InsightFace Non-Commercial), and FaceFusion CrossFace in both `README.md` and the in-app **About** screen.

## [0.7.0] - Build 10 — 2026-11-22 (Complete Engine Rewrite: Direct-ROI Delaunay Warp + CIELAB 2D Plane + 5-Level GPU Laplacian Pyramid)
### Changed
- **Zero-UV-Atlas Direct Image-Space Delaunay Warp:** Replaced synthetic UV-atlas resampling with a canonical 103-vertex (`190`-triangle) Bowyer-Watson Delaunay topology fed by dense ML Kit contours (eyelids, brow arches, nose bridge/nostrils, outer & inner lips, plus inner-cheek support & zero-feather boundary rings—no forehead/hairline/ears/jaw).
- **Masked CIELAB Skin Transfer & 2D Illumination Plane:** Excluded eyes, brows, nostrils, and lips from color statistics; solved a 3×3 least-squares 2D `L*` illumination plane (`ΔL(x,y) = c0 + c1·x + c2·y`) across pure skin and added a Target-skin `L*a*b*` distance guard (`rimGuard`) to keep bangs/hair/glasses cleanly in front.
- **Target Feature Suppression & 5-Level GPU Laplacian Pyramid:** Crops a padded ROI (`~320–640 px`, multiple of 32), suppresses Target brows/nostrils/lips with blurred surrounding skin, and executes a 5-level Burt–Adelson Laplacian Pyramid in OpenGL ES 3.0 (`kDownsampleFS`, `kPyrBaseFS`, `kPyrReconFS`) and CPU fallback.
- **Rotated-Face ML Kit Fallback:** Added `±45°, ±90°, ±135°, 180°` rotated-thumbnail contour detection to `HybridLandmarkBridge` alongside the 3-Point Rescue fallback.

## [0.6.2] - Build 9 — 2026-11-22 (Patch: 512x512 UV Atlas, 2-Stage RBF Contour Snap & Clean Lip/Skin Tone)
### Improved
- **512x512 High-Resolution UV Atlas + Anti-Speckle Micro-Detail:** Upgraded `SourceUVPackage::kUvSize` (`256 -> 512`) and tuned `detailSharpness` (`0.85`) with `radius = 4` UV frequency separation to remove pixel speckles on the nose/cheeks while preserving crisp eyelashes and skin texture.
- **2-Stage Coarse-to-Fine RBF Contour Snap:** Added a tight local contour pass (`sigma = 0.11 * scale`, `reg = 0.03`) in `PoseSolver3D::projectMesh` so Source's eyelids, nostrils, and mouth corners lock to `< 0.5 px` of Target's ML Kit contours, eliminating double-nostril/eyelid offsets.
- **2-Pass Target Blur & Natural Lip Harmony:** Added a 2nd ping-pong blur pass in `GlRenderer` for cleaner target nostril/crease suppression and boosted ambient lip chroma harmony (`0.55`) with stronger Target skin anchoring (`srcLowKeep = 0.28`).

## [0.6.1] - Build 8 — 2026-11-22 (Patch: Zero-Halo Natural Color, Bangs Shield & UI Polish)
### Fixed
- **Eliminated Dark Halos, Chalky Skin & Neon Lips:** Reduced UV micro-detail blur radius (`9 -> 3`) so high-frequency extraction carries crisp lashes/pores without dark shadow halos around eyes/nose/mouth; replaced YCbCr std-stretching on non-skin features with mean-offset skin matching + skin-probability gating (`srcSkinW`) and strong Target `dstLow` skin anchoring so lips stay natural and cheeks match Target skin seamlessly.
- **Forehead / Bangs Occlusion Shield:** Extended foreground hair/glasses shielding across the eyebrow & upper-bridge region (`uv.y < 0.365`) so Target bangs remain naturally in front of swapped eyebrows.
- **Studio Viewport & Safe-Area Fixes:** Fixed Before/After split rendering (`drawWithContent` + `clipRect`) so the swapped image is never squished horizontally, added `statusBarsPadding()`/`navigationBarsPadding()` to prevent top-bar status clipping, and fixed single-line `"Side"` picker card formatting.

## [0.6.0] - Build 7 — 2026-11-22 (Feature-Only 33-Anchor Engine & Slider-Free Studio UI)
### Changed
- **Feature-Only 3D Metric Extraction (Zero Oval Cut-Out):** Replaced full-oval head pasting with a 33-anchor anatomical contour mesh (`29x33`, `957` vertices) and Gaussian RBF metric deformation so eyebrows, eyelids, nose bridge/tip/nostrils, and lips lock onto the Target's exact facial contours while preserving the Target's head shape, hairline, ears, and jawline.
- **Target-Locked Local Skin Integration:** Added `featureCore` weighting and wide multi-scale target skin low-frequency anchoring in both GLES 3.0 shaders and the CPU renderer so surrounding cheek/bridge transitions match Target skin seamlessly without halos or ghosting.
- **Clean Auto-Calibrated Studio UI:** Removed broken homepage tuning sliders, locked optimal background engine constants (`skinMatch=0.94`, `relight=0.85`, `sharpness=1.12`, `feather=0.72`, `occlusion=0.78`), and refreshed the TurboSwap viewport with drag-to-compare and instant Original/Swapped toggle.

## [0.5.1] - Build 6 — 2026-11-22 (Hotfix: Startup Crash Fix & TurboSwap Rebrand)
### Fixed
- **Root-Cause Startup Crash Fix:** Disabled `android.enableR8.fullMode` (`false`) and added explicit ProGuard keep rules for `ComponentRegistrar` (`CommonComponentRegistrar`, `VisionCommonRegistrar`) and `androidx.startup.Initializer` constructors (`<init>()`), which R8 full-mode had stripped—causing `MlKitInitProvider` to crash with `NoSuchMethodException` on app open.
- Removed overly aggressive `kotlin/**` and `META-INF/*.kotlin_module` packaging exclusions.
- Added defensive `try/catch` guards around native warm-up, EGL context cleanup, and ML Kit detection.

### Changed
- Rebranded app name to **TurboSwap** and package/application ID to **`com.neroturbo.swap`** (including JNI C++ symbols `Java_com_neroturbo_swap_engine_NativeEngine_*` and gallery export path `Pictures/TurboSwap`).

## [0.5.0] - Build 5 — 2026-11-22 (Phase 4: Release Optimization, Static STL & APK Build)
### Changed & Optimized
- Verified Debug APK (`app-debug.apk`) compilation with zero C++/Kotlin errors; custom `libhybrid_swap_jni.so` engine footprint is ~90 KB.
- Switched NDK STL to `c++_static` (eliminating `1.25 MB` `libc++_shared.so`) and stripped redundant `META-INF/androidx/**` artifacts.
- Configured R8 full-mode shrinking + resource shrinking (`isMinifyEnabled = true`, `isShrinkResources = true`) for compact `arm64-v8a` Release APK.
- Tuned Gradle (`-Xmx800m`, `in-process` Kotlin compiler, single-job CMake pool) for reliable builds on low-RAM hosts.

## [0.4.0] - Build 4 — 2026-11-22 (Phase 3: Android App UI, Hardware Gate & Changelog Sync)
### Added
- Built Kotlin + Jetpack Compose Material 3 studio UI (`SwapStudioScreen.kt`, `AboutScreen.kt`, `MainActivity.kt`) targeting Android 11–17 (`minSdk 30`, `targetSdk 37`, `arm64-v8a` only).
- Added `HardwareGuard` validating Android 11–17, ≥ 4 GB RAM, and **Snapdragon / MediaTek / Exynos** SoCs.
- Added `HybridLandmarkBridge` (ML Kit Face Detection 16.1.7) fused with C++ rotation-invariant alignment, background pick-time pre-analysis, Before/After split slider, **3-Point Manual Rescue** tap overlay, tuning controls, and MediaStore PNG export.
- Added **About** screen housing credits, copyright, license & third-party notices, hardware diagnostics, and live `changelog.json`.
- Added Gradle tasks `bumpPatch`, `bumpMinor`, and `syncChangelogJson` in `app/build.gradle.kts`.

## [0.3.0] - Build 3 — 2026-11-22 (Phase 2: OpenGL ES 3.0 GPU Pipeline & JNI Bridge)
### Added
- Implemented persistent offscreen `GlRenderer` (`gpu/gl_renderer.*`) with background `EGLContext` pre-warming and automatic SoC GPU tier detection (**Adreno** / **Mali & Immortalis** / **Xclipse**).
- Implemented GLSL ES 3.00 4-pass render graph: target low-frequency skin suppression blur, hardware `GL_DEPTH_TEST` 3D mesh rasterization, 9-band Spherical Harmonics relighting, YCbCr frequency-separated skin match, and foreground occlusion shield.
- Implemented zero-copy `AndroidBitmap_lockPixels` JNI bridge (`jni/native_bridge.cpp`) with automatic CPU fallback if EGL is unavailable.
- Configured `CMakeLists.txt` for `arm64-v8a` (`-O3`, `-ffast-math`, section GC + symbol stripping) for minimal `.so` footprint.

## [0.2.0] - Build 2 — 2026-11-22 (Phase 1: Hybrid Core C++17 Engine Verified)
### Added
- Built portable C++17 3D Morphable Base Mesh (`face_mesh_3d.*`, 725 vertices, 1,344 triangles) with anatomical zone masks, UV coordinates, and symmetry map.
- Built `HybridAligner` (`hybrid_aligner.*`) with rotation-invariant skin moment analysis, YCbCr skin probability, and gradient-snap anchor refinement.
- Built `PoseSolver3D` (`pose_solver_3d.*`) using Gauss-Newton 3D PnP + Levenberg-Marquardt regularization and **3-Point Manual Rescue** solver.
- Built `RelightAndBlend` (`relight_and_blend.*`) with source UV extraction, grazing-angle symmetry mirroring, 2-layer Frequency Separation, 9-band Spherical Harmonics 3D relighting, YCbCr skin transfer, and Foreground Occlusion Shield.
- Verified in sandbox host test (`tests/engine_test.cpp`):
  - 35° roll + 48° yaw target fit at `1.21 px` residual (`0.92 ms` solve, `89.46 ms` 1024px CPU render).
  - 71.6° extreme profile **3-Point Rescue** (zero ML) at `0.41 px` residual (`31.79 ms` render).

## [0.1.0] - Build 1 — 2026-11-22 (Phase 0: Architecture & Roadmap Lock)
### Added
- Locked master engineering roadmap (`ROADMAP.md`) for the **Zero-ONNX Hybrid 3D+2D Face Swap Engine**.
- Defined strict target hardware matrix:
  - **OS**: Android 11 (API 30) to Android 17 (API 37), `arm64-v8a` only.
  - **Memory**: Minimum 4 GB RAM enforced with zero-copy native ring buffer pool (< 220 MB peak).
  - **Chipsets**: Qualcomm Snapdragon (Adreno), MediaTek (Mali / Immortalis), and Samsung Exynos (Xclipse / Mali).
- Established `version.properties` (`0.1.0`, `BUILD=1`) and automated SemVer + build bump policy.
- Created project `README.md` with author credits, copyright, license framework, and engine design specs.

---

## Planned Phase Milestones (Preview)

### [0.2.0] - Build 2+ (Phase 1: Hybrid Core C++17 Engine & Native Harness)
- Portable C++17 3D Morphable Base Mesh (~1,500–2,500 vertices, canonical UV + left/right symmetry map).
- Rotation-invariant coarse angle aligner (`0°, ±45°, ±90°, ±135°, 180°`) + hybrid landmark refinement.
- Fast Gauss-Newton 3D PnP pose solver + **3-Point Manual Rescue** for extreme tilts and ~10% visibility cases.
- Source UV unwrapping, symmetry texture mirroring, and 2-layer Frequency Separation (Low-Freq tone/illumination + High-Freq pores/lashes/brows).
- Spherical Harmonics (9-band SH) 3D relighting solver + C++ host test harness verification.

### [0.3.0] - Build 3+ (Phase 2: Snapdragon / MediaTek / Exynos OpenGL ES 3.0 GPU Pipeline)
- Hot-standby background engine daemon (`EGLContext` + pre-compiled GLSL shaders + buffer arena pre-warmed at launch).
- SoC profiler & tuner for **Adreno** (Snapdragon), **Mali/Immortalis** (MediaTek), and **Xclipse/Mali** (Exynos), plus 4 GB RAM gate.
- 4-Pass GPU Render Graph (`< 400 ms` on Generate tap, well under 2s target):
  1. Target inner-feature skin-fill eraser (zero ghosting/bleed-through).
  2. 3D Z-buffered UV mesh render + SH 3D relighting.
  3. CIELAB/YCbCr frequency-separated skin match + foreground occlusion shield (hair/glasses/hands).
  4. 4-level GPU Laplacian pyramid seamless blend.

### [0.4.0] - Build 4+ (Phase 3: Android App UI, Instant Swap Flow & About/Credits)
- Kotlin + Jetpack Compose UI with Source Picker (optional multi-angle side slot) & Target Picker with background pre-analysis.
- Sub-2-second **Generate** button flow + interactive Before/After split slider + tuning drawer.
- Auto-suggested **3-Point Manual Rescue** overlay for extreme angles/occlusions.
- **About Screen** displaying author credits, copyright, license, live SoC/RAM telemetry, and synced in-app Changelog.

### [0.5.0] - Build 5+ (Phase 4 & 5: APK Build, Low-RAM Gradle Optimization, Debug & Benchmark Suite)
- Side-by-side latency & memory telemetry vs. ONNX baseline (pre-analysis ms, Generate ms, peak RAM, APK MB).
- Gradle low-RAM build tuning (`-Xmx768m`, `--max-workers=1`, external `/tmp` SDK/NDK cache to preserve 128 MB workspace).
- Full APK compilation, error debugging, crash-fix patch cycles (`0.5.x`), and R8 release verification.
