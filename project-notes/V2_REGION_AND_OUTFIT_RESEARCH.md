# V2 region selection and outfit research

Status: model-independent region-mask helper added in source only; no real segmentation, person selection, outfit swap, inpainting, or generative model is integrated. No additional model weights were downloaded or bundled. This document records candidates, not a production endorsement.

## Region selection candidates

- Google MediaPipe Image Segmenter supports category and confidence masks for still/video. Its multiclass person model's published labels are background, hair, body-skin, face-skin, clothes and other/accessories. The model card identifies Apache 2.0, says masks are not pixel-perfect, and warns about fast motion, large occluders, noise, lighting and subgroup variation. It does **not** identify every object, produce person-specific instance IDs by itself, or guarantee hands can be separated from clothing. Check the exact model and dependency provenance, asset terms and distribution obligations before integration.
  - https://developers.google.com/edge/mediapipe/solutions/vision/image_segmenter
  - https://storage.googleapis.com/mediapipe-assets/Model%20Card%20Multiclass%20Segmentation.pdf
- MediaPipe Pose Landmarker supplies pose landmarks and optional person-likelihood masks on Android; model fit, hand occlusion handling, multi-person association, per-device performance and local-only operation still need validation. https://ai.google.dev/edge/mediapipe/solutions/vision/pose_landmarker/android
- MobileSAM proposes promptable segmentation and has an Apache-2.0 repository; confirm the exact weights, export, dependency rights and Android operator compatibility before any use. Interactive masks are not semantic labels, and GPU benchmark claims do not predict this phone. https://github.com/ChaoningZhang/MobileSAM

`V2RegionMasks.connectedAt` is only a model-independent postprocessor: given a probability array and optional supplied subject/protection masks, it extracts the four-connected region at a tap, with bounded image size and validation. It does not infer those masks, track a person, draw an overlay, or preserve hands by itself. Tests use invented arrays. A future integration must support output coordinate transforms, preview transparency, editable boundaries, confidence/uncertainty and cleanup; test occlusion and overlap instead of promising pixel-perfect results.

## Outfit-generation candidate

- Mobile-VTON (CVPR 2026) authors report still-image garment try-on on mobile with 415M parameters. This is a research claim, not measured on this phone and not a video or body-editing feature. Project: https://zhenchenwan.github.io/Mobile-VTON/ and paper: https://arxiv.org/abs/2603.00947
- The linked official repository states that its code and checkpoints are CC BY-NC-SA 4.0. Its published inference workflow depends on specific preprocessing/data and Python components. The paper/demo does not by itself prove an Android-compatible build, acceptable RAM/latency, or the right to use or redistribute all dependencies and model weights. https://github.com/tmllab/2026_CVPR_Mobile-VTON
- Before choosing it or an alternative: verify exact artifacts and rights, assess compatibility of all required preprocessing and model operators, obtain approved local assets, test on the user's device, and compare identity preservation, hand occlusions, garments, pose and stability. Do not send user images to any cloud. Video requires separate temporal consistency work.

Intimate editing is limited to consenting adults and permitted source material. Generated content is synthetic, not evidence of a real person's hidden anatomy.
