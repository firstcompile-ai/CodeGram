package com.codegram.android.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
import com.codegram.android.data.InputBarPlanCardLogic
import com.codegram.android.data.PlanCardSummary
import com.codegram.android.data.TaskChecklistItem
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.LocalCodeGramReduceMotion

private val EmeraldDone = Color(0xFF10B981)
private val RedFailed = Color(0xFFEF4444)
private val SlateStoppedDark = Color(0xFF94A3B8)
private val SlateStoppedLight = Color(0xFF64748B)
private val ActiveRowBgDark = Color(0xFF10245A)
private val ActiveRowBgLight = Color(0xFFEFF6FF)

/**
 * Compact header fused directly to the top of the composer input bar.
 * Meets 48dp minimum touch target, renders animated progress ring, vertical-slide
 * current step title and X/Y steps counter, and rotating chevron. Vector icons only.
 */
@Composable
fun InputBarPlanCardHeader(
    summary: PlanCardSummary,
    expanded: Boolean,
    isRunning: Boolean = summary.hasActive,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val reduceMotion = LocalCodeGramReduceMotion.current
    val stoppedTint = if (c.isDark) SlateStoppedDark else SlateStoppedLight

    val targetAccentColor = when {
        summary.allDone -> EmeraldDone
        summary.hasFailed -> RedFailed
        summary.hasStopped -> stoppedTint
        else -> c.accent
    }
    val ringColor by animateColorAsState(
        targetValue = targetAccentColor,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 320, easing = FastOutSlowInEasing),
        label = "plan_ring_color"
    )
    val animatedProgress by animateFloatAsState(
        targetValue = summary.progressFraction,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 380, easing = FastOutSlowInEasing),
        label = "plan_ring_progress"
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 220, easing = FastOutSlowInEasing),
        label = "plan_chevron_rot"
    )

    // Brief soft emerald celebration flash (400ms) only when transitioning live to allDone.
    var wasAllDone by remember { mutableStateOf(summary.allDone) }
    val flashAlpha = remember { Animatable(0f) }
    LaunchedEffect(summary.allDone) {
        if (!wasAllDone && summary.allDone && !reduceMotion) {
            flashAlpha.snapTo(0f)
            flashAlpha.animateTo(0.18f, tween(140, easing = FastOutSlowInEasing))
            flashAlpha.animateTo(0f, tween(260, easing = FastOutSlowInEasing))
        }
        wasAllDone = summary.allDone
    }

    val a11yLabel = if (expanded) {
        "Collapse plan checklist, ${summary.countLabel}, current step ${summary.currentStepLabel}"
    } else {
        "Expand plan checklist, ${summary.countLabel}, current step ${summary.currentStepLabel}"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(EmeraldDone.copy(alpha = flashAlpha.value))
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
            isActive = !summary.allDone && !summary.hasFailed && !summary.hasStopped && (summary.hasActive || isRunning),
            reduceMotion = reduceMotion,
            size = 20.dp
        )
        Spacer(modifier = Modifier.width(10.dp))
        AnimatedContent(
            targetState = summary.currentStepLabel,
            transitionSpec = {
                if (reduceMotion) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    (fadeIn(tween(180)) + slideInVertically(tween(180, easing = FastOutSlowInEasing)) { it / 2 }) togetherWith
                        (fadeOut(tween(130)) + slideOutVertically(tween(130, easing = FastOutSlowInEasing)) { -it / 2 })
                }
            },
            modifier = Modifier.weight(1f),
            label = "plan_header_step_label"
        ) { labelText ->
            Text(
                text = labelText,
                color = c.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        AnimatedContent(
            targetState = summary.countLabel,
            transitionSpec = {
                if (reduceMotion) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    (fadeIn(tween(180)) + slideInVertically(tween(180, easing = FastOutSlowInEasing)) { it / 2 }) togetherWith
                        (fadeOut(tween(130)) + slideOutVertically(tween(130, easing = FastOutSlowInEasing)) { -it / 2 })
                }
            },
            label = "plan_header_count"
        ) { countText ->
            Text(
                text = countText,
                color = ringColor,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
        CodeGramSvgIcon(
            resId = R.drawable.ic_chevron_up,
            contentDescription = if (expanded) "Collapse" else "Expand",
            size = 16.dp,
            tint = c.textMuted,
            modifier = Modifier.graphicsLayer { rotationZ = chevronRotation }
        )
    }
}

/**
 * Upward-expanding scrollable plan checklist overlay anchored right above the fused
 * input-bar surface. Uses a non-focusable Popup kept mounted only during enter/visible/exit
 * so both expand and collapse animate smoothly without pushing chat or stealing IME focus.
 */
@Composable
fun InputBarPlanOverlayPopup(
    summary: PlanCardSummary,
    expanded: Boolean,
    offsetAbovePx: Int,
    isRunning: Boolean = summary.hasActive,
    onDismiss: () -> Unit
) {
    val visibleState = remember { MutableTransitionState(false) }
    LaunchedEffect(expanded) {
        visibleState.targetState = expanded
    }
    if (!visibleState.currentState && !visibleState.targetState) return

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
            enter = if (reduceMotion) {
                EnterTransition.None
            } else {
                fadeIn(tween(180, easing = FastOutSlowInEasing)) + slideInVertically(
                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                    initialOffsetY = { it / 4 }
                )
            },
            exit = if (reduceMotion) {
                ExitTransition.None
            } else {
                fadeOut(tween(160, easing = FastOutSlowInEasing)) + slideOutVertically(
                    animationSpec = tween(180, easing = FastOutSlowInEasing),
                    targetOffsetY = { it / 4 }
                )
            }
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (c.isDark) Color(0xFF0E1424) else c.composer,
                border = BorderStroke(1.dp, if (c.isDark) Color(0xFF233875) else c.borderStrong),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .animateContentSize(
                        animationSpec = tween(
                            durationMillis = if (reduceMotion) 0 else 180,
                            easing = FastOutSlowInEasing
                        )
                    )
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
                        val isCurrent = idx == summary.currentStepIndex && !summary.allDone
                        val showActive = InputBarPlanCardLogic.isRowVisuallyActive(
                            item = item,
                            isCurrent = isCurrent,
                            summary = summary,
                            isRunning = isRunning
                        )
                        PlanOverlayStepRow(
                            index = idx + 1,
                            item = item,
                            isVisuallyActive = showActive,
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
    isVisuallyActive: Boolean,
    reduceMotion: Boolean
) {
    val c = CodeGramThemeTokens.colors
    val stoppedTint = if (c.isDark) SlateStoppedDark else SlateStoppedLight

    val activePulseAlpha = if (isVisuallyActive && !reduceMotion) {
        val inf = rememberInfiniteTransition(label = "plan_active_row_pulse")
        inf.animateFloat(
            initialValue = if (c.isDark) 0.72f else 0.80f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(950, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "plan_active_row_pulse_alpha"
        ).value
    } else {
        1f
    }

    val targetBg = when {
        isVisuallyActive -> (if (c.isDark) ActiveRowBgDark else ActiveRowBgLight).copy(alpha = activePulseAlpha)
        item.failed -> RedFailed.copy(alpha = if (c.isDark) 0.14f else 0.08f)
        else -> Color.Transparent
    }
    val rowBg by animateColorAsState(
        targetValue = targetBg,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 200),
        label = "plan_row_bg"
    )
    val labelColor = when {
        isVisuallyActive -> c.textPrimary
        item.failed -> RedFailed
        item.stopped -> stoppedTint
        item.done -> c.textMuted
        else -> c.textMuted
    }
    val statusDesc = when {
        item.failed -> "failed"
        item.stopped -> "stopped"
        item.done -> "completed"
        isVisuallyActive -> "in progress"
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
        PlanStepStatusIcon(
            item = item,
            isVisuallyActive = isVisuallyActive,
            stoppedTint = stoppedTint,
            reduceMotion = reduceMotion
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = item.label,
            color = labelColor,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = if (isVisuallyActive || item.failed) FontWeight.SemiBold else FontWeight.Normal,
            textDecoration = if (item.done) TextDecoration.LineThrough else TextDecoration.None,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun PlanStepStatusIcon(
    item: TaskChecklistItem,
    isVisuallyActive: Boolean,
    stoppedTint: Color,
    reduceMotion: Boolean
) {
    val c = CodeGramThemeTokens.colors
    // Spring pop for done (0.6 -> 1.0) and short settle for failed/stopped (0.85 -> 1.0)
    // triggered strictly on live state transitions so already-settled history doesn't bounce on open.
    var prevDone by remember(item.id) { mutableStateOf(item.done) }
    var prevFailed by remember(item.id) { mutableStateOf(item.failed) }
    var prevStopped by remember(item.id) { mutableStateOf(item.stopped) }
    val doneScale = remember(item.id) { Animatable(1f) }
    val settleScale = remember(item.id) { Animatable(1f) }

    LaunchedEffect(item.done, item.failed, item.stopped) {
        if (!reduceMotion) {
            if (!prevDone && item.done) {
                doneScale.snapTo(0.6f)
                doneScale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
            if ((!prevFailed && item.failed) || (!prevStopped && item.stopped)) {
                settleScale.snapTo(0.85f)
                settleScale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            }
        }
        prevDone = item.done
        prevFailed = item.failed
        prevStopped = item.stopped
    }

    when {
        item.failed -> Box(
            modifier = Modifier
                .size(16.dp)
                .graphicsLayer {
                    scaleX = settleScale.value
                    scaleY = settleScale.value
                },
            contentAlignment = Alignment.Center
        ) {
            CodeGramSvgIcon(R.drawable.ic_error_circle, "Failed", size = 16.dp, tint = RedFailed)
        }
        item.stopped -> Box(
            modifier = Modifier
                .size(16.dp)
                .graphicsLayer {
                    scaleX = settleScale.value
                    scaleY = settleScale.value
                },
            contentAlignment = Alignment.Center
        ) {
            CodeGramSvgIcon(R.drawable.ic_stop_square, "Stopped", size = 15.dp, tint = stoppedTint)
        }
        item.done -> Box(
            modifier = Modifier
                .size(16.dp)
                .graphicsLayer {
                    scaleX = doneScale.value
                    scaleY = doneScale.value
                }
                .clip(CircleShape)
                .background(EmeraldDone),
            contentAlignment = Alignment.Center
        ) {
            CodeGramSvgIcon(
                resId = R.drawable.ic_check,
                contentDescription = "Done",
                size = 11.dp,
                tint = Color.White
            )
        }
        isVisuallyActive -> SpinningSapphireStepIndicator(
            accentColor = c.accent,
            reduceMotion = reduceMotion,
            size = 16.dp
        )
        else -> Box(
            modifier = Modifier
                .size(14.dp)
                .border(1.5.dp, c.textMuted.copy(alpha = 0.48f), CircleShape)
        )
    }
}

@Composable
private fun SpinningSapphireStepIndicator(
    accentColor: Color,
    reduceMotion: Boolean,
    size: Dp
) {
    val rotationDeg: Float
    val innerAlpha: Float
    if (reduceMotion) {
        rotationDeg = -90f
        innerAlpha = 0.6f
    } else {
        val inf = rememberInfiniteTransition(label = "plan_step_spinner")
        rotationDeg = inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "plan_step_spinner_rot"
        ).value
        innerAlpha = inf.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "plan_step_inner_alpha"
        ).value
    }

    Canvas(modifier = Modifier.size(size)) {
        val strokePx = 2.dp.toPx()
        val inset = strokePx / 2f
        val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        // Soft track ring
        drawArc(
            color = accentColor.copy(alpha = 0.22f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx)
        )
        // Spinning sapphire arc
        drawArc(
            color = accentColor,
            startAngle = rotationDeg,
            sweepAngle = if (reduceMotion) 270f else 120f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
        // Pulsing inner halo & dot
        drawCircle(
            color = accentColor.copy(alpha = innerAlpha * 0.45f),
            radius = this.size.minDimension * 0.28f,
            center = center
        )
        drawCircle(
            color = accentColor.copy(alpha = innerAlpha),
            radius = this.size.minDimension * 0.14f,
            center = center
        )
    }
}

@Composable
private fun PlanProgressRing(
    progress: Float,
    color: Color,
    trackColor: Color,
    allDone: Boolean,
    isActive: Boolean,
    reduceMotion: Boolean,
    size: Dp
) {
    // Pop center white checkmark smoothly when transitioning live to allDone.
    var wasAllDone by remember { mutableStateOf(allDone) }
    val checkScale = remember { Animatable(1f) }
    LaunchedEffect(allDone) {
        if (!wasAllDone && allDone && !reduceMotion) {
            checkScale.snapTo(0.6f)
            checkScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
        wasAllDone = allDone
    }

    val highlightAngle: Float
    if (isActive && !allDone && !reduceMotion) {
        val inf = rememberInfiniteTransition(label = "plan_header_ring_spin")
        highlightAngle = inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "plan_header_ring_angle"
        ).value
    } else {
        highlightAngle = -90f
    }

    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(size)) {
            val strokePx = 2.2.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
            if (allDone) {
                drawCircle(
                    color = color,
                    radius = this.size.minDimension / 2f
                )
            } else {
                drawArc(
                    color = trackColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
                val sweep = (progress * 360f).coerceIn(0f, 360f)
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
                if (isActive) {
                    drawArc(
                        color = color.copy(alpha = if (sweep > 0f) 0.55f else 0.95f),
                        startAngle = highlightAngle,
                        sweepAngle = 72f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )
                }
            }
        }
        if (allDone) {
            CodeGramSvgIcon(
                resId = R.drawable.ic_check,
                contentDescription = "All steps complete",
                size = 13.dp,
                tint = Color.White,
                modifier = Modifier.graphicsLayer {
                    scaleX = checkScale.value
                    scaleY = checkScale.value
                }
            )
        } else if (isActive) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .background(color, CircleShape)
            )
        }
    }
}
