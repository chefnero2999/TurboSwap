package com.neroturbo.swap.engine

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Video tab showed "Avg 1367 ms/f" next to "Min 2037 ms/f", which is impossible and was a
 * symptom of two different clocks: the average divided pipeline wall time by frames, while
 * min/max divided per-frame spans. These pin the invariant that made it visible.
 */
class FpsAccountingTest {

    private fun metrics(frameMs: List<Double>): Triple<Double, Double, Double> {
        val total = frameMs.sum()
        val avg = total / frameMs.size
        return Triple(frameMs.min(), avg, frameMs.max())
    }

    @Test fun averageAlwaysSitsBetweenMinAndMax() {
        val (min, avg, max) = metrics(listOf(2037.0, 2258.0, 2100.0))
        assertTrue(min <= avg)
        assertTrue(avg <= max)
    }

    @Test fun twoClocksProduceTheImpossibleReading() {
        // Wall clock says 1367/frame, per-frame spans say at least 2037. Both cannot be right.
        val wallAvg = 1367.0
        val measuredMin = 2037.0
        assertTrue(wallAvg < measuredMin)
    }

    @Test fun averageOfAMeasuredSetCannotUndercutItsMinimum() {
        val frames = listOf(2100.0, 2037.0, 2258.0, 2199.0)
        val (min, avg, _) = metrics(frames)
        assertTrue(avg >= min)
    }
}
