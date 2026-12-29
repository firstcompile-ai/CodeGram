package com.codegram.android.ui.terminal

import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlin.math.roundToInt
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.codegram.android.R
import com.codegram.android.data.TerminalTabState
import com.codegram.android.data.ToolStep
import com.codegram.android.pty.TerminalBadgeToastEvent
import com.codegram.android.pty.TerminalKeyEncoder
import com.codegram.android.pty.TerminalModifierState
import com.codegram.android.pty.TerminalScreenSnapshot
import com.codegram.android.pty.TerminalSelectionHelper
import com.codegram.android.pty.TerminalSessionNumbering
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.WorkspaceTab
import com.codegram.android.ui.components.WorkspaceTabBar
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlinx.coroutines.launch

/**
 * Real-Termux OLED-Black / Light Cyberpunk Terminal:
 *  - ZERO top header bar; edge-to-edge #000000 / #FFFFFF background respecting status/nav/IME insets
 *  - Single-line edge-to-edge glowing CODEGRAM wordmark + 2.dp gradient hairline divider
 *    that collapses gracefully once output scrolls or alternate buffer opens
 *  - Full-bleed direct-typing NativeTermuxView with sharp solid non-blinking block cursor
 *  - Classic 2-Row Swipeable Termux Extra-Keys Bar (Page 1 & Page 2) above the IME keyboard
 *  - Sessions drawer (MENU extra key + <=200dp left-edge rightward drag): [1], [2], [3] rows,
 *    long-press Rename & Close/Kill, KEYBOARD | NEW SESSION, gear Terminal Settings holding
 *    Copy/Paste/Clear/Reconnect/Awake and Chat/Files/Git/Preview
 *  - Centered non-focusable [n] pill toast on switch/close
 *  - Optional WorkspaceTabBar only when user explicitly enables "Show section tabs"
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FullTerminalScreen(
    tabs: List<TerminalTabState>,
    activeTabId: String?,
    fontSizeSp: Float,
    keepScreenAwake: Boolean,
    getSnapshot: (tabId: String, scrollOffsetRows: Int, isDark: Boolean) -> TerminalScreenSnapshot?,
    getCopyText: (tabId: String) -> String,
    getSelectedText: (tabId: String, startRow: Int, startCol: Int, endRow: Int, endCol: Int, scrollOffsetRows: Int) -> String =
        { id, _, _, _, _, _ -> getCopyText(id) },
    onResize: (tabId: String, cols: Int, rows: Int) -> Unit,
    onLocalResizeReflow: (tabId: String, cols: Int, rows: Int, isDark: Boolean) -> TerminalScreenSnapshot? = { _, _, _, _ -> null },
    onSendSigwinch: (tabId: String, cols: Int, rows: Int) -> Unit = { _, _, _ -> },
    onPaste: (String) -> Unit,
    onFontSizeChange: (Float) -> Unit,
    onToggleKeepAwake: (Boolean) -> Unit,
    onBack: () -> Unit,
    onSwitchToChat: () -> Unit,
    showSectionTabs: Boolean = false,
    onSelectWorkspaceTab: (WorkspaceTab) -> Unit = { tab ->
        if (tab == WorkspaceTab.CHAT) onSwitchToChat()
    },
    agentToolSteps: List<ToolStep> = emptyList(),
    onNewTab: () -> Unit,
    onEnsureActiveSession: () -> Unit = {},
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onRenameTab: (tabId: String, newName: String) -> Unit = { _, _ -> },
    badgeToast: TerminalBadgeToastEvent? = null,
    onClearBadgeToast: () -> Unit = {},
    onReconnect: () -> Unit,
    onClear: () -> Unit,
    onResetTerminal: () -> Unit = onClear,
    onKillProcess: () -> Unit = {},
    onSendInput: (String) -> Unit,
    onSendKeyEvent: (keyCode: Int, event: KeyEvent) -> Boolean = { _, _ -> false },
    onScrollWheelAlt: (up: Boolean, col1Based: Int, row1Based: Int) -> Unit = { up, _, _ ->
        onSendInput(if (up) "\u001B[A" else "\u001B[B")
    },
    onExtraKey: (String) -> Unit,
    onExtraKeyDoubleTap: (String) -> Unit = onExtraKey
) {
    // Keep parameter referenced so callers remain compatible.
    @Suppress("UNUSED_EXPRESSION")
    agentToolSteps
    @Suppress("UNUSED_EXPRESSION")
    onBack

    val c = CodeGramThemeTokens.colors
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()
    val tabId = activeTab?.id.orEmpty()
    val revision = activeTab?.outputRevision ?: 0
    val ctrlState = when {
        activeTab?.ctrlLocked == true -> TerminalModifierState.LOCKED
        activeTab?.ctrlActive == true -> TerminalModifierState.ARMED
        else -> TerminalModifierState.OFF
    }
    val altState = when {
        activeTab?.altLocked == true -> TerminalModifierState.LOCKED
        activeTab?.altActive == true -> TerminalModifierState.ARMED
        else -> TerminalModifierState.OFF
    }

    var nativeViewRef by remember { mutableStateOf<NativeTermuxView?>(null) }
    var selectionState by remember(tabId) { mutableStateOf(TerminalSelectionState()) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showTermSettingsDialog by remember { mutableStateOf(false) }
    var sessionActionsTarget by remember { mutableStateOf<TerminalTabState?>(null) }
    var scrollToggleUp by remember { mutableStateOf(false) }
    var detectedUrls by remember { mutableStateOf<List<String>?>(null) }
    var renameTargetTab by remember { mutableStateOf<TerminalTabState?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var lastCtrlTapMs by remember { mutableLongStateOf(0L) }
    var lastAltTapMs by remember { mutableLongStateOf(0L) }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { TerminalKeyEncoder.EXTRA_KEY_PAGES.size })

    val terminalBg = if (c.isDark) Color(0xFF000000) else Color(0xFFFFFFFF)
    val drawerBg = if (c.isDark) Color(0xFF050914) else Color(0xFFF8FAFC)
    val currentSnap = remember(tabId, revision, c.isDark) {
        if (tabId.isNotEmpty()) getSnapshot(tabId, 0, c.isDark) else null
    }
    var showCyberBanner by remember(tabId) {
        mutableStateOf(
            computeShowCyberBanner(
                currentlyVisible = true,
                activeTranscriptRows = currentSnap?.activeTranscriptRows ?: 0,
                isAlternateBuffer = currentSnap?.isAlternateBuffer ?: false,
                cursorRow = currentSnap?.cursorRow ?: 0,
                rows = currentSnap?.rows ?: 0
            )
        )
    }
    LaunchedEffect(tabId, revision, currentSnap) {
        val snap = currentSnap
        showCyberBanner = computeShowCyberBanner(
            currentlyVisible = showCyberBanner,
            activeTranscriptRows = snap?.activeTranscriptRows ?: 0,
            isAlternateBuffer = snap?.isAlternateBuffer ?: false,
            cursorRow = snap?.cursorRow ?: 0,
            rows = snap?.rows ?: 0
        )
    }

    // Back order (innermost / last enabled wins): dialog -> drawer -> selection -> leave Terminal.
    BackHandler(enabled = selectionState.active) {
        nativeViewRef?.clearSelection()
    }
    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }
    val hasOpenOverlay = showMoreMenu || showTermSettingsDialog ||
        sessionActionsTarget != null || renameTargetTab != null || detectedUrls != null
    BackHandler(enabled = hasOpenOverlay) {
        when {
            showMoreMenu -> showMoreMenu = false
            renameTargetTab != null -> renameTargetTab = null
            sessionActionsTarget != null -> sessionActionsTarget = null
            detectedUrls != null -> detectedUrls = null
            showTermSettingsDialog -> showTermSettingsDialog = false
        }
    }

    // Clear any in-flight [n] pill toast on leave so it never replays on re-entering Terminal.
    DisposableEffect(Unit) {
        onDispose { onClearBadgeToast() }
    }

    // Restrict Android 10+ gesture exclusion strictly to a <=200dp left strip while on Terminal.
    DisposableEffect(nativeViewRef) {
        val view = nativeViewRef
        val layoutListener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            (v as? NativeTermuxView)?.applyLeftEdgeGestureExclusion()
        }
        if (view != null) {
            view.addOnLayoutChangeListener(layoutListener)
            view.applyLeftEdgeGestureExclusion()
        }
        onDispose {
            if (view != null) {
                view.removeOnLayoutChangeListener(layoutListener)
                view.clearSystemGestureExclusion()
            }
        }
    }

    // Always auto-start an active PTY session and open Gboard reliably when entering Terminal
    LaunchedEffect(Unit) {
        onEnsureActiveSession()
        kotlinx.coroutines.delay(180L)
        nativeViewRef?.focusAndShowKeyboard()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        // NativeTermuxView arbitrates left-edge open drag vs scroll/pinch/selection when closed;
        // native drawer gestures handle swipe-to-close once open.
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = drawerBg,
                drawerContentColor = c.textPrimary,
                modifier = Modifier.width(272.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable { showTermSettingsDialog = true },
                            contentAlignment = Alignment.Center
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_settings, "Terminal settings", size = 19.dp, tint = c.textPrimary)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Sessions",
                            color = c.textPrimary,
                            fontSize = 14.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(c.border.copy(alpha = 0.6f))
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        itemsIndexed(tabs, key = { _, it -> it.id }) { index, tab ->
                            val selected = tab.id == activeTab?.id
                            val rowLabel = TerminalSessionNumbering.drawerRowLabel(index, tab.customTitle)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) c.accent.copy(alpha = if (c.isDark) 0.20f else 0.14f) else Color.Transparent,
                                border = if (selected) BorderStroke(1.dp, c.accent.copy(alpha = 0.72f)) else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .combinedClickable(
                                        onClick = {
                                            nativeViewRef?.resetScrollToBottom()
                                            onSelectTab(tab.id)
                                            scope.launch { drawerState.close() }
                                        },
                                        onLongClick = {
                                            sessionActionsTarget = tab
                                        }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(if (tab.isConnected) Color(0xFF22C55E) else c.textMuted.copy(alpha = 0.4f))
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = rowLabel,
                                        color = if (selected) c.accent else c.textPrimary,
                                        fontSize = 13.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(c.border.copy(alpha = 0.6f))
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    // Classic Termux Drawer bottom actions: KEYBOARD | NEW SESSION
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TermuxDrawerButton(
                            label = "KEYBOARD",
                            modifier = Modifier.weight(1f)
                        ) {
                            scope.launch { drawerState.close() }
                            nativeViewRef?.postDelayed({ nativeViewRef?.toggleSoftKeyboard() }, 120L)
                        }
                        TermuxDrawerButton(
                            label = "NEW SESSION",
                            accent = true,
                            modifier = Modifier.weight(1f)
                        ) {
                            nativeViewRef?.resetScrollToBottom()
                            onNewTab()
                            scope.launch { drawerState.close() }
                        }
                    }
                }
            }
        }
    ) {
        // Edge-to-edge OLED-Black / Light Terminal Canvas (ZERO top header bar!)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(terminalBg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Optional WorkspaceTabBar ONLY when user explicitly turns ON "Show section tabs"
            AnimatedVisibility(
                visible = showSectionTabs,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                WorkspaceTabBar(
                    activeTab = WorkspaceTab.TERMINAL,
                    terminalTabCount = tabs.size,
                    onSelectTab = onSelectWorkspaceTab
                )
            }

            AnimatedVisibility(
                visible = showCyberBanner,
                enter = fadeIn(animationSpec = tween(180)) + expandVertically(animationSpec = tween(180)),
                exit = fadeOut(animationSpec = tween(160)) + shrinkVertically(animationSpec = tween(160))
            ) {
                TerminalCyberBanner(isDark = c.isDark)
            }

            // Full-bleed native direct-typing Termux viewport
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(terminalBg)
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        NativeTermuxView(ctx).also { v ->
                            nativeViewRef = v
                            v.post { v.focusAndShowKeyboard() }
                        }
                    },
                    update = { view ->
                        nativeViewRef = view
                        view.onTextInput = { text -> onSendInput(text) }
                        view.onPasteText = { text -> onPaste(text) }
                        view.onRequestClipboardPaste = {
                            val pasted = clipboard.getText()?.text.orEmpty()
                            if (pasted.isNotEmpty()) onPaste(pasted)
                        }
                        view.onKeyInput = { code, ev -> onSendKeyEvent(code, ev) }
                        view.onResizeGrid = { cols, rows ->
                            if (tabId.isNotEmpty()) onResize(tabId, cols, rows)
                        }
                        view.onLocalResizeReflow = { cols, rows, dark ->
                            if (tabId.isNotEmpty()) onLocalResizeReflow(tabId, cols, rows, dark) else null
                        }
                        view.onSendSigwinch = { cols, rows ->
                            if (tabId.isNotEmpty()) onSendSigwinch(tabId, cols, rows)
                        }
                        view.onFontSizeChanged = { sp -> onFontSizeChange(sp) }
                        view.onScrollWheelAlt = { up, col, row -> onScrollWheelAlt(up, col, row) }
                        view.onSelectionChanged = { st -> selectionState = st }
                        view.onOpenSessionsDrawer = {
                            scope.launch {
                                if (!drawerState.isOpen) drawerState.open()
                            }
                        }
                        view.getCtrlState = { ctrlState }
                        view.getAltState = { altState }
                        val liveRev = revision
                        val viewScroll = view.currentScrollOffsetRows()
                        val liveSnap = if (viewScroll == 0) {
                            currentSnap
                        } else if (tabId.isNotEmpty()) {
                            getSnapshot(tabId, viewScroll, c.isDark)
                        } else null
                        view.updateState(
                            newSnapshot = liveSnap,
                            newFontSizeSp = fontSizeSp,
                            darkTheme = c.isDark,
                            requestedScrollOffset = viewScroll,
                            revision = liveRev
                        )
                    }
                )

                // Centered non-focusable [n] pill toast shown for ~1s on session switch/close
                androidx.compose.animation.AnimatedVisibility(
                    visible = badgeToast != null,
                    enter = fadeIn(animationSpec = tween(120)),
                    exit = fadeOut(animationSpec = tween(160)),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .focusProperties { canFocus = false }
                ) {
                    val label = badgeToast?.label.orEmpty()
                    if (label.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (c.isDark) Color(0xE6141925) else Color(0xE6FFFFFF),
                            border = BorderStroke(1.dp, c.accent.copy(alpha = 0.55f)),
                            shadowElevation = 6.dp,
                            modifier = Modifier.focusProperties { canFocus = false }
                        ) {
                            Text(
                                text = label,
                                color = if (c.isDark) Color(0xFFE6EDF3) else Color(0xFF111827),
                                fontSize = 18.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                            )
                        }
                    }
                }

                // Never fail silently: show a 1-tap Restart Session pill if the active PTY exited
                if (activeTab != null && !activeTab.isConnected && activeTab.outputRevision > 0) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (c.isDark) Color(0xEE181E2C) else c.card,
                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 12.dp)
                            .focusProperties { canFocus = false }
                            .clip(RoundedCornerShape(18.dp))
                            .clickable {
                                nativeViewRef?.resetScrollToBottom()
                                onReconnect()
                            }
                    ) {
                        Text(
                            text = "Restart Session",
                            color = c.accent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }

                // 100% unobstructed terminal viewport (floating top-right keyboard button removed)

                // Sleek Icon-Only Termux Floating Selection Bar (Copy | Paste | More — ZERO text labels)
                if (selectionState.active) {
                    val barHeightPx = with(density) { 44.dp.toPx() }
                    val barWidthPx = with(density) { 138.dp.toPx() }
                    val gapPx = with(density) { 12.dp.toPx() }
                    val handleMarginPx = with(density) { 26.dp.toPx() }
                    val viewW = selectionState.viewWidthPx.takeIf { it > 0 } ?: 1080
                    val viewH = selectionState.viewHeightPx.takeIf { it > 0 } ?: 1600
                    val barY = TerminalSelectionHelper.computeFloatingBarOffsetYPx(
                        selTopY = selectionState.topPx,
                        selBottomY = selectionState.bottomPx,
                        barHeightPx = barHeightPx,
                        viewHeightPx = viewH.toFloat(),
                        gapPx = gapPx,
                        handleBottomMarginPx = handleMarginPx
                    )
                    val barX = (selectionState.centerXPx - barWidthPx / 2f)
                        .coerceIn(gapPx, (viewW - barWidthPx - gapPx).coerceAtLeast(gapPx))

                    Box(
                        modifier = Modifier
                            .offset { IntOffset(barX.roundToInt(), barY.roundToInt()) }
                            .focusProperties { canFocus = false }
                    ) {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = if (c.isDark) Color(0xEE141B2D) else c.card,
                            border = BorderStroke(1.dp, c.accent.copy(alpha = 0.55f)),
                            shadowElevation = 8.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SelectionIconButton(
                                    iconRes = R.drawable.ic_copy,
                                    contentDescription = "Copy",
                                    tint = c.accent
                                ) {
                                    val text = getSelectedText(
                                        tabId,
                                        selectionState.startRow,
                                        selectionState.startCol,
                                        selectionState.endRow,
                                        selectionState.endCol,
                                        nativeViewRef?.currentScrollOffsetRows() ?: 0
                                    )
                                    if (text.isNotEmpty()) {
                                        clipboard.setText(AnnotatedString(text))
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                    nativeViewRef?.clearSelection()
                                }
                                SelectionIconButton(
                                    iconRes = R.drawable.ic_paste,
                                    contentDescription = "Paste",
                                    tint = c.textPrimary
                                ) {
                                    val pasted = clipboard.getText()?.text.orEmpty()
                                    if (pasted.isNotEmpty()) onPaste(pasted)
                                    nativeViewRef?.clearSelection()
                                }
                                SelectionIconButton(
                                    iconRes = R.drawable.ic_more_vert,
                                    contentDescription = "More",
                                    tint = c.textPrimary
                                ) {
                                    showMoreMenu = true
                                }
                            }
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false },
                            containerColor = if (c.isDark) Color(0xFF141925) else c.card
                        ) {
                            DropdownMenuItem(
                                text = { Text("Select URL", color = c.textPrimary) },
                                onClick = {
                                    showMoreMenu = false
                                    val fullText = if (tabId.isNotEmpty()) getCopyText(tabId) else ""
                                    val urls = TerminalSelectionHelper.extractUrls(fullText)
                                    nativeViewRef?.clearSelection()
                                    if (urls.isNotEmpty()) {
                                        detectedUrls = urls
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Share Transcript", color = c.textPrimary) },
                                onClick = {
                                    showMoreMenu = false
                                    val transcript = if (tabId.isNotEmpty()) getCopyText(tabId) else ""
                                    nativeViewRef?.clearSelection()
                                    if (transcript.isNotBlank()) {
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, transcript)
                                        }
                                        runCatching {
                                            context.startActivity(Intent.createChooser(share, "Share transcript"))
                                        }
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Reset Terminal", color = c.textPrimary) },
                                onClick = {
                                    showMoreMenu = false
                                    nativeViewRef?.clearSelection()
                                    nativeViewRef?.resetScrollToBottom()
                                    onResetTerminal()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Kill Process", color = Color(0xFFF59E0B)) },
                                onClick = {
                                    showMoreMenu = false
                                    nativeViewRef?.clearSelection()
                                    onKillProcess()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (keepScreenAwake) "Keep Screen On: ON" else "Keep Screen On: OFF", color = c.textPrimary) },
                                onClick = {
                                    showMoreMenu = false
                                    onToggleKeepAwake(!keepScreenAwake)
                                    nativeViewRef?.clearSelection()
                                }
                            )
                        }
                    }
                }

                // Real URL Picker Dialog for "Select URL"
                detectedUrls?.let { urls ->
                    AlertDialog(
                        onDismissRequest = { detectedUrls = null },
                        containerColor = if (c.isDark) Color(0xFF141925) else c.card,
                        title = { Text("Select URL", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                urls.take(10).forEach { url ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (c.isDark) Color(0xFF0D111A) else c.chip,
                                        border = BorderStroke(1.dp, c.border),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                detectedUrls = null
                                                val opened = com.codegram.android.runtime.ExternalUrlDispatcher
                                                    .openManual(context, url)
                                                if (!opened) {
                                                    clipboard.setText(AnnotatedString(url))
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                }
                                            }
                                    ) {
                                        Text(
                                            text = url,
                                            color = c.accent,
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { detectedUrls = null }) {
                                Text("Close", color = c.textMuted)
                            }
                        }
                    )
                }
            }

            // Classic 2-Row Swipeable Termux Extra-Keys Bar docked directly above IME
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(if (c.isDark) Color(0xFF1A1F2B) else c.border)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (c.isDark) Color(0xFF05070B) else c.drawerBg)
                    .focusProperties { canFocus = false }
                    .padding(top = 4.dp, bottom = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxWidth()
                ) { pageIdx ->
                    val rows = TerminalKeyEncoder.EXTRA_KEY_PAGES[pageIdx]
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        rows.forEach { keyRow ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                keyRow.forEach { keySpec ->
                                    val modState = when (keySpec.id) {
                                        "CTRL" -> ctrlState
                                        "ALT" -> altState
                                        else -> TerminalModifierState.OFF
                                    }
                                    val isArmed = modState == TerminalModifierState.ARMED
                                    val isLocked = modState == TerminalModifierState.LOCKED
                                    val bg = when {
                                        isLocked -> c.accent
                                        isArmed -> c.accent.copy(alpha = 0.25f)
                                        c.isDark -> Color(0xFF000000)
                                        else -> c.chip
                                    }
                                    val fg = when {
                                        isLocked -> Color.White
                                        isArmed -> c.accent
                                        else -> c.textPrimary
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(34.dp)
                                            .focusProperties { canFocus = false }
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(bg)
                                            .pressScaleAnimation(pressedScale = 0.92f)
                                            .clickable {
                                                nativeViewRef?.resetScrollToBottom()
                                                val now = System.currentTimeMillis()
                                                when (keySpec.id) {
                                                    "MENU_DRAWER" -> {
                                                        scope.launch {
                                                            if (drawerState.isOpen) drawerState.close() else drawerState.open()
                                                        }
                                                    }
                                                    "SCROLL_TOGGLE" -> {
                                                        scrollToggleUp = !scrollToggleUp
                                                        if (scrollToggleUp) {
                                                            onExtraKey("PGUP")
                                                        } else {
                                                            nativeViewRef?.resetScrollToBottom()
                                                            onExtraKey("PGDN")
                                                        }
                                                    }
                                                    "CTRL" -> {
                                                        if (now - lastCtrlTapMs < 320L) {
                                                            onExtraKeyDoubleTap("CTRL")
                                                            lastCtrlTapMs = 0L
                                                        } else {
                                                            onExtraKey("CTRL")
                                                            lastCtrlTapMs = now
                                                        }
                                                    }
                                                    "ALT" -> {
                                                        if (now - lastAltTapMs < 320L) {
                                                            onExtraKeyDoubleTap("ALT")
                                                            lastAltTapMs = 0L
                                                        } else {
                                                            onExtraKey("ALT")
                                                            lastAltTapMs = now
                                                        }
                                                    }
                                                    else -> onExtraKey(keySpec.id)
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        when {
                                            keySpec.id == "MENU_DRAWER" -> {
                                                CodeGramSvgIcon(
                                                    resId = R.drawable.ic_terminal_menu,
                                                    contentDescription = "Sessions menu",
                                                    size = 16.dp,
                                                    tint = fg
                                                )
                                            }
                                            keySpec.id == "SCROLL_TOGGLE" -> {
                                                CodeGramSvgIcon(
                                                    resId = R.drawable.ic_terminal_scroll_toggle,
                                                    contentDescription = "Toggle scroll history",
                                                    size = 16.dp,
                                                    tint = if (scrollToggleUp) c.accent else fg
                                                )
                                            }
                                            keySpec.id == "TAB" -> {
                                                CodeGramSvgIcon(
                                                    resId = R.drawable.ic_terminal_tab,
                                                    contentDescription = "TAB",
                                                    size = 16.dp,
                                                    tint = fg
                                                )
                                            }
                                            keySpec.isArrow -> {
                                                val arrowRes = when (keySpec.id) {
                                                    "UP" -> R.drawable.ic_arrow_up
                                                    "DOWN" -> R.drawable.ic_arrow_down
                                                    "LEFT" -> R.drawable.ic_arrow_left
                                                    else -> R.drawable.ic_arrow_right
                                                }
                                                CodeGramSvgIcon(
                                                    resId = arrowRes,
                                                    contentDescription = keySpec.id,
                                                    size = 15.dp,
                                                    tint = fg
                                                )
                                            }
                                            else -> {
                                                Text(
                                                    text = if (isLocked && (keySpec.id == "CTRL" || keySpec.id == "ALT")) {
                                                        "${keySpec.label}*"
                                                    } else keySpec.label,
                                                    color = fg,
                                                    fontSize = if (keySpec.label.length >= 4) 10.sp else 12.5.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = if (modState.isActive) FontWeight.Bold else FontWeight.Medium,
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
                Spacer(modifier = Modifier.height(3.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(TerminalKeyEncoder.EXTRA_KEY_PAGES.size) { idx ->
                        val active = pagerState.currentPage == idx
                        Box(
                            modifier = Modifier
                                .height(3.dp)
                                .width(if (active) 14.dp else 5.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (active) c.accent else c.borderStrong)
                        )
                    }
                }
            }
        }
    }

    if (showTermSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showTermSettingsDialog = false },
            containerColor = if (c.isDark) Color(0xFF0C1222) else c.card,
            title = { Text("Terminal Settings", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Font size: ${fontSizeSp.toInt()}sp", color = c.textPrimary, fontSize = 13.5.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { onFontSizeChange((fontSizeSp - 1f).coerceAtLeast(TerminalKeyEncoder.MIN_FONT_SIZE_SP)) }) {
                                Text("A-", color = c.accent, fontWeight = FontWeight.Bold)
                            }
                            TextButton(onClick = { onFontSizeChange((fontSizeSp + 1f).coerceAtMost(TerminalKeyEncoder.MAX_FONT_SIZE_SP)) }) {
                                Text("A+", color = c.accent, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Keep screen awake", color = c.textPrimary, fontSize = 13.5.sp)
                        TextButton(onClick = { onToggleKeepAwake(!keepScreenAwake) }) {
                            Text(if (keepScreenAwake) "ON" else "OFF", color = if (keepScreenAwake) c.accent else c.textMuted, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(c.border.copy(alpha = 0.6f))
                    )
                    Text(
                        text = "Session Actions",
                        color = c.textMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TermuxDrawerMiniAction("Copy", Modifier.weight(1f)) {
                            if (tabId.isNotEmpty()) {
                                clipboard.setText(AnnotatedString(getCopyText(tabId)))
                            }
                            showTermSettingsDialog = false
                            scope.launch { drawerState.close() }
                        }
                        TermuxDrawerMiniAction("Paste", Modifier.weight(1f)) {
                            val pasted = clipboard.getText()?.text.orEmpty()
                            if (pasted.isNotEmpty()) onPaste(pasted)
                            showTermSettingsDialog = false
                            scope.launch { drawerState.close() }
                        }
                        TermuxDrawerMiniAction("Clear", Modifier.weight(1f)) {
                            nativeViewRef?.resetScrollToBottom()
                            onClear()
                            showTermSettingsDialog = false
                            scope.launch { drawerState.close() }
                        }
                        TermuxDrawerMiniAction("Reconnect", Modifier.weight(1f)) {
                            onReconnect()
                            showTermSettingsDialog = false
                            scope.launch { drawerState.close() }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(c.border.copy(alpha = 0.6f))
                    )
                    Text(
                        text = "Navigate",
                        color = c.textMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TermuxDrawerMiniAction("Chat", highlight = true, modifier = Modifier.weight(1f)) {
                            showTermSettingsDialog = false
                            scope.launch { drawerState.close() }
                            onSwitchToChat()
                        }
                        TermuxDrawerMiniAction("Files", modifier = Modifier.weight(1f)) {
                            showTermSettingsDialog = false
                            scope.launch { drawerState.close() }
                            onSelectWorkspaceTab(WorkspaceTab.FILES)
                        }
                        TermuxDrawerMiniAction("Git", modifier = Modifier.weight(1f)) {
                            showTermSettingsDialog = false
                            scope.launch { drawerState.close() }
                            onSelectWorkspaceTab(WorkspaceTab.GIT)
                        }
                        TermuxDrawerMiniAction("Preview", modifier = Modifier.weight(1f)) {
                            showTermSettingsDialog = false
                            scope.launch { drawerState.close() }
                            onSelectWorkspaceTab(WorkspaceTab.PREVIEW)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showTermSettingsDialog = false }) { Text("Done", color = c.accent) }
            }
        )
    }

    sessionActionsTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { sessionActionsTarget = null },
            containerColor = if (c.isDark) Color(0xFF0C1222) else c.card,
            title = { Text(target.displayTitle, color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            sessionActionsTarget = null
                            renameTargetTab = target
                            renameDraft = target.displayTitle
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Rename session", color = c.textPrimary)
                    }
                    TextButton(
                        onClick = {
                            sessionActionsTarget = null
                            if (tabs.size > 1) {
                                onCloseTab(target.id)
                            } else {
                                onKillProcess()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (tabs.size > 1) "Close / Kill session" else "Kill running process", color = c.danger)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { sessionActionsTarget = null }) { Text("Cancel", color = c.textMuted) }
            }
        )
    }

    renameTargetTab?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTargetTab = null },
            containerColor = c.card,
            title = { Text("Rename Session", color = c.textPrimary) },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it },
                    singleLine = true,
                    placeholder = { Text("e.g. gradle-build") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = renameDraft.trim()
                    if (trimmed.isNotEmpty()) {
                        onRenameTab(target.id, trimmed)
                    }
                    renameTargetTab = null
                }) { Text("Save", color = c.accent) }
            },
            dismissButton = {
                TextButton(onClick = { renameTargetTab = null }) { Text("Cancel", color = c.textMuted) }
            }
        )
    }
}

@Composable
private fun TermuxDrawerButton(
    label: String,
    accent: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (accent) c.accent else (if (c.isDark) Color(0xFF141822) else c.chip),
        border = BorderStroke(1.dp, if (accent) c.accent else c.border),
        modifier = modifier
            .height(38.dp)
            .pressScaleAnimation(pressedScale = 0.95f)
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = if (accent) Color.White else c.textPrimary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TermuxDrawerMiniAction(
    label: String,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (highlight) c.accent.copy(alpha = 0.16f) else (if (c.isDark) Color(0xFF10131C) else c.chip),
        border = BorderStroke(1.dp, if (highlight) c.accent.copy(alpha = 0.55f) else c.border.copy(alpha = 0.6f)),
        modifier = modifier
            .height(32.dp)
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = if (highlight) c.accent else c.textPrimary,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SelectionIconButton(
    iconRes: Int,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .focusProperties { canFocus = false }
            .clip(CircleShape)
            .pressScaleAnimation(pressedScale = 0.9f)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        CodeGramSvgIcon(
            resId = iconRes,
            contentDescription = contentDescription,
            size = 18.dp,
            tint = tint
        )
    }
}

private val CyberCyan = Color(0xFF22D3EE)
private val CyberIndigo = Color(0xFF4F7CFF)
private val CyberMagenta = Color(0xFFE843FF)
private val CyberGradientColors = listOf(CyberCyan, CyberIndigo, CyberMagenta)

internal fun computeShowCyberBanner(
    currentlyVisible: Boolean,
    activeTranscriptRows: Int,
    isAlternateBuffer: Boolean,
    cursorRow: Int,
    rows: Int
): Boolean {
    if (isAlternateBuffer || activeTranscriptRows > 0) return false
    if (rows > 0 && cursorRow >= (rows - 1).coerceAtLeast(1)) return false
    if (!currentlyVisible) {
        return cursorRow <= 1
    }
    return true
}

@Composable
private fun TerminalCyberBanner(isDark: Boolean) {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val bannerBg = if (isDark) Color(0xFF000000) else Color(0xFFFFFFFF)
    val glowAlpha = if (isDark) 0.22f else 0.08f
    val shadowAlpha = if (isDark) 0.52f else 0.20f
    val shadowBlurPx = with(density) { 14.dp.toPx() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(bannerBg)
            .padding(top = 2.dp, bottom = 6.dp)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    val r = size.height * 1.15f
                    val cy = size.height * 0.52f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(CyberCyan.copy(alpha = glowAlpha), Color.Transparent),
                            center = Offset(size.width * 0.18f, cy),
                            radius = r
                        ),
                        radius = r,
                        center = Offset(size.width * 0.18f, cy)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(CyberIndigo.copy(alpha = glowAlpha * 0.95f), Color.Transparent),
                            center = Offset(size.width * 0.50f, cy),
                            radius = r
                        ),
                        radius = r,
                        center = Offset(size.width * 0.50f, cy)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(CyberMagenta.copy(alpha = glowAlpha), Color.Transparent),
                            center = Offset(size.width * 0.82f, cy),
                            radius = r
                        ),
                        radius = r,
                        center = Offset(size.width * 0.82f, cy)
                    )
                }
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            val availablePx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
            val baseStyle = remember {
                TextStyle(
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.08.em,
                    textGeometricTransform = TextGeometricTransform(scaleX = 1.06f),
                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                )
            }
            val (fittedSp, measuredWidthPx) = remember(availablePx, density.density, density.fontScale) {
                val refSp = 48f
                val refWidth = textMeasurer.measure(
                    text = "CODEGRAM",
                    style = baseStyle.copy(fontSize = refSp.sp),
                    maxLines = 1,
                    softWrap = false
                ).size.width.toFloat().coerceAtLeast(1f)
                val targetPx = availablePx * 0.985f
                var spValue = (refSp * (targetPx / refWidth)).coerceIn(22f, 84f)
                var wPx = refWidth
                repeat(2) {
                    val m = textMeasurer.measure(
                        text = "CODEGRAM",
                        style = baseStyle.copy(fontSize = spValue.sp),
                        maxLines = 1,
                        softWrap = false
                    )
                    wPx = m.size.width.toFloat()
                    if (wPx > targetPx && wPx > 0f) {
                        spValue = (spValue * (targetPx / wPx) * 0.99f).coerceAtLeast(22f)
                    }
                }
                val finalMeasure = textMeasurer.measure(
                    text = "CODEGRAM",
                    style = baseStyle.copy(fontSize = spValue.sp),
                    maxLines = 1,
                    softWrap = false
                )
                spValue to finalMeasure.size.width.toFloat().coerceAtLeast(1f)
            }

            val wordmarkBrush = remember(measuredWidthPx) {
                Brush.linearGradient(
                    colors = CyberGradientColors,
                    start = Offset.Zero,
                    end = Offset(measuredWidthPx, 0f)
                )
            }

            Text(
                text = "CODEGRAM",
                style = baseStyle.copy(
                    fontSize = fittedSp.sp,
                    brush = wordmarkBrush,
                    textAlign = TextAlign.Center,
                    shadow = Shadow(
                        color = CyberIndigo.copy(alpha = shadowAlpha),
                        offset = Offset.Zero,
                        blurRadius = shadowBlurPx
                    )
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(10.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(
                        Brush.linearGradient(
                            colors = CyberGradientColors.map {
                                it.copy(alpha = if (isDark) 0.11f else 0.05f)
                            }
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        Brush.linearGradient(
                            colors = CyberGradientColors.map {
                                it.copy(alpha = if (isDark) 0.26f else 0.12f)
                            }
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(Brush.linearGradient(colors = CyberGradientColors))
            )
        }
    }
}
