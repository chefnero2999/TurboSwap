package com.neroturbo.swap.v2

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class V2VideoFramesTest {
    private val opaque = 0xff334455.toInt()
    private val points = floatArrayOf(2f, 2f, 7f, 2f, 4.5f, 4f, 3f, 7f, 6f, 7f)
    private fun image() = V2OwnedImage(IntArray(100) { opaque }, 10, 10, points.copyOf())
    private class FakePipeline : V2Pipeline {
        var prepared = 0
        var rendered = 0
        var closed = 0
        override fun prepare(image: V2OwnedImage): V2PrepTiming { prepared++; return V2PrepTiming(0.0, 0.0) }
        override fun render(image: V2OwnedImage): V2RawFrame {
            rendered++
            return V2RawFrame(image.pixels.copyOf().also { it[0] = 0xff112233.toInt() }, 0.0, 0.0, 0.0)
        }
        override fun close() { closed++ }
    }

    @Test fun videoPreparesAllSourceImagesOnce() = runBlocking {
        val first = image(); val second = image(); var prepared = 0
        val pipeline = object : V2Pipeline {
            override fun prepare(image: V2OwnedImage): V2PrepTiming = error("expected multi-source path")
            override fun prepareMany(images: List<V2OwnedImage>): V2PrepTiming {
                assertEquals(2, images.size); assertSame(first, images[0]); assertSame(second, images[1]); prepared++
                return V2PrepTiming(0.0, 0.0)
            }
            override fun render(image: V2OwnedImage) = V2RawFrame(image.pixels.copyOf(), 0.0, 0.0, 0.0)
            override fun close() {}
        }
        val frames = V2VideoFrames.open(V2PipelineFactory { pipeline }, listOf(first, second), 1) { true }
        val input = image(); frames.process(0, input.pixels, 10, 10, input.points).close()
        assertEquals(1, prepared)
        frames.close(); first.close(); second.close(); input.close()
    }

    @Test fun alignedVideoSourcesArePreparedOnceAndRemainCallerOwned() = runBlocking {
        val tensors = List(6) { index -> FloatArray(3 * 112 * 112) { (index + 1).toFloat() } }
        var prepared = 0; var closed = 0
        val pipeline = object : V2Pipeline {
            override fun prepare(image: V2OwnedImage): V2PrepTiming = error("unexpected raw path")
            override fun prepareAligned(sources: List<FloatArray>): V2PrepTiming {
                assertSame(tensors, sources); prepared++; return V2PrepTiming(0.0, 0.0)
            }
            override fun render(image: V2OwnedImage) = V2RawFrame(image.pixels.copyOf(), 0.0, 0.0, 0.0)
            override fun close() { closed++ }
        }
        val frames = V2VideoFrames.openAligned(V2PipelineFactory { pipeline }, tensors, 1) { true }
        val input = image(); frames.process(0, input.pixels, 10, 10, input.points).close()
        assertEquals(1, prepared); assertEquals(1f, tensors[0][0], 0f)
        frames.close(); input.close(); assertEquals(1, closed)
        tensors.forEach { it.fill(0f) }
    }

    @Test fun identityPreparedOnceAndMissingFacePassesThrough() = runBlocking {
        val p = FakePipeline()
        val src = image()
        val frames = V2VideoFrames.open(V2PipelineFactory { p }, src, 5) { it == 5L }
        val frame = image()
        val a = frames.process(0, frame.pixels, 10, 10, frame.points)
        val b = frames.process(33333, frame.pixels, 10, 10, null)
        assertTrue(a.swapped); assertFalse(b.swapped)
        assertEquals(0xff112233.toInt(), a.pixels[0]); assertEquals(opaque, b.pixels[0])
        assertEquals(1, p.prepared); assertEquals(1, p.rendered)
        a.close(); b.close(); frames.close(); frames.close()
        assertEquals(1, p.closed); assertEquals(opaque, frame.pixels[0])
        frame.close(); src.close()
    }

    @Test fun videoFinishesPreparationOnceBeforeFirstFrameAndClosesOnFailure() = runBlocking {
        val src = image(); val order = mutableListOf<String>()
        var failFinish = false
        val pipeline = object : V2Pipeline {
            override fun prepare(image: V2OwnedImage): V2PrepTiming { order.add("prepare"); return V2PrepTiming(0.0, 0.0) }
            override fun finishPreparationForVideo() { order.add("finish"); if (failFinish) error("release failed") }
            override fun render(image: V2OwnedImage): V2RawFrame { order.add("render"); return V2RawFrame(image.pixels.copyOf(), 0.0, 0.0, 0.0) }
            override fun close() { order.add("close") }
        }
        val frames = V2VideoFrames.open(V2PipelineFactory { pipeline }, src, 1) { true }
        frames.process(1, src.pixels, 10, 10, src.points).close()
        frames.close()
        assertEquals(listOf("prepare", "finish", "render", "close"), order)
        order.clear(); failFinish = true
        try { V2VideoFrames.open(V2PipelineFactory { pipeline }, src, 1) { true }; fail("release failure ignored") }
        catch (expected: IllegalStateException) { assertEquals("release failed", expected.message) }
        assertEquals(listOf("prepare", "finish", "close"), order)
        src.close()
    }

    @Test fun borrowedPassthroughAvoidsCopyButNeverClearsDecoderInput() = runBlocking {
        val pipeline = FakePipeline(); val src = image(); val input = image()
        val frames = V2VideoFrames.open(V2PipelineFactory { pipeline }, src, 1) { true }
        val baseline = input.pixels.copyOf()
        val borrowed = frames.process(1, input.pixels, 10, 10, null, allowBorrowedPassthrough = true)
        assertSame(input.pixels, borrowed.pixels); assertFalse(borrowed.swapped)
        assertArrayEquals(baseline, borrowed.pixels)
        borrowed.close(); assertArrayEquals(baseline, input.pixels)
        val owned = frames.process(2, input.pixels, 10, 10, null)
        assertNotSame(input.pixels, owned.pixels); assertArrayEquals(baseline, owned.pixels)
        owned.close(); assertEquals(opaque, input.pixels[0])
        frames.close(); src.close(); input.close()
    }
    @Test fun borrowedPassthroughNeverAllowsSwapperToReturnCallerInput() = runBlocking {
        val src = image(); val input = image(); var closed = 0
        val pipeline = object : V2Pipeline {
            override fun prepare(image: V2OwnedImage) = V2PrepTiming(0.0, 0.0)
            override fun render(image: V2OwnedImage) = V2RawFrame(image.pixels, 0.0, 0.0, 0.0)
            override fun close() { closed++ }
        }
        val frames = V2VideoFrames.open(V2PipelineFactory { pipeline }, src, 1) { true }
        try { frames.process(1, input.pixels, 10, 10, input.points, allowBorrowedPassthrough = true); fail("alias accepted") }
        catch (expected: IllegalStateException) { assertEquals("Pipeline must return owned pixels", expected.message) }
        assertEquals(opaque, input.pixels[0]); assertEquals(1, closed)
        frames.close(); src.close(); input.close()
    }

    @Test fun streamingSourcesPrepareInOrderAndClearBeforeLoadingNext() = runBlocking {
        val src = image(); val seen = mutableListOf<FloatArray>(); var closed = 0
        val pipeline = object : V2Pipeline {
            override fun prepare(image: V2OwnedImage): V2PrepTiming = error("unexpected")
            override fun prepareStreaming(count: Int, loader: (Int) -> FloatArray): V2PrepTiming {
                repeat(count) { index ->
                    if (seen.isNotEmpty()) assertTrue(seen.last().all { it == 0f })
                    val current = loader(index); seen.add(current)
                    try { assertEquals((index + 1).toFloat(), current[0], 0f) } finally { current.fill(0f) }
                }
                return V2PrepTiming(0.0, 0.0)
            }
            override fun render(image: V2OwnedImage) = V2RawFrame(image.pixels.copyOf(), 0.0, 0.0, 0.0)
            override fun close() { closed++ }
        }
        val frames = V2VideoFrames.openStreaming(V2PipelineFactory { pipeline }, 9,
            { index -> FloatArray(10) { (index+1).toFloat() } }, 1) { true }
        assertEquals(9, seen.size); assertTrue(seen.all { array -> array.all { it == 0f } })
        frames.process(0, src.pixels, 10, 10, null).close()
        frames.close(); src.close(); assertEquals(1, closed)
    }
    @Test fun streamingSourceFailureClosesIncompletePipeline() = runBlocking {
        var closed = 0
        val pipeline = object : V2Pipeline {
            override fun prepare(image: V2OwnedImage): V2PrepTiming = error("unexpected")
            override fun prepareStreaming(count: Int, loader: (Int) -> FloatArray): V2PrepTiming {
                repeat(count) { loader(it).fill(0f) }
                return V2PrepTiming(0.0, 0.0)
            }
            override fun render(image: V2OwnedImage) = V2RawFrame(image.pixels.copyOf(), 0.0, 0.0, 0.0)
            override fun close() { closed++ }
        }
        try {
            V2VideoFrames.openStreaming(V2PipelineFactory { pipeline }, 3,
                { index -> if(index == 1) error("source changed") else FloatArray(10) }, 1) { true }
            fail("loader failure ignored")
        } catch (expected: IllegalStateException) { assertEquals("source changed", expected.message) }
        assertEquals(1, closed)
    }

    @Test fun researchProtectionTimingsPropagateOnlyForProcessedFrames() = runBlocking {
        val src = image(); val input = image(); var closed = 0
        val pipeline = object : V2Pipeline {
            override fun prepare(image: V2OwnedImage) = V2PrepTiming(0.0, 0.0)
            // STAGE 1: a copy of the input is "blend changed too few pixels", not a swap. This
            // test is about timing propagation, so the fake must produce changed pixels.
            override fun render(image: V2OwnedImage) = V2RawFrame(
                image.pixels.copyOf().also { p -> for (i in p.indices) p[i] = 0xff0f0f0f.toInt() },
                1.0, 2.0, 3.0,
                protectionPrepareMs = 4.0, protectionInferenceMs = 5.0, protectionPostMs = 6.0)
            override fun close() { closed++ }
        }
        val frames = V2VideoFrames.open(V2PipelineFactory { pipeline }, src, 1) { true }
        val withFace = frames.process(1, input.pixels, 10, 10, input.points)
        val noFace = frames.process(2, input.pixels, 10, 10, null)
        assertEquals(4.0, withFace.protectionPrepareMs, 0.0)
        assertEquals(5.0, withFace.protectionInferenceMs, 0.0)
        assertEquals(6.0, withFace.protectionPostMs, 0.0)
        assertEquals(0.0, noFace.protectionPrepareMs, 0.0)
        assertEquals(0.0, noFace.protectionInferenceMs, 0.0)
        assertEquals(0.0, noFace.protectionPostMs, 0.0)
        assertTrue(withFace.swapped); assertFalse(noFace.swapped)
        withFace.close(); noFace.close(); frames.close(); src.close(); input.close()
        assertEquals(1, closed)
    }

    @Test fun protectionFailureDoesNotSilentlyEmitAnUnprotectedFrame() = runBlocking {
        val src = image(); val input = image(); var closed = 0
        val pipeline = object : V2Pipeline {
            override fun prepare(image: V2OwnedImage) = V2PrepTiming(0.0, 0.0)
            override fun render(image: V2OwnedImage): V2RawFrame = error("simulated protection failure")
            override fun close() { closed++ }
        }
        val frames = V2VideoFrames.open(V2PipelineFactory { pipeline }, src, 1) { true }
        try { frames.process(1, input.pixels, 10, 10, input.points); fail("failure was ignored") }
        catch (expected: IllegalStateException) { assertEquals("simulated protection failure", expected.message) }
        assertEquals(opaque, input.pixels[0]); assertEquals(1, closed)
        frames.close(); assertEquals(1, closed); src.close(); input.close()
    }

    @Test fun processingAnAlreadyClosedVideoDoesNotClosePipelineAgain() = runBlocking {
        val pipeline = FakePipeline(); val src = image(); val input = image()
        val frames = V2VideoFrames.open(V2PipelineFactory { pipeline }, src, 1) { true }
        frames.close()
        try { frames.process(1, input.pixels, 10, 10, null); fail("closed processor accepted frame") }
        catch (expected: IllegalStateException) { assertEquals("Video processor closed", expected.message) }
        assertEquals(1, pipeline.closed); assertEquals(opaque, input.pixels[0])
        frames.close(); assertEquals(1, pipeline.closed); src.close(); input.close()
    }

    @Test fun renderFailureIsNotHiddenByPipelineCloseFailure() = runBlocking {
        val src = image(); val input = image(); var closes = 0
        val cleanupFailure = IllegalStateException("cleanup failure")
        val pipeline = object : V2Pipeline {
            override fun prepare(image: V2OwnedImage) = V2PrepTiming(0.0, 0.0)
            override fun render(image: V2OwnedImage): V2RawFrame = throw IllegalArgumentException("render failure")
            override fun close() { closes++; throw cleanupFailure }
        }
        val frames = V2VideoFrames.open(V2PipelineFactory { pipeline }, src, 1) { true }
        try { frames.process(1, input.pixels, 10, 10, input.points); fail("failure was ignored") }
        catch (expected: IllegalArgumentException) {
            assertEquals("render failure", expected.message)
            assertSame(cleanupFailure, expected.suppressed.single())
        }
        assertEquals(opaque, input.pixels[0]); assertEquals(1, closes)
        frames.close(); assertEquals(1, closes); src.close(); input.close()
    }

    @Test fun nonMonotonicTimestampClosesPipelineAndLeavesInputUntouched() = runBlocking {
        val p = FakePipeline(); val src = image(); val frame = image()
        val frames = V2VideoFrames.open(V2PipelineFactory { p }, src, 1) { true }
        frames.process(8, frame.pixels, 10, 10, null).close()
        try { frames.process(8, frame.pixels, 10, 10, null); fail("duplicate accepted") }
        catch (_: IllegalArgumentException) { }
        assertEquals(1, p.closed); assertEquals(opaque, frame.pixels[0])
        frames.close(); assertEquals(1, p.closed); src.close(); frame.close()
    }

    @Test fun changedSourcePreventsFurtherFramesAndCloses() = runBlocking {
        val p = FakePipeline(); val src = image(); val frame = image(); var current = true
        val frames = V2VideoFrames.open(V2PipelineFactory { p }, src, 1) { current }
        current = false
        try { frames.process(0, frame.pixels, 10, 10, frame.points); fail("stale source accepted") }
        catch (_: IllegalStateException) { }
        assertEquals(0, p.rendered); assertEquals(1, p.closed)
        frames.close(); src.close(); frame.close()
    }
}
