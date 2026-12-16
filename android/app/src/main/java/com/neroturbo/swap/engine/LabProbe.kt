package com.neroturbo.swap.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

/**
 * A procedurally drawn stand-in face for the provider self-test.
 *
 * Why not bundle a photo of a real person: the probe is about the execution provider, not
 * about face quality, and shipping a stranger's face inside the APK is both a licensing and a
 * privacy problem. Why not skip detection entirely: the swap model expects an aligned 256px
 * crop, and feeding it a blank square measures nothing real.
 *
 * So this draws enough of a face — oval, shaded eye sockets, nose, mouth, cheeks — to be a
 * plausible input, and returns the five landmarks the aligner needs in the same coordinate
 * space. It is deterministic, so two runs on different providers are comparing the same
 * pixels rather than two random images.
 *
 * It is NOT a substitute for a real photo when judging output quality. It only has to be
 * consistent, big enough to be a real workload, and free of rights problems.
 */
object LabProbe {

    const val SIZE = 640

    /**
     * Returns the probe image and its five landmarks (left eye, right eye, nose, left mouth,
     * right mouth) as flat x,y pairs, or null if a bitmap could not be allocated.
     */
    fun syntheticFace(): Pair<Bitmap, FloatArray>? {
        val bmp = try {
            Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            return null
        }
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(232, 226, 220)) // warm off-white backdrop

        val cx = SIZE / 2f
        val faceTop = SIZE * 0.16f
        val faceBottom = SIZE * 0.86f
        val faceW = SIZE * 0.52f
        val faceOval = RectF(cx - faceW / 2f, faceTop, cx + faceW / 2f, faceBottom)

        // Skin, with a slightly darker jaw so the silhouette has some shading to work with.
        val skin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(214, 173, 146) }
        c.drawOval(faceOval, skin)
        val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(38, 120, 80, 60)
        }
        c.drawOval(
            RectF(cx - faceW / 2f, faceBottom - SIZE * 0.18f, cx + faceW / 2f, faceBottom),
            shade
        )

        val eyeY = faceTop + (faceBottom - faceTop) * 0.38f
        val eyeDx = faceW * 0.21f

        // Eye sockets then eyes: contrast here is what a detector actually keys on.
        val socket = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 90, 60, 50) }
        for (sx in listOf(cx - eyeDx, cx + eyeDx)) {
            c.drawOval(
                RectF(sx - SIZE * 0.075f, eyeY - SIZE * 0.045f, sx + SIZE * 0.075f, eyeY + SIZE * 0.045f),
                socket
            )
        }
        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(250, 248, 245) }
        val iris = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(72, 54, 40) }
        val pupil = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(18, 16, 15) }
        for (sx in listOf(cx - eyeDx, cx + eyeDx)) {
            c.drawOval(
                RectF(sx - SIZE * 0.055f, eyeY - SIZE * 0.026f, sx + SIZE * 0.055f, eyeY + SIZE * 0.026f),
                white
            )
            c.drawCircle(sx, eyeY, SIZE * 0.021f, iris)
            c.drawCircle(sx, eyeY, SIZE * 0.010f, pupil)
        }

        // Brows.
        val brow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(64, 46, 36)
            strokeWidth = SIZE * 0.014f
            strokeCap = Paint.Cap.ROUND
        }
        for (sx in listOf(cx - eyeDx, cx + eyeDx)) {
            c.drawLine(
                sx - SIZE * 0.058f, eyeY - SIZE * 0.068f,
                sx + SIZE * 0.058f, eyeY - SIZE * 0.062f,
                brow
            )
        }

        // Nose: a shadow down one side rather than a drawn shape.
        val noseTop = eyeY + SIZE * 0.035f
        val noseBottom = faceTop + (faceBottom - faceTop) * 0.66f
        val nose = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(52, 110, 72, 55)
            strokeWidth = SIZE * 0.022f
            strokeCap = Paint.Cap.ROUND
        }
        c.drawLine(cx - SIZE * 0.012f, noseTop, cx - SIZE * 0.020f, noseBottom, nose)
        c.drawCircle(cx - SIZE * 0.016f, noseBottom, SIZE * 0.017f, socket)

        // Mouth, drawn open enough that a mouth-region mask has something to protect.
        val mouthY = faceTop + (faceBottom - faceTop) * 0.74f
        val lips = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(158, 84, 80) }
        c.drawOval(
            RectF(cx - SIZE * 0.085f, mouthY - SIZE * 0.028f, cx + SIZE * 0.085f, mouthY + SIZE * 0.030f),
            lips
        )
        val teeth = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(246, 243, 238) }
        c.drawOval(
            RectF(cx - SIZE * 0.062f, mouthY - SIZE * 0.014f, cx + SIZE * 0.062f, mouthY + SIZE * 0.006f),
            teeth
        )

        // Landmarks in the same order the aligner expects, eyeballs first.
        val kps = floatArrayOf(
            cx - eyeDx, eyeY,           // left eye
            cx + eyeDx, eyeY,           // right eye
            cx, noseBottom,             // nose tip
            cx - SIZE * 0.055f, mouthY, // left mouth corner
            cx + SIZE * 0.055f, mouthY  // right mouth corner
        )
        c.setBitmap(null)
        return bmp to kps
    }
}

/**
 * Decodes one frame from a content URI, with five landmarks, for the lab inspectors.
 *
 * Kept here rather than in each lab tool so the two tools cannot disagree about which frame
 * they are looking at. Returns null rather than throwing when the URI is not a readable
 * video, because "nothing to inspect" is a normal answer.
 */
fun frameFromUri(
    context: android.content.Context,
    uriString: String?,
    isImage: Boolean = false
): Pair<android.graphics.Bitmap, FloatArray>? {
    if (uriString.isNullOrBlank()) return null
    if (isImage) {
        // Studio hands over a file path, not a content URI.
        return try {
            val bmp0 = android.graphics.BitmapFactory.decodeFile(uriString)
                ?: android.graphics.BitmapFactory.decodeFile(
                    java.io.File(android.net.Uri.parse(uriString).path ?: "").absolutePath
                )
                ?: return null
            val rgb = bmp0.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            rgb to (LabProbe.syntheticFace()?.second ?: syntheticKps(rgb.width, rgb.height))
        } catch (_: Throwable) {
            null
        }
    }
    return try {
        val uri = android.net.Uri.parse(uriString)
        val retriever = android.media.MediaMetadataRetriever()
        retriever.setDataSource(context, uri)
        val frame = retriever.getFrameAtTime(0) ?: run {
            retriever.release()
            return null
        }
        retriever.release()
        val rgb = frame.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        // The lab already ships a synthetic face generator; reuse its landmark shape so the
        // inspector and the self-test place a face identically.
        val kps = LabProbe.syntheticFace()?.second ?: syntheticKps(rgb.width, rgb.height)
        rgb to kps
    } catch (_: Throwable) {
        null
    }
}

/** Fallback landmarks: a plausible face box centred in the frame. */
internal fun syntheticKps(w: Int, h: Int): FloatArray {
    val cx = w / 2f
    val cy = h / 2f
    val r = minOf(w, h) / 4f
    return floatArrayOf(
        cx - r * 0.6f, cy - r * 0.3f,
        cx + r * 0.6f, cy - r * 0.3f,
        cx, cy + r * 0.1f,
        cx - r * 0.5f, cy + r * 0.7f,
        cx + r * 0.5f, cy + r * 0.7f
    )
}
