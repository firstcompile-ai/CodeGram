package com.codegram.android.ui.voice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.runtime.JarvisConnectionState
import com.codegram.android.runtime.JarvisEdgeSnapHelper
import com.codegram.android.runtime.JarvisLiveUiState
import com.codegram.android.runtime.JarvisPendingConfirmation
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.LocalCodeGramReduceMotion
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * In-App Draggable Mini Aurora Orb Bubble floating smoothly over Chat, Terminal, Files, Git, & Preview.
 * - Snaps cleanly to nearest screen edge on release.
 * - 1-tap morphs `Mini Orb <-> Mini Pill (Mute, Interrupt, End, Full View)`.
 * - Displays live dual-confirmation safety gate cards whenever a sensitive action awaits approval.
 * - Zero extra permissions required; respects Android Reduce Animations.
 */
@Composable
fun JarvisMiniBubbleOverlay(
    uiState: JarvisLiveUiState,
    onToggleMute: () -> Unit,
    onInterrupt: () -> Unit,
    onEndSession: () -> Unit,
    onExpandFullStage: () -> Unit,
    onApproveOnScreen: () -> Unit,
    onDenyPending: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val reduceMotion = LocalCodeGramReduceMotion.current
    val scope = rememberCoroutineScope()

    var expanded by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val orbSizePx = with(density) { 54.dp.toPx() }
        val marginPx = with(density) { 12.dp.toPx() }
        val topSafePx = with(density) { 64.dp.toPx() }
        val bottomSafePx = with(density) { 112.dp.toPx() }

        val animX = remember { Animatable((widthPx - orbSizePx - marginPx).coerceAtLeast(0f)) }
        val animY = remember { Animatable((heightPx * 0.56f).coerceIn(topSafePx, (heightPx - orbSizePx - bottomSafePx).coerceAtLeast(topSafePx))) }

        LaunchedEffect(widthPx, heightPx) {
            val snap = JarvisEdgeSnapHelper.snapToNearestEdge(
                currentXPx = animX.value,
                currentYPx = animY.value,
                containerWidthPx = widthPx,
                containerHeightPx = heightPx,
                bubbleSizePx = orbSizePx,
                horizontalMarginPx = marginPx,
                topMarginPx = topSafePx,
                bottomMarginPx = bottomSafePx
            )
            animX.snapTo(snap.xPx)
            animY.snapTo(snap.yPx)
        }

        // Dual safety confirmation card docked cleanly near top
        uiState.pendingConfirmation?.let { pending ->
            JarvisSafetyConfirmCard(
                pending = pending,
                onApprove = onApproveOnScreen,
                onDeny = onDenyPending,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp, vertical = 68.dp)
            )
        }

        // Floating Mini Orb <-> Mini Pill
        Box(
            modifier = Modifier
                .offset {
                    val x = if (expanded) {
                        animX.value.coerceIn(marginPx, (widthPx - with(density) { 216.dp.toPx() } - marginPx).coerceAtLeast(marginPx))
                    } else {
                        animX.value
                    }
                    IntOffset(x.roundToInt(), animY.value.roundToInt())
                }
                .pointerInput(widthPx, heightPx, expanded) {
                    if (!expanded) {
                        detectDragGestures(
                            onDragEnd = {
                                val snap = JarvisEdgeSnapHelper.snapToNearestEdge(
                                    currentXPx = animX.value,
                                    currentYPx = animY.value,
                                    containerWidthPx = widthPx,
                                    containerHeightPx = heightPx,
                                    bubbleSizePx = orbSizePx,
                                    horizontalMarginPx = marginPx,
                                    topMarginPx = topSafePx,
                                    bottomMarginPx = bottomSafePx
                                )
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                scope.launch {
                                    if (reduceMotion) {
                                        animX.snapTo(snap.xPx)
                                        animY.snapTo(snap.yPx)
                                    } else {
                                        launch {
                                            animX.animateTo(
                                                snap.xPx,
                                                spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
                                            )
                                        }
                                        launch {
                                            animY.animateTo(
                                                snap.yPx,
                                                spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)
                                            )
                                        }
                                    }
                                }
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                scope.launch {
                                    animX.snapTo((animX.value + dragAmount.x).coerceIn(0f, (widthPx - orbSizePx).coerceAtLeast(0f)))
                                    animY.snapTo((animY.value + dragAmount.y).coerceIn(topSafePx, (heightPx - orbSizePx - bottomSafePx).coerceAtLeast(topSafePx)))
                                }
                            }
                        )
                    }
                }
        ) {
            AnimatedContent(
                targetState = expanded,
                transitionSpec = {
                    if (reduceMotion) {
                        fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                    } else {
                        (fadeIn(tween(160)) + scaleIn(tween(180), initialScale = 0.85f)) togetherWith
                            (fadeOut(tween(120)) + scaleOut(tween(140), targetScale = 0.85f))
                    }
                },
                label = "jarvisOrbPillMorph"
            ) { isPill ->
                if (!isPill) {
                    MiniAuroraOrbNode(
                        connectionState = uiState.connectionState,
                        micRms = uiState.micRms,
                        outputRms = uiState.outputRms,
                        isMuted = uiState.isMuted,
                        reduceMotion = reduceMotion,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            expanded = true
                        }
                    )
                } else {
                    val pillBg = if (c.isDark) Color(0xF00A1638) else Color(0xF8FFFFFF)
                    val pillBorder = if (c.isDark) Color(0xFF4C8BF5).copy(alpha = 0.45f) else c.accent.copy(alpha = 0.35f)
                    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = pillBg,
                        border = BorderStroke(1.dp, pillBorder),
                        shadowElevation = 8.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    expanded = false
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_jarvis_wave, "Collapse mini orb", size = 18.dp, tint = c.accent)
                            }
                            IconButton(onClick = onToggleMute, modifier = Modifier.size(40.dp)) {
                                CodeGramSvgIcon(
                                    if (uiState.isMuted) R.drawable.ic_mic_off else R.drawable.ic_mic,
                                    if (uiState.isMuted) "Unmute microphone" else "Mute microphone",
                                    size = 18.dp,
                                    tint = if (uiState.isMuted) amber else c.textPrimary
                                )
                            }
                            IconButton(onClick = onInterrupt, modifier = Modifier.size(40.dp)) {
                                CodeGramSvgIcon(R.drawable.ic_stop_square, "Interrupt speaking", size = 17.dp, tint = c.accent)
                            }
                            IconButton(
                                onClick = {
                                    expanded = false
                                    onExpandFullStage()
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_expand, "Open full Jarvis stage", size = 17.dp, tint = c.textPrimary)
                            }
                            IconButton(
                                onClick = {
                                    expanded = false
                                    onEndSession()
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_close, "End Jarvis session", size = 18.dp, tint = c.danger)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniAuroraOrbNode(
    connectionState: JarvisConnectionState,
    micRms: Float,
    outputRms: Float,
    isMuted: Boolean,
    reduceMotion: Boolean,
    onClick: () -> Unit
) {
    val energy = when (connectionState) {
        JarvisConnectionState.SPEAKING -> outputRms.coerceIn(0.25f, 1f)
        JarvisConnectionState.LISTENING -> micRms.coerceIn(0.08f, 1f)
        else -> 0.15f
    }
    val transition = rememberInfiniteTransition(label = "miniOrbPulse")
    val animPulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "miniPulse"
    )
    val pulse = if (reduceMotion) 0.5f else animPulse

    val accent = when {
        isMuted -> Color(0xFFFBBF24)
        connectionState == JarvisConnectionState.LISTENING -> Color(0xFF34D399)
        connectionState == JarvisConnectionState.SPEAKING -> Color(0xFF60A5FA)
        connectionState == JarvisConnectionState.TOOL_RUNNING || connectionState == JarvisConnectionState.THINKING -> Color(0xFFA78BFA)
        else -> Color(0xFF3B82F6)
    }

    Box(
        modifier = Modifier
            .size(54.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "Jarvis active — tap for controls" },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = size.minDimension * 0.36f
            drawCircle(
                color = accent.copy(alpha = 0.22f + energy * 0.18f),
                radius = r + pulse * 5.dp.toPx() + energy * 4.dp.toPx()
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = 0.9f), Color(0xFF0A1638))
                ),
                radius = r
            )
            drawCircle(
                color = accent.copy(alpha = 0.75f),
                radius = r,
                style = Stroke(width = 1.6.dp.toPx())
            )
        }
        CodeGramSvgIcon(
            resId = if (isMuted) R.drawable.ic_mic_off else R.drawable.ic_jarvis_wave,
            contentDescription = null,
            size = 19.dp,
            tint = Color.White
        )
    }
}

/**
 * Dual-confirmation safety card used on BOTH Full Jarvis Stage and Mini Bubble overlay.
 * Requires BOTH spoken confirmation AND on-screen tap before executing sensitive actions.
 */
@Composable
fun JarvisSafetyConfirmCard(
    pending: JarvisPendingConfirmation,
    onApprove: () -> Unit,
    onDeny: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (c.isDark) Color(0xF50A1638) else Color.White,
        border = BorderStroke(1.2.dp, amber.copy(alpha = 0.55f)),
        shadowElevation = 10.dp
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CodeGramSvgIcon(R.drawable.ic_shield_alert, null, size = 18.dp, tint = amber)
                Text(pending.title, color = amber, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
            }
            if (pending.needsReAskAfterReconnect) {
                Text(
                    text = "Reconnected — please confirm again before executing.",
                    color = amber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Text(
                text = pending.detail,
                color = c.textPrimary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = (if (!pending.requiresOnScreenTapOnly && pending.spokenConfirmed) emerald else c.chip)
                        .copy(alpha = if (!pending.requiresOnScreenTapOnly && pending.spokenConfirmed) 0.16f else 1f),
                    border = BorderStroke(1.dp, if (!pending.requiresOnScreenTapOnly && pending.spokenConfirmed) emerald else c.border)
                ) {
                    Text(
                        text = when {
                            pending.requiresOnScreenTapOnly -> "Tap-only action"
                            pending.spokenConfirmed -> "Voice confirmed"
                            else -> "Say \"confirm\""
                        },
                        color = if (!pending.requiresOnScreenTapOnly && pending.spokenConfirmed) emerald else c.textMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = (if (pending.onScreenApproved) emerald else c.chip).copy(alpha = if (pending.onScreenApproved) 0.16f else 1f),
                    border = BorderStroke(1.dp, if (pending.onScreenApproved) emerald else c.border)
                ) {
                    Text(
                        text = if (pending.onScreenApproved) "Tap approved" else "Tap Approve",
                        color = if (pending.onScreenApproved) emerald else c.textMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = if (pending.onScreenApproved) emerald else c.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .clickable(enabled = !pending.onScreenApproved, onClick = onApprove)
                ) {
                    Text(
                        text = if (pending.onScreenApproved) "Approved" else "Approve",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = c.danger.copy(alpha = 0.14f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .clickable(onClick = onDeny)
                ) {
                    Text(
                        text = "Deny",
                        color = c.danger,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}
