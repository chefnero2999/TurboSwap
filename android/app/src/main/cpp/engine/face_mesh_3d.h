#pragma once
#include "math_types.h"
#include <array>
#include <vector>

namespace hybridswap {

// Dense 103-vertex canonical facial topology (eyes, brows, nose, lips, inner cheeks, zero-feather ring).
// Excludes forehead/hairline, ears, and outer jawline completely.
enum LandmarkIndex : int {
    // 0..11: Viewer-Left Eye loop (outer -> upper lid -> inner -> lower lid)
    LM_LE_OUTER = 0, LM_LE_TOP1 = 1, LM_LE_TOP2 = 2, LM_LE_TOP3 = 3, LM_LE_TOP4 = 4, LM_LE_TOP5 = 5,
    LM_LE_INNER = 6, LM_LE_BOT1 = 7, LM_LE_BOT2 = 8, LM_LE_BOT3 = 9, LM_LE_BOT4 = 10, LM_LE_BOT5 = 11,

    // 12..23: Viewer-Right Eye loop (inner -> upper lid -> outer -> lower lid)
    LM_RE_INNER = 12, LM_RE_TOP1 = 13, LM_RE_TOP2 = 14, LM_RE_TOP3 = 15, LM_RE_TOP4 = 16, LM_RE_TOP5 = 17,
    LM_RE_OUTER = 18, LM_RE_BOT1 = 19, LM_RE_BOT2 = 20, LM_RE_BOT3 = 21, LM_RE_BOT4 = 22, LM_RE_BOT5 = 23,

    // 24..31: Viewer-Left Eyebrow (24..27 top outer->inner, 28..31 bottom outer->inner)
    LM_LB_TOP0 = 24, LM_LB_TOP1 = 25, LM_LB_TOP2 = 26, LM_LB_TOP3 = 27,
    LM_LB_BOT0 = 28, LM_LB_BOT1 = 29, LM_LB_BOT2 = 30, LM_LB_BOT3 = 31,

    // 32..39: Viewer-Right Eyebrow (32..35 top inner->outer, 36..39 bottom inner->outer)
    LM_RB_TOP0 = 32, LM_RB_TOP1 = 33, LM_RB_TOP2 = 34, LM_RB_TOP3 = 35,
    LM_RB_BOT0 = 36, LM_RB_BOT1 = 37, LM_RB_BOT2 = 38, LM_RB_BOT3 = 39,

    // 40..50: Nose bridge, tip, alars, nostrils
    LM_NOSE_TOP = 40, LM_NOSE_MID1 = 41, LM_NOSE_MID2 = 42, LM_NOSE_TIP = 43,
    LM_NOSE_L_ALAR = 44, LM_NOSE_L_NOST = 45, LM_NOSE_SUB = 46, LM_NOSE_R_NOST = 47, LM_NOSE_R_ALAR = 48,
    LM_NOSE_L_WALL = 49, LM_NOSE_R_WALL = 50,

    // 51..62: Outer Lips loop (51=left corner, 52..56=upper top, 57=right corner, 58..62=lower bot)
    LM_LIP_L = 51, LM_LIP_UT1 = 52, LM_LIP_UT2 = 53, LM_LIP_UT3 = 54, LM_LIP_UT4 = 55, LM_LIP_UT5 = 56,
    LM_LIP_R = 57, LM_LIP_LB1 = 58, LM_LIP_LB2 = 59, LM_LIP_LB3 = 60, LM_LIP_LB4 = 61, LM_LIP_LB5 = 62,

    // 63..70: Inner Mouth aperture loop
    LM_INLIP_L = 63, LM_INLIP_U1 = 64, LM_INLIP_U2 = 65, LM_INLIP_U3 = 66,
    LM_INLIP_R = 67, LM_INLIP_D1 = 68, LM_INLIP_D2 = 69, LM_INLIP_D3 = 70,

    // 71..86: Inner Skin Support Ring (under-eye, mid-cheek, philtrum, glabella)
    LM_SUP_START = 71,
    // 87..102: Zero-Alpha Feather Boundary Ring (strictly inside cheeks, below hairline, above jaw)
    LM_RIM_START = 87
};

enum class FaceZone : uint8_t {
    Skin = 0,
    LeftEye = 1,
    RightEye = 2,
    LeftBrow = 3,
    RightBrow = 4,
    NoseTip = 5,
    Lips = 6,
    MouthCavity = 7,
    OuterRim = 8
};

struct CanonicalVertex {
    Vec3 pos3D;         // Canonical 3D coordinate for PnP / 3-point rescue
    Vec2 pos2D;         // Canonical 2D coordinate used for Bowyer-Watson Delaunay
    float blendMask;    // 1.0 = feature core, 0.35..0.75 = inner cheek, 0.0 = outer feather rim
    float featureCore;  // 1.0 = eye/brow/nostril/lip, 0.0 = cheek/rim
    float rimGuard;     // 1.0 = brow/upper-bridge/outer-cheek subject to hair/bangs Lab guard
    FaceZone zone;
    int mirrorIdx;
};

struct CanonicalTriangle {
    uint16_t v0, v1, v2;
    FaceZone zone;
};

class FaceMesh3D {
public:
    FaceMesh3D();

    const std::vector<CanonicalVertex>& vertices() const { return vertices_; }
    const std::vector<CanonicalTriangle>& triangles() const { return triangles_; }
    const std::vector<uint16_t>& indices() const { return indices_; }
    const std::vector<int>& anchorVertexIndices() const { return anchorVertexIdx_; }

    // Given detected inner-face points (0..70), synthesize support (71..86) & zero-feather rim (87..102)
    static void synthesizeOuterRings(Vec2 pts[ANCHOR_COUNT], float weights[ANCHOR_COUNT]);

private:
    void buildCanonicalVertices();
    void buildDelaunayTopology();

    std::vector<CanonicalVertex> vertices_;
    std::vector<CanonicalTriangle> triangles_;
    std::vector<uint16_t> indices_;
    std::vector<int> anchorVertexIdx_;
};

} // namespace hybridswap
