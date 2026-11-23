#include "pose_solver_3d.h"
#include <algorithm>
#include <cmath>

namespace hybridswap {

namespace {

inline Vec2 projectPoint3D(const Vec3& p3, const Pose3D& pose, Vec3* outRotN = nullptr, const Vec3* n3 = nullptr) {
    Mat3 R = Mat3::fromEulerXYZ(pose.rx, pose.ry, pose.rz);
    Vec3 scaled{p3.x, p3.y * pose.aspectY, p3.z};
    Vec3 rp = R * scaled;
    if (outRotN && n3) *outRotN = (R * (*n3)).normalized();
    float persp = 1.0f / (1.0f - clampf(rp.z * 0.10f, -0.35f, 0.35f));
    return {pose.tx + rp.x * pose.scale * persp, pose.ty - rp.y * pose.scale * persp};
}

} // namespace

Pose3D PoseSolver3D::solve(const AlignmentResult& align) const {
    Pose3D pose;
    if (!align.valid) return pose;

    const auto& verts = mesh_.vertices();
    pose.tx = align.anchors[LM_NOSE_TIP].x;
    pose.ty = align.anchors[LM_NOSE_TIP].y;
    pose.rz = align.estimatedRollRad;
    float eyeDist = (align.anchors[LM_RE_OUTER] - align.anchors[LM_LE_OUTER]).length();
    pose.scale = std::max(28.0f, eyeDist * 1.05f);

    // Quick Gauss-Newton 3D PnP on key anatomical anchors
    const int keyIds[] = {
        LM_LE_OUTER, LM_LE_INNER, LM_RE_INNER, LM_RE_OUTER,
        LM_NOSE_TOP, LM_NOSE_TIP, LM_NOSE_L_ALAR, LM_NOSE_R_ALAR,
        LM_LIP_L, LM_LIP_R, LM_LIP_UT3, LM_LIP_LB3
    };

    for (int iter = 0; iter < 10; ++iter) {
        float JTJ[49] = {0.0f};
        float JTr[7] = {0.0f};
        float errSum = 0.0f, wSum = 0.0f;

        for (int id : keyIds) {
            float w = align.anchorWeights[id];
            if (w < 0.25f) continue;
            Vec2 obs = align.anchors[id];
            Vec2 pred = projectPoint3D(verts[id].pos3D, pose);
            Vec2 r{obs.x - pred.x, obs.y - pred.y};
            errSum += w * r.length();
            wSum += w;

            float eps[7] = {0.004f, 0.004f, 0.004f, 0.5f, 0.5f, 0.5f, 0.004f};
            float* pArr[7] = {&pose.rx, &pose.ry, &pose.rz, &pose.tx, &pose.ty, &pose.scale, &pose.aspectY};
            float Jx[7], Jy[7];

            for (int k = 0; k < 7; ++k) {
                float orig = *pArr[k];
                *pArr[k] = orig + eps[k];
                Vec2 pPlus = projectPoint3D(verts[id].pos3D, pose);
                *pArr[k] = orig;
                Jx[k] = (pPlus.x - pred.x) / eps[k];
                Jy[k] = (pPlus.y - pred.y) / eps[k];
            }

            for (int a = 0; a < 7; ++a) {
                JTr[a] += w * (Jx[a] * r.x + Jy[a] * r.y);
                for (int b = 0; b < 7; ++b) {
                    JTJ[a * 7 + b] += w * (Jx[a] * Jx[b] + Jy[a] * Jy[b]);
                }
            }
        }

        if (wSum < 1.0f) break;
        pose.residualPx = errSum / wSum;
        for (int d = 0; d < 7; ++d) JTJ[d * 7 + d] += (d < 3 || d == 6) ? 1.5f : 0.1f;

        float delta[7] = {0.0f};
        if (solveLinearSystem(7, JTJ, JTr, delta)) {
            pose.rx = clampf(pose.rx + clampf(delta[0], -0.15f, 0.15f), -0.65f, 0.65f);
            pose.ry = clampf(pose.ry + clampf(delta[1], -0.20f, 0.20f), -1.35f, 1.35f);
            pose.rz = clampf(pose.rz + clampf(delta[2], -0.15f, 0.15f), -2.8f, 2.8f);
            pose.tx += clampf(delta[3], -18.0f, 18.0f);
            pose.ty += clampf(delta[4], -18.0f, 18.0f);
            pose.scale = clampf(pose.scale + clampf(delta[5], -20.0f, 20.0f), 16.0f, 900.0f);
            pose.aspectY = clampf(pose.aspectY + clampf(delta[6], -0.05f, 0.05f), 0.78f, 1.25f);
        }
    }
    return pose;
}

Pose3D PoseSolver3D::solveManual3Point(const ManualRescuePoints& rescue, AlignmentResult& outAlign) const {
    Pose3D pose;
    if (!rescue.active) return pose;

    const auto& verts = mesh_.vertices();
    pose.ry = clampf(rescue.estimatedYawHint * 1.25f, -1.25f, 1.25f);

    Vec2 p0 = rescue.pointsPx[0], p1 = rescue.pointsPx[1], p2 = rescue.pointsPx[2];
    Vec2 c0 = {verts[rescue.anchorIds[0]].pos3D.x, verts[rescue.anchorIds[0]].pos3D.y};
    Vec2 c2 = {verts[rescue.anchorIds[2]].pos3D.x, verts[rescue.anchorIds[2]].pos3D.y};

    float dImg = (p2 - p0).length();
    float dCan = std::max(0.25f, (c2 - c0).length());
    pose.scale = clampf(dImg / dCan, 24.0f, 700.0f);
    pose.tx = p1.x;
    pose.ty = p1.y;

    for (int iter = 0; iter < 18; ++iter) {
        float JTJ[25] = {0.0f};
        float JTr[5] = {0.0f};
        float errSum = 0.0f;

        for (int k = 0; k < 3; ++k) {
            const Vec3& p3 = verts[rescue.anchorIds[k]].pos3D;
            Vec2 obs = rescue.pointsPx[k];
            Vec2 pred = projectPoint3D(p3, pose);
            Vec2 r{obs.x - pred.x, obs.y - pred.y};
            errSum += r.length();

            float eps[5] = {0.005f, 0.005f, 0.5f, 0.5f, 0.5f};
            float* pArr[5] = {&pose.ry, &pose.rz, &pose.tx, &pose.ty, &pose.scale};
            float Jx[5], Jy[5];
            for (int j = 0; j < 5; ++j) {
                float orig = *pArr[j];
                *pArr[j] = orig + eps[j];
                Vec2 pp = projectPoint3D(p3, pose);
                *pArr[j] = orig;
                Jx[j] = (pp.x - pred.x) / eps[j];
                Jy[j] = (pp.y - pred.y) / eps[j];
            }
            for (int a = 0; a < 5; ++a) {
                JTr[a] += Jx[a] * r.x + Jy[a] * r.y;
                for (int b = 0; b < 5; ++b) JTJ[a * 5 + b] += Jx[a] * Jx[b] + Jy[a] * Jy[b];
            }
        }
        pose.residualPx = errSum / 3.0f;
        for (int d = 0; d < 5; ++d) JTJ[d * 5 + d] += (d < 2) ? 2.0f : 0.1f;

        float delta[5] = {0.0f};
        if (solveLinearSystem(5, JTJ, JTr, delta)) {
            pose.ry = clampf(pose.ry + clampf(delta[0], -0.22f, 0.22f), -1.35f, 1.35f);
            pose.rz = clampf(pose.rz + clampf(delta[1], -0.20f, 0.20f), -2.8f, 2.8f);
            pose.tx += clampf(delta[2], -25.0f, 25.0f);
            pose.ty += clampf(delta[3], -25.0f, 25.0f);
            pose.scale = clampf(pose.scale + clampf(delta[4], -30.0f, 30.0f), 20.0f, 800.0f);
        }
    }

    outAlign.valid = true;
    outAlign.needsManualRescue = false;
    outAlign.confidence = 0.80f;
    outAlign.estimatedRollRad = pose.rz;
    outAlign.estimatedYawRad = pose.ry;
    for (int i = 0; i < ANCHOR_COUNT; ++i) {
        outAlign.anchors[i] = projectPoint3D(verts[i].pos3D, pose);
        outAlign.anchorWeights[i] = 0.85f;
    }
    return pose;
}

void PoseSolver3D::projectToImage(
    const Pose3D& pose,
    const AlignmentResult* directAlign,
    int imgW,
    int imgH,
    ProjectedMesh& outProj) const {

    const auto& verts = mesh_.vertices();
    outProj.screenPos.resize(ANCHOR_COUNT);
    outProj.visibility.resize(ANCHOR_COUNT);

    Mat3 R = Mat3::fromEulerXYZ(pose.rx, pose.ry, pose.rz);
    float minX = static_cast<float>(imgW), minY = static_cast<float>(imgH);
    float maxX = 0.0f, maxY = 0.0f;

    for (int i = 0; i < ANCHOR_COUNT; ++i) {
        Vec3 nApprox = Vec3{verts[i].pos3D.x * 0.65f, verts[i].pos3D.y * 0.45f, 0.85f}.normalized();
        Vec3 rn = (R * nApprox).normalized();
        float vis = smoothstep(-0.05f, 0.25f, rn.z);
        outProj.visibility[i] = vis;

        if (directAlign && directAlign->valid && directAlign->anchorWeights[i] > 0.20f) {
            outProj.screenPos[i] = directAlign->anchors[i];
        } else {
            outProj.screenPos[i] = projectPoint3D(verts[i].pos3D, pose);
        }

        minX = std::min(minX, outProj.screenPos[i].x);
        minY = std::min(minY, outProj.screenPos[i].y);
        maxX = std::max(maxX, outProj.screenPos[i].x);
        maxY = std::max(maxY, outProj.screenPos[i].y);
    }

    // Tight ROI padded & rounded to multiple of 32 for 5-level pyramid alignment
    float pad = std::max(16.0f, (maxX - minX) * 0.14f);
    int x0 = std::max(0, static_cast<int>(std::floor(minX - pad)));
    int y0 = std::max(0, static_cast<int>(std::floor(minY - pad)));
    int x1 = std::min(imgW, static_cast<int>(std::ceil(maxX + pad)));
    int y1 = std::min(imgH, static_cast<int>(std::ceil(maxY + pad)));

    int rawW = std::max(64, x1 - x0);
    int rawH = std::max(64, y1 - y0);
    int alignedW = std::min(imgW, ((rawW + 31) / 32) * 32);
    int alignedH = std::min(imgH, ((rawH + 31) / 32) * 32);

    // Center aligned box while clamping cleanly inside image
    int cx = (x0 + x1) / 2;
    int cy = (y0 + y1) / 2;
    int rx0 = clampf(static_cast<float>(cx - alignedW / 2), 0.0f, static_cast<float>(std::max(0, imgW - alignedW)));
    int ry0 = clampf(static_cast<float>(cy - alignedH / 2), 0.0f, static_cast<float>(std::max(0, imgH - alignedH)));

    outProj.roiX = static_cast<float>(rx0);
    outProj.roiY = static_cast<float>(ry0);
    outProj.roiW = static_cast<float>(alignedW);
    outProj.roiH = static_cast<float>(alignedH);
}

} // namespace hybridswap
