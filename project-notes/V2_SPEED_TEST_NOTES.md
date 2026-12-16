# V2 Swap — isolated speed and runtime investigation

Status: host-only research. No Android V2 runtime, device inference, V2 APK, or app-engine changes were made. Keep V2 disabled until the existing runtime, real-person quality, and rights gates pass. Host performance does not predict phone performance.

## Runtime and identity-reuse checks

- Script: `experiments/v2_runtime_probe.py`. Converted models and reference images remain outside the workspace in `/var/tmp`; the script does not download, distribute, or persist model weights.
- ONNX Runtime 1.32 CPU provider, one thread, 12 repeated invocations for each identity A, B, A, a fictional generated portrait, manually estimated landmarks. Images and masks matched the independent reference to within the existing tolerances; source A repeated exactly after B.
- Cached identity parameters vs freshly calculated parameters gave array-exact results for three artificially shifted versions of the same target. This is a minimal synthetic changing-input check, not representative video or quality validation.
- Example host measurements: source identity inference ~1.28–1.35 seconds; predictor ~21–22 ms; dynamic swap warm median ~42–44 ms per frame. The test excludes target detection, alignment, blending, video codec, save, and other app work. Peak RSS ~654 MiB for the process; this includes host libraries and three sessions and is not an Android memory measurement.

## Identity-specific constant-weights feasibility probe

- Script: `experiments/v2_constant_weight_probe.py`. It turns the 18 source-dependent inputs into in-memory graph initializers once per identity and constructs a new session from serialized bytes; no model or identity-derived graph is written to disk.
- Graph inspection found 18 of 32 convolution nodes depend on source-specific input weights. The ONNX Runtime XNNPACK documentation says its convolution support requires constant weights/bias; actual partitioning and Android performance require verification.
- Host CPU, one source and five artificially shifted targets: maximum image error `6.85e-7`, maximum mask error `1.43e-6` versus dynamic graph. The outputs are numerically close, not bit-identical, and this does not establish visual quality across people or hardware.
- One unpaired host run, 20 warm samples: median dynamic swap `40.80 ms`, constant-weight swap `23.06 ms`; constant session creation `10.83 ms`, graph about 2.02 MB. These timings omit source detection and embedding, identity change, alignment, blending, decoding/encoding, final save, and device thermal behavior. They are not a guarantee or Android benchmark.
- This is research, not deployed code: assess Android ONNX graph rewriting/loading and partition support, creation cost, memory, lifecycle and identity switching, cancellation, thread safety, visual fidelity, security and explicit disposal of identity-derived bytes. The memory-only probe does not prove secure erasure. Never persist identity-derived graph/weights or enable extra provider caches without careful privacy review.

## Rights and device gate

The upstream code license exists, but terms and provenance of each pretrained checkpoint/dependency remain unverified. No experimental weights were bundled or distributed. The build environment has no connected Android device, so Android operator compatibility, actual provider placement, memory consumption, real-person quality, and speed remain untested. Obtain clear permission or an appropriately licensed alternative before distribution. Product-facing text continues to use V2 Swap; legally required attribution belongs in the separate provenance record.

## Current engine observations

The user reports saved black video is no longer occurring and sees only a small 50–100 ms speed difference between reuse settings; the scope of that timing (per frame vs total render) is not yet known. The selected reuse number is a maximum, not an assurance of that many frames between refreshes. Compare the same clip and settings using final Patch refresh %, average ms/frame and elapsed time; stage chips emitted during rendering are latest-frame values, not full-job stage averages. Compare repeated/cold photo button-to-result and expanded engine stage times before changing the current engine. No sustained speed or output-quality improvement has been established.

Retained v0.17.2 fallback, v0.17.3, v0.18.0 and pre-v0.18 checkpoint. Workspace remains under the 128 MiB and 10,000-file limits.
