package com.neroturbo.swap.v2

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class V2StillJobTest {
    private class Inputs : V2InputProvider {
        @Volatile var version = 1L
        lateinit var snapshot: V2InputSnapshot
        override fun captureForRender(): V2InputSnapshot {
            snapshot = V2InputSnapshot(version,
                V2OwnedImage(intArrayOf(10, 20), 2, 1, floatArrayOf(1f, 2f)),
                V2OwnedImage(intArrayOf(30, 40), 2, 1, floatArrayOf(3f, 4f)))
            return snapshot
        }
        override fun isCurrent(version: Long) = this.version == version
        fun assertWiped() {
            assertArrayEquals(intArrayOf(0, 0), snapshot.source.pixels)
            assertArrayEquals(intArrayOf(0, 0), snapshot.target.pixels)
            assertArrayEquals(floatArrayOf(0f, 0f), snapshot.source.points, 0f)
        }
    }

    @Test fun multipleSourcesReachPipelineAndAreCleared() = runBlocking {
        val first = V2OwnedImage(intArrayOf(1, 2), 2, 1, floatArrayOf(1f))
        val extra = V2OwnedImage(intArrayOf(3, 4), 2, 1, floatArrayOf(2f))
        val target = V2OwnedImage(intArrayOf(5, 6), 2, 1, floatArrayOf(3f))
        val inputs = object : V2InputProvider {
            override fun captureForRender() = V2InputSnapshot(1L, first, target, listOf(extra))
            override fun isCurrent(version: Long) = version == 1L
        }
        var count = 0
        val result = V2StillJob(inputs, V2PipelineFactory {
            object : V2Pipeline {
                override fun prepare(image: V2OwnedImage): V2PrepTiming = error("must use all sources")
                override fun prepareMany(images: List<V2OwnedImage>): V2PrepTiming {
                    count = images.size
                    assertSame(first, images[0]); assertSame(extra, images[1])
                    return V2PrepTiming(0.0, 0.0)
                }
                override fun render(image: V2OwnedImage) = V2RawFrame(intArrayOf(-1, -1), 0.0, 0.0, 0.0)
                override fun close() {}
            }
        }).run()
        assertEquals(2, count)
        assertArrayEquals(intArrayOf(0, 0), first.pixels); assertArrayEquals(intArrayOf(0, 0), extra.pixels)
        assertArrayEquals(intArrayOf(0, 0), target.pixels)
        result.close()
    }

    @Test fun successfulResultOwnsOutputAndCleansInputs() = runBlocking {
        val inputs = Inputs(); val closed = AtomicBoolean(false)
        val job = V2StillJob(inputs, V2PipelineFactory {
            object : V2Pipeline {
                override fun prepare(image: V2OwnedImage): V2PrepTiming {
                    assertArrayEquals(intArrayOf(10, 20), image.pixels)
                    return V2PrepTiming(11.0, 12.0)
                }
                override fun render(image: V2OwnedImage) = V2RawFrame(intArrayOf(0xff00007b.toInt(), 0xff0001c8.toInt()), 1.0, 2.0, 3.0)
                override fun close() { closed.set(true) }
            }
        })
        val result = job.run()
        assertTrue(closed.get()); inputs.assertWiped()
        assertArrayEquals(intArrayOf(0xff00007b.toInt(), 0xff0001c8.toInt()), result.pixels)
        assertEquals(11.0, result.identityMs, 0.0)
        assertEquals(2.0, result.inferenceMs, 0.0)
        result.close()
        assertArrayEquals(intArrayOf(0, 0), result.pixels)
    }

    @Test fun changedSelectionDiscardsOutput() = runBlocking {
        val inputs = Inputs(); val output = intArrayOf(0xff000007.toInt(), 0xff000008.toInt()); val closed = AtomicBoolean(false)
        val job = V2StillJob(inputs, V2PipelineFactory {
            object : V2Pipeline {
                override fun prepare(image: V2OwnedImage) = V2PrepTiming(0.0, 0.0)
                override fun render(image: V2OwnedImage): V2RawFrame {
                    inputs.version++
                    return V2RawFrame(output, 0.0, 0.0, 0.0)
                }
                override fun close() { closed.set(true) }
            }
        })
        try { job.run(); fail("stale output accepted") } catch (_: IllegalStateException) {}
        assertArrayEquals(intArrayOf(0, 0), output); assertTrue(closed.get()); inputs.assertWiped()
    }

    @Test fun failedOpenCleansInputs() = runBlocking {
        val inputs = Inputs()
        val job = V2StillJob(inputs, V2PipelineFactory { throw IllegalStateException("open failed") })
        try { job.run(); fail("failed open accepted") } catch (_: IllegalStateException) {}
        inputs.assertWiped()
    }

    @Test fun cancellationWaitsForBlockingStageAndClosesResources() = runBlocking {
        val inputs = Inputs(); val started = CountDownLatch(1); val release = CountDownLatch(1)
        val closed = AtomicBoolean(false); val rendered = AtomicBoolean(false)
        val job = V2StillJob(inputs, V2PipelineFactory {
            object : V2Pipeline {
                override fun prepare(image: V2OwnedImage): V2PrepTiming {
                    started.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                    return V2PrepTiming(0.0, 0.0)
                }
                override fun render(image: V2OwnedImage): V2RawFrame {
                    rendered.set(true); return V2RawFrame(intArrayOf(5, 6), 0.0, 0.0, 0.0)
                }
                override fun close() { closed.set(true) }
            }
        })
        val deferred = async { job.run() }
        assertTrue(withContext(Dispatchers.IO) { started.await(10, TimeUnit.SECONDS) })
        deferred.cancel()
        release.countDown()
        deferred.cancelAndJoin()
        assertTrue(closed.get()); assertFalse(rendered.get()); inputs.assertWiped()
    }

    @Test fun malformedOutputIsRejectedAndWiped() = runBlocking {
        suspend fun checkRejected(pixels: IntArray, timing: Double) {
            val inputs = Inputs(); val closed = AtomicBoolean(false)
            val job = V2StillJob(inputs, V2PipelineFactory {
                object : V2Pipeline {
                    override fun prepare(image: V2OwnedImage) = V2PrepTiming(0.0, 0.0)
                    override fun render(image: V2OwnedImage) = V2RawFrame(pixels, timing, 0.0, 0.0)
                    override fun close() { closed.set(true) }
                }
            })
            try { job.run(); fail("invalid output accepted") } catch (_: IllegalStateException) {}
            assertTrue(pixels.all { it == 0 }); assertTrue(closed.get()); inputs.assertWiped()
        }
        checkRejected(intArrayOf(0xff000000.toInt()), 0.0) // wrong dimensions
        checkRejected(intArrayOf(0xff000000.toInt(), 0x00112233), 0.0) // transparent pixel
        checkRejected(intArrayOf(0xff000000.toInt(), 0xff000000.toInt()), Double.NaN)
        checkRejected(intArrayOf(0xff000000.toInt(), 0xff000000.toInt()), -1.0)
    }

    @Test fun pipelineCloseFailureDiscardsOutput() = runBlocking {
        val inputs = Inputs(); val output = intArrayOf(0xff000007.toInt(), 0xff000008.toInt())
        val job = V2StillJob(inputs, V2PipelineFactory {
            object : V2Pipeline {
                override fun prepare(image: V2OwnedImage) = V2PrepTiming(0.0, 0.0)
                override fun render(image: V2OwnedImage) = V2RawFrame(output, 0.0, 0.0, 0.0)
                override fun close() { throw IllegalStateException("close failed") }
            }
        })
        try { job.run(); fail("close failure ignored") } catch (_: IllegalStateException) {}
        assertArrayEquals(intArrayOf(0, 0), output); inputs.assertWiped()
    }
}
