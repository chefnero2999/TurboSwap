package com.neroturbo.swap.v2

import android.graphics.Bitmap
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** One bounded pair of thumbnails, sampled from the SAME processed frame. Never writes media to disk. */
internal class V2LivePreview : AutoCloseable {
    private val lock = Any()
    private var original: ByteArray? = null
    private var processed: ByteArray? = null
    private var ptsUs = 0L
    private var frameNumber = 0
    private var swapped = false
    private var capturedAtMs = 0L
    private var lastCaptureMs = -1000L
    private var count = 0
    private var failures = 0
    private var timeNs = 0L
    private var closed = false

    private fun thumbnail(pixels: IntArray, width: Int, height: Int): ByteArray {
        require(width > 0 && height > 0 && pixels.size.toLong() == width.toLong() * height)
        val scale = minOf(1.0, 320.0 / max(width, height))
        val w = (width * scale).roundToInt().coerceAtLeast(1)
        val h = (height * scale).roundToInt().coerceAtLeast(1)
        val reduced = IntArray(w * h)
        try {
            for (y in 0 until h) {
                val sy = (y.toLong() * height / h).toInt()
                for (x in 0 until w) reduced[y * w + x] = pixels[sy * width + (x.toLong() * width / w).toInt()]
            }
            val bmp = Bitmap.createBitmap(reduced, w, h, Bitmap.Config.ARGB_8888)
            try {
                return ByteArrayOutputStream().use { stream ->
                    check(bmp.compress(Bitmap.CompressFormat.JPEG, 82, stream)) { "Preview encoding failed" }
                    stream.toByteArray()
                }
            } finally { bmp.recycle() }
        } finally { reduced.fill(0) }
    }

    /** Called on render thread; the arrays are borrowed and consumed synchronously. */
    fun offer(input: V2DecodedFrame, output: V2VideoFrame, number: Int) {
        require(input.ptsUs == output.ptsUs && input.width == output.width && input.height == output.height) { "Preview frames do not match" }
        val now = SystemClock.elapsedRealtime()
        if (now - lastCaptureMs < 1000L) return
        lastCaptureMs = now
        val started = System.nanoTime()
        var before: ByteArray? = null
        var after: ByteArray? = null
        try {
            before = thumbnail(input.pixels, input.width, input.height)
            // Borrowed unchanged frames refer to the same pixels. JPEG is already
            // available; keep distinct byte arrays so each remains independently owned.
            after = if (input.pixels === output.pixels) before.copyOf()
                else thumbnail(output.pixels, output.width, output.height)
            synchronized(lock) {
                if (closed) return@synchronized
                original?.fill(0); processed?.fill(0)
                original = before; processed = after
                ptsUs = input.ptsUs; frameNumber = number; swapped = output.swapped
                capturedAtMs = SystemClock.elapsedRealtime(); count++
                timeNs += System.nanoTime() - started
                before = null; after = null
            }
        } finally { before?.fill(0); after?.fill(0) }
    }

    fun recordFailure() = synchronized(lock) { failures++ }
    fun failureCount(): Int = synchronized(lock) { failures }
    fun stats(): Pair<Int, Long> = synchronized(lock) { count to timeNs / 1_000_000L }

    fun snapshot(): Map<String, Any>? = synchronized(lock) {
        val before = original ?: return@synchronized null
        val after = processed ?: return@synchronized null
        mapOf("original" to before.copyOf(), "processed" to after.copyOf(), "ptsUs" to ptsUs,
            "frame" to frameNumber, "swapped" to swapped,
            "ageMs" to (SystemClock.elapsedRealtime() - capturedAtMs).coerceAtLeast(0L),
            "updates" to count, "workMs" to timeNs / 1_000_000L)
    }

    override fun close() = synchronized(lock) {
        closed = true
        original?.fill(0); processed?.fill(0); original = null; processed = null
    }
}
