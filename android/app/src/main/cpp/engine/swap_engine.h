#pragma once
#include "face_mesh_3d.h"
#include "hybrid_aligner.h"
#include "pose_solver_3d.h"
#include "relight_and_blend.h"
#include <cstdint>

namespace hybridswap {

struct EngineTimings {
    double sourceAnalyzeMs = 0.0;
    double targetAnalyzeMs = 0.0;
    double generateMs = 0.0;
    bool usedGpu = false;
};

class SwapEngine {
public:
    SwapEngine() : solver_(mesh_) {}

    bool prepareSource(
        const ImageView& srcImg,
        const ExternalLandmarks& srcExt,
        const ImageView* optionalSideImg = nullptr,
        const ExternalLandmarks* optionalSideExt = nullptr);

    bool prepareTarget(
        const ImageView& dstImg,
        const ExternalLandmarks& dstExt,
        const ManualRescuePoints* manualRescue = nullptr);

    bool generateCPU(
        const ImageView& dstImg,
        const SwapTuning& tuning,
        ImageBuffer& outResult);

    const FaceMesh3D& mesh() const { return mesh_; }
    const AlignmentResult& lastSourceAlign() const { return srcAlign_; }
    const AlignmentResult& lastTargetAlign() const { return dstAlign_; }

    ImageView sourceImageView() { return srcBuf_.view(); }
    ImageView sideImageView() { return sideBuf_.view(); }
    bool hasSideImage() const { return hasSide_ && sideBuf_.valid(); }
    uint64_t sourceVersion() const { return srcVersion_; }

    const ProjectedMesh& sourceProjected() const { return srcProj_; }
    const ProjectedMesh& sideProjected() const { return sideProj_; }
    const ProjectedMesh& targetProjected() const { return dstProj_; }
    const ColorTransferModel& colorModel() const { return colorModel_; }
    const EngineTimings& timings() const { return timings_; }

private:
    FaceMesh3D mesh_;
    HybridAligner aligner_;
    PoseSolver3D solver_;

    ImageBuffer srcBuf_;
    ImageBuffer sideBuf_;
    bool hasSide_ = false;
    uint64_t srcVersion_ = 0;

    AlignmentResult srcAlign_;
    AlignmentResult sideAlign_;
    AlignmentResult dstAlign_;
    Pose3D srcPose_;
    Pose3D sidePose_;
    Pose3D dstPose_;
    ProjectedMesh srcProj_;
    ProjectedMesh sideProj_;
    ProjectedMesh dstProj_;
    ColorTransferModel colorModel_;
    EngineTimings timings_;
};

} // namespace hybridswap
