<p align="center">
  <img src="assets/brand/banner.jpg" alt="TurboSwap Banner" width="100%" />
</p>

# TurboSwap

**On-device AI face-swap studio for Android — 100% offline, zero subscriptions, zero cloud uploads.**

[![Platform](https://img.shields.io/badge/Platform-Android%2011%2B%20(arm64--v8a)-3DDC84?logo=android&logoColor=white)](#requirements) [![Flutter](https://img.shields.io/badge/Flutter-3.50%2B-02569B?logo=flutter&logoColor=white)](#building-from-source) [![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE) [![Offline](https://img.shields.io/badge/100%25-Offline%20On--Device-FF6B6B)](#why-turboswap)

TurboSwap runs neural face detection, face swapping, face parsing, and face restoration **entirely on your phone** — no servers, no accounts, no watermarks, and no internet connection required once your models are imported.

---

## Why TurboSwap?

- **100% Offline & Private:** Zero servers, zero telemetry (`ORT_DISABLE_TELEMETRY=1`, `TelemetryInitializer` removed, `usesCleartextTraffic="false"`, `allowBackup="false"`). Your photos and videos never leave your device.
- **Native C++17 & OpenGL ES 3.0 Pipeline:** Custom CIELAB color matching and 5-level ROI Laplacian blending paired with **ONNX Runtime** and **Google ML Kit** face detection.
- **Two Dedicated Video Engines:** Choose **Video** for maximum quality or **V2** for faster rendering.

---

## Detailed Features

| Tab | Capabilities |
| --- | --- |
| **Studio** | Single & group-shot photo swapping, per-face source assignment, manual rescue landmarks, mask brushing, color/lighting controls, and high-res export. |
| **Video** | Higher-quality full-clip rendering with trim range, live side-by-side before/after preview, face lock, and H.264 / HEVC / GIF export. |
| **V2** | Faster video renderer with its own tracker, occlusion handling, mouth/eye-band preservation, and multi-face lock (up to 3 faces). |
| **Gallery** | Private encrypted Vault protected by a **PBKDF2-HMAC-SHA256** (32,000 iterations) PIN, optional biometric unlock, PDF Lookbook export, and **AES-256-GCM** `.tsvault` encrypted backups. |
| **Models** | Import and verify user-supplied `.onnx` models and V2 `.zip` archives with SHA-256 checks. No `.onnx` weights are bundled. |
| **Settings** | Execution provider selection, storage/ORT cache management, and safe diagnostics (`LabDrift`). |
| **Lab** | On-device instrumentation: provider benchmarks, ONNX Runtime node traces, and mask inspection. |
| **About** | Version/build info, changelog, and full third-party & model license notices. |

---

## Measured Benchmark

Measured on a **Snapdragon 8-series** phone on a **10.2 s 720p clip (424 frames)**:
- **Throughput:** **9.02 fps** (**100% swap coverage**, **0 frames skipped**)
- **Per-frame breakdown:** **~111 ms/frame** total (detection **33 ms**, model inference **22 ms**, blend **10 ms**)

*Note: Single-device, single-clip measurement; other devices, resolutions, and model stacks will vary.*

---

## Quick Start

1. **Install** the signed `arm64-v8a` APK from [Releases](../../releases).
2. **Import Models** in the **Models** tab (TurboSwap does not bundle `.onnx` weights).
3. **Swap:** Pick a source face and a target photo or video in **Studio**, **Video**, or **V2**.

---

## Requirements

- **OS:** Android 11+ (`minSdk 30`), `arm64-v8a`
- **Hardware:** **Snapdragon 778G** (or equivalent Exynos / MediaTek Dimensity) and **4 GB+ RAM** (rendering can use up to **~2 GB peak RAM**)

---

## Architecture

```text
Flutter UI (Material 3)
  └── MethodChannel / EventChannel
        └── Kotlin Engine (MediaCodec, VaultSecurity, ModelHubManager, V2 Pipeline)
              ├── ONNX Runtime (Android) + Google ML Kit Face Detection
              └── JNI → C++17 & GLES 3.0 Compositor (CIELAB color match, 5-level Laplacian blend)
```

---

## Building from Source

```bash
python3 scripts/check_changelog_current.py
flutter pub get
flutter build apk --release --target-platform android-arm64
```

Output APK: `build/app/outputs/flutter-apk/app-release.apk`

---

## Credits & Attributions

- **V2 Engine Lineage:** Forked/adapted from **MobileFaceSwap (Seanseattle)** (Apache-2.0 — see [V2-Swap-NOTICE.txt](android/app/src/main/assets/licenses/V2-Swap-NOTICE.txt) and [V2-Swap-Apache-2.0.txt](android/app/src/main/assets/licenses/V2-Swap-Apache-2.0.txt)).
- **Model Families (user-supplied, not bundled):** InsightFace / ArcFace, SimSwap, HiFiFace, FaceFusion, HyperSwap, BiSeNet (OpenMMLab), XSeg (DeepFaceLab / CountFloyd), GPEN, GFPGAN (TencentARC), and SPAN.
- **Runtimes & Libraries:** Flutter & Dart SDK, ONNX Runtime, Google ML Kit Face Detection, AndroidX / Jetpack, `kotlinx.coroutines`, `material_ui`, and bundled SIL OFL 1.1 fonts.

---

## License & Synthetic Media Notice

- **Source Code:** Licensed under [Apache-2.0](LICENSE) (Flutter/Dart, Kotlin/Java, C++).
- **Model Weights & Third-Party Libraries:** Governed by their own upstream terms — see [THIRD_PARTY_NOTICES.txt](android/app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt) and [MODEL_LICENCES.txt](android/app/src/main/assets/licenses/MODEL_LICENCES.txt).
- **Synthetic Media:** Outputs are AI-generated face replacements. Disclose synthetic media when sharing and respect consent, publicity, and local laws.
