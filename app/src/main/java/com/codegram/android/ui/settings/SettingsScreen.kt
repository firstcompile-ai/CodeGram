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
import androidx.compose.material3.Switch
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
import com.codegram.android.data.GitHubAuthUiState
import com.codegram.android.data.InstalledAgent
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.GitHubAuthCard
import com.codegram.android.ui.components.formatMb
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.sapphireCardShimmer

/**
 * Grouped Enterprise OLED Settings Hub (clean cards, zero duplicates).
 */
@Composable
fun SettingsScreen(
    isDarkTheme: Boolean,
    keepScreenAwake: Boolean,
    cpuWakeLockEnabled: Boolean = true,
    notificationsGranted: Boolean = true,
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
    githubAuthState: GitHubAuthUiState = GitHubAuthUiState(),
    onStartGitHubDeviceFlow: () -> Unit = {},
    onCancelGitHubDeviceFlow: () -> Unit = {},
    onOpenGitHubUrl: (String) -> Unit = {},
    onSaveGitHubPat: (String) -> Unit = {},
    onDisconnectGitHub: () -> Unit = {},
    onBack: () -> Unit,
    onToggleTheme: (Boolean) -> Unit,
    onToggleKeepAwake: (Boolean) -> Unit,
    onToggleCpuWakeLock: (Boolean) -> Unit = {},
    onRequestNotifications: () -> Unit = {},
    onRequestBatteryExemption: () -> Unit,
    onCopyCrashLog: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onManageAgents: () -> Unit,
    onDownloadAgent: (AgentId) -> Unit,
    onSoftRepair: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenCustomInstructions: () -> Unit = {},
    onOpenMemoryBrain: () -> Unit = {},
    onOpenSkills: () -> Unit = {},
    onOpenRea: () -> Unit = {},
    onOpenUsage: () -> Unit = {},
    onOpenPlugins: () -> Unit = {},
    onOpenAppearance: () -> Unit = {},
    onOpenSecurity: () -> Unit = {},
    onOpenVoice: () -> Unit = {},
    onOpenJarvis: () -> Unit = {},
    onClearBrowserData: () -> Unit = {},
    voiceSummaryLabel: String = "Android SpeechRecognizer · Auto Mix",
    jarvisSummaryLabel: String = "Gemini Live 1 · Charon",
    includePrereleaseUpdates: Boolean = false,
    onToggleIncludePrereleaseUpdates: (Boolean) -> Unit = {},
    updateStatusLabel: String = "Check for Updates",
    onCheckForUpdates: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    onOpenTerms: () -> Unit = {},
    onOpenPrivacy: () -> Unit = {},
    onOpenLicenses: () -> Unit = {},
    onCopyAgentDiagnostics: () -> Unit = {},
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
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(if (c.isDark) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.06f) else androidx.compose.ui.graphics.Color(0xFF0F172A).copy(alpha = 0.07f))
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // GitHub Zero-Backend OAuth Device Flow Connection Card
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "GITHUB",
                        color = c.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.7.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    GitHubAuthCard(
                        authState = githubAuthState,
                        onStartDeviceFlow = onStartGitHubDeviceFlow,
                        onCancelDeviceFlow = onCancelGitHubDeviceFlow,
                        onOpenVerificationUrl = onOpenGitHubUrl,
                        onSavePat = onSaveGitHubPat,
                        onDisconnect = onDisconnectGitHub
                    )
                }

                // Grouped Navigation Cards (Account card removed per user request)
                SettingsSection(title = "WORKSPACE & PREFERENCES") {
                    SettingsNavRow(R.drawable.ic_sparkle, "Custom Instructions", "User-defined rules applied on every turn", onClick = onOpenCustomInstructions)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_brain, "Memory & Project Brain", "Opt-in scoped notes, recall & backup", onClick = onOpenMemoryBrain)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_code, "Skills", "SKILL.md progressive prompts & / picker", onClick = onOpenSkills)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_usage_chart, "Usage", "Real local context, disk & token metrics", onClick = onOpenUsage)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_plugin_puzzle, "Manage plugins", "Zero-port stdio MCP plugins & CLI tools", onClick = onOpenPlugins)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_wrench, "Reverse Engineering (REA)", "Optional APK, RN/Flutter & .so tool groups", onClick = onOpenRea)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_bot_agents, "Coding agent", "Install, verify, or update Antigravity CLI (agy)", onClick = onManageAgents)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_layers, "Appearance", if (isDarkTheme) "Dark theme · Emblem style" else "Light theme · Emblem style", onClick = onOpenAppearance)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_shield_lock, "Permissions", approvalPolicy.label, onClick = onOpenPermissions)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_lock, "Security", "Keystore encryption & Biometric Guard", onClick = onOpenSecurity)
                    SettingsDivider()
                    SettingsNavRow(R.drawable.ic_mic, "Voice & Transcription", voiceSummaryLabel, onClick = onOpenVoice)
                }

                // Dedicated Standalone Jarvis Voice Assistant Section
                SettingsSection(title = "JARVIS VOICE ASSISTANT") {
                    SettingsNavRow(
                        iconRes = R.drawable.ic_jarvis_wave,
                        title = "Jarvis Live Hub",
                        subtitle = "$jarvisSummaryLabel · Dedicated live voice section",
                        onClick = onOpenJarvis
                    )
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
                        iconRes = R.drawable.ic_info,
                        title = "Notifications",
                        subtitle = if (notificationsGranted) "Allowed" else "Allow notifications for background controls",
                        onClick = onRequestNotifications
                    )
                    SettingsDivider()
                    SettingsNavRow(
                        iconRes = R.drawable.ic_battery,
                        title = "Battery Optimization",
                        subtitle = if (isIgnoringBatteryOpt) "Unrestricted background allowed" else "Allow unrestricted background",
                        onClick = onRequestBatteryExemption
                    )
                    SettingsDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleCpuWakeLock(!cpuWakeLockEnabled) }
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("CPU WakeLock", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(
                                if (cpuWakeLockEnabled) "PARTIAL_WAKE_LOCK active (no Wi-Fi lock)" else "Off",
                                color = c.textMuted,
                                fontSize = 12.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = cpuWakeLockEnabled,
                            onCheckedChange = onToggleCpuWakeLock
                        )
                    }
                    SettingsDivider()
                    SettingsNavRow(
                        iconRes = R.drawable.ic_info,
                        title = "Copy agent diagnostics",
                        subtitle = "Redacted agy version, ACP initialize & stderr",
                        onClick = onCopyAgentDiagnostics
                    )
                    SettingsDivider()
                    SettingsNavRow(
                        iconRes = R.drawable.ic_trash,
                        title = "Clear Browser Data",
                        subtitle = "Wipes WebView cookies, cache, storage & temp captures",
                        onClick = onClearBrowserData
                    )
                }

                // Updates & Testing
                SettingsSection(title = "UPDATES") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleIncludePrereleaseUpdates(!includePrereleaseUpdates) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Include Debug / Pre-release Builds", color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                            Text(
                                if (includePrereleaseUpdates) "Checks pre-release & debug APKs on GitHub" else "Stable v* releases only",
                                color = c.textMuted,
                                fontSize = 12.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = includePrereleaseUpdates,
                            onCheckedChange = onToggleIncludePrereleaseUpdates
                        )
                    }
                    SettingsDivider()
                    SettingsNavRow(
                        iconRes = R.drawable.ic_refresh,
                        title = "Check for Updates",
                        subtitle = updateStatusLabel,
                        onClick = onCheckForUpdates
                    )
                }

                // About & Legal
                SettingsSection(title = "ABOUT & LEGAL") {
                    SettingsNavRow(
                        iconRes = R.drawable.ic_info,
                        title = "About CodeGram",
                        subtitle = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · First Compile",
                        onClick = onOpenAbout
                    )
                    SettingsDivider()
                    SettingsNavRow(
                        iconRes = R.drawable.ic_file_code,
                        title = "Terms & Conditions",
                        subtitle = "MIT license, local execution & terms",
                        onClick = onOpenTerms
                    )
                    SettingsDivider()
                    SettingsNavRow(
                        iconRes = R.drawable.ic_shield,
                        title = "Privacy Policy",
                        subtitle = "Zero cloud backend, zero tracking",
                        onClick = onOpenPrivacy
                    )
                    SettingsDivider()
                    SettingsNavRow(
                        iconRes = R.drawable.ic_code,
                        title = "Open Source Licenses",
                        subtitle = "MIT license & core library attributions",
                        onClick = onOpenLicenses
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
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .background(c.accent.copy(alpha = if (c.isDark) 0.12f else 0.10f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            CodeGramSvgIcon(iconRes, null, size = 18.dp, tint = c.accent)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = c.textMuted, fontSize = 12.5.sp, lineHeight = 16.sp)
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
            modifier = Modifier
                .fillMaxWidth()
                .sapphireCardShimmer(cornerRadius = 14.dp),
            shape = RoundedCornerShape(14.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.75f))
        ) {
            Column { content() }
        }
    }
}
