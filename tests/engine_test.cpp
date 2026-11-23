#include "engine/swap_engine.h"
#include <cassert>
#include <cmath>
#include <cstdio>

using namespace hybridswap;

namespace {

void fillSyntheticPortrait(ImageBuffer& buf, int w, int h, float skinBase, float tiltAngle, float yawRad) {
    buf.resize(w, h);
    float cx = w * 0.5f, cy = h * 0.45f;
    float c = std::cos(tiltAngle), s = std::sin(tiltAngle);
    float foreshorten = std::max(0.25f, std::cos(yawRad));

    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < w; ++x) {
            float dx = (x - cx) / (w * 0.22f);
            float dy = (y - cy) / (h * 0.28f);
            float rx = (c * dx + s * dy) / foreshorten;
            float ry = -s * dx + c * dy;

            float r2 = rx * rx + ry * ry;
            uint8_t R = 35, G = 45, B = 60;
            if (r2 < 1.0f) {
                float shade = 1.0f - 0.22f * rx - 0.15f * r2;
                R = clampU8(skinBase * shade);
                G = clampU8((skinBase * 0.77f) * shade);
                B = clampU8((skinBase * 0.65f) * shade);

                float dLE = (rx + 0.34f) * (rx + 0.34f) + (ry + 0.24f) * (ry + 0.24f);
                float dRE = (rx - 0.34f) * (rx - 0.34f) + (ry + 0.24f) * (ry + 0.24f);
                float dMouth = (rx * rx) * 0.45f + (ry - 0.45f) * (ry - 0.45f) * 3.0f;
                if (dLE < 0.015f || dRE < 0.015f) {
                    R = 30; G = 26; B = 24;
                } else if (dMouth < 0.028f) {
                    R = 165; G = 68; B = 72;
                }
            }
            size_t idx = (static_cast<size_t>(y) * w + x) * 4u;
            buf.pixels[idx + 0] = R;
            buf.pixels[idx + 1] = G;
            buf.pixels[idx + 2] = B;
            buf.pixels[idx + 3] = 255;
        }
    }
}

ExternalLandmarks makeProjectedAnchors(const FaceMesh3D& mesh, const Pose3D& pose) {
    ExternalLandmarks ext;
    ext.provided = true;
    ext.confidence = 0.96f;
    Mat3 R = Mat3::fromEulerXYZ(pose.rx, pose.ry, pose.rz);
    const auto& verts = mesh.vertices();
    for (int i = 0; i < ANCHOR_COUNT; ++i) {
        Vec3 rp = R * Vec3{verts[i].pos3D.x, verts[i].pos3D.y * pose.aspectY, verts[i].pos3D.z};
        float persp = 1.0f / (1.0f - clampf(rp.z * 0.10f, -0.35f, 0.35f));
        ext.anchors[i] = {pose.tx + rp.x * pose.scale * persp, pose.ty - rp.y * pose.scale * persp};
        ext.weights[i] = (i < 71) ? 0.95f : 0.0f;
    }
    return ext;
}

} // namespace

int main() {
    std::printf("=== TurboSwap v2 Direct-ROI Pyramid Engine Verification ===\n");

    FaceMesh3D mesh;
    std::printf("Canonical vertices: %zu, Delaunay triangles: %zu\n",
                mesh.vertices().size(), mesh.triangles().size());
    assert(mesh.vertices().size() == ANCHOR_COUNT);
    assert(mesh.triangles().size() >= 140);

    // Verify zero invalid triangle indices
    for (const auto& t : mesh.triangles()) {
        assert(t.v0 < ANCHOR_COUNT && t.v1 < ANCHOR_COUNT && t.v2 < ANCHOR_COUNT);
    }

    ImageBuffer srcBuf, dstBuf;
    fillSyntheticPortrait(srcBuf, 720, 720, 225.0f, 0.0f, 0.0f);
    fillSyntheticPortrait(dstBuf, 1024, 1024, 195.0f, 0.52f, 0.72f);

    Pose3D srcTruePose{0.0f, 0.0f, 0.0f, 360.0f, 324.0f, 165.0f, 1.0f, 0.0f};
    ExternalLandmarks srcExt = makeProjectedAnchors(mesh, srcTruePose);

    Pose3D dstTruePose{0.10f, 0.72f, 0.52f, 512.0f, 460.0f, 225.0f, 1.0f, 0.0f};
    ExternalLandmarks dstExt = makeProjectedAnchors(mesh, dstTruePose);

    SwapEngine engine;
    bool srcOk = engine.prepareSource(srcBuf.view(), srcExt);
    assert(srcOk);

    bool dstOk = engine.prepareTarget(dstBuf.view(), dstExt);
    assert(dstOk);

    ImageBuffer outBuf;
    SwapTuning tuning;
    bool genOk = engine.generateCPU(dstBuf.view(), tuning, outBuf);
    assert(genOk);
    assert(outBuf.width == 1024 && outBuf.height == 1024);

    // Verify Lab color model fitted cleanly
    assert(engine.colorModel().valid);
    std::printf("CIELAB Plane -> c0=%.2f, c1=%.2f, c2=%.2f | deltaA=%.2f deltaB=%.2f\n",
                engine.colorModel().lumaPlane[0], engine.colorModel().lumaPlane[1], engine.colorModel().lumaPlane[2],
                engine.colorModel().deltaA, engine.colorModel().deltaB);
    std::printf("Timings -> Source: %.2f ms | Target: %.2f ms | CPU 5-Level Pyramid Render: %.2f ms\n",
                engine.timings().sourceAnalyzeMs, engine.timings().targetAnalyzeMs, engine.timings().generateMs);

    // Verify 3-Point Rescue on 70-deg profile
    ImageBuffer profBuf;
    fillSyntheticPortrait(profBuf, 640, 640, 200.0f, 0.0f, 1.20f);
    Pose3D profPose{0.0f, 1.20f, 0.0f, 320.0f, 290.0f, 150.0f, 1.0f, 0.0f};
    ExternalLandmarks profGt = makeProjectedAnchors(mesh, profPose);

    ManualRescuePoints rescue;
    rescue.active = true;
    rescue.anchorIds[0] = LM_LE_OUTER;
    rescue.anchorIds[1] = LM_NOSE_TIP;
    rescue.anchorIds[2] = LM_LIP_L;
    rescue.pointsPx[0] = profGt.anchors[LM_LE_OUTER];
    rescue.pointsPx[1] = profGt.anchors[LM_NOSE_TIP];
    rescue.pointsPx[2] = profGt.anchors[LM_LIP_L];
    rescue.estimatedYawHint = 0.95f;

    ExternalLandmarks emptyExt;
    bool resOk = engine.prepareTarget(profBuf.view(), emptyExt, &rescue);
    assert(resOk);
    ImageBuffer profOut;
    assert(engine.generateCPU(profBuf.view(), tuning, profOut));
    std::printf("3-Point Rescue Render: %.2f ms\n", engine.timings().generateMs);

    // Verify Hybrid Neural 2D similarity + ROI 5-level Laplacian Pyramid compositor
    Vec2 srcKps[5] = {
        {420.f, 380.f}, {604.f, 380.f}, {512.f, 465.f}, {445.f, 560.f}, {580.f, 560.f}
    };
    Vec2 dstTpl[5] = {
        {0.36562865f * 256.f, 0.46733799f * 256.f},
        {0.63305391f * 256.f, 0.46585885f * 256.f},
        {0.50019127f * 256.f, 0.61942959f * 256.f},
        {0.39032951f * 256.f, 0.77598822f * 256.f},
        {0.61178945f * 256.f, 0.77476328f * 256.f}
    };
    float fwd[6], inv[6];
    assert(RelightAndBlend::estimateSimilarity2D(srcKps, dstTpl, 5, fwd, inv));
    std::vector<float> patchRgb(3u * 256u * 256u, 0.35f);
    std::vector<float> patchMask(256u * 256u, 0.0f);
    for (int y = 40; y < 216; ++y) {
        for (int x = 40; x < 216; ++x) {
            patchMask[static_cast<size_t>(y) * 256 + x] = 0.95f;
        }
    }
    std::vector<float> occMask(256u * 256u, 1.0f);
    for (int y = 40; y < 80; ++y) {
        for (int x = 90; x < 166; ++x) {
            occMask[static_cast<size_t>(y) * 256 + x] = 0.05f;
        }
    }
    NeuralBlendContext nCtx;
    assert(RelightAndBlend::prepareNeuralBlend(dstBuf.view(), patchRgb.data(), patchMask.data(), occMask.data(), 0.85f, 0.22f, 256, fwd, inv, nCtx));
    assert(nCtx.patchSize == 256);
    tuning.antiMosaic = 0.70f;
    ImageBuffer neuralOut;
    assert(RelightAndBlend::renderNeuralBlendCPU(dstBuf.view(), nCtx, tuning, neuralOut));
    assert(neuralOut.width == 1024 && neuralOut.height == 1024);
    assert(RelightAndBlend::blendRestoredPatchCPU(neuralOut.view(), patchRgb.data(), 256, fwd, inv, 0.72f, neuralOut));

    std::vector<float> patch512(3u * 512u * 512u, 0.25f);
    Vec2 dstTpl512[5];
    for (int i = 0; i < 5; ++i) dstTpl512[i] = {dstTpl[i].x * 2.f, dstTpl[i].y * 2.f};
    float fwd512[6], inv512[6];
    assert(RelightAndBlend::estimateSimilarity2D(srcKps, dstTpl512, 5, fwd512, inv512));
    assert(RelightAndBlend::blendRestoredPatchCPU(neuralOut.view(), patch512.data(), 512, fwd512, inv512, 0.65f, neuralOut));
    std::printf("Hybrid Neural ROI Pyramid Blend + Anti-Mosaic + 256/512 Restore: ROI=%dx%d PASS\n", nCtx.roiW, nCtx.roiH);

    std::printf("ALL DIRECT-ROI PYRAMID & HYBRID NEURAL BLEND TESTS PASSED!\n");
    return 0;
}
