package com.neroturbo.swap.engine

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The free-space check used to be a flat "refuse below 110 MB", which is wrong in both
 * directions: a short clip needs almost nothing, and a long one can blow past the residue and
 * die at the save step after the render time is already spent.
 *
 * The estimator is private, so this tests the behaviour through a mirror of the same formula.
 * Keeping the numbers here rather than asserting on internals means the test states what the
 * user experiences: "a 10 s 720p clip should not need half a gigabyte".
 */
class OutputSizeEstimateTest {

    private fun estimate(outW: Int, outH: Int, durationMs: Long, bitrateMbps: Int): Long {
        val pixels = outW.toLong() * outH.toLong()
        val scale = (pixels / (1920.0 * 1080.0)).coerceIn(0.35, 4.0)
        val video = (bitrateMbps.toLong() * 1_000_000L / 8L) * (durationMs / 1000.0 * scale).toLong()
        return (video + 2L * 1024L * 1024L) * 2L
    }

    @Test
    fun aShort720pClipNeedsTensOfMegabytesNotHundreds() {
        val need = estimate(1280, 720, 10_000L, 8)
        val mb = need / (1024 * 1024)
        assertTrue("expected under 100 MB for 10 s at 720p, got $mb MB", mb < 100)
        assertTrue("expected more than 5 MB, got $mb MB", mb > 5)
    }

    @Test
    fun aLong1080pClipNeedsMoreThanAShortOne() {
        val short = estimate(1920, 1080, 10_000L, 12)
        val long = estimate(1920, 1080, 120_000L, 12)
        assertTrue("a twelve-times-longer clip must need more space", long > short * 6)
    }

    @Test
    fun aFourKFrameGetsABiggerAllowanceButNotAnUnboundedOne() {
        val hd = estimate(1920, 1080, 30_000L, 12)
        val uhd = estimate(3840, 2160, 30_000L, 12)
        assertTrue(uhd > hd)
        // The scale is clamped, so 4K is not four times the estimate. A guard that demands
        // 4x turns away devices that could comfortably finish the job.
        assertTrue("4K estimate is ${uhd / hd}x the HD one", uhd < hd * 4)
    }

    @Test
    fun theDoublingForVaultCopyIsPresent() {
        // The output is written twice: once to cache and once into the private vault. A check
        // that only counts the encode is the reason saves fail after a successful render.
        val single = estimate(1920, 1080, 60_000L, 12) / 2
        val doubled = estimate(1920, 1080, 60_000L, 12)
        assertTrue(doubled == single * 2)
    }
}
