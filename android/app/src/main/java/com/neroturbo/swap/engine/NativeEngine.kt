package com.neroturbo.swap.engine

import android.graphics.Bitmap
import java.nio.ByteBuffer

object NativeEngine {
    init {
        System.loadLibrary("hybrid_swap_jni")
    }

    external fun nativeInitEngine(): Boolean
    external fun nativeReleaseEngine()
    external fun nativeGetGpuProfile(): String

    external fun nativePrepareSource(
        srcBmp: Bitmap,
        srcLm: FloatArray?,
        srcConf: Float,
        sideBmp: Bitmap?,
        sideLm: FloatArray?,
        sideConf: Float
    ): FloatArray

    external fun nativePrepareTarget(
        dstBmp: Bitmap,
        dstLm: FloatArray?,
        dstConf: Float,
        manualActive: Boolean,
        rescueIds: IntArray?,
        rescuePts: FloatArray?,
        yawHint: Float
    ): FloatArray

    external fun nativeGenerate(
        dstBmp: Bitmap,
        outBmp: Bitmap,
        skinMatch: Float,
        relight: Float,
        sharpness: Float,
        feather: Float,
        occlusion: Float
    ): FloatArray

    external fun nativeWarpAlignedFace(
        bmp: Bitmap,
        kps5: FloatArray,
        outSize: Int,
        templateType: Int,
        outNchwBuf: ByteBuffer,
        outMats12: FloatArray?
    ): Boolean

    external fun nativeGetTargetKps5FromProjection(
        outKps10: FloatArray
    ): Boolean

    external fun nativeBlendNeuralPatch(
        dstBmp: Bitmap,
        outBmp: Bitmap,
        patchRgbNchwBuf: ByteBuffer,
        patchMaskBuf: ByteBuffer,
        occMaskBuf: ByteBuffer?,
        patchSize: Int,
        mats12: FloatArray,
        skinMatch: Float,
        relight: Float,
        sharpness: Float,
        feather: Float,
        occlusion: Float,
        poreTransfer: Float,
        antiMosaic: Float
    ): FloatArray

    external fun nativeBlendNeuralPatchEx(
        dstBmp: Bitmap,
        outBmp: Bitmap,
        patchRgbNchwBuf: ByteBuffer,
        patchMaskBuf: ByteBuffer,
        occMaskBuf: ByteBuffer?,
        patchSize: Int,
        mats12: FloatArray,
        skinMatch: Float,
        relight: Float,
        sharpness: Float,
        feather: Float,
        occlusion: Float,
        poreTransfer: Float,
        antiMosaic: Float,
        maskExpand: Float,
        fastMode: Boolean,
        cacheSlot: Int
    ): FloatArray

    external fun nativeReuseCachedNeuralBlend(
        dstBmp: Bitmap,
        outBmp: Bitmap,
        mats12: FloatArray,
        skinMatch: Float,
        relight: Float,
        sharpness: Float,
        feather: Float,
        occlusion: Float,
        poreTransfer: Float,
        antiMosaic: Float,
        fastMode: Boolean,
        colorEma: Float,
        cacheSlot: Int
    ): FloatArray

    external fun nativeTrackKps5OpticalFlow(
        prevBmp: Bitmap,
        currBmp: Bitmap,
        prevKps5: FloatArray,
        outCurrKps5: FloatArray
    ): Float

    external fun nativeComputeFrameMetrics(
        bmp: Bitmap,
        prevHist16: FloatArray?,
        outHist16: FloatArray,
        outMetrics3: FloatArray
    ): Boolean

    external fun nativeApplyProGrade(
        bmp: Bitmap,
        params24: FloatArray,
        kps5: FloatArray?,
        faceRadius: Float,
        frameSeed: Int
    ): Boolean

    external fun nativeApplyBrushStroke(
        bmp: Bitmap,
        origBmp: Bitmap?,
        cxNorm: Float,
        cyNorm: Float,
        radiusPx: Float,
        mode: Int,
        strength: Float
    ): Boolean

    external fun nativePinBigCores(enable: Boolean): Boolean

    external fun nativeBlendRestoredPatch(
        baseAndOutBmp: Bitmap,
        restoredRgbNchwBuf: ByteBuffer,
        patchSize: Int,
        mats12: FloatArray,
        blendWeight: Float
    ): Boolean

    external fun nativeComputeTemplateMats(
        kps5: FloatArray,
        outSize: Int,
        templateType: Int,
        outMats12: FloatArray
    ): Boolean

    external fun nativeYuv420ToBitmap(
        yBuf: ByteBuffer,
        uBuf: ByteBuffer,
        vBuf: ByteBuffer,
        yRowStride: Int,
        uvRowStride: Int,
        uvPixelStride: Int,
        srcW: Int,
        srcH: Int,
        rotationDegrees: Int,
        outBmp: Bitmap
    ): Boolean

    external fun nativeBlurBystanderFaces(
        bmp: Bitmap,
        boxesXyxy: FloatArray,
        count: Int
    ): Boolean
}
