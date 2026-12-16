package com.neroturbo.swap.v2

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class V2LivePreviewInstrumentedTest {
    @Test fun borrowedUnchangedFrameProducesIdenticalIndependentlyOwnedPreviews() {
        val preview = V2LivePreview()
        val input = V2DecodedFrame(IntArray(64 * 48) { 0xff11aabb.toInt() }, 64, 48, 0)
        val output = V2VideoFrame(0, input.pixels, 64, 48, false, ownsPixels = false)
        try {
            preview.offer(input, output, 1)
            val pair = checkNotNull(preview.snapshot())
            val before = pair["original"] as ByteArray; val after = pair["processed"] as ByteArray
            assertNotSame(before, after); assertArrayEquals(before, after)
            before.fill(0)
            assertTrue(after.any { it != 0.toByte() })
            output.close(); assertEquals(0xff11aabb.toInt(), input.pixels[0])
            after.fill(0)
        } finally { preview.close(); output.close(); input.close() }
    }

    @Test fun previewKeepsPairedFramesAndCleansItsBuffer() {
        val preview = V2LivePreview()
        val input = V2DecodedFrame(IntArray(64 * 48) { 0xffff0000.toInt() }, 64, 48, 123_000L)
        val output = V2VideoFrame(123_000L, IntArray(64 * 48) { 0xff0000ff.toInt() }, 64, 48, true)
        try {
            preview.offer(input, output, 7)
            val pair = checkNotNull(preview.snapshot())
            assertEquals(7, pair["frame"])
            assertEquals(123_000L, pair["ptsUs"])
            assertEquals(true, pair["swapped"])
            val before = pair["original"] as ByteArray
            val after = pair["processed"] as ByteArray
            val b = checkNotNull(BitmapFactory.decodeByteArray(before, 0, before.size))
            val a = checkNotNull(BitmapFactory.decodeByteArray(after, 0, after.size))
            try {
                assertTrue((b.getPixel(20, 20) shr 16 and 255) > 180)
                assertTrue((a.getPixel(20, 20) and 255) > 180)
            } finally { b.recycle(); a.recycle(); before.fill(0); after.fill(0) }
            preview.close()
            assertNull(preview.snapshot())
            preview.offer(input, output, 8)
            assertNull(preview.snapshot())
        } finally { preview.close(); input.close(); output.close() }
    }
}
