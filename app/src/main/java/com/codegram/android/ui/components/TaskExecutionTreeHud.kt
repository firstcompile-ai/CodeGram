package com.codegram.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.CommandRunRecord
import com.codegram.android.data.ExecutionEventGroup
import com.codegram.android.data.FileEditRecord
import com.codegram.android.data.PlanStepRecord
import com.codegram.android.data.PlanStepStatus
import com.codegram.android.data.TaskExecutionFormatters
import com.codegram.android.data.TaskExecutionTreeReducer
import com.codegram.android.data.TaskExecutionTreeState
import com.codegram.android.data.TaskRunStatus
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Borderless, cardless live Task-mode execution tree rendered directly on the OLED background
 * (matching the clean minimal style of the Chat tab).
 * Displays 100% real streamed/persisted Antigravity CLI (agy) thoughts, explored files,
 * executed commands (exit codes + stdout/stderr), edited file diffs, and plan checklist.
 * Zero fake/fallback steps and zero duplicate Stop button (relies on the composer Stop button).
 */
@Composable
fun TaskExecutionTreeHud(
    state: TaskExecutionTreeState,
    onStop: () -> Unit = {},
    onOpenFile: (String) -> Unit,
    onNotify: (String) -> Unit = {},
    liveStatusText: String = "",
    liveStatusFlow: kotlinx.coroutines.flow.StateFlow<String>? = null,
    showStatusHeader: Boolean = true,
    showThoughtRow: Boolean = true,
    showBodyContent: Boolean = true,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current

    val innerBg = if (c.isDark) Color(0xFF0B0F18) else Color(0xFFF4F7FC)
    val innerBorder = Color.Transparent
    val sapphireBright = if (c.isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)
    val emerald = if (c.isDark) Color(0xFF10B981) else Color(0xFF059669)
    val amber = if (c.isDark) Color(0xFFF59E0B) else Color(0xFFD97706)
    val red = if (c.isDark) Color(0xFFEF4444) else Color(0xFFDC2626)

    // Real-time ticking clock ONLY while status == RUNNING and header is shown; freezes on completion/stop/fail.
    var nowMs by remember(state.messageId) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(showStatusHeader, state.status, state.startedAtMs) {
        if (!showStatusHeader) return@LaunchedEffect
        if (state.status == TaskRunStatus.RUNNING) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(150L)
            }
        } else {
            nowMs = state.finishedAtMs ?: System.currentTimeMillis()
        }
    }

    val elapsedText = TaskExecutionFormatters.formatElapsed(state.elapsedMs(nowMs))
    val groups = remember(state.entries) { state.groupedRows() }
    val expandedKeys = remember(state.messageId) { mutableStateMapOf<String, Boolean>() }
    var thoughtExpanded by remember(state.messageId) { mutableStateOf(false) }

    val hasThought = state.thought.text.isNotBlank() || state.thought.heading.isNotBlank()
    val hasInterimUpdates = state.interimUpdates.isNotEmpty()
    var interimExpanded by remember(state.messageId) { mutableStateOf(false) }
    val hasVisibleBody = (showThoughtRow && hasThought) ||
        (showBodyContent && (hasInterimUpdates || groups.isNotEmpty() || state.planSteps.isNotEmpty()))
    if (!showStatusHeader && !hasVisibleBody) return

    // Borderless, cardless layout directly on the OLED background
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // 1. Minimal Borderless Top Status Row (Chat-style 3x3 Matrix + real live thought + timer)
        if (showStatusHeader) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (state.status) {
                    TaskRunStatus.RUNNING -> DotMatrix3x3Pulse(color = sapphireBright)
                    TaskRunStatus.COMPLETED -> CodeGramSvgIcon(R.drawable.ic_check_circle, "Completed", size = 15.dp, tint = emerald)
                    TaskRunStatus.STOPPED -> CodeGramSvgIcon(R.drawable.ic_stop_square, "Stopped", size = 14.dp, tint = amber)
                    TaskRunStatus.FAILED -> CodeGramSvgIcon(R.drawable.ic_error_circle, "Failed", size = 15.dp, tint = red)
                }

                val statusTint = when (state.status) {
                    TaskRunStatus.RUNNING -> c.textMuted
                    TaskRunStatus.COMPLETED -> c.textMuted
                    TaskRunStatus.STOPPED -> amber
                    TaskRunStatus.FAILED -> red
                }
                TaskHudStatusText(
                    state = state,
                    statusTint = statusTint,
                    staticLiveStatus = liveStatusText,
                    liveStatusFlow = liveStatusFlow,
                    modifier = Modifier.weight(1f)
                )

                Text(
                    text = elapsedText,
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        // 2. Borderless Real Activity Stream (tap-to-expand Thought, Updates, Explored, Ran, Edited, Checklist)
        if (hasVisibleBody) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 2.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (showThoughtRow && hasThought) {
                    ThoughtHudRow(
                        thoughtText = state.thought.text,
                        preview = if (state.status == TaskRunStatus.RUNNING) {
                            state.livePreviewText.ifBlank { state.thought.latestLinePreview }
                        } else {
                            state.thought.latestLinePreview.ifBlank { state.thought.firstLinePreview }
                        },
                        durationMs = state.thought.durationMs,
                        isRunning = state.status == TaskRunStatus.RUNNING && groups.isEmpty(),
                        expanded = thoughtExpanded,
                        innerBg = innerBg,
                        innerBorder = innerBorder,
                        onToggle = { thoughtExpanded = !thoughtExpanded },
                        onCopy = {
                            clipboard.setText(AnnotatedString(state.thought.text))
                            onNotify("Thought copied")
                        }
                    )
                }

                if (showBodyContent && hasInterimUpdates) {
                    InterimUpdatesHudRow(
                        updates = state.interimUpdates,
                        expanded = interimExpanded,
                        innerBg = innerBg,
                        innerBorder = innerBorder,
                        onToggle = { interimExpanded = !interimExpanded }
                    )
                }

                if (showBodyContent) groups.forEach { group ->
                    val isOpen = expandedKeys[group.key] == true
                    when (group) {
                        is ExecutionEventGroup.ExploredFiles -> {
                            ExploredGroupRow(
                                group = group,
                                expanded = isOpen,
                                dotColor = emerald,
                                innerBg = innerBg,
                                innerBorder = innerBorder,
                                onToggle = { expandedKeys[group.key] = !isOpen },
                                onOpenFile = onOpenFile
                            )
                        }
                        is ExecutionEventGroup.RanCommands -> {
                            val hasRunning = group.commands.any { it.isRunning }
                            val hasFail = group.commands.any { it.exitCode != null && it.exitCode != 0 }
                            val dotColor = when {
                                hasRunning -> amber
                                hasFail -> red
                                else -> emerald
                            }
                            CommandsGroupRow(
                                group = group,
                                expanded = isOpen,
                                dotColor = dotColor,
                                emerald = emerald,
                                amber = amber,
                                red = red,
                                innerBg = innerBg,
                                innerBorder = innerBorder,
                                onToggle = { expandedKeys[group.key] = !isOpen }
                            )
                        }
                        is ExecutionEventGroup.EditedFiles -> {
                            EditedGroupRow(
                                group = group,
                                expanded = isOpen,
                                dotColor = emerald,
                                emerald = emerald,
                                red = red,
                                innerBg = innerBg,
                                innerBorder = innerBorder,
                                onToggle = { expandedKeys[group.key] = !isOpen },
                                onOpenFile = onOpenFile
                            )
                        }
                    }
                }

                if (showBodyContent && state.planSteps.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    val livePlanStatus = state.planSteps
                        .firstOrNull { it.status == PlanStepStatus.IN_PROGRESS }?.title
                        ?.ifBlank { state.livePreviewText }
                        ?: state.livePreviewText.ifBlank {
                            if (state.status == TaskRunStatus.RUNNING) "Working" else ""
                        }
                    PlanChecklistTree(
                        steps = state.planSteps,
                        isRunning = state.status == TaskRunStatus.RUNNING,
                        liveStatus = livePlanStatus,
                        sapphireBright = sapphireBright,
                        emerald = emerald,
                        amber = amber,
                        red = red,
                        connectorColor = if (c.isDark) Color(0xFF243356) else Color(0xFFCBD5E1)
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskHudStatusText(
    state: TaskExecutionTreeState,
    statusTint: Color,
    staticLiveStatus: String,
    liveStatusFlow: kotlinx.coroutines.flow.StateFlow<String>?,
    modifier: Modifier = Modifier
) {
    val liveStatusText = if (state.status == TaskRunStatus.RUNNING && liveStatusFlow != null) {
        liveStatusFlow.collectAsState().value
    } else {
        staticLiveStatus
    }
    val headerText = when {
        state.status == TaskRunStatus.FAILED && state.errorMessage.isNotBlank() -> state.errorMessage
        state.status == TaskRunStatus.RUNNING -> liveStatusText.ifBlank {
            state.livePreviewText.ifBlank {
                if (state.totalSteps > 0) "${state.completedSteps}/${state.totalSteps} steps" else ""
            }
        }
        state.status == TaskRunStatus.COMPLETED && state.totalSteps > 0 ->
            "Completed \u00b7 ${state.completedSteps}/${state.totalSteps} steps"
        state.status == TaskRunStatus.COMPLETED -> "Completed"
        state.status == TaskRunStatus.STOPPED -> "Stopped"
        else -> "Failed"
    }
    if (headerText.isNotBlank()) {
        Text(
            text = headerText,
            color = statusTint,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier
        )
    } else {
        Spacer(modifier = modifier)
    }
}

@Composable
private fun DotMatrix3x3Pulse(color: Color) {
    val infinite = rememberInfiniteTransition(label = "hudDotMatrix")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(tween(1_100, easing = LinearEasing)),
        label = "dotWavePhase"
    )
    Canvas(modifier = Modifier.size(15.dp)) {
        val step = size.width / 3f
        val r = step * 0.24f
        for (row in 0..2) {
            for (col in 0..2) {
                val diag = (row + col).toFloat()
                val dist = abs(phase - diag)
                val alpha = (1f - (dist / 2.4f)).coerceIn(0.22f, 1f)
                drawCircle(
                    color = color.copy(alpha = alpha),
                    radius = r,
                    center = Offset(step * col + step / 2f, step * row + step / 2f)
                )
            }
        }
    }
}

@Composable
private fun HudProgressBar(
    status: TaskRunStatus,
    completedSteps: Int,
    totalSteps: Int,
    sapphire: Color,
    sapphireBright: Color,
    emerald: Color,
    amber: Color,
    red: Color,
    trackColor: Color
) {
    val infinite = rememberInfiniteTransition(label = "hudProgress")
    val sweep by infinite.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(tween(1_400, easing = LinearEasing)),
        label = "hudSweep"
    )
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp)
            .background(trackColor)
    ) {
        when {
            status == TaskRunStatus.COMPLETED -> {
                drawRect(color = emerald)
            }
            status == TaskRunStatus.STOPPED -> {
                val frac = if (totalSteps > 0) (completedSteps.toFloat() / totalSteps).coerceIn(0.05f, 1f) else 0.5f
                drawRect(color = amber, size = size.copy(width = size.width * frac))
            }
            status == TaskRunStatus.FAILED -> {
                val frac = if (totalSteps > 0) (completedSteps.toFloat() / totalSteps).coerceIn(0.08f, 1f) else 1f
                drawRect(color = red, size = size.copy(width = size.width * frac))
            }
            totalSteps > 0 -> {
                val frac = (completedSteps.toFloat() / totalSteps).coerceIn(0.04f, 1f)
                drawRect(
                    brush = Brush.horizontalGradient(listOf(sapphire, sapphireBright)),
                    size = size.copy(width = size.width * frac)
                )
            }
            else -> {
                val barW = size.width * 0.34f
                val startX = (sweep * size.width)
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, sapphireBright, Color.Transparent),
                        startX = startX,
                        endX = startX + barW
                    ),
                    topLeft = Offset(startX.coerceIn(0f, size.width), 0f),
                    size = size.copy(width = barW.coerceAtMost((size.width - startX.coerceAtLeast(0f)).coerceAtLeast(0f)))
                )
            }
        }
    }
}

@Composable
private fun HollowCircleDot(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(10.dp)) {
        drawCircle(
            color = color,
            radius = size.minDimension * 0.42f,
            style = Stroke(width = 1.4.dp.toPx())
        )
    }
}

@Composable
private fun ThoughtHudRow(
    thoughtText: String,
    preview: String,
    durationMs: Long,
    isRunning: Boolean,
    expanded: Boolean,
    innerBg: Color,
    innerBorder: Color,
    onToggle: () -> Unit,
    onCopy: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val label = buildString {
        if (durationMs > 0L) {
            append("Thought for ${TaskExecutionFormatters.formatDurationFixed(durationMs)}")
        } else if (isRunning) {
            append("Thinking")
        } else {
            append("Thought")
        }
        if (preview.isNotBlank()) {
            append(" ($preview)")
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = thoughtText.isNotBlank(), onClick = onToggle)
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HollowCircleDot(color = c.textMuted)
            Text(
                text = label,
                color = c.textPrimary.copy(alpha = 0.88f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (thoughtText.isNotBlank()) {
                CodeGramSvgIcon(
                    if (expanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down,
                    null,
                    size = 14.dp,
                    tint = c.textMuted
                )
            }
        }
        AnimatedVisibility(
            visible = expanded && thoughtText.isNotBlank(),
            enter = fadeIn(tween(140)) + expandVertically(tween(160)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(140))
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = innerBg,
                border = if (innerBorder == Color.Transparent) null else BorderStroke(1.dp, innerBorder),
                modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 4.dp, bottom = 2.dp)
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Reasoning", color = c.textMuted, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                        IconButton(onClick = onCopy, modifier = Modifier.size(24.dp)) {
                            CodeGramSvgIcon(R.drawable.ic_copy, "Copy thought", size = 14.dp, tint = c.textMuted)
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = thoughtText.trim(),
                        color = c.textPrimary.copy(alpha = 0.86f),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }
            }
        }
    }
}

@Composable
private fun InterimUpdatesHudRow(
    updates: List<String>,
    expanded: Boolean,
    innerBg: Color,
    innerBorder: Color,
    onToggle: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val label = if (updates.size == 1) "Progress note (1)" else "Progress notes (${updates.size})"
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onToggle)
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HollowCircleDot(color = c.textMuted)
            Text(
                text = label,
                color = c.textPrimary.copy(alpha = 0.84f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            CodeGramSvgIcon(
                if (expanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down,
                null,
                size = 14.dp,
                tint = c.textMuted
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(140)) + expandVertically(tween(160)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(140))
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = innerBg,
                border = if (innerBorder == Color.Transparent) null else BorderStroke(1.dp, innerBorder),
                modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 4.dp, bottom = 2.dp)
            ) {
                Column(
                    modifier = Modifier
                        .padding(10.dp)
                        .heightIn(max = 200.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    updates.forEach { note ->
                        Text(
                            text = note,
                            color = c.textPrimary.copy(alpha = 0.82f),
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExploredGroupRow(
    group: ExecutionEventGroup.ExploredFiles,
    expanded: Boolean,
    dotColor: Color,
    innerBg: Color,
    innerBorder: Color,
    onToggle: () -> Unit,
    onOpenFile: (String) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onToggle)
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.size(8.dp).background(dotColor, CircleShape))
            Text(
                text = group.summaryLabel,
                color = c.textPrimary.copy(alpha = 0.90f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            CodeGramSvgIcon(
                if (expanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down,
                null,
                size = 14.dp,
                tint = c.textMuted
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(140)) + expandVertically(tween(160)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(140))
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = innerBg,
                border = if (innerBorder == Color.Transparent) null else BorderStroke(1.dp, innerBorder),
                modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 4.dp, bottom = 2.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    group.files.forEach { file ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onOpenFile(file.path) }
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_file_code, null, size = 13.dp, tint = c.accent)
                            Text(
                                text = file.path,
                                color = c.textPrimary.copy(alpha = 0.9f),
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = file.action,
                                color = c.textMuted,
                                fontSize = 10.sp,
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
private fun CommandsGroupRow(
    group: ExecutionEventGroup.RanCommands,
    expanded: Boolean,
    dotColor: Color,
    emerald: Color,
    amber: Color,
    red: Color,
    innerBg: Color,
    innerBorder: Color,
    onToggle: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onToggle)
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.size(8.dp).background(dotColor, CircleShape))
            Text(
                text = group.summaryLabel,
                color = c.textPrimary.copy(alpha = 0.90f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            CodeGramSvgIcon(
                if (expanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down,
                null,
                size = 14.dp,
                tint = c.textMuted
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(140)) + expandVertically(tween(160)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(140))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 4.dp, bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                group.commands.forEach { cmd ->
                    CommandRecordCard(
                        cmd = cmd,
                        emerald = emerald,
                        amber = amber,
                        red = red,
                        innerBg = innerBg,
                        innerBorder = innerBorder
                    )
                }
            }
        }
    }
}

@Composable
private fun CommandRecordCard(
    cmd: CommandRunRecord,
    emerald: Color,
    amber: Color,
    red: Color,
    innerBg: Color,
    innerBorder: Color
) {
    val c = CodeGramThemeTokens.colors
    var showFullOutput by remember(cmd.id) { mutableStateOf(false) }
    val output = cmd.combinedOutput
    val needsToggle = output.length > TaskExecutionTreeReducer.COMPACT_PREVIEW_CHARS
    val displayedOutput = if (!showFullOutput && needsToggle) {
        output.takeLast(TaskExecutionTreeReducer.COMPACT_PREVIEW_CHARS)
    } else output

    val badgeColor = when {
        cmd.isRunning -> amber
        cmd.exitCode == 0 -> emerald
        cmd.exitCode != null -> red
        else -> c.textMuted
    }
    val badgeText = when {
        cmd.isRunning -> "running"
        cmd.exitCode != null -> "exit ${cmd.exitCode}"
        else -> "done"
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = innerBg,
        border = if (innerBorder == Color.Transparent) null else BorderStroke(1.dp, innerBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "$ ${cmd.command}",
                    color = c.textPrimary,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = badgeText,
                        color = badgeColor,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                if (cmd.durationMs > 0L) {
                    Text(
                        text = TaskExecutionFormatters.formatDurationFixed(cmd.durationMs),
                        color = c.textMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            if (displayedOutput.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = if (showFullOutput) 320.dp else 140.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (c.isDark) Color(0xFF02040A) else Color(0xFFF3F6FB))
                        .padding(8.dp)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                ) {
                    Text(
                        text = displayedOutput,
                        color = c.textPrimary.copy(alpha = 0.86f),
                        fontSize = 10.8.sp,
                        lineHeight = 15.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                if (needsToggle) {
                    Text(
                        text = if (showFullOutput) "Show compact output" else "Show full output",
                        color = c.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { showFullOutput = !showFullOutput }
                    )
                }
            }
        }
    }
}

@Composable
private fun EditedGroupRow(
    group: ExecutionEventGroup.EditedFiles,
    expanded: Boolean,
    dotColor: Color,
    emerald: Color,
    red: Color,
    innerBg: Color,
    innerBorder: Color,
    onToggle: () -> Unit,
    onOpenFile: (String) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val totalAdded = group.edits.sumOf { it.addedLines }
    val totalRemoved = group.edits.sumOf { it.removedLines }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onToggle)
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.size(8.dp).background(dotColor, CircleShape))
            Text(
                text = group.summaryLabel,
                color = c.textPrimary.copy(alpha = 0.90f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (totalAdded > 0 || totalRemoved > 0) {
                Text("+$totalAdded", color = emerald, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                Text("-$totalRemoved", color = red, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
            }
            CodeGramSvgIcon(
                if (expanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down,
                null,
                size = 14.dp,
                tint = c.textMuted
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(140)) + expandVertically(tween(160)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(140))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 18.dp, top = 4.dp, bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                group.edits.forEach { edit ->
                    FileEditDiffCard(
                        edit = edit,
                        emerald = emerald,
                        red = red,
                        innerBg = innerBg,
                        innerBorder = innerBorder,
                        onOpenFile = onOpenFile
                    )
                }
            }
        }
    }
}

@Composable
private fun FileEditDiffCard(
    edit: FileEditRecord,
    emerald: Color,
    red: Color,
    innerBg: Color,
    innerBorder: Color,
    onOpenFile: (String) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = innerBg,
        border = if (innerBorder == Color.Transparent) null else BorderStroke(1.dp, innerBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenFile(edit.path) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CodeGramSvgIcon(R.drawable.ic_code, null, size = 13.dp, tint = c.accent)
                Text(
                    text = edit.path,
                    color = c.textPrimary,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text("+${edit.addedLines}", color = emerald, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                Text("-${edit.removedLines}", color = red, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
            }
            if (edit.unifiedDiff.isNotBlank()) {
                val diffLines = remember(edit.unifiedDiff) { edit.unifiedDiff.lines().take(120) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 190.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(c.diffBg)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 4.dp)
                ) {
                    diffLines.forEach { ln ->
                        val bg = when {
                            ln.startsWith("+") && !ln.startsWith("+++") -> c.diffAddedBg
                            ln.startsWith("-") && !ln.startsWith("---") -> c.diffRemovedBg
                            else -> Color.Transparent
                        }
                        val fg = when {
                            ln.startsWith("+") && !ln.startsWith("+++") -> c.diffAddedText
                            ln.startsWith("-") && !ln.startsWith("---") -> c.diffRemovedText
                            ln.startsWith("@@") -> c.accent
                            else -> c.textMuted
                        }
                        Text(
                            text = ln,
                            color = fg,
                            fontSize = 10.5.sp,
                            lineHeight = 14.5.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PulsingStepDot(color: Color, sizeDp: Float = 12f) {
    val infinite = rememberInfiniteTransition(label = "planStepPulse")
    val pulse by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "planStepPulsePhase"
    )
    Canvas(modifier = Modifier.size(sizeDp.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val outerR = size.minDimension * (0.34f + 0.14f * pulse)
        val innerR = size.minDimension * 0.24f
        drawCircle(
            color = color.copy(alpha = 0.20f + 0.22f * pulse),
            radius = outerR,
            center = center
        )
        drawCircle(
            color = color.copy(alpha = 0.80f + 0.20f * pulse),
            radius = innerR,
            center = center
        )
    }
}

@Composable
private fun PlanChecklistTree(
    steps: List<PlanStepRecord>,
    isRunning: Boolean,
    liveStatus: String,
    sapphireBright: Color,
    emerald: Color,
    amber: Color,
    red: Color,
    connectorColor: Color
) {
    val c = CodeGramThemeTokens.colors
    val completedCount = steps.count { it.status == PlanStepStatus.COMPLETED }
    val failedCount = steps.count { it.status == PlanStepStatus.FAILED }
    val stoppedCount = steps.count { it.status == PlanStepStatus.STOPPED }
    val headerLabel = when {
        isRunning -> "$completedCount/${steps.size} steps \u00b7 ${liveStatus.ifBlank { "Working" }}"
        failedCount > 0 -> "$completedCount/${steps.size} steps \u00b7 $failedCount failed"
        stoppedCount > 0 -> "$completedCount/${steps.size} steps \u00b7 Stopped"
        else -> "$completedCount/${steps.size} steps"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // Compact borderless <completed>/<total> steps · <live status> header always visible above checklist
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            when {
                isRunning -> PulsingStepDot(color = sapphireBright)
                failedCount > 0 -> CodeGramSvgIcon(R.drawable.ic_error_circle, null, size = 12.dp, tint = red)
                stoppedCount > 0 -> CodeGramSvgIcon(R.drawable.ic_stop_square, null, size = 11.dp, tint = amber)
                else -> CodeGramSvgIcon(R.drawable.ic_check_circle, null, size = 12.dp, tint = emerald)
            }
            Text(
                text = headerLabel,
                color = when {
                    isRunning -> c.textPrimary
                    failedCount > 0 -> red
                    stoppedCount > 0 -> amber
                    else -> c.textMuted
                },
                fontSize = 11.8.sp,
                fontWeight = if (isRunning) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        steps.forEach { step ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                // Indented tree connector (└)
                Canvas(modifier = Modifier.size(width = 10.dp, height = 16.dp)) {
                    drawLine(
                        color = connectorColor,
                        start = Offset(2f, 0f),
                        end = Offset(2f, size.height * 0.58f),
                        strokeWidth = 1.4.dp.toPx()
                    )
                    drawLine(
                        color = connectorColor,
                        start = Offset(2f, size.height * 0.58f),
                        end = Offset(size.width, size.height * 0.58f),
                        strokeWidth = 1.4.dp.toPx()
                    )
                }
                when (step.status) {
                    PlanStepStatus.COMPLETED -> {
                        CodeGramSvgIcon(R.drawable.ic_check_circle, null, size = 13.dp, tint = emerald)
                    }
                    PlanStepStatus.IN_PROGRESS -> {
                        if (isRunning) {
                            PulsingStepDot(color = amber)
                        } else {
                            Box(modifier = Modifier.size(8.dp).background(amber, CircleShape))
                        }
                    }
                    PlanStepStatus.FAILED -> {
                        CodeGramSvgIcon(R.drawable.ic_error_circle, null, size = 13.dp, tint = red)
                    }
                    PlanStepStatus.STOPPED -> {
                        CodeGramSvgIcon(R.drawable.ic_stop_square, null, size = 12.dp, tint = amber)
                    }
                    PlanStepStatus.PENDING -> {
                        HollowCircleDot(color = c.textMuted.copy(alpha = 0.65f))
                    }
                }
                Text(
                    text = step.title,
                    color = when (step.status) {
                        PlanStepStatus.COMPLETED -> c.textMuted
                        PlanStepStatus.IN_PROGRESS -> c.textPrimary
                        PlanStepStatus.FAILED -> red
                        PlanStepStatus.STOPPED -> amber
                        PlanStepStatus.PENDING -> c.textMuted.copy(alpha = 0.78f)
                    },
                    fontSize = 11.8.sp,
                    fontWeight = if (step.status == PlanStepStatus.IN_PROGRESS || step.status == PlanStepStatus.FAILED) {
                        FontWeight.Medium
                    } else {
                        FontWeight.Normal
                    },
                    textDecoration = if (step.status == PlanStepStatus.COMPLETED) TextDecoration.LineThrough else TextDecoration.None,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
