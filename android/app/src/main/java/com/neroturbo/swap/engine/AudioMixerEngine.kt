package com.neroturbo.swap.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class AudioMixOptions(
    val originalVolume: Float = 1.0f, // 0..1.5
    val bgmUri: String? = null,
    val bgmVolume: Float = 0.35f,
    val autoDucking: Boolean = true,
    val speed: Float = 1.0f,          // 0.5..2.0
    val eqBass: Float = 0.0f,         // -1..1
    val eqMid: Float = 0.0f,          // -1..1
    val eqTreble: Float = 0.0f,       // -1..1
    val voiceFx: String = "none"      // "none" | "deep" | "bright" | "podcast"
)

/**
 * Native MediaCodec PCM audio decoder/mixer/time-stretcher/AAC encoder.
 * Zero FFmpeg dependency — powers timeline waveforms, BGM mixing + ducking,
 * EQ, voice FX, and pitch-friendly speed changes.
 */
object AudioMixerEngine {

    fun extractWaveformPeaks(context: Context, uri: Uri, bars: Int = 120): List<Double> {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            var trackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    trackIdx = i; format = f; break
                }
            }
            if (trackIdx < 0 || format == null) return List(bars) { 0.05 }
            extractor.selectTrack(trackIdx)
            val durUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return List(bars) { 0.1 }
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val peaks = DoubleArray(bars)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var safetyFrames = 0
            while (!outputDone && safetyFrames < 2500) {
                safetyFrames++
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(4000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val sz = extractor.readSampleData(buf, 0)
                        if (sz < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sz, extractor.sampleTime, 0)
                            extractor.advance()
                            // Sample sparsely across long videos for <250ms waveform scan
                            if (durUs > 8_000_000L) {
                                extractor.seekTo(extractor.sampleTime + durUs / (bars * 2), MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                            }
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 4000)
                if (outIdx >= 0) {
                    if (info.size > 0 && durUs > 0) {
                        val outBuf = codec.getOutputBuffer(outIdx)!!
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val sb = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        var maxAbs = 0
                        val step = max(1, sb.remaining() / 64)
                        var idx = 0
                        while (idx < sb.remaining()) {
                            val v = abs(sb.get(idx).toInt())
                            if (v > maxAbs) maxAbs = v
                            idx += step
                        }
                        val bin = ((info.presentationTimeUs.toDouble() / durUs.toDouble()) * (bars - 1)).toInt().coerceIn(0, bars - 1)
                        val norm = (maxAbs / 32768.0).coerceIn(0.04, 1.0)
                        if (norm > peaks[bin]) peaks[bin] = norm
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                }
            }
            try { codec.stop(); codec.release() } catch (_: Throwable) {}
            peaks.map { if (it < 0.04) 0.06 else it }
        } catch (_: Throwable) {
            List(bars) { 0.1 }
        } finally {
            try { extractor.release() } catch (_: Throwable) {}
        }
    }

    private data class PcmData(val samples: ShortArray, val sampleRate: Int, val channels: Int)

    private fun decodeToMono44100(context: Context, uri: Uri, startUs: Long, endUs: Long): PcmData? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            var trackIdx = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    trackIdx = i; format = f; break
                }
            }
            if (trackIdx < 0 || format == null) return null
            extractor.selectTrack(trackIdx)
            if (startUs > 0) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            val srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val srcCh = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val outList = ArrayList<Short>(44100 * 10)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val targetRate = 44100
            val ratio = srcRate.toDouble() / targetRate.toDouble()
            var fracPos = 0.0

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val sz = extractor.readSampleData(buf, 0)
                        val pts = extractor.sampleTime
                        if (sz < 0 || (endUs > 0 && pts > endUs)) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sz, pts, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 5000)
                if (outIdx >= 0) {
                    if (info.size > 0) {
                        val buf = codec.getOutputBuffer(outIdx)!!
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val sb = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val frames = sb.remaining() / max(1, srcCh)
                        while (fracPos < frames - 1) {
                            val f0 = fracPos.toInt()
                            val t = (fracPos - f0).toFloat()
                            var s0 = 0f
                            var s1 = 0f
                            for (c in 0 until srcCh) {
                                s0 += sb.get(f0 * srcCh + c)
                                s1 += sb.get((f0 + 1) * srcCh + c)
                            }
                            s0 /= srcCh; s1 /= srcCh
                            outList.add((s0 + (s1 - s0) * t).toInt().coerceIn(-32768, 32767).toShort())
                            fracPos += ratio
                        }
                        fracPos -= frames
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                }
            }
            try { codec.stop(); codec.release() } catch (_: Throwable) {}
            PcmData(outList.toShortArray(), targetRate, 1)
        } catch (_: Throwable) {
            null
        } finally {
            try { extractor.release() } catch (_: Throwable) {}
        }
    }

    /**
     * Builds a mixed, speed-adjusted, EQ'd AAC-in-MP4 track file (`outAudioMp4`) ready for MediaMuxer.
     */
    fun processAndEncodeAudioTrack(
        context: Context,
        videoUri: Uri,
        startUs: Long,
        endUs: Long,
        targetDurationUs: Long,
        opts: AudioMixOptions,
        outAudioMp4: File,
        extraClips: List<Triple<Uri, Long, Long>> = emptyList()
    ): Boolean {
        val rate = 44100
        var orig = if (opts.originalVolume > 0.01f) decodeToMono44100(context, videoUri, startUs, endUs) else null
        if (opts.originalVolume > 0.01f && extraClips.isNotEmpty()) {
            val combined = ArrayList<Short>(44100 * 15)
            val mainDurSamples = (((endUs - startUs).coerceAtLeast(0L) / 1_000_000.0) * rate).toInt()
            if (orig != null && orig.samples.isNotEmpty()) {
                for (s in orig.samples) combined.add(s)
                if (orig.samples.size < mainDurSamples) {
                    repeat(mainDurSamples - orig.samples.size) { combined.add(0) }
                }
            } else {
                repeat(mainDurSamples) { combined.add(0) }
            }
            for ((clipUri, cStart, cEnd) in extraClips) {
                val cPcm = decodeToMono44100(context, clipUri, cStart, cEnd)
                val cDurSamples = (((cEnd - cStart).coerceAtLeast(0L) / 1_000_000.0) * rate).toInt()
                if (cPcm != null && cPcm.samples.isNotEmpty()) {
                    for (s in cPcm.samples) combined.add(s)
                    if (cPcm.samples.size < cDurSamples) {
                        repeat(cDurSamples - cPcm.samples.size) { combined.add(0) }
                    }
                } else {
                    repeat(cDurSamples) { combined.add(0) }
                }
            }
            if (combined.isNotEmpty()) {
                orig = PcmData(combined.toShortArray(), rate, 1)
            }
        }
        val bgm = opts.bgmUri?.let {
            try { decodeToMono44100(context, Uri.parse(it), 0L, 0L) } catch (_: Throwable) { null }
        }
        if (orig == null && bgm == null) return false

        val outLen = ((targetDurationUs / 1_000_000.0) * rate).toInt().coerceAtLeast(1024)
        val mixed = ShortArray(outLen)

        // Speed-adjust original PCM via overlapped WSOLA-lite windowing (preserves pitch!)
        val spd = opts.speed.coerceIn(0.5f, 2.0f)
        val stretchedOrig = if (orig != null && orig.samples.isNotEmpty()) {
            if (abs(spd - 1.0f) < 0.02f) {
                orig.samples
            } else {
                val res = ShortArray(outLen)
                val win = 1024
                val half = win / 2
                var outPos = 0
                var inPos = 0.0
                while (outPos < outLen - win) {
                    val iBase = inPos.toInt().coerceIn(0, max(0, orig.samples.size - win))
                    for (j in 0 until win) {
                        val w = (0.5f - 0.5f * cos(2.0 * PI * j / win)).toFloat()
                        val idx = min(orig.samples.size - 1, iBase + j)
                        res[outPos + j] = (res[outPos + j] + orig.samples[idx] * w).toInt().coerceIn(-32768, 32767).toShort()
                    }
                    outPos += half
                    inPos += half * spd
                    if (inPos >= orig.samples.size - 1) break
                }
                res
            }
        } else ShortArray(0)

        // Simple 1-pole low-pass + high-pass for 3-band EQ + Voice FX
        var lpState = 0f
        var hpState = 0f
        var prevIn = 0f
        val bassGain = 1.0f + opts.eqBass * 0.65f + (if (opts.voiceFx == "deep") 0.55f else 0f)
        val midGain = 1.0f + opts.eqMid * 0.50f + (if (opts.voiceFx == "podcast") 0.25f else 0f)
        val trebGain = 1.0f + opts.eqTreble * 0.65f + (if (opts.voiceFx == "bright") 0.55f else 0f)

        for (i in 0 until outLen) {
            val origSample = if (i < stretchedOrig.size) stretchedOrig[i].toFloat() * opts.originalVolume else 0f
            // Simple BGM auto-ducking whenever dialogue energy is high
            val duck = if (opts.autoDucking && abs(origSample) > 1800f) 0.35f else 1.0f
            val bgmSample = if (bgm != null && bgm.samples.isNotEmpty()) {
                bgm.samples[i % bgm.samples.size].toFloat() * opts.bgmVolume * duck
            } else 0f

            val raw = origSample + bgmSample
            lpState += 0.08f * (raw - lpState)
            hpState = 0.85f * (hpState + raw - prevIn)
            prevIn = raw
            val mid = raw - lpState - hpState
            val eqd = lpState * bassGain + mid * midGain + hpState * trebGain
            mixed[i] = eqd.toInt().coerceIn(-32768, 32767).toShort()
        }

        // Encode Mono PCM -> AAC-LC MP4 via MediaCodec + MediaMuxer
        return try {
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            val muxer = MediaMuxer(outAudioMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIndex = -1
            var muxStarted = false
            val info = MediaCodec.BufferInfo()
            var sampleCursor = 0
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inIdx = encoder.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        val buf = encoder.getInputBuffer(inIdx)!!
                        buf.clear()
                        val maxSamples = min(1024, outLen - sampleCursor)
                        if (maxSamples <= 0) {
                            encoder.queueInputBuffer(inIdx, 0, 0, (sampleCursor * 1_000_000L) / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val bb = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            bb.put(mixed, sampleCursor, maxSamples)
                            val ptsUs = (sampleCursor * 1_000_000L) / rate
                            encoder.queueInputBuffer(inIdx, 0, maxSamples * 2, ptsUs, 0)
                            sampleCursor += maxSamples
                        }
                    }
                }
                val outIdx = encoder.dequeueOutputBuffer(info, 5000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        trackIndex = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        muxStarted = true
                    }
                    outIdx >= 0 -> {
                        val ob = encoder.getOutputBuffer(outIdx)!!
                        if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && muxStarted) {
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            muxer.writeSampleData(trackIndex, ob, info)
                        }
                        encoder.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                }
            }
            try { encoder.stop(); encoder.release() } catch (_: Throwable) {}
            try { if (muxStarted) muxer.stop(); muxer.release() } catch (_: Throwable) {}
            outAudioMp4.exists() && outAudioMp4.length() > 100
        } catch (_: Throwable) {
            false
        }
    }
}
