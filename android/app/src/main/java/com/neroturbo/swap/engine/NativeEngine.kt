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
}
