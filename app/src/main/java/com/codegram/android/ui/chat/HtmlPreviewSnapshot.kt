package com.codegram.android.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.util.LruCache
import android.view.View
import android.webkit.WebView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.data.CanvasArtifact
import com.codegram.android.data.HtmlPreviewLogic
import com.codegram.android.ui.theme.CodeGramThemeTokens
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Process-scoped LRU cache of cached HTML preview thumbnail bitmaps (never live WebViews).
 */
object HtmlPreviewSnapshotCache {
    private val memory = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    internal val renderMutex = Mutex()

    fun get(key: String): Bitmap? {
        if (key.isBlank()) return null
        val bmp = memory.get(key) ?: return null
        return if (bmp.isRecycled) {
            memory.remove(key)
            null
        } else {
            bmp
        }
    }

    fun put(key: String, bitmap: Bitmap) {
        if (key.isNotBlank() && !bitmap.isRecycled) {
            memory.put(key, bitmap)
        }
    }

    fun clear() {
        memory.evictAll()
    }
}

/**
 * Generates one disk-cached PNG snapshot of a local HTML deliverable through the same
 * hardened [HtmlPreviewSandbox] used by the Canvas viewer, then destroys the transient
 * offscreen WebView immediately. Rendering is serialized so a chat list with multiple HTML
 * cards never keeps or creates many live WebViews at once.
 */
object HtmlPreviewSnapshotRenderer {
    suspend fun loadOrRender(context: Context, artifact: CanvasArtifact): Bitmap? {
        val hostFile = File(artifact.hostPath)
        if (!hostFile.isFile || hostFile.length() <= 0L) return null
        val key = HtmlPreviewLogic.snapshotCacheKey(
            hostFile.absolutePath,
            hostFile.lastModified(),
            hostFile.length()
        )
        HtmlPreviewSnapshotCache.get(key)?.let { return it }
        val cacheFile = HtmlPreviewLogic.snapshotCacheFile(
            context.cacheDir,
            hostFile.absolutePath,
            hostFile.lastModified(),
            hostFile.length()
        )
        decodeDisk(cacheFile)?.let { bmp ->
            HtmlPreviewSnapshotCache.put(key, bmp)
            return bmp
        }
        HtmlPreviewSnapshotCache.renderMutex.lock()
        try {
            HtmlPreviewSnapshotCache.get(key)?.let { return it }
            decodeDisk(cacheFile)?.let { bmp ->
                HtmlPreviewSnapshotCache.put(key, bmp)
                return bmp
            }
            val rendered = renderSnapshotOnMain(context.applicationContext, hostFile) ?: return null
            HtmlPreviewSnapshotCache.put(key, rendered)
            withContext(Dispatchers.IO) {
                runCatching {
                    cacheFile.parentFile?.mkdirs()
                    FileOutputStream(cacheFile).use { out ->
                        rendered.compress(Bitmap.CompressFormat.PNG, 92, out)
                    }
                }
            }
            return rendered
        } finally {
            HtmlPreviewSnapshotCache.renderMutex.unlock()
        }
    }

    private suspend fun decodeDisk(cacheFile: File): Bitmap? = withContext(Dispatchers.IO) {
        if (!cacheFile.isFile || cacheFile.length() <= 0L) return@withContext null
        runCatching { BitmapFactory.decodeFile(cacheFile.absolutePath) }.getOrNull()
    }

    private suspend fun renderSnapshotOnMain(context: Context, hostFile: File): Bitmap? =
        withContext(Dispatchers.Main) {
            val rootDir = hostFile.parentFile ?: return@withContext null
            var webView: WebView? = null
            try {
                val finished = CompletableDeferred<Unit>()
                val density = context.resources.displayMetrics.density.coerceIn(1f, 3f)
                val layoutWidth = (HtmlPreviewLogic.SNAPSHOT_CSS_WIDTH_DP * density).toInt().coerceIn(480, 1440)
                val layoutHeight = (HtmlPreviewLogic.SNAPSHOT_CSS_HEIGHT_DP * density).toInt().coerceIn(300, 900)
                val view = WebView(context).apply {
                    HtmlPreviewSandbox.configureSandboxWebView(this, allowZoom = false)
                    webViewClient = HtmlPreviewSandbox.buildWebViewClient(
                        rootDir = rootDir,
                        onPageFinished = {
                            if (!finished.isCompleted) finished.complete(Unit)
                        }
                    )
                    measure(
                        View.MeasureSpec.makeMeasureSpec(layoutWidth, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(layoutHeight, View.MeasureSpec.EXACTLY)
                    )
                    layout(0, 0, layoutWidth, layoutHeight)
                    loadUrl(
                        HtmlPreviewLogic.previewUrl(
                            hostFile.absolutePath,
                            hostFile.lastModified() xor hostFile.length()
                        )
                    )
                }
                webView = view
                withTimeoutOrNull(5_000L) { finished.await() }
                delay(180L)
                val raw = Bitmap.createBitmap(layoutWidth, layoutHeight, Bitmap.Config.ARGB_8888)
                val canvas = AndroidCanvas(raw)
                canvas.drawColor(AndroidColor.WHITE)
                view.draw(canvas)
                if (layoutWidth == HtmlPreviewLogic.SNAPSHOT_WIDTH_PX &&
                    layoutHeight == HtmlPreviewLogic.SNAPSHOT_HEIGHT_PX
                ) {
                    raw
                } else {
                    val scaled = Bitmap.createScaledBitmap(
                        raw,
                        HtmlPreviewLogic.SNAPSHOT_WIDTH_PX,
                        HtmlPreviewLogic.SNAPSHOT_HEIGHT_PX,
                        true
                    )
                    if (scaled !== raw) raw.recycle()
                    scaled
                }
            } catch (_: Throwable) {
                null
            } finally {
                runCatching {
                    webView?.stopLoading()
                    webView?.destroy()
                }
            }
        }
}

/**
 * Chat list miniature preview thumbnail: renders a cached snapshot bitmap only.
 * No WebView is ever composed or kept alive inside the chat list.
 */
@Composable
fun HtmlPreviewThumbnail(
    artifact: CanvasArtifact,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val context = LocalContext.current
    val hostFile = remember(artifact.hostPath) { File(artifact.hostPath) }
    val cacheKey = remember(artifact.hostPath, artifact.updatedAt, artifact.sizeBytes) {
        if (hostFile.isFile && hostFile.length() > 0L) {
            HtmlPreviewLogic.snapshotCacheKey(
                hostFile.absolutePath,
                hostFile.lastModified(),
                hostFile.length()
            )
        } else {
            ""
        }
    }
    var bitmap by remember(cacheKey) {
        mutableStateOf<Bitmap?>(
            if (cacheKey.isNotBlank()) HtmlPreviewSnapshotCache.get(cacheKey) else null
        )
    }
    var failed by remember(cacheKey) { mutableStateOf(false) }

    LaunchedEffect(cacheKey, artifact.hostPath) {
        if (bitmap != null) return@LaunchedEffect
        val loaded = HtmlPreviewSnapshotRenderer.loadOrRender(context.applicationContext, artifact)
        if (loaded != null) {
            bitmap = loaded
            failed = false
        } else {
            failed = true
        }
    }

    val bg = if (c.isDark) Color(0xFF0A1020) else Color(0xFFF1F5F9)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        when {
            bmp != null -> {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Preview of ${artifact.title}",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            failed -> {
                Column(
                    modifier = Modifier.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Preview unavailable",
                        color = c.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            else -> {
                Text(
                    text = "Rendering preview\u2026",
                    color = c.textMuted,
                    fontSize = 12.sp
                )
            }
        }
    }
}
