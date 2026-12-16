package com.neroturbo.swap.v2

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.neroturbo.swap.MainActivity

/**
 * Best-effort progress notification only. The activity still owns the V2 job.
 *
 * Build 121: also holds a PARTIAL wake lock for the render, because without one a screen-off
 * stalls the job - nothing in Android runs an app faster in the background, but without a wake
 * lock the CPU can be suspended mid-render. The lock is released in [finish], which every exit
 * path of the render already calls.
 */
internal class V2RenderNotification(private val context: Context) {
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private var lastUpdate = 0L
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == true) return
            val pm = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "turboswap:v2-render").apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L) // 6 h ceiling: a leaked lock must not outlive the process
            }
        } catch (_: RuntimeException) { /* Rendering must not fail because a lock was refused. */ }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: RuntimeException) { }
        wakeLock = null
    }
    companion object { private const val CHANNEL = "turboswap_v2_render"; private const val ID = 4218 }

    private fun show(title: String, text: String, percent: Int?, running: Boolean) {
        try {
            if (manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(NotificationChannel(CHANNEL, "V2 render progress", NotificationManager.IMPORTANCE_LOW))
            }
            val open = PendingIntent.getActivity(context, 4218,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val builder = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(title).setContentText(text).setContentIntent(open)
                .setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOngoing(false).setAutoCancel(!running)
            if (running) builder.setProgress(100, percent?.coerceIn(0, 100) ?: 0, percent == null)
            manager.notify(ID, builder.build())
        } catch (_: SecurityException) { /* Notifications disabled: rendering is unaffected. */ }
        catch (_: RuntimeException) { /* Rendering is more important than a notification. */ }
    }
    @Synchronized fun begin() {
        lastUpdate = 0L
        acquireWakeLock()
        show("V2 video render", "Starting; keep the app open", null, true)
    }
    @Synchronized fun update(frames: Int, fraction: Double?, saving: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (!saving && now - lastUpdate < 1000L) return
        lastUpdate = now
        val percent = fraction?.takeIf { it.isFinite() }?.let { (it.coerceIn(0.0, 1.0) * 100).toInt() }
        val text = if (saving) "Saving to App Gallery" else "Frames processed: $frames · keep the app open"
        show("V2 video render", text, if (saving) null else percent, true)
    }
    @Synchronized fun finish(message: String) { releaseWakeLock(); show("V2 video render", message, null, false) }

    /** Build 121: defensive release for the render's finally block. */
    @Synchronized fun releaseIfStillHeld() { releaseWakeLock() }
}
