#include "face_mesh_3d.h"
#include <algorithm>
#include <cmath>

namespace hybridswap {

namespace {

struct TriTmp {
    int a, b, c;
    bool bad = false;
};

bool inCircumcircle(const Vec2& p, const Vec2& a, const Vec2& b, const Vec2& c) {
    float ax = a.x - p.x, ay = a.y - p.y;
    float bx = b.x - p.x, by = b.y - p.y;
    float cx = c.x - p.x, cy = c.y - p.y;
    float det = (ax * ax + ay * ay) * (bx * cy - by * cx)
              - (bx * bx + by * by) * (ax * cy - ay * cx)
              + (cx * cx + cy * cy) * (ax * by - ay * bx);
    // Check orientation of (a,b,c)
    float orient = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
    return (orient > 0.0f) ? (det > 1e-6f) : (det < -1e-6f);
}

inline float gaussian2D(float dx, float dy, float sx, float sy) {
    return std::exp(-0.5f * ((dx * dx) / (sx * sx) + (dy * dy) / (sy * sy)));
}

} // namespace

FaceMesh3D::FaceMesh3D() {
    buildCanonicalVertices();
    buildDelaunayTopology();
}

void FaceMesh3D::buildCanonicalVertices() {
    vertices_.resize(ANCHOR_COUNT);
    anchorVertexIdx_.resize(ANCHOR_COUNT);
    for (int i = 0; i < ANCHOR_COUNT; ++i) anchorVertexIdx_[i] = i;

    Vec2 pts[ANCHOR_COUNT];
    float weights[ANCHOR_COUNT];
    std::fill_n(weights, ANCHOR_COUNT, 1.0f);

    // Canonical 2D coordinates (Y-up in normalized face space, scale ~1.0)
    // Viewer-Left Eye (center (-0.34, +0.24), width 0.28, height 0.10)
    pts[LM_LE_OUTER] = {-0.48f, 0.24f};
    pts[LM_LE_INNER] = {-0.20f, 0.23f};
    for (int k = 1; k <= 5; ++k) {
        float t = k / 6.0f;
        float x = -0.48f + t * 0.28f;
        float arch = std::sin(t * kPi) * 0.055f;
        pts[LM_LE_OUTER + k] = {x, 0.235f + arch};
        pts[LM_LE_INNER + k] = {-0.20f - t * 0.28f, 0.235f - arch * 0.85f};
    }

    // Viewer-Right Eye (center (+0.34, +0.24))
    pts[LM_RE_INNER] = {0.20f, 0.23f};
    pts[LM_RE_OUTER] = {0.48f, 0.24f};
    for (int k = 1; k <= 5; ++k) {
        float t = k / 6.0f;
        float x = 0.20f + t * 0.28f;
        float arch = std::sin(t * kPi) * 0.055f;
        pts[LM_RE_INNER + k] = {x, 0.235f + arch};
        pts[LM_RE_OUTER + k] = {0.48f - t * 0.28f, 0.235f - arch * 0.85f};
    }

    // Viewer-Left Eyebrow (outer->inner)
    for (int k = 0; k < 4; ++k) {
        float t = k / 3.0f;
        float x = -0.53f + t * 0.37f;
        float arch = std::sin(t * kPi * 0.85f + 0.2f) * 0.055f;
        pts[LM_LB_TOP0 + k] = {x, 0.365f + arch};
        pts[LM_LB_BOT0 + k] = {x, 0.325f + arch * 0.85f};
    }

    // Viewer-Right Eyebrow (inner->outer)
    for (int k = 0; k < 4; ++k) {
        float t = k / 3.0f;
        float x = 0.16f + t * 0.37f;
        float arch = std::sin((1.0f - t) * kPi * 0.85f + 0.2f) * 0.055f;
        pts[LM_RB_TOP0 + k] = {x, 0.365f + arch};
        pts[LM_RB_BOT0 + k] = {x, 0.325f + arch * 0.85f};
    }

    // Nose (40..50)
    pts[LM_NOSE_TOP]    = { 0.00f,  0.25f};
    pts[LM_NOSE_MID1]   = { 0.00f,  0.12f};
    pts[LM_NOSE_MID2]   = { 0.00f,  0.00f};
    pts[LM_NOSE_TIP]    = { 0.00f, -0.11f};
    pts[LM_NOSE_L_ALAR] = {-0.17f, -0.14f};
    pts[LM_NOSE_L_NOST] = {-0.09f, -0.17f};
    pts[LM_NOSE_SUB]    = { 0.00f, -0.19f};
    pts[LM_NOSE_R_NOST] = { 0.09f, -0.17f};
    pts[LM_NOSE_R_ALAR] = { 0.17f, -0.14f};
    pts[LM_NOSE_L_WALL] = {-0.11f,  0.05f};
    pts[LM_NOSE_R_WALL] = { 0.11f,  0.05f};

    // Outer Lips (51..62)
    pts[LM_LIP_L] = {-0.26f, -0.45f};
    pts[LM_LIP_R] = { 0.26f, -0.45f};
    for (int k = 1; k <= 5; ++k) {
        float t = k / 6.0f;
        float x = -0.26f + t * 0.52f;
        float bow = (k == 3) ? -0.015f : std::sin(t * kPi) * 0.02f;
        pts[LM_LIP_L + k] = {x, -0.405f + std::sin(t * kPi) * 0.055f + bow};
        pts[LM_LIP_R + k] = {0.26f - t * 0.52f, -0.465f - std::sin(t * kPi) * 0.085f};
    }

    // Inner Mouth (63..70)
    pts[LM_INLIP_L] = {-0.19f, -0.45f};
    pts[LM_INLIP_R] = { 0.19f, -0.45f};
    for (int k = 1; k <= 3; ++k) {
        float t = k / 4.0f;
        pts[LM_INLIP_L + k] = {-0.19f + t * 0.38f, -0.435f + std::sin(t * kPi) * 0.012f};
        pts[LM_INLIP_R + k] = { 0.19f - t * 0.38f, -0.465f - std::sin(t * kPi) * 0.018f};
    }

    // Synthesize Support (71..86) & Outer Zero-Feather Ring (87..102)
    synthesizeOuterRings(pts, weights);

    for (int i = 0; i < ANCHOR_COUNT; ++i) {
        Vec2 p = pts[i];
        // Depth Z approximation for 3D PnP / 3-point rescue
        float r2 = clampf((p.x / 0.95f) * (p.x / 0.95f) + (p.y / 1.25f) * (p.y / 1.25f), 0.0f, 1.1f);
        float z = 0.55f * std::sqrt(std::max(0.02f, 1.15f - r2));
        z += 0.24f * gaussian2D(p.x, p.y - 0.05f, 0.11f, 0.25f);
        z += 0.22f * gaussian2D(p.x, p.y + 0.11f, 0.13f, 0.11f);
        z -= 0.09f * gaussian2D(p.x + 0.34f, p.y - 0.24f, 0.16f, 0.10f);
        z -= 0.09f * gaussian2D(p.x - 0.34f, p.y - 0.24f, 0.16f, 0.10f);
        z += 0.09f * gaussian2D(p.x, p.y + 0.45f, 0.24f, 0.10f);

        CanonicalVertex& cv = vertices_[i];
        cv.pos2D = p;
        cv.pos3D = {p.x, p.y, z};

        if (i >= LM_RIM_START) {
            cv.blendMask = 0.0f;
            cv.featureCore = 0.0f;
            cv.rimGuard = 1.0f;
            cv.zone = FaceZone::OuterRim;
        } else if (i >= LM_SUP_START) {
            cv.blendMask = 0.55f;
            cv.featureCore = 0.12f;
            cv.rimGuard = (p.y > 0.18f) ? 0.85f : 0.45f;
            cv.zone = FaceZone::Skin;
        } else {
            cv.blendMask = 1.0f;
            cv.featureCore = 1.0f;
            // Brows & upper nose bridge stay guarded against hanging bangs
            cv.rimGuard = (i >= LM_LB_TOP0 && i <= LM_RB_BOT3) ? 0.95f : (i == LM_NOSE_TOP ? 0.70f : 0.0f);
            if (i <= LM_LE_BOT5) cv.zone = FaceZone::LeftEye;
            else if (i <= LM_RE_BOT5) cv.zone = FaceZone::RightEye;
            else if (i <= LM_LB_BOT3) cv.zone = FaceZone::LeftBrow;
            else if (i <= LM_RB_BOT3) cv.zone = FaceZone::RightBrow;
            else if (i >= LM_NOSE_L_ALAR && i <= LM_NOSE_R_ALAR) cv.zone = FaceZone::NoseTip;
            else if (i >= LM_INLIP_L && i <= LM_INLIP_D3) cv.zone = FaceZone::MouthCavity;
            else if (i >= LM_LIP_L && i <= LM_LIP_LB5) cv.zone = FaceZone::Lips;
            else cv.zone = FaceZone::Skin;
        }
        cv.mirrorIdx = i;
    }
}

void FaceMesh3D::synthesizeOuterRings(Vec2 pts[ANCHOR_COUNT], float weights[ANCHOR_COUNT]) {
    // Anchor centers for synthetic inner skin support + tight zero-alpha boundary
    Vec2 leCenter = (pts[LM_LE_OUTER] + pts[LM_LE_INNER]) * 0.5f;
    Vec2 reCenter = (pts[LM_RE_INNER] + pts[LM_RE_OUTER]) * 0.5f;
    Vec2 noseTip = pts[LM_NOSE_TIP];
    Vec2 noseTop = pts[LM_NOSE_TOP];
    Vec2 mouthC = (pts[LM_LIP_L] + pts[LM_LIP_R]) * 0.5f;

    float eyeSpan = std::max(1e-3f, (reCenter - leCenter).length());
    Vec2 xAxis = (reCenter - leCenter) * (1.0f / eyeSpan);
    // In screen-down Y or math Y-up, yAxis points from mouth toward brow center
    Vec2 eyeMid = (leCenter + reCenter) * 0.5f;
    Vec2 upVec = eyeMid - mouthC;
    float faceH = std::max(1e-3f, upVec.length());
    Vec2 yAxis = upVec * (1.0f / faceH);

    // Inner Cheek & T-Zone Support Ring (71..86)
    pts[71] = (pts[LM_LB_TOP3] + pts[LM_RB_TOP0]) * 0.5f;                          // Glabella
    pts[72] = (pts[LM_NOSE_TOP] + pts[LM_LE_INNER]) * 0.5f;                        // Left inner bridge
    pts[73] = (pts[LM_NOSE_TOP] + pts[LM_RE_INNER]) * 0.5f;                        // Right inner bridge
    pts[74] = leCenter - yAxis * (faceH * 0.22f);                                  // Left under-eye
    pts[75] = reCenter - yAxis * (faceH * 0.22f);                                  // Right under-eye
    pts[76] = pts[LM_LE_OUTER] - xAxis * (eyeSpan * 0.22f) - yAxis * (faceH * 0.16f); // Left zygoma
    pts[77] = pts[LM_RE_OUTER] + xAxis * (eyeSpan * 0.22f) - yAxis * (faceH * 0.16f); // Right zygoma
    pts[78] = (pts[LM_NOSE_L_ALAR] + pts[LM_LIP_L]) * 0.5f - xAxis * (eyeSpan * 0.14f); // Left nasolabial
    pts[79] = (pts[LM_NOSE_R_ALAR] + pts[LM_LIP_R]) * 0.5f + xAxis * (eyeSpan * 0.14f); // Right nasolabial
    pts[80] = (pts[LM_NOSE_SUB] + pts[LM_LIP_UT3]) * 0.5f;                         // Philtrum
    pts[81] = pts[LM_LIP_L] - xAxis * (eyeSpan * 0.22f);                           // Left mouth cheek
    pts[82] = pts[LM_LIP_R] + xAxis * (eyeSpan * 0.22f);                           // Right mouth cheek
    pts[83] = pts[LM_LIP_LB3] - yAxis * (faceH * 0.16f);                           // Upper chin fold
    pts[84] = pts[LM_LIP_LB5] - xAxis * (eyeSpan * 0.15f) - yAxis * (faceH * 0.15f);
    pts[85] = pts[LM_LIP_LB1] + xAxis * (eyeSpan * 0.15f) - yAxis * (faceH * 0.15f);
    pts[86] = noseTip - xAxis * (eyeSpan * 0.26f) + yAxis * (faceH * 0.05f);       // Mid-cheek bridge L (Wait: keep symmetric -> replace with mid-brow)
    pts[86] = (pts[LM_LB_TOP2] + pts[LM_RB_TOP1]) * 0.5f + yAxis * (faceH * 0.10f);

    // Outer Zero-Alpha Feather Rim (87..102): strictly inside cheeks/lower-forehead/above-jaw!
    pts[87]  = pts[71] + yAxis * (faceH * 0.24f);                                  // Lower forehead center
    pts[88]  = pts[LM_LB_TOP1] + yAxis * (faceH * 0.20f);                          // Above left brow
    pts[89]  = pts[LM_RB_TOP2] + yAxis * (faceH * 0.20f);                          // Above right brow
    pts[90]  = pts[LM_LB_TOP0] - xAxis * (eyeSpan * 0.16f) + yAxis * (faceH * 0.06f); // Left temple inner
    pts[91]  = pts[LM_RB_TOP3] + xAxis * (eyeSpan * 0.16f) + yAxis * (faceH * 0.06f); // Right temple inner
    pts[92]  = pts[LM_LE_OUTER] - xAxis * (eyeSpan * 0.34f);                       // Left outer eye rim
    pts[93]  = pts[LM_RE_OUTER] + xAxis * (eyeSpan * 0.34f);                       // Right outer eye rim
    pts[94]  = pts[76] - xAxis * (eyeSpan * 0.18f) - yAxis * (faceH * 0.08f);      // Left mid cheek rim
    pts[95]  = pts[77] + xAxis * (eyeSpan * 0.18f) - yAxis * (faceH * 0.08f);      // Right mid cheek rim
    pts[96]  = pts[81] - xAxis * (eyeSpan * 0.18f) - yAxis * (faceH * 0.04f);      // Left lower cheek rim
    pts[97]  = pts[82] + xAxis * (eyeSpan * 0.18f) - yAxis * (faceH * 0.04f);      // Right lower cheek rim
    pts[98]  = pts[84] - xAxis * (eyeSpan * 0.12f) - yAxis * (faceH * 0.10f);      // Left chin rim
    pts[99]  = pts[85] + xAxis * (eyeSpan * 0.12f) - yAxis * (faceH * 0.10f);      // Right chin rim
    pts[100] = pts[83] - yAxis * (faceH * 0.12f);                                  // Center chin rim (above jaw)
    pts[101] = (pts[LM_LB_TOP3] + noseTop) * 0.5f + yAxis * (faceH * 0.18f);
    pts[102] = (pts[LM_RB_TOP0] + noseTop) * 0.5f + yAxis * (faceH * 0.18f);

    float avgEyeW = 0.5f * (weights[LM_LE_OUTER] + weights[LM_RE_OUTER]);
    float avgMouthW = 0.5f * (weights[LM_LIP_L] + weights[LM_LIP_R]);
    float supW = clampf(0.5f * (avgEyeW + avgMouthW), 0.25f, 1.0f);
    for (int i = LM_SUP_START; i < ANCHOR_COUNT; ++i) {
        weights[i] = supW;
    }
}

void FaceMesh3D::buildDelaunayTopology() {
    // Bowyer-Watson Delaunay on canonical 2D points (0..102)
    std::vector<Vec2> pts(ANCHOR_COUNT + 3);
    for (int i = 0; i < ANCHOR_COUNT; ++i) pts[i] = vertices_[i].pos2D;
    // Super-triangle vertices
    pts[ANCHOR_COUNT + 0] = {-10.0f, -10.0f};
    pts[ANCHOR_COUNT + 1] = { 10.0f, -10.0f};
    pts[ANCHOR_COUNT + 2] = {  0.0f,  10.0f};

    std::vector<TriTmp> tris;
    tris.push_back({ANCHOR_COUNT, ANCHOR_COUNT + 1, ANCHOR_COUNT + 2, false});

    for (int pIdx = 0; pIdx < ANCHOR_COUNT; ++pIdx) {
        const Vec2& p = pts[pIdx];
        std::vector<std::pair<int, int>> poly;

        for (auto& t : tris) {
            if (inCircumcircle(p, pts[t.a], pts[t.b], pts[t.c])) {
                t.bad = true;
                poly.emplace_back(t.a, t.b);
                poly.emplace_back(t.b, t.c);
                poly.emplace_back(t.c, t.a);
            }
        }

        // Remove bad triangles
        tris.erase(std::remove_if(tris.begin(), tris.end(), [](const TriTmp& t) { return t.bad; }), tris.end());

        // Keep only boundary edges (those appearing once)
        for (size_t i = 0; i < poly.size(); ++i) {
            bool shared = false;
            for (size_t j = 0; j < poly.size(); ++j) {
                if (i == j) continue;
                if ((poly[i].first == poly[j].first && poly[i].second == poly[j].second) ||
                    (poly[i].first == poly[j].second && poly[i].second == poly[j].first)) {
                    shared = true;
                    break;
                }
            }
            if (!shared) {
                // Ensure consistent CCW orientation
                int a = poly[i].first, b = poly[i].second, c = pIdx;
                float orient = (pts[b].x - pts[a].x) * (pts[c].y - pts[a].y) -
                               (pts[b].y - pts[a].y) * (pts[c].x - pts[a].x);
                if (orient < 0.0f) std::swap(a, b);
                tris.push_back({a, b, c, false});
            }
        }
    }

    triangles_.clear();
    indices_.clear();
    for (const auto& t : tris) {
        if (t.a >= ANCHOR_COUNT || t.b >= ANCHOR_COUNT || t.c >= ANCHOR_COUNT) continue;
        // Skip super-skinny sliver triangles at extreme convex hull
        Vec2 va = pts[t.a], vb = pts[t.b], vc = pts[t.c];
        float area = std::fabs((vb.x - va.x) * (vc.y - va.y) - (vb.y - va.y) * (vc.x - va.x));
        if (area < 1e-4f) continue;

        auto inRange = [&](int idx, int lo, int hi) { return idx >= lo && idx <= hi; };
        FaceZone z = FaceZone::Skin;
        if (inRange(t.a, LM_LE_OUTER, LM_LE_BOT5) && inRange(t.b, LM_LE_OUTER, LM_LE_BOT5) && inRange(t.c, LM_LE_OUTER, LM_LE_BOT5)) {
            z = FaceZone::LeftEye;
        } else if (inRange(t.a, LM_RE_INNER, LM_RE_BOT5) && inRange(t.b, LM_RE_INNER, LM_RE_BOT5) && inRange(t.c, LM_RE_INNER, LM_RE_BOT5)) {
            z = FaceZone::RightEye;
        } else if (inRange(t.a, LM_LB_TOP0, LM_LB_BOT3) && inRange(t.b, LM_LB_TOP0, LM_LB_BOT3) && inRange(t.c, LM_LB_TOP0, LM_LB_BOT3)) {
            z = FaceZone::LeftBrow;
        } else if (inRange(t.a, LM_RB_TOP0, LM_RB_BOT3) && inRange(t.b, LM_RB_TOP0, LM_RB_BOT3) && inRange(t.c, LM_RB_TOP0, LM_RB_BOT3)) {
            z = FaceZone::RightBrow;
        } else if (inRange(t.a, LM_INLIP_L, LM_INLIP_D3) && inRange(t.b, LM_INLIP_L, LM_INLIP_D3) && inRange(t.c, LM_INLIP_L, LM_INLIP_D3)) {
            z = FaceZone::MouthCavity;
        } else if (inRange(t.a, LM_LIP_L, LM_INLIP_D3) && inRange(t.b, LM_LIP_L, LM_INLIP_D3) && inRange(t.c, LM_LIP_L, LM_INLIP_D3)) {
            z = FaceZone::Lips;
        } else if (inRange(t.a, LM_NOSE_L_ALAR, LM_NOSE_R_ALAR) && inRange(t.b, LM_NOSE_L_ALAR, LM_NOSE_R_ALAR) && inRange(t.c, LM_NOSE_L_ALAR, LM_NOSE_R_ALAR)) {
            z = FaceZone::NoseTip;
        }

        triangles_.push_back({static_cast<uint16_t>(t.a), static_cast<uint16_t>(t.b), static_cast<uint16_t>(t.c), z});
        indices_.push_back(static_cast<uint16_t>(t.a));
        indices_.push_back(static_cast<uint16_t>(t.b));
        indices_.push_back(static_cast<uint16_t>(t.c));
    }
}

} // namespace hybridswap
