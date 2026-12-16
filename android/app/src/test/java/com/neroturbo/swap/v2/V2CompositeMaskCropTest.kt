package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/**
 * Geometry tests prove the mask is right; these prove the crop reaches the pixels.
 * Without this, a wired-but-ignored crop mask would still pass every other test.
 */
class V2CompositeMaskCropTest {
    private val n = V2Composite.N

    private class Fixture(
        val src: IntArray, val w: Int, val h: Int,
        val image: FloatArray, val mask: FloatArray, val forward: DoubleArray,
    )

    private fun setup(): Fixture {
        val r = Random(4242)
        val w = 240; val h = 240   // must contain the whole crop once offset by 8
        return Fixture(
            src = IntArray(w * h) { 0xff000000.toInt() or r.nextInt(0x1000000) },
            w = w, h = h,
            image = FloatArray(3 * n * n) { r.nextFloat() },
            mask = FloatArray(n * n) { 1f },           // full face, so nothing else trims
            forward = doubleArrayOf(1.0, 0.0, -8.0, 0.0, 1.0, -8.0),
        )
    }

    @Test fun aBottomCropRestoresOriginalPixelsInTheMouthBand() {
        val f = setup()
        val uncropped = V2Composite.blendProfiledWithProtection(
            f.src, f.w, f.h, f.forward, f.image, f.mask, false, null, V2Composite.Profile(), null)
        val crop = V2MaskCrop.build(n, 0f, 30f, 0f, 0f).mask!!
        val cropped = V2Composite.blendProfiledWithCrop(
            f.src, f.w, f.h, f.forward, f.image, f.mask, false, null, V2Composite.Profile(), null, crop)

        // forward is identity minus 8, so aligned-crop y 0.90*N lands near frame y 0.90*N-8:
        // the chin/mouth band the bottom slider is meant to target.
        val mouthY = (n * 0.90f).toInt() - 8
        val midX = n / 2 - 8
        assertEquals("mouth band must be the untouched original",
            f.src[mouthY * f.w + midX], cropped[mouthY * f.w + midX])
        assertNotEquals("but the swap must still be doing something there without a crop",
            f.src[mouthY * f.w + midX], uncropped[mouthY * f.w + midX])

        // The eye band must be unaffected by a bottom crop.
        val eyeY = (n * 0.40f).toInt() - 8
        assertEquals("eye band should stay swapped",
            uncropped[eyeY * f.w + midX], cropped[eyeY * f.w + midX])
    }

    @Test fun anAllZeroCropChangesNothingAtAll() {
        val f = setup()
        val a = V2Composite.blendProfiledWithProtection(
            f.src, f.w, f.h, f.forward, f.image, f.mask, false, null, V2Composite.Profile(), null)
        val b = V2Composite.blendProfiledWithCrop(
            f.src, f.w, f.h, f.forward, f.image, f.mask, false, null, V2Composite.Profile(), null, null)
        assertArrayEquals("a null crop mask must be a no-op", a, b)
    }

    @Test fun aCropOfTheWrongSizeIsRejected() {
        val f = setup()
        assertThrows(IllegalArgumentException::class.java) {
            V2Composite.blendProfiledWithCrop(
                f.src, f.w, f.h, f.forward, f.image, f.mask, false, null,
                V2Composite.Profile(), null, FloatArray(10))
        }
    }
}
