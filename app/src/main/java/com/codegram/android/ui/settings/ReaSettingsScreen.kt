package com.codegram.android.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.ReaGroupState
import com.codegram.android.data.ReaInstallStatus
import com.codegram.android.data.ReaLogic
import com.codegram.android.data.ReaToolGroup
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

@Composable
fun ReaSettingsScreen(
    states: List<ReaGroupState>,
    isBusy: Boolean,
    onInstall: (ReaToolGroup) -> Unit,
    onVerify: (ReaToolGroup) -> Unit,
    onRemove: (ReaToolGroup) -> Unit,
    onCancel: (ReaToolGroup) -> Unit = {},
    onRefreshAll: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.canvasTop.copy(alpha = 0.85f))
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 22.dp, tint = c.textPrimary)
                }
                Text(
                    text = "Reverse Engineering (REA)",
                    color = c.textPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRefreshAll, enabled = !isBusy) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = c.accent, strokeWidth = 2.dp)
                    } else {
                        CodeGramSvgIcon(R.drawable.ic_refresh, "Refresh", size = 20.dp, tint = c.accent)
                    }
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = c.accent.copy(alpha = if (c.isDark) 0.10f else 0.08f),
                    border = BorderStroke(1.dp, c.accent.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_shield, null, size = 18.dp, tint = c.accent)
                        Text(
                            text = "Authorized use only: intended for inspecting your own APKs, debugging, and learning. Reuses your existing ARM64 PRoot (0 MB overhead until installed).",
                            color = c.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }
                }

                states.forEach { state ->
                    ReaGroupCard(
                        state = state,
                        isBusy = isBusy,
                        onInstall = onInstall,
                        onVerify = onVerify,
                        onRemove = onRemove,
                        onCancel = onCancel
                    )
                }
            }
        }
    }
}

@Composable
private fun ReaGroupCard(
    state: ReaGroupState,
    isBusy: Boolean,
    onInstall: (ReaToolGroup) -> Unit,
    onVerify: (ReaToolGroup) -> Unit,
    onRemove: (ReaToolGroup) -> Unit,
    onCancel: (ReaToolGroup) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var logExpanded by remember(state.group) { mutableStateOf(state.status == ReaInstallStatus.INSTALLING) }
    var confirmRemove by remember(state.group) { mutableStateOf(false) }
    LaunchedEffect(state.status) {
        if (state.status == ReaInstallStatus.INSTALLING) {
            logExpanded = true
        }
    }

    val (statusLabel, statusColor) = when (state.status) {
        ReaInstallStatus.INSTALLED -> (if (state.verified) "Verified" else "Installed") to Color(0xFF10B981)
        ReaInstallStatus.INSTALLING -> "Installing..." to c.accent
        ReaInstallStatus.CANCELLED -> "Cancelled" to Color(0xFFF59E0B)
        ReaInstallStatus.ERROR -> "Error" to Color(0xFFEF4444)
        ReaInstallStatus.NOT_INSTALLED -> "Not installed" to c.textMuted
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.card,
        border = BorderStroke(
            1.dp,
            when (state.status) {
                ReaInstallStatus.INSTALLED -> Color(0xFF10B981).copy(alpha = 0.45f)
                ReaInstallStatus.INSTALLING -> c.accent.copy(alpha = 0.55f)
                ReaInstallStatus.ERROR -> Color(0xFFEF4444).copy(alpha = 0.45f)
                ReaInstallStatus.CANCELLED -> Color(0xFFF59E0B).copy(alpha = 0.45f)
                ReaInstallStatus.NOT_INSTALLED -> c.border
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = state.group.title,
                    color = c.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (state.status == ReaInstallStatus.INSTALLED && state.verified) {
                            CodeGramSvgIcon(R.drawable.ic_check, null, size = 12.dp, tint = statusColor)
                        }
                        Text(
                            text = statusLabel,
                            color = statusColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Text(
                text = state.group.summary,
                color = c.textMuted,
                fontSize = 12.5.sp
            )

            if (state.status == ReaInstallStatus.INSTALLING) {
                val stepLabel = state.currentStep.ifBlank { "Preparing..." }
                val transferStats = ReaLogic.formatTransferStats(state)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stepLabel,
                            color = c.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    val pct = state.progressPercent
                    if (pct != null && pct in 0..100) {
                        LinearProgressIndicator(
                            progress = { pct / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            color = c.accent,
                            trackColor = c.border.copy(alpha = 0.55f)
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            color = c.accent,
                            trackColor = c.border.copy(alpha = 0.55f)
                        )
                    }
                    if (transferStats.isNotBlank()) {
                        Text(
                            text = transferStats,
                            color = c.accent,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            if (state.status == ReaInstallStatus.CANCELLED) {
                Text(
                    text = state.currentStep.ifBlank { "Cancelled - tap Install to retry" },
                    color = Color(0xFFF59E0B),
                    fontSize = 12.sp
                )
            }

            if (state.detectedVersion.isNotBlank()) {
                Text(
                    text = state.detectedVersion,
                    color = c.accent,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            if (state.details.isNotBlank() && state.status != ReaInstallStatus.ERROR) {
                Text(
                    text = state.details,
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            if (state.lastError.isNotBlank()) {
                Text(
                    text = state.lastError,
                    color = Color(0xFFEF4444),
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            if (state.logLines.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (c.isDark) Color(0xFF050A18) else Color(0xFFF3F6FB),
                    border = BorderStroke(1.dp, c.border.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { logExpanded = !logExpanded }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Live Log (${state.logLines.size})",
                                color = c.textMuted,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            CodeGramSvgIcon(
                                resId = if (logExpanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down,
                                contentDescription = if (logExpanded) "Collapse log" else "Expand log",
                                size = 15.dp,
                                tint = c.textMuted
                            )
                        }
                        AnimatedVisibility(visible = logExpanded) {
                            val scrollState = rememberScrollState()
                            LaunchedEffect(state.logLines.size, logExpanded) {
                                if (logExpanded) {
                                    scrollState.scrollTo(scrollState.maxValue)
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 170.dp)
                                    .background(if (c.isDark) Color(0xFF02040A) else Color(0xFFEAF0F9))
                                    .verticalScroll(scrollState)
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = state.logLines.joinToString("\n"),
                                    color = if (c.isDark) Color(0xFFC8D6F0) else Color(0xFF1A2540),
                                    fontSize = 10.5.sp,
                                    lineHeight = 14.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }

            val dangerColor = if (c.isDark) Color(0xFFF87171) else Color(0xFFDC2626)
            val disabledTint = c.textMuted.copy(alpha = 0.35f)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.status == ReaInstallStatus.INSTALLING) {
                    IconButton(
                        onClick = { onCancel(state.group) },
                        modifier = Modifier.size(48.dp)
                    ) {
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_close,
                            contentDescription = "Cancel ${state.group.title} install",
                            size = 20.dp,
                            tint = dangerColor
                        )
                    }
                } else {
                    IconButton(
                        onClick = { onVerify(state.group) },
                        enabled = !isBusy,
                        modifier = Modifier.size(48.dp)
                    ) {
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_permission_shield,
                            contentDescription = "Verify ${state.group.title}",
                            size = 20.dp,
                            tint = if (!isBusy) c.textPrimary else disabledTint
                        )
                    }
                    if (state.status == ReaInstallStatus.INSTALLED) {
                        IconButton(
                            onClick = { confirmRemove = true },
                            enabled = !isBusy,
                            modifier = Modifier.size(48.dp)
                        ) {
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_trash,
                                contentDescription = "Remove ${state.group.title}",
                                size = 20.dp,
                                tint = if (!isBusy) dangerColor else disabledTint
                            )
                        }
                    } else {
                        val installDesc = if (state.status == ReaInstallStatus.ERROR) {
                            "Retry install ${state.group.title}"
                        } else {
                            "Install ${state.group.title}"
                        }
                        IconButton(
                            onClick = { onInstall(state.group) },
                            enabled = !isBusy,
                            modifier = Modifier.size(48.dp)
                        ) {
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_download,
                                contentDescription = installDesc,
                                size = 20.dp,
                                tint = if (!isBusy) c.accent else disabledTint
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmRemove) {
        val dangerColor = if (c.isDark) Color(0xFFF87171) else Color(0xFFDC2626)
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            containerColor = c.card,
            title = {
                Text(
                    text = "Remove ${state.group.title}?",
                    color = c.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = "This removes the ${state.group.title} tools from your PRoot environment. You can reinstall them anytime.",
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemove = false
                        onRemove(state.group)
                    }
                ) {
                    Text("Remove", color = dangerColor, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) {
                    Text("Cancel", color = c.textPrimary)
                }
            }
        )
    }
}
