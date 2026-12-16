package com.neroturbo.swap.v2

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Uses only the test package's private files, never the target app's report history. */
@RunWith(AndroidJUnit4::class)
class V2ReportHistoryInstrumentedTest {
    private fun report(id: String): Map<String, Any> = V2RenderReport.completed("test+1", id, 30, 20, 0, 1000,
        false, 1, false, true, 2, false, false, 5, 3, false, 1234, emptyMap(),
        statusOverride = "Cancelled and discarded; counters are partial", inputCodec = "video/avc")

    @Test fun historyIsPrivateBoundedDeduplicatedAndReadableAfterNewInstances() {
        val context=InstrumentationRegistry.getInstrumentation().context
        V2ReportHistory.clear(context)
        try {
            val ids=List(22) { UUID.randomUUID().toString() }
            ids.forEach { V2ReportHistory.record(context,report(it)) }
            var history=V2ReportHistory.list(context)
            assertEquals(20,history.size)
            fun id(entry: Map<String,Any>): Any? {
                val r=entry["report"] as Map<*,*>;return (r["v2Report"] as Map<*,*>)["Run ID"]
            }
            assertEquals(ids.last(),id(history.first()))
            assertTrue(history.none { id(it)==ids.first() })
            V2ReportHistory.record(context,report(ids.last()))
            history=V2ReportHistory.list(context)
            assertEquals(20,history.size);assertEquals(1,history.count { id(it)==ids.last() })
            assertFalse(history.toString().contains("content://"))
            val file=File(context.filesDir,"v2_failure_reports.json")
            assertTrue(file.isFile)
        } finally { V2ReportHistory.clear(context) }
        assertTrue(V2ReportHistory.list(context).isEmpty())
    }
    @Test fun corruptHistoryIsNotOverwrittenSilently() {
        val context=InstrumentationRegistry.getInstrumentation().context
        V2ReportHistory.clear(context)
        val file=File(context.filesDir,"v2_failure_reports.json")
        try {
            file.writeText("not-json")
            try { V2ReportHistory.record(context,report(UUID.randomUUID().toString()));fail("corruption overwritten") }
            catch (_: Exception) { }
            assertEquals("not-json",file.readText())
        } finally { V2ReportHistory.clear(context) }
    }
}
