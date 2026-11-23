#pragma once
#include "../engine/face_mesh_3d.h"
#include "../engine/pose_solver_3d.h"
#include "../engine/relight_and_blend.h"
#include <cstdint>
#include <string>
#include <vector>

namespace hybridswap {

enum class GpuTier : uint8_t {
    Unknown = 0,
    Adreno = 1,
    Mali = 2,
    Xclipse = 3
};

class GlRenderer {
public:
    GlRenderer();
    ~GlRenderer();

    bool init();
    void release();
    bool isReady() const { return ready_; }
    const std::string& rendererString() const { return rendererStr_; }
    GpuTier gpuTier() const { return gpuTier_; }

    // Direct Image-Space Triangle Warp + Masked CIELAB Plane + 5-Level GPU Laplacian Pyramid inside ROI
    bool renderSwapGPU(
        const FaceMesh3D& mesh,
        const ImageView& srcImg,
        const ProjectedMesh& srcProj,
        const ImageView* sideImg,
        const ProjectedMesh* sideProj,
        uint64_t srcVersion,
        const ImageView& dstImg,
        const ProjectedMesh& dstProj,
        const ColorTransferModel& colorModel,
        const SwapTuning& tuning,
        uint8_t* outRgba,
        int outStride);

    // Hybrid Neural Patch Inverse Affine Warp + CIELAB Skin/Lighting Match + 5-Level GPU Laplacian Pyramid inside ROI
    bool renderNeuralBlendGPU(
        const ImageView& dstImg,
        const NeuralBlendContext& ctx,
        const SwapTuning& tuning,
        uint8_t* outRgba,
        int outStride);

private:
    struct Impl;
    Impl* impl_ = nullptr;
    bool ready_ = false;
    std::string rendererStr_;
    GpuTier gpuTier_ = GpuTier::Unknown;
};

} // namespace hybridswap
