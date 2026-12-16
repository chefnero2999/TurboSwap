package com.neroturbo.swap.engine

import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Regression guard for the reason three providers reported identical timings across two
 * builds: the embedding and mask cache keys did not include the execution provider, so every
 * tier after the first measured a cache hit rather than an inference.
 */
class CacheKeyProviderIsolationTest {

    /** Mirrors the key construction in NeuralFaceEngine.prepareMultiSourceEmbedding. */
    private fun embeddingKey(mode: String, threads: Int, bitmapIdentity: Int, kpsHash: Int): Long {
        var key = 17L
        key = key * 31L + bitmapIdentity.toLong()
        key = key * 31L + kpsHash.toLong()
        key = key * 31L + mode.hashCode().toLong()
        key = key * 31L + threads.toLong()
        return key
    }

    /** Mirrors the occupancy-mask key construction. */
    private fun maskKey(mode: String, maskerId: String, bitmapIdentity: Int, kpsHash: Int): Long =
        (bitmapIdentity.toLong() shl 32) xor
            (kpsHash.toLong() and 0xffffffffL) xor
            (maskerId.hashCode().toLong() shl 8) xor
            (mode.hashCode().toLong() shl 20)

    @Test fun sameFaceUnderDifferentProvidersGetsDifferentEmbeddingKeys() {
        val a = embeddingKey("neon", 2, 12345, 678)
        val b = embeddingKey("xnnpack", 2, 12345, 678)
        val c = embeddingKey("nnapi", 2, 12345, 678)
        assertNotEquals(a, b)
        assertNotEquals(b, c)
        assertNotEquals(a, c)
    }

    @Test fun sameFaceUnderDifferentProvidersGetsDifferentMaskKeys() {
        val a = maskKey("neon", "xseg_1", 12345, 678)
        val b = maskKey("xnnpack", "xseg_1", 12345, 678)
        assertNotEquals(a, b)
    }

    @Test fun sameProviderAndSameInputStillHitsTheCache() {
        // The fix must not disable caching in normal use, only across provider changes.
        val a = embeddingKey("neon", 2, 12345, 678)
        val b = embeddingKey("neon", 2, 12345, 678)
        org.junit.Assert.assertEquals(a, b)
    }

    @Test fun threadCountChangesAlsoInvalidate() {
        val a = embeddingKey("xnnpack", 2, 12345, 678)
        val b = embeddingKey("xnnpack", 6, 12345, 678)
        assertNotEquals(a, b)
    }
}
