package com.neroturbo.swap.v2

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.neroturbo.swap.engine.NeuralFaceEngine
import java.io.File
import java.util.concurrent.Executors

/** A finished video remains private and temporary until explicitly saved. */
internal class V2PrivateVideo(val file: File, val sourceVersion: Long, val frames: Int, val swapped: Int,
                              val timingsMs: Map<String, Long>, val trackingLost: Boolean,
                              val partial: Boolean, val outputDurationUs: Long,
                              val width: Int, val height: Int, val audioSamples: Int,
                              val detectorCounts: Map<String, Long>, val testClip: Boolean) : AutoCloseable {
    override fun close() { file.delete() }
}

internal class V2StopRequest {
    private val requested = java.util.concurrent.atomic.AtomicBoolean(false)
    fun request() { requested.set(true) }
    fun isRequested(): Boolean = requested.get()
}

private class V2StopAtFrame : Exception()

internal object V2VideoJob {
    private const val PREFIX = "v2-render-"
    /** Call only when no V2 video job/output is active; files are app-private cache. */
    fun cleanupOldFiles(context: Context) {
        context.cacheDir.listFiles()?.filter { it.isFile && it.name.startsWith(PREFIX) && it.name.endsWith(".mp4") }?.forEach { it.delete() }
    }

    /** One dedicated thread keeps EGL context creation/draw/destruction on the same thread. */
    suspend fun render(context: Context, uri: Uri, selections: V2SelectionStore, lockFirstFace: Boolean, fastDetector: Boolean, smallDetectorInput: Boolean, modelThreads: Int, preserveMaskGaps: Boolean, preserveTargetMouth: Boolean,
                       stop: V2StopRequest, preview: V2LivePreview?,
                       researchProtectionPath: String? = null,
                       wideTargetMouth: Boolean = false,
                       lockSeedWidthUnits: FloatArray? = null,
                       lockSeedEmbedding: FloatArray? = null,
                       lockSeedEmbeddings: List<FloatArray>? = null,
                       releaseVideoPreparation: Boolean = false,
                       smoothLandmarks: Boolean = false,
                       recoverPartialLandmarks: Boolean = false,
                       allowReacquire: Boolean = false,
                       testClipDurationUs: Long? = null,
                       // Trim window, microseconds, measured on the container timeline.
                       // trimStartUs skips frames before the in-point; the clip limit is then
                       // relative to the first frame kept, which is what V2TestClipLimit
                       // already does (it anchors on the first decoded timestamp it sees).
                       trimStartUs: Long = 0L,
                       trimDurationUs: Long? = null,
                       cropTop: Float = 0f, cropBottom: Float = 0f, cropLeft: Float = 0f, cropRight: Float = 0f,
                       eyeGuard: Boolean = false,
                       performance: V2PerformanceSampler? = null,
                       onStage: (V2VideoStage) -> Unit = {},
                       onProgress: (Int, Int, Double?, Boolean, Map<String, Long>, Map<String, Long>) -> Unit): V2PrivateVideo {
        val jobStart = System.nanoTime()
        withContext(Dispatchers.IO) { performance?.sample(force = true) }
        onStage(V2VideoStage.SETUP)
        val paths = V2ModelManager.verifiedPaths(context)
        var setupNs = 0L; var decodeOtherNs = 0L; var detectNs = 0L; var processNs = 0L; var encodeNs = 0L; var finishNs = 0L
        val decodeTimings = V2DecodeTimings()
        var file: File? = null
        val dispatcher = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "V2-VideoEncoder") }.asCoroutineDispatcher()
        try {
            var frameCount = 0; var swappedCount = 0; var version = -1L
            var ambiguousSkips = 0L
            var partial = false; var reachedTestLimit = false; var outputDurationUs = 0L; var outputWidth = 0; var outputHeight = 0; var audioSamples = 0
            var detectorStageTimings: Map<String, Long> = emptyMap()
            var detectorCounts: Map<String, Long> = emptyMap()
            var trackerRejects = 0L; var lostSkips = 0L
            var alignmentMs = 0.0; var inferenceMs = 0.0; var compositeMs = 0.0
            var protectionPrepareMs = 0.0; var protectionInferenceMs = 0.0; var protectionPostMs = 0.0
            fun protectionTimings(): Map<String, Long> = if (researchProtectionPath == null) emptyMap() else mapOf(
                "protectionPrepare" to protectionPrepareMs.toLong(), "protectionInference" to protectionInferenceMs.toLong(),
                "protectionPost" to protectionPostMs.toLong())
            var compositeRgbNs = 0L; var compositeMaskNs = 0L; var compositeCopyNs = 0L; var compositeWarpNs = 0L
            // ArcFace only runs once the engine has a context. The Video picker sets it, but a V2 render
            // must not depend on what ran before it, or every embedding is null and nothing is swapped.
            if (lockFirstFace && (lockSeedEmbeddings != null || lockSeedEmbedding != null)) {
                withContext(Dispatchers.IO) { NeuralFaceEngine.init(context) }
            }
            // A picked face (lockSeedWidthUnits) replaces the largest-face rule and always allows reacquire.
            val tracker = if (lockFirstFace) V2FaceTracker(
                maxMissing = if (allowReacquire || lockSeedWidthUnits != null) 30 else 8,
                allowReacquire = allowReacquire || lockSeedWidthUnits != null,
                seedWidthUnits = lockSeedWidthUnits,
                seedEmbedding = lockSeedEmbedding,
                seedEmbeddings = lockSeedEmbeddings) else null
            // Identity-lock numbers for the render report: whether ArcFace produced embeddings, and the
            // closest any locked face came to matching. Empty when the lock is off or geometry-only.
            fun identityStats(): Map<String, Long> {
                val t = tracker?.takeIf { it.hasIdentity } ?: return emptyMap()
                return mapOf(
                    "identityNoEmbeddingFrames" to t.noEmbeddingFrames,
                    "identityMisses" to t.identityMisses,
                    "identityBestSimPct" to (t.bestIdentitySimilarity * 100).toLong())
            }
            // Geometry guards are not identity verification; reset on missing frames.
            val smoother = if (smoothLandmarks) V2LandmarkSmoother() else null
            withContext(dispatcher) {
                var processor: V2VideoFrames? = null
                var detector: V2VideoDetector? = null
                var encoder: V2VideoEncoder? = null
                var renderFailure: Throwable? = null
                try {
                    val temp = File.createTempFile(PREFIX, ".mp4", context.cacheDir)
                    file = temp
                    selections.withStreamingVideoSources { capturedVersion, count, loader ->
                        version = capturedVersion
                        currentCoroutineContext().ensureActive()
                        processor = V2VideoFrames.openStreaming(
                            V2LocalPipelineFactory(paths[0], paths[1], paths[2], modelThreads, preserveMaskGaps, preserveTargetMouth, researchProtectionPath, wideTargetMouth, releaseVideoPreparation, cropTop, cropBottom, cropLeft, cropRight, eyeGuard, context),
                            count, loader, version, selections::isCurrent)
                    }
                    detector = V2VideoDetector(fastDetector, smallDetectorInput, recoverPartialLandmarks && !lockFirstFace)
                    performance?.sample(force = true)
                    setupNs = System.nanoTime() - jobStart
                    var info: V2VideoInfo? = null
                    var callbacksNs = 0L
                    val clipLimit = V2TestClipLimit(trimDurationUs ?: testClipDurationUs)
                    // Frames before the in-point are decoded (there is no seek back into a
                    // sequential MediaExtractor stream here) but not processed, so trimming
                    // costs decode time only, never swap time.
                    val skipBeforeUs = trimStartUs.coerceAtLeast(0L)
                    val decodeStart = System.nanoTime()
                    onStage(V2VideoStage.DECODE)
                    try {
                    V2VideoDecoder.decode(context, uri, { info = it }, decodeTimings) { decoded ->
                        val callbackStart = System.nanoTime()
                        currentCoroutineContext().ensureActive()
                        if (skipBeforeUs > 0L && decoded.ptsUs < skipBeforeUs) {
                            return@decode
                        }
                        if (clipLimit.shouldStopBefore(decoded.ptsUs, frameCount)) {
                            reachedTestLimit = true
                            throw V2StopAtFrame()
                        }
                        if (encoder == null) {
                            onStage(V2VideoStage.ENCODE)
                            val started = System.nanoTime()
                            encoder = V2VideoEncoder(context, uri, temp, decoded.width, decoded.height)
                            outputWidth = decoded.width; outputHeight = decoded.height
                            encodeNs += System.nanoTime() - started
                        }
                        onStage(V2VideoStage.DETECT)
                        val detectStart = System.nanoTime()
                        // With opt-in geometric reacquisition keep detecting after loss.
                        val wasLost = tracker?.isLost == true && !tracker.allowReacquire
                        val ambiguousBefore = tracker?.ambiguousFrames ?: 0L
                        val candidates = if (tracker != null && !wasLost) checkNotNull(detector).detectCandidates(decoded) else null
                        val points = if (tracker != null) candidates?.let { tracker.select(it, decoded.width.toFloat(),
                    if (tracker.hasIdentity) checkNotNull(detector).identityEmbeddings(it) else null)?.points } else checkNotNull(detector).detect(decoded)
                        if (wasLost) lostSkips++
                        if (tracker != null && candidates != null && candidates.isNotEmpty() && points == null) {
                            trackerRejects++
                            // Ambiguous reads are tracked separately: a face was present but
                            // the tracker could not choose, which is a different problem from
                            // the face leaving the frame.
                            if (tracker.ambiguousFrames > ambiguousBefore) ambiguousSkips++
                        }
                        detectNs += System.nanoTime() - detectStart
                        var smoothed: FloatArray? = null
                        try {
                            currentCoroutineContext().ensureActive()
                            if (points == null) smoother?.reset()
                            else if (smoother != null) smoothed = smoother.filter(points, decoded.ptsUs)
                            onStage(V2VideoStage.PROCESS)
                            val processStart = System.nanoTime()
                            // The decoder owns these pixels until this callback ends; unchanged
                            // frames can be consumed synchronously without a full-frame copy.
                            val frame = checkNotNull(processor).process(decoded.ptsUs, decoded.pixels, decoded.width, decoded.height,
                                smoothed ?: points, allowBorrowedPassthrough = true)
                            processNs += System.nanoTime() - processStart
                            try {
                                alignmentMs += frame.alignmentMs; inferenceMs += frame.inferenceMs; compositeMs += frame.compositeMs
                                protectionPrepareMs += frame.protectionPrepareMs; protectionInferenceMs += frame.protectionInferenceMs
                                protectionPostMs += frame.protectionPostMs
                                compositeRgbNs += frame.compositeRgbNs; compositeMaskNs += frame.compositeMaskNs
                                compositeCopyNs += frame.compositeCopyNs; compositeWarpNs += frame.compositeWarpNs
                                onStage(V2VideoStage.ENCODE)
                                val encodeStart = System.nanoTime()
                                checkNotNull(encoder).write(frame)
                                currentCoroutineContext().ensureActive()
                                encodeNs += System.nanoTime() - encodeStart
                                frameCount++
                                if (frame.swapped) swappedCount++
                                // Preview failure must not alter or abort the actual encoded output.
                                onStage(V2VideoStage.PROGRESS)
                                try { preview?.offer(decoded, frame, frameCount) } catch (_: Exception) { preview?.recordFailure() }
                            } finally { frame.close() }
                        } finally {
                            smoothed?.fill(0f)
                            if (candidates != null) candidates.forEach { it.points.fill(0f) } else points?.fill(0f)
                        }
                        performance?.sample()
                        val duration = info?.durationUs ?: 0L
                        val progress = if (duration > 0) (decoded.ptsUs.toDouble() / duration).coerceIn(0.0, 0.99) else null
                        onProgress(frameCount, swappedCount, progress, tracker?.isLost == true,
                            mapOf("setup" to setupNs / 1_000_000L, "detect" to detectNs / 1_000_000L,
                                "process" to processNs / 1_000_000L, "encode" to encodeNs / 1_000_000L,
                                "alignment" to alignmentMs.toLong(), "inference" to inferenceMs.toLong(),
                                "composite" to compositeMs.toLong(), "yuvConversion" to decodeTimings.yuvConversionNs / 1_000_000L,
                                "blendRgb" to compositeRgbNs / 1_000_000L, "blendMask" to compositeMaskNs / 1_000_000L,
                                "blendCopy" to compositeCopyNs / 1_000_000L, "blendWarp" to compositeWarpNs / 1_000_000L) + checkNotNull(detector).timingMs() + protectionTimings(),
                            checkNotNull(detector).outcomeCounts() + identityStats() + mapOf("trackerReject" to trackerRejects, "lockLostSkip" to lostSkips,
                                "ambiguousSkip" to ambiguousSkips,
                                "framesWithFace" to frameCount.toLong(), "framesSwapped" to swappedCount.toLong()))
                        callbacksNs += System.nanoTime() - callbackStart
                        // Controlled stop is deliberately not coroutine cancellation: the encoder
                        // must drain and the muxer must finalize before the partial file is usable.
                        if (stop.isRequested() && frameCount >= 2) throw V2StopAtFrame()
                        onStage(V2VideoStage.DECODE)
                    }
                    } catch (_: V2StopAtFrame) { partial = true }
                    decodeOtherNs = (System.nanoTime() - decodeStart - callbacksNs).coerceAtLeast(0L)
                    onStage(V2VideoStage.FINISH)
                    val finishStart = System.nanoTime()
                    checkNotNull(encoder).finish()
                    performance?.sample(force = true)
                    outputDurationUs = checkNotNull(encoder).outputDurationUs
                    audioSamples = checkNotNull(encoder).audioSamplesWritten
                    detectorStageTimings = checkNotNull(detector).timingMs()
                    detectorCounts = checkNotNull(detector).outcomeCounts() + identityStats() + mapOf("trackerReject" to trackerRejects, "lockLostSkip" to lostSkips,
                                "ambiguousSkip" to ambiguousSkips,
                                "framesWithFace" to frameCount.toLong(), "framesSwapped" to swappedCount.toLong())
                    finishNs = System.nanoTime() - finishStart
                    currentCoroutineContext().ensureActive()
                    check(selections.isCurrent(version)) { "V2 source changed" }
                } catch (t: Throwable) {
                    renderFailure = t
                    throw t
                } finally {
                    smoother?.reset()
                    withContext(NonCancellable) {
                        V2ResourceCleanup.closeAll(renderFailure,
                            { processor?.close() }, { detector?.close() }, { encoder?.close() })
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            val timings = mapOf("setup" to setupNs / 1_000_000L, "decodeOther" to decodeOtherNs / 1_000_000L,
                "detect" to detectNs / 1_000_000L, "process" to processNs / 1_000_000L,
                "encode" to encodeNs / 1_000_000L, "finish" to finishNs / 1_000_000L,
                "alignment" to alignmentMs.toLong(), "inference" to inferenceMs.toLong(), "composite" to compositeMs.toLong(),
                "blendRgb" to compositeRgbNs / 1_000_000L, "blendMask" to compositeMaskNs / 1_000_000L,
                "blendCopy" to compositeCopyNs / 1_000_000L, "blendWarp" to compositeWarpNs / 1_000_000L,
                "yuvConversion" to decodeTimings.yuvConversionNs / 1_000_000L,
                "codecWait" to decodeTimings.codecWaitNs / 1_000_000L,
                "frameClear" to decodeTimings.frameClearNs / 1_000_000L) + detectorStageTimings + protectionTimings()
            val completed = V2PrivateVideo(checkNotNull(file), version, frameCount, swappedCount, timings,
                tracker?.isLost == true, partial, outputDurationUs, outputWidth, outputHeight, audioSamples, detectorCounts, reachedTestLimit)
            file = null
            return completed
        } finally {
            try { dispatcher.close() } finally { file?.delete() }
        }
    }
}
