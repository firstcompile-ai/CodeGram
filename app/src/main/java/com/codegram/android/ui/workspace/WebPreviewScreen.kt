package com.codegram.android.ui.workspace

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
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
import java.io.File

data class PreviewConsoleEntry(
    val level: String,
    val message: String,
    val line: Int
)

/**
 * In-app Live Web/HTML Preview backed by Android WebView directly from disk
 * (zero localhost HTTP server ports). Includes JS enabled, console error bar,
 * Mobile/Desktop viewport toggle, file switcher, and Reload.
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
                val hostFile = remember(activeGuestPath) { resolveHostFile(activeGuestPath) }
                val loadKey = "$activeGuestPath|$reloadNonce|$isDesktopViewport"

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(if (c.isDark) Color(0xFF0A0D14) else Color(0xFFE5E7EB)),
                    contentAlignment = Alignment.TopCenter
                ) {
                    AndroidView(
                        modifier = if (isDesktopViewport) Modifier.fillMaxSize() else Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = true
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
                                webViewClient = WebViewClient()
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
                                if (hostFile != null && hostFile.isFile) {
                                    webView.loadUrl("file://${hostFile.absolutePath}")
                                } else {
                                    val html = readFallbackHtml(activeGuestPath)
                                    webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                                }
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
