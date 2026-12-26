package com.codegram.android.ui.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.agents.AgentRegistry
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgentInstallProgress
import com.codegram.android.data.AgentSpec
import com.codegram.android.data.InstalledAgent
import com.codegram.android.ui.components.OnboardingProgressHeader
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

@Composable
fun AgentPickerScreen(
    installedAgents: List<InstalledAgent>,
    activeAgentId: AgentId,
    installProgress: Map<AgentId, AgentInstallProgress>,
    onDownloadAgent: (AgentId) -> Unit,
    onSelectAgent: (AgentId) -> Unit,
    onDownloadInBackground: () -> Unit,
    onContinue: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val installedIds = installedAgents.map { it.agentId }.toSet()
    val anyDownloading = installProgress.values.any { it.running }

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            OnboardingProgressHeader(
                step = 3,
                totalSteps = 4,
                showBack = true,
                onBack = onBack
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
            ) {
                Spacer(modifier = Modifier.height(26.dp))
                Text(
                    text = "Install Antigravity CLI",
                    color = c.textPrimary,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Download Antigravity CLI (agy) to continue to Google sign-in.",
                    color = c.textMuted,
                    fontSize = 14.sp
                )

                Spacer(modifier = Modifier.height(22.dp))

                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    AgentRegistry.all.forEach { spec ->
                        AgentPickerCard(
                            spec = spec,
                            isInstalled = spec.id in installedIds,
                            isSelected = spec.id == activeAgentId && spec.id in installedIds,
                            progress = installProgress[spec.id],
                            onDownload = { onDownloadAgent(spec.id) },
                            onSelect = {
                                if (spec.id in installedIds) onSelectAgent(spec.id)
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(20.dp))
            }

            if (anyDownloading) {
                DownloadInBackgroundPill(
                    onClick = onDownloadInBackground,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            SapphirePillButton(
                text = "Continue",
                onClick = onContinue,
                enabled = installedAgents.isNotEmpty(),
                modifier = Modifier.padding(horizontal = 20.dp),
                height = 54.dp
            )
            Spacer(modifier = Modifier.height(26.dp))
        }
    }
}

@Composable
private fun AgentPickerCard(
    spec: AgentSpec,
    isInstalled: Boolean,
    isSelected: Boolean,
    progress: AgentInstallProgress?,
    onDownload: () -> Unit,
    onSelect: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val isDownloading = progress?.running == true
    val borderColor = if (isSelected) c.accent else c.border
    val borderWidth = if (isSelected) 1.4.dp else 1.dp

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = isInstalled, onClick = onSelect),
        shape = RoundedCornerShape(16.dp),
        color = c.card,
        border = BorderStroke(borderWidth, borderColor)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = spec.id.displayName,
                            color = c.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.chip,
                            border = BorderStroke(1.dp, c.border)
                        ) {
                            Text(
                                text = spec.badge,
                                color = c.textMuted,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                maxLines = 1
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = spec.subtitle,
                        color = c.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }

                if (!isDownloading) {
                    Spacer(modifier = Modifier.width(12.dp))
                    if (isInstalled) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = c.success.copy(alpha = 0.08f),
                            border = BorderStroke(1.dp, c.success.copy(alpha = 0.75f))
                        ) {
                            Text(
                                text = "Installed",
                                color = c.success,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = c.userBubble,
                            border = BorderStroke(1.dp, c.borderStrong),
                            modifier = Modifier.pressScaleAnimation().clickable(onClick = onDownload)
                        ) {
                            Text(
                                text = "Download",
                                color = c.textPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            if (isDownloading) {
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val pct = (progress?.percent ?: 0).coerceIn(0, 100)
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = c.accent,
                        strokeWidth = 2.dp
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(c.border)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(pct / 100f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(4.dp))
                                .background(c.accent)
                        )
                    }
                    Text(
                        text = "$pct%",
                        color = c.textMuted,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                if (progress?.statusLine?.isNotBlank() == true) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = progress.statusLine,
                        color = c.textMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (progress?.error != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = progress.error,
                    color = c.danger,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }
}
