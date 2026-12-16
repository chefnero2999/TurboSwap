package com.neroturbo.swap.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Append-only record of every self-test run.
 *
 * Why a log and not a single readout: "is this build faster than the last one" cannot be
 * answered from one measurement. The user changes a provider, a mask size or a whole build,
 * and needs the previous numbers to compare against. The lab readout is overwritten on every
 * run, so before this existed the only comparison available was memory.
 *
 * Stored as one JSON object per line in the app's files directory. Capped and rotated so it
 * cannot grow without limit. Written off the main thread by the caller.
 */
internal object BenchmarkLog {

    private const val FILE_NAME = "benchmark-log.jsonl"
    private const val MAX_RECORDS = 200

    private fun file(context: Context) = File(context.filesDir, FILE_NAME)

    /** Appends one run. Returns the number of records now stored. */
    fun append(context: Context, record: Map<String, Any?>): Int {
        val f = file(context)
        val json = JSONObject()
        json.put("at", System.currentTimeMillis())
        json.put("iso", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()))
        for ((k, v) in record) {
            when (v) {
                null -> json.put(k, JSONObject.NULL)
                is Map<*, *> -> json.put(k, JSONObject(v))
                is List<*> -> json.put(k, JSONArray(v))
                else -> json.put(k, v)
            }
        }
        f.appendText(json.toString() + "\n")
        trim(context)
        return count(context)
    }

    private fun trim(context: Context) {
        val f = file(context)
        val lines = f.readLines().filter { it.isNotBlank() }
        if (lines.size <= MAX_RECORDS) return
        f.writeText(lines.takeLast(MAX_RECORDS).joinToString("\n", postfix = "\n"))
    }

    fun count(context: Context): Int =
        file(context).takeIf { it.exists() }?.readLines()?.count { it.isNotBlank() } ?: 0

    /**
     * Most recent [limit] records, newest first.
     *
     * Parsed leniently: a single corrupt line is skipped rather than discarding the history,
     * because the whole value of this file is surviving across builds where the record shape
     * may have changed.
     */
    fun read(context: Context, limit: Int = 50): List<Map<String, Any?>> {
        val f = file(context)
        if (!f.exists()) return emptyList()
        val out = mutableListOf<Map<String, Any?>>()
        for (line in f.readLines().filter { it.isNotBlank() }) {
            try {
                out.add(toMap(JSONObject(line)))
            } catch (_: Throwable) {
                // Skip and keep going.
            }
        }
        return out.asReversed().take(limit)
    }

    fun clear(context: Context): Boolean = file(context).let { if (it.exists()) it.delete() else true }

    private fun toMap(o: JSONObject): Map<String, Any?> {
        val m = mutableMapOf<String, Any?>()
        for (key in o.keys()) {
            m[key] = when (val v = o.get(key)) {
                is JSONArray -> (0 until v.length()).map { v.get(it) }
                is JSONObject -> toMap(v)
                JSONObject.NULL -> null
                else -> v
            }
        }
        return m
    }
}
