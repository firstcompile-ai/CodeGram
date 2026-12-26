package com.codegram.android.ui.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.LiveBuildPhase
import com.codegram.android.data.LiveBuildSnapshot
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Compact, contextual status/action chips shown ONLY when relevant (when "Show section tabs" is OFF):
 * - Terminal running indicator pill with active process/job count (e.g. "1")
 * - Live GitHub Actions `Build Status` chip replacing `Preview ready`
 * - Git branch chip when the active project is a Git repository
 * - "Files updated" chip when the agent created or modified files
 */
@Composable
fun ContextualWorkspaceStrip(
    runningTerminalJobs: Int,
    isPreviewReady: Boolean = false,
    isGitRepo: Boolean,
    activeBranch: String,
    changedFilesCount: Int,
    hasGitHubRepo: Boolean = false,
    liveBuildSnapshot: LiveBuildSnapshot = LiveBuildSnapshot(),
    onOpenTerminal: () -> Unit,
    onOpenPreview: () -> Unit = {},
    onOpenBuildStatus: () -> Unit = onOpenPreview,
    onOpenGit: () -> Unit,
    onOpenFiles: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val showBuildChip = hasGitHubRepo || liveBuildSnapshot.runId > 0L
    val hasAny = runningTerminalJobs > 0 || showBuildChip || isGitRepo || changedFilesCount > 0

    AnimatedVisibility(
        visible = hasAny,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnimatedVisibility(
                visible = runningTerminalJobs > 0,
                enter = fadeIn() + scaleIn(initialScale = 0.9f),
                exit = fadeOut() + scaleOut(targetScale = 0.9f)
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (c.isDark) Color(0xFF12213F) else c.accent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, c.accent.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .pressScaleAnimation(pressedScale = 0.94f)
                        .clickable(onClick = onOpenTerminal)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF22C55E))
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        CodeGramSvgIcon(R.drawable.ic_terminal, "Running terminal", size = 13.dp, tint = c.accent)
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Terminal",
                            color = c.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(c.accent)
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = runningTerminalJobs.toString(),
                                color = Color.White,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showBuildChip,
                enter = fadeIn() + scaleIn(initialScale = 0.9f),
                exit = fadeOut() + scaleOut(targetScale = 0.9f)
            ) {
                val phase = liveBuildSnapshot.phase
                val (bg, borderCol, fgCol) = when (phase) {
                    LiveBuildPhase.PASSED -> Triple(
                        if (c.isDark) Color(0xFF0E221A) else Color(0xFFECFDF5),
                        Color(0xFF10B981).copy(alpha = 0.55f),
                        if (c.isDark) Color(0xFFBBF7D0) else Color(0xFF065F46)
                    )
                    LiveBuildPhase.FAILED -> Triple(
                        if (c.isDark) Color(0xFF281217) else Color(0xFFFEF2F2),
                        Color(0xFFEF4444).copy(alpha = 0.6f),
                        if (c.isDark) Color(0xFFFCA5A5) else Color(0xFF991B1B)
                    )
                    LiveBuildPhase.IN_PROGRESS, LiveBuildPhase.QUEUED, LiveBuildPhase.FIXING -> Triple(
                        if (c.isDark) Color(0xFF12213F) else c.accent.copy(alpha = 0.14f),
                        c.accent.copy(alpha = 0.65f),
                        c.textPrimary
                    )
                    LiveBuildPhase.IDLE -> Triple(
                        if (c.isDark) Color(0xFF141822) else c.chip,
                        c.borderStrong,
                        c.textPrimary
                    )
                }
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = bg,
                    border = BorderStroke(1.dp, borderCol),
                    modifier = Modifier
                        .pressScaleAnimation(pressedScale = 0.94f)
                        .clickable(onClick = onOpenBuildStatus)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        when (phase) {
                            LiveBuildPhase.IN_PROGRESS, LiveBuildPhase.QUEUED, LiveBuildPhase.FIXING ->
                                LiveSpinnerRing(color = if (phase == LiveBuildPhase.FIXING) Color(0xFFF59E0B) else c.accent, sizeDp = 12)
                            LiveBuildPhase.PASSED ->
                                CodeGramSvgIcon(R.drawable.ic_check_circle, "Build passed", size = 13.dp, tint = Color(0xFF10B981))
                            LiveBuildPhase.FAILED ->
                                CodeGramSvgIcon(R.drawable.ic_close, "Build failed", size = 13.dp, tint = Color(0xFFEF4444))
                            LiveBuildPhase.IDLE ->
                                CodeGramSvgIcon(R.drawable.ic_github, "Build status", size = 13.dp, tint = c.textMuted)
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = liveBuildSnapshot.chipLabel,
                            color = fgCol,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = changedFilesCount > 0,
                enter = fadeIn() + scaleIn(initialScale = 0.9f),
                exit = fadeOut() + scaleOut(targetScale = 0.9f)
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (c.isDark) Color(0xFF141822) else c.chip,
                    border = BorderStroke(1.dp, c.borderStrong),
                    modifier = Modifier
                        .pressScaleAnimation(pressedScale = 0.94f)
                        .clickable(onClick = onOpenFiles)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_folder, "Files", size = 13.dp, tint = c.accent)
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (changedFilesCount == 1) "1 file changed" else "$changedFilesCount files changed",
                            color = c.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = isGitRepo,
                enter = fadeIn() + scaleIn(initialScale = 0.9f),
                exit = fadeOut() + scaleOut(targetScale = 0.9f)
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (c.isDark) Color(0xFF12151E) else c.chip,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier
                        .pressScaleAnimation(pressedScale = 0.94f)
                        .clickable(onClick = onOpenGit)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_git_branch, "Git", size = 13.dp, tint = c.textMuted)
                        Spacer(modifier = Modifier.width(5.dp))
                        val branchTxt = activeBranch.takeIf { it.isNotBlank() && it != "Default" } ?: "Git"
                        Text(
                            text = branchTxt,
                            color = c.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}
