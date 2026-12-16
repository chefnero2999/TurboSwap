package com.neroturbo.swap.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class VideoPipelineGuardsTest {
    @Test
    fun strictRefreshesEveryFrameUnlessHardwareGuardRaisesLimit() {
        assertTrue(videoRefreshDue(1, 1, 0))
        assertFalse(videoRefreshDue(1, 2, 0))
        assertTrue(videoRefreshDue(1, 2, 2))
        assertFalse(videoRefreshDue(3, 3, 2))
        assertTrue(videoRefreshDue(3, 3, 3))
    }

    @Test
    fun strictDoesNotHoldStaleLandmarksOnMiss() {
        assertFalse(videoMayHoldTrack(1, 1))
        assertTrue(videoMayHoldTrack(3, 1))
        assertTrue(videoMayHoldTrack(3, 3))
        assertFalse(videoMayHoldTrack(3, 4))
    }

    @Test
    fun encoderThreadRemainsStableAcrossChannelSuspensions() = runBlocking {
        withVideoEncoderThread {
            val originalThread = Thread.currentThread()
            val frames = Channel<Int>()
            val producer = launch(Dispatchers.Default) {
                repeat(8) { index -> delay(5); frames.send(index) }
                frames.close()
            }
            for (frame in frames) {
                assertTrue("encoder moved threads after frame $frame", originalThread === Thread.currentThread())
                delay(1)
                assertTrue("encoder moved threads after suspension", originalThread === Thread.currentThread())
            }
            producer.join()
        }
    }

    @Test
    fun progressEmitsFirstAndThenAtInterval() {
        val throttle = VideoProgressThrottle(150L)
        assertTrue(throttle.shouldEmit(1000L))
        assertFalse(throttle.shouldEmit(1001L))
        assertFalse(throttle.shouldEmit(1149L))
        assertTrue(throttle.shouldEmit(1150L))
        assertFalse(throttle.shouldEmit(1151L))
        assertTrue(throttle.shouldEmit(1400L))
    }

    @Test
    fun decodeFailureDrainsFramesAndThenThrows() = runBlocking {
        val queue = Channel<Int>(2)
        queue.send(1)
        queue.send(2)
        closeDecodedFrames(queue, IllegalStateException("codec error"), false)
        val iterator = queue.iterator()
        assertTrue(iterator.hasNext())
        assertEquals(1, iterator.next())
        assertTrue(iterator.hasNext())
        assertEquals(2, iterator.next())
        try {
            iterator.hasNext()
            fail("Decoder errors must not be treated as normal completion")
        } catch (failure: VideoDecodeException) {
            assertEquals("Video decoding failed: codec error", failure.message)
            assertTrue(failure.cause is IllegalStateException)
        }
    }

    @Test
    fun completionAndUserCancellationCloseNormally() = runBlocking {
        val normal = Channel<Int>(1)
        normal.send(42)
        closeDecodedFrames(normal, null, false)
        assertEquals(42, normal.receive())
        assertFalse(normal.iterator().hasNext())

        val cancelled = Channel<Int>(1)
        closeDecodedFrames(cancelled, IllegalStateException("cancelled"), true)
        assertFalse(cancelled.iterator().hasNext())
    }
}
