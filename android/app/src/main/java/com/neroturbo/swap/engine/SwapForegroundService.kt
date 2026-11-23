package com.neroturbo.swap.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

class SwapForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "turboswap_render_channel"
        private const val NOTIF_ID = 4107

        fun start(context: Context, title: String = "TurboSwap Render", subtitle: String = "Processing video...") {
            try {
                val i = Intent(context, SwapForegroundService::class.java).apply {
                    putExtra("title", title)
                    putExtra("subtitle", subtitle)
                    putExtra("progress", -1)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(i)
                } else {
                    context.startService(i)
                }
            } catch (_: Throwable) {}
        }

        fun updateProgress(context: Context, title: String, subtitle: String, pct: Int) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIF_ID, buildNotification(context, title, subtitle, pct))
            } catch (_: Throwable) {}
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, SwapForegroundService::class.java))
            } catch (_: Throwable) {}
        }

        private fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    nm.createNotificationChannel(
                        NotificationChannel(CHANNEL_ID, "Render Progress", NotificationManager.IMPORTANCE_LOW).apply {
                            setShowBadge(false)
                        }
                    )
                }
            }
        }

        private fun buildNotification(context: Context, title: String, subtitle: String, pct: Int): Notification {
            ensureChannel(context)
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(context, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(context)
            }
            builder.setContentTitle(title)
                .setContentText(subtitle)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
            if (pct in 0..100) {
                builder.setProgress(100, pct, false)
            } else {
                builder.setProgress(0, 0, true)
            }
            return builder.build()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra("title") ?: "TurboSwap"
        val subtitle = intent?.getStringExtra("subtitle") ?: "Rendering..."
        val pct = intent?.getIntExtra("progress", -1) ?: -1
        try {
            startForeground(NOTIF_ID, buildNotification(this, title, subtitle, pct))
        } catch (_: Throwable) {}
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
