package com.neroturbo.swap.v2

import android.graphics.Bitmap
import android.graphics.PointF
import com.google.mlkit.vision.face.Face
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.neroturbo.swap.engine.NeuralFaceEngine
import com.neroturbo.swap.engine.ProfileLandmarkCompletion

/** V2-only sequential per-frame detector. Null means no complete five-point face was found.
 * Bitmap ownership is internal; callers must not run detect methods concurrently. */
internal class V2VideoDetector(fastMode: Boolean = false, private val smallInput: Boolean = false,
                               recoverPartial: Boolean = false) : AutoCloseable {
    private var bitmapNs = 0L
    private var mlWaitNs = 0L
    private var extractionNs = 0L
    private val counts = V2DetectorCounts()
    private val recovery = if (recoverPartial) V2PartialLandmarkRecovery() else null
    /** Seed for ProfileLandmarkCompletion: the most recent fully-observed single face. */
    private var lastCompletePoints: FloatArray? = null
    private var lastCompleteBox: ProfileLandmarkCompletion.Box? = null
    private var lastCompleteUs = -1L
    private var profileFillStreak = 0
    private var rightEyeFirst: Boolean? = null
    private var rightMouthFirst: Boolean? = null
    private fun resetRecovery() {
        recovery?.reset(); rightEyeFirst = null; rightMouthFirst = null
        // A reset means the pose reference is gone, not merely stale.
        lastCompletePoints = null; lastCompleteBox = null; lastCompleteUs = -1L; profileFillStreak = 0
    }
    private fun frameBox(face: Face, frame: V2DecodedFrame, bitmap: Bitmap): V2PartialLandmarkRecovery.Box {
        val b = face.boundingBox
        return V2PartialLandmarkRecovery.Box(
            V2DetectorScale.x(b.left.toFloat(), frame.width, bitmap.width),
            V2DetectorScale.y(b.top.toFloat(), frame.height, bitmap.height),
            V2DetectorScale.x(b.right.toFloat(), frame.width, bitmap.width),
            V2DetectorScale.y(b.bottom.toFloat(), frame.height, bitmap.height))
    }

    /** Same rectangle in the shared completion module's coordinates. */
    private fun sharedBox(box: V2PartialLandmarkRecovery.Box): ProfileLandmarkCompletion.Box =
        ProfileLandmarkCompletion.Box(box.left, box.top, box.right, box.bottom)
    private fun partialPoints(e1: PointF?, e2: PointF?, nose: PointF?, m1: PointF?, m2: PointF?,
                              frame: V2DecodedFrame, bitmap: Bitmap): FloatArray? {
        val eyeFirst = rightEyeFirst ?: return null
        val mouthFirst = rightMouthFirst ?: return null
        val out = FloatArray(10) { Float.NaN }
        fun place(index: Int, p: PointF?) {
            if (p != null) {
                out[index * 2] = V2DetectorScale.x(p.x, frame.width, bitmap.width)
                out[index * 2 + 1] = V2DetectorScale.y(p.y, frame.height, bitmap.height)
            }
        }
        // The cached mapping comes from the most recent complete, single-face detection.
        // Both observed members are sorted as in the normal complete landmark path.
        if (e1 != null && e2 != null) { place(0, if (e1.x <= e2.x) e1 else e2); place(1, if (e1.x <= e2.x) e2 else e1) }
        else { place(if (eyeFirst) 0 else 1, e1); place(if (eyeFirst) 1 else 0, e2) }
        place(2, nose)
        if (m1 != null && m2 != null) { place(3, if (m1.x <= m2.x) m1 else m2); place(4, if (m1.x <= m2.x) m2 else m1) }
        else { place(if (mouthFirst) 3 else 4, m1); place(if (mouthFirst) 4 else 3, m2) }
        return out
    }
    fun outcomeCounts(): Map<String, Long> = counts.snapshot()
    private fun noPoints(outcome: V2DetectorCounts.Outcome): FloatArray? { counts.record(outcome); return null }
    fun timingMs(): Map<String, Long> = mapOf("detectBitmap" to bitmapNs / 1_000_000L,
        "detectMlWait" to mlWaitNs / 1_000_000L, "detectExtraction" to extractionNs / 1_000_000L)
    private val detector = FaceDetection.getClient(FaceDetectorOptions.Builder()
        .setPerformanceMode(if (fastMode) FaceDetectorOptions.PERFORMANCE_MODE_FAST else FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
        .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
        .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
        // Let ML Kit keep its own frame-to-frame track. Without this every video frame pays a
        // full detection pass; with it, consecutive frames of the same face are far cheaper and
        // more stable. V2FaceTracker still does its own geometry lock on top, which is about
        // deciding *which* face, not about where it is.
        .enableTracking()
        .build())

    private var reusableBitmap: Bitmap? = null
    private fun detectorBitmap(frame: V2DecodedFrame): Bitmap {
        var original = reusableBitmap
        if (original == null || original.isRecycled || original.width != frame.width || original.height != frame.height) {
            original?.recycle()
            original = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
            reusableBitmap = original
        }
        original.setPixels(frame.pixels, 0, frame.width, 0, 0, frame.width, frame.height)
        val (width, height) = V2DetectorScale.size(frame.width, frame.height, smallInput)
        if (width == frame.width && height == frame.height) return original
        return Bitmap.createScaledBitmap(original, width, height, true)
    }
    /**
     * ArcFace embedding of each candidate, taken from the full-resolution frame of the most recent
     * detectCandidates call. Candidate points are in that frame's pixel coordinates, and
     * reusableBitmap holds that frame at full size. Null = not embeddable.
     */
    fun identityEmbeddings(candidates: List<V2FaceCandidate>): List<FloatArray?> {
        val bmp = reusableBitmap?.takeIf { !it.isRecycled } ?: return candidates.map { null }
        return candidates.map { c -> NeuralFaceEngine.extractNormalizedEmbedding(bmp, c.points) }
    }

    private fun releaseFrameBitmap(bitmap: Bitmap) {
        if (bitmap !== reusableBitmap) bitmap.recycle()
    }

    suspend fun detect(frame: V2DecodedFrame): FloatArray? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val bitmapStart = System.nanoTime()
        val bitmap = detectorBitmap(frame)
        bitmapNs += System.nanoTime() - bitmapStart
        var extractionStart = 0L
        try {
            val mlStart = System.nanoTime()
            val faces = try { Tasks.await(detector.process(InputImage.fromBitmap(bitmap, 0))) }
                finally { mlWaitNs += System.nanoTime() - mlStart }
            extractionStart = System.nanoTime()
            currentCoroutineContext().ensureActive()
            val face = faces.maxByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height().toLong() }
                ?: run { resetRecovery(); return@withContext noPoints(V2DetectorCounts.Outcome.NO_FACE) }
            if (faces.size != 1) resetRecovery()
            val e1 = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
            val e2 = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
            val nose = face.getLandmark(FaceLandmark.NOSE_BASE)?.position
            val m1 = face.getLandmark(FaceLandmark.MOUTH_RIGHT)?.position
            val m2 = face.getLandmark(FaceLandmark.MOUTH_LEFT)?.position
            if (e1 == null || e2 == null || nose == null || m1 == null || m2 == null) {
                counts.record(V2DetectorCounts.Outcome.MISSING_LANDMARKS)
                val partial = if (faces.size == 1 && recovery != null) partialPoints(e1, e2, nose, m1, m2, frame, bitmap) else null
                val result = try {
                    if (partial == null) null
                    else {
                        // Same completion rules as the Video tab, so a turned face behaves the
                        // same in both pipelines instead of two nearly-identical algorithms
                        // drifting apart. V2PartialLandmarkRecovery is the blink-scale version
                        // (160 ms, 2 fills); a head that stays turned needs the longer window.
                        val prev = lastCompletePoints
                        val box = frameBox(face, frame, bitmap)

                        val carried = ProfileLandmarkCompletion.complete(
                            partial = partial,
                            previousComplete = prev,
                            previousBox = lastCompleteBox,
                            currentBox = sharedBox(box),
                            gapMs = if (lastCompleteUs < 0) Long.MAX_VALUE
                                    else ((frame.ptsUs - lastCompleteUs) / 1000L).coerceAtLeast(0L),
                            chainedFills = profileFillStreak,
                        )
                        if (carried != null) { profileFillStreak++; carried.points } else null
                    }
                } finally { partial?.fill(0f) }
                if (result != null) { counts.recordRecovered(); return@withContext result }
                resetRecovery()
                return@withContext null
            }
            val eyes = listOf(e1, e2).sortedBy { it.x }; val mouths = listOf(m1, m2).sortedBy { it.x }
            val points = floatArrayOf(eyes[0].x, eyes[0].y, eyes[1].x, eyes[1].y, nose.x, nose.y,
                mouths[0].x, mouths[0].y, mouths[1].x, mouths[1].y)
            // A complete observation is the only trustworthy pose reference for a later fill.
            lastCompletePoints = points.copyOf()
            lastCompleteBox = sharedBox(frameBox(face, frame, bitmap))
            lastCompleteUs = frame.ptsUs
            profileFillStreak = 0
            for (i in points.indices) points[i] = if (i % 2 == 0)
                V2DetectorScale.x(points[i], frame.width, bitmap.width)
                else V2DetectorScale.y(points[i], frame.height, bitmap.height)
            if (points.indices.any { !points[it].isFinite() || points[it] < 0 || points[it] >= if (it % 2 == 0) frame.width else frame.height }) {
                points.fill(0f); resetRecovery(); return@withContext noPoints(V2DetectorCounts.Outcome.INVALID_GEOMETRY)
            }
            try { V2Alignment.affine(points) } catch (_: IllegalArgumentException) {
                points.fill(0f); resetRecovery(); return@withContext noPoints(V2DetectorCounts.Outcome.INVALID_GEOMETRY)
            }
            if (recovery != null && faces.size == 1) {
                try {
                    recovery.seed(points, frameBox(face, frame, bitmap), frame.width, frame.height, frame.ptsUs)
                    rightEyeFirst = e1.x <= e2.x; rightMouthFirst = m1.x <= m2.x
                } catch (_: IllegalArgumentException) { resetRecovery() }
            }
            counts.record(V2DetectorCounts.Outcome.USABLE_FACE)
            points
        } catch (t: Throwable) {
            resetRecovery()
            throw t
        } finally {
            if (extractionStart != 0L) extractionNs += System.nanoTime() - extractionStart
            releaseFrameBitmap(bitmap)
        }
    }
    /** Caller owns all returned landmark arrays and must clear them after the frame. */
    suspend fun detectCandidates(frame: V2DecodedFrame): List<V2FaceCandidate> = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val bitmapStart = System.nanoTime()
        val bitmap = detectorBitmap(frame)
        bitmapNs += System.nanoTime() - bitmapStart
        var extractionStart = 0L
        val out = mutableListOf<V2FaceCandidate>()
        try {
            val mlStart = System.nanoTime()
            val faces = try { Tasks.await(detector.process(InputImage.fromBitmap(bitmap, 0))) }
                finally { mlWaitNs += System.nanoTime() - mlStart }
            extractionStart = System.nanoTime()
            currentCoroutineContext().ensureActive()
            var sawInvalid = false
            for (face in faces) {
                val e1 = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
                val e2 = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
                val nose = face.getLandmark(FaceLandmark.NOSE_BASE)?.position
                val m1 = face.getLandmark(FaceLandmark.MOUTH_RIGHT)?.position
                val m2 = face.getLandmark(FaceLandmark.MOUTH_LEFT)?.position
                if (e1 == null || e2 == null || nose == null || m1 == null || m2 == null) continue
                val eyes = listOf(e1, e2).sortedBy { it.x }; val mouths = listOf(m1, m2).sortedBy { it.x }
                val points = floatArrayOf(eyes[0].x, eyes[0].y, eyes[1].x, eyes[1].y, nose.x, nose.y,
                    mouths[0].x, mouths[0].y, mouths[1].x, mouths[1].y)
                for (i in points.indices) points[i] = if (i % 2 == 0)
                    V2DetectorScale.x(points[i], frame.width, bitmap.width)
                    else V2DetectorScale.y(points[i], frame.height, bitmap.height)
                if (points.indices.any { !points[it].isFinite() || points[it] < 0 || points[it] >= if (it % 2 == 0) frame.width else frame.height }) {
                    sawInvalid = true; points.fill(0f); continue
                }
                try { V2Alignment.affine(points) } catch (_: IllegalArgumentException) { sawInvalid = true; points.fill(0f); continue }
                val b = face.boundingBox
                val candidate = V2FaceCandidate(
                    V2DetectorScale.x(b.left.toFloat(), frame.width, bitmap.width),
                    V2DetectorScale.y(b.top.toFloat(), frame.height, bitmap.height),
                    V2DetectorScale.x(b.right.toFloat(), frame.width, bitmap.width),
                    V2DetectorScale.y(b.bottom.toFloat(), frame.height, bitmap.height), points)
                if (candidate.valid()) out.add(candidate) else { sawInvalid = true; points.fill(0f) }
            }
            counts.record(when {
                faces.isEmpty() -> V2DetectorCounts.Outcome.NO_FACE
                out.isNotEmpty() -> V2DetectorCounts.Outcome.USABLE_FACE
                sawInvalid -> V2DetectorCounts.Outcome.INVALID_GEOMETRY
                else -> V2DetectorCounts.Outcome.MISSING_LANDMARKS
            })
            out
        } catch (t: Throwable) {
            out.forEach { it.points.fill(0f) }
            throw t
        } finally {
            if (extractionStart != 0L) extractionNs += System.nanoTime() - extractionStart
            releaseFrameBitmap(bitmap)
        }
    }
    override fun close() {
        resetRecovery()
        try { detector.close() } finally { reusableBitmap?.recycle(); reusableBitmap = null }
    }
}
