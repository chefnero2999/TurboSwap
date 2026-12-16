package com.neroturbo.swap.v2

import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/** Synthetic solid-color fixture; no faces, models, user files or network. */
@RunWith(AndroidJUnit4::class)
class V2VideoCodecInstrumentedTest {
    private fun firstAudio(context: android.content.Context, uri: Uri, minimumPts: Long): List<Pair<Long, ByteArray>> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            extractor.selectTrack(track)
            val result = mutableListOf<Pair<Long, ByteArray>>()
            val buffer = ByteBuffer.allocate(128 * 1024)
            while (result.size < 10) {
                buffer.clear()
                val n = extractor.readSampleData(buffer, 0)
                if (n < 0) break
                val pts = extractor.sampleTime
                if (pts >= minimumPts) {
                    val data = ByteArray(n); buffer.position(0); buffer.get(data)
                    result.add(pts to data)
                }
                extractor.advance()
            }
            return result
        } finally { extractor.release() }
    }

    @Test fun audioIsRemuxedWithoutReencodingAndWithVideoOffset() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val dir = File(context.cacheDir, "video_out").apply { mkdirs() }
        val input = File.createTempFile("v2-audio-input-", ".mp4", dir)
        val output = File.createTempFile("v2-audio-output-", ".mp4", dir)
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            instrumentation.context.assets.open("v2/synthetic-audio-video.mp4").use { stream -> input.outputStream().use { stream.copyTo(it) } }
            val inputUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", input)
            val outputUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", output)
            var firstPts = -1L
            withContext(dispatcher) {
                var encoder: V2VideoEncoder? = null
                try {
                    V2VideoDecoder.decode(context, inputUri, { assertTrue(it.hasAudio) }) { decoded ->
                        if (firstPts < 0) firstPts = decoded.ptsUs
                        if (encoder == null) encoder = V2VideoEncoder(context, inputUri, output, decoded.width, decoded.height)
                        val frame = V2VideoFrame(decoded.ptsUs, decoded.pixels.copyOf(), decoded.width, decoded.height, false)
                        try { encoder!!.write(frame) } finally { frame.close() }
                    }
                    encoder!!.finish()
                } finally { encoder?.close() }
            }
            val before = firstAudio(context, inputUri, firstPts)
            val after = firstAudio(context, outputUri, 0)
            assertEquals(10, before.size); assertEquals(10, after.size)
            for (i in 0 until 10) {
                assertEquals(before[i].first - firstPts, after[i].first)
                assertArrayEquals(before[i].second, after[i].second)
            }
        } finally { dispatcher.close(); input.delete(); output.delete() }
    }

    private class StopFixture : Exception()

    @Test fun encoderCanFinalizeEarlyWithTrimmedOriginalAudio() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val dir = File(context.cacheDir, "video_out").apply { mkdirs() }
        val input = File.createTempFile("v2-short-audio-input-", ".mp4", dir)
        val output = File.createTempFile("v2-short-audio-output-", ".mp4", dir)
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            instrumentation.context.assets.open("v2/synthetic-audio-video.mp4").use { stream -> input.outputStream().use { stream.copyTo(it) } }
            val inputUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", input)
            val outputUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", output)
            var firstPts = -1L; var count = 0; var outputDuration = 0L
            withContext(dispatcher) {
                var encoder: V2VideoEncoder? = null
                try {
                    try {
                        V2VideoDecoder.decode(context, inputUri, { assertTrue(it.hasAudio) }) { decoded ->
                            if (firstPts < 0) firstPts = decoded.ptsUs
                            if (encoder == null) encoder = V2VideoEncoder(context, inputUri, output, decoded.width, decoded.height)
                            val frame = V2VideoFrame(decoded.ptsUs, decoded.pixels.copyOf(), decoded.width, decoded.height, false)
                            try { checkNotNull(encoder).write(frame) } finally { frame.close() }
                            count++
                            if (count == 4) throw StopFixture()
                        }
                    } catch (_: StopFixture) { }
                    checkNotNull(encoder).finish()
                    outputDuration = checkNotNull(encoder).outputDurationUs
                    assertTrue(checkNotNull(encoder).audioSamplesWritten > 0)
                } finally { encoder?.close() }
            }
            assertEquals(4, count)
            val originalAudio = firstAudio(context, inputUri, firstPts)
            val partialAudio = firstAudio(context, outputUri, 0)
            assertTrue(partialAudio.isNotEmpty())
            assertTrue(partialAudio.all { it.first < outputDuration })
            partialAudio.forEachIndexed { i, sample ->
                assertEquals(originalAudio[i].first - firstPts, sample.first)
                assertArrayEquals(originalAudio[i].second, sample.second)
            }
            var decodedCount = 0
            withContext(dispatcher) {
                V2VideoDecoder.decode(context, outputUri, { assertTrue(it.hasAudio) }) { decodedCount++ }
            }
            assertEquals(count, decodedCount)
        } finally { dispatcher.close(); input.delete(); output.delete() }
    }

    @Test fun decoderAndEncoderRoundTripFramesWithoutBlackOutput() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val dir = File(context.cacheDir, "video_out").apply { mkdirs() }
        val input = File.createTempFile("v2-codec-input-", ".mp4", dir)
        val output = File.createTempFile("v2-codec-output-", ".mp4", dir)
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            instrumentation.context.assets.open("v2/synthetic-video.mp4").use { stream -> input.outputStream().use { stream.copyTo(it) } }
            val inputUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", input)
            val outputUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", output)
            var inputCount = 0; var outputCount = 0
            val inputPts = mutableListOf<Long>(); val seenPts = mutableListOf<Long>()
            withContext(dispatcher) {
                var encoder: V2VideoEncoder? = null
                try {
                    V2VideoDecoder.decode(context, inputUri, { assertFalse(it.hasAudio) }) { decoded ->
                        if (encoder == null) encoder = V2VideoEncoder(context, inputUri, output, decoded.width, decoded.height)
                        val frame = V2VideoFrame(decoded.ptsUs, decoded.pixels.copyOf(), decoded.width, decoded.height, false)
                        try { encoder!!.write(frame) } finally { frame.close() }
                        inputPts.add(decoded.ptsUs)
                        inputCount++
                    }
                    encoder!!.finish()
                } finally { encoder?.close() }
                V2VideoDecoder.decode(context, outputUri, { assertFalse(it.hasAudio) }) { decoded ->
                    assertEquals(64, decoded.width); assertEquals(48, decoded.height)
                    val pixel = decoded.pixels[24 * decoded.width + 32]
                    if (outputCount == 0) {
                        assertTrue("first frame should remain predominantly red", (pixel shr 16 and 255) > 140)
                        assertTrue((pixel shr 8 and 255) < 90); assertTrue((pixel and 255) < 90)
                    }
                    seenPts.add(decoded.ptsUs); outputCount++
                }
            }
            assertEquals(6, inputCount); assertEquals(inputCount, outputCount)
            assertTrue(seenPts.zipWithNext().all { (a, b) -> b > a })
            // Presentation timing should follow the source after rebasing, not
            // merely increase monotonically. Allow a small codec rounding tolerance.
            inputPts.indices.forEach { i ->
                assertTrue("frame $i timing changed", kotlin.math.abs(
                    (seenPts[i] - seenPts.first()) - (inputPts[i] - inputPts.first())
                ) <= 2_000L)
            }
        } finally { dispatcher.close(); input.delete(); output.delete() }
    }
}
