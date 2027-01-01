package com.codegram.android.voice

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
 * Android 14+ compliant `microphone` foreground service for background Jarvis Live voice.
 *
 * Locked invariants:
 * - Strictly `IMPORTANCE_LOW`, silent (`setSilent(true)`, no sound/vibration, `setOnlyAlertOnce(true)`).
 * - Notification provides `Mute`/`Unmute` and `End` actions via `PendingIntent.getService`.
 * - ZERO `fullScreenIntent` and ZERO `startActivity` calls from this service.
 * - Cleans up system overlay and stops cleanly when Jarvis ends.
 */
class JarvisLiveService : Service() {
    private var voiceWakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? CodeGramApp
        when (intent?.action) {
            ACTION_END -> {
                app?.jarvisLiveController?.stopSession(keepTranscripts = true)
                app?.jarvisOverlayManager?.hide()
                stopSelfSafely()
                JarvisQuickTileService.requestTileUpdate(this)
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_MUTE -> {
                app?.jarvisLiveController?.toggleMute()
            }
            ACTION_STOP_SERVICE -> {
                app?.jarvisOverlayManager?.hide()
                stopSelfSafely()
                JarvisQuickTileService.requestTileUpdate(this)
                return START_NOT_STICKY
            }
        }

        val isMuted = intent?.getBooleanExtra(EXTRA_IS_MUTED, app?.jarvisLiveController?.state?.value?.isMuted == true)
            ?: (app?.jarvisLiveController?.state?.value?.isMuted == true)
        val statusText = intent?.getStringExtra(EXTRA_STATUS_TEXT)
            ?.takeIf { it.isNotBlank() }
            ?: if (isMuted) "Muted" else "Listening"

        val notification = buildNotification(this, isMuted = isMuted, statusText = statusText)
        return try {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            acquireVoiceWakeLock()
            isRunning = true
            JarvisQuickTileService.requestTileUpdate(this)
            START_NOT_STICKY
        } catch (t: Throwable) {
            releaseVoiceWakeLock()
            isRunning = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && t is ForegroundServiceStartNotAllowedException) {
                app?.jarvisOverlayManager?.hide()
            }
            stopSelf()
            START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        releaseVoiceWakeLock()
        isRunning = false
        (application as? CodeGramApp)?.jarvisOverlayManager?.hide()
        JarvisQuickTileService.requestTileUpdate(this)
        super.onDestroy()
    }

    private fun acquireVoiceWakeLock() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val existing = voiceWakeLock
            if (existing?.isHeld == true) return
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CodeGram:JarvisLiveVoice").apply {
                setReferenceCounted(false)
                // Bounded 6-hour safety cap so it can never leak indefinitely.
                acquire(6L * 60L * 60L * 1_000L)
            }
            voiceWakeLock = lock
        }
    }

    private fun releaseVoiceWakeLock() {
        runCatching {
            val lock = voiceWakeLock
            voiceWakeLock = null
            if (lock?.isHeld == true) lock.release()
        }
    }

    private fun stopSelfSafely() {
        releaseVoiceWakeLock()
        isRunning = false
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    companion object {
        const val CHANNEL_ID = "codegram_jarvis_live_channel"
        const val NOTIFICATION_ID = 4108

        const val ACTION_UPDATE = "com.codegram.android.voice.ACTION_JARVIS_UPDATE"
        const val ACTION_TOGGLE_MUTE = "com.codegram.android.voice.ACTION_JARVIS_TOGGLE_MUTE"
        const val ACTION_END = "com.codegram.android.voice.ACTION_JARVIS_END"
        const val ACTION_STOP_SERVICE = "com.codegram.android.voice.ACTION_JARVIS_STOP_SERVICE"

        const val EXTRA_IS_MUTED = "extra_is_muted"
        const val EXTRA_STATUS_TEXT = "extra_status_text"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Jarvis Live Voice",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active background Jarvis voice session controls"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        fun buildNotification(context: Context, isMuted: Boolean, statusText: String): Notification {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_JARVIS, true)
            }
            val contentPending = PendingIntent.getActivity(
                context,
                4101,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val muteIntent = Intent(context, JarvisLiveService::class.java).apply {
                action = ACTION_TOGGLE_MUTE
            }
            val mutePending = PendingIntent.getService(
                context,
                4102,
                muteIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val endIntent = Intent(context, JarvisLiveService::class.java).apply {
                action = ACTION_END
            }
            val endPending = PendingIntent.getService(
                context,
                4103,
                endIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_jarvis_wave)
                .setContentTitle("Jarvis Live")
                .setContentText(statusText)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setContentIntent(contentPending)
                .addAction(
                    if (isMuted) R.drawable.ic_mic else R.drawable.ic_mic_off,
                    if (isMuted) "Unmute" else "Mute",
                    mutePending
                )
                .addAction(R.drawable.ic_close, "End", endPending)
                .build()
        }

        fun startOrUpdate(context: Context, isMuted: Boolean, statusText: String) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, JarvisLiveService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_IS_MUTED, isMuted)
                putExtra(EXTRA_STATUS_TEXT, statusText)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            if (!isRunning) return
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, JarvisLiveService::class.java))
            }
            isRunning = false
        }
    }
}
