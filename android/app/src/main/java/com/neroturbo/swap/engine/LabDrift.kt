package com.neroturbo.swap.engine

import android.content.Context
import com.neroturbo.swap.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Drift: what changed in your settings, and what your settings are not doing.
 *
 * Lab experiment, docs/LAB_EXPERIMENTS.md section 2. Read-only.
 *
 * Two behaviours:
 *  a) [capture] writes a snapshot; [diff] compares current settings against one.
 *  b) [inert] is a list of settings that are known to have no effect on the current build
 *     path, each with the file and line that says so.
 *
 * PRIVACY — read before editing the allowlist.
 * [AppSettingsData] holds `vaultPinHash`. Drift's output is a file the user may share, so the
 * allowlist is an *allowlist on purpose*: a setting added to [AppSettingsData] in a future
 * build is not captured until someone adds it here. That is the safe default. A blocklist
 * would leak every future field by default, and the one that would leak worst is a PIN hash.
 *
 * `vaultPinSet` is derived as a boolean and is never the hash itself.
 */
object LabDrift {

    const val SNAPSHOT_FORMAT = 1

    /** File extension for snapshots, so import can validate before parsing. */
    const val SNAPSHOT_EXT = "json"

    /**
     * Keys Drift is allowed to write. Must be a subset of the keys in
     * [AppSettingsData.toMap] — [allowedKeysAreValid] asserts that in a unit test.
     *
     * `devEmail` is excluded: it is a personal address, not render configuration.
     * `vaultPinHash` is excluded and never appears in any output.
     */
    val ALLOWED_KEYS: List<String> = listOf(
        // Models — the settings most likely to explain a different-looking render.
        "activeSwapper", "activeMasker", "activeRestorer",
        "photoSwapper", "photoMasker", "photoRestorer",
        "videoSwapper", "videoMasker", "videoRestorer",
        // Execution
        "acceleratorMode", "xnnpackThreads", "onnxThreads", "nnapiFp16", "nnapiStrict",
        "useOrtCache", "strictOfflineMode", "debugLoggingEnabled",
        // Defaults that every render starts from
        "defaultSkinMatch", "defaultRelight", "defaultFeather", "defaultAntiMosaic",
        "defaultRestoreStrength", "defaultIdentityBlend", "defaultMaskExpand",
        "defaultGazePreserve", "defaultHdRestore", "defaultKeepOcclusion",
        // Video output
        "defaultVideoMode", "defaultVideoResolution", "defaultVideoKeyframe",
        "defaultVideoFpsCap", "defaultVideoLivePreview", "defaultVideoShowMetrics",
        "defaultVideoFaceRecMetric", "videoBitrateMbps", "videoCodec", "autoSavePartialVideo",
        // Photo output
        "previewMaxSide", "exportFormat", "exportJpegQuality",
        // Guards — these change render behaviour, so they belong in a diff
        "thermalGuardEnabled", "batteryGuardEnabled", "lowStorageGuardEnabled", "pinBigCores"
    )

    /** Never written, even if a future edit adds them to [ALLOWED_KEYS] by mistake. */
    private val DENY_KEYS = setOf("vaultPinHash", "devEmail")

    /** Settings that do nothing on the current build path, with the evidence for each. */
    fun inert(settings: AppSettingsData): List<Map<String, String>> = buildList {
        // Verified from the source in this repo. Each entry carries where it comes from, so a
        // reader can check it instead of trusting it. An entry that is out of date is worse
        // than no entry: it teaches the user to distrust the whole list.
        add(
            mapOf(
                "key" to "powerProfile",
                "current" to settings.powerProfile,
                "why" to "Kept for backward prefs compatibility only. Nothing reads it to make a " +
                    "decision. Source: AppSettings.kt, powerProfile field comment."
            )
        )
        add(
            mapOf(
                "key" to "acceleratorMode",
                "current" to settings.acceleratorMode,
                "why" to "This build has run 100% of ONNX nodes on CPU under every tier. " +
                    "Source: AppSettings.kt nnapiFp16 comment, which records 740 of 740 nodes on " +
                    "CPU on the reference device. Do not expect a speed-up from this setting."
            )
        )
        if (settings.acceleratorMode == "auto") {
            add(
                mapOf(
                    "key" to "acceleratorMode=auto",
                    "current" to "auto",
                    "why" to "'auto' is an alias for 'xnnpack', not a distinct mode. Source: " +
                        "AppSettings.kt acceleratorMode comment."
                )
            )
        }
        if (settings.acceleratorMode == "nnapi") {
            add(
                mapOf(
                    "key" to "acceleratorMode=nnapi",
                    "current" to "nnapi",
                    "why" to "NNAPI was removed as a user-facing choice and a migration rewrites " +
                        "a saved 'nnapi' to 'auto'. Seeing 'nnapi' here means the migration did " +
                        "not run on this install. Source: AppSettings.kt acceleratorMode comment."
                )
            )
        }
        // Derived/duplicated keys in toMap. They are not independent settings; a user who sees
        // them both change and assumes two things changed would be wrong.
        add(
            mapOf(
                "key" to "useNnapi / bigCorePinning / thermalGuard / batteryGuard",
                "current" to "derived",
                "why" to "Duplicate spellings of pinBigCores and the two guards, written by " +
                    "AppSettingsData.toMap for older clients. They are not separate settings and " +
                    "never need to be set on their own. Source: AppSettings.kt, " +
                    "AppSettingsData.toMap."
            )
        )
        // Same-idea pairs that read as related but are not interchangeable.
        add(
            mapOf(
                "key" to "onnxThreads vs xnnpackThreads",
                "current" to "${settings.onnxThreads} / ${settings.xnnpackThreads}",
                "why" to "Separate thread pools. With acceleratorMode set to neon or with XNNPACK " +
                    "falling back, xnnpackThreads has no effect. Source: AppSettings.kt " +
                    "xnnpackThreads comment."
            )
        )
    }

    /** The current settings, filtered by the allowlist. Never throws. */
    fun snapshotObject(context: Context): JSONObject {
        val data = AppSettings.load(context)
        val all = try {
            data.toMap()
        } catch (_: Throwable) {
            emptyMap()
        }
        val values = JSONObject()
        for (key in ALLOWED_KEYS) {
            if (key in DENY_KEYS) continue
            val v = all[key] ?: continue
            values.put(key, v)
        }
        // The one boolean about the vault that is safe to reveal.
        values.put("vaultPinSet", data.vaultPinHash.isNotBlank())

        return JSONObject().apply {
            put("turboswap_drift", SNAPSHOT_FORMAT)
            put("capturedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date()))
            put(
                "app",
                JSONObject().put("versionName", BuildConfig.VERSION_NAME).put("versionCode", BuildConfig.VERSION_CODE)
            )
            put("settings", values)
        }
    }

    /** Writes a snapshot to the cache exports dir and returns the file. */
    fun capture(context: Context, label: String = "snapshot"): Map<String, Any?> {
        val safeLabel = label.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40).ifBlank { "snapshot" }
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val name = "TurboSwap_Drift_${safeLabel}_${System.currentTimeMillis()}.$SNAPSHOT_EXT"
        val out = File(dir, name)
        return try {
            out.writeText(snapshotObject(context).toString(2))
            mapOf("ok" to true, "path" to out.absolutePath, "name" to name)
        } catch (t: Throwable) {
            mapOf("ok" to false, "error" to (t.message ?: "Could not write the snapshot"))
        }
    }

    /**
     * Compares current settings against a snapshot file.
     *
     * Never throws on a malformed file: the failure is returned as a message that names the
     * problem, because a diagnostics tool that crashes on bad input is worse than useless.
     */
    fun diff(context: Context, snapshotPath: String): Map<String, Any?> {
        val file = File(snapshotPath)
        if (!file.exists()) {
            return mapOf("ok" to false, "error" to "That snapshot file no longer exists.")
        }
        val parsed = try {
            JSONObject(file.readText())
        } catch (t: Throwable) {
            return mapOf(
                "ok" to false,
                "error" to "That file is not a Drift snapshot, or is damaged. " +
                    "(${t.message ?: "unreadable"})"
            )
        }

        val version = parsed.optInt("turboswap_drift", 0)
        if (version == 0) {
            return mapOf("ok" to false, "error" to "That file is not a Drift snapshot.")
        }
        if (version > SNAPSHOT_FORMAT) {
            return mapOf(
                "ok" to false,
                "error" to "That snapshot was made by a newer build (format $version). " +
                    "Update the app before comparing."
            )
        }

        val then = parsed.optJSONObject("settings") ?: JSONObject()
        val now = snapshotObject(context).optJSONObject("settings") ?: JSONObject()

        val changes = JSONArray()
        val added = JSONArray()
        val removed = JSONArray()

        for (key in ALLOWED_KEYS) {
            if (key in DENY_KEYS) continue
            val wasThere = then.has(key)
            val isThere = now.has(key)
            when {
                !wasThere && isThere -> added.put(
                    JSONObject().put("key", key).put("now", now.opt(key)?.toString() ?: "null")
                )
                wasThere && !isThere -> removed.put(
                    JSONObject().put("key", key).put("was", then.opt(key)?.toString() ?: "null")
                )
                wasThere && isThere -> {
                    val a = then.opt(key)?.toString() ?: "null"
                    val b = now.opt(key)?.toString() ?: "null"
                    if (a != b) changes.put(
                        JSONObject().put("key", key).put("was", a).put("now", b)
                    )
                }
            }
        }

        val capturedAt = parsed.optString("capturedAt", "unknown")
        val app = parsed.optJSONObject("app")
        val appLine = if (app != null) {
            "Made on ${app.optString("versionName", "?")} (build ${app.optInt("versionCode", 0)})"
        } else {
            "Made on an unknown build"
        }

        return mapOf(
            "ok" to true,
            "capturedAt" to capturedAt,
            "madeOn" to appLine,
            "changes" to changes,
            "added" to added,
            "removed" to removed,
            "changeCount" to changes.length(),
            "summary" to when {
                changes.length() == 0 && added.length() == 0 && removed.length() == 0 ->
                    "Nothing has changed since that snapshot."
                else ->
                    "${changes.length()} changed, ${added.length()} added, ${removed.length()} removed."
            },
            "reportText" to diffText(capturedAt, appLine, changes, added, removed)
        )
    }

    private fun diffText(
        capturedAt: String,
        madeOn: String,
        changes: JSONArray,
        added: JSONArray,
        removed: JSONArray
    ): String = buildString {
        appendLine("=== TurboSwap Drift ===")
        appendLine("Snapshot from: $capturedAt — $madeOn")
        appendLine()
        if (changes.length() == 0 && added.length() == 0 && removed.length() == 0) {
            appendLine("Nothing has changed since that snapshot.")
        }
        if (changes.length() > 0) {
            appendLine("--- Changed ---")
            for (i in 0 until changes.length()) {
                val o = changes.getJSONObject(i)
                appendLine("  ${o.getString("key")}: ${o.getString("was")}  ->  ${o.getString("now")}")
            }
        }
        if (added.length() > 0) {
            appendLine("--- Added since then (new settings, or new to this build) ---")
            for (i in 0 until added.length()) {
                val o = added.getJSONObject(i)
                appendLine("  ${o.getString("key")} = ${o.getString("now")}")
            }
        }
        if (removed.length() > 0) {
            appendLine("--- Gone (removed from the app since then) ---")
            for (i in 0 until removed.length()) {
                val o = removed.getJSONObject(i)
                appendLine("  ${o.getString("key")} was ${o.getString("was")}")
            }
        }
        appendLine()
        appendLine("vaultPinHash and devEmail are never written to a Drift file.")
    }

    // ---------------------------------------------------------------------------------
    // Test hooks. These exist so a unit test can hold the allowlist to its promise without
    // constructing an Android Context.
    // ---------------------------------------------------------------------------------

    /** Every key here must exist in [AppSettingsData.toMap]. Asserted by a unit test. */
    fun allowedKeysAreValid(availableKeys: Set<String>): List<String> =
        ALLOWED_KEYS.filter { it !in availableKeys }

    /** Every key [AppSettingsData.toMap] actually produces. Used to keep this file honest. */
    fun publishedKeys(): List<String> = AppSettings.loadPreviewKeys()

    /** Deny list must not intersect the allow list. Asserted by a unit test. */
    fun denyIntersectsAllow(): List<String> = ALLOWED_KEYS.filter { it in DENY_KEYS }

    /** Renders a filtered snapshot from a plain map, for tests. */
    fun filterForTest(all: Map<String, Any>): Map<String, Any> =
        ALLOWED_KEYS.filter { it !in DENY_KEYS && all.containsKey(it) }
            .associateWith { all.getValue(it) }
}
