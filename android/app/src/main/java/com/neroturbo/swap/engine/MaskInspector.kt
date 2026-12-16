package com.neroturbo.swap.engine

import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.io.FileOutputStream

/**
 * Runs a masker over a supplied frame and writes the mask out as an image.
 *
 * The masker output is a FloatArray that goes straight into the composite and never becomes
 * an image anywhere in the app, so "this frame looks wrong - is it the mask or the blend"
 * has been unanswerable. This makes the mask visible and nothing else: the output is PNGs.
 *
 * Deliberately face-bounded. It reads whichever face masker is installed (XSeg or BiSeNet),
 * which only ever segments the face region, and it reports exactly what that model produced.
 */
internal object MaskInspector {

    const val OVERLAY_DIR = "mask_inspector"

    data class Report(
        val ok: Boolean,
        val maskerId: String,
        val width: Int,
        val height: Int,
        val maskPng: String?,
        val overlayPng: String?,
        val maskMs: Double,
        val coverage: Double,
        val error: String? = null
    )

    /**
     * @param frame the target frame, already cropped/aligned by the caller the same way a
     *              render would see it
     * @param kps5 the five landmarks matching [frame]
     */
    fun inspect(
        context: Context,
        frame: Bitmap,
        kps5: FloatArray,
        preferredMasker: String = "auto"
    ): Report = try {
        val patch = NeuralFaceEngine.runMaskOnly(context, frame, kps5, preferredMasker)
            ?: return Report(false, "none", 0, 0, null, null, 0.0, 0.0, "No installed masker ran.")
        val size = 256
        val mask = FloatArray(size * size)
        patch.mask.rewind()
        patch.mask.asFloatBuffer().get(mask)

        val dir = File(context.filesDir, "$OVERLAY_DIR/${System.currentTimeMillis()}")
        dir.mkdirs()

        val maskBmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val px = IntArray(size * size) { i ->
            val v = (mask[i].coerceIn(0f, 1f) * 255f).toInt()
            (0xff shl 24) or (v shl 16) or (v shl 8) or v
        }
        maskBmp.setPixels(px, 0, size, 0, 0, size, size)

        // Overlay: mask in red over a dimmed copy of the aligned face, so the boundary is
        // readable against real image content rather than floating on black.
        val aligned = Bitmap.createScaledBitmap(frame, size, size, true)
        val overlay = aligned.copy(Bitmap.Config.ARGB_8888, true)
        val ap = IntArray(size * size)
        overlay.getPixels(ap, 0, size, 0, 0, size, size)
        for (i in ap.indices) {
            val base = ap[i]
            val r = (base shr 16) and 0xff
            val g = (base shr 8) and 0xff
            val b = base and 0xff
            val m = mask[i].coerceIn(0f, 1f)
            val dim = 0.35f + 0.65f * m
            val nr = (r * dim + 255f * m * 0.45f).toInt().coerceIn(0, 255)
            val ng = (g * dim * 0.55f).toInt().coerceIn(0, 255)
            val nb = (b * dim * 0.55f).toInt().coerceIn(0, 255)
            ap[i] = (0xff shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        overlay.setPixels(ap, 0, size, 0, 0, size, size)

        val maskFile = File(dir, "mask.png")
        val overlayFile = File(dir, "overlay.png")
        FileOutputStream(maskFile).use { maskBmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        FileOutputStream(overlayFile).use { overlay.compress(Bitmap.CompressFormat.PNG, 100, it) }
        maskBmp.recycle()
        overlay.recycle()
        aligned.recycle()

        val covered = mask.count { it > 0.5f }.toDouble() / mask.size
        Report(
            ok = true,
            maskerId = patch.maskerId,
            width = size,
            height = size,
            maskPng = maskFile.absolutePath,
            overlayPng = overlayFile.absolutePath,
            maskMs = patch.ms,
            coverage = covered
        )
    } catch (t: Throwable) {
        Report(false, "unknown", 0, 0, null, null, 0.0, 0.0, t.message ?: "Mask inspection failed.")
    }

    /** Most recent inspection output, for the gallery list. */
    fun recent(context: Context, limit: Int = 20): List<Map<String, Any>> {
        val root = File(context.filesDir, OVERLAY_DIR)
        val runs = root.listFiles()?.filter { it.isDirectory }?.sortedByDescending { it.name } ?: emptyList()
        return runs.take(limit).map { d ->
            mapOf(
                "dir" to d.absolutePath,
                "mask" to File(d, "mask.png").absolutePath,
                "overlay" to File(d, "overlay.png").absolutePath,
                "exists" to File(d, "mask.png").exists()
            )
        }
    }

    fun clear(context: Context): Int {
        val root = File(context.filesDir, OVERLAY_DIR)
        var n = 0
        root.listFiles()?.forEach { d ->
            d.listFiles()?.forEach { f -> if (f.delete()) n++ }
            if (d.delete()) n++
        }
        return n
    }
}
