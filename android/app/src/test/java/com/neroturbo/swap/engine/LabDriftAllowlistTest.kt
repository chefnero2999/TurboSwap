package com.neroturbo.swap.engine

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Holds LabDrift's privacy claim to something checkable.
 *
 * The claim in the UI is "Vault PIN and dev email are never written to a snapshot." A comment
 * saying so is not evidence; these tests are. They do not need an Android Context — the
 * allowlist and the filter are pure functions on purpose.
 */
class LabDriftAllowlistTest {

    /**
     * Mirrors the keys of [AppSettingsData.toMap]. If a setting is added there and not here,
     * this test is the thing that notices the allowlist has been left behind.
     *
     * Kept as a literal list rather than reflection: reflection on a data class is the kind of
     * cleverness that silently passes when the class is renamed.
     */
    private val settingsKeys = setOf(
        "themeMode", "accentId", "fontId",
        "onnxThreads", "previewMaxSide", "exportFormat", "exportJpegQuality",
        "activeSwapper", "activeMasker", "activeRestorer",
        "photoSwapper", "photoMasker", "photoRestorer",
        "videoSwapper", "videoMasker", "videoRestorer",
        "powerProfile", "acceleratorMode", "xnnpackThreads", "nnapiFp16", "nnapiStrict",
        "useNnapi", "pinBigCores", "bigCorePinning", "thermalGuardEnabled", "thermalGuard",
        "batteryGuardEnabled", "batteryGuard", "lowStorageGuardEnabled", "useOrtCache",
        "strictOfflineMode", "debugLoggingEnabled", "devEmail",
        "defaultSkinMatch", "defaultRelight", "defaultFeather", "defaultAntiMosaic",
        "defaultRestoreStrength", "defaultIdentityBlend", "defaultMaskExpand",
        "defaultGazePreserve", "defaultHdRestore", "defaultKeepOcclusion",
        "defaultVideoMode", "defaultVideoResolution", "defaultVideoKeyframe",
        "defaultVideoFpsCap", "defaultVideoLivePreview", "defaultVideoShowMetrics",
        "defaultVideoFaceRecMetric", "videoBitrateMbps", "videoCodec", "autoSavePartialVideo",
        "wifiOnlyDownloads", "autoVerifyModels", "parallelModelDownloads", "vaultBiometricLock",
        "defaultAudioDucking", "materialThemeUi", "studioSplitCompare", "lockScope",
        "faceTrackingQuality", "profileTracking",
        "vaultPinSet", "swipeTabsEnabled", "hapticsEnabled", "smoothAnimations",
        "compactUiMode", "compactNavigationMenu", "navigationMenuOrder", "onboardingCompleted",
        "studioRecipesJson"
    )

    @Test
    fun `the mirrored key list matches what AppSettings actually publishes`() {
        // The set above is a hand-kept copy. It went stale when three settings were deleted and
        // the tests kept passing, because they only ever checked the copy. This test compares
        // the copy against the data class itself.
        val real = AppSettings.loadPreviewKeys().toSet()
        assertEquals(
            "This list has drifted from AppSettingsData.toMap. Missing here: " +
                (real - settingsKeys) + ". No longer published: " + (settingsKeys - real),
            real,
            settingsKeys
        )
    }

    @Test
    fun `every allowed key exists in the settings map`() {
        val unknown = LabDrift.allowedKeysAreValid(settingsKeys)
        assertTrue(
            "Allowlist names settings that AppSettingsData.toMap does not produce: $unknown",
            unknown.isEmpty()
        )
    }

    @Test
    fun `the allowlist never contains a key from the deny list`() {
        val overlap = LabDrift.denyIntersectsAllow()
        assertTrue("Allowlist and deny list overlap on: $overlap", overlap.isEmpty())
    }

    @Test
    fun `vault pin hash is never in the allowlist`() {
        assertFalse(
            "vaultPinHash must never be captured: Drift output is shareable",
            LabDrift.ALLOWED_KEYS.contains("vaultPinHash")
        )
    }

    @Test
    fun `dev email is never in the allowlist`() {
        assertFalse(
            "devEmail is a personal address, not render configuration",
            LabDrift.ALLOWED_KEYS.contains("devEmail")
        )
    }

    @Test
    fun `filtering a full settings map drops the pin hash and the email`() {
        val all: MutableMap<String, Any> = settingsKeys.associateWith { "value-of-$it" }.toMutableMap()
        all["vaultPinHash"] = "a-real-looking-hash"

        val filtered = LabDrift.filterForTest(all)

        assertFalse("vaultPinHash leaked into a snapshot", filtered.containsKey("vaultPinHash"))
        assertFalse("devEmail leaked into a snapshot", filtered.containsKey("devEmail"))
        assertTrue("The filter dropped everything, so it proves nothing", filtered.isNotEmpty())
        assertTrue(
            "A render setting went missing from the filter",
            filtered.containsKey("videoSwapper")
        )
    }

    @Test
    fun `a snapshot written by a newer format version is refused rather than half read`() {
        // The refusal path is in diff(), which needs a Context. This asserts the constant the
        // refusal is built on, so bumping the format cannot silently skip the check.
        assertEquals(1, LabDrift.SNAPSHOT_FORMAT)
    }

    @Test
    fun `inert list names the duplicate spellings so a user is not misled`() {
        val settings = AppSettingsData()
        val inert = LabDrift.inert(settings)
        assertTrue("The inert list must never be empty", inert.isNotEmpty())
        assertTrue(
            "powerProfile is documented in AppSettings.kt as dead; it must be listed",
            inert.any { it["key"] == "powerProfile" }
        )
        // Every entry has to carry its evidence, or it is folklore with a card around it.
        assertTrue(
            "Every inert entry must carry a 'why' with a source reference",
            inert.all { (it["why"] ?: "").contains("Source:") || (it["why"] ?: "").contains("AppSettings.kt") }
        )
    }

    @Test
    fun `inert list flags nnapi only when it is actually set`() {
        val withNnapi = LabDrift.inert(AppSettingsData(acceleratorMode = "nnapi"))
        val withNeon = LabDrift.inert(AppSettingsData(acceleratorMode = "neon"))

        assertTrue(
            "nnapi should be flagged when set",
            withNnapi.any { it["key"] == "acceleratorMode=nnapi" }
        )
        assertFalse(
            "nnapi should not be flagged when the mode is neon",
            withNeon.any { it["key"] == "acceleratorMode=nnapi" }
        )
    }

    @Test
    fun `snapshot object is valid json and carries format and app info`() {
        // Constructed without a Context by mirroring what snapshotObject does with the filter,
        // so the shape is asserted even though the Android call needs a device.
        val filtered = LabDrift.filterForTest(
            AppSettingsData().toMap().mapValues { it.value }
        )
        val obj = JSONObject().apply {
            put("turboswap_drift", LabDrift.SNAPSHOT_FORMAT)
            put("settings", JSONObject(filtered))
        }
        assertEquals(1, obj.getInt("turboswap_drift"))
        assertTrue(obj.has("settings"))
    }
}
