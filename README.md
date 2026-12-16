# TurboSwap

**On-device AI face-swap studio for Android (`arm64-v8a`) — 100% offline, zero servers, zero uploads.**

[![Platform](https://img.shields.io/badge/Platform-Android%2011%2B%20(arm64--v8a)-3DDC84?logo=android&logoColor=white)](#requirements)
[![Flutter](https://img.shields.io/badge/Flutter-3.50%2B-02569B?logo=flutter&logoColor=white)](#building-from-source)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

TurboSwap runs neural face swapping, face parsing, and restoration entirely on your phone using **Flutter (Material 3)**, **Kotlin**, **ONNX Runtime**, and a custom **C++17 / OpenGL ES 3.0** compositor.

---

## Features

| Tab | Purpose |
| --- | --- |
| **Studio** | Photo face-swapping with group-shot per-face assignment, mask brushing, and color/lighting controls. |
| **Video** | Full-clip video rendering with trim, live side-by-side preview, and H.264 / HEVC / GIF export. |
| **V2** | Fast, full-featured video renderer with its own tracker, occlusion handling, and face-lock. |
| **Gallery** | Private encrypted Vault (PBKDF2-HMAC-SHA256 PIN + AES-256-GCM `.tsvault` export, optional biometric unlock). |
| **Models** | Import and verify user-supplied `.onnx` models and V2 archives. No weights are bundled. |
| **Settings** | Execution providers, storage/ORT cache management, and safe diagnostics (`LabDrift`). |
| **Lab** | On-device instrumentation: provider benchmarks, ONNX node traces, and mask inspection. |
| **About** | Version/build info, changelog, and full third-party/model license notices. |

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

## Requirements

- **Device:** Android 11+ (`minSdk 30`), `arm64-v8a`, 4 GB+ RAM recommended for video.
- **Models:** TurboSwap **does not bundle `.onnx` model weights**. Import your own models in **Models Hub** before rendering.

---

## Building from Source

1. **Prerequisites:** Flutter SDK (`3.50+`), JDK 21, Android SDK (`compileSdk 37`, NDK `28.2.13676358`, CMake `3.22.1`).
2. **Verify changelog & build:**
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

## Licensing & Synthetic Media Notice

- **Application Source Code:** Licensed under [Apache-2.0](LICENSE) (Flutter/Dart, Kotlin/Java, C++).
- **Model Weights & Third-Party Libraries:** **Not** covered by Apache-2.0. See [THIRD_PARTY_NOTICES.txt](android/app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt) and [MODEL_LICENCES.txt](android/app/src/main/assets/licenses/MODEL_LICENCES.txt).
- **Synthetic Media:** Outputs are AI-generated face replacements. Disclose synthetic media when sharing and respect consent, publicity, and local laws.
