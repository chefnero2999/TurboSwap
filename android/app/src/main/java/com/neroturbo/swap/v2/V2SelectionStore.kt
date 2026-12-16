package com.neroturbo.swap.v2

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/** V2-only, activity-scoped, memory-only still-image selection. No model loading or rendering. */
internal class V2SelectionStore(private val appContext: Context) : AutoCloseable, V2InputProvider {
    private data class Slot(val width: Int, val height: Int, val points: FloatArray, val thumbnail: ByteArray, val count: Int,
                            val uri: Uri, val digest: ByteArray, val originalPixels: Long) {
        fun clear() { points.fill(0f); thumbnail.fill(0); digest.fill(0) }
    }
    private data class InputRef(val uri: Uri, val digest: ByteArray, val points: FloatArray,
                                val previewWidth: Int, val previewHeight: Int, val originalPixels: Long) {
        fun clear() { digest.fill(0); points.fill(0f) }
    }
    private val lock = Any()
    private val slots = mutableMapOf<String, Slot>()
    private val epochs = mutableMapOf<String, Long>()
    companion object {
        fun validRole(role: String): Boolean = role == "target" || role == "source" ||
            (role.startsWith("source") && role.removePrefix("source").let {
                it.matches(Regex("[2-9][0-9]*|1[0-9]+")) && it.toIntOrNull() != null
            })
    }
    private fun sourceSlots(): List<Slot> = slots.entries.filter { it.key != "target" }.map { it.value }
    private var closed = false
    private var version = 0L

    private fun checkRole(role: String) {
        require(validRole(role)) { "Invalid V2 image role" }
    }

    private fun snapshotLocked(): Map<String, Any?> {
        fun slot(value: Slot): Map<String, Any?> = mapOf("thumbnail" to value.thumbnail,
            "width" to value.width, "height" to value.height, "faces" to value.count)
        return slots.mapValues { slot(it.value) }
    }
    fun snapshot(): Map<String, Any?> = synchronized(lock) { snapshotLocked() }
    /** Pick an unused role; existing photos are never replaced by a batch add. */
    fun nextSourceRole(): String = synchronized(lock) {
        check(!closed) { "V2 is closed" }
        V2SourceRoles.next(slots.keys)
    }

    private fun readEncoded(context: Context, uri: Uri): ByteArray {
        require(uri.scheme == "content") { "Unsupported V2 image source" }
        return (context.contentResolver.openInputStream(uri) ?: error("Could not read V2 photo")).use { input ->
            V2EncodedInput.read(input)
        }
    }

    /**
     * Clears the target and every source at once, keeping the store usable.
     *
     * Every role's epoch is bumped before anything is removed, so an in-flight render holding a
     * captured version sees [isCurrent] go false and stops at its next frame check rather than
     * writing the old photos into a half-cleared session.
     */
    fun clearAll(): Map<String, Any?> = synchronized(lock) {
        check(!closed) { "V2 is closed" }
        slots.keys.toList().forEach { role -> epochs[role] = (epochs[role] ?: 0L) + 1 }
        version++
        slots.values.forEach { it.clear() }
        slots.clear()
        snapshotLocked()
    }

    /** Roles currently holding a photo, so the UI can say what a reset will remove. */
    fun occupiedRoles(): List<String> = synchronized(lock) { slots.keys.toList() }

    fun clear(role: String): Map<String, Any?> = synchronized(lock) {
        checkRole(role)
        epochs[role] = (epochs[role] ?: 0L) + 1
        version++
        slots.remove(role)?.clear()
        snapshotLocked()
    }

    suspend fun select(context: Context, uri: Uri, role: String): Map<String, Any?> {
        checkRole(role)
        require(uri.scheme == "content") { "Unsupported image source" }
        val epoch = synchronized(lock) {
            check(!closed) { "V2 is closed" }
            (epochs[role] ?: 0L)
        }
        return withContext(Dispatchers.IO) {
            var work: Bitmap? = null
            var encoded: ByteArray? = null
            var digest: ByteArray? = null
            var originalPixels = 0L
            var owned = false
            try {
                encoded = readEncoded(context, uri)
                digest = V2EncodedInput.digest(encoded)
                val decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(encoded))) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val width = info.size.width
                    val height = info.size.height
                    require(width > 0 && height > 0) { "Invalid image dimensions" }
                    originalPixels = width.toLong() * height
                    val longest = max(width, height)
                    if (longest > 1600) {
                        val scale = 1600.0 / longest
                        decoder.setTargetSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
                    }
                }
                work = decoded
                if (decoded.config != Bitmap.Config.ARGB_8888) {
                    val converted = decoded.copy(Bitmap.Config.ARGB_8888, false) ?: error("Image conversion failed")
                    decoded.recycle()
                    work = converted
                }
                val bmp = work
                val options = FaceDetectorOptions.Builder()
                    .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                    .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                    .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
                    .build()
                val detector = FaceDetection.getClient(options)
                val faces = try { Tasks.await(detector.process(InputImage.fromBitmap(bmp, 0))) }
                finally { detector.close() }
                val face = faces.maxByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height().toLong() }
                    ?: throw IllegalArgumentException("No face found. Try a clearer, front-facing photo.")
                val eye1 = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position
                val eye2 = face.getLandmark(FaceLandmark.LEFT_EYE)?.position
                val nose = face.getLandmark(FaceLandmark.NOSE_BASE)?.position
                val mouth1 = face.getLandmark(FaceLandmark.MOUTH_RIGHT)?.position
                val mouth2 = face.getLandmark(FaceLandmark.MOUTH_LEFT)?.position
                if (eye1 == null || eye2 == null || nose == null || mouth1 == null || mouth2 == null)
                    throw IllegalArgumentException("Five face landmarks were not found. Try a clearer photo.")
                val eyes = listOf(eye1, eye2).sortedBy { it.x }
                val mouth = listOf(mouth1, mouth2).sortedBy { it.x }
                val points = floatArrayOf(eyes[0].x, eyes[0].y, eyes[1].x, eyes[1].y, nose.x, nose.y,
                    mouth[0].x, mouth[0].y, mouth[1].x, mouth[1].y)
                if (points.any { !it.isFinite() } || points.indices.any { i -> points[i] < 0 || points[i] >= if (i % 2 == 0) bmp.width else bmp.height })
                    throw IllegalArgumentException("Face landmarks are outside the image. Try another photo.")
                V2Alignment.affine(points) // reject degenerate coordinates before keeping the image
                val scale = minOf(1.0, 320.0 / max(bmp.width, bmp.height))
                val thumb = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).roundToInt().coerceAtLeast(1), (bmp.height * scale).roundToInt().coerceAtLeast(1), true)
                val bytes = try {
                    ByteArrayOutputStream().use { out ->
                        check(thumb.compress(Bitmap.CompressFormat.JPEG, 85, out)) { "Thumbnail failed" }
                        out.toByteArray()
                    }
                } finally { if (thumb !== bmp) thumb.recycle() }
                synchronized(lock) {
                    check(!closed && (epochs[role] ?: 0L) == epoch) { "V2 selection was cleared" }
                    val old = slots.put(role, Slot(bmp.width, bmp.height, points, bytes, faces.size, uri, digest, originalPixels))
                    version++
                    epochs[role] = (epochs[role] ?: 0L) + 1
                    owned = true
                    old?.clear()
                    snapshotLocked()
                }
            } finally {
                encoded?.fill(0)
                if (!owned) digest?.fill(0)
                work?.let { if (!it.isRecycled) it.recycle() }
            }
        }
    }

    private fun copyRef(slot: Slot) = InputRef(slot.uri, slot.digest.copyOf(), slot.points.copyOf(),
        slot.width, slot.height, slot.originalPixels)

    private fun decodeOriginal(ref: InputRef, boundForVideo: Boolean = false): V2OwnedImage {
        val encoded = readEncoded(appContext, ref.uri)
        var decoded: Bitmap? = null
        try {
            check(V2EncodedInput.matches(ref.digest, encoded)) { "V2 photo changed; choose it again" }
            decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(encoded))) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                check(info.size.width.toLong() * info.size.height == ref.originalPixels) { "V2 image dimensions changed" }
                if (boundForVideo) {
                    val (width, height) = V2ImageLimits.boundedVideoSize(info.size.width, info.size.height)
                    if (width != info.size.width || height != info.size.height) decoder.setTargetSize(width, height)
                }
            }
            val bitmap = decoded
            val decodedPixels = bitmap.width.toLong() * bitmap.height
            check(if (boundForVideo) decodedPixels <= V2ImageLimits.maxCombinedPixels else decodedPixels == ref.originalPixels) {
                "Unexpected V2 image dimensions"
            }
            val points = V2ImageLimits.originalPoints(ref.points, ref.previewWidth, ref.previewHeight, bitmap.width, bitmap.height)
            val pixels = IntArray(bitmap.width * bitmap.height)
            try {
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                check(pixels.all { (it ushr 24) == 255 }) { "V2 transparent-image handling is not available yet" }
                return V2OwnedImage(pixels, bitmap.width, bitmap.height, points)
            } catch (t: Throwable) {
                pixels.fill(0); points.fill(0f)
                throw t
            }
        } finally {
            encoded.fill(0)
            decoded?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    /** Captures original-resolution images only; rejects excessive memory and changed files. */
    override fun captureForRender(): V2InputSnapshot {
        val saved = synchronized(lock) {
            check(!closed) { "V2 is closed" }
            val sources = sourceSlots()
            check(sources.isNotEmpty()) { "Choose a V2 source photo" }
            val target = slots["target"] ?: error("Choose a V2 target photo")
            // Was 4. Raised on request — the owner kept hitting the wall while picking sets
            // of angles. The real bound is memory, and checkAllPixels below still enforces it.
            require(sources.size <= 12) { "Still-photo mode supports up to twelve source photos" }
            V2ImageLimits.checkAllPixels(sources.map { it.originalPixels } + target.originalPixels)
            Triple(version, sources.map(::copyRef), copyRef(target))
        }
        val (capturedVersion, sourceRefs, targetRef) = saved
        val loaded = mutableListOf<V2OwnedImage>()
        var target: V2OwnedImage? = null
        var transferred = false
        try {
            sourceRefs.forEach { loaded.add(decodeOriginal(it)) }
            target = decodeOriginal(targetRef)
            check(isCurrent(capturedVersion)) { "V2 selection changed while loading photos" }
            val snapshot = V2InputSnapshot(capturedVersion, loaded.first(), target, loaded.drop(1))
            transferred = true
            return snapshot
        } finally {
            sourceRefs.forEach { it.clear() }; targetRef.clear()
            if (!transferred) { loaded.forEach { it.close() }; target?.close() }
        }
    }

    /** Video consumes independently selected sources without requiring a still-photo target. */
    fun captureVideoSources(): Pair<Long, List<V2OwnedImage>> {
        val (capturedVersion, refs) = synchronized(lock) {
            check(!closed) { "V2 is closed" }
            val sources = sourceSlots()
            check(sources.isNotEmpty()) { "Choose a V2 source photo" }
            V2ImageLimits.checkAllPixels(sources.map { it.originalPixels })
            version to sources.map(::copyRef)
        }
        val loaded = mutableListOf<V2OwnedImage>()
        var transferred = false
        try {
            refs.forEach { loaded.add(decodeOriginal(it)) }
            check(isCurrent(capturedVersion)) { "V2 source changed" }
            transferred = true
            return capturedVersion to loaded
        } finally {
            refs.forEach { it.clear() }
            if (!transferred) loaded.forEach { it.close() }
        }
    }

    /**
     * Capture small immutable source references, then hand the caller a synchronous
     * loader for the duration of block. Each tensor is transferred to the caller,
     * which must clear it before loading the next. No aligned-tensor list is retained.
     */
    suspend fun <T> withStreamingVideoSources(block: suspend (Long, Int, (Int) -> FloatArray) -> T): T {
        val job = currentCoroutineContext()
        val (capturedVersion, refs) = synchronized(lock) {
            check(!closed) { "V2 is closed" }
            val sources = sourceSlots()
            check(sources.isNotEmpty()) { "Choose a V2 source photo" }
            V2ImageLimits.checkSequentialVideoPixels(sources.map { it.originalPixels })
            version to sources.map(::copyRef)
        }
        var scopeOpen = true
        try {
            val loader: (Int) -> FloatArray = { index ->
                check(scopeOpen) { "V2 source capture closed" }
                job.ensureActive()
                check(isCurrent(capturedVersion)) { "V2 source changed" }
                require(index in refs.indices) { "Invalid V2 source index" }
                decodeOriginal(refs[index], boundForVideo = true).use { image ->
                    val aligned = V2Alignment.prepare(image.pixels, image.width, image.height, image.points)
                    try {
                        job.ensureActive()
                        check(isCurrent(capturedVersion)) { "V2 source changed" }
                        aligned.sourceRgbNchw
                    } catch (t: Throwable) { aligned.sourceRgbNchw.fill(0f); throw t }
                    finally { aligned.targetRgbNchw.fill(0f) }
                }
            }
            val result = block(capturedVersion, refs.size, loader)
            job.ensureActive()
            check(isCurrent(capturedVersion)) { "V2 source changed" }
            return result
        } finally { scopeOpen = false; refs.forEach { it.clear() } }
    }

    /** Decode one source at a time, downsampling oversized bitmaps; retain aligned 112px tensors. */
    suspend fun captureVideoAlignedSources(): Pair<Long, List<FloatArray>> {
        val (capturedVersion, refs) = synchronized(lock) {
            check(!closed) { "V2 is closed" }
            val sources = sourceSlots()
            check(sources.isNotEmpty()) { "Choose a V2 source photo" }
            V2ImageLimits.checkSequentialVideoPixels(sources.map { it.originalPixels })
            version to sources.map(::copyRef)
        }
        val tensors = mutableListOf<FloatArray>()
        var transferred = false
        try {
            for (ref in refs) {
                currentCoroutineContext().ensureActive()
                check(isCurrent(capturedVersion)) { "V2 source changed" }
                decodeOriginal(ref, boundForVideo = true).use { image ->
                    val aligned = V2Alignment.prepare(image.pixels, image.width, image.height, image.points)
                    try { tensors.add(aligned.sourceRgbNchw) }
                    catch (t: Throwable) { aligned.sourceRgbNchw.fill(0f); throw t }
                    finally { aligned.targetRgbNchw.fill(0f) }
                }
            }
            currentCoroutineContext().ensureActive()
            check(isCurrent(capturedVersion)) { "V2 source changed" }
            transferred = true
            return capturedVersion to tensors
        } finally {
            refs.forEach { it.clear() }
            if (!transferred) tensors.forEach { it.fill(0f) }
        }
    }

    override fun isCurrent(version: Long): Boolean = synchronized(lock) { !closed && this.version == version }

    override fun close() = synchronized(lock) {
        if (!closed) {
            closed = true
            version++
            slots.values.forEach { it.clear() }
            slots.clear()
        }
    }
}
