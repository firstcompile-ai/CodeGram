package com.codegram.android.ui.chat

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens
import java.io.File
import kotlinx.coroutines.Dispatchers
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
 * Gemini-style In-Chat Canvas Artifact CardView for `.html`, `.pdf`, `.md`, and `.txt` files.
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
        CanvasArtifactType.MARKDOWN -> R.drawable.ic_code
        CanvasArtifactType.TEXT -> R.drawable.ic_file_code
    }
    val cardBg = if (c.isDark) Color(0xFF101521) else c.card
    val cardBorder = if (c.isDark) Color(0xFF242A3A) else c.borderStrong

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
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.accent.copy(alpha = if (c.isDark) 0.16f else 0.11f)),
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(iconRes, artifact.type.label, size = 20.dp, tint = c.accent)
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = artifact.title,
                        color = c.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitleOverride ?: if (artifact.updatedAt > 0L) {
                            DeliverableCardTransitionLogic.formatTimestampAndSize(artifact.updatedAt, artifact.sizeBytes)
                        } else {
                            CanvasArtifactLogic.subtitleFor(artifact)
                        },
                        color = c.textMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = c.accent,
                    modifier = Modifier
                        .pressScaleAnimation(pressedScale = 0.95f)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onOpen)
                ) {
                    Text(
                        text = "Open",
                        color = Color.White,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

/**
 * Full-Screen In-App Canvas Viewer (`Code | Preview` Studio) supporting:
 * - Sandboxed HTML WebView (`loadDataWithBaseURL`, zero localhost ports)
 * - Native multi-page pinch-to-zoom Android `PdfRenderer`
 * - Rich Editorial Markdown / Plain Text viewer
 * - Strictly 3-item More (`...`) menu: Download, Share, Copy code
 * - Floating bottom-center AI Edit Sparkle button expanding inline edit bar
 */
@Composable
fun CanvasViewerFullScreen(
    artifact: CanvasArtifact,
    sourceText: String,
    isLoading: Boolean,
    isAiEditing: Boolean,
    reloadTick: Int,
    onReload: () -> Unit,
    onDownload: (CanvasArtifact) -> Unit,
    onShare: (CanvasArtifact) -> Unit,
    onCopyCode: (CanvasArtifact, String) -> Unit,
    onSubmitAiEdit: (CanvasArtifact, String) -> Unit,
    onOpenFileLink: (String) -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val showsCodeTab = CanvasArtifactLogic.canShowCodeTab(artifact.type)
    var selectedTab by remember(artifact.id, artifact.type) {
        mutableStateOf(CanvasArtifactLogic.defaultTabFor(artifact.type))
    }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var webPageLoading by remember(artifact.id, reloadTick) {
        mutableStateOf(artifact.type == CanvasArtifactType.HTML)
    }
    var pdfPageCount by remember(artifact.id, reloadTick) { mutableIntStateOf(0) }
    var pdfCurrentPage by remember(artifact.id, reloadTick) { mutableIntStateOf(1) }
    var aiEditExpanded by remember { mutableStateOf(false) }
    var aiEditDraft by remember { mutableStateOf("") }

    val screenBg = if (c.isDark) Color(0xFF000000) else Color(0xFFF6F8FC)
    val iconBtnBg = if (c.isDark) Color(0xFF131824) else Color.White
    val iconBtnBorder = if (c.isDark) Color(0xFF262D3D) else c.border

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(screenBg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Bar respecting statusBarsPadding()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Back SVG circular button
                CanvasCircleIconButton(
                    iconRes = R.drawable.ic_back,
                    contentDescription = "Back",
                    bg = iconBtnBg,
                    border = iconBtnBorder,
                    tint = c.textPrimary,
                    onClick = onBack
                )

                // Center: Code | Preview spring pill OR PDF page counter pill
                if (showsCodeTab) {
                    CanvasCodePreviewPill(
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it }
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = iconBtnBg,
                        border = BorderStroke(1.dp, iconBtnBorder)
                    ) {
                        Text(
                            text = if (pdfPageCount > 0) "Preview \u00b7 $pdfCurrentPage / $pdfPageCount" else "Preview",
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            maxLines = 1
                        )
                    }
                }

                // Right: Reload + More (...) with strictly 3 options
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CanvasCircleIconButton(
                        iconRes = R.drawable.ic_refresh,
                        contentDescription = "Reload",
                        bg = iconBtnBg,
                        border = iconBtnBorder,
                        tint = c.textPrimary,
                        onClick = onReload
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
                            modifier = Modifier.background(if (c.isDark) Color(0xFF141925) else Color.White)
                        ) {
                            DropdownMenuItem(
                                text = { Text("Download", color = c.textPrimary, fontSize = 13.5.sp) },
                                leadingIcon = {
                                    CodeGramSvgIcon(R.drawable.ic_download, null, size = 16.dp, tint = c.textPrimary)
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    onDownload(artifact)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Share", color = c.textPrimary, fontSize = 13.5.sp) },
                                leadingIcon = {
                                    CodeGramSvgIcon(R.drawable.ic_share, null, size = 16.dp, tint = c.textPrimary)
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    onShare(artifact)
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (showsCodeTab) "Copy code" else "Copy",
                                        color = c.textPrimary,
                                        fontSize = 13.5.sp
                                    )
                                },
                                leadingIcon = {
                                    CodeGramSvgIcon(R.drawable.ic_copy, null, size = 16.dp, tint = c.textPrimary)
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    onCopyCode(artifact, sourceText)
                                }
                            )
                        }
                    }
                }
            }

            // Content Stage
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (c.isDark) Color(0xFF0A0D14) else Color.White)
                    .border(1.dp, if (c.isDark) Color(0xFF1C2332) else c.border, RoundedCornerShape(18.dp))
            ) {
                when {
                    selectedTab == CanvasTab.CODE && showsCodeTab -> {
                        CanvasCodeViewer(
                            text = sourceText,
                            artifactType = artifact.type,
                            isDark = c.isDark
                        )
                    }
                    artifact.type == CanvasArtifactType.HTML -> {
                        CanvasHtmlWebView(
                            html = sourceText,
                            reloadTick = reloadTick,
                            onPageStarted = { webPageLoading = true },
                            onPageFinished = { webPageLoading = false }
                        )
                    }
                    artifact.type == CanvasArtifactType.PDF -> {
                        CanvasPdfRendererView(
                            hostPath = artifact.hostPath,
                            reloadTick = reloadTick,
                            isDark = c.isDark,
                            onPageState = { current, total ->
                                pdfCurrentPage = current
                                pdfPageCount = total
                            }
                        )
                    }
                    artifact.type == CanvasArtifactType.MARKDOWN -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 92.dp)
                        ) {
                            RichMarkdownView(
                                text = sourceText,
                                isStreaming = false,
                                onOpenFile = onOpenFileLink
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = sourceText.ifBlank { "File is empty." },
                            color = c.textPrimary,
                            fontSize = 14.sp,
                            lineHeight = 22.sp,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 92.dp)
                        )
                    }
                }

                // Smooth Loading / AI-Edit Shimmer Overlay
                val showShimmer = isLoading || isAiEditing ||
                    (artifact.type == CanvasArtifactType.HTML && selectedTab == CanvasTab.PREVIEW && webPageLoading)
                androidx.compose.animation.AnimatedVisibility(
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
        }

        // Floating Bottom-Center AI Edit Sparkle Button + Expandable Inline Edit Bar
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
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
                        shape = CircleShape,
                        color = c.accent,
                        shadowElevation = 6.dp,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f)),
                        modifier = Modifier
                            .size(52.dp)
                            .pressScaleAnimation(pressedScale = 0.92f)
                            .clip(CircleShape)
                            .clickable { aiEditExpanded = true }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_sparkle,
                                contentDescription = "Ask CodeGram to edit this file",
                                size = 24.dp,
                                tint = Color.White
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(26.dp),
                        color = if (c.isDark) Color(0xFF141A29) else Color.White,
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
                                        text = "Ask CodeGram to edit this file\u2026",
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CanvasHtmlWebView(
    html: String,
    reloadTick: Int,
    onPageStarted: () -> Unit,
    onPageFinished: () -> Unit
) {
    val safeHtml = html.ifBlank { "<html><body style='background:#0a0d14;color:#cbd5e1;font-family:sans-serif;padding:20px;'>Loading…</body></html>" }
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    builtInZoomControls = true
                    displayZoomControls = false
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        onPageStarted()
                    }
                    override fun onPageFinished(view: WebView?, url: String?) {
                        onPageFinished()
                    }
                }
                tag = Pair(safeHtml.hashCode(), reloadTick)
                loadDataWithBaseURL(null, safeHtml, "text/html", "UTF-8", null)
            }
        },
        update = { webView ->
            val key = Pair(safeHtml.hashCode(), reloadTick)
            if (webView.tag != key) {
                webView.tag = key
                onPageStarted()
                webView.loadDataWithBaseURL(null, safeHtml, "text/html", "UTF-8", null)
            }
        },
        onRelease = { webView ->
            runCatching {
                webView.stopLoading()
                webView.destroy()
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun CanvasPdfRendererView(
    hostPath: String,
    reloadTick: Int,
    isDark: Boolean,
    onPageState: (current: Int, total: Int) -> Unit
) {
    var pages by remember(hostPath, reloadTick) { mutableStateOf<List<Bitmap>>(emptyList()) }
    var loadError by remember(hostPath, reloadTick) { mutableStateOf<String?>(null) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }
    val listState = rememberLazyListState()

    val currentPage by remember {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceAtLeast(1) }
    }
    LaunchedEffect(currentPage, pages.size) {
        if (pages.isNotEmpty()) {
            onPageState(currentPage.coerceAtMost(pages.size), pages.size)
        }
    }

    LaunchedEffect(hostPath, reloadTick) {
        loadError = null
        val rendered = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(hostPath)
                require(file.isFile && file.length() > 0L) { "PDF file not found." }
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                pfd.use { fd ->
                    PdfRenderer(fd).use { renderer ->
                        val count = renderer.pageCount.coerceAtMost(40)
                        val out = ArrayList<Bitmap>(count)
                        for (i in 0 until count) {
                            renderer.openPage(i).use { page ->
                                val scale = (1280f / page.width.coerceAtLeast(1)).coerceIn(1f, 2.5f)
                                val w = (page.width * scale).toInt().coerceIn(320, 1600)
                                val h = (page.height * scale).toInt().coerceIn(320, 2400)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                AndroidCanvas(bmp).drawColor(AndroidColor.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                out += bmp
                            }
                        }
                        out
                    }
                }
            }
        }
        rendered.onSuccess { list ->
            pages = list
            onPageState(if (list.isNotEmpty()) 1 else 0, list.size)
        }.onFailure { err ->
            loadError = err.message ?: "Unable to render PDF."
            onPageState(0, 0)
        }
    }

    DisposableEffect(hostPath, reloadTick) {
        onDispose {
            pages.forEach { bmp -> if (!bmp.isRecycled) bmp.recycle() }
        }
    }

    when {
        loadError != null -> {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = loadError.orEmpty(),
                    color = if (isDark) Color(0xFFFCA5A5) else Color(0xFFDC2626),
                    fontSize = 13.5.sp
                )
            }
        }
        pages.isEmpty() -> {
            CanvasLoadingShimmer(label = "Rendering PDF\u2026", isDark = isDark)
        }
        else -> {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 92.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (zoomScale > 1.15f) {
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                } else {
                                    zoomScale = 2.2f
                                }
                            }
                        )
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextZoom = (zoomScale * zoom).coerceIn(1f, 3.2f)
                            zoomScale = nextZoom
                            panOffset = if (nextZoom > 1.02f) {
                                Offset(
                                    (panOffset.x + pan.x).coerceIn(-700f, 700f),
                                    (panOffset.y + pan.y).coerceIn(-500f, 500f)
                                )
                            } else Offset.Zero
                        }
                    }
                    .graphicsLayer {
                        scaleX = zoomScale
                        scaleY = zoomScale
                        translationX = panOffset.x
                        translationY = panOffset.y
                    }
            ) {
                itemsIndexed(pages) { _, bmp ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color.White,
                        shadowElevation = 2.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "PDF page",
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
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
            .padding(20.dp),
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
