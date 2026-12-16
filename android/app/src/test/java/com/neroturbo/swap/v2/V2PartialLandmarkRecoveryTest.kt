package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test

class V2PartialLandmarkRecoveryTest {
    private fun face(dx: Float = 0f, dy: Float = 0f) = floatArrayOf(
        30f+dx,30f+dy, 50f+dx,30f+dy, 40f+dx,40f+dy, 32f+dx,50f+dy, 48f+dx,50f+dy)
    private fun box(dx: Float = 0f, dy: Float = 0f) = V2PartialLandmarkRecovery.Box(20f+dx,20f+dy,60f+dx,60f+dy)
    private fun partial(points: FloatArray, vararg missing: Int): FloatArray = points.copyOf().also { p ->
        for (i in missing) { p[i*2] = Float.NaN; p[i*2+1] = Float.NaN }
    }
    private fun seeded(): V2PartialLandmarkRecovery = V2PartialLandmarkRecovery().also { it.seed(face(),box(),120,100,0) }
    @Test fun tracksSmallSyntheticTranslationButNeverUsesReconstructionAsNewSeed() {
        val r = seeded()
        val expected = face(2f, 1f)
        val one = r.recover(partial(expected, 1),box(2f,1f),120,100,33_333)!!
        assertArrayEquals(expected, one, .0001f)
        val two = r.recover(partial(expected, 1, 3),box(2f,1f),120,100,66_666)!!
        assertArrayEquals(expected,two,.0001f)
        assertNull(r.recover(partial(expected, 1),box(2f,1f),120,100,99_999))
        assertNull(r.recover(partial(expected, 1),box(2f,1f),120,100,133_332))
    }
    @Test fun rejectsMissingSeedNoFaceAndExplicitReset() {
        val r = V2PartialLandmarkRecovery()
        assertNull(r.recover(partial(face(),1),box(),120,100,1))
        r.seed(face(),box(),120,100,0); r.reset()
        assertNull(r.recover(partial(face(),1),box(),120,100,33_333))
    }
    @Test fun failsClosedOnFastJumpBoxSwitchGapsAndTimeReset() {
        assertNull(seeded().recover(partial(face(30f),1),box(30f),120,100,33_333))
        assertNull(seeded().recover(partial(face(),1),box(45f),120,100,33_333))
        assertNull(seeded().recover(partial(face(),1),box(),120,100,160_001))
        assertNull(seeded().recover(partial(face(),1),box(),120,100,0))
        assertNull(seeded().recover(partial(face(),1),box(),121,100,33_333))
    }
    @Test fun requiresThreeNoncollinearAnchorsAndRejectsBrokenGeometry() {
        assertNull(seeded().recover(partial(face(),1,2,3),box(),120,100,33_333))
        assertNull(seeded().recover(partial(face(),0,1,3,4),box(),120,100,33_333))
        val malformed = partial(face(),1); malformed[2] = 42f
        assertNull(seeded().recover(malformed,box(),120,100,33_333))
        val implausible = partial(face(),1); implausible[4] += 14f
        assertNull(seeded().recover(implausible,box(),120,100,33_333))
        assertNull(seeded().recover(partial(face(),1), V2PartialLandmarkRecovery.Box(Float.NaN,0f,1f,1f),120,100,33_333))
    }
    @Test fun smallRotationIsRecoveredButLargeRotationAndReflectionFailClosed() {
        fun rotated(degrees: Double): FloatArray {
            val rad = Math.toRadians(degrees); val c = kotlin.math.cos(rad); val s = kotlin.math.sin(rad)
            return face().also { p -> for (i in 0..4) {
                val x = p[2*i]-40.0; val y = p[2*i+1]-40.0
                p[2*i] = (40 + c*x - s*y).toFloat(); p[2*i+1] = (40 + s*x + c*y).toFloat()
            } }
        }
        val expected = rotated(10.0)
        assertArrayEquals(expected, seeded().recover(partial(expected,1),box(),120,100,33_333),.0001f)
        assertNull(seeded().recover(partial(rotated(40.0),1),box(),120,100,33_333))
        val reflected = face().also { for (i in 0..4) it[2*i] = 80f-it[2*i] }
        assertNull(seeded().recover(partial(reflected,1),box(),120,100,33_333))
    }
    @Test fun completeFrameReseedsAndCopiesAreIndependent() {
        val r = seeded(); val returned = r.recover(partial(face(),1),box(),120,100,33_333)!!
        returned.fill(0f)
        val fresh = face(1f); r.seed(fresh,box(1f),120,100,66_666); fresh.fill(0f)
        assertArrayEquals(face(1f),r.recover(partial(face(1f),1),box(1f),120,100,99_999),.0001f)
    }
}
