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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.BuildConfig
import com.codegram.android.R
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.formatMb
import com.codegram.android.ui.components.formatSpeedMbPerSec
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.update.ReleaseInfo
import com.codegram.android.update.UpdateState

/**
 * Full-screen, non-dismissible OLED Forced Update screen with 60fps
 * pulsing sapphire halo, rotating dual orbital ring, shimmer progress bar,
 * and automatic Package Installer handoff.
 */
@Composable
fun ForcedUpdateScreen(
    updateState: UpdateState,
    onStartDownload: (ReleaseInfo) -> Unit,
    onRequestInstallPermission: () -> Unit,
    onInstallNow: (UpdateState.ReadyToInstall) -> Unit,
    onRetry: (ReleaseInfo) -> Unit
) {
    // Forced update cannot be dismissed via system Back.
    BackHandler(enabled = true) { }

    val c = CodeGramThemeTokens.colors
    val infinite = rememberInfiniteTransition(label = "updateOrbit")
    val outerAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(7_000, easing = LinearEasing)),
        label = "outerAngle"
    )
    val innerAngle by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(4_800, easing = LinearEasing)),
        label = "innerAngle"
    )
    val pulseScale by infinite.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(tween(1_800), RepeatMode.Reverse),
        label = "pulseScale"
    )
    val shimmerX by infinite.animateFloat(
        initialValue = -0.3f,
        targetValue = 1.3f,
        animationSpec = infiniteRepeatable(tween(1_400, easing = LinearEasing)),
        label = "shimmerX"
    )

    val release = when (updateState) {
        is UpdateState.UpdateAvailable -> updateState.release
        is UpdateState.Downloading -> updateState.release
        is UpdateState.Verifying -> updateState.release
        is UpdateState.PermissionNeeded -> updateState.release
        is UpdateState.ReadyToInstall -> updateState.release
        is UpdateState.Error -> updateState.release
        else -> null
    } ?: return

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top version upgrade pill
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color(0xFF141824),
                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("v${BuildConfig.VERSION_NAME}", color = c.textMuted, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace)
                    CodeGramSvgIcon(R.drawable.ic_chevron_right, null, size = 14.dp, tint = c.accent)
                    Text(release.versionTag, color = c.accent, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                }
            }

            // Center hero: pulsing sapphire halo + rotating dual orbital ring + emblem
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(modifier = Modifier.size(168.dp), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(134.dp)
                            .scale(pulseScale)
                            .background(
                                Brush.radialGradient(
                                    listOf(c.accent.copy(alpha = 0.32f), Color.Transparent)
                                ),
                                shape = RoundedCornerShape(100.dp)
                            )
                    )
                    Canvas(modifier = Modifier.size(156.dp).rotate(outerAngle)) {
                        drawArc(
                            color = Color(0xFF3B82F6).copy(alpha = 0.65f),
                            startAngle = 0f,
                            sweepAngle = 110f,
                            useCenter = false,
                            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = Color(0xFF60A5FA).copy(alpha = 0.35f),
                            startAngle = 190f,
                            sweepAngle = 90f,
                            useCenter = false,
                            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                    Canvas(modifier = Modifier.size(124.dp).rotate(innerAngle)) {
                        drawArc(
                            color = Color(0xFF93C5FD).copy(alpha = 0.55f),
                            startAngle = 40f,
                            sweepAngle = 130f,
                            useCenter = false,
                            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                    Image(
                        painter = painterResource(R.drawable.ic_codegram_mark),
                        contentDescription = "CodeGram",
                        modifier = Modifier.size(72.dp)
                    )
                }

                Spacer(modifier = Modifier.height(22.dp))
                Text(
                    text = "Update Available",
                    color = c.textPrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (release.apkSizeBytes > 0L) "Required update · ${formatMb(release.apkSizeBytes)}" else "Required update",
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(18.dp))

                // Scrollable What's New card
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF161820),
                    border = BorderStroke(1.dp, Color(0xFF232B3E)),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 170.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("What's New", color = c.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = release.releaseNotes,
                            color = c.textPrimary.copy(alpha = 0.9f),
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                }
            }

            // Animated state footer
            AnimatedContent(
                targetState = updateState,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
                label = "updateStateFooter"
            ) { state ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (state) {
                        is UpdateState.UpdateAvailable -> {
                            SapphirePillButton(
                                text = "Update Now",
                                onClick = { onStartDownload(state.release) },
                                height = 52.dp
                            )
                        }
                        is UpdateState.Downloading -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("${state.percent}%", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                    Text(
                                        "${formatMb(state.downloadedBytes)} / ${formatMb(state.totalBytes)} · ${formatSpeedMbPerSec(state.bytesPerSec)}",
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
                                        .background(Color(0xFF1A2236))
                                ) {
                                    val fraction = (state.percent / 100f).coerceIn(0.03f, 1f)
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
                                Text(
                                    "Installing automatically when ready",
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        is UpdateState.Verifying -> {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = c.accent, strokeWidth = 2.dp)
                                Text("Verifying package integrity...", color = c.textPrimary, fontSize = 14.sp)
                            }
                        }
                        is UpdateState.PermissionNeeded -> {
                            Text(
                                "Allow CodeGram to install updates once — your chats, Linux rootfs, and auth vault stay preserved.",
                                color = c.textMuted,
                                fontSize = 12.5.sp,
                                textAlign = TextAlign.Center
                            )
                            SapphirePillButton(
                                text = "Allow Install Permission",
                                onClick = onRequestInstallPermission,
                                height = 52.dp
                            )
                        }
                        is UpdateState.ReadyToInstall -> {
                            SapphirePillButton(
                                text = "Install Update",
                                onClick = { onInstallNow(state) },
                                height = 52.dp
                            )
                        }
                        is UpdateState.Error -> {
                            Text(state.message, color = c.danger, fontSize = 13.sp, textAlign = TextAlign.Center)
                            SapphirePillButton(
                                text = "Retry Download",
                                onClick = { onRetry(state.release ?: release) },
                                height = 52.dp
                            )
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
}
