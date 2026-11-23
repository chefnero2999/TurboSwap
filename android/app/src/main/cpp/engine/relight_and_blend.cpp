#include "relight_and_blend.h"
#include "hybrid_aligner.h"
#include <algorithm>
#include <cmath>

namespace hybridswap {

namespace {

inline float srgbToLinear(float c) {
    float u = c / 255.0f;
    return (u <= 0.04045f) ? (u / 12.92f) : std::pow((u + 0.055f) / 1.055f, 2.4f);
}

inline float linearToSrgb(float u) {
    float c = clampf(u, 0.0f, 1.0f);
    float s = (c <= 0.0031308f) ? (12.92f * c) : (1.055f * std::pow(c, 1.0f / 2.4f) - 0.055f);
    return s * 255.0f;
}

inline float labF(float t) {
    return (t > 0.008856f) ? std::cbrtf(t) : (7.787f * t + 16.0f / 116.0f);
}

inline float labInvF(float t) {
    float t3 = t * t * t;
    return (t3 > 0.008856f) ? t3 : ((t - 16.0f / 116.0f) / 7.787f);
}

inline float edgeFunc(const Vec2& a, const Vec2& b, const Vec2& c) {
    return (c.x - a.x) * (b.y - a.y) - (c.y - a.y) * (b.x - a.x);
}

// 5-tap separable Gaussian downsample (2x)
void downsample2x(const std::vector<float>& src, int w, int h, int ch, std::vector<float>& dst, int& dw, int& dh) {
    dw = std::max(1, w / 2);
    dh = std::max(1, h / 2);
    std::vector<float> tmp(static_cast<size_t>(dw) * h * ch, 0.0f);
    dst.assign(static_cast<size_t>(dw) * dh * ch, 0.0f);
    const float k[5] = {0.0625f, 0.25f, 0.375f, 0.25f, 0.0625f};

    for (int y = 0; y < h; ++y) {
        for (int x = 0; x < dw; ++x) {
            int cx = x * 2;
            for (int c = 0; c < ch; ++c) {
                float sum = 0.0f;
                for (int t = -2; t <= 2; ++t) {
                    int sx = clampf(static_cast<float>(cx + t), 0.0f, static_cast<float>(w - 1));
                    sum += src[(y * w + sx) * ch + c] * k[t + 2];
                }
                tmp[(y * dw + x) * ch + c] = sum;
            }
        }
    }
    for (int y = 0; y < dh; ++y) {
        int cy = y * 2;
        for (int x = 0; x < dw; ++x) {
            for (int c = 0; c < ch; ++c) {
                float sum = 0.0f;
                for (int t = -2; t <= 2; ++t) {
                    int sy = clampf(static_cast<float>(cy + t), 0.0f, static_cast<float>(h - 1));
                    sum += tmp[(sy * dw + x) * ch + c] * k[t + 2];
                }
                dst[(y * dw + x) * ch + c] = sum;
            }
        }
    }
}

void upsample2x(const std::vector<float>& src, int sw, int sh, int ch, std::vector<float>& dst, int dw, int dh) {
    dst.assign(static_cast<size_t>(dw) * dh * ch, 0.0f);
    for (int y = 0; y < dh; ++y) {
        float fy = (y + 0.5f) * (static_cast<float>(sh) / dh) - 0.5f;
        int y0 = clampf(std::floor(fy), 0.0f, static_cast<float>(sh - 1));
        int y1 = std::min(y0 + 1, sh - 1);
        float ty = clampf(fy - y0, 0.0f, 1.0f);
        for (int x = 0; x < dw; ++x) {
            float fx = (x + 0.5f) * (static_cast<float>(sw) / dw) - 0.5f;
            int x0 = clampf(std::floor(fx), 0.0f, static_cast<float>(sw - 1));
            int x1 = std::min(x0 + 1, sw - 1);
            float tx = clampf(fx - x0, 0.0f, 1.0f);
            float w00 = (1.0f - tx) * (1.0f - ty);
            float w10 = tx * (1.0f - ty);
            float w01 = (1.0f - tx) * ty;
            float w11 = tx * ty;
            for (int c = 0; c < ch; ++c) {
                dst[(y * dw + x) * ch + c] =
                    src[(y0 * sw + x0) * ch + c] * w00 +
                    src[(y0 * sw + x1) * ch + c] * w10 +
                    src[(y1 * sw + x0) * ch + c] * w01 +
                    src[(y1 * sw + x1) * ch + c] * w11;
            }
        }
    }
}

void separableBlurF32(const std::vector<float>& src, int w, int h, int ch, std::vector<float>& dst, int radius) {
    std::vector<float> tmp(static_cast<size_t>(w) * h * ch, 0.0f);
    dst.assign(static_cast<size_t>(w) * h * ch, 0.0f);
    float invWin = 1.0f / static_cast<float>(radius * 2 + 1);
    for (int y = 0; y < h; ++y) {
        for (int c = 0; c < ch; ++c) {
            float sum = 0.0f;
            for (int k = -radius; k <= radius; ++k) {
                int sx = clampf(static_cast<float>(k), 0.0f, static_cast<float>(w - 1));
                sum += src[(y * w + sx) * ch + c];
            }
            for (int x = 0; x < w; ++x) {
                tmp[(y * w + x) * ch + c] = sum * invWin;
                int xr = std::max(0, x - radius);
                int xa = std::min(w - 1, x + radius + 1);
                sum += src[(y * w + xa) * ch + c] - src[(y * w + xr) * ch + c];
            }
        }
    }
    for (int x = 0; x < w; ++x) {
        for (int c = 0; c < ch; ++c) {
            float sum = 0.0f;
            for (int k = -radius; k <= radius; ++k) {
                int sy = clampf(static_cast<float>(k), 0.0f, static_cast<float>(h - 1));
                sum += tmp[(sy * w + x) * ch + c];
            }
            for (int y = 0; y < h; ++y) {
                dst[(y * w + x) * ch + c] = sum * invWin;
                int yr = std::max(0, y - radius);
                int ya = std::min(h - 1, y + radius + 1);
                sum += tmp[(ya * w + x) * ch + c] - tmp[(yr * w + x) * ch + c];
            }
        }
    }
}

} // namespace

void RelightAndBlend::rgbToLab(float r, float g, float b, float& L, float& a, float& bb) {
    float rl = srgbToLinear(r);
    float gl = srgbToLinear(g);
    float bl = srgbToLinear(b);
    float x = (0.4124564f * rl + 0.3575761f * gl + 0.1804375f * bl) / 0.95047f;
    float y = (0.2126729f * rl + 0.7151522f * gl + 0.0721750f * bl) / 1.00000f;
    float z = (0.0193339f * rl + 0.1191920f * gl + 0.9503041f * bl) / 1.08883f;
    float fx = labF(x), fy = labF(y), fz = labF(z);
    L = 116.0f * fy - 16.0f;
    a = 500.0f * (fx - fy);
    bb = 200.0f * (fy - fz);
}

void RelightAndBlend::labToRgb(float L, float a, float bb, float& r, float& g, float& b) {
    float fy = (L + 16.0f) / 116.0f;
    float fx = a / 500.0f + fy;
    float fz = fy - bb / 200.0f;
    float x = 0.95047f * labInvF(fx);
    float y = 1.00000f * labInvF(fy);
    float z = 1.08883f * labInvF(fz);
    float rl =  3.2404542f * x - 1.5371385f * y - 0.4985314f * z;
    float gl = -0.9692660f * x + 1.8760108f * y + 0.0415560f * z;
    float bl =  0.0556434f * x - 0.2040259f * y + 1.0572252f * z;
    r = linearToSrgb(rl);
    g = linearToSrgb(gl);
    b = linearToSrgb(bl);
}

void RelightAndBlend::fitColorAndLighting(
    const FaceMesh3D& mesh,
    const ImageView& srcImg,
    const ProjectedMesh& srcProj,
    const ImageView& dstImg,
    const ProjectedMesh& dstProj,
    ColorTransferModel& outModel) {

    outModel = ColorTransferModel{};
    if (!srcImg.valid() || !dstImg.valid() || srcProj.screenPos.size() < ANCHOR_COUNT || dstProj.screenPos.size() < ANCHOR_COUNT) {
        return;
    }

    double sSumL = 0, sSumL2 = 0, sSumA = 0, sSumA2 = 0, sSumB = 0, sSumB2 = 0;
    double dSumL = 0, dSumL2 = 0, dSumA = 0, dSumA2 = 0, dSumB = 0, dSumB2 = 0;
    float ATA[9] = {0.0f};
    float ATb[3] = {0.0f};
    double wTotal = 0.0;
    int samples = 0;

    const float invHalfW = 2.0f / std::max(1.0f, dstProj.roiW);
    const float invHalfH = 2.0f / std::max(1.0f, dstProj.roiH);

    // Sample verified pure-skin triangles ONLY (excludes eyes, brows, nostrils, lips, mouth cavity!)
    for (const auto& tri : mesh.triangles()) {
        if (tri.zone != FaceZone::Skin) continue;

        Vec2 d0 = dstProj.screenPos[tri.v0], d1 = dstProj.screenPos[tri.v1], d2 = dstProj.screenPos[tri.v2];
        Vec2 s0 = srcProj.screenPos[tri.v0], s1 = srcProj.screenPos[tri.v1], s2 = srcProj.screenPos[tri.v2];
        float area = edgeFunc(d0, d1, d2);
        if (std::fabs(area) < 4.0f) continue;

        float vis = (dstProj.visibility[tri.v0] + dstProj.visibility[tri.v1] + dstProj.visibility[tri.v2]) / 3.0f;
        if (vis < 0.25f) continue;

        // Sample 3 barycentric interior points per skin triangle
        const float bary[3][3] = {
            {0.333f, 0.333f, 0.334f},
            {0.60f, 0.20f, 0.20f},
            {0.20f, 0.60f, 0.20f}
        };

        for (int k = 0; k < 3; ++k) {
            Vec2 dp = d0 * bary[k][0] + d1 * bary[k][1] + d2 * bary[k][2];
            Vec2 sp = s0 * bary[k][0] + s1 * bary[k][1] + s2 * bary[k][2];
            if (dp.x < 1.f || dp.x >= dstImg.width - 1.f || dp.y < 1.f || dp.y >= dstImg.height - 1.f) continue;
            if (sp.x < 1.f || sp.x >= srcImg.width - 1.f || sp.y < 1.f || sp.y >= srcImg.height - 1.f) continue;

            float dRgba[4], sRgba[4];
            sampleBilinearRGBA(dstImg, dp.x, dp.y, dRgba);
            sampleBilinearRGBA(srcImg, sp.x, sp.y, sRgba);

            float dSkinP = HybridAligner::skinProbability(clampU8(dRgba[0]), clampU8(dRgba[1]), clampU8(dRgba[2]));
            float sSkinP = HybridAligner::skinProbability(clampU8(sRgba[0]), clampU8(sRgba[1]), clampU8(sRgba[2]));
            if (dSkinP < 0.25f || sSkinP < 0.25f) continue;

            float dL, da, db, sL, sa, sb;
            rgbToLab(dRgba[0], dRgba[1], dRgba[2], dL, da, db);
            rgbToLab(sRgba[0], sRgba[1], sRgba[2], sL, sa, sb);

            float w = vis * std::min(dSkinP, sSkinP);
            sSumL += w * sL; sSumL2 += w * sL * sL;
            sSumA += w * sa; sSumA2 += w * sa * sa;
            sSumB += w * sb; sSumB2 += w * sb * sb;

            dSumL += w * dL; dSumL2 += w * dL * dL;
            dSumA += w * da; dSumA2 += w * da * da;
            dSumB += w * db; dSumB2 += w * db * db;
            wTotal += w;
            samples++;

            float nx = (dp.x - dstProj.roiX) * invHalfW - 1.0f;
            float ny = (dp.y - dstProj.roiY) * invHalfH - 1.0f;
            float feat[3] = {1.0f, nx, ny};
            float dlt = dL - sL;
            for (int r = 0; r < 3; ++r) {
                ATb[r] += w * feat[r] * dlt;
                for (int c = 0; c < 3; ++c) ATA[r * 3 + c] += w * feat[r] * feat[c];
            }
        }
    }

    if (samples >= 10 && wTotal > 1e-3) {
        double invW = 1.0 / wTotal;
        outModel.srcSkin.meanL = static_cast<float>(sSumL * invW);
        outModel.srcSkin.meanA = static_cast<float>(sSumA * invW);
        outModel.srcSkin.meanB = static_cast<float>(sSumB * invW);
        outModel.srcSkin.stdL  = std::max(4.0f, static_cast<float>(std::sqrt(std::max(0.0, sSumL2 * invW - outModel.srcSkin.meanL * outModel.srcSkin.meanL))));
        outModel.srcSkin.stdA  = std::max(2.0f, static_cast<float>(std::sqrt(std::max(0.0, sSumA2 * invW - outModel.srcSkin.meanA * outModel.srcSkin.meanA))));
        outModel.srcSkin.stdB  = std::max(2.0f, static_cast<float>(std::sqrt(std::max(0.0, sSumB2 * invW - outModel.srcSkin.meanB * outModel.srcSkin.meanB))));
        outModel.srcSkin.valid = true;

        outModel.dstSkin.meanL = static_cast<float>(dSumL * invW);
        outModel.dstSkin.meanA = static_cast<float>(dSumA * invW);
        outModel.dstSkin.meanB = static_cast<float>(dSumB * invW);
        outModel.dstSkin.stdL  = std::max(4.0f, static_cast<float>(std::sqrt(std::max(0.0, dSumL2 * invW - outModel.dstSkin.meanL * outModel.dstSkin.meanL))));
        outModel.dstSkin.stdA  = std::max(2.0f, static_cast<float>(std::sqrt(std::max(0.0, dSumA2 * invW - outModel.dstSkin.meanA * outModel.dstSkin.meanA))));
        outModel.dstSkin.stdB  = std::max(2.0f, static_cast<float>(std::sqrt(std::max(0.0, dSumB2 * invW - outModel.dstSkin.meanB * outModel.dstSkin.meanB))));
        outModel.dstSkin.valid = true;

        // Regularize slope coefficients so plane tilts smoothly without extreme corners
        ATA[0] += 0.25f;
        ATA[4] += 12.0f;
        ATA[8] += 12.0f;
        if (!solveLinearSystem(3, ATA, ATb, outModel.lumaPlane)) {
            outModel.lumaPlane[0] = outModel.dstSkin.meanL - outModel.srcSkin.meanL;
            outModel.lumaPlane[1] = 0.0f;
            outModel.lumaPlane[2] = 0.0f;
        }
        outModel.lumaPlane[1] = clampf(outModel.lumaPlane[1], -16.0f, 16.0f);
        outModel.lumaPlane[2] = clampf(outModel.lumaPlane[2], -16.0f, 16.0f);
        outModel.deltaA = outModel.dstSkin.meanA - outModel.srcSkin.meanA;
        outModel.deltaB = outModel.dstSkin.meanB - outModel.srcSkin.meanB;
        outModel.scaleL = clampf(outModel.dstSkin.stdL / outModel.srcSkin.stdL, 0.82f, 1.22f);
        outModel.valid = true;
    }
}

bool RelightAndBlend::estimateSimilarity2D(
    const Vec2* srcPts,
    const Vec2* dstPts,
    int count,
    float outFwd[6],
    float outInv[6]) {

    if (!srcPts || !dstPts || count < 2) return false;
    double smx = 0.0, smy = 0.0, dmx = 0.0, dmy = 0.0;
    for (int i = 0; i < count; ++i) {
        smx += srcPts[i].x; smy += srcPts[i].y;
        dmx += dstPts[i].x; dmy += dstPts[i].y;
    }
    smx /= count; smy /= count;
    dmx /= count; dmy /= count;

    double denom = 0.0, numA = 0.0, numB = 0.0;
    for (int i = 0; i < count; ++i) {
        double sx = srcPts[i].x - smx;
        double sy = srcPts[i].y - smy;
        double dx = dstPts[i].x - dmx;
        double dy = dstPts[i].y - dmy;
        denom += sx * sx + sy * sy;
        numA += sx * dx + sy * dy;
        numB += sx * dy - sy * dx;
    }
    if (denom < 1e-6) return false;
    double a = numA / denom;
    double b = numB / denom;
    double tx = dmx - a * smx + b * smy;
    double ty = dmy - b * smx - a * smy;

    outFwd[0] = static_cast<float>(a);
    outFwd[1] = static_cast<float>(-b);
    outFwd[2] = static_cast<float>(tx);
    outFwd[3] = static_cast<float>(b);
    outFwd[4] = static_cast<float>(a);
    outFwd[5] = static_cast<float>(ty);

    double det = a * a + b * b;
    if (det < 1e-8) return false;
    double ia = a / det;
    double ib = -b / det;
    outInv[0] = static_cast<float>(ia);
    outInv[1] = static_cast<float>(-ib);
    outInv[2] = static_cast<float>(-(ia * tx - ib * ty));
    outInv[3] = static_cast<float>(ib);
    outInv[4] = static_cast<float>(ia);
    outInv[5] = static_cast<float>(-(ib * tx + ia * ty));
    return true;
}

namespace {
// Mitchell-Netravali (B = 1/3, C = 1/3) cubic filter: eliminates Catmull-Rom grid/mosaic ringing
inline float mitchellW(float t) {
    float a = std::fabs(t);
    if (a < 1.0f) {
        return (7.0f * a * a * a - 12.0f * a * a + 16.0f / 3.0f) / 6.0f;
    }
    if (a < 2.0f) {
        return (-7.0f / 3.0f * a * a * a + 12.0f * a * a - 20.0f * a + 32.0f / 3.0f) / 6.0f;
    }
    return 0.0f;
}

void sampleBicubicPatchRGBA(const ImageView& img, float x, float y, float outRgba[4]) {
    int ix = static_cast<int>(std::floor(x));
    int iy = static_cast<int>(std::floor(y));
    float fx = x - ix;
    float fy = y - iy;
    float wx[4], wy[4];
    for (int i = 0; i < 4; ++i) {
        wx[i] = mitchellW(fx - (i - 1));
        wy[i] = mitchellW(fy - (i - 1));
    }
    for (int c = 0; c < 4; ++c) outRgba[c] = 0.0f;
    for (int j = 0; j < 4; ++j) {
        int sy = std::max(0, std::min(img.height - 1, iy + j - 1));
        const uint8_t* row = img.data + sy * img.stride;
        float wj = wy[j];
        for (int i = 0; i < 4; ++i) {
            int sx = std::max(0, std::min(img.width - 1, ix + i - 1));
            float w = wj * wx[i];
            outRgba[0] += row[sx * 4 + 0] * w;
            outRgba[1] += row[sx * 4 + 1] * w;
            outRgba[2] += row[sx * 4 + 2] * w;
            outRgba[3] += row[sx * 4 + 3] * w;
        }
    }
    for (int c = 0; c < 4; ++c) outRgba[c] = clampf(outRgba[c], 0.0f, 255.0f);
}
} // namespace

bool RelightAndBlend::prepareNeuralBlend(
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
    float maskExpand) {

    if (!dstImg.valid() || !patchRgbNchw || !patchMask || patchSize < 32) return false;

    outCtx.patchSize = patchSize;
    outCtx.patchVersion++;
    for (int i = 0; i < 6; ++i) outCtx.fwdMat[i] = fwdMat[i];

    // Project 4 patch corners to Target image coordinates to find tight 32-aligned ROI
    const float ps = static_cast<float>(patchSize);
    const float cx[4] = {0.f, ps, ps, 0.f};
    const float cy[4] = {0.f, 0.f, ps, ps};
    float minX = static_cast<float>(dstImg.width), maxX = 0.f;
    float minY = static_cast<float>(dstImg.height), maxY = 0.f;
    for (int k = 0; k < 4; ++k) {
        float tx = invMat[0] * cx[k] + invMat[1] * cy[k] + invMat[2];
        float ty = invMat[3] * cx[k] + invMat[4] * cy[k] + invMat[5];
        minX = std::min(minX, tx);
        maxX = std::max(maxX, tx);
        minY = std::min(minY, ty);
        maxY = std::max(maxY, ty);
    }

    // Pad slightly for pyramid support and align to 32-pixel grid
    int pad = 16;
    int rx0 = std::max(0, (static_cast<int>(std::floor(minX)) - pad) & ~15);
    int ry0 = std::max(0, (static_cast<int>(std::floor(minY)) - pad) & ~15);
    int rx1 = std::min(dstImg.width,  ((static_cast<int>(std::ceil(maxX)) + pad + 31) & ~31));
    int ry1 = std::min(dstImg.height, ((static_cast<int>(std::ceil(maxY)) + pad + 31) & ~31));
    if (rx1 - rx0 < 32) rx1 = std::min(dstImg.width, rx0 + 32);
    if (ry1 - ry0 < 32) ry1 = std::min(dstImg.height, ry0 + 32);
    if (rx1 - rx0 < 32 || ry1 - ry0 < 32) return false;

    outCtx.roiX = rx0;
    outCtx.roiY = ry0;
    outCtx.roiW = rx1 - rx0;
    outCtx.roiH = ry1 - ry0;

    // 1. Pre-smooth raw mask (3x3 Gaussian) + adaptive box/elliptical feather + optional BiSeNet/XSeg mask
    const size_t plane = static_cast<size_t>(patchSize) * patchSize;
    std::vector<float> smoothMask(plane, 0.0f);
    const float fNorm = clampf(feather, 0.25f, 1.0f);
    const float border = ps * (0.06f + 0.12f * fNorm);
    const float clampedOcc = clampf(occStrength, 0.0f, 1.0f);
    const float halfPs = 0.5f * ps;
    const float mExp = clampf(maskExpand, -0.25f, 0.25f);
    const float rLo = clampf(0.74f + mExp * 0.26f, 0.45f, 0.96f);
    const float rHi = clampf(1.02f + mExp * 0.26f, rLo + 0.12f, 1.25f);

    for (int y = 0; y < patchSize; ++y) {
        float wy = smoothstep(0.0f, border, static_cast<float>(y)) *
                   smoothstep(0.0f, border, ps - 1.0f - static_cast<float>(y));
        float dy = (y - halfPs) / (halfPs * 0.94f);
        int ym1 = std::max(0, y - 1), yp1 = std::min(patchSize - 1, y + 1);
        for (int x = 0; x < patchSize; ++x) {
            float wx = smoothstep(0.0f, border, static_cast<float>(x)) *
                       smoothstep(0.0f, border, ps - 1.0f - static_cast<float>(x));
            float dx = (x - halfPs) / (halfPs * 0.90f);
            float r2 = dx * dx + dy * dy;
            float ellip = 1.0f - smoothstep(rLo, rHi, r2);
            int xm1 = std::max(0, x - 1), xp1 = std::min(patchSize - 1, x + 1);
            float mSum =
                patchMask[ym1 * patchSize + xm1] * 1.f + patchMask[ym1 * patchSize + x] * 2.f + patchMask[ym1 * patchSize + xp1] * 1.f +
                patchMask[y   * patchSize + xm1] * 2.f + patchMask[y   * patchSize + x] * 4.f + patchMask[y   * patchSize + xp1] * 2.f +
                patchMask[yp1 * patchSize + xm1] * 1.f + patchMask[yp1 * patchSize + x] * 2.f + patchMask[yp1 * patchSize + xp1] * 1.f;
            float m = clampf(mSum / 16.0f, 0.0f, 1.0f) * wx * wy * ellip;
            if (optionalOccKeepMask != nullptr && clampedOcc > 0.01f) {
                float occKeep = clampf(optionalOccKeepMask[y * patchSize + x], 0.0f, 1.0f);
                m *= (1.0f - clampedOcc) + clampedOcc * occKeep;
            }
            smoothMask[y * patchSize + x] = clampf(m, 0.0f, 1.0f);
        }
    }

    // 2. Pack NCHW [-1, 1] RGB + border RGB clamp to Target RGB where alpha -> 0 (eliminates fringe halos!)
    outCtx.patchRgba.resize(plane * 4u);

    double sSumL = 0, sSumL2 = 0, sSumA = 0, sSumB = 0;
    double dSumL = 0, dSumL2 = 0, dSumA = 0, dSumB = 0;
    float ATA[9] = {0.f}, ATb[3] = {0.f};
    double wTotal = 0.0;
    int colorSamples = 0;
    const float invHalfW = 2.0f / std::max(1, outCtx.roiW);
    const float invHalfH = 2.0f / std::max(1, outCtx.roiH);

    for (int y = 0; y < patchSize; ++y) {
        for (int x = 0; x < patchSize; ++x) {
            size_t idx = static_cast<size_t>(y) * patchSize + x;
            float r = clampf((patchRgbNchw[idx] * 0.5f + 0.5f) * 255.0f, 0.0f, 255.0f);
            float g = clampf((patchRgbNchw[plane + idx] * 0.5f + 0.5f) * 255.0f, 0.0f, 255.0f);
            float b = clampf((patchRgbNchw[plane * 2 + idx] * 0.5f + 0.5f) * 255.0f, 0.0f, 255.0f);
            float m = smoothMask[idx];

            // Clamp outer semi-transparent boundary RGB toward Target RGB to stop Catmull-Rom/pyramid edge halos
            if (m < 0.14f) {
                float tx = clampf(invMat[0] * x + invMat[1] * y + invMat[2], 0.f, static_cast<float>(dstImg.width - 1));
                float ty = clampf(invMat[3] * x + invMat[4] * y + invMat[5], 0.f, static_cast<float>(dstImg.height - 1));
                float dRgba[4];
                sampleBilinearRGBA(dstImg, tx, ty, dRgba);
                float tKeep = smoothstep(0.01f, 0.14f, m);
                r = dRgba[0] * (1.0f - tKeep) + r * tKeep;
                g = dRgba[1] * (1.0f - tKeep) + g * tKeep;
                b = dRgba[2] * (1.0f - tKeep) + b * tKeep;
            }

            outCtx.patchRgba[idx * 4 + 0] = clampU8(r);
            outCtx.patchRgba[idx * 4 + 1] = clampU8(g);
            outCtx.patchRgba[idx * 4 + 2] = clampU8(b);
            outCtx.patchRgba[idx * 4 + 3] = clampU8(m * 255.0f);

            // Subsample every 4x4 pixels inside high-confidence skin mask for CIELAB contrast & lighting fit
            if ((x & 3) == 0 && (y & 3) == 0 && m > 0.55f) {
                float tx = invMat[0] * x + invMat[1] * y + invMat[2];
                float ty = invMat[3] * x + invMat[4] * y + invMat[5];
                if (tx >= 1.f && tx < dstImg.width - 1.f && ty >= 1.f && ty < dstImg.height - 1.f) {
                    float dRgba[4];
                    sampleBilinearRGBA(dstImg, tx, ty, dRgba);
                    float dSkin = HybridAligner::skinProbability(clampU8(dRgba[0]), clampU8(dRgba[1]), clampU8(dRgba[2]));
                    float sSkin = HybridAligner::skinProbability(clampU8(r), clampU8(g), clampU8(b));
                    if (dSkin > 0.35f && sSkin > 0.35f) {
                        float dL, da, db, sL, sa, sb;
                        rgbToLab(dRgba[0], dRgba[1], dRgba[2], dL, da, db);
                        rgbToLab(r, g, b, sL, sa, sb);
                        float w = m * std::min(dSkin, sSkin);
                        sSumL += w * sL; sSumL2 += w * sL * sL;
                        sSumA += w * sa; sSumB += w * sb;
                        dSumL += w * dL; dSumL2 += w * dL * dL;
                        dSumA += w * da; dSumB += w * db;
                        wTotal += w;
                        colorSamples++;

                        float nx = (tx - outCtx.roiX) * invHalfW - 1.0f;
                        float ny = (ty - outCtx.roiY) * invHalfH - 1.0f;
                        float feat[3] = {1.0f, nx, ny};
                        float dlt = dL - sL;
                        for (int rr = 0; rr < 3; ++rr) {
                            ATb[rr] += w * feat[rr] * dlt;
                            for (int cc = 0; cc < 3; ++cc) ATA[rr * 3 + cc] += w * feat[rr] * feat[cc];
                        }
                    }
                }
            }
        }
    }

    outCtx.colorModel = ColorTransferModel{};
    if (colorSamples >= 16 && wTotal > 1e-3) {
        double invW = 1.0 / wTotal;
        auto& cm = outCtx.colorModel;
        cm.srcSkin.meanL = static_cast<float>(sSumL * invW);
        cm.srcSkin.meanA = static_cast<float>(sSumA * invW);
        cm.srcSkin.meanB = static_cast<float>(sSumB * invW);
        cm.srcSkin.stdL = std::max(4.0f, static_cast<float>(std::sqrt(std::max(0.0, sSumL2 * invW - cm.srcSkin.meanL * cm.srcSkin.meanL))));
        cm.srcSkin.valid = true;

        cm.dstSkin.meanL = static_cast<float>(dSumL * invW);
        cm.dstSkin.meanA = static_cast<float>(dSumA * invW);
        cm.dstSkin.meanB = static_cast<float>(dSumB * invW);
        cm.dstSkin.stdL = std::max(4.0f, static_cast<float>(std::sqrt(std::max(0.0, dSumL2 * invW - cm.dstSkin.meanL * cm.dstSkin.meanL))));
        cm.dstSkin.valid = true;

        ATA[0] += 0.5f; ATA[4] += 14.0f; ATA[8] += 14.0f;
        if (!solveLinearSystem(3, ATA, ATb, cm.lumaPlane)) {
            cm.lumaPlane[0] = cm.dstSkin.meanL - cm.srcSkin.meanL;
            cm.lumaPlane[1] = 0.f;
            cm.lumaPlane[2] = 0.f;
        }
        cm.lumaPlane[0] = clampf(cm.lumaPlane[0], -16.0f, 16.0f);
        cm.lumaPlane[1] = clampf(cm.lumaPlane[1], -12.0f, 12.0f);
        cm.lumaPlane[2] = clampf(cm.lumaPlane[2], -12.0f, 12.0f);
        cm.deltaA = clampf(cm.dstSkin.meanA - cm.srcSkin.meanA, -14.0f, 14.0f);
        cm.deltaB = clampf(cm.dstSkin.meanB - cm.srcSkin.meanB, -14.0f, 14.0f);
        cm.scaleL = clampf(cm.dstSkin.stdL / cm.srcSkin.stdL, 0.80f, 1.24f);
        cm.valid = true;
    }
    return true;
}

bool RelightAndBlend::renderNeuralBlendCPU(
    const ImageView& dstImg,
    const NeuralBlendContext& ctx,
    const SwapTuning& tuning,
    ImageBuffer& outResult) {

    const int ps = ctx.patchSize;
    if (!dstImg.valid() || ps < 32 ||
        ctx.patchRgba.size() != static_cast<size_t>(ps) * ps * 4u) {
        return false;
    }
    int W = dstImg.width, H = dstImg.height;
    int rx0 = ctx.roiX, ry0 = ctx.roiY, rW = ctx.roiW, rH = ctx.roiH;
    if (rW < 32 || rH < 32 || rx0 + rW > W || ry0 + rH > H) return false;

    outResult.resize(W, H);
    for (int y = 0; y < H; ++y) {
        std::copy_n(dstImg.data + y * dstImg.stride, W * 4, outResult.pixels.data() + y * W * 4);
    }

    std::vector<float> dstRoi(static_cast<size_t>(rW) * rH * 3, 0.0f);
    std::vector<float> srcWarp(static_cast<size_t>(rW) * rH * 3, 0.0f);
    std::vector<float> maskBuf(static_cast<size_t>(rW) * rH, 0.0f);

    ImageView patchView{const_cast<uint8_t*>(ctx.patchRgba.data()), ps, ps, ps * 4};
    const float* M = ctx.fwdMat;
    const float sharpAmt = clampf((tuning.detailSharpness - 0.6f) * 0.28f, 0.0f, 0.30f);
    const float deblockAmt = clampf(tuning.antiMosaic, 0.0f, 1.0f) * 0.42f;
    const float patchScale = std::sqrt(M[0] * M[0] + M[3] * M[3]);
    const float stepUv = clampf(patchScale * 1.15f, 0.35f, 1.5f);
    const float maxBound = static_cast<float>(ps) - 1.5f;

    for (int py = 0; py < rH; ++py) {
        const uint8_t* row = dstImg.data + (ry0 + py) * dstImg.stride + rx0 * 4;
        float ty = static_cast<float>(ry0 + py) + 0.5f;
        float ny = (py * 2.0f / std::max(1, rH)) - 1.0f;
        for (int px = 0; px < rW; ++px) {
            size_t dIdx = (static_cast<size_t>(py) * rW + px) * 3;
            dstRoi[dIdx + 0] = row[px * 4 + 0];
            dstRoi[dIdx + 1] = row[px * 4 + 1];
            dstRoi[dIdx + 2] = row[px * 4 + 2];
            srcWarp[dIdx + 0] = row[px * 4 + 0];
            srcWarp[dIdx + 1] = row[px * 4 + 1];
            srcWarp[dIdx + 2] = row[px * 4 + 2];

            float tx = static_cast<float>(rx0 + px) + 0.5f;
            float u = M[0] * tx + M[1] * ty + M[2];
            float v = M[3] * tx + M[4] * ty + M[5];
            if (u >= 0.5f && u <= maxBound && v >= 0.5f && v <= maxBound) {
                float pRgba[4];
                sampleBicubicPatchRGBA(patchView, u, v, pRgba);
                float alpha = clampf(pRgba[3] / 255.0f, 0.0f, 1.0f);
                if (alpha > 0.005f) {
                    float outR = pRgba[0], outG = pRgba[1], outB = pRgba[2];

                    // Edge-aware anti-mosaic skin deblocking + conservative luma micro-sharpening
                    if ((deblockAmt > 0.01f || sharpAmt > 0.01f) && alpha > 0.15f) {
                        float maxP = static_cast<float>(ps - 1);
                        float pN[4], pS[4], pW[4], pE[4];
                        sampleBilinearRGBA(patchView, clampf(u, 0.f, maxP), clampf(v - stepUv, 0.f, maxP), pN);
                        sampleBilinearRGBA(patchView, clampf(u, 0.f, maxP), clampf(v + stepUv, 0.f, maxP), pS);
                        sampleBilinearRGBA(patchView, clampf(u - stepUv, 0.f, maxP), clampf(v, 0.f, maxP), pW);
                        sampleBilinearRGBA(patchView, clampf(u + stepUv, 0.f, maxP), clampf(v, 0.f, maxP), pE);
                        float avgR = 0.25f * (pN[0] + pS[0] + pW[0] + pE[0]);
                        float avgG = 0.25f * (pN[1] + pS[1] + pW[1] + pE[1]);
                        float avgB = 0.25f * (pN[2] + pS[2] + pW[2] + pE[2]);
                        float cLuma = 0.299f * outR + 0.587f * outG + 0.114f * outB;
                        float avgNb = 0.299f * avgR + 0.587f * avgG + 0.114f * avgB;
                        float edgeMag = std::fabs(cLuma - avgNb) / 255.0f;

                        // Smooth flat GAN micro-grid noise while keeping eyes/lashes/lips sharp
                        if (deblockAmt > 0.01f) {
                            float flatW = (1.0f - smoothstep(0.015f, 0.065f, edgeMag)) * deblockAmt;
                            outR = outR * (1.0f - flatW) + avgR * flatW;
                            outG = outG * (1.0f - flatW) + avgG * flatW;
                            outB = outB * (1.0f - flatW) + avgB * flatW;
                        }
                        if (sharpAmt > 0.01f) {
                            float edgeW = smoothstep(0.025f, 0.09f, edgeMag);
                            float dY = clampf((cLuma - avgNb) * sharpAmt * edgeW * smoothstep(0.15f, 0.7f, alpha), -14.0f, 14.0f);
                            outR = clampf(outR + dY, 0.f, 255.f);
                            outG = clampf(outG + dY, 0.f, 255.f);
                            outB = clampf(outB + dY, 0.f, 255.f);
                        }
                    }

                    if (ctx.colorModel.valid) {
                        float sL, sa, sb;
                        rgbToLab(outR, outG, outB, sL, sa, sb);
                        float nx = (px * 2.0f / std::max(1, rW)) - 1.0f;
                        float planeShift = (ctx.colorModel.lumaPlane[0] + ctx.colorModel.lumaPlane[1] * nx + ctx.colorModel.lumaPlane[2] * ny) * (tuning.relightStrength * 0.55f);
                        float sp = HybridAligner::skinProbability(clampU8(outR), clampU8(outG), clampU8(outB));
                        float skinW = smoothstep(0.15f, 0.55f, sp);
                        float newL = sL + planeShift;
                        if (skinW > 0.15f) {
                            float stL = (sL - ctx.colorModel.srcSkin.meanL) * ctx.colorModel.scaleL + ctx.colorModel.dstSkin.meanL +
                                        (ctx.colorModel.lumaPlane[1] * nx + ctx.colorModel.lumaPlane[2] * ny) * (tuning.relightStrength * 0.55f);
                            newL = newL * (1.0f - skinW * 0.45f) + stL * (skinW * 0.45f);
                        }
                        float chromaW = tuning.skinMatchStrength * 0.62f * skinW;
                        labToRgb(clampf(newL, 0.0f, 100.0f), sa + ctx.colorModel.deltaA * chromaW, sb + ctx.colorModel.deltaB * chromaW, outR, outG, outB);
                    }
                    srcWarp[dIdx + 0] = outR;
                    srcWarp[dIdx + 1] = outG;
                    srcWarp[dIdx + 2] = outB;
                    maskBuf[static_cast<size_t>(py) * rW + px] = alpha;
                }
            }
        }
    }

    constexpr int LEVELS = 5;
    std::vector<float> gSrc[LEVELS], gDst[LEVELS], gMsk[LEVELS];
    int lW[LEVELS], lH[LEVELS];
    gSrc[0] = std::move(srcWarp);
    gDst[0] = std::move(dstRoi);
    gMsk[0] = std::move(maskBuf);
    lW[0] = rW; lH[0] = rH;

    for (int lv = 1; lv < LEVELS; ++lv) {
        downsample2x(gSrc[lv - 1], lW[lv - 1], lH[lv - 1], 3, gSrc[lv], lW[lv], lH[lv]);
        downsample2x(gDst[lv - 1], lW[lv - 1], lH[lv - 1], 3, gDst[lv], lW[lv], lH[lv]);
        downsample2x(gMsk[lv - 1], lW[lv - 1], lH[lv - 1], 1, gMsk[lv], lW[lv], lH[lv]);
    }

    std::vector<float> recon(static_cast<size_t>(lW[LEVELS - 1]) * lH[LEVELS - 1] * 3);
    for (int i = 0; i < lW[LEVELS - 1] * lH[LEVELS - 1]; ++i) {
        float m = gMsk[LEVELS - 1][i];
        for (int c = 0; c < 3; ++c) {
            recon[i * 3 + c] = gDst[LEVELS - 1][i * 3 + c] * (1.0f - m) + gSrc[LEVELS - 1][i * 3 + c] * m;
        }
    }
    for (int lv = LEVELS - 2; lv >= 0; --lv) {
        std::vector<float> upRecon, upSrc, upDst;
        upsample2x(recon, lW[lv + 1], lH[lv + 1], 3, upRecon, lW[lv], lH[lv]);
        upsample2x(gSrc[lv + 1], lW[lv + 1], lH[lv + 1], 3, upSrc, lW[lv], lH[lv]);
        upsample2x(gDst[lv + 1], lW[lv + 1], lH[lv + 1], 3, upDst, lW[lv], lH[lv]);
        int n = lW[lv] * lH[lv];
        recon.resize(static_cast<size_t>(n) * 3);
        const float poreStr = (lv == 0) ? clampf(tuning.poreTransfer, 0.0f, 0.45f) : 0.0f;
        for (int i = 0; i < n; ++i) {
            float m = gMsk[lv][i];
            float skinPoreW = 0.0f;
            if (poreStr > 0.005f && m > 0.25f) {
                float dSkin = HybridAligner::skinProbability(
                    clampU8(gDst[0][i * 3 + 0]), clampU8(gDst[0][i * 3 + 1]), clampU8(gDst[0][i * 3 + 2]));
                skinPoreW = poreStr * smoothstep(0.35f, 0.72f, dSkin) * m;
            }
            for (int c = 0; c < 3; ++c) {
                float lapSrc = gSrc[lv][i * 3 + c] - upSrc[i * 3 + c];
                float lapDst = gDst[lv][i * 3 + c] - upDst[i * 3 + c];
                float lapMix = lapDst * (1.0f - m) + lapSrc * m + lapDst * skinPoreW;
                recon[i * 3 + c] = upRecon[i * 3 + c] + lapMix;
            }
        }
    }

    for (int y = 0; y < rH; ++y) {
        uint8_t* outRow = outResult.pixels.data() + ((ry0 + y) * W + rx0) * 4;
        for (int x = 0; x < rW; ++x) {
            size_t idx = (static_cast<size_t>(y) * rW + x) * 3;
            outRow[x * 4 + 0] = clampU8(recon[idx + 0]);
            outRow[x * 4 + 1] = clampU8(recon[idx + 1]);
            outRow[x * 4 + 2] = clampU8(recon[idx + 2]);
            outRow[x * 4 + 3] = 255;
        }
    }
    return true;
}

bool RelightAndBlend::blendRestoredPatchCPU(
    const ImageView& baseImg,
    const float* restoredRgbNchw,
    int patchSize,
    const float fwdMat[6],
    const float invMat[6],
    float blendWeight,
    ImageBuffer& outResult) {

    if (!baseImg.valid() || !restoredRgbNchw || patchSize < 32) return false;
    int W = baseImg.width, H = baseImg.height;
    outResult.resize(W, H);
    for (int y = 0; y < H; ++y) {
        std::copy_n(baseImg.data + y * baseImg.stride, W * 4, outResult.pixels.data() + y * W * 4);
    }

    const float ps = static_cast<float>(patchSize);
    const float halfPs = 0.5f * ps;
    const size_t plane = static_cast<size_t>(patchSize) * patchSize;
    std::vector<uint8_t> rgba(plane * 4u);
    const float border = ps * 0.14f;

    // Match restored patch mean luma back to baseImg inside center face so no square seam appears
    double baseSumY = 0.0, resSumY = 0.0;
    int ySamples = 0;
    for (int y = patchSize / 4; y < (patchSize * 3) / 4; y += 4) {
        for (int x = patchSize / 4; x < (patchSize * 3) / 4; x += 4) {
            float tx = invMat[0] * x + invMat[1] * y + invMat[2];
            float ty = invMat[3] * x + invMat[4] * y + invMat[5];
            if (tx >= 1.f && tx < W - 1.f && ty >= 1.f && ty < H - 1.f) {
                float bRgba[4];
                sampleBilinearRGBA(baseImg, tx, ty, bRgba);
                size_t idx = static_cast<size_t>(y) * patchSize + x;
                float rr = clampf((restoredRgbNchw[idx] * 0.5f + 0.5f) * 255.0f, 0.f, 255.f);
                float rg = clampf((restoredRgbNchw[plane + idx] * 0.5f + 0.5f) * 255.0f, 0.f, 255.f);
                float rb = clampf((restoredRgbNchw[plane * 2 + idx] * 0.5f + 0.5f) * 255.0f, 0.f, 255.f);
                baseSumY += 0.299 * bRgba[0] + 0.587 * bRgba[1] + 0.114 * bRgba[2];
                resSumY += 0.299 * rr + 0.587 * rg + 0.114 * rb;
                ySamples++;
            }
        }
    }
    float lumaOffset = (ySamples >= 16)
        ? clampf(static_cast<float>((baseSumY - resSumY) / ySamples), -16.0f, 16.0f)
        : 0.0f;

    for (int y = 0; y < patchSize; ++y) {
        float wy = smoothstep(0.0f, border, static_cast<float>(y)) *
                   smoothstep(0.0f, border, ps - 1.0f - static_cast<float>(y));
        float dy = (y - halfPs) / (halfPs * 0.92f);
        for (int x = 0; x < patchSize; ++x) {
            float wx = smoothstep(0.0f, border, static_cast<float>(x)) *
                       smoothstep(0.0f, border, ps - 1.0f - static_cast<float>(x));
            float dx = (x - halfPs) / (halfPs * 0.88f);
            float ellip = 1.0f - smoothstep(0.68f, 0.98f, dx * dx + dy * dy);
            size_t idx = static_cast<size_t>(y) * patchSize + x;
            rgba[idx * 4 + 0] = clampU8((restoredRgbNchw[idx] * 0.5f + 0.5f) * 255.0f + lumaOffset);
            rgba[idx * 4 + 1] = clampU8((restoredRgbNchw[plane + idx] * 0.5f + 0.5f) * 255.0f + lumaOffset);
            rgba[idx * 4 + 2] = clampU8((restoredRgbNchw[plane * 2 + idx] * 0.5f + 0.5f) * 255.0f + lumaOffset);
            rgba[idx * 4 + 3] = clampU8(wx * wy * ellip * 255.0f);
        }
    }

    const float cx[4] = {0.f, ps, ps, 0.f};
    const float cy[4] = {0.f, 0.f, ps, ps};
    int rx0 = W, ry0 = H, rx1 = 0, ry1 = 0;
    for (int k = 0; k < 4; ++k) {
        float tx = invMat[0] * cx[k] + invMat[1] * cy[k] + invMat[2];
        float ty = invMat[3] * cx[k] + invMat[4] * cy[k] + invMat[5];
        rx0 = std::min(rx0, static_cast<int>(std::floor(tx)));
        rx1 = std::max(rx1, static_cast<int>(std::ceil(tx)));
        ry0 = std::min(ry0, static_cast<int>(std::floor(ty)));
        ry1 = std::max(ry1, static_cast<int>(std::ceil(ty)));
    }
    rx0 = std::max(0, rx0); ry0 = std::max(0, ry0);
    rx1 = std::min(W - 1, rx1); ry1 = std::min(H - 1, ry1);

    ImageView patchView{rgba.data(), patchSize, patchSize, patchSize * 4};
    float bw = clampf(blendWeight, 0.0f, 1.0f);

    for (int py = ry0; py <= ry1; ++py) {
        uint8_t* outRow = outResult.pixels.data() + py * W * 4;
        const uint8_t* baseRow = baseImg.data + py * baseImg.stride;
        float ty = py + 0.5f;
        for (int px = rx0; px <= rx1; ++px) {
            float tx = px + 0.5f;
            float u = fwdMat[0] * tx + fwdMat[1] * ty + fwdMat[2];
            float v = fwdMat[3] * tx + fwdMat[4] * ty + fwdMat[5];
            if (u >= 0.5f && u <= ps - 1.5f && v >= 0.5f && v <= ps - 1.5f) {
                float pRgba[4];
                sampleBicubicPatchRGBA(patchView, u, v, pRgba);
                float a = clampf(pRgba[3] / 255.0f, 0.0f, 1.0f) * bw;
                if (a > 0.004f) {
                    outRow[px * 4 + 0] = clampU8(baseRow[px * 4 + 0] * (1.0f - a) + pRgba[0] * a);
                    outRow[px * 4 + 1] = clampU8(baseRow[px * 4 + 1] * (1.0f - a) + pRgba[1] * a);
                    outRow[px * 4 + 2] = clampU8(baseRow[px * 4 + 2] * (1.0f - a) + pRgba[2] * a);
                }
            }
        }
    }
    return true;
}

void RelightAndBlend::renderSwapCPU(
    const FaceMesh3D& mesh,
    const ImageView& srcImg,
    const ProjectedMesh& srcProj,
    const ImageView* sideImg,
    const ProjectedMesh* sideProj,
    const ImageView& dstImg,
    const ProjectedMesh& dstProj,
    const ColorTransferModel& colorModel,
    const SwapTuning& tuning,
    ImageBuffer& outResult) {

    int W = dstImg.width;
    int H = dstImg.height;
    outResult.resize(W, H);
    for (int y = 0; y < H; ++y) {
        std::copy_n(dstImg.data + y * dstImg.stride, W * 4, outResult.pixels.data() + y * W * 4);
    }
    if (!srcImg.valid() || dstProj.screenPos.size() < ANCHOR_COUNT) return;

    int rx0 = static_cast<int>(dstProj.roiX);
    int ry0 = static_cast<int>(dstProj.roiY);
    int rW = static_cast<int>(dstProj.roiW);
    int rH = static_cast<int>(dstProj.roiH);
    if (rW < 32 || rH < 32 || rx0 + rW > W || ry0 + rH > H) return;

    // 1. Extract Target ROI & Direct Warp Source into ROI (single bilinear sample, zero UV atlas!)
    std::vector<float> dstRoi(static_cast<size_t>(rW) * rH * 3, 0.0f);
    std::vector<float> srcWarp(static_cast<size_t>(rW) * rH * 3, 0.0f);
    std::vector<float> maskBuf(static_cast<size_t>(rW) * rH, 0.0f);
    std::vector<float> inpaintMask(static_cast<size_t>(rW) * rH, 0.0f);

    for (int y = 0; y < rH; ++y) {
        const uint8_t* row = dstImg.data + (ry0 + y) * dstImg.stride + rx0 * 4;
        for (int x = 0; x < rW; ++x) {
            size_t idx = (static_cast<size_t>(y) * rW + x) * 3;
            dstRoi[idx + 0] = row[x * 4 + 0];
            dstRoi[idx + 1] = row[x * 4 + 1];
            dstRoi[idx + 2] = row[x * 4 + 2];
            srcWarp[idx + 0] = row[x * 4 + 0];
            srcWarp[idx + 1] = row[x * 4 + 1];
            srcWarp[idx + 2] = row[x * 4 + 2];
        }
    }

    const auto& verts = mesh.vertices();
    for (const auto& tri : mesh.triangles()) {
        Vec2 d0 = dstProj.screenPos[tri.v0] - Vec2{dstProj.roiX, dstProj.roiY};
        Vec2 d1 = dstProj.screenPos[tri.v1] - Vec2{dstProj.roiX, dstProj.roiY};
        Vec2 d2 = dstProj.screenPos[tri.v2] - Vec2{dstProj.roiX, dstProj.roiY};
        float area = edgeFunc(d0, d1, d2);
        if (std::fabs(area) < 0.25f) continue;
        float invArea = 1.0f / area;

        int minX = std::max(0, static_cast<int>(std::floor(std::min({d0.x, d1.x, d2.x}))));
        int maxX = std::min(rW - 1, static_cast<int>(std::ceil(std::max({d0.x, d1.x, d2.x}))));
        int minY = std::max(0, static_cast<int>(std::floor(std::min({d0.y, d1.y, d2.y}))));
        int maxY = std::min(rH - 1, static_cast<int>(std::ceil(std::max({d0.y, d1.y, d2.y}))));

        Vec2 s0 = srcProj.screenPos[tri.v0], s1 = srcProj.screenPos[tri.v1], s2 = srcProj.screenPos[tri.v2];
        bool isFeatureTri = (tri.zone == FaceZone::LeftEye || tri.zone == FaceZone::RightEye ||
                             tri.zone == FaceZone::LeftBrow || tri.zone == FaceZone::RightBrow ||
                             tri.zone == FaceZone::NoseTip || tri.zone == FaceZone::Lips ||
                             tri.zone == FaceZone::MouthCavity);
        bool isNonSkinFeature = isFeatureTri;

        for (int py = minY; py <= maxY; ++py) {
            for (int px = minX; px <= maxX; ++px) {
                Vec2 p{px + 0.5f, py + 0.5f};
                float w0 = edgeFunc(d1, d2, p) * invArea;
                float w1 = edgeFunc(d2, d0, p) * invArea;
                float w2 = edgeFunc(d0, d1, p) * invArea;
                if (w0 < -1e-3f || w1 < -1e-3f || w2 < -1e-3f) continue;

                float vis = w0 * dstProj.visibility[tri.v0] + w1 * dstProj.visibility[tri.v1] + w2 * dstProj.visibility[tri.v2];
                float msk = w0 * verts[tri.v0].blendMask + w1 * verts[tri.v1].blendMask + w2 * verts[tri.v2].blendMask;
                float rimG = w0 * verts[tri.v0].rimGuard + w1 * verts[tri.v1].rimGuard + w2 * verts[tri.v2].rimGuard;
                if (vis < 0.03f || msk < 0.01f) continue;

                // Sample directly from source image (or optional side image if primary source grazing)
                float sVis = w0 * srcProj.visibility[tri.v0] + w1 * srcProj.visibility[tri.v1] + w2 * srcProj.visibility[tri.v2];
                Vec2 sp = s0 * w0 + s1 * w1 + s2 * w2;
                float sRgba[4];
                if (sideImg && sideImg->valid() && sideProj && sideProj->screenPos.size() >= ANCHOR_COUNT) {
                    float sideVis = w0 * sideProj->visibility[tri.v0] + w1 * sideProj->visibility[tri.v1] + w2 * sideProj->visibility[tri.v2];
                    if (sideVis > sVis + 0.12f) {
                        Vec2 ssp = sideProj->screenPos[tri.v0] * w0 + sideProj->screenPos[tri.v1] * w1 + sideProj->screenPos[tri.v2] * w2;
                        sampleBilinearRGBA(*sideImg, ssp.x, ssp.y, sRgba);
                    } else {
                        sampleBilinearRGBA(srcImg, sp.x, sp.y, sRgba);
                    }
                } else {
                    sampleBilinearRGBA(srcImg, sp.x, sp.y, sRgba);
                }

                // Foreground Target bangs/glasses guard via CIELAB distance from Target cheek skin
                float fgKeep = 1.0f;
                size_t dIdx = (static_cast<size_t>(py) * rW + px) * 3;
                if (rimG > 0.08f && colorModel.dstSkin.valid && tuning.occlusionSensitivity > 0.05f) {
                    float dL, da, db;
                    rgbToLab(dstRoi[dIdx], dstRoi[dIdx + 1], dstRoi[dIdx + 2], dL, da, db);
                    float dE = std::sqrt((dL - colorModel.dstSkin.meanL) * (dL - colorModel.dstSkin.meanL) * 0.35f +
                                         (da - colorModel.dstSkin.meanA) * (da - colorModel.dstSkin.meanA) +
                                         (db - colorModel.dstSkin.meanB) * (db - colorModel.dstSkin.meanB));
                    float nonSkin = smoothstep(14.0f, 28.0f, dE);
                    fgKeep = 1.0f - nonSkin * rimG * tuning.occlusionSensitivity;
                }

                // Color & 2D Illumination Plane transfer in CIELAB
                float outR = sRgba[0], outG = sRgba[1], outB = sRgba[2];
                if (colorModel.valid) {
                    float sL, sa, sb;
                    rgbToLab(sRgba[0], sRgba[1], sRgba[2], sL, sa, sb);
                    float nx = (px * 2.0f / std::max(1, rW)) - 1.0f;
                    float ny = (py * 2.0f / std::max(1, rH)) - 1.0f;
                    float planeShift = (colorModel.lumaPlane[0] + colorModel.lumaPlane[1] * nx + colorModel.lumaPlane[2] * ny) * tuning.relightStrength;
                    float sSkinP = HybridAligner::skinProbability(clampU8(sRgba[0]), clampU8(sRgba[1]), clampU8(sRgba[2]));
                    float skinW = isNonSkinFeature ? (sSkinP * 0.45f) : smoothstep(0.12f, 0.55f, sSkinP);

                    float newL = sL + planeShift;
                    if (skinW > 0.2f) {
                        float stretchedL = (sL - colorModel.srcSkin.meanL) * colorModel.scaleL + colorModel.dstSkin.meanL + (colorModel.lumaPlane[1] * nx + colorModel.lumaPlane[2] * ny) * tuning.relightStrength;
                        newL = newL * (1.0f - skinW * 0.5f) + stretchedL * (skinW * 0.5f);
                    }
                    float chromaW = 0.45f * (1.0f - skinW) + tuning.skinMatchStrength * skinW;
                    float newA = sa + colorModel.deltaA * chromaW;
                    float newB = sb + colorModel.deltaB * chromaW;
                    labToRgb(clampf(newL, 0.0f, 100.0f), newA, newB, outR, outG, outB);
                }

                // Preserve natural eye gaze / inner mouth expression subtly so stretched mesh eyes look natural
                if (tri.zone == FaceZone::LeftEye || tri.zone == FaceZone::RightEye ||
                    tri.zone == FaceZone::MouthCavity) {
                    outR = outR * 0.78f + dstRoi[dIdx + 0] * 0.22f;
                    outG = outG * 0.78f + dstRoi[dIdx + 1] * 0.22f;
                    outB = outB * 0.78f + dstRoi[dIdx + 2] * 0.22f;
                }

                srcWarp[dIdx + 0] = outR;
                srcWarp[dIdx + 1] = outG;
                srcWarp[dIdx + 2] = outB;

                float finalMask = smoothstep(0.06f, 0.90f, msk) * vis * fgKeep;
                maskBuf[static_cast<size_t>(py) * rW + px] = clampf(finalMask, 0.0f, 1.0f);
                if (tri.zone == FaceZone::LeftBrow || tri.zone == FaceZone::RightBrow ||
                    tri.zone == FaceZone::NoseTip || tri.zone == FaceZone::Lips) {
                    inpaintMask[static_cast<size_t>(py) * rW + px] = finalMask;
                } else if (tri.zone == FaceZone::LeftEye || tri.zone == FaceZone::RightEye) {
                    inpaintMask[static_cast<size_t>(py) * rW + px] = finalMask * 0.15f;
                }
            }
        }
    }

    // 2. Target Feature Suppression (blur underlying brows/nostrils/lips so wider target features don't ghost)
    std::vector<float> dstBlur;
    int blurRad = std::max(6, rW / 24);
    separableBlurF32(dstRoi, rW, rH, 3, dstBlur, blurRad);
    for (int i = 0; i < rW * rH; ++i) {
        float im = inpaintMask[i];
        if (im > 0.02f) {
            for (int c = 0; c < 3; ++c) {
                dstRoi[i * 3 + c] = dstRoi[i * 3 + c] * (1.0f - im * 0.85f) + dstBlur[i * 3 + c] * (im * 0.85f);
            }
        }
    }

    // 3. True 5-Level Burt-Adelson Laplacian Pyramid Blend inside ROI
    constexpr int LEVELS = 5;
    std::vector<float> gSrc[LEVELS], gDst[LEVELS], gMsk[LEVELS];
    int lW[LEVELS], lH[LEVELS];

    gSrc[0] = std::move(srcWarp);
    gDst[0] = std::move(dstRoi);
    gMsk[0] = std::move(maskBuf);
    lW[0] = rW; lH[0] = rH;

    for (int lv = 1; lv < LEVELS; ++lv) {
        downsample2x(gSrc[lv - 1], lW[lv - 1], lH[lv - 1], 3, gSrc[lv], lW[lv], lH[lv]);
        downsample2x(gDst[lv - 1], lW[lv - 1], lH[lv - 1], 3, gDst[lv], lW[lv], lH[lv]);
        downsample2x(gMsk[lv - 1], lW[lv - 1], lH[lv - 1], 1, gMsk[lv], lW[lv], lH[lv]);
    }

    // Base level blend
    std::vector<float> recon(static_cast<size_t>(lW[LEVELS - 1]) * lH[LEVELS - 1] * 3);
    for (int i = 0; i < lW[LEVELS - 1] * lH[LEVELS - 1]; ++i) {
        float m = gMsk[LEVELS - 1][i];
        for (int c = 0; c < 3; ++c) {
            recon[i * 3 + c] = gDst[LEVELS - 1][i * 3 + c] * (1.0f - m) + gSrc[LEVELS - 1][i * 3 + c] * m;
        }
    }

    // Reconstruct from coarse (LEVELS-2) up to fine (0)
    for (int lv = LEVELS - 2; lv >= 0; --lv) {
        std::vector<float> upRecon, upSrc, upDst;
        upsample2x(recon, lW[lv + 1], lH[lv + 1], 3, upRecon, lW[lv], lH[lv]);
        upsample2x(gSrc[lv + 1], lW[lv + 1], lH[lv + 1], 3, upSrc, lW[lv], lH[lv]);
        upsample2x(gDst[lv + 1], lW[lv + 1], lH[lv + 1], 3, upDst, lW[lv], lH[lv]);

        int n = lW[lv] * lH[lv];
        recon.resize(static_cast<size_t>(n) * 3);
        const float poreStr = (lv == 0) ? 0.22f : 0.0f;
        for (int i = 0; i < n; ++i) {
            float m = gMsk[lv][i];
            float skinPoreW = 0.0f;
            if (poreStr > 0.005f && m > 0.25f) {
                float dSkin = HybridAligner::skinProbability(
                    clampU8(gDst[0][i * 3 + 0]), clampU8(gDst[0][i * 3 + 1]), clampU8(gDst[0][i * 3 + 2]));
                skinPoreW = poreStr * smoothstep(0.35f, 0.72f, dSkin) * m;
            }
            for (int c = 0; c < 3; ++c) {
                float lapSrc = gSrc[lv][i * 3 + c] - upSrc[i * 3 + c];
                float lapDst = gDst[lv][i * 3 + c] - upDst[i * 3 + c];
                float lapOut = lapDst * (1.0f - m) + lapSrc * m + lapDst * skinPoreW;
                recon[i * 3 + c] = upRecon[i * 3 + c] + lapOut;
            }
        }
    }

    // Write blended ROI back to output image
    for (int y = 0; y < rH; ++y) {
        uint8_t* outRow = outResult.pixels.data() + ((ry0 + y) * W + rx0) * 4;
        for (int x = 0; x < rW; ++x) {
            size_t idx = (static_cast<size_t>(y) * rW + x) * 3;
            outRow[x * 4 + 0] = clampU8(recon[idx + 0]);
            outRow[x * 4 + 1] = clampU8(recon[idx + 1]);
            outRow[x * 4 + 2] = clampU8(recon[idx + 2]);
            outRow[x * 4 + 3] = 255;
        }
    }
}

bool RelightAndBlend::updateCachedNeuralBlend(
    const ImageView& dstImg,
    const float fwdMat[6],
    const float invMat[6],
    float colorEmaAlpha,
    NeuralBlendContext& ioCtx) {

    if (!dstImg.valid() || ioCtx.patchSize < 32 || ioCtx.patchRgba.empty()) return false;
    const int ps = ioCtx.patchSize;
    for (int i = 0; i < 6; ++i) ioCtx.fwdMat[i] = fwdMat[i];

    float minX = static_cast<float>(dstImg.width), minY = static_cast<float>(dstImg.height);
    float maxX = 0.0f, maxY = 0.0f;
    const float corners[4][2] = {
        {0.f, 0.f}, {static_cast<float>(ps), 0.f},
        {0.f, static_cast<float>(ps)}, {static_cast<float>(ps), static_cast<float>(ps)}
    };
    for (int c = 0; c < 4; ++c) {
        float tx = invMat[0] * corners[c][0] + invMat[1] * corners[c][1] + invMat[2];
        float ty = invMat[3] * corners[c][0] + invMat[4] * corners[c][1] + invMat[5];
        minX = std::min(minX, tx); maxX = std::max(maxX, tx);
        minY = std::min(minY, ty); maxY = std::max(maxY, ty);
    }

    int pad = std::max(16, static_cast<int>((maxX - minX) * 0.14f));
    int rx0 = std::max(0, static_cast<int>(std::floor(minX)) - pad);
    int ry0 = std::max(0, static_cast<int>(std::floor(minY)) - pad);
    int rx1 = std::min(dstImg.width,  static_cast<int>(std::ceil(maxX)) + pad);
    int ry1 = std::min(dstImg.height, static_cast<int>(std::ceil(maxY)) + pad);
    if (rx1 - rx0 < 16 || ry1 - ry0 < 16) return false;

    int rawW = rx1 - rx0, rawH = ry1 - ry0;
    int rW = std::min(dstImg.width  - rx0, ((rawW + 31) / 32) * 32);
    int rH = std::min(dstImg.height - ry0, ((rawH + 31) / 32) * 32);
    if (rW < 32) { rx0 = std::max(0, std::min(rx0, dstImg.width - 32)); rW = std::min(32, dstImg.width - rx0); }
    if (rH < 32) { ry0 = std::max(0, std::min(ry0, dstImg.height - 32)); rH = std::min(32, dstImg.height - ry0); }
    ioCtx.roiX = rx0; ioCtx.roiY = ry0; ioCtx.roiW = rW; ioCtx.roiH = rH;

    double sSumL = 0, sSumL2 = 0, sSumA = 0, sSumB = 0;
    double dSumL = 0, dSumL2 = 0, dSumA = 0, dSumB = 0;
    float ATA[9] = {0.f}, ATb[3] = {0.f};
    double wTotal = 0.0;
    int colorSamples = 0;
    const float invHalfW = 2.0f / std::max(1, rW);
    const float invHalfH = 2.0f / std::max(1, rH);

    // Sparse 8x8 sampling over cached patchRgba (<0.4 ms)
    for (int y = 0; y < ps; y += 8) {
        for (int x = 0; x < ps; x += 8) {
            size_t idx = (static_cast<size_t>(y) * ps + x) * 4u;
            uint8_t a = ioCtx.patchRgba[idx + 3];
            if (a < 140) continue;
            float tx = invMat[0] * x + invMat[1] * y + invMat[2];
            float ty = invMat[3] * x + invMat[4] * y + invMat[5];
            if (tx < 1.f || tx >= dstImg.width - 1.f || ty < 1.f || ty >= dstImg.height - 1.f) continue;

            float dRgba[4];
            sampleBilinearRGBA(dstImg, tx, ty, dRgba);
            uint8_t sr = ioCtx.patchRgba[idx + 0], sg = ioCtx.patchRgba[idx + 1], sb = ioCtx.patchRgba[idx + 2];
            float dSkin = HybridAligner::skinProbability(clampU8(dRgba[0]), clampU8(dRgba[1]), clampU8(dRgba[2]));
            float sSkin = HybridAligner::skinProbability(sr, sg, sb);
            if (dSkin > 0.35f && sSkin > 0.35f) {
                float sL, sa, sbf, dL, da, dbf;
                rgbToLab(sr, sg, sb, sL, sa, sbf);
                rgbToLab(dRgba[0], dRgba[1], dRgba[2], dL, da, dbf);
                float w = (a / 255.0f) * dSkin * sSkin;
                sSumL += sL * w; sSumL2 += sL * sL * w; sSumA += sa * w; sSumB += sbf * w;
                dSumL += dL * w; dSumL2 += dL * dL * w; dSumA += da * w; dSumB += dbf * w;
                wTotal += w;
                float nx = (tx - rx0) * invHalfW - 1.0f;
                float ny = (ty - ry0) * invHalfH - 1.0f;
                float diffL = dL - sL;
                float row[3] = {1.0f, nx, ny};
                for (int r = 0; r < 3; ++r) {
                    ATb[r] += w * row[r] * diffL;
                    for (int c = 0; c < 3; ++c) ATA[r * 3 + c] += w * row[r] * row[c];
                }
                ++colorSamples;
            }
        }
    }

    ColorTransferModel fresh = {};
    if (colorSamples >= 16 && wTotal > 1e-4) {
        fresh.valid = true;
        fresh.srcSkin.valid = fresh.dstSkin.valid = true;
        fresh.srcSkin.meanL = static_cast<float>(sSumL / wTotal);
        fresh.srcSkin.meanA = static_cast<float>(sSumA / wTotal);
        fresh.srcSkin.meanB = static_cast<float>(sSumB / wTotal);
        fresh.dstSkin.meanL = static_cast<float>(dSumL / wTotal);
        fresh.dstSkin.meanA = static_cast<float>(dSumA / wTotal);
        fresh.dstSkin.meanB = static_cast<float>(dSumB / wTotal);
        float varS = static_cast<float>(sSumL2 / wTotal) - fresh.srcSkin.meanL * fresh.srcSkin.meanL;
        float varD = static_cast<float>(dSumL2 / wTotal) - fresh.dstSkin.meanL * fresh.dstSkin.meanL;
        fresh.srcSkin.stdL = std::sqrt(std::max(1.0f, varS));
        fresh.dstSkin.stdL = std::sqrt(std::max(1.0f, varD));
        fresh.scaleL = clampf(fresh.dstSkin.stdL / std::max(3.5f, fresh.srcSkin.stdL), 0.72f, 1.38f);
        float dLMean = fresh.dstSkin.meanL - fresh.srcSkin.meanL;
        fresh.deltaA = clampf(fresh.dstSkin.meanA - fresh.srcSkin.meanA, -18.0f, 18.0f);
        fresh.deltaB = clampf(fresh.dstSkin.meanB - fresh.srcSkin.meanB, -20.0f, 20.0f);
        ATA[0] += 2.0f; ATA[4] += 18.0f; ATA[8] += 18.0f;
        if (!solveLinearSystem(3, ATA, ATb, fresh.lumaPlane)) {
            fresh.lumaPlane[0] = dLMean; fresh.lumaPlane[1] = 0.0f; fresh.lumaPlane[2] = 0.0f;
        }
        fresh.lumaPlane[0] = clampf(fresh.lumaPlane[0], -28.0f, 28.0f);
        fresh.lumaPlane[1] = clampf(fresh.lumaPlane[1], -16.0f, 16.0f);
        fresh.lumaPlane[2] = clampf(fresh.lumaPlane[2], -16.0f, 16.0f);

        if (ioCtx.colorModel.valid && colorEmaAlpha > 0.01f && colorEmaAlpha < 0.99f) {
            float t = colorEmaAlpha;
            auto lerp = [t](float a, float b) { return a + (b - a) * t; };
            ioCtx.colorModel.scaleL = lerp(ioCtx.colorModel.scaleL, fresh.scaleL);
            ioCtx.colorModel.deltaA = lerp(ioCtx.colorModel.deltaA, fresh.deltaA);
            ioCtx.colorModel.deltaB = lerp(ioCtx.colorModel.deltaB, fresh.deltaB);
            ioCtx.colorModel.srcSkin.meanL = lerp(ioCtx.colorModel.srcSkin.meanL, fresh.srcSkin.meanL);
            ioCtx.colorModel.dstSkin.meanL = lerp(ioCtx.colorModel.dstSkin.meanL, fresh.dstSkin.meanL);
            for (int i = 0; i < 3; ++i)
                ioCtx.colorModel.lumaPlane[i] = lerp(ioCtx.colorModel.lumaPlane[i], fresh.lumaPlane[i]);
        } else {
            ioCtx.colorModel = fresh;
        }
    }
    return true;
}

bool RelightAndBlend::trackKps5OpticalFlow(
    const ImageView& prevImg,
    const ImageView& currImg,
    const float prevKps5[10],
    float outCurrKps5[10],
    float& outConfidence) {

    if (!prevImg.valid() || !currImg.valid() ||
        prevImg.width != currImg.width || prevImg.height != currImg.height) {
        for (int i = 0; i < 10; ++i) outCurrKps5[i] = prevKps5[i];
        outConfidence = 0.0f;
        return false;
    }

    const int W = prevImg.width, H = prevImg.height;
    auto lumaAt = [&](const ImageView& img, float fx, float fy) -> float {
        int x0 = std::max(0, std::min(W - 2, static_cast<int>(fx)));
        int y0 = std::max(0, std::min(H - 2, static_cast<int>(fy)));
        float wx = clampf(fx - x0, 0.f, 1.f), wy = clampf(fy - y0, 0.f, 1.f);
        auto pL = [&](int x, int y) -> float {
            const uint8_t* p = img.data + (static_cast<size_t>(y) * img.stride + x * 4);
            return p[0] * 0.299f + p[1] * 0.587f + p[2] * 0.114f;
        };
        float l00 = pL(x0, y0), l10 = pL(x0 + 1, y0), l01 = pL(x0, y0 + 1), l11 = pL(x0 + 1, y0 + 1);
        return (l00 * (1.f - wx) + l10 * wx) * (1.f - wy) + (l01 * (1.f - wx) + l11 * wx) * wy;
    };

    // Estimate global coarse center shift first, then refine each of 5 keypoints via Lucas-Kanade 7x7
    const float scales[2] = {2.0f, 1.0f};
    int validPts = 0;
    float totalErr = 0.0f;
    const float maxDisp = std::max(14.0f, std::min(W, H) * 0.08f);

    for (int k = 0; k < 5; ++k) {
        float px = prevKps5[k * 2 + 0];
        float py = prevKps5[k * 2 + 1];
        float dx = 0.0f, dy = 0.0f;
        bool ok = true;

        for (int lv = 0; lv < 2; ++lv) {
            float st = scales[lv];
            for (int iter = 0; iter < 3; ++iter) {
                float sIx2 = 0, sIy2 = 0, sIxy = 0, sIxt = 0, sIyt = 0;
                for (int wy = -3; wy <= 3; ++wy) {
                    for (int wx = -3; wx <= 3; ++wx) {
                        float sx = px + wx * st;
                        float sy = py + wy * st;
                        if (sx < 2.f || sx >= W - 2.f || sy < 2.f || sy >= H - 2.f) continue;
                        float ix = 0.5f * (lumaAt(prevImg, sx + 1.f, sy) - lumaAt(prevImg, sx - 1.f, sy));
                        float iy = 0.5f * (lumaAt(prevImg, sx, sy + 1.f) - lumaAt(prevImg, sx, sy - 1.f));
                        float cx = sx + dx, cy = sy + dy;
                        if (cx < 1.f || cx >= W - 1.f || cy < 1.f || cy >= H - 1.f) continue;
                        float it = lumaAt(currImg, cx, cy) - lumaAt(prevImg, sx, sy);
                        sIx2 += ix * ix; sIy2 += iy * iy; sIxy += ix * iy;
                        sIxt += ix * it; sIyt += iy * it;
                    }
                }
                float det = sIx2 * sIy2 - sIxy * sIxy;
                if (det < 25.0f) { ok = false; break; }
                float stepX = -(sIy2 * sIxt - sIxy * sIyt) / det;
                float stepY = -(sIx2 * sIyt - sIxy * sIxt) / det;
                dx = clampf(dx + clampf(stepX, -6.0f, 6.0f), -maxDisp, maxDisp);
                dy = clampf(dy + clampf(stepY, -6.0f, 6.0f), -maxDisp, maxDisp);
                if (stepX * stepX + stepY * stepY < 0.02f) break;
            }
        }
        // Residual photometric MAD check
        float err = 0.0f; int cnt = 0;
        for (int wy = -2; wy <= 2; ++wy) {
            for (int wx = -2; wx <= 2; ++wx) {
                float sx = px + wx, sy = py + wy, cx = sx + dx, cy = sy + dy;
                if (sx >= 1 && sx < W - 1 && sy >= 1 && sy < H - 1 && cx >= 1 && cx < W - 1 && cy >= 1 && cy < H - 1) {
                    err += std::fabs(lumaAt(currImg, cx, cy) - lumaAt(prevImg, sx, sy));
                    ++cnt;
                }
            }
        }
        float mad = (cnt > 0) ? (err / cnt) : 99.0f;
        if (ok && mad < 22.0f) {
            outCurrKps5[k * 2 + 0] = clampf(px + dx, 0.f, static_cast<float>(W - 1));
            outCurrKps5[k * 2 + 1] = clampf(py + dy, 0.f, static_cast<float>(H - 1));
            ++validPts;
            totalErr += mad;
        } else {
            outCurrKps5[k * 2 + 0] = px;
            outCurrKps5[k * 2 + 1] = py;
        }
    }
    if (validPts < 3) {
        outConfidence = 0.0f;
        return false;
    }
    float meanMad = totalErr / validPts;
    outConfidence = clampf((validPts / 5.0f) * (1.0f - meanMad / 24.0f), 0.0f, 1.0f);
    return outConfidence > 0.25f;
}

void RelightAndBlend::computeFrameMetrics(
    const ImageView& img,
    float inOutHist16[16],
    float& outBlurScore,
    float& outSceneDelta,
    float& outMeanLuma) {

    outSceneDelta = 0.0f; outBlurScore = 0.0f; outMeanLuma = 0.0f;
    if (!img.valid() || !inOutHist16) return;

    float newHist[16] = {0.0f};
    const int W = img.width, H = img.height;
    const int stepX = std::max(4, W / 48), stepY = std::max(4, H / 48);
    int samples = 0;
    double sumL = 0.0, sumLap2 = 0.0;
    auto luma = [&](int x, int y) -> float {
        const uint8_t* p = img.data + (static_cast<size_t>(y) * img.stride + x * 4);
        return p[0] * 0.299f + p[1] * 0.587f + p[2] * 0.114f;
    };

    for (int y = stepY; y < H - stepY; y += stepY) {
        for (int x = stepX; x < W - stepX; x += stepX) {
            float c = luma(x, y);
            int bin = std::max(0, std::min(15, static_cast<int>(c * 15.99f / 255.0f)));
            newHist[bin] += 1.0f;
            sumL += c;
            float lap = -4.f * c + luma(x - 1, y) + luma(x + 1, y) + luma(x, y - 1) + luma(x, y + 1);
            sumLap2 += lap * lap;
            ++samples;
        }
    }
    if (samples > 0) {
        float invS = 1.0f / samples;
        outMeanLuma = static_cast<float>(sumL * invS / 255.0);
        outBlurScore = clampf(static_cast<float>(std::sqrt(sumLap2 * invS) / 28.0), 0.0f, 1.0f);
        float prevSum = 0.0f;
        for (int i = 0; i < 16; ++i) prevSum += inOutHist16[i];
        for (int i = 0; i < 16; ++i) {
            newHist[i] *= invS;
            if (prevSum > 0.5f) outSceneDelta += std::fabs(newHist[i] - inOutHist16[i]);
            inOutHist16[i] = newHist[i];
        }
        outSceneDelta *= 0.5f;
    }
}

void RelightAndBlend::applyProGradeAndFx(
    ImageView& img,
    const ProGradeParams& fx,
    const float* optionalKps5,
    const float* optionalMatte256,
    const float* /*optionalFwdMat6*/) {

    if (!img.valid()) return;
    uint8_t* rgba = img.data;
    const int w = img.width, h = img.height, strideBytes = img.stride;
    (void)optionalMatte256;

    const bool hasTone = (std::fabs(fx.brightness) > 0.005f || std::fabs(fx.exposure) > 0.005f ||
                          std::fabs(fx.contrast) > 0.005f || std::fabs(fx.saturation) > 0.005f ||
                          std::fabs(fx.warmth) > 0.005f || std::fabs(fx.tint) > 0.005f ||
                          std::fabs(fx.highlights) > 0.005f || std::fabs(fx.shadows) > 0.005f ||
                          std::fabs(fx.clarity) > 0.005f || std::fabs(fx.dehaze) > 0.005f ||
                          fx.lutId != 0 || fx.vignette > 0.005f || fx.grain > 0.005f);
    const bool hasFaceFx = (optionalKps5 != nullptr) &&
                           (fx.bokehBlur > 0.01f || fx.bwBackground > 0.01f || fx.deShine > 0.01f ||
                            fx.underEyeBright > 0.01f || fx.teethBright > 0.01f ||
                            fx.eyeClarity > 0.01f || fx.lipTint > 0.01f || fx.neckBridge > 0.01f);
    if (!hasTone && !hasFaceFx) return;

    float fcx = 0.5f, fcy = 0.5f, fr = 0.25f;
    if (optionalKps5) {
        fcx = ((optionalKps5[0] + optionalKps5[2] + optionalKps5[4]) / 3.0f) / std::max(1, w);
        fcy = ((optionalKps5[1] + optionalKps5[3] + optionalKps5[7] + optionalKps5[9]) / 4.0f) / std::max(1, h);
        float eyeSpan = std::hypot(optionalKps5[2] - optionalKps5[0], optionalKps5[3] - optionalKps5[1]) / std::max(1, w);
        fr = clampf(eyeSpan * 1.45f, 0.08f, 0.55f);
    }

    const float expMul = std::pow(2.0f, clampf(fx.exposure + fx.brightness * 0.65f, -2.0f, 2.0f));
    const float conMul = 1.0f + clampf(fx.contrast, -0.7f, 0.9f);
    const float satMul = 1.0f + clampf(fx.saturation, -1.0f, 1.0f);
    const float fr2 = std::max(0.006f, fr * fr);

    std::vector<uint8_t> blurBg;
    int bw = 0, bh = 0;
    if (hasFaceFx && fx.bokehBlur > 0.02f) {
        bw = std::max(16, w / 6);
        bh = std::max(16, h / 6);
        blurBg.resize(static_cast<size_t>(bw) * bh * 3);
        for (int by = 0; by < bh; ++by) {
            int sy = std::min(h - 1, (by * h) / bh);
            const uint8_t* srcRow = rgba + static_cast<size_t>(sy) * strideBytes;
            for (int bx = 0; bx < bw; ++bx) {
                int sx = std::min(w - 1, (bx * w) / bw);
                blurBg[(static_cast<size_t>(by) * bw + bx) * 3 + 0] = srcRow[sx * 4 + 0];
                blurBg[(static_cast<size_t>(by) * bw + bx) * 3 + 1] = srcRow[sx * 4 + 1];
                blurBg[(static_cast<size_t>(by) * bw + bx) * 3 + 2] = srcRow[sx * 4 + 2];
            }
        }
        std::vector<uint8_t> tmp(blurBg.size());
        for (int pass = 0; pass < 2; ++pass) {
            for (int by = 0; by < bh; ++by) {
                for (int bx = 0; bx < bw; ++bx) {
                    int rSum = 0, gSum = 0, bSum = 0, cnt = 0;
                    for (int dy = -2; dy <= 2; ++dy) {
                        int yy = std::max(0, std::min(bh - 1, by + dy));
                        for (int dx = -2; dx <= 2; ++dx) {
                            int xx = std::max(0, std::min(bw - 1, bx + dx));
                            size_t bi = (static_cast<size_t>(yy) * bw + xx) * 3;
                            rSum += blurBg[bi]; gSum += blurBg[bi + 1]; bSum += blurBg[bi + 2];
                            ++cnt;
                        }
                    }
                    size_t oi = (static_cast<size_t>(by) * bw + bx) * 3;
                    tmp[oi] = rSum / cnt; tmp[oi + 1] = gSum / cnt; tmp[oi + 2] = bSum / cnt;
                }
            }
            blurBg.swap(tmp);
        }
    }

    const float invW = 1.0f / std::max(1, w - 1);
    const float invH = 1.0f / std::max(1, h - 1);

    float neckDr = 0.0f, neckDg = 0.0f, neckDb = 0.0f;
    bool hasNeckBridge = false;
    if (hasFaceFx && fx.neckBridge > 0.01f) {
        double cR = 0.0, cG = 0.0, cB = 0.0, nR = 0.0, nG = 0.0, nB = 0.0;
        int cCnt = 0, nCnt = 0;
        const int cy0 = std::max(0, static_cast<int>((fcy + fr * 0.35f) * h));
        const int cy1 = std::min(h - 1, static_cast<int>((fcy + fr * 0.72f) * h));
        const int ny0 = std::max(0, static_cast<int>((fcy + fr * 0.92f) * h));
        const int ny1 = std::min(h - 1, static_cast<int>((fcy + fr * 1.38f) * h));
        const int xMin = std::max(0, static_cast<int>((fcx - fr * 0.36f) * w));
        const int xMax = std::min(w - 1, static_cast<int>((fcx + fr * 0.36f) * w));
        for (int yy = cy0; yy <= cy1; yy += 3) {
            const uint8_t* row = rgba + static_cast<size_t>(yy) * strideBytes;
            for (int xx = xMin; xx <= xMax; xx += 3) {
                cR += row[xx * 4 + 0]; cG += row[xx * 4 + 1]; cB += row[xx * 4 + 2]; ++cCnt;
            }
        }
        for (int yy = ny0; yy <= ny1; yy += 3) {
            const uint8_t* row = rgba + static_cast<size_t>(yy) * strideBytes;
            for (int xx = xMin; xx <= xMax; xx += 3) {
                nR += row[xx * 4 + 0]; nG += row[xx * 4 + 1]; nB += row[xx * 4 + 2]; ++nCnt;
            }
        }
        if (cCnt >= 8 && nCnt >= 8) {
            neckDr = clampf(static_cast<float>((nR / nCnt - cR / cCnt) / 255.0), -0.18f, 0.18f);
            neckDg = clampf(static_cast<float>((nG / nCnt - cG / cCnt) / 255.0), -0.18f, 0.18f);
            neckDb = clampf(static_cast<float>((nB / nCnt - cB / cCnt) / 255.0), -0.18f, 0.18f);
            hasNeckBridge = true;
        }
    }

    for (int y = 0; y < h; ++y) {
        uint8_t* row = rgba + static_cast<size_t>(y) * strideBytes;
        float ny = y * invH;
        for (int x = 0; x < w; ++x) {
            float nx = x * invW;
            float r = row[x * 4 + 0] / 255.0f;
            float g = row[x * 4 + 1] / 255.0f;
            float b = row[x * 4 + 2] / 255.0f;

            if (hasFaceFx) {
                float dx = (nx - fcx);
                float dy = (ny - fcy) * 0.78f;
                float dist2 = (dx * dx + dy * dy) / fr2;
                float bgMask = smoothstep(1.05f, 2.35f, dist2);
                if (fx.bokehBlur > 0.02f && !blurBg.empty() && bgMask > 0.01f) {
                    float fxB = nx * (bw - 1), fyB = ny * (bh - 1);
                    int x0 = std::min(bw - 2, static_cast<int>(fxB)), y0 = std::min(bh - 2, static_cast<int>(fyB));
                    float wx = fxB - x0, wy = fyB - y0;
                    auto samp = [&](int c) {
                        float v00 = blurBg[(y0 * bw + x0) * 3 + c];
                        float v10 = blurBg[(y0 * bw + x0 + 1) * 3 + c];
                        float v01 = blurBg[((y0 + 1) * bw + x0) * 3 + c];
                        float v11 = blurBg[((y0 + 1) * bw + x0 + 1) * 3 + c];
                        return ((v00 * (1 - wx) + v10 * wx) * (1 - wy) + (v01 * (1 - wx) + v11 * wx) * wy) / 255.0f;
                    };
                    float k = bgMask * clampf(fx.bokehBlur, 0.f, 1.f);
                    r = r * (1.f - k) + samp(0) * k;
                    g = g * (1.f - k) + samp(1) * k;
                    b = b * (1.f - k) + samp(2) * k;
                }
                if (fx.bwBackground > 0.01f && bgMask > 0.01f) {
                    float lum = 0.299f * r + 0.587f * g + 0.114f * b;
                    float k = bgMask * clampf(fx.bwBackground, 0.f, 1.f);
                    r = r * (1.f - k) + lum * k;
                    g = g * (1.f - k) + lum * k;
                    b = b * (1.f - k) + lum * k;
                }
                if (dist2 < 1.15f) {
                    float faceIn = 1.0f - smoothstep(0.65f, 1.15f, dist2);
                    float lum = 0.299f * r + 0.587f * g + 0.114f * b;
                    if (fx.deShine > 0.01f && lum > 0.72f) {
                        float spec = smoothstep(0.72f, 0.96f, lum) * fx.deShine * faceIn;
                        r -= (r - lum * 0.88f) * spec * 0.45f;
                        g -= (g - lum * 0.86f) * spec * 0.45f;
                        b -= (b - lum * 0.84f) * spec * 0.45f;
                    }
                    if (fx.lipTint > 0.01f && ny > fcy + fr * 0.16f && ny < fcy + fr * 0.52f && std::fabs(dx) < fr * 0.35f) {
                        if (r > g * 1.12f && r > b * 1.15f) {
                            float lw = fx.lipTint * 0.22f;
                            r = clampf(r + lw * 0.18f, 0.f, 1.f);
                            g = clampf(g - lw * 0.06f, 0.f, 1.f);
                            b = clampf(b - lw * 0.03f, 0.f, 1.f);
                        }
                    }
                    if (fx.underEyeBright > 0.01f && ny > fcy - fr * 0.12f && ny < fcy + fr * 0.14f) {
                        float lift = fx.underEyeBright * 0.08f * faceIn;
                        r += lift; g += lift; b += lift;
                    }
                    if (fx.teethBright > 0.01f && ny > fcy + fr * 0.18f && ny < fcy + fr * 0.44f) {
                        if (r > 0.55f && g > 0.52f && b > 0.46f && (r - b) < 0.22f) {
                            float wLift = fx.teethBright * 0.14f;
                            float avg = (r + g + b) * 0.3333f + wLift * 0.4f;
                            r = r * (1.f - wLift) + avg * wLift;
                            g = g * (1.f - wLift) + avg * wLift;
                            b = b * (1.f - wLift) + (avg + 0.03f) * wLift;
                        }
                    }
                }
                if (hasNeckBridge && ny > fcy + fr * 0.50f && ny < fcy + fr * 1.18f && std::fabs(dx) < fr * 0.72f) {
                    float vy = (ny - (fcy + fr * 0.50f)) / std::max(0.02f, fr * 0.68f);
                    float bell = std::sin(clampf(vy, 0.f, 1.f) * 3.1415926f);
                    float hx = 1.0f - smoothstep(fr * 0.32f, fr * 0.72f, std::fabs(dx));
                    float nw = bell * hx * clampf(fx.neckBridge, 0.f, 1.f) * 0.70f;
                    r = clampf(r + neckDr * nw, 0.f, 1.f);
                    g = clampf(g + neckDg * nw, 0.f, 1.f);
                    b = clampf(b + neckDb * nw, 0.f, 1.f);
                }
            }

            if (hasTone) {
                r *= expMul; g *= expMul; b *= expMul;
                r += fx.warmth * 0.10f + fx.tint * 0.04f;
                g -= fx.tint * 0.06f;
                b -= fx.warmth * 0.10f - fx.tint * 0.04f;

                float lum = 0.299f * r + 0.587f * g + 0.114f * b;
                float hiW = smoothstep(0.55f, 1.0f, lum);
                float shW = 1.0f - smoothstep(0.0f, 0.45f, lum);
                float deltaL = fx.highlights * hiW * 0.28f + fx.shadows * shW * 0.28f;
                r += deltaL; g += deltaL; b += deltaL;

                float deh = fx.dehaze * 0.18f + fx.clarity * 0.12f;
                r = (r - 0.5f) * (conMul + deh) + 0.5f - deh * 0.12f;
                g = (g - 0.5f) * (conMul + deh) + 0.5f - deh * 0.12f;
                b = (b - 0.5f) * (conMul + deh) + 0.5f - deh * 0.12f;

                float lum2 = 0.299f * r + 0.587f * g + 0.114f * b;
                r = lum2 + (r - lum2) * satMul;
                g = lum2 + (g - lum2) * satMul;
                b = lum2 + (b - lum2) * satMul;

                if (fx.lutId != 0 && fx.lutStrength > 0.01f) {
                    float lr = r, lg = g, lb = b;
                    switch (fx.lutId) {
                        case 1: lr = r * 1.06f + 0.02f; lg = g * 1.01f; lb = b * 0.90f + 0.04f * (1.f - lum2); break;
                        case 2: lr = (r - 0.5f) * 1.15f + 0.52f; lg = (g - 0.5f) * 1.10f + 0.50f; lb = (b - 0.5f) * 1.05f + 0.47f; break;
                        case 3: { float g9 = 0.299f * r + 0.587f * g + 0.114f * b; lr = lg = lb = (g9 - 0.5f) * 1.30f + 0.5f; break; }
                        case 4: lr = r * 0.94f + 0.05f; lg = g * 0.98f + 0.04f; lb = b * 1.06f + 0.04f; break;
                        case 5: lr = r * 1.12f; lg = g * 1.03f; lb = b * 0.85f; break;
                        case 6: lr = r * 0.88f + 0.03f; lg = g * 0.96f + 0.02f; lb = b * 1.18f + 0.04f; break;
                        case 7: lr = (r - 0.5f) * 1.22f + 0.52f; lg = (g - 0.5f) * 1.16f + 0.50f; lb = (b - 0.5f) * 1.12f + 0.48f; break;
                        case 8: lr = r * 0.95f + 0.03f; lg = g * 0.99f + 0.03f; lb = b * 0.92f + 0.04f; break;
                        case 9: lr = (r - 0.5f) * 1.28f + 0.5f; lg = (g - 0.5f) * 1.24f + 0.5f; lb = (b - 0.5f) * 1.26f + 0.5f; break;
                        case 10: lr = r * 1.08f; lg = g * 1.01f; lb = b * 0.82f; break;
                        case 11: lr = r * 0.90f; lg = g * 1.02f; lb = b * 1.10f; break;
                        default: break;
                    }
                    float k = clampf(fx.lutStrength, 0.f, 1.f);
                    r = r * (1.f - k) + lr * k;
                    g = g * (1.f - k) + lg * k;
                    b = b * (1.f - k) + lb * k;
                }

                if (fx.vignette > 0.005f) {
                    float vx = nx - 0.5f, vy = ny - 0.5f;
                    float vr2 = vx * vx + vy * vy;
                    float vig = 1.0f - clampf(vr2 * 1.8f * fx.vignette, 0.0f, 0.82f);
                    r *= vig; g *= vig; b *= vig;
                }
                if (fx.grain > 0.005f) {
                    uint32_t hsh = static_cast<uint32_t>(x * 73856093u ^ y * 19349663u ^ 83492791u);
                    hsh ^= hsh >> 13; hsh *= 1274126177u;
                    float gn = (static_cast<int>(hsh & 255u) - 128) / 128.0f * fx.grain * 0.085f;
                    r += gn; g += gn; b += gn;
                }
            }

            row[x * 4 + 0] = clampU8(r * 255.0f);
            row[x * 4 + 1] = clampU8(g * 255.0f);
            row[x * 4 + 2] = clampU8(b * 255.0f);
        }
    }
}

void RelightAndBlend::applyBrushStroke(
    const ImageView* origImg,
    ImageView& workImg,
    float cxNorm, float cyNorm, float radiusPx,
    int mode, float strength) {

    if (!workImg.valid()) return;
    uint8_t* rgba = workImg.data;
    const uint8_t* origRgba = (origImg && origImg->valid() && origImg->width == workImg.width && origImg->height == workImg.height) ? origImg->data : nullptr;
    const int origStride = origRgba ? origImg->stride : 0;
    const int w = workImg.width, h = workImg.height, strideBytes = workImg.stride;
    int cx = static_cast<int>(cxNorm <= 1.05f ? cxNorm * w : cxNorm);
    int cy = static_cast<int>(cyNorm <= 1.05f ? cyNorm * h : cyNorm);
    int rad = std::max(4, static_cast<int>(radiusPx));
    int x0 = std::max(0, cx - rad), x1 = std::min(w - 1, cx + rad);
    int y0 = std::max(0, cy - rad), y1 = std::min(h - 1, cy + rad);
    float r2Max = static_cast<float>(rad * rad);
    float str = clampf(strength, 0.05f, 1.0f);

    if (mode == 0 && origRgba != nullptr) {
        for (int y = y0; y <= y1; ++y) {
            uint8_t* dstRow = rgba + static_cast<size_t>(y) * strideBytes;
            const uint8_t* srcRow = origRgba + static_cast<size_t>(y) * origStride;
            for (int x = x0; x <= x1; ++x) {
                float d2 = static_cast<float>((x - cx) * (x - cx) + (y - cy) * (y - cy));
                if (d2 >= r2Max) continue;
                float wBrush = (1.0f - smoothstep(0.25f * r2Max, r2Max, d2)) * str;
                for (int c = 0; c < 3; ++c) {
                    dstRow[x * 4 + c] = clampU8(dstRow[x * 4 + c] * (1.f - wBrush) + srcRow[x * 4 + c] * wBrush);
                }
            }
        }
    } else if (mode == 1 || mode == 3) {
        std::vector<uint8_t> patch(static_cast<size_t>(y1 - y0 + 1) * (x1 - x0 + 1) * 3);
        int pw = x1 - x0 + 1;
        int kRad = (mode == 1) ? std::max(5, rad / 4) : std::max(3, rad / 5);
        for (int y = y0; y <= y1; ++y) {
            for (int x = x0; x <= x1; ++x) {
                int rS = 0, gS = 0, bS = 0, cnt = 0;
                for (int dy = -kRad; dy <= kRad; dy += 2) {
                    int yy = std::max(0, std::min(h - 1, y + dy));
                    const uint8_t* row = rgba + static_cast<size_t>(yy) * strideBytes;
                    for (int dx = -kRad; dx <= kRad; dx += 2) {
                        int xx = std::max(0, std::min(w - 1, x + dx));
                        rS += row[xx * 4 + 0]; gS += row[xx * 4 + 1]; bS += row[xx * 4 + 2];
                        ++cnt;
                    }
                }
                size_t pi = (static_cast<size_t>(y - y0) * pw + (x - x0)) * 3;
                patch[pi + 0] = rS / cnt; patch[pi + 1] = gS / cnt; patch[pi + 2] = bS / cnt;
            }
        }
        for (int y = y0; y <= y1; ++y) {
            uint8_t* row = rgba + static_cast<size_t>(y) * strideBytes;
            for (int x = x0; x <= x1; ++x) {
                float d2 = static_cast<float>((x - cx) * (x - cx) + (y - cy) * (y - cy));
                if (d2 >= r2Max) continue;
                float wBrush = (1.0f - smoothstep(0.25f * r2Max, r2Max, d2)) * str;
                size_t pi = (static_cast<size_t>(y - y0) * pw + (x - x0)) * 3;
                for (int c = 0; c < 3; ++c) {
                    row[x * 4 + c] = clampU8(row[x * 4 + c] * (1.f - wBrush) + patch[pi + c] * wBrush);
                }
            }
        }
    } else if (mode == 2) {
        int block = std::max(8, rad / 3);
        for (int y = y0; y <= y1; ++y) {
            uint8_t* row = rgba + static_cast<size_t>(y) * strideBytes;
            int by = std::min(h - 1, (y / block) * block + block / 2);
            const uint8_t* bRow = rgba + static_cast<size_t>(by) * strideBytes;
            for (int x = x0; x <= x1; ++x) {
                float d2 = static_cast<float>((x - cx) * (x - cx) + (y - cy) * (y - cy));
                if (d2 >= r2Max) continue;
                int bx = std::min(w - 1, (x / block) * block + block / 2);
                row[x * 4 + 0] = bRow[bx * 4 + 0];
                row[x * 4 + 1] = bRow[bx * 4 + 1];
                row[x * 4 + 2] = bRow[bx * 4 + 2];
            }
        }
    }
}

void RelightAndBlend::blurBystanderFaces(
    ImageView& workImg,
    const float* boxesXyxy,
    int count) {

    if (!workImg.valid() || !boxesXyxy || count <= 0) return;
    const int w = workImg.width, h = workImg.height, strideBytes = workImg.stride;
    uint8_t* rgba = workImg.data;
    for (int i = 0; i < count; ++i) {
        const float bx0 = boxesXyxy[i * 4 + 0];
        const float by0 = boxesXyxy[i * 4 + 1];
        const float bx1 = boxesXyxy[i * 4 + 2];
        const float by1 = boxesXyxy[i * 4 + 3];
        const float bw = bx1 - bx0;
        const float bh = by1 - by0;
        if (bw < 12.f || bh < 12.f) continue;

        const float cx = 0.5f * (bx0 + bx1);
        const float cy = 0.5f * (by0 + by1);
        const float rx = std::max(8.f, bw * 0.62f);
        const float ry = std::max(8.f, bh * 0.68f);
        const int x0 = std::max(0, static_cast<int>(cx - rx));
        const int x1 = std::min(w - 1, static_cast<int>(cx + rx));
        const int y0 = std::max(0, static_cast<int>(cy - ry));
        const int y1 = std::min(h - 1, static_cast<int>(cy + ry));
        const int block = std::max(8, static_cast<int>(std::min(bw, bh) / 7.f));

        for (int y = y0; y <= y1; ++y) {
            const float dy = (y - cy) / ry;
            uint8_t* row = rgba + static_cast<size_t>(y) * strideBytes;
            const int sy = std::min(h - 1, (y / block) * block + block / 2);
            const uint8_t* bRow = rgba + static_cast<size_t>(sy) * strideBytes;
            for (int x = x0; x <= x1; ++x) {
                const float dx = (x - cx) / rx;
                const float d2 = dx * dx + dy * dy;
                if (d2 >= 1.0f) continue;
                const float alpha = 1.0f - smoothstep(0.55f, 1.0f, d2);
                const int sx = std::min(w - 1, (x / block) * block + block / 2);
                row[x * 4 + 0] = clampU8(row[x * 4 + 0] * (1.f - alpha) + bRow[sx * 4 + 0] * alpha);
                row[x * 4 + 1] = clampU8(row[x * 4 + 1] * (1.f - alpha) + bRow[sx * 4 + 1] * alpha);
                row[x * 4 + 2] = clampU8(row[x * 4 + 2] * (1.f - alpha) + bRow[sx * 4 + 2] * alpha);
            }
        }
    }
}

} // namespace hybridswap
