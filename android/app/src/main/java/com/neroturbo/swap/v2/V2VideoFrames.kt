package com.neroturbo.swap.v2

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Frame-processing core only: no video picker, decoding, encoding, muxing or persistence.
 * Caller supplies upright opaque ARGB frames and five detected landmarks in frame coordinates.
 * One pipeline/source identity is prepared per video. A missing face normally copies
 * the original; a synchronous decoder callback can explicitly borrow it instead.
 * Caller owns input and must close returned frames; cancellation invalidates the processor.
 */
internal class V2VideoFrame(val ptsUs: Long, val pixels: IntArray, val width: Int, val height: Int,
                            val swapped: Boolean, val alignmentMs: Double = 0.0, val inferenceMs: Double = 0.0,
                            val compositeMs: Double = 0.0, val compositeRgbNs: Long = 0,
                            val compositeMaskNs: Long = 0, val compositeCopyNs: Long = 0,
                            val compositeWarpNs: Long = 0, val protectionPrepareMs: Double = 0.0,
                            val protectionInferenceMs: Double = 0.0, val protectionPostMs: Double = 0.0,
                            private val ownsPixels: Boolean = true) : AutoCloseable {
    override fun close() { if (ownsPixels) pixels.fill(0) }
}

internal class V2VideoFrames private constructor(
    private val pipeline: V2Pipeline,
    private val sourceVersion: Long,
    private val isSourceCurrent: (Long) -> Boolean
) {
    private val mutex = Mutex()
    private var closed = false
    private var lastPtsUs = -1L

    companion object {
        /** Aligned source tensors remain caller-owned and must be cleared after preparation. */
        suspend fun openAligned(factory: V2PipelineFactory, sources: List<FloatArray>, sourceVersion: Long,
                                isSourceCurrent: (Long) -> Boolean): V2VideoFrames {
            require(sources.isNotEmpty())
            var pipeline: V2Pipeline? = null
            try {
                withContext(Dispatchers.IO) {
                    currentCoroutineContext().ensureActive()
                    check(isSourceCurrent(sourceVersion)) { "Source changed" }
                    pipeline = factory.open()
                    checkNotNull(pipeline).prepareAligned(sources)
                    currentCoroutineContext().ensureActive()
                    check(isSourceCurrent(sourceVersion)) { "Source changed" }
                    checkNotNull(pipeline).finishPreparationForVideo()
                    currentCoroutineContext().ensureActive()
                    check(isSourceCurrent(sourceVersion)) { "Source changed" }
                }
                currentCoroutineContext().ensureActive()
                val frames = V2VideoFrames(checkNotNull(pipeline), sourceVersion, isSourceCurrent)
                pipeline = null
                return frames
            } finally { pipeline?.close() }
        }

        /** The pipeline consumes and clears each loader-owned tensor before requesting the next. */
        suspend fun openStreaming(factory: V2PipelineFactory, count: Int, loader: (Int) -> FloatArray,
                                  sourceVersion: Long, isSourceCurrent: (Long) -> Boolean): V2VideoFrames {
            require(count > 0)
            var pipeline: V2Pipeline? = null
            try {
                withContext(Dispatchers.IO) {
                    currentCoroutineContext().ensureActive()
                    check(isSourceCurrent(sourceVersion)) { "Source changed" }
                    pipeline = factory.open()
                    checkNotNull(pipeline).prepareStreaming(count, loader)
                    currentCoroutineContext().ensureActive()
                    check(isSourceCurrent(sourceVersion)) { "Source changed" }
                    checkNotNull(pipeline).finishPreparationForVideo()
                    currentCoroutineContext().ensureActive()
                    check(isSourceCurrent(sourceVersion)) { "Source changed" }
                }
                currentCoroutineContext().ensureActive()
                val frames = V2VideoFrames(checkNotNull(pipeline), sourceVersion, isSourceCurrent)
                pipeline = null
                return frames
            } finally { pipeline?.close() }
        }

        /** Sources remain caller-owned. Any failure closes the partially prepared pipeline. */
        suspend fun open(factory: V2PipelineFactory, source: V2OwnedImage, sourceVersion: Long,
                         isSourceCurrent: (Long) -> Boolean): V2VideoFrames =
            open(factory, listOf(source), sourceVersion, isSourceCurrent)

        suspend fun open(factory: V2PipelineFactory, sources: List<V2OwnedImage>, sourceVersion: Long,
                         isSourceCurrent: (Long) -> Boolean): V2VideoFrames {
            require(sources.isNotEmpty() && sources.size <= 12) // mirrors V2SelectionStore
            var pipeline: V2Pipeline? = null
            try {
                withContext(Dispatchers.IO) {
                    currentCoroutineContext().ensureActive()
                    check(isSourceCurrent(sourceVersion)) { "Source changed" }
                    pipeline = factory.open()
                    checkNotNull(pipeline).prepareMany(sources)
                    currentCoroutineContext().ensureActive()
                    check(isSourceCurrent(sourceVersion)) { "Source changed" }
                    checkNotNull(pipeline).finishPreparationForVideo()
                    currentCoroutineContext().ensureActive()
                    check(isSourceCurrent(sourceVersion)) { "Source changed" }
                }
                currentCoroutineContext().ensureActive()
                val frames = V2VideoFrames(checkNotNull(pipeline), sourceVersion, isSourceCurrent)
                pipeline = null
                return frames
            } finally { pipeline?.close() }
        }
    }

    /**
     * Counts the pixels the composite actually changed.
     *
     * Deliberately a plain comparison rather than a flag from the pipeline: the pipeline does not
     * know what the encoder writes, and the bug this replaces was precisely a flag that reported
     * intent instead of effect.
     */
    private fun changedPixels(before: IntArray, after: IntArray): Int {
        if (before === after) return 0
        val n = minOf(before.size, after.size)
        var changed = 0
        for (i in 0 until n) if (before[i] != after[i]) changed++
        return changed
    }

    /**
     * Points may be null only when no face was detected. Normally returns owned
     * pixels. The video decoder callback may opt into borrowing its input for an
     * unchanged frame only; it must consume/close the output before that callback
     * ends and must not mutate or retain it. The decoder clears the input afterward.
     */
    suspend fun process(ptsUs: Long, pixels: IntArray, width: Int, height: Int, points: FloatArray?,
                        allowBorrowedPassthrough: Boolean = false): V2VideoFrame = mutex.withLock {
        var output: V2VideoFrame? = null
        try {
            withContext(Dispatchers.IO) {
                check(!closed) { "Video processor closed" }
                currentCoroutineContext().ensureActive()
                check(isSourceCurrent(sourceVersion)) { "Source changed" }
                require(ptsUs >= 0 && ptsUs > lastPtsUs) { "Video timestamps must increase" }
                require(width > 0 && height > 0 && width.toLong() * height == pixels.size.toLong() && pixels.size <= 12_000_000) { "Invalid or oversized frame" }
                require(pixels.all { (it ushr 24) == 255 }) { "Frame must be opaque" }
                // "Swapped" used to mean "a face was detected", so a render could report 432
                // swapped frames while the encoder wrote the target video untouched: the count
                // proved detection, never that a single pixel had changed. It now means the
                // composite actually altered this frame.
                val swapped = points != null
                if (points != null) {
                    require(points.size == 10 && points.all { it.isFinite() } && points.indices.all {
                        points[it] >= 0 && points[it] < if (it % 2 == 0) width else height
                    }) { "Invalid landmarks" }
                    V2Alignment.affine(points)
                }
                val raw = if (points == null) null else pipeline.render(V2OwnedImage(pixels, width, height, points))
                val rendered = raw?.pixels ?: if (allowBorrowedPassthrough) pixels else pixels.copyOf()
                val changed = points != null && changedPixels(pixels, rendered) > 0
                output = V2VideoFrame(ptsUs, rendered, width, height, changed,
                    raw?.alignmentMs ?: 0.0, raw?.inferenceMs ?: 0.0, raw?.compositeMs ?: 0.0,
                    raw?.compositeRgbNs ?: 0, raw?.compositeMaskNs ?: 0, raw?.compositeCopyNs ?: 0, raw?.compositeWarpNs ?: 0,
                    raw?.protectionPrepareMs ?: 0.0, raw?.protectionInferenceMs ?: 0.0, raw?.protectionPostMs ?: 0.0,
                    ownsPixels = rendered !== pixels)
                check(rendered !== pixels || (points == null && allowBorrowedPassthrough)) { "Pipeline must return owned pixels" }
                check(rendered.size == pixels.size && rendered.all { (it ushr 24) == 255 }) { "Invalid output frame" }
                currentCoroutineContext().ensureActive()
                check(isSourceCurrent(sourceVersion)) { "Source changed" }
                lastPtsUs = ptsUs
            }
            currentCoroutineContext().ensureActive()
            val completed = checkNotNull(output)
            output = null
            completed
        } catch (t: Throwable) {
            // Avoid clearing caller input if a broken pipeline aliased it. Attempt
            // both cleanup steps even after cancellation or a cleanup failure.
            val shouldClosePipeline = !closed
            closed = true
            withContext(NonCancellable) {
                V2ResourceCleanup.closeAll(t,
                    { output?.let { if (it.pixels !== pixels) it.close() } },
                    { if (shouldClosePipeline) pipeline.close() })
            }
            throw t
        }
    }

    /** Called after decode/encode loop finishes; waits for any active frame. */
    suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        mutex.withLock { if (!closed) { closed = true; pipeline.close() } }
    }
}
