package com.codegram.android.update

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.codegram.android.CodeGramApp
import com.codegram.android.MainActivity
import com.codegram.android.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground download service (DATA_SYNC, IMPORTANCE_LOW, silent progress bar)
 * for downloading CodeGram APK updates reliably in the background.
 * Zero fullScreenIntent, zero startActivity from service.
 */
class AppUpdateDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action.orEmpty()
        if (action == ACTION_CANCEL) {
            downloadJob?.cancel()
            (application as? CodeGramApp)?.appUpdateManager?.cancelDownload()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        val tag = intent?.getStringExtra(EXTRA_TAG).orEmpty().ifBlank { "update" }
        val notification = buildProgressNotification(
            context = this,
            title = "Downloading CodeGram $tag",
            content = "Preparing download...",
            percent = 0,
            indeterminate = true
        )
        if (!startForegroundSafe(notification)) {
            return START_NOT_STICKY
        }

        if (downloadJob?.isActive != true) {
            val mgr = (application as? CodeGramApp)?.appUpdateManager
            if (mgr == null) {
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            downloadJob = serviceScope.launch {
                mgr.executePendingDownload(
                    onProgress = { pct, downloaded, total ->
                        val label = if (total > 0L) {
                            "${formatUpdateMb(downloaded)} / ${formatUpdateMb(total)} ($pct%)"
                        } else {
                            "${formatUpdateMb(downloaded)} downloaded"
                        }
                        notify(
                            buildProgressNotification(
                                context = this@AppUpdateDownloadService,
                                title = "Downloading CodeGram $tag",
                                content = label,
                                percent = pct,
                                indeterminate = total <= 0L
                            )
                        )
                    },
                    onComplete = { release, ready ->
                        if (ready) {
                            notifyComplete(
                                title = "CodeGram ${release.tagName} ready",
                                content = "Tap to open CodeGram and install now."
                            )
                        }
                        stopForegroundCompat()
                        stopSelf()
                    },
                    onError = { message ->
                        notifyComplete(
                            title = "CodeGram update failed",
                            content = message.take(120)
                        )
                        stopForegroundCompat()
                        stopSelf()
                    }
                )
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundSafe(notification: Notification): Boolean {
        return try {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            true
        } catch (t: Throwable) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && t is ForegroundServiceStartNotAllowedException) {
                false
            } else {
                false
            }
        }
    }

    private fun notify(notification: Notification) {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun notifyComplete(title: String, content: String) {
        runCatching {
            val openIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_UPDATE_SCREEN, true)
            }
            val pi = PendingIntent.getActivity(
                this,
                4021,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(title)
                .setContentText(content)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(COMPLETE_NOTIFICATION_ID, n)
        }
    }

    private fun stopForegroundCompat() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "codegram_app_update_channel"
        const val NOTIFICATION_ID = 2101
        const val COMPLETE_NOTIFICATION_ID = 2102
        const val ACTION_START = "com.codegram.android.action.START_APP_UPDATE_DL"
        const val ACTION_CANCEL = "com.codegram.android.action.CANCEL_APP_UPDATE_DL"
        const val EXTRA_TAG = "extra_release_tag"
        const val EXTRA_OPEN_UPDATE_SCREEN = "extra_open_update_screen"

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    val ch = NotificationChannel(
                        CHANNEL_ID,
                        "CodeGram App Updates",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Background progress for downloading CodeGram APK updates."
                        setSound(null, null)
                        enableVibration(false)
                        setShowBadge(false)
                    }
                    nm.createNotificationChannel(ch)
                }
            }
        }

        fun buildProgressNotification(
            context: Context,
            title: String,
            content: String,
            percent: Int,
            indeterminate: Boolean
        ): Notification {
            ensureChannel(context)
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_UPDATE_SCREEN, true)
            }
            val openPi = PendingIntent.getActivity(
                context,
                4011,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val cancelIntent = Intent(context, AppUpdateDownloadService::class.java).apply {
                action = ACTION_CANCEL
            }
            val cancelPi = PendingIntent.getService(
                context,
                4012,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(title)
                .setContentText(content)
                .setProgress(100, percent.coerceIn(0, 100), indeterminate)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openPi)
                .addAction(R.drawable.ic_close, "Cancel", cancelPi)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
        }

        fun formatUpdateMb(bytes: Long): String {
            val mb = bytes / (1024.0 * 1024.0)
            return if (mb >= 10.0) "%.1f MB".format(mb) else "%.2f MB".format(mb)
        }
    }
}
