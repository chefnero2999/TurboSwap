package com.neroturbo.swap.v2

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owned, ephemeral pixel data. Clearing reduces retention but is not secure erasure. */
internal class V2OwnedImage(val pixels: IntArray, val width: Int, val height: Int, val points: FloatArray) : AutoCloseable {
    override fun close() { pixels.fill(0); points.fill(0f) }
}
internal class V2InputSnapshot(val version: Long, val source: V2OwnedImage, val target: V2OwnedImage,
                               val additionalSources: List<V2OwnedImage> = emptyList()) : AutoCloseable {
    val sources: List<V2OwnedImage> get() = listOf(source) + additionalSources
    override fun close() { source.close(); additionalSources.forEach { it.close() }; target.close() }
}
internal interface V2InputProvider {
    fun captureForRender(): V2InputSnapshot
    fun isCurrent(version: Long): Boolean
}
internal class V2JobResult(val version: Long, val pixels: IntArray, val width: Int, val height: Int,
                           val identityMs: Double, val predictorMs: Double,
                           val alignmentMs: Double, val inferenceMs: Double, val compositeMs: Double) : AutoCloseable {
    override fun close() { pixels.fill(0) }
}
internal data class V2PrepTiming(val identityMs: Double, val predictorMs: Double)
internal data class V2RawFrame(val pixels: IntArray, val alignmentMs: Double, val inferenceMs: Double, val compositeMs: Double,
                               val compositeRgbNs: Long = 0, val compositeMaskNs: Long = 0,
                               val compositeCopyNs: Long = 0, val compositeWarpNs: Long = 0,
                               val protectionPrepareMs: Double = 0.0, val protectionInferenceMs: Double = 0.0,
                               val protectionPostMs: Double = 0.0)
internal interface V2Pipeline : AutoCloseable {
    fun prepare(image: V2OwnedImage): V2PrepTiming
    fun prepareMany(images: List<V2OwnedImage>): V2PrepTiming {
        require(images.size == 1) { "Multiple V2 sources are not supported by this pipeline" }
        return prepare(images.first())
    }
    fun prepareAligned(sources: List<FloatArray>): V2PrepTiming =
        throw UnsupportedOperationException("Aligned V2 source tensors are not supported by this pipeline")
    fun prepareStreaming(count: Int, loader: (Int) -> FloatArray): V2PrepTiming =
        throw UnsupportedOperationException("Streaming V2 sources are not supported by this pipeline")
    /** Optional one-way video preparation cleanup; standard pipelines may leave sessions open. */
    fun finishPreparationForVideo() = Unit
    fun render(image: V2OwnedImage): V2RawFrame
}
internal fun interface V2PipelineFactory { fun open(): V2Pipeline }

/** Explicit model paths only; no downloads, cache, UI route or built-in weights. */
internal class V2LocalPipelineFactory(private val identity: String, private val predictor: String,
                                      private val swap: String, private val threads: Int, private val preserveMaskGaps: Boolean = false,
                                      private val preserveTargetMouth: Boolean = false,
                                      private val researchProtectionPath: String? = null,
                                      private val wideTargetMouth: Boolean = false,
                                      private val releaseVideoPreparation: Boolean = false,
                                      private val cropTop: Float = 0f, private val cropBottom: Float = 0f,
                                      private val cropLeft: Float = 0f, private val cropRight: Float = 0f,
                                      private val eyeGuard: Boolean = false,
                                      private val ctx: android.content.Context? = null) : V2PipelineFactory {
    /** Frames dumped for this render. Bounded by V2BlendDump.MAX_FRAMES. */
    private var dumpFramesWritten = 0
    override fun open(): V2Pipeline {
        // The research adapter currently has no wide-mouth mode; don't silently misreport it.
        require(researchProtectionPath == null || !wideTargetMouth) { "Wide mouth and research protection cannot currently be combined" }
        // Explicit local path is for isolated research/instrumentation only. Product code
        // passes null; it does not discover, download or silently enable a model.
        val opened = if (researchProtectionPath == null)
            V2StillPipeline.open(identity, predictor, swap, threads, preserveMaskGaps, preserveTargetMouth, wideTargetMouth)
        else V2StillPipeline.openWithProtection(identity, predictor, swap, researchProtectionPath, threads, preserveMaskGaps, preserveTargetMouth)
        // Geometry only, so it is applied once per job instead of once per frame.
        // Eye guard first, then the crop: both are multiplies, so the order cannot change the
        // result, and applying the guard first keeps its own geometry in un-cropped space.
        val guarded = if (eyeGuard) opened.withEyeGuard(true) else opened
        val pipeline = if (cropTop == 0f && cropBottom == 0f && cropLeft == 0f && cropRight == 0f) guarded
        else guarded.withMaskCrop(cropTop, cropBottom, cropLeft, cropRight)
        return object : V2Pipeline {
            override fun prepare(image: V2OwnedImage): V2PrepTiming {
                val p = pipeline.prepareSource(image.pixels, image.width, image.height, image.points)
                return V2PrepTiming(p.identityMs, p.predictorMs)
            }
            override fun prepareMany(images: List<V2OwnedImage>): V2PrepTiming {
                if (images.size == 1) return prepare(images.first())
                val p = pipeline.prepareSourcesExperimental(images.map { it.pixels }.toTypedArray(),
                    images.map { it.width }.toIntArray(), images.map { it.height }.toIntArray(),
                    images.map { it.points }.toTypedArray())
                return V2PrepTiming(p.identityMs, p.predictorMs)
            }
            override fun prepareAligned(sources: List<FloatArray>): V2PrepTiming {
                val p = pipeline.prepareAlignedSources(sources.toTypedArray())
                return V2PrepTiming(p.identityMs, p.predictorMs)
            }
            override fun prepareStreaming(count: Int, loader: (Int) -> FloatArray): V2PrepTiming {
                val p = pipeline.prepareStreamingSources(count) { index -> loader(index) }
                return V2PrepTiming(p.identityMs, p.predictorMs)
            }
            override fun finishPreparationForVideo() {
                if (releaseVideoPreparation) pipeline.releasePreparationSessions()
            }
            override fun render(image: V2OwnedImage): V2RawFrame {
                // Build 115: blend-dump hook.
                //
                // V2FrameDiagnostics and the pipeline's listener have existed for a long time and
                // no caller had ever passed one, so every "the source shows through" report over
                // thirty builds was diagnosed by guessing. With
                // AppSettings.v2BlendDumpEnabled on, the first two frames of a render also write
                // mask_hot / alpha_hot / masked_source / target / composite / side_by_side PNGs.
                // Off by default: this writes files and has no place on a normal render path.
                val dumpRoot = ctx?.let { c ->
                    if (com.neroturbo.swap.engine.AppSettings.v2BlendDumpEnabled(c)) {
                        java.io.File(c.filesDir, "blend_dump").also { if (!it.exists()) it.mkdirs() }
                    } else null
                }
                val r = if (dumpRoot == null) {
                    pipeline.swapTarget(image.pixels, image.width, image.height, image.points)
                } else {
                    pipeline.swapTargetWithDiagnostics(image.pixels, image.width, image.height, image.points,
                        System.currentTimeMillis() * 1000L) { frame ->
                        // Write at most two frames, on a throwaway thread, and never let a failed
                        // dump break the render.
                        if (dumpFramesWritten < V2BlendDump.MAX_FRAMES) {
                            val index = dumpFramesWritten++
                            try {
                                V2BlendDump.write(frame, dumpRoot, index)
                            } catch (_: Throwable) { /* diagnostics must never fail a render */ }
                        }
                    }
                }
                return V2RawFrame(r.pixelsArgb, r.alignmentMs, r.inferenceMs, r.compositeMs,
                    r.compositeRgbNs, r.compositeMaskNs, r.compositeCopyNs, r.compositeWarpNs,
                    r.protectionPrepareMs, r.protectionInferenceMs, r.protectionPostMs)
            }
            override fun close() { pipeline.close() }
        }
    }
}

/**
 * In-memory V2 still job. The caller rechecks the selection version before
 * publishing. Blocking ONNX operations cannot be interrupted mid-call:
 * cancellation is checked between stages.
 */
internal class V2StillJob(private val inputs: V2InputProvider, private val factory: V2PipelineFactory) {
    private val mutex = Mutex()
    suspend fun run(): V2JobResult = mutex.withLock {
        var output: V2JobResult? = null
        try {
            withContext(Dispatchers.IO) {
                inputs.captureForRender().use { snapshot ->
                    currentCoroutineContext().ensureActive()
                    factory.open().use { pipeline ->
                        currentCoroutineContext().ensureActive()
                        val preparation = pipeline.prepareMany(snapshot.sources)
                        currentCoroutineContext().ensureActive()
                        check(inputs.isCurrent(snapshot.version)) { "V2 selection changed during preparation" }
                        val frame = pipeline.render(snapshot.target)
                        // Take ownership before validating so every failure clears the frame.
                        output = V2JobResult(snapshot.version, frame.pixels, snapshot.target.width, snapshot.target.height,
                            preparation.identityMs, preparation.predictorMs, frame.alignmentMs, frame.inferenceMs, frame.compositeMs)
                        val width = snapshot.target.width
                        val height = snapshot.target.height
                        check(width > 0 && height > 0 && width.toLong() * height.toLong() == frame.pixels.size.toLong()) {
                            "Invalid V2 output dimensions"
                        }
                        check(frame.pixels.all { (it ushr 24) == 255 }) { "Invalid V2 output alpha" }
                        check(listOf(preparation.identityMs, preparation.predictorMs, frame.alignmentMs,
                            frame.inferenceMs, frame.compositeMs).all { it.isFinite() && it >= 0.0 }) {
                            "Invalid V2 stage timing"
                        }
                        currentCoroutineContext().ensureActive()
                        check(inputs.isCurrent(snapshot.version)) { "V2 selection changed during rendering" }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            val result = checkNotNull(output)
            check(inputs.isCurrent(result.version)) { "V2 selection changed before completion" }
            result
        } catch (t: Throwable) {
            output?.close()
            throw t
        }
    }
}
