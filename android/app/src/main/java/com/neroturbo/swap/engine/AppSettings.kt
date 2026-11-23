package com.neroturbo.swap.engine

import android.content.Context

data class AppSettingsData(
    val themeMode: String = "dark",            // "dark" | "light"
    val accentId: String = "cyberTeal",        // "cyberTeal" | "electricCyan" | "neonViolet" | "amberPulse" | "roseCoral" | "dynamic"
    val fontId: String = "plusJakarta",        // "plusJakarta" | "poppins" | "spaceGrotesk" | "outfit" | "jetbrainsMono"
    val onnxThreads: Int = 4,                  // 2..6
    val previewMaxSide: Int = 1280,            // 960 | 1280 | 1440
    val exportFormat: String = "png",          // "png" | "jpeg"
    val exportJpegQuality: Int = 95,           // 85..100
    val activeSwapper: String = "auto",        // "auto" | "hififace" | "hyperswap_1a" | "simswap_256"
    val activeMasker: String = "auto",         // "auto" | "bisenet" | "bisenet_r34" | "xseg_1"
    val activeRestorer: String = "auto",       // "auto" | "gpen" | "gpen_512" | "gfpgan_14"
    val defaultSkinMatch: Float = 0.94f,
    val defaultRelight: Float = 0.85f,
    val defaultFeather: Float = 0.78f,
    val defaultAntiMosaic: Float = 0.65f,
    val defaultRestoreStrength: Float = 0.72f,
    val defaultIdentityBlend: Float = 1.0f,
    val defaultHdRestore: Boolean = true,
    val defaultKeepOcclusion: Boolean = true,
    // Video & UI/Vault defaults (v0.12.0)
    val defaultVideoMode: String = "adaptive_neural", // "adaptive_neural" | "turbo_3d"
    val defaultVideoResolution: Int = 720,            // 720 | 1080 | 1920
    val defaultVideoKeyframe: Int = 3,                // 1..6
    val defaultVideoFpsCap: Int = 24,                 // 0 | 15 | 24
    val defaultVideoLivePreview: Boolean = true,
    val defaultVideoShowMetrics: Boolean = true,
    val defaultVideoFaceRecMetric: Boolean = false,
    val autoSavePartialVideo: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val smoothAnimations: Boolean = true,
    val compactUiMode: Boolean = false,
    val onboardingCompleted: Boolean = false
) {
    fun toMap(): Map<String, Any> = mapOf(
        "themeMode" to themeMode,
        "accentId" to accentId,
        "fontId" to fontId,
        "onnxThreads" to onnxThreads,
        "previewMaxSide" to previewMaxSide,
        "exportFormat" to exportFormat,
        "exportJpegQuality" to exportJpegQuality,
        "activeSwapper" to activeSwapper,
        "activeMasker" to activeMasker,
        "activeRestorer" to activeRestorer,
        "defaultSkinMatch" to defaultSkinMatch.toDouble(),
        "defaultRelight" to defaultRelight.toDouble(),
        "defaultFeather" to defaultFeather.toDouble(),
        "defaultAntiMosaic" to defaultAntiMosaic.toDouble(),
        "defaultRestoreStrength" to defaultRestoreStrength.toDouble(),
        "defaultIdentityBlend" to defaultIdentityBlend.toDouble(),
        "defaultHdRestore" to defaultHdRestore,
        "defaultKeepOcclusion" to defaultKeepOcclusion,
        "defaultVideoMode" to defaultVideoMode,
        "defaultVideoResolution" to defaultVideoResolution,
        "defaultVideoKeyframe" to defaultVideoKeyframe,
        "defaultVideoFpsCap" to defaultVideoFpsCap,
        "defaultVideoLivePreview" to defaultVideoLivePreview,
        "defaultVideoShowMetrics" to defaultVideoShowMetrics,
        "defaultVideoFaceRecMetric" to defaultVideoFaceRecMetric,
        "autoSavePartialVideo" to autoSavePartialVideo,
        "hapticsEnabled" to hapticsEnabled,
        "smoothAnimations" to smoothAnimations,
        "compactUiMode" to compactUiMode,
        "onboardingCompleted" to onboardingCompleted
    )
}

object AppSettings {
    private const val PREFS_NAME = "turboswap_settings_v10"

    fun load(context: Context): AppSettingsData {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        return AppSettingsData(
            themeMode = p.getString("themeMode", "dark") ?: "dark",
            accentId = p.getString("accentId", "cyberTeal") ?: "cyberTeal",
            fontId = p.getString("fontId", "plusJakarta") ?: "plusJakarta",
            onnxThreads = p.getInt("onnxThreads", cpuCores).coerceIn(2, 6),
            previewMaxSide = p.getInt("previewMaxSide", 1280).coerceIn(720, 1600),
            exportFormat = p.getString("exportFormat", "png") ?: "png",
            exportJpegQuality = p.getInt("exportJpegQuality", 95).coerceIn(80, 100),
            activeSwapper = p.getString("activeSwapper", "auto") ?: "auto",
            activeMasker = p.getString("activeMasker", "auto") ?: "auto",
            activeRestorer = p.getString("activeRestorer", "auto") ?: "auto",
            defaultSkinMatch = p.getFloat("defaultSkinMatch", 0.94f).coerceIn(0f, 1f),
            defaultRelight = p.getFloat("defaultRelight", 0.85f).coerceIn(0f, 1f),
            defaultFeather = p.getFloat("defaultFeather", 0.78f).coerceIn(0.1f, 1f),
            defaultAntiMosaic = p.getFloat("defaultAntiMosaic", 0.65f).coerceIn(0f, 1f),
            defaultRestoreStrength = p.getFloat("defaultRestoreStrength", 0.72f).coerceIn(0f, 1f),
            defaultIdentityBlend = p.getFloat("defaultIdentityBlend", 1.0f).coerceIn(0.35f, 1f),
            defaultHdRestore = p.getBoolean("defaultHdRestore", true),
            defaultKeepOcclusion = p.getBoolean("defaultKeepOcclusion", true),
            defaultVideoMode = p.getString("defaultVideoMode", "adaptive_neural") ?: "adaptive_neural",
            defaultVideoResolution = p.getInt("defaultVideoResolution", 720),
            defaultVideoKeyframe = p.getInt("defaultVideoKeyframe", 3).coerceIn(1, 6),
            defaultVideoFpsCap = p.getInt("defaultVideoFpsCap", 24),
            defaultVideoLivePreview = p.getBoolean("defaultVideoLivePreview", true),
            defaultVideoShowMetrics = p.getBoolean("defaultVideoShowMetrics", true),
            defaultVideoFaceRecMetric = p.getBoolean("defaultVideoFaceRecMetric", false),
            autoSavePartialVideo = p.getBoolean("autoSavePartialVideo", true),
            hapticsEnabled = p.getBoolean("hapticsEnabled", true),
            smoothAnimations = p.getBoolean("smoothAnimations", true),
            compactUiMode = p.getBoolean("compactUiMode", false),
            onboardingCompleted = p.getBoolean("onboardingCompleted", false)
        )
    }

    fun update(context: Context, patch: Map<String, Any?>): AppSettingsData {
        val cur = load(context)
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        (patch["themeMode"] as? String)?.let { p.putString("themeMode", if (it == "light") "light" else "dark") }
        (patch["accentId"] as? String)?.let { p.putString("accentId", it) }
        (patch["fontId"] as? String)?.let { p.putString("fontId", it) }
        (patch["onnxThreads"] as? Number)?.let { p.putInt("onnxThreads", it.toInt().coerceIn(2, 6)) }
        (patch["previewMaxSide"] as? Number)?.let { p.putInt("previewMaxSide", it.toInt().coerceIn(720, 1600)) }
        (patch["exportFormat"] as? String)?.let { p.putString("exportFormat", if (it == "jpeg") "jpeg" else "png") }
        (patch["exportJpegQuality"] as? Number)?.let { p.putInt("exportJpegQuality", it.toInt().coerceIn(80, 100)) }
        (patch["activeSwapper"] as? String)?.let { p.putString("activeSwapper", it) }
        (patch["activeMasker"] as? String)?.let { p.putString("activeMasker", it) }
        (patch["activeRestorer"] as? String)?.let { p.putString("activeRestorer", it) }
        (patch["defaultSkinMatch"] as? Number)?.let { p.putFloat("defaultSkinMatch", it.toFloat().coerceIn(0f, 1f)) }
        (patch["defaultRelight"] as? Number)?.let { p.putFloat("defaultRelight", it.toFloat().coerceIn(0f, 1f)) }
        (patch["defaultFeather"] as? Number)?.let { p.putFloat("defaultFeather", it.toFloat().coerceIn(0.1f, 1f)) }
        (patch["defaultAntiMosaic"] as? Number)?.let { p.putFloat("defaultAntiMosaic", it.toFloat().coerceIn(0f, 1f)) }
        (patch["defaultRestoreStrength"] as? Number)?.let { p.putFloat("defaultRestoreStrength", it.toFloat().coerceIn(0f, 1f)) }
        (patch["defaultIdentityBlend"] as? Number)?.let { p.putFloat("defaultIdentityBlend", it.toFloat().coerceIn(0.35f, 1f)) }
        (patch["defaultHdRestore"] as? Boolean)?.let { p.putBoolean("defaultHdRestore", it) }
        (patch["defaultKeepOcclusion"] as? Boolean)?.let { p.putBoolean("defaultKeepOcclusion", it) }
        (patch["defaultVideoMode"] as? String)?.let { p.putString("defaultVideoMode", it) }
        (patch["defaultVideoResolution"] as? Number)?.let { p.putInt("defaultVideoResolution", it.toInt()) }
        (patch["defaultVideoKeyframe"] as? Number)?.let { p.putInt("defaultVideoKeyframe", it.toInt().coerceIn(1, 6)) }
        (patch["defaultVideoFpsCap"] as? Number)?.let { p.putInt("defaultVideoFpsCap", it.toInt()) }
        (patch["defaultVideoLivePreview"] as? Boolean)?.let { p.putBoolean("defaultVideoLivePreview", it) }
        (patch["defaultVideoShowMetrics"] as? Boolean)?.let { p.putBoolean("defaultVideoShowMetrics", it) }
        (patch["defaultVideoFaceRecMetric"] as? Boolean)?.let { p.putBoolean("defaultVideoFaceRecMetric", it) }
        (patch["autoSavePartialVideo"] as? Boolean)?.let { p.putBoolean("autoSavePartialVideo", it) }
        (patch["hapticsEnabled"] as? Boolean)?.let { p.putBoolean("hapticsEnabled", it) }
        (patch["smoothAnimations"] as? Boolean)?.let { p.putBoolean("smoothAnimations", it) }
        (patch["compactUiMode"] as? Boolean)?.let { p.putBoolean("compactUiMode", it) }
        (patch["onboardingCompleted"] as? Boolean)?.let { p.putBoolean("onboardingCompleted", it) }
        p.apply()
        val updated = load(context)
        if (updated.onnxThreads != cur.onnxThreads) {
            NeuralFaceEngine.reloadIfNeeded(context)
        }
        return updated
    }
}
