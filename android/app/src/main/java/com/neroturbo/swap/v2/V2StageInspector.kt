package com.neroturbo.swap.v2

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** Explicit still-photo-only, memory-only stage inspection. Nothing is written to disk. */
internal object V2StageInspector {
    private const val N = V2Alignment.SIZE
    private fun encode(pixels: IntArray, width: Int, height: Int, maxSide: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        try {
            val scale = minOf(1.0, maxSide.toDouble() / max(width, height))
            val scaled = Bitmap.createScaledBitmap(bitmap, (width * scale).roundToInt().coerceAtLeast(1),
                (height * scale).roundToInt().coerceAtLeast(1), true)
            try {
                return ByteArrayOutputStream().use { out ->
                    check(scaled.compress(Bitmap.CompressFormat.PNG, 100, out))
                    out.toByteArray()
                }
            } finally { if (scaled !== bitmap) scaled.recycle() }
        } finally { bitmap.recycle() }
    }
    suspend fun inspect(context: Context, store: V2SelectionStore, threads: Int): Map<String, Any> = withContext(Dispatchers.IO) {
        val paths = V2ModelManager.verifiedPaths(context)
        val images = mutableMapOf<String, ByteArray>()
        var delivered = false
        try {
            currentCoroutineContext().ensureActive()
            store.captureForRender().use { snapshot ->
                require(snapshot.target.width.toLong() * snapshot.target.height <= 4_194_304) { "Diagnostic image too large" }
                check(store.isCurrent(snapshot.version)) { "Selection changed" }
                V2StillPipeline.open(paths[0], paths[1], paths[2], threads).use { pipeline ->
                    val sources = snapshot.sources
                    pipeline.prepareSourcesExperimental(sources.map { it.pixels }.toTypedArray(),
                        sources.map { it.width }.toIntArray(), sources.map { it.height }.toIntArray(),
                        sources.map { it.points }.toTypedArray())
                    currentCoroutineContext().ensureActive()
                    check(store.isCurrent(snapshot.version)) { "Selection changed" }
                    val target = snapshot.target
                    val result = pipeline.swapTargetWithDiagnostics(target.pixels, target.width, target.height, target.points, 0L) { frame ->
                        images["original"] = encode(frame.originalArgb, frame.width, frame.height, 512)
                        images["composite"] = encode(frame.compositeArgb, frame.width, frame.height, 512)
                        fun tensor(key: String, pixels: IntArray) {
                            try { images[key] = encode(pixels, N, N, N) } finally { pixels.fill(0) }
                        }
                        tensor("aligned", V2DiagnosticPixels.rgb(frame.alignedTargetRgb, N, N))
                        tensor("model", V2DiagnosticPixels.rgb(frame.modelImageRgb, N, N))
                        tensor("rawMask", V2DiagnosticPixels.mask(frame.rawMask, N, N))
                        tensor("alpha", V2DiagnosticPixels.mask(frame.processedAlpha, N, N))
                    }
                    result.pixelsArgb.fill(0)
                    currentCoroutineContext().ensureActive()
                    check(store.isCurrent(snapshot.version)) { "Selection changed" }
                }
            }
            val response = images.toMap()
            delivered = true
            response
        } finally { if (!delivered) images.values.forEach { it.fill(0) } }
    }
}
