package com.codegram.android.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.AgentId
import com.codegram.android.data.ChatAttachment
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.FileDiff
import com.codegram.android.data.InstalledAgent
import com.codegram.android.data.SetupProgress
import com.codegram.android.data.StepStatus
import com.codegram.android.data.ToolStep
import com.codegram.android.ui.components.BackgroundBannerState
import com.codegram.android.ui.components.CgMonogramBadge
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.formatDurationSec
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    activeAgentId: AgentId,
    installedAgents: List<InstalledAgent>,
    messages: List<ChatMessage>,
    attachments: List<ChatAttachment>,
    isGenerating: Boolean,
    statusToast: String?,
    workspacePath: String = "/root/workspace",
    prefillPrompt: String? = null,
    bannerState: BackgroundBannerState = BackgroundBannerState(),
    setupProgress: SetupProgress = SetupProgress(),
    bannerExpanded: Boolean = false,
    onPrefillConsumed: () -> Unit = {},
    onToggleBanner: () -> Unit = {},
    onOpenSetupDetails: () -> Unit = {},
    onRetrySetup: () -> Unit = {},
    onOpenFolderPicker: () -> Unit = {},
    onOpenFilePreview: (String) -> Unit = {},
    onMessageLongPress: (ChatMessage) -> Unit = {},
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onOpenSettings: () -> Unit,
    onSwitchAgent: (AgentId) -> Unit,
    onOpenAgentsManager: () -> Unit,
    onAttachImage: () -> Unit,
    onAttachFile: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onSendPrompt: (String) -> Unit,
    onStop: () -> Unit,
    onUndo: (ChatMessage) -> Unit,
    onDismissToast: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var promptText by remember { mutableStateOf("") }
    var agentMenuExpanded by remember { mutableStateOf(false) }
    var attachMenuExpanded by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val folderName = remember(workspacePath) {
        workspacePath.trimEnd('/').substringAfterLast('/').ifBlank { "workspace" }
    }

    LaunchedEffect(prefillPrompt) {
        if (!prefillPrompt.isNullOrBlank()) {
            promptText = prefillPrompt
            onPrefillConsumed()
        }
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Top bar: Menu | CodeGram <Agent> v | Workspace chip | New Chat | CG
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onOpenDrawer) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_menu,
                        contentDescription = "Open menu",
                        size = 24.dp,
                        tint = c.textPrimary
                    )
                }

                Box(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .pressScaleAnimation(pressedScale = 0.97f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { agentMenuExpanded = true }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = buildAnnotatedString {
                                withStyle(SpanStyle(color = c.textPrimary, fontWeight = FontWeight.Medium)) {
                                    append("CodeGram ")
                                }
                                withStyle(SpanStyle(color = c.textMuted, fontWeight = FontWeight.Normal)) {
                                    append(activeAgentId.shortHeader)
                                }
                            },
                            fontSize = 18.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_chevron_down,
                            contentDescription = "Switch agent",
                            size = 18.dp,
                            tint = c.textMuted
                        )
                    }

                    DropdownMenu(
                        expanded = agentMenuExpanded,
                        onDismissRequest = { agentMenuExpanded = false },
                        modifier = Modifier.background(c.card)
                    ) {
                        installedAgents.forEach { installed ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = installed.agentId.displayName +
                                            if (installed.agentId == activeAgentId) " (Active)" else "",
                                        color = if (installed.agentId == activeAgentId) c.accent else c.textPrimary,
                                        fontSize = 14.sp
                                    )
                                },
                                onClick = {
                                    agentMenuExpanded = false
                                    onSwitchAgent(installed.agentId)
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Manage agents...", color = c.textMuted, fontSize = 13.5.sp) },
                            onClick = {
                                agentMenuExpanded = false
                                onOpenAgentsManager()
                            }
                        )
                    }
                }

                // 1-tap project folder switcher chip
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.chip,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier
                        .pressScaleAnimation(pressedScale = 0.95f)
                        .clickable(onClick = onOpenFolderPicker)
                ) {
                    Text(
                        text = folderName,
                        color = c.textMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(max = 88.dp)
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }

                IconButton(onClick = onNewChat) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_new_chat,
                        contentDescription = "New chat",
                        size = 22.dp,
                        tint = c.textPrimary
                    )
                }
                CgMonogramBadge(onClick = onOpenSettings, size = 34.dp)
                Spacer(modifier = Modifier.width(6.dp))
            }

            // Slim live In-App Download Progress Banner below top bar
            InAppDownloadBanner(
                banner = bannerState,
                setupProgress = setupProgress,
                expanded = bannerExpanded,
                onToggleExpand = onToggleBanner,
                onOpenDetails = onOpenSetupDetails,
                onRetry = onRetrySetup
            )

            if (messages.isEmpty()) {
                // Clean OLED Gemini-style CodeGram empty state + Quick Coding Chips
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(modifier = Modifier.weight(1.05f))

                    Image(
                        painter = painterResource(id = R.drawable.ic_codegram_mark),
                        contentDescription = "CodeGram emblem",
                        modifier = Modifier.size(92.dp)
                    )

                    Spacer(modifier = Modifier.height(22.dp))

                    Text(
                        text = "What shall we\ncode today?",
                        color = c.textPrimary,
                        fontSize = 31.sp,
                        lineHeight = 38.sp,
                        fontWeight = FontWeight.Normal,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.weight(0.75f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        QuickCodingChip(
                            iconRes = R.drawable.ic_browser_code,
                            label = "Explain codebase",
                            onClick = { onSendPrompt("Explain this codebase architecture and entry points") }
                        )
                        QuickCodingChip(
                            iconRes = R.drawable.ic_wrench,
                            label = "Fix error",
                            onClick = { onSendPrompt("Help me diagnose and fix the latest build error") }
                        )
                        QuickCodingChip(
                            iconRes = R.drawable.ic_git_branch,
                            label = "Run tests",
                            onClick = { onSendPrompt("Run the project tests and summarize any failures") }
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))
                }
            } else {
                // Active Coding Chat with rich Markdown, syntax highlighting, strict Undo guard & file chips
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item { Spacer(modifier = Modifier.height(4.dp)) }
                    items(messages, key = { it.id }) { msg ->
                        if (msg.role == "user") {
                            UserBubble(
                                text = msg.content,
                                onLongPress = { onMessageLongPress(msg) }
                            )
                        } else {
                            AssistantTurnBlock(
                                message = msg,
                                isStreaming = isGenerating && msg.id == messages.lastOrNull()?.id,
                                onUndo = { onUndo(msg) },
                                onOpenFile = onOpenFilePreview,
                                onLongPress = { onMessageLongPress(msg) }
                            )
                        }
                    }
                    item { Spacer(modifier = Modifier.height(8.dp)) }
                }
            }

            if (!statusToast.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(bottom = 8.dp)
                        .pressScaleAnimation()
                        .clickable(onClick = onDismissToast)
                ) {
                    Text(
                        text = statusToast,
                        color = c.textPrimary,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                }
            }

            // Removable attachment preview chips above composer
            if (attachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    attachments.forEach { att ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, c.borderStrong)
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CodeGramSvgIcon(
                                    resId = if (att.isImage) R.drawable.ic_image_attach else R.drawable.ic_file_code,
                                    contentDescription = null,
                                    size = 14.dp,
                                    tint = c.accent
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = att.displayName,
                                    color = c.textPrimary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                CodeGramSvgIcon(
                                    resId = R.drawable.ic_close,
                                    contentDescription = "Remove attachment",
                                    size = 14.dp,
                                    tint = c.textMuted,
                                    modifier = Modifier.clickable { onRemoveAttachment(att.id) }
                                )
                            }
                        }
                    }
                }
            }

            // Floating full-pill composer ("Ask CodeGram") — clean, zero floating toggle above
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 14.dp)
                    .height(54.dp)
                    .clip(RoundedCornerShape(32.dp))
                    .background(c.composer)
                    .border(1.dp, c.border, RoundedCornerShape(32.dp))
                    .padding(start = 10.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    IconButton(
                        onClick = { attachMenuExpanded = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_plus,
                            contentDescription = "Attach file or screenshot",
                            size = 22.dp,
                            tint = c.textMuted
                        )
                    }
                    DropdownMenu(
                        expanded = attachMenuExpanded,
                        onDismissRequest = { attachMenuExpanded = false },
                        modifier = Modifier.background(c.card)
                    ) {
                        DropdownMenuItem(
                            text = { Text("Attach Photo / Screenshot", color = c.textPrimary, fontSize = 14.sp) },
                            onClick = {
                                attachMenuExpanded = false
                                onAttachImage()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Attach File", color = c.textPrimary, fontSize = 14.sp) },
                            onClick = {
                                attachMenuExpanded = false
                                onAttachFile()
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.width(6.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (promptText.isEmpty()) {
                        Text(
                            text = "Ask CodeGram",
                            color = c.textMuted,
                            fontSize = 16.sp
                        )
                    }
                    BasicTextField(
                        value = promptText,
                        onValueChange = { promptText = it },
                        singleLine = true,
                        textStyle = TextStyle(color = c.textPrimary, fontSize = 16.sp),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .pressScaleAnimation()
                        .clip(CircleShape)
                        .background(if (isGenerating) c.danger else c.ctaFill)
                        .clickable {
                            if (isGenerating) {
                                onStop()
                            } else if (promptText.isNotBlank() || attachments.isNotEmpty()) {
                                val toSend = promptText
                                promptText = ""
                                onSendPrompt(toSend)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(
                        resId = if (isGenerating) R.drawable.ic_stop_square else R.drawable.ic_send_up,
                        contentDescription = if (isGenerating) "Stop" else "Send",
                        size = 19.dp,
                        tint = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickCodingChip(
    iconRes: Int,
    label: String,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = c.card,
        border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.75f)),
        modifier = Modifier
            .pressScaleAnimation(pressedScale = 0.95f)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CodeGramSvgIcon(
                resId = iconRes,
                contentDescription = null,
                size = 16.dp,
                tint = c.accent
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                color = c.textPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserBubble(
    text: String,
    onLongPress: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = c.userBubble,
            modifier = Modifier
                .widthIn(max = 290.dp)
                .combinedClickable(onClick = {}, onLongClick = onLongPress)
        ) {
            Text(
                text = text,
                color = c.textPrimary,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AssistantTurnBlock(
    message: ChatMessage,
    isStreaming: Boolean,
    onUndo: () -> Unit,
    onOpenFile: (String) -> Unit,
    onLongPress: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    var stepsExpanded by remember { mutableStateOf(true) }
    val showActivity = remember(message.toolSteps) {
        ChatDisplayGuards.shouldShowActivityCard(message.toolSteps)
    }
    val showUndo = remember(message.diffs, message.shadowGitRef) {
        ChatDisplayGuards.shouldShowUndoButton(message)
    }
    val referencedFiles = remember(message.content, message.diffs) {
        MarkdownParser.extractFilePaths(message.content, message.diffs)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = {}, onLongClick = onLongPress),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (showActivity) {
            LiveActivityCard(
                steps = message.toolSteps,
                expanded = stepsExpanded,
                onToggle = { stepsExpanded = !stepsExpanded }
            )
        }

        if (message.hasFileChanges) {
            message.diffs.forEach { diff ->
                InlineDiffCard(diff = diff, onOpenFile = { onOpenFile(diff.file) })
            }
        }

        if (message.content.isNotBlank()) {
            RichMarkdownView(text = message.content, isStreaming = isStreaming)
        } else if (isStreaming && !showActivity) {
            ThinkingPill()
        }

        // Tappable file path chips -> In-App Code Preview Viewer
        if (!isStreaming && referencedFiles.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                referencedFiles.forEach { path ->
                    val baseName = path.substringAfterLast('/')
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.borderStrong),
                        modifier = Modifier
                            .pressScaleAnimation(pressedScale = 0.94f)
                            .clickable { onOpenFile(path) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_file_code, null, size = 14.dp, tint = c.accent)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = baseName,
                                color = c.textPrimary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        // Action row: minimal copy always; Undo strictly when files were actually modified
        if (!isStreaming && (message.content.isNotBlank() || message.hasFileChanges)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (showUndo) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.borderStrong),
                        modifier = Modifier
                            .pressScaleAnimation()
                            .clickable(onClick = onUndo)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_undo,
                                contentDescription = "Undo",
                                size = 15.dp,
                                tint = c.textPrimary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = ChatDisplayGuards.undoLabel(message.changedFileCount),
                                color = c.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
                IconButton(
                    onClick = { clipboard.setText(AnnotatedString(message.content)) },
                    modifier = Modifier.size(32.dp)
                ) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_copy,
                        contentDescription = "Copy response",
                        size = 16.dp,
                        tint = c.textMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveActivityCard(
    steps: List<ToolStep>,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.cardAlt,
        border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val shown = if (expanded) steps else listOf(steps.last())
            shown.forEach { step ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (step.status) {
                        StepStatus.RUNNING -> CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            color = c.accent,
                            strokeWidth = 2.dp
                        )
                        StepStatus.ERROR -> CodeGramSvgIcon(
                            resId = R.drawable.ic_error_circle,
                            contentDescription = "Error",
                            size = 15.dp,
                            tint = Color.Unspecified
                        )
                        StepStatus.DONE -> CodeGramSvgIcon(
                            resId = R.drawable.ic_check,
                            contentDescription = "Done",
                            size = 15.dp,
                            tint = c.success
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = step.label,
                        color = c.textPrimary,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    when {
                        step.added > 0 || step.removed > 0 -> {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = c.diffAddedBg
                            ) {
                                Text(
                                    text = "+${step.added} -${step.removed}",
                                    color = c.diffAddedText,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        step.exitCode != null -> {
                            Text(
                                text = "exit ${step.exitCode}",
                                color = if (step.exitCode == 0) c.success else c.danger,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        step.durationMs > 0L -> {
                            Text(
                                text = formatDurationSec(step.durationMs),
                                color = c.textMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineDiffCard(
    diff: FileDiff,
    onOpenFile: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var expanded by remember { mutableStateOf(true) }
    val diffLines = remember(diff.hunk) { MarkdownParser.parseDiffLines(diff.hunk).take(30) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = c.diffBg,
        border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.cardAlt)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CodeGramSvgIcon(
                    resId = R.drawable.ic_file_code,
                    contentDescription = null,
                    size = 16.dp,
                    tint = c.accent
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = diff.file,
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onOpenFile)
                )
                Text(
                    text = "+${diff.added} ",
                    color = c.diffAddedText,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "-${diff.removed}",
                    color = c.diffRemovedText,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column {
                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 6.dp)
                    ) {
                        diffLines.forEach { dLine ->
                            val bg = when (dLine.kind) {
                                DiffLineKind.ADDED -> c.diffAddedBg
                                DiffLineKind.REMOVED -> c.diffRemovedBg
                                DiffLineKind.CONTEXT -> Color.Transparent
                            }
                            val fg = when (dLine.kind) {
                                DiffLineKind.ADDED -> c.diffAddedText
                                DiffLineKind.REMOVED -> c.diffRemovedText
                                DiffLineKind.CONTEXT -> c.textMuted
                            }
                            Text(
                                text = dLine.text,
                                color = fg,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(bg)
                                    .padding(horizontal = 12.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
