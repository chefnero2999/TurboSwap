<p align="center">
  <img src="assets/brand/banner.jpg" alt="TurboSwap Banner" width="100%" />
</p>

<h1 align="center">TurboSwap</h1>

<p align="center">
  <strong>Studio-grade AI face swap on Android — 100% offline, zero subscriptions, zero cloud uploads.</strong>
</p>

<p align="center">
  <a href="#requirements"><img src="https://img.shields.io/badge/Platform-Android%2011%2B%20(arm64--v8a)-3DDC84?logo=android&logoColor=white" alt="Platform" /></a>
  <a href="#building-from-source"><img src="https://img.shields.io/badge/Flutter-3.50%2B-02569B?logo=flutter&logoColor=white" alt="Flutter" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache%202.0-blue.svg" alt="License" /></a>
  <a href="#security--privacy-by-design"><img src="https://img.shields.io/badge/100%25-Offline%20On--Device-FF6B6B" alt="Offline" /></a>
</p>

---

## Two Video Engines, One Studio

- **Studio (Photos):** Single & group-shot face swapping with per-face source assignment, manual rescue landmarks, mask brushing, and color/lighting controls.
- **Video Tab (Max Quality):** Full-clip rendering with trim range, live side-by-side before/after preview, face lock, and H.264 / HEVC / GIF export.
- **V2 Tab (Max Speed):** Fast video renderer with its own tracker, occlusion handling, mouth/eye-band preservation, and multi-face lock (up to 3 faces).

---

## Measured Performance

> **Snapdragon 8-series · 10.2 s 720p clip (424 frames)**

| Metric | Measured Result |
| --- | --- |
| **Throughput** | **9.02 fps** |
| **Swap Coverage** | **100%** (`0` frames skipped) |
| **Per-Frame Breakdown** | **~111 ms/frame** (Detection `33 ms` · Inference `22 ms` · Blend `10 ms`) |

*Single-device, single-clip benchmark; other devices, resolutions, and model stacks will vary.*

---

## Cloud Apps vs. TurboSwap

| | Typical Cloud Apps | **TurboSwap** |
| --- | --- | --- |
| **Privacy** | Uploads your face & videos to remote servers | **100% on-device** — works in airplane mode |
| **Cost** | \$10–\$30/month subscriptions | **Free & open-source** |
| **Wait Time** | Server queues & rate limits | **Instant** — ~9 fps on Snapdragon 8-series |
| **Telemetry** | Analytics & tracking SDKs | **Zero telemetry** (`ORT_DISABLE_TELEMETRY=1`) |
| **Storage** | Unencrypted camera roll | **Encrypted Vault** (PIN + Biometric + AES-256-GCM) |

---

## Security & Privacy by Design

- **Encrypted Gallery Vault:** Protected by a **PBKDF2-HMAC-SHA256** (32,000 iterations) PIN, optional biometric unlock, PDF Lookbook export, and **AES-256-GCM** `.tsvault` encrypted backups.
- **Hardened Android Manifest:** `allowBackup="false"`, `usesCleartextTraffic="false"`, and ONNX Runtime's `TelemetryInitializer` removed.
- **Bring-Your-Own-Models:** TurboSwap **does not bundle `.onnx` weights** — import and verify your own models in **Models Hub** with SHA-256 checks.

---

## Inside All 8 Tabs

| Tab | What it does |
| --- | --- |
| **Studio** | Photo swapping, group-shot per-face assignment, mask brushing, and color/lighting controls. |
| **Video** | Higher-quality video rendering with trim, live side-by-side preview, and H.264 / HEVC / GIF export. |
| **V2** | Faster video renderer with its own tracker, occlusion handling, and multi-face lock. |
| **Gallery** | Private encrypted Vault (PIN + biometric + `.tsvault` backups + PDF Lookbook). |
| **Models** | Import and verify `.onnx` models and V2 `.zip` archives. |
| **Settings** | Execution providers, storage/ORT cache management, and safe diagnostics (`LabDrift`). |
| **Lab** | On-device instrumentation: provider benchmarks, ONNX node traces, and mask inspection. |
| **About** | Version/build info, changelog, and full third-party & model license notices. |

## Screenshots

Real device captures from a physical Android phone (1080×2400, `com.neroturbo.swap` v1.1.0.46 /
build 135), shown in the same left-to-right order as the bottom tab bar: Studio → Video → V2 →
Gallery → Models → Settings → Lab → About. Each image is the tab in its steady state — no personal
photos, videos or vault contents (the Gallery tab is the empty state by design, so it shows exactly
that). Tap any image to open the full-resolution original.

<table cellspacing="4" cellpadding="4" border="0" align="center">
<tr>
<td align="center" valign="top"><a href="assets/screenshots/studio.jpg"><img src="assets/screenshots/thumbs/studio.jpg" alt="TurboSwap — Studio" width="170" height="378"></a><br><strong>Studio</strong></td>
<td align="center" valign="top"><a href="assets/screenshots/video.jpg"><img src="assets/screenshots/thumbs/video.jpg" alt="TurboSwap — Video" width="170" height="378"></a><br><strong>Video</strong></td>
<td align="center" valign="top"><a href="assets/screenshots/v2.jpg"><img src="assets/screenshots/thumbs/v2.jpg" alt="TurboSwap — V2" width="170" height="378"></a><br><strong>V2</strong></td>
<td align="center" valign="top"><a href="assets/screenshots/gallery.jpg"><img src="assets/screenshots/thumbs/gallery.jpg" alt="TurboSwap — Gallery" width="170" height="378"></a><br><strong>Gallery</strong></td>
</tr>
<tr>
<td align="center" valign="top"><a href="assets/screenshots/models.jpg"><img src="assets/screenshots/thumbs/models.jpg" alt="TurboSwap — Models" width="170" height="378"></a><br><strong>Models</strong></td>
<td align="center" valign="top"><a href="assets/screenshots/settings.jpg"><img src="assets/screenshots/thumbs/settings.jpg" alt="TurboSwap — Settings" width="170" height="378"></a><br><strong>Settings</strong></td>
<td align="center" valign="top"><a href="assets/screenshots/lab.jpg"><img src="assets/screenshots/thumbs/lab.jpg" alt="TurboSwap — Lab" width="170" height="378"></a><br><strong>Lab</strong></td>
<td align="center" valign="top"><a href="assets/screenshots/about.jpg"><img src="assets/screenshots/thumbs/about.jpg" alt="TurboSwap — About" width="170" height="378"></a><br><strong>About</strong></td>
</tr>
</table>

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

- **OS:** Android 11+ (`minSdk 30`), `arm64-v8a`
- **Hardware:** **Snapdragon 778G** (or equivalent Exynos / MediaTek Dimensity) and **4 GB+ RAM** (rendering can use up to **~2 GB peak RAM**)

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
