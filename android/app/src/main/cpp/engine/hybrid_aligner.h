#pragma once
#include "face_mesh_3d.h"
#include "math_types.h"
#include <array>
#include <vector>

namespace hybridswap {

struct ExternalLandmarks {
    bool provided = false;
    float confidence = 0.0f;
    std::array<Vec2, ANCHOR_COUNT> anchors{};
    std::array<float, ANCHOR_COUNT> weights{};
};

struct AlignmentResult {
    bool valid = false;
    bool needsManualRescue = false;
    float confidence = 0.0f;
    float estimatedRollRad = 0.0f;
    float estimatedYawRad = 0.0f;
    float visibleRatio = 1.0f;
    Vec2 faceCenter{0.0f, 0.0f};
    float faceSize = 0.0f;
    std::array<Vec2, ANCHOR_COUNT> anchors{};
    std::array<float, ANCHOR_COUNT> anchorWeights{};
};

class HybridAligner {
public:
    AlignmentResult align(
        const ImageView& img,
        const FaceMesh3D& mesh,
        const ExternalLandmarks& ext) const;

    static float skinProbability(uint8_t r, uint8_t g, uint8_t b);
};

} // namespace hybridswap
