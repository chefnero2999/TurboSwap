package com.neroturbo.swap.v2

import android.content.Context
import android.graphics.ImageFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Read-only video inspection; identifiers and filenames never leave the process. */
internal data class V2VideoInfo(val width: Int, val height: Int, val rotation: Int, val durationUs: Long,
                                val hasAudio: Boolean, val codec: String?, val nominalFps: Double?)
internal class V2DecodedFrame(val pixels: IntArray, val width: Int, val height: Int, val ptsUs: Long) : AutoCloseable {
    override fun close() { pixels.fill(0) }
}

/** Local aggregate diagnostics only; all values are subsets of decode/other, not extra elapsed time. */
internal class V2DecodeTimings {
    var yuvConversionNs = 0L
    var codecWaitNs = 0L
    var frameClearNs = 0L
}

/** Single-frame bounded decoder used by the separate experimental V2 video job. */
internal object V2VideoDecoder {
    private fun selected(extractor: MediaExtractor): Pair<Int, V2VideoInfo> {
        var video = -1; var audio = false
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("video/") && video < 0) video = i
            if (mime.startsWith("audio/")) audio = true
        }
        check(video >= 0) { "No video track" }
        val format = extractor.getTrackFormat(video)
        val w = format.getInteger(MediaFormat.KEY_WIDTH); val h = format.getInteger(MediaFormat.KEY_HEIGHT)
        val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
        val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
        require(w > 0 && h > 0 && w.toLong() * h <= 12_000_000 && rotation in listOf(0, 90, 180, 270) && duration >= 0) { "Unsupported video dimensions or rotation" }
        val mime = format.getString(MediaFormat.KEY_MIME)?.takeIf { it.matches(Regex("video/[A-Za-z0-9._+-]{1,48}")) }
        val fps = try {
            if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) format.getNumber(MediaFormat.KEY_FRAME_RATE)?.toDouble()?.takeIf { it.isFinite() && it > 0 } else null
        } catch (_: RuntimeException) { null }
        return video to V2VideoInfo(w, h, rotation, duration, audio, mime, fps)
    }

    suspend fun inspect(context: Context, uri: Uri): V2VideoInfo = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "Only locally selected videos are supported" }
        val extractor = MediaExtractor()
        try { extractor.setDataSource(context, uri, null); selected(extractor).second }
        finally { extractor.release() }
    }

    /**
     * Inspection that explains itself, for the picker only.
     *
     * `inspect()` throws a bare string per failure and the caller flattened every one of them
     * into "Could not use this video". This returns the reason instead, so a rejection names
     * the property of the file that caused it.
     */
    suspend fun inspectExplained(context: Context, uri: Uri): Pair<V2VideoInfo?, String?> =
        withContext(Dispatchers.IO) {
            if (uri.scheme != "content") {
                return@withContext null to
                    "Only videos chosen from the system picker can be used."
            }
            val extractor = MediaExtractor()
            try {
                try {
                    extractor.setDataSource(context, uri, null)
                } catch (_: Throwable) {
                    return@withContext null to
                        "This file could not be opened. If it is on a memory card or a cloud " +
                        "location that is offline, copy it to the phone first."
                }
                var video = -1
                var audio = false
                var mime: String? = null
                for (i in 0 until extractor.trackCount) {
                    val m = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                    if (m.startsWith("video/") && video < 0) { video = i; mime = m }
                    if (m.startsWith("audio/")) audio = true
                }
                if (video < 0) {
                    return@withContext null to V2VideoReject.inspect(
                        0, 0, 0, 0L, hasVideoTrack = false, mime = null
                    ).message
                }
                val format = extractor.getTrackFormat(video)
                val w = format.getInteger(MediaFormat.KEY_WIDTH)
                val h = format.getInteger(MediaFormat.KEY_HEIGHT)
                val rotation =
                    if (format.containsKey(MediaFormat.KEY_ROTATION)) format.getInteger(MediaFormat.KEY_ROTATION) else 0
                val duration =
                    if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
                val named = mime?.takeIf { it.matches(Regex("video/[A-Za-z0-9._+-]{1,48}")) }
                val verdict = V2VideoReject.inspect(w, h, rotation, duration, true, named)
                if (!verdict.ok) return@withContext null to verdict.message
                val fps = try {
                    if (format.containsKey(MediaFormat.KEY_FRAME_RATE))
                        format.getNumber(MediaFormat.KEY_FRAME_RATE)?.toDouble()?.takeIf { it.isFinite() && it > 0 }
                    else null
                } catch (_: RuntimeException) { null }
                V2VideoInfo(w, h, rotation, duration, audio, named, fps) to null
            } catch (_: Throwable) {
                // A container the platform cannot parse at all. Worth saying plainly rather
                // than blaming the user's choice.
                null to
                    "Android cannot read this file's format. Converting it to H.264 MP4 usually " +
                    "solves it."
            } finally {
                extractor.release()
            }
        }

    /** Frame is borrowed for callback only; consumer must copy if retaining it. PTS is original microseconds. */
    suspend fun decode(context: Context, uri: Uri, onInfo: suspend (V2VideoInfo) -> Unit,
                       timings: V2DecodeTimings? = null, onFrame: suspend (V2DecodedFrame) -> Unit) {
        require(uri.scheme == "content") { "Only locally selected videos are supported" }
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var started = false
        try {
            extractor.setDataSource(context, uri, null)
            val (track, info) = selected(extractor)
            onInfo(info)
            currentCoroutineContext().ensureActive()
            val format = extractor.getTrackFormat(track)
            val mime = checkNotNull(format.getString(MediaFormat.KEY_MIME))
            // Decode to unrotated CPU-accessible YUV. Rotation is applied exactly once below.
            format.setInteger(MediaFormat.KEY_ROTATION, 0)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            extractor.selectTrack(track)
            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(format, null, null, 0)
            codec.start(); started = true
            var inputDone = false; var outputDone = false; var lastPts = -1L; var idle = 0
            var colorFormat = format
            val outputInfo = MediaCodec.BufferInfo()
            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                var madeProgress = false
                if (!inputDone) {
                    val waitStart = if (timings != null) System.nanoTime() else 0L
                    val index = codec.dequeueInputBuffer(10_000)
                    if (timings != null) timings.codecWaitNs += System.nanoTime() - waitStart
                    if (index >= 0) {
                        val buffer = checkNotNull(codec.getInputBuffer(index)); buffer.clear()
                        val size = extractor.sampleSize
                        if (size < 0) {
                            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            check(size <= buffer.capacity() && extractor.sampleTime >= 0) { "Unsupported video sample" }
                            check(extractor.sampleFlags and (MediaExtractor.SAMPLE_FLAG_ENCRYPTED or MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) == 0) { "Protected or partial samples are unsupported" }
                            val read = extractor.readSampleData(buffer, 0)
                            check(read >= 0 && read.toLong() == size) { "Video sample read failed" }
                            codec.queueInputBuffer(index, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                        madeProgress = true
                    }
                }
                val outputWaitStart = if (timings != null) System.nanoTime() else 0L
                val outputIndex = codec.dequeueOutputBuffer(outputInfo, 10_000)
                if (timings != null) timings.codecWaitNs += System.nanoTime() - outputWaitStart
                when (val index = outputIndex) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { colorFormat = codec.outputFormat; madeProgress = true }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (index >= 0) {
                        madeProgress = true
                        try {
                            val eos = outputInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            if (outputInfo.size > 0 && outputInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                val pts = outputInfo.presentationTimeUs
                                check(pts >= 0 && pts > lastPts) { "Non-monotonic video timestamps" }
                                val image = checkNotNull(codec.getOutputImage(index)) { "Decoder does not provide readable frames" }
                                val converted = try {
                                    check(image.format == ImageFormat.YUV_420_888 && image.planes.size == 3) { "Unsupported decoded pixel format" }
                                    fun colorValue(key: String): Int = when {
                                        colorFormat.containsKey(key) -> colorFormat.getInteger(key)
                                        format.containsKey(key) -> format.getInteger(key)
                                        else -> 0
                                    }
                                    val transfer = colorValue(MediaFormat.KEY_COLOR_TRANSFER)
                                    check(transfer != MediaFormat.COLOR_TRANSFER_ST2084 && transfer != MediaFormat.COLOR_TRANSFER_HLG) { "HDR video is not supported" }
                                    val standard = colorValue(MediaFormat.KEY_COLOR_STANDARD)
                                    val matrix = when (standard) {
                                        0, MediaFormat.COLOR_STANDARD_BT601_PAL, MediaFormat.COLOR_STANDARD_BT601_NTSC -> V2Yuv420.Matrix.BT601
                                        MediaFormat.COLOR_STANDARD_BT709 -> V2Yuv420.Matrix.BT709
                                        else -> error("Unsupported video color standard")
                                    }
                                    val range = colorValue(MediaFormat.KEY_COLOR_RANGE)
                                    check(range == 0 || range == MediaFormat.COLOR_RANGE_FULL || range == MediaFormat.COLOR_RANGE_LIMITED) { "Unsupported video color range" }
                                    val p = image.planes; val crop = image.cropRect
                                    fun plane(i: Int) = V2Yuv420.Plane(p[i].buffer, p[i].rowStride, p[i].pixelStride)
                                    val start = if (timings != null) System.nanoTime() else 0L
                                    try {
                                        V2Yuv420.convert(plane(0), plane(1), plane(2), image.width, image.height,
                                            crop.left, crop.top, crop.right, crop.bottom, info.rotation, matrix, range == MediaFormat.COLOR_RANGE_FULL)
                                    } finally {
                                        if (timings != null) timings.yuvConversionNs += System.nanoTime() - start
                                    }
                                } finally { image.close() }
                                val frame = V2DecodedFrame(converted.pixels, converted.width, converted.height, pts)
                                try {
                                    currentCoroutineContext().ensureActive()
                                    onFrame(frame)
                                } finally {
                                    val start = if (timings != null) System.nanoTime() else 0L
                                    frame.close()
                                    if (timings != null) timings.frameClearNs += System.nanoTime() - start
                                }
                                lastPts = pts
                            }
                            if (eos) outputDone = true
                        } finally { codec.releaseOutputBuffer(index, false) }
                    }
                }
                if (madeProgress) idle = 0 else check(++idle < 2000) { "Video decoder stalled" }
            }
            check(lastPts >= 0) { "Video has no decodable frames" }
        } finally {
            if (started) try { decoder?.stop() } catch (_: Exception) { }
            try { decoder?.release() } catch (_: Exception) { }
            extractor.release()
        }
    }
}
