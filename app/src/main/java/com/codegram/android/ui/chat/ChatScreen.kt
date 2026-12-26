package com.codegram.android.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import com.codegram.android.data.StepStatus
import com.codegram.android.data.ToolStep
import com.codegram.android.data.SetupProgress
import com.codegram.android.ui.components.BackgroundBannerState
import com.codegram.android.ui.components.CgMonogramBadge
import com.codegram.android.ui.components.ChatTerminalTogglePill
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.formatDurationSec
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

@Composable
fun ChatScreen(
    activeAgentId: AgentId,
    installedAgents: List<InstalledAgent>,
    messages: List<ChatMessage>,
    attachments: List<ChatAttachment>,
    isGenerating: Boolean,
    statusToast: String?,
    bannerState: BackgroundBannerState = BackgroundBannerState(),
    setupProgress: SetupProgress = SetupProgress(),
    bannerExpanded: Boolean = false,
    onToggleBanner: () -> Unit = {},
    onOpenSetupDetails: () -> Unit = {},
    onRetrySetup: () -> Unit = {},
    onOpenDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onOpenSettings: () -> Unit,
    onSwitchAgent: (AgentId) -> Unit,
    onOpenAgentsManager: () -> Unit,
    onOpenTerminal: () -> Unit,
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
            // Top bar matching screen-05.png & screen-06.png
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
                            text = {
                                Text(
                                    text = "Manage agents...",
                                    color = c.textMuted,
                                    fontSize = 13.5.sp
                                )
                            },
                            onClick = {
                                agentMenuExpanded = false
                                onOpenAgentsManager()
                            }
                        )
                    }
                }

                IconButton(onClick = onNewChat) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_new_chat,
                        contentDescription = "New chat",
                        size = 23.dp,
                        tint = c.textPrimary
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                CgMonogramBadge(onClick = onOpenSettings, size = 34.dp)
                Spacer(modifier = Modifier.width(8.dp))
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
                // Main Chat Home matching screen-05.png 1:1
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp),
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

                    Spacer(modifier = Modifier.weight(0.7f))

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        StarterPromptRow(
                            iconRes = R.drawable.ic_browser_code,
                            label = "Build a full-stack web app",
                            onClick = { onSendPrompt("Build a full-stack web app") }
                        )
                        StarterPromptRow(
                            iconRes = R.drawable.ic_wrench,
                            label = "Fix Android Gradle build error",
                            onClick = { onSendPrompt("Fix Android Gradle build error") }
                        )
                        StarterPromptRow(
                            iconRes = R.drawable.ic_git_branch,
                            label = "Audit and refactor Git repo",
                            onClick = { onSendPrompt("Audit and refactor Git repo") }
                        )
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }
            } else {
                // Active Coding Chat matching screen-06.png 1:1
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
                            UserBubble(text = msg.content)
                        } else {
                            AssistantTurnBlock(
                                message = msg,
                                isStreaming = isGenerating && msg.id == messages.lastOrNull()?.id,
                                onUndo = { onUndo(msg) }
                            )
                        }
                    }
                    item { Spacer(modifier = Modifier.height(6.dp)) }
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

            // Centered Chat | Terminal toggle pill
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                ChatTerminalTogglePill(
                    isTerminalActive = false,
                    onSelectChat = {},
                    onSelectTerminal = onOpenTerminal
                )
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

            // Floating full-pill composer ("Ask CodeGram")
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
private fun StarterPromptRow(
    iconRes: Int,
    label: String,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScaleAnimation(pressedScale = 0.98f)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CodeGramSvgIcon(
            resId = iconRes,
            contentDescription = null,
            size = 22.dp,
            tint = c.textPrimary.copy(alpha = 0.85f)
        )
        Spacer(modifier = Modifier.width(18.dp))
        Text(
            text = label,
            color = c.textPrimary.copy(alpha = 0.94f),
            fontSize = 15.5.sp
        )
    }
}

@Composable
private fun UserBubble(text: String) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = c.userBubble,
            modifier = Modifier.widthIn(max = 285.dp)
        ) {
            Text(
                text = text,
                color = c.textPrimary,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
    }
}

@Composable
private fun AssistantTurnBlock(
    message: ChatMessage,
    isStreaming: Boolean,
    onUndo: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    var stepsExpanded by remember { mutableStateOf(true) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (message.toolSteps.isNotEmpty()) {
            LiveActivityCard(
                steps = message.toolSteps,
                expanded = stepsExpanded,
                onToggle = { stepsExpanded = !stepsExpanded }
            )
        }

        message.diffs.forEach { diff ->
            InlineDiffCard(diff = diff)
        }

        if (message.content.isNotBlank()) {
            Text(
                text = message.content,
                color = c.textPrimary,
                fontSize = 15.sp,
                lineHeight = 22.sp
            )
        } else if (isStreaming && message.toolSteps.isEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = c.accent,
                    strokeWidth = 2.dp
                )
                Text(
                    text = "Working in workspace...",
                    color = c.textMuted,
                    fontSize = 13.5.sp
                )
            }
        }

        if (!isStreaming && (message.content.isNotBlank() || message.diffs.isNotEmpty())) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (message.shadowGitRef.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.borderStrong),
                        modifier = Modifier.pressScaleAnimation().clickable(onClick = onUndo)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_undo,
                                contentDescription = "Undo",
                                size = 16.dp,
                                tint = c.textPrimary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Undo",
                                color = c.textPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
                IconButton(
                    onClick = { clipboard.setText(AnnotatedString(message.content)) },
                    modifier = Modifier.size(34.dp)
                ) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_copy,
                        contentDescription = "Copy response",
                        size = 18.dp,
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
private fun InlineDiffCard(diff: FileDiff) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.diffBg,
        border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.cardAlt)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CodeGramSvgIcon(
                    resId = R.drawable.ic_file_code,
                    contentDescription = null,
                    size = 16.dp,
                    tint = c.textMuted
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = diff.file,
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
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
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(c.border)
            )
            Column(modifier = Modifier.padding(vertical = 6.dp)) {
                val lines = diff.hunk.lines()
                    .filterNot { it.startsWith("---") || it.startsWith("+++") || it.startsWith("@@") }
                    .take(24)
                for (line in lines) {
                    val isAdded = line.startsWith("+")
                    val isRemoved = line.startsWith("-")
                    val bg = when {
                        isAdded -> c.diffAddedBg
                        isRemoved -> c.diffRemovedBg
                        else -> Color.Transparent
                    }
                    val fg = when {
                        isAdded -> c.diffAddedText
                        isRemoved -> c.diffRemovedText
                        else -> c.textMuted
                    }
                    Text(
                        text = line,
                        color = fg,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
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
