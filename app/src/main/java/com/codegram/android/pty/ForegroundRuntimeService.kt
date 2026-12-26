package com.codegram.android.pty

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.codegram.android.MainActivity
import com.codegram.android.R

/**
 * Android 14+ FOREGROUND_SERVICE_TYPE_DATA_SYNC service keeping PRoot PTY,
 * Base Linux setup, and agent downloads alive in the background with a partial
 * WakeLock and live progress/completion notifications.
 */
class ForegroundRuntimeService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RELEASE_WAKELOCK -> {
                releaseWakeLock()
                return START_STICKY
            }
            ACTION_ACQUIRE_WAKELOCK -> {
                acquireWakeLock()
            }
        }

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: getString(R.string.notif_runtime_title)
        val body = intent?.getStringExtra(EXTRA_BODY) ?: getString(R.string.notif_runtime_body)
        val progress = intent?.getIntExtra(EXTRA_PROGRESS, -1) ?: -1
        val notification = buildRuntimeNotification(this, title, body, progress)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_STICKY
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "codegram:runtime_setup_lock").apply {
                setReferenceCounted(false)
                // Safety timeout: 30 minutes max
                acquire(30L * 60L * 1000L)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = application as? com.codegram.android.CodeGramApp
        val keepAlive = app != null && app.backgroundDownloadExplicitlyRequested && app.isAnyDownloadRunning()
        if (!keepAlive) {
            app?.cancelActiveDownloadsAndCleanup()
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "codegram_runtime_channel"
        const val ALERTS_CHANNEL_ID = "codegram_setup_alerts_channel"
        const val NOTIFICATION_ID = 1001
        const val COMPLETION_NOTIFICATION_ID = 1002

        const val ACTION_START = "com.codegram.android.action.START_RUNTIME"
        const val ACTION_STOP = "com.codegram.android.action.STOP_RUNTIME"
        const val ACTION_ACQUIRE_WAKELOCK = "com.codegram.android.action.ACQUIRE_WAKELOCK"
        const val ACTION_RELEASE_WAKELOCK = "com.codegram.android.action.RELEASE_WAKELOCK"

        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_BODY = "extra_body"
        private const val EXTRA_PROGRESS = "extra_progress"

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val runtimeChannel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notif_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.notif_channel_desc)
                    setShowBadge(false)
                }
                val alertsChannel = NotificationChannel(
                    ALERTS_CHANNEL_ID,
                    "CodeGram Setup Alerts",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifies when Base Linux or agent downloads finish."
                }
                manager.createNotificationChannel(runtimeChannel)
                manager.createNotificationChannel(alertsChannel)
            }
        }

        private fun openAppPendingIntent(context: Context): PendingIntent {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                context,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildRuntimeNotification(
            context: Context,
            title: String,
            body: String,
            progressPercent: Int
        ): Notification {
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_terminal)
                .setContentTitle(title)
                .setContentText(body)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openAppPendingIntent(context))
            if (progressPercent in 0..100) {
                builder.setProgress(100, progressPercent, progressPercent == 0)
            }
            return builder.build()
        }

        fun start(context: Context, acquireWakeLock: Boolean = false) {
            val intent = Intent(context, ForegroundRuntimeService::class.java).apply {
                action = if (acquireWakeLock) ACTION_ACQUIRE_WAKELOCK else ACTION_START
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun updateProgress(context: Context, title: String, body: String, percent: Int) {
            ensureChannels(context)
            runCatching {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.notify(
                    NOTIFICATION_ID,
                    buildRuntimeNotification(context, title, body, percent.coerceIn(0, 100))
                )
            }
        }

        fun postCompletion(context: Context, title: String, body: String) {
            ensureChannels(context)
            runCatching {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val notif = NotificationCompat.Builder(context, ALERTS_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_check_circle)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setAutoCancel(true)
                    .setContentIntent(openAppPendingIntent(context))
                    .build()
                manager.notify(COMPLETION_NOTIFICATION_ID, notif)
                // Restore quiet ongoing runtime notification
                manager.notify(
                    NOTIFICATION_ID,
                    buildRuntimeNotification(
                        context,
                        context.getString(R.string.notif_runtime_title),
                        context.getString(R.string.notif_runtime_body),
                        -1
                    )
                )
            }
        }

        fun postError(context: Context, title: String, body: String) {
            ensureChannels(context)
            runCatching {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val notif = NotificationCompat.Builder(context, ALERTS_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_error_circle)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setAutoCancel(true)
                    .setContentIntent(openAppPendingIntent(context))
                    .build()
                manager.notify(COMPLETION_NOTIFICATION_ID, notif)
            }
        }

        fun releaseWakeLock(context: Context) {
            val intent = Intent(context, ForegroundRuntimeService::class.java).apply {
                action = ACTION_RELEASE_WAKELOCK
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ForegroundRuntimeService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
        }
    }
}
