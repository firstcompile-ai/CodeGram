package com.codegram.android.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.codegram.android.R
import com.codegram.android.data.StepStatus
import com.codegram.android.data.SubagentTaskInfo
import com.codegram.android.data.SubagentTrackingLogic
import com.codegram.android.data.TaskChecklistItem
import com.codegram.android.data.ToolStep
import com.codegram.android.data.UnifiedDiffFile
import com.codegram.android.data.UnifiedDiffSummary
import com.codegram.android.data.UnifiedLineKind
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.formatDurationSec
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.LocalCodeGramReduceMotion
import kotlinx.coroutines.delay
import java.util.Locale

private val AmberColor = Color(0xFFF59E0B)
private val EmeraldCheckColor = Color(0xFF10B981)
private val SoftErrorRed = Color(0xFFEF4444)

/** Formats live elapsed duration in tenths of a second (e.g. `0.1s`, `1.4s`, `12.8s`). */
fun formatLiveElapsedTenths(durationMs: Long): String {
    val safe = durationMs.coerceAtLeast(0L)
    return String.format(Locale.US, "%.1fs", safe / 1000.0)
}
private val EmeraldLineBg = Color(0xFF0B2E22)
private val EmeraldLineText = Color(0xFF6EE7B7)
private val CrimsonLineBg = Color(0xFF33141B)
private val CrimsonLineText = Color(0xFFFCA5A5)

/**
 * Docked Task Checklist Pill directly above the composer when an agent emits a multi-step plan.
 */
@Composable
fun DockedTaskChecklistPill(
    items: List<TaskChecklistItem>,
    isRunning: Boolean,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) return
    val c = CodeGramThemeTokens.colors
    var expanded by remember { mutableStateOf(false) }
    val doneCount = items.count { it.done }
    val current = items.firstOrNull { it.active } ?: items.last()

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (c.isDark) Color(0xFF141824) else c.card,
        border = BorderStroke(1.dp, if (c.isDark) Color(0xFF253048) else c.borderStrong),
        modifier = modifier
            .fillMaxWidth()
            .pressScaleAnimation(pressedScale = 0.985f)
            .clickable { expanded = !expanded }
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isRunning && doneCount < items.size) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), color = c.accent, strokeWidth = 2.dp)
                } else {
                    CodeGramSvgIcon(R.drawable.ic_check_circle, null, size = 15.dp, tint = c.success)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = current.label,
                    color = c.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "$doneCount/${items.size}",
                    color = c.accent,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.width(4.dp))
                CodeGramSvgIcon(
                    resId = if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right,
                    contentDescription = null,
                    size = 15.dp,
                    tint = c.textMuted
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    items.forEach { item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            when {
                                item.done -> CodeGramSvgIcon(R.drawable.ic_check, null, size = 14.dp, tint = c.success)
                                item.active && isRunning -> CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    color = c.accent,
                                    strokeWidth = 1.8.dp
                                )
                                else -> Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .border(1.5.dp, c.textMuted.copy(alpha = 0.6f), CircleShape)
                                )
                            }
                            Spacer(modifier = Modifier.width(9.dp))
                            Text(
                                text = item.label,
                                color = when {
                                    item.active -> c.textPrimary
                                    item.done -> c.textMuted
                                    else -> c.textMuted
                                },
                                fontSize = 12.5.sp,
                                fontWeight = if (item.active) FontWeight.SemiBold else FontWeight.Normal,
                                textDecoration = if (item.done) TextDecoration.LineThrough else TextDecoration.None,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Full "Turn activity" Bottom Sheet with vertical timeline, expandable thinking & sh command cards.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TurnActivityBottomSheet(
    steps: List<ToolStep>,
    onExpandOutput: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var expandedStepId by remember { mutableStateOf<String?>(null) }
    val scrollState = rememberScrollState()
    val runningIndex = steps.indexOfLast { it.status == StepStatus.RUNNING }
    val hasRunningStep = runningIndex >= 0

    // Gently auto-scroll to newest arriving / running step.
    LaunchedEffect(steps.size, runningIndex) {
        if (steps.isNotEmpty() && (hasRunningStep || steps.size > 1)) {
            delay(80L)
            scrollState.animateScrollTo(scrollState.maxValue, animationSpec = tween(280))
        }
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
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text("Turn activity", color = c.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    val runningCount = steps.count { it.status == StepStatus.RUNNING }
                    val subtitle = when {
                        runningCount == 1 -> "1 step running"
                        runningCount > 1 -> "$runningCount steps running"
                        steps.size == 1 -> "1 step"
                        else -> "${steps.size} steps"
                    }
                    Text(
                        text = subtitle,
                        color = if (runningCount > 0) c.accent else c.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Text(
                    text = "Done",
                    color = c.accent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .pressScaleAnimation()
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                steps.forEachIndexed { idx, step ->
                    val isCommand = step.label.contains("command", true) ||
                        step.label.contains("run", true) ||
                        step.label.contains("bash", true) ||
                        step.exitCode != null
                    val isThinking = step.label.contains("think", true) || step.label.contains("reason", true)
                    val isExpanded = expandedStepId == step.id
                    val isRunning = step.status == StepStatus.RUNNING
                    val iconRes = when {
                        step.status == StepStatus.DONE && !isCommand && !isThinking -> R.drawable.ic_check
                        isCommand -> R.drawable.ic_terminal
                        step.label.contains("edit", true) -> R.drawable.ic_file_code
                        step.label.contains("view", true) || step.label.contains("read", true) -> R.drawable.ic_code
                        else -> R.drawable.ic_sparkle
                    }

                    // Subtle entrance animation for newly arriving steps
                    var appeared by remember(step.id) { mutableStateOf(false) }
                    LaunchedEffect(step.id) { appeared = true }
                    val enterAlpha by animateFloatAsState(
                        targetValue = if (appeared) 1f else 0f,
                        animationSpec = tween(220),
                        label = "stepAlpha"
                    )
                    val enterShiftPx by animateFloatAsState(
                        targetValue = if (appeared) 0f else 18f,
                        animationSpec = tween(240),
                        label = "stepShift"
                    )

                    // Live ticking elapsed timer while active (0.1s, 1.4s, 12.8s...)
                    var liveElapsedMs by remember(step.id) { mutableLongStateOf(step.durationMs.coerceAtLeast(0L)) }
                    LaunchedEffect(step.id, step.status) {
                        if (step.status == StepStatus.RUNNING) {
                            val origin = System.currentTimeMillis() - step.durationMs.coerceAtLeast(0L)
                            while (true) {
                                liveElapsedMs = (System.currentTimeMillis() - origin).coerceAtLeast(0L)
                                delay(100L)
                            }
                        } else {
                            liveElapsedMs = step.durationMs.coerceAtLeast(0L)
                        }
                    }

                    // Smooth border/background transitions when status changes
                    val cardBorderColor by animateColorAsState(
                        targetValue = when (step.status) {
                            StepStatus.RUNNING -> c.accent.copy(alpha = 0.62f)
                            StepStatus.ERROR -> SoftErrorRed.copy(alpha = 0.45f)
                            StepStatus.STOPPED -> c.border
                            StepStatus.DONE -> c.border
                        },
                        animationSpec = tween(240),
                        label = "stepBorderColor"
                    )
                    val cardBgColor by animateColorAsState(
                        targetValue = when (step.status) {
                            StepStatus.ERROR -> SoftErrorRed.copy(alpha = if (c.isDark) 0.10f else 0.06f)
                            else -> c.card
                        },
                        animationSpec = tween(240),
                        label = "stepBgColor"
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                alpha = enterAlpha
                                translationY = enterShiftPx
                            },
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(30.dp)) {
                            Box(
                                modifier = Modifier.size(30.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isRunning) {
                                    ActiveStepRotatingRing(color = c.accent)
                                }
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when (step.status) {
                                                StepStatus.DONE -> EmeraldCheckColor.copy(alpha = if (c.isDark) 0.14f else 0.12f)
                                                StepStatus.ERROR -> SoftErrorRed.copy(alpha = if (c.isDark) 0.16f else 0.12f)
                                                else -> c.chip
                                            }
                                        )
                                        .border(
                                            1.dp,
                                            when (step.status) {
                                                StepStatus.DONE -> EmeraldCheckColor.copy(alpha = 0.45f)
                                                StepStatus.ERROR -> SoftErrorRed.copy(alpha = 0.45f)
                                                else -> c.border
                                            },
                                            CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CodeGramSvgIcon(
                                        resId = if (step.status == StepStatus.DONE) R.drawable.ic_check else iconRes,
                                        contentDescription = null,
                                        size = 12.5.dp,
                                        tint = when (step.status) {
                                            StepStatus.ERROR -> SoftErrorRed
                                            StepStatus.RUNNING -> c.accent
                                            StepStatus.STOPPED -> c.textMuted
                                            StepStatus.DONE -> EmeraldCheckColor
                                        }
                                    )
                                }
                            }
                            if (idx < steps.lastIndex) {
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .height(if (isExpanded) 80.dp else 18.dp)
                                        .background(if (isRunning) c.accent.copy(alpha = 0.35f) else c.border)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = cardBgColor,
                                border = BorderStroke(1.dp, cardBorderColor),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        expandedStepId = if (isExpanded) null else step.id
                                    }
                            ) {
                                Column {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = step.label,
                                            color = c.textPrimary,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        when (step.status) {
                                            StepStatus.RUNNING -> {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Text(
                                                        text = formatLiveElapsedTenths(liveElapsedMs),
                                                        color = c.accent,
                                                        fontSize = 11.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                    StatusBadge("Running", c.accent)
                                                }
                                            }
                                            StepStatus.ERROR -> StatusBadge("Failed", SoftErrorRed)
                                            StepStatus.STOPPED -> StatusBadge("Stopped", c.textMuted)
                                            StepStatus.DONE -> if (step.durationMs > 0L) {
                                                Text(
                                                    text = formatDurationSec(step.durationMs),
                                                    color = c.textMuted,
                                                    fontSize = 11.5.sp,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            }
                                        }
                                    }
                                    // Slim indeterminate shimmer bar pinned along bottom edge of active step
                                    if (isRunning) {
                                        ActiveStepShimmerBar(color = c.accent)
                                    }
                                }
                            }

                            AnimatedVisibility(visible = isExpanded) {
                                val fullBody = remember(step) {
                                    buildString {
                                        if (step.command.isNotBlank()) {
                                            appendLine("Command / Target:")
                                            appendLine(step.command)
                                        }
                                        if (step.cwd.isNotBlank()) {
                                            appendLine("Working dir: ${step.cwd}")
                                        }
                                        if (step.exitCode != null) {
                                            appendLine("Exit code: ${step.exitCode}")
                                        }
                                        if (step.output.isNotBlank()) {
                                            appendLine()
                                            appendLine("Output:")
                                            appendLine(step.output)
                                        }
                                        if (step.diffText.isNotBlank()) {
                                            appendLine()
                                            appendLine("Diff:")
                                            appendLine(step.diffText)
                                        }
                                        if (step.detail.isNotBlank() && step.output.isBlank()) {
                                            append(step.detail)
                                        }
                                    }.trim()
                                }
                                if (isCommand || step.command.isNotBlank() || step.output.isNotBlank() || step.diffText.isNotBlank()) {
                                    CommandDetailCard(
                                        title = step.label,
                                        body = fullBody.ifBlank { step.label },
                                        onExpand = { onExpandOutput(step.label, fullBody.ifBlank { step.label }) }
                                    )
                                } else if (isThinking || step.detail.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = c.diffBg,
                                        border = BorderStroke(1.dp, c.border),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 6.dp)
                                    ) {
                                        Text(
                                            text = step.detail.ifBlank { "Step completed." },
                                            color = c.textMuted,
                                            fontSize = 12.5.sp,
                                            lineHeight = 18.sp,
                                            modifier = Modifier.padding(12.dp)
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

@Composable
private fun ActiveStepRotatingRing(color: Color) {
    val infinite = rememberInfiniteTransition(label = "activeStepRing")
    val ringAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1250, easing = LinearEasing), RepeatMode.Restart),
        label = "ringAngle"
    )
    val ringPulse by infinite.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        label = "ringPulse"
    )
    Canvas(modifier = Modifier.size(30.dp)) {
        val strokePx = 2.dp.toPx()
        drawCircle(
            color = color.copy(alpha = 0.18f * ringPulse),
            style = Stroke(width = strokePx)
        )
        drawArc(
            color = color.copy(alpha = ringPulse),
            startAngle = ringAngle,
            sweepAngle = 230f,
            useCenter = false,
            topLeft = Offset(strokePx / 2f, strokePx / 2f),
            size = Size(size.width - strokePx, size.height - strokePx),
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
    }
}

@Composable
private fun ActiveStepShimmerBar(color: Color) {
    val infinite = rememberInfiniteTransition(label = "activeStepBar")
    val shimmerShift by infinite.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(tween(1350, easing = LinearEasing), RepeatMode.Restart),
        label = "barShift"
    )
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp)
    ) {
        drawRect(color = color.copy(alpha = 0.14f))
        val startX = shimmerShift * size.width
        val span = size.width * 0.42f
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    color,
                    color.copy(alpha = 0.45f),
                    Color.Transparent
                ),
                startX = startX - span,
                endX = startX + span
            )
        )
    }
}

@Composable
private fun StatusBadge(label: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun CommandDetailCard(
    title: String,
    body: String,
    onExpand: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500L)
            copied = false
        }
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF0A0D14),
        border = BorderStroke(1.dp, Color(0xFF1F2636)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF131823))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("sh", color = c.textMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable {
                            clipboard.setText(AnnotatedString(body))
                            copied = true
                        }
                    ) {
                        CodeGramSvgIcon(
                            resId = if (copied) R.drawable.ic_check else R.drawable.ic_copy,
                            contentDescription = "Copy",
                            size = 13.dp,
                            tint = if (copied) c.success else c.textMuted
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (copied) "Copied" else "Copy",
                            color = if (copied) c.success else c.textMuted,
                            fontSize = 11.sp
                        )
                    }
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_expand,
                        contentDescription = "Expand",
                        size = 14.dp,
                        tint = c.textMuted,
                        modifier = Modifier.clickable(onClick = onExpand)
                    )
                }
            }
            Text(
                text = body.ifBlank { title },
                color = Color(0xFFD6DEEB),
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(10.dp)
            )
        }
    }
}

/**
 * Active Conversation top-right overflow popup with all 8 real actions.
 */
@Composable
fun ConversationOverflowPopup(
    changedFilesCount: Int,
    isPinned: Boolean,
    isArchived: Boolean,
    onReviewChanges: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenSubagents: () -> Unit,
    onReconnectStream: () -> Unit,
    onRename: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (c.isDark) Color(0xFF161922) else c.card,
            border = BorderStroke(1.dp, if (c.isDark) Color(0xFF282E40) else c.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                OverflowRow(R.drawable.ic_code, "Review Changes", onClick = { onDismiss(); onReviewChanges() })
                OverflowRow(R.drawable.ic_file_code, "Files ($changedFilesCount)", onClick = { onDismiss(); onOpenFiles() })
                OverflowRow(R.drawable.ic_layers, "Subagents", onClick = { onDismiss(); onOpenSubagents() })
                OverflowRow(R.drawable.ic_refresh, "Reconnect Stream", onClick = { onDismiss(); onReconnectStream() })
                Box(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(c.border))
                OverflowRow(R.drawable.ic_new_chat, "Rename", onClick = { onDismiss(); onRename() })
                OverflowRow(R.drawable.ic_pin, if (isPinned) "Unpin" else "Pin", onClick = { onDismiss(); onTogglePin() })
                OverflowRow(R.drawable.ic_archive, if (isArchived) "Unarchive" else "Archive", onClick = { onDismiss(); onToggleArchive() })
                OverflowRow(R.drawable.ic_trash, "Delete", tint = c.danger, onClick = { onDismiss(); onDelete() })
            }
        }
    }
}

@Composable
private fun OverflowRow(
    iconRes: Int,
    label: String,
    tint: Color? = null,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val color = tint ?: c.textPrimary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CodeGramSvgIcon(iconRes, null, size = 18.dp, tint = color)
        Spacer(modifier = Modifier.width(12.dp))
        Text(label, color = color, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun RenameConversationDialog(
    initialTitle: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var text by remember(initialTitle) { mutableStateOf(initialTitle) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Rename Conversation", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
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
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        textStyle = TextStyle(color = c.textPrimary, fontSize = 14.5.sp),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        "Cancel",
                        color = c.textMuted,
                        fontSize = 14.sp,
                        modifier = Modifier.clickable(onClick = onDismiss).padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                    Text(
                        "Save",
                        color = if (text.isNotBlank()) c.accent else c.textMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clickable(enabled = text.isNotBlank()) { onSave(text.trim()); onDismiss() }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun DeleteConversationDialog(
    title: String,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.danger.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Delete Conversation?", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "\"$title\" and all its local messages will be permanently removed.",
                    color = c.textMuted,
                    fontSize = 13.5.sp
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        "Cancel",
                        color = c.textMuted,
                        fontSize = 14.sp,
                        modifier = Modifier.clickable(onClick = onDismiss).padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                    Text(
                        "Delete Conversation",
                        color = c.danger,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clickable { onConfirmDelete(); onDismiss() }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

/**
 * Full-Screen "Review Changes" Unified Diff Viewer.
 */
@Composable
fun ReviewChangesFullScreen(
    summary: UnifiedDiffSummary,
    onViewFile: (String) -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (c.isDark) Color(0xFF000000) else c.canvasTop)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (c.isDark) Color(0xFF0B0D14) else c.card)
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 22.dp, tint = c.textPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Review Changes", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${summary.files.size} ${if (summary.files.size == 1) "file" else "files"} changed",
                            color = c.textMuted,
                            fontSize = 12.sp
                        )
                        Text("+${summary.totalAdded}", color = EmeraldLineText, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        Text("-${summary.totalRemoved}", color = CrimsonLineText, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border))

            if (summary.files.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CodeGramSvgIcon(R.drawable.ic_code, null, size = 36.dp, tint = c.textMuted)
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("No changes recorded yet.", color = c.textMuted, fontSize = 14.sp)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(summary.files, key = { it.filePath }) { file ->
                        UnifiedDiffFileCard(file = file, onViewFile = { onViewFile(file.filePath) })
                    }
                }
            }
        }
    }
}

@Composable
private fun UnifiedDiffFileCard(
    file: UnifiedDiffFile,
    onViewFile: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var expanded by remember { mutableStateOf(true) }
    val baseName = file.filePath.substringAfterLast('/')

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (c.isDark) Color(0xFF0D1017) else c.card,
        border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.card)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(baseName, color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(file.filePath, color = c.textMuted, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Surface(shape = RoundedCornerShape(6.dp), color = c.chip, modifier = Modifier.padding(end = 8.dp)) {
                    Text(file.statusLabel, color = c.accent, fontSize = 10.5.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
                Text("+${file.added} ", color = EmeraldLineText, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                Text("-${file.removed}", color = CrimsonLineText, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
            }

            AnimatedVisibility(visible = expanded) {
                Column {
                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 4.dp)
                    ) {
                        file.lines.forEach { dLine ->
                            val bg = when (dLine.kind) {
                                UnifiedLineKind.ADDED -> EmeraldLineBg
                                UnifiedLineKind.REMOVED -> CrimsonLineBg
                                UnifiedLineKind.HUNK -> Color(0xFF151C2C)
                                UnifiedLineKind.CONTEXT -> Color.Transparent
                            }
                            val fg = when (dLine.kind) {
                                UnifiedLineKind.ADDED -> EmeraldLineText
                                UnifiedLineKind.REMOVED -> CrimsonLineText
                                UnifiedLineKind.HUNK -> c.accent
                                UnifiedLineKind.CONTEXT -> c.textMuted
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(bg)
                                    .padding(horizontal = 10.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val oldStr = dLine.oldLineNum?.toString()?.padStart(3, ' ') ?: "   "
                                val newStr = dLine.newLineNum?.toString()?.padStart(3, ' ') ?: "   "
                                Text(
                                    text = if (dLine.kind == UnifiedLineKind.HUNK) "       " else "$oldStr $newStr",
                                    color = c.textMuted.copy(alpha = 0.55f),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(end = 10.dp)
                                )
                                Text(text = dLine.text, color = fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onViewFile)
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("View File", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/**
 * Full-Screen Syntax-Highlighted File Viewer with real KB size & Share/Export action.
 */
@Composable
fun SyntaxFileViewerFullScreen(
    filePath: String,
    content: String,
    onShare: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val baseName = filePath.substringAfterLast('/')
    val ext = baseName.substringAfterLast('.', "txt")
    val kbSize = remember(content) {
        String.format(Locale.US, "%.1f KB", content.toByteArray(Charsets.UTF_8).size / 1024.0)
    }
    val lines = remember(content) { content.lines() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (c.isDark) Color(0xFF000000) else c.canvasTop)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (c.isDark) Color(0xFF0B0D14) else c.card)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 22.dp, tint = c.textPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(baseName, color = c.textPrimary, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("$kbSize · $filePath", color = c.textMuted, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onShare) {
                    CodeGramSvgIcon(R.drawable.ic_share, "Share file", size = 20.dp, tint = c.accent)
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border))
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp)
            ) {
                lines.forEachIndexed { idx, line ->
                    val highlighted = remember(line, ext, c.isDark) {
                        SyntaxHighlighter.highlight(line, ext, c.isDark)
                    }
                    Row(modifier = Modifier.padding(vertical = 1.dp)) {
                        Text(
                            text = "${idx + 1}".padStart(4, ' '),
                            color = c.textMuted.copy(alpha = 0.55f),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(end = 12.dp)
                        )
                        Text(text = highlighted, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationFilesBottomSheet(
    files: List<String>,
    onOpenFile: (String) -> Unit,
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
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SheetHeaderRow("Files (${files.size})", "Created or modified in this conversation", onDismiss)
            if (files.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_file_code, null, size = 34.dp, tint = c.textMuted)
                    Text("No Files Yet", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("Files created appear here.", color = c.textMuted, fontSize = 13.sp)
                }
            } else {
                files.forEach { path ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressScaleAnimation(pressedScale = 0.98f)
                            .clickable { onDismiss(); onOpenFile(path) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_file_code, null, size = 17.dp, tint = c.accent)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(path, color = c.textPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            CodeGramSvgIcon(R.drawable.ic_chevron_right, null, size = 15.dp, tint = c.textMuted)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubagentsBottomSheet(
    subagents: List<SubagentTaskInfo>,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val reduceMotion = LocalCodeGramReduceMotion.current
    val runningCount = remember(subagents) { SubagentTrackingLogic.activeCount(subagents) }
    val subtitle = when {
        subagents.isEmpty() -> "Active and completed sub-tasks"
        runningCount > 0 -> "$runningCount running · ${subagents.size} total"
        else -> "${subagents.size} completed sub-task${if (subagents.size == 1) "" else "s"}"
    }
    var expandedId by remember { mutableStateOf<String?>(null) }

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
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SheetHeaderRow("Subagents", subtitle, onDismiss)
            if (subagents.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_layers, null, size = 34.dp, tint = c.textMuted)
                    Text("No Active Subagents", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("Delegated agy sub-tasks will appear here live.", color = c.textMuted, fontSize = 13.sp)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items = subagents, key = { it.id }) { s ->
                        val isExpanded = expandedId == s.id
                        val hasDetails = s.promptPreview.isNotBlank() || s.lastOutput.isNotBlank() || s.childId.isNotBlank()
                        val slateStopped = if (c.isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
                        val statusColor = when (s.status) {
                            StepStatus.RUNNING -> c.accent
                            StepStatus.DONE -> EmeraldCheckColor
                            StepStatus.ERROR -> SoftErrorRed
                            StepStatus.STOPPED -> slateStopped
                        }
                        val statusLabel = when (s.status) {
                            StepStatus.RUNNING -> "Running"
                            StepStatus.DONE -> "Done"
                            StepStatus.ERROR -> "Failed"
                            StepStatus.STOPPED -> "Stopped"
                        }
                        val cardBg = if (s.status == StepStatus.RUNNING) {
                            if (c.isDark) Color(0xFF10245A).copy(alpha = 0.45f) else Color(0xFFEFF6FF)
                        } else {
                            if (c.isDark) Color(0xFF0E1320) else c.chip.copy(alpha = 0.45f)
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = cardBg,
                            border = BorderStroke(
                                1.dp,
                                if (s.status == StepStatus.RUNNING) c.accent.copy(alpha = 0.45f) else c.border
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateContentSize(tween(if (reduceMotion) 0 else 180, easing = FastOutSlowInEasing))
                                .let { base ->
                                    if (hasDetails) base.clickable { expandedId = if (isExpanded) null else s.id } else base
                                }
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    SubagentStatusBadgeIcon(
                                        status = s.status,
                                        accentColor = c.accent,
                                        stoppedTint = slateStopped,
                                        reduceMotion = reduceMotion
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = s.role,
                                            color = c.textPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = statusLabel,
                                                color = statusColor,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            if (s.typeName.isNotBlank()) {
                                                Text(
                                                    text = s.typeName,
                                                    color = c.textMuted,
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (s.toolCount > 0) {
                                                Text(
                                                    text = "${s.toolCount} tool${if (s.toolCount == 1) "" else "s"}",
                                                    color = c.textMuted,
                                                    fontSize = 11.sp,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            }
                                        }
                                    }
                                    if (hasDetails) {
                                        val rot by animateFloatAsState(
                                            targetValue = if (isExpanded) 180f else 0f,
                                            animationSpec = tween(if (reduceMotion) 0 else 180),
                                            label = "subagent_chevron"
                                        )
                                        CodeGramSvgIcon(
                                            resId = R.drawable.ic_chevron_down,
                                            contentDescription = if (isExpanded) "Collapse" else "Expand",
                                            size = 15.dp,
                                            tint = c.textMuted,
                                            modifier = Modifier.graphicsLayer { rotationZ = rot }
                                        )
                                    }
                                }
                                val previewLine = if (s.status == StepStatus.RUNNING && s.activeTool.isNotBlank()) {
                                    s.activeTool
                                } else {
                                    s.summary
                                }
                                if (previewLine.isNotBlank()) {
                                    Text(
                                        text = previewLine,
                                        color = if (s.status == StepStatus.RUNNING) c.textPrimary.copy(alpha = 0.88f) else c.textMuted,
                                        fontSize = 12.5.sp,
                                        maxLines = if (isExpanded) 4 else 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (isExpanded) {
                                    if (s.promptPreview.isNotBlank()) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (c.isDark) Color(0xFF070A12) else c.card,
                                            border = BorderStroke(1.dp, c.border.copy(alpha = 0.7f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text("Task", color = c.textMuted, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                                                Text(s.promptPreview, color = c.textPrimary, fontSize = 12.sp, lineHeight = 16.sp)
                                            }
                                        }
                                    }
                                    if (s.lastOutput.isNotBlank() && s.lastOutput != previewLine) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (c.isDark) Color(0xFF070A12) else c.card,
                                            border = BorderStroke(1.dp, c.border.copy(alpha = 0.7f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text("Latest Output", color = c.textMuted, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                                                Text(
                                                    s.lastOutput,
                                                    color = c.textMuted,
                                                    fontSize = 11.5.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    lineHeight = 15.sp,
                                                    maxLines = 4,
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
}

@Composable
private fun SubagentStatusBadgeIcon(
    status: StepStatus,
    accentColor: Color,
    stoppedTint: Color,
    reduceMotion: Boolean
) {
    when (status) {
        StepStatus.DONE -> Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(EmeraldCheckColor),
            contentAlignment = Alignment.Center
        ) {
            CodeGramSvgIcon(R.drawable.ic_check, "Done", size = 11.dp, tint = Color.White)
        }
        StepStatus.ERROR -> CodeGramSvgIcon(R.drawable.ic_error_circle, "Failed", size = 18.dp, tint = SoftErrorRed)
        StepStatus.STOPPED -> CodeGramSvgIcon(R.drawable.ic_stop_square, "Stopped", size = 16.dp, tint = stoppedTint)
        StepStatus.RUNNING -> {
            val angle = if (reduceMotion) -90f else {
                val inf = rememberInfiniteTransition(label = "subagent_spin")
                inf.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Restart),
                    label = "subagent_spin_angle"
                ).value
            }
            Canvas(modifier = Modifier.size(18.dp)) {
                val strokePx = 2.dp.toPx()
                val inset = strokePx / 2f
                val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
                drawArc(
                    color = accentColor.copy(alpha = 0.22f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx)
                )
                drawArc(
                    color = accentColor,
                    startAngle = angle,
                    sweepAngle = if (reduceMotion) 270f else 120f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }
    }
}

/** Compact live subagent indicator pill displayed above the composer when subagents exist. */
@Composable
fun SubagentsLivePill(
    subagents: List<SubagentTaskInfo>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (subagents.isEmpty()) return
    val c = CodeGramThemeTokens.colors
    val reduceMotion = LocalCodeGramReduceMotion.current
    val runningCount = remember(subagents) { SubagentTrackingLogic.activeCount(subagents) }
    val hasError = remember(subagents) { subagents.any { it.status == StepStatus.ERROR } }
    val label = remember(subagents) { SubagentTrackingLogic.pillLabel(subagents) }
    val indicatorColor = when {
        runningCount > 0 -> c.accent
        hasError -> SoftErrorRed
        else -> EmeraldCheckColor
    }
    val pillBg = if (runningCount > 0) {
        if (c.isDark) Color(0xFF10245A).copy(alpha = 0.72f) else Color(0xFFEFF6FF)
    } else {
        if (c.isDark) Color(0xFF0E1320) else c.chip
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = pillBg,
        border = BorderStroke(1.dp, if (runningCount > 0) c.accent.copy(alpha = 0.5f) else c.border),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (runningCount > 0) {
                SubagentStatusBadgeIcon(
                    status = StepStatus.RUNNING,
                    accentColor = c.accent,
                    stoppedTint = c.textMuted,
                    reduceMotion = reduceMotion
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(indicatorColor)
                )
            }
            Text(
                text = label,
                color = if (runningCount > 0) c.textPrimary else c.textMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
            CodeGramSvgIcon(R.drawable.ic_chevron_up, "Open subagents", size = 14.dp, tint = c.textMuted)
        }
    }
}
