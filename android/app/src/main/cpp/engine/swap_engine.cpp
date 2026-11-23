#include "swap_engine.h"
#include <algorithm>
#include <chrono>

namespace hybridswap {

namespace {
void copyImageToBuffer(const ImageView& img, ImageBuffer& buf) {
    buf.resize(img.width, img.height);
    for (int y = 0; y < img.height; ++y) {
        std::copy_n(img.data + y * img.stride, img.width * 4, buf.pixels.data() + y * buf.width * 4);
    }
}
} // namespace

bool SwapEngine::prepareSource(
    const ImageView& srcImg,
    const ExternalLandmarks& srcExt,
    const ImageView* optionalSideImg,
    const ExternalLandmarks* optionalSideExt) {

    auto t0 = std::chrono::steady_clock::now();
    if (!srcImg.valid()) return false;

    srcAlign_ = aligner_.align(srcImg, mesh_, srcExt);
    if (!srcAlign_.valid) {
        timings_.sourceAnalyzeMs = std::chrono::duration<double, std::milli>(
            std::chrono::steady_clock::now() - t0).count();
        return false;
    }

    copyImageToBuffer(srcImg, srcBuf_);
    srcPose_ = solver_.solve(srcAlign_);
    solver_.projectToImage(srcPose_, &srcAlign_, srcImg.width, srcImg.height, srcProj_);

    hasSide_ = false;
    if (optionalSideImg && optionalSideImg->valid()) {
        ExternalLandmarks emptyExt;
        sideAlign_ = aligner_.align(*optionalSideImg, mesh_, optionalSideExt ? *optionalSideExt : emptyExt);
        if (sideAlign_.valid) {
            copyImageToBuffer(*optionalSideImg, sideBuf_);
            sidePose_ = solver_.solve(sideAlign_);
            solver_.projectToImage(sidePose_, &sideAlign_, optionalSideImg->width, optionalSideImg->height, sideProj_);
            hasSide_ = true;
        }
    }

    srcVersion_++;
    timings_.sourceAnalyzeMs = std::chrono::duration<double, std::milli>(
        std::chrono::steady_clock::now() - t0).count();
    return true;
}

bool SwapEngine::prepareTarget(
    const ImageView& dstImg,
    const ExternalLandmarks& dstExt,
    const ManualRescuePoints* manualRescue) {

    auto t0 = std::chrono::steady_clock::now();
    if (!dstImg.valid()) return false;

    if (manualRescue && manualRescue->active) {
        dstPose_ = solver_.solveManual3Point(*manualRescue, dstAlign_);
        solver_.projectToImage(dstPose_, nullptr, dstImg.width, dstImg.height, dstProj_);
    } else {
        dstAlign_ = aligner_.align(dstImg, mesh_, dstExt);
        if (!dstAlign_.valid) {
            timings_.targetAnalyzeMs = std::chrono::duration<double, std::milli>(
                std::chrono::steady_clock::now() - t0).count();
            return false;
        }
        dstPose_ = solver_.solve(dstAlign_);
        solver_.projectToImage(dstPose_, &dstAlign_, dstImg.width, dstImg.height, dstProj_);
    }

    if (srcBuf_.valid()) {
        RelightAndBlend::fitColorAndLighting(mesh_, srcBuf_.view(), srcProj_, dstImg, dstProj_, colorModel_);
    }

    timings_.targetAnalyzeMs = std::chrono::duration<double, std::milli>(
        std::chrono::steady_clock::now() - t0).count();
    return true;
}

bool SwapEngine::generateCPU(
    const ImageView& dstImg,
    const SwapTuning& tuning,
    ImageBuffer& outResult) {

    auto t0 = std::chrono::steady_clock::now();
    if (!srcBuf_.valid() || !dstAlign_.valid || !dstImg.valid()) return false;

    if (!colorModel_.valid) {
        RelightAndBlend::fitColorAndLighting(mesh_, srcBuf_.view(), srcProj_, dstImg, dstProj_, colorModel_);
    }

    ImageView sideView = hasSide_ ? sideBuf_.view() : ImageView{};
    RelightAndBlend::renderSwapCPU(
        mesh_,
        srcBuf_.view(),
        srcProj_,
        hasSide_ ? &sideView : nullptr,
        hasSide_ ? &sideProj_ : nullptr,
        dstImg,
        dstProj_,
        colorModel_,
        tuning,
        outResult);

    timings_.usedGpu = false;
    timings_.generateMs = std::chrono::duration<double, std::milli>(
        std::chrono::steady_clock::now() - t0).count();
    return true;
}

} // namespace hybridswap
