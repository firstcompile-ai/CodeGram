package com.codegram.android.voice

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.util.Base64
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.codegram.android.CodeGramApp
import com.codegram.android.MainActivity
import com.codegram.android.R
import com.codegram.android.runtime.JarvisFrameChangeDetector
import com.codegram.android.runtime.JarvisThermalPolicy
import com.codegram.android.runtime.JarvisVisionState
import com.codegram.android.runtime.ScreenVisionEngine
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android 14+ compliant `mediaProjection` foreground service providing live, thermally-safe
 * real-time screen vision for Jarvis (Gemini Live `realtimeInput.video`).
 *
 * Heat & battery safeguards:
 * - Downscaled `<= 640px` capture surface + JPEG quality 55 (~25-55 KB/frame).
 * - 64-bit luminance signature skips identical static screens (0 JPEG encode, 0 upload).
 * - Adaptive interval (`1.2s` active / `2.5s` idle / `3.5s` warm).
 * - Auto-pause on screen off and auto-close eyes at >= 42C or `THERMAL_STATUS_MODERATE`+.
 * - Optional auto-sleep inactivity timer (default 3 min).
 */
class JarvisVisionService : Service() {

    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var lastFrameHash: Long? = null
    private var lastEmitMs: Long = 0L
    private var unchangedStreak: Int = 0
    private var startedAtMs: Long = 0L
    private var framesSent: Long = 0L
    private var framesSkipped: Long = 0L
    private val forceNextFrame = AtomicBoolean(false)
    private val oneShotMode = AtomicBoolean(false)
    private val active = AtomicBoolean(false)
    private val jpegBuffer = ByteArrayOutputStream(32 * 1024)
    private val sampleGrid = IntArray(64)
    private var screenReceiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    val app = application as? CodeGramApp
                    app?.jarvisLiveController?.onVisionStateChanged(
                        JarvisVisionState.SCREEN_OFF_PAUSED,
                        tempC = readBatteryTempC(),
                        note = "Screen off — eyes paused"
                    )
                    stopCaptureAndSelf()
                }
            }
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopCaptureAndSelf()
        }
    }

    private val captureTick = object : Runnable {
        override fun run() {
            if (!active.get()) return
            val app = application as? CodeGramApp ?: return
            if (!app.jarvisLiveController.isSessionActive()) {
                stopCaptureAndSelf()
                return
            }

            // Enforce optional auto-sleep timeout (0 = disabled).
            val autoOffSec = app.settings.jarvisVisionAutoOffSec
            val nowMs = System.currentTimeMillis()
            if (autoOffSec > 0 && (nowMs - startedAtMs) >= autoOffSec * 1_000L) {
                app.jarvisLiveController.onVisionStateChanged(
                    JarvisVisionState.OFF,
                    tempC = readBatteryTempC(),
                    note = "Eyes auto-closed after ${autoOffSec}s"
                )
                stopCaptureAndSelf()
                return
            }

            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            val interactive = pm?.isInteractive ?: true
            val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { pm?.currentThermalStatus ?: 0 }.getOrDefault(0)
            } else 0
            val tempC = readBatteryTempC()

            val decision = JarvisThermalPolicy.evaluate(
                batteryTempC = tempC,
                thermalStatus = thermalStatus,
                screenInteractive = interactive,
                unchangedStreak = unchangedStreak
            )

            app.jarvisLiveController.onVisionStateChanged(
                state = decision.visionState,
                tempC = tempC,
                framesSent = framesSent,
                framesSkipped = framesSkipped,
                note = if (decision.shouldPauseCapture) decision.reason else ""
            )

            if (decision.shouldPauseCapture) {
                if (decision.visionState == JarvisVisionState.THERMAL_PAUSED) {
                    app.jarvisLiveController.enqueueProactiveAlert(
                        com.codegram.android.runtime.JarvisAlertPriority.STEP,
                        "Phone warm ho raha hai, main aankhein band kar raha hoon."
                    )
                }
                stopCaptureAndSelf()
                return
            }

            val sentThisTick = captureAndEmitLatestFrame(app)
            if (oneShotMode.get() && sentThisTick) {
                oneShotMode.set(false)
                app.jarvisLiveController.onVisionStateChanged(
                    state = JarvisVisionState.OFF,
                    tempC = tempC,
                    framesSent = framesSent,
                    framesSkipped = framesSkipped,
                    note = "Single screen look complete"
                )
                stopCaptureAndSelf()
                return
            }

            captureHandler?.postDelayed(this, decision.nextIntervalMs)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        runCatching {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenReceiver, filter)
            }
            screenReceiverRegistered = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? CodeGramApp
        when (intent?.action) {
            ACTION_STOP -> {
                app?.jarvisLiveController?.onVisionStateChanged(JarvisVisionState.OFF, note = "Eyes closed")
                stopCaptureAndSelf()
                return START_NOT_STICKY
            }
            ACTION_FORCE_FRAME -> {
                forceNextFrame.set(true)
                captureHandler?.let {
                    it.removeCallbacks(captureTick)
                    it.post(captureTick)
                }
                return START_NOT_STICKY
            }
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            ?: Activity.RESULT_CANCELED
        val dataIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        val singleShot = intent?.getBooleanExtra(EXTRA_ONE_SHOT, false) == true

        if (resultCode != Activity.RESULT_OK || dataIntent == null) {
            app?.jarvisLiveController?.onVisionStateChanged(JarvisVisionState.OFF, note = "Screen capture cancelled")
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification(this, singleShot)
        try {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        } catch (t: Throwable) {
            app?.jarvisLiveController?.onVisionStateChanged(
                JarvisVisionState.OFF,
                note = "Vision FGS start failed: ${t.message?.take(80) ?: t::class.java.simpleName}"
            )
            stopSelf()
            return START_NOT_STICKY
        }

        startProjectionPipeline(resultCode, dataIntent, singleShot)
        return START_NOT_STICKY
    }

    private fun startProjectionPipeline(resultCode: Int, dataIntent: Intent, singleShot: Boolean) {
        stopProjectionResources()
        val app = application as? CodeGramApp ?: return
        val thread = HandlerThread("JarvisVisionCapture").apply { start() }
        val handler = Handler(thread.looper)
        captureThread = thread
        captureHandler = handler

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        val projection = runCatching { mpm?.getMediaProjection(resultCode, dataIntent) }.getOrNull()
        if (projection == null) {
            app.jarvisLiveController.onVisionStateChanged(JarvisVisionState.OFF, note = "Screen capture unavailable")
            stopCaptureAndSelf()
            return
        }
        mediaProjection = projection
        // Android 14+ strictly requires registering callback BEFORE createVirtualDisplay().
        projection.registerCallback(projectionCallback, handler)

        val (capW, capH, dpi) = computeCaptureDimensions()
        val reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        val display = runCatching {
            projection.createVirtualDisplay(
                "JarvisEyesDisplay",
                capW,
                capH,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )
        }.getOrNull()

        if (display == null) {
            app.jarvisLiveController.onVisionStateChanged(JarvisVisionState.OFF, note = "Failed to open display mirror")
            stopCaptureAndSelf()
            return
        }

        virtualDisplay = display
        startedAtMs = System.currentTimeMillis()
        lastFrameHash = null
        lastEmitMs = 0L
        unchangedStreak = 0
        framesSent = 0L
        framesSkipped = 0L
        oneShotMode.set(singleShot)
        forceNextFrame.set(true)
        active.set(true)
        isRunning = true
        app.jarvisLiveController.screenVisionEngine.onProjectionStarted()

        app.jarvisLiveController.onVisionStateChanged(
            state = JarvisVisionState.WATCHING,
            tempC = readBatteryTempC(),
            framesSent = 0L,
            framesSkipped = 0L,
            note = if (singleShot) "Taking one quick look" else "Eyes open (cool mode)"
        )
        // Brief settle delay so VirtualDisplay delivers the first real frame cleanly.
        handler.postDelayed(captureTick, 350L)
    }

    private fun captureAndEmitLatestFrame(app: CodeGramApp): Boolean {
        val reader = imageReader ?: return false
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: run {
            if (framesSent == 0L) {
                app.jarvisLiveController.logVisionDebug("Waiting for first VirtualDisplay frame...")
            }
            return false
        }
        var workBitmap: Bitmap? = null
        var rawBitmap: Bitmap? = null
        return try {
            val plane = image.planes.firstOrNull() ?: return false
            val buffer = plane.buffer ?: return false
            buffer.rewind()
            val w = image.width
            val h = image.height
            val pixelStride = plane.pixelStride.coerceAtLeast(1)
            val rowStride = plane.rowStride
            val rowPadding = (rowStride - pixelStride * w).coerceAtLeast(0)

            workBitmap = if (rowPadding == 0) {
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                    it.copyPixelsFromBuffer(buffer)
                }
            } else {
                // Safe row-by-row copy: avoids "Buffer not large enough for pixels" on real
                // Android devices where the final row omits trailing stride padding bytes.
                val rowBytes = w * pixelStride
                val fullRow = ByteArray(rowStride)
                val packed = ByteArray(rowBytes * h)
                for (row in 0 until h) {
                    val remaining = buffer.remaining()
                    val toRead = minOf(rowStride, remaining)
                    if (toRead <= 0) break
                    buffer.get(fullRow, 0, toRead)
                    val copyLen = minOf(rowBytes, toRead)
                    System.arraycopy(fullRow, 0, packed, row * rowBytes, copyLen)
                }
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                    it.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(packed))
                }
            }

            // Fast 8x8 sampled luminance hash (zero full-bitmap scan!).
            val stepX = (workBitmap.width / 8).coerceAtLeast(1)
            val stepY = (workBitmap.height / 8).coerceAtLeast(1)
            var idx = 0
            for (gy in 0 until 8) {
                val py = (gy * stepY + stepY / 2).coerceAtMost(workBitmap.height - 1)
                for (gx in 0 until 8) {
                    val px = (gx * stepX + stepX / 2).coerceAtMost(workBitmap.width - 1)
                    val color = workBitmap.getPixel(px, py)
                    val r = (color shr 16) and 0xFF
                    val g = (color shr 8) and 0xFF
                    val b = color and 0xFF
                    sampleGrid[idx++] = (r * 3 + g * 6 + b) / 10
                }
            }
            val sig = ScreenVisionEngine.computePixelHash(sampleGrid)
            val force = forceNextFrame.getAndSet(false)
            val nowMs = System.currentTimeMillis()
            if (!force && !ScreenVisionEngine.shouldEmitFrame(lastEmitMs, nowMs)) {
                return false
            }
            if (!ScreenVisionEngine.hasFrameChanged(lastFrameHash, sig, force = force)) {
                unchangedStreak++
                framesSkipped++
                app.jarvisLiveController.screenVisionEngine.onFrameSkipped()
                return false
            }

            lastFrameHash = sig
            lastEmitMs = nowMs
            unchangedStreak = 0
            jpegBuffer.reset()
            val compressed = workBitmap.compress(Bitmap.CompressFormat.JPEG, ScreenVisionEngine.JPEG_QUALITY, jpegBuffer)
            if (!compressed || jpegBuffer.size() == 0) return false
            val kb = jpegBuffer.size() / 1024
            val b64 = Base64.encodeToString(jpegBuffer.toByteArray(), Base64.NO_WRAP)
            val sent = app.jarvisLiveController.sendVisionFrameBase64(b64)
            if (sent) {
                framesSent++
                app.jarvisLiveController.screenVisionEngine.onFrameSent()
                if (framesSent <= 3L || framesSent % 10L == 0L) {
                    app.jarvisLiveController.logVisionDebug("TX frame #$framesSent (${kb}KB ${w}x$h)")
                }
            } else {
                app.jarvisLiveController.logVisionDebug("TX frame dropped (WebSocket not ready)")
            }
            sent
        } catch (t: Throwable) {
            app.jarvisLiveController.logVisionDebug(
                "Capture error: ${t.message?.take(80) ?: t::class.java.simpleName}"
            )
            false
        } finally {
            runCatching { image.close() }
            if (rawBitmap != null && rawBitmap !== workBitmap) {
                runCatching { rawBitmap.recycle() }
            }
            runCatching { workBitmap?.recycle() }
        }
    }

    private fun computeCaptureDimensions(): Triple<Int, Int, Int> {
        val dm = resources.displayMetrics
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val (rawW, rawH) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width().coerceAtLeast(360) to bounds.height().coerceAtLeast(640)
        } else {
            val out = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm?.defaultDisplay?.getRealMetrics(out)
            (out.widthPixels.takeIf { it > 0 } ?: dm.widthPixels).coerceAtLeast(360) to
                (out.heightPixels.takeIf { it > 0 } ?: dm.heightPixels).coerceAtLeast(640)
        }
        val (targetW, targetH) = ScreenVisionEngine.computeDownscaledSize(
            srcWidth = rawW,
            srcHeight = rawH,
            maxWidth = ScreenVisionEngine.MAX_WIDTH_PX
        )
        val dpi = (dm.densityDpi.takeIf { it > 0 } ?: DisplayMetrics.DENSITY_DEFAULT)
        return Triple(targetW, targetH, dpi)
    }

    private fun readBatteryTempC(): Float {
        return runCatching {
            val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val tenths = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            if (tenths > 0) tenths / 10f else 0f
        }.getOrDefault(0f)
    }

    private fun stopProjectionResources() {
        active.set(false)
        isRunning = false
        captureHandler?.removeCallbacksAndMessages(null)
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        lastFrameHash = null
        unchangedStreak = 0
    }

    private fun stopCaptureAndSelf() {
        stopProjectionResources()
        (application as? CodeGramApp)?.jarvisLiveController?.let { ctrl ->
            ctrl.screenVisionEngine.onStopped()
            if (ctrl.state.value.visionState.isEyesOpen) {
                ctrl.onVisionStateChanged(JarvisVisionState.OFF, note = "Screen share stopped")
            }
        }
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        stopProjectionResources()
        if (screenReceiverRegistered) {
            screenReceiverRegistered = false
            runCatching { unregisterReceiver(screenReceiver) }
        }
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "codegram_jarvis_vision_channel"
        const val NOTIFICATION_ID = 4112
        const val ACTION_START = "com.codegram.android.voice.ACTION_VISION_START"
        const val ACTION_STOP = "com.codegram.android.voice.ACTION_VISION_STOP"
        const val ACTION_FORCE_FRAME = "com.codegram.android.voice.ACTION_VISION_FORCE_FRAME"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_ONE_SHOT = "extra_one_shot"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Jarvis Screen Vision",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active while Jarvis's eyes are open watching your screen"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }

        private fun buildNotification(context: Context, singleShot: Boolean): Notification {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_JARVIS, true)
            }
            val openPending = PendingIntent.getActivity(
                context,
                4113,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val stopIntent = Intent(context, JarvisVisionService::class.java).apply {
                action = ACTION_STOP
            }
            val stopPending = PendingIntent.getService(
                context,
                4114,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_jarvis_wave)
                .setContentTitle("Jarvis Eyes Open")
                .setContentText(if (singleShot) "Checking current screen..." else "Watching screen safely (cool mode)")
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setContentIntent(openPending)
                .addAction(R.drawable.ic_eye_off, "Stop Screen Share", stopPending)
                .build()
        }

        fun start(context: Context, resultCode: Int, data: Intent, oneShot: Boolean = false) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, JarvisVisionService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
                putExtra(EXTRA_ONE_SHOT, oneShot)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            }
        }

        fun requestForceFrame(context: Context) {
            if (!isRunning) return
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, JarvisVisionService::class.java).apply {
                action = ACTION_FORCE_FRAME
            }
            runCatching { appCtx.startService(intent) }
        }

        fun stop(context: Context) {
            if (!isRunning) return
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, JarvisVisionService::class.java))
            }
            isRunning = false
        }
    }
}
