package com.codegram.android.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.runtime.LiveVoiceState
import com.codegram.android.runtime.LiveVoiceTranscriptMerger
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlin.math.sin

private val CyanCore = Color(0xFF38BDF8)
private val SapphireMid = Color(0xFF3B82F6)
private val IndigoOuter = Color(0xFF818CF8)
private val LiquidDotMid = Color(0xFF4C8BF5)

/**
 * Locked Style 2C: Prism Halo + Liquid Voice Dots silent 16 kHz voice composer.
 * - Real RMS-driven bottom-edge Prism Halo radial bloom
 * - Strictly ZERO blinking cursor pipe (`|`)
 * - Compact frosted pill (3 staggered Liquid Voice Dots + monospace timer) + active engine pill
 * - Shows live status (`Listening...` / `Transcribing...` / fallback engine)
 * - 3 crisp circular SVG actions: Cancel (X), Stop & Insert (Square), Transcribe & Send (Up Arrow)
 */
@Composable
fun PrismHaloVoiceComposer(
    voiceState: LiveVoiceState,
    onCancel: () -> Unit,
    onStop: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val rms = voiceState.normalizedRms.coerceIn(0f, 1f)
    val isBusyTranscribing = voiceState.isTranscribing
    val haloScaleY by animateFloatAsState(
        targetValue = 0.85f + (rms * 0.60f),
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "prismHaloScale"
    )
    val haloAlpha by animateFloatAsState(
        targetValue = if (isBusyTranscribing) 0.62f else 0.50f + (rms * 0.45f),
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "prismHaloAlpha"
    )

    val containerBrush = if (c.isDark) {
        Brush.verticalGradient(listOf(Color(0xFF080E1D), Color(0xFF050811)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF5F9FF)))
    }
    val containerBorder = if (c.isDark) {
        Color(0xFF60A5FA).copy(alpha = 0.24f)
    } else {
        Color(0xFF2563EB).copy(alpha = 0.20f)
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, containerBorder),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(containerBrush)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        scaleY = haloScaleY
                        alpha = haloAlpha
                    }
            ) {
                val centerX = size.width * 0.5f
                val bottomY = size.height * 1.06f
                val outerRadius = size.width * 0.62f
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to CyanCore.copy(alpha = if (c.isDark) 0.42f else 0.22f),
                        0.32f to SapphireMid.copy(alpha = if (c.isDark) 0.26f else 0.14f),
                        0.68f to IndigoOuter.copy(alpha = if (c.isDark) 0.14f else 0.08f),
                        1.0f to Color.Transparent,
                        center = Offset(centerX, bottomY),
                        radius = outerRadius
                    ),
                    radius = outerRadius,
                    center = Offset(centerX, bottomY)
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Live Status Area
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 34.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (isBusyTranscribing) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = CyanCore,
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = voiceState.statusLabel.ifBlank { "Transcribing..." },
                                color = CyanCore,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else if (!voiceState.errorMessage.isNullOrBlank()) {
                        Text(
                            text = voiceState.errorMessage,
                            color = c.danger,
                            fontSize = 13.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else if (voiceState.livePartialText.isNotBlank()) {
                        Text(
                            text = voiceState.livePartialText,
                            color = c.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text(
                            text = "Listening... tap Stop to insert for review",
                            color = c.textMuted,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Controls Row: Left Frosted Pill (3 Liquid Dots + Timer + Engine/Lang Pill) | Right (Cancel, Stop, Send)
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
                            color = if (c.isDark) Color(0xFF0F172A).copy(alpha = 0.62f) else Color(0xFFEFF6FF),
                            border = BorderStroke(
                                1.dp,
                                CyanCore.copy(alpha = if (c.isDark) 0.28f else 0.35f)
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LiquidVoiceDots(rms = if (isBusyTranscribing) 0.35f else rms)
                                Text(
                                    text = LiveVoiceTranscriptMerger.formatElapsed(voiceState.elapsedSeconds),
                                    color = if (c.isDark) Color(0xFFE2E8F0) else Color(0xFF1E3A8A),
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (c.isDark) Color(0xFF141B2D) else Color(0xFFEFF6FF),
                            border = BorderStroke(
                                1.dp,
                                if (c.isDark) Color(0xFF2D3F66) else Color(0xFF93C5FD)
                            )
                        ) {
                            Text(
                                text = "${voiceState.activeEngine.shortLabel} · ${voiceState.languageMode.shortLabel}",
                                color = if (c.isDark) CyanCore else Color(0xFF1D4ED8),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Cancel (X)
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .pressScaleAnimation(pressedScale = 0.92f)
                                .clip(CircleShape)
                                .background(if (c.isDark) Color.White.copy(alpha = 0.06f) else Color(0xFF0F172A).copy(alpha = 0.05f))
                                .border(
                                    1.dp,
                                    if (c.isDark) Color.White.copy(alpha = 0.12f) else Color(0xFF0F172A).copy(alpha = 0.10f),
                                    CircleShape
                                )
                                .clickable(onClick = onCancel),
                            contentAlignment = Alignment.Center
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_close, "Cancel voice input", size = 16.dp, tint = c.textMuted)
                        }

                        // Stop (Square): stop & transcribe into composer input box for review
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .pressScaleAnimation(enabled = !isBusyTranscribing, pressedScale = 0.92f)
                                .clip(CircleShape)
                                .background(
                                    if (isBusyTranscribing) Brush.linearGradient(listOf(c.chip, c.chip))
                                    else Brush.linearGradient(listOf(CyanCore, Color(0xFF2563EB)))
                                )
                                .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                                .clickable(enabled = !isBusyTranscribing, onClick = onStop),
                            contentAlignment = Alignment.Center
                        ) {
                            CodeGramSvgIcon(
                                R.drawable.ic_stop_square,
                                "Stop and transcribe",
                                size = 14.dp,
                                tint = if (isBusyTranscribing) c.textMuted else Color.White
                            )
                        }

                        // Send (Up Arrow): stop, transcribe, and dispatch
                        val canSend = !isBusyTranscribing && voiceState.isListening
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .pressScaleAnimation(enabled = canSend, pressedScale = 0.92f)
                                .clip(CircleShape)
                                .background(if (canSend) c.accent else c.chip)
                                .clickable(enabled = canSend, onClick = onSend),
                            contentAlignment = Alignment.Center
                        ) {
                            CodeGramSvgIcon(
                                R.drawable.ic_send_up,
                                "Transcribe and send",
                                size = 16.dp,
                                tint = if (canSend) Color.White else c.textMuted
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiquidVoiceDots(rms: Float) {
    val infinite = rememberInfiniteTransition(label = "liquidDots")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(tween(1_150, easing = LinearEasing)),
        label = "liquidPhase"
    )
    val colors = remember { listOf(CyanCore, LiquidDotMid, IndigoOuter) }
    val boost = 1f + (rms * 0.85f)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        colors.forEachIndexed { idx, dotColor ->
            val wave = sin(phase - idx * 0.85f)
            val offsetY = (wave * 2.2f * boost).dp
            val scale = 0.92f + ((wave + 1f) * 0.08f) + (rms * 0.22f)
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .graphicsLayer {
                        translationY = offsetY.toPx()
                        scaleX = scale
                        scaleY = scale
                    }
                    .background(dotColor, CircleShape)
            )
        }
    }
}
