package com.neroturbo.swap.v2

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic blank frames only. Verifies sequential use and dimension changes on device. */
@RunWith(AndroidJUnit4::class)
class V2DetectorReuseInstrumentedTest {
    @Test fun repeatedFullAndReducedFramesRemainUsable() = runBlocking {
        for (smallInput in listOf(false, true)) {
            val detector = V2VideoDetector(fastMode = false, smallInput = smallInput)
            try {
                for ((index, size) in listOf(640 to 480, 640 to 480, 800 to 480).withIndex()) {
                    val pixels = IntArray(size.first * size.second) { 0xff202020.toInt() }
                    val frame = V2DecodedFrame(pixels, size.first, size.second, index * 33_333L)
                    try {
                        val points = detector.detect(frame)
                        points?.fill(0f)
                    } finally { frame.close() }
                }
                assertEquals(3L, detector.outcomeCounts()["callsCompleted"])
            } finally { detector.close() }
        }
    }
}
