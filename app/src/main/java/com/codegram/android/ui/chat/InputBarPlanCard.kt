package com.codegram.android.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.codegram.android.R
import com.codegram.android.data.PlanCardSummary
import com.codegram.android.data.TaskChecklistItem
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.LocalCodeGramReduceMotion

private val EmeraldDone = Color(0xFF10B981)
private val RedFailed = Color(0xFFEF4444)
private val AmberStopped = Color(0xFFF59E0B)

/**
 * Compact header fused directly to the top of the composer input bar.
 * Meets 48dp minimum touch target, renders progress ring, 1-line current step,
 * live X/Y steps count, and expand/collapse arrow. Vector icons only, zero emojis.
 */
@Composable
fun InputBarPlanCardHeader(
    summary: PlanCardSummary,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val reduceMotion = LocalCodeGramReduceMotion.current

    val ringColor = when {
        summary.allDone -> EmeraldDone
        summary.hasFailed -> RedFailed
        summary.hasStopped -> AmberStopped
        else -> c.accent
    }
    val countColor = when {
        summary.allDone -> EmeraldDone
        summary.hasFailed -> RedFailed
        summary.hasStopped -> AmberStopped
        else -> c.accent
    }
    val animatedProgress by animateFloatAsState(
        targetValue = summary.progressFraction,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 220),
        label = "plan_ring_progress"
    )
    val a11yLabel = if (expanded) {
        "Collapse plan checklist, ${summary.countLabel}, current step ${summary.currentStepLabel}"
    } else {
        "Expand plan checklist, ${summary.countLabel}, current step ${summary.currentStepLabel}"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics { contentDescription = a11yLabel }
            .clickable(role = Role.Button, onClick = onToggleExpand)
            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlanProgressRing(
            progress = animatedProgress,
            color = ringColor,
            trackColor = c.border.copy(alpha = if (c.isDark) 0.7f else 0.9f),
            allDone = summary.allDone,
            hasActive = summary.hasActive,
            reduceMotion = reduceMotion,
            size = 20.dp
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = summary.currentStepLabel,
            color = c.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = summary.countLabel,
            color = countColor,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
        Spacer(modifier = Modifier.width(4.dp))
        CodeGramSvgIcon(
            resId = if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_up,
            contentDescription = if (expanded) "Collapse" else "Expand",
            size = 16.dp,
            tint = c.textMuted
        )
    }
}

/**
 * Upward-expanding scrollable plan checklist overlay anchored right above the fused
 * input-bar surface. Uses a non-focusable Popup so it overlays chat cleanly without
 * pushing the message list or stealing IME/keyboard focus.
 */
@Composable
fun InputBarPlanOverlayPopup(
    summary: PlanCardSummary,
    expanded: Boolean,
    offsetAbovePx: Int,
    onDismiss: () -> Unit
) {
    if (!expanded) return
    val c = CodeGramThemeTokens.colors
    val reduceMotion = LocalCodeGramReduceMotion.current
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val screenHeightDp = config.screenHeightDp.dp
    // Cap at ~50% screen height, tighter when software keyboard is open.
    val maxListHeight: Dp = if (imeBottomPx > 0) {
        (screenHeightDp * 0.30f).coerceIn(140.dp, 260.dp)
    } else {
        (screenHeightDp * 0.48f).coerceIn(180.dp, 420.dp)
    }

    val listState = rememberLazyListState()
    LaunchedEffect(expanded, summary.currentStepIndex, summary.totalCount) {
        if (expanded && summary.steps.isNotEmpty()) {
            val target = summary.currentStepIndex.coerceIn(0, summary.steps.lastIndex)
            if (reduceMotion) {
                listState.scrollToItem(target)
            } else {
                runCatching { listState.animateScrollToItem(target) }
            }
        }
    }

    val visibleState = remember { MutableTransitionState(false) }.apply { targetState = true }
    Popup(
        alignment = Alignment.BottomCenter,
        offset = IntOffset(0, -offsetAbovePx),
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            clippingEnabled = true
        )
    ) {
        AnimatedVisibility(
            visibleState = visibleState,
            enter = if (reduceMotion) fadeIn(tween(0)) else fadeIn(tween(150)) + slideInVertically(
                animationSpec = tween(170),
                initialOffsetY = { it / 5 }
            ),
            exit = if (reduceMotion) fadeOut(tween(0)) else fadeOut(tween(120)) + slideOutVertically(
                animationSpec = tween(120),
                targetOffsetY = { it / 5 }
            )
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (c.isDark) Color(0xFF0E1424) else c.composer,
                border = BorderStroke(1.dp, if (c.isDark) Color(0xFF233875) else c.borderStrong),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxListHeight)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    itemsIndexed(
                        items = summary.steps,
                        key = { idx, item -> "${idx}_${item.id}" }
                    ) { idx, item ->
                        PlanOverlayStepRow(
                            index = idx + 1,
                            item = item,
                            isCurrent = idx == summary.currentStepIndex && !summary.allDone,
                            reduceMotion = reduceMotion
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanOverlayStepRow(
    index: Int,
    item: TaskChecklistItem,
    isCurrent: Boolean,
    reduceMotion: Boolean
) {
    val c = CodeGramThemeTokens.colors
    val rowBg = when {
        item.active && !item.done -> c.accent.copy(alpha = if (c.isDark) 0.14f else 0.08f)
        item.failed -> RedFailed.copy(alpha = if (c.isDark) 0.12f else 0.07f)
        isCurrent -> c.chip.copy(alpha = 0.55f)
        else -> Color.Transparent
    }
    val labelColor = when {
        item.active -> c.textPrimary
        item.failed -> RedFailed
        item.stopped -> AmberStopped
        item.done -> c.textMuted
        else -> c.textMuted
    }
    val statusDesc = when {
        item.failed -> "failed"
        item.stopped -> "stopped"
        item.done -> "completed"
        item.active -> "in progress"
        else -> "pending"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg, RoundedCornerShape(12.dp))
            .semantics { contentDescription = "Step $index: ${item.label}, $statusDesc" }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlanStepStatusIcon(item = item, reduceMotion = reduceMotion)
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = item.label,
            color = labelColor,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = if (item.active || item.failed) FontWeight.SemiBold else FontWeight.Normal,
            textDecoration = if (item.done) TextDecoration.LineThrough else TextDecoration.None,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun PlanStepStatusIcon(
    item: TaskChecklistItem,
    reduceMotion: Boolean
) {
    val c = CodeGramThemeTokens.colors
    when {
        item.failed -> CodeGramSvgIcon(R.drawable.ic_error_circle, "Failed", size = 16.dp, tint = RedFailed)
        item.stopped -> CodeGramSvgIcon(R.drawable.ic_stop_square, "Stopped", size = 15.dp, tint = AmberStopped)
        item.done -> CodeGramSvgIcon(R.drawable.ic_check_circle, "Done", size = 16.dp, tint = EmeraldDone)
        item.active -> {
            val glowAlpha = if (reduceMotion) 0.45f else {
                val inf = rememberInfiniteTransition(label = "plan_step_glow")
                inf.animateFloat(
                    initialValue = 0.25f,
                    targetValue = 0.65f,
                    animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
                    label = "plan_step_glow_alpha"
                ).value
            }
            Box(modifier = Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.size(16.dp)) {
                    drawCircle(color = c.accent.copy(alpha = glowAlpha), radius = size.minDimension / 2f)
                    drawCircle(color = c.accent, radius = size.minDimension / 3.6f)
                }
            }
        }
        else -> Box(
            modifier = Modifier
                .size(14.dp)
                .border(1.5.dp, c.textMuted.copy(alpha = 0.55f), CircleShape)
        )
    }
}

@Composable
private fun PlanProgressRing(
    progress: Float,
    color: Color,
    trackColor: Color,
    allDone: Boolean,
    hasActive: Boolean,
    reduceMotion: Boolean,
    size: Dp
) {
    if (allDone) {
        CodeGramSvgIcon(R.drawable.ic_check_circle, "All steps complete", size = size, tint = EmeraldDone)
        return
    }
    val pulseAlpha = if (!hasActive || reduceMotion) 0f else {
        val inf = rememberInfiniteTransition(label = "plan_ring_pulse")
        inf.animateFloat(
            initialValue = 0.12f,
            targetValue = 0.34f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Reverse),
            label = "plan_ring_pulse_alpha"
        ).value
    }
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(size)) {
            val strokePx = 2.2.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
            if (pulseAlpha > 0f) {
                drawCircle(
                    color = color.copy(alpha = pulseAlpha),
                    radius = this.size.minDimension / 2f,
                    center = Offset(this.size.width / 2f, this.size.height / 2f)
                )
            }
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            val sweep = (progress * 360f).coerceIn(if (hasActive && progress == 0f) 42f else 0f, 360f)
            if (sweep > 0f) {
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }
        if (hasActive) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .alpha(0.95f)
                    .background(color, CircleShape)
            )
        }
    }
}
