#include "hybrid_aligner.h"
#include <algorithm>
#include <cmath>

namespace hybridswap {

float HybridAligner::skinProbability(uint8_t r, uint8_t g, uint8_t b) {
    float rf = r, gf = g, bf = b;
    float y  = 0.299f * rf + 0.587f * gf + 0.114f * bf;
    float cb = 128.0f - 0.168736f * rf - 0.331264f * gf + 0.5f * bf;
    float cr = 128.0f + 0.5f * rf - 0.418688f * gf - 0.081312f * bf;
    if (y < 26.0f) return 0.0f;
    float dcb = (cb - 107.0f) / 21.0f;
    float dcr = (cr - 149.0f) / 19.0f;
    return std::exp(-0.5f * (dcb * dcb + dcr * dcr));
}

AlignmentResult HybridAligner::align(
    const ImageView& img,
    const FaceMesh3D& mesh,
    const ExternalLandmarks& ext) const {

    AlignmentResult res;
    if (!img.valid()) return res;

    if (ext.provided && ext.confidence >= 0.25f) {
        // Use all valid ML Kit dense anchors directly, filling missing ones via canonical similarity fit
        const auto& verts = mesh.vertices();
        Vec2 extSum{0.f, 0.f}, canSum{0.f, 0.f};
        float wSum = 0.0f;
        int validCount = 0;

        for (int i = 0; i < 71; ++i) {
            float w = ext.weights[i];
            if (w > 0.25f) {
                extSum = extSum + ext.anchors[i] * w;
                canSum = canSum + Vec2{verts[i].pos2D.x, -verts[i].pos2D.y} * w;
                wSum += w;
                validCount++;
            }
        }

        if (validCount >= 6 && wSum > 1e-4f) {
            Vec2 extMean = extSum * (1.0f / wSum);
            Vec2 canMean = canSum * (1.0f / wSum);

            float numA = 0.f, numB = 0.f, den = 0.f;
            for (int i = 0; i < 71; ++i) {
                float w = ext.weights[i];
                if (w <= 0.25f) continue;
                Vec2 p = Vec2{verts[i].pos2D.x, -verts[i].pos2D.y} - canMean;
                Vec2 q = ext.anchors[i] - extMean;
                numA += w * (p.x * q.x + p.y * q.y);
                numB += w * (p.x * q.y - p.y * q.x);
                den += w * (p.x * p.x + p.y * p.y);
            }

            float a = (den > 1e-4f) ? (numA / den) : 100.0f;
            float b = (den > 1e-4f) ? (numB / den) : 0.0f;
            float scale = std::sqrt(a * a + b * b);

            for (int i = 0; i < 71; ++i) {
                if (ext.weights[i] > 0.25f) {
                    res.anchors[i] = ext.anchors[i];
                    res.anchorWeights[i] = ext.weights[i];
                } else {
                    Vec2 p = Vec2{verts[i].pos2D.x, -verts[i].pos2D.y} - canMean;
                    res.anchors[i] = {
                        extMean.x + a * p.x - b * p.y,
                        extMean.y + b * p.x + a * p.y
                    };
                    res.anchorWeights[i] = 0.35f;
                }
            }

            // Synthesize inner cheek support (71..86) & zero-feather boundary (87..102)
            FaceMesh3D::synthesizeOuterRings(res.anchors.data(), res.anchorWeights.data());

            res.estimatedRollRad = std::atan2(b, a);
            res.faceCenter = extMean;
            res.faceSize = scale * 1.6f;
            res.confidence = ext.confidence;
            res.visibleRatio = clampf(validCount / 55.0f, 0.15f, 1.0f);
            res.valid = true;
            res.needsManualRescue = (ext.confidence < 0.35f);
            return res;
        }
    }

    // Classical skin-cluster fallback when ML Kit finds no face (extreme side/tilt)
    const int ds = 4;
    int sw = std::max(16, img.width / ds);
    int sh = std::max(16, img.height / ds);
    float sumW = 0.f, sumX = 0.f, sumY = 0.f;
    for (int y = 0; y < sh; ++y) {
        int iy = std::min(img.height - 1, y * ds);
        const uint8_t* row = img.data + iy * img.stride;
        for (int x = 0; x < sw; ++x) {
            int ix = std::min(img.width - 1, x * ds);
            const uint8_t* p = row + ix * 4;
            float sp = skinProbability(p[0], p[1], p[2]);
            if (sp > 0.35f) {
                sumW += sp;
                sumX += sp * ix;
                sumY += sp * iy;
            }
        }
    }

    if (sumW > 12.0f) {
        res.faceCenter = {sumX / sumW, sumY / sumW};
        res.faceSize = std::sqrt(sumW * ds * ds) * 0.9f;
        res.confidence = 0.25f;
        res.needsManualRescue = true;
        res.valid = false;
    } else {
        res.needsManualRescue = true;
        res.valid = false;
    }
    return res;
}

} // namespace hybridswap
