package com.neroturbo.swap.engine

import android.app.ActivityManager
import android.content.Context
import android.os.Build

enum class ChipsetFamily(val label: String) {
    SNAPDRAGON("Qualcomm Snapdragon"),
    MEDIATEK("MediaTek"),
    EXYNOS("Samsung Exynos"),
    UNSUPPORTED("Unsupported SoC")
}

data class HardwareReport(
    val chipset: ChipsetFamily,
    val socLabel: String,
    val ramGb: Float,
    val ramTotalMb: Long,
    val apiLevel: Int,
    val osSupported: Boolean,
    val ramSupported: Boolean,
    val socSupported: Boolean,
    val gpuProfile: String
) {
    val isFullySupported: Boolean get() = osSupported && ramSupported && socSupported
}

object HardwareGuard {

    fun inspect(context: Context, gpuProfile: String): HardwareReport {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val totalMb = mi.totalMem / (1024L * 1024L)
        val ramGb = totalMb / 1024f

        val socMfg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER else ""
        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else ""
        val fingerprint = "$socMfg $socModel ${Build.HARDWARE} ${Build.BOARD} $gpuProfile".lowercase()

        val chipset = when {
            fingerprint.contains("qcom") || fingerprint.contains("qualcomm") ||
                fingerprint.contains("snapdragon") || fingerprint.contains("adreno") ||
                fingerprint.contains("sm8") || fingerprint.contains("sm7") ||
                fingerprint.contains("sm6") || fingerprint.contains("sdm") -> ChipsetFamily.SNAPDRAGON

            fingerprint.contains("mediatek") || fingerprint.contains("mtk") ||
                fingerprint.contains("mt6") || fingerprint.contains("dimensity") ||
                fingerprint.contains("helio") -> ChipsetFamily.MEDIATEK

            fingerprint.contains("samsung") || fingerprint.contains("exynos") ||
                fingerprint.contains("s5e") || fingerprint.contains("universal") ||
                fingerprint.contains("xclipse") -> ChipsetFamily.EXYNOS

            fingerprint.contains("mali") || fingerprint.contains("immortalis") -> ChipsetFamily.MEDIATEK

            else -> ChipsetFamily.UNSUPPORTED
        }

        val api = Build.VERSION.SDK_INT
        val osOk = api in 30..37
        val ramOk = totalMb >= 3350L
        val socOk = chipset != ChipsetFamily.UNSUPPORTED

        val socDisplay = listOf(socMfg, socModel)
            .filter { it.isNotBlank() && it != "unknown" }
            .joinToString(" ")
            .ifBlank { "${Build.HARDWARE} / ${Build.BOARD}" }

        return HardwareReport(
            chipset = chipset,
            socLabel = socDisplay,
            ramGb = ramGb,
            ramTotalMb = totalMb,
            apiLevel = api,
            osSupported = osOk,
            ramSupported = ramOk,
            socSupported = socOk,
            gpuProfile = gpuProfile
        )
    }
}
