package com.codegram.android.ui.settings

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.ReaGroupState
import com.codegram.android.data.ReaInstallStatus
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
                    val (statusLabel, statusColor) = when (state.status) {
                        ReaInstallStatus.INSTALLED -> "Installed" to Color(0xFF10B981)
                        ReaInstallStatus.INSTALLING -> "Installing..." to c.accent
                        ReaInstallStatus.ERROR -> "Error" to Color(0xFFEF4444)
                        ReaInstallStatus.NOT_INSTALLED -> "Not installed" to c.textMuted
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = c.card,
                        border = BorderStroke(
                            1.dp,
                            if (state.status == ReaInstallStatus.INSTALLED) Color(0xFF10B981).copy(alpha = 0.45f) else c.border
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
                                    Text(
                                        text = statusLabel,
                                        color = statusColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            Text(
                                text = state.group.summary,
                                color = c.textMuted,
                                fontSize = 12.5.sp
                            )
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = { onVerify(state.group) },
                                    enabled = !isBusy && state.status != ReaInstallStatus.INSTALLING
                                ) {
                                    Text("Verify", color = c.textPrimary, fontSize = 12.5.sp)
                                }
                                if (state.status == ReaInstallStatus.INSTALLED) {
                                    TextButton(
                                        onClick = { onRemove(state.group) },
                                        enabled = !isBusy
                                    ) {
                                        Text("Remove", color = Color(0xFFEF4444), fontSize = 12.5.sp)
                                    }
                                } else {
                                    TextButton(
                                        onClick = { onInstall(state.group) },
                                        enabled = !isBusy && state.status != ReaInstallStatus.INSTALLING
                                    ) {
                                        if (state.status == ReaInstallStatus.INSTALLING) {
                                            CircularProgressIndicator(modifier = Modifier.size(14.dp), color = c.accent, strokeWidth = 2.dp)
                                            Spacer(modifier = Modifier.width(6.dp))
                                        }
                                        Text("Install", color = c.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
