#pragma once
#include "face_mesh_3d.h"
#include "hybrid_aligner.h"
#include "math_types.h"
#include <vector>

namespace hybridswap {

struct Pose3D {
    float rx = 0.0f;
    float ry = 0.0f;
    float rz = 0.0f;
    float tx = 0.0f;
    float ty = 0.0f;
    float scale = 120.0f;
    float aspectY = 1.0f;
    float residualPx = 0.0f;
};

struct ManualRescuePoints {
    bool active = false;
    int anchorIds[3] = {LM_LE_OUTER, LM_NOSE_TIP, LM_LIP_L};
    Vec2 pointsPx[3]{};
    float estimatedYawHint = 0.0f; // [-1, 1]
};

struct ProjectedMesh {
    std::vector<Vec2> screenPos;   // ANCHOR_COUNT image-space positions
    std::vector<float> visibility; // [0..1]
    float roiX = 0.0f, roiY = 0.0f, roiW = 128.0f, roiH = 128.0f;
};

class PoseSolver3D {
public:
    explicit PoseSolver3D(const FaceMesh3D& mesh) : mesh_(mesh) {}

    Pose3D solve(const AlignmentResult& align) const;
    Pose3D solveManual3Point(const ManualRescuePoints& rescue, AlignmentResult& outAlign) const;

    // Build image-space 103-vertex mesh positions + ROI bounds
    void projectToImage(
        const Pose3D& pose,
        const AlignmentResult* directAlign,
        int imgW,
        int imgH,
        ProjectedMesh& outProj) const;

private:
    const FaceMesh3D& mesh_;
};

} // namespace hybridswap
