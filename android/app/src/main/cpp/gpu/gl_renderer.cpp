#include "gl_renderer.h"
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <algorithm>
#include <cctype>
#include <cstddef>
#include <cstring>
#include <vector>

namespace hybridswap {

namespace {

const char* kQuadVS = R"(#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
out vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
)";

// Crop Target ROI into fboDst[0] (alpha = 1.0 or 0.0 via uAlpha)
const char* kCropFS = R"(#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uTex;
uniform vec4 uRoiRect; // (x0/W, y0/H, roiW/W, roiH/H)
uniform float uAlpha;
out vec4 fragColor;
void main() {
    vec2 uv = uRoiRect.xy + vUv * uRoiRect.zw;
    fragColor = vec4(texture(uTex, uv).rgb, uAlpha);
}
)";

// Wide separable blur for Target brow/nostril/lip feature suppression
const char* kBlurFS = R"(#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uTex;
uniform vec2 uStep;
out vec4 fragColor;
void main() {
    vec4 sum = texture(uTex, vUv) * 0.16;
    sum += texture(uTex, vUv + uStep * 2.0) * 0.14;
    sum += texture(uTex, vUv - uStep * 2.0) * 0.14;
    sum += texture(uTex, vUv + uStep * 5.0) * 0.12;
    sum += texture(uTex, vUv - uStep * 5.0) * 0.12;
    sum += texture(uTex, vUv + uStep * 9.0) * 0.09;
    sum += texture(uTex, vUv - uStep * 9.0) * 0.09;
    sum += texture(uTex, vUv + uStep * 14.0) * 0.07;
    sum += texture(uTex, vUv - uStep * 14.0) * 0.07;
    fragColor = sum;
}
)";

// Direct Image-Space Triangle Warp + Masked CIELAB Color/Plane Transfer + Lab Foreground Shield
const char* kWarpFS = R"(#version 300 es
precision highp float;

in vec2 vSrcUv;
in vec2 vSideUv;
in vec2 vRoiUv;
in float vVis;
in float vSideVis;
in float vMask;
in float vRimGuard;
in float vIsFeat;
in float vInpaint;

uniform sampler2D uSrcTex;
uniform sampler2D uSideTex;
uniform sampler2D uDstRoiTex;

uniform vec4 uColorMeta;    // (valid, hasSide, relightStr, skinMatchStr)
uniform vec4 uPlaneAndOcc;  // (plane0, plane1, plane2, occSens)
uniform vec4 uLabDeltas;    // (deltaA, deltaB, scaleL, srcMeanL)
uniform vec4 uDstLabMean;   // (meanL, meanA, meanB, dstValid)

layout(location = 0) out vec4 outSrcAndMask;
layout(location = 1) out vec4 outInpaint;

vec3 srgb2lin(vec3 c) {
    vec3 lo = c / 12.92;
    vec3 hi = pow((c + 0.055) / 1.055, vec3(2.4));
    return mix(hi, lo, lessThanEqual(c, vec3(0.04045)));
}

vec3 lin2srgb(vec3 u) {
    u = clamp(u, vec3(0.0), vec3(1.0));
    vec3 lo = 12.92 * u;
    vec3 hi = 1.055 * pow(u, vec3(1.0 / 2.4)) - 0.055;
    return mix(hi, lo, lessThanEqual(u, vec3(0.0031308)));
}

vec3 labF(vec3 t) {
    vec3 hi = pow(max(t, vec3(1e-6)), vec3(1.0 / 3.0));
    vec3 lo = 7.787 * t + 16.0 / 116.0;
    return mix(lo, hi, greaterThan(t, vec3(0.008856)));
}

vec3 labInvF(vec3 t) {
    vec3 t3 = t * t * t;
    vec3 lo = (t - 16.0 / 116.0) / 7.787;
    return mix(lo, t3, greaterThan(t3, vec3(0.008856)));
}

vec3 rgb2lab(vec3 c) {
    vec3 lin = srgb2lin(c);
    vec3 xyz = mat3(
        0.4124564, 0.2126729, 0.0193339,
        0.3575761, 0.7151522, 0.1191920,
        0.1804375, 0.0721750, 0.9503041
    ) * lin / vec3(0.95047, 1.00000, 1.08883);
    vec3 f = labF(xyz);
    return vec3(116.0 * f.y - 16.0, 500.0 * (f.x - f.y), 200.0 * (f.y - f.z));
}

vec3 lab2rgb(vec3 lab) {
    float fy = (lab.x + 16.0) / 116.0;
    float fx = lab.y / 500.0 + fy;
    float fz = fy - lab.z / 200.0;
    vec3 xyz = vec3(0.95047, 1.00000, 1.08883) * labInvF(vec3(fx, fy, fz));
    vec3 lin = mat3(
         3.2404542, -0.9692660,  0.0556434,
        -1.5371385,  1.8760108, -0.2040259,
        -0.4985314,  0.0415560,  1.0572252
    ) * xyz;
    return lin2srgb(lin);
}

float skinProb(vec3 c) {
    float y  = dot(c, vec3(0.299, 0.587, 0.114));
    float cb = 0.50196 + dot(c, vec3(-0.168736, -0.331264, 0.5));
    float cr = 0.50196 + dot(c, vec3(0.5, -0.418688, -0.081312));
    if (y < 0.10) return 0.0;
    float dcb = (cb - 0.4196) / 0.0823;
    float dcr = (cr - 0.5843) / 0.0745;
    return exp(-0.5 * (dcb * dcb + dcr * dcr));
}

void main() {
    if (vVis < 0.03 || vMask < 0.01) discard;

    vec3 sCol = texture(uSrcTex, vSrcUv).rgb;
    if (uColorMeta.y > 0.5 && vSideVis > vVis + 0.12) {
        sCol = texture(uSideTex, vSideUv).rgb;
    }
    vec3 dCol = texture(uDstRoiTex, vRoiUv).rgb;

    // Target-Skin CIELAB Distance Foreground Guard (keeps bangs/hair/glasses in front!)
    float fgKeep = 1.0;
    if (vRimGuard > 0.08 && uDstLabMean.w > 0.5 && uPlaneAndOcc.w > 0.05) {
        vec3 dLab = rgb2lab(dCol);
        vec3 diff = dLab - uDstLabMean.xyz;
        float dE = sqrt(diff.x * diff.x * 0.35 + diff.y * diff.y + diff.z * diff.z);
        float nonSkin = smoothstep(14.0, 28.0, dE);
        fgKeep = 1.0 - nonSkin * vRimGuard * uPlaneAndOcc.w;
    }

    // Masked CIELAB Color & 2D Illumination Plane Transfer
    vec3 outRgb = sCol;
    if (uColorMeta.x > 0.5) {
        vec3 sLab = rgb2lab(sCol);
        vec2 nPos = vRoiUv * 2.0 - 1.0;
        float planeShift = (uPlaneAndOcc.x + uPlaneAndOcc.y * nPos.x + uPlaneAndOcc.z * nPos.y) * uColorMeta.z;
        float sp = skinProb(sCol);
        float skinW = (vIsFeat > 0.5) ? (sp * 0.45) : smoothstep(0.12, 0.55, sp);

        float newL = sLab.x + planeShift;
        if (skinW > 0.2) {
            float stL = (sLab.x - uLabDeltas.w) * uLabDeltas.z + uDstLabMean.x
                      + (uPlaneAndOcc.y * nPos.x + uPlaneAndOcc.z * nPos.y) * uColorMeta.z;
            newL = mix(newL, stL, skinW * 0.5);
        }
        float chromaW = mix(0.45, uColorMeta.w, skinW);
        vec3 newLab = vec3(clamp(newL, 0.0, 100.0), sLab.y + uLabDeltas.x * chromaW, sLab.z + uLabDeltas.y * chromaW);
        outRgb = lab2rgb(newLab);
    }

    if (vIsFeat > 1.5) {
        outRgb = mix(outRgb, dCol, 0.22);
    }

    float finalM = clamp(smoothstep(0.06, 0.90, vMask) * vVis * fgKeep, 0.0, 1.0);
    outSrcAndMask = vec4(outRgb, finalM);
    outInpaint = vec4(vInpaint * finalM, 0.0, 0.0, 1.0);
}
)";

const char* kWarpVS = R"(#version 300 es
precision highp float;
layout(location = 0) in vec2 aRoiUv;
layout(location = 1) in vec2 aSrcUv;
layout(location = 2) in vec2 aSideUv;
layout(location = 3) in float aVis;
layout(location = 4) in float aSideVis;
layout(location = 5) in float aMask;
layout(location = 6) in float aRimGuard;
layout(location = 7) in float aIsFeat;
layout(location = 8) in float aInpaint;

out vec2 vSrcUv;
out vec2 vSideUv;
out vec2 vRoiUv;
out float vVis;
out float vSideVis;
out float vMask;
out float vRimGuard;
out float vIsFeat;
out float vInpaint;

void main() {
    gl_Position = vec4(aRoiUv * 2.0 - 1.0, 0.0, 1.0);
    vRoiUv = aRoiUv;
    vSrcUv = aSrcUv;
    vSideUv = aSideUv;
    vVis = aVis;
    vSideVis = aSideVis;
    vMask = aMask;
    vRimGuard = aRimGuard;
    vIsFeat = aIsFeat;
    vInpaint = aInpaint;
}
)";

// Neural Patch 16-Tap Mitchell-Netravali Bicubic Warp + Anti-Mosaic Skin Deblock + Luma Sharpen + CIELAB Match
const char* kNeuralWarpFS = R"(#version 300 es
precision highp float;
in vec2 vUv;

uniform sampler2D uNeuralPatch;
uniform vec4 uRoiBox;           // (rx0, ry0, rW, rH)
uniform vec3 uFwdRow0;          // M_fwd row 0 (Target -> patch)
uniform vec3 uFwdRow1;          // M_fwd row 1
uniform vec4 uColorMeta;        // (valid, relightStr, skinMatchStr, stepUv)
uniform vec4 uPlane;            // (plane0, plane1, plane2, deblockAmt)
uniform vec4 uLabDeltas;        // (deltaA, deltaB, patchSize, invPatchSize)
uniform vec4 uSharpAndContrast; // (sharpAmt, scaleL, srcMeanL, dstMeanL)
uniform float uFastFilter;      // 0.0 = 16-tap Mitchell, 1.0 = 4-tap bilinear-accelerated Mitchell

out vec4 fragColor;

vec3 srgb2lin(vec3 c) {
    vec3 lo = c / 12.92;
    vec3 hi = pow((c + 0.055) / 1.055, vec3(2.4));
    return mix(hi, lo, lessThanEqual(c, vec3(0.04045)));
}

vec3 lin2srgb(vec3 u) {
    u = clamp(u, vec3(0.0), vec3(1.0));
    vec3 lo = 12.92 * u;
    vec3 hi = 1.055 * pow(u, vec3(1.0 / 2.4)) - 0.055;
    return mix(hi, lo, lessThanEqual(u, vec3(0.0031308)));
}

vec3 labF(vec3 t) {
    vec3 hi = pow(max(t, vec3(1e-6)), vec3(1.0 / 3.0));
    vec3 lo = 7.787 * t + 16.0 / 116.0;
    return mix(lo, hi, greaterThan(t, vec3(0.008856)));
}

vec3 labInvF(vec3 t) {
    vec3 t3 = t * t * t;
    vec3 lo = (t - 16.0 / 116.0) / 7.787;
    return mix(lo, t3, greaterThan(t3, vec3(0.008856)));
}

vec3 rgb2lab(vec3 c) {
    vec3 lin = srgb2lin(c);
    vec3 xyz = mat3(
        0.4124564, 0.2126729, 0.0193339,
        0.3575761, 0.7151522, 0.1191920,
        0.1804375, 0.0721750, 0.9503041
    ) * lin / vec3(0.95047, 1.00000, 1.08883);
    vec3 f = labF(xyz);
    return vec3(116.0 * f.y - 16.0, 500.0 * (f.x - f.y), 200.0 * (f.y - f.z));
}

vec3 lab2rgb(vec3 lab) {
    float fy = (lab.x + 16.0) / 116.0;
    float fx = lab.y / 500.0 + fy;
    float fz = fy - lab.z / 200.0;
    vec3 xyz = vec3(0.95047, 1.00000, 1.08883) * labInvF(vec3(fx, fy, fz));
    vec3 lin = mat3(
         3.2404542, -0.9692660,  0.0556434,
        -1.5371385,  1.8760108, -0.2040259,
        -0.4985314,  0.0415560,  1.0572252
    ) * xyz;
    return lin2srgb(lin);
}

float skinProb(vec3 c) {
    float y  = dot(c, vec3(0.299, 0.587, 0.114));
    float cb = 0.50196 + dot(c, vec3(-0.168736, -0.331264, 0.5));
    float cr = 0.50196 + dot(c, vec3(0.5, -0.418688, -0.081312));
    if (y < 0.10) return 0.0;
    float dcb = (cb - 0.4196) / 0.0823;
    float dcr = (cr - 0.5843) / 0.0745;
    return exp(-0.5 * (dcb * dcb + dcr * dcr));
}

float mitchell1D(float x) {
    float a = abs(x);
    if (a < 1.0) {
        return (7.0 * a * a * a - 12.0 * a * a + 5.3333333) / 6.0;
    }
    if (a < 2.0) {
        return (-2.3333333 * a * a * a + 12.0 * a * a - 20.0 * a + 10.6666667) / 6.0;
    }
    return 0.0;
}

vec4 sampleBicubicMitchell(sampler2D tex, vec2 uv, float pSize, float invSize) {
    vec2 texCoords = uv * pSize - 0.5;
    vec2 f = fract(texCoords);
    vec2 base = floor(texCoords);
    vec4 wx = vec4(mitchell1D(f.x + 1.0), mitchell1D(f.x), mitchell1D(1.0 - f.x), mitchell1D(2.0 - f.x));
    vec4 wy = vec4(mitchell1D(f.y + 1.0), mitchell1D(f.y), mitchell1D(1.0 - f.y), mitchell1D(2.0 - f.y));
    vec4 sum = vec4(0.0);
    for (int j = 0; j < 4; ++j) {
        vec4 rowSum = vec4(0.0);
        float sy = clamp((base.y + float(j - 1) + 0.5) * invSize, 0.001, 0.999);
        for (int i = 0; i < 4; ++i) {
            float sx = clamp((base.x + float(i - 1) + 0.5) * invSize, 0.001, 0.999);
            rowSum += texture(tex, vec2(sx, sy)) * wx[i];
        }
        sum += rowSum * wy[j];
    }
    return clamp(sum, vec4(0.0), vec4(1.0));
}

// Fast 4-tap hardware-bilinear Mitchell-style cubic filter (4x fewer texture fetches for video!)
vec4 sampleBicubicFast4Tap(sampler2D tex, vec2 uv, float pSize, float invSize) {
    vec2 tc = uv * pSize - 0.5;
    vec2 tcFloor = floor(tc);
    vec2 f = tc - tcFloor;
    vec2 f2 = f * f;
    vec2 f3 = f2 * f;
    vec2 w0 = f2 - 0.5 * (f3 + f);
    vec2 w1 = 1.5 * f3 - 2.5 * f2 + 1.0;
    vec2 w3 = 0.5 * (f3 - f2);
    vec2 w2 = 1.0 - w0 - w1 - w3;
    vec2 s0 = w0 + w1;
    vec2 s1 = w2 + w3;
    vec2 f0 = w1 / max(s0, vec2(1e-5));
    vec2 f1 = w3 / max(s1, vec2(1e-5));
    vec2 t0 = clamp((tcFloor - 1.0 + f0 + 0.5) * invSize, vec2(0.001), vec2(0.999));
    vec2 t1 = clamp((tcFloor + 1.0 + f1 + 0.5) * invSize, vec2(0.001), vec2(0.999));
    vec4 c00 = texture(tex, vec2(t0.x, t0.y));
    vec4 c10 = texture(tex, vec2(t1.x, t0.y));
    vec4 c01 = texture(tex, vec2(t0.x, t1.y));
    vec4 c11 = texture(tex, vec2(t1.x, t1.y));
    return clamp((c00 * s0.x + c10 * s1.x) * s0.y + (c01 * s0.x + c11 * s1.x) * s1.y, vec4(0.0), vec4(1.0));
}

void main() {
    float pSize = max(uLabDeltas.z, 32.0);
    float invSize = uLabDeltas.w;
    vec2 targetPx = uRoiBox.xy + vUv * uRoiBox.zw;
    vec2 patchPx = vec2(dot(uFwdRow0, vec3(targetPx, 1.0)), dot(uFwdRow1, vec3(targetPx, 1.0)));
    vec2 patchUv = patchPx * invSize;
    if (patchUv.x <= 0.002 || patchUv.x >= 0.998 || patchUv.y <= 0.002 || patchUv.y >= 0.998) {
        discard;
    }

    vec4 p = (uFastFilter > 0.5)
        ? sampleBicubicFast4Tap(uNeuralPatch, patchUv, pSize, invSize)
        : sampleBicubicMitchell(uNeuralPatch, patchUv, pSize, invSize);
    if (p.a <= 0.004) discard;

    vec3 outRgb = p.rgb;

    // Edge-aware anti-mosaic skin deblocking + conservative luma micro-sharpening
    float deblockAmt = uPlane.w;
    float sharpAmt = uSharpAndContrast.x;
    if ((deblockAmt > 0.01 || sharpAmt > 0.01) && p.a > 0.15) {
        float du = uColorMeta.w;
        vec3 cN = texture(uNeuralPatch, patchUv + vec2(0.0, -du)).rgb;
        vec3 cS = texture(uNeuralPatch, patchUv + vec2(0.0,  du)).rgb;
        vec3 cW = texture(uNeuralPatch, patchUv + vec2(-du, 0.0)).rgb;
        vec3 cE = texture(uNeuralPatch, patchUv + vec2( du, 0.0)).rgb;
        vec3 cAvg = 0.25 * (cN + cS + cW + cE);
        float yC = dot(outRgb, vec3(0.299, 0.587, 0.114));
        float yAvg = dot(cAvg, vec3(0.299, 0.587, 0.114));
        float edgeMag = abs(yC - yAvg);

        if (deblockAmt > 0.01) {
            float flatW = (1.0 - smoothstep(0.015, 0.065, edgeMag)) * deblockAmt;
            outRgb = mix(outRgb, cAvg, flatW);
        }
        if (sharpAmt > 0.01) {
            float edgeW = smoothstep(0.025, 0.09, edgeMag);
            float dY = clamp((yC - yAvg) * sharpAmt * edgeW * smoothstep(0.15, 0.70, p.a), -0.055, 0.055);
            outRgb = clamp(outRgb + vec3(dY), vec3(0.0), vec3(1.0));
        }
    }

    if (uColorMeta.x > 0.5) {
        vec3 sLab = rgb2lab(outRgb);
        vec2 nPos = vUv * 2.0 - 1.0;
        float planeShift = (uPlane.x + uPlane.y * nPos.x + uPlane.z * nPos.y) * (uColorMeta.y * 0.55);
        float sp = skinProb(outRgb);
        float skinW = smoothstep(0.15, 0.55, sp);
        float newL = sLab.x + planeShift;
        if (skinW > 0.15) {
            float stL = (sLab.x - uSharpAndContrast.z) * uSharpAndContrast.y + uSharpAndContrast.w
                      + (uPlane.y * nPos.x + uPlane.z * nPos.y) * (uColorMeta.y * 0.55);
            newL = mix(newL, stL, skinW * 0.45);
        }
        float chromaW = uColorMeta.z * 0.62 * skinW;
        vec3 newLab = vec3(
            clamp(newL, 0.0, 100.0),
            sLab.y + uLabDeltas.x * chromaW,
            sLab.z + uLabDeltas.y * chromaW
        );
        outRgb = lab2rgb(newLab);
    }
    fragColor = vec4(outRgb, p.a);
}
)";

// Suppress Target brows/nostrils/lips using blurred surrounding Target skin
const char* kSuppressFS = R"(#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uDstOrig;
uniform sampler2D uDstBlur;
uniform sampler2D uInpaint;
out vec4 fragColor;
void main() {
    vec3 orig = texture(uDstOrig, vUv).rgb;
    vec3 blur = texture(uDstBlur, vUv).rgb;
    float im = texture(uInpaint, vUv).r;
    fragColor = vec4(mix(orig, blur, im * 0.85), 1.0);
}
)";

// 5-tap 2x Gaussian downsample (downsamples RGB + Alpha mask simultaneously)
const char* kDownsampleFS = R"(#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uTex;
uniform vec2 uTexel;
out vec4 fragColor;
void main() {
    vec4 s = texture(uTex, vUv) * 0.25;
    s += texture(uTex, vUv + vec2(-uTexel.x, -uTexel.y)) * 0.125;
    s += texture(uTex, vUv + vec2( uTexel.x, -uTexel.y)) * 0.125;
    s += texture(uTex, vUv + vec2(-uTexel.x,  uTexel.y)) * 0.125;
    s += texture(uTex, vUv + vec2( uTexel.x,  uTexel.y)) * 0.125;
    s += texture(uTex, vUv + vec2(-2.0 * uTexel.x, 0.0)) * 0.0625;
    s += texture(uTex, vUv + vec2( 2.0 * uTexel.x, 0.0)) * 0.0625;
    s += texture(uTex, vUv + vec2(0.0, -2.0 * uTexel.y)) * 0.0625;
    s += texture(uTex, vUv + vec2(0.0,  2.0 * uTexel.y)) * 0.0625;
    fragColor = s;
}
)";

// Coarse base level blend
const char* kPyrBaseFS = R"(#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uGSrc;
uniform sampler2D uGDst;
out vec4 fragColor;
void main() {
    vec4 s = texture(uGSrc, vUv);
    vec3 d = texture(uGDst, vUv).rgb;
    fragColor = vec4(mix(d, s.rgb, s.a), 1.0);
}
)";

// True Burt-Adelson Laplacian level reconstruction + optional skin-gated lv=0 pore transfer
const char* kPyrReconFS = R"(#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uGSrc;
uniform sampler2D uGSrcNext;
uniform sampler2D uGDst;
uniform sampler2D uGDstNext;
uniform sampler2D uReconNext;
uniform float uPoreTransfer;
out vec4 fragColor;

float skinProbRecon(vec3 c) {
    float y  = dot(c, vec3(0.299, 0.587, 0.114));
    float cb = 0.50196 + dot(c, vec3(-0.168736, -0.331264, 0.5));
    float cr = 0.50196 + dot(c, vec3(0.5, -0.418688, -0.081312));
    if (y < 0.10) return 0.0;
    float dcb = (cb - 0.4196) / 0.0823;
    float dcr = (cr - 0.5843) / 0.0745;
    return exp(-0.5 * (dcb * dcb + dcr * dcr));
}

void main() {
    vec4 sCur = texture(uGSrc, vUv);
    vec3 sUp  = texture(uGSrcNext, vUv).rgb;
    vec3 dCur = texture(uGDst, vUv).rgb;
    vec3 dUp  = texture(uGDstNext, vUv).rgb;
    vec3 recUp = texture(uReconNext, vUv).rgb;

    vec3 lapSrc = sCur.rgb - sUp;
    vec3 lapDst = dCur - dUp;
    vec3 lapMix = mix(lapDst, lapSrc, sCur.a);
    if (uPoreTransfer > 0.005 && sCur.a > 0.25) {
        float skinW = smoothstep(0.35, 0.72, skinProbRecon(dCur));
        lapMix += lapDst * (uPoreTransfer * skinW * sCur.a);
    }
    vec3 outCol = recUp + lapMix;
    fragColor = vec4(clamp(outCol, 0.0, 1.0), 1.0);
}
)";

GLuint compileShader(GLenum type, const char* src) {
    GLuint s = glCreateShader(type);
    glShaderSource(s, 1, &src, nullptr);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        glDeleteShader(s);
        return 0;
    }
    return s;
}

GLuint linkProgram(const char* vsSrc, const char* fsSrc) {
    GLuint vs = compileShader(GL_VERTEX_SHADER, vsSrc);
    GLuint fs = compileShader(GL_FRAGMENT_SHADER, fsSrc);
    if (!vs || !fs) {
        if (vs) glDeleteShader(vs);
        if (fs) glDeleteShader(fs);
        return 0;
    }
    GLuint p = glCreateProgram();
    glAttachShader(p, vs);
    glAttachShader(p, fs);
    glLinkProgram(p);
    glDeleteShader(vs);
    glDeleteShader(fs);
    GLint ok = 0;
    glGetProgramiv(p, GL_LINK_STATUS, &ok);
    if (!ok) {
        glDeleteProgram(p);
        return 0;
    }
    return p;
}

struct GpuWarpVertex {
    float rx, ry;
    float su, sv;
    float sideU, sideV;
    float vis, sideVis;
    float mask, rimGuard, isFeat, inpaint;
};

} // namespace

struct GlRenderer::Impl {
    static constexpr int kLevels = 5;

    EGLDisplay display = EGL_NO_DISPLAY;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface surface = EGL_NO_SURFACE;

    GLuint progCrop = 0, progBlur = 0, progWarp = 0, progNeuralWarp = 0, progSuppress = 0;
    GLuint progDown = 0, progPyrBase = 0, progPyrRecon = 0;

    GLuint quadVao = 0, quadVbo = 0;
    GLuint meshVao = 0, meshVbo = 0, meshEbo = 0;

    GLuint texSrc = 0, texSide = 0, texDst = 0, texNeuralPatch = 0;
    uint64_t uploadedSrcVer = 0;
    uint64_t uploadedPatchVer = 0;

    GLuint texRoiOrig = 0, fboRoiOrig = 0;
    GLuint texBlurTmp = 0, fboBlurTmp = 0;
    GLuint texBlurOut = 0, fboBlurOut = 0;
    GLuint texInpaint = 0;
    GLuint fboWarp = 0;

    GLuint texPyrSrc[kLevels]{}, fboPyrSrc[kLevels]{};
    GLuint texPyrDst[kLevels]{}, fboPyrDst[kLevels]{};
    GLuint texRecon[kLevels]{},  fboRecon[kLevels]{};

    int roiW = 0, roiH = 0;
    std::vector<GpuWarpVertex> vtxScratch;
    std::vector<uint8_t> roiReadback;
};

GlRenderer::GlRenderer() : impl_(new Impl()) {}

GlRenderer::~GlRenderer() {
    release();
    delete impl_;
    impl_ = nullptr;
}

bool GlRenderer::init() {
    if (ready_) return true;

    impl_->display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (impl_->display == EGL_NO_DISPLAY) return false;
    if (!eglInitialize(impl_->display, nullptr, nullptr)) return false;

    const EGLint cfgAttribs[] = {
        EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_NONE
    };
    EGLConfig cfg;
    EGLint numCfg = 0;
    if (!eglChooseConfig(impl_->display, cfgAttribs, &cfg, 1, &numCfg) || numCfg < 1) {
        release();
        return false;
    }

    const EGLint pbufAttribs[] = {EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE};
    impl_->surface = eglCreatePbufferSurface(impl_->display, cfg, pbufAttribs);
    const EGLint ctxAttribs[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    impl_->context = eglCreateContext(impl_->display, cfg, EGL_NO_CONTEXT, ctxAttribs);
    if (impl_->surface == EGL_NO_SURFACE || impl_->context == EGL_NO_CONTEXT) {
        release();
        return false;
    }
    if (!eglMakeCurrent(impl_->display, impl_->surface, impl_->surface, impl_->context)) {
        release();
        return false;
    }

    const char* rend = reinterpret_cast<const char*>(glGetString(GL_RENDERER));
    rendererStr_ = rend ? rend : "OpenGL ES 3.0";
    std::string lower = rendererStr_;
    for (char& c : lower) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    if (lower.find("adreno") != std::string::npos) gpuTier_ = GpuTier::Adreno;
    else if (lower.find("mali") != std::string::npos || lower.find("immortalis") != std::string::npos) gpuTier_ = GpuTier::Mali;
    else if (lower.find("xclipse") != std::string::npos) gpuTier_ = GpuTier::Xclipse;

    impl_->progCrop       = linkProgram(kQuadVS, kCropFS);
    impl_->progBlur       = linkProgram(kQuadVS, kBlurFS);
    impl_->progWarp       = linkProgram(kWarpVS, kWarpFS);
    impl_->progNeuralWarp = linkProgram(kQuadVS, kNeuralWarpFS);
    impl_->progSuppress   = linkProgram(kQuadVS, kSuppressFS);
    impl_->progDown       = linkProgram(kQuadVS, kDownsampleFS);
    impl_->progPyrBase    = linkProgram(kQuadVS, kPyrBaseFS);
    impl_->progPyrRecon   = linkProgram(kQuadVS, kPyrReconFS);

    if (!impl_->progCrop || !impl_->progBlur || !impl_->progWarp || !impl_->progNeuralWarp ||
        !impl_->progSuppress || !impl_->progDown || !impl_->progPyrBase || !impl_->progPyrRecon) {
        release();
        return false;
    }

    static const float quadVerts[] = {
        -1.f, -1.f, 0.f, 0.f,
         1.f, -1.f, 1.f, 0.f,
        -1.f,  1.f, 0.f, 1.f,
         1.f,  1.f, 1.f, 1.f
    };
    glGenVertexArrays(1, &impl_->quadVao);
    glGenBuffers(1, &impl_->quadVbo);
    glBindVertexArray(impl_->quadVao);
    glBindBuffer(GL_ARRAY_BUFFER, impl_->quadVbo);
    glBufferData(GL_ARRAY_BUFFER, sizeof(quadVerts), quadVerts, GL_STATIC_DRAW);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), nullptr);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), reinterpret_cast<void*>(2 * sizeof(float)));

    glGenVertexArrays(1, &impl_->meshVao);
    glGenBuffers(1, &impl_->meshVbo);
    glGenBuffers(1, &impl_->meshEbo);

    auto makeTex = [](GLuint& t) {
        glGenTextures(1, &t);
        glBindTexture(GL_TEXTURE_2D, t);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    };

    makeTex(impl_->texSrc);
    makeTex(impl_->texSide);
    makeTex(impl_->texDst);
    makeTex(impl_->texNeuralPatch);
    makeTex(impl_->texRoiOrig);
    makeTex(impl_->texBlurTmp);
    makeTex(impl_->texBlurOut);
    makeTex(impl_->texInpaint);
    glGenFramebuffers(1, &impl_->fboRoiOrig);
    glGenFramebuffers(1, &impl_->fboBlurTmp);
    glGenFramebuffers(1, &impl_->fboBlurOut);
    glGenFramebuffers(1, &impl_->fboWarp);

    for (int i = 0; i < Impl::kLevels; ++i) {
        makeTex(impl_->texPyrSrc[i]);
        makeTex(impl_->texPyrDst[i]);
        makeTex(impl_->texRecon[i]);
        glGenFramebuffers(1, &impl_->fboPyrSrc[i]);
        glGenFramebuffers(1, &impl_->fboPyrDst[i]);
        glGenFramebuffers(1, &impl_->fboRecon[i]);
    }

    eglMakeCurrent(impl_->display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    ready_ = true;
    return true;
}

void GlRenderer::release() {
    if (impl_->display != EGL_NO_DISPLAY && impl_->context != EGL_NO_CONTEXT && impl_->surface != EGL_NO_SURFACE) {
        if (eglMakeCurrent(impl_->display, impl_->surface, impl_->surface, impl_->context)) {
            if (impl_->progCrop) glDeleteProgram(impl_->progCrop);
            if (impl_->progBlur) glDeleteProgram(impl_->progBlur);
            if (impl_->progWarp) glDeleteProgram(impl_->progWarp);
            if (impl_->progNeuralWarp) glDeleteProgram(impl_->progNeuralWarp);
            if (impl_->progSuppress) glDeleteProgram(impl_->progSuppress);
            if (impl_->progDown) glDeleteProgram(impl_->progDown);
            if (impl_->progPyrBase) glDeleteProgram(impl_->progPyrBase);
            if (impl_->progPyrRecon) glDeleteProgram(impl_->progPyrRecon);
            if (impl_->quadVao) glDeleteVertexArrays(1, &impl_->quadVao);
            if (impl_->quadVbo) glDeleteBuffers(1, &impl_->quadVbo);
            if (impl_->meshVao) glDeleteVertexArrays(1, &impl_->meshVao);
            if (impl_->meshVbo) glDeleteBuffers(1, &impl_->meshVbo);
            if (impl_->meshEbo) glDeleteBuffers(1, &impl_->meshEbo);
            GLuint singleTex[] = {impl_->texSrc, impl_->texSide, impl_->texDst, impl_->texNeuralPatch, impl_->texRoiOrig, impl_->texBlurTmp, impl_->texBlurOut, impl_->texInpaint};
            glDeleteTextures(8, singleTex);
            GLuint singleFbo[] = {impl_->fboRoiOrig, impl_->fboBlurTmp, impl_->fboBlurOut, impl_->fboWarp};
            glDeleteFramebuffers(4, singleFbo);
            glDeleteTextures(Impl::kLevels, impl_->texPyrSrc);
            glDeleteTextures(Impl::kLevels, impl_->texPyrDst);
            glDeleteTextures(Impl::kLevels, impl_->texRecon);
            glDeleteFramebuffers(Impl::kLevels, impl_->fboPyrSrc);
            glDeleteFramebuffers(Impl::kLevels, impl_->fboPyrDst);
            glDeleteFramebuffers(Impl::kLevels, impl_->fboRecon);
            eglMakeCurrent(impl_->display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        }
    }
    if (impl_->surface != EGL_NO_SURFACE) eglDestroySurface(impl_->display, impl_->surface);
    if (impl_->context != EGL_NO_CONTEXT) eglDestroyContext(impl_->display, impl_->context);
    if (impl_->display != EGL_NO_DISPLAY) eglTerminate(impl_->display);

    *impl_ = Impl{};
    ready_ = false;
}

bool GlRenderer::renderSwapGPU(
    const FaceMesh3D& mesh,
    const ImageView& srcImg,
    const ProjectedMesh& srcProj,
    const ImageView* sideImg,
    const ProjectedMesh* sideProj,
    uint64_t srcVersion,
    const ImageView& dstImg,
    const ProjectedMesh& dstProj,
    const ColorTransferModel& colorModel,
    const SwapTuning& tuning,
    uint8_t* outRgba,
    int outStride) {

    if (!ready_ || !srcImg.valid() || !dstImg.valid() || !outRgba ||
        srcProj.screenPos.size() < ANCHOR_COUNT || dstProj.screenPos.size() < ANCHOR_COUNT) {
        return false;
    }

    int W = dstImg.width;
    int H = dstImg.height;
    int rx0 = static_cast<int>(dstProj.roiX);
    int ry0 = static_cast<int>(dstProj.roiY);
    int rW = static_cast<int>(dstProj.roiW);
    int rH = static_cast<int>(dstProj.roiH);
    if (rW < 32 || rH < 32 || rx0 + rW > W || ry0 + rH > H) return false;

    // Bind before touching the caller's buffer. This memcpy used to sit above the eglMakeCurrent
    // call: if the bind failed, outRgba had already been overwritten with the un-swapped target
    // and the function returned false, so the caller's buffer was silently half-processed while
    // the return value said "nothing happened". Moving it after the bind makes the failure path
    // leave the output untouched. Behaviour on the success path is identical - same bytes, same
    // order, just after a bind that used to happen next anyway.
    if (!eglMakeCurrent(impl_->display, impl_->surface, impl_->surface, impl_->context)) return false;

    // Seed full output image with original Target cleanly
    for (int y = 0; y < H; ++y) {
        std::memcpy(outRgba + y * outStride, dstImg.data + y * dstImg.stride, static_cast<size_t>(W) * 4u);
    }

    // Upload Source & Optional Side textures only when Source changed
    if (impl_->uploadedSrcVer != srcVersion) {
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, impl_->texSrc);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, srcImg.stride / 4);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, srcImg.width, srcImg.height, 0, GL_RGBA, GL_UNSIGNED_BYTE, srcImg.data);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);

        if (sideImg && sideImg->valid()) {
            glBindTexture(GL_TEXTURE_2D, impl_->texSide);
            glPixelStorei(GL_UNPACK_ROW_LENGTH, sideImg->stride / 4);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, sideImg->width, sideImg->height, 0, GL_RGBA, GL_UNSIGNED_BYTE, sideImg->data);
            glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        }
        impl_->uploadedSrcVer = srcVersion;
    }

    // Upload Target
    glActiveTexture(GL_TEXTURE2);
    glBindTexture(GL_TEXTURE_2D, impl_->texDst);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, dstImg.stride / 4);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, W, H, 0, GL_RGBA, GL_UNSIGNED_BYTE, dstImg.data);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);

    // Reallocate ROI pyramid FBOs only when ROI dimensions change
    int lvlW[Impl::kLevels], lvlH[Impl::kLevels];
    lvlW[0] = rW; lvlH[0] = rH;
    for (int lv = 1; lv < Impl::kLevels; ++lv) {
        lvlW[lv] = std::max(1, lvlW[lv - 1] / 2);
        lvlH[lv] = std::max(1, lvlH[lv - 1] / 2);
    }

    if (impl_->roiW != rW || impl_->roiH != rH) {
        impl_->roiW = rW;
        impl_->roiH = rH;

        auto allocBind = [](GLuint tex, GLuint fbo, int tw, int th) {
            glBindTexture(GL_TEXTURE_2D, tex);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, tw, th, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
        };
        allocBind(impl_->texRoiOrig, impl_->fboRoiOrig, rW, rH);
        allocBind(impl_->texBlurTmp, impl_->fboBlurTmp, rW, rH);
        allocBind(impl_->texBlurOut, impl_->fboBlurOut, rW, rH);

        for (int lv = 0; lv < Impl::kLevels; ++lv) {
            allocBind(impl_->texPyrSrc[lv], impl_->fboPyrSrc[lv], lvlW[lv], lvlH[lv]);
            allocBind(impl_->texPyrDst[lv], impl_->fboPyrDst[lv], lvlW[lv], lvlH[lv]);
            allocBind(impl_->texRecon[lv],  impl_->fboRecon[lv],  lvlW[lv], lvlH[lv]);
        }

        glBindTexture(GL_TEXTURE_2D, impl_->texInpaint);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, rW, rH, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboWarp);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, impl_->texPyrSrc[0], 0);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, GL_TEXTURE_2D, impl_->texInpaint, 0);
        const GLenum bufs[2] = {GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1};
        glDrawBuffers(2, bufs);
    }

    glDisable(GL_DEPTH_TEST);
    glViewport(0, 0, rW, rH);
    glBindVertexArray(impl_->quadVao);

    // Pass 1: Crop Target ROI into fboRoiOrig (alpha=1) and pre-seed fboPyrSrc[0] with Target RGB + alpha=0
    // (Prevents black-edge bleed when downsampling Gaussian pyramid!)
    glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboRoiOrig);
    glUseProgram(impl_->progCrop);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, impl_->texDst);
    glUniform1i(glGetUniformLocation(impl_->progCrop, "uTex"), 0);
    glUniform4f(glGetUniformLocation(impl_->progCrop, "uRoiRect"),
                static_cast<float>(rx0) / W, static_cast<float>(ry0) / H,
                static_cast<float>(rW) / W, static_cast<float>(rH) / H);
    glUniform1f(glGetUniformLocation(impl_->progCrop, "uAlpha"), 1.0f);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboPyrSrc[0]);
    glUniform1f(glGetUniformLocation(impl_->progCrop, "uAlpha"), 0.0f);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    // Pass 2: 2-pass wide separable blur of ROI Target -> texBlurOut (for brow/nostril/lip suppression)
    float blurStep = std::max(1.0f, static_cast<float>(rW) / 260.0f);
    glUseProgram(impl_->progBlur);
    glUniform1i(glGetUniformLocation(impl_->progBlur, "uTex"), 0);

    glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboBlurTmp);
    glBindTexture(GL_TEXTURE_2D, impl_->texRoiOrig);
    glUniform2f(glGetUniformLocation(impl_->progBlur, "uStep"), blurStep / rW, 0.0f);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboBlurOut);
    glBindTexture(GL_TEXTURE_2D, impl_->texBlurTmp);
    glUniform2f(glGetUniformLocation(impl_->progBlur, "uStep"), 0.0f, blurStep / rH);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboBlurTmp);
    glBindTexture(GL_TEXTURE_2D, impl_->texBlurOut);
    glUniform2f(glGetUniformLocation(impl_->progBlur, "uStep"), (blurStep * 1.4f) / rW, 0.0f);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboBlurOut);
    glBindTexture(GL_TEXTURE_2D, impl_->texBlurTmp);
    glUniform2f(glGetUniformLocation(impl_->progBlur, "uStep"), 0.0f, (blurStep * 1.4f) / rH);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    // Pass 3: Direct Image-Space Triangle Warp + Lab Plane -> fboWarp (texPyrSrc[0] + texInpaint)
    // Clear ONLY texInpaint (attachment 1) while keeping texPyrSrc[0] pre-seeded with Target RGB & alpha=0!
    glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboWarp);
    const float zero4[4] = {0.f, 0.f, 0.f, 0.f};
    glClearBufferfv(GL_COLOR, 1, zero4);

    const auto& verts = mesh.vertices();
    const auto& tris = mesh.triangles();
    bool hasSide = (sideImg && sideImg->valid() && sideProj && sideProj->screenPos.size() >= ANCHOR_COUNT);

    impl_->vtxScratch.clear();
    impl_->vtxScratch.reserve(tris.size() * 3);
    for (const auto& tri : tris) {
        bool isGazeFeat = (tri.zone == FaceZone::LeftEye || tri.zone == FaceZone::RightEye ||
                           tri.zone == FaceZone::MouthCavity);
        bool isFeat = isGazeFeat ||
                      (tri.zone == FaceZone::LeftBrow || tri.zone == FaceZone::RightBrow ||
                       tri.zone == FaceZone::NoseTip || tri.zone == FaceZone::Lips);
        float inpaintW = (tri.zone == FaceZone::LeftBrow || tri.zone == FaceZone::RightBrow ||
                          tri.zone == FaceZone::NoseTip || tri.zone == FaceZone::Lips)
            ? 1.0f
            : ((tri.zone == FaceZone::LeftEye || tri.zone == FaceZone::RightEye) ? 0.15f : 0.0f);

        uint16_t ids[3] = {tri.v0, tri.v1, tri.v2};
        for (int k = 0; k < 3; ++k) {
            uint16_t id = ids[k];
            const Vec2& dp = dstProj.screenPos[id];
            const Vec2& sp = srcProj.screenPos[id];
            Vec2 sideUv{0.f, 0.f};
            float sideVis = 0.0f;
            if (hasSide) {
                sideUv = {sideProj->screenPos[id].x / sideImg->width, sideProj->screenPos[id].y / sideImg->height};
                sideVis = sideProj->visibility[id];
            }
            impl_->vtxScratch.push_back({
                (dp.x - dstProj.roiX) / rW, (dp.y - dstProj.roiY) / rH,
                sp.x / srcImg.width, sp.y / srcImg.height,
                sideUv.x, sideUv.y,
                dstProj.visibility[id], sideVis,
                verts[id].blendMask, verts[id].rimGuard,
                isGazeFeat ? 2.0f : (isFeat ? 1.0f : 0.0f), inpaintW
            });
        }
    }

    glBindVertexArray(impl_->meshVao);
    glBindBuffer(GL_ARRAY_BUFFER, impl_->meshVbo);
    glBufferData(GL_ARRAY_BUFFER, impl_->vtxScratch.size() * sizeof(GpuWarpVertex), impl_->vtxScratch.data(), GL_STREAM_DRAW);
    const GLsizei stride = sizeof(GpuWarpVertex);
    glEnableVertexAttribArray(0); glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<void*>(offsetof(GpuWarpVertex, rx)));
    glEnableVertexAttribArray(1); glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<void*>(offsetof(GpuWarpVertex, su)));
    glEnableVertexAttribArray(2); glVertexAttribPointer(2, 2, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<void*>(offsetof(GpuWarpVertex, sideU)));
    glEnableVertexAttribArray(3); glVertexAttribPointer(3, 1, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<void*>(offsetof(GpuWarpVertex, vis)));
    glEnableVertexAttribArray(4); glVertexAttribPointer(4, 1, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<void*>(offsetof(GpuWarpVertex, sideVis)));
    glEnableVertexAttribArray(5); glVertexAttribPointer(5, 1, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<void*>(offsetof(GpuWarpVertex, mask)));
    glEnableVertexAttribArray(6); glVertexAttribPointer(6, 1, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<void*>(offsetof(GpuWarpVertex, rimGuard)));
    glEnableVertexAttribArray(7); glVertexAttribPointer(7, 1, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<void*>(offsetof(GpuWarpVertex, isFeat)));
    glEnableVertexAttribArray(8); glVertexAttribPointer(8, 1, GL_FLOAT, GL_FALSE, stride, reinterpret_cast<void*>(offsetof(GpuWarpVertex, inpaint)));

    glUseProgram(impl_->progWarp);
    glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, impl_->texSrc);
    glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, hasSide ? impl_->texSide : impl_->texSrc);
    glActiveTexture(GL_TEXTURE2); glBindTexture(GL_TEXTURE_2D, impl_->texRoiOrig);
    glUniform1i(glGetUniformLocation(impl_->progWarp, "uSrcTex"), 0);
    glUniform1i(glGetUniformLocation(impl_->progWarp, "uSideTex"), 1);
    glUniform1i(glGetUniformLocation(impl_->progWarp, "uDstRoiTex"), 2);

    glUniform4f(glGetUniformLocation(impl_->progWarp, "uColorMeta"),
                colorModel.valid ? 1.f : 0.f, hasSide ? 1.f : 0.f, tuning.relightStrength, tuning.skinMatchStrength);
    glUniform4f(glGetUniformLocation(impl_->progWarp, "uPlaneAndOcc"),
                colorModel.lumaPlane[0], colorModel.lumaPlane[1], colorModel.lumaPlane[2], tuning.occlusionSensitivity);
    glUniform4f(glGetUniformLocation(impl_->progWarp, "uLabDeltas"),
                colorModel.deltaA, colorModel.deltaB, colorModel.scaleL, colorModel.srcSkin.meanL);
    glUniform4f(glGetUniformLocation(impl_->progWarp, "uDstLabMean"),
                colorModel.dstSkin.meanL, colorModel.dstSkin.meanA, colorModel.dstSkin.meanB, colorModel.dstSkin.valid ? 1.f : 0.f);

    glDrawArrays(GL_TRIANGLES, 0, static_cast<GLsizei>(impl_->vtxScratch.size()));

    // Pass 4: Build fboPyrDst[0] (Target ROI with suppressed brows/nostrils/lips)
    glBindVertexArray(impl_->quadVao);
    glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboPyrDst[0]);
    glUseProgram(impl_->progSuppress);
    glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, impl_->texRoiOrig);
    glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, impl_->texBlurOut);
    glActiveTexture(GL_TEXTURE2); glBindTexture(GL_TEXTURE_2D, impl_->texInpaint);
    glUniform1i(glGetUniformLocation(impl_->progSuppress, "uDstOrig"), 0);
    glUniform1i(glGetUniformLocation(impl_->progSuppress, "uDstBlur"), 1);
    glUniform1i(glGetUniformLocation(impl_->progSuppress, "uInpaint"), 2);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    // Pass 5: 5-Level Gaussian Downsample Pyramid (G_src + G_mask in alpha, and G_dst)
    glUseProgram(impl_->progDown);
    glUniform1i(glGetUniformLocation(impl_->progDown, "uTex"), 0);
    GLint locDownTexel = glGetUniformLocation(impl_->progDown, "uTexel");
    for (int lv = 1; lv < Impl::kLevels; ++lv) {
        glViewport(0, 0, lvlW[lv], lvlH[lv]);
        glUniform2f(locDownTexel, 1.0f / lvlW[lv - 1], 1.0f / lvlH[lv - 1]);

        glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboPyrSrc[lv]);
        glBindTexture(GL_TEXTURE_2D, impl_->texPyrSrc[lv - 1]);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

        glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboPyrDst[lv]);
        glBindTexture(GL_TEXTURE_2D, impl_->texPyrDst[lv - 1]);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    // Pass 6: Coarse Base Level Blend -> fboRecon[4]
    glViewport(0, 0, lvlW[Impl::kLevels - 1], lvlH[Impl::kLevels - 1]);
    glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboRecon[Impl::kLevels - 1]);
    glUseProgram(impl_->progPyrBase);
    glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, impl_->texPyrSrc[Impl::kLevels - 1]);
    glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, impl_->texPyrDst[Impl::kLevels - 1]);
    glUniform1i(glGetUniformLocation(impl_->progPyrBase, "uGSrc"), 0);
    glUniform1i(glGetUniformLocation(impl_->progPyrBase, "uGDst"), 1);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    // Pass 7: Burt-Adelson Laplacian Reconstruction (lv = 3 -> 2 -> 1 -> 0)
    glUseProgram(impl_->progPyrRecon);
    glUniform1i(glGetUniformLocation(impl_->progPyrRecon, "uGSrc"), 0);
    glUniform1i(glGetUniformLocation(impl_->progPyrRecon, "uGSrcNext"), 1);
    glUniform1i(glGetUniformLocation(impl_->progPyrRecon, "uGDst"), 2);
    glUniform1i(glGetUniformLocation(impl_->progPyrRecon, "uGDstNext"), 3);
    glUniform1i(glGetUniformLocation(impl_->progPyrRecon, "uReconNext"), 4);
    GLint locReconPore = glGetUniformLocation(impl_->progPyrRecon, "uPoreTransfer");

    for (int lv = Impl::kLevels - 2; lv >= 0; --lv) {
        glUniform1f(locReconPore, (lv == 0) ? 0.22f : 0.0f);
        glViewport(0, 0, lvlW[lv], lvlH[lv]);
        glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboRecon[lv]);
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, impl_->texPyrSrc[lv]);
        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, impl_->texPyrSrc[lv + 1]);
        glActiveTexture(GL_TEXTURE2); glBindTexture(GL_TEXTURE_2D, impl_->texPyrDst[lv]);
        glActiveTexture(GL_TEXTURE3); glBindTexture(GL_TEXTURE_2D, impl_->texPyrDst[lv + 1]);
        glActiveTexture(GL_TEXTURE4); glBindTexture(GL_TEXTURE_2D, impl_->texRecon[lv + 1]);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    // Readback ONLY the tight ROI (320x320 vs 1024x1024 = ~10x faster!) and blit into outRgba
    impl_->roiReadback.resize(static_cast<size_t>(rW) * rH * 4u);
    glReadPixels(0, 0, rW, rH, GL_RGBA, GL_UNSIGNED_BYTE, impl_->roiReadback.data());
    for (int y = 0; y < rH; ++y) {
        std::memcpy(
            outRgba + (ry0 + y) * outStride + rx0 * 4,
            impl_->roiReadback.data() + static_cast<size_t>(y) * rW * 4u,
            static_cast<size_t>(rW) * 4u);
    }

    eglMakeCurrent(impl_->display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    return true;
}

bool GlRenderer::renderNeuralBlendGPU(
    const ImageView& dstImg,
    const NeuralBlendContext& ctx,
    const SwapTuning& tuning,
    uint8_t* outRgba,
    int outStride) {

    const int ps = ctx.patchSize;
    if (!ready_ || !dstImg.valid() || !outRgba || ps < 32 ||
        ctx.patchRgba.size() != static_cast<size_t>(ps) * ps * 4u) {
        return false;
    }

    int W = dstImg.width;
    int H = dstImg.height;
    int rx0 = ctx.roiX;
    int ry0 = ctx.roiY;
    int rW = ctx.roiW;
    int rH = ctx.roiH;
    if (rW < 32 || rH < 32 || rx0 + rW > W || ry0 + rH > H) return false;

    // Same ordering fix as renderSwapGPU: the caller's buffer is not written until the context
    // bind has succeeded, so a failed bind leaves the output untouched rather than half-seeded.
    if (!eglMakeCurrent(impl_->display, impl_->surface, impl_->surface, impl_->context)) return false;

    for (int y = 0; y < H; ++y) {
        std::memcpy(outRgba + y * outStride, dstImg.data + y * dstImg.stride, static_cast<size_t>(W) * 4u);
    }

    // Upload Target & cached Neural Patch RGBA8 (skip patch upload if patchVersion unchanged!)
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, impl_->texDst);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, dstImg.stride / 4);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, W, H, 0, GL_RGBA, GL_UNSIGNED_BYTE, dstImg.data);
    glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);

    if (ctx.patchVersion == 0 || impl_->uploadedPatchVer != ctx.patchVersion) {
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, impl_->texNeuralPatch);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, ps, ps, 0, GL_RGBA, GL_UNSIGNED_BYTE, ctx.patchRgba.data());
        impl_->uploadedPatchVer = ctx.patchVersion;
    }

    int lvlW[Impl::kLevels], lvlH[Impl::kLevels];
    lvlW[0] = rW; lvlH[0] = rH;
    for (int lv = 1; lv < Impl::kLevels; ++lv) {
        lvlW[lv] = std::max(1, lvlW[lv - 1] / 2);
        lvlH[lv] = std::max(1, lvlH[lv - 1] / 2);
    }

    if (impl_->roiW != rW || impl_->roiH != rH) {
        impl_->roiW = rW;
        impl_->roiH = rH;
        auto allocBind = [](GLuint tex, GLuint fbo, int tw, int th) {
            glBindTexture(GL_TEXTURE_2D, tex);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, tw, th, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
        };
        allocBind(impl_->texRoiOrig, impl_->fboRoiOrig, rW, rH);
        allocBind(impl_->texBlurTmp, impl_->fboBlurTmp, rW, rH);
        allocBind(impl_->texBlurOut, impl_->fboBlurOut, rW, rH);
        for (int lv = 0; lv < Impl::kLevels; ++lv) {
            allocBind(impl_->texPyrSrc[lv], impl_->fboPyrSrc[lv], lvlW[lv], lvlH[lv]);
            allocBind(impl_->texPyrDst[lv], impl_->fboPyrDst[lv], lvlW[lv], lvlH[lv]);
            allocBind(impl_->texRecon[lv],  impl_->fboRecon[lv],  lvlW[lv], lvlH[lv]);
        }
        glBindTexture(GL_TEXTURE_2D, impl_->texInpaint);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, rW, rH, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboWarp);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, impl_->texPyrSrc[0], 0);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, GL_TEXTURE_2D, impl_->texInpaint, 0);
        const GLenum bufs[2] = {GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1};
        glDrawBuffers(2, bufs);
    }

    glDisable(GL_DEPTH_TEST);
    glViewport(0, 0, rW, rH);
    glBindVertexArray(impl_->quadVao);

    // 1. Seed fboPyrDst[0] (alpha=1) and fboPyrSrc[0] (Target RGB, alpha=0)
    glUseProgram(impl_->progCrop);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, impl_->texDst);
    glUniform1i(glGetUniformLocation(impl_->progCrop, "uTex"), 0);
    glUniform4f(glGetUniformLocation(impl_->progCrop, "uRoiRect"),
                static_cast<float>(rx0) / W, static_cast<float>(ry0) / H,
                static_cast<float>(rW) / W, static_cast<float>(rH) / H);

    glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboPyrDst[0]);
    glUniform1f(glGetUniformLocation(impl_->progCrop, "uAlpha"), 1.0f);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboPyrSrc[0]);
    glUniform1f(glGetUniformLocation(impl_->progCrop, "uAlpha"), 0.0f);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    // 2. Inverse-affine 16-tap Mitchell-Netravali bicubic neural patch warp + anti-mosaic deblock + luma sharpen
    float patchScale = std::sqrt(ctx.fwdMat[0] * ctx.fwdMat[0] + ctx.fwdMat[3] * ctx.fwdMat[3]);
    float invPs = 1.0f / static_cast<float>(ps);
    float stepUv = clampf(patchScale * 1.15f, 0.35f, 1.5f) * invPs;
    float sharpAmt = clampf((tuning.detailSharpness - 0.6f) * 0.28f, 0.0f, 0.30f);
    float deblockAmt = clampf(tuning.antiMosaic, 0.0f, 1.0f) * 0.42f;
    glUseProgram(impl_->progNeuralWarp);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, impl_->texNeuralPatch);
    glUniform1i(glGetUniformLocation(impl_->progNeuralWarp, "uNeuralPatch"), 0);
    glUniform4f(glGetUniformLocation(impl_->progNeuralWarp, "uRoiBox"),
                static_cast<float>(rx0), static_cast<float>(ry0),
                static_cast<float>(rW), static_cast<float>(rH));
    glUniform3f(glGetUniformLocation(impl_->progNeuralWarp, "uFwdRow0"),
                ctx.fwdMat[0], ctx.fwdMat[1], ctx.fwdMat[2]);
    glUniform3f(glGetUniformLocation(impl_->progNeuralWarp, "uFwdRow1"),
                ctx.fwdMat[3], ctx.fwdMat[4], ctx.fwdMat[5]);
    glUniform4f(glGetUniformLocation(impl_->progNeuralWarp, "uColorMeta"),
                ctx.colorModel.valid ? 1.f : 0.f, tuning.relightStrength, tuning.skinMatchStrength, stepUv);
    glUniform4f(glGetUniformLocation(impl_->progNeuralWarp, "uPlane"),
                ctx.colorModel.lumaPlane[0], ctx.colorModel.lumaPlane[1], ctx.colorModel.lumaPlane[2], deblockAmt);
    glUniform4f(glGetUniformLocation(impl_->progNeuralWarp, "uLabDeltas"),
                ctx.colorModel.deltaA, ctx.colorModel.deltaB, static_cast<float>(ps), invPs);
    glUniform4f(glGetUniformLocation(impl_->progNeuralWarp, "uSharpAndContrast"),
                sharpAmt, ctx.colorModel.scaleL, ctx.colorModel.srcSkin.meanL, ctx.colorModel.dstSkin.meanL);
    glUniform1f(glGetUniformLocation(impl_->progNeuralWarp, "uFastFilter"), tuning.fastMode ? 1.0f : 0.0f);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    // 3. 5-Level Gaussian Downsample Pyramid
    glUseProgram(impl_->progDown);
    glUniform1i(glGetUniformLocation(impl_->progDown, "uTex"), 0);
    GLint locDownTexel = glGetUniformLocation(impl_->progDown, "uTexel");
    for (int lv = 1; lv < Impl::kLevels; ++lv) {
        glViewport(0, 0, lvlW[lv], lvlH[lv]);
        glUniform2f(locDownTexel, 1.0f / lvlW[lv - 1], 1.0f / lvlH[lv - 1]);

        glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboPyrSrc[lv]);
        glBindTexture(GL_TEXTURE_2D, impl_->texPyrSrc[lv - 1]);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

        glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboPyrDst[lv]);
        glBindTexture(GL_TEXTURE_2D, impl_->texPyrDst[lv - 1]);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    // 4. Coarse Base Blend -> fboRecon[4]
    glViewport(0, 0, lvlW[Impl::kLevels - 1], lvlH[Impl::kLevels - 1]);
    glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboRecon[Impl::kLevels - 1]);
    glUseProgram(impl_->progPyrBase);
    glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, impl_->texPyrSrc[Impl::kLevels - 1]);
    glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, impl_->texPyrDst[Impl::kLevels - 1]);
    glUniform1i(glGetUniformLocation(impl_->progPyrBase, "uGSrc"), 0);
    glUniform1i(glGetUniformLocation(impl_->progPyrBase, "uGDst"), 1);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    // 5. Burt-Adelson Laplacian Reconstruction (lv = 3 -> 0) + lv=0 skin pore transfer
    glUseProgram(impl_->progPyrRecon);
    glUniform1i(glGetUniformLocation(impl_->progPyrRecon, "uGSrc"), 0);
    glUniform1i(glGetUniformLocation(impl_->progPyrRecon, "uGSrcNext"), 1);
    glUniform1i(glGetUniformLocation(impl_->progPyrRecon, "uGDst"), 2);
    glUniform1i(glGetUniformLocation(impl_->progPyrRecon, "uGDstNext"), 3);
    glUniform1i(glGetUniformLocation(impl_->progPyrRecon, "uReconNext"), 4);
    GLint locPore = glGetUniformLocation(impl_->progPyrRecon, "uPoreTransfer");

    for (int lv = Impl::kLevels - 2; lv >= 0; --lv) {
        glViewport(0, 0, lvlW[lv], lvlH[lv]);
        glBindFramebuffer(GL_FRAMEBUFFER, impl_->fboRecon[lv]);
        glUniform1f(locPore, (lv == 0) ? clampf(tuning.poreTransfer, 0.0f, 0.45f) : 0.0f);
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, impl_->texPyrSrc[lv]);
        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, impl_->texPyrSrc[lv + 1]);
        glActiveTexture(GL_TEXTURE2); glBindTexture(GL_TEXTURE_2D, impl_->texPyrDst[lv]);
        glActiveTexture(GL_TEXTURE3); glBindTexture(GL_TEXTURE_2D, impl_->texPyrDst[lv + 1]);
        glActiveTexture(GL_TEXTURE4); glBindTexture(GL_TEXTURE_2D, impl_->texRecon[lv + 1]);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    impl_->roiReadback.resize(static_cast<size_t>(rW) * rH * 4u);
    glReadPixels(0, 0, rW, rH, GL_RGBA, GL_UNSIGNED_BYTE, impl_->roiReadback.data());
    for (int y = 0; y < rH; ++y) {
        std::memcpy(
            outRgba + (ry0 + y) * outStride + rx0 * 4,
            impl_->roiReadback.data() + static_cast<size_t>(y) * rW * 4u,
            static_cast<size_t>(rW) * 4u);
    }

    eglMakeCurrent(impl_->display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    return true;
}

} // namespace hybridswap
