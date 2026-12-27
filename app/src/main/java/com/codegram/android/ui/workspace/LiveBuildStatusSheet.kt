package com.codegram.android.ui.workspace

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.ApkArtifactMeta
import com.codegram.android.data.BuildStatusChipStateMachine
import com.codegram.android.data.GitHubLiveBuildMonitor
import com.codegram.android.data.LiveBuildJob
import com.codegram.android.data.LiveBuildPhase
import com.codegram.android.data.LiveBuildSnapshot
import com.codegram.android.data.LiveBuildStep
import com.codegram.android.data.LiveStepStatus
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

private val BuildGreen = Color(0xFF10B981)
private val BuildAmber = Color(0xFFF59E0B)
private val BuildRed = Color(0xFFEF4444)

/**
 * Full-screen `gh run watch`-style Live Build Status detail screen.
 * OLED-Black + Deep Midnight Sapphire Dark Mode & crisp Light Mode, zero height caps,
 * live 3-second polling, `Re-run All`, expandable `Jobs & Steps` with durations,
 * and full scrollable job log viewer for both passing and failing jobs.
 */
@Composable
fun LiveBuildStatusSheet(
    snapshot: LiveBuildSnapshot,
    isPolling: Boolean,
    isRerunning: Boolean = false,
    apkMeta: ApkArtifactMeta? = null,
    apkDownloadPercent: Int? = null,
    fullJobLogTitle: String = "",
    fullJobLogText: String? = null,
    isLoadingFullJobLog: Boolean = false,
    fullJobLogError: String? = null,
    onRefresh: () -> Unit,
    onRerunAll: () -> Unit = {},
    onOpenFullJobLogs: (LiveBuildJob) -> Unit = {},
    onCloseFullJobLogs: () -> Unit = {},
    onFixWithAgy: (LiveBuildSnapshot) -> Unit,
    onDownloadApk: (ApkArtifactMeta) -> Unit,
    onInstallApk: (ApkArtifactMeta) -> Unit,
    onOpenGitHubUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var showFailedLogs by remember(snapshot.runId) { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val showingLogViewer = fullJobLogText != null || isLoadingFullJobLog || !fullJobLogError.isNullOrBlank()
    BackHandler(enabled = true) {
        if (showingLogViewer) onCloseFullJobLogs() else onDismiss()
    }

    LaunchedEffect(snapshot.isActiveRun, snapshot.runId) {
        if (snapshot.isActiveRun) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1_000L)
            }
        } else {
            nowMs = System.currentTimeMillis()
        }
    }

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

    val runStartMs = remember(snapshot.createdAt, snapshot.lastUpdatedMs) {
        BuildStatusChipStateMachine.parseRunStartMs(snapshot, System.currentTimeMillis())
    }
    val latestCompletedMs = remember(snapshot.jobs) {
        snapshot.jobs.maxOfOrNull { job ->
            maxOf(job.completedAtMs, job.steps.maxOfOrNull { it.completedAtMs } ?: 0L)
        } ?: 0L
    }
    val runElapsedSec = if (snapshot.isActiveRun) {
        ((nowMs - runStartMs) / 1000L).coerceAtLeast(0L)
    } else if (latestCompletedMs > 0L && runStartMs > 0L && latestCompletedMs >= runStartMs) {
        (latestCompletedMs - runStartMs) / 1000L
    } else {
        snapshot.jobs.sumOf { it.durationSec }
    }

    val bgBrush = if (c.isDark) {
        Brush.verticalGradient(listOf(Color(0xFF000000), Color(0xFF050B1D), Color(0xFF000000)))
    } else {
        Brush.verticalGradient(listOf(c.canvasTop, Color(0xFFF5F8FF), c.canvasTop))
    }

    val heroBrush = if (c.isDark) {
        Brush.verticalGradient(listOf(Color(0xFF0D1938), Color(0xFF091024), Color(0xFF070B16)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFEFF5FF), Color(0xFFFFFFFF)))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Full-Screen Header Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (c.isDark) Color(0xFF000000).copy(alpha = 0.85f) else c.canvasTop.copy(alpha = 0.9f))
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss, modifier = Modifier.size(40.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 21.dp, tint = c.textPrimary)
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = "Live Build Status",
                        color = c.textPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            isPolling || snapshot.isActiveRun -> "Refreshing every 3s"
                            snapshot.repoSlug.isNotBlank() -> snapshot.repoSlug
                            else -> "Completed"
                        },
                        color = if (isPolling || snapshot.isActiveRun) c.accent else c.textMuted,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onRefresh, modifier = Modifier.size(38.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_refresh, "Refresh", size = 19.dp, tint = c.textPrimary)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(38.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_close, "Close", size = 19.dp, tint = c.textPrimary)
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))

            if (snapshot.runId <= 0L) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (isPolling) {
                                LiveSpinnerRing(color = c.accent, sizeDp = 26)
                            } else {
                                CodeGramSvgIcon(R.drawable.ic_github, null, size = 28.dp, tint = c.textMuted)
                            }
                            Text(
                                text = snapshot.errorMessage.ifBlank {
                                    if (isPolling) "Waiting for GitHub Actions run to appear..."
                                    else "No workflow runs found for this repository yet."
                                },
                                color = c.textMuted,
                                fontSize = 13.5.sp
                            )
                        }
                    }
                }
            } else {
                // Full-height Scrollable Build Detail Area (NO 360.dp cap!)
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Run Summary Card (status pill, elapsed time, branch, short SHA, event, Re-run All)
                    item(key = "summary") {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = Color.Transparent,
                            border = BorderStroke(1.dp, phaseColor.copy(alpha = 0.42f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(heroBrush)
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = snapshot.workflowName.ifBlank { "Workflow" },
                                            color = c.textPrimary,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "#${snapshot.runNumber} · ID ${snapshot.runId}",
                                            color = c.textMuted,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = phaseColor.copy(alpha = if (c.isDark) 0.18f else 0.12f),
                                        border = BorderStroke(1.dp, phaseColor.copy(alpha = 0.48f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            if (snapshot.isActiveRun || snapshot.phase == LiveBuildPhase.FIXING) {
                                                LiveSpinnerRing(color = phaseColor, sizeDp = 11)
                                            } else {
                                                Box(
                                                    modifier = Modifier
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(phaseColor)
                                                )
                                            }
                                            Text(
                                                text = phaseLabel,
                                                color = phaseColor,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }

                                // Metadata pills: Branch, Short SHA, Event, Elapsed time
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    MetaPill(label = snapshot.branch.ifBlank { "main" }, accent = c.accent)
                                    val shortSha = snapshot.headSha.take(7)
                                    if (shortSha.isNotBlank()) {
                                        MetaPill(label = shortSha, accent = c.textMuted)
                                    }
                                    MetaPill(label = snapshot.event.ifBlank { "push" }, accent = c.textMuted)
                                    MetaPill(
                                        label = GitHubLiveBuildMonitor.formatStepDuration(runElapsedSec),
                                        accent = if (snapshot.isActiveRun) BuildAmber else c.textMuted
                                    )
                                }

                                val rel = GitHubLiveBuildMonitor.formatRelativeTime(snapshot.createdAt)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (rel.isNotBlank()) "Triggered $rel" else "Live GitHub Actions run",
                                        color = c.textMuted,
                                        fontSize = 12.sp
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (c.isDark) Color(0xFF142142) else c.accent.copy(alpha = 0.12f),
                                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.55f)),
                                        modifier = Modifier
                                            .pressScaleAnimation(enabled = !isRerunning, pressedScale = 0.95f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable(enabled = !isRerunning, onClick = onRerunAll)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (isRerunning) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(12.dp),
                                                    color = c.accent,
                                                    strokeWidth = 1.6.dp
                                                )
                                            } else {
                                                CodeGramSvgIcon(R.drawable.ic_refresh, "Re-run All", size = 13.dp, tint = c.accent)
                                            }
                                            Text(
                                                text = if (isRerunning) "Re-running..." else "Re-run All",
                                                color = c.accent,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Failed auto-fix banner with inline log excerpt toggle
                    if (snapshot.phase == LiveBuildPhase.FAILED || snapshot.phase == LiveBuildPhase.FIXING) {
                        item(key = "failed-banner") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = BuildRed.copy(alpha = if (c.isDark) 0.12f else 0.08f),
                                border = BorderStroke(1.dp, BuildRed.copy(alpha = 0.42f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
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
                                                    .heightIn(max = 220.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(if (c.isDark) Color(0xFF06090F) else Color(0xFFF1F5F9))
                                                    .border(1.dp, c.border, RoundedCornerShape(10.dp))
                                                    .horizontalScroll(rememberScrollState())
                                                    .verticalScroll(rememberScrollState())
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
                    }

                    // Jobs & Steps Section Header
                    item(key = "jobs-header") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "JOBS & STEPS",
                                color = c.textMuted,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 0.7.sp
                            )
                            Text(
                                text = "${snapshot.jobs.size} ${if (snapshot.jobs.size == 1) "job" else "jobs"} · ${snapshot.completedSteps}/${snapshot.totalSteps} steps",
                                color = c.textMuted,
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    // Expandable Job Cards with Job status/duration headers, numbered steps & Open Full Job Logs
                    items(snapshot.jobs, key = { "job-${it.id}" }) { job ->
                        ExpandableJobCard(
                            job = job,
                            nowMs = nowMs,
                            defaultExpanded = snapshot.jobs.size <= 2 ||
                                job.conclusion.equals("failure", ignoreCase = true) ||
                                !job.status.equals("completed", ignoreCase = true),
                            onOpenFullJobLogs = { onOpenFullJobLogs(job) }
                        )
                    }
                }

                // Pinned Bottom Action Bar
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (c.isDark) Color(0xFF04070F) else c.card)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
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
                                    .height(44.dp)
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
                                    .height(44.dp)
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
                                .height(44.dp)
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

        // Full-Screen Monospace Job Log Viewer Overlay (both passing & failing jobs)
        if (showingLogViewer) {
            FullJobLogViewerOverlay(
                title = fullJobLogTitle.ifBlank { "Job Logs" },
                logText = fullJobLogText.orEmpty(),
                isLoading = isLoadingFullJobLog,
                errorMessage = fullJobLogError,
                onBack = onCloseFullJobLogs
            )
        }
    }
}

@Composable
private fun MetaPill(label: String, accent: Color) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (c.isDark) Color(0xFF10182C) else c.chip,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
    ) {
        Text(
            text = label,
            color = accent,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun ExpandableJobCard(
    job: LiveBuildJob,
    nowMs: Long,
    defaultExpanded: Boolean,
    onOpenFullJobLogs: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var expanded by remember(job.id) { mutableStateOf(defaultExpanded) }
    val statusLower = job.status.lowercase(Locale.US)
    val concLower = job.conclusion.lowercase(Locale.US)
    val isRunning = statusLower != "completed"
    val isFailed = statusLower == "completed" && concLower in setOf("failure", "timed_out", "action_required", "startup_failure")
    val isPassed = statusLower == "completed" && concLower == "success"
    val jobAccent = when {
        isPassed -> BuildGreen
        isFailed -> BuildRed
        isRunning -> BuildAmber
        else -> c.textMuted
    }
    val jobStatusLabel = when {
        isPassed -> "Passed"
        isFailed -> "Failed"
        statusLower == "in_progress" -> "Running"
        isRunning -> "Queued"
        concLower == "cancelled" -> "Cancelled"
        else -> "Skipped"
    }
    val jobDurSec = when {
        isRunning && job.startedAtMs > 0L -> ((nowMs - job.startedAtMs) / 1000L).coerceAtLeast(0L)
        job.durationSec > 0L -> job.durationSec
        else -> job.steps.sumOf { it.durationSec }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = c.card,
        border = BorderStroke(1.dp, if (isFailed) BuildRed.copy(alpha = 0.42f) else c.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Job Header Row: status icon, name + ID, status pill, duration, expand chevron
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when {
                    isPassed -> CodeGramSvgIcon(R.drawable.ic_check_circle, "Passed", size = 18.dp, tint = BuildGreen)
                    isFailed -> CodeGramSvgIcon(R.drawable.ic_close, "Failed", size = 18.dp, tint = BuildRed)
                    isRunning -> LiveSpinnerRing(color = BuildAmber, sizeDp = 17)
                    else -> Box(modifier = Modifier.size(17.dp), contentAlignment = Alignment.Center) {
                        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(c.textMuted.copy(alpha = 0.55f)))
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = job.name,
                        color = c.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Job ${job.id} · $jobStatusLabel" + if (jobDurSec > 0L) " · ${GitHubLiveBuildMonitor.formatStepDuration(jobDurSec)}" else "",
                        color = jobAccent,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                CodeGramSvgIcon(
                    resId = if (expanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    size = 17.dp,
                    tint = c.textMuted
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (c.isDark) Color(0xFF090E1B) else Color(0xFFF8FAFC))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (job.steps.isEmpty()) {
                        Text(
                            text = if (isRunning) "Waiting for steps to report..." else "No step details returned.",
                            color = c.textMuted,
                            fontSize = 12.sp
                        )
                    } else {
                        job.steps.forEach { step ->
                            LiveBuildStepRow(step = step)
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))
                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.55f)))
                    Spacer(modifier = Modifier.height(2.dp))

                    // Real Open Full Job Logs button (works for both passing and failing jobs)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (c.isDark) Color(0xFF101B36) else c.accent.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressScaleAnimation(pressedScale = 0.97f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onOpenFullJobLogs)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_terminal, null, size = 14.dp, tint = c.accent)
                            Spacer(modifier = Modifier.width(7.dp))
                            Text(
                                text = "Open Full Job Logs",
                                color = c.accent,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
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
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        when (step.status) {
            LiveStepStatus.SUCCESS -> CodeGramSvgIcon(R.drawable.ic_check_circle, "Passed", size = 15.dp, tint = BuildGreen)
            LiveStepStatus.IN_PROGRESS -> LiveSpinnerRing(color = BuildAmber, sizeDp = 15)
            LiveStepStatus.FAILED -> CodeGramSvgIcon(R.drawable.ic_close, "Failed", size = 15.dp, tint = BuildRed)
            LiveStepStatus.QUEUED -> Box(modifier = Modifier.size(15.dp), contentAlignment = Alignment.Center) {
                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(c.textMuted.copy(alpha = 0.5f)))
            }
            LiveStepStatus.SKIPPED -> Box(modifier = Modifier.size(15.dp), contentAlignment = Alignment.Center) {
                Box(modifier = Modifier.width(9.dp).height(1.8.dp).background(c.textMuted.copy(alpha = 0.45f)))
            }
        }

        Text(
            text = "${step.number}.",
            color = c.textMuted,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace
        )

        Text(
            text = step.name,
            color = when (step.status) {
                LiveStepStatus.SKIPPED -> c.textMuted.copy(alpha = 0.6f)
                LiveStepStatus.FAILED -> BuildRed
                LiveStepStatus.IN_PROGRESS -> c.textPrimary
                else -> c.textPrimary.copy(alpha = 0.92f)
            },
            fontSize = 12.5.sp,
            fontWeight = if (step.status == LiveStepStatus.IN_PROGRESS || step.status == LiveStepStatus.FAILED) {
                FontWeight.SemiBold
            } else {
                FontWeight.Normal
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        val durText = when (step.status) {
            LiveStepStatus.SUCCESS, LiveStepStatus.FAILED ->
                if (step.durationSec > 0L) GitHubLiveBuildMonitor.formatStepDuration(step.durationSec) else ""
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
private fun FullJobLogViewerOverlay(
    title: String,
    logText: String,
    isLoading: Boolean,
    errorMessage: String?,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (c.isDark) Color(0xFF000000) else c.canvasTop)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (c.isDark) Color(0xFF060B18) else c.card)
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
                CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 21.dp, tint = c.textPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Job Logs",
                    color = c.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = title,
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!isLoading && logText.isNotBlank()) {
                IconButton(
                    onClick = { clipboard.setText(AnnotatedString(logText)) },
                    modifier = Modifier.size(38.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_copy, "Copy Logs", size = 18.dp, tint = c.textPrimary)
                }
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))

        when {
            isLoading -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LiveSpinnerRing(color = c.accent, sizeDp = 26)
                        Text("Fetching full job logs...", color = c.textMuted, fontSize = 13.sp)
                    }
                }
            }
            !errorMessage.isNullOrBlank() -> {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(errorMessage, color = BuildRed, fontSize = 13.sp)
                }
            }
            else -> {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(if (c.isDark) Color(0xFF03050A) else Color(0xFFF8FAFC))
                        .verticalScroll(vScroll)
                        .horizontalScroll(hScroll)
                        .padding(14.dp)
                ) {
                    SelectionContainer {
                        Text(
                            text = logText.ifBlank { "No log output available." },
                            color = if (c.isDark) Color(0xFFE2E8F0) else Color(0xFF0F172A),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 16.sp
                        )
                    }
                }
            }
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
