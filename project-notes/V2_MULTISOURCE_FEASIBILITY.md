# V2 same-person multi-source feasibility

Status: experimental same-person multi-source fusion is implemented in source for both V2 still and video, with 1–4 source slots. No new APK was built and it has not been exercised on a phone or with real models. Synthetic ONNX tests verify tensor plumbing and identity invalidation only; they do not establish identity fidelity or visual improvement.

## What the current V2 model actually accepts

The V2 identity session takes one aligned 112 × 112 source image. Its outputs include a 512-element embedding and a 1 × 512 × 7 × 7 feature tensor. The runtime normalizes the embedding and feeds **both** it and the feature tensor to a predictor, which produces 18 source-dependent parameter tensors for the swap session. The predictor is not a simple function of the embedding alone.

The implemented experimental candidate averages individually normalized 512-element identity embeddings, normalizes the result again, and averages the corresponding feature tensors, then calls the existing predictor once. It uses all selected sources; it does not average the predictor's 18 output parameters. This is a hypothesis, not a reference-supported or proven best fusion method. No multi-source strategy has yet been proven to preserve identity, pose or visual detail with this model. Single-source renders retain the original path. A combined 12-million-original-pixel limit applies (including the target for photo jobs).

## Proposed experiment, before exposing a control

1. Work with appropriately licensed fictional/consented sample portraits and a fixed target set. Compare individual source portraits first; include diverse but plausible poses, lighting and expressions.
2. Confirm contracts and finite values for each identity output. Explore, in temporary memory, combinations of embedding and feature representations only where justified by reference model behavior. Treat feature selection, feature averaging and output-parameter averaging as separate unvalidated candidates, not known solutions.
3. Check one-source versus duplicated-identical-source invariance; weight normalization; input-order independence where intended; failed input handling; A→B→A switching; no stale identities after errors; and deterministic output within numerical tolerance.
4. Compare identity fidelity, expression, pose, edge artifacts and occlusion on multiple samples and a short video, alongside timing, startup cost and peak memory. A numeric tensor match alone is not a visual-quality claim.
5. Keep portraits, embeddings, features and identity-derived parameters local and ephemeral; document lifecycle and clearing limitations. Never write identity-derived model files as a shortcut without a separate privacy design.
6. If no candidate improves results reliably, expose multiple source management only with an honest explicit source selector, not a misleading fusion switch. User requested actual same-person multi-source capability, so obtain approval before substituting a selector.

All device performance, model rights and quality claims remain unverified until tested. The existing engine remains separate.
