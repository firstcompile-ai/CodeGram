package com.codegram.android.ui.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.SetupProgress
import com.codegram.android.data.SetupStage
import com.codegram.android.data.StageStatus
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.OnboardingProgressHeader
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.formatMb
import com.codegram.android.ui.components.formatSpeedMbPerSec
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

@Composable
fun BaseSetupScreen(
    progress: SetupProgress,
    isRunning: Boolean,
    onStartOrRetry: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors

    LaunchedEffect(Unit) {
        if (!isRunning && !progress.completed && progress.error == null && progress.percent == 0) {
            onStartOrRetry()
        }
    }

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            OnboardingProgressHeader(
                step = 2,
                totalSteps = 4,
                showBack = true,
                onBack = onBack
            )

            Spacer(modifier = Modifier.height(34.dp))

            Text(
                text = "Setting up Linux runtime",
                color = c.textPrimary,
                fontSize = 27.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 22.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "One-time on-device setup shared by all agents.",
                color = c.textMuted,
                fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = 22.dp)
            )

            Spacer(modifier = Modifier.height(28.dp))

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                shape = RoundedCornerShape(18.dp),
                color = c.card,
                border = BorderStroke(1.dp, c.border)
            ) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 22.dp)) {
                    Text(
                        text = progress.stageTitle,
                        color = c.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // Cyan-to-blue horizontal progress bar matching screen-02.png
                    val fraction = (progress.percent / 100f).coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(c.border)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(Color(0xFF22D3EE), c.accent)
                                    )
                                )
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${formatMb(progress.downloadedBytes)} / ${formatMb(progress.totalBytes)}",
                            color = c.textPrimary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = formatSpeedMbPerSec(progress.bytesPerSec),
                                color = c.textMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = "${progress.percent}%",
                                color = c.textPrimary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    if (progress.activeFile.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = progress.activeFile,
                            color = c.textMuted,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(c.border)
                    )
                    Spacer(modifier = Modifier.height(18.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        progress.stages.forEach { stage ->
                            SetupStageRow(stage = stage)
                        }
                    }

                    if (progress.error != null) {
                        Spacer(modifier = Modifier.height(18.dp))
                        Text(
                            text = progress.error,
                            color = c.danger,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        SapphirePillButton(
                            text = "Retry Setup",
                            onClick = onStartOrRetry,
                            height = 46.dp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            Text(
                text = "Runs locally on your device. No cloud server required.",
                color = c.textMuted,
                fontSize = 13.sp,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(bottom = 26.dp)
            )
        }
    }
}

@Composable
private fun SetupStageRow(stage: SetupStage) {
    val c = CodeGramThemeTokens.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        when (stage.status) {
            StageStatus.DONE -> {
                CodeGramSvgIcon(
                    resId = R.drawable.ic_check_circle,
                    contentDescription = "Done",
                    size = 22.dp,
                    tint = Color.Unspecified
                )
            }
            StageStatus.RUNNING -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    color = c.accent,
                    trackColor = c.border,
                    strokeWidth = 2.4.dp
                )
            }
            StageStatus.ERROR -> {
                CodeGramSvgIcon(
                    resId = R.drawable.ic_error_circle,
                    contentDescription = "Error",
                    size = 22.dp,
                    tint = Color.Unspecified
                )
            }
            StageStatus.PENDING -> {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(Color.Transparent)
                        .padding(1.dp)
                ) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        shape = CircleShape,
                        color = Color.Transparent,
                        border = BorderStroke(1.6.dp, c.borderStrong)
                    ) {}
                }
            }
        }
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = stage.title,
            color = when (stage.status) {
                StageStatus.PENDING -> c.textMuted
                StageStatus.ERROR -> c.danger
                else -> c.textPrimary
            },
            fontSize = 14.5.sp
        )
    }
}
