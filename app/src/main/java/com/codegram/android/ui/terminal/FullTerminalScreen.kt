package com.codegram.android.ui.terminal

import android.view.KeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.codegram.android.R
import com.codegram.android.data.TerminalTabState
import com.codegram.android.data.ToolStep
import com.codegram.android.pty.TerminalKeyEncoder
import com.codegram.android.pty.TerminalModifierState
import com.codegram.android.pty.TerminalScreenSnapshot
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.WorkspaceTab
import com.codegram.android.ui.components.WorkspaceTabBar
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * 100% Native Termux-Equivalent Multi-Session Direct-Typing PTY Terminal:
 *  - ZERO bottom text input box (tap terminal viewport -> soft keyboard types straight into PTY)
 *  - Auto-matched OLED Dark (#000000 / #E6EDF3 / #60A5FA) & Light (#FFFFFF / #111827 / #1D4ED8)
 *  - Classic 2-Row Swipeable Termux Extra-Keys Bar (Page 1 & Page 2) with sticky/lockable CTRL/ALT
 *  - 2-Finger Pinch-to-Zoom (8sp..26sp) + live SIGWINCH resize
 *  - Long-press Text Selection Handles + floating Copy / Paste / Select All / Cancel pill
 *  - Named multi-sessions (create, switch, rename, close) with live OSC foreground titles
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
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onRenameTab: (tabId: String, newName: String) -> Unit = { _, _ -> },
    onReconnect: () -> Unit,
    onClear: () -> Unit,
    onSendInput: (String) -> Unit,
    onSendKeyEvent: (keyCode: Int, event: KeyEvent) -> Boolean = { _, _ -> false },
    onScrollWheelAlt: (up: Boolean, col1Based: Int, row1Based: Int) -> Unit = { up, _, _ ->
        onSendInput(if (up) "\u001B[A" else "\u001B[B")
    },
    onExtraKey: (String) -> Unit,
    onExtraKeyDoubleTap: (String) -> Unit = onExtraKey
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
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
    var renameTargetTab by remember { mutableStateOf<TerminalTabState?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var lastCtrlTapMs by remember { mutableLongStateOf(0L) }
    var lastAltTapMs by remember { mutableLongStateOf(0L) }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { TerminalKeyEncoder.EXTRA_KEY_PAGES.size })

    val currentScrollRows = nativeViewRef?.currentScrollOffsetRows() ?: 0
    val snapshot = remember(tabId, revision, currentScrollRows, c.isDark) {
        if (tabId.isNotEmpty()) getSnapshot(tabId, currentScrollRows, c.isDark) else null
    }

    AmbientGlowBackground(terminalSurface = true) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Top bar with Back, Copy, Paste, Awake, Reconnect, Clear
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.canvasTop.copy(alpha = 0.72f))
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                    CodeGramSvgIcon(resId = R.drawable.ic_back, contentDescription = "Back", size = 21.dp, tint = c.textPrimary)
                }
                Text(
                    text = "Terminal",
                    color = c.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.width(8.dp))
                val cwdLabel = activeTab?.cwd?.trimEnd('/')?.substringAfterLast('/')?.ifBlank { "root" } ?: "bash"
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.chip,
                    border = BorderStroke(1.dp, c.borderStrong)
                ) {
                    Text(
                        text = "$cwdLabel · ${fontSizeSp.toInt()}sp",
                        color = c.textMuted,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = { onToggleKeepAwake(!keepScreenAwake) }, modifier = Modifier.size(34.dp)) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_screen_awake,
                        contentDescription = "Keep screen awake",
                        size = 18.dp,
                        tint = if (keepScreenAwake) c.accent else c.textMuted
                    )
                }
                IconButton(
                    onClick = {
                        if (tabId.isNotEmpty()) {
                            clipboard.setText(AnnotatedString(getCopyText(tabId)))
                        }
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    CodeGramSvgIcon(resId = R.drawable.ic_copy, contentDescription = "Copy output", size = 17.dp, tint = c.textPrimary)
                }
                IconButton(
                    onClick = {
                        val pasted = clipboard.getText()?.text.orEmpty()
                        if (pasted.isNotEmpty()) onPaste(pasted)
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    CodeGramSvgIcon(resId = R.drawable.ic_paste, contentDescription = "Paste", size = 17.dp, tint = c.textPrimary)
                }
                IconButton(onClick = onReconnect, modifier = Modifier.size(34.dp)) {
                    CodeGramSvgIcon(resId = R.drawable.ic_refresh, contentDescription = "Reconnect PTY", size = 17.dp, tint = c.textPrimary)
                }
                IconButton(
                    onClick = {
                        nativeViewRef?.resetScrollToBottom()
                        onClear()
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    CodeGramSvgIcon(resId = R.drawable.ic_clear_eraser, contentDescription = "Clear terminal", size = 18.dp, tint = c.textPrimary)
                }
            }

            // Optional Workspace Switcher (hidden unless "Show section tabs" is ON)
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

            // Optional collapsible live Agent Activity strip showing real agent-run shell commands
            val agentShellSteps = remember(agentToolSteps) {
                agentToolSteps.filter { it.command.isNotBlank() || it.output.isNotBlank() }.takeLast(6)
            }
            var showAgentLog by remember { mutableStateOf(false) }
            if (agentShellSteps.isNotEmpty()) {
                val latest = agentShellSteps.last()
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (c.isDark) Color(0xFF0E1320) else c.chip,
                    border = BorderStroke(1.dp, c.accent.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                        .clickable { showAgentLog = !showAgentLog }
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CodeGramSvgIcon(R.drawable.ic_bot_agents, null, size = 13.dp, tint = c.accent)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Agent shell (${agentShellSteps.size}): ${latest.command.ifBlank { latest.label }}",
                                color = c.textPrimary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (showAgentLog) "Hide" else "View",
                                color = c.accent,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (showAgentLog) {
                            Spacer(modifier = Modifier.height(4.dp))
                            agentShellSteps.forEach { st ->
                                if (st.command.isNotBlank()) {
                                    Text(
                                        text = "$ ${st.command}",
                                        color = c.accent,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 2
                                    )
                                }
                                if (st.output.isNotBlank()) {
                                    Text(
                                        text = st.output.take(280),
                                        color = c.textMuted,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 4
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Named Multi-Session tab bar (+ create, switch, long-press rename, close)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.canvasTop.copy(alpha = 0.5f))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                tabs.forEach { tab ->
                    val selected = tab.id == activeTab?.id
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) c.userBubble else c.chip,
                        border = BorderStroke(1.dp, if (selected) c.accent.copy(alpha = 0.7f) else c.border),
                        modifier = Modifier.combinedClickable(
                            onClick = {
                                nativeViewRef?.resetScrollToBottom()
                                onSelectTab(tab.id)
                            },
                            onLongClick = {
                                renameTargetTab = tab
                                renameDraft = tab.displayTitle
                            }
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (tab.isConnected) Color(0xFF22C55E) else c.textMuted.copy(alpha = 0.4f))
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = tab.displayTitle,
                                color = if (selected) c.textPrimary else c.textMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            if (tabs.size > 1) {
                                Spacer(modifier = Modifier.width(6.dp))
                                CodeGramSvgIcon(
                                    resId = R.drawable.ic_close,
                                    contentDescription = "Close session",
                                    size = 13.dp,
                                    tint = c.textMuted,
                                    modifier = Modifier.clickable { onCloseTab(tab.id) }
                                )
                            }
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = c.chip,
                    border = BorderStroke(1.dp, c.borderStrong),
                    modifier = Modifier.clickable {
                        nativeViewRef?.resetScrollToBottom()
                        onNewTab()
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CodeGramSvgIcon(resId = R.drawable.ic_plus, contentDescription = "New session", size = 14.dp, tint = c.textPrimary)
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(c.border.copy(alpha = 0.65f))
            )

            // 100% Native Direct-Typing Termux Viewport (ZERO bottom input box!)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(if (c.isDark) Color(0xFF000000) else Color(0xFFFFFFFF))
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
                        view.onFontSizeChanged = { sp -> onFontSizeChange(sp) }
                        view.onScrollWheelAlt = { up, col, row -> onScrollWheelAlt(up, col, row) }
                        view.onSelectionChanged = { st -> selectionState = st }
                        view.getCtrlState = { ctrlState }
                        view.getAltState = { altState }
                        view.updateState(
                            newSnapshot = if (tabId.isNotEmpty()) {
                                getSnapshot(tabId, view.currentScrollOffsetRows(), c.isDark)
                            } else snapshot,
                            newFontSizeSp = fontSizeSp,
                            darkTheme = c.isDark,
                            requestedScrollOffset = view.currentScrollOffsetRows()
                        )
                    }
                )

                // Floating Selection Action Pill (Copy | Paste | Select All | Cancel)
                if (selectionState.active) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (c.isDark) Color(0xFF141B2D) else c.card,
                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.7f)),
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SelectionActionChip("Copy", c.accent) {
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
                                }
                                nativeViewRef?.clearSelection()
                            }
                            SelectionActionChip("Paste", c.textPrimary) {
                                val pasted = clipboard.getText()?.text.orEmpty()
                                if (pasted.isNotEmpty()) onPaste(pasted)
                                nativeViewRef?.clearSelection()
                            }
                            SelectionActionChip("All", c.textPrimary) {
                                nativeViewRef?.selectAllVisible()
                            }
                            SelectionActionChip("Cancel", c.textMuted) {
                                nativeViewRef?.clearSelection()
                            }
                        }
                    }
                }
            }

            // Classic 2-Row Swipeable Termux Extra-Keys Bar docked cleanly above IME
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(c.border.copy(alpha = 0.75f))
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.drawerBg)
                    .padding(top = 4.dp, bottom = 5.dp),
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
                            .padding(horizontal = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        rows.forEach { keyRow ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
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
                                        c.isDark -> Color(0xFF10131C)
                                        else -> c.chip
                                    }
                                    val borderCol = when {
                                        isLocked -> c.accent
                                        isArmed -> c.accent.copy(alpha = 0.75f)
                                        else -> c.border.copy(alpha = 0.55f)
                                    }
                                    val fg = when {
                                        isLocked -> Color.White
                                        isArmed -> c.accent
                                        else -> c.textPrimary
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(7.dp),
                                        color = bg,
                                        border = BorderStroke(1.dp, borderCol),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(34.dp)
                                            .pressScaleAnimation(pressedScale = 0.92f)
                                            .clickable {
                                                nativeViewRef?.resetScrollToBottom()
                                                val now = System.currentTimeMillis()
                                                when (keySpec.id) {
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
                                            }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            if (keySpec.isArrow) {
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
                                            } else {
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
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(TerminalKeyEncoder.EXTRA_KEY_PAGES.size) { idx ->
                        val active = pagerState.currentPage == idx
                        Box(
                            modifier = Modifier
                                .height(4.dp)
                                .width(if (active) 16.dp else 6.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(if (active) c.accent else c.borderStrong)
                        )
                    }
                }
            }
        }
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
private fun SelectionActionChip(label: String, color: Color, onClick: () -> Unit) {
    Text(
        text = label,
        color = color,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}
