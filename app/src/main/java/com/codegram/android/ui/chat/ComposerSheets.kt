package com.codegram.android.ui.chat

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.codegram.android.R
import com.codegram.android.data.AgentModelDiscoveryParser
import com.codegram.android.data.ComposerPlusPopoverLogic
import com.codegram.android.data.ComposerPopoverAction
import com.codegram.android.data.ComposerPopoverTab
import com.codegram.android.data.ContextEstimator
import com.codegram.android.data.Conversation
import com.codegram.android.data.EffortLevel
import com.codegram.android.data.ModelOption
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.LocalCodeGramReduceMotion
import com.codegram.android.ui.theme.SapphireSkeletonRow
import com.codegram.android.ui.theme.sapphireCardShimmer

/**
 * Style 5 — Dual-Tab Compact Popover anchored directly above the composer `+` button.
 * Lightweight non-focusable floating Popup with zero full-screen modal dimming,
 * inline Attach | Tools pill switcher, and 3 equal vector tiles per tab.
 */
@Composable
fun ComposerPlusPopup(
    isOpen: Boolean,
    activeTab: ComposerPopoverTab,
    onSelectTab: (ComposerPopoverTab) -> Unit,
    offsetAbovePx: Int,
    onPhotos: () -> Unit,
    onCamera: () -> Unit,
    onFiles: () -> Unit,
    onBrowser: () -> Unit,
    onMentions: () -> Unit,
    onActions: () -> Unit,
    onDismiss: () -> Unit
) {
    val visibleState = remember { MutableTransitionState(false) }
    LaunchedEffect(isOpen) {
        visibleState.targetState = isOpen
    }
    if (!visibleState.currentState && !visibleState.targetState) return

    val c = CodeGramThemeTokens.colors
    val reduceMotion = LocalCodeGramReduceMotion.current
    val density = LocalDensity.current
    val easing = remember { CubicBezierEasing(0.22f, 1f, 0.36f, 1f) }
    val liftPx = with(density) { ComposerPlusPopoverLogic.VERTICAL_LIFT_DP.dp.roundToPx() }
    // Give the popup shadow breathing room without shifting the visible card edge.
    val shadowPadStartPx = with(density) { 6.dp.roundToPx() }
    val shadowPadBottomPx = with(density) { 6.dp.roundToPx() }
    val leftAnchorPx = with(density) { 12.dp.roundToPx() } - shadowPadStartPx
    val verticalAnchorPx = (offsetAbovePx - shadowPadBottomPx).coerceAtLeast(0)

    val cardBg = if (c.isDark) Color(0xFF0A1638) else Color(0xFFFFFFFF)
    val surfaceTint = if (c.isDark) Color(0xFF10204D) else Color(0xFFF1F5F9)
    val accentInk = if (c.isDark) Color(0xFF60A5FA) else c.accent
    val cardBorder = if (c.isDark) Color(0xFF60A5FA).copy(alpha = 0.24f) else Color(0xFFE2E8F0)
    val tileBorder = if (c.isDark) Color(0xFF60A5FA).copy(alpha = 0.14f) else Color(0xFFE2E8F0)
    val activePillBg = if (c.isDark) Color(0xFF1C3575) else Color(0xFFFFFFFF)
    val activePillBorder = if (c.isDark) Color(0xFF60A5FA).copy(alpha = 0.36f) else Color(0xFFCBD5E1)
    val primaryInk = if (c.isDark) Color(0xFFE2E8F0) else c.textPrimary
    val mutedInk = if (c.isDark) Color(0xFF94A3B8) else c.textMuted

    val enterTransition = if (reduceMotion) {
        EnterTransition.None
    } else {
        fadeIn(tween(durationMillis = 180, easing = easing)) +
            scaleIn(
                initialScale = ComposerPlusPopoverLogic.INITIAL_SCALE,
                transformOrigin = TransformOrigin(0.10f, 1f),
                animationSpec = tween(
                    durationMillis = ComposerPlusPopoverLogic.OPEN_DURATION_MS,
                    easing = easing
                )
            ) +
            slideInVertically(
                animationSpec = tween(
                    durationMillis = ComposerPlusPopoverLogic.OPEN_DURATION_MS,
                    easing = easing
                ),
                initialOffsetY = { liftPx }
            )
    }

    val exitTransition = if (reduceMotion) {
        ExitTransition.None
    } else {
        fadeOut(tween(durationMillis = 140, easing = easing)) +
            scaleOut(
                targetScale = ComposerPlusPopoverLogic.INITIAL_SCALE,
                transformOrigin = TransformOrigin(0.10f, 1f),
                animationSpec = tween(
                    durationMillis = ComposerPlusPopoverLogic.CLOSE_DURATION_MS,
                    easing = easing
                )
            ) +
            slideOutVertically(
                animationSpec = tween(
                    durationMillis = ComposerPlusPopoverLogic.CLOSE_DURATION_MS,
                    easing = easing
                ),
                targetOffsetY = { liftPx }
            )
    }

    Popup(
        alignment = Alignment.BottomStart,
        offset = IntOffset(leftAnchorPx, -verticalAnchorPx),
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            clippingEnabled = true
        )
    ) {
        Box(
            modifier = Modifier.padding(
                start = 6.dp,
                end = 10.dp,
                top = 10.dp,
                bottom = 6.dp
            )
        ) {
            AnimatedVisibility(
                visibleState = visibleState,
                enter = enterTransition,
                exit = exitTransition
            ) {
                Surface(
                    shape = RoundedCornerShape(ComposerPlusPopoverLogic.POPOVER_CORNER_DP.dp),
                    color = cardBg,
                    border = BorderStroke(1.dp, cardBorder),
                    shadowElevation = 12.dp,
                    modifier = Modifier.width(ComposerPlusPopoverLogic.POPOVER_WIDTH_DP.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Inline Dual-Tab Pill Switcher (Attach | Tools)
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(34.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(surfaceTint)
                                .border(1.dp, tileBorder, RoundedCornerShape(13.dp))
                                .padding(3.dp)
                        ) {
                            val halfWidth = maxWidth / 2
                            val pillOffset by animateDpAsState(
                                targetValue = if (activeTab == ComposerPopoverTab.ATTACH) 0.dp else halfWidth,
                                animationSpec = tween(
                                    durationMillis = if (reduceMotion) 0 else ComposerPlusPopoverLogic.TAB_SLIDE_DURATION_MS,
                                    easing = easing
                                ),
                                label = "composer_popover_tab_pill"
                            )
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = activePillBg,
                                border = BorderStroke(1.dp, activePillBorder),
                                shadowElevation = if (c.isDark) 0.dp else 1.dp,
                                modifier = Modifier
                                    .offset(x = pillOffset)
                                    .width(halfWidth)
                                    .fillMaxHeight()
                            ) {}
                            Row(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                                ComposerPopoverTab.entries.forEach { tab ->
                                    val isSelected = activeTab == tab
                                    val labelColor by animateColorAsState(
                                        targetValue = if (isSelected) {
                                            if (c.isDark) primaryInk else accentInk
                                        } else {
                                            mutedInk
                                        },
                                        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 150),
                                        label = "composer_popover_tab_color"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(10.dp))
                                            .semantics {
                                                selected = isSelected
                                                contentDescription = "${tab.label} tab"
                                            }
                                            .clickable { onSelectTab(tab) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = tab.label,
                                            color = labelColor,
                                            fontSize = 12.5.sp,
                                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }

                        // 3 equal rounded vector tiles per tab with smooth crossfade
                        AnimatedContent(
                            targetState = activeTab,
                            transitionSpec = {
                                if (reduceMotion) {
                                    EnterTransition.None togetherWith ExitTransition.None
                                } else {
                                    val dir = if (targetState.ordinal > initialState.ordinal) 1 else -1
                                    (fadeIn(tween(160, easing = easing)) +
                                        slideInHorizontally(tween(180, easing = easing)) { it / 8 * dir }) togetherWith
                                        (fadeOut(tween(120, easing = easing)) +
                                            slideOutHorizontally(tween(140, easing = easing)) { -it / 8 * dir })
                                }
                            },
                            label = "composer_popover_tab_content"
                        ) { tab ->
                            val actions = ComposerPlusPopoverLogic.actionsForTab(tab)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                actions.forEach { entry ->
                                    val iconRes: Int
                                    val handler: () -> Unit
                                    when (entry) {
                                        ComposerPopoverAction.PHOTOS -> {
                                            iconRes = R.drawable.ic_photo
                                            handler = onPhotos
                                        }
                                        ComposerPopoverAction.CAMERA -> {
                                            iconRes = R.drawable.ic_camera
                                            handler = onCamera
                                        }
                                        ComposerPopoverAction.FILES -> {
                                            iconRes = R.drawable.ic_file_code
                                            handler = onFiles
                                        }
                                        ComposerPopoverAction.BROWSER -> {
                                            iconRes = R.drawable.ic_globe
                                            handler = onBrowser
                                        }
                                        ComposerPopoverAction.MENTIONS -> {
                                            iconRes = R.drawable.ic_at_mention
                                            handler = onMentions
                                        }
                                        ComposerPopoverAction.ACTIONS -> {
                                            iconRes = R.drawable.ic_terminal
                                            handler = onActions
                                        }
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = surfaceTint,
                                        border = BorderStroke(1.dp, tileBorder),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 74.dp)
                                            .pressScaleAnimation(pressedScale = 0.94f)
                                            .semantics { contentDescription = entry.label }
                                            .clickable {
                                                onDismiss()
                                                handler()
                                            }
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 12.dp, horizontal = 4.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(7.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .clip(RoundedCornerShape(11.dp))
                                                    .background(accentInk.copy(alpha = if (c.isDark) 0.18f else 0.12f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CodeGramSvgIcon(
                                                    iconRes,
                                                    entry.label,
                                                    size = 18.dp,
                                                    tint = accentInk
                                                )
                                            }
                                            Text(
                                                text = entry.label,
                                                color = primaryInk,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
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
    }
}

@Composable
fun BrowserUrlDialog(
    onAttachUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var urlInput by remember { mutableStateOf("https://") }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Attach web page", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Fetches page text locally via OkHttp and attaches it to your message.",
                    color = c.textMuted,
                    fontSize = 12.5.sp
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .background(c.diffBg, RoundedCornerShape(10.dp))
                        .border(1.dp, c.border, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        singleLine = true,
                        textStyle = TextStyle(color = c.textPrimary, fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                SapphirePillButton(
                    text = "Fetch & Attach",
                    enabled = urlInput.startsWith("http://") || urlInput.startsWith("https://"),
                    onClick = {
                        onAttachUrl(urlInput.trim())
                        onDismiss()
                    },
                    height = 46.dp
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MentionsPickerSheet(
    files: List<String>,
    onSelectMention: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (c.isDark) Color(0xFF11131A) else c.card,
        contentColor = c.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 22.dp)
        ) {
            Text("Mention workspace file", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(10.dp))
            if (files.isEmpty()) {
                Text(
                    "No files found in active workspace yet.",
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    files.forEach { relPath ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressScaleAnimation(pressedScale = 0.98f)
                                .clickable {
                                    onSelectMention("@$relPath ")
                                    onDismiss()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_at_mention, null, size = 15.dp, tint = c.accent)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = relPath,
                                    color = c.textPrimary,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickActionsSheet(
    onOpenTerminal: () -> Unit,
    onRunGitStatus: () -> Unit,
    onCompactContext: () -> Unit,
    onOpenFiles: () -> Unit = {},
    onOpenGit: () -> Unit = {},
    onOpenPreview: () -> Unit = {},
    isGitRepo: Boolean = false,
    isPreviewReady: Boolean = false,
    runningTerminalJobs: Int = 0,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (c.isDark) Color(0xFF11131A) else c.card,
        contentColor = c.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Quick actions", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            QuickActionRow(
                iconRes = R.drawable.ic_folder,
                title = "Files",
                subtitle = "Browse project files, edit code, and search with rg"
            ) {
                onDismiss(); onOpenFiles()
            }
            QuickActionRow(
                iconRes = R.drawable.ic_terminal,
                title = if (runningTerminalJobs > 0) "Terminal ($runningTerminalJobs active)" else "Terminal",
                subtitle = "Launch interactive Linux PTY shell"
            ) {
                onDismiss(); onOpenTerminal()
            }
            QuickActionRow(
                iconRes = R.drawable.ic_git_branch,
                title = if (isGitRepo) "Git (Repository detected)" else "Git",
                subtitle = "Inspect status, unified diff, stage, commit, push & pull"
            ) {
                onDismiss(); onOpenGit()
            }
            QuickActionRow(
                iconRes = R.drawable.ic_globe,
                title = if (isPreviewReady) "Preview (Ready)" else "Preview",
                subtitle = "Open in-app live HTML/WebView preview"
            ) {
                onDismiss(); onOpenPreview()
            }
            QuickActionRow(R.drawable.ic_code, "Run git status", "Ask agent to summarize workspace git status") {
                onDismiss(); onRunGitStatus()
            }
            QuickActionRow(R.drawable.ic_clear_eraser, "Compact Context", "Start a fresh context keeping saved chats") {
                onDismiss(); onCompactContext()
            }
        }
    }
}

@Composable
private fun QuickActionRow(
    @DrawableRes iconRes: Int,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.card,
        border = BorderStroke(1.dp, c.border),
        modifier = Modifier
            .fillMaxWidth()
            .pressScaleAnimation(pressedScale = 0.98f)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CodeGramSvgIcon(iconRes, null, size = 19.dp, tint = c.accent)
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(title, color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = c.textMuted, fontSize = 12.sp)
            }
        }
    }
}

/**
 * Select model Bottom Sheet with real inline Effort selector.
 * Lists ONLY real CLI-supported models dynamically fetched from `agy models`.
 * ZERO fake/placeholder/CLI Default entries; shows clear Error + Retry when unavailable.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectModelBottomSheet(
    agentDisplayName: String,
    models: List<ModelOption>,
    rawModels: List<ModelOption> = emptyList(),
    selectedModelId: String,
    selectedEffort: EffortLevel,
    isRefreshingModels: Boolean,
    modelDiscoveryError: String? = null,
    contextPercent: Int = 0,
    onCompactContext: () -> Unit = {},
    onSelectModel: (String) -> Unit,
    onSelectEffort: (EffortLevel) -> Unit,
    onRefreshModels: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var showingEffort by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Refresh real models from `agy models` automatically whenever sheet opens.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        onRefreshModels()
    }

    val supportedEfforts = remember(selectedModelId, rawModels) {
        val exact = AgentModelDiscoveryParser.supportedEffortsForModel(selectedModelId, rawModels)
        if (exact.isNotEmpty()) exact else EffortLevel.entries
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (c.isDark) Color(0xFF11131A) else c.card,
        contentColor = c.textPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (showingEffort) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .pressScaleAnimation()
                            .clickable { showingEffort = false }
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 20.dp, tint = c.textPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Reasoning Effort", color = c.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Select model", color = c.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(agentDisplayName, color = c.textMuted, fontSize = 12.sp)
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!showingEffort) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .pressScaleAnimation(enabled = !isRefreshingModels, pressedScale = 0.9f)
                                .clip(CircleShape)
                                .background(c.chip)
                                .border(1.dp, c.border, CircleShape)
                                .clickable(enabled = !isRefreshingModels, onClick = onRefreshModels),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isRefreshingModels) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    color = c.accent,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                CodeGramSvgIcon(R.drawable.ic_refresh, "Refresh models", size = 15.dp, tint = c.accent)
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .pressScaleAnimation(pressedScale = 0.9f)
                            .clip(CircleShape)
                            .background(c.chip)
                            .border(1.dp, c.border, CircleShape)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_close, "Close", size = 15.dp, tint = c.textPrimary)
                    }
                }
            }

            if (showingEffort) {
                supportedEfforts.forEach { level ->
                    val active = level == selectedEffort
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (active) c.ctaFill.copy(alpha = 0.25f) else c.card,
                        border = BorderStroke(1.dp, if (active) c.accent else c.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressScaleAnimation(pressedScale = 0.98f)
                            .clickable {
                                onSelectEffort(level)
                                showingEffort = false
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(level.label, color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(level.description, color = c.textMuted, fontSize = 12.5.sp)
                            }
                            if (active) {
                                CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 18.dp, tint = c.accent)
                            }
                        }
                    }
                }
            } else {
                val selectedBaseKey = AgentModelDiscoveryParser.baseModelKey(selectedModelId)
                when {
                    isRefreshingModels && models.isEmpty() -> {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            repeat(3) { SapphireSkeletonRow(showLeadingIcon = false) }
                        }
                    }
                    models.isEmpty() || (modelDiscoveryError != null && models.isEmpty()) -> {
                        // Clear error / empty state with Retry button (ZERO fake entries)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (c.isDark) Color(0xFF161A26) else c.cardAlt,
                            border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_warning, "Error", size = 24.dp, tint = Color(0xFFF59E0B))
                                Text(
                                    text = modelDiscoveryError ?: "No models returned by Antigravity CLI.",
                                    color = c.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = c.ctaFill,
                                    modifier = Modifier
                                        .pressScaleAnimation()
                                        .clickable(enabled = !isRefreshingModels, onClick = onRefreshModels)
                                ) {
                                    Text(
                                        text = if (isRefreshingModels) "Retrying…" else "Retry",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 9.dp)
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        if (!modelDiscoveryError.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFFF59E0B).copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CodeGramSvgIcon(R.drawable.ic_warning, "Refresh warning", size = 15.dp, tint = Color(0xFFF59E0B))
                                    Text(
                                        text = modelDiscoveryError,
                                        color = c.textPrimary,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "Retry",
                                        color = c.accent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.clickable(enabled = !isRefreshingModels, onClick = onRefreshModels)
                                    )
                                }
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .sapphireCardShimmer(cornerRadius = 16.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 320.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                models.forEachIndexed { idx, option ->
                                    val active = selectedModelId.isNotBlank() && (
                                        AgentModelDiscoveryParser.baseModelKey(option.id) == selectedBaseKey ||
                                            AgentModelDiscoveryParser.baseModelKey(option.label) == selectedBaseKey
                                        )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(if (active) c.ctaFill.copy(alpha = 0.22f) else Color.Transparent)
                                            .pressScaleAnimation(pressedScale = 0.985f)
                                            .clickable {
                                                onSelectModel(option.id)
                                                onDismiss()
                                            }
                                            .padding(horizontal = 16.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = option.label,
                                                color = c.textPrimary,
                                                fontSize = 15.sp,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                                            )
                                            Text(
                                                text = option.id,
                                                color = c.textMuted,
                                                fontSize = 11.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (option.description.isNotBlank()) {
                                                Text(
                                                    text = option.description,
                                                    color = c.accent.copy(alpha = 0.85f),
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                        if (active) {
                                            CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 18.dp, tint = c.accent)
                                        }
                                    }
                                    if (idx < models.lastIndex) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp)
                                                .height(0.7.dp)
                                                .background(c.border.copy(alpha = 0.8f))
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Context >= 80% Compact warning
                if (ContextEstimator.shouldShowCompactWarning(contextPercent)) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFFF59E0B).copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Context at $contextPercent%", color = Color(0xFFF59E0B), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                Text("Compact to keep responses fast & accurate", color = c.textMuted, fontSize = 11.5.sp)
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFFF59E0B),
                                modifier = Modifier
                                    .pressScaleAnimation()
                                    .clickable {
                                        onCompactContext()
                                        onDismiss()
                                    }
                            ) {
                                Text(
                                    text = "Compact Context",
                                    color = Color.Black,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }

                // Working inline Effort selector (1-tap chips + full drill-down row)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showingEffort = true },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Effort", color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(selectedEffort.label, color = c.accent, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(modifier = Modifier.width(4.dp))
                                CodeGramSvgIcon(R.drawable.ic_chevron_right, "Choose effort", size = 16.dp, tint = c.textMuted)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            supportedEfforts.forEach { level ->
                                val active = level == selectedEffort
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (active) c.ctaFill else c.chip,
                                    border = BorderStroke(1.dp, if (active) c.accent else c.border),
                                    modifier = Modifier
                                        .weight(1f)
                                        .pressScaleAnimation(pressedScale = 0.95f)
                                        .clickable { onSelectEffort(level) }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = level.label,
                                            color = if (active) Color.White else c.textPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationActionsSheet(
    conversation: Conversation,
    onRename: (String) -> Unit,
    onTogglePin: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var renaming by remember { mutableStateOf(false) }
    var titleInput by remember(conversation.id) { mutableStateOf(conversation.title) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = if (c.isDark) Color(0xFF11131A) else c.card,
        contentColor = c.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (renaming) {
                Text("Rename conversation", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .background(c.diffBg, RoundedCornerShape(10.dp))
                        .border(1.dp, c.border, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = titleInput,
                        onValueChange = { titleInput = it },
                        singleLine = true,
                        textStyle = TextStyle(color = c.textPrimary, fontSize = 14.5.sp),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                SapphirePillButton(
                    text = "Save Title",
                    enabled = titleInput.isNotBlank(),
                    onClick = {
                        onRename(titleInput.trim())
                        onDismiss()
                    },
                    height = 46.dp
                )
            } else {
                Text(
                    text = conversation.title,
                    color = c.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                QuickActionRow(R.drawable.ic_new_chat, "Rename", "Edit conversation title") { renaming = true }
                QuickActionRow(
                    R.drawable.ic_pin,
                    if (conversation.pinned) "Unpin" else "Pin",
                    "Keep important chats at the top"
                ) {
                    onTogglePin(); onDismiss()
                }
                QuickActionRow(
                    R.drawable.ic_archive,
                    if (conversation.archived) "Unarchive" else "Archive",
                    "Move out of active history"
                ) {
                    onToggleArchive(); onDismiss()
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.danger.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, c.danger.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressScaleAnimation(pressedScale = 0.98f)
                        .clickable {
                            onDelete()
                            onDismiss()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_trash, null, size = 18.dp, tint = c.danger)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text("Delete", color = c.danger, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
