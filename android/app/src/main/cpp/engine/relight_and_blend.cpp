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
    NeuralBlendContext& outCtx) {

    if (!dstImg.valid() || !patchRgbNchw || !patchMask || patchSize < 32) return false;

    outCtx.patchSize = patchSize;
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
            float ellip = 1.0f - smoothstep(0.74f, 1.02f, r2);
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
                    inpaintMask[static_cast<size_t>(py) * rW + px] = finalMask * 0.55f;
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

} // namespace hybridswap
