package com.neroturbo.swap.engine

import android.content.Context

data class AppSettingsData(
    val themeMode: String = "dark",            // "dark" | "light"
    val accentId: String = "roseCoral",        // "cyberTeal" | "electricCyan" | "neonViolet" | "amberPulse" | "roseCoral" | "custom"
    val fontId: String = "poppins",        // "plusJakarta" | "poppins" | "spaceGrotesk" | "outfit" | "jetbrainsMono"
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
    val powerProfile: String = "balanced",     // kept for backward prefs compat only
    /**
     * Execution provider for the Video-tab engine's ONNX sessions. This is the setting that
     * killed the old NNAPI switch, so it is explicit, persisted and every option is
     * described in the UI:
     *   "neon"    CPU only. No provider is registered, threads are plain ORT/NEON.
     *   "xnnpack" XNNPACK CPU provider first, silent fallback to NEON.
     *   "nnapi"   NNAPI provider (NPU/DSP where the driver supports it), fallback to NEON.
     * "auto" is kept as an alias for "xnnpack" so existing installs behave exactly as before
     * this setting existed. Never applied to V2: V2TensorRuntime opens its own sessions.
     */
    val acceleratorMode: String = "auto",      // "auto" | "neon" | "xnnpack" | "nnapi"
    /** XNNPACK thread count, kept separate from ORT intra-op threads. */
    val xnnpackThreads: Int = 4,               // 1..8
    /**
     * NNAPI only: allow 16-bit float ops on the accelerator.
     *
     * On by default. An accelerator that is offered only full-float operators is free to
     * refuse them and hand the whole graph back to CPU, which is exactly what the node trace
     * showed on the test device (740 of 740 nodes on CPU under every tier). Half precision
     * is what mobile NPUs actually accelerate, so it is offered unless the user turns it off
     * — a bad half-precision operator shows up as banding in the face, which is visible and
     * reversible, while a silent full-CPU fallback is invisible and looks like "the
     * accelerator does nothing".
     */
    val nnapiFp16: Boolean = true,
    /** NNAPI only: refuse to fall back to CPU per-node. Faster when it works, crashes/refuses
     *  when it does not — which is precisely how the old NNAPI switch went wrong. */
    val nnapiStrict: Boolean = false,
    val pinBigCores: Boolean = false,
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
    val defaultVideoMode: String = "adaptive_neural", // locked to adaptive_neural in UI
    val defaultVideoResolution: Int = 720,            // 720 | 1080 | 1920
    /**
     * Frames a swapped patch is reused before a fresh neural pass. 1 means "swap every frame",
     * which is what was shipping and why the Video tab felt painful: at 30 fps on a 20 s clip
     * that is 600 full inferences of identity + mask + restore, and no amount of tracking
     * cleverness below it can recover that time.
     *
     * 5 is the default (build 122) because the render loop already re-detects on real motion (thresholds in
     * VideoKeyframePolicy), on scene cuts, and in identity morphs. Those still fire every time
     * they matter, so a still or slowly-moving head reuses patches while a turning one does not.
     * Anyone who wants the old behaviour sets 1 (strict, re-detect every frame).
     */
    val defaultVideoKeyframe: Int = 5,                // 1..20; build 122 default
    /**
     * How hard the detector looks.
     *
     * `balanced`  — ML Kit FAST + ROI crop. Catches a face that fills ~6-8% of the frame.
     * `accurate`  — ML Kit ACCURATE with contours. Better on small, tilted, partly hidden
     *               faces, measurably slower per detection.
     * `aggressive`— ACCURATE plus a wider crop and a lower minimum face size, so a smaller face
     *               is found instead of being missed. Costs the most, and can latch onto a
     *               poster or a reflection, which is why it is not the default.
     */
    val faceTrackingQuality: String = "balanced",
    /**
     * Keeps swapping a face that has turned far enough that some landmarks are hidden.
     *
     * Off, a profile or three-quarter face is dropped entirely: the paths demanded all five
     * points, and ML Kit supplies only the visible side. On, the missing ones are carried
     * forward rigidly from the last complete set (see ProfileLandmarkCompletion), which is what
     * makes an unusually turned head render at all.
     *
     * It is a reconstruction, so it declines rather than guesses: a hard turn past ~30 degrees,
     * a long gap, or a face box that changed shape stops it and the frame renders unswapped.
     * Adding side-angle source photos gives it a better pose reference, which is the other half.
     */
    val profileTracking: Boolean = true,
    val defaultVideoFpsCap: Int = 24,                 // 0 | 15 | 24
    val defaultVideoLivePreview: Boolean = true,
    val defaultVideoShowMetrics: Boolean = true,
    val defaultVideoFaceRecMetric: Boolean = false,
    val videoBitrateMbps: Int = 12,                   // 6..32
    val defaultAudioDucking: Boolean = true,          // BGM ducking default
    val videoCodec: String = "h264",                  // "h264" | "hevc"
    val autoSavePartialVideo: Boolean = true,
    val wifiOnlyDownloads: Boolean = false,
    val autoVerifyModels: Boolean = true,
    val parallelModelDownloads: Int = 2,
    /**
     * Fingerprint shortcut for the Vault. Off by default and never the only way in: the PIN
     * always works, because a sensor that fails or a changed enrolment must not be able to
     * strand the owner.
     */
    /** Fingerprint shortcut, off by default. Never the only way in: the PIN always works. */
    val vaultBiometricLock: Boolean = false,
    val materialThemeUi: Boolean = true,
    /** Master switch for Studio's split compare. On = a fresh swap opens in split view. */
    val studioSplitCompare: Boolean = true,
    /**
     * Scope of the PIN gate. `vault` keeps the lock on private files only; `app` puts the
     * same PIN and the same fingerprint shortcut in front of the whole app. One PIN, one
     * place to change it — two locks is how people end up shut out of their own app.
     */
    val lockScope: String = "vault",
    val vaultPinHash: String = "",
    val swipeTabsEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val smoothAnimations: Boolean = true,
    val compactUiMode: Boolean = false,
    val compactNavigationMenu: Boolean = true,
    val navigationMenuOrder: String = "",
    val onboardingCompleted: Boolean = false,
    val studioRecipesJson: String = "[]",
    val useOrtCache: Boolean = true,
    val strictOfflineMode: Boolean = false,
    val debugLoggingEnabled: Boolean = false,
    /**
     * Where bug reports are addressed. Empty by default, on purpose: an address compiled into
     * the APK is extractable from every copy handed out and gets scraped. It is filled at
     * publish time (or by an OEM/power-user build) and ships share-sheet-only, which is what
     * "never sends data automatically" actually requires.
     */
    val devEmail: String = ""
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
        "photoSwapper" to photoSwapper,
        "photoMasker" to photoMasker,
        "photoRestorer" to photoRestorer,
        "videoSwapper" to videoSwapper,
        "videoMasker" to videoMasker,
        "videoRestorer" to videoRestorer,
        "powerProfile" to powerProfile,
        "acceleratorMode" to acceleratorMode,
        "xnnpackThreads" to xnnpackThreads,
        "nnapiFp16" to nnapiFp16,
        "nnapiStrict" to nnapiStrict,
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
        "faceTrackingQuality" to faceTrackingQuality,
        "profileTracking" to profileTracking,
        "defaultVideoFpsCap" to defaultVideoFpsCap,
        "defaultVideoLivePreview" to defaultVideoLivePreview,
        "defaultVideoShowMetrics" to defaultVideoShowMetrics,
        "defaultVideoFaceRecMetric" to defaultVideoFaceRecMetric,
        "videoBitrateMbps" to videoBitrateMbps,
        "defaultAudioDucking" to defaultAudioDucking,
        "videoCodec" to videoCodec,
        "autoSavePartialVideo" to autoSavePartialVideo,
        "wifiOnlyDownloads" to wifiOnlyDownloads,
        "autoVerifyModels" to autoVerifyModels,
        "parallelModelDownloads" to parallelModelDownloads,
        "vaultBiometricLock" to vaultBiometricLock,
        "vaultPinSet" to vaultPinHash.isNotBlank(),
        "materialThemeUi" to materialThemeUi,
        "studioSplitCompare" to studioSplitCompare,
        "lockScope" to lockScope,
        "swipeTabsEnabled" to swipeTabsEnabled,
        "hapticsEnabled" to hapticsEnabled,
        "smoothAnimations" to smoothAnimations,
        "compactUiMode" to compactUiMode,
        "compactNavigationMenu" to compactNavigationMenu,
        "navigationMenuOrder" to navigationMenuOrder,
        "onboardingCompleted" to onboardingCompleted,
        "studioRecipesJson" to studioRecipesJson
    )
}

object AppSettings {
    private const val PREFS_NAME = "turboswap_settings_v10"

    /**
     * Keys [AppSettingsData.toMap] publishes, without needing a Context.
     *
     * This exists so a test can compare the real key surface against the copies of it that
     * live elsewhere (LabDrift's allowlist test keeps one). Those copies went stale silently
     * twice — the drift test still expected three settings that had been deleted.
     */
    fun loadPreviewKeys(): List<String> = AppSettingsData().toMap().keys.toList()

    @Volatile
    private var cachedDebugLogging: Boolean? = null

    fun isDebugLoggingEnabled(context: Context): Boolean {
        cachedDebugLogging?.let { return it }
        val v = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("debugLoggingEnabled", false)
        cachedDebugLogging = v
        return v
    }

    @Volatile
    private var cachedBlendDump: Boolean? = null

    /**
     * Build 115: write one frame's blend stages to PNGs during the next V2 render.
     *
     * Default off. This exists because the "source photo shows through" report was diagnosed by
     * guessing for about thirty builds, while V2FrameDiagnostics sat there able to capture the
     * mask, the final alpha and the composite - and no caller ever passed a listener. Turning this
     * on makes the next render produce a picture of what the mask actually covers.
     *
     * Files land in filesDir/blend_dump/frame_NN/ and are PNGs, so they can be pulled with
     * `adb shell run-as` or read through the app. It never runs on a normal render.
     */
    fun v2BlendDumpEnabled(context: Context): Boolean {
        cachedBlendDump?.let { return it }
        val v = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("v2BlendDumpEnabled", false)
        cachedBlendDump = v
        return v
    }

    fun setV2BlendDumpEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean("v2BlendDumpEnabled", enabled).apply()
        cachedBlendDump = enabled
    }

    @Synchronized
    fun load(context: Context): AppSettingsData {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        // Preserve implicit old defaults on existing installs as well as explicit
        // selections. Persist fresh defaults before onboarding writes other prefs.
        if (!p.contains("accentId") || !p.contains("fontId")) {
            val existingInstall = p.all.isNotEmpty()
            val edit = p.edit()
            if (!p.contains("accentId")) edit.putString("accentId", if (existingInstall) "cyberTeal" else "roseCoral")
            if (!p.contains("fontId")) edit.putString("fontId", if (existingInstall) "plusJakarta" else "poppins")
            edit.apply()
        }
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        return AppSettingsData(
            themeMode = p.getString("themeMode", "dark") ?: "dark",
            accentId = p.getString("accentId", "roseCoral") ?: "roseCoral",
            fontId = p.getString("fontId", "poppins") ?: "poppins",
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
            powerProfile = "balanced",
            // The old migration rewrote "nnapi" to "auto" because NNAPI was unreachable from
            // the UI. It is reachable again, deliberately, so the saved value is honoured —
            // but anything unrecognised still lands on "auto" (== xnnpack, the old behaviour).
            acceleratorMode = p.getString("acceleratorMode", "auto")
                ?.takeIf { it in setOf("auto", "neon", "xnnpack", "nnapi") } ?: "auto",
            xnnpackThreads = p.getInt("xnnpackThreads", 4).coerceIn(1, 8),
            nnapiFp16 = p.getBoolean("nnapiFp16", true),
            nnapiStrict = p.getBoolean("nnapiStrict", false),
            pinBigCores = false,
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
            defaultVideoMode = "adaptive_neural",
            defaultVideoResolution = p.getInt("defaultVideoResolution", 720),
            defaultVideoKeyframe = p.getInt("defaultVideoKeyframe", 5).coerceIn(1, 20),
            faceTrackingQuality = p.getString("faceTrackingQuality", "balanced")
                ?.takeIf { it in setOf("balanced", "accurate", "aggressive") } ?: "balanced",
            profileTracking = p.getBoolean("profileTracking", true),
            defaultVideoFpsCap = p.getInt("defaultVideoFpsCap", 24),
            defaultVideoLivePreview = p.getBoolean("defaultVideoLivePreview", true),
            defaultVideoShowMetrics = p.getBoolean("defaultVideoShowMetrics", true),
            defaultVideoFaceRecMetric = p.getBoolean("defaultVideoFaceRecMetric", false),
            videoBitrateMbps = p.getInt("videoBitrateMbps", 12).coerceIn(6, 32),
            defaultAudioDucking = p.getBoolean("defaultAudioDucking", true),
            videoCodec = p.getString("videoCodec", "h264") ?: "h264",
            autoSavePartialVideo = p.getBoolean("autoSavePartialVideo", true),
            wifiOnlyDownloads = p.getBoolean("wifiOnlyDownloads", false),
            autoVerifyModels = p.getBoolean("autoVerifyModels", true),
            parallelModelDownloads = p.getInt("parallelModelDownloads", 2).coerceIn(1, 3),
            vaultBiometricLock = p.getBoolean("vaultBiometricLock", false),
            materialThemeUi = p.getBoolean("materialThemeUi", true),
            studioSplitCompare = p.getBoolean("studioSplitCompare", true),
            lockScope = p.getString("lockScope", "vault")?.takeIf { it == "app" || it == "vault" } ?: "vault",
            vaultPinHash = p.getString("vaultPinHash", "") ?: "",
            swipeTabsEnabled = p.getBoolean("swipeTabsEnabled", true),
            hapticsEnabled = p.getBoolean("hapticsEnabled", true),
            smoothAnimations = p.getBoolean("smoothAnimations", true),
            compactUiMode = p.getBoolean("compactUiMode", false),
            compactNavigationMenu = p.getBoolean("compactNavigationMenu", true),
            navigationMenuOrder = p.getString("navigationMenuOrder", "") ?: "",
            onboardingCompleted = p.getBoolean("onboardingCompleted", false),
            studioRecipesJson = p.getString("studioRecipesJson", "[]") ?: "[]",
            useOrtCache = p.getBoolean("useOrtCache", true),
            strictOfflineMode = p.getBoolean("strictOfflineMode", false),
            debugLoggingEnabled = p.getBoolean("debugLoggingEnabled", false).also { cachedDebugLogging = it },
            devEmail = p.getString("devEmail", "") ?: ""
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
        (patch["photoSwapper"] as? String)?.let { p.putString("photoSwapper", it) }
        (patch["photoMasker"] as? String)?.let { p.putString("photoMasker", it) }
        (patch["photoRestorer"] as? String)?.let { p.putString("photoRestorer", it) }
        (patch["videoSwapper"] as? String)?.let { p.putString("videoSwapper", it) }
        (patch["videoMasker"] as? String)?.let { p.putString("videoMasker", it) }
        (patch["videoRestorer"] as? String)?.let { p.putString("videoRestorer", it) }
        (patch["powerProfile"] as? String)?.let { p.putString("powerProfile", "balanced") }
        (patch["acceleratorMode"] as? String)?.let {
            if (it in setOf("auto", "neon", "xnnpack", "nnapi")) p.putString("acceleratorMode", it)
        }
        (patch["xnnpackThreads"] as? Number)?.let { p.putInt("xnnpackThreads", it.toInt().coerceIn(1, 8)) }
        (patch["nnapiFp16"] as? Boolean)?.let { p.putBoolean("nnapiFp16", it) }
        (patch["nnapiStrict"] as? Boolean)?.let { p.putBoolean("nnapiStrict", it) }
        (patch["pinBigCores"] as? Boolean)?.let { p.putBoolean("pinBigCores", false) }
        (patch["bigCorePinning"] as? Boolean)?.let { p.putBoolean("pinBigCores", false) }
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
        (patch["defaultVideoMode"] as? String)?.let { p.putString("defaultVideoMode", "adaptive_neural") }
        (patch["defaultVideoResolution"] as? Number)?.let { p.putInt("defaultVideoResolution", it.toInt()) }
        (patch["defaultVideoKeyframe"] as? Number)?.let { p.putInt("defaultVideoKeyframe", it.toInt().coerceIn(1, 20)) }
        (patch["faceTrackingQuality"] as? String)
            ?.takeIf { it in setOf("balanced", "accurate", "aggressive") }
            ?.let { p.putString("faceTrackingQuality", it) }
        (patch["profileTracking"] as? Boolean)?.let { p.putBoolean("profileTracking", it) }
        (patch["defaultVideoFpsCap"] as? Number)?.let { p.putInt("defaultVideoFpsCap", it.toInt()) }
        (patch["defaultVideoLivePreview"] as? Boolean)?.let { p.putBoolean("defaultVideoLivePreview", it) }
        (patch["defaultVideoShowMetrics"] as? Boolean)?.let { p.putBoolean("defaultVideoShowMetrics", it) }
        (patch["defaultVideoFaceRecMetric"] as? Boolean)?.let { p.putBoolean("defaultVideoFaceRecMetric", it) }
        (patch["videoBitrateMbps"] as? Number)?.let { p.putInt("videoBitrateMbps", it.toInt().coerceIn(6, 32)) }
        (patch["defaultAudioDucking"] as? Boolean)?.let { p.putBoolean("defaultAudioDucking", it) }
        (patch["videoCodec"] as? String)?.let { p.putString("videoCodec", if (it == "hevc") "hevc" else "h264") }
        (patch["autoSavePartialVideo"] as? Boolean)?.let { p.putBoolean("autoSavePartialVideo", it) }
        (patch["wifiOnlyDownloads"] as? Boolean)?.let { p.putBoolean("wifiOnlyDownloads", it) }
        (patch["autoVerifyModels"] as? Boolean)?.let { p.putBoolean("autoVerifyModels", it) }
        (patch["parallelModelDownloads"] as? Number)?.let { p.putInt("parallelModelDownloads", it.toInt().coerceIn(1, 3)) }
        (patch["vaultBiometricLock"] as? Boolean)?.let { p.putBoolean("vaultBiometricLock", it) }
        (patch["vaultPinHash"] as? String)?.let { p.putString("vaultPinHash", it) }
        (patch["materialThemeUi"] as? Boolean)?.let { p.putBoolean("materialThemeUi", it) }
        (patch["studioSplitCompare"] as? Boolean)?.let { p.putBoolean("studioSplitCompare", it) }
        (patch["lockScope"] as? String)?.takeIf { it == "app" || it == "vault" }?.let { p.putString("lockScope", it) }
        (patch["swipeTabsEnabled"] as? Boolean)?.let { p.putBoolean("swipeTabsEnabled", it) }
        (patch["hapticsEnabled"] as? Boolean)?.let { p.putBoolean("hapticsEnabled", it) }
        (patch["smoothAnimations"] as? Boolean)?.let { p.putBoolean("smoothAnimations", it) }
        (patch["compactUiMode"] as? Boolean)?.let { p.putBoolean("compactUiMode", it) }
        (patch["sideMenuNavigation"] as? Boolean)?.let { p.putBoolean("sideMenuNavigation", it) }
        (patch["compactNavigationMenu"] as? Boolean)?.let { p.putBoolean("compactNavigationMenu", it) }
        (patch["navigationMenuOrder"] as? String)?.takeIf { it.length <= 64 }?.let { p.putString("navigationMenuOrder", it) }
        (patch["onboardingCompleted"] as? Boolean)?.let { p.putBoolean("onboardingCompleted", it) }
        (patch["studioRecipesJson"] as? String)?.let { p.putString("studioRecipesJson", it) }
        p.apply()
        val updated = load(context)
        if (updated.xnnpackThreads != cur.xnnpackThreads ||
            updated.nnapiFp16 != cur.nnapiFp16 ||
            updated.nnapiStrict != cur.nnapiStrict ||
            updated.onnxThreads != cur.onnxThreads ||
            updated.acceleratorMode != cur.acceleratorMode ||
            updated.useOrtCache != cur.useOrtCache
        ) {
            NeuralFaceEngine.onConfigChanged(context)
        }
        return updated
    }
}
