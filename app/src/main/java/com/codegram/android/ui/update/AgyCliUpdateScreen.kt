package com.codegram.android.ui.update

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.update.AgyCliUpdateInfo
import com.codegram.android.update.AgyCliUpdateState
import kotlin.math.cos
import kotlin.math.sin

/**
 * Full-screen 60fps animated Antigravity CLI (`agy`) Update Screen.
 * Features custom Compose Canvas sapphire energy ring + orbiting nodes +
 * 3 real actions: Download Update, Download in Background, Skip · Download Later.
 */
@Composable
fun AgyCliUpdateScreen(
    state: AgyCliUpdateState,
    onDownloadUpdate: (AgyCliUpdateInfo) -> Unit,
    onDownloadInBackground: (AgyCliUpdateInfo) -> Unit,
    onSkipVersion: (String) -> Unit,
    onDone: () -> Unit
) {
    val info = when (state) {
        is AgyCliUpdateState.UpdateAvailable -> state.info
        is AgyCliUpdateState.Upgrading -> state.info
        is AgyCliUpdateState.Error -> state.info
        else -> null
    }

    BackHandler(enabled = true) {
        when (state) {
            is AgyCliUpdateState.Upgrading -> onDownloadInBackground(state.info)
            is AgyCliUpdateState.UpdateAvailable -> onSkipVersion(state.info.latestVersion)
            else -> onDone()
        }
    }

    val c = CodeGramThemeTokens.colors
    val infinite = rememberInfiniteTransition(label = "agyOrbit")
    val orbitDeg by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(5_400, easing = LinearEasing)),
        label = "agyOrbitDeg"
    )
    val counterDeg by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(8_200, easing = LinearEasing)),
        label = "agyCounterDeg"
    )
    val breath by infinite.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(1_750), RepeatMode.Reverse),
        label = "agyBreath"
    )
    val shimmerX by infinite.animateFloat(
        initialValue = -0.3f,
        targetValue = 1.3f,
        animationSpec = infiniteRepeatable(tween(1_300, easing = LinearEasing)),
        label = "agyShimmerX"
    )

    val pillBg = if (c.isDark) Color(0xFF0F1627) else c.card
    val cardBg = if (c.isDark) Color(0xFF111521) else c.card
    val cardBorder = if (c.isDark) Color(0xFF232C44) else c.borderStrong

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top version badge
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = pillBg,
                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.48f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val curLabel = if (info != null) "Current v${info.currentVersion}" else "Antigravity CLI"
                    Text(curLabel, color = c.textMuted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    if (info != null) {
                        CodeGramSvgIcon(R.drawable.ic_chevron_right, null, size = 14.dp, tint = c.accent)
                        Text(
                            "Latest v${info.latestVersion}",
                            color = c.accent,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    } else if (state is AgyCliUpdateState.Completed) {
                        CodeGramSvgIcon(R.drawable.ic_chevron_right, null, size = 14.dp, tint = c.success)
                        Text(
                            "v${state.newVersion}",
                            color = c.success,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // Center 60fps Canvas energy ring + orbiting nodes + CLI vector mark
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(modifier = Modifier.size(196.dp), contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.size(192.dp)) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val outerR = size.minDimension * 0.44f
                        val innerR = size.minDimension * 0.34f

                        // Ambient breathing sapphire glow
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFF3B82F6).copy(alpha = if (c.isDark) 0.30f else 0.16f),
                                    Color.Transparent
                                ),
                                center = Offset(cx, cy),
                                radius = outerR * 1.18f * breath
                            ),
                            radius = outerR * 1.18f * breath,
                            center = Offset(cx, cy)
                        )

                        // Subtle base ring track
                        drawCircle(
                            color = c.accent.copy(alpha = 0.16f),
                            radius = outerR,
                            center = Offset(cx, cy),
                            style = Stroke(width = 1.5.dp.toPx())
                        )

                        // Primary spinning energy arcs
                        drawArc(
                            color = Color(0xFF3B82F6),
                            startAngle = orbitDeg,
                            sweepAngle = 92f,
                            useCenter = false,
                            topLeft = Offset(cx - outerR, cy - outerR),
                            size = androidx.compose.ui.geometry.Size(outerR * 2f, outerR * 2f),
                            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = Color(0xFF93C5FD).copy(alpha = 0.72f),
                            startAngle = orbitDeg + 180f,
                            sweepAngle = 70f,
                            useCenter = false,
                            topLeft = Offset(cx - outerR, cy - outerR),
                            size = androidx.compose.ui.geometry.Size(outerR * 2f, outerR * 2f),
                            style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                        )

                        // Counter-rotating inner ring
                        drawArc(
                            color = Color(0xFF60A5FA).copy(alpha = 0.55f),
                            startAngle = counterDeg,
                            sweepAngle = 140f,
                            useCenter = false,
                            topLeft = Offset(cx - innerR, cy - innerR),
                            size = androidx.compose.ui.geometry.Size(innerR * 2f, innerR * 2f),
                            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                        )

                        // Orbiting energy nodes
                        val nodeAngles = listOf(orbitDeg, orbitDeg + 120f, orbitDeg + 240f)
                        nodeAngles.forEachIndexed { idx, deg ->
                            val rad = Math.toRadians(deg.toDouble())
                            val r = if (idx == 0) outerR else innerR
                            val nx = cx + (cos(rad) * r).toFloat()
                            val ny = cy + (sin(rad) * r).toFloat()
                            drawCircle(
                                color = if (idx == 0) Color(0xFF93C5FD) else Color(0xFF60A5FA),
                                radius = if (idx == 0) 4.8.dp.toPx() else 3.4.dp.toPx(),
                                center = Offset(nx, ny)
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = if (c.isDark) Color(0xFF0B1428) else c.card,
                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.40f)),
                        modifier = Modifier.size(74.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            CodeGramSvgIcon(
                                if (state is AgyCliUpdateState.Completed) R.drawable.ic_check_circle else R.drawable.ic_terminal,
                                contentDescription = "Antigravity CLI",
                                size = 34.dp,
                                tint = if (state is AgyCliUpdateState.Completed) c.success else c.accent
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))
                Text(
                    text = when (state) {
                        is AgyCliUpdateState.Completed -> "Antigravity CLI Updated"
                        is AgyCliUpdateState.Upgrading -> "Updating Antigravity CLI"
                        else -> "Antigravity CLI Update"
                    },
                    color = c.textPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = when (state) {
                        is AgyCliUpdateState.Completed -> "Verified v${state.newVersion} inside Linux PRoot"
                        is AgyCliUpdateState.Upgrading -> "Running real in-PRoot upgrade..."
                        else -> "New release ready for your on-device agy CLI"
                    },
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    textAlign = TextAlign.Center
                )

                if (info != null) {
                    Spacer(modifier = Modifier.height(18.dp))
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = cardBg,
                        border = BorderStroke(1.dp, cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Release Summary", color = c.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = info.summary,
                                color = c.textPrimary.copy(alpha = 0.92f),
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            )
                        }
                    }
                }
            }

            // Bottom 3 real working actions
            AnimatedContent(
                targetState = state,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
                label = "agyUpdateFooter"
            ) { s ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (s) {
                        is AgyCliUpdateState.UpdateAvailable -> {
                            SapphirePillButton(
                                text = "Download Update",
                                onClick = { onDownloadUpdate(s.info) },
                                height = 52.dp
                            )
                            OutlinedButton(
                                onClick = { onDownloadInBackground(s.info) },
                                shape = RoundedCornerShape(28.dp),
                                border = BorderStroke(1.dp, c.borderStrong),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = c.textPrimary),
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_background_dl, null, size = 18.dp, tint = c.accent)
                                Spacer(modifier = Modifier.size(8.dp))
                                Text("Download in Background", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                            TextButton(onClick = { onSkipVersion(s.info.latestVersion) }) {
                                Text(
                                    "Skip · Download Later",
                                    color = c.textMuted,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        is AgyCliUpdateState.Upgrading -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        "${s.percent}%",
                                        color = c.textPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Text(
                                        s.statusLine.take(36),
                                        color = c.textMuted,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (c.isDark) Color(0xFF1A2236) else c.chip)
                                ) {
                                    val fraction = (s.percent / 100f).coerceIn(0.04f, 1f)
                                    Canvas(modifier = Modifier.fillMaxWidth(fraction).height(8.dp)) {
                                        drawRect(
                                            brush = Brush.linearGradient(
                                                colors = listOf(Color(0xFF2563EB), Color(0xFF60A5FA), Color(0xFF2563EB)),
                                                start = Offset(size.width * (shimmerX - 0.4f), 0f),
                                                end = Offset(size.width * shimmerX, 0f)
                                            )
                                        )
                                    }
                                }
                            }
                            OutlinedButton(
                                onClick = { onDownloadInBackground(s.info) },
                                shape = RoundedCornerShape(28.dp),
                                border = BorderStroke(1.dp, c.borderStrong),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = c.textPrimary),
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_background_dl, null, size = 18.dp, tint = c.accent)
                                Spacer(modifier = Modifier.size(8.dp))
                                Text("Download in Background", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        is AgyCliUpdateState.Completed -> {
                            SapphirePillButton(
                                text = "Done",
                                onClick = onDone,
                                height = 52.dp
                            )
                        }

                        is AgyCliUpdateState.Error -> {
                            Text(
                                text = s.message,
                                color = c.danger,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                            if (s.info != null) {
                                SapphirePillButton(
                                    text = "Retry Update",
                                    onClick = { onDownloadUpdate(s.info) },
                                    height = 52.dp
                                )
                                TextButton(onClick = { onSkipVersion(s.info.latestVersion) }) {
                                    Text("Skip · Download Later", color = c.textMuted, fontSize = 14.sp)
                                }
                            } else {
                                SapphirePillButton(text = "Close", onClick = onDone, height = 52.dp)
                            }
                        }

                        else -> Unit
                    }
                }
            }
        }
    }
}
