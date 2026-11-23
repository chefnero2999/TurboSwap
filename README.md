# TurboSwap — Flutter Material 3 + Hybrid Neural & GLES 3.0 ROI Face Swap Studio for Android

An on-device Android (`arm64-v8a`) face-swap studio (`com.neroturbo.swap`) pairing a **Flutter + Material 3 UI** with a **Hybrid Neural ONNX Runtime engine (`ArcFace-R50` + `CrossFace` + `HiFiFace-256` + `BiSeNet ResNet-18` + `GPEN-BFR-256`)** and a **custom C++17 CIELAB compositor + OpenGL ES 3.0 5-Level ROI Laplacian Pyramid**.

---

## Credits, Copyright & Third-Party Licenses

- **Author / Creator:** TurboSwap Author
- **Copyright:** `Copyright (c) 2026 TurboSwap Author. All Rights Reserved.`
- **Open-Source Runtimes & Models Integrated:**
  - **Flutter & Material 3:** BSD-3-Clause License — Google LLC (`https://flutter.dev`).
  - **Microsoft ONNX Runtime (`onnxruntime-android 1.32.0`):** MIT License — Copyright (c) Microsoft Corporation (`https://github.com/microsoft/onnxruntime`).
  - **BiSeNet ResNet-18 Face Parsing (`yakhyo/face-parsing`):** MIT License.
  - **HiFiFace (`hififace_unofficial_256`):** GuijiAI / HiFiFace research model weights (via FaceFusion models-3.1.0).
  - **InsightFace ArcFace (`arcface_w600k_r50`):** InsightFace Non-Commercial Research License — Copyright (c) InsightFace / Jia Guo et al. (`https://github.com/deepinsight/insightface`).
  - **FaceFusion CrossFace Converter (`crossface_hififace`) & GPEN-BFR-256:** FaceFusion Model Pack (`https://huggingface.co/facefusion`).
  - **Google ML Kit Face Detection (`16.1.7`):** Google APIs Terms & Apache License 2.0.
  - **AndroidX & Khronos OpenGL ES 3.0:** Apache License 2.0 / MIT.

---

## Hybrid Architecture Overview (`v0.9.0`)

1. **Lean APK + Models Download Hub (`ModelHubManager`):** Zero `.onnx` weights are bundled inside the APK. On first launch (or via the persistent **Models** tab), the app downloads required models directly from Hugging Face (`facefusion`) or a custom mirror URL with HTTP `Range` resume, or imports local `.onnx` files into `filesDir/onnx_models/`.
2. **Sub-Pixel Accurate 5-Point & 103-Anchor Alignment (`HybridLandmarkBridge`):** Uses ML Kit `PERFORMANCE_MODE_ACCURATE` with multi-face area sorting (supporting tap-to-pick in group photos), sub-pixel eye-contour centroids, outer lip-corner contours, `±45°..180°` rotated-face fallback, and **3-Point Manual Rescue**.
3. **Zero-Drift Identity & Neural Synthesis (`NeuralFaceEngine`):** Warps faces via C++ JNI (`arcface_112_v2`, `mtcnn_512`, `arcface_128`), executes `ArcFace-R50` + FP16/FP32 `CrossFace` (with optional Side-angle blend and `Identity Blend` ratio), and synthesizes `HiFiFace-256` with XNNPACK/ARM64 NEON acceleration.
4. **Semantic Occlusion Shield & HD Face Restore:** Optionally runs `bisenet_resnet_18` (`512×512`) to protect eyeglasses, hair/bangs, hats, and clothing from being overwritten, plus `gpen_bfr_256` (`256×256`) for crisp eyes, lashes, and skin detail.
5. **16-Tap Catmull-Rom GLES 3.0 ROI Pyramid & Full-Res Save:** Pre-smooths neural masks with border RGB clamping (zero halos), warps via 16-tap Catmull-Rom bicubic + luminance-only adaptive micro-sharpening, matches local `CIELAB` tone/contrast, transfers `lv=0` skin-gated pores, and exports at full native target resolution.

---

## Building Offline Quantized Model Packs (Optional Mirror)

To build quantized INT8/FP16 packs (`dist_models/`) for hosting on a custom mirror or importing locally:

```bash
python3 scripts/prepare_models.py
```

Building the lean Android APK:

```bash
flutter build apk --release --target-platform android-arm64
```

---

## Supported Devices & Requirements

| Requirement | Specification |
|---|---|
| **Platform** | Android Only (`arm64-v8a`) |
| **OS Version** | Android 11 (API 30) to Android 17 (API 37) |
| **Minimum RAM** | 4 GB RAM |
| **Supported SoCs** | Qualcomm Snapdragon (Adreno) · MediaTek (Mali / Immortalis) · Samsung Exynos (Xclipse / Mali) |
