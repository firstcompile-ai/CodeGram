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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single lightweight main-process `specialUse` foreground service providing
 * Termux-style background survival for:
 *  - PRoot PTY terminal sessions
 *  - Antigravity CLI (`agy`) processes & active turns
 *  - stdio MCP child processes
 *  - Background GitHub OAuth Device Flow polling
 *
 * Strictly IMPORTANCE_MIN, setSilent(true), setOnlyAlertOnce(true), ZERO fullScreenIntent,
 * ZERO startActivity calls from service, NO `:bg` process, and PARTIAL_WAKE_LOCK ONLY
 * (NO Wi-Fi lock). Stays alive until the user explicitly taps Exit.
 */
class CodeGramWorkspaceService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private val wakeLockMutex = Any()
    private val exitHandled = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        exitHandled.set(false)
        ensureChannel(this)
        (application as? CodeGramApp)?.ensureCliBridgeStarted()
        (application as? CodeGramApp)?.ensureUrlBridgePollerStarted()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? CodeGramApp
        when (intent?.action) {
            ACTION_STOP_ACTIVE_TURN -> {
                app?.stopActiveTurn()
                hasActiveTurnNow = false
            }
            ACTION_STOP, ACTION_EXIT_APP, ACTION_EXIT_TERMINAL -> {
                if (exitHandled.compareAndSet(false, true)) {
                    if (intent.action == ACTION_EXIT_APP || intent.action == ACTION_EXIT_TERMINAL) {
                        app?.performFullGracefulExitCleanup(finishTask = true)
                    } else if (intent.getBooleanExtra(EXTRA_USER_REQUESTED_STOP, false)) {
                        app?.stopActiveWorkspaceWork()
                    }
                    stopAndCleanup()
                }
                return START_NOT_STICKY
            }
            ACTION_ACQUIRE_WAKELOCK -> {
                app?.settings?.keepCpuWakeLockEnabled = true
                acquireWakeLock()
            }
            ACTION_RELEASE_WAKELOCK -> {
                app?.settings?.keepCpuWakeLockEnabled = false
                releaseWakeLock()
            }
            ACTION_TOGGLE_WAKELOCK -> {
                val wantOn = !(app?.settings?.keepCpuWakeLockEnabled ?: isWakeLockHeld)
                app?.settings?.keepCpuWakeLockEnabled = wantOn
                if (wantOn) acquireWakeLock() else releaseWakeLock()
            }
            ACTION_STOP_IF_IDLE -> {
                // Keep service alive until explicit Exit unless app explicitly disabled survival.
                if (app == null || !app.hasActiveWorkspaceWork()) {
                    // Only stop if user requested stop; otherwise preserve session survival.
                    if (intent.getBooleanExtra(EXTRA_USER_REQUESTED_STOP, false)) {
                        stopAndCleanup()
                        return START_NOT_STICKY
                    }
                }
            }
            else -> {
                // Restore persisted WakeLock preference cleanly (default ON) without duplicates.
                // A persisted user OFF must never be overridden by a default UPDATE extra.
                val wantLock = app?.settings?.keepCpuWakeLockEnabled
                    ?: intent?.getBooleanExtra(EXTRA_HOLD_WAKELOCK, true)
                    ?: true
                if (wantLock) acquireWakeLock() else releaseWakeLock()
            }
        }

        val sessionCount = intent?.getIntExtra(EXTRA_TERMINAL_SESSION_COUNT, lastTerminalSessionCount)
            ?: lastTerminalSessionCount
        lastTerminalSessionCount = sessionCount.coerceAtLeast(0)

        val statusTitle = intent?.getStringExtra(EXTRA_STATUS_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: if (lastTerminalSessionCount > 0) {
                formatTerminalNotificationTitle(lastTerminalSessionCount)
            } else {
                "CodeGram active"
            }

        isWakeLockHeld = isWakeLockCurrentlyHeld()
        val rawDetail = intent?.getStringExtra(EXTRA_STATUS_DETAIL)?.takeIf { it.isNotBlank() }
        val statusDetail = if (rawDetail == null || rawDetail.startsWith("WakeLock:")) {
            formatWakeLockDetail(isWakeLockHeld)
        } else rawDetail
        val progress = intent?.getIntExtra(EXTRA_PROGRESS, -1) ?: -1
        val hasActiveTurn = intent?.getBooleanExtra(EXTRA_HAS_ACTIVE_TURN, app?.hasActiveWorkspaceWork() == true && hasActiveTurnNow)
            ?: hasActiveTurnNow
        hasActiveTurnNow = hasActiveTurn

        val notification = buildWorkspaceNotification(
            context = this,
            title = statusTitle,
            detail = statusDetail,
            progressPercent = progress,
            wakeLockHeld = isWakeLockHeld,
            terminalMode = true,
            hasActiveTurn = hasActiveTurn
        )

        try {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            isRunning = true
            exitHandled.set(false)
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

    private fun isWakeLockCurrentlyHeld(): Boolean = synchronized(wakeLockMutex) {
        wakeLock?.isHeld == true
    }

    private fun acquireWakeLock() {
        synchronized(wakeLockMutex) {
            if (wakeLock?.isHeld == true) {
                isWakeLockHeld = true
                return
            }
            runCatching {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                val lock = wakeLock ?: pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "codegram:workspace_task_lock"
                ).apply {
                    setReferenceCounted(false)
                }
                wakeLock = lock
                lock.acquire()
                isWakeLockHeld = lock.isHeld
            }.onFailure {
                wakeLock = null
                isWakeLockHeld = false
            }
        }
    }

    private fun releaseWakeLock() {
        synchronized(wakeLockMutex) {
            runCatching {
                if (wakeLock?.isHeld == true) wakeLock?.release()
            }
            wakeLock = null
            isWakeLockHeld = false
        }
    }

    private fun stopAndCleanup() {
        isRunning = false
        releaseWakeLock()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching { stopSelf() }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Minimize, browser switching, and Recents removal must NOT destroy active PTY,
        // agy turns, MCP servers, or pending OAuth polling.
        val app = application as? CodeGramApp
        val activeTurn = hasActiveTurnNow || (app?.hasActiveWorkspaceWork() == true)
        if (com.codegram.android.data.WorkspaceServicePolicy.shouldKillOnTaskRemoved(activeTurn)) {
            // Preserve idle keep-alive notification too; only explicit Exit stops the service.
        }
        val wantLock = app?.settings?.keepCpuWakeLockEnabled ?: isWakeLockHeld
        if (wantLock || activeTurn) acquireWakeLock() else releaseWakeLock()
        isWakeLockHeld = isWakeLockCurrentlyHeld()
        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val title = lastStatusTitle.ifBlank { "CodeGram active" }
            val detail = if (activeTurn && lastStatusDetail.isNotBlank()) {
                lastStatusDetail
            } else {
                formatWakeLockDetail(isWakeLockHeld)
            }
            manager.notify(
                NOTIFICATION_ID,
                buildWorkspaceNotification(
                    context = this,
                    title = title,
                    detail = detail,
                    progressPercent = -1,
                    wakeLockHeld = isWakeLockHeld,
                    terminalMode = true,
                    hasActiveTurn = hasActiveTurnNow
                )
            )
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

        @Volatile
        var hasActiveTurnNow: Boolean = false
            private set

        const val CHANNEL_ID = "codegram_workspace_silent_channel"
        const val ALERT_CHANNEL_ID = "codegram_build_alerts_channel"
        const val NOTIFICATION_ID = 1010
        const val CHANNEL_IMPORTANCE = NotificationManager.IMPORTANCE_MIN
        const val EXTRA_CHAT_ID = "extra_chat_id"

        const val ACTION_START = "com.codegram.android.workspace.ACTION_START"
        const val ACTION_UPDATE = "com.codegram.android.workspace.ACTION_UPDATE"
        const val ACTION_STOP = "com.codegram.android.workspace.ACTION_STOP"
        const val ACTION_STOP_ACTIVE_TURN = "com.codegram.android.workspace.ACTION_STOP_ACTIVE_TURN"
        const val ACTION_STOP_IF_IDLE = "com.codegram.android.workspace.ACTION_STOP_IF_IDLE"
        const val ACTION_ACQUIRE_WAKELOCK = "com.codegram.android.workspace.ACTION_ACQUIRE_WAKELOCK"
        const val ACTION_RELEASE_WAKELOCK = "com.codegram.android.workspace.ACTION_RELEASE_WAKELOCK"
        const val ACTION_TOGGLE_WAKELOCK = "com.codegram.android.workspace.ACTION_TOGGLE_WAKELOCK"
        const val ACTION_EXIT_TERMINAL = "com.codegram.android.workspace.ACTION_EXIT_TERMINAL"
        const val ACTION_EXIT_APP = "com.codegram.android.workspace.ACTION_EXIT_APP"

        const val EXTRA_STATUS_TITLE = "extra_status_title"
        const val EXTRA_STATUS_DETAIL = "extra_status_detail"
        const val EXTRA_PROGRESS = "extra_progress"
        const val EXTRA_HOLD_WAKELOCK = "extra_hold_wakelock"
        const val EXTRA_HAS_ACTIVE_TURN = "extra_has_active_turn"
        const val EXTRA_USER_REQUESTED_STOP = "extra_user_requested_stop"
        const val EXTRA_TERMINAL_SESSION_COUNT = "extra_terminal_session_count"

        fun formatWakeLockDetail(held: Boolean): String =
            if (held) "WakeLock: ON" else "WakeLock: OFF"

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    val silentChannel = NotificationChannel(
                        CHANNEL_ID,
                        "CodeGram Background Keep-Alive",
                        CHANNEL_IMPORTANCE
                    ).apply {
                        description = "Silent low-priority keep-alive for terminal sessions, coding agent runs, and OAuth recovery."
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

        private fun stopActiveTurnIntent(context: Context): PendingIntent {
            val intent = Intent(context, CodeGramWorkspaceService::class.java).apply {
                action = ACTION_STOP_ACTIVE_TURN
            }
            return PendingIntent.getService(
                context,
                305,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun exitAppIntent(context: Context): PendingIntent {
            val intent = Intent(context, CodeGramWorkspaceService::class.java).apply {
                action = ACTION_EXIT_APP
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
            terminalMode: Boolean = true,
            hasActiveTurn: Boolean = false
        ): Notification {
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_terminal)
                .setContentTitle(title)
                .setContentText(detail)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openAppIntent(context))
            if (hasActiveTurn) {
                builder.addAction(
                    R.drawable.ic_stop_square,
                    "Stop",
                    stopActiveTurnIntent(context)
                )
            }
            builder
                .addAction(
                    R.drawable.ic_battery,
                    if (wakeLockHeld) "WakeLock ON" else "WakeLock OFF",
                    wakeLockToggleIntent(context, wakeLockHeld)
                )
                .addAction(
                    R.drawable.ic_close,
                    "Exit",
                    exitAppIntent(context)
                )
            if (progressPercent in 0..100) {
                builder.setProgress(100, progressPercent, progressPercent == 0)
            }
            return builder.build()
        }

        /** Idempotent startup called when app opens; respects persisted WakeLock preference (default ON). */
        fun ensureStarted(context: Context, holdWakeLock: Boolean = true) {
            ensureChannel(context)
            if (isRunning) return
            val title = if (lastTerminalSessionCount > 0) {
                formatTerminalNotificationTitle(lastTerminalSessionCount)
            } else {
                "CodeGram active"
            }
            val intent = Intent(context, CodeGramWorkspaceService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_STATUS_TITLE, title)
                putExtra(EXTRA_STATUS_DETAIL, formatWakeLockDetail(holdWakeLock))
                putExtra(EXTRA_HOLD_WAKELOCK, holdWakeLock)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun setWakeLockEnabled(context: Context, enabled: Boolean) {
            ensureChannel(context)
            val intent = Intent(context, CodeGramWorkspaceService::class.java).apply {
                action = if (enabled) ACTION_ACQUIRE_WAKELOCK else ACTION_RELEASE_WAKELOCK
                putExtra(EXTRA_HOLD_WAKELOCK, enabled)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        private fun persistedWakeLockEnabled(context: Context, fallback: Boolean): Boolean {
            val app = context.applicationContext as? CodeGramApp
            return app?.settings?.keepCpuWakeLockEnabled ?: fallback
        }

        fun updateTerminalNotification(
            context: Context,
            sessionCount: Int,
            wakeLockHeld: Boolean = isWakeLockHeld
        ) {
            ensureChannel(context)
            val effectiveWakeLock = persistedWakeLockEnabled(context, wakeLockHeld)
            val title = formatTerminalNotificationTitle(sessionCount)
            val detail = formatWakeLockDetail(effectiveWakeLock)
            lastTerminalSessionCount = sessionCount.coerceAtLeast(0)
            lastStatusTitle = title
            lastStatusDetail = detail
            val intent = Intent(context, CodeGramWorkspaceService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_STATUS_TITLE, title)
                putExtra(EXTRA_STATUS_DETAIL, detail)
                putExtra(EXTRA_PROGRESS, -1)
                putExtra(EXTRA_TERMINAL_SESSION_COUNT, sessionCount.coerceAtLeast(1))
                putExtra(EXTRA_HOLD_WAKELOCK, effectiveWakeLock)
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
                            wakeLockHeld = isWakeLockHeld,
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
            holdWakeLock: Boolean = true,
            hasActiveTurn: Boolean = false
        ) {
            ensureChannel(context)
            val effectiveWakeLock = persistedWakeLockEnabled(context, holdWakeLock)
            val effectiveDetail = if (detail.startsWith("WakeLock:")) {
                formatWakeLockDetail(isWakeLockHeld)
            } else detail
            lastStatusTitle = title
            lastStatusDetail = effectiveDetail
            hasActiveTurnNow = hasActiveTurn
            val intent = Intent(context, CodeGramWorkspaceService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_STATUS_TITLE, title)
                putExtra(EXTRA_STATUS_DETAIL, effectiveDetail)
                putExtra(EXTRA_PROGRESS, progressPercent)
                putExtra(EXTRA_HOLD_WAKELOCK, effectiveWakeLock)
                putExtra(EXTRA_HAS_ACTIVE_TURN, hasActiveTurn)
            }
            runCatching {
                if (isRunning) {
                    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    manager.notify(
                        NOTIFICATION_ID,
                        buildWorkspaceNotification(
                            context = context,
                            title = title,
                            detail = effectiveDetail,
                            progressPercent = progressPercent,
                            wakeLockHeld = isWakeLockHeld,
                            terminalMode = true,
                            hasActiveTurn = hasActiveTurn
                        )
                    )
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stopIfIdle(context: Context) {
            hasActiveTurnNow = false
            // Persistent specialUse service stays active until user taps Exit.
            if (!isRunning) return
            runCatching {
                val title = if (lastTerminalSessionCount > 0) {
                    formatTerminalNotificationTitle(lastTerminalSessionCount)
                } else {
                    "CodeGram active"
                }
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.notify(
                    NOTIFICATION_ID,
                    buildWorkspaceNotification(
                        context = context,
                        title = title,
                        detail = formatWakeLockDetail(isWakeLockHeld),
                        progressPercent = -1,
                        wakeLockHeld = isWakeLockHeld,
                        terminalMode = true,
                        hasActiveTurn = false
                    )
                )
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
