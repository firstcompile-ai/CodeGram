package com.codegram.android.pty

import android.app.ForegroundServiceStartNotAllowedException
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
import androidx.core.app.ServiceCompat
import com.codegram.android.MainActivity
import com.codegram.android.R

/**
 * Android 14+ FOREGROUND_SERVICE_TYPE_DATA_SYNC service keeping PRoot PTY,
 * Base Linux setup, and agent downloads alive silently in the background with
 * a partial WakeLock and non-intrusive IMPORTANCE_LOW progress notifications.
 *
 * Strictly NEVER uses fullScreenIntent and NEVER launches activities.
 */
class ForegroundRuntimeService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
        (application as? com.codegram.android.CodeGramApp)?.ensureCliBridgeStarted()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                releaseWakeLock()
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                runCatching { stopSelf() }
                return START_NOT_STICKY
            }
            ACTION_CANCEL_DOWNLOAD -> {
                val app = application as? com.codegram.android.CodeGramApp
                app?.cancelActiveDownloadsAndCleanup(userInitiated = true)
                releaseWakeLock()
                runCatching {
                    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    manager.cancel(NOTIFICATION_ID)
                }
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                runCatching { stopSelf() }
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

        try {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            isRunning = true
        } catch (t: Throwable) {
            isRunning = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && t is ForegroundServiceStartNotAllowedException) {
                releaseWakeLock()
                return START_NOT_STICKY
            }
            releaseWakeLock()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "codegram:runtime_setup_lock").apply {
                setReferenceCounted(false)
                acquire(30L * 60L * 1000L)
            }
        } catch (_: Throwable) {
            wakeLock = null
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Throwable) {
            // Ignore WakeLock already released or under-locked errors.
        } finally {
            wakeLock = null
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = application as? com.codegram.android.CodeGramApp
        val keepAlive = app != null && app.backgroundDownloadExplicitlyRequested && app.isAnyDownloadRunning()
        if (!keepAlive) {
            app?.cancelActiveDownloadsAndCleanup()
            releaseWakeLock()
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            runCatching { stopSelf() }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        const val CHANNEL_ID = "codegram_runtime_channel"
        const val ALERTS_CHANNEL_ID = "codegram_setup_alerts_channel"
        const val NOTIFICATION_ID = 1001
        const val COMPLETION_NOTIFICATION_ID = 1002
        const val PROGRESS_CHANNEL_IMPORTANCE = NotificationManager.IMPORTANCE_LOW

        const val ACTION_START = "com.codegram.android.action.START_RUNTIME"
        const val ACTION_STOP = "com.codegram.android.action.STOP_RUNTIME"
        const val ACTION_CANCEL_DOWNLOAD = "com.codegram.android.action.CANCEL_DOWNLOAD"
        const val ACTION_ACQUIRE_WAKELOCK = "com.codegram.android.action.ACQUIRE_WAKELOCK"
        const val ACTION_RELEASE_WAKELOCK = "com.codegram.android.action.RELEASE_WAKELOCK"

        const val EXTRA_NAVIGATE_DOWNLOAD_SCREEN = "extra_navigate_download_screen"
        const val EXTRA_DOWNLOAD_TARGET = "extra_download_target"
        const val TARGET_BASE_SETUP = "base_setup"
        const val TARGET_AGENT_SETUP = "agent_setup"

        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_BODY = "extra_body"
        private const val EXTRA_PROGRESS = "extra_progress"

        fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    val runtimeChannel = NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.notif_channel_name),
                        PROGRESS_CHANNEL_IMPORTANCE
                    ).apply {
                        description = context.getString(R.string.notif_channel_desc)
                        setShowBadge(false)
                        setSound(null, null)
                        enableVibration(false)
                        enableLights(false)
                    }
                    val alertsChannel = NotificationChannel(
                        ALERTS_CHANNEL_ID,
                        "CodeGram Setup Alerts",
                        NotificationManager.IMPORTANCE_DEFAULT
                    ).apply {
                        description = "Notifies when Base Linux or agent downloads finish."
                        setShowBadge(true)
                    }
                    manager.createNotificationChannel(runtimeChannel)
                    manager.createNotificationChannel(alertsChannel)
                }
            }
        }

        private fun openAppPendingIntent(context: Context, downloadTarget: String? = null): PendingIntent {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (!downloadTarget.isNullOrBlank()) {
                    putExtra(EXTRA_NAVIGATE_DOWNLOAD_SCREEN, true)
                    putExtra(EXTRA_DOWNLOAD_TARGET, downloadTarget)
                }
            }
            val requestCode = when (downloadTarget) {
                TARGET_BASE_SETUP -> 101
                TARGET_AGENT_SETUP -> 102
                else -> 0
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun cancelDownloadPendingIntent(context: Context): PendingIntent {
            val cancelIntent = Intent(context, ForegroundRuntimeService::class.java).apply {
                action = ACTION_CANCEL_DOWNLOAD
            }
            return PendingIntent.getService(
                context,
                201,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun formatStagePrefix(stageTitle: String): String {
            val lower = stageTitle.lowercase()
            return when {
                lower.contains("download") -> "Downloading"
                lower.contains("extract") -> "Extracting"
                lower.contains("install") -> "Installing"
                lower.contains("verif") -> "Verifying"
                else -> "Setting up"
            }
        }

        internal fun buildRuntimeNotificationBuilder(
            context: Context,
            title: String,
            body: String,
            progressPercent: Int,
            contentIntent: PendingIntent? = null,
            cancelActionIntent: PendingIntent? = null
        ): NotificationCompat.Builder {
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_terminal)
                .setContentTitle(title)
                .setContentText(body)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(contentIntent)
            if (progressPercent in 0..100) {
                builder.setProgress(100, progressPercent, progressPercent == 0)
            }
            if (cancelActionIntent != null) {
                builder.addAction(R.drawable.ic_close, "Cancel", cancelActionIntent)
            }
            return builder
        }

        private fun buildRuntimeNotification(
            context: Context,
            title: String,
            body: String,
            progressPercent: Int,
            downloadTarget: String? = null,
            showCancelAction: Boolean = false
        ): Notification {
            return buildRuntimeNotificationBuilder(
                context = context,
                title = title,
                body = body,
                progressPercent = progressPercent,
                contentIntent = openAppPendingIntent(context, downloadTarget),
                cancelActionIntent = if (showCancelAction) cancelDownloadPendingIntent(context) else null
            ).build()
        }

        fun start(context: Context, acquireWakeLock: Boolean = false) {
            val intent = Intent(context, ForegroundRuntimeService::class.java).apply {
                action = if (acquireWakeLock) ACTION_ACQUIRE_WAKELOCK else ACTION_START
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
                // Safe no-op if OS blocks foreground service start during background transition.
            }
        }

        fun updateProgress(
            context: Context,
            title: String,
            body: String,
            percent: Int,
            downloadTarget: String? = null,
            showCancelAction: Boolean = false
        ) {
            ensureChannels(context)
            try {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.notify(
                    NOTIFICATION_ID,
                    buildRuntimeNotification(
                        context = context,
                        title = title,
                        body = body,
                        progressPercent = percent.coerceIn(0, 100),
                        downloadTarget = downloadTarget,
                        showCancelAction = showCancelAction
                    )
                )
            } catch (_: Throwable) {
                // Never throw from progress notification updates.
            }
        }

        fun postCompletion(
            context: Context,
            title: String,
            body: String,
            downloadTarget: String? = null
        ) {
            ensureChannels(context)
            try {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val notif = NotificationCompat.Builder(context, ALERTS_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_check_circle)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(openAppPendingIntent(context, downloadTarget))
                    .build()
                manager.notify(COMPLETION_NOTIFICATION_ID, notif)
                manager.notify(
                    NOTIFICATION_ID,
                    buildRuntimeNotification(
                        context,
                        context.getString(R.string.notif_runtime_title),
                        context.getString(R.string.notif_runtime_body),
                        -1
                    )
                )
            } catch (_: Throwable) {
                // Never throw from completion notifications.
            }
        }

        fun postError(context: Context, title: String, body: String) {
            ensureChannels(context)
            try {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val notif = NotificationCompat.Builder(context, ALERTS_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_error_circle)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setCategory(NotificationCompat.CATEGORY_ERROR)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(openAppPendingIntent(context))
                    .build()
                manager.notify(COMPLETION_NOTIFICATION_ID, notif)
            } catch (_: Throwable) {
                // Never throw from error notifications.
            }
        }

        fun postApprovalNeeded(context: Context, agentName: String, commandPreview: String) {
            ensureChannels(context)
            try {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val notif = NotificationCompat.Builder(context, ALERTS_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_shield)
                    .setContentTitle("$agentName needs approval")
                    .setContentText(commandPreview.take(90))
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(openAppPendingIntent(context))
                    .build()
                manager.notify(COMPLETION_NOTIFICATION_ID, notif)
            } catch (_: Throwable) {
                // Never throw from approval alert notifications.
            }
        }

        fun releaseWakeLock(context: Context) {
            try {
                val intent = Intent(context, ForegroundRuntimeService::class.java).apply {
                    action = ACTION_RELEASE_WAKELOCK
                }
                context.startService(intent)
            } catch (_: Throwable) {
                // Android 12+ may disallow startService() when backgrounded; safe to ignore.
            }
        }

        fun stop(context: Context) {
            try {
                val intent = Intent(context, ForegroundRuntimeService::class.java).apply {
                    action = ACTION_STOP
                }
                context.stopService(intent)
            } catch (_: Throwable) {
                // Safe no-op.
            }
        }
    }
}
