package com.neroturbo.swap.v2

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sqrt

class V2SourceFusionTest {
    @Test fun accumulatorMatchesOriginalFormulaExactlyForManySources() {
        val random = java.util.Random(181)
        for (count in listOf(2, 3, 6, 19)) {
            val embeddings = List(count) { FloatArray(512) { random.nextFloat()*2f-1f } }
            val features = List(count) { FloatArray(512*7*7) { random.nextFloat()*2f-1f } }
            val es = DoubleArray(512); val fs = DoubleArray(512*7*7)
            for (s in 0 until count) {
                var norm2=0.0
                for (v in embeddings[s]) norm2+=v.toDouble()*v
                val norm=sqrt(norm2)
                for (i in es.indices) es[i]+=embeddings[s][i]/norm
                for (i in fs.indices) fs[i]+=features[s][i]/count.toDouble()
            }
            var norm2=0.0; for (v in es) norm2+=v*v
            val expectedEmbedding=FloatArray(es.size) { (es[it]/sqrt(norm2)).toFloat() }
            val expectedFeature=FloatArray(fs.size) { fs[it].toFloat() }
            V2SourceFusion(count).use { fusion ->
                for (s in 0 until count) fusion.add(embeddings[s],features[s])
                fusion.finish().use { result ->
                    assertArrayEquals(expectedEmbedding,result.embedding,0f)
                    assertArrayEquals(expectedFeature,result.feature,0f)
                }
            }
        }
    }
    @Test fun rejectsIncompleteExcessNonfiniteZeroAndCancelledEmbeddings() {
        val valid=FloatArray(512) { if(it==0) 1f else 0f }; val feature=FloatArray(512*7*7)
        V2SourceFusion(2).use { fusion ->
            fusion.add(valid,feature)
            try { fusion.finish(); fail("incomplete accepted") } catch (_: IllegalStateException) { }
            val bad=valid.copyOf();bad[3]=Float.NaN
            try { fusion.add(bad,feature); fail("NaN accepted") } catch (_: IllegalArgumentException) { }
            try { fusion.add(FloatArray(512),feature); fail("zero accepted") } catch (_: IllegalArgumentException) { }
            fusion.add(valid,feature)
            try { fusion.add(valid,feature); fail("extra accepted") } catch (_: IllegalStateException) { }
            val result=fusion.finish();assertEquals(1f,result.embedding[0],0f);result.close()
            assertEquals(0f,result.embedding[0],0f)
            try { fusion.finish(); fail("repeat finish accepted") } catch (_: IllegalStateException) { }
        }
        V2SourceFusion(2).use { fusion ->
            fusion.add(valid,feature);fusion.add(FloatArray(512) { -valid[it] },feature)
            try { fusion.finish();fail("opposite embeddings accepted") } catch (_: IllegalArgumentException) { }
        }
    }
}
