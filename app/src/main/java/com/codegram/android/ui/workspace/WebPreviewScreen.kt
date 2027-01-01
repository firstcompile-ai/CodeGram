package com.codegram.android.ui.workspace

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.codegram.android.R
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.WorkspaceTab
import com.codegram.android.ui.components.WorkspaceTabBar
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.workspace.WebPreviewAssetResolver
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream

data class PreviewConsoleEntry(
    val level: String,
    val message: String,
    val line: Int
)

/**
 * Thread-safe mutable target read by WebView's background `shouldInterceptRequest` thread.
 */
private class PreviewInterceptTarget {
    @Volatile
    var projectRootDir: File? = null
    @Volatile
    var entryFileName: String = "index.html"
}

/**
 * In-app Live Web/HTML Preview backed by a zero-port synthetic HTTPS origin
 * (`https://preview.codegram.local/`) via `WebViewClient.shouldInterceptRequest`.
 *
 * Translates PRoot guest paths (`/root/workspace/...`, `/workspace/...`, `/root/...`)
 * to host filesystem files so Vite/React ES modules (`<script type="module">`) and
 * root-relative `/assets/...` paths load cleanly without `file://` CORS errors.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebPreviewScreen(
    candidates: List<String>,
    selectedGuestPath: String?,
    resolveHostFile: (String) -> File?,
    readFallbackHtml: (String) -> String,
    terminalTabCount: Int,
    showSectionTabs: Boolean = false,
    onSelectWorkspaceTab: (WorkspaceTab) -> Unit,
    onSelectFile: (String) -> Unit,
    onRefreshCandidates: () -> Unit,
    onAskAgentToFix: (String, String) -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var isDesktopViewport by remember { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var showFileMenu by remember { mutableStateOf(false) }
    var showConsole by remember { mutableStateOf(false) }
    val consoleEntries = remember { mutableStateListOf<PreviewConsoleEntry>() }
    val interceptTarget = remember { PreviewInterceptTarget() }
    val activeGuestPath = selectedGuestPath ?: candidates.firstOrNull()
    val errorCount = consoleEntries.count { it.level == "ERROR" }

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.canvasTop.copy(alpha = 0.72f))
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 21.dp, tint = c.textPrimary)
                }
                Text(
                    text = "Preview",
                    color = c.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.chip,
                    border = BorderStroke(1.dp, if (isDesktopViewport) c.accent.copy(alpha = 0.6f) else c.border),
                    modifier = Modifier
                        .clickable { isDesktopViewport = !isDesktopViewport; reloadNonce++ }
                        .padding(horizontal = 2.dp)
                ) {
                    Text(
                        text = if (isDesktopViewport) "Desktop" else "Mobile",
                        color = if (isDesktopViewport) c.accent else c.textPrimary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                IconButton(
                    onClick = {
                        consoleEntries.clear()
                        onRefreshCandidates()
                        reloadNonce++
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_refresh, "Reload preview", size = 18.dp, tint = c.textPrimary)
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = showSectionTabs,
                enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
                exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically()
            ) {
                WorkspaceTabBar(
                    activeTab = WorkspaceTab.PREVIEW,
                    terminalTabCount = terminalTabCount,
                    onSelectTab = onSelectWorkspaceTab
                )
            }

            // File selector bar
            if (activeGuestPath != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showFileMenu = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_globe, null, size = 14.dp, tint = c.accent)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = activeGuestPath,
                                    color = c.textPrimary,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                CodeGramSvgIcon(R.drawable.ic_chevron_down, null, size = 12.dp, tint = c.textMuted)
                            }
                        }
                        DropdownMenu(
                            expanded = showFileMenu,
                            onDismissRequest = { showFileMenu = false },
                            containerColor = if (c.isDark) Color(0xFF161A24) else c.card
                        ) {
                            candidates.forEach { path ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = path,
                                            color = if (path == activeGuestPath) c.accent else c.textPrimary,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp
                                        )
                                    },
                                    onClick = {
                                        showFileMenu = false
                                        consoleEntries.clear()
                                        onSelectFile(path)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (activeGuestPath == null) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        CodeGramSvgIcon(R.drawable.ic_globe, null, size = 38.dp, tint = c.textMuted)
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("No HTML file found", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Create an index.html in your active project or open an HTML file from Files.",
                            color = c.textMuted,
                            fontSize = 12.5.sp
                        )
                    }
                }
            } else {
                val normalizedGuest = remember(activeGuestPath) {
                    WebPreviewAssetResolver.normalizeGuestPath(activeGuestPath)
                }
                val hostFile = remember(normalizedGuest, reloadNonce) {
                    normalizedGuest?.let { resolveHostFile(it) }
                }
                val fileReady = hostFile != null && hostFile.isFile
                val projectRoot = if (fileReady) hostFile!!.parentFile else null
                val entryName = if (fileReady) hostFile!!.name else "index.html"
                interceptTarget.projectRootDir = projectRoot
                interceptTarget.entryFileName = entryName
                val entryUrl = remember(entryName) { WebPreviewAssetResolver.buildEntryUrl(entryName) }
                val loadKey = "$activeGuestPath|$reloadNonce|$isDesktopViewport"

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(if (c.isDark) Color(0xFF0A0D14) else Color(0xFFE5E7EB)),
                    contentAlignment = Alignment.Center
                ) {
                    if (!fileReady) {
                        // Honest missing-file error card instead of a silent blank white screen.
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (c.isDark) Color(0xFF111520) else c.card,
                            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.45f)),
                            modifier = Modifier
                                .padding(horizontal = 24.dp)
                                .fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "Preview file not found",
                                    color = c.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Guest: $activeGuestPath\nResolved: ${hostFile?.absolutePath ?: "Unable to resolve path inside PRoot rootfs"}",
                                    color = c.textMuted,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = c.chip,
                                        border = BorderStroke(1.dp, c.border),
                                        modifier = Modifier.clickable {
                                            consoleEntries.clear()
                                            onRefreshCandidates()
                                            reloadNonce++
                                        }
                                    ) {
                                        Text(
                                            text = "Retry",
                                            color = c.textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = c.accent.copy(alpha = 0.16f),
                                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.55f)),
                                        modifier = Modifier.clickable {
                                            val resolvedLabel = hostFile?.absolutePath ?: "unresolved"
                                            onAskAgentToFix(
                                                activeGuestPath,
                                                "Preview file missing on disk (guest=$activeGuestPath, resolved=$resolvedLabel)"
                                            )
                                        }
                                    ) {
                                        Text(
                                            text = "Ask Agent",
                                            color = c.accent,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.loadsImagesAutomatically = true
                                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    settings.builtInZoomControls = true
                                    settings.displayZoomControls = false
                                    isVerticalScrollBarEnabled = true
                                    overScrollMode = WebView.OVER_SCROLL_IF_CONTENT_SCROLLS
                                    setOnTouchListener { v, event ->
                                        when (event.actionMasked) {
                                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                                                v.parent?.requestDisallowInterceptTouchEvent(true)
                                            }
                                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                                v.parent?.requestDisallowInterceptTouchEvent(false)
                                            }
                                        }
                                        false
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldInterceptRequest(
                                            view: WebView?,
                                            request: WebResourceRequest?
                                        ): WebResourceResponse? {
                                            val reqUrl = request?.url?.toString() ?: return null
                                            val root = interceptTarget.projectRootDir ?: return null
                                            val lookup = WebPreviewAssetResolver.resolveInterceptedRequest(
                                                projectRootDir = root,
                                                entryFileName = interceptTarget.entryFileName,
                                                rawRequestUrl = reqUrl
                                            )
                                            return when (lookup) {
                                                WebPreviewAssetResolver.AssetLookupResult.IgnoreExternal -> null
                                                is WebPreviewAssetResolver.AssetLookupResult.NotFound -> {
                                                    if (lookup.requestPath.equals("/favicon.ico", ignoreCase = true)) {
                                                        WebResourceResponse(
                                                            "image/x-icon",
                                                            null,
                                                            204,
                                                            "No Content",
                                                            WebPreviewAssetResolver.responseHeaders(),
                                                            ByteArrayInputStream(ByteArray(0))
                                                        )
                                                    } else {
                                                        WebResourceResponse(
                                                            "text/plain",
                                                            "UTF-8",
                                                            404,
                                                            "Not Found",
                                                            WebPreviewAssetResolver.responseHeaders(),
                                                            ByteArrayInputStream(
                                                                "Not found: ${lookup.requestPath}".toByteArray(Charsets.UTF_8)
                                                            )
                                                        )
                                                    }
                                                }
                                                is WebPreviewAssetResolver.AssetLookupResult.Found -> {
                                                    runCatching {
                                                        WebResourceResponse(
                                                            lookup.mimeType,
                                                            lookup.charset,
                                                            200,
                                                            "OK",
                                                            WebPreviewAssetResolver.responseHeaders(),
                                                            FileInputStream(lookup.file)
                                                        )
                                                    }.getOrElse {
                                                        WebResourceResponse(
                                                            "text/plain",
                                                            "UTF-8",
                                                            500,
                                                            "Internal Error",
                                                            WebPreviewAssetResolver.responseHeaders(),
                                                            ByteArrayInputStream(ByteArray(0))
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?
                                        ): Boolean {
                                            val target = request?.url?.toString() ?: return false
                                            // Keep synthetic origin SPA navigations inside WebView.
                                            if (WebPreviewAssetResolver.isSyntheticPreviewUrl(target)) {
                                                return false
                                            }
                                            return false
                                        }
                                    }
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onConsoleMessage(msg: ConsoleMessage?): Boolean {
                                            if (msg != null) {
                                                consoleEntries.add(
                                                    PreviewConsoleEntry(
                                                        level = msg.messageLevel().name,
                                                        message = msg.message().orEmpty(),
                                                        line = msg.lineNumber()
                                                    )
                                                )
                                                if (consoleEntries.size > 100) consoleEntries.removeAt(0)
                                            }
                                            return true
                                        }
                                    }
                                }
                            },
                            update = { webView ->
                                webView.settings.useWideViewPort = isDesktopViewport
                                webView.settings.loadWithOverviewMode = isDesktopViewport
                                webView.settings.userAgentString = if (isDesktopViewport) {
                                    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36"
                                } else null
                                if (webView.tag != loadKey) {
                                    webView.tag = loadKey
                                    consoleEntries.clear()
                                    webView.clearCache(true)
                                    webView.loadUrl(entryUrl)
                                }
                            },
                            onRelease = { webView ->
                                runCatching {
                                    webView.stopLoading()
                                    (webView.parent as? android.view.ViewGroup)?.removeView(webView)
                                    webView.destroy()
                                }
                            }
                        )
                    }
                }

                // Console Error Bar
                Surface(
                    color = if (c.isDark) Color(0xFF0E121B) else c.card,
                    border = BorderStroke(1.dp, if (errorCount > 0) Color(0xFFEF4444).copy(alpha = 0.6f) else c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showConsole = !showConsole }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Console (${consoleEntries.size})",
                                color = if (errorCount > 0) Color(0xFFFCA5A5) else c.textPrimary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            if (errorCount > 0) {
                                Text(
                                    text = "$errorCount error${if (errorCount == 1) "" else "s"}",
                                    color = Color(0xFFEF4444),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Ask Agent",
                                    color = c.accent,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable {
                                        val errLog = consoleEntries
                                            .filter { it.level == "ERROR" }
                                            .joinToString("\n") { "Line ${it.line}: ${it.message}" }
                                        onAskAgentToFix(activeGuestPath, errLog)
                                    }
                                )
                            }
                            Text(
                                text = "Clear",
                                color = c.textMuted,
                                fontSize = 11.5.sp,
                                modifier = Modifier.clickable { consoleEntries.clear() }
                            )
                        }
                        if (showConsole && consoleEntries.isNotEmpty()) {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp)
                                    .background(if (c.isDark) Color(0xFF05070B) else Color(0xFFF8FAFC))
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                items(consoleEntries) { item ->
                                    val col = when (item.level) {
                                        "ERROR" -> Color(0xFFFCA5A5)
                                        "WARNING" -> Color(0xFFFCD34D)
                                        else -> c.textMuted
                                    }
                                    Text(
                                        text = "[${item.level} L${item.line}] ${item.message}",
                                        color = col,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
