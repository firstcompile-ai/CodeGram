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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.codegram.android.update.AppRelease
import com.codegram.android.update.AppUpdateUiState

/**
 * Full-screen 60fps animated CodeGram APK Update Screen (OLED-Black + Midnight Sapphire glow).
 * Handles both Forced (non-dismissible, Back blocked, auto-reopens at 100%) and Optional updates.
 */
@Composable
fun AppUpdateScreen(
    updateState: AppUpdateUiState,
    onStartDownload: (AppRelease) -> Unit,
    onDownloadInBackground: () -> Unit,
    onDismissOptional: () -> Unit,
    onRequestInstallPermission: () -> Unit,
    onInstallNow: (AppUpdateUiState.ReadyToInstall) -> Unit,
    onRetry: (AppRelease) -> Unit
) {
    val release = when (updateState) {
        is AppUpdateUiState.UpdateAvailable -> updateState.release
        is AppUpdateUiState.Downloading -> updateState.release
        is AppUpdateUiState.Verifying -> updateState.release
        is AppUpdateUiState.PermissionNeeded -> updateState.release
        is AppUpdateUiState.ReadyToInstall -> updateState.release
        is AppUpdateUiState.Error -> updateState.release
        else -> null
    } ?: return

    val isForced = release.isForced
    // Forced updates strictly block Back; optional updates dismiss cleanly.
    BackHandler(enabled = true) {
        if (isForced) {
            // Non-dismissible while forced update is pending.
        } else {
            onDismissOptional()
        }
    }

    val c = CodeGramThemeTokens.colors
    val infinite = rememberInfiniteTransition(label = "appUpdateOrbit")
    val outerAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(7_200, easing = LinearEasing)),
        label = "appOuterAngle"
    )
    val innerAngle by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(4_600, easing = LinearEasing)),
        label = "appInnerAngle"
    )
    val pulseScale by infinite.animateFloat(
        initialValue = 0.93f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(1_900), RepeatMode.Reverse),
        label = "appPulseScale"
    )
    val shimmerX by infinite.animateFloat(
        initialValue = -0.3f,
        targetValue = 1.3f,
        animationSpec = infiniteRepeatable(tween(1_350, easing = LinearEasing)),
        label = "appShimmerX"
    )

    val badgeBg = if (c.isDark) Color(0xFF101829) else c.card
    val notesBg = if (c.isDark) Color(0xFF111520) else c.card
    val notesBorder = if (c.isDark) Color(0xFF232C42) else c.borderStrong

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
            // Top version transition pill + Forced/Pre-release tags
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = badgeBg,
                    border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            color = c.textMuted,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        CodeGramSvgIcon(R.drawable.ic_chevron_right, null, size = 14.dp, tint = c.accent)
                        Text(
                            text = release.tagName,
                            color = c.accent,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                if (isForced || release.isPrerelease) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isForced) {
                            StatusTagChip(label = "Required Update", tint = c.danger)
                        }
                        if (release.isPrerelease) {
                            StatusTagChip(label = "Pre-release / Debug", tint = c.accent)
                        }
                    }
                }
            }

            // Center hero: pulsing midnight sapphire halo + dual orbital SVG rings + CodeGram mark
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(modifier = Modifier.size(176.dp), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(142.dp)
                            .scale(pulseScale)
                            .background(
                                Brush.radialGradient(
                                    listOf(c.accent.copy(alpha = if (c.isDark) 0.34f else 0.20f), Color.Transparent)
                                ),
                                shape = RoundedCornerShape(100.dp)
                            )
                    )
                    Canvas(modifier = Modifier.size(162.dp).rotate(outerAngle)) {
                        drawArc(
                            color = c.accent.copy(alpha = 0.72f),
                            startAngle = 0f,
                            sweepAngle = 115f,
                            useCenter = false,
                            style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = Color(0xFF60A5FA).copy(alpha = 0.38f),
                            startAngle = 185f,
                            sweepAngle = 95f,
                            useCenter = false,
                            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                    Canvas(modifier = Modifier.size(128.dp).rotate(innerAngle)) {
                        drawArc(
                            color = Color(0xFF93C5FD).copy(alpha = if (c.isDark) 0.62f else 0.45f),
                            startAngle = 35f,
                            sweepAngle = 135f,
                            useCenter = false,
                            style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                    Image(
                        painter = painterResource(R.drawable.ic_codegram_mark),
                        contentDescription = "CodeGram",
                        modifier = Modifier.size(72.dp)
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = if (isForced) "Required Update Available" else "CodeGram Update Available",
                    color = c.textPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                val sizeLabel = if (release.apkSizeBytes > 0L) formatMb(release.apkSizeBytes) else "APK"
                Text(
                    text = if (isForced) "Install required to continue · $sizeLabel" else "${release.title} · $sizeLabel",
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(18.dp))

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = notesBg,
                    border = BorderStroke(1.dp, notesBorder),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp)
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
                            color = c.textPrimary.copy(alpha = 0.92f),
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                }
            }

            // Bottom animated state footer
            AnimatedContent(
                targetState = updateState,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(150)) },
                label = "appUpdateFooter"
            ) { state ->
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (state) {
                        is AppUpdateUiState.UpdateAvailable -> {
                            SapphirePillButton(
                                text = "Download Update",
                                onClick = { onStartDownload(state.release) },
                                height = 52.dp
                            )
                            if (!isForced) {
                                TextButton(onClick = onDismissOptional) {
                                    Text("Later", color = c.textMuted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }

                        is AppUpdateUiState.Downloading -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${state.percent}%",
                                        color = c.textPrimary,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    val speedSuffix = if (state.bytesPerSec > 0L) " · ${formatSpeedMbPerSec(state.bytesPerSec)}" else ""
                                    Text(
                                        text = "${formatMb(state.downloadedBytes)} / ${formatMb(state.totalBytes)}$speedSuffix",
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
                                    text = if (isForced) {
                                        "Downloading update · will reopen automatically when ready"
                                    } else {
                                        "Downloading in background notification"
                                    },
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            OutlinedButton(
                                onClick = onDownloadInBackground,
                                shape = RoundedCornerShape(28.dp),
                                border = BorderStroke(1.dp, c.borderStrong),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = c.textPrimary),
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_background_dl, null, size = 18.dp, tint = c.accent)
                                Spacer(modifier = Modifier.size(8.dp))
                                Text("Download in Background", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (!isForced) {
                                TextButton(onClick = onDismissOptional) {
                                    Text("Later", color = c.textMuted, fontSize = 14.sp)
                                }
                            }
                        }

                        is AppUpdateUiState.Verifying -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(vertical = 12.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = c.accent, strokeWidth = 2.dp)
                                Text("Verifying APK integrity...", color = c.textPrimary, fontSize = 14.sp)
                            }
                        }

                        is AppUpdateUiState.PermissionNeeded -> {
                            Text(
                                text = "Allow CodeGram to install APK updates once. All chats, Linux runtime, and keys stay intact.",
                                color = c.textMuted,
                                fontSize = 12.5.sp,
                                textAlign = TextAlign.Center
                            )
                            SapphirePillButton(
                                text = "Allow Install Permission",
                                onClick = onRequestInstallPermission,
                                height = 52.dp
                            )
                            if (!isForced) {
                                TextButton(onClick = onDismissOptional) {
                                    Text("Later", color = c.textMuted, fontSize = 14.sp)
                                }
                            }
                        }

                        is AppUpdateUiState.ReadyToInstall -> {
                            SapphirePillButton(
                                text = "Install Now",
                                onClick = { onInstallNow(state) },
                                height = 52.dp
                            )
                            if (!isForced) {
                                TextButton(onClick = onDismissOptional) {
                                    Text("Later", color = c.textMuted, fontSize = 14.sp)
                                }
                            }
                        }

                        is AppUpdateUiState.Error -> {
                            Text(
                                text = state.message,
                                color = c.danger,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                            SapphirePillButton(
                                text = "Retry Download",
                                onClick = { onRetry(state.release ?: release) },
                                height = 52.dp
                            )
                            if (!isForced) {
                                TextButton(onClick = onDismissOptional) {
                                    Text("Later", color = c.textMuted, fontSize = 14.sp)
                                }
                            }
                        }

                        else -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusTagChip(label: String, tint: Color) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.42f))
    ) {
        Text(
            text = label,
            color = tint,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}
