package com.codegram.android.voice

import android.app.Activity
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Base64
import android.view.PixelCopy
import com.codegram.android.runtime.ScreenVisionEngine
import java.io.ByteArrayOutputStream

/**
 * In-app direct window capture fallback using Android's official `PixelCopy` API (API 26+).
 *
 * Used strictly when the user is INSIDE CodeGram (Preview/Terminal/Editor/Chat) and hasn't
 * granted system-wide `MediaProjection` yet — lets Jarvis immediately see the active CodeGram
 * screen on a spoken visual question without any fake/manual screenshot workaround.
 */
object JarvisPixelCopyHelper {
    fun captureActivityWindowJpegBase64(
        activity: Activity,
        onResult: (String?) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            onResult(null)
            return
        }
        val window = activity.window
        val decor = window?.decorView
        if (window == null || decor == null || decor.width <= 0 || decor.height <= 0) {
            onResult(null)
            return
        }
        val (targetW, targetH) = ScreenVisionEngine.computeDownscaledSize(
            srcWidth = decor.width,
            srcHeight = decor.height,
            maxWidth = ScreenVisionEngine.MAX_WIDTH_PX
        )
        val bitmap = runCatching {
            Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: run {
            onResult(null)
            return
        }

        val thread = HandlerThread("JarvisPixelCopy").apply { start() }
        val handler = Handler(thread.looper)
        try {
            PixelCopy.request(window, bitmap, { copyResult ->
                var encoded: String? = null
                try {
                    if (copyResult == PixelCopy.SUCCESS) {
                        val out = ByteArrayOutputStream(32 * 1024)
                        if (bitmap.compress(Bitmap.CompressFormat.JPEG, ScreenVisionEngine.JPEG_QUALITY, out) && out.size() > 0) {
                            encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                        }
                    }
                } catch (_: Throwable) {
                    encoded = null
                } finally {
                    runCatching { bitmap.recycle() }
                    runCatching { thread.quitSafely() }
                    onResult(encoded)
                }
            }, handler)
        } catch (_: Throwable) {
            runCatching { bitmap.recycle() }
            runCatching { thread.quitSafely() }
            onResult(null)
        }
    }
}
