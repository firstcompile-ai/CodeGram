package com.codegram.android.ui.workspace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import com.codegram.android.data.BuildStatusChipState
import com.codegram.android.data.BuildStatusChipStateMachine
import com.codegram.android.data.SessionMode
import kotlinx.coroutines.delay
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
    sessionMode: SessionMode = SessionMode.TASK,
    activeRepoFullName: String = "",
    liveBuildSnapshot: LiveBuildSnapshot = LiveBuildSnapshot(),
    onOpenTerminal: () -> Unit,
    onOpenPreview: () -> Unit = {},
    onOpenBuildStatus: () -> Unit = onOpenPreview,
    onOpenGit: () -> Unit,
    onOpenFiles: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val chipState = BuildStatusChipStateMachine.resolve(
        sessionMode = sessionMode,
        activeRepoFullName = activeRepoFullName,
        snapshot = liveBuildSnapshot,
        nowMs = nowMs
    )
    LaunchedEffect(chipState !is BuildStatusChipState.Hidden, liveBuildSnapshot.runId) {
        if (chipState !is BuildStatusChipState.Hidden) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1_000L)
            }
        }
    }
    val showBuildChip = chipState !is BuildStatusChipState.Hidden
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
                enter = fadeIn(tween(200)) + scaleIn(initialScale = 0.92f),
                exit = fadeOut(tween(200)) + shrinkHorizontally(tween(200))
            ) {
                val isFixing = chipState is BuildStatusChipState.FailedAutoFixing
                val pulseTransition = rememberInfiniteTransition(label = "buildChipPulse")
                val dotAlpha by pulseTransition.animateFloat(
                    initialValue = 0.45f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
                    label = "buildDotAlpha"
                )
                val bg = if (isFixing) {
                    if (c.isDark) Color(0xFF281217) else Color(0xFFFEF2F2)
                } else {
                    if (c.isDark) Color(0xFF0D1D52) else c.accent.copy(alpha = 0.14f)
                }
                val borderCol = if (isFixing) {
                    Color(0xFFEF4444).copy(alpha = 0.65f)
                } else {
                    c.accent.copy(alpha = 0.68f)
                }
                val dotColor = if (isFixing) Color(0xFFF59E0B) else Color(0xFF10B981)
                val labelText = when (chipState) {
                    is BuildStatusChipState.FailedAutoFixing -> "Build Status \u00b7 Fixing"
                    is BuildStatusChipState.Running -> "Build Status \u00b7 ${chipState.elapsedText}"
                    BuildStatusChipState.Hidden -> ""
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
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .alpha(dotAlpha)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_cloud_build,
                            contentDescription = "Build Status",
                            size = 13.dp,
                            tint = if (isFixing && !c.isDark) Color(0xFF991B1B) else c.textPrimary
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = labelText,
                            color = if (isFixing && !c.isDark) Color(0xFF991B1B) else c.textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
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
