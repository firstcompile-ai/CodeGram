package com.codegram.android.ui.settings

import androidx.annotation.DrawableRes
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.BuildConfig
import com.codegram.android.R
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgentInstallProgress
import com.codegram.android.data.ApprovalPolicy
import com.codegram.android.data.InstalledAgent
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.formatMb
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Grouped Enterprise OLED Settings Hub (clean cards, zero duplicates).
 */
@Composable
fun SettingsScreen(
    isDarkTheme: Boolean,
    keepScreenAwake: Boolean,
    isIgnoringBatteryOpt: Boolean,
    hasCrashLog: Boolean,
    installedAgents: List<InstalledAgent>,
    activeAgentId: AgentId,
    agentInstalls: Map<AgentId, AgentInstallProgress>,
    baseRuntimeReady: Boolean,
    baseRuntimeSizeBytes: Long,
    isRepairRunning: Boolean,
    approvalPolicy: ApprovalPolicy,
    profileDisplayName: String? = null,
    isGitHubAuthorized: Boolean = false,
    onBack: () -> Unit,
    onToggleTheme: (Boolean) -> Unit,
    onToggleKeepAwake: (Boolean) -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onCopyCrashLog: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onManageAgents: () -> Unit,
    onDownloadAgent: (AgentId) -> Unit,
    onSoftRepair: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenUsage: () -> Unit = {},
    onOpenPlugins: () -> Unit = {},
    onOpenAppearance: () -> Unit = {},
    onOpenSecurity: () -> Unit = {},
    updateStatusLabel: String = "Check for Updates",
    onCheckForUpdates: () -> Unit = {},
    onSignOut: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val activeInstalled = installedAgents.firstOrNull { it.agentId == activeAgentId }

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
                Spacer(modifier = Modifier.width(6.dp))
                Text("Settings", color = c.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            }
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // Account Card + Clean Logout / Switch Account
                SettingsSection(title = "ACCOUNT") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 15.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = profileDisplayName?.takeIf { it.isNotBlank() } ?: activeAgentId.displayName,
                            color = c.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        val authSummary = buildString {
                            append(if (activeInstalled != null) "Agent: ${activeAgentId.shortHeader} (${activeInstalled.authStatus.value})" else "Agent not installed")
                            append(" · ")
                            append(if (isGitHubAuthorized) "GitHub connected" else "GitHub disconnected")
                        }
                        Text(authSummary, color = c.textMuted, fontSize = 12.5.sp)
                        Spacer(modifier = Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.danger.copy(alpha = 0.1f),
                            border = BorderStroke(1.dp, c.danger.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressScaleAnimation(pressedScale = 0.98f)
                                .clickable(onClick = onSignOut)
                        ) {
                            Box(modifier = Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = "Clean Logout / Switch Account",
                                    color = c.danger,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Text(
                            text = "Clears only auth tokens; preserves all projects, cloned repos, and chats.",
                            color = c.textMuted,
                            fontSize = 11.5.sp
                        )
                    }
                }

                // Grouped Navigation Cards (clean, zero duplicates)
                SettingsSection(title = "WORKSPACE & PREFERENCES") {
                    SettingsNavRow(R.drawable.ic_sparkle, "Usage", "Real local context, disk & token metrics", onClick = onOpenUsage)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_plugin_puzzle, "Manage plugins", "CLI tools, GitHub CLI & local integrations", onClick = onOpenPlugins)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_bot_agents, "Coding agents", "Install, switch, or remove agy / claude / opencode", onClick = onManageAgents)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_layers, "Appearance", if (isDarkTheme) "Dark theme · Emblem style" else "Light theme · Emblem style", onClick = onOpenAppearance)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_shield_lock, "Permissions", approvalPolicy.label, onClick = onOpenPermissions)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_lock, "Security", "Keystore encryption & Biometric Guard", onClick = onOpenSecurity)
                }

                // Diagnostics & Runtime
                SettingsSection(title = "DIAGNOSTICS & RUNTIME") {
                    SettingsNavRow(
                        iconRes = R.drawable.ic_wrench,
                        title = if (isRepairRunning) "Repairing Environment..." else "Soft-Repair Environment",
                        subtitle = if (baseRuntimeReady) "Linux runtime ready · ${formatMb(baseRuntimeSizeBytes)}" else "Not installed",
                        trailingBusy = isRepairRunning,
                        onClick = { if (!isRepairRunning) onSoftRepair() }
                    )
                    SettingsDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleKeepAwake(!keepScreenAwake) }
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Keep Screen Awake", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(if (keepScreenAwake) "On during builds and terminal use" else "Off", color = c.textMuted, fontSize = 12.sp)
                        }
                        Text(if (keepScreenAwake) "ON" else "OFF", color = if (keepScreenAwake) c.accent else c.textMuted, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    SettingsDivider()
                    SettingsNavRow(
                        iconRes = R.drawable.ic_battery,
                        title = "Background Battery Mode",
                        subtitle = if (isIgnoringBatteryOpt) "Unrestricted background allowed" else "Allow unrestricted background",
                        onClick = onRequestBatteryExemption
                    )
                    SettingsDivider()
                    SettingsNavRow(
                        iconRes = R.drawable.ic_copy,
                        title = "Copy Crash Log",
                        subtitle = if (hasCrashLog) "Masked crash trace available" else "No crash log recorded",
                        onClick = onCopyCrashLog
                    )
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_archive, "Export Local Backup (.json)", "Chats, rules & settings (secrets excluded)", onClick = onExportBackup)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_folder, "Import Local Backup (.json)", "Restore offline history safely", onClick = onImportBackup)
                }

                // Version Card
                SettingsSection(title = "ABOUT") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Version", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = c.textMuted, fontSize = 13.5.sp)
                    }
                    SettingsDivider()
                    SettingsNavRow(
                        iconRes = R.drawable.ic_refresh,
                        title = "Check for Updates",
                        subtitle = updateStatusLabel,
                        onClick = onCheckForUpdates
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsNavRow(
    @DrawableRes iconRes: Int,
    title: String,
    subtitle: String,
    trailingBusy: Boolean = false,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScaleAnimation(pressedScale = 0.985f)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CodeGramSvgIcon(iconRes, null, size = 19.dp, tint = c.accent)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = c.textMuted, fontSize = 12.sp)
        }
        if (trailingBusy) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = c.accent, strokeWidth = 2.dp)
        } else {
            CodeGramSvgIcon(R.drawable.ic_chevron_right, null, size = 17.dp, tint = c.textMuted)
        }
    }
}

@Composable
private fun SettingsDivider() {
    val c = CodeGramThemeTokens.colors
    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.7f)))
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            color = c.textMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.7.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.75f))
        ) {
            Column { content() }
        }
    }
}
