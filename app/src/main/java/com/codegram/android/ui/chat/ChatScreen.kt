package com.codegram.android.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.ui.draw.alpha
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
import com.codegram.android.data.ContextEstimator
import com.codegram.android.data.EffortLevel
import com.codegram.android.data.FileDiff
import com.codegram.android.data.GreetingFormatter
import com.codegram.android.data.ModelOption
import com.codegram.android.data.ProjectPillFormatter
import com.codegram.android.data.StepStatus
import com.codegram.android.data.ToolStep
import com.codegram.android.ui.components.CodeGramFloatingToast
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.formatDurationSec
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import java.util.Calendar

/**
 * Flagship clean mobile Chat screen:
 *   - NO fake "CG" profile icon anywhere.
 *   - NO permission/shield icon in the composer input bar.
 *   - Floating project pill directly above the 2-row rounded OLED composer.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    activeAgentId: AgentId,
    activeConversationTitle: String?,
    messages: List<ChatMessage>,
    attachments: List<ChatAttachment>,
    isGenerating: Boolean,
    isListeningVoice: Boolean,
    statusToast: String?,
    workspacePath: String,
    githubRepoSlug: String,
    activeBranch: String = "Default",
    profileDisplayName: String?,
    draftText: String,
    selectedModelLabel: String,
    selectedModelId: String,
    selectedEffort: EffortLevel,
    availableModels: List<ModelOption>,
    isRefreshingModels: Boolean,
    workspaceFiles: List<String>,
    onDraftChange: (String) -> Unit,
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenFolderPicker: () -> Unit,
    onOpenBranchPicker: () -> Unit = {},
    onOpenFilePreview: (String) -> Unit,
    onMessageLongPress: (ChatMessage) -> Unit,
    onConversationMenuAction: (String) -> Unit,
    onAttachImage: () -> Unit,
    onCaptureCamera: () -> Unit,
    onAttachFile: () -> Unit,
    onAttachBrowserUrl: (String) -> Unit,
    onLoadWorkspaceFiles: () -> Unit,
    onRunGitStatus: () -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectEffort: (EffortLevel) -> Unit,
    onRefreshModels: () -> Unit,
    onToggleVoiceInput: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onSendPrompt: (String) -> Unit,
    onStop: () -> Unit,
    onUndo: (ChatMessage) -> Unit,
    onDismissToast: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val isActiveConversation = messages.isNotEmpty() || !activeConversationTitle.isNullOrBlank()
    val listState = rememberLazyListState()

    var showPlusPopup by remember { mutableStateOf(false) }
    var showBrowserDialog by remember { mutableStateOf(false) }
    var showMentionsSheet by remember { mutableStateOf(false) }
    var showActionsSheet by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }
    var showProjectPillPopup by remember { mutableStateOf(false) }
    var overflowExpanded by remember { mutableStateOf(false) }

    val contextPercent = remember(messages) { ContextEstimator.estimatePercent(messages) }
    val projectLabel = remember(workspacePath, githubRepoSlug, activeBranch) {
        ProjectPillFormatter.formatLabel(workspacePath, githubRepoSlug, branch = activeBranch)
    }
    val hasProject = remember(workspacePath, githubRepoSlug) {
        ProjectPillFormatter.isProjectSelected(workspacePath, githubRepoSlug)
    }
    val greeting = remember(profileDisplayName) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        GreetingFormatter.format(hour, profileDisplayName)
    }

    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    AmbientGlowBackground {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                // Clean Top App Bar (ZERO fake "CG" badge, ZERO truncation)
                if (!isActiveConversation) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onOpenDrawer) {
                            CodeGramSvgIcon(R.drawable.ic_menu, "Open menu", size = 24.dp, tint = c.textPrimary)
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = buildAnnotatedString {
                                withStyle(SpanStyle(color = c.textPrimary, fontWeight = FontWeight.SemiBold)) {
                                    append("CodeGram  ")
                                }
                                withStyle(SpanStyle(color = c.textMuted, fontWeight = FontWeight.Normal)) {
                                    append(activeAgentId.shortHeader)
                                }
                            },
                            fontSize = 18.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onNewChat) {
                            CodeGramSvgIcon(R.drawable.ic_new_chat, "New chat", size = 22.dp, tint = c.textPrimary)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onOpenDrawer) {
                            CodeGramSvgIcon(R.drawable.ic_back, "Conversations", size = 22.dp, tint = c.textPrimary)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeConversationTitle ?: "Conversation",
                                color = c.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subtitle = if (githubRepoSlug.isNotBlank()) githubRepoSlug else activeAgentId.displayName
                            Text(
                                text = subtitle,
                                color = c.textMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box {
                            IconButton(onClick = { overflowExpanded = true }) {
                                CodeGramSvgIcon(R.drawable.ic_more_vert, "Conversation menu", size = 22.dp, tint = c.textPrimary)
                            }
                            DropdownMenu(
                                expanded = overflowExpanded,
                                onDismissRequest = { overflowExpanded = false },
                                modifier = Modifier.background(c.card)
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Rename", color = c.textPrimary) },
                                    onClick = { overflowExpanded = false; onConversationMenuAction("rename") }
                                )
                                DropdownMenuItem(
                                    text = { Text("Pin / Unpin", color = c.textPrimary) },
                                    onClick = { overflowExpanded = false; onConversationMenuAction("pin") }
                                )
                                DropdownMenuItem(
                                    text = { Text("Archive", color = c.textPrimary) },
                                    onClick = { overflowExpanded = false; onConversationMenuAction("archive") }
                                )
                                DropdownMenuItem(
                                    text = { Text("Open Terminal", color = c.textPrimary) },
                                    onClick = { overflowExpanded = false; onOpenTerminal() }
                                )
                                DropdownMenuItem(
                                    text = { Text("New Chat", color = c.textPrimary) },
                                    onClick = { overflowExpanded = false; onNewChat() }
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete", color = c.danger) },
                                    onClick = { overflowExpanded = false; onConversationMenuAction("delete") }
                                )
                            }
                        }
                    }
                }

                // Body: Pure OLED Empty State or Active Conversation
                if (messages.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_codegram_mark),
                            contentDescription = "CodeGram emblem",
                            modifier = Modifier.size(92.dp)
                        )
                        Spacer(modifier = Modifier.height(22.dp))
                        Text(
                            text = greeting,
                            color = c.textPrimary,
                            fontSize = 27.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "What should we work on?",
                            color = c.textMuted,
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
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
                                UserBubble(text = msg.content, onLongPress = { onMessageLongPress(msg) })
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

                // Removable attachment preview chips
                if (attachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 4.dp),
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

                // Floating Project Pill directly above composer on the left
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.Start
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = if (c.isDark) Color(0xFF141720) else c.chip,
                        border = BorderStroke(1.dp, if (c.isDark) Color(0xFF262B38) else c.border),
                        modifier = Modifier
                            .pressScaleAnimation(pressedScale = 0.96f)
                            .clickable {
                                if (hasProject) showProjectPillPopup = true else onOpenFolderPicker()
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CodeGramSvgIcon(
                                resId = when {
                                    hasProject && githubRepoSlug.isNotBlank() -> R.drawable.ic_github
                                    hasProject -> R.drawable.ic_folder
                                    else -> R.drawable.ic_add_box
                                },
                                contentDescription = null,
                                size = 15.dp,
                                tint = if (hasProject) c.accent else c.textMuted
                            )
                            Spacer(modifier = Modifier.width(7.dp))
                            Text(
                                text = projectLabel,
                                color = if (hasProject) c.textPrimary else c.textMuted,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_chevron_down,
                                contentDescription = null,
                                size = 14.dp,
                                tint = c.textMuted
                            )
                        }
                    }
                }

                // 2-Row Rounded OLED Composer Card (#161820, 24.dp corners, #242A3A border)
                // STRICTLY NO Permission/Shield icon anywhere inside the composer.
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = if (c.isDark) Color(0xFF161820) else c.composer,
                    border = BorderStroke(1.dp, if (c.isDark) Color(0xFF242A3A) else c.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 10.dp)
                    ) {
                        // Top Row: auto-expanding multiline input (up to 6 lines) with draft auto-save
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(end = 6.dp, bottom = 10.dp)
                        ) {
                            if (draftText.isEmpty()) {
                                Text(
                                    text = if (isActiveConversation) "Steer or ask" else "Describe a task or ask a question",
                                    color = c.textMuted,
                                    fontSize = 15.sp
                                )
                            }
                            BasicTextField(
                                value = draftText,
                                onValueChange = onDraftChange,
                                maxLines = 6,
                                textStyle = TextStyle(
                                    color = c.textPrimary,
                                    fontSize = 15.sp,
                                    lineHeight = 21.sp
                                ),
                                cursorBrush = SolidColor(c.accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        // Bottom Row: [+] [Model · Effort · %]   ...   [Mic] [Send/Stop]
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .pressScaleAnimation(pressedScale = 0.90f)
                                    .clip(CircleShape)
                                    .background(c.chip)
                                    .clickable { showPlusPopup = true },
                                contentAlignment = Alignment.Center
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_plus, "Add attachment or action", size = 19.dp, tint = c.textPrimary)
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            // Tappable Model + Effort + Context % pill
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = c.chip,
                                    border = BorderStroke(1.dp, c.border),
                                    modifier = Modifier
                                        .pressScaleAnimation(pressedScale = 0.95f)
                                        .clickable { showModelSheet = true }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CodeGramSvgIcon(R.drawable.ic_sparkle, null, size = 13.dp, tint = c.accent)
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = "$selectedModelLabel · ${selectedEffort.label} · $contextPercent%",
                                            color = c.textPrimary,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            // Mic button (real Android SpeechRecognizer Voice-to-Text)
                            val pulseAlpha = if (isListeningVoice) {
                                val inf = rememberInfiniteTransition(label = "micPulse")
                                val a by inf.animateFloat(0.45f, 1f, infiniteRepeatable(tween(450), RepeatMode.Reverse), label = "micA")
                                a
                            } else 1f
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .pressScaleAnimation(pressedScale = 0.90f)
                                    .alpha(pulseAlpha)
                                    .clip(CircleShape)
                                    .background(if (isListeningVoice) c.danger.copy(alpha = 0.25f) else Color.Transparent)
                                    .clickable(onClick = onToggleVoiceInput),
                                contentAlignment = Alignment.Center
                            ) {
                                CodeGramSvgIcon(
                                    resId = R.drawable.ic_mic,
                                    contentDescription = "Voice input",
                                    size = 19.dp,
                                    tint = if (isListeningVoice) c.danger else c.textMuted
                                )
                            }

                            Spacer(modifier = Modifier.width(6.dp))

                            // Circular Send -> Stop animated morph button
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .pressScaleAnimation()
                                    .clip(CircleShape)
                                    .background(if (isGenerating) c.danger else c.ctaFill)
                                    .clickable {
                                        if (isGenerating) {
                                            onStop()
                                        } else if (draftText.isNotBlank() || attachments.isNotEmpty()) {
                                            val toSend = draftText
                                            onDraftChange("")
                                            onSendPrompt(toSend)
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                AnimatedContent(
                                    targetState = isGenerating,
                                    transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                                    label = "sendStopMorph"
                                ) { running ->
                                    CodeGramSvgIcon(
                                        resId = if (running) R.drawable.ic_stop_square else R.drawable.ic_send_up,
                                        contentDescription = if (running) "Stop" else "Send",
                                        size = 18.dp,
                                        tint = Color.White
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Unified OLED Floating Pill Toast overlay
            CodeGramFloatingToast(message = statusToast, onDismiss = onDismissToast)
        }

        // "+" Floating 6-item Popup Card
        if (showPlusPopup) {
            ComposerPlusPopup(
                onPhotos = onAttachImage,
                onCamera = onCaptureCamera,
                onFiles = onAttachFile,
                onBrowser = { showBrowserDialog = true },
                onMentions = {
                    onLoadWorkspaceFiles()
                    showMentionsSheet = true
                },
                onActions = { showActionsSheet = true },
                onDismiss = { showPlusPopup = false }
            )
        }

        if (showBrowserDialog) {
            BrowserUrlDialog(
                onAttachUrl = onAttachBrowserUrl,
                onDismiss = { showBrowserDialog = false }
            )
        }

        if (showMentionsSheet) {
            MentionsPickerSheet(
                files = workspaceFiles,
                onSelectMention = { token -> onDraftChange(draftText + token) },
                onDismiss = { showMentionsSheet = false }
            )
        }

        if (showActionsSheet) {
            QuickActionsSheet(
                onOpenTerminal = onOpenTerminal,
                onRunGitStatus = onRunGitStatus,
                onCompactContext = onNewChat,
                onDismiss = { showActionsSheet = false }
            )
        }

        if (showModelSheet) {
            SelectModelBottomSheet(
                agentDisplayName = activeAgentId.displayName,
                models = availableModels,
                selectedModelId = selectedModelId,
                selectedEffort = selectedEffort,
                isRefreshingModels = isRefreshingModels,
                onSelectModel = onSelectModel,
                onSelectEffort = onSelectEffort,
                onRefreshModels = onRefreshModels,
                onDismiss = { showModelSheet = false }
            )
        }

        if (showProjectPillPopup) {
            ProjectPillPopup(
                projectLabel = projectLabel,
                onChangeBranch = onOpenBranchPicker,
                onChangeProject = onOpenFolderPicker,
                onDismiss = { showProjectPillPopup = false }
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
                            CodeGramSvgIcon(R.drawable.ic_undo, "Undo", size = 15.dp, tint = c.textPrimary)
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
                    CodeGramSvgIcon(R.drawable.ic_copy, "Copy response", size = 16.dp, tint = c.textMuted)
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
                        StepStatus.ERROR -> CodeGramSvgIcon(R.drawable.ic_error_circle, "Error", size = 15.dp, tint = Color.Unspecified)
                        StepStatus.DONE -> CodeGramSvgIcon(R.drawable.ic_check, "Done", size = 15.dp, tint = c.success)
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
                            Surface(shape = RoundedCornerShape(6.dp), color = c.diffAddedBg) {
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
                CodeGramSvgIcon(R.drawable.ic_file_code, null, size = 16.dp, tint = c.accent)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = diff.file,
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clickable(onClick = onOpenFile)
                )
                Text("+${diff.added} ", color = c.diffAddedText, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                Text("-${diff.removed}", color = c.diffRemovedText, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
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
