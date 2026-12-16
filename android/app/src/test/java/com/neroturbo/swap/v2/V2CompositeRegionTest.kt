package com.neroturbo.swap.v2

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.util.Random
import kotlin.math.cos
import kotlin.math.sin

class V2CompositeRegionTest {
    @Test fun regionMatchesReferenceForRotationsShearsAndOffscreenFaces() {
        val rng = Random(2066)
        val width = 180; val height = 144
        val original = IntArray(width * height) { 0xff000000.toInt() or rng.nextInt(0x1000000) }
        val image = FloatArray(3 * 224 * 224) { rng.nextFloat() }
        val mask = FloatArray(224 * 224) { if (rng.nextFloat() > 0.35f) 1f else 0f }
        val transforms = mutableListOf(
            doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0),
            doubleArrayOf(1.0, 0.0, 10000.0, 0.0, 1.0, 10000.0),
            doubleArrayOf(0.000000001, 0.0, 3.0, 0.0, 0.000000001, 5.0),
            doubleArrayOf(1e10, 0.0, 0.0, 0.0, 1e10, 0.0),
            doubleArrayOf(0.0, 0.0, 110.0, 0.0, 0.0, 100.0)
        )
        repeat(30) {
            val angle = rng.nextDouble() * 6.28
            val a = 0.4 + rng.nextDouble() * 4
            val b = 0.4 + rng.nextDouble() * 4
            transforms.add(doubleArrayOf(a * cos(angle), -b * sin(angle), rng.nextDouble() * 600 - 300,
                a * sin(angle), b * cos(angle), rng.nextDouble() * 600 - 300))
        }
        for (matrix in transforms) {
            val expected = V2Composite.blendReference(original, width, height, matrix, image, mask)
            val actual = V2Composite.blend(original, width, height, matrix, image, mask)
            assertArrayEquals("ROI must match reference for ${matrix.contentToString()}", expected, actual)
        }
    }
}
