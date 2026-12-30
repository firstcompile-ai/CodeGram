package com.codegram.android.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.AccountSwitchGuard
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgyAccountInfo
import com.codegram.android.data.AgyQuotaBucket
import com.codegram.android.data.AgyQuotaCacheByAccount
import com.codegram.android.data.AgyQuotaParser
import com.codegram.android.data.AgyQuotaSnapshot
import com.codegram.android.data.AgyQuotaSource
import com.codegram.android.data.LogoStyle
import com.codegram.android.data.PluginToolItem
import com.codegram.android.data.QuotaHealth
import com.codegram.android.data.RealUsageMetrics
import com.codegram.android.data.SavedAuthAccount
import com.codegram.android.data.SmartErrorKind
import com.codegram.android.data.SmartErrorState
import com.codegram.android.data.ThemeMode
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.LocalCodeGramReduceMotion
import com.codegram.android.ui.theme.SapphireSkeletonList
import com.codegram.android.ui.theme.sapphireCardShimmer

private val EmeraldRing = Color(0xFF10B981)
private val AmberWarn = Color(0xFFF59E0B)
private val RedLow = Color(0xFFEF4444)

private fun QuotaHealth.toColor(): Color = when (this) {
    QuotaHealth.HEALTHY -> EmeraldRing
    QuotaHealth.MODERATE -> AmberWarn
    QuotaHealth.LOW -> RedLow
}

/**
 * Minimal, 100% real-time Antigravity CLI (`agy`) Quota & Usage screen
 * using the Hero Ring + Daily 5-Hour Bar layout.
 */
@Composable
fun UsageScreen(
    metrics: RealUsageMetrics,
    agyQuota: AgyQuotaSnapshot?,
    agyAccount: AgyAccountInfo = AgyAccountInfo(),
    savedAccounts: List<SavedAuthAccount> = emptyList(),
    activeAccountId: String? = null,
    savedQuotasByAccount: Map<String, AgyQuotaSnapshot> = emptyMap(),
    isTurnRunning: Boolean = false,
    activeModelLabel: String,
    isLoading: Boolean,
    onRefresh: () -> Unit,
    onLogout: () -> Unit = {},
    onSignIn: () -> Unit = {},
    onOpenAccounts: () -> Unit = {},
    onSwitchAccount: (String) -> Unit = {},
    onAddAccount: () -> Unit = {},
    onReauthAccount: (String) -> Unit = {},
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var showLogoutConfirm by remember { mutableStateOf(false) }
    var showQuickSwitcher by remember { mutableStateOf(false) }
    var pendingSwitchAccount by remember { mutableStateOf<SavedAuthAccount?>(null) }
    val agyStats = metrics.providers.firstOrNull { it.agentId == AgentId.AGY }
    val contextPercent = agyStats?.contextPercent ?: metrics.contextPercent
    val todayTurns = agyStats?.todayTurns ?: metrics.todayTurns
    val inputTokens = agyStats?.inputTokens ?: 0L
    val outputTokens = agyStats?.outputTokens ?: 0L

    val hasQuotaData = agyQuota?.hasQuotaData == true
    val source = agyQuota?.source
    val (statusLabel, statusColor) = when {
        isLoading && !hasQuotaData -> "Syncing" to c.accent
        source == AgyQuotaSource.LIVE -> "Live CLI" to EmeraldRing
        source == AgyQuotaSource.CACHED -> "Cached" to AmberWarn
        source == AgyQuotaSource.SIGNED_OUT -> "Signed out" to RedLow
        source == AgyQuotaSource.OFFLINE -> "Offline" to AmberWarn
        source == AgyQuotaSource.ERROR -> "Unavailable" to RedLow
        else -> "Syncing" to c.accent
    }

    AmbientGlowBackground {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // 1. Top Bar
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
                Column(modifier = Modifier.weight(1f)) {
                    Text("Usage", color = c.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(activeModelLabel.ifBlank { "Antigravity" }, color = c.textMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = statusColor.copy(alpha = if (c.isDark) 0.16f else 0.12f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(statusColor))
                        Text(statusLabel, color = statusColor, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
                Spacer(modifier = Modifier.width(2.dp))
                IconButton(onClick = onRefresh, enabled = !isLoading) {
                    if (isLoading) {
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
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when {
                    isLoading && !hasQuotaData -> {
                        SapphireSkeletonList(count = 2)
                    }
                    hasQuotaData -> {
                        val q = agyQuota!!
                        q.weekly?.let { weekly ->
                            HeroWeeklyQuotaCard(bucket = weekly, groupSubtitle = q.groupDescription.ifBlank { q.groupName })
                        }
                        q.fiveHour?.let { fiveHour ->
                            DailyFiveHourQuotaCard(bucket = fiveHour)
                        }
                        val updatedLabel = AgyQuotaParser.formatLastUpdated(q.fetchedAtMs)
                        if (updatedLabel.isNotBlank() || q.source == AgyQuotaSource.CACHED) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (q.source == AgyQuotaSource.CACHED) "Showing last verified snapshot" else "Antigravity CLI live quota",
                                    color = c.textMuted,
                                    fontSize = 11.5.sp
                                )
                                if (updatedLabel.isNotBlank()) {
                                    Text(updatedLabel, color = c.textMuted, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    }
                    else -> {
                        HonestQuotaUnavailableCard(
                            source = agyQuota?.source ?: AgyQuotaSource.ERROR,
                            message = agyQuota?.errorMessage.orEmpty().ifBlank { "Unable to fetch live quota from Antigravity CLI." },
                            onRetry = onRefresh
                        )
                    }
                }

                CompactTelemetryRow(contextPercent = contextPercent, todayTurns = todayTurns, inputTokens = inputTokens, outputTokens = outputTokens)
                RuntimeStorageRow(runtimeSizeBytes = metrics.runtimeSizeBytes)
                AgyAccountCard(
                    account = agyAccount,
                    onOpenAccountsClick = onOpenAccounts,
                    onQuickSwitchClick = {
                        if (savedAccounts.isNotEmpty()) {
                            showQuickSwitcher = true
                        } else {
                            onOpenAccounts()
                        }
                    },
                    onLogoutClick = { showLogoutConfirm = true },
                    onSignInClick = onSignIn
                )
            }
        }
    }

    if (showLogoutConfirm) {
        AlertDialog(
            onDismissRequest = { showLogoutConfirm = false },
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = {
                Text("Switch account?", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "This signs out of your current Antigravity CLI account so you can log in with a different one. All local projects and chats are safely preserved.",
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutConfirm = false
                        onLogout()
                    }
                ) {
                    Text("Log out", color = RedLow, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutConfirm = false }) {
                    Text("Cancel", color = c.textMuted)
                }
            }
        )
    }

    if (showQuickSwitcher) {
        QuickAccountSwitcherSheet(
            savedAccounts = savedAccounts,
            activeAccountId = activeAccountId,
            savedQuotasByAccount = savedQuotasByAccount,
            onDismiss = { showQuickSwitcher = false },
            onSelectSwitch = { account ->
                showQuickSwitcher = false
                if (account.accountId != activeAccountId) {
                    if (AccountSwitchGuard.shouldWarnBeforeSwitch(isTurnRunning)) {
                        pendingSwitchAccount = account
                    } else {
                        onSwitchAccount(account.accountId)
                    }
                }
            },
            onReauth = { id ->
                showQuickSwitcher = false
                onReauthAccount(id)
            },
            onAddAccount = {
                showQuickSwitcher = false
                onAddAccount()
            },
            onManageAll = {
                showQuickSwitcher = false
                onOpenAccounts()
            }
        )
    }

    pendingSwitchAccount?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingSwitchAccount = null },
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = {
                Text("Turn in progress", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "A Chat or Task turn is currently running. Switching to ${target.displayTitle} updates active credentials immediately; the current turn finishes while subsequent turns use the selected account.",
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickAccountSwitcherSheet(
    savedAccounts: List<SavedAuthAccount>,
    activeAccountId: String?,
    savedQuotasByAccount: Map<String, AgyQuotaSnapshot>,
    onDismiss: () -> Unit,
    onSelectSwitch: (SavedAuthAccount) -> Unit,
    onReauth: (String) -> Unit,
    onAddAccount: () -> Unit,
    onManageAll: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetBg = if (c.isDark) Color(0xFF060C1E) else Color(0xFFFFFFFF)
    val borderCol = if (c.isDark) Color(0xFF4C8BF5).copy(alpha = 0.28f) else Color(0xFFD6E1F2)
    val emerald = if (c.isDark) EmeraldRing else Color(0xFF059669)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetBg,
        contentColor = c.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Switch Account",
                    color = c.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onAddAccount, modifier = Modifier.size(48.dp)) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_person_add,
                        contentDescription = "Add Account",
                        size = 20.dp,
                        tint = c.accent
                    )
                }
                IconButton(onClick = onManageAll, modifier = Modifier.size(48.dp)) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_settings,
                        contentDescription = "Manage accounts",
                        size = 20.dp,
                        tint = c.textMuted
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (c.isDark) Color(0xFF0A1638).copy(alpha = 0.45f) else Color(0xFFF6F9FE),
                border = BorderStroke(1.dp, borderCol),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    savedAccounts.forEachIndexed { idx, acct ->
                        val isActive = acct.accountId == activeAccountId
                        val quotaSnap = savedQuotasByAccount[acct.accountId]
                        val quotaText = quotaSnap?.takeIf { it.hasQuotaData }
                            ?.let { AgyQuotaCacheByAccount.formatCompactChipLabel(it) }
                            .orEmpty()
                        val lowestPct = listOfNotNull(
                            quotaSnap?.weekly?.remainingPercent,
                            quotaSnap?.fiveHour?.remainingPercent
                        ).minOrNull()
                        val quotaColor = when (lowestPct?.let { QuotaHealth.fromRemainingPercent(it) }) {
                            QuotaHealth.HEALTHY -> emerald
                            QuotaHealth.MODERATE -> AmberWarn
                            QuotaHealth.LOW -> RedLow
                            null -> c.textMuted
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (isActive) {
                                        if (c.isDark) Color(0xFF0A1638) else Color(0xFFEAF2FF)
                                    } else {
                                        Color.Transparent
                                    }
                                )
                                .clickable(enabled = !isActive) { onSelectSwitch(acct) }
                                .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isActive && !acct.needsReauth) {
                                            Brush.linearGradient(listOf(Color(0xFF1D4ED8), Color(0xFF0A1638)))
                                        } else {
                                            Brush.linearGradient(listOf(c.chip, c.chip))
                                        }
                                    )
                                    .border(
                                        1.dp,
                                        if (acct.needsReauth) RedLow.copy(alpha = 0.45f)
                                        else if (isActive) Color(0xFF60A5FA).copy(alpha = 0.50f)
                                        else c.border,
                                        CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = acct.avatarInitial,
                                    color = if (isActive && !acct.needsReauth) Color.White else if (acct.needsReauth) RedLow else c.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = acct.displayTitle,
                                    color = c.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                when {
                                    acct.needsReauth -> {
                                        Text(
                                            text = "Re-auth required",
                                            color = RedLow,
                                            fontSize = 11.sp
                                        )
                                    }
                                    quotaText.isNotBlank() -> {
                                        Text(
                                            text = quotaText,
                                            color = quotaColor,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    else -> {
                                        Text(
                                            text = acct.displaySubtitle,
                                            color = c.textMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            if (acct.needsReauth) {
                                IconButton(
                                    onClick = { onReauth(acct.accountId) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    CodeGramSvgIcon(
                                        resId = R.drawable.ic_refresh,
                                        contentDescription = "Re-authenticate ${acct.displayTitle}",
                                        size = 20.dp,
                                        tint = RedLow
                                    )
                                }
                            } else if (isActive) {
                                Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                    CodeGramSvgIcon(
                                        resId = R.drawable.ic_check_circle,
                                        contentDescription = "Active account",
                                        size = 21.dp,
                                        tint = Color.Unspecified
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = { onSelectSwitch(acct) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    CodeGramSvgIcon(
                                        resId = R.drawable.ic_swap_horiz,
                                        contentDescription = "Switch to ${acct.displayTitle}",
                                        size = 20.dp,
                                        tint = c.accent
                                    )
                                }
                            }
                        }
                        if (idx < savedAccounts.lastIndex) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(c.border.copy(alpha = 0.55f))
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AgyAccountCard(
    account: AgyAccountInfo,
    onOpenAccountsClick: () -> Unit,
    onQuickSwitchClick: () -> Unit,
    onLogoutClick: () -> Unit,
    onSignInClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val cardBrush = if (c.isDark) {
        Brush.horizontalGradient(listOf(Color(0xFF0A1638), Color(0xFF040917), Color(0xFF000000)))
    } else {
        Brush.horizontalGradient(listOf(Color(0xFFF3F7FF), Color(0xFFFFFFFF)))
    }
    val cardBorder = if (c.isDark) Color(0xFF4C8BF5).copy(alpha = 0.28f) else Color(0xFFD6E1F2)
    val avatarBrush = when {
        account.isSignedIn && c.isDark -> Brush.linearGradient(listOf(Color(0xFF1D4ED8), Color(0xFF0A1638)))
        account.isSignedIn -> Brush.linearGradient(listOf(Color(0xFF2563EB), Color(0xFF1E3A8A)))
        c.isDark -> Brush.linearGradient(listOf(Color(0xFF1A2236), Color(0xFF0F1524)))
        else -> Brush.linearGradient(listOf(Color(0xFFE2E8F0), Color(0xFFF1F5F9)))
    }
    val avatarBorder = when {
        account.isSignedIn && c.isDark -> Color(0xFF60A5FA).copy(alpha = 0.50f)
        account.isSignedIn -> Color(0xFF93C5FD).copy(alpha = 0.70f)
        else -> c.border
    }
    val onlineDotColor = if (c.isDark) EmeraldRing else Color(0xFF059669)
    val dotRingColor = if (c.isDark) Color(0xFF08122C) else Color(0xFFF5F8FF)
    val subtitleText = if (account.isSignedIn) {
        "Antigravity CLI \u00B7 Active"
    } else {
        "Antigravity CLI \u00B7 Not signed in"
    }
    val switchTint = if (c.isDark) Color(0xFF93B4E8) else Color(0xFF3B6FD4)
    val mutedLogoutTint = if (c.isDark) Color(0xFF94A3B8) else Color(0xFF64748B)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, cardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .pressScaleAnimation(pressedScale = 0.99f)
            .clip(RoundedCornerShape(16.dp))
            .background(cardBrush)
            .clickable(onClick = onOpenAccountsClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(42.dp)) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(avatarBrush)
                        .border(1.dp, avatarBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        account.avatarInitial.isNotEmpty() -> {
                            Text(
                                text = account.avatarInitial,
                                color = if (account.isSignedIn) Color.White else c.textMuted,
                                fontSize = 16.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        account.isSignedIn -> {
                            Image(
                                painter = painterResource(id = R.drawable.ic_google_g),
                                contentDescription = "Google account",
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        else -> {
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_lock,
                                contentDescription = "Signed out",
                                size = 18.dp,
                                tint = c.textMuted
                            )
                        }
                    }
                }
                if (account.isSignedIn) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(11.dp)
                            .clip(CircleShape)
                            .background(onlineDotColor)
                            .border(1.8.dp, dotRingColor, CircleShape)
                    )
                }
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
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitleText,
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onQuickSwitchClick,
                modifier = Modifier.size(48.dp)
            ) {
                CodeGramSvgIcon(
                    resId = R.drawable.ic_swap_horiz,
                    contentDescription = "Quick switch account",
                    size = 20.dp,
                    tint = switchTint
                )
            }

            if (account.isSignedIn) {
                IconButton(
                    onClick = onLogoutClick,
                    modifier = Modifier.size(48.dp)
                ) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_logout,
                        contentDescription = "Log out",
                        size = 19.dp,
                        tint = mutedLogoutTint
                    )
                }
            } else {
                IconButton(
                    onClick = onSignInClick,
                    modifier = Modifier.size(48.dp)
                ) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_login,
                        contentDescription = "Sign in",
                        size = 19.dp,
                        tint = c.accent
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroWeeklyQuotaCard(bucket: AgyQuotaBucket, groupSubtitle: String) {
    val c = CodeGramThemeTokens.colors
    val reduceMotion = LocalCodeGramReduceMotion.current
    val health = bucket.health
    val ringColor by animateColorAsState(
        targetValue = health.toColor(),
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 450),
        label = "weeklyRingColor"
    )
    val animatedFraction by animateFloatAsState(
        targetValue = bucket.remainingPercent.coerceIn(0, 100) / 100f,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 650),
        label = "weeklyRingSweep"
    )
    val resetFormatted = remember(bucket.resetTimeIso) { AgyQuotaParser.formatResetTime(bucket.resetTimeIso) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = c.card,
        border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth().sapphireCardShimmer(cornerRadius = 18.dp)
    ) {
        Row(modifier = Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.size(92.dp)) {
                    val strokePx = 9.dp.toPx()
                    drawArc(color = if (c.isDark) c.border else c.chip, startAngle = -90f, sweepAngle = 360f, useCenter = false, style = Stroke(width = strokePx, cap = StrokeCap.Round))
                    drawArc(color = ringColor, startAngle = -90f, sweepAngle = animatedFraction * 360f, useCenter = false, style = Stroke(width = strokePx, cap = StrokeCap.Round))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${bucket.remainingPercent}%", color = c.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    Text("left", color = c.textMuted, fontSize = 10.5.sp)
                }
            }
            Spacer(modifier = Modifier.width(18.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Weekly Quota", color = c.textPrimary, fontSize = 16.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = ringColor.copy(alpha = if (c.isDark) 0.16f else 0.12f),
                        border = BorderStroke(1.dp, ringColor.copy(alpha = 0.45f))
                    ) {
                        Text(health.label, color = ringColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp), maxLines = 1)
                    }
                }
                if (groupSubtitle.isNotBlank()) {
                    Text(groupSubtitle, color = c.textMuted, fontSize = 12.5.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (resetFormatted.combined.isNotBlank()) {
                    Text(resetFormatted.combined, color = c.textPrimary.copy(alpha = 0.85f), fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun DailyFiveHourQuotaCard(bucket: AgyQuotaBucket) {
    val c = CodeGramThemeTokens.colors
    val reduceMotion = LocalCodeGramReduceMotion.current
    val health = bucket.health
    val barColor by animateColorAsState(
        targetValue = health.toColor(),
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 450),
        label = "fiveHourBarColor"
    )
    val animatedFill by animateFloatAsState(
        targetValue = bucket.remainingPercent.coerceIn(0, 100) / 100f,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 650),
        label = "fiveHourBarFill"
    )
    val resetFormatted = remember(bucket.resetTimeIso) { AgyQuotaParser.formatResetTime(bucket.resetTimeIso) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = c.card,
        border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth().sapphireCardShimmer(cornerRadius = 16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Daily 5-Hour Limit", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = barColor.copy(alpha = if (c.isDark) 0.16f else 0.12f),
                        border = BorderStroke(1.dp, barColor.copy(alpha = 0.45f))
                    ) {
                        Text(health.label, color = barColor, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp), maxLines = 1)
                    }
                    Text("${bucket.remainingPercent}% remaining", color = barColor, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                }
            }
            Box(modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp)).background(if (c.isDark) c.border else c.chip)) {
                Box(modifier = Modifier.fillMaxWidth(fraction = animatedFill.coerceIn(0f, 1f)).height(8.dp).clip(RoundedCornerShape(999.dp)).background(barColor))
            }
            if (resetFormatted.countdown.isNotBlank() || resetFormatted.localTime.isNotBlank()) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = when (resetFormatted.countdown) {
                            "Now" -> "Refreshes now"
                            "" -> ""
                            else -> "Refreshes in ${resetFormatted.countdown}"
                        },
                        color = c.textMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(resetFormatted.localTime, color = c.textPrimary.copy(alpha = 0.85f), fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun HonestQuotaUnavailableCard(source: AgyQuotaSource, message: String, onRetry: () -> Unit) {
    val c = CodeGramThemeTokens.colors
    val iconRes = if (source == AgyQuotaSource.SIGNED_OUT) R.drawable.ic_lock else R.drawable.ic_warning
    val tint = if (source == AgyQuotaSource.OFFLINE) AmberWarn else RedLow
    val title = when (source) {
        AgyQuotaSource.SIGNED_OUT -> "Signed out"
        AgyQuotaSource.OFFLINE -> "Offline"
        else -> "Quota unavailable"
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = c.card,
        border = BorderStroke(1.dp, tint.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CodeGramSvgIcon(iconRes, null, size = 20.dp, tint = tint)
                Spacer(modifier = Modifier.width(10.dp))
                Text(title, color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Text(message, color = c.textMuted, fontSize = 13.sp, lineHeight = 18.sp)
            SapphirePillButton(text = "Retry", onClick = onRetry, height = 42.dp)
        }
    }
}

@Composable
private fun CompactTelemetryRow(contextPercent: Int, todayTurns: Int, inputTokens: Long, outputTokens: Long) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.card,
        border = BorderStroke(1.dp, c.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            TelemetryCell("Context", "${contextPercent.coerceIn(0, 100)}%", Modifier.weight(1f))
            Box(modifier = Modifier.width(1.dp).height(28.dp).background(c.border))
            TelemetryCell("Turns", "$todayTurns", Modifier.weight(1f))
            Box(modifier = Modifier.width(1.dp).height(28.dp).background(c.border))
            TelemetryCell("In Tok", AgyQuotaParser.formatCompactTokens(inputTokens), Modifier.weight(1f))
            Box(modifier = Modifier.width(1.dp).height(28.dp).background(c.border))
            TelemetryCell("Out Tok", AgyQuotaParser.formatCompactTokens(outputTokens), Modifier.weight(1f))
        }
    }
}

@Composable
private fun TelemetryCell(label: String, value: String, modifier: Modifier = Modifier) {
    val c = CodeGramThemeTokens.colors
    Column(modifier = modifier.padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = c.textMuted, fontSize = 11.sp, maxLines = 1, textAlign = TextAlign.Center)
        Text(value, color = c.textPrimary, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun RuntimeStorageRow(runtimeSizeBytes: Long) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.card,
        border = BorderStroke(1.dp, c.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Linux Runtime Storage", color = c.textMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(AgyQuotaParser.formatStorageSize(runtimeSizeBytes), color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
        }
    }
}

/**
 * Manage Plugins / Tools Screen (`Browse | Installed` + Search).
 * Lists ONLY 100% real local PRoot CLI tools & Local MCP entries — ZERO Firebase, ZERO GitHub MCP.
 */
@Composable
fun ManagePluginsScreen(
    tools: List<PluginToolItem>,
    isLoading: Boolean,
    isGitHubConnected: Boolean,
    onConnectGitHub: () -> Unit,
    onRefresh: () -> Unit,
    onOpenTerminal: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var selectedTab by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }

    val filtered = remember(tools, selectedTab, search) {
        val q = search.trim().lowercase()
        tools.filter { item ->
            val tabOk = if (selectedTab == 1) item.installed else true
            val queryOk = q.isEmpty() || item.name.lowercase().contains(q) || item.category.lowercase().contains(q)
            tabOk && queryOk
        }
    }

    AmbientGlowBackground {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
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
                Text("Manage plugins", color = c.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = onRefresh, enabled = !isLoading) {
                    if (isLoading) {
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
                // Browse | Installed segmented tabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.chip, RoundedCornerShape(22.dp))
                        .border(1.dp, c.border, RoundedCornerShape(22.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("Browse", "Installed").forEachIndexed { idx, label ->
                        val active = idx == selectedTab
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (active) c.ctaFill.copy(alpha = 0.55f) else Color.Transparent,
                            border = if (active) BorderStroke(1.dp, c.accent) else null,
                            modifier = Modifier
                                .weight(1f)
                                .pressScaleAnimation(pressedScale = 0.96f)
                                .clickable { selectedTab = idx }
                        ) {
                            Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                Text(label, color = if (active) c.textPrimary else c.textMuted, fontSize = 13.5.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                            }
                        }
                    }
                }

                // Search bar
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .background(c.card, RoundedCornerShape(22.dp))
                        .border(1.dp, c.borderStrong.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CodeGramSvgIcon(R.drawable.ic_search, null, size = 16.dp, tint = c.textMuted)
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (search.isEmpty()) Text("Search tools & CLI integrations", color = c.textMuted, fontSize = 13.5.sp)
                            BasicTextField(
                                value = search,
                                onValueChange = { search = it },
                                singleLine = true,
                                textStyle = TextStyle(color = c.textPrimary, fontSize = 13.5.sp),
                                cursorBrush = SolidColor(c.accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (filtered.isEmpty()) {
                        Text(
                            "No matching local tools detected.",
                            color = c.textMuted,
                            fontSize = 13.5.sp,
                            modifier = Modifier.padding(18.dp)
                        )
                    } else {
                        Column {
                            filtered.forEachIndexed { idx, item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 13.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CodeGramSvgIcon(
                                        resId = if (item.isGitHubCli) R.drawable.ic_github else R.drawable.ic_plugin_puzzle,
                                        contentDescription = null,
                                        size = 19.dp,
                                        tint = if (item.installed || item.connected) c.accent else c.textMuted
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.name, color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            text = if (item.version.isNotBlank()) "${item.category} · ${item.version}" else item.description,
                                            color = c.textMuted,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    when {
                                        item.isGitHubCli && isGitHubConnected -> {
                                            Text("Connected", color = EmeraldRing, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        item.isGitHubCli -> {
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = c.ctaFill.copy(alpha = 0.25f),
                                                border = BorderStroke(1.dp, c.accent),
                                                modifier = Modifier.pressScaleAnimation().clickable(onClick = onConnectGitHub)
                                            ) {
                                                Text("Connect", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                                            }
                                        }
                                        item.installed -> {
                                            Text("Installed", color = EmeraldRing, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                        else -> {
                                            Text("Missing", color = AmberWarn, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                }
                                if (idx < filtered.lastIndex) {
                                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
                                }
                            }
                        }
                    }
                }

                SapphirePillButton(text = "Open Terminal to Inspect Tools", onClick = onOpenTerminal, height = 46.dp)
            }
        }
    }
}

/**
 * Appearance Screen: 3-way Color scheme (System | Light | Dark) + Logo selector cards.
 */
@Composable
fun AppearanceScreen(
    themeMode: ThemeMode,
    logoStyle: LogoStyle,
    showSectionTabs: Boolean = false,
    onToggleShowSectionTabs: (Boolean) -> Unit = {},
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSelectLogoStyle: (LogoStyle) -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    AmbientGlowBackground {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            SubScreenHeader(title = "Appearance", onBack = onBack)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Text("COLOR SCHEME", color = c.textMuted, fontSize = 12.sp, letterSpacing = 0.7.sp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.chip, RoundedCornerShape(22.dp))
                        .border(1.dp, c.border, RoundedCornerShape(22.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        val active = mode == themeMode
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (active) c.ctaFill else Color.Transparent,
                            modifier = Modifier
                                .weight(1f)
                                .pressScaleAnimation(pressedScale = 0.96f)
                                .clickable { onSelectThemeMode(mode) }
                        ) {
                            Box(modifier = Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = mode.label,
                                    color = if (active) Color.White else c.textMuted,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }

                Text("LOGO", color = c.textMuted, fontSize = 12.sp, letterSpacing = 0.7.sp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    LogoStyle.entries.forEach { style ->
                        val selected = style == logoStyle
                        val tintFilter = when (style) {
                            LogoStyle.FULL_COLOR -> null
                            LogoStyle.ZENITH -> ColorFilter.tint(Color(0xFF60A5FA))
                            LogoStyle.GRAPHITE -> ColorFilter.tint(Color(0xFF9CA3AF))
                        }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = c.card,
                            border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) c.accent else c.border),
                            modifier = Modifier
                                .weight(1f)
                                .pressScaleAnimation(pressedScale = 0.95f)
                                .clickable { onSelectLogoStyle(style) }
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 14.dp, horizontal = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (style == LogoStyle.GRAPHITE) Color(0xFF1A1D24) else Color(0xFF0A163D)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Image(
                                        painter = painterResource(R.drawable.ic_codegram_mark),
                                        contentDescription = style.label,
                                        modifier = Modifier.size(34.dp),
                                        colorFilter = tintFilter
                                    )
                                }
                                Text(style.label, color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                if (selected) {
                                    CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 15.dp, tint = c.accent)
                                } else {
                                    Spacer(modifier = Modifier.height(15.dp))
                                }
                            }
                        }
                    }
                }

                Text("WORKSPACE", color = c.textMuted, fontSize = 12.sp, letterSpacing = 0.7.sp)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleShowSectionTabs(!showSectionTabs) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Show section tabs",
                                color = c.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "Show the Chat, Files, Terminal, Git, and Preview tab row below the header. Off by default for a cleaner chat.",
                                color = c.textMuted,
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = showSectionTabs,
                            onCheckedChange = onToggleShowSectionTabs
                        )
                    }
                }
            }
        }
    }
}

/**
 * Security Screen: Keystore AES-256-GCM encryption status + App Lock / Biometric Guard.
 */
@Composable
fun SecurityScreen(
    biometricEnabled: Boolean,
    hasGitHubToken: Boolean,
    onToggleBiometric: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    AmbientGlowBackground {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            SubScreenHeader(title = "Security", onBack = onBack)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_lock, null, size = 20.dp, tint = EmeraldRing)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Android Keystore Encryption", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "All API keys and GitHub PATs use AES-256-GCM hardware-backed Keystore encryption. Logs & crashes are redacted by SecretMasker.",
                                color = c.textMuted,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_shield_lock, null, size = 20.dp, tint = c.accent)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("App Lock / Biometric Guard", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text("Require fingerprint, face, or device PIN when opening CodeGram.", color = c.textMuted, fontSize = 12.5.sp)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(checked = biometricEnabled, onCheckedChange = onToggleBiometric)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("GitHub Token Vault", color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (hasGitHubToken) "Encrypted token stored locally (zero cloud backend)." else "No GitHub token stored.",
                            color = if (hasGitHubToken) EmeraldRing else c.textMuted,
                            fontSize = 12.5.sp
                        )
                    }
                }
            }
        }
    }
}

/**
 * Reusable Smart OLED Error Card (Offline / Auth Expired / GitHub Auth / CLI Failure).
 */
@Composable
fun SmartErrorCard(
    error: SmartErrorState,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    var expanded by remember { mutableStateOf(false) }
    val accentColor = when (error.kind) {
        SmartErrorKind.OFFLINE -> AmberWarn
        SmartErrorKind.GITHUB_AUTH_REQUIRED, SmartErrorKind.AGENT_AUTH_EXPIRED -> c.accent
        SmartErrorKind.CLI_FAILURE -> c.danger
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = accentColor.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CodeGramSvgIcon(R.drawable.ic_warning, null, size = 18.dp, tint = accentColor)
                Spacer(modifier = Modifier.width(8.dp))
                Text(error.title, color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = accentColor,
                    modifier = Modifier.pressScaleAnimation().clickable(onClick = onAction)
                ) {
                    Text(
                        text = error.actionLabel,
                        color = if (accentColor == AmberWarn) Color.Black else Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
            Text(error.message, color = c.textMuted, fontSize = 12.5.sp)
            if (error.detail.isNotBlank() && error.kind == SmartErrorKind.CLI_FAILURE) {
                Text(
                    text = if (expanded) "Hide details" else "Show stderr",
                    color = c.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { expanded = !expanded }
                )
                AnimatedVisibility(visible = expanded) {
                    Text(
                        text = error.detail,
                        color = c.textMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(c.diffBg, RoundedCornerShape(8.dp))
                            .padding(10.dp)
                    )
                }
            }
        }
    }
}
