package com.neroturbo.swap.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import com.neroturbo.swap.BuildConfig
import java.security.MessageDigest

object SecurityGuard {

    // Set to final release keystore SHA-256 (lowercase hex, no colons) on the final release build.
    private const val PINNED_RELEASE_CERT_SHA256 = "76311e02566d69e706cef8d16c2e053106b7d71c9e27a8a24492d56425f99c46"

    @Volatile
    var lastFlags: Int = 0
        private set

    @Volatile
    var lastCertSha256: String = ""
        private set

    @JvmStatic
    fun getSigningCertSha256(context: Context): String {
        return try {
            val pm = context.packageManager
            val pkg = context.packageName
            val sigBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo
                val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
            if (sigBytes == null) return ""
            MessageDigest.getInstance("SHA-256")
                .digest(sigBytes)
                .joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            ""
        }
    }

    fun verify(context: Context): Boolean {
        lastCertSha256 = getSigningCertSha256(context)
        val isPinned = PINNED_RELEASE_CERT_SHA256.isNotBlank() && !BuildConfig.DEBUG
        var flags = try {
            NativeEngine.nativeVerifyRuntimeIntegrity(
                context.applicationContext,
                if (isPinned) PINNED_RELEASE_CERT_SHA256 else "",
                isPinned
            )
        } catch (_: Throwable) {
            0
        }
        if (Debug.isDebuggerConnected()) {
            flags = flags or 4
        }
        lastFlags = flags
        if (flags != 0) {
            AppLogger.log(context, "Security", "Integrity check flags=$flags debug=${BuildConfig.DEBUG}")
        }
        // Package mismatch is always rejected; cert mismatch, debugger, and hooks are rejected in release.
        val pkgBad = (flags and 1) != 0
        val certBad = isPinned && ((flags and 2) != 0)
        val tamperBad = !BuildConfig.DEBUG && ((flags and 12) != 0)
        return !pkgBad && !certBad && !tamperBad
    }

    fun statusSummary(): String {
        val pkgOk = (lastFlags and 1) == 0
        val hookDetected = (lastFlags and 8) != 0
        val dbgDetected = (lastFlags and 4) != 0
        val pinned = PINNED_RELEASE_CERT_SHA256.isNotBlank()
        return buildString {
            append(if (pkgOk) "Package Verified" else "Package Mismatch")
            append(if (pinned) " · Cert Pinned" else " · Test Build Key")
            if (hookDetected) append(" · Hook Guard Triggered")
            if (dbgDetected && !BuildConfig.DEBUG) append(" · Debugger Attached")
        }
    }
}
