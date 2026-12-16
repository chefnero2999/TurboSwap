package com.neroturbo.swap.v2

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Private bounded failure-report history; no photos, thumbnails, paths, URIs or exception text. */
internal object V2ReportHistory {
    private const val LIMIT = 20
    private const val MAX_BYTES = 512 * 1024
    private val lock = Any()
    private fun atomic(context: Context) = AtomicFile(File(context.filesDir, "v2_failure_reports.json"))
    private fun readLocked(file: AtomicFile): MutableList<Map<String, Any>> {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return mutableListOf()
        val bytes = file.openRead().use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n == 0) continue
                require(output.size().toLong() + n <= MAX_BYTES) { "Report history exceeds size limit" }
                output.write(buffer, 0, n)
            }
            output.toByteArray()
        }
        val array = JSONArray(bytes.toString(Charsets.UTF_8))
        require(array.length() <= LIMIT) { "Report history exceeds item limit" }
        val entries = mutableListOf<Map<String, Any>>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val time = item.getLong("timestampMs")
            require(time >= 0)
            val report = item.getJSONObject("report")
            val source = report.getJSONObject("v2Report")
            val details = linkedMapOf<String, Any?>()
            val keys = source.keys()
            while(keys.hasNext()) { val key = keys.next(); details[key] = source.opt(key) }
            val sanitized = V2ReportHistoryPolicy.sanitize(mapOf("kind" to report.optString("kind"), "v2Report" to details))
            entries.add(mapOf("timestampMs" to time, "report" to sanitized))
        }
        return entries
    }
    fun list(context: Context): List<Map<String, Any>> = synchronized(lock) { readLocked(atomic(context)).toList() }
    fun record(context: Context, report: Map<String, Any?>) = synchronized(lock) {
        val sanitized = V2ReportHistoryPolicy.sanitize(report)
        @Suppress("UNCHECKED_CAST") val details = sanitized["v2Report"] as Map<String, Any>
        val id = details["Run ID"]
        val file = atomic(context)
        val previous = readLocked(file)
        val kept = previous.filter { entry ->
            @Suppress("UNCHECKED_CAST")
            val other = ((entry["report"] as Map<String, Any>)["v2Report"] as Map<String, Any>)["Run ID"]
            other != id
        }
        val all = listOf(mapOf("timestampMs" to System.currentTimeMillis(), "report" to sanitized)) + kept.take(LIMIT - 1)
        val array = JSONArray()
        for (entry in all) array.put(JSONObject(entry))
        val encoded = array.toString().toByteArray(Charsets.UTF_8)
        require(encoded.size <= MAX_BYTES) { "Report history exceeds size limit" }
        val output = file.startWrite()
        try { output.write(encoded); file.finishWrite(output) }
        catch (t: Throwable) { file.failWrite(output); throw t }
    }
    fun clear(context: Context) = synchronized(lock) {
        val file = atomic(context)
        file.delete()
        check(!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists() && !File(file.baseFile.path + ".new").exists()) {
            "Could not clear report history"
        }
    }
}
