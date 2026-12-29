package com.codegram.android.runtime

import android.app.Activity
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.codegram.android.R
import com.codegram.android.pty.ForegroundRuntimeService

/**
 * Central launcher for external browser URLs with strict scheme validation,
 * auth-attempt duplicate suppression, and a notification fallback when Android
 * blocks a background Activity start.
 */
object ExternalUrlDispatcher {
    const val OPEN_URL_NOTIFICATION_ID = 2001
    private val autoDebouncer = AutoOpenUrlDebouncer()

    fun openAuto(
        context: Context,
        rawUrl: String,
        attemptId: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val url = ExternalUrlPolicy.sanitize(rawUrl) ?: return false
        if (!autoDebouncer.shouldAutoOpen(url, attemptId, nowMs)) return false
        return launch(context, url, fallbackNotification = true)
    }

    /** Manual user action (e.g. Open Browser): bypasses duplicate suppression. */
    fun openManual(context: Context, rawUrl: String): Boolean {
        val url = ExternalUrlPolicy.sanitize(rawUrl) ?: return false
        return launch(context, url, fallbackNotification = context !is Activity)
    }

    fun buildViewIntent(context: Context, safeUrl: String): Intent {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl))
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return intent
    }

    private fun launch(context: Context, safeUrl: String, fallbackNotification: Boolean): Boolean {
        return try {
            context.startActivity(buildViewIntent(context, safeUrl))
            true
        } catch (_: Throwable) {
            if (fallbackNotification) postOpenUrlNotification(context, safeUrl)
            false
        }
    }

    /**
     * Fallback notification whose PendingIntent opens the validated login URL
     * directly in the default browser when tapped (with NEW_TASK for background).
     */
    fun postOpenUrlNotification(context: Context, rawUrl: String) {
        val safeUrl = ExternalUrlPolicy.sanitize(rawUrl) ?: return
        val host = ExternalUrlPolicy.host(safeUrl) ?: "browser"
        runCatching {
            ForegroundRuntimeService.ensureChannels(context)
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                OPEN_URL_NOTIFICATION_ID,
                viewIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(
                context,
                ForegroundRuntimeService.ALERTS_CHANNEL_ID
            )
                .setSmallIcon(R.drawable.ic_terminal)
                .setContentTitle("Open sign-in link")
                .setContentText("Tap to continue sign-in on $host")
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pendingIntent)
                .build()
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(OPEN_URL_NOTIFICATION_ID, notification)
        }
    }

    internal fun resetDebounceForTests() {
        autoDebouncer.reset()
    }
}
