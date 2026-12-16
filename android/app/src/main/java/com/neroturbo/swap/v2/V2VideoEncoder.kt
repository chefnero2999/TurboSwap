package com.neroturbo.swap.v2

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.view.Surface
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer

/** Experimental AVC encoder and original-audio remux; all methods must use one EGL thread. */
internal class V2VideoEncoder(private val context: Context, private val inputUri: Uri, private val file: File,
                              private val width: Int, private val height: Int) : AutoCloseable {
    private var codec: MediaCodec? = null
    private var input: Surface? = null
    private var egl: V2EncoderSurface? = null
    private var muxer: MediaMuxer? = null
    private var audioExtractor: MediaExtractor? = null
    private var codecStarted = false
    private var muxerStarted = false
    private var completed = false
    private var videoTrack = -1
    private var audioTrack = -1
    private var audioInputTrack = -1
    private var audioFormat: MediaFormat? = null
    private var firstRawPts = -1L
    private var lastRawPts = -1L
    private var lastDelta = 33_333L
    private var lastEncodedPts = -1L
    private var frames = 0
    var audioSamplesWritten: Int = 0
        private set
    private val outputInfo = MediaCodec.BufferInfo()
    private var reusableBitmap: Bitmap? = null
    /** Based on input presentation times, not a substitute for a playback/sync check. */
    val outputDurationUs: Long get() = if (firstRawPts < 0 || lastRawPts < 0) 0L else
        ((lastRawPts - firstRawPts) + lastDelta).coerceAtLeast(0L)

    init {
        try {
            require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0 && width.toLong() * height <= 12_000_000) { "Unsupported output dimensions" }
            require(inputUri.scheme == "content")
            audioExtractor = MediaExtractor()
            checkNotNull(audioExtractor).setDataSource(context, inputUri, null)
            for (i in 0 until checkNotNull(audioExtractor).trackCount) {
                val fmt = checkNotNull(audioExtractor).getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { audioInputTrack = i; audioFormat = fmt; break }
            }
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, (width.toLong() * height * 5L).coerceIn(2_500_000L, 16_000_000L).toInt())
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            checkNotNull(codec).configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            input = checkNotNull(codec).createInputSurface()
            checkNotNull(codec).start(); codecStarted = true
            egl = V2EncoderSurface(checkNotNull(input), width, height)
            muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } catch (t: Throwable) { close(); throw t }
    }

    suspend fun write(frame: V2VideoFrame) {
        currentCoroutineContext().ensureActive()
        require(frame.width == width && frame.height == height && frame.pixels.size == width * height)
        require(frame.ptsUs >= 0 && (lastRawPts < 0 || frame.ptsUs > lastRawPts))
        if (firstRawPts < 0) firstRawPts = frame.ptsUs
        if (lastRawPts >= 0) lastDelta = (frame.ptsUs - lastRawPts).coerceIn(1, 250_000)
        drain(false)
        val bitmap = reusableBitmap ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { reusableBitmap = it }
        bitmap.setPixels(frame.pixels, 0, width, 0, 0, width, height)
        checkNotNull(egl).draw(bitmap, frame.ptsUs - firstRawPts)
        lastRawPts = frame.ptsUs; frames++
        drain(false)
    }

    private suspend fun drain(end: Boolean) {
        val enc = checkNotNull(codec)
        if (end) enc.signalEndOfInputStream()
        var empty = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val index = enc.dequeueOutputBuffer(outputInfo, if (end) 10_000 else 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!end) return
                    check(++empty < 2400) { "Encoder stalled" }
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    check(!muxerStarted) { "Encoder format changed twice" }
                    val mx = checkNotNull(muxer)
                    videoTrack = mx.addTrack(enc.outputFormat)
                    audioFormat?.let { audioTrack = mx.addTrack(it) } // fail rather than silently discard audio
                    mx.start(); muxerStarted = true; empty = 0
                }
                index >= 0 -> {
                    try {
                        val flags = outputInfo.flags
                        if (flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && outputInfo.size > 0) {
                            check(muxerStarted && outputInfo.presentationTimeUs >= 0 && outputInfo.presentationTimeUs > lastEncodedPts) { "Invalid encoded timestamps" }
                            val buffer = checkNotNull(enc.getOutputBuffer(index))
                            buffer.position(outputInfo.offset); buffer.limit(outputInfo.offset + outputInfo.size)
                            checkNotNull(muxer).writeSampleData(videoTrack, buffer, outputInfo)
                            lastEncodedPts = outputInfo.presentationTimeUs
                        }
                        empty = 0
                        if (flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    } finally { enc.releaseOutputBuffer(index, false) }
                }
            }
        }
    }

    suspend fun finish() {
        check(frames >= 2) { "At least two video frames are required" }
        drain(true)
        check(muxerStarted && lastEncodedPts >= 0) { "Video encoding failed" }
        if (audioInputTrack >= 0) {
            val extractor = checkNotNull(audioExtractor); extractor.selectTrack(audioInputTrack)
            extractor.seekTo(firstRawPts, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var buffer = ByteBuffer.allocateDirect(4096)
            val sample = MediaCodec.BufferInfo()
            var previous = -1L
            val endPts = if (lastRawPts <= Long.MAX_VALUE - lastDelta) lastRawPts + lastDelta else Long.MAX_VALUE
            while (true) {
                currentCoroutineContext().ensureActive()
                val size = extractor.sampleSize
                if (size < 0) break
                val pts = extractor.sampleTime
                if (pts < firstRawPts) { extractor.advance(); continue }
                if (pts >= endPts) break
                check(size <= 4L * 1024 * 1024 && pts > previous) { "Unsupported audio sample" }
                val flags = extractor.sampleFlags
                check(flags and (MediaExtractor.SAMPLE_FLAG_ENCRYPTED or MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) == 0) { "Protected or partial audio is unsupported" }
                if (buffer.capacity().toLong() < size) buffer = ByteBuffer.allocateDirect(size.toInt())
                buffer.clear(); val read = extractor.readSampleData(buffer, 0)
                check(read >= 0 && read.toLong() == size) { "Audio read failed" }
                sample.set(0, read, pts - firstRawPts, if (flags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                checkNotNull(muxer).writeSampleData(audioTrack, buffer, sample)
                audioSamplesWritten++
                previous = pts; extractor.advance()
            }
            check(audioSamplesWritten > 0) { "No audio samples overlap the rendered video" }
        }
        currentCoroutineContext().ensureActive()
        checkNotNull(muxer).stop(); muxerStarted = false
        completed = true
    }

    override fun close() {
        reusableBitmap?.recycle(); reusableBitmap = null
        try { egl?.close() } catch (_: Exception) { }; egl = null
        try { input?.release() } catch (_: Exception) { }; input = null
        if (codecStarted) try { codec?.stop() } catch (_: Exception) { }
        codecStarted = false
        try { codec?.release() } catch (_: Exception) { }; codec = null
        if (muxerStarted) try { muxer?.stop() } catch (_: Exception) { }
        muxerStarted = false
        try { muxer?.release() } catch (_: Exception) { }; muxer = null
        try { audioExtractor?.release() } catch (_: Exception) { }; audioExtractor = null
        if (!completed) file.delete()
    }
}
