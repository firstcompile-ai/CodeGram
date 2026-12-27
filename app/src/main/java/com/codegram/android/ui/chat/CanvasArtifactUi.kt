package com.codegram.android.ui.chat

import android.app.Activity
import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.view.MotionEvent
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.codegram.android.R
import com.codegram.android.data.CanvasArtifact
import com.codegram.android.data.CanvasArtifactLogic
import com.codegram.android.data.CanvasArtifactType
import com.codegram.android.data.CanvasTab
import com.codegram.android.data.DeliverableCardState
import com.codegram.android.data.DeliverableCardTransitionLogic
import com.codegram.android.data.HtmlPreviewLogic
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * In-Progress Gemini-style Deliverable CardView shown immediately while agy creates a document.
 * Transitions in-place into [CanvasArtifactCardView] once the real file finishes on disk.
 */
@Composable
fun CanvasCreatingCardView(
    state: DeliverableCardState.CreatingDocument,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val infinite = rememberInfiniteTransition(label = "docCreatingShimmer")
    val shift by infinite.animateFloat(
        initialValue = -220f,
        targetValue = 760f,
        animationSpec = infiniteRepeatable(tween(1550, easing = LinearEasing), RepeatMode.Restart),
        label = "docCreatingShift"
    )
    val cardBg = if (c.isDark) Color(0xFF101521) else c.card
    val cardBorder = if (c.isDark) c.accent.copy(alpha = 0.42f) else c.accent.copy(alpha = 0.35f)
    val shimmerBrush = Brush.linearGradient(
        colors = listOf(
            Color.Transparent,
            c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f),
            Color.Transparent
        ),
        start = Offset(shift, 0f),
        end = Offset(shift + 220f, 110f)
    )

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.fillMaxWidth().background(shimmerBrush)) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = state.badgeText,
                        color = c.accent,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = state.title,
                        color = c.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = state.statusText,
                        color = c.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * 1:1 Gemini-style compact In-Chat Artifact CardView for real deliverables
 * (`.html`, `.pdf`, `.md`, `.txt`, and real image files) with disk-derived type badge.
 */
@Composable
fun CanvasArtifactCardView(
    artifact: CanvasArtifact,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    subtitleOverride: String? = null
) {
    val c = CodeGramThemeTokens.colors
    val iconRes = when (artifact.type) {
        CanvasArtifactType.HTML -> R.drawable.ic_browser_code
        CanvasArtifactType.PDF -> R.drawable.ic_file_code
        CanvasArtifactType.MARKDOWN -> R.drawable.ic_file_code
        CanvasArtifactType.TEXT -> R.drawable.ic_file_code
        CanvasArtifactType.IMAGE -> R.drawable.ic_photo
    }
    val badgeText = CanvasArtifactLogic.badgeFor(artifact)
    val isHtmlPreview = HtmlPreviewLogic.isHtmlArtifact(artifact)
    val actionLabel = HtmlPreviewLogic.cardActionLabel(artifact)
    val cardBg = if (c.isDark) Color(0xFF0E1526) else c.card
    val cardBorder = if (c.isDark) Color(0xFF212D4A) else c.borderStrong

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
        modifier = modifier
            .fillMaxWidth()
            .pressScaleAnimation(pressedScale = 0.985f)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (isHtmlPreview) {
                // Miniature sandboxed snapshot thumbnail from disk/memory cache (never a live WebView in the list).
                HtmlPreviewThumbnail(
                    artifact = artifact,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, top = 12.dp)
                        .height(152.dp)
                )
            }
            Row(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.accent.copy(alpha = if (c.isDark) 0.16f else 0.11f)),
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(iconRes, artifact.type.label, size = 18.dp, tint = c.accent)
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = artifact.title,
                        color = c.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f)
                        ) {
                            Text(
                                text = badgeText,
                                color = c.accent,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                        if (!subtitleOverride.isNullOrBlank()) {
                            Text(
                                text = subtitleOverride,
                                color = c.textMuted,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (c.isDark) Color(0xFF1E3A8A) else c.accent,
                    border = if (c.isDark) BorderStroke(1.dp, Color(0xFF60A5FA).copy(alpha = 0.42f)) else null,
                    modifier = Modifier
                        .pressScaleAnimation(pressedScale = 0.95f)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onOpen)
                ) {
                    Text(
                        text = actionLabel,
                        color = Color.White,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

/**
 * 1:1 Gemini-Style Full-Screen Canvas Viewer supporting:
 * - Default edge-to-edge Preview (HTML sandboxed WebView, native PdfRenderer, Markdown, TXT)
 * - Auto-hiding Top App Bar (scroll down hides, scroll up or top tap reveals)
 * - Exact 6-item Overflow Menu: Download, Undo, Redo, Share, View code, Copy code
 * - Full-screen Source Code View overlay with top-left close (X)
 * - Bottom Snackbar for export feedback with working Open action
 * - Floating bottom-center Sapphire Sparkle FAB expanding real Inline AI Edit bar
 */
@Composable
fun CanvasViewerFullScreen(
    artifact: CanvasArtifact,
    sourceText: String,
    isLoading: Boolean,
    isAiEditing: Boolean,
    reloadTick: Int,
    initialTab: CanvasTab = CanvasTab.PREVIEW,
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    exportBannerMessage: String? = null,
    onConsumeExportBanner: () -> Unit = {},
    onOpenExported: (CanvasArtifact) -> Unit = {},
    onReload: () -> Unit,
    onDownload: (CanvasArtifact) -> Unit,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onShare: (CanvasArtifact) -> Unit,
    onCopyCode: (CanvasArtifact, String) -> Unit,
    onSubmitAiEdit: (CanvasArtifact, String) -> Unit,
    onOpenFileLink: (String) -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val showsCodeOptions = CanvasArtifactLogic.canShowCodeTab(artifact.type)
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showSourceOverlay by remember(artifact.id, initialTab) {
        mutableStateOf(initialTab == CanvasTab.CODE && showsCodeOptions)
    }
    val htmlSafeFallback = remember(sourceText) {
        sourceText.ifBlank { "<html><body style='background:#080d18;color:#cbd5e1;font-family:sans-serif;padding:24px;'>Loading\u2026</body></html>" }
    }
    val htmlLoadKey = remember(artifact.id, artifact.hostPath, sourceText, reloadTick) {
        computeStableHtmlLoadKey(artifact.hostPath, htmlSafeFallback, reloadTick)
    }
    var finishedHtmlKeys by remember(artifact.id) { mutableStateOf(emptySet<String>()) }
    val htmlAlreadyFinished = htmlLoadKey in finishedHtmlKeys
    var webPageLoading by remember(artifact.id, htmlLoadKey) {
        mutableStateOf(artifact.type == CanvasArtifactType.HTML && !htmlAlreadyFinished)
    }
    var pdfFirstPageReady by remember(artifact.id, reloadTick) {
        mutableStateOf(false)
    }
    var loadingTimedOut by remember(artifact.id, htmlLoadKey, reloadTick) {
        mutableStateOf(false)
    }
    // Safe fallback timeout so the loading skeleton overlay can NEVER remain stuck forever
    LaunchedEffect(artifact.id, htmlLoadKey, reloadTick, webPageLoading, isLoading) {
        if (!htmlAlreadyFinished && (webPageLoading || isLoading)) {
            delay(2_800L)
            webPageLoading = false
            loadingTimedOut = true
            if (artifact.type == CanvasArtifactType.HTML) {
                finishedHtmlKeys = finishedHtmlKeys + htmlLoadKey
            }
        }
    }
    var pdfPageCount by remember(artifact.id, reloadTick) { mutableIntStateOf(0) }
    var pdfCurrentPage by remember(artifact.id, reloadTick) { mutableIntStateOf(1) }
    var aiEditExpanded by remember { mutableStateOf(false) }
    var aiEditDraft by remember { mutableStateOf("") }
    var chromeVisible by remember(artifact.id) { mutableStateOf(true) }
    var isFullScreen by remember(artifact.id) { mutableStateOf(false) }

    val view = LocalView.current
    BackHandler(enabled = isFullScreen) {
        isFullScreen = false
        chromeVisible = true
    }
    DisposableEffect(isFullScreen, view) {
        val window = generateSequence<Context>(view.context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()?.window
        val controller = if (window != null) WindowCompat.getInsetsController(window, view) else null
        if (controller != null) {
            if (isFullScreen) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (isFullScreen && controller != null) {
                runCatching { controller.show(WindowInsetsCompat.Type.systemBars()) }
            }
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(exportBannerMessage) {
        val msg = exportBannerMessage ?: return@LaunchedEffect
        val res = snackbarHostState.showSnackbar(
            message = msg,
            actionLabel = "Open",
            duration = SnackbarDuration.Short
        )
        onConsumeExportBanner()
        if (res == SnackbarResult.ActionPerformed) {
            onOpenExported(artifact)
        }
    }

    val screenBg = if (c.isDark) Color(0xFF000000) else Color(0xFFF6F8FC)
    val barBg = if (c.isDark) Color(0xFF060B18).copy(alpha = 0.94f) else Color.White.copy(alpha = 0.96f)
    val iconBtnBg = if (c.isDark) Color(0xFF131B2E) else Color(0xFFF1F5F9)
    val iconBtnBorder = if (c.isDark) Color(0xFF263354) else c.border
    val menuBg = if (c.isDark) Color(0xFF121826) else Color.White

    // Scroll tracking for Markdown / TXT preview chrome auto-hide
    val docScrollState = rememberScrollState()
    var lastDocScroll by remember { mutableIntStateOf(0) }
    LaunchedEffect(docScrollState.value) {
        val cur = docScrollState.value
        val delta = cur - lastDocScroll
        if (delta > 16 && !aiEditExpanded) chromeVisible = false
        else if (delta < -12 || cur <= 8) chromeVisible = true
        lastDocScroll = cur
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(screenBg)
    ) {
        // Default Edge-to-Edge Preview Stage
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (c.isDark) Color(0xFF080D18) else Color.White)
        ) {
            when (artifact.type) {
                CanvasArtifactType.HTML -> {
                    CanvasHtmlWebView(
                        html = htmlSafeFallback,
                        artifactHostPath = artifact.hostPath,
                        loadKey = htmlLoadKey,
                        reloadTick = reloadTick,
                        isFullScreen = isFullScreen,
                        onPageStarted = { key ->
                            if (key !in finishedHtmlKeys) {
                                webPageLoading = true
                            }
                        },
                        onPageFinished = { key ->
                            finishedHtmlKeys = finishedHtmlKeys + key
                            webPageLoading = false
                        },
                        onScrollChanged = { scrollY, oldScrollY ->
                            if (!aiEditExpanded && !isFullScreen) {
                                if (scrollY - oldScrollY > 18) chromeVisible = false
                                else if (oldScrollY - scrollY > 14 || scrollY <= 12) chromeVisible = true
                            }
                        }
                    )
                }
                CanvasArtifactType.PDF -> {
                    CanvasPdfRendererView(
                        hostPath = artifact.hostPath,
                        reloadTick = reloadTick,
                        isDark = c.isDark,
                        onPageState = { current, total ->
                            pdfCurrentPage = current
                            pdfPageCount = total
                        },
                        onFirstPageReady = { pdfFirstPageReady = true },
                        onScrollDelta = { scrollingDown ->
                            if (!aiEditExpanded && artifact.type != CanvasArtifactType.PDF) {
                                chromeVisible = !scrollingDown
                            }
                        }
                    )
                }
                CanvasArtifactType.MARKDOWN -> {
                    CanvasZoomableViewport(
                        modifier = Modifier.fillMaxSize()
                    ) { isZoomed ->
                        SelectionContainer {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(docScrollState, enabled = !isZoomed)
                                    .statusBarsPadding()
                                    .padding(start = 18.dp, end = 18.dp, top = 66.dp, bottom = 104.dp)
                            ) {
                                RichMarkdownView(
                                    text = sourceText,
                                    isStreaming = false,
                                    onOpenFile = onOpenFileLink
                                )
                            }
                        }
                    }
                }
                CanvasArtifactType.IMAGE -> {
                    val decoded = remember(artifact.hostPath, reloadTick) {
                        runCatching { BitmapFactory.decodeFile(artifact.hostPath) }.getOrNull()
                    }
                    CanvasZoomableViewport(
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (decoded != null) {
                            Image(
                                bitmap = decoded.asImageBitmap(),
                                contentDescription = artifact.title,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .statusBarsPadding()
                                    .padding(top = 58.dp, bottom = 82.dp)
                            )
                        } else {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Image could not be loaded.",
                                    color = c.textMuted,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
                else -> {
                    CanvasZoomableViewport(
                        modifier = Modifier.fillMaxSize()
                    ) { isZoomed ->
                        SelectionContainer {
                            Text(
                                text = sourceText.ifBlank { "File is empty." },
                                color = c.textPrimary,
                                fontSize = 14.5.sp,
                                lineHeight = 23.sp,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(docScrollState, enabled = !isZoomed)
                                    .statusBarsPadding()
                                    .padding(start = 18.dp, end = 18.dp, top = 66.dp, bottom = 104.dp)
                            )
                        }
                    }
                }
            }

            // Smooth Loading / AI-Edit Shimmer Overlay (never re-shows once HTML hash finishes loading)
            val showShimmer = isAiEditing || (
                !loadingTimedOut && when (artifact.type) {
                    CanvasArtifactType.HTML -> !htmlAlreadyFinished && (isLoading || webPageLoading)
                    CanvasArtifactType.PDF -> isLoading && !pdfFirstPageReady
                    else -> isLoading
                }
            )
            AnimatedVisibility(
                visible = showShimmer,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(240))
            ) {
                CanvasLoadingShimmer(
                    label = if (isAiEditing) "Updating canvas\u2026" else "Loading preview\u2026",
                    isDark = c.isDark
                )
            }
        }

        // Subtle floating exit pill/button when in full-screen mode (plus top tap strip & Back exit)
        if (isFullScreen && !showSourceOverlay) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 14.dp, end = 14.dp)
            ) {
                CanvasCircleIconButton(
                    iconRes = R.drawable.ic_fullscreen_exit,
                    contentDescription = "Exit full screen",
                    bg = barBg.copy(alpha = 0.85f),
                    border = iconBtnBorder,
                    tint = c.textPrimary,
                    onClick = {
                        isFullScreen = false
                        chromeVisible = true
                    }
                )
            }
        }

        // Invisible top tap strip to reveal auto-hidden app bar cleanly
        if (!chromeVisible && !showSourceOverlay && !isFullScreen) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(42.dp)
                    .statusBarsPadding()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { chromeVisible = true }
            )
        }

        // Auto-hiding Top App Bar
        AnimatedVisibility(
            visible = chromeVisible && !showSourceOverlay && !isFullScreen,
            modifier = Modifier.align(Alignment.TopCenter),
            enter = fadeIn(tween(160)) + expandVertically(tween(180)),
            exit = fadeOut(tween(150)) + shrinkVertically(tween(160))
        ) {
            Surface(
                color = barBg,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CanvasCircleIconButton(
                            iconRes = R.drawable.ic_back,
                            contentDescription = "Back",
                            bg = iconBtnBg,
                            border = iconBtnBorder,
                            tint = c.textPrimary,
                            onClick = onBack
                        )

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = artifact.title,
                                color = c.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val sub = when {
                                isAiEditing -> "Updating with agy\u2026"
                                artifact.type == CanvasArtifactType.PDF && pdfPageCount > 0 ->
                                    "Page $pdfCurrentPage of $pdfPageCount"
                                else -> ""
                            }
                            if (sub.isNotBlank()) {
                                Text(
                                    text = sub,
                                    color = if (isAiEditing) c.accent else c.textMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1
                                )
                            }
                        }

                        CanvasCircleIconButton(
                            iconRes = if (isFullScreen) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen,
                            contentDescription = if (isFullScreen) "Exit full screen" else "Full screen",
                            bg = iconBtnBg,
                            border = iconBtnBorder,
                            tint = c.textPrimary,
                            onClick = { isFullScreen = !isFullScreen }
                        )
                        Box {
                            CanvasCircleIconButton(
                                iconRes = R.drawable.ic_more_horiz,
                                contentDescription = "More options",
                                bg = iconBtnBg,
                                border = iconBtnBorder,
                                tint = c.textPrimary,
                                onClick = { showOverflowMenu = true }
                            )
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                                modifier = Modifier.background(menuBg)
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Refresh", color = c.textPrimary, fontSize = 13.5.sp) },
                                    leadingIcon = { CodeGramSvgIcon(R.drawable.ic_refresh, null, size = 16.dp, tint = c.textPrimary) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onReload()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Download", color = c.textPrimary, fontSize = 13.5.sp) },
                                    leadingIcon = { CodeGramSvgIcon(R.drawable.ic_download, null, size = 16.dp, tint = c.textPrimary) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onDownload(artifact)
                                    }
                                )
                                DropdownMenuItem(
                                    enabled = canUndo,
                                    text = {
                                        Text(
                                            "Undo",
                                            color = if (canUndo) c.textPrimary else c.textMuted.copy(alpha = 0.45f),
                                            fontSize = 13.5.sp
                                        )
                                    },
                                    leadingIcon = {
                                        CodeGramSvgIcon(
                                            R.drawable.ic_undo,
                                            null,
                                            size = 16.dp,
                                            tint = if (canUndo) c.textPrimary else c.textMuted.copy(alpha = 0.45f)
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        onUndo()
                                    }
                                )
                                DropdownMenuItem(
                                    enabled = canRedo,
                                    text = {
                                        Text(
                                            "Redo",
                                            color = if (canRedo) c.textPrimary else c.textMuted.copy(alpha = 0.45f),
                                            fontSize = 13.5.sp
                                        )
                                    },
                                    leadingIcon = {
                                        CodeGramSvgIcon(
                                            R.drawable.ic_arrow_right,
                                            null,
                                            size = 16.dp,
                                            tint = if (canRedo) c.textPrimary else c.textMuted.copy(alpha = 0.45f)
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        onRedo()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Share", color = c.textPrimary, fontSize = 13.5.sp) },
                                    leadingIcon = { CodeGramSvgIcon(R.drawable.ic_share, null, size = 16.dp, tint = c.textPrimary) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onShare(artifact)
                                    }
                                )
                                if (showsCodeOptions) {
                                    DropdownMenuItem(
                                        text = { Text("View code", color = c.textPrimary, fontSize = 13.5.sp) },
                                        leadingIcon = { CodeGramSvgIcon(R.drawable.ic_code, null, size = 16.dp, tint = c.textPrimary) },
                                        onClick = {
                                            showOverflowMenu = false
                                            showSourceOverlay = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (artifact.type == CanvasArtifactType.TEXT) "Copy text" else "Copy code",
                                                color = c.textPrimary,
                                                fontSize = 13.5.sp
                                            )
                                        },
                                        leadingIcon = { CodeGramSvgIcon(R.drawable.ic_copy, null, size = 16.dp, tint = c.textPrimary) },
                                        onClick = {
                                            showOverflowMenu = false
                                            onCopyCode(artifact, sourceText)
                                        }
                                    )
                                }
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(if (c.isDark) Color.White.copy(alpha = 0.06f) else Color(0xFF0F172A).copy(alpha = 0.07f))
                    )
                }
            }
        }

        // Bottom-Center Floating Sparkle FAB (tucks smoothly when scrolling down) + Inline AI Edit Bar
        AnimatedVisibility(
            visible = (chromeVisible || aiEditExpanded) && !showSourceOverlay && !isFullScreen,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            enter = fadeIn(tween(180)) + expandVertically(tween(180)),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(140))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AnimatedContent(
                    targetState = aiEditExpanded,
                    transitionSpec = {
                        (fadeIn(tween(180)) + expandVertically()) togetherWith
                            (fadeOut(tween(140)) + shrinkVertically())
                    },
                    label = "canvasAiEditExpand"
                ) { expanded ->
                    if (!expanded) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (c.isDark) Color(0xFF1E3A8A) else c.accent,
                            shadowElevation = 6.dp,
                            border = BorderStroke(1.dp, Color(0xFF93C5FD).copy(alpha = 0.42f)),
                            modifier = Modifier
                                .size(52.dp)
                                .pressScaleAnimation(pressedScale = 0.92f)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable { aiEditExpanded = true }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                CodeGramSvgIcon(
                                    resId = R.drawable.ic_sparkle,
                                    contentDescription = "Ask CodeGram to edit this",
                                    size = 23.dp,
                                    tint = Color.White
                                )
                            }
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(26.dp),
                            color = if (c.isDark) Color(0xFF111829) else Color.White,
                            shadowElevation = 8.dp,
                            border = BorderStroke(1.dp, c.accent.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CodeGramSvgIcon(
                                    resId = R.drawable.ic_sparkle,
                                    contentDescription = null,
                                    size = 18.dp,
                                    tint = c.accent
                                )
                                Box(modifier = Modifier.weight(1f)) {
                                    if (aiEditDraft.isEmpty()) {
                                        Text(
                                            text = "Ask CodeGram to edit this\u2026",
                                            color = c.textMuted,
                                            fontSize = 13.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    BasicTextField(
                                        value = aiEditDraft,
                                        onValueChange = { aiEditDraft = it },
                                        singleLine = true,
                                        textStyle = TextStyle(color = c.textPrimary, fontSize = 13.5.sp),
                                        cursorBrush = SolidColor(c.accent),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .clickable { aiEditExpanded = false },
                                    contentAlignment = Alignment.Center
                                ) {
                                    CodeGramSvgIcon(R.drawable.ic_close, "Close", size = 16.dp, tint = c.textMuted)
                                }
                                val canSend = aiEditDraft.isNotBlank() && !isAiEditing
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(if (canSend) c.accent else c.chip)
                                        .clickable(enabled = canSend) {
                                            val instruction = aiEditDraft.trim()
                                            aiEditDraft = ""
                                            aiEditExpanded = false
                                            onSubmitAiEdit(artifact, instruction)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    CodeGramSvgIcon(
                                        resId = R.drawable.ic_send_up,
                                        contentDescription = "Send edit",
                                        size = 16.dp,
                                        tint = if (canSend) Color.White else c.textMuted
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Full-Screen Source Code View Overlay (top-left X close button)
        AnimatedVisibility(
            visible = showSourceOverlay && showsCodeOptions,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(150))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (c.isDark) Color(0xFF060A14) else Color(0xFFF8FAFC))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CanvasCircleIconButton(
                        iconRes = R.drawable.ic_close,
                        contentDescription = "Close source code",
                        bg = iconBtnBg,
                        border = iconBtnBorder,
                        tint = c.textPrimary,
                        onClick = { showSourceOverlay = false }
                    )
                    Text(
                        text = artifact.fileName,
                        color = c.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    CanvasCircleIconButton(
                        iconRes = R.drawable.ic_copy,
                        contentDescription = "Copy code",
                        bg = iconBtnBg,
                        border = iconBtnBorder,
                        tint = c.textPrimary,
                        onClick = { onCopyCode(artifact, sourceText) }
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(if (c.isDark) Color.White.copy(alpha = 0.06f) else Color(0xFF0F172A).copy(alpha = 0.07f))
                )
                CanvasCodeViewer(
                    text = sourceText,
                    artifactType = artifact.type,
                    isDark = c.isDark
                )
            }
        }

        // Bottom Export Snackbar with working Open action
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 78.dp)
        )
    }
}

@Composable
private fun CanvasCircleIconButton(
    iconRes: Int,
    contentDescription: String,
    bg: Color,
    border: Color,
    tint: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = bg,
        border = BorderStroke(1.dp, border),
        modifier = Modifier
            .size(38.dp)
            .pressScaleAnimation(pressedScale = 0.92f)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            CodeGramSvgIcon(iconRes, contentDescription, size = 18.dp, tint = tint)
        }
    }
}

@Composable
private fun CanvasCodePreviewPill(
    selectedTab: CanvasTab,
    onSelectTab: (CanvasTab) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val totalWidth = 176.dp
    val halfWidth = 84.dp
    val pillOffset by animateDpAsState(
        targetValue = if (selectedTab == CanvasTab.CODE) 0.dp else halfWidth,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "canvasTabSlide"
    )
    val trackBg = if (c.isDark) Color(0xFF121621) else Color(0xFFE7ECF5)
    val activeBg = if (c.isDark) Color(0xFF1C2742) else Color.White
    val activeBorder = if (c.isDark) c.accent.copy(alpha = 0.55f) else c.borderStrong

    Box(
        modifier = Modifier
            .width(totalWidth)
            .height(38.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(trackBg)
            .border(1.dp, c.border.copy(alpha = 0.8f), RoundedCornerShape(999.dp))
            .padding(4.dp)
    ) {
        Box(
            modifier = Modifier
                .offset(x = pillOffset)
                .width(halfWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(999.dp))
                .background(activeBg)
                .border(1.dp, activeBorder, RoundedCornerShape(999.dp))
        )
        Row(modifier = Modifier.fillMaxSize()) {
            CanvasTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSelectTab(tab) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tab.label,
                        color = if (selected) c.textPrimary else c.textMuted,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Pure JVM-testable zoom and pan math shared across PDF, Markdown, and Text Canvas previews.
 */
object CanvasZoomLogic {
    const val MIN_SCALE = 1f
    const val DOUBLE_TAP_SCALE = 2.5f
    const val MAX_SCALE = 5f

    fun clampScale(scale: Float): Float = scale.coerceIn(MIN_SCALE, MAX_SCALE)

    fun toggleDoubleTapScale(currentScale: Float): Float =
        if (currentScale > 1.15f) MIN_SCALE else DOUBLE_TAP_SCALE

    fun clampPanOffset(
        offset: Offset,
        scale: Float,
        viewportWidthPx: Float,
        viewportHeightPx: Float
    ): Offset {
        if (scale <= 1.01f) return Offset.Zero
        val maxX = ((viewportWidthPx * (scale - 1f)) / 2f).coerceAtLeast(0f)
        val maxY = ((viewportHeightPx * (scale - 1f)) / 2f).coerceAtLeast(0f)
        return Offset(
            x = offset.x.coerceIn(-maxX, maxX),
            y = offset.y.coerceIn(-maxY, maxY)
        )
    }
}

/**
 * Smooth pinch-to-zoom (1f..5f), double-tap zoom/reset (1f <-> 2.5f), and clamped 4-way pan viewport.
 * At 1f scale, single-finger drags pass through untouched so vertical scrolling and text selection
 * work effortlessly; when zoomed in or pinching with 2+ fingers, gestures are handled cleanly here.
 */
@Composable
private fun CanvasZoomableViewport(
    modifier: Modifier = Modifier,
    content: @Composable (isZoomed: Boolean) -> Unit
) {
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val scaleAnim = remember { Animatable(CanvasZoomLogic.MIN_SCALE) }
    val offsetAnim = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val isZoomed by remember { derivedStateOf { scaleAnim.value > 1.02f } }

    Box(
        modifier = modifier
            .onSizeChanged { viewportSize = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        val nextScale = CanvasZoomLogic.toggleDoubleTapScale(scaleAnim.value)
                        scope.launch {
                            launch { scaleAnim.animateTo(nextScale, tween(220)) }
                            if (nextScale <= 1.01f) {
                                launch { offsetAnim.animateTo(Offset.Zero, tween(220)) }
                            } else {
                                val clamped = CanvasZoomLogic.clampPanOffset(
                                    offsetAnim.value,
                                    nextScale,
                                    viewportSize.width.toFloat(),
                                    viewportSize.height.toFloat()
                                )
                                launch { offsetAnim.animateTo(clamped, tween(220)) }
                            }
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        val zoomingNow = pointerCount >= 2
                        val panningWhileZoomed = scaleAnim.value > 1.02f && pointerCount >= 1
                        if (zoomingNow || panningWhileZoomed) {
                            val zoomChange = if (zoomingNow) event.calculateZoom() else 1f
                            val panChange = event.calculatePan()
                            val nextScale = CanvasZoomLogic.clampScale(scaleAnim.value * zoomChange)
                            val rawOffset = offsetAnim.value + panChange
                            val nextOffset = CanvasZoomLogic.clampPanOffset(
                                rawOffset,
                                nextScale,
                                viewportSize.width.toFloat(),
                                viewportSize.height.toFloat()
                            )
                            if (zoomChange != 1f || panChange != Offset.Zero) {
                                scope.launch {
                                    scaleAnim.snapTo(nextScale)
                                    offsetAnim.snapTo(nextOffset)
                                }
                                event.changes.forEach { ch ->
                                    if (zoomingNow || ch.pressed) {
                                        ch.consume()
                                    }
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .clip(RoundedCornerShape(0.dp))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scaleAnim.value
                    scaleY = scaleAnim.value
                    translationX = offsetAnim.value.x
                    translationY = offsetAnim.value.y
                }
        ) {
            content(isZoomed)
        }
    }
}

private fun computeStableHtmlLoadKey(
    artifactHostPath: String,
    fallbackHtml: String,
    reloadTick: Int
): String {
    val hostFile = File(artifactHostPath)
    val contentSig = if (hostFile.isFile && hostFile.length() > 0L) {
        "file:${hostFile.absolutePath}:${hostFile.length()}:${hostFile.lastModified()}"
    } else {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val digest = md.digest(fallbackHtml.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(16)
        "inline:$digest"
    }
    return "$contentSig|$reloadTick"
}

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun CanvasHtmlWebView(
    html: String,
    artifactHostPath: String,
    loadKey: String,
    reloadTick: Int,
    isFullScreen: Boolean,
    onPageStarted: (String) -> Unit,
    onPageFinished: (String) -> Unit,
    onScrollChanged: (scrollY: Int, oldScrollY: Int) -> Unit = { _, _ -> }
) {
    val hostFile = remember(artifactHostPath) { File(artifactHostPath) }
    val rootDir = remember(artifactHostPath) {
        hostFile.parentFile?.takeIf { it.isDirectory } ?: File("/nonexistent-codegram-preview-root")
    }
    val currentLoadKeyRef = remember { mutableStateOf(loadKey) }
    currentLoadKeyRef.value = loadKey
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                HtmlPreviewSandbox.configureSandboxWebView(this, allowZoom = true)
                isVerticalScrollBarEnabled = true
                isHorizontalScrollBarEnabled = true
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
                setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
                    onScrollChanged(scrollY, oldScrollY)
                }
                webViewClient = HtmlPreviewSandbox.buildWebViewClient(
                    rootDir = rootDir,
                    onPageStarted = { onPageStarted(currentLoadKeyRef.value) },
                    onPageCommitVisible = { onPageFinished(currentLoadKeyRef.value) },
                    onPageFinished = { onPageFinished(currentLoadKeyRef.value) }
                )
                tag = loadKey
                loadSandboxedHtmlPreview(this, hostFile, html, reloadTick)
            }
        },
        update = { webView ->
            if (webView.tag != loadKey) {
                webView.tag = loadKey
                onPageStarted(loadKey)
                loadSandboxedHtmlPreview(webView, hostFile, html, reloadTick)
            }
        },
        onRelease = { webView ->
            runCatching {
                webView.stopLoading()
                (webView.parent as? android.view.ViewGroup)?.removeView(webView)
                webView.destroy()
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (isFullScreen) Modifier else Modifier.statusBarsPadding().padding(top = 57.dp)
            )
    )
}

/**
 * Loads the local HTML deliverable from disk through the ephemeral asset-loader URL so
 * relative CSS/JS/images are resolved strictly by [HtmlPreviewSandbox]. Falls back to
 * in-memory HTML on the same ephemeral origin only when the disk file is unavailable.
 */
private fun loadSandboxedHtmlPreview(
    webView: WebView,
    hostFile: File,
    fallbackHtml: String,
    reloadTick: Int
) {
    if (hostFile.isFile && hostFile.length() > 0L) {
        webView.loadUrl(
            HtmlPreviewLogic.previewUrl(
                hostFile.absolutePath,
                hostFile.lastModified() xor reloadTick.toLong()
            )
        )
    } else {
        webView.loadDataWithBaseURL(HtmlPreviewLogic.ORIGIN_BASE_URL, fallbackHtml, "text/html", "UTF-8", null)
    }
}

/**
 * Process-scoped LRU bitmap cache for PdfRenderer pages so fast scrolling never flashes blank white rectangles.
 */
private object PdfBitmapPageCache {
    private val maxBytes = (Runtime.getRuntime().maxMemory() / 8L)
        .toInt()
        .coerceIn(8 * 1024 * 1024, 48 * 1024 * 1024)

    private val cache = object : LruCache<String, Bitmap>(maxBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun key(hostPath: String, lastModifiedMs: Long, pageIndex: Int, targetWidth: Int): String =
        "$hostPath|$lastModifiedMs|$pageIndex|$targetWidth"

    fun get(key: String): Bitmap? {
        val bmp = cache.get(key) ?: return null
        return if (bmp.isRecycled) {
            cache.remove(key)
            null
        } else {
            bmp
        }
    }

    fun put(key: String, bitmap: Bitmap) {
        if (!bitmap.isRecycled) {
            cache.put(key, bitmap)
        }
    }

    fun evictPath(hostPath: String) {
        val prefix = "$hostPath|"
        val snapshot = cache.snapshot().keys
        snapshot.forEach { k ->
            if (k.startsWith(prefix)) {
                cache.remove(k)
            }
        }
    }
}

private class PdfDocumentSession(
    val hostPath: String,
    val lastModifiedMs: Long,
    val pageCount: Int,
    val aspectRatios: List<Float>,
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    private val mutex: Mutex = Mutex()
) {
    @Volatile
    private var closed = false

    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        val safeWidth = targetWidthPx.coerceIn(640, 1440)
        val cacheKey = PdfBitmapPageCache.key(hostPath, lastModifiedMs, pageIndex, safeWidth)
        PdfBitmapPageCache.get(cacheKey)?.let { return@withContext it }
        mutex.withLock {
            if (closed || pageIndex !in 0 until pageCount) return@withLock null
            PdfBitmapPageCache.get(cacheKey)?.let { return@withLock it }
            runCatching {
                renderer.openPage(pageIndex).use { page ->
                    val ratio = (page.height.toFloat() / page.width.coerceAtLeast(1).toFloat())
                        .coerceIn(0.4f, 2.5f)
                    val w = safeWidth
                    val h = (w * ratio).toInt().coerceIn(320, 2200)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    AndroidCanvas(bmp).drawColor(AndroidColor.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    PdfBitmapPageCache.put(cacheKey, bmp)
                    bmp
                }
            }.getOrNull()
        }
    }

    suspend fun closeSafely() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!closed) {
                closed = true
                runCatching { renderer.close() }
                runCatching { pfd.close() }
            }
        }
    }
}

@Composable
private fun CanvasPdfRendererView(
    hostPath: String,
    reloadTick: Int,
    isDark: Boolean,
    onPageState: (current: Int, total: Int) -> Unit,
    onFirstPageReady: () -> Unit = {},
    onScrollDelta: (scrollingDown: Boolean) -> Unit = {}
) {
    var session by remember(hostPath, reloadTick) { mutableStateOf<PdfDocumentSession?>(null) }
    var isInitialLoading by remember(hostPath, reloadTick) { mutableStateOf(true) }
    var loadError by remember(hostPath, reloadTick) { mutableStateOf<String?>(null) }
    var bitmapVersion by remember(hostPath, reloadTick) { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    var prevIndex by remember { mutableIntStateOf(0) }
    var prevOffset by remember { mutableIntStateOf(0) }
    val targetWidthPx = 1200
    val defaultA4Ratio = 595f / 842f

    val currentPage by remember {
        derivedStateOf {
            val layout = listState.layoutInfo
            val visible = layout.visibleItemsInfo
            if (visible.isEmpty()) {
                (listState.firstVisibleItemIndex + 1).coerceAtLeast(1)
            } else {
                val best = visible.maxByOrNull { item ->
                    val start = maxOf(item.offset, layout.viewportStartOffset)
                    val end = minOf(item.offset + item.size, layout.viewportEndOffset)
                    (end - start).coerceAtLeast(0)
                }
                ((best?.index ?: listState.firstVisibleItemIndex) + 1).coerceAtLeast(1)
            }
        }
    }

    LaunchedEffect(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) {
        val idx = listState.firstVisibleItemIndex
        val off = listState.firstVisibleItemScrollOffset
        if (idx > prevIndex || (idx == prevIndex && off - prevOffset > 20)) {
            onScrollDelta(true)
        } else if (idx < prevIndex || (idx == prevIndex && prevOffset - off > 14)) {
            onScrollDelta(false)
        }
        prevIndex = idx
        prevOffset = off
    }

    LaunchedEffect(currentPage, session?.pageCount) {
        val total = session?.pageCount ?: 0
        if (total > 0) {
            onPageState(currentPage.coerceIn(1, total), total)
        }
    }

    LaunchedEffect(hostPath, reloadTick) {
        isInitialLoading = true
        loadError = null
        if (reloadTick > 0) {
            PdfBitmapPageCache.evictPath(hostPath)
        }
        val opened = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(hostPath)
                require(file.isFile && file.length() > 0L) { "PDF file not found." }
                val mtime = file.lastModified()
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = try {
                    PdfRenderer(pfd)
                } catch (t: Throwable) {
                    runCatching { pfd.close() }
                    throw t
                }
                val count = renderer.pageCount
                val ratios = ArrayList<Float>(count.coerceAtLeast(0))
                for (i in 0 until count) {
                    renderer.openPage(i).use { page ->
                        val r = page.width.coerceAtLeast(1).toFloat() / page.height.coerceAtLeast(1).toFloat()
                        ratios += r.coerceIn(0.4f, 2.5f)
                    }
                }
                PdfDocumentSession(
                    hostPath = hostPath,
                    lastModifiedMs = mtime,
                    pageCount = count,
                    aspectRatios = ratios,
                    pfd = pfd,
                    renderer = renderer
                )
            }
        }
        opened.onSuccess { doc ->
            session = doc
            if (doc.pageCount > 0) {
                // Pre-render Page 1 (and warm Page 2) before revealing pages cleanly
                doc.renderPage(0, targetWidthPx)
                bitmapVersion++
                onPageState(1, doc.pageCount)
                isInitialLoading = false
                onFirstPageReady()
                if (doc.pageCount > 1) {
                    doc.renderPage(1, targetWidthPx)
                    bitmapVersion++
                }
            } else {
                onPageState(0, 0)
                loadError = "PDF has no renderable pages."
                isInitialLoading = false
                onFirstPageReady()
            }
        }.onFailure { err ->
            loadError = err.message ?: "Unable to render PDF."
            onPageState(0, 0)
            isInitialLoading = false
            onFirstPageReady()
        }
    }

    // Pre-fetch neighboring pages on Dispatchers.IO while scrolling to eliminate blank white flashes.
    LaunchedEffect(session, currentPage) {
        val doc = session ?: return@LaunchedEffect
        val center = (currentPage - 1).coerceIn(0, (doc.pageCount - 1).coerceAtLeast(0))
        val window = ((center - 1).coerceAtLeast(0))..((center + 2).coerceAtMost(doc.pageCount - 1))
        for (idx in window) {
            val key = PdfBitmapPageCache.key(doc.hostPath, doc.lastModifiedMs, idx, targetWidthPx)
            if (PdfBitmapPageCache.get(key) == null) {
                if (doc.renderPage(idx, targetWidthPx) != null) {
                    bitmapVersion++
                }
            }
        }
    }

    DisposableEffect(session) {
        val doc = session
        onDispose {
            if (doc != null) {
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                    doc.closeSafely()
                }
            }
        }
    }

    val pageSurfaceBg = if (isDark) Color(0xFF060A13) else Color(0xFFF1F5F9)
    val pageBorderColor = if (isDark) Color(0xFF1F2A44) else Color(0xFFDCE3EE)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageSurfaceBg)
            .statusBarsPadding()
    ) {
        when {
            loadError != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 24.dp, end = 24.dp, top = 76.dp, bottom = 92.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = loadError.orEmpty(),
                        color = if (isDark) Color(0xFFFCA5A5) else Color(0xFFDC2626),
                        fontSize = 13.5.sp
                    )
                }
            }
            isInitialLoading || session == null -> {
                CanvasPdfLoadingSkeleton(isDark = isDark)
            }
            else -> {
                val doc = session!!
                CanvasZoomableViewport(
                    modifier = Modifier.fillMaxSize()
                ) { isZoomed ->
                    LazyColumn(
                        state = listState,
                        userScrollEnabled = !isZoomed,
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 74.dp, bottom = 104.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(count = doc.pageCount, key = { it }) { pageIndex ->
                            val ratio = doc.aspectRatios.getOrElse(pageIndex) { defaultA4Ratio }
                            val cacheKey = PdfBitmapPageCache.key(doc.hostPath, doc.lastModifiedMs, pageIndex, targetWidthPx)
                            val cachedBmp = remember(cacheKey, bitmapVersion) { PdfBitmapPageCache.get(cacheKey) }
                            var pageBmp by remember(cacheKey) { mutableStateOf(cachedBmp) }

                            LaunchedEffect(cacheKey, bitmapVersion) {
                                val hit = PdfBitmapPageCache.get(cacheKey)
                                if (hit != null) {
                                    pageBmp = hit
                                } else {
                                    doc.renderPage(pageIndex, targetWidthPx)?.let { bmp ->
                                        pageBmp = bmp
                                    }
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = Color.White,
                                shadowElevation = if (isDark) 6.dp else 4.dp,
                                border = BorderStroke(1.dp, pageBorderColor),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(ratio)
                            ) {
                                val bmp = pageBmp
                                if (bmp != null && !bmp.isRecycled) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "PDF page ${pageIndex + 1} of ${doc.pageCount}",
                                        contentScale = ContentScale.FillWidth,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    PdfSinglePageSkeleton(isDark = isDark)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CanvasPdfLoadingSkeleton(isDark: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 16.dp, end = 16.dp, top = 74.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = if (isDark) Color(0xFF0E1525) else Color.White,
            shadowElevation = if (isDark) 6.dp else 4.dp,
            border = BorderStroke(1.dp, if (isDark) Color(0xFF1F2A44) else Color(0xFFDCE3EE)),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(595f / 842f)
        ) {
            PdfSinglePageSkeleton(isDark = isDark)
        }
    }
}

@Composable
private fun PdfSinglePageSkeleton(isDark: Boolean) {
    val infinite = rememberInfiniteTransition(label = "pdfPageSkeleton")
    val sweep by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_250, easing = LinearEasing), RepeatMode.Restart),
        label = "pdfSkeletonSweep"
    )
    val base = if (isDark) Color(0xFF10182A) else Color(0xFFF3F6FA)
    val highlight = if (isDark) Color(0xFF1D2C4D) else Color(0xFFE3EAF4)
    val barColor = if (isDark) Color(0xFF1C2740) else Color(0xFFE2E8F0)
    val brush = Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(sweep * 900f - 300f, 0f),
        end = Offset(sweep * 900f + 120f, 260f)
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(brush)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(modifier = Modifier.fillMaxWidth(0.55f).height(18.dp).clip(RoundedCornerShape(4.dp)).background(barColor))
        Box(modifier = Modifier.fillMaxWidth(0.32f).height(10.dp).clip(RoundedCornerShape(4.dp)).background(barColor.copy(alpha = 0.7f)))
        Spacer(modifier = Modifier.height(10.dp))
        repeat(4) { idx ->
            Box(
                modifier = Modifier
                    .fillMaxWidth(if (idx == 3) 0.72f else 1f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(barColor.copy(alpha = 0.65f))
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(84.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(barColor.copy(alpha = 0.48f))
        )
    }
}

@Composable
private fun CanvasCodeViewer(
    text: String,
    artifactType: CanvasArtifactType,
    isDark: Boolean
) {
    val highlighted = remember(text, artifactType, isDark) {
        buildCanvasSyntaxText(text, artifactType, isDark)
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (isDark) Color(0xFF0A0D14) else Color(0xFFF8FAFC))
            .verticalScroll(rememberScrollState())
            .horizontalScroll(rememberScrollState())
            .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 92.dp)
    ) {
        Text(
            text = highlighted,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.5.sp,
            lineHeight = 19.sp
        )
    }
}

private fun buildCanvasSyntaxText(
    source: String,
    type: CanvasArtifactType,
    isDark: Boolean
): AnnotatedString {
    val base = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
    val tagColor = if (isDark) Color(0xFF60A5FA) else Color(0xFF1D4ED8)
    val stringColor = if (isDark) Color(0xFF6EE7B7) else Color(0xFF047857)
    val commentColor = if (isDark) Color(0xFF64748B) else Color(0xFF64748B)
    val headingColor = if (isDark) Color(0xFF93C5FD) else Color(0xFF1E40AF)

    val display = if (source.length > 120_000) source.take(120_000) + "\n… (truncated preview)" else source
    return buildAnnotatedString {
        append(display)
        addStyle(SpanStyle(color = base), 0, display.length)
        if (type == CanvasArtifactType.HTML) {
            Regex("</?[A-Za-z][A-Za-z0-9-]*").findAll(display).forEach { m ->
                addStyle(SpanStyle(color = tagColor, fontWeight = FontWeight.Medium), m.range.first, m.range.last + 1)
            }
            Regex("\"[^\"\\n]{0,120}\"").findAll(display).forEach { m ->
                addStyle(SpanStyle(color = stringColor), m.range.first, m.range.last + 1)
            }
            Regex("<!--[\\s\\S]*?-->").findAll(display).forEach { m ->
                addStyle(SpanStyle(color = commentColor), m.range.first, m.range.last + 1)
            }
        } else if (type == CanvasArtifactType.MARKDOWN) {
            Regex("(?m)^#{1,3}\\s+.*$").findAll(display).forEach { m ->
                addStyle(SpanStyle(color = headingColor, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
            }
            Regex("`[^`\\n]+`").findAll(display).forEach { m ->
                addStyle(SpanStyle(color = tagColor), m.range.first, m.range.last + 1)
            }
        }
    }
}

@Composable
private fun CanvasLoadingShimmer(
    label: String,
    isDark: Boolean
) {
    val infinite = rememberInfiniteTransition(label = "canvasShimmer")
    val shift by infinite.animateFloat(
        initialValue = -300f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart),
        label = "canvasShimmerShift"
    )
    val bg = if (isDark) Color(0xFF0A0D14) else Color(0xFFF8FAFC)
    val base = if (isDark) Color(0xFF141A29) else Color(0xFFE2E8F0)
    val shine = if (isDark) Color(0xFF22304D) else Color(0xFFF1F5F9)
    val brush = Brush.linearGradient(
        colors = listOf(base, shine, base),
        start = Offset(shift, 0f),
        end = Offset(shift + 320f, 180f)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg.copy(alpha = 0.94f))
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 74.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = label,
            color = if (isDark) Color(0xFF94A3B8) else Color(0xFF475569),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium
        )
        Box(modifier = Modifier.fillMaxWidth(0.55f).height(22.dp).clip(RoundedCornerShape(8.dp)).background(brush))
        Box(modifier = Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(14.dp)).background(brush))
        Box(modifier = Modifier.fillMaxWidth(0.88f).height(16.dp).clip(RoundedCornerShape(8.dp)).background(brush))
        Box(modifier = Modifier.fillMaxWidth(0.72f).height(16.dp).clip(RoundedCornerShape(8.dp)).background(brush))
        Box(modifier = Modifier.fillMaxWidth(0.92f).height(16.dp).clip(RoundedCornerShape(8.dp)).background(brush))
    }
}
