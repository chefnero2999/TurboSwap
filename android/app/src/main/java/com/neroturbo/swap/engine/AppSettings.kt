package com.neroturbo.swap.engine

import android.content.Context

data class AppSettingsData(
    val themeMode: String = "dark",            // "dark" | "light"
    val accentId: String = "cyberTeal",        // "cyberTeal" | "electricCyan" | "neonViolet" | "amberPulse" | "roseCoral" | "custom"
    val fontId: String = "plusJakarta",        // "plusJakarta" | "poppins" | "spaceGrotesk" | "outfit" | "jetbrainsMono"
    val oledBlackMode: Boolean = false,
    val customHueDeg: Float = 172f,
    val fontScale: Float = 1.0f,
    val onnxThreads: Int = 4,                  // 2..6
    val previewMaxSide: Int = 1280,            // 960 | 1280 | 1440
    val exportFormat: String = "png",          // "png" | "jpeg"
    val exportJpegQuality: Int = 95,           // 85..100
    val activeSwapper: String = "auto",        // "auto" | "hififace" | "hyperswap_1a" | "simswap_256"
    val activeMasker: String = "auto",         // "auto" | "bisenet" | "bisenet_r34" | "xseg_1"
    val activeRestorer: String = "auto",       // "auto" | "gpen" | "gpen_512" | "gfpgan_14"
    val photoSwapper: String = "inherit",      // "inherit" | "auto" | "hififace" | "hyperswap_1a" | "simswap_256"
    val photoMasker: String = "inherit",
    val photoRestorer: String = "inherit",
    val videoSwapper: String = "inherit",
    val videoMasker: String = "inherit",
    val videoRestorer: String = "inherit",
    val powerProfile: String = "balanced",     // "balanced" | "turbo" | "cool"
    val acceleratorMode: String = "auto",      // "auto" | "xnnpack" | "nnapi" | "neon"
    val pinBigCores: Boolean = true,
    val thermalGuardEnabled: Boolean = true,
    val batteryGuardEnabled: Boolean = true,
    val lowStorageGuardEnabled: Boolean = true,
    val defaultSkinMatch: Float = 0.94f,
    val defaultRelight: Float = 0.85f,
    val defaultFeather: Float = 0.78f,
    val defaultAntiMosaic: Float = 0.65f,
    val defaultRestoreStrength: Float = 0.72f,
    val defaultIdentityBlend: Float = 1.0f,
    val defaultMaskExpand: Float = 0.0f,
    val defaultGazePreserve: Float = 0.0f,
    val defaultHdRestore: Boolean = true,
    val defaultKeepOcclusion: Boolean = true,
    val defaultVideoMode: String = "adaptive_neural", // "adaptive_neural" | "turbo_3d"
    val defaultVideoResolution: Int = 720,            // 720 | 1080 | 1920
    val defaultVideoKeyframe: Int = 3,                // 1..6
    val defaultVideoFpsCap: Int = 24,                 // 0 | 15 | 24
    val defaultVideoLivePreview: Boolean = true,
    val defaultVideoShowMetrics: Boolean = true,
    val defaultVideoFaceRecMetric: Boolean = false,
    val videoBitrateMbps: Int = 12,                   // 6..32
    val videoCodec: String = "h264",                  // "h264" | "hevc"
    val autoSavePartialVideo: Boolean = true,
    val wifiOnlyDownloads: Boolean = false,
    val autoVerifyModels: Boolean = true,
    val parallelModelDownloads: Int = 2,
    val vaultBiometricLock: Boolean = false,
    val vaultPinHash: String = "",
    val swipeTabsEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val smoothAnimations: Boolean = true,
    val compactUiMode: Boolean = false,
    val onboardingCompleted: Boolean = false,
    val studioRecipesJson: String = "[]",
    val useOrtCache: Boolean = true,
    val strictOfflineMode: Boolean = false,
    val debugLoggingEnabled: Boolean = false,
    val devEmail: String = "turboswap.dev@gmail.com"
) {
    fun toMap(): Map<String, Any> = mapOf(
        "themeMode" to themeMode,
        "accentId" to accentId,
        "fontId" to fontId,
        "oledBlackMode" to oledBlackMode,
        "customHueDeg" to customHueDeg.toDouble(),
        "fontScale" to fontScale.toDouble(),
        "onnxThreads" to onnxThreads,
        "previewMaxSide" to previewMaxSide,
        "exportFormat" to exportFormat,
        "exportJpegQuality" to exportJpegQuality,
        "activeSwapper" to activeSwapper,
        "activeMasker" to activeMasker,
        "activeRestorer" to activeRestorer,
        "photoSwapper" to photoSwapper,
        "photoMasker" to photoMasker,
        "photoRestorer" to photoRestorer,
        "videoSwapper" to videoSwapper,
        "videoMasker" to videoMasker,
        "videoRestorer" to videoRestorer,
        "powerProfile" to powerProfile,
        "acceleratorMode" to acceleratorMode,
        "useNnapi" to (acceleratorMode == "nnapi"),
        "pinBigCores" to pinBigCores,
        "bigCorePinning" to pinBigCores,
        "thermalGuardEnabled" to thermalGuardEnabled,
        "thermalGuard" to thermalGuardEnabled,
        "batteryGuardEnabled" to batteryGuardEnabled,
        "batteryGuard" to batteryGuardEnabled,
        "lowStorageGuardEnabled" to lowStorageGuardEnabled,
        "useOrtCache" to useOrtCache,
        "strictOfflineMode" to strictOfflineMode,
        "debugLoggingEnabled" to debugLoggingEnabled,
        "devEmail" to devEmail,
        "defaultSkinMatch" to defaultSkinMatch.toDouble(),
        "defaultRelight" to defaultRelight.toDouble(),
        "defaultFeather" to defaultFeather.toDouble(),
        "defaultAntiMosaic" to defaultAntiMosaic.toDouble(),
        "defaultRestoreStrength" to defaultRestoreStrength.toDouble(),
        "defaultIdentityBlend" to defaultIdentityBlend.toDouble(),
        "defaultMaskExpand" to defaultMaskExpand.toDouble(),
        "defaultGazePreserve" to defaultGazePreserve.toDouble(),
        "defaultHdRestore" to defaultHdRestore,
        "defaultKeepOcclusion" to defaultKeepOcclusion,
        "defaultVideoMode" to defaultVideoMode,
        "defaultVideoResolution" to defaultVideoResolution,
        "defaultVideoKeyframe" to defaultVideoKeyframe,
        "defaultVideoFpsCap" to defaultVideoFpsCap,
        "defaultVideoLivePreview" to defaultVideoLivePreview,
        "defaultVideoShowMetrics" to defaultVideoShowMetrics,
        "defaultVideoFaceRecMetric" to defaultVideoFaceRecMetric,
        "videoBitrateMbps" to videoBitrateMbps,
        "videoCodec" to videoCodec,
        "autoSavePartialVideo" to autoSavePartialVideo,
        "wifiOnlyDownloads" to wifiOnlyDownloads,
        "autoVerifyModels" to autoVerifyModels,
        "parallelModelDownloads" to parallelModelDownloads,
        "vaultBiometricLock" to vaultBiometricLock,
        "vaultPinSet" to vaultPinHash.isNotBlank(),
        "swipeTabsEnabled" to swipeTabsEnabled,
        "hapticsEnabled" to hapticsEnabled,
        "smoothAnimations" to smoothAnimations,
        "compactUiMode" to compactUiMode,
        "onboardingCompleted" to onboardingCompleted,
        "studioRecipesJson" to studioRecipesJson
    )
}

object AppSettings {
    private const val PREFS_NAME = "turboswap_settings_v10"

    @Volatile
    private var cachedDebugLogging: Boolean? = null

    fun isDebugLoggingEnabled(context: Context): Boolean {
        cachedDebugLogging?.let { return it }
        val v = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("debugLoggingEnabled", false)
        cachedDebugLogging = v
        return v
    }

    fun load(context: Context): AppSettingsData {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        return AppSettingsData(
            themeMode = p.getString("themeMode", "dark") ?: "dark",
            accentId = p.getString("accentId", "cyberTeal") ?: "cyberTeal",
            fontId = p.getString("fontId", "plusJakarta") ?: "plusJakarta",
            oledBlackMode = p.getBoolean("oledBlackMode", false),
            customHueDeg = p.getFloat("customHueDeg", 172f).coerceIn(0f, 360f),
            fontScale = p.getFloat("fontScale", 1.0f).coerceIn(0.85f, 1.25f),
            onnxThreads = p.getInt("onnxThreads", cpuCores).coerceIn(2, 6),
            previewMaxSide = p.getInt("previewMaxSide", 1280).coerceIn(720, 1600),
            exportFormat = p.getString("exportFormat", "png") ?: "png",
            exportJpegQuality = p.getInt("exportJpegQuality", 95).coerceIn(80, 100),
            activeSwapper = p.getString("activeSwapper", "auto") ?: "auto",
            activeMasker = p.getString("activeMasker", "auto") ?: "auto",
            activeRestorer = p.getString("activeRestorer", "auto") ?: "auto",
            photoSwapper = p.getString("photoSwapper", "inherit") ?: "inherit",
            photoMasker = p.getString("photoMasker", "inherit") ?: "inherit",
            photoRestorer = p.getString("photoRestorer", "inherit") ?: "inherit",
            videoSwapper = p.getString("videoSwapper", "inherit") ?: "inherit",
            videoMasker = p.getString("videoMasker", "inherit") ?: "inherit",
            videoRestorer = p.getString("videoRestorer", "inherit") ?: "inherit",
            powerProfile = p.getString("powerProfile", "balanced") ?: "balanced",
            acceleratorMode = p.getString("acceleratorMode", "auto") ?: "auto",
            pinBigCores = p.getBoolean("pinBigCores", true),
            thermalGuardEnabled = p.getBoolean("thermalGuardEnabled", true),
            batteryGuardEnabled = p.getBoolean("batteryGuardEnabled", true),
            lowStorageGuardEnabled = p.getBoolean("lowStorageGuardEnabled", true),
            defaultSkinMatch = p.getFloat("defaultSkinMatch", 0.94f).coerceIn(0f, 1f),
            defaultRelight = p.getFloat("defaultRelight", 0.85f).coerceIn(0f, 1f),
            defaultFeather = p.getFloat("defaultFeather", 0.78f).coerceIn(0.1f, 1f),
            defaultAntiMosaic = p.getFloat("defaultAntiMosaic", 0.65f).coerceIn(0f, 1f),
            defaultRestoreStrength = p.getFloat("defaultRestoreStrength", 0.72f).coerceIn(0f, 1f),
            defaultIdentityBlend = p.getFloat("defaultIdentityBlend", 1.0f).coerceIn(0.35f, 1f),
            defaultMaskExpand = p.getFloat("defaultMaskExpand", 0.0f).coerceIn(-0.25f, 0.25f),
            defaultGazePreserve = p.getFloat("defaultGazePreserve", 0.0f).coerceIn(0f, 1f),
            defaultHdRestore = p.getBoolean("defaultHdRestore", true),
            defaultKeepOcclusion = p.getBoolean("defaultKeepOcclusion", true),
            defaultVideoMode = p.getString("defaultVideoMode", "adaptive_neural") ?: "adaptive_neural",
            defaultVideoResolution = p.getInt("defaultVideoResolution", 720),
            defaultVideoKeyframe = p.getInt("defaultVideoKeyframe", 3).coerceIn(1, 6),
            defaultVideoFpsCap = p.getInt("defaultVideoFpsCap", 24),
            defaultVideoLivePreview = p.getBoolean("defaultVideoLivePreview", true),
            defaultVideoShowMetrics = p.getBoolean("defaultVideoShowMetrics", true),
            defaultVideoFaceRecMetric = p.getBoolean("defaultVideoFaceRecMetric", false),
            videoBitrateMbps = p.getInt("videoBitrateMbps", 12).coerceIn(6, 32),
            videoCodec = p.getString("videoCodec", "h264") ?: "h264",
            autoSavePartialVideo = p.getBoolean("autoSavePartialVideo", true),
            wifiOnlyDownloads = p.getBoolean("wifiOnlyDownloads", false),
            autoVerifyModels = p.getBoolean("autoVerifyModels", true),
            parallelModelDownloads = p.getInt("parallelModelDownloads", 2).coerceIn(1, 3),
            vaultBiometricLock = p.getBoolean("vaultBiometricLock", false),
            vaultPinHash = p.getString("vaultPinHash", "") ?: "",
            swipeTabsEnabled = p.getBoolean("swipeTabsEnabled", true),
            hapticsEnabled = p.getBoolean("hapticsEnabled", true),
            smoothAnimations = p.getBoolean("smoothAnimations", true),
            compactUiMode = p.getBoolean("compactUiMode", false),
            onboardingCompleted = p.getBoolean("onboardingCompleted", false),
            studioRecipesJson = p.getString("studioRecipesJson", "[]") ?: "[]",
            useOrtCache = p.getBoolean("useOrtCache", true),
            strictOfflineMode = p.getBoolean("strictOfflineMode", false),
            debugLoggingEnabled = p.getBoolean("debugLoggingEnabled", false).also { cachedDebugLogging = it },
            devEmail = p.getString("devEmail", "turboswap.dev@gmail.com") ?: "turboswap.dev@gmail.com"
        )
    }

    fun update(context: Context, patch: Map<String, Any?>): AppSettingsData {
        val cur = load(context)
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        (patch["themeMode"] as? String)?.let { p.putString("themeMode", if (it == "light") "light" else "dark") }
        (patch["accentId"] as? String)?.let { p.putString("accentId", it) }
        (patch["fontId"] as? String)?.let { p.putString("fontId", it) }
        (patch["oledBlackMode"] as? Boolean)?.let { p.putBoolean("oledBlackMode", it) }
        (patch["customHueDeg"] as? Number)?.let { p.putFloat("customHueDeg", it.toFloat().coerceIn(0f, 360f)) }
        (patch["fontScale"] as? Number)?.let { p.putFloat("fontScale", it.toFloat().coerceIn(0.85f, 1.25f)) }
        (patch["onnxThreads"] as? Number)?.let { p.putInt("onnxThreads", it.toInt().coerceIn(2, 6)) }
        (patch["previewMaxSide"] as? Number)?.let { p.putInt("previewMaxSide", it.toInt().coerceIn(720, 1600)) }
        (patch["exportFormat"] as? String)?.let { p.putString("exportFormat", if (it == "jpeg") "jpeg" else "png") }
        (patch["exportJpegQuality"] as? Number)?.let { p.putInt("exportJpegQuality", it.toInt().coerceIn(80, 100)) }
        (patch["activeSwapper"] as? String)?.let { p.putString("activeSwapper", it) }
        (patch["activeMasker"] as? String)?.let { p.putString("activeMasker", it) }
        (patch["activeRestorer"] as? String)?.let { p.putString("activeRestorer", it) }
        (patch["photoSwapper"] as? String)?.let { p.putString("photoSwapper", it) }
        (patch["photoMasker"] as? String)?.let { p.putString("photoMasker", it) }
        (patch["photoRestorer"] as? String)?.let { p.putString("photoRestorer", it) }
        (patch["videoSwapper"] as? String)?.let { p.putString("videoSwapper", it) }
        (patch["videoMasker"] as? String)?.let { p.putString("videoMasker", it) }
        (patch["videoRestorer"] as? String)?.let { p.putString("videoRestorer", it) }
        (patch["powerProfile"] as? String)?.let { prof ->
            val normProf = when (prof) {
                "cool" -> "eco"
                "turbo" -> "max_turbo"
                "eco", "balanced", "max_turbo" -> prof
                else -> "balanced"
            }
            p.putString("powerProfile", normProf)
            when (normProf) {
                "eco" -> {
                    p.putInt("onnxThreads", 2)
                    p.putBoolean("pinBigCores", false)
                    p.putInt("previewMaxSide", 960)
                    p.putInt("defaultVideoResolution", 720)
                    p.putInt("defaultVideoFpsCap", 15)
                    p.putInt("defaultVideoKeyframe", 4)
                    p.putBoolean("thermalGuardEnabled", true)
                    p.putBoolean("batteryGuardEnabled", true)
                    p.putBoolean("useOrtCache", true)
                }
                "max_turbo" -> {
                    p.putInt("onnxThreads", 6)
                    p.putBoolean("pinBigCores", true)
                    p.putInt("previewMaxSide", 1440)
                    p.putInt("defaultVideoResolution", 1080)
                    p.putInt("defaultVideoFpsCap", 24)
                    p.putInt("defaultVideoKeyframe", 2)
                    p.putBoolean("useOrtCache", true)
                }
                else -> {
                    p.putInt("onnxThreads", 4)
                    p.putBoolean("pinBigCores", true)
                    p.putInt("previewMaxSide", 1280)
                    p.putInt("defaultVideoResolution", 720)
                    p.putInt("defaultVideoFpsCap", 24)
                    p.putInt("defaultVideoKeyframe", 3)
                    p.putBoolean("thermalGuardEnabled", true)
                    p.putBoolean("batteryGuardEnabled", true)
                    p.putBoolean("useOrtCache", true)
                }
            }
        }
        (patch["acceleratorMode"] as? String)?.let { p.putString("acceleratorMode", it) }
        (patch["useNnapi"] as? Boolean)?.let { p.putString("acceleratorMode", if (it) "nnapi" else "auto") }
        (patch["pinBigCores"] as? Boolean)?.let { p.putBoolean("pinBigCores", it) }
        (patch["bigCorePinning"] as? Boolean)?.let { p.putBoolean("pinBigCores", it) }
        (patch["thermalGuardEnabled"] as? Boolean)?.let { p.putBoolean("thermalGuardEnabled", it) }
        (patch["thermalGuard"] as? Boolean)?.let { p.putBoolean("thermalGuardEnabled", it) }
        (patch["batteryGuardEnabled"] as? Boolean)?.let { p.putBoolean("batteryGuardEnabled", it) }
        (patch["batteryGuard"] as? Boolean)?.let { p.putBoolean("batteryGuardEnabled", it) }
        (patch["lowStorageGuardEnabled"] as? Boolean)?.let { p.putBoolean("lowStorageGuardEnabled", it) }
        (patch["useOrtCache"] as? Boolean)?.let { p.putBoolean("useOrtCache", it) }
        (patch["strictOfflineMode"] as? Boolean)?.let { p.putBoolean("strictOfflineMode", it) }
        (patch["debugLoggingEnabled"] as? Boolean)?.let {
            p.putBoolean("debugLoggingEnabled", it)
            cachedDebugLogging = it
        }
        (patch["devEmail"] as? String)?.let { p.putString("devEmail", it.trim()) }
        (patch["defaultSkinMatch"] as? Number)?.let { p.putFloat("defaultSkinMatch", it.toFloat().coerceIn(0f, 1f)) }
        (patch["defaultRelight"] as? Number)?.let { p.putFloat("defaultRelight", it.toFloat().coerceIn(0f, 1f)) }
        (patch["defaultFeather"] as? Number)?.let { p.putFloat("defaultFeather", it.toFloat().coerceIn(0.1f, 1f)) }
        (patch["defaultAntiMosaic"] as? Number)?.let { p.putFloat("defaultAntiMosaic", it.toFloat().coerceIn(0f, 1f)) }
        (patch["defaultRestoreStrength"] as? Number)?.let { p.putFloat("defaultRestoreStrength", it.toFloat().coerceIn(0f, 1f)) }
        (patch["defaultIdentityBlend"] as? Number)?.let { p.putFloat("defaultIdentityBlend", it.toFloat().coerceIn(0.35f, 1f)) }
        (patch["defaultMaskExpand"] as? Number)?.let { p.putFloat("defaultMaskExpand", it.toFloat().coerceIn(-0.25f, 0.25f)) }
        (patch["defaultGazePreserve"] as? Number)?.let { p.putFloat("defaultGazePreserve", it.toFloat().coerceIn(0f, 1f)) }
        (patch["defaultHdRestore"] as? Boolean)?.let { p.putBoolean("defaultHdRestore", it) }
        (patch["defaultKeepOcclusion"] as? Boolean)?.let { p.putBoolean("defaultKeepOcclusion", it) }
        (patch["defaultVideoMode"] as? String)?.let { p.putString("defaultVideoMode", it) }
        (patch["defaultVideoResolution"] as? Number)?.let { p.putInt("defaultVideoResolution", it.toInt()) }
        (patch["defaultVideoKeyframe"] as? Number)?.let { p.putInt("defaultVideoKeyframe", it.toInt().coerceIn(1, 6)) }
        (patch["defaultVideoFpsCap"] as? Number)?.let { p.putInt("defaultVideoFpsCap", it.toInt()) }
        (patch["defaultVideoLivePreview"] as? Boolean)?.let { p.putBoolean("defaultVideoLivePreview", it) }
        (patch["defaultVideoShowMetrics"] as? Boolean)?.let { p.putBoolean("defaultVideoShowMetrics", it) }
        (patch["defaultVideoFaceRecMetric"] as? Boolean)?.let { p.putBoolean("defaultVideoFaceRecMetric", it) }
        (patch["videoBitrateMbps"] as? Number)?.let { p.putInt("videoBitrateMbps", it.toInt().coerceIn(6, 32)) }
        (patch["videoCodec"] as? String)?.let { p.putString("videoCodec", if (it == "hevc") "hevc" else "h264") }
        (patch["autoSavePartialVideo"] as? Boolean)?.let { p.putBoolean("autoSavePartialVideo", it) }
        (patch["wifiOnlyDownloads"] as? Boolean)?.let { p.putBoolean("wifiOnlyDownloads", it) }
        (patch["autoVerifyModels"] as? Boolean)?.let { p.putBoolean("autoVerifyModels", it) }
        (patch["parallelModelDownloads"] as? Number)?.let { p.putInt("parallelModelDownloads", it.toInt().coerceIn(1, 3)) }
        (patch["vaultBiometricLock"] as? Boolean)?.let { p.putBoolean("vaultBiometricLock", it) }
        (patch["vaultPinHash"] as? String)?.let { p.putString("vaultPinHash", it) }
        (patch["swipeTabsEnabled"] as? Boolean)?.let { p.putBoolean("swipeTabsEnabled", it) }
        (patch["hapticsEnabled"] as? Boolean)?.let { p.putBoolean("hapticsEnabled", it) }
        (patch["smoothAnimations"] as? Boolean)?.let { p.putBoolean("smoothAnimations", it) }
        (patch["compactUiMode"] as? Boolean)?.let { p.putBoolean("compactUiMode", it) }
        (patch["onboardingCompleted"] as? Boolean)?.let { p.putBoolean("onboardingCompleted", it) }
        (patch["studioRecipesJson"] as? String)?.let { p.putString("studioRecipesJson", it) }
        p.apply()
        val updated = load(context)
        if (updated.onnxThreads != cur.onnxThreads ||
            updated.acceleratorMode != cur.acceleratorMode ||
            updated.useOrtCache != cur.useOrtCache ||
            updated.pinBigCores != cur.pinBigCores
        ) {
            NeuralFaceEngine.reloadIfNeeded(context)
        }
        return updated
    }
}
