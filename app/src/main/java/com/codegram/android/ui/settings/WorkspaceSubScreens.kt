package com.codegram.android.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.AgyRuntimeCheckState
import com.codegram.android.R
import com.codegram.android.agents.AgentRegistry
import com.codegram.android.data.AccountSwitchGuard
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgentInstallProgress
import com.codegram.android.data.AgyAccountInfo
import com.codegram.android.data.AgyQuotaCacheByAccount
import com.codegram.android.data.AgyQuotaParser
import com.codegram.android.data.AgyQuotaSnapshot
import com.codegram.android.data.ApprovalPolicy
import com.codegram.android.data.ApprovalRule
import com.codegram.android.data.InstalledAgent
import com.codegram.android.data.QuotaHealth
import com.codegram.android.data.SavedAuthAccount
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.update.AgyCliUpdateState
import com.codegram.android.update.AgyCliVersionParser

@Composable
internal fun SubScreenHeader(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.canvasTop.copy(alpha = 0.85f))
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            CodeGramSvgIcon(resId = R.drawable.ic_back, contentDescription = "Back", size = 22.dp, tint = c.textPrimary)
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = title,
            color = c.textPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (trailing != null) {
            trailing()
        }
    }
    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
}

@Composable
fun AgentsManagerScreen(
    installedAgents: List<InstalledAgent>,
    activeAgentId: AgentId,
    installProgress: Map<AgentId, AgentInstallProgress>,
    agyAccount: AgyAccountInfo = AgyAccountInfo(),
    savedAccountCount: Int = 0,
    agyUpdateState: AgyCliUpdateState = AgyCliUpdateState.Idle,
    runtimeCheckState: AgyRuntimeCheckState = AgyRuntimeCheckState(),
    onRefreshStatus: () -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
    onVerifyRuntime: () -> Unit = {},
    onBack: () -> Unit,
    onInstall: (AgentId) -> Unit,
    onSetActive: (AgentId) -> Unit,
    onRemove: (AgentId) -> Unit,
    onSignInAgent: (AgentId) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val agyInstalled = installedAgents.firstOrNull { it.agentId == AgentId.AGY }
    val progress = installProgress[AgentId.AGY]
    val isInstalling = progress?.running == true || agyUpdateState is AgyCliUpdateState.Upgrading
    val isInstalled = agyInstalled != null
    var showRemoveConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onRefreshStatus()
    }

    val heroBrush = if (c.isDark) {
        Brush.verticalGradient(listOf(Color(0xFF0D1938), Color(0xFF091024), Color(0xFF070B16)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFEFF5FF), Color(0xFFFFFFFF)))
    }
    val heroBorder = if (c.isDark) Color(0xFF4C8BF5).copy(alpha = 0.28f) else Color(0xFF2563EB).copy(alpha = 0.22f)
    val topSheenColor = if (c.isDark) Color(0xFF60A5FA).copy(alpha = 0.28f) else Color(0xFF2563EB).copy(alpha = 0.14f)
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)

    val statusText = when {
        isInstalling -> "Installing..."
        isInstalled -> "Ready"
        else -> "Not Installed"
    }
    val statusColor = when {
        isInstalling -> c.accent
        isInstalled -> emerald
        else -> amber
    }

    val verifiedCliVersion = runtimeCheckState.items
        .firstOrNull { it.label == "CLI version" && it.passed }
        ?.detail
        ?.let { AgyCliVersionParser.parseInstalledVersion(it) ?: it.trim() }
        ?.takeIf { it.isNotBlank() && !it.contains("claude", ignoreCase = true) }

    val parsedInstalledVersion = agyInstalled?.version
        ?.takeIf { it.isNotBlank() && !it.contains("claude", ignoreCase = true) }
        ?.let { AgyCliVersionParser.parseInstalledVersion(it) ?: it.trim() }
        ?.takeIf { it.isNotBlank() && !it.contains("claude", ignoreCase = true) }

    val versionSubtitle = when {
        isInstalling -> progress?.statusLine?.takeIf { it.isNotBlank() }
            ?: (agyUpdateState as? AgyCliUpdateState.Upgrading)?.statusLine
            ?: "Installing Antigravity CLI..."
        !verifiedCliVersion.isNullOrBlank() -> verifiedCliVersion
        !parsedInstalledVersion.isNullOrBlank() -> parsedInstalledVersion
        isInstalled -> "Checking version..."
        else -> "Not installed in Linux runtime"
    }

    val updateSubtitle = when (agyUpdateState) {
        is AgyCliUpdateState.Checking -> "Checking for latest release..."
        is AgyCliUpdateState.UpToDate -> "Up to date · ${agyUpdateState.currentVersion}"
        is AgyCliUpdateState.UpdateAvailable -> "Update available: ${agyUpdateState.info.latestVersion} · Tap to install"
        is AgyCliUpdateState.Upgrading -> "Updating · ${agyUpdateState.percent}%"
        is AgyCliUpdateState.Completed -> "Updated to ${agyUpdateState.newVersion}"
        is AgyCliUpdateState.Error -> agyUpdateState.message
        AgyCliUpdateState.Idle -> if (isInstalled) "Check remote version & update via Installer" else "Install Antigravity CLI first"
    }

    val authSubtitle = when {
        agyAccount.isSignedIn && agyAccount.email.isNotBlank() && savedAccountCount > 1 ->
            "${agyAccount.email} · $savedAccountCount accounts"
        agyAccount.isSignedIn && agyAccount.email.isNotBlank() -> "${agyAccount.email} · Tap to manage"
        agyAccount.isSignedIn -> "Signed in · Tap to manage"
        savedAccountCount > 0 -> "$savedAccountCount saved · Tap to switch"
        else -> "Not signed in · Tap to authenticate"
    }

    val verifySubtitle = when {
        runtimeCheckState.isRunning -> "Checking binary, version, ACP bridge & auth..."
        runtimeCheckState.allPassed -> "All ${runtimeCheckState.items.size} checks passed"
        runtimeCheckState.hasResult -> {
            val passedCount = runtimeCheckState.items.count { it.passed }
            "$passedCount/${runtimeCheckState.items.size} checks passed · Tap to re-verify"
        }
        else -> "Verify agy binary, version, ACP bridge & auth"
    }

    AmbientGlowBackground {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            SubScreenHeader(title = "Agents Manager", onBack = onBack)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // Style 1: Sapphire Hero Card (Antigravity CLI only)
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, heroBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(heroBrush)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(Color.Transparent, topSheenColor, Color.Transparent)
                                    )
                                )
                        )
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(
                                            Brush.linearGradient(
                                                if (c.isDark) listOf(Color(0xFF1D4ED8).copy(alpha = 0.35f), Color(0xFF0D1D52))
                                                else listOf(Color(0xFFDBEAFE), Color(0xFFEFF6FF))
                                            )
                                        )
                                        .border(1.dp, heroBorder, RoundedCornerShape(14.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CodeGramSvgIcon(
                                        resId = R.drawable.ic_bot_agents,
                                        contentDescription = "Antigravity CLI",
                                        size = 24.dp,
                                        tint = if (c.isDark) Color(0xFF60A5FA) else Color(0xFF1D4ED8)
                                    )
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = "Antigravity CLI",
                                        color = c.textPrimary,
                                        fontSize = 16.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = versionSubtitle,
                                        color = c.textMuted,
                                        fontSize = 12.5.sp,
                                        fontFamily = if (isInstalled && !isInstalling) FontFamily.Monospace else FontFamily.Default,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = statusColor.copy(alpha = if (c.isDark) 0.14f else 0.12f),
                                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.38f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        if (isInstalling) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(11.dp),
                                                color = statusColor,
                                                strokeWidth = 1.6.dp
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(statusColor)
                                            )
                                        }
                                        Text(
                                            text = statusText,
                                            color = statusColor,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }

                            if (isInstalling) {
                                val pct = progress?.percent
                                    ?: (agyUpdateState as? AgyCliUpdateState.Upgrading)?.percent
                                    ?: 0
                                LinearProgressIndicator(
                                    progress = { (pct / 100f).coerceIn(0.06f, 1f) },
                                    color = c.accent,
                                    trackColor = c.accent.copy(alpha = 0.16f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                )
                            }

                            if (progress?.error != null) {
                                Text(
                                    text = progress.error,
                                    color = c.danger,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                            }

                            if (!isInstalled && !isInstalling) {
                                SapphirePillButton(
                                    text = "Install Antigravity CLI",
                                    onClick = { onInstall(AgentId.AGY) },
                                    enabled = true,
                                    height = 44.dp
                                )
                            }
                        }
                    }
                }

                // Unified MANAGEMENT Card
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "MANAGEMENT",
                        color = c.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.7.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            AgentManagerActionRow(
                                iconRes = R.drawable.ic_shield_lock,
                                iconTint = c.accent,
                                title = "Account & Authentication",
                                subtitle = authSubtitle,
                                trailingBusy = false,
                                enabled = isInstalled && !isInstalling,
                                onClick = {
                                    onSetActive(AgentId.AGY)
                                    onSignInAgent(AgentId.AGY)
                                }
                            )
                            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.7f)))
                            AgentManagerActionRow(
                                iconRes = R.drawable.ic_refresh,
                                iconTint = c.accent,
                                title = "Check for Updates",
                                subtitle = updateSubtitle,
                                trailingBusy = agyUpdateState is AgyCliUpdateState.Checking || isInstalling,
                                enabled = !isInstalling,
                                onClick = onCheckForUpdates
                            )
                            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.7f)))
                            AgentManagerActionRow(
                                iconRes = R.drawable.ic_check_circle,
                                iconTint = when {
                                    runtimeCheckState.allPassed -> emerald
                                    runtimeCheckState.hasResult -> c.danger
                                    else -> c.accent
                                },
                                title = "Verify Runtime",
                                subtitle = verifySubtitle,
                                trailingBusy = runtimeCheckState.isRunning,
                                enabled = !runtimeCheckState.isRunning && !isInstalling,
                                onClick = onVerifyRuntime
                            )

                            AnimatedVisibility(visible = runtimeCheckState.hasResult) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(if (c.isDark) Color(0xFF0A0F1D) else Color(0xFFF8FAFC))
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    runtimeCheckState.items.forEach { item ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.Top,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CodeGramSvgIcon(
                                                resId = if (item.passed) R.drawable.ic_check_circle else R.drawable.ic_warning,
                                                contentDescription = if (item.passed) "Passed" else "Failed",
                                                size = 15.dp,
                                                tint = if (item.passed) emerald else c.danger,
                                                modifier = Modifier.padding(top = 1.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = item.label,
                                                    color = c.textPrimary,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Text(
                                                    text = item.detail,
                                                    color = c.textMuted,
                                                    fontSize = 11.5.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    if (!runtimeCheckState.errorMessage.isNullOrBlank()) {
                                        Text(
                                            text = runtimeCheckState.errorMessage,
                                            color = c.danger,
                                            fontSize = 11.5.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Separate DANGER ZONE Card
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "DANGER ZONE",
                        color = c.danger.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.7.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.danger.copy(alpha = 0.28f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AgentManagerActionRow(
                            iconRes = R.drawable.ic_trash,
                            iconTint = c.danger,
                            title = "Remove Antigravity CLI",
                            subtitle = if (isInstalled) {
                                "Uninstalls agy binary and clears local credentials"
                            } else {
                                "Antigravity CLI is not currently installed"
                            },
                            titleColor = c.danger,
                            trailingBusy = false,
                            enabled = isInstalled && !isInstalling,
                            onClick = { showRemoveConfirm = true }
                        )
                    }
                }
            }
        }
    }

    if (showRemoveConfirm) {
        AlertDialog(
            onDismissRequest = { showRemoveConfirm = false },
            containerColor = c.card,
            title = {
                Text(
                    text = "Remove Antigravity CLI?",
                    color = c.textPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = "This will uninstall the agy binary from your Linux runtime and clear local credentials. You can reinstall anytime.",
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRemoveConfirm = false
                        onRemove(AgentId.AGY)
                    }
                ) {
                    Text("Remove", color = c.danger, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveConfirm = false }) {
                    Text("Cancel", color = c.textMuted)
                }
            }
        )
    }
}

@Composable
fun AgentAccountAuthScreen(
    agyAccount: AgyAccountInfo,
    vaultHasCredentials: Boolean,
    savedAccounts: List<SavedAuthAccount> = emptyList(),
    activeAccountId: String? = null,
    savedQuotasByAccount: Map<String, AgyQuotaSnapshot> = emptyMap(),
    vaultStorageBytes: Long = 0L,
    safeTempCacheBytes: Long = 0L,
    isPtySessionRunning: Boolean = false,
    isTurnRunning: Boolean = false,
    onRefreshStatus: () -> Unit,
    onStartOAuth: () -> Unit,
    onSwitchAccount: (String) -> Unit = {},
    onReauthAccount: (String) -> Unit = {},
    onRemoveAccount: (String) -> Unit = {},
    onClearSafeCache: () -> Unit = {},
    onSignOut: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var pendingSwitchAccount by remember { mutableStateOf<SavedAuthAccount?>(null) }
    var showAddTurnConfirm by remember { mutableStateOf(false) }
    var pendingRemoveAccount by remember { mutableStateOf<SavedAuthAccount?>(null) }
    var showSignOutConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onRefreshStatus()
    }

    val heroBrush = if (c.isDark) {
        Brush.verticalGradient(listOf(Color(0xFF0A1638), Color(0xFF060B1D), Color(0xFF000000)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFEFF5FF), Color(0xFFFFFFFF)))
    }
    val heroBorder = if (c.isDark) Color(0xFF4C8BF5).copy(alpha = 0.32f) else Color(0xFF2563EB).copy(alpha = 0.24f)
    val topSheenColor = if (c.isDark) Color(0xFF60A5FA).copy(alpha = 0.30f) else Color(0xFF2563EB).copy(alpha = 0.16f)
    val cardSurface = if (c.isDark) Color(0xFF070C1C) else Color(0xFFFFFFFF)
    val activeRowTint = if (c.isDark) Color(0xFF0A1638) else Color(0xFFEFF5FF)
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)

    val activeAccount = remember(savedAccounts, activeAccountId) {
        activeAccountId?.let { id -> savedAccounts.firstOrNull { it.accountId == id } }
    }
    val isNeedsReauth = activeAccount?.needsReauth == true
    val isSignedIn = (activeAccount != null && !isNeedsReauth) || (activeAccount == null && agyAccount.isSignedIn)
    val statusColor = when {
        isNeedsReauth -> c.danger
        isSignedIn -> emerald
        else -> amber
    }
    val statusText = when {
        isNeedsReauth -> "Expired"
        isSignedIn -> "Signed In"
        else -> "Signed Out"
    }
    val heroTitle = activeAccount?.displayTitle ?: agyAccount.displayTitle
    val heroSubtitle = when {
        isNeedsReauth -> "Token expired or revoked · Re-auth via Add Account"
        activeAccount != null -> "Antigravity CLI · ${activeAccount.displaySubtitle}"
        agyAccount.authMethod.isNotBlank() -> "Antigravity CLI · ${agyAccount.authMethod}"
        savedAccounts.isNotEmpty() -> "Select a saved account below or add a new one"
        else -> "Antigravity CLI (agy)"
    }
    val credentialStateText = when {
        isPtySessionRunning -> "OAuth session active"
        isNeedsReauth -> "Google revoked or expired token"
        vaultHasCredentials && isSignedIn -> "Encrypted in Auth Vault"
        vaultHasCredentials -> "Credentials detected in Auth Vault"
        savedAccounts.isNotEmpty() -> "${savedAccounts.size} encrypted in Auth Vault"
        else -> "No stored credentials"
    }

    val requestAddAccount = {
        if (AccountSwitchGuard.shouldWarnBeforeSwitch(isTurnRunning)) {
            showAddTurnConfirm = true
        } else {
            onStartOAuth()
        }
    }

    val requestSwitchAccount: (SavedAuthAccount) -> Unit = { account ->
        if (account.accountId != activeAccountId) {
            if (AccountSwitchGuard.shouldWarnBeforeSwitch(isTurnRunning)) {
                pendingSwitchAccount = account
            } else {
                onSwitchAccount(account.accountId)
            }
        }
    }

    AmbientGlowBackground {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            SubScreenHeader(
                title = "Account & Authentication",
                onBack = onBack,
                trailing = {
                    IconButton(
                        onClick = requestAddAccount,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (c.isDark) Color(0xFF0A1638) else Color(0xFFEFF5FF)
                                )
                                .border(1.dp, heroBorder, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_person_add,
                                contentDescription = "Add Account",
                                size = 20.dp,
                                tint = if (c.isDark) Color(0xFF60A5FA) else Color(0xFF1D4ED8)
                            )
                        }
                    }
                }
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // Active Account Hero Card
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, heroBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(heroBrush)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(Color.Transparent, topSheenColor, Color.Transparent)
                                    )
                                )
                        )
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(
                                            Brush.linearGradient(
                                                if (c.isDark) listOf(Color(0xFF1D4ED8).copy(alpha = 0.35f), Color(0xFF0A1638))
                                                else listOf(Color(0xFFDBEAFE), Color(0xFFEFF6FF))
                                            )
                                        )
                                        .border(1.dp, heroBorder, RoundedCornerShape(14.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (activeAccount != null && activeAccount.email.isNotBlank()) {
                                        Text(
                                            text = activeAccount.avatarInitial,
                                            color = if (c.isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8),
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    } else {
                                        CodeGramSvgIcon(
                                            resId = R.drawable.ic_shield_lock,
                                            contentDescription = "Account",
                                            size = 24.dp,
                                            tint = if (c.isDark) Color(0xFF60A5FA) else Color(0xFF1D4ED8)
                                        )
                                    }
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = heroTitle,
                                        color = c.textPrimary,
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = heroSubtitle,
                                        color = c.textMuted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = statusColor.copy(alpha = if (c.isDark) 0.14f else 0.12f),
                                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.38f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(6.dp)
                                                .clip(CircleShape)
                                                .background(statusColor)
                                        )
                                        Text(
                                            text = statusText,
                                            color = statusColor,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }

                            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.55f)))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (vaultHasCredentials && isSignedIn) {
                                    CodeGramSvgIcon(
                                        resId = R.drawable.ic_check_circle,
                                        contentDescription = null,
                                        size = 16.dp,
                                        tint = Color.Unspecified
                                    )
                                } else {
                                    CodeGramSvgIcon(
                                        resId = R.drawable.ic_warning,
                                        contentDescription = null,
                                        size = 15.dp,
                                        tint = if (isNeedsReauth) c.danger else c.textMuted
                                    )
                                }
                                Text(
                                    text = credentialStateText,
                                    color = c.textMuted,
                                    fontSize = 12.5.sp,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isSignedIn || activeAccount != null) {
                                    IconButton(
                                        onClick = { showSignOutConfirm = true },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .background(c.danger.copy(alpha = if (c.isDark) 0.14f else 0.10f))
                                                .border(1.dp, c.danger.copy(alpha = 0.34f), CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            CodeGramSvgIcon(
                                                resId = R.drawable.ic_logout,
                                                contentDescription = "Sign Out",
                                                size = 18.dp,
                                                tint = c.danger
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // SAVED ACCOUNTS Card List
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "SAVED ACCOUNTS",
                            color = c.textMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.7.sp
                        )
                        Text(
                            text = "${savedAccounts.size}",
                            color = c.textMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = cardSurface,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (savedAccounts.isEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "No saved accounts",
                                        color = c.textPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "Add a Google account to store it in its own encrypted slot.",
                                        color = c.textMuted,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp
                                    )
                                }
                                IconButton(
                                    onClick = requestAddAccount,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f))
                                            .border(1.dp, c.accent.copy(alpha = 0.42f), CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CodeGramSvgIcon(
                                            resId = R.drawable.ic_person_add,
                                            contentDescription = "Add Account",
                                            size = 20.dp,
                                            tint = c.accent
                                        )
                                    }
                                }
                            }
                        } else {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                savedAccounts.forEachIndexed { index, account ->
                                    val isActive = account.accountId == activeAccountId
                                    SavedAccountVaultRow(
                                        account = account,
                                        isActive = isActive,
                                        quotaSnapshot = savedQuotasByAccount[account.accountId],
                                        activeRowTint = activeRowTint,
                                        onTapSwitch = { requestSwitchAccount(account) },
                                        onTapReauth = { onReauthAccount(account.accountId) },
                                        onTapDelete = { pendingRemoveAccount = account }
                                    )
                                    if (index < savedAccounts.lastIndex) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(1.dp)
                                                .background(c.border.copy(alpha = 0.65f))
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // VAULT & STORAGE diagnostics (zero token/email exposure)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "VAULT & STORAGE",
                        color = c.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.7.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = cardSurface,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = "${savedAccounts.size} encrypted slot(s) \u00B7 ${AgyQuotaParser.formatStorageSize(vaultStorageBytes)}",
                                    color = c.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = if (safeTempCacheBytes > 0L) {
                                        "Temp cache: ${AgyQuotaParser.formatStorageSize(safeTempCacheBytes)} reclaimable"
                                    } else {
                                        "Temp cache: clean"
                                    },
                                    color = c.textMuted,
                                    fontSize = 11.5.sp
                                )
                            }
                            IconButton(
                                onClick = onClearSafeCache,
                                enabled = safeTempCacheBytes > 0L,
                                modifier = Modifier.size(48.dp)
                            ) {
                                CodeGramSvgIcon(
                                    resId = R.drawable.ic_clear_eraser,
                                    contentDescription = "Clear temporary cache",
                                    size = 20.dp,
                                    tint = if (safeTempCacheBytes > 0L) c.accent else c.textMuted.copy(alpha = 0.40f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    pendingSwitchAccount?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingSwitchAccount = null },
            containerColor = c.card,
            title = {
                Text(
                    text = "Turn in progress",
                    color = c.textPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = "A Chat or Task turn is currently running. Switching to ${target.displayTitle} updates active credentials immediately; the current turn finishes while subsequent turns use the selected account.",
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = target.accountId
                        pendingSwitchAccount = null
                        onSwitchAccount(id)
                    }
                ) {
                    Text("Switch", color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingSwitchAccount = null }) {
                    Text("Cancel", color = c.textMuted)
                }
            }
        )
    }

    if (showAddTurnConfirm) {
        AlertDialog(
            onDismissRequest = { showAddTurnConfirm = false },
            containerColor = c.card,
            title = {
                Text(
                    text = "Turn in progress",
                    color = c.textPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = "A Chat or Task turn is currently running. Starting Add Account launches a new Google OAuth flow while keeping your current account backed up in its encrypted slot.",
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAddTurnConfirm = false
                        onStartOAuth()
                    }
                ) {
                    Text("Continue", color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddTurnConfirm = false }) {
                    Text("Cancel", color = c.textMuted)
                }
            }
        )
    }

    pendingRemoveAccount?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingRemoveAccount = null },
            containerColor = c.card,
            title = {
                Text(
                    text = "Remove account?",
                    color = c.textPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = "Remove ${target.displayTitle} from the encrypted Auth Vault? Other saved accounts will remain intact.",
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = target.accountId
                        pendingRemoveAccount = null
                        onRemoveAccount(id)
                    }
                ) {
                    Text("Remove", color = c.danger, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoveAccount = null }) {
                    Text("Cancel", color = c.textMuted)
                }
            }
        )
    }

    if (showSignOutConfirm) {
        AlertDialog(
            onDismissRequest = { showSignOutConfirm = false },
            containerColor = c.card,
            title = {
                Text(
                    text = "Sign Out?",
                    color = c.textPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = if (savedAccounts.size > 1) {
                        "This signs out only the active account from Antigravity CLI. Your other saved accounts will remain safely stored."
                    } else {
                        "This will sign out of Antigravity CLI and remove the active account from the Auth Vault. You can sign in again anytime."
                    },
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showSignOutConfirm = false
                        onSignOut()
                    }
                ) {
                    Text("Sign Out", color = c.danger, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSignOutConfirm = false }) {
                    Text("Cancel", color = c.textMuted)
                }
            }
        )
    }
}

@Composable
private fun SavedAccountVaultRow(
    account: SavedAuthAccount,
    isActive: Boolean,
    quotaSnapshot: AgyQuotaSnapshot? = null,
    activeRowTint: Color,
    onTapSwitch: () -> Unit,
    onTapReauth: () -> Unit = {},
    onTapDelete: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val rowBg = if (isActive) activeRowTint.copy(alpha = if (c.isDark) 0.72f else 0.90f) else Color.Transparent
    val avatarBg = when {
        isActive && !account.needsReauth -> emerald.copy(alpha = if (c.isDark) 0.18f else 0.14f)
        account.needsReauth -> c.danger.copy(alpha = if (c.isDark) 0.16f else 0.12f)
        else -> c.chip
    }
    val avatarTint = when {
        isActive && !account.needsReauth -> emerald
        account.needsReauth -> c.danger
        else -> c.textPrimary
    }
    val metaText = when {
        account.needsReauth -> "Slot #${account.slotNumber} · Re-auth needed"
        isActive -> "Slot #${account.slotNumber} · Active · ${account.displaySubtitle}"
        else -> "Slot #${account.slotNumber} · ${account.displaySubtitle}"
    }
    val quotaChipText = remember(quotaSnapshot) {
        quotaSnapshot?.takeIf { it.hasQuotaData }?.let { AgyQuotaCacheByAccount.formatCompactChipLabel(it) }.orEmpty()
    }
    val quotaHealthColor = remember(quotaSnapshot) {
        val lowestPct = listOfNotNull(quotaSnapshot?.weekly?.remainingPercent, quotaSnapshot?.fiveHour?.remainingPercent).minOrNull()
        when (lowestPct?.let { QuotaHealth.fromRemainingPercent(it) }) {
            QuotaHealth.HEALTHY -> if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
            QuotaHealth.MODERATE -> if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
            QuotaHealth.LOW -> c.danger
            null -> c.textMuted
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .pressScaleAnimation(enabled = !isActive, pressedScale = 0.99f)
            .clickable(enabled = !isActive, onClick = onTapSwitch)
            .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(avatarBg)
                .border(
                    1.dp,
                    when {
                        isActive && !account.needsReauth -> emerald.copy(alpha = 0.45f)
                        account.needsReauth -> c.danger.copy(alpha = 0.40f)
                        else -> c.border
                    },
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = account.avatarInitial,
                color = avatarTint,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = account.displayTitle,
                color = c.textPrimary,
                fontSize = 14.sp,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = metaText,
                color = if (account.needsReauth) c.danger else c.textMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (quotaChipText.isNotBlank() && !account.needsReauth) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = quotaHealthColor.copy(alpha = if (c.isDark) 0.14f else 0.10f),
                    border = BorderStroke(1.dp, quotaHealthColor.copy(alpha = 0.36f))
                ) {
                    Text(
                        text = quotaChipText,
                        color = quotaHealthColor,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
        }
        if (account.needsReauth) {
            IconButton(
                onClick = onTapReauth,
                modifier = Modifier.size(48.dp)
            ) {
                CodeGramSvgIcon(
                    resId = R.drawable.ic_refresh,
                    contentDescription = "Re-authenticate ${account.displayTitle}",
                    size = 20.dp,
                    tint = c.danger
                )
            }
        } else if (isActive) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .semantics { contentDescription = "Active account" },
                contentAlignment = Alignment.Center
            ) {
                CodeGramSvgIcon(
                    resId = R.drawable.ic_check_circle,
                    contentDescription = "Active account",
                    size = 22.dp,
                    tint = Color.Unspecified
                )
            }
        } else {
            IconButton(
                onClick = onTapSwitch,
                modifier = Modifier.size(48.dp)
            ) {
                CodeGramSvgIcon(
                    resId = R.drawable.ic_swap_horiz,
                    contentDescription = "Switch to ${account.displayTitle}",
                    size = 21.dp,
                    tint = c.accent
                )
            }
        }
        IconButton(
            onClick = onTapDelete,
            modifier = Modifier.size(48.dp)
        ) {
            CodeGramSvgIcon(
                resId = R.drawable.ic_delete,
                contentDescription = "Remove ${account.displayTitle}",
                size = 20.dp,
                tint = c.danger.copy(alpha = 0.88f)
            )
        }
    }
}

@Composable
private fun AgentManagerActionRow(
    @DrawableRes iconRes: Int,
    iconTint: Color,
    title: String,
    subtitle: String,
    titleColor: Color? = null,
    trailingBusy: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val effectiveAlpha = if (enabled) 1f else 0.45f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScaleAnimation(enabled = enabled, pressedScale = 0.985f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .background(iconTint.copy(alpha = (if (c.isDark) 0.14f else 0.11f) * effectiveAlpha), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            CodeGramSvgIcon(iconRes, null, size = 18.dp, tint = iconTint.copy(alpha = effectiveAlpha))
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = (titleColor ?: c.textPrimary).copy(alpha = effectiveAlpha),
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = c.textMuted.copy(alpha = effectiveAlpha),
                fontSize = 12.5.sp,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (trailingBusy) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = iconTint, strokeWidth = 2.dp)
        } else {
            CodeGramSvgIcon(R.drawable.ic_chevron_right, null, size = 17.dp, tint = c.textMuted.copy(alpha = effectiveAlpha))
        }
    }
}

@Composable
fun PermissionsScreen(
    policy: ApprovalPolicy,
    rules: List<ApprovalRule>,
    hasAllFilesAccess: Boolean = false,
    onRequestAllFilesAccess: () -> Unit = {},
    onBack: () -> Unit,
    onSelectPolicy: (ApprovalPolicy) -> Unit,
    onDeleteRule: (Long) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    AmbientGlowBackground {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            SubScreenHeader(title = "Permissions", onBack = onBack)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "New conversations start with this preset.",
                    color = c.textMuted,
                    fontSize = 13.sp
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        ApprovalPolicy.entries.forEachIndexed { idx, opt ->
                            val selected = opt == policy
                            val iconRes = when (opt) {
                                ApprovalPolicy.ASK -> R.drawable.ic_lock
                                ApprovalPolicy.AUTO_EDIT -> R.drawable.ic_permission_shield
                                ApprovalPolicy.AUTO -> R.drawable.ic_permission_shield_turbo
                            }
                            val tintColor = when {
                                !selected -> c.textMuted
                                opt == ApprovalPolicy.AUTO -> androidx.compose.ui.graphics.Color(0xFFF59E0B)
                                opt == ApprovalPolicy.ASK -> androidx.compose.ui.graphics.Color(0xFF94A3B8)
                                else -> c.accent
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectPolicy(opt) }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CodeGramSvgIcon(
                                    resId = iconRes,
                                    contentDescription = null,
                                    size = 19.dp,
                                    tint = tintColor
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(opt.label, color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Text(opt.description, color = c.textMuted, fontSize = 12.5.sp)
                                }
                                if (selected) {
                                    CodeGramSvgIcon(
                                        resId = R.drawable.ic_check,
                                        contentDescription = "Selected",
                                        size = 18.dp,
                                        tint = c.accent
                                    )
                                }
                            }
                            if (idx < ApprovalPolicy.entries.lastIndex) {
                                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border))
                            }
                        }
                    }
                }

                Text("STORAGE ACCESS", color = c.textMuted, fontSize = 12.sp, letterSpacing = 0.7.sp)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, if (hasAllFilesAccess) c.success.copy(alpha = 0.45f) else androidx.compose.ui.graphics.Color(0xFFF59E0B).copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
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
                            Column(modifier = Modifier.weight(1f)) {
                                Text("All Files Access", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text("MANAGE_EXTERNAL_STORAGE for /sdcard/CodeGramProjects", color = c.textMuted, fontSize = 12.sp)
                            }
                            Text(
                                text = if (hasAllFilesAccess) "Granted" else "Required",
                                color = if (hasAllFilesAccess) c.success else androidx.compose.ui.graphics.Color(0xFFF59E0B),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (!hasAllFilesAccess) {
                            SapphirePillButton(
                                text = "Grant All Files Access",
                                onClick = onRequestAllFilesAccess,
                                height = 42.dp
                            )
                        }
                    }
                }

                Text("SAVED SESSION RULES", color = c.textMuted, fontSize = 12.sp, letterSpacing = 0.7.sp)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (rules.isEmpty()) {
                        Text(
                            text = "No saved command approval rules yet.",
                            color = c.textMuted,
                            fontSize = 13.5.sp,
                            modifier = Modifier.padding(16.dp)
                        )
                    } else {
                        Column {
                            rules.forEachIndexed { idx, rule ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = rule.pattern,
                                        color = c.textPrimary,
                                        fontSize = 13.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = { onDeleteRule(rule.id) }) {
                                        CodeGramSvgIcon(resId = R.drawable.ic_trash, contentDescription = "Remove rule", size = 18.dp, tint = c.danger)
                                    }
                                }
                                if (idx < rules.lastIndex) {
                                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GitHubBuilderScreen(
    repoSlug: String,
    onBack: () -> Unit,
    onSaveRepo: (String) -> Unit,
    onOpenTerminal: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var slug by remember(repoSlug) { mutableStateOf(repoSlug) }
    AmbientGlowBackground {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            SubScreenHeader(title = "GitHub Cloud Builder", onBack = onBack)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Trigger Actions builds from your device", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Configure your repository (owner/repo) and run real git/gh commands inside the Linux PTY terminal.",
                            color = c.textMuted,
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .background(c.diffBg, RoundedCornerShape(10.dp))
                                .border(1.dp, c.border, RoundedCornerShape(10.dp))
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (slug.isEmpty()) {
                                Text("firstcompile-ai/CodeGram", color = c.textMuted, fontSize = 14.sp)
                            }
                            BasicTextField(
                                value = slug,
                                onValueChange = { slug = it },
                                singleLine = true,
                                textStyle = TextStyle(color = c.textPrimary, fontFamily = FontFamily.Monospace, fontSize = 14.sp),
                                cursorBrush = SolidColor(c.accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        SapphirePillButton(text = "Save Repository", onClick = { onSaveRepo(slug) }, height = 46.dp)
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = c.userBubble,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .clickable(onClick = onOpenTerminal)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("Open Linux Terminal", color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun McpPluginsScreen(
    onBack: () -> Unit,
    onOpenTerminal: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    AmbientGlowBackground {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            SubScreenHeader(title = "MCP & Plugins", onBack = onBack)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Scoped Auth Vault Mounts", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        val paths = listOf("/root/.config", "/root/.local/state", "/root/.antigravity", "/root/.agy", "/root/.gemini")
                        paths.forEach { path ->
                            Text(
                                text = path,
                                color = c.accent,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Text(
                            "MCP server configs stored inside these scoped paths persist across updates without bind-mounting /root/.local/share wholesale.",
                            color = c.textMuted,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                        SapphirePillButton(text = "Edit Config in Terminal", onClick = onOpenTerminal, height = 46.dp)
                    }
                }
            }
        }
    }
}
