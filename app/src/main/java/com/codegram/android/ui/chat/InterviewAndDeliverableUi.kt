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
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.DeliverableCategory
import com.codegram.android.data.DeliverableFile
import com.codegram.android.data.GitHubCiAutomation
import com.codegram.android.data.InterviewParser
import com.codegram.android.data.InterviewWizardState
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Style 3 (Minimal Pro Editorial) Adaptive Bottom-Sheet Interview Wizard.
 * - Minimal drag handle, left Back chevron (hidden on step 1), uppercase STEP X OF Y kicker, right Skip all link
 * - Large bold question above hairline-divided borderless option rows (sapphire text + trailing vector check)
 * - Preserves selected options and custom input when stepping Back to revisit earlier questions
 * - Clean custom input above full-width pill-shaped primary gradient Next Question / Confirm & Build CTA
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdaptiveInterviewBottomSheet(
    wizardState: InterviewWizardState,
    onSubmitAnswer: (selectedOptions: List<String>, customText: String) -> Unit,
    onStepBack: (selectedOptions: List<String>, customText: String) -> Unit = { _, _ -> },
    onSkipAndBuildNow: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val q = wizardState.currentQuestion ?: return

    val savedAnswer = wizardState.answerFor(q.id)
    var selected by remember(q.id, wizardState.currentIndex) {
        mutableStateOf(savedAnswer?.selectedOptions.orEmpty())
    }
    var customText by remember(q.id, wizardState.currentIndex) {
        mutableStateOf(savedAnswer?.customText.orEmpty())
    }
    var isInputFocused by remember { mutableStateOf(false) }

    val progress by animateFloatAsState(
        targetValue = wizardState.progressFraction,
        animationSpec = tween(260),
        label = "interviewProgress"
    )
    val canAdvance = selected.isNotEmpty() || customText.isNotBlank() || q.options.isEmpty()
    val canGoBack = wizardState.currentIndex > 0

    val stepNumber = (wizardState.currentIndex + 1).coerceAtMost(wizardState.totalQuestions.coerceAtLeast(1))
    val stepKicker = "STEP $stepNumber OF ${wizardState.totalQuestions}"
    val ctaLabel = if (wizardState.isLastQuestion) "Confirm & Build" else "Next Question"

    val sheetBg = if (c.isDark) Color(0xFF060910) else Color(0xFFFFFFFF)
    val handleColor = if (c.isDark) Color(0xFF2B364E) else Color(0xFFCBD5E1)
    val dividerColor = if (c.isDark) Color(0xFF1A2233) else Color(0xFFE2E8F0)
    val sapphireText = if (c.isDark) Color(0xFF60A5FA) else Color(0xFF1D4ED8)
    val kickerColor = if (c.isDark) Color(0xFF7CA7F5) else Color(0xFF2563EB)
    val backBg = if (c.isDark) Color(0xFF101727) else Color(0xFFF1F5F9)
    val inputBg = if (c.isDark) Color(0xFF0D1322) else Color(0xFFF5F8FC)
    val primaryGradient = Brush.horizontalGradient(
        colors = if (c.isDark) {
            listOf(Color(0xFF1E3A8A), Color(0xFF2563EB), Color(0xFF3B82F6))
        } else {
            listOf(Color(0xFF1E3A8A), Color(0xFF2563EB))
        }
    )
    val disabledBg = if (c.isDark) Color(0xFF131A29) else Color(0xFFE2E8F0)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetBg,
        contentColor = c.textPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(handleColor)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 22.dp)
                .padding(top = 6.dp, bottom = 24.dp)
        ) {
            // Minimal Editorial Header: Back chevron (hidden on step 1) | dead-center STEP X OF Y | Skip all
            Box(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(36.dp)
                        .alpha(if (canGoBack) 1f else 0f)
                        .clip(CircleShape)
                        .background(backBg)
                        .clickable(enabled = canGoBack) { onStepBack(selected, customText) },
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_chevron_left,
                        contentDescription = "Previous question",
                        size = 18.dp,
                        tint = c.textPrimary
                    )
                }

                Text(
                    text = stepKicker,
                    color = kickerColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.4.sp,
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.Center)
                )

                Text(
                    text = "Skip all",
                    color = c.textMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onSkipAndBuildNow)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Hairline editorial progress track
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .clip(CircleShape)
                    .background(dividerColor)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress.coerceIn(0.05f, 1f))
                        .height(2.dp)
                        .clip(CircleShape)
                        .background(sapphireText)
                )
            }

            Spacer(modifier = Modifier.height(22.dp))

            // Scrollable editorial question + hairline-divided borderless option rows
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                AnimatedContent(
                    targetState = wizardState.currentIndex,
                    transitionSpec = {
                        val forward = targetState >= initialState
                        val enterOffset: (Int) -> Int = { if (forward) it / 5 else -it / 5 }
                        val exitOffset: (Int) -> Int = { if (forward) -it / 5 else it / 5 }
                        (slideInHorizontally(tween(220), enterOffset) + fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally(tween(180), exitOffset) + fadeOut(tween(140)))
                    },
                    label = "interviewQuestionStep"
                ) { stepIdx ->
                    val activeQ = wizardState.spec.questions.getOrNull(stepIdx) ?: return@AnimatedContent
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = activeQ.text,
                            color = c.textPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 29.sp,
                            letterSpacing = (-0.3).sp
                        )
                        if (activeQ.multiSelect) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Select all that apply",
                                color = c.textMuted,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Normal
                            )
                        }

                        if (activeQ.options.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(18.dp))
                            val stepSelected = if (stepIdx == wizardState.currentIndex) {
                                selected
                            } else {
                                wizardState.answerFor(activeQ.id)?.selectedOptions.orEmpty()
                            }
                            activeQ.options.forEachIndexed { idx, option ->
                                val isChosen = option in stepSelected
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = stepIdx == wizardState.currentIndex) {
                                            selected = if (activeQ.multiSelect) {
                                                if (isChosen) selected - option else selected + option
                                            } else {
                                                listOf(option)
                                            }
                                        }
                                        .padding(vertical = 15.dp, horizontal = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = option,
                                        color = if (isChosen) sapphireText else c.textPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = if (isChosen) FontWeight.SemiBold else FontWeight.Normal,
                                        lineHeight = 21.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (isChosen) {
                                        CodeGramSvgIcon(
                                            resId = R.drawable.ic_check,
                                            contentDescription = "Selected",
                                            size = 18.dp,
                                            tint = sapphireText
                                        )
                                    } else {
                                        Spacer(modifier = Modifier.size(18.dp))
                                    }
                                }
                                if (idx < activeQ.options.lastIndex) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(1.dp)
                                            .background(dividerColor)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (q.allowCustom) {
                Spacer(modifier = Modifier.height(18.dp))
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                            .background(inputBg)
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (customText.isEmpty()) {
                            Text(
                                text = q.placeholder.ifBlank { "Type your own answer..." },
                                color = c.textMuted,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = customText,
                            onValueChange = { customText = it },
                            singleLine = true,
                            textStyle = TextStyle(color = c.textPrimary, fontSize = 14.5.sp),
                            cursorBrush = SolidColor(sapphireText),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { isInputFocused = it.isFocused }
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(if (isInputFocused) 2.dp else 1.dp)
                            .background(if (isInputFocused) sapphireText else dividerColor)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Full-width pill-shaped primary gradient CTA button
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .pressScaleAnimation(pressedScale = if (canAdvance) 0.985f else 1f)
                    .clip(CircleShape)
                    .then(
                        if (canAdvance) {
                            Modifier.background(primaryGradient)
                        } else {
                            Modifier.background(disabledBg)
                        }
                    )
                    .clickable(enabled = canAdvance) {
                        onSubmitAnswer(selected, customText)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = ctaLabel,
                    color = if (canAdvance) Color.White else c.textMuted.copy(alpha = 0.7f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.2.sp
                )
            }
        }
    }
}

/**
 * Short inline error rendered when a completed assistant message contained an invalid
 * `codegram-interview` JSON block (raw JSON stays hidden from the chat bubble) with a
 * working Retry button that regenerates the questions, plus a safe skip action.
 */
@Composable
fun InterviewFallbackActionCard(
    onRetry: () -> Unit,
    onSkipAndBuild: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val errorTint = if (c.isDark) Color(0xFFF87171) else Color(0xFFDC2626)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (c.isDark) Color(0xFF0E1528) else c.card,
        border = BorderStroke(1.dp, errorTint.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CodeGramSvgIcon(
                    resId = R.drawable.ic_error_circle,
                    contentDescription = null,
                    size = 16.dp,
                    tint = errorTint
                )
                Text(
                    text = "Questions could not be loaded",
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                text = "The interview data was invalid. Retry to generate the questions again.",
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
                        .clickable(onClick = onRetry)
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Retry",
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
