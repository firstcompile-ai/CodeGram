package com.codegram.android.ui.voice

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.codegram.android.runtime.JarvisBubbleFaceStyle
import com.codegram.android.runtime.JarvisFaceMood
import com.codegram.android.runtime.JarvisLiquidSpherePhysics
import com.codegram.android.runtime.JarvisVisionState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * High-craft 60fps Canvas-rendered expressive Robotic Face for Jarvis's floating bubble.
 * Supports `CYBER_VISOR` and `MINI_BOT` styles with zero heavy bitmaps and zero emojis.
 *
 * Clear at-a-glance vision indicator:
 * - Eyes CLOSED (slits) + calm dim border -> NOT watching screen.
 * - Eyes OPEN (glowing iris + blink + subtle scan) + pulsing live corner dot -> WATCHING screen.
 * - Real-time micro-expressions for Happy, Sad, Angry/Alert, Surprised, Confused, Thinking,
 *   Speaking (RMS-synced mouth waveform), Listening, Sleep, and Thermal Paused.
 */
@Composable
fun JarvisRoboticFaceNode(
    faceStyle: JarvisBubbleFaceStyle,
    visionState: JarvisVisionState,
    faceMood: JarvisFaceMood,
    micRms: Float,
    outputRms: Float,
    isMuted: Boolean,
    isDark: Boolean,
    overDismiss: Boolean,
    alpha: Float,
    sphereSizeDp: Dp,
    wobble: JarvisLiquidSpherePhysics.WobbleState,
    rippleProgress: Float,
    reduceMotion: Boolean,
    onSingleTap: () -> Unit,
    onDoubleTap: () -> Unit
) {
    val eyesOpenTarget = if (visionState.isEyesOpen) 1f else 0f
    val eyeOpenAnim by animateFloatAsState(
        targetValue = eyesOpenTarget,
        animationSpec = tween(durationMillis = if (reduceMotion) 1 else 260, easing = FastOutSlowInEasing),
        label = "jarvisEyeOpen"
    )

    val transition = rememberInfiniteTransition(label = "jarvisRoboFace")
    val clock by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4_200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "roboClock"
    )
    val pulseAnim by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "roboPulse"
    )

    val t = if (reduceMotion) 0.25f else clock
    val pulse = if (reduceMotion) 0.5f else pulseAnim

    // Natural blink every ~4.2s only when eyes are open and not mid-emotion override.
    val blinkFactor = if (!reduceMotion && eyeOpenAnim > 0.7f && t in 0.89f..0.95f) {
        val local = abs((t - 0.92f) / 0.03f).coerceIn(0f, 1f)
        local
    } else {
        1f
    }
    val effectiveEyeOpen = (eyeOpenAnim * blinkFactor).coerceIn(0f, 1f)

    val energy = when (faceMood) {
        JarvisFaceMood.SPEAKING -> outputRms.coerceIn(0.20f, 1f)
        JarvisFaceMood.LISTENING -> micRms.coerceIn(0.08f, 1f)
        JarvisFaceMood.THINKING -> 0.45f
        else -> 0.12f
    }

    val (accent, secondary) = when {
        overDismiss -> Color(0xFFF87171) to Color(0xFFEF4444)
        faceMood == JarvisFaceMood.THERMAL_PAUSED -> Color(0xFFFBBF24) to Color(0xFFF59E0B)
        faceMood == JarvisFaceMood.ANGRY -> Color(0xFFF87171) to Color(0xFFDC2626)
        faceMood == JarvisFaceMood.HAPPY -> Color(0xFF34D399) to Color(0xFF2DD4BF)
        faceMood == JarvisFaceMood.SAD -> Color(0xFF60A5FA) to Color(0xFF3B82F6)
        faceMood == JarvisFaceMood.SURPRISED -> Color(0xFF67E8F9) to Color(0xFF38BDF8)
        faceMood == JarvisFaceMood.CONFUSED -> Color(0xFFC084FC) to Color(0xFF818CF8)
        faceMood == JarvisFaceMood.THINKING -> Color(0xFFA78BFA) to Color(0xFF22D3EE)
        isMuted -> Color(0xFF94A3B8) to Color(0xFFD97706)
        visionState.isEyesOpen -> Color(0xFF22D3EE) to Color(0xFF10B981)
        else -> Color(0xFF38BDF8) to Color(0xFF2563EB)
    }

    val visionDesc = if (visionState.isEyesOpen) "eyes open, watching screen" else "eyes closed"

    Box(
        modifier = Modifier
            .size(sphereSizeDp)
            .graphicsLayer {
                scaleX = wobble.scaleX
                scaleY = wobble.scaleY
                rotationZ = wobble.tiltDegrees
                this.alpha = alpha
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onSingleTap() },
                    onDoubleTap = { onDoubleTap() }
                )
            }
            .semantics {
                contentDescription = "Jarvis robotic face ($visionDesc) — tap for controls, double-tap to toggle eyes"
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val w = size.width
            val h = size.height

            // Soft outer halo (brighter when eyes are open or speaking)
            val haloAlpha = when {
                overDismiss -> 0.55f
                visionState.isEyesOpen -> 0.36f + pulse * 0.16f
                faceMood == JarvisFaceMood.SPEAKING -> 0.32f + energy * 0.2f
                else -> if (isDark) 0.22f else 0.14f
            }
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = haloAlpha), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = w * 0.50f
                ),
                radius = w * 0.50f,
                center = Offset(cx, cy)
            )

            // Tap ripple ring
            if (rippleProgress > 0.01f && rippleProgress < 0.99f) {
                drawCircle(
                    color = accent.copy(alpha = (1f - rippleProgress) * 0.55f),
                    radius = w * (0.36f + rippleProgress * 0.18f),
                    center = Offset(cx, cy),
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            if (faceStyle == JarvisBubbleFaceStyle.MINI_BOT) {
                drawMiniBotFace(cx, cy, w, h, accent, secondary, effectiveEyeOpen, visionState, faceMood, energy, t, pulse, isDark)
            } else {
                drawCyberVisorFace(cx, cy, w, h, accent, secondary, effectiveEyeOpen, visionState, faceMood, energy, t, pulse, isDark)
            }

            // Crisp red live privacy dot on top-right bezel corner whenever live screen vision is active.
            if (visionState.isEyesOpen || visionState == JarvisVisionState.THERMAL_PAUSED) {
                val dotCenter = Offset(w * 0.80f, h * 0.20f)
                val dotColor = if (visionState == JarvisVisionState.THERMAL_PAUSED) {
                    Color(0xFFFBBF24)
                } else {
                    Color(0xFFEF4444)
                }
                drawCircle(
                    color = dotColor.copy(alpha = 0.34f + pulse * 0.30f),
                    radius = 5.6.dp.toPx(),
                    center = dotCenter
                )
                drawCircle(
                    color = dotColor,
                    radius = 3.2.dp.toPx(),
                    center = dotCenter
                )
            }
        }
    }
}

private fun DrawScope.drawCyberVisorFace(
    cx: Float,
    cy: Float,
    w: Float,
    h: Float,
    accent: Color,
    secondary: Color,
    eyeOpen: Float,
    visionState: JarvisVisionState,
    mood: JarvisFaceMood,
    energy: Float,
    t: Float,
    pulse: Float,
    isDark: Boolean
) {
    // Side ear-pods
    val podW = w * 0.08f
    val podH = h * 0.24f
    drawRoundRect(
        color = accent.copy(alpha = if (visionState.isEyesOpen) 0.78f else 0.35f),
        topLeft = Offset(w * 0.07f, cy - podH / 2f),
        size = Size(podW, podH),
        cornerRadius = CornerRadius(podW / 2f, podW / 2f)
    )
    drawRoundRect(
        color = accent.copy(alpha = if (visionState.isEyesOpen) 0.78f else 0.35f),
        topLeft = Offset(w * 0.93f - podW, cy - podH / 2f),
        size = Size(podW, podH),
        cornerRadius = CornerRadius(podW / 2f, podW / 2f)
    )

    // Sleek dark visor shell
    val shellW = w * 0.74f
    val shellH = h * 0.62f
    val shellLeft = cx - shellW / 2f
    val shellTop = cy - shellH / 2f
    drawRoundRect(
        brush = Brush.verticalGradient(
            colors = if (isDark) {
                listOf(Color(0xFF10192E), Color(0xFF060A14))
            } else {
                listOf(Color(0xFF18243E), Color(0xFF0B1224))
            },
            startY = shellTop,
            endY = shellTop + shellH
        ),
        topLeft = Offset(shellLeft, shellTop),
        size = Size(shellW, shellH),
        cornerRadius = CornerRadius(shellH * 0.36f, shellH * 0.36f)
    )
    // Rim stroke
    drawRoundRect(
        brush = Brush.linearGradient(listOf(accent.copy(alpha = if (visionState.isEyesOpen) 0.95f else 0.45f), secondary.copy(alpha = 0.65f))),
        topLeft = Offset(shellLeft, shellTop),
        size = Size(shellW, shellH),
        cornerRadius = CornerRadius(shellH * 0.36f, shellH * 0.36f),
        style = Stroke(width = if (visionState.isEyesOpen) 2.dp.toPx() else 1.2.dp.toPx())
    )

    // Subtle glass top highlight
    drawLine(
        color = Color.White.copy(alpha = 0.20f),
        start = Offset(shellLeft + shellW * 0.20f, shellTop + shellH * 0.14f),
        end = Offset(shellLeft + shellW * 0.80f, shellTop + shellH * 0.14f),
        strokeWidth = 1.4.dp.toPx(),
        cap = StrokeCap.Round
    )

    // Eye positions + subtle micro-scan / thinking gaze
    val gazeX = when {
        mood == JarvisFaceMood.THINKING -> shellW * 0.05f * sin(t * 2f * PI.toFloat())
        visionState.isEyesOpen -> shellW * 0.045f * sin(t * 2f * PI.toFloat())
        else -> 0f
    }
    val gazeY = if (mood == JarvisFaceMood.THINKING) -shellH * 0.04f else 0f
    val eyeSpacing = shellW * 0.22f
    val eyeY = cy - shellH * 0.06f + gazeY
    val eyeW = shellW * 0.20f
    val eyeMaxH = shellH * 0.24f

    drawExpressiveEyes(
        leftX = cx - eyeSpacing + gazeX,
        rightX = cx + eyeSpacing + gazeX,
        eyeY = eyeY,
        eyeW = eyeW,
        eyeMaxH = eyeMaxH,
        eyeOpen = eyeOpen,
        mood = mood,
        accent = accent,
        pulse = pulse,
        isRoundBot = false
    )

    // Mouth / visor waveform bar
    drawMouthExpression(
        cx = cx,
        mouthY = cy + shellH * 0.26f,
        maxW = shellW * 0.34f,
        accent = accent,
        mood = mood,
        energy = energy,
        t = t,
        eyesOpen = visionState.isEyesOpen
    )
}

private fun DrawScope.drawMiniBotFace(
    cx: Float,
    cy: Float,
    w: Float,
    h: Float,
    accent: Color,
    secondary: Color,
    eyeOpen: Float,
    visionState: JarvisVisionState,
    mood: JarvisFaceMood,
    energy: Float,
    t: Float,
    pulse: Float,
    isDark: Boolean
) {
    // Antenna stalk & glowing tip
    val headW = w * 0.72f
    val headH = h * 0.64f
    val headTop = cy - headH * 0.44f
    drawLine(
        color = accent.copy(alpha = 0.65f),
        start = Offset(cx, headTop),
        end = Offset(cx, headTop - h * 0.11f),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round
    )
    drawCircle(
        color = if (visionState.isEyesOpen) Color(0xFF10B981) else accent.copy(alpha = 0.55f + pulse * 0.35f),
        radius = if (visionState.isEyesOpen) 3.4.dp.toPx() else 2.6.dp.toPx(),
        center = Offset(cx, headTop - h * 0.12f)
    )

    // Rounded cute bot head
    drawRoundRect(
        brush = Brush.verticalGradient(
            colors = if (isDark) listOf(Color(0xFF192440), Color(0xFF0A1020)) else listOf(Color(0xFFF1F5F9), Color(0xFFCBD5E1)),
            startY = headTop,
            endY = headTop + headH
        ),
        topLeft = Offset(cx - headW / 2f, headTop),
        size = Size(headW, headH),
        cornerRadius = CornerRadius(headH * 0.40f, headH * 0.40f)
    )
    drawRoundRect(
        brush = Brush.linearGradient(listOf(accent.copy(alpha = 0.85f), secondary.copy(alpha = 0.55f))),
        topLeft = Offset(cx - headW / 2f, headTop),
        size = Size(headW, headH),
        cornerRadius = CornerRadius(headH * 0.40f, headH * 0.40f),
        style = Stroke(width = 1.6.dp.toPx())
    )

    // Inner dark OLED screen face
    val scrW = headW * 0.80f
    val scrH = headH * 0.66f
    val scrTop = headTop + (headH - scrH) / 2f
    drawRoundRect(
        color = Color(0xFF060A14),
        topLeft = Offset(cx - scrW / 2f, scrTop),
        size = Size(scrW, scrH),
        cornerRadius = CornerRadius(scrH * 0.36f, scrH * 0.36f)
    )

    val gazeX = if (visionState.isEyesOpen || mood == JarvisFaceMood.THINKING) {
        scrW * 0.05f * sin(t * 2f * PI.toFloat())
    } else 0f
    val eyeY = scrTop + scrH * 0.42f + if (mood == JarvisFaceMood.THINKING) -scrH * 0.05f else 0f
    drawExpressiveEyes(
        leftX = cx - scrW * 0.22f + gazeX,
        rightX = cx + scrW * 0.22f + gazeX,
        eyeY = eyeY,
        eyeW = scrW * 0.22f,
        eyeMaxH = scrH * 0.34f,
        eyeOpen = eyeOpen,
        mood = mood,
        accent = accent,
        pulse = pulse,
        isRoundBot = true
    )

    drawMouthExpression(
        cx = cx,
        mouthY = scrTop + scrH * 0.78f,
        maxW = scrW * 0.32f,
        accent = accent,
        mood = mood,
        energy = energy,
        t = t,
        eyesOpen = visionState.isEyesOpen
    )
}

private fun DrawScope.drawExpressiveEyes(
    leftX: Float,
    rightX: Float,
    eyeY: Float,
    eyeW: Float,
    eyeMaxH: Float,
    eyeOpen: Float,
    mood: JarvisFaceMood,
    accent: Color,
    pulse: Float,
    isRoundBot: Boolean
) {
    val strokeW = 2.4.dp.toPx()
    when {
        // Explicit Happy arc eyes (^ ^)
        mood == JarvisFaceMood.HAPPY -> {
            val arcH = eyeMaxH * 0.55f
            listOf(leftX, rightX).forEach { ex ->
                val p = Path().apply {
                    moveTo(ex - eyeW / 2f, eyeY + arcH * 0.3f)
                    quadraticBezierTo(ex, eyeY - arcH, ex + eyeW / 2f, eyeY + arcH * 0.3f)
                }
                drawPath(p, color = accent, style = Stroke(width = strokeW, cap = StrokeCap.Round))
            }
        }
        // Closed calm slits when eyes are OFF / sleep / thermal paused
        eyeOpen < 0.14f -> {
            val col = if (mood == JarvisFaceMood.THERMAL_PAUSED) accent else accent.copy(alpha = 0.58f)
            listOf(leftX, rightX).forEach { ex ->
                drawLine(
                    color = col,
                    start = Offset(ex - eyeW * 0.48f, eyeY),
                    end = Offset(ex + eyeW * 0.48f, eyeY),
                    strokeWidth = 2.1.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }
        else -> {
            val popScale = if (mood == JarvisFaceMood.SURPRISED) 1.22f + pulse * 0.08f else 1f
            val leftH = (eyeMaxH * eyeOpen * popScale).coerceAtLeast(2.dp.toPx())
            val rightH = (eyeMaxH * eyeOpen * popScale * if (mood == JarvisFaceMood.CONFUSED) 0.68f else 1f).coerceAtLeast(2.dp.toPx())
            val corner = if (isRoundBot) eyeW * 0.5f else eyeW * 0.35f

            // Glow backing
            drawRoundRect(
                color = accent.copy(alpha = 0.25f),
                topLeft = Offset(leftX - eyeW * 0.62f, eyeY - leftH * 0.62f),
                size = Size(eyeW * 1.24f, leftH * 1.24f),
                cornerRadius = CornerRadius(corner * 1.2f, corner * 1.2f)
            )
            drawRoundRect(
                color = accent.copy(alpha = 0.25f),
                topLeft = Offset(rightX - eyeW * 0.62f, eyeY - rightH * 0.62f),
                size = Size(eyeW * 1.24f, rightH * 1.24f),
                cornerRadius = CornerRadius(corner * 1.2f, corner * 1.2f)
            )

            // Main bright glowing eye shapes
            drawRoundRect(
                color = accent,
                topLeft = Offset(leftX - eyeW / 2f, eyeY - leftH / 2f),
                size = Size(eyeW, leftH),
                cornerRadius = CornerRadius(corner, corner)
            )
            drawRoundRect(
                color = accent,
                topLeft = Offset(rightX - eyeW / 2f, eyeY - rightH / 2f),
                size = Size(eyeW, rightH),
                cornerRadius = CornerRadius(corner, corner)
            )

            // Crisp white eye specular glint
            if (eyeOpen > 0.45f) {
                drawCircle(
                    color = Color.White.copy(alpha = 0.85f),
                    radius = (eyeW * 0.16f).coerceAtLeast(1.2.dp.toPx()),
                    center = Offset(leftX - eyeW * 0.14f, eyeY - leftH * 0.18f)
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.85f),
                    radius = (eyeW * 0.16f).coerceAtLeast(1.2.dp.toPx()),
                    center = Offset(rightX - eyeW * 0.14f, eyeY - rightH * 0.18f)
                )
            }

            // Expressive micro brows for Angry / Sad / Confused
            when (mood) {
                JarvisFaceMood.ANGRY -> {
                    val browY = eyeY - leftH * 0.82f
                    drawLine(accent, Offset(leftX - eyeW * 0.55f, browY - 1.5.dp.toPx()), Offset(leftX + eyeW * 0.45f, browY + 2.2.dp.toPx()), 1.9.dp.toPx(), StrokeCap.Round)
                    drawLine(accent, Offset(rightX + eyeW * 0.55f, browY - 1.5.dp.toPx()), Offset(rightX - eyeW * 0.45f, browY + 2.2.dp.toPx()), 1.9.dp.toPx(), StrokeCap.Round)
                }
                JarvisFaceMood.SAD -> {
                    val browY = eyeY - leftH * 0.82f
                    drawLine(accent.copy(alpha = 0.8f), Offset(leftX - eyeW * 0.5f, browY + 2.dp.toPx()), Offset(leftX + eyeW * 0.45f, browY - 1.6.dp.toPx()), 1.6.dp.toPx(), StrokeCap.Round)
                    drawLine(accent.copy(alpha = 0.8f), Offset(rightX + eyeW * 0.5f, browY + 2.dp.toPx()), Offset(rightX - eyeW * 0.45f, browY - 1.6.dp.toPx()), 1.6.dp.toPx(), StrokeCap.Round)
                }
                JarvisFaceMood.CONFUSED -> {
                    val browY = eyeY - leftH * 0.82f
                    drawLine(accent.copy(alpha = 0.85f), Offset(leftX - eyeW * 0.45f, browY - 1.5.dp.toPx()), Offset(leftX + eyeW * 0.45f, browY - 2.6.dp.toPx()), 1.6.dp.toPx(), StrokeCap.Round)
                }
                else -> Unit
            }
        }
    }
}

private fun DrawScope.drawMouthExpression(
    cx: Float,
    mouthY: Float,
    maxW: Float,
    accent: Color,
    mood: JarvisFaceMood,
    energy: Float,
    t: Float,
    eyesOpen: Boolean
) {
    when (mood) {
        JarvisFaceMood.SPEAKING -> {
            // 5-bar RMS-synced visor equalizer mouth
            val bars = 5
            val step = maxW / bars.toFloat()
            val startX = cx - maxW / 2f + step / 2f
            for (i in 0 until bars) {
                val wave = abs(sin((t * 16f + i * 0.9f) * PI.toFloat()))
                val barH = (2.dp.toPx() + (energy * 5.5.dp.toPx() * (0.35f + wave * 0.65f)))
                val x = startX + i * step
                drawLine(
                    color = accent,
                    start = Offset(x, mouthY - barH / 2f),
                    end = Offset(x, mouthY + barH / 2f),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }
        JarvisFaceMood.HAPPY -> {
            val p = Path().apply {
                moveTo(cx - maxW * 0.42f, mouthY - 1.dp.toPx())
                quadraticBezierTo(cx, mouthY + 4.dp.toPx(), cx + maxW * 0.42f, mouthY - 1.dp.toPx())
            }
            drawPath(p, color = accent, style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round))
        }
        JarvisFaceMood.SAD -> {
            val p = Path().apply {
                moveTo(cx - maxW * 0.36f, mouthY + 2.dp.toPx())
                quadraticBezierTo(cx, mouthY - 2.6.dp.toPx(), cx + maxW * 0.36f, mouthY + 2.dp.toPx())
            }
            drawPath(p, color = accent.copy(alpha = 0.85f), style = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round))
        }
        JarvisFaceMood.SURPRISED -> {
            drawCircle(
                color = accent,
                radius = 2.8.dp.toPx(),
                center = Offset(cx, mouthY),
                style = Stroke(width = 1.8.dp.toPx())
            )
        }
        JarvisFaceMood.ANGRY -> {
            drawLine(
                color = accent,
                start = Offset(cx - maxW * 0.38f, mouthY + 0.5.dp.toPx()),
                end = Offset(cx + maxW * 0.38f, mouthY - 0.5.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
        else -> {
            drawLine(
                color = accent.copy(alpha = if (eyesOpen) 0.72f else 0.38f),
                start = Offset(cx - maxW * 0.30f, mouthY),
                end = Offset(cx + maxW * 0.30f, mouthY),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}
