package com.codegram.android.ui.settings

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.agents.AgentRegistry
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
 * Exact 1:1 Settings & Agents Manager screen matching screen-10.png.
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
    onSignOut: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val installedMap = installedAgents.associateBy { it.agentId }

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
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_back,
                        contentDescription = "Back",
                        size = 22.dp,
                        tint = c.textPrimary
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Settings",
                    color = c.textPrimary,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(c.border.copy(alpha = 0.65f))
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                // APPEARANCE
                SettingsSection(title = "APPEARANCE") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Theme",
                            color = c.textPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = c.diffBg,
                            border = BorderStroke(1.dp, c.borderStrong)
                        ) {
                            Row(modifier = Modifier.padding(2.dp)) {
                                Box(
                                    modifier = Modifier
                                        .pressScaleAnimation()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isDarkTheme) c.ctaFill else Color.Transparent)
                                        .clickable { onToggleTheme(true) }
                                        .padding(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = "Dark",
                                        color = if (isDarkTheme) Color.White else c.textMuted,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .pressScaleAnimation()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (!isDarkTheme) c.ctaFill else Color.Transparent)
                                        .clickable { onToggleTheme(false) }
                                        .padding(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = "Light",
                                        color = if (!isDarkTheme) Color.White else c.textMuted,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }

                // CODING AGENTS
                SettingsSection(title = "CODING AGENTS") {
                    AgentRegistry.all.forEachIndexed { idx, spec ->
                        val installed = installedMap[spec.id]
                        val progress = agentInstalls[spec.id]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (installed != null) onManageAgents()
                                }
                                .padding(horizontal = 18.dp, vertical = 15.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = spec.id.displayName,
                                    color = c.textPrimary,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                val statusText = when {
                                    progress?.running == true -> "Installing... ${progress.percent}%"
                                    installed != null && spec.id == activeAgentId -> "Installed · Active"
                                    installed != null -> "Installed"
                                    else -> "Not installed"
                                }
                                val statusColor = if (installed != null && spec.id == activeAgentId) c.success else c.textMuted
                                Text(
                                    text = statusText,
                                    color = statusColor,
                                    fontSize = 13.sp
                                )
                            }

                            when {
                                progress?.running == true -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        color = c.accent,
                                        strokeWidth = 2.dp
                                    )
                                }
                                installed != null -> {
                                    Text(
                                        text = "Manage",
                                        color = c.textMuted,
                                        fontSize = 14.sp,
                                        modifier = Modifier
                                            .clickable(onClick = onManageAgents)
                                            .padding(horizontal = 6.dp, vertical = 4.dp)
                                    )
                                }
                                else -> {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = c.userBubble,
                                        border = BorderStroke(1.dp, c.borderStrong),
                                        modifier = Modifier.pressScaleAnimation().clickable { onDownloadAgent(spec.id) }
                                    ) {
                                        Text(
                                            text = "Download",
                                            color = c.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
                                        )
                                    }
                                }
                            }
                        }
                        if (idx < AgentRegistry.all.lastIndex) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(c.border)
                            )
                        }
                    }
                }

                // LINUX RUNTIME
                SettingsSection(title = "LINUX RUNTIME") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 15.dp)
                    ) {
                        Text(
                            text = "Base Environment",
                            color = c.textPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        val sizeText = if (baseRuntimeReady) {
                            "Ready · ${formatMb(baseRuntimeSizeBytes)}"
                        } else {
                            "Not installed"
                        }
                        Text(
                            text = sizeText,
                            color = c.textMuted,
                            fontSize = 13.sp
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(c.border)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressScaleAnimation(enabled = !isRepairRunning, pressedScale = 0.985f)
                            .clickable(enabled = !isRepairRunning, onClick = onSoftRepair)
                            .padding(horizontal = 18.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isRepairRunning) "Repairing Environment..." else "Soft-Repair Environment",
                            color = c.accent,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (isRepairRunning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = c.accent,
                                strokeWidth = 2.dp
                            )
                        } else {
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_chevron_right,
                                contentDescription = null,
                                size = 18.dp,
                                tint = c.textMuted
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(c.border)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleKeepAwake(!keepScreenAwake) }
                            .padding(horizontal = 18.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Keep Screen Awake",
                                color = c.textPrimary,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = if (keepScreenAwake) "On during builds and terminal use" else "Off",
                                color = c.textMuted,
                                fontSize = 12.5.sp
                            )
                        }
                        Text(
                            text = if (keepScreenAwake) "ON" else "OFF",
                            color = if (keepScreenAwake) c.accent else c.textMuted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(c.border)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onRequestBatteryExemption)
                            .padding(horizontal = 18.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Background Battery Mode",
                                color = c.textPrimary,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = if (isIgnoringBatteryOpt) "Unrestricted background allowed" else "Allow unrestricted background",
                                color = if (isIgnoringBatteryOpt) c.success else c.accent,
                                fontSize = 12.5.sp
                            )
                        }
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_battery,
                            contentDescription = null,
                            size = 20.dp,
                            tint = if (isIgnoringBatteryOpt) c.success else c.accent
                        )
                    }
                    if (hasCrashLog) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(c.border)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onCopyCrashLog)
                                .padding(horizontal = 18.dp, vertical = 15.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Copy Crash Log",
                                color = c.danger,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_copy,
                                contentDescription = "Copy crash log",
                                size = 18.dp,
                                tint = c.danger
                            )
                        }
                    }
                }

                // BACKUP & RESTORE (OFFLINE LOCAL)
                SettingsSection(title = "LOCAL BACKUP") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressScaleAnimation(pressedScale = 0.985f)
                            .clickable(onClick = onExportBackup)
                            .padding(horizontal = 18.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Export Local Backup (.json)", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text("Chats, rules & settings (secrets excluded)", color = c.textMuted, fontSize = 12.5.sp)
                        }
                        CodeGramSvgIcon(resId = R.drawable.ic_chevron_right, contentDescription = null, size = 18.dp, tint = c.textMuted)
                    }
                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressScaleAnimation(pressedScale = 0.985f)
                            .clickable(onClick = onImportBackup)
                            .padding(horizontal = 18.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Import Local Backup (.json)", color = c.accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text("Restore offline history safely", color = c.textMuted, fontSize = 12.5.sp)
                        }
                        CodeGramSvgIcon(resId = R.drawable.ic_chevron_right, contentDescription = null, size = 18.dp, tint = c.textMuted)
                    }
                }

                // SECURITY & ACCOUNT
                SettingsSection(title = "SECURITY & ACCOUNT") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenPermissions)
                            .padding(horizontal = 18.dp, vertical = 15.dp)
                    ) {
                        Text(
                            text = "Command Approval Policy",
                            color = c.textPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = approvalPolicy.label,
                            color = c.textMuted,
                            fontSize = 13.sp
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(c.border)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onSignOut)
                            .padding(horizontal = 18.dp, vertical = 15.dp)
                    ) {
                        Text(
                            text = "Sign Out",
                            color = c.danger,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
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
            fontSize = 12.5.sp,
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
