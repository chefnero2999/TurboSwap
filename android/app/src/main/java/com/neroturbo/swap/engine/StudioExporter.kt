package com.neroturbo.swap.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min

object StudioExporter {

    /**
     * S46/S47: Avatar (1:1 circle-friendly) or Passport (2x2" 600x600 / 35x45mm) centered on KPS5 face.
     */
    fun exportAvatarOrPassport(bmp: Bitmap, kps5: FloatArray?, isPassport: Boolean, outFile: File): Boolean {
        return try {
            val outW = if (isPassport) 600 else 1024
            val outH = if (isPassport) 600 else 1024
            val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(if (isPassport) Color.WHITE else Color.BLACK)

            val cx = if (kps5 != null && kps5.size >= 6) (kps5[0] + kps5[2] + kps5[4]) / 3f else bmp.width * 0.5f
            val cy = if (kps5 != null && kps5.size >= 6) (kps5[1] + kps5[3] + kps5[5]) / 3f else bmp.height * 0.45f
            val span = if (kps5 != null && kps5.size >= 4) {
                kotlin.math.hypot((kps5[2] - kps5[0]).toDouble(), (kps5[3] - kps5[1]).toDouble()).toFloat() * 3.8f
            } else min(bmp.width, bmp.height) * 0.85f
            val half = max(64f, span * (if (isPassport) 0.65f else 0.55f))
            val srcRect = Rect(
                (cx - half).toInt().coerceIn(0, bmp.width - 2),
                (cy - half * 0.9f).toInt().coerceIn(0, bmp.height - 2),
                (cx + half).toInt().coerceIn(2, bmp.width),
                (cy + half * 1.1f).toInt().coerceIn(2, bmp.height)
            )
            canvas.drawBitmap(bmp, srcRect, Rect(0, 0, outW, outH), Paint(Paint.FILTER_BITMAP_FLAG))
            FileOutputStream(outFile).use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            out.recycle()
            outFile.exists()
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * S48: Side-by-Side (Before | After) or 2x2 Grid Collage.
     */
    fun exportCollage(origBmp: Bitmap, swapBmp: Bitmap, isGrid2x2: Boolean, outFile: File): Boolean {
        return try {
            val cellW = 720
            val cellH = ((swapBmp.height.toFloat() / max(1, swapBmp.width)) * cellW).toInt().coerceIn(480, 1280)
            val outW = cellW * 2
            val outH = if (isGrid2x2) cellH * 2 else cellH
            val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.drawColor(Color.rgb(14, 16, 22))
            val p = Paint(Paint.FILTER_BITMAP_FLAG)
            c.drawBitmap(origBmp, null, Rect(0, 0, cellW, cellH), p)
            c.drawBitmap(swapBmp, null, Rect(cellW, 0, cellW * 2, cellH), p)
            if (isGrid2x2) {
                // Bottom row: zoomed face crop comparison
                val r = Rect(swapBmp.width / 5, swapBmp.height / 8, (swapBmp.width * 4) / 5, (swapBmp.height * 4) / 5)
                c.drawBitmap(origBmp, r, Rect(0, cellH, cellW, cellH * 2), p)
                c.drawBitmap(swapBmp, r, Rect(cellW, cellH, cellW * 2, cellH * 2), p)
            }
            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 28f
                setShadowLayer(4f, 0f, 2f, Color.BLACK)
            }
            c.drawText("BEFORE", 24f, 44f, labelPaint)
            c.drawText("AFTER · TURBOSWAP", cellW + 24f, 44f, labelPaint)
            FileOutputStream(outFile).use { out.compress(Bitmap.CompressFormat.JPEG, 94, it) }
            out.recycle()
            outFile.exists()
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * S50: Transparent PNG Sticker cutout centered on the swapped head/shoulders.
     */
    fun exportStickerPng(bmp: Bitmap, kps5: FloatArray?, outFile: File): Boolean {
        return try {
            val sz = 512
            val out = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val cx = if (kps5 != null && kps5.size >= 6) (kps5[0] + kps5[2] + kps5[4]) / 3f else bmp.width * 0.5f
            val cy = if (kps5 != null && kps5.size >= 6) (kps5[1] + kps5[3] + kps5[5]) / 3f else bmp.height * 0.45f
            val half = if (kps5 != null && kps5.size >= 4) {
                kotlin.math.hypot((kps5[2] - kps5[0]).toDouble(), (kps5[3] - kps5[1]).toDouble()).toFloat() * 1.95f
            } else min(bmp.width, bmp.height) * 0.42f

            val cropRect = Rect(
                (cx - half).toInt().coerceIn(0, bmp.width - 2),
                (cy - half * 1.05f).toInt().coerceIn(0, bmp.height - 2),
                (cx + half).toInt().coerceIn(2, bmp.width),
                (cy + half * 1.15f).toInt().coerceIn(2, bmp.height)
            )
            // Soft oval mask with subtle white sticker outline
            val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            canvas.drawOval(RectF(20f, 16f, sz - 20f, sz - 16f), maskPaint)
            maskPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(bmp, cropRect, Rect(0, 0, sz, sz), maskPaint)

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 10f
                color = Color.WHITE
            }
            canvas.drawOval(RectF(20f, 16f, sz - 20f, sz - 16f), borderPaint)
            FileOutputStream(outFile).use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            out.recycle()
            outFile.exists()
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * S49: 3-second animated Wipe Reveal MP4 (Before -> After).
     */
    fun exportWipeRevealMp4(origBmp: Bitmap, swapBmp: Bitmap, outFile: File): Boolean {
        val w = ((swapBmp.width.coerceAtMost(1080)) / 16) * 16
        val h = (((swapBmp.height * w) / max(1, swapBmp.width)) / 16) * 16
        if (w < 64 || h < 64) return false

        return try {
            val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = encoder.createInputSurface()
            encoder.start()

            val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIdx = -1
            var muxStarted = false
            val info = MediaCodec.BufferInfo()

            val origScaled = Bitmap.createScaledBitmap(origBmp, w, h, true)
            val swapScaled = Bitmap.createScaledBitmap(swapBmp, w, h, true)
            val frameBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(frameBmp)
            val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0, 229, 195)
                strokeWidth = 5f
            }

            // Simple Canvas lockCanvas -> surface rendering (guaranteed supported on all API 30+ hardware encoders!)
            val totalFrames = 90
            for (f in 0 until totalFrames) {
                val t = f.toFloat() / (totalFrames - 1).toFloat()
                // Ping-pong sweep: 0 -> 1 -> 0.5
                val split = if (t < 0.5f) (t * 2f) else (1f - (t - 0.5f) * 1.0f)
                val splitX = (split * w).toInt().coerceIn(0, w)
                canvas.drawBitmap(origScaled, 0f, 0f, null)
                if (splitX > 0) {
                    val r = Rect(0, 0, splitX, h)
                    canvas.drawBitmap(swapScaled, r, r, null)
                }
                canvas.drawLine(splitX.toFloat(), 0f, splitX.toFloat(), h.toFloat(), linePaint)

                val sc = surface.lockHardwareCanvas()
                sc.drawBitmap(frameBmp, 0f, 0f, null)
                surface.unlockCanvasAndPost(sc)

                while (true) {
                    val outIdx = encoder.dequeueOutputBuffer(info, 2000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            trackIdx = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxStarted = true
                        }
                        outIdx >= 0 -> {
                            val ob = encoder.getOutputBuffer(outIdx)!!
                            if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && muxStarted) {
                                ob.position(info.offset)
                                ob.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIdx, ob, info)
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                        }
                        else -> break
                    }
                }
            }
            encoder.signalEndOfInputStream()
            while (true) {
                val outIdx = encoder.dequeueOutputBuffer(info, 10000)
                if (outIdx >= 0) {
                    val ob = encoder.getOutputBuffer(outIdx)!!
                    if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && muxStarted) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        muxer.writeSampleData(trackIdx, ob, info)
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) break
            }

            try { encoder.stop(); encoder.release(); surface.release() } catch (_: Throwable) {}
            try { if (muxStarted) muxer.stop(); muxer.release() } catch (_: Throwable) {}
            origScaled.recycle(); swapScaled.recycle(); frameBmp.recycle()
            outFile.exists() && outFile.length() > 1000
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * S55: Batch Contact-Sheet grid JPG of all swapped target slots.
     */
    fun exportBatchContactSheet(bitmaps: List<Bitmap>, outFile: File): Boolean {
        if (bitmaps.isEmpty()) return false
        return try {
            val cols = if (bitmaps.size <= 2) bitmaps.size else if (bitmaps.size <= 4) 2 else 3
            val rows = (bitmaps.size + cols - 1) / cols
            val cell = 420
            val pad = 16
            val outW = cols * cell + (cols + 1) * pad
            val outH = rows * cell + (rows + 1) * pad
            val sheet = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val c = Canvas(sheet)
            c.drawColor(Color.rgb(12, 14, 20))
            val p = Paint(Paint.FILTER_BITMAP_FLAG)
            bitmaps.forEachIndexed { idx, bmp ->
                val col = idx % cols
                val row = idx / cols
                val x0 = pad + col * (cell + pad)
                val y0 = pad + row * (cell + pad)
                c.drawBitmap(bmp, null, Rect(x0, y0, x0 + cell, y0 + cell), p)
            }
            FileOutputStream(outFile).use { sheet.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            sheet.recycle()
            outFile.exists()
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * S56: Batch ZIP export of all swapped files.
     */
    fun exportBatchZip(files: List<File>, outZip: File): Boolean {
        if (files.isEmpty()) return false
        return try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(outZip))).use { zos ->
                val buf = ByteArray(16384)
                files.forEachIndexed { idx, f ->
                    if (f.exists()) {
                        zos.putNextEntry(ZipEntry("swap_${idx + 1}_${f.name}"))
                        FileInputStream(f).use { fis ->
                            while (true) {
                                val r = fis.read(buf)
                                if (r <= 0) break
                                zos.write(buf, 0, r)
                            }
                        }
                        zos.closeEntry()
                    }
                }
            }
            outZip.exists() && outZip.length() > 100
        } catch (_: Throwable) {
            false
        }
    }
}
