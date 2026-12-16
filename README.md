<p align="center">
  <img src="assets/brand/banner.jpg" alt="TurboSwap Banner" width="100%" />
</p>

# TurboSwap

### **Studio-grade AI face swap on your Android phone — 100% offline, zero subscriptions, zero cloud uploads.**

[![Platform](https://img.shields.io/badge/Platform-Android%2011%2B%20(arm64--v8a)-3DDC84?logo=android&logoColor=white)](#requirements)
[![Flutter](https://img.shields.io/badge/Flutter-3.50%2B-02569B?logo=flutter&logoColor=white)](#building-from-source)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)
[![Offline](https://img.shields.io/badge/100%25-Offline%20On--Device-FF6B6B)](#why-turboswap)

> Cloud face-swap apps charge **$10–$30/month**, slap watermarks on your clips, make you wait in server queues, and upload your private photos to someone else's servers.
> **TurboSwap runs everything locally on your phone** — once your models are imported, it works anywhere, even in airplane mode.

---

## Why TurboSwap?

- **100% On-Device & Private:** Zero servers, zero accounts, zero telemetry. Your photos and videos never leave your phone.
- **Fast Native Pipeline:** Custom **C++17 + OpenGL ES 3.0** compositor (CIELAB color matching + 5-level ROI Laplacian blending) paired with **ONNX Runtime** and **Google ML Kit**.
- **Two Video Engines:**
  - **Video Tab:** Higher-quality full-clip rendering (slower) with trim, live side-by-side preview, and H.264 / HEVC / GIF export.
  - **V2 Tab:** Faster video renderer (slightly lower quality than Video) with its own tracker, occlusion handling, and multi-face lock.
- **Encrypted Private Vault:** Built-in **Gallery Vault** protected by PBKDF2-HMAC-SHA256 PIN, optional biometric unlock, and AES-256-GCM `.tsvault` encrypted backups.

---

## Inside the App

| Tab | What it does |
| --- | --- |
| **Studio** | Photo face-swapping with group-shot per-face assignment, mask brushing, and color/lighting controls. |
| **Video** | Higher-quality video rendering (slower) with trim, live side-by-side preview, and H.264 / HEVC / GIF export. |
| **V2** | Faster video renderer (slightly lower quality) with its own tracker, occlusion handling, and face-lock. |
| **Gallery** | Private encrypted Vault (PIN + biometric lock + `.tsvault` encrypted export). |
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

## Requirements & Installation

- **Device:** Android 11+ (`minSdk 30`), `arm64-v8a`.
- **Minimum Hardware:** **Snapdragon 778G** (or equivalent Exynos / MediaTek Dimensity) and **4 GB+ RAM** (the app can use up to **~2 GB peak RAM** during rendering).
- **Models:** TurboSwap **does not bundle `.onnx` model weights**. Download/import your own models in **Models Hub** before rendering.
- **APK:** Grab the latest signed `arm64-v8a` APK from **GitHub Releases** (once published) or build from source below.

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

## Licensing & Synthetic Media Notice

- **Application Source Code:** Licensed under [Apache-2.0](LICENSE) (Flutter/Dart, Kotlin/Java, C++).
- **Model Weights & Third-Party Libraries:** **Not** covered by Apache-2.0. See [THIRD_PARTY_NOTICES.txt](android/app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt) and [MODEL_LICENCES.txt](android/app/src/main/assets/licenses/MODEL_LICENCES.txt).
- **Synthetic Media:** Outputs are AI-generated face replacements. Disclose synthetic media when sharing and respect consent, publicity, and local laws.
