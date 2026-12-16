package com.neroturbo.swap.engine

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.PointF
import android.graphics.RectF
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.hypot

data class DetectedFaceAnchors(
    val faceIndex: Int,
    val normBox: RectF,
    val packed103x3: FloatArray,
    val kps5: FloatArray?,
    val confidence: Float
)

data class HybridLandmarkResult(
    val packed103x3: FloatArray?,
    val kps5: FloatArray?,
    val confidence: Float,
    val allFaces: List<DetectedFaceAnchors> = emptyList()
)

object HybridLandmarkBridge {

    private const val ANCHOR_COUNT = 103

    private val detector by lazy {
        val opts = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
            .setMinFaceSize(0.06f)
            .build()
        FaceDetection.getClient(opts)
    }

    private val fastVideoDetector by lazy {
        val opts = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setMinFaceSize(0.08f)
            .enableTracking()
            .build()
        FaceDetection.getClient(opts)
    }

    /**
     * Detection strength is a real setting, so it is three real clients.
     *
     * `fresh = true` deliberately skips tracking: it is used for the first frame and after a
     * scene cut, where a tracking id from the previous shot would be wrong rather than helpful.
     */
    private val balancedDetector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
                .setMinFaceSize(0.08f)
                .enableTracking()
                .build()
        )
    }

    private val accurateDetector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
                .setMinFaceSize(0.06f)
                .enableTracking()
                .build()
        )
    }

    /** Contours and a 4% floor: finds the small or half-turned face the other two miss. */
    private val aggressiveDetector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
                .setMinFaceSize(0.04f)
                .enableTracking()
                .build()
        )
    }

    private fun detectorFor(quality: String): FaceDetector =
        when (quality) {
            "accurate" -> accurateDetector
            "aggressive" -> aggressiveDetector
            else -> balancedDetector
        }

    /** Extra input upscale for weak faces: a bigger crop is what lets the detector see them. */
    private fun inputCeilingFor(quality: String, bitmap: Bitmap): Int {
        val longest = maxOf(bitmap.width, bitmap.height)
        return when (quality) {
            // Aggressive spends more pixels on the same face on purpose.
            "aggressive" -> minOf(longest, 640)
            "accurate" -> minOf(longest, 512)
            else -> minOf(longest, 384)
        }
    }

    suspend fun detectVideoFast(bitmap: Bitmap, quality: String = "balanced"): FloatArray? {
        val ceiling = inputCeilingFor(quality, bitmap)
        val longest = maxOf(bitmap.width, bitmap.height)
        val scale = if (longest > ceiling) ceiling / longest.toFloat() else 1f
        val workBmp = if (scale < 0.99f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(64),
                (bitmap.height * scale).toInt().coerceAtLeast(64),
                false
            )
        } else bitmap

        val invScale = 1f / scale
        return try {
            val faces = suspendCancellableCoroutine<List<Face>> { cont ->
                val image = InputImage.fromBitmap(workBmp, 0)
                detectorFor(quality).process(image)
                    .addOnSuccessListener { list ->
                        if (cont.isActive) {
                            cont.resume(list.sortedByDescending { it.boundingBox.width() * it.boundingBox.height() })
                        }
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(emptyList())
                    }
            }
            if (faces.isEmpty()) return null
            val f = faces.first()
            var dEyeL = f.getLandmark(FaceLandmark.RIGHT_EYE)?.position
            var dEyeR = f.getLandmark(FaceLandmark.LEFT_EYE)?.position
            val dNose = f.getLandmark(FaceLandmark.NOSE_BASE)?.position
            var dMouthL = f.getLandmark(FaceLandmark.MOUTH_RIGHT)?.position
            var dMouthR = f.getLandmark(FaceLandmark.MOUTH_LEFT)?.position
            if (dEyeL == null || dEyeR == null || dNose == null || dMouthL == null || dMouthR == null) {
                return null
            }
            if (dEyeL.x > dEyeR.x) { val t = dEyeL; dEyeL = dEyeR; dEyeR = t }
            if (dMouthL.x > dMouthR.x) { val t = dMouthL; dMouthL = dMouthR; dMouthR = t }
            floatArrayOf(
                dEyeL.x * invScale, dEyeL.y * invScale,
                dEyeR.x * invScale, dEyeR.y * invScale,
                dNose.x * invScale, dNose.y * invScale,
                dMouthL.x * invScale, dMouthL.y * invScale,
                dMouthR.x * invScale, dMouthR.y * invScale
            )
        } catch (_: Throwable) {
            null
        } finally {
            if (workBmp !== bitmap && !workBmp.isRecycled) workBmp.recycle()
        }
    }

    /**
     * Video detection that tolerates a turned face.
     *
     * Returns the landmarks that ML Kit actually saw, with NaN pairs where it reported nothing,
     * plus the face box. The strict paths below return null the moment one of five points is
     * missing, which at a three-quarter angle is most frames -- that is the difference between
     * "this app cannot do profiles" and a usable result.
     *
     * Only [com.neroturbo.swap.engine.ProfileLandmarkCompletion] decides whether the missing
     * points can be filled; this function does no inventing of its own.
     */
    data class PartialDetection(
        val pointsWithHoles: FloatArray,
        val box: ProfileLandmarkCompletion.Box,
        val presentCount: Int,
    )

    suspend fun detectVideoPartial(
        bitmap: Bitmap,
        quality: String = "balanced",
    ): PartialDetection? {
        val ceiling = inputCeilingFor(quality, bitmap)
        val longest = maxOf(bitmap.width, bitmap.height)
        val scale = if (longest > ceiling) ceiling / longest.toFloat() else 1f
        val workBmp = if (scale < 0.99f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(64),
                (bitmap.height * scale).toInt().coerceAtLeast(64),
                false
            )
        } else bitmap
        val invScale = 1f / scale
        return try {
            val faces = suspendCancellableCoroutine<List<Face>> { cont ->
                fastVideoDetector.process(InputImage.fromBitmap(workBmp, 0))
                    .addOnSuccessListener { list ->
                        if (cont.isActive) {
                            cont.resume(list.sortedByDescending { it.boundingBox.width() * it.boundingBox.height() })
                        }
                    }
                    .addOnFailureListener { if (cont.isActive) cont.resume(emptyList()) }
            }
            if (faces.isEmpty()) return null
            val f = faces.first()
            fun p(l: Int): Pair<Float, Float>? =
                f.getLandmark(l)?.position?.let { it.x * invScale to it.y * invScale }

            var eyeL = p(FaceLandmark.RIGHT_EYE)
            var eyeR = p(FaceLandmark.LEFT_EYE)
            if (eyeL != null && eyeR != null && eyeL.first > eyeR.first) { val t = eyeL; eyeL = eyeR; eyeR = t }
            var moutL = p(FaceLandmark.MOUTH_RIGHT)
            var moutR = p(FaceLandmark.MOUTH_LEFT)
            if (moutL != null && moutR != null && moutL.first > moutR.first) { val t = moutL; moutL = moutR; moutR = t }

            val pts = ProfileLandmarkCompletion.partialFrom(
                eyeL, eyeR, p(FaceLandmark.NOSE_BASE), moutL, moutR,
                bitmap.width, bitmap.height
            )
            val present = ProfileLandmarkCompletion.presentIndices(pts).size
            if (present < 2) return null
            val bb = f.boundingBox
            PartialDetection(
                pointsWithHoles = pts,
                box = ProfileLandmarkCompletion.Box(
                    bb.left * invScale, bb.top * invScale,
                    bb.right * invScale, bb.bottom * invScale
                ),
                presentCount = present,
            )
        } catch (_: Throwable) {
            null
        } finally {
            if (workBmp !== bitmap && !workBmp.isRecycled) workBmp.recycle()
        }
    }

    suspend fun detectVideoFastRoi(bitmap: Bitmap, prevKps5: FloatArray?, quality: String = "balanced"): FloatArray? {
        if (prevKps5 == null || prevKps5.size < 10) return detectVideoFast(bitmap, quality)
        var minX = bitmap.width.toFloat()
        var minY = bitmap.height.toFloat()
        var maxX = 0f
        var maxY = 0f
        for (i in 0 until 5) {
            minX = minOf(minX, prevKps5[i * 2])
            maxX = maxOf(maxX, prevKps5[i * 2])
            minY = minOf(minY, prevKps5[i * 2 + 1])
            maxY = maxOf(maxY, prevKps5[i * 2 + 1])
        }
        val span = maxOf(32f, maxOf(maxX - minX, maxY - minY))
        val pad = span * 1.45f
        val rx0 = ((minX + maxX) * 0.5f - pad).toInt().coerceIn(0, (bitmap.width - 64).coerceAtLeast(0))
        val ry0 = ((minY + maxY) * 0.5f - pad).toInt().coerceIn(0, (bitmap.height - 64).coerceAtLeast(0))
        val rx1 = ((minX + maxX) * 0.5f + pad).toInt().coerceIn(rx0 + 48, bitmap.width)
        val ry1 = ((minY + maxY) * 0.5f + pad).toInt().coerceIn(ry0 + 48, bitmap.height)
        val cw = rx1 - rx0
        val ch = ry1 - ry0
        if (cw < 48 || ch < 48) return detectVideoFast(bitmap)

        val roiScale = (176f / maxOf(cw, ch)).coerceAtMost(1f)
        val m = Matrix().apply {
            postTranslate(-rx0.toFloat(), -ry0.toFloat())
            postScale(roiScale, roiScale)
        }
        val tw = (cw * roiScale).toInt().coerceAtLeast(48)
        val th = (ch * roiScale).toInt().coerceAtLeast(48)
        val crop = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(crop).drawBitmap(bitmap, m, null)
        val invS = 1f / roiScale
        return try {
            val faces = suspendCancellableCoroutine<List<Face>> { cont ->
                fastVideoDetector.process(InputImage.fromBitmap(crop, 0))
                    .addOnSuccessListener { list ->
                        if (cont.isActive) cont.resume(list.sortedByDescending { it.boundingBox.width() * it.boundingBox.height() })
                    }
                    .addOnFailureListener { if (cont.isActive) cont.resume(emptyList()) }
            }
            val f = faces.firstOrNull() ?: return detectVideoFast(bitmap)
            var dEyeL = f.getLandmark(FaceLandmark.RIGHT_EYE)?.position
            var dEyeR = f.getLandmark(FaceLandmark.LEFT_EYE)?.position
            val dNose = f.getLandmark(FaceLandmark.NOSE_BASE)?.position
            var dMouthL = f.getLandmark(FaceLandmark.MOUTH_RIGHT)?.position
            var dMouthR = f.getLandmark(FaceLandmark.MOUTH_LEFT)?.position
            if (dEyeL == null || dEyeR == null || dNose == null || dMouthL == null || dMouthR == null) {
                return detectVideoFast(bitmap)
            }
            if (dEyeL.x > dEyeR.x) { val t = dEyeL; dEyeL = dEyeR; dEyeR = t }
            if (dMouthL.x > dMouthR.x) { val t = dMouthL; dMouthL = dMouthR; dMouthR = t }
            floatArrayOf(
                rx0 + dEyeL.x * invS, ry0 + dEyeL.y * invS,
                rx0 + dEyeR.x * invS, ry0 + dEyeR.y * invS,
                rx0 + dNose.x * invS, ry0 + dNose.y * invS,
                rx0 + dMouthL.x * invS, ry0 + dMouthL.y * invS,
                rx0 + dMouthR.x * invS, ry0 + dMouthR.y * invS
            )
        } catch (_: Throwable) {
            detectVideoFast(bitmap)
        } finally {
            if (!crop.isRecycled) crop.recycle()
        }
    }

    suspend fun detectVideoMultiFast(bitmap: Bitmap, maxFaces: Int = 2): List<FloatArray> {
        val longest = maxOf(bitmap.width, bitmap.height)
        val scale = if (longest > 448) 448f / longest.toFloat() else 1f
        val workBmp = if (scale < 0.99f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(64),
                (bitmap.height * scale).toInt().coerceAtLeast(64),
                false
            )
        } else bitmap
        val invScale = 1f / scale
        return try {
            val faces = suspendCancellableCoroutine<List<Face>> { cont ->
                fastVideoDetector.process(InputImage.fromBitmap(workBmp, 0))
                    .addOnSuccessListener { list ->
                        if (cont.isActive) {
                            cont.resume(
                                list.sortedByDescending { it.boundingBox.width() * it.boundingBox.height() }
                                    .take(maxFaces)
                                    .sortedBy { it.boundingBox.centerX() }
                            )
                        }
                    }
                    .addOnFailureListener { if (cont.isActive) cont.resume(emptyList()) }
            }
            faces.mapNotNull { f ->
                var dEyeL = f.getLandmark(FaceLandmark.RIGHT_EYE)?.position
                var dEyeR = f.getLandmark(FaceLandmark.LEFT_EYE)?.position
                val dNose = f.getLandmark(FaceLandmark.NOSE_BASE)?.position
                var dMouthL = f.getLandmark(FaceLandmark.MOUTH_RIGHT)?.position
                var dMouthR = f.getLandmark(FaceLandmark.MOUTH_LEFT)?.position
                if (dEyeL == null || dEyeR == null || dNose == null || dMouthL == null || dMouthR == null) null
                else {
                    if (dEyeL.x > dEyeR.x) { val t = dEyeL; dEyeL = dEyeR; dEyeR = t }
                    if (dMouthL.x > dMouthR.x) { val t = dMouthL; dMouthL = dMouthR; dMouthR = t }
                    floatArrayOf(
                        dEyeL.x * invScale, dEyeL.y * invScale,
                        dEyeR.x * invScale, dEyeR.y * invScale,
                        dNose.x * invScale, dNose.y * invScale,
                        dMouthL.x * invScale, dMouthL.y * invScale,
                        dMouthR.x * invScale, dMouthR.y * invScale
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        } finally {
            if (workBmp !== bitmap && !workBmp.isRecycled) workBmp.recycle()
        }
    }

    private suspend fun runDetectorAll(bitmap: Bitmap): List<Face> =
        try {
            suspendCancellableCoroutine { cont ->
                val image = InputImage.fromBitmap(bitmap, 0)
                detector.process(image)
                    .addOnSuccessListener { faces ->
                        if (!cont.isActive) return@addOnSuccessListener
                        cont.resume(
                            faces.sortedByDescending {
                                it.boundingBox.width() * it.boundingBox.height()
                            }
                        )
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(emptyList())
                    }
            }
        } catch (_: Throwable) {
            emptyList()
        }

    suspend fun detectAnchors(bitmap: Bitmap, preferredIndex: Int = 0, retrySmallTarget: Boolean = false): HybridLandmarkResult {
        val uprightFaces = runDetectorAll(bitmap)
        if (uprightFaces.isNotEmpty()) {
            val packedList = uprightFaces.mapIndexed { idx, face ->
                packFace(face, idx, bitmap.width, bitmap.height, null)
            }
            val chosen = packedList.getOrElse(preferredIndex) { packedList.first() }
            return HybridLandmarkResult(chosen.packed103x3, chosen.kps5, chosen.confidence, packedList)
        }

        if (retrySmallTarget) {
            // If whole-image detection found nothing, retry overlapping original-resolution
            // target crops. Real landmarks are still required; no points are invented.
            val found = mutableListOf<DetectedFaceAnchors>()
            try {
                for (tile in StudioFaceTilePlanner.tiles(bitmap.width, bitmap.height)) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val crop = Bitmap.createBitmap(bitmap, tile.left, tile.top, tile.width, tile.height)
                    try {
                        val inverse = Matrix().apply { setTranslate(tile.left.toFloat(), tile.top.toFloat()) }
                        for (face in runDetectorAll(crop)) {
                            val candidate = packFace(face, 0, bitmap.width, bitmap.height, inverse)
                            val points = candidate.kps5 ?: continue
                            if (points.size != 10 || !points.all { it.isFinite() } ||
                                hypot(points[2] - points[0], points[3] - points[1]) < 2f) continue
                            val box = candidate.normBox
                            val arr = floatArrayOf(box.left, box.top, box.right, box.bottom)
                            if (found.none { other ->
                                val r = other.normBox
                                StudioFaceTilePlanner.sameFace(arr, floatArrayOf(r.left, r.top, r.right, r.bottom))
                            }) found.add(candidate)
                        }
                    } finally { if (crop !== bitmap && !crop.isRecycled) crop.recycle() }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
              catch (_: OutOfMemoryError) { /* fall through to existing rotation fallback */ }
            if (found.isNotEmpty()) {
                val sorted = found.sortedWith(compareByDescending<DetectedFaceAnchors> { it.normBox.width() * it.normBox.height() }
                    .thenBy { it.normBox.left }.thenBy { it.normBox.top })
                    .mapIndexed { index, face -> face.copy(faceIndex = index) }
                val chosen = sorted.getOrElse(preferredIndex) { sorted.first() }
                return HybridLandmarkResult(chosen.packed103x3, chosen.kps5, chosen.confidence, sorted)
            }
        }

        // Rotated-face fallback for tilted / sideways portraits
        val angles = floatArrayOf(90f, -90f, 180f, 45f, -45f, 135f, -135f)
        val scale = (640f / maxOf(bitmap.width, bitmap.height)).coerceAtMost(1f)
        val cx = bitmap.width * 0.5f
        val cy = bitmap.height * 0.5f

        for (deg in angles) {
            val rotW = ((if (deg == 90f || deg == -90f) bitmap.height else bitmap.width) * scale).toInt().coerceAtLeast(32)
            val rotH = ((if (deg == 90f || deg == -90f) bitmap.width else bitmap.height) * scale).toInt().coerceAtLeast(32)
            val m = Matrix().apply {
                postTranslate(-cx, -cy)
                postRotate(deg)
                postScale(scale, scale)
                postTranslate(rotW * 0.5f, rotH * 0.5f)
            }
            val rotBmp = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
            val faces = runDetectorAll(rotBmp)
            rotBmp.recycle()
            if (faces.isNotEmpty()) {
                val inv = Matrix()
                if (m.invert(inv)) {
                    val packedList = faces.mapIndexed { idx, face ->
                        packFace(face, idx, bitmap.width, bitmap.height, inv)
                    }
                    val chosen = packedList.getOrElse(preferredIndex) { packedList.first() }
                    return HybridLandmarkResult(chosen.packed103x3, chosen.kps5, chosen.confidence, packedList)
                }
            }
        }
        return HybridLandmarkResult(null, null, 0f, emptyList())
    }

    private fun resamplePolyline(pts: List<PointF>, count: Int): List<PointF> {
        if (pts.isEmpty() || count <= 0) return emptyList()
        if (pts.size == 1 || count == 1) return List(count) { pts[0] }
        val cum = FloatArray(pts.size)
        for (i in 1 until pts.size) {
            cum[i] = cum[i - 1] + hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        }
        val total = cum.last().coerceAtLeast(1e-4f)
        return List(count) { idx ->
            val target = total * idx / (count - 1).toFloat()
            var seg = 0
            while (seg < pts.size - 2 && cum[seg + 1] < target) seg++
            val segLen = (cum[seg + 1] - cum[seg]).coerceAtLeast(1e-4f)
            val t = ((target - cum[seg]) / segLen).coerceIn(0f, 1f)
            PointF(
                pts[seg].x + (pts[seg + 1].x - pts[seg].x) * t,
                pts[seg].y + (pts[seg + 1].y - pts[seg].y) * t
            )
        }
    }

    private fun packFace(
        face: Face,
        idx: Int,
        imgW: Int,
        imgH: Int,
        invTransform: Matrix?
    ): DetectedFaceAnchors {
        val out = FloatArray(ANCHOR_COUNT * 3)
        var present = 0

        fun xform(pt: PointF): PointF {
            if (invTransform == null) return pt
            val arr = floatArrayOf(pt.x, pt.y)
            invTransform.mapPoints(arr)
            return PointF(arr[0], arr[1])
        }

        fun put(id: Int, pt: PointF, w: Float) {
            val tp = xform(pt)
            out[id * 3 + 0] = tp.x
            out[id * 3 + 1] = tp.y
            out[id * 3 + 2] = w
            if (w > 0.25f) present++
        }

        fun packEyeLoop(pts: List<PointF>, startId: Int, leftIsOuter: Boolean) {
            val leftPt = pts.minBy { it.x }
            val rightPt = pts.maxBy { it.x }
            val pOuter = if (leftIsOuter) leftPt else rightPt
            val pInner = if (leftIsOuter) rightPt else leftPt

            val midY = (pOuter.y + pInner.y) * 0.5f
            val dx = (pInner.x - pOuter.x).let { if (abs(it) < 1e-3f) 1e-3f else it }
            val upper = pts.filter { p ->
                val lineY = pOuter.y + (pInner.y - pOuter.y) * ((p.x - pOuter.x) / dx)
                p.y <= lineY + 0.5f
            }.sortedBy { if (leftIsOuter) it.x else -it.x }
            val lower = pts.filter { p ->
                val lineY = pOuter.y + (pInner.y - pOuter.y) * ((p.x - pOuter.x) / dx)
                p.y >= lineY - 0.5f
            }.sortedBy { if (leftIsOuter) -it.x else it.x }

            val upRes = resamplePolyline(listOf(pOuter) + upper.ifEmpty { listOf(PointF((pOuter.x + pInner.x) * 0.5f, midY - 4f)) } + listOf(pInner), 7)
            val loRes = resamplePolyline(listOf(pInner) + lower.ifEmpty { listOf(PointF((pOuter.x + pInner.x) * 0.5f, midY + 4f)) } + listOf(pOuter), 7)

            put(startId + 0, pOuter, 1.0f)
            for (k in 1..5) put(startId + k, upRes[k], 0.95f)
            put(startId + 6, pInner, 1.0f)
            for (k in 1..5) put(startId + 6 + k, loRes[k], 0.95f)
        }

        val leftEyeC = face.getContour(FaceContour.LEFT_EYE)?.points
        val rightEyeC = face.getContour(FaceContour.RIGHT_EYE)?.points
        if (!leftEyeC.isNullOrEmpty() && !rightEyeC.isNullOrEmpty()) {
            val vL = if (leftEyeC.map { it.x }.average() <= rightEyeC.map { it.x }.average()) leftEyeC else rightEyeC
            val vR = if (vL === leftEyeC) rightEyeC else leftEyeC
            packEyeLoop(vL, 0, leftIsOuter = true)
            packEyeLoop(vR, 12, leftIsOuter = false)
        }

        // Eyebrows (24..31 left, 32..39 right)
        val lbTop = face.getContour(FaceContour.LEFT_EYEBROW_TOP)?.points
        val lbBot = face.getContour(FaceContour.LEFT_EYEBROW_BOTTOM)?.points
        val rbTop = face.getContour(FaceContour.RIGHT_EYEBROW_TOP)?.points
        val rbBot = face.getContour(FaceContour.RIGHT_EYEBROW_BOTTOM)?.points
        if (!lbTop.isNullOrEmpty() && !rbTop.isNullOrEmpty()) {
            val swapB = lbTop.map { it.x }.average() > rbTop.map { it.x }.average()
            val vLT = (if (swapB) rbTop else lbTop).sortedBy { it.x }
            val vLB = (if (swapB) rbBot else lbBot)?.sortedBy { it.x }
            val vRT = (if (swapB) lbTop else rbTop).sortedBy { it.x }
            val vRB = (if (swapB) lbBot else rbBot)?.sortedBy { it.x }

            val ltRes = resamplePolyline(vLT, 4)
            val lbRes = if (!vLB.isNullOrEmpty()) resamplePolyline(vLB, 4) else ltRes.map { PointF(it.x, it.y + 6f) }
            for (k in 0..3) {
                put(24 + k, ltRes[k], 0.92f)
                put(28 + k, lbRes[k], 0.88f)
            }

            val rtRes = resamplePolyline(vRT, 4)
            val rbRes = if (!vRB.isNullOrEmpty()) resamplePolyline(vRB, 4) else rtRes.map { PointF(it.x, it.y + 6f) }
            for (k in 0..3) {
                put(32 + k, rtRes[k], 0.92f)
                put(36 + k, rbRes[k], 0.88f)
            }
        }

        // Nose (40..50)
        val noseBridgeC = face.getContour(FaceContour.NOSE_BRIDGE)?.points
        val noseBottomC = face.getContour(FaceContour.NOSE_BOTTOM)?.points
        val noseBase = face.getLandmark(FaceLandmark.NOSE_BASE)?.position
        if (!noseBridgeC.isNullOrEmpty()) {
            val sortedB = noseBridgeC.sortedBy { it.y }
            val bRes = resamplePolyline(sortedB, 4)
            for (k in 0..3) put(40 + k, bRes[k], 0.95f)
        } else if (noseBase != null) {
            put(43, noseBase, 0.90f)
        }
        if (!noseBottomC.isNullOrEmpty()) {
            val sortedN = noseBottomC.sortedBy { it.x }
            val nRes = resamplePolyline(sortedN, 5)
            for (k in 0..4) put(44 + k, nRes[k], 0.92f)
        }
        if (out[42 * 3 + 2] > 0.3f && out[6 * 3 + 2] > 0.3f && out[12 * 3 + 2] > 0.3f) {
            val midX = out[41 * 3 + 0]
            val midY = (out[41 * 3 + 1] + out[42 * 3 + 1]) * 0.5f
            val lEyeX = out[6 * 3 + 0]
            val rEyeX = out[12 * 3 + 0]
            out[49 * 3 + 0] = (midX + lEyeX) * 0.5f; out[49 * 3 + 1] = midY; out[49 * 3 + 2] = 0.75f
            out[50 * 3 + 0] = (midX + rEyeX) * 0.5f; out[50 * 3 + 1] = midY; out[50 * 3 + 2] = 0.75f
            present += 2
        }

        // Lips (51..62 outer, 63..70 inner)
        val uTop = face.getContour(FaceContour.UPPER_LIP_TOP)?.points
        val lBot = face.getContour(FaceContour.LOWER_LIP_BOTTOM)?.points
        val uBot = face.getContour(FaceContour.UPPER_LIP_BOTTOM)?.points
        val lTop = face.getContour(FaceContour.LOWER_LIP_TOP)?.points
        if (!uTop.isNullOrEmpty() && !lBot.isNullOrEmpty()) {
            val utSorted = uTop.sortedBy { it.x }
            val lbSorted = lBot.sortedByDescending { it.x }
            val utRes = resamplePolyline(utSorted, 7)
            val lbRes = resamplePolyline(lbSorted, 7)
            put(51, utRes.first(), 1.0f)
            for (k in 1..5) put(51 + k, utRes[k], 0.95f)
            put(57, utRes.last(), 1.0f)
            for (k in 1..5) put(57 + k, lbRes[k], 0.95f)

            val ubRes = if (!uBot.isNullOrEmpty()) resamplePolyline(uBot.sortedBy { it.x }, 5) else resamplePolyline(listOf(utRes.first(), utRes[3], utRes.last()), 5)
            val ltRes = if (!lTop.isNullOrEmpty()) resamplePolyline(lTop.sortedByDescending { it.x }, 5) else resamplePolyline(listOf(utRes.last(), lbRes[3], utRes.first()), 5)
            put(63, ubRes.first(), 0.90f)
            for (k in 1..3) put(63 + k, ubRes[k], 0.90f)
            put(67, ubRes.last(), 0.90f)
            for (k in 1..3) put(67 + k, ltRes[k], 0.90f)
        }

        val kps5 = buildSubpixelKps5(face, out, ::xform)
        val conf = (present / 60f).coerceIn(0f, 1f)

        val rawBox = face.boundingBox
        val mappedBox = if (invTransform == null) {
            RectF(rawBox)
        } else {
            val r = RectF(rawBox)
            invTransform.mapRect(r)
            r
        }
        val normBox = RectF(
            (mappedBox.left / imgW.coerceAtLeast(1)).coerceIn(0f, 1f),
            (mappedBox.top / imgH.coerceAtLeast(1)).coerceIn(0f, 1f),
            (mappedBox.right / imgW.coerceAtLeast(1)).coerceIn(0f, 1f),
            (mappedBox.bottom / imgH.coerceAtLeast(1)).coerceIn(0f, 1f)
        )

        return DetectedFaceAnchors(idx, normBox, out, kps5, conf)
    }

    private fun centroidOf(pts: List<PointF>?): PointF? {
        if (pts.isNullOrEmpty()) return null
        var sx = 0f
        var sy = 0f
        for (p in pts) {
            sx += p.x
            sy += p.y
        }
        return PointF(sx / pts.size, sy / pts.size)
    }

    private fun buildSubpixelKps5(
        face: Face,
        out: FloatArray,
        xform: (PointF) -> PointF
    ): FloatArray? {
        // Sub-pixel contour-refined keypoints in upright detector space, then mapped via xform
        val cLeftEye = centroidOf(face.getContour(FaceContour.LEFT_EYE)?.points)
        val cRightEye = centroidOf(face.getContour(FaceContour.RIGHT_EYE)?.points)

        var dEyeL = cRightEye ?: face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
        var dEyeR = cLeftEye ?: face.getLandmark(FaceLandmark.LEFT_EYE)?.position
        if (dEyeL != null && dEyeR != null && dEyeL.x > dEyeR.x) {
            val tmp = dEyeL; dEyeL = dEyeR; dEyeR = tmp
        }

        val noseBridge = face.getContour(FaceContour.NOSE_BRIDGE)?.points
        val dNose = if (!noseBridge.isNullOrEmpty()) {
            noseBridge.maxBy { it.y }
        } else {
            face.getLandmark(FaceLandmark.NOSE_BASE)?.position
        }

        val uLipTop = face.getContour(FaceContour.UPPER_LIP_TOP)?.points
        val lLipBot = face.getContour(FaceContour.LOWER_LIP_BOTTOM)?.points
        var dMouthL = if (!uLipTop.isNullOrEmpty() && !lLipBot.isNullOrEmpty()) {
            val uL = uLipTop.minBy { it.x }
            val lL = lLipBot.minBy { it.x }
            PointF((uL.x + lL.x) * 0.5f, (uL.y + lL.y) * 0.5f)
        } else {
            face.getLandmark(FaceLandmark.MOUTH_RIGHT)?.position
        }
        var dMouthR = if (!uLipTop.isNullOrEmpty() && !lLipBot.isNullOrEmpty()) {
            val uR = uLipTop.maxBy { it.x }
            val lR = lLipBot.maxBy { it.x }
            PointF((uR.x + lR.x) * 0.5f, (uR.y + lR.y) * 0.5f)
        } else {
            face.getLandmark(FaceLandmark.MOUTH_LEFT)?.position
        }
        if (dMouthL != null && dMouthR != null && dMouthL.x > dMouthR.x) {
            val tmp = dMouthL; dMouthL = dMouthR; dMouthR = tmp
        }

        val pEyeL = dEyeL?.let(xform)
            ?: if (out[0 * 3 + 2] > 0.25f && out[6 * 3 + 2] > 0.25f) {
                PointF((out[0] + out[18]) * 0.5f, (out[1] + out[19]) * 0.5f)
            } else null

        val pEyeR = dEyeR?.let(xform)
            ?: if (out[12 * 3 + 2] > 0.25f && out[18 * 3 + 2] > 0.25f) {
                PointF((out[36] + out[54]) * 0.5f, (out[37] + out[55]) * 0.5f)
            } else null

        val pNose = dNose?.let(xform)
            ?: if (out[43 * 3 + 2] > 0.25f) PointF(out[43 * 3], out[43 * 3 + 1]) else null

        val pMouthL = dMouthL?.let(xform)
            ?: if (out[51 * 3 + 2] > 0.25f) PointF(out[51 * 3], out[51 * 3 + 1]) else null

        val pMouthR = dMouthR?.let(xform)
            ?: if (out[57 * 3 + 2] > 0.25f) PointF(out[57 * 3], out[57 * 3 + 1]) else null

        if (pEyeL == null || pEyeR == null || pNose == null || pMouthL == null || pMouthR == null) {
            return null
        }
        return floatArrayOf(
            pEyeL.x, pEyeL.y,
            pEyeR.x, pEyeR.y,
            pNose.x, pNose.y,
            pMouthL.x, pMouthL.y,
            pMouthR.x, pMouthR.y
        )
    }
}
