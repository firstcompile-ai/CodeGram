package com.codegram.android.ui.voice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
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
import com.codegram.android.runtime.JarvisLiquidSpherePhysics
import com.codegram.android.runtime.JarvisLiveUiState
import com.codegram.android.runtime.JarvisPendingConfirmation
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.LocalCodeGramReduceMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Playful **3D Glassmorphic Liquid Sphere** floating bubble over Chat, Terminal, Files, Git, & Preview.
 * - Free placement ANYWHERE inside safe bounds (including dead center) — zero forced edge snap.
 * - Momentum throw with damped elastic wall bounce + light haptic tick.
 * - Velocity-driven squish/stretch wobble & tilt + 5-dot fading motion trail ONLY when moving.
 * - 1-tap opens glassmorphic mini pill (Mute, Interrupt, Full View, End — 48dp icon-only targets).
 * - Double-tap toggles Mute/Unmute instantly with haptic pop & liquid color shift.
 * - Drag-to-bottom magnetic glass `X` dismiss zone ends the session cleanly.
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
    var isDragging by remember { mutableStateOf(false) }
    var overDismiss by remember { mutableStateOf(false) }
    var trail by remember { mutableStateOf<List<JarvisLiquidSpherePhysics.TrailPoint>>(emptyList()) }
    var wobble by remember { mutableStateOf(JarvisLiquidSpherePhysics.WobbleState(1f, 1f, 0f)) }
    var flingJob by remember { mutableStateOf<Job?>(null) }
    var initializedPos by remember { mutableStateOf(false) }
    val ripple = remember { Animatable(0f) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().imePadding()) {
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val orbSizeDp = 58.dp
        val orbSizePx = with(density) { orbSizeDp.toPx() }
        val marginPx = with(density) { 10.dp.toPx() }
        val topSafePx = with(density) { 64.dp.toPx() }
        val bottomSafePx = with(density) { 96.dp.toPx() }
        val pillWidthPx = with(density) { 216.dp.toPx() }
        val pillHeightPx = with(density) { 56.dp.toPx() }
        val dismissSizeDp = 58.dp
        val dismissCenterX = widthPx / 2f
        val dismissCenterY = heightPx - with(density) { 108.dp.toPx() }
        val dismissHitRadiusPx = with(density) { 52.dp.toPx() }

        val bounds = remember(widthPx, heightPx, orbSizePx) {
            JarvisLiquidSpherePhysics.safeBounds(
                containerWidthPx = widthPx,
                containerHeightPx = heightPx,
                bubbleSizePx = orbSizePx,
                horizontalMarginPx = marginPx,
                topMarginPx = topSafePx,
                bottomMarginPx = bottomSafePx
            )
        }

        var posX by remember { mutableFloatStateOf((widthPx - orbSizePx - marginPx).coerceAtLeast(marginPx)) }
        var posY by remember { mutableFloatStateOf((heightPx * 0.56f).coerceIn(bounds.minY, bounds.maxY)) }

        LaunchedEffect(bounds) {
            if (!initializedPos) {
                posX = bounds.maxX
                posY = (heightPx * 0.56f).coerceIn(bounds.minY, bounds.maxY)
                initializedPos = true
            } else {
                val (cx, cy) = JarvisLiquidSpherePhysics.clampFreePosition(posX, posY, bounds)
                posX = cx
                posY = cy
            }
        }

        val liquidPalette = liquidColorsFor(uiState.connectionState, uiState.isMuted)

        // Tap outside expanded mini pill to collapse back to sphere smoothly
        if (expanded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { expanded = false }
            )
        }

        // Safety gate confirmation card docked cleanly near top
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

        // Soft glowing motion trail (drawn ONLY while moving — zero battery waste when idle)
        if (trail.isNotEmpty() && !reduceMotion && !expanded) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radiusBase = orbSizePx * 0.24f
                trail.forEachIndexed { idx, pt ->
                    val frac = (idx + 1).toFloat() / trail.size.toFloat()
                    drawCircle(
                        color = liquidPalette.first.copy(alpha = frac * 0.28f),
                        radius = radiusBase * (0.45f + frac * 0.55f),
                        center = Offset(pt.x + orbSizePx / 2f, pt.y + orbSizePx / 2f)
                    )
                }
            }
        }

        // Magnetic Bottom-Center Glass `X` Dismiss Zone (visible ONLY while dragging)
        AnimatedVisibility(
            visible = isDragging && !expanded,
            enter = fadeIn(tween(150)) + scaleIn(tween(180), initialScale = 0.72f),
            exit = fadeOut(tween(150)) + scaleOut(tween(160), targetScale = 0.72f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 78.dp)
        ) {
            val scale by animateFloatAsState(
                targetValue = if (overDismiss) 1.18f else 1f,
                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                label = "dismissScale"
            )
            Surface(
                shape = CircleShape,
                color = if (overDismiss) Color(0xCCEF4444) else if (c.isDark) Color(0xCC0D1838) else Color(0xE6FFFFFF),
                border = BorderStroke(
                    width = 1.4.dp,
                    color = if (overDismiss) Color(0xFFFCA5A5) else if (c.isDark) Color(0x66FFFFFF) else Color(0x400A1638)
                ),
                shadowElevation = if (overDismiss) 12.dp else 6.dp,
                modifier = Modifier
                    .size(dismissSizeDp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_close,
                        contentDescription = "Drop here to close Jarvis",
                        size = 24.dp,
                        tint = if (overDismiss) Color.White else if (c.isDark) Color(0xFFFCA5A5) else Color(0xFFDC2626)
                    )
                }
            }
        }

        // Free-Moving 3D Glassmorphic Liquid Sphere <-> Mini Pill
        val (displayX, displayY) = if (expanded) {
            JarvisLiquidSpherePhysics.anchorMiniPill(
                bubbleX = posX,
                bubbleY = posY,
                bubbleSizePx = orbSizePx,
                pillWidthPx = pillWidthPx,
                pillHeightPx = pillHeightPx,
                containerWidthPx = widthPx,
                containerHeightPx = heightPx,
                marginPx = marginPx,
                topMarginPx = topSafePx,
                bottomMarginPx = bottomSafePx
            )
        } else {
            posX to posY
        }

        Box(
            modifier = Modifier
                .offset { IntOffset(displayX.roundToInt(), displayY.roundToInt()) }
                .pointerInput(bounds, expanded, reduceMotion) {
                    if (!expanded) {
                        val tracker = VelocityTracker()
                        detectDragGestures(
                            onDragStart = {
                                flingJob?.cancel()
                                tracker.resetTracking()
                                isDragging = true
                                overDismiss = false
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                tracker.addPosition(change.uptimeMillis, Offset(posX, posY))
                                val rawX = (posX + dragAmount.x).coerceIn(0f, (widthPx - orbSizePx).coerceAtLeast(0f))
                                val rawY = (posY + dragAmount.y).coerceIn(topSafePx, (heightPx - orbSizePx).coerceAtLeast(topSafePx))
                                val dismissEval = JarvisLiquidSpherePhysics.evaluateDismissZone(
                                    bubbleX = rawX,
                                    bubbleY = rawY,
                                    bubbleSizePx = orbSizePx,
                                    dismissCenterX = dismissCenterX,
                                    dismissCenterY = dismissCenterY,
                                    hitRadiusPx = dismissHitRadiusPx
                                )
                                if (dismissEval.isInside && !overDismiss) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                overDismiss = dismissEval.isInside
                                posX = dismissEval.snappedX
                                posY = dismissEval.snappedY
                                val v = tracker.calculateVelocity()
                                wobble = if (reduceMotion) {
                                    JarvisLiquidSpherePhysics.WobbleState(1f, 1f, 0f)
                                } else {
                                    JarvisLiquidSpherePhysics.computeWobble(v.x, v.y)
                                }
                                if (!reduceMotion && JarvisLiquidSpherePhysics.shouldEmitTrail(v.x, v.y)) {
                                    trail = JarvisLiquidSpherePhysics.pushTrailPoint(trail, posX, posY)
                                }
                            },
                            onDragCancel = {
                                isDragging = false
                                overDismiss = false
                                wobble = JarvisLiquidSpherePhysics.WobbleState(1f, 1f, 0f)
                                trail = emptyList()
                            },
                            onDragEnd = {
                                val wasDismiss = overDismiss
                                isDragging = false
                                overDismiss = false
                                if (wasDismiss) {
                                    trail = emptyList()
                                    wobble = JarvisLiquidSpherePhysics.WobbleState(1f, 1f, 0f)
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onEndSession()
                                    return@detectDragGestures
                                }
                                val vel = tracker.calculateVelocity()
                                val (initVx, initVy) = JarvisLiquidSpherePhysics.clampVelocity(vel.x, vel.y)
                                if (reduceMotion) {
                                    val (cx, cy) = JarvisLiquidSpherePhysics.clampFreePosition(posX, posY, bounds)
                                    posX = cx
                                    posY = cy
                                    wobble = JarvisLiquidSpherePhysics.WobbleState(1f, 1f, 0f)
                                    trail = emptyList()
                                    return@detectDragGestures
                                }
                                flingJob?.cancel()
                                flingJob = scope.launch {
                                    var vx = initVx
                                    var vy = initVy
                                    var lastNanos = withFrameNanos { it }
                                    var bounceSquish = 0f
                                    var frames = 0
                                    while (frames < 180) {
                                        val now = withFrameNanos { it }
                                        val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0.004f, 0.04f)
                                        lastNanos = now
                                        val step = JarvisLiquidSpherePhysics.stepFling(posX, posY, vx, vy, dt, bounds)
                                        posX = step.x
                                        posY = step.y
                                        vx = step.vx
                                        vy = step.vy
                                        if (step.bounced && step.bounceStrength > 0.14f) {
                                            bounceSquish = step.bounceStrength
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        } else {
                                            bounceSquish *= 0.80f
                                        }
                                        wobble = JarvisLiquidSpherePhysics.computeWobble(vx, vy, bounceSquish)
                                        trail = if (JarvisLiquidSpherePhysics.shouldEmitTrail(vx, vy)) {
                                            JarvisLiquidSpherePhysics.pushTrailPoint(trail, posX, posY)
                                        } else if (trail.isNotEmpty()) {
                                            trail.drop(1)
                                        } else {
                                            emptyList()
                                        }
                                        if (!step.isMoving && bounceSquish < 0.02f) break
                                        frames++
                                    }
                                    wobble = JarvisLiquidSpherePhysics.WobbleState(1f, 1f, 0f)
                                    trail = emptyList()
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
                        (fadeIn(tween(160)) + scaleIn(tween(180), initialScale = 0.84f)) togetherWith
                            (fadeOut(tween(120)) + scaleOut(tween(140), targetScale = 0.84f))
                    }
                },
                label = "jarvisLiquidPillMorph"
            ) { isPill ->
                if (!isPill) {
                    LiquidGlassSphereNode(
                        connectionState = uiState.connectionState,
                        micRms = uiState.micRms,
                        outputRms = uiState.outputRms,
                        isMuted = uiState.isMuted,
                        isDark = c.isDark,
                        overDismiss = overDismiss,
                        wobble = wobble,
                        rippleProgress = ripple.value,
                        reduceMotion = reduceMotion,
                        onSingleTap = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch {
                                ripple.snapTo(0f)
                                ripple.animateTo(1f, tween(340))
                                ripple.snapTo(0f)
                            }
                            expanded = true
                        },
                        onDoubleTap = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            scope.launch {
                                ripple.snapTo(0f)
                                ripple.animateTo(1f, tween(360))
                                ripple.snapTo(0f)
                            }
                            onToggleMute()
                        }
                    )
                } else {
                    val pillBg = if (c.isDark) Color(0xEB091536) else Color(0xF5FFFFFF)
                    val pillBorder = if (c.isDark) liquidPalette.first.copy(alpha = 0.55f) else c.accent.copy(alpha = 0.35f)
                    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = pillBg,
                        border = BorderStroke(1.2.dp, pillBorder),
                        shadowElevation = 12.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(0.dp)
                        ) {
                            IconButton(onClick = onToggleMute, modifier = Modifier.size(48.dp)) {
                                CodeGramSvgIcon(
                                    if (uiState.isMuted) R.drawable.ic_mic_off else R.drawable.ic_mic,
                                    if (uiState.isMuted) "Unmute microphone" else "Mute microphone",
                                    size = 20.dp,
                                    tint = if (uiState.isMuted) amber else c.textPrimary
                                )
                            }
                            IconButton(onClick = onInterrupt, modifier = Modifier.size(48.dp)) {
                                CodeGramSvgIcon(R.drawable.ic_stop_square, "Interrupt speaking", size = 19.dp, tint = c.accent)
                            }
                            IconButton(
                                onClick = {
                                    expanded = false
                                    onExpandFullStage()
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_expand, "Open full Jarvis stage", size = 19.dp, tint = c.textPrimary)
                            }
                            IconButton(
                                onClick = {
                                    expanded = false
                                    onEndSession()
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_close, "End Jarvis session", size = 20.dp, tint = c.danger)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun liquidColorsFor(state: JarvisConnectionState, isMuted: Boolean): Triple<Color, Color, Color> = when {
    isMuted -> Triple(Color(0xFFFBBF24), Color(0xFFD97706), Color(0xFF451A03))
    state == JarvisConnectionState.SPEAKING -> Triple(Color(0xFF2DD4BF), Color(0xFF38BDF8), Color(0xFF0A244D))
    state == JarvisConnectionState.LISTENING -> Triple(Color(0xFF34D399), Color(0xFF06B6D4), Color(0xFF064E3B))
    state == JarvisConnectionState.THINKING || state == JarvisConnectionState.TOOL_RUNNING ->
        Triple(Color(0xFFA78BFA), Color(0xFF2DD4BF), Color(0xFF1E1B4B))
    state == JarvisConnectionState.ERROR -> Triple(Color(0xFFF87171), Color(0xFFEF4444), Color(0xFF450A0A))
    else -> Triple(Color(0xFF38BDF8), Color(0xFF2563EB), Color(0xFF0A1638))
}

@Composable
private fun LiquidGlassSphereNode(
    connectionState: JarvisConnectionState,
    micRms: Float,
    outputRms: Float,
    isMuted: Boolean,
    isDark: Boolean,
    overDismiss: Boolean,
    wobble: JarvisLiquidSpherePhysics.WobbleState,
    rippleProgress: Float,
    reduceMotion: Boolean,
    onSingleTap: () -> Unit,
    onDoubleTap: () -> Unit
) {
    val energy = when (connectionState) {
        JarvisConnectionState.SPEAKING -> outputRms.coerceIn(0.24f, 1f)
        JarvisConnectionState.LISTENING -> micRms.coerceIn(0.08f, 1f)
        JarvisConnectionState.THINKING, JarvisConnectionState.TOOL_RUNNING -> 0.44f
        else -> 0.14f
    }

    val transition = rememberInfiniteTransition(label = "liquidSphere")
    val animDrift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(5400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "liquidDrift"
    )
    val animPulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "liquidPulse"
    )
    val driftRad = if (reduceMotion) 0f else (animDrift * PI / 180.0).toFloat()
    val pulse = if (reduceMotion) 0.5f else animPulse

    val palette = if (overDismiss) {
        Triple(Color(0xFFF87171), Color(0xFFEF4444), Color(0xFF450A0A))
    } else {
        liquidColorsFor(connectionState, isMuted)
    }

    Box(
        modifier = Modifier
            .size(58.dp)
            .graphicsLayer {
                scaleX = wobble.scaleX
                scaleY = wobble.scaleY
                rotationZ = wobble.tiltDegrees
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onSingleTap() },
                    onDoubleTap = { onDoubleTap() }
                )
            }
            .semantics { contentDescription = "Jarvis liquid sphere — tap for controls, double-tap to mute" },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c = center
            val r = size.minDimension * 0.40f

            // 1. Soft ambient elevation shadow / luminous glow halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        palette.first.copy(alpha = if (isDark) 0.42f else 0.30f),
                        palette.second.copy(alpha = if (isDark) 0.14f else 0.10f),
                        Color.Transparent
                    ),
                    center = c,
                    radius = r + 12.dp.toPx() + pulse * 3.dp.toPx() + energy * 4.dp.toPx()
                ),
                radius = r + 12.dp.toPx() + pulse * 3.dp.toPx() + energy * 4.dp.toPx(),
                center = c
            )

            // 2. Touch ripple ring
            if (rippleProgress > 0.01f) {
                drawCircle(
                    color = Color.White.copy(alpha = (1f - rippleProgress) * 0.65f),
                    radius = r * (0.9f + rippleProgress * 0.55f),
                    center = c,
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            // 3. Drifting 3D translucent liquid body
            val liquidOffset = Offset(
                c.x + cos(driftRad) * r * 0.32f,
                c.y + sin(driftRad) * r * 0.28f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.62f),
                        palette.first.copy(alpha = 0.92f),
                        palette.second.copy(alpha = 0.88f),
                        palette.third.copy(alpha = 0.96f)
                    ),
                    center = liquidOffset,
                    radius = r * 1.45f
                ),
                radius = r,
                center = c
            )

            // 4. Curved top-left glass specular highlight
            drawArc(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.85f),
                        Color.White.copy(alpha = 0.0f)
                    )
                ),
                startAngle = 200f,
                sweepAngle = 72f,
                useCenter = false,
                topLeft = Offset(c.x - r * 0.72f, c.y - r * 0.74f),
                size = Size(r * 1.44f, r * 1.44f),
                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
            )

            // 5. Crisp thin glass rim
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.70f),
                        palette.first.copy(alpha = 0.30f),
                        Color.White.copy(alpha = 0.35f)
                    )
                ),
                radius = r,
                center = c,
                style = Stroke(width = 1.2.dp.toPx())
            )
        }

        val iconScale = 1f + energy * 0.14f
        CodeGramSvgIcon(
            resId = when {
                overDismiss -> R.drawable.ic_close
                isMuted -> R.drawable.ic_mic_off
                else -> R.drawable.ic_jarvis_wave
            },
            contentDescription = null,
            size = (20f * iconScale).dp,
            tint = Color.White
        )
    }
}

/**
 * Dual-confirmation / tap-only safety card used on BOTH Full Jarvis Stage and Mini Bubble overlay.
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
