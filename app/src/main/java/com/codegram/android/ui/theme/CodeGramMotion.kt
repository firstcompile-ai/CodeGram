package com.codegram.android.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/**
 * Pure, unit-testable shimmer math & Reduce Motion fallback.
 */
object CodeGramShimmerMath {
    const val DURATION_MS = 1250
    const val START_PROGRESS = -0.5f
    const val END_PROGRESS = 1.5f
    const val STATIC_REDUCE_MOTION_PROGRESS = 0.42f

    fun isReduceMotionEnabled(animatorDurationScale: Float): Boolean =
        animatorDurationScale <= 0f

    fun resolveEffectiveProgress(
        animatedProgress: Float,
        animatorDurationScale: Float
    ): Float {
        return if (isReduceMotionEnabled(animatorDurationScale)) {
            STATIC_REDUCE_MOTION_PROGRESS
        } else {
            animatedProgress.coerceIn(START_PROGRESS, END_PROGRESS)
        }
    }

    /** Computes diagonal (~22 deg) shimmer band start/end offsets across a surface. */
    fun diagonalOffsets(width: Float, height: Float, progress: Float): Pair<Offset, Offset> {
        val band = (width * 0.55f).coerceAtLeast(140f)
        val cx = progress * (width + band) - band * 0.5f
        val dy = height * 0.40f // ~22 degree diagonal slope
        return Offset(cx - band * 0.5f, 0f) to Offset(cx + band * 0.5f, dy.coerceAtLeast(48f))
    }
}

object CodeGramSprings {
    val BouncyEntrance = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMediumLow
    )
    val SnappySpring = spring<Float>(
        dampingRatio = 0.62f,
        stiffness = Spring.StiffnessMedium
    )
    val BouncyOffset = spring<IntOffset>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMediumLow
    )
}

object SapphireShimmerPalette {
    val DarkSheen = listOf(
        Color(0x000A163D),
        Color(0x241D4ED8),
        Color(0x3860A5FA),
        Color(0x241D4ED8),
        Color(0x000A163D)
    )
    val LightSheen = listOf(
        Color(0x00E8F0FE),
        Color(0x242563EB),
        Color(0x3D60A5FA),
        Color(0x242563EB),
        Color(0x00E8F0FE)
    )
    val DarkSkeleton = listOf(
        Color(0xFF141824),
        Color(0xFF1B2B52),
        Color(0xFF2B4C8C),
        Color(0xFF1B2B52),
        Color(0xFF141824)
    )
    val LightSkeleton = listOf(
        Color(0xFFE9EFF8),
        Color(0xFFD5E3FB),
        Color(0xFFC2D7FB),
        Color(0xFFD5E3FB),
        Color(0xFFE9EFF8)
    )
    val DarkBorderGlint = listOf(
        Color(0x000A163D),
        Color(0x663B82F6),
        Color(0xAA93C5FD),
        Color(0x663B82F6),
        Color(0x000A163D)
    )
    val LightBorderGlint = listOf(
        Color(0x00E8F0FE),
        Color(0x662563EB),
        Color(0x9960A5FA),
        Color(0x662563EB),
        Color(0x00E8F0FE)
    )
}

/** Single shared root shimmer clock provided once at app root (zero per-card transitions). */
val LocalCodeGramShimmerProgress = compositionLocalOf { CodeGramShimmerMath.STATIC_REDUCE_MOTION_PROGRESS }
val LocalCodeGramReduceMotion = compositionLocalOf { false }

@Composable
fun CodeGramShimmerHost(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val animatorScale = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        }.getOrDefault(1f)
    }
    val reduceMotion = CodeGramShimmerMath.isReduceMotionEnabled(animatorScale)

    val rawProgress = if (reduceMotion) {
        CodeGramShimmerMath.STATIC_REDUCE_MOTION_PROGRESS
    } else {
        val transition = rememberInfiniteTransition(label = "codegramRootShimmer")
        val value by transition.animateFloat(
            initialValue = CodeGramShimmerMath.START_PROGRESS,
            targetValue = CodeGramShimmerMath.END_PROGRESS,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = CodeGramShimmerMath.DURATION_MS,
                    easing = LinearEasing
                ),
                repeatMode = RepeatMode.Restart
            ),
            label = "rootShimmerProgress"
        )
        value
    }
    val effective = CodeGramShimmerMath.resolveEffectiveProgress(rawProgress, animatorScale)

    CompositionLocalProvider(
        LocalCodeGramShimmerProgress provides effective,
        LocalCodeGramReduceMotion provides reduceMotion
    ) {
        content()
    }
}

/**
 * Continuous diagonal (~22 deg) Midnight Sapphire Glass light sweep + subtle border glint.
 * Uses drawWithContent (GPU draw phase only — ZERO per-frame recomposition).
 */
fun Modifier.sapphireCardShimmer(
    cornerRadius: Dp = 16.dp,
    borderHighlight: Boolean = true
): Modifier = composed {
    val progress = LocalCodeGramShimmerProgress.current
    val isDark = CodeGramThemeTokens.colors.isDark
    val sheenColors = if (isDark) SapphireShimmerPalette.DarkSheen else SapphireShimmerPalette.LightSheen
    val borderColors = if (isDark) SapphireShimmerPalette.DarkBorderGlint else SapphireShimmerPalette.LightBorderGlint

    this.drawWithContent {
        drawContent()
        val r = cornerRadius.toPx()
        val cr = CornerRadius(r, r)
        val (start, end) = CodeGramShimmerMath.diagonalOffsets(size.width, size.height, progress)
        val sweepBrush = Brush.linearGradient(colors = sheenColors, start = start, end = end)
        drawRoundRect(brush = sweepBrush, cornerRadius = cr, size = size)
        if (borderHighlight) {
            val borderBrush = Brush.linearGradient(colors = borderColors, start = start, end = end)
            drawRoundRect(
                brush = borderBrush,
                cornerRadius = cr,
                size = size,
                style = Stroke(width = 1.dp.toPx())
            )
        }
    }
}

/**
 * High-clarity Midnight Sapphire Glass skeleton loading placeholder shimmer.
 */
fun Modifier.sapphireSkeletonShimmer(
    cornerRadius: Dp = 12.dp
): Modifier = composed {
    val progress = LocalCodeGramShimmerProgress.current
    val isDark = CodeGramThemeTokens.colors.isDark
    val colors = if (isDark) SapphireShimmerPalette.DarkSkeleton else SapphireShimmerPalette.LightSkeleton

    this.drawBehind {
        val r = cornerRadius.toPx()
        val (start, end) = CodeGramShimmerMath.diagonalOffsets(size.width, size.height, progress)
        val brush = Brush.linearGradient(colors = colors, start = start, end = end)
        drawRoundRect(brush = brush, cornerRadius = CornerRadius(r, r), size = size)
    }
}

/**
 * Left-to-right Midnight Sapphire shimmer sweep directly over Thinking... and active tool labels.
 */
fun Modifier.sapphireTextShimmer(): Modifier = composed {
    val progress = LocalCodeGramShimmerProgress.current
    val isDark = CodeGramThemeTokens.colors.isDark
    val glint = if (isDark) Color(0xFF93C5FD) else Color(0xFF2563EB)
    val soft = Color.Transparent

    this
        .graphicsLayer(alpha = 0.99f)
        .drawWithContent {
            drawContent()
            val band = (size.width * 0.45f).coerceAtLeast(80f)
            val cx = progress * (size.width + band) - band * 0.5f
            val brush = Brush.linearGradient(
                colors = listOf(soft, glint.copy(alpha = 0.55f), soft),
                start = Offset(cx - band * 0.5f, 0f),
                end = Offset(cx + band * 0.5f, 0f)
            )
            drawRect(brush = brush, size = Size(size.width, size.height), blendMode = BlendMode.SrcAtop)
        }
}

/**
 * Animated sweeping Midnight Sapphire border glow around the Chat Composer while AI streams.
 * Smoothly fades out when idle.
 */
fun Modifier.sapphireComposerPulseBorder(
    isStreaming: Boolean,
    cornerRadius: Dp = 24.dp
): Modifier = composed {
    val progress = LocalCodeGramShimmerProgress.current
    val isDark = CodeGramThemeTokens.colors.isDark
    val glowAlpha by animateFloatAsState(
        targetValue = if (isStreaming) 1f else 0f,
        animationSpec = CodeGramSprings.SnappySpring,
        label = "composerPulseAlpha"
    )
    val pulseColors = if (isDark) {
        listOf(
            Color(0x000A163D),
            Color(0xAA2563EB),
            Color(0xFF93C5FD),
            Color(0xAA2563EB),
            Color(0x000A163D)
        )
    } else {
        listOf(
            Color(0x00E8F0FE),
            Color(0x991D4ED8),
            Color(0xCC3B82F6),
            Color(0x991D4ED8),
            Color(0x00E8F0FE)
        )
    }

    this.drawWithContent {
        drawContent()
        if (glowAlpha > 0.01f) {
            val r = cornerRadius.toPx()
            val (start, end) = CodeGramShimmerMath.diagonalOffsets(size.width, size.height, progress)
            val brush = Brush.linearGradient(colors = pulseColors, start = start, end = end)
            drawRoundRect(
                brush = brush,
                cornerRadius = CornerRadius(r, r),
                size = size,
                alpha = glowAlpha,
                style = Stroke(width = 1.6.dp.toPx())
            )
        }
    }
}

/**
 * Snappy bouncy press scale (0.94f -> 1.0f) with optional subtle haptic feedback.
 */
fun Modifier.bouncyPressScale(
    enabled: Boolean = true,
    pressedScale: Float = 0.94f,
    enableHaptics: Boolean = true,
    onClick: (() -> Unit)? = null
): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val isPressed by src.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val reduceMotion = LocalCodeGramReduceMotion.current

    LaunchedEffect(isPressed, enabled, enableHaptics) {
        if (isPressed && enabled && enableHaptics) {
            runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        }
    }

    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled && !reduceMotion) pressedScale else 1f,
        animationSpec = CodeGramSprings.SnappySpring,
        label = "bouncyPressScale"
    )
    val base = this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
    if (onClick != null) {
        base.clickable(
            interactionSource = src,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
    } else {
        base
    }
}

/** Reusable shimmering skeleton card row for async lists (Models, Repos, Branches, Recent, Files). */
@Composable
fun SapphireSkeletonRow(
    modifier: Modifier = Modifier,
    showLeadingIcon: Boolean = true
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .sapphireSkeletonShimmer(cornerRadius = 14.dp)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showLeadingIcon) {
            Box(modifier = Modifier.size(22.dp).sapphireSkeletonShimmer(cornerRadius = 6.dp))
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Box(modifier = Modifier.fillMaxWidth(0.58f).height(12.dp).sapphireSkeletonShimmer(cornerRadius = 6.dp))
            Box(modifier = Modifier.fillMaxWidth(0.36f).height(9.dp).sapphireSkeletonShimmer(cornerRadius = 5.dp))
        }
    }
}

@Composable
fun SapphireSkeletonList(count: Int = 3) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(count) {
            SapphireSkeletonRow()
        }
    }
}
