#include "../engine/swap_engine.h"
#include "../gpu/gl_renderer.h"
#include <android/bitmap.h>
#include <android/log.h>
#include <chrono>
#include <cstring>
#include <jni.h>
#include <mutex>
#include <sched.h>
#include <unistd.h>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "TurboSwap", __VA_ARGS__)

using namespace hybridswap;

namespace {

struct NativeSession {
    std::mutex mtx;
    SwapEngine engine;
    GlRenderer gl;
    ImageBuffer cpuScratch;
    NeuralBlendContext neuralCache[2];
    uint64_t nextPatchVersion = 1;
    bool initialized = false;
};

NativeSession& session() {
    static NativeSession s;
    return s;
}

/**
 * Fills a fresh jfloatArray, or returns nullptr if the VM could not allocate it.
 *
 * Why this exists: every one of the twelve sites below passed NewFloatArray(...) straight into
 * SetFloatArrayRegion(...). Under memory pressure NewFloatArray returns nullptr instead of
 * throwing, and SetFloatArrayRegion on nullptr is undefined behaviour - on ART that is a crash
 * with no Java stack, which reads to the user as "the render tab closes itself". The array is
 * tiny (3-5 floats), so the allocation only fails when the process is already at its heap
 * ceiling, which is exactly when a graceful nullptr is worth having.
 *
 * Returning nullptr to Java is legal: the Kotlin side already treats a null result as failure.
 */
static jfloatArray fillFloatArray(JNIEnv* env, const jfloat* src, jsize n) {
    jfloatArray out = env->NewFloatArray(n);
    // nullptr here means the VM is out of heap. Writing into it anyway is undefined behaviour;
    // returning nullptr is legal and the Kotlin side already treats a null result as failure.
    if (out == nullptr) return nullptr;
    env->SetFloatArrayRegion(out, 0, n, src);
    return out;
}

ExternalLandmarks parseLandmarks(JNIEnv* env, jfloatArray ptsArr, jfloat conf) {
    ExternalLandmarks ext;
    if (!ptsArr || conf <= 0.0f) return ext;
    jsize len = env->GetArrayLength(ptsArr);
    int count = std::min(ANCHOR_COUNT, static_cast<int>(len / 3));
    if (count <= 0) return ext;
    // Fixed-size on the stack instead of a std::vector heap allocation on every call.
    // parseLandmarks runs once per frame in the video path, and at ANCHOR_COUNT=103 this is
    // 309 floats - about 1.2 KB, which is nothing for a stack frame and avoids a malloc/free
    // pair per frame. Same values, same order; the JNI copy below is the only work that was
    // ever necessary.
    jfloat buf[ANCHOR_COUNT * 3];
    env->GetFloatArrayRegion(ptsArr, 0, count * 3, buf);
    ext.provided = true;
    ext.confidence = conf;
    for (int i = 0; i < count; ++i) {
        ext.anchors[i] = {buf[i * 3 + 0], buf[i * 3 + 1]};
        ext.weights[i] = buf[i * 3 + 2];
    }
    return ext;
}

struct BitmapLock {
    JNIEnv* env = nullptr;
    jobject bmp = nullptr;
    AndroidBitmapInfo info{};
    void* pixels = nullptr;
    bool locked = false;

    bool lock(JNIEnv* e, jobject b) {
        env = e;
        bmp = b;
        if (!b) return false;
        if (AndroidBitmap_getInfo(env, bmp, &info) != ANDROID_BITMAP_RESULT_SUCCESS) return false;
        if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return false;
        if (AndroidBitmap_lockPixels(env, bmp, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return false;
        locked = true;
        return true;
    }

    ImageView view() const {
        return {
            static_cast<uint8_t*>(pixels),
            static_cast<int>(info.width),
            static_cast<int>(info.height),
            static_cast<int>(info.stride)
        };
    }

    ~BitmapLock() {
        if (locked) AndroidBitmap_unlockPixels(env, bmp);
    }
};

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeInitEngine(JNIEnv*, jobject) {
    auto& s = session();
    std::lock_guard<std::mutex> lock(s.mtx);
    if (!s.initialized) {
        bool gpuOk = s.gl.init();
        LOGI("TurboSwap v2 Direct-ROI Pyramid Engine ready. GPU=%d Renderer=%s",
             gpuOk ? 1 : 0, s.gl.rendererString().c_str());
        s.initialized = true;
    }
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeReleaseEngine(JNIEnv*, jobject) {
    auto& s = session();
    std::lock_guard<std::mutex> lock(s.mtx);
    s.gl.release();
    s.initialized = false;
}

JNIEXPORT jstring JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeGetGpuProfile(JNIEnv* env, jobject) {
    auto& s = session();
    std::lock_guard<std::mutex> lock(s.mtx);
    std::string desc = s.gl.isReady() ? s.gl.rendererString() : "CPU Fallback (No EGL)";
    return env->NewStringUTF(desc.c_str());
}

JNIEXPORT jfloatArray JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativePrepareSource(
    JNIEnv* env, jobject,
    jobject srcBmp, jfloatArray srcLm, jfloat srcConf,
    jobject sideBmp, jfloatArray sideLm, jfloat sideConf) {

    auto& s = session();
    std::lock_guard<std::mutex> lock(s.mtx);

    BitmapLock srcLock;
    if (!srcLock.lock(env, srcBmp)) {
        jfloat fail[4] = {0.f, 0.f, 0.f, 0.f};
        return fillFloatArray(env, fail, 4);
    }

    ExternalLandmarks extSrc = parseLandmarks(env, srcLm, srcConf);
    BitmapLock sideLock;
    ExternalLandmarks extSide;
    bool hasSide = sideBmp && sideLock.lock(env, sideBmp);
    if (hasSide) extSide = parseLandmarks(env, sideLm, sideConf);

    ImageView sideView = hasSide ? sideLock.view() : ImageView{};
    bool ok = s.engine.prepareSource(
        srcLock.view(), extSrc,
        hasSide ? &sideView : nullptr,
        hasSide ? &extSide : nullptr);

    const auto& al = s.engine.lastSourceAlign();
    jfloat res[4] = {
        ok ? 1.f : 0.f,
        al.confidence,
        al.visibleRatio,
        static_cast<jfloat>(s.engine.timings().sourceAnalyzeMs)
    };
    return fillFloatArray(env, res, 4);
}

JNIEXPORT jfloatArray JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativePrepareTarget(
    JNIEnv* env, jobject,
    jobject dstBmp, jfloatArray dstLm, jfloat dstConf,
    jboolean manualActive, jintArray rescueIds, jfloatArray rescuePts, jfloat yawHint) {

    auto& s = session();
    std::lock_guard<std::mutex> lock(s.mtx);

    BitmapLock dstLock;
    if (!dstLock.lock(env, dstBmp)) {
        jfloat fail[5] = {0.f, 1.f, 0.f, 0.f, 0.f};
        return fillFloatArray(env, fail, 5);
    }

    ExternalLandmarks extDst = parseLandmarks(env, dstLm, dstConf);
    ManualRescuePoints rescue;
    if (manualActive && rescueIds && rescuePts) {
        jint ids[3];
        jfloat pts[6];
        if (env->GetArrayLength(rescueIds) >= 3 && env->GetArrayLength(rescuePts) >= 6) {
            env->GetIntArrayRegion(rescueIds, 0, 3, ids);
            env->GetFloatArrayRegion(rescuePts, 0, 6, pts);
            rescue.active = true;
            // Map UI rescue points (0=eye, 1=nose tip, 2=mouth corner) to canonical 103-vertex IDs
            const int mappedIds[3] = {LM_LE_OUTER, LM_NOSE_TIP, LM_LIP_L};
            for (int i = 0; i < 3; ++i) {
                rescue.anchorIds[i] = mappedIds[i];
                rescue.pointsPx[i] = {pts[i * 2 + 0], pts[i * 2 + 1]};
            }
            rescue.estimatedYawHint = yawHint;
        }
    }

    bool ok = s.engine.prepareTarget(dstLock.view(), extDst, rescue.active ? &rescue : nullptr);
    const auto& al = s.engine.lastTargetAlign();
    jfloat res[5] = {
        ok ? 1.f : 0.f,
        al.needsManualRescue ? 1.f : 0.f,
        al.confidence,
        al.visibleRatio,
        static_cast<jfloat>(s.engine.timings().targetAnalyzeMs)
    };
    return fillFloatArray(env, res, 5);
}

JNIEXPORT jfloatArray JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeGenerate(
    JNIEnv* env, jobject,
    jobject dstBmp, jobject outBmp,
    jfloat skinMatch, jfloat relight, jfloat sharpness, jfloat feather, jfloat occlusion) {

    auto& s = session();
    std::lock_guard<std::mutex> lock(s.mtx);

    auto t0 = std::chrono::steady_clock::now();
    BitmapLock dstLock, outLock;
    if (!dstLock.lock(env, dstBmp) || !outLock.lock(env, outBmp)) {
        jfloat fail[4] = {0.f, 0.f, 0.f, 0.f};
        return fillFloatArray(env, fail, 4);
    }

    SwapTuning tuning{skinMatch, relight, sharpness, feather, occlusion, 0.0f, 0.55f};
    bool usedGpu = false;
    bool ok = false;

    ImageView dstView = dstLock.view();
    ImageView outView = outLock.view();
    ImageView srcView = s.engine.sourceImageView();
    ImageView sideView = s.engine.sideImageView();

    if (s.gl.isReady() && srcView.valid()) {
        usedGpu = s.gl.renderSwapGPU(
            s.engine.mesh(),
            srcView,
            s.engine.sourceProjected(),
            s.engine.hasSideImage() ? &sideView : nullptr,
            s.engine.hasSideImage() ? &s.engine.sideProjected() : nullptr,
            s.engine.sourceVersion(),
            dstView,
            s.engine.targetProjected(),
            s.engine.colorModel(),
            tuning,
            outView.data,
            outView.stride);
        ok = usedGpu;
    }

    if (!ok) {
        ok = s.engine.generateCPU(dstView, tuning, s.cpuScratch);
        if (ok && s.cpuScratch.width == outView.width && s.cpuScratch.height == outView.height) {
            for (int y = 0; y < outView.height; ++y) {
                std::memcpy(
                    outView.data + y * outView.stride,
                    s.cpuScratch.pixels.data() + y * s.cpuScratch.width * 4,
                    static_cast<size_t>(outView.width) * 4u);
            }
        }
    }

    double totalMs = std::chrono::duration<double, std::milli>(
        std::chrono::steady_clock::now() - t0).count();

    jfloat res[4] = {
        ok ? 1.f : 0.f,
        usedGpu ? 1.f : 0.f,
        static_cast<jfloat>(totalMs),
        static_cast<jfloat>(totalMs)
    };
    return fillFloatArray(env, res, 4);
}

JNIEXPORT jboolean JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeWarpAlignedFace(
    JNIEnv* env, jobject,
    jobject bmp, jfloatArray kps5Arr, jint outSize, jint templateType,
    jobject outNchwBuf, jfloatArray outMats12) {

    if (!bmp || !kps5Arr || !outNchwBuf || outSize < 32) return JNI_FALSE;
    if (env->GetArrayLength(kps5Arr) < 10) return JNI_FALSE;

    jfloat kpsRaw[10];
    env->GetFloatArrayRegion(kps5Arr, 0, 10, kpsRaw);

    Vec2 srcPts[5];
    for (int i = 0; i < 5; ++i) {
        srcPts[i] = {kpsRaw[i * 2 + 0], kpsRaw[i * 2 + 1]};
    }

    // FaceFusion canonical templates:
    // 0 = arcface_112_v2 ([-1,1], RGB)
    // 1 = mtcnn_512      ([-1,1], RGB - HiFiFace)
    // 2 = arcface_128    ([-1,1], RGB - GPEN-256 / HyperSwap-256)
    // 3 = mtcnn_512      (ImageNet norm, RGB - BiSeNet)
    // 4 = arcface_112_v1 (ImageNet norm, RGB - SimSwap-256)
    // 5 = ffhq_512       ([-1,1], RGB - GFPGAN 1.4 / GPEN-512)
    // 6 = mtcnn_512      ([0, 1], RGB - XSeg_1 256)
    static const Vec2 kArcface112v2[5] = {
        {0.34191607f, 0.46157411f},
        {0.65653393f, 0.45983393f},
        {0.50022500f, 0.64050536f},
        {0.37097589f, 0.82469196f},
        {0.63151696f, 0.82325089f}
    };
    static const Vec2 kArcface112v1[5] = {
        {0.34191607f, 0.46157411f},
        {0.65653393f, 0.45983393f},
        {0.50022500f, 0.64050536f},
        {0.37097589f, 0.82469196f},
        {0.63151696f, 0.82325089f}
    };
    static const Vec2 kMtcnn512[5] = {
        {0.36562865f, 0.46733799f},
        {0.63305391f, 0.46585885f},
        {0.50019127f, 0.61942959f},
        {0.39032951f, 0.77598822f},
        {0.61178945f, 0.77476328f}
    };
    static const Vec2 kArcface128[5] = {
        {0.36167656f, 0.40387734f},
        {0.63696719f, 0.40235469f},
        {0.50019687f, 0.56044219f},
        {0.38710391f, 0.72160547f},
        {0.61507734f, 0.72034453f}
    };
    static const Vec2 kFfhq512[5] = {
        {0.37691676f, 0.46864664f},
        {0.62285697f, 0.46912813f},
        {0.50123859f, 0.61331904f},
        {0.39308822f, 0.72541100f},
        {0.61150205f, 0.72490465f}
    };

    const Vec2* tpl = kMtcnn512;
    if (templateType == 0) tpl = kArcface112v2;
    else if (templateType == 2) tpl = kArcface128;
    else if (templateType == 4) tpl = kArcface112v1;
    else if (templateType == 5) tpl = kFfhq512;

    Vec2 dstPts[5];
    for (int i = 0; i < 5; ++i) {
        dstPts[i] = {tpl[i].x * outSize, tpl[i].y * outSize};
    }

    float fwd[6], inv[6];
    if (!RelightAndBlend::estimateSimilarity2D(srcPts, dstPts, 5, fwd, inv)) {
        return JNI_FALSE;
    }

    BitmapLock bmpLock;
    if (!bmpLock.lock(env, bmp)) return JNI_FALSE;
    ImageView view = bmpLock.view();

    float* outF = static_cast<float*>(env->GetDirectBufferAddress(outNchwBuf));
    jlong cap = env->GetDirectBufferCapacity(outNchwBuf);
    size_t plane = static_cast<size_t>(outSize) * outSize;
    if (!outF || cap < static_cast<jlong>(plane * 3u * sizeof(float))) return JNI_FALSE;

    const bool useImageNet = (templateType == 3 || templateType == 4);
    const bool useZeroOne = (templateType == 6);
    for (int y = 0; y < outSize; ++y) {
        for (int x = 0; x < outSize; ++x) {
            float sx = inv[0] * x + inv[1] * y + inv[2];
            float sy = inv[3] * x + inv[4] * y + inv[5];
            sx = clampf(sx, 0.0f, static_cast<float>(view.width - 1));
            sy = clampf(sy, 0.0f, static_cast<float>(view.height - 1));
            float rgba[4];
            sampleBilinearRGBA(view, sx, sy, rgba);
            size_t idx = static_cast<size_t>(y) * outSize + x;
            if (useImageNet) {
                outF[idx]             = (rgba[0] / 255.0f - 0.485f) / 0.229f;
                outF[plane + idx]     = (rgba[1] / 255.0f - 0.456f) / 0.224f;
                outF[plane * 2 + idx] = (rgba[2] / 255.0f - 0.406f) / 0.225f;
            } else if (useZeroOne) {
                outF[idx]             = rgba[0] / 255.0f;
                outF[plane + idx]     = rgba[1] / 255.0f;
                outF[plane * 2 + idx] = rgba[2] / 255.0f;
            } else {
                outF[idx]             = rgba[0] / 127.5f - 1.0f;
                outF[plane + idx]     = rgba[1] / 127.5f - 1.0f;
                outF[plane * 2 + idx] = rgba[2] / 127.5f - 1.0f;
            }
        }
    }

    if (outMats12 && env->GetArrayLength(outMats12) >= 12) {
        jfloat mats[12];
        for (int i = 0; i < 6; ++i) {
            mats[i] = fwd[i];
            mats[6 + i] = inv[i];
        }
        env->SetFloatArrayRegion(outMats12, 0, 12, mats);
    }
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeGetTargetKps5FromProjection(
    JNIEnv* env, jobject, jfloatArray outKps10) {

    auto& s = session();
    std::lock_guard<std::mutex> lock(s.mtx);
    const auto& proj = s.engine.targetProjected();
    if (!outKps10 || env->GetArrayLength(outKps10) < 10 || proj.screenPos.size() < ANCHOR_COUNT) {
        return JNI_FALSE;
    }
    const auto& p = proj.screenPos;
    Vec2 le = (p[LM_LE_OUTER] + p[LM_LE_INNER]) * 0.5f;
    Vec2 re = (p[LM_RE_INNER] + p[LM_RE_OUTER]) * 0.5f;
    Vec2 nose = p[LM_NOSE_TIP];
    Vec2 ml = p[LM_LIP_L];
    Vec2 mr = p[LM_LIP_R];
    if (le.x > re.x) std::swap(le, re);
    if (ml.x > mr.x) std::swap(ml, mr);

    jfloat kps[10] = {le.x, le.y, re.x, re.y, nose.x, nose.y, ml.x, ml.y, mr.x, mr.y};
    env->SetFloatArrayRegion(outKps10, 0, 10, kps);
    return JNI_TRUE;
}

JNIEXPORT jfloatArray JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeBlendNeuralPatch(
    JNIEnv* env, jobject,
    jobject dstBmp, jobject outBmp,
    jobject patchRgbNchwBuf, jobject patchMaskBuf, jobject occMaskBuf,
    jint patchSize,
    jfloatArray mats12Arr,
    jfloat skinMatch, jfloat relight, jfloat sharpness, jfloat feather,
    jfloat occlusion, jfloat poreTransfer, jfloat antiMosaic) {

    auto& s = session();
    std::lock_guard<std::mutex> lock(s.mtx);

    auto failArr = [&]() {
        jfloat fail[3] = {0.f, 0.f, 0.f};
        return fillFloatArray(env, fail, 3);
    };

    if (!dstBmp || !outBmp || !patchRgbNchwBuf || !patchMaskBuf || !mats12Arr ||
        patchSize < 32 || env->GetArrayLength(mats12Arr) < 12) {
        return failArr();
    }

    auto t0 = std::chrono::steady_clock::now();
    BitmapLock dstLock, outLock;
    if (!dstLock.lock(env, dstBmp) || !outLock.lock(env, outBmp)) {
        return failArr();
    }

    const size_t plane = static_cast<size_t>(patchSize) * static_cast<size_t>(patchSize);
    const float* patchRgb = static_cast<const float*>(env->GetDirectBufferAddress(patchRgbNchwBuf));
    const float* patchMsk = static_cast<const float*>(env->GetDirectBufferAddress(patchMaskBuf));
    jlong capRgb = env->GetDirectBufferCapacity(patchRgbNchwBuf);
    jlong capMsk = env->GetDirectBufferCapacity(patchMaskBuf);
    if (!patchRgb || !patchMsk ||
        capRgb < static_cast<jlong>(3u * plane * sizeof(float)) ||
        capMsk < static_cast<jlong>(plane * sizeof(float))) {
        return failArr();
    }

    const float* occMsk = nullptr;
    if (occMaskBuf) {
        jlong capOcc = env->GetDirectBufferCapacity(occMaskBuf);
        if (capOcc >= static_cast<jlong>(plane * sizeof(float))) {
            occMsk = static_cast<const float*>(env->GetDirectBufferAddress(occMaskBuf));
        }
    }

    jfloat mats12[12];
    env->GetFloatArrayRegion(mats12Arr, 0, 12, mats12);
    float fwd[6], inv[6];
    for (int i = 0; i < 6; ++i) {
        fwd[i] = mats12[i];
        inv[i] = mats12[6 + i];
    }

    ImageView dstView = dstLock.view();
    ImageView outView = outLock.view();
    NeuralBlendContext ctx;
    if (!RelightAndBlend::prepareNeuralBlend(
            dstView, patchRgb, patchMsk, occMsk, occlusion, feather, patchSize, fwd, inv, ctx)) {
        return failArr();
    }

    SwapTuning tuning{skinMatch, relight, sharpness, feather, occlusion, poreTransfer, antiMosaic};
    bool usedGpu = false;
    bool ok = false;

    if (s.gl.isReady()) {
        usedGpu = s.gl.renderNeuralBlendGPU(dstView, ctx, tuning, outView.data, outView.stride);
        ok = usedGpu;
    }

    if (!ok) {
        ok = RelightAndBlend::renderNeuralBlendCPU(dstView, ctx, tuning, s.cpuScratch);
        if (ok && s.cpuScratch.width == outView.width && s.cpuScratch.height == outView.height) {
            for (int y = 0; y < outView.height; ++y) {
                std::memcpy(
                    outView.data + y * outView.stride,
                    s.cpuScratch.pixels.data() + y * s.cpuScratch.width * 4,
                    static_cast<size_t>(outView.width) * 4u);
            }
        }
    }

    double ms = std::chrono::duration<double, std::milli>(
        std::chrono::steady_clock::now() - t0).count();

    jfloat res[3] = {ok ? 1.f : 0.f, usedGpu ? 1.f : 0.f, static_cast<jfloat>(ms)};
    return fillFloatArray(env, res, 3);
}

JNIEXPORT jboolean JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeBlendRestoredPatch(
    JNIEnv* env, jobject,
    jobject baseAndOutBmp,
    jobject restoredRgbNchwBuf,
    jint patchSize,
    jfloatArray mats12Arr,
    jfloat blendWeight) {

    auto& s = session();
    std::lock_guard<std::mutex> lock(s.mtx);

    if (!baseAndOutBmp || !restoredRgbNchwBuf || !mats12Arr || patchSize < 32 ||
        env->GetArrayLength(mats12Arr) < 12) {
        return JNI_FALSE;
    }

    BitmapLock bmpLock;
    if (!bmpLock.lock(env, baseAndOutBmp)) return JNI_FALSE;

    const size_t plane = static_cast<size_t>(patchSize) * static_cast<size_t>(patchSize);
    const float* restoredRgb = static_cast<const float*>(env->GetDirectBufferAddress(restoredRgbNchwBuf));
    jlong capRgb = env->GetDirectBufferCapacity(restoredRgbNchwBuf);
    if (!restoredRgb || capRgb < static_cast<jlong>(3u * plane * sizeof(float))) {
        return JNI_FALSE;
    }

    jfloat mats12[12];
    env->GetFloatArrayRegion(mats12Arr, 0, 12, mats12);
    float fwd[6], inv[6];
    for (int i = 0; i < 6; ++i) {
        fwd[i] = mats12[i];
        inv[i] = mats12[6 + i];
    }

    ImageView view = bmpLock.view();
    if (!RelightAndBlend::blendRestoredPatchCPU(
            view, restoredRgb, patchSize, fwd, inv, blendWeight, s.cpuScratch)) {
        return JNI_FALSE;
    }
    if (s.cpuScratch.width == view.width && s.cpuScratch.height == view.height) {
        for (int y = 0; y < view.height; ++y) {
            std::memcpy(
                view.data + y * view.stride,
                s.cpuScratch.pixels.data() + y * s.cpuScratch.width * 4,
                static_cast<size_t>(view.width) * 4u);
        }
    }
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeComputeTemplateMats(
    JNIEnv* env, jobject,
    jfloatArray kps5Arr, jint outSize, jint templateType, jfloatArray outMats12) {

    if (!kps5Arr || !outMats12 || outSize < 32) return JNI_FALSE;
    if (env->GetArrayLength(kps5Arr) < 10 || env->GetArrayLength(outMats12) < 12) return JNI_FALSE;

    jfloat kpsRaw[10];
    env->GetFloatArrayRegion(kps5Arr, 0, 10, kpsRaw);

    Vec2 srcPts[5];
    for (int i = 0; i < 5; ++i) {
        srcPts[i] = {kpsRaw[i * 2 + 0], kpsRaw[i * 2 + 1]};
    }

    static const Vec2 kArcface112v2[5] = {
        {0.34191607f, 0.46157411f}, {0.65653393f, 0.45983393f},
        {0.50022500f, 0.64050536f}, {0.37097589f, 0.82469196f}, {0.63151696f, 0.82325089f}
    };
    static const Vec2 kMtcnn512[5] = {
        {0.36562865f, 0.46733799f}, {0.63305391f, 0.46585885f},
        {0.50019127f, 0.61942959f}, {0.39032951f, 0.77598822f}, {0.61178945f, 0.77476328f}
    };
    static const Vec2 kArcface128[5] = {
        {0.36167656f, 0.40387734f}, {0.63696719f, 0.40235469f},
        {0.50019687f, 0.56044219f}, {0.38710391f, 0.72160547f}, {0.61507734f, 0.72034453f}
    };
    static const Vec2 kFfhq512[5] = {
        {0.37691676f, 0.46864664f}, {0.62285697f, 0.46912813f},
        {0.50123859f, 0.61331904f}, {0.39308822f, 0.72541100f}, {0.61150205f, 0.72490465f}
    };

    const Vec2* tpl = kMtcnn512;
    if (templateType == 0 || templateType == 4) tpl = kArcface112v2;
    else if (templateType == 2) tpl = kArcface128;
    else if (templateType == 5) tpl = kFfhq512;

    Vec2 dstPts[5];
    for (int i = 0; i < 5; ++i) {
        dstPts[i] = {tpl[i].x * outSize, tpl[i].y * outSize};
    }

    float fwd[6], inv[6];
    if (!RelightAndBlend::estimateSimilarity2D(srcPts, dstPts, 5, fwd, inv)) {
        return JNI_FALSE;
    }

    jfloat mats[12];
    for (int i = 0; i < 6; ++i) {
        mats[i] = fwd[i];
        mats[6 + i] = inv[i];
    }
    env->SetFloatArrayRegion(outMats12, 0, 12, mats);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeYuv420ToBitmap(
    JNIEnv* env, jobject,
    jobject yBuf, jobject uBuf, jobject vBuf,
    jint yRowStride, jint uvRowStride, jint uvPixelStride,
    jint srcW, jint srcH, jint rotationDegrees, jobject outBmp) {

    if (!yBuf || !uBuf || !vBuf || !outBmp || srcW < 16 || srcH < 16) return JNI_FALSE;

    const uint8_t* yPtr = static_cast<const uint8_t*>(env->GetDirectBufferAddress(yBuf));
    const uint8_t* uPtr = static_cast<const uint8_t*>(env->GetDirectBufferAddress(uBuf));
    const uint8_t* vPtr = static_cast<const uint8_t*>(env->GetDirectBufferAddress(vBuf));
    jlong yCap = env->GetDirectBufferCapacity(yBuf);
    jlong uCap = env->GetDirectBufferCapacity(uBuf);
    jlong vCap = env->GetDirectBufferCapacity(vBuf);
    if (!yPtr || !uPtr || !vPtr || yCap <= 0 || uCap <= 0 || vCap <= 0) return JNI_FALSE;
    // Strides come from the platform Image.Plane, so a negative value should be impossible - but
    // the index maths below only bounds-checked the upper end (yIdx < yCap). A negative stride
    // would make yIdx negative, sail past that check, and read in front of the buffer. Rejecting
    // here is one comparison per frame; the alternative is an out-of-bounds read whose symptom
    // is a garbled frame or a SIGSEGV with no Java stack.
    if (yRowStride < 0 || uvRowStride < 0 || uvPixelStride < 0) return JNI_FALSE;
    if (srcW <= 0 || srcH <= 0) return JNI_FALSE;

    BitmapLock outLock;
    if (!outLock.lock(env, outBmp)) return JNI_FALSE;
    ImageView dst = outLock.view();
    if (dst.width <= 0 || dst.height <= 0) return JNI_FALSE;

    const int rot = ((rotationDegrees % 360) + 360) % 360;
    const int rotW = (rot == 90 || rot == 270) ? srcH : srcW;
    const int rotH = (rot == 90 || rot == 270) ? srcW : srcH;

    const int maxC = (srcW / 2) - 1;
    const int maxR = (srcH / 2) - 1;

    for (int dy = 0; dy < dst.height; ++dy) {
        int ry = (dy * rotH) / dst.height;
        uint8_t* rowOut = dst.data + dy * dst.stride;
        for (int dx = 0; dx < dst.width; ++dx) {
            int rx = (dx * rotW) / dst.width;
            int sx = rx;
            int sy = ry;
            if (rot == 90) {
                sx = ry;
                sy = srcH - 1 - rx;
            } else if (rot == 180) {
                sx = srcW - 1 - rx;
                sy = srcH - 1 - ry;
            } else if (rot == 270) {
                sx = srcW - 1 - ry;
                sy = rx;
            }
            sx = std::max(0, std::min(sx, srcW - 1));
            sy = std::max(0, std::min(sy, srcH - 1));

            jlong yIdx = static_cast<jlong>(sy) * yRowStride + sx;
            int cx = std::min(sx >> 1, maxC);
            int cy = std::min(sy >> 1, maxR);
            jlong uvIdx = static_cast<jlong>(cy) * uvRowStride + static_cast<jlong>(cx) * uvPixelStride;

            int Y = (yIdx >= 0 && yIdx < yCap) ? static_cast<int>(yPtr[yIdx]) : 16;
            int U = (uvIdx >= 0 && uvIdx < uCap) ? static_cast<int>(uPtr[uvIdx]) : 128;
            int V = (uvIdx >= 0 && uvIdx < vCap) ? static_cast<int>(vPtr[uvIdx]) : 128;

            int c = Y - 16;
            int d = U - 128;
            int e = V - 128;
            if (c < 0) c = 0;

            int r = (298 * c + 409 * e + 128) >> 8;
            int g = (298 * c - 100 * d - 208 * e + 128) >> 8;
            int b = (298 * c + 516 * d + 128) >> 8;

            rowOut[dx * 4 + 0] = static_cast<uint8_t>(r < 0 ? 0 : (r > 255 ? 255 : r));
            rowOut[dx * 4 + 1] = static_cast<uint8_t>(g < 0 ? 0 : (g > 255 ? 255 : g));
            rowOut[dx * 4 + 2] = static_cast<uint8_t>(b < 0 ? 0 : (b > 255 ? 255 : b));
            rowOut[dx * 4 + 3] = 255;
        }
    }
    return JNI_TRUE;
}

JNIEXPORT jfloatArray JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeBlendNeuralPatchEx(
    JNIEnv* env, jobject,
    jobject dstBmp, jobject outBmp,
    jobject patchRgbNchwBuf, jobject patchMaskBuf, jobject occMaskBuf,
    jint patchSize, jfloatArray mats12Arr,
    jfloat skinMatch, jfloat relight, jfloat sharpness, jfloat feather,
    jfloat occlusion, jfloat poreTransfer, jfloat antiMosaic,
    jfloat maskExpand, jboolean fastMode, jint cacheSlot) {

    auto t0 = std::chrono::steady_clock::now();
    auto failArr = [&]() {
        jfloat z[3] = {0.f, 0.f, 0.f};
        return fillFloatArray(env, z, 3);
    };

    auto& s = session();
    std::lock_guard<std::mutex> lock(s.mtx);
    int slot = (cacheSlot == 1) ? 1 : 0;

    if (!dstBmp || !outBmp || !patchRgbNchwBuf || !patchMaskBuf || !mats12Arr ||
        patchSize < 32 || env->GetArrayLength(mats12Arr) < 12) {
        return failArr();
    }

    BitmapLock dstLock, outLock;
    if (!dstLock.lock(env, dstBmp) || !outLock.lock(env, outBmp)) return failArr();

    const size_t plane = static_cast<size_t>(patchSize) * static_cast<size_t>(patchSize);
    const float* patchRgb = static_cast<const float*>(env->GetDirectBufferAddress(patchRgbNchwBuf));
    const float* patchMsk = static_cast<const float*>(env->GetDirectBufferAddress(patchMaskBuf));
    jlong capRgb = env->GetDirectBufferCapacity(patchRgbNchwBuf);
    jlong capMsk = env->GetDirectBufferCapacity(patchMaskBuf);
    if (!patchRgb || !patchMsk ||
        capRgb < static_cast<jlong>(3u * plane * sizeof(float)) ||
        capMsk < static_cast<jlong>(plane * sizeof(float))) {
        return failArr();
    }

    const float* occMsk = nullptr;
    if (occMaskBuf && env->GetDirectBufferCapacity(occMaskBuf) >= static_cast<jlong>(plane * sizeof(float))) {
        occMsk = static_cast<const float*>(env->GetDirectBufferAddress(occMaskBuf));
    }

    jfloat mats12[12];
    env->GetFloatArrayRegion(mats12Arr, 0, 12, mats12);
    float fwd[6], inv[6];
    for (int i = 0; i < 6; ++i) { fwd[i] = mats12[i]; inv[i] = mats12[6 + i]; }

    ImageView dstView = dstLock.view();
    ImageView outView = outLock.view();
    NeuralBlendContext& ctx = s.neuralCache[slot];
    if (!RelightAndBlend::prepareNeuralBlend(
            dstView, patchRgb, patchMsk, occMsk, occlusion, feather, patchSize, fwd, inv, ctx, maskExpand)) {
        return failArr();
    }
    ctx.patchVersion = s.nextPatchVersion++;

    SwapTuning tuning{skinMatch, relight, sharpness, feather, occlusion, poreTransfer, antiMosaic,
                      maskExpand, 0.0f, 0.55f, fastMode == JNI_TRUE};
    bool usedGpu = false;
    bool ok = false;
    if (s.gl.isReady()) {
        usedGpu = s.gl.renderNeuralBlendGPU(dstView, ctx, tuning, outView.data, outView.stride);
        ok = usedGpu;
    }
    if (!ok) {
        ok = RelightAndBlend::renderNeuralBlendCPU(dstView, ctx, tuning, s.cpuScratch);
        if (ok && s.cpuScratch.width == outView.width && s.cpuScratch.height == outView.height) {
            for (int y = 0; y < outView.height; ++y) {
                std::memcpy(outView.data + y * outView.stride,
                            s.cpuScratch.pixels.data() + y * s.cpuScratch.width * 4,
                            static_cast<size_t>(outView.width) * 4u);
            }
        }
    }

    double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
    jfloat res[3] = {ok ? 1.f : 0.f, usedGpu ? 1.f : 0.f, static_cast<jfloat>(ms)};
    return fillFloatArray(env, res, 3);
}

JNIEXPORT jfloatArray JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeReuseCachedNeuralBlend(
    JNIEnv* env, jobject,
    jobject dstBmp, jobject outBmp, jfloatArray mats12Arr,
    jfloat skinMatch, jfloat relight, jfloat sharpness, jfloat feather,
    jfloat occlusion, jfloat poreTransfer, jfloat antiMosaic,
    jboolean fastMode, jfloat colorEma, jint cacheSlot) {

    auto t0 = std::chrono::steady_clock::now();
    auto failArr = [&]() {
        jfloat z[3] = {0.f, 0.f, 0.f};
        return fillFloatArray(env, z, 3);
    };

    auto& s = session();
    std::lock_guard<std::mutex> lock(s.mtx);
    int slot = (cacheSlot == 1) ? 1 : 0;
    NeuralBlendContext& ctx = s.neuralCache[slot];
    if (!dstBmp || !outBmp || !mats12Arr || env->GetArrayLength(mats12Arr) < 12 || ctx.patchRgba.empty()) {
        return failArr();
    }

    BitmapLock dstLock, outLock;
    if (!dstLock.lock(env, dstBmp) || !outLock.lock(env, outBmp)) return failArr();

    jfloat mats12[12];
    env->GetFloatArrayRegion(mats12Arr, 0, 12, mats12);
    float fwd[6], inv[6];
    for (int i = 0; i < 6; ++i) { fwd[i] = mats12[i]; inv[i] = mats12[6 + i]; }

    ImageView dstView = dstLock.view();
    ImageView outView = outLock.view();
    if (!RelightAndBlend::updateCachedNeuralBlend(dstView, fwd, inv, colorEma, ctx)) {
        return failArr();
    }

    SwapTuning tuning{skinMatch, relight, sharpness, feather, occlusion, poreTransfer, antiMosaic,
                      0.0f, 0.0f, 0.55f, fastMode == JNI_TRUE};
    bool usedGpu = false;
    bool ok = false;
    if (s.gl.isReady()) {
        usedGpu = s.gl.renderNeuralBlendGPU(dstView, ctx, tuning, outView.data, outView.stride);
        ok = usedGpu;
    }
    if (!ok) {
        ok = RelightAndBlend::renderNeuralBlendCPU(dstView, ctx, tuning, s.cpuScratch);
        if (ok && s.cpuScratch.width == outView.width && s.cpuScratch.height == outView.height) {
            for (int y = 0; y < outView.height; ++y) {
                std::memcpy(outView.data + y * outView.stride,
                            s.cpuScratch.pixels.data() + y * s.cpuScratch.width * 4,
                            static_cast<size_t>(outView.width) * 4u);
            }
        }
    }

    double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
    jfloat res[3] = {ok ? 1.f : 0.f, usedGpu ? 1.f : 0.f, static_cast<jfloat>(ms)};
    return fillFloatArray(env, res, 3);
}

JNIEXPORT jboolean JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeComputeFrameMetrics(
    JNIEnv* env, jobject,
    jobject bmp, jfloatArray prevHist16Arr, jfloatArray outHist16Arr, jfloatArray outMetrics3Arr) {

    if (!bmp || !outHist16Arr || !outMetrics3Arr ||
        env->GetArrayLength(outHist16Arr) < 16 || env->GetArrayLength(outMetrics3Arr) < 3) {
        return JNI_FALSE;
    }
    BitmapLock bmpLock;
    if (!bmpLock.lock(env, bmp)) return JNI_FALSE;

    jfloat hist16[16] = {0.0f};
    if (prevHist16Arr && env->GetArrayLength(prevHist16Arr) >= 16) {
        env->GetFloatArrayRegion(prevHist16Arr, 0, 16, hist16);
    }
    float blur = 0.0f, delta = 0.0f, luma = 0.0f;
    RelightAndBlend::computeFrameMetrics(bmpLock.view(), hist16, blur, delta, luma);
    env->SetFloatArrayRegion(outHist16Arr, 0, 16, hist16);
    jfloat m[3] = {delta, blur, luma};
    env->SetFloatArrayRegion(outMetrics3Arr, 0, 3, m);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeApplyProGrade(
    JNIEnv* env, jobject,
    jobject bmp, jfloatArray params24Arr, jfloatArray kps5Arr, jfloat /*faceRadius*/, jint /*frameSeed*/) {

    if (!bmp || !params24Arr || env->GetArrayLength(params24Arr) < 18) return JNI_FALSE;
    BitmapLock bmpLock;
    if (!bmpLock.lock(env, bmp)) return JNI_FALSE;

    jsize n = env->GetArrayLength(params24Arr);
    std::vector<jfloat> p(24, 0.0f);
    env->GetFloatArrayRegion(params24Arr, 0, std::min<jsize>(n, 24), p.data());

    ProGradeParams fx{};
    fx.exposure = p[0]; fx.contrast = p[1]; fx.saturation = p[2];
    fx.warmth = p[3]; fx.tint = p[4]; fx.highlights = p[5]; fx.shadows = p[6];
    fx.clarity = p[7]; fx.dehaze = p[8];
    fx.lutId = static_cast<int>(p[9] + 0.5f); fx.lutStrength = p[10];
    fx.bokehBlur = p[11]; fx.bwBackground = p[12];
    fx.deShine = p[13]; fx.underEyeBright = p[14]; fx.teethBright = p[15];
    fx.eyeClarity = p[16]; fx.lipTint = p[17];
    fx.vignette = p[18]; fx.grain = p[19];
    fx.brightness = p[20]; fx.sharpness = p[21]; fx.jawSlim = p[22]; fx.neckBridge = p[23];

    float kps[10] = {0.f};
    const float* kpsPtr = nullptr;
    if (kps5Arr && env->GetArrayLength(kps5Arr) >= 10) {
        env->GetFloatArrayRegion(kps5Arr, 0, 10, kps);
        kpsPtr = kps;
    }
    ImageView v = bmpLock.view();
    RelightAndBlend::applyProGradeAndFx(v, fx, kpsPtr, nullptr, nullptr);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeApplyBrushStroke(
    JNIEnv* env, jobject,
    jobject bmp, jobject origBmp,
    jfloat cxNorm, jfloat cyNorm, jfloat radiusPx, jint mode, jfloat strength) {

    if (!bmp) return JNI_FALSE;
    BitmapLock bmpLock;
    if (!bmpLock.lock(env, bmp)) return JNI_FALSE;
    BitmapLock origLock;
    ImageView origView{};
    const ImageView* origPtr = nullptr;
    if (origBmp && origLock.lock(env, origBmp)) {
        origView = origLock.view();
        origPtr = &origView;
    }
    ImageView v = bmpLock.view();
    RelightAndBlend::applyBrushStroke(origPtr, v, cxNorm, cyNorm, radiusPx, mode, strength);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeBlurBystanderFaces(
    JNIEnv* env, jobject,
    jobject bmp, jfloatArray boxesXyxyArr, jint count) {

    if (!bmp || !boxesXyxyArr || count <= 0) return JNI_FALSE;
    if (env->GetArrayLength(boxesXyxyArr) < count * 4) return JNI_FALSE;
    BitmapLock bmpLock;
    if (!bmpLock.lock(env, bmp)) return JNI_FALSE;
    std::vector<jfloat> boxes(static_cast<size_t>(count) * 4u);
    env->GetFloatArrayRegion(boxesXyxyArr, 0, count * 4, boxes.data());
    ImageView v = bmpLock.view();
    RelightAndBlend::blurBystanderFaces(v, boxes.data(), count);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativePinBigCores(JNIEnv*, jobject, jboolean enable) {
    cpu_set_t set;
    CPU_ZERO(&set);
    long nCores = sysconf(_SC_NPROCESSORS_CONF);
    if (nCores <= 2) return JNI_FALSE;
    if (enable) {
        // Prefer upper half (big + prime cores on arm64 SoCs)
        long start = nCores / 2;
        for (long i = start; i < nCores; ++i) CPU_SET(static_cast<int>(i), &set);
    } else {
        for (long i = 0; i < nCores; ++i) CPU_SET(static_cast<int>(i), &set);
    }
    return (sched_setaffinity(0, sizeof(set), &set) == 0) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_neroturbo_swap_engine_NativeEngine_nativeVerifyRuntimeIntegrity(
    JNIEnv* env, jobject,
    jobject contextObj, jstring expectedCertSha256, jboolean enforceStrict) {

    int flags = 0;
    if (!contextObj) return 1;

    // 1. Verify package name equals "com.neroturbo.swap"
    jclass ctxCls = env->GetObjectClass(contextObj);
    jmethodID getPkgMid = env->GetMethodID(ctxCls, "getPackageName", "()Ljava/lang/String;");
    if (getPkgMid) {
        auto pkgJstr = static_cast<jstring>(env->CallObjectMethod(contextObj, getPkgMid));
        if (pkgJstr) {
            const char* pkgChars = env->GetStringUTFChars(pkgJstr, nullptr);
            if (!pkgChars || std::strcmp(pkgChars, "com.neroturbo.swap") != 0) {
                flags |= 1;
            }
            if (pkgChars) env->ReleaseStringUTFChars(pkgJstr, pkgChars);
            env->DeleteLocalRef(pkgJstr);
        } else {
            flags |= 1;
        }
    }
    env->DeleteLocalRef(ctxCls);

    // 2. Check /proc/self/status TracerPid and /proc/self/maps for Frida/Xposed
    FILE* fStatus = std::fopen("/proc/self/status", "r");
    if (fStatus) {
        char line[256];
        while (std::fgets(line, sizeof(line), fStatus)) {
            if (std::strncmp(line, "TracerPid:", 10) == 0) {
                int pid = std::atoi(line + 10);
                if (pid > 0) flags |= 4;
                break;
            }
        }
        std::fclose(fStatus);
    }

    FILE* fMaps = std::fopen("/proc/self/maps", "r");
    if (fMaps) {
        char line[512];
        while (std::fgets(line, sizeof(line), fMaps)) {
            if (std::strstr(line, "frida") || std::strstr(line, "XposedBridge") || std::strstr(line, "substrate")) {
                flags |= 8;
                break;
            }
        }
        std::fclose(fMaps);
    }

    // 3. Optional strict APK signing cert check when final cert SHA-256 is pinned
    if (expectedCertSha256) {
        const char* expChars = env->GetStringUTFChars(expectedCertSha256, nullptr);
        if (expChars && expChars[0] != '\0') {
            jclass secCls = env->FindClass("com/neroturbo/swap/engine/SecurityGuard");
            if (secCls) {
                jmethodID shaMid = env->GetStaticMethodID(secCls, "getSigningCertSha256", "(Landroid/content/Context;)Ljava/lang/String;");
                if (shaMid) {
                    auto actualJstr = static_cast<jstring>(env->CallStaticObjectMethod(secCls, shaMid, contextObj));
                    if (actualJstr) {
                        const char* actualChars = env->GetStringUTFChars(actualJstr, nullptr);
                        if (!actualChars || strcasecmp(actualChars, expChars) != 0) {
                            flags |= 2;
                        }
                        if (actualChars) env->ReleaseStringUTFChars(actualJstr, actualChars);
                        env->DeleteLocalRef(actualJstr);
                    } else {
                        flags |= 2;
                    }
                }
                env->DeleteLocalRef(secCls);
            }
        }
        if (expChars) env->ReleaseStringUTFChars(expectedCertSha256, expChars);
    }

    if (enforceStrict && ((flags & 1) != 0 || (flags & 2) != 0)) {
        auto& s = session();
        std::lock_guard<std::mutex> lock(s.mtx);
        s.gl.release();
        s.initialized = false;
    }

    return static_cast<jint>(flags);
}

} // extern "C"
