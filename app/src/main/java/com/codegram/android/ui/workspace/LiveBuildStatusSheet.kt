package com.codegram.android.ui.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.ApkArtifactMeta
import com.codegram.android.data.GitHubLiveBuildMonitor
import com.codegram.android.data.LiveBuildPhase
import com.codegram.android.data.LiveBuildSnapshot
import com.codegram.android.data.LiveBuildStep
import com.codegram.android.data.LiveStepStatus
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlinx.coroutines.delay
import java.io.File

private val BuildGreen = Color(0xFF10B981)
private val BuildAmber = Color(0xFFF59E0B)
private val BuildRed = Color(0xFFEF4444)

/**
 * Native `gh run watch`-style Live Build Status Monitor (OLED Dark + Light Mode).
 * Auto-refreshes every 3 seconds while active or open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveBuildStatusSheet(
    snapshot: LiveBuildSnapshot,
    isPolling: Boolean,
    apkMeta: ApkArtifactMeta? = null,
    apkDownloadPercent: Int? = null,
    onRefresh: () -> Unit,
    onFixWithAgy: (LiveBuildSnapshot) -> Unit,
    onDownloadApk: (ApkArtifactMeta) -> Unit,
    onInstallApk: (ApkArtifactMeta) -> Unit,
    onOpenGitHubUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showFailedLogs by remember(snapshot.runId) { mutableStateOf(false) }

    val phaseColor = when (snapshot.phase) {
        LiveBuildPhase.PASSED -> BuildGreen
        LiveBuildPhase.FAILED -> BuildRed
        LiveBuildPhase.IN_PROGRESS, LiveBuildPhase.QUEUED, LiveBuildPhase.FIXING -> c.accent
        LiveBuildPhase.IDLE -> c.textMuted
    }
    val phaseLabel = when (snapshot.phase) {
        LiveBuildPhase.PASSED -> "Passed"
        LiveBuildPhase.FAILED -> "Failed"
        LiveBuildPhase.IN_PROGRESS -> "In Progress"
        LiveBuildPhase.QUEUED -> "Queued"
        LiveBuildPhase.FIXING -> "Auto-Fixing"
        LiveBuildPhase.IDLE -> "Idle"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (c.isDark) Color(0xFF0A0E17) else c.card,
        contentColor = c.textPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Top Header Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Live Build Status",
                        color = c.textPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isPolling || snapshot.isActiveRun) "Refreshing every 3s" else "Completed",
                        color = if (isPolling || snapshot.isActiveRun) c.accent else c.textMuted,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                IconButton(onClick = onRefresh, modifier = Modifier.size(36.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_refresh, "Refresh", size = 19.dp, tint = c.textPrimary)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_close, "Close", size = 19.dp, tint = c.textPrimary)
                }
            }

            if (snapshot.runId <= 0L) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_github, null, size = 26.dp, tint = c.textMuted)
                        Text(
                            text = snapshot.errorMessage.ifBlank { "No workflow runs found for this repository yet." },
                            color = c.textMuted,
                            fontSize = 13.sp
                        )
                    }
                }
                return@Column
            }

            // Run Summary Header Card
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (c.isDark) Color(0xFF101624) else c.chip,
                border = BorderStroke(1.dp, phaseColor.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = c.accent.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.4f))
                            ) {
                                Text(
                                    text = snapshot.branch.ifBlank { "main" },
                                    color = c.accent,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                            Text(
                                text = snapshot.workflowName.ifBlank { "Workflow" },
                                color = c.textPrimary,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = phaseColor.copy(alpha = if (c.isDark) 0.18f else 0.12f),
                            border = BorderStroke(1.dp, phaseColor.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = phaseLabel,
                                color = phaseColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Text(
                        text = "#${snapshot.runNumber} · ID ${snapshot.runId}",
                        color = c.textMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    val rel = GitHubLiveBuildMonitor.formatRelativeTime(snapshot.createdAt)
                    Text(
                        text = "Triggered via ${snapshot.event.ifBlank { "push" }}" + if (rel.isNotBlank()) " · $rel" else "",
                        color = c.textMuted,
                        fontSize = 12.sp
                    )
                }
            }

            // Failed auto-fix banner
            if (snapshot.phase == LiveBuildPhase.FAILED || snapshot.phase == LiveBuildPhase.FIXING) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = BuildRed.copy(alpha = if (c.isDark) 0.12f else 0.08f),
                    border = BorderStroke(1.dp, BuildRed.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (snapshot.isAutoFixing) {
                                "Antigravity CLI is analyzing failed logs and fixing the build..."
                            } else {
                                "Failed step: ${snapshot.failedStepName.ifBlank { snapshot.failedJobName.ifBlank { "Unknown" } }}"
                            },
                            color = BuildRed,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (snapshot.failedLogExcerpt.isNotBlank()) {
                            Text(
                                text = if (showFailedLogs) "Hide Failed Logs" else "View Failed Logs",
                                color = c.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { showFailedLogs = !showFailedLogs }
                            )
                            AnimatedVisibility(visible = showFailedLogs) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 180.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (c.isDark) Color(0xFF070A10) else Color(0xFFF1F5F9))
                                        .border(1.dp, c.border, RoundedCornerShape(8.dp))
                                        .horizontalScroll(rememberScrollState())
                                        .padding(10.dp)
                                ) {
                                    Text(
                                        text = snapshot.failedLogExcerpt,
                                        color = c.textPrimary,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        lineHeight = 15.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // JOBS & Step-by-Step Live Checklist
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                contentPadding = PaddingValues(vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(snapshot.jobs, key = { "job-${it.id}" }) { job ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Text(
                                text = "${job.name} · ID ${job.id}",
                                color = c.textPrimary,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            job.steps.forEach { step ->
                                LiveBuildStepRow(step = step)
                            }
                        }
                    }
                }
            }

            // Bottom Quick Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (snapshot.phase) {
                    LiveBuildPhase.PASSED -> if (apkMeta != null) {
                        val stagedExists = apkMeta.stagedPath.isNotBlank() && File(apkMeta.stagedPath).isFile
                        val downloading = apkDownloadPercent != null
                        val label = when {
                            downloading -> "Downloading ${apkDownloadPercent}%"
                            stagedExists -> "Open APK"
                            else -> "Download APK"
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (stagedExists) BuildGreen else c.accent,
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .pressScaleAnimation(enabled = !downloading, pressedScale = 0.97f)
                                .clickable(enabled = !downloading) {
                                    if (stagedExists) onInstallApk(apkMeta) else onDownloadApk(apkMeta)
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                CodeGramSvgIcon(
                                    if (stagedExists) R.drawable.ic_check_circle else R.drawable.ic_download,
                                    null,
                                    size = 15.dp,
                                    tint = Color.White
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    LiveBuildPhase.FAILED -> if (!snapshot.isAutoFixing) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = BuildRed,
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .pressScaleAnimation(pressedScale = 0.97f)
                                .clickable { onFixWithAgy(snapshot) }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_sparkle, null, size = 15.dp, tint = Color.White)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Fix with agy", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    else -> Unit
                }

                if (snapshot.htmlUrl.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.chip,
                        border = BorderStroke(1.dp, c.borderStrong),
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .pressScaleAnimation(pressedScale = 0.97f)
                            .clickable { onOpenGitHubUrl(snapshot.htmlUrl) }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_external_link, null, size = 15.dp, tint = c.textPrimary)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open on GitHub", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveBuildStepRow(step: LiveBuildStep) {
    val c = CodeGramThemeTokens.colors
    var liveSec by remember(step.number, step.status) { mutableLongStateOf(step.durationSec) }
    LaunchedEffect(step.number, step.status, step.startedAtMs) {
        if (step.status == LiveStepStatus.IN_PROGRESS && step.startedAtMs > 0L) {
            while (true) {
                liveSec = ((System.currentTimeMillis() - step.startedAtMs) / 1000L).coerceAtLeast(0L)
                delay(1_000L)
            }
        } else {
            liveSec = step.durationSec
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        when (step.status) {
            LiveStepStatus.SUCCESS -> CodeGramSvgIcon(R.drawable.ic_check_circle, "Passed", size = 15.dp, tint = BuildGreen)
            LiveStepStatus.IN_PROGRESS -> LiveSpinnerRing(color = BuildAmber, sizeDp = 15)
            LiveStepStatus.FAILED -> CodeGramSvgIcon(R.drawable.ic_close, "Failed", size = 15.dp, tint = BuildRed)
            LiveStepStatus.QUEUED -> Box(
                modifier = Modifier
                    .size(15.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(c.textMuted.copy(alpha = 0.5f)))
            }
            LiveStepStatus.SKIPPED -> Box(
                modifier = Modifier.size(15.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(modifier = Modifier.width(9.dp).height(1.8.dp).background(c.textMuted.copy(alpha = 0.45f)))
            }
        }

        Text(
            text = step.name,
            color = when (step.status) {
                LiveStepStatus.SKIPPED -> c.textMuted.copy(alpha = 0.6f)
                LiveStepStatus.FAILED -> BuildRed
                LiveStepStatus.IN_PROGRESS -> c.textPrimary
                else -> c.textPrimary.copy(alpha = 0.9f)
            },
            fontSize = 12.5.sp,
            fontWeight = if (step.status == LiveStepStatus.IN_PROGRESS || step.status == LiveStepStatus.FAILED) {
                FontWeight.SemiBold
            } else {
                FontWeight.Normal
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        val durText = when (step.status) {
            LiveStepStatus.SUCCESS -> if (step.durationSec > 0L) GitHubLiveBuildMonitor.formatStepDuration(step.durationSec) else ""
            LiveStepStatus.IN_PROGRESS -> GitHubLiveBuildMonitor.formatStepDuration(liveSec)
            else -> ""
        }
        if (durText.isNotEmpty()) {
            Text(
                text = durText,
                color = if (step.status == LiveStepStatus.IN_PROGRESS) BuildAmber else c.textMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
fun LiveSpinnerRing(color: Color, sizeDp: Int = 13) {
    val infinite = rememberInfiniteTransition(label = "liveSpinner")
    val angle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(950, easing = LinearEasing), RepeatMode.Restart),
        label = "spinAngle"
    )
    Canvas(modifier = Modifier.size(sizeDp.dp)) {
        val stroke = 2.dp.toPx()
        drawCircle(color = color.copy(alpha = 0.2f), style = Stroke(width = stroke))
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 220f,
            useCenter = false,
            topLeft = Offset(stroke / 2f, stroke / 2f),
            size = Size(size.width - stroke, size.height - stroke),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
    }
}
