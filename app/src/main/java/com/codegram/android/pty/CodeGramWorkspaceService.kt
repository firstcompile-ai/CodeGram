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
import com.codegram.android.CodeGramApp
import com.codegram.android.MainActivity
import com.codegram.android.R

/**
 * Dedicated Android 14+ FOREGROUND_SERVICE_TYPE_DATA_SYNC service keeping active
 * coding agent turns, on-demand Android SDK installs, live PTY terminal commands,
 * and local ARM64 Gradle builds alive when minimized or screen-locked.
 *
 * Strictly IMPORTANCE_LOW, setSilent(true), setOnlyAlertOnce(true), ZERO fullScreenIntent,
 * ZERO startActivity calls from service, and auto-stops cleanly when idle.
 */
class CodeGramWorkspaceService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        (application as? CodeGramApp)?.ensureCliBridgeStarted()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                val app = application as? CodeGramApp
                if (intent.getBooleanExtra(EXTRA_USER_REQUESTED_STOP, false)) {
                    app?.stopActiveWorkspaceWork()
                }
                stopAndCleanup()
                return START_NOT_STICKY
            }
            ACTION_EXIT_TERMINAL -> {
                val app = application as? CodeGramApp
                app?.exitAllTerminalSessions()
                stopAndCleanup()
                return START_NOT_STICKY
            }
            ACTION_ACQUIRE_WAKELOCK -> {
                acquireWakeLock()
                isWakeLockHeld = wakeLock?.isHeld == true
            }
            ACTION_RELEASE_WAKELOCK -> {
                releaseWakeLock()
                isWakeLockHeld = false
            }
            ACTION_STOP_IF_IDLE -> {
                val app = application as? CodeGramApp
                if (app == null || !app.hasActiveWorkspaceWork()) {
                    stopAndCleanup()
                    return START_NOT_STICKY
                }
            }
        }

        val sessionCount = intent?.getIntExtra(EXTRA_TERMINAL_SESSION_COUNT, lastTerminalSessionCount)
            ?: lastTerminalSessionCount
        lastTerminalSessionCount = sessionCount.coerceAtLeast(0)

        val defaultTitle = if (lastTerminalSessionCount > 0) {
            val suffix = if (lastTerminalSessionCount == 1) "1 session" else "$lastTerminalSessionCount sessions"
            "CodeGram Terminal ($suffix)"
        } else {
            "CodeGram workspace active"
        }
        val statusTitle = intent?.getStringExtra(EXTRA_STATUS_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: defaultTitle
        val statusDetail = intent?.getStringExtra(EXTRA_STATUS_DETAIL)
            ?.takeIf { it.isNotBlank() }
            ?: if (isWakeLockHeld) "Wake lock held" else "Keeping active coding, terminal, and build tasks running"
        val progress = intent?.getIntExtra(EXTRA_PROGRESS, -1) ?: -1

        val appForLock = application as? CodeGramApp
        val wantsWakeLock = intent?.getBooleanExtra(EXTRA_HOLD_WAKELOCK, false) == true
        if (wantsWakeLock && (appForLock == null || appForLock.hasActiveWorkspaceWork())) {
            acquireWakeLock()
        } else if (appForLock != null && !appForLock.hasActiveWorkspaceWork()) {
            releaseWakeLock()
        }
        isWakeLockHeld = wakeLock?.isHeld == true

        val notification = buildWorkspaceNotification(
            context = this,
            title = statusTitle,
            detail = statusDetail,
            progressPercent = progress,
            wakeLockHeld = isWakeLockHeld,
            terminalMode = lastTerminalSessionCount > 0
        )

        try {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            isRunning = true
            lastStatusTitle = statusTitle
            lastStatusDetail = statusDetail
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
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "codegram:workspace_task_lock").apply {
                setReferenceCounted(false)
                acquire(45L * 60L * 1000L)
            }
        }.onFailure { wakeLock = null }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun stopAndCleanup() {
        isRunning = false
        releaseWakeLock()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching { stopSelf() }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = application as? CodeGramApp
        if (app == null || !app.hasActiveWorkspaceWork()) {
            stopAndCleanup()
        } else {
            // Keep active builds/sessions alive even when the task is swiped from Recents.
            runCatching {
                acquireWakeLock()
                isWakeLockHeld = wakeLock?.isHeld == true
                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val title = lastStatusTitle.ifBlank { "CodeGram workspace active" }
                val detail = lastStatusDetail.ifBlank { "Keeping active coding, terminal, and build tasks running" }
                manager.notify(
                    NOTIFICATION_ID,
                    buildWorkspaceNotification(
                        context = this,
                        title = title,
                        detail = detail,
                        progressPercent = -1,
                        wakeLockHeld = isWakeLockHeld,
                        terminalMode = lastTerminalSessionCount > 0
                    )
                )
            }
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

        @Volatile
        var isWakeLockHeld: Boolean = false
            private set

        @Volatile
        var lastTerminalSessionCount: Int = 0
            private set

        @Volatile
        var lastStatusTitle: String = ""
            private set

        @Volatile
        var lastStatusDetail: String = ""
            private set

        const val CHANNEL_ID = "codegram_workspace_silent_channel"
        const val ALERT_CHANNEL_ID = "codegram_build_alerts_channel"
        const val NOTIFICATION_ID = 1010
        const val CHANNEL_IMPORTANCE = NotificationManager.IMPORTANCE_MIN
        const val EXTRA_CHAT_ID = "extra_chat_id"

        const val ACTION_UPDATE = "com.codegram.android.workspace.ACTION_UPDATE"
        const val ACTION_STOP = "com.codegram.android.workspace.ACTION_STOP"
        const val ACTION_STOP_IF_IDLE = "com.codegram.android.workspace.ACTION_STOP_IF_IDLE"
        const val ACTION_ACQUIRE_WAKELOCK = "com.codegram.android.workspace.ACTION_ACQUIRE_WAKELOCK"
        const val ACTION_RELEASE_WAKELOCK = "com.codegram.android.workspace.ACTION_RELEASE_WAKELOCK"
        const val ACTION_EXIT_TERMINAL = "com.codegram.android.workspace.ACTION_EXIT_TERMINAL"

        const val EXTRA_STATUS_TITLE = "extra_status_title"
        const val EXTRA_STATUS_DETAIL = "extra_status_detail"
        const val EXTRA_PROGRESS = "extra_progress"
        const val EXTRA_HOLD_WAKELOCK = "extra_hold_wakelock"
        const val EXTRA_USER_REQUESTED_STOP = "extra_user_requested_stop"
        const val EXTRA_TERMINAL_SESSION_COUNT = "extra_terminal_session_count"

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    val silentChannel = NotificationChannel(
                        CHANNEL_ID,
                        "CodeGram Background Keep-Alive",
                        CHANNEL_IMPORTANCE
                    ).apply {
                        description = "Silent low-priority keep-alive for parallel agent turns, terminal sessions, and CI watch loops."
                        setShowBadge(false)
                        setSound(null, null)
                        enableVibration(false)
                        enableLights(false)
                    }
                    manager.createNotificationChannel(silentChannel)

                    val alertChannel = NotificationChannel(
                        ALERT_CHANNEL_ID,
                        "CodeGram Build Alerts",
                        NotificationManager.IMPORTANCE_DEFAULT
                    ).apply {
                        description = "Alerts when a background build, APK download, or agent run completes or stops."
                        setShowBadge(true)
                    }
                    manager.createNotificationChannel(alertChannel)
                }
            }
        }

        private fun openChatIntent(context: Context, chatId: String?): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (!chatId.isNullOrBlank()) {
                    putExtra(EXTRA_CHAT_ID, chatId)
                }
            }
            val reqCode = 400 + (chatId?.hashCode() ?: 0).and(0x3FFF)
            return PendingIntent.getActivity(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun postBuildAlertNotification(
            context: Context,
            chatId: String,
            title: String,
            body: String,
            isError: Boolean = false
        ) {
            ensureChannel(context)
            runCatching {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val notifId = 2000 + (chatId.hashCode().and(0x3FFF))
                val notif = NotificationCompat.Builder(context, ALERT_CHANNEL_ID)
                    .setSmallIcon(if (isError) R.drawable.ic_warning else R.drawable.ic_check_circle)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setAutoCancel(true)
                    .setContentIntent(openChatIntent(context, chatId))
                    .build()
                manager.notify(notifId, notif)
            }
        }

        private fun openAppIntent(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                context,
                301,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun stopActionIntent(context: Context): PendingIntent {
            val intent = Intent(context, CodeGramWorkspaceService::class.java).apply {
                action = ACTION_STOP
                putExtra(EXTRA_USER_REQUESTED_STOP, true)
            }
            return PendingIntent.getService(
                context,
                302,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun wakeLockToggleIntent(context: Context, currentlyHeld: Boolean): PendingIntent {
            val intent = Intent(context, CodeGramWorkspaceService::class.java).apply {
                action = if (currentlyHeld) ACTION_RELEASE_WAKELOCK else ACTION_ACQUIRE_WAKELOCK
            }
            return PendingIntent.getService(
                context,
                303,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun exitTerminalIntent(context: Context): PendingIntent {
            val intent = Intent(context, CodeGramWorkspaceService::class.java).apply {
                action = ACTION_EXIT_TERMINAL
            }
            return PendingIntent.getService(
                context,
                304,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun formatTerminalNotificationTitle(sessionCount: Int): String {
            val n = sessionCount.coerceAtLeast(1)
            return if (n == 1) "CodeGram Terminal (1 session)" else "CodeGram Terminal ($n sessions)"
        }

        fun buildWorkspaceNotification(
            context: Context,
            title: String,
            detail: String,
            progressPercent: Int = -1,
            wakeLockHeld: Boolean = false,
            terminalMode: Boolean = false
        ): Notification {
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_terminal)
                .setContentTitle(title)
                .setContentText(detail)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openAppIntent(context))
            if (terminalMode) {
                builder.addAction(
                    R.drawable.ic_battery,
                    if (wakeLockHeld) "Release Wakelock" else "Acquire Wakelock",
                    wakeLockToggleIntent(context, wakeLockHeld)
                )
                builder.addAction(
                    R.drawable.ic_close,
                    "Exit",
                    exitTerminalIntent(context)
                )
            } else {
                builder.addAction(R.drawable.ic_stop_square, "Stop", stopActionIntent(context))
            }
            if (progressPercent in 0..100) {
                builder.setProgress(100, progressPercent, progressPercent == 0)
            }
            return builder.build()
        }

        fun updateTerminalNotification(
            context: Context,
            sessionCount: Int,
            wakeLockHeld: Boolean = isWakeLockHeld
        ) {
            ensureChannel(context)
            val title = formatTerminalNotificationTitle(sessionCount)
            val detail = if (wakeLockHeld) "Wake lock held" else "Tap to open terminal"
            lastTerminalSessionCount = sessionCount.coerceAtLeast(0)
            lastStatusTitle = title
            lastStatusDetail = detail
            val intent = Intent(context, CodeGramWorkspaceService::class.java).apply {
                action = if (wakeLockHeld) ACTION_ACQUIRE_WAKELOCK else ACTION_UPDATE
                putExtra(EXTRA_STATUS_TITLE, title)
                putExtra(EXTRA_STATUS_DETAIL, detail)
                putExtra(EXTRA_PROGRESS, -1)
                putExtra(EXTRA_TERMINAL_SESSION_COUNT, sessionCount.coerceAtLeast(1))
                putExtra(EXTRA_HOLD_WAKELOCK, wakeLockHeld)
            }
            runCatching {
                if (isRunning) {
                    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    manager.notify(
                        NOTIFICATION_ID,
                        buildWorkspaceNotification(
                            context = context,
                            title = title,
                            detail = detail,
                            progressPercent = -1,
                            wakeLockHeld = wakeLockHeld,
                            terminalMode = true
                        )
                    )
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun startOrUpdate(
            context: Context,
            title: String,
            detail: String,
            progressPercent: Int = -1,
            holdWakeLock: Boolean = true
        ) {
            ensureChannel(context)
            lastStatusTitle = title
            lastStatusDetail = detail
            val intent = Intent(context, CodeGramWorkspaceService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_STATUS_TITLE, title)
                putExtra(EXTRA_STATUS_DETAIL, detail)
                putExtra(EXTRA_PROGRESS, progressPercent)
                putExtra(EXTRA_HOLD_WAKELOCK, holdWakeLock)
            }
            runCatching {
                if (isRunning) {
                    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    manager.notify(
                        NOTIFICATION_ID,
                        buildWorkspaceNotification(context, title, detail, progressPercent)
                    )
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stopIfIdle(context: Context) {
            if (!isRunning) return
            runCatching {
                val intent = Intent(context, CodeGramWorkspaceService::class.java).apply {
                    action = ACTION_STOP_IF_IDLE
                }
                context.startService(intent)
            }.onFailure {
                stop(context)
            }
        }

        fun stop(context: Context) {
            isRunning = false
            runCatching {
                val intent = Intent(context, CodeGramWorkspaceService::class.java).apply {
                    action = ACTION_STOP
                }
                context.stopService(intent)
            }
        }
    }
}
