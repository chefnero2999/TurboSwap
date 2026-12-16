# V2 Swap — model provenance and rights inquiry (internal research record)

This is a research and licensing record, not product-facing text or legal advice. It does not establish that the weights are prohibited; it records that the exact permissions have not been verified. Do not ship checkpoints or converted derivatives based on an assumption that a code license alone covers all independently downloaded files.

## Artifacts to identify

- Research project: https://github.com/Seanseattle/MobileFaceSwap, commit `29552474c2f621c27818ff7fc32447e1a60a96fb`. The repository displays Apache-2.0 and links a separate pretrained archive; the README does not specify an explicit checkpoint-specific grant.
- Downloaded official archive observed SHA-256: `8e45272de4cc55d64294d282bb7605343a406696a05209203065aa1b51aed58e`. This checksum was computed locally, not authenticated by the author.
- Files used for experimental conversion: `MobileFaceSwap_224.pdparams` and `arcface.pdparams`. The prototype derives an identity graph, predictor graph and swap graph. The separate detector files in the archive are not used in this prototype; the app uses a separate ML Kit detector. Third-party origin, training and license of each checkpoint remain to be confirmed.
- https://github.com/Seanseattle/MobileFaceSwap/issues/9 asks about commercial use of the pretrained model and was closed without a substantive reply. Closing alone is not a license clarification.
- https://github.com/deepinsight/insightface is a separate project; its terms should be checked if its assets or pretrained components are involved, but do not assume the origin or terms of this particular ArcFace checkpoint without evidence.

## Draft inquiry to the relevant rights holder(s)

Hello, I am evaluating the pretrained checkpoints from the archive linked by your repository. Could you please clarify the permissions and provenance for the exact files `MobileFaceSwap_224.pdparams` and `arcface.pdparams`?

1. Are inference and distribution of these checkpoints allowed in an offline Android application, including commercial applications? Does the repository Apache-2.0 license apply to each file, or are there separate terms?
2. May the weights be converted to ONNX, optimized, and redistributed as derived models inside such an app? Are any required notices or other conditions applicable?
3. Who owns or licenses the ArcFace checkpoint and any pretrained initialization incorporated into the swap model? Are separate third-party permissions required? Please identify the applicable license documents and rights holders where possible.
4. Are there any restrictions related to training data, evaluation, allowed use, attribution, or redistribution of derivatives that apply to these checkpoints? Please distinguish permissions you can grant from third-party rights.

The archive I downloaded has SHA-256 `8e45272de4cc55d64294d282bb7605343a406696a05209203065aa1b51aed58e`; this is a locally calculated identifier, not an official published checksum. A written answer identifying the exact checkpoints and permitted uses would be helpful. Thank you.

## Technical gates remain separate

Even with confirmed permissions, actual Android runtime and operator support, original-resolution input, selection/lifecycle and memory behavior, output publication, face quality, and device performance must be tested. Host parity on fictional images and the small synthetic phone check do not establish these.
