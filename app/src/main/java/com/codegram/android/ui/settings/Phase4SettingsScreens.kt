package com.codegram.android.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.AgentId
import com.codegram.android.data.AuthStatus
import com.codegram.android.data.LogoStyle
import com.codegram.android.data.PluginToolItem
import com.codegram.android.data.ProviderUsageStats
import com.codegram.android.data.RealUsageMetrics
import com.codegram.android.data.SmartErrorKind
import com.codegram.android.data.SmartErrorState
import com.codegram.android.data.ThemeMode
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.formatMb
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.SapphireSkeletonList
import com.codegram.android.ui.theme.sapphireCardShimmer

private val EmeraldRing = Color(0xFF10B981)
private val AmberWarn = Color(0xFFF59E0B)

/**
 * Real Per-Provider Usage Screen (ZERO fake 60% quotas).
 * Separate dedicated sections for Antigravity CLI, Claude Code, and OpenCode
 * plus a Shared Linux Runtime Storage card at the bottom.
 */
@Composable
fun UsageScreen(
    metrics: RealUsageMetrics,
    isLoading: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var selectedTab by remember { mutableIntStateOf(0) }
    val providerList = metrics.providers.ifEmpty {
        AgentId.entries.map { ProviderUsageStats(agentId = it) }
    }
    val activeProvider = providerList.getOrElse(selectedTab) { providerList.first() }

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
                Text("Usage", color = c.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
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
                Text(
                    "Real per-provider telemetry persisted locally in SQLite. Zero hardcoded quotas.",
                    color = c.textMuted,
                    fontSize = 13.sp
                )

                // Dedicated per-provider segmented switcher
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.chip, RoundedCornerShape(22.dp))
                        .border(1.dp, c.border, RoundedCornerShape(22.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    providerList.forEachIndexed { idx, prov ->
                        val active = idx == selectedTab
                        val shortLabel = when (prov.agentId) {
                            AgentId.AGY -> "Antigravity"
                            AgentId.CLAUDE -> "Claude"
                            AgentId.OPENCODE -> "OpenCode"
                        }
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
                                Text(
                                    shortLabel,
                                    color = if (active) c.textPrimary else c.textMuted,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // Selected provider dedicated section (shimmer skeleton while loading + animated tab switch)
                if (isLoading) {
                    SapphireSkeletonList(count = 3)
                } else {
                    AnimatedContent(
                        targetState = activeProvider,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "providerUsageSwitch"
                    ) { prov ->
                        ProviderUsageSectionCard(stats = prov)
                    }
                }

                // Shared Linux Runtime Storage card
                UsageRingCard(
                    title = "Shared Linux Runtime Storage",
                    subtitle = "${formatMb(metrics.runtimeSizeBytes)} of 1.0 GB local budget",
                    percent = metrics.runtimeDiskPercent,
                    valueLabel = formatMb(metrics.runtimeSizeBytes)
                )

                // Overall quick summary
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(18.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("All Turns Today", color = c.textMuted, fontSize = 12.sp)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text("${metrics.todayTurns}", color = c.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Est. Tokens", color = c.textMuted, fontSize = 12.sp)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text("${metrics.todayEstimatedTokens}", color = EmeraldRing, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Total Chats", color = c.textMuted, fontSize = 12.sp)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text("${metrics.totalConversations}", color = c.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderUsageSectionCard(stats: ProviderUsageStats) {
    val c = CodeGramThemeTokens.colors
    val statusText = when {
        !stats.isInstalled -> "Not installed"
        stats.authStatus == AuthStatus.SIGNED_IN -> "Signed in"
        stats.authStatus == AuthStatus.API_KEY -> "API key active"
        else -> "Sign-in required"
    }
    val statusColor = when {
        !stats.isInstalled -> c.textMuted
        stats.authStatus == AuthStatus.SIGNED_IN || stats.authStatus == AuthStatus.API_KEY -> EmeraldRing
        else -> AmberWarn
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
            modifier = Modifier
                .fillMaxWidth()
                .sapphireCardShimmer(cornerRadius = 16.dp)
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stats.agentId.displayName,
                        color = c.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        "Model: ${stats.activeModelLabel}",
                        color = c.textMuted,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "CLI Quota: ${stats.quotaLabel.ifBlank { "Not reported by CLI" }}",
                        color = if (stats.quotaLabel.isNotBlank()) c.accent else c.textMuted,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.5f))
                ) {
                    Text(
                        statusText,
                        color = statusColor,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        UsageRingCard(
            title = "Active Context Usage",
            subtitle = if (stats.isEstimated) "Estimated from session text (chars / 4)" else "Reported directly by ${stats.agentId.displayName} CLI",
            percent = stats.contextPercent,
            valueLabel = "${stats.contextPercent}%"
        )

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(label = "Today's Turns", value = "${stats.todayTurns}", valueColor = c.textPrimary, modifier = Modifier.weight(1f))
                    MetricTile(label = "Sessions", value = "${stats.totalSessions}", valueColor = c.textPrimary, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile(label = "Input Tokens", value = "${stats.inputTokens}", valueColor = EmeraldRing, modifier = Modifier.weight(1f))
                    MetricTile(label = "Output Tokens", value = "${stats.outputTokens}", valueColor = c.accent, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    Column(
        modifier = modifier
            .background(c.diffBg, RoundedCornerShape(12.dp))
            .border(1.dp, c.border, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(label, color = c.textMuted, fontSize = 11.5.sp)
        Spacer(modifier = Modifier.height(4.dp))
        Text(value, color = valueColor, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun UsageRingCard(
    title: String,
    subtitle: String,
    percent: Int,
    valueLabel: String
) {
    val c = CodeGramThemeTokens.colors
    val sweep = (percent.coerceIn(0, 100) / 100f) * 360f
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = c.card,
        border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .sapphireCardShimmer(cornerRadius = 16.dp)
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                Canvas(modifier = Modifier.size(60.dp)) {
                    drawArc(
                        color = c.border,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = EmeraldRing,
                        startAngle = -90f,
                        sweepAngle = sweep,
                        useCenter = false,
                        style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
                Text(
                    text = "$percent%",
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = c.textPrimary, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = c.textMuted, fontSize = 12.5.sp)
                Spacer(modifier = Modifier.height(4.dp))
                Text(valueLabel, color = EmeraldRing, fontSize = 13.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
            }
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
