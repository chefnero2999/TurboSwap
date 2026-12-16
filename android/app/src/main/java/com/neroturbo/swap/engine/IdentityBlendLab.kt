package com.neroturbo.swap.engine

import android.content.Context
import android.graphics.Bitmap
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Renders the same face at several identity-blend weights so the effect can be looked at.
 *
 * The blend machinery already exists inside runSwapPatch: below a weight of 0.99 it extracts
 * the target's embedding, converts it through the cross-model layer, and interpolates
 * src*w + tgt*(1-w) before inference. What did not exist was any way to see the result of
 * moving that slider, so the setting was a number with no visible meaning.
 *
 * The score is cosine similarity between the blended embedding and the source embedding,
 * computed at the same point the blend happens. It is reported only when an ArcFace session
 * can be opened; when it cannot, the weight is rendered without a score rather than inventing
 * one.
 */
internal object IdentityBlendLab {

    val STEPS = listOf(1.0f, 0.9f, 0.8f, 0.7f, 0.6f, 0.5f)

    data class Sample(
        val weight: Float,
        val score: Double?,       // null when no ArcFace session was available
        val swapMs: Double,
        val swapperId: String
    )

    /**
     * Renders one patch per weight from the same source and target.
     *
     * Runs sequentially on one worker on purpose: ONNX sessions are shared, and overlapping
     * calls would interleave session teardown with inference and corrupt the timings it is
     * reporting.
     */
    fun run(context: Context, src: Bitmap, tgt: Bitmap, kps5: FloatArray): List<Sample> {
        val exec = Executors.newSingleThreadExecutor()
        try {
            val out = mutableListOf<Sample>()
            for (w in STEPS) {
                val f: Future<Sample?> = exec.submit<Sample?> {
                    val patch = NeuralFaceEngine.runSwapPatch(
                        tgt, kps5, w, false, "auto", "auto"
                    )
                    if (patch == null) {
                        null
                    } else {
                        Sample(
                            weight = w,
                            score = NeuralFaceEngine.blendScore(w),
                            swapMs = patch.swapMs.toDouble(),
                            swapperId = patch.swapperId
                        )
                    }
                }
                f.get()?.let { out.add(it) }
            }
            return out
        } finally {
            exec.shutdown()
        }
    }
}
