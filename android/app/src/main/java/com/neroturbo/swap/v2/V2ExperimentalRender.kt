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

internal class V2RenderFailure(val phase: String) : Exception()
internal class V2Rendered(val payload: Map<String, Any>, val fullResult: V2JobResult)

/** Isolated still-photo experiment. Installed models are verified before each render. */
internal object V2ExperimentalRender {
    /** [eyeGuard] keeps the target frame's brows and lashes; see V2EyeBandMask. */
    suspend fun run(context: Context, store: V2SelectionStore, threads: Int, eyeGuard: Boolean = false): V2Rendered {
        var output: V2JobResult? = null
        var preview: ByteArray? = null
        var phase = "model verification"
        try {
            val paths = V2ModelManager.verifiedPaths(context)
            phase = "photo loading or model inference"
            val started = System.nanoTime()
            val result = V2StillJob(store, V2LocalPipelineFactory(paths[0], paths[1], paths[2], threads, eyeGuard = eyeGuard)).run()
            output = result
            val elapsedMs = (System.nanoTime() - started) / 1_000_000.0
            phase = "preview creation"
            withContext(Dispatchers.IO) {
                val bitmap = Bitmap.createBitmap(result.pixels, result.width, result.height, Bitmap.Config.ARGB_8888)
                try {
                    val scale = minOf(1.0, 1600.0 / max(result.width, result.height))
                    val scaled = Bitmap.createScaledBitmap(bitmap, (result.width * scale).roundToInt().coerceAtLeast(1),
                        (result.height * scale).roundToInt().coerceAtLeast(1), true)
                    try {
                        preview = ByteArrayOutputStream().use { bytes ->
                            check(scaled.compress(Bitmap.CompressFormat.PNG, 100, bytes)) { "Preview failed" }
                            bytes.toByteArray()
                        }
                    } finally { if (scaled !== bitmap) scaled.recycle() }
                } finally { bitmap.recycle() }
            }
            currentCoroutineContext().ensureActive()
            check(store.isCurrent(result.version)) { "V2 selection changed before preview" }
            val response = mapOf("preview" to checkNotNull(preview), "width" to result.width, "height" to result.height,
                "elapsedMs" to elapsedMs, "identityMs" to result.identityMs, "predictorMs" to result.predictorMs,
                "alignmentMs" to result.alignmentMs, "inferenceMs" to result.inferenceMs, "compositeMs" to result.compositeMs)
            val rendered = V2Rendered(response, result)
            output = null // transfer ownership only after the response is ready
            preview = null
            return rendered
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            throw V2RenderFailure(phase) // never expose file paths, URI names or runtime internals
        } finally {
            preview?.fill(0)
            output?.close()
        }
    }
}
