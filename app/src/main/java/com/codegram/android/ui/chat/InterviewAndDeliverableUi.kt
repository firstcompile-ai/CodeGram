package com.codegram.android.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.DeliverableCategory
import com.codegram.android.data.DeliverableFile
import com.codegram.android.data.GitHubCiAutomation
import com.codegram.android.data.InterviewParser
import com.codegram.android.data.InterviewTriggerDetector
import com.codegram.android.data.InterviewWizardState
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Adaptive 1-Question-at-a-Time Bottom-Sheet Interview Wizard (OLED Dark + Light Mode).
 * - Live progress bar + counter (`3 / 12`)
 * - Top-right "Skip & Build Now"
 * - Single-select / Multi-select option cards + custom text input
 * - NO Back button (fast, minimal forward flow)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdaptiveInterviewBottomSheet(
    wizardState: InterviewWizardState,
    onSubmitAnswer: (selectedOptions: List<String>, customText: String) -> Unit,
    onSkipAndBuildNow: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val q = wizardState.currentQuestion ?: return

    var selected by remember(q.id) { mutableStateOf<List<String>>(emptyList()) }
    var customText by remember(q.id) { mutableStateOf("") }
    val progress by animateFloatAsState(
        targetValue = wizardState.progressFraction,
        animationSpec = tween(260),
        label = "interviewProgress"
    )
    val canAdvance = selected.isNotEmpty() || customText.isNotBlank() || q.options.isEmpty()

    val isMasterPrompt = InterviewTriggerDetector.isMasterPromptProject(
        wizardState.spec.projectType,
        wizardState.originalPrompt
    )
    val skipLabel = if (isMasterPrompt) "Skip & Generate Now" else "Skip & Build Now"
    val finalCtaLabel = if (isMasterPrompt) "Lock & Review" else "Lock & Build Now"

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (c.isDark) Color(0xFF0E121B) else c.card,
        contentColor = c.textPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header row: progress counter + Skip & Build Now
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f),
                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = wizardState.progressLabel,
                            color = c.accent,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                        )
                    }
                    Text(
                        text = wizardState.spec.title,
                        color = c.textMuted,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(120.dp)
                    )
                }

                Text(
                    text = skipLabel,
                    color = c.accent,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onSkipAndBuildNow)
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }

            // Sleek live progress bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(c.border.copy(alpha = 0.55f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.coerceIn(0.05f, 1f))
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(c.accent)
                )
            }

            // 1 focused question at a time with smooth slide transition
            AnimatedContent(
                targetState = q,
                transitionSpec = {
                    (slideInHorizontally(tween(220)) { it / 5 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(180)) { -it / 5 } + fadeOut(tween(150)))
                },
                label = "interviewQuestionStep"
            ) { activeQ ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = activeQ.text,
                        color = c.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 23.sp
                    )
                    if (activeQ.multiSelect) {
                        Text("Select one or more options", color = c.textMuted, fontSize = 12.sp)
                    }

                    activeQ.options.forEach { option ->
                        val isChosen = option in selected
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isChosen) c.accent.copy(alpha = if (c.isDark) 0.16f else 0.11f) else c.chip,
                            border = BorderStroke(
                                1.dp,
                                if (isChosen) c.accent.copy(alpha = 0.7f) else c.border
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressScaleAnimation(pressedScale = 0.985f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    selected = if (activeQ.multiSelect) {
                                        if (isChosen) selected - option else selected + option
                                    } else {
                                        listOf(option)
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(if (activeQ.multiSelect) RoundedCornerShape(5.dp) else CircleShape)
                                        .background(if (isChosen) c.accent else Color.Transparent)
                                        .border(
                                            1.5.dp,
                                            if (isChosen) c.accent else c.textMuted.copy(alpha = 0.6f),
                                            if (activeQ.multiSelect) RoundedCornerShape(5.dp) else CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isChosen) {
                                        CodeGramSvgIcon(R.drawable.ic_check, null, size = 12.dp, tint = Color.White)
                                    }
                                }
                                Text(
                                    text = option,
                                    color = c.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    if (activeQ.allowCustom) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .background(c.diffBg, RoundedCornerShape(14.dp))
                                .border(1.dp, c.border, RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (customText.isEmpty()) {
                                Text(activeQ.placeholder, color = c.textMuted, fontSize = 13.5.sp)
                            }
                            BasicTextField(
                                value = customText,
                                onValueChange = { customText = it },
                                singleLine = true,
                                textStyle = TextStyle(color = c.textPrimary, fontSize = 14.sp),
                                cursorBrush = SolidColor(c.accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            SapphirePillButton(
                text = if (wizardState.isLastQuestion) finalCtaLabel else "Next",
                height = 46.dp,
                enabled = canAdvance,
                onClick = { onSubmitAnswer(selected, customText) }
            )
        }
    }
}

/**
 * Strict anti-swallow fallback card rendered inline whenever a completed assistant message
 * contains an interview payload that failed to parse or had 0 valid questions.
 */
@Composable
fun InterviewFallbackActionCard(
    onOpenQuestions: () -> Unit,
    onSkipAndBuild: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (c.isDark) Color(0xFF0E1528) else c.card,
        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.38f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CodeGramSvgIcon(
                    resId = R.drawable.ic_sparkle,
                    contentDescription = null,
                    size = 16.dp,
                    tint = c.accent
                )
                Text(
                    text = "Quick requirements ready",
                    color = c.textPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = "Could not open the question sheet automatically. Open quick questions or skip and start building right away.",
                color = c.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.5.sp
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = c.accent,
                    modifier = Modifier
                        .weight(1f)
                        .pressScaleAnimation(pressedScale = 0.96f)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onOpenQuestions)
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Open Questions",
                            color = Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = c.chip,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier
                        .weight(1f)
                        .pressScaleAnimation(pressedScale = 0.96f)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onSkipAndBuild)
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Skip & Start Building",
                            color = c.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/**
 * Gemini-style right-aligned expandable `Responded to N questions` card persisted in SQLite.
 * Collapsed by default (shows header + subtle Q1 preview + down chevron); tapping expands
 * cleanly to show every bold Question + exact selected Answer with up chevron.
 */
@Composable
fun LockedRequirementsCard(
    rawContent: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val c = CodeGramThemeTokens.colors
    val lines = rawContent.removePrefix(InterviewParser.LOCKED_CARD_MARKER).trim().lines()
    val bodyLines = lines.drop(1).map { it.trim() }.filter { it.isNotEmpty() }
    val qaPairs = remember(bodyLines) {
        bodyLines.mapNotNull { ln ->
            val cleaned = ln.replace(Regex("^\\d+\\.\\s*"), "").replace("**", "").trim()
            if (cleaned.contains("->")) {
                cleaned.substringBefore("->").trim() to cleaned.substringAfter("->").trim()
            } else {
                null
            }
        }
    }
    val nonQaNotes = remember(bodyLines) {
        bodyLines.filterNot { it.contains("->") }.map { it.replace("**", "").trim() }
    }
    val headerLabel = if (qaPairs.isNotEmpty()) {
        val count = qaPairs.size
        "Responded to $count ${if (count == 1) "question" else "questions"}"
    } else {
        "Skipped interview"
    }
    val previewLine = qaPairs.firstOrNull()?.first ?: nonQaNotes.firstOrNull().orEmpty()
    var expanded by remember(rawContent, actionLabel != null) { mutableStateOf(actionLabel != null) }

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (c.isDark) Color(0xFF141824) else Color(0xFFF0F4FC),
            border = BorderStroke(1.dp, if (c.isDark) Color(0xFF252D42) else c.borderStrong.copy(alpha = 0.7f)),
            modifier = Modifier
                .widthIn(min = 210.dp, max = 310.dp)
                .fillMaxWidth(0.82f)
                .clip(RoundedCornerShape(18.dp))
                .clickable(enabled = qaPairs.isNotEmpty() || nonQaNotes.isNotEmpty()) { expanded = !expanded }
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = headerLabel,
                            color = c.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!expanded && previewLine.isNotBlank()) {
                            Text(
                                text = previewLine,
                                color = c.textMuted,
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                lineHeight = 16.sp
                            )
                        }
                    }
                    CodeGramSvgIcon(
                        resId = if (expanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down,
                        contentDescription = if (expanded) "Collapse" else "Expand",
                        size = 17.dp,
                        tint = c.textMuted
                    )
                }
                AnimatedVisibility(visible = expanded && (qaPairs.isNotEmpty() || nonQaNotes.isNotEmpty())) {
                    Column(
                        modifier = Modifier.padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        qaPairs.forEach { (question, answer) ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = question,
                                    color = c.textPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    lineHeight = 17.sp
                                )
                                Text(
                                    text = answer,
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 16.5.sp
                                )
                            }
                        }
                        nonQaNotes.forEach { note ->
                            Text(
                                text = note,
                                color = c.textMuted,
                                fontSize = 12.sp,
                                lineHeight = 16.5.sp
                            )
                        }
                    }
                }
                if (!actionLabel.isNullOrBlank() && onAction != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    SapphirePillButton(
                        text = actionLabel,
                        height = 40.dp,
                        onClick = onAction
                    )
                }
            }
        }
    }
}

/**
 * Clean, deduplicated in-chat deliverable CardView with ONLY two action buttons:
 * Open / Preview and Download (plus 1-tap Open Live Preview for HTML website builds).
 */
@Composable
fun DeliverableFileCardView(
    deliverable: DeliverableFile,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onOpenLivePreview: (() -> Unit)? = null
) {
    val c = CodeGramThemeTokens.colors
    val iconRes = when (deliverable.category) {
        DeliverableCategory.APKS -> R.drawable.ic_download
        DeliverableCategory.PROMPTS -> R.drawable.ic_code
        DeliverableCategory.DOCS -> if (deliverable.isHtmlPreviewable) R.drawable.ic_browser_code else R.drawable.ic_file_code
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (c.isDark) Color(0xFF101521) else c.card,
        border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.75f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.accent.copy(alpha = if (c.isDark) 0.14f else 0.10f)),
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(iconRes, deliverable.category.label, size = 18.dp, tint = c.accent)
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = deliverable.fileName,
                        color = c.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${GitHubCiAutomation.formatFileSize(deliverable.sizeBytes)} · ${deliverable.savedRelativePath}",
                        color = c.textMuted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.chip,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .pressScaleAnimation(pressedScale = 0.97f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onOpen)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_code, null, size = 14.dp, tint = c.textPrimary)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open", color = c.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f),
                    border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .pressScaleAnimation(pressedScale = 0.97f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onDownload)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_download, null, size = 14.dp, tint = c.accent)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Download", color = c.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (deliverable.isHtmlPreviewable && onOpenLivePreview != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.accent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .pressScaleAnimation(pressedScale = 0.97f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onOpenLivePreview)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_browser_code, null, size = 14.dp, tint = Color.White)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open Live Preview", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
