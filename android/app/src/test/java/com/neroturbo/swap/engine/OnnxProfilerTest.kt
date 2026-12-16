package com.neroturbo.swap.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The profiler exists to settle arguments that total frame times could not: whether the
 * accelerator ran any nodes. These tests pin the arithmetic and the verdicts, so a wrong
 * answer about a provider has to come from ORT, not from the parser.
 */
class OnnxProfilerTest {

    private fun node(op: String, provider: String, durUs: Double) =
        """{"cat":"Node","name":"$op","dur":$durUs,"args":{"provider":"$provider","op_name":"$op"}}"""

    private fun setup(name: String, durUs: Double) =
        """{"cat":"Session","name":"$name","dur":$durUs}"""

    @Test
    fun splitsNodeTimeBetweenProvidersAndNamesTheDominantOne() {
        val trace = "[${
            listOf(
                setup("session_initialization", 250_000.0),
                node("Conv_1", "CPUExecutionProvider", 1_000.0),
                node("Conv_2", "CPUExecutionProvider", 3_000.0),
                node("MatMul_3", "XnnpackExecutionProvider", 6_000.0)
            ).joinToString(",")
        }]"

        val r = OnnxProfiler.parse(trace)

        assertTrue(r.ok)
        assertEquals(3, r.nodeCount)
        // Node time only: the 250 ms session setup must not inflate the per-frame picture.
        assertEquals(10.0, r.totalNodeMs, 0.001)
        assertEquals(250.0, r.totalSetupMs, 0.001)
        assertEquals("XNNPACK", r.dominantProvider)

        val cpu = r.providers.first { it.provider == "CPU" }
        val xnn = r.providers.first { it.provider == "XNNPACK" }
        assertEquals(2, cpu.nodes)
        assertEquals(4.0, cpu.totalMs, 0.001)
        assertEquals(0.4, cpu.share, 0.0001)
        assertEquals(1, xnn.nodes)
        assertEquals(0.6, xnn.share, 0.0001)
    }

    @Test
    fun namesTheSlowestNodeAndItsProvider() {
        val trace = "[${
            listOf(
                node("Gemm_7", "CPUExecutionProvider", 9_500.0),
                node("Relu_8", "CPUExecutionProvider", 100.0)
            ).joinToString(",")
        }]"

        val r = OnnxProfiler.parse(trace)

        assertEquals("Gemm_7", r.slowest.first().opName)
        assertEquals("CPU", r.slowest.first().provider)
        assertEquals(9.5, r.slowest.first().ms, 0.001)
        assertTrue(OnnxProfiler.summarise(r).contains("Gemm_7"))
    }

    @Test
    fun cpuOnlyTraceIsCalledOutAsTheAcceleratorGettingNothing() {
        val trace = "[${
            listOf(
                node("Conv_1", "CPUExecutionProvider", 500.0),
                node("Conv_2", "CPUExecutionProvider", 500.0)
            ).joinToString(",")
        }]"

        val summary = OnnxProfiler.summarise(OnnxProfiler.parse(trace))

        assertTrue(summary.contains("every node ran on CPU"))
        assertTrue(summary.contains("never got any work"))
    }

    @Test
    fun traceWithoutNodeEventsFailsInsteadOfReportingZeroes() {
        val r = OnnxProfiler.parse("[${setup("session_initialization", 250_000.0)}]")

        assertFalse(r.ok)
        assertEquals(0, r.nodeCount)
        assertEquals("none", r.dominantProvider)
        assertTrue(r.error != null)
        assertTrue(OnnxProfiler.summarise(r).contains("no node data"))
    }

    @Test
    fun unreadableTraceDoesNotThrow() {
        val r = OnnxProfiler.parse("<html>502 Bad Gateway</html>")

        assertFalse(r.ok)
        assertEquals("none", r.dominantProvider)
    }
    @Test
    fun aProviderThatDidWorkNeverPrintsAsZeroPercent() {
        // The real device trace: XNNPACK ran 24 nodes for 4 ms against CPU's 4888 ms. Rounded
        // to whole percents that printed "(0%)", which read as "XNNPACK did nothing" when in
        // fact it had executed 24 nodes.
        val trace = "[${
            listOf(
                node("Conv_1", "CPUExecutionProvider", 4_888_000.0),
                node("Conv_2", "XnnpackExecutionProvider", 4_000.0)
            ).joinToString(",")
        }]"

        val summary = OnnxProfiler.summarise(OnnxProfiler.parse(trace))

        assertTrue(summary.contains("XNNPACK 1 nodes 4 ms (<1%)"))
        assertTrue(summary.contains("(100%)"))
    }

    @Test
    fun htpProviderNamesAreRecognisedInsteadOfPassedThroughRaw() {
        // "INFP-8bit" is how the HTP backend names itself. Unrecognised, it read as a
        // mystery provider and hid the one case where an accelerator really ran nodes.
        val trace = "[${node("Conv_9", "INFP-8bit", 5_000.0)}]"

        val r = OnnxProfiler.parse(trace)

        assertEquals("QNN-HTP", r.dominantProvider)
        assertTrue(OnnxProfiler.summarise(r).contains("every node ran on QNN-HTP"))
    }

    @Test
    fun nodeTimeIsAttributedToTheModelThatSpentIt() {
        // One swap opens several models. Without the slot tag a slow Conv could belong to
        // the swapper or the masker and the trace could not say which.
        fun tagged(op: String, slot: String, durUs: Double) =
            """{"cat":"Node","name":"$op","dur":$durUs,"args":{"provider":"CPUExecutionProvider","op_name":"$op","nr_slot":"$slot"}}"""
        val trace = "[${
            listOf(
                tagged("Conv_a", "swapper", 9_000.0),
                tagged("Conv_b", "swapper", 1_000.0),
                tagged("Conv_c", "masker", 2_000.0)
            ).joinToString(",")
        }]"

        val r = OnnxProfiler.parse(trace)

        assertEquals(2, r.byModel.size)
        assertEquals("swapper", r.byModel.first().slot)
        assertEquals(10.0, r.byModel.first().totalMs, 0.001)
        assertEquals(0.8333, r.byModel.first().share, 0.001)
        val split = OnnxProfiler.modelSplit(r)!!
        assertTrue(split.contains("swapper 10 ms (83%)"))
        assertTrue(split.contains("masker 2 ms (17%)"))
        // The summary carries it too, so a copied log line keeps the attribution.
        assertTrue(OnnxProfiler.summarise(r).contains("by model: swapper"))
    }

    @Test
    fun aSingleModelTraceDoesNotInventAModelSplit() {
        val trace = "[${node("Conv_1", "CPUExecutionProvider", 1_000.0)}]"

        val r = OnnxProfiler.parse(trace)

        assertEquals(1, r.byModel.size)
        // One model is not a split; printing it would be noise on every single-model trace.
        org.junit.Assert.assertNull(OnnxProfiler.modelSplit(r))
    }
}
