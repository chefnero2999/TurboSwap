package com.neroturbo.swap.v2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A rejection has to name its cause.
 *
 * Before this, every failed pick produced "Could not use this video. Try another local video.",
 * so a 4K file, a zero-length clip and a protected container were indistinguishable — the only
 * possible response was to try random files until one worked. These tests pin both the limits
 * and the fact that the message says which limit was hit.
 */
class V2VideoRejectTest {

    private fun reason(width: Int, height: Int, rotation: Int = 0, durationUs: Long = 5_000_000L,
                       hasVideo: Boolean = true, mime: String? = "video/avc"): String? =
        V2VideoReject.inspect(width, height, rotation, durationUs, hasVideo, mime).message

    @Test
    fun aNormalPhoneClipPasses() {
        assertNull(reason(1080, 1920))
        // 424-frame report the user actually rendered: portrait, well under the cap.
        assertNull(reason(720, 1280, rotation = 90))
    }

    @Test
    fun exactlyAtThePixelCapIsAllowedAndOnePipOverIsNot() {
        // 4000x3000 is 12,000,000 exactly. Off-by-one boundaries are where a guessed limit
        // and the decoder's check drift apart, so both sides are asserted.
        assertNull(reason(4000, 3000))
        val over = reason(4001, 3000)
        assertNotNull(over)
        assertTrue(over!!.contains("12003000").not())
        assertTrue(over.contains("12.0 megapixels"))
    }

    @Test
    fun anOverSizeClipSaysItsRealSizeAndTheLimit() {
        val r = reason(3840, 2160) // 8.3 MP — under the cap, must pass
        assertNull(r)
        val tooBig = reason(8000, 6000) ?: error("8K must be refused")
        assertTrue(tooBig.contains("8000×6000"))
        assertTrue(tooBig.contains("48.0 megapixels"))
        assertTrue(tooBig.contains("12.0 megapixels"))
        // The actionable part: what to do instead.
        assertTrue(tooBig.contains("1080p"))
    }

    @Test
    fun anOddRotationIsReportedWithItsValue() {
        val r = reason(1080, 1920, rotation = 45)!!
        assertTrue(r.contains("45"))
        assertTrue(r.contains("rotation"))
    }

    @Test
    fun anUnknownCodecMentionsH264() {
        val r = reason(1080, 1920, mime = null)!!
        assertTrue(r.contains("H.264"))
    }

    @Test
    fun zeroLengthOrMissingTrackAreDistinctMessages() {
        val noTrack = reason(0, 0, hasVideo = false, mime = null)!!
        assertTrue(noTrack.contains("no video track"))

        val unreadable = reason(1080, 1920, durationUs = -1L)!!
        assertTrue(unreadable.contains("length could not be read"))

        // Different causes must not collapse into one sentence.
        assertTrue(noTrack != unreadable)
    }

    @Test
    fun aZeroDimensionedFileIsNotBlamedOnItsCodec() {
        val r = reason(0, 120)!!
        assertTrue(r.contains("how big its picture is"))
        assertTrue(!r.contains("H.264"))
    }
}
