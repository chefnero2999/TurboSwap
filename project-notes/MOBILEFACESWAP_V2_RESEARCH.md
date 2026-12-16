# MobileFaceSwap V2 — isolated feasibility notes

Status: isolated host-only Paddle inference and experimental ONNX conversion passed synthetic numerical tests. The converted prototype has NOT been tested with actual faces, integrated into TurboSwap, or tested on Android. Build 0.17.3+24 includes a separate V2 tab that clearly marks MobileFaceSwap unavailable and has a disabled render control.

## Official reference
- Repository and code license: https://github.com/Seanseattle/MobileFaceSwap (Apache-2.0 for repository code). The pretrained weights and third-party components require separate rights verification; do not assume the code license covers them.
- Original dependencies include PaddlePaddle 2.1.2 and InsightFace 0.2.1.
- Reference pipeline: five-point alignment, source ArcFace embedding plus identity feature map, identity-specific U-Net weight generation, 224×224 target face inference, predicted mask and inverse-warp blending. Source: https://raw.githubusercontent.com/Seanseattle/MobileFaceSwap/master/video_test.py and https://raw.githubusercontent.com/Seanseattle/MobileFaceSwap/master/models/model.py
- The paper's mobile FPS result is not a TurboSwap end-to-end measurement: https://cdn.aaai.org/ojs/20203/20203-13-24216-1-2-20220628.pdf

## Download inspection
- Downloaded the archive linked by the official README into disposable `/var/tmp/turboswap-mobilefaceswap-research/checkpoints.tar`; not part of the persistent workspace or app. Temporary files can disappear.
- Archive length: 569,453,568 bytes; SHA-256: `8e45272de4cc55d64294d282bb7605343a406696a05209203065aa1b51aed58e`. This is an observed checksum, not an author-published authenticity verification.
- Listed contents: `MobileFaceSwap_224.pdparams` (82,834,948 bytes); `arcface.pdparams` (209,017,341 bytes); `landmarks/glintr100.onnx` (260,665,334 bytes); `landmarks/scrfd_10g_bnkps.onnx` (16,923,827 bytes); plus metadata. No license/readme/notice entry appeared in the archive listing. No conclusion about the legal status of individual files follows from that absence.
- Two `.pdparams` files were extracted by explicit member name into disposable temporary storage. Loading serialized checkpoints can execute code. Subsequent runs used an unprivileged user/mount/network namespace, a chroot with read-only reference/tools, no workspace mount, and no network; `/out` was a temporary writable directory. This is defense in depth, not a guarantee against all sandbox escapes.

## Host conversion and numerical feasibility probes
- Pinned reference repository commit `29552474c2f621c27818ff7fc32447e1a60a96fb`. Official dependency is Paddle 2.1.2; the host tests used newer Paddle 3.3.1 and Paddle 3.0.0, so equivalence to the original environment is not yet established.
- In an isolated host CPU run, the reference model loaded the official ArcFace and MobileFaceSwap parameters. With synthetic source inputs A, B, A and a synthetic target, images and masks were finite; repeated A matched exactly. These are not photographs and are not a visual-quality test.
- Exported three experimental ONNX graphs with Python 3.11, Paddle 3.0.0 and Paddle2ONNX 2.1.0: identity network (~200 MiB), identity-weight predictor (~80 MiB), and a custom dynamic-weight swap graph (~368 KiB). Only temporary storage contains the model artifacts. Architecture adaptation is in `experiments/mobilefaceswap/swap_export.py`; it is not an official published ONNX conversion.
- ONNX Runtime 1.32.0 CPU versus Paddle synthetic checks passed: predictor 18 outputs, largest absolute difference about 1.2e-6; dynamic swap image about 2.33e-6 and mask about 4.92e-6; identity embedding about 2.15e-6 and feature map about 1.35e-6. A three-stage identity/predictor/swap test on two synthetic sources A/B/A also passed: maximum image difference 2.39e-7, mask 4.40e-7, and repeated A identical. All results are for the specific synthetic cases and runtime used, not proof of general model parity.
- Predictor export attempted an optional optimizer install despite `enable_optimize=False`; the network-isolated sandbox blocked it and the converter reported skipping constant folding. The resulting ONNX passed checker and CPU tests. Reproducible scripts are under `experiments/mobilefaceswap/`; model artifacts and runtime environments are disposable and excluded.
- Not yet validated: real source/target images; detector, five-point alignment, input normalization and colors; inverse-warp mask blending; Android ONNX Runtime/operator/provider compatibility; memory, installation size, performance or model rights. An isolated `/proc`-less host can affect CPU feature detection, so the timings are not useful speed benchmarks.

## Proposed gates before a working V2
1. Establish exact terms/provenance for every weight and dependency; keep models and research artifacts out of the release until permitted.
2. Reproduce official Paddle inference in an isolated environment, with test images and at least two source identities; record reference outputs.
3. Prototype conversion, verify image and mask numerically against the reference, and explicitly test switching source identity and switching back.
4. Verify Android CPU runtime behavior, memory and source setup cost. Match alignment, normalization, colors and blending. Compare like-for-like end-to-end FPS and visible quality on the actual device; no assumed FPS gain.
5. Add a dedicated V2 bottom destination with its own state, controls, metrics and feature availability; preserve existing routes and engine. Until gates pass, label V2 unavailable rather than presenting a fake render button. Six existing tab indices and small-screen navigation width need careful handling.
6. Optional info agent: opt-in, capped/clearable local per-job aggregate summaries only, no images/videos, no per-frame disk logging or added inference; completed/cancelled separately; comparable settings and sample counts; speed is not quality, no auto-switching. Measure its overhead.

## Other next-build work
- Build 0.17.3+24 pins the video consumer/encoder lifecycle to one thread across coroutine suspension and checks EGL/GL/shader failures. This addresses a plausible black-output mechanism but the cause and fix remain unproven without a short affected MP4 and device tests.
- The post-save/cancel button layout update and 1–20 neural reuse control with above-6 warning are included; default 3 and the 1–6 algorithm are preserved. Build and static validation passed; device validation remains outstanding.
- V2 is a disabled, separate experimental destination, not MobileFaceSwap inference. No weights are bundled. The optional metrics agent has not been implemented.
- Sustained v0.17 vs v0.16 performance remains unmeasured; Gallery FLAG_SECURE remains in place. Per the user's explicit confirmation, the v0.16.0 and v0.17.0 APKs were removed after verification of the retained v0.17.2 fallback.
- Build artifact: `releases/TurboSwap-v0.17.3-build24-arm64-video-v2-test.apk`; SHA-256 `3b8a396dfe6bfc07c1443143dd3025030723d502c89f9177e40c155de47e950e`. Release-mode R8, debug-signed (same certificate as v0.17.2); Flutter analysis, V2 widget test, four JVM tests and Android vital lint passed. No phone, real H.264 export or swap runtime test was performed.
