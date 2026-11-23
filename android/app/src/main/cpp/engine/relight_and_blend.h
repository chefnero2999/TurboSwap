#pragma once
#include "face_mesh_3d.h"
#include "math_types.h"
#include "pose_solver_3d.h"
#include <vector>

namespace hybridswap {

struct LabStats {
    float meanL = 62.0f, meanA = 10.0f, meanB = 14.0f;
    float stdL = 10.0f, stdA = 4.0f, stdB = 4.0f;
    bool valid = false;
};

// Smooth 2D illumination plane + CIELAB skin color & contrast transfer parameters
struct ColorTransferModel {
    LabStats srcSkin;
    LabStats dstSkin;
    // Delta L(nx, ny) = plane[0] + plane[1]*nx + plane[2]*ny  (nx, ny in [-1, 1] over ROI)
    float lumaPlane[3] = {0.0f, 0.0f, 0.0f};
    float deltaA = 0.0f;
    float deltaB = 0.0f;
    float scaleL = 1.0f;
    bool valid = false;
};

struct SwapTuning {
    float skinMatchStrength = 0.92f;
    float relightStrength = 0.82f;
    float detailSharpness = 1.0f;
    float edgeFeather = 0.85f;
    float occlusionSensitivity = 0.88f;
    float poreTransfer = 0.22f;
    float antiMosaic = 0.35f;
    float maskExpand = 0.0f;       // -0.25..+0.25
    float gazePreserve = 0.0f;     // 0..1
    float antiHaloGuard = 0.55f;   // 0..1
    bool fastMode = false;         // 4-tap bilinear Mitchell mode for video
};

struct ProGradeParams {
    float brightness = 0.0f;   // -1..1
    float contrast = 0.0f;     // -1..1
    float saturation = 0.0f;   // -1..1
    float warmth = 0.0f;       // -1..1
    float tint = 0.0f;         // -1..1
    float exposure = 0.0f;     // -1..1
    float shadows = 0.0f;      // -1..1
    float highlights = 0.0f;   // -1..1
    float clarity = 0.0f;      // 0..1
    float dehaze = 0.0f;       // 0..1
    float sharpness = 0.0f;    // 0..1
    float vignette = 0.0f;     // 0..1
    float grain = 0.0f;        // 0..1
    int lutId = 0;             // 0=none..11=halation
    float lutStrength = 0.85f; // 0..1
    float bokehBlur = 0.0f;    // 0..1
    float bwBackground = 0.0f; // 0..1
    float deShine = 0.0f;      // 0..1
    float underEyeBright = 0.0f; // 0..1
    float eyeClarity = 0.0f;   // 0..1
    float teethBright = 0.0f;  // 0..1
    float lipTint = 0.0f;      // 0..1
    float jawSlim = 0.0f;      // 0..1
    float neckBridge = 0.0f;   // 0..1
};

struct NeuralBlendContext {
    // 2x3 similarity transform mapping Target (x, y) -> patch (px, py)
    float fwdMat[6] = {1.f, 0.f, 0.f, 0.f, 1.f, 0.f};
    // 32-aligned Target ROI
    int roiX = 0, roiY = 0, roiW = 0, roiH = 0;
    int patchSize = 256;
    uint64_t patchVersion = 0;
    // Packed RGBA8 neural output (RGB = swapped face w/ edge clamp, A = smoothed mask * feather * occlusion)
    std::vector<uint8_t> patchRgba;
    ColorTransferModel colorModel;
};

class RelightAndBlend {
public:
    static void rgbToLab(float r, float g, float b, float& L, float& a, float& bb);
    static void labToRgb(float L, float a, float bb, float& r, float& g, float& b);

    // Closed-form 4-DOF 2D similarity matrix mapping srcPts[n] -> dstPts[n]
    static bool estimateSimilarity2D(
        const Vec2* srcPts,
        const Vec2* dstPts,
        int count,
        float outFwd[6],
        float outInv[6]);

    // Measure pure-skin CIELAB stats (excluding eyes/brows/nostrils/lips) and fit 2D lighting plane
    static void fitColorAndLighting(
        const FaceMesh3D& mesh,
        const ImageView& srcImg,
        const ProjectedMesh& srcProj,
        const ImageView& dstImg,
        const ProjectedMesh& dstProj,
        ColorTransferModel& outModel);

    // Prepare RGBA8 neural patch + ROI + border RGB clamp + CIELAB contrast/lighting fit
    static bool prepareNeuralBlend(
        const ImageView& dstImg,
        const float* patchRgbNchw,
        const float* patchMask,
        const float* optionalOccKeepMask,
        float occStrength,
        float feather,
        int patchSize,
        const float fwdMat[6],
        const float invMat[6],
        NeuralBlendContext& outCtx,
        float maskExpand = 0.0f);

    // Fast update of ROI/matrix/colorModel for cached keyframe patch across intermediate video frames
    static bool updateCachedNeuralBlend(
        const ImageView& dstImg,
        const float fwdMat[6],
        const float invMat[6],
        float colorEmaAlpha,
        NeuralBlendContext& inOutCtx);

    // Sparse Lucas-Kanade 5-point KPS5 micro-tracker between frames (< 2ms)
    static bool trackKps5OpticalFlow(
        const ImageView& prevImg,
        const ImageView& currImg,
        const float prevKps5[10],
        float outKps5[10],
        float& outConfidence);

    // Fast frame blur + scene-cut histogram delta + mean luma
    static void computeFrameMetrics(
        const ImageView& img,
        float inOutHist16[16],
        float& outBlurScore,
        float& outSceneDelta,
        float& outMeanLuma);

    // Post-swap Pro Tone Lab, 12 LUTs, Portrait Bokeh/B&W BG, and Facial Polish in native C++
    static void applyProGradeAndFx(
        ImageView& img,
        const ProGradeParams& params,
        const float* optionalKps5,
        const float* optionalMatte256,
        const float* optionalFwdMat6);

    // Manual finger brush operations (0=restoreOrig, 1=privacyBlur, 2=pixelate, 3=blemishHeal)
    static void applyBrushStroke(
        const ImageView* origImg,
        ImageView& workImg,
        float cx,
        float cy,
        float radiusPx,
        int mode,
        float strength);

    // Fast elliptical mosaic/blur over bystander face boxes [x0, y0, x1, y1] in pixel coords
    static void blurBystanderFaces(
        ImageView& workImg,
        const float* boxesXyxy,
        int count);

    // CPU 5-level Laplacian Pyramid compositor (Catmull-Rom bicubic + luma sharpen + pore transfer)
    static bool renderNeuralBlendCPU(
        const ImageView& dstImg,
        const NeuralBlendContext& ctx,
        const SwapTuning& tuning,
        ImageBuffer& outResult);

    // Blend restored 256x256 NCHW [-1,1] RGB patch cleanly onto Target/Swapped image
    static bool blendRestoredPatchCPU(
        const ImageView& baseImg,
        const float* restoredRgbNchw,
        int patchSize,
        const float fwdMat[6],
        const float invMat[6],
        float blendWeight,
        ImageBuffer& outResult);

    // Full CPU fallback: Direct warp + Target feature inpaint + Lab plane + 5-level Laplacian Pyramid
    static void renderSwapCPU(
        const FaceMesh3D& mesh,
        const ImageView& srcImg,
        const ProjectedMesh& srcProj,
        const ImageView* sideImg,
        const ProjectedMesh* sideProj,
        const ImageView& dstImg,
        const ProjectedMesh& dstProj,
        const ColorTransferModel& colorModel,
        const SwapTuning& tuning,
        ImageBuffer& outResult);
};

} // namespace hybridswap
