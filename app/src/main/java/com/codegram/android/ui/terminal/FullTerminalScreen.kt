package com.codegram.android.ui.terminal

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.TerminalTabState
import com.codegram.android.pty.TerminalScreenSnapshot
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.WorkspaceTab
import com.codegram.android.ui.components.WorkspaceTabBar
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Full Interactive Multi-Tab Linux PTY Terminal backed by the Apache-2.0 Termux
 * TerminalEmulator (real VT100 / xterm-256color / truecolor / alt-buffer / vim / top / resize).
 */
@Composable
fun FullTerminalScreen(
    tabs: List<TerminalTabState>,
    activeTabId: String?,
    fontSizeSp: Float,
    keepScreenAwake: Boolean,
    getSnapshot: (tabId: String, scrollOffsetRows: Int, isDark: Boolean) -> TerminalScreenSnapshot?,
    getCopyText: (tabId: String) -> String,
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
    agentToolSteps: List<com.codegram.android.data.ToolStep> = emptyList(),
    onNewTab: () -> Unit,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onReconnect: () -> Unit,
    onClear: () -> Unit,
    onSendInput: (String) -> Unit,
    onExtraKey: (String) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val density = LocalDensity.current
    val clipboard = LocalClipboardManager.current
    val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()
    val tabId = activeTab?.id.orEmpty()
    val revision = activeTab?.outputRevision ?: 0
    val ctrlActive = activeTab?.ctrlActive == true
    val altActive = activeTab?.altActive == true
    var commandLine by remember { mutableStateOf("") }
    var scrollOffsetRows by remember(tabId) { mutableIntStateOf(0) }
    var dragRemainderPx by remember { mutableFloatStateOf(0f) }
    var canvasSizePx by remember { mutableStateOf(IntSize.Zero) }

    val fontPx = with(density) { fontSizeSp.sp.toPx() }
    val textPaint = remember(fontPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textSize = fontPx
        }
    }
    val cellWidthPx = remember(textPaint) { textPaint.measureText("M").coerceAtLeast(6f) }
    val fontMetrics = remember(textPaint) { textPaint.fontMetrics }
    val cellHeightPx = remember(fontMetrics) {
        (fontMetrics.descent - fontMetrics.ascent + fontMetrics.leading).coerceAtLeast(10f)
    }

    val padHPx = with(density) { 8.dp.toPx() }
    val padVPx = with(density) { 6.dp.toPx() }

    LaunchedEffect(tabId, canvasSizePx, cellWidthPx, cellHeightPx) {
        if (tabId.isNotEmpty() && canvasSizePx.width > 0 && canvasSizePx.height > 0) {
            val cols = ((canvasSizePx.width - padHPx * 2f) / cellWidthPx).toInt().coerceIn(20, 260)
            val rows = ((canvasSizePx.height - padVPx * 2f) / cellHeightPx).toInt().coerceIn(6, 160)
            onResize(tabId, cols, rows)
        }
    }

    val snapshot = remember(tabId, revision, scrollOffsetRows, c.isDark) {
        if (tabId.isNotEmpty()) getSnapshot(tabId, scrollOffsetRows, c.isDark) else null
    }

    val cursorBlink = rememberInfiniteTransition(label = "ptyCursor")
    val cursorAlpha by cursorBlink.animateFloat(
        initialValue = 0.85f,
        targetValue = 0.15f,
        animationSpec = infiniteRepeatable(tween(550), RepeatMode.Reverse),
        label = "cursorAlpha"
    )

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
                        text = "$cwdLabel · xterm-256",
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
                        scrollOffsetRows = 0
                        onClear()
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    CodeGramSvgIcon(resId = R.drawable.ic_clear_eraser, contentDescription = "Clear terminal", size = 18.dp, tint = c.textPrimary)
                }
            }

            // Compact Workspace Switcher (hidden unless "Show section tabs" is ON)
            androidx.compose.animation.AnimatedVisibility(
                visible = showSectionTabs,
                enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.expandVertically(),
                exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.shrinkVertically()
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

            // Multi-tab bar (+ new tab, switch, close)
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
                        modifier = Modifier.clickable {
                            scrollOffsetRows = 0
                            onSelectTab(tab.id)
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = tab.title,
                                color = if (selected) c.textPrimary else c.textMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            if (tabs.size > 1) {
                                Spacer(modifier = Modifier.width(6.dp))
                                CodeGramSvgIcon(
                                    resId = R.drawable.ic_close,
                                    contentDescription = "Close tab",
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
                        scrollOffsetRows = 0
                        onNewTab()
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CodeGramSvgIcon(resId = R.drawable.ic_plus, contentDescription = "New tab", size = 14.dp, tint = c.textPrimary)
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(c.border.copy(alpha = 0.65f))
            )

            // Hardware-accelerated VT100/xterm-256color Canvas renderer (60fps, vim/top/npm compatible)
            val canvasBg = if (c.isDark) Color(0xFF000000) else Color(0xFFF8FAFC)
            val accentColor = c.accent
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(canvasBg)
                    .onSizeChanged { canvasSizePx = it }
                    .pointerInput(fontSizeSp) {
                        detectTransformGestures { _, _, zoom, _ ->
                            if (zoom != 1f) {
                                onFontSizeChange((fontSizeSp * zoom).coerceIn(9f, 22f))
                            }
                        }
                    }
                    .pointerInput(tabId, snapshot?.isAlternateBuffer, snapshot?.activeTranscriptRows, cellHeightPx) {
                        detectDragGestures(
                            onDragEnd = { dragRemainderPx = 0f },
                            onDragCancel = { dragRemainderPx = 0f }
                        ) { _, dragAmount ->
                            dragRemainderPx += dragAmount.y
                            val rowsDelta = (dragRemainderPx / cellHeightPx).toInt()
                            if (rowsDelta != 0) {
                                dragRemainderPx -= rowsDelta * cellHeightPx
                                val isAlt = snapshot?.isAlternateBuffer == true
                                if (isAlt) {
                                    // Translate swipe inside vim/less/top to arrow key steps.
                                    val key = if (rowsDelta > 0) "UP" else "DOWN"
                                    repeat(kotlin.math.abs(rowsDelta).coerceAtMost(3)) { onExtraKey(key) }
                                } else {
                                    val maxScroll = snapshot?.activeTranscriptRows ?: 0
                                    scrollOffsetRows = (scrollOffsetRows + rowsDelta).coerceIn(0, maxScroll)
                                }
                            }
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val snap = snapshot ?: return@Canvas
                    val baselineOffset = -fontMetrics.ascent
                    drawIntoCanvas { canvas ->
                        val nc = canvas.nativeCanvas
                        val defaultBg = snap.defaultBgArgb
                        for (rowIdx in snap.lines.indices) {
                            val topY = padVPx + rowIdx * cellHeightPx
                            val baseLineY = topY + baselineOffset
                            for (run in snap.lines[rowIdx]) {
                                val startX = padHPx + run.startCol * cellWidthPx
                                val widthPx = run.colSpan * cellWidthPx
                                if (run.bgArgb != defaultBg) {
                                    textPaint.color = run.bgArgb
                                    nc.drawRect(startX, topY, startX + widthPx, topY + cellHeightPx, textPaint)
                                }
                                val tfStyle = when {
                                    run.bold && run.italic -> Typeface.BOLD_ITALIC
                                    run.bold -> Typeface.BOLD
                                    run.italic -> Typeface.ITALIC
                                    else -> Typeface.NORMAL
                                }
                                textPaint.typeface = Typeface.create(Typeface.MONOSPACE, tfStyle)
                                textPaint.color = if (run.dim) {
                                    (run.fgArgb and 0x00FFFFFF) or (0x99 shl 24)
                                } else {
                                    run.fgArgb
                                }
                                textPaint.isUnderlineText = run.underline
                                textPaint.isStrikeThruText = run.strikethrough
                                nc.drawText(run.text, startX, baseLineY, textPaint)
                            }
                        }
                        textPaint.typeface = Typeface.MONOSPACE
                        textPaint.isUnderlineText = false
                        textPaint.isStrikeThruText = false
                    }
                    if (snapshot.cursorVisible) {
                        val cx = padHPx + snapshot.cursorCol * cellWidthPx
                        val cy = padVPx + snapshot.cursorRow * cellHeightPx
                        drawRect(
                            color = accentColor.copy(alpha = cursorAlpha),
                            topLeft = Offset(cx, cy),
                            size = Size(cellWidthPx.coerceAtLeast(6f), cellHeightPx)
                        )
                    }
                }
                if (scrollOffsetRows > 0) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.card.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                            .clickable { scrollOffsetRows = 0 }
                    ) {
                        Text(
                            text = "Jump to bottom ($scrollOffsetRows)",
                            color = c.accent,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Direct keyboard input line sent verbatim to live PTY stdin
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .background(c.card.copy(alpha = 0.72f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$",
                    color = c.accent,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (commandLine.isEmpty()) {
                        Text(
                            text = "Type command or input...",
                            color = c.textMuted.copy(alpha = 0.7f),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp
                        )
                    }
                    BasicTextField(
                        value = commandLine,
                        onValueChange = { commandLine = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = c.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.5.sp
                        ),
                        cursorBrush = SolidColor(c.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = {
                            scrollOffsetRows = 0
                            onSendInput(commandLine + "\r")
                            commandLine = ""
                        }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    text = "RET",
                    color = c.accent,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable {
                            scrollOffsetRows = 0
                            onSendInput(commandLine + "\r")
                            commandLine = ""
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            // Extra-Keys Bar (SVG vector icons for arrows — ZERO Unicode arrows / emojis)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(c.border.copy(alpha = 0.75f))
            )
            data class ExtraKeyItem(val id: String, val label: String = "", val iconRes: Int = 0)
            val keys = listOf(
                ExtraKeyItem("ESC", "ESC"),
                ExtraKeyItem("TAB", "TAB"),
                ExtraKeyItem("CTRL", "CTRL"),
                ExtraKeyItem("ALT", "ALT"),
                ExtraKeyItem("UP", iconRes = R.drawable.ic_arrow_up),
                ExtraKeyItem("DOWN", iconRes = R.drawable.ic_arrow_down),
                ExtraKeyItem("LEFT", iconRes = R.drawable.ic_arrow_left),
                ExtraKeyItem("RIGHT", iconRes = R.drawable.ic_arrow_right),
                ExtraKeyItem("/", "/"),
                ExtraKeyItem("-", "-"),
                ExtraKeyItem("|", "|"),
                ExtraKeyItem("~", "~"),
                ExtraKeyItem("^C", "^C"),
                ExtraKeyItem("^D", "^D")
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.drawerBg)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                keys.forEach { item ->
                    val highlighted = (item.id == "CTRL" && ctrlActive) || (item.id == "ALT" && altActive)
                    Box(
                        modifier = Modifier
                            .pressScaleAnimation(pressedScale = 0.92f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (highlighted) c.ctaFill else c.drawerBg)
                            .clickable {
                                scrollOffsetRows = 0
                                onExtraKey(item.id)
                            }
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (item.iconRes != 0) {
                            CodeGramSvgIcon(
                                resId = item.iconRes,
                                contentDescription = item.id,
                                size = 15.dp,
                                tint = if (highlighted) Color.White else c.textPrimary.copy(alpha = 0.9f)
                            )
                        } else {
                            Text(
                                text = item.label,
                                color = if (highlighted) Color.White else c.textPrimary.copy(alpha = 0.88f),
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}
