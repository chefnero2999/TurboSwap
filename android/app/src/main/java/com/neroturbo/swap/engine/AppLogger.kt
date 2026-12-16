package com.neroturbo.swap.engine

import android.content.Context
import android.os.Build
import com.neroturbo.swap.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppLogger {

    /** ~2 MB: the last 10-20 renders. Big enough for the clip that just broke. */
    private const val MAX_BYTES = 2 * 1024 * 1024L
    private val lock = Any()
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    private fun logFile(context: Context): File {
        val dir = File(context.filesDir, "logs").apply { mkdirs() }
        return File(dir, "turboswap_debug.log")
    }

    /**
     * A line is only ever written if it contains no pixels.
     *
     * The logger exists to explain a failed render, never to record what was rendered. A
     * path can name a private photo, so any message carrying a file path or a content URI is
     * refused outright rather than redacted: a redacted path still leaks its shape.
     */
    internal fun leaksPixels(message: String): Boolean {
        val m = message.lowercase()
        return m.contains("content://") || m.contains("file://") ||
            m.contains(".jpg") || m.contains(".jpeg") || m.contains(".png") ||
            m.contains(".webp") || m.contains(".mp4") || m.contains(".heic")
    }

    fun log(context: Context?, tag: String, message: String) {
        if (context == null) return
        try {
            if (leaksPixels(message)) return
            synchronized(lock) {
                val f = logFile(context)
                if (f.exists() && f.length() > MAX_BYTES) {
                    val tail = f.readLines().takeLast(600).joinToString("\n")
                    f.writeText("$tail\n")
                }
                val ts = fmt.format(Date())
                f.appendText("[$ts][$tag] $message\n")
            }
        } catch (_: Throwable) {
        }
    }

    fun readRecent(context: Context, maxLines: Int = 250): String {
        return try {
            synchronized(lock) {
                val f = logFile(context)
                if (!f.exists()) return "No diagnostic logs recorded yet.\nEnable 'Diagnostic Debug Logs' in Settings to record engine timings and errors."
                val lines = f.readLines()
                if (lines.isEmpty()) return "Log file is empty."
                lines.takeLast(maxLines).joinToString("\n")
            }
        } catch (_: Throwable) {
            "Unable to read log file."
        }
    }

    fun clear(context: Context) {
        try {
            synchronized(lock) {
                val f = logFile(context)
                if (f.exists()) f.delete()
            }
        } catch (_: Throwable) {
        }
    }

    fun capBytes(): Long = MAX_BYTES

    fun sizeBytes(context: Context): Long {
        return try {
            val f = logFile(context)
            if (f.exists()) f.length() else 0L
        } catch (_: Throwable) {
            0L
        }
    }

    fun createBugReportFile(
        context: Context,
        category: String,
        description: String,
        includeLogs: Boolean
    ): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val out = File(dir, "TurboSwap_BugReport_${System.currentTimeMillis()}.txt")
        val settings = AppSettings.load(context)
        val hw = SwapController.lastHardwareReport
        val models = ModelHubManager.catalog.map { spec ->
            val f = ModelHubManager.resolveInstalledFile(context, spec.id)
            "${spec.id}: ${if (f != null) "INSTALLED (${f.name})" else "missing"}"
        }.joinToString("\n  ")

        val sb = StringBuilder()
        sb.appendLine("===== TurboSwap Bug Report =====")
        sb.appendLine("Version: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})")
        sb.appendLine("Timestamp: ${fmt.format(Date())}")
        sb.appendLine("Category: $category")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
        sb.appendLine("SoC / RAM: ${hw?.socLabel ?: "Unknown"} · ${hw?.ramTotalMb ?: 0} MB · GPU: ${hw?.gpuProfile ?: "Unknown"}")
        sb.appendLine("Execution Mode: ${NeuralFaceEngine.executionModeLabel}")
        sb.appendLine("Profile: ${settings.powerProfile} | Threads: ${settings.onnxThreads} | Accel: ${settings.acceleratorMode} | ORT Cache: ${settings.useOrtCache}")
        sb.appendLine("Strict Offline Mode: ${settings.strictOfflineMode} | Debug Logging: ${settings.debugLoggingEnabled}")
        sb.appendLine()
        sb.appendLine("--- User Description ---")
        sb.appendLine(description.ifBlank { "(No description entered)" })
        sb.appendLine()
        sb.appendLine("--- Installed Models ---")
        sb.appendLine("  $models")
        if (includeLogs) {
            sb.appendLine()
            sb.appendLine("--- Recent Diagnostic Logs ---")
            sb.appendLine(readRecent(context, 400))
        }
        out.writeText(sb.toString())
        return out
    }
}
