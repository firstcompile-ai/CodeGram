package com.codegram.android.ui.settings

import android.app.Activity
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.InstalledPlugin
import com.codegram.android.data.IsolatedRuntimes
import com.codegram.android.data.OfficialPluginPreset
import com.codegram.android.data.OfficialPluginPresets
import com.codegram.android.data.ParsedGitHubRepo
import com.codegram.android.data.PluginInstallPlan
import com.codegram.android.data.PluginToolItem
import com.codegram.android.data.PresetInstallState
import com.codegram.android.data.RuntimeCompatibilityChecker
import com.codegram.android.data.RuntimeToolchainInfo
import com.codegram.android.data.SecurityVerdict
import com.codegram.android.pty.McpHealthCheckResult
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PluginsManagerScreen(
    plugins: List<InstalledPlugin>,
    cliTools: List<PluginToolItem>,
    runtimeInfo: RuntimeToolchainInfo,
    presetInstallStates: Map<String, PresetInstallState> = emptyMap(),
    isBusy: Boolean,
    installProgress: String,
    errorMessage: String,
    pendingReview: Pair<ParsedGitHubRepo, PluginInstallPlan>?,
    lastHealthCheck: Pair<String, McpHealthCheckResult>?,
    isGitHubConnected: Boolean,
    onInstallFromGitHub: (String) -> Unit,
    onConfirmGitHubInstall: () -> Unit,
    onCancelGitHubReview: () -> Unit,
    onInstallPreset: (OfficialPluginPreset) -> Unit,
    onCancelPresetInstall: (String) -> Unit = {},
    onSignInFirebase: () -> Unit = {},
    onToggleEnabled: (String, Boolean) -> Unit,
    onScopeChange: (pluginId: String, chatEnabled: Boolean, taskEnabled: Boolean) -> Unit,
    onProbePlugin: (InstalledPlugin) -> Unit,
    onDismissHealthCheck: () -> Unit,
    onSaveSecret: (pluginId: String, key: String, value: String) -> Unit,
    onDeleteSecret: (pluginId: String, key: String) -> Unit,
    onUninstallPlugin: (String) -> Unit,
    onConnectGitHub: () -> Unit,
    onRefresh: () -> Unit,
    onOpenTerminal: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var selectedTab by remember { mutableIntStateOf(0) }
    var githubUrl by remember { mutableStateOf("") }
    var toolsDialogPlugin by remember { mutableStateOf<InstalledPlugin?>(null) }
    var errorDialogPlugin by remember { mutableStateOf<InstalledPlugin?>(null) }
    var secretsDialogPlugin by remember { mutableStateOf<InstalledPlugin?>(null) }
    var pendingUninstall by remember { mutableStateOf<InstalledPlugin?>(null) }
    var logSheetPresetId by remember { mutableStateOf<String?>(null) }

    val installedById = remember(plugins) { plugins.associateBy { it.manifest.id } }

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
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
                    text = "Plugins",
                    color = c.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onRefresh, enabled = !isBusy) {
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
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.chip, RoundedCornerShape(22.dp))
                        .border(1.dp, c.border, RoundedCornerShape(22.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("stdio Plugins", "CLI Tools").forEachIndexed { idx, label ->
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
                                Text(
                                    label,
                                    color = if (active) c.textPrimary else c.textMuted,
                                    fontSize = 13.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }

                if (selectedTab == 0) {
                    // 1. GitHub Auto-Install Card
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_github, null, size = 18.dp, tint = c.accent)
                                Text(
                                    text = "GitHub Auto-Install",
                                    color = c.textPrimary,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            OutlinedTextField(
                                value = githubUrl,
                                onValueChange = { githubUrl = it },
                                label = { Text("https://github.com/owner/repo") },
                                singleLine = true,
                                enabled = !isBusy,
                                modifier = Modifier.fillMaxWidth()
                            )
                            SapphirePillButton(
                                text = if (isBusy && installProgress.isNotBlank()) "Working..." else "Inspect & Install",
                                onClick = { onInstallFromGitHub(githubUrl.trim()) },
                                enabled = !isBusy && githubUrl.isNotBlank(),
                                height = 42.dp
                            )
                            AnimatedVisibility(visible = installProgress.isNotBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        color = c.accent,
                                        strokeWidth = 2.dp
                                    )
                                    Text(
                                        text = installProgress,
                                        color = c.accent,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                            Text(
                                text = "Shallow clone only (--depth 1, no hooks/submodules). Manifest, license, and zero-port scan are shown before install.",
                                color = c.textMuted,
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp
                            )
                        }
                    }

                    if (errorMessage.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFFEF4444).copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_error_circle, null, size = 16.dp, tint = Color(0xFFEF4444))
                                Text(
                                    errorMessage,
                                    color = Color(0xFFEF4444),
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                    }

                    // 2. Runtime summary + One-Tap Official Presets
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Official Presets",
                            color = c.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        val rtText = if (!runtimeInfo.probed) {
                            "Probing runtime..."
                        } else {
                            val n24 = if (runtimeInfo.isolatedNode24Version.isNotBlank()) " · N24" else ""
                            val uv = if (runtimeInfo.hasUvx || runtimeInfo.hasIsolatedUvx) " · uv" else ""
                            "Node ${runtimeInfo.nodeVersion.ifBlank { "missing" }}$n24 · Py ${runtimeInfo.pythonVersion.ifBlank { "missing" }}$uv"
                        }
                        Text(
                            text = rtText,
                            color = c.textMuted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    OfficialPluginPresets.ALL.forEach { preset ->
                        val existing = installedById[preset.id]
                        val pState = presetInstallStates[preset.id] ?: PresetInstallState.Idle
                        val isInstallingPreset = pState is PresetInstallState.Installing
                        val updateWarn = existing?.let {
                            RuntimeCompatibilityChecker.buildUpdateWarning(it.manifest.version, preset.pinnedVersion)
                        }.orEmpty()

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, if (isInstallingPreset) c.accent.copy(alpha = 0.5f) else c.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Text(
                                            text = preset.name,
                                            color = c.textPrimary,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        // Unclipped version + license pill next to ellipsized package name
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = IsolatedRuntimes.compactPackageLabel(preset.packageName),
                                                color = c.textMuted,
                                                fontSize = 10.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = c.chip,
                                                border = BorderStroke(0.5.dp, c.border)
                                            ) {
                                                Text(
                                                    text = "v${preset.pinnedVersion} · ${preset.license}",
                                                    color = c.accent,
                                                    fontSize = 10.sp,
                                                    fontFamily = FontFamily.Monospace,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }

                                    when {
                                        isInstallingPreset -> {
                                            CircularProgressIndicator(
                                                modifier = Modifier.padding(horizontal = 6.dp).size(20.dp),
                                                color = c.accent,
                                                strokeWidth = 2.dp
                                            )
                                            IconButton(
                                                onClick = { onCancelPresetInstall(preset.id) },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                CodeGramSvgIcon(
                                                    resId = R.drawable.ic_close,
                                                    contentDescription = "Cancel ${preset.name} install",
                                                    size = 20.dp,
                                                    tint = c.textMuted
                                                )
                                            }
                                        }
                                        existing != null -> {
                                            if (preset.id == "firebase-mcp") {
                                                IconButton(
                                                    onClick = onSignInFirebase,
                                                    modifier = Modifier.size(48.dp)
                                                ) {
                                                    CodeGramSvgIcon(
                                                        resId = R.drawable.ic_login,
                                                        contentDescription = "Sign in to Firebase in Terminal",
                                                        size = 20.dp,
                                                        tint = c.accent
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = { onInstallPreset(preset) },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                CodeGramSvgIcon(
                                                    resId = R.drawable.ic_refresh,
                                                    contentDescription = "Reinstall ${preset.name}",
                                                    size = 20.dp,
                                                    tint = c.accent
                                                )
                                            }
                                        }
                                        else -> {
                                            IconButton(
                                                onClick = { onInstallPreset(preset) },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                CodeGramSvgIcon(
                                                    resId = R.drawable.ic_download,
                                                    contentDescription = "Install ${preset.name}",
                                                    size = 21.dp,
                                                    tint = c.accent
                                                )
                                            }
                                        }
                                    }
                                }

                                Text(
                                    text = preset.description,
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    modifier = Modifier.padding(end = 8.dp)
                                )

                                if (existing != null && !isInstallingPreset) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .background(Color(0xFF10B981), RoundedCornerShape(4.dp))
                                        )
                                        Text(
                                            text = "Installed v${existing.manifest.version}",
                                            color = Color(0xFF10B981),
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }

                                if (pState is PresetInstallState.Installing) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(end = 8.dp, top = 2.dp)
                                    ) {
                                        Text(
                                            text = pState.progressText,
                                            color = c.accent,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(onClick = { logSheetPresetId = preset.id }) {
                                            Text("Log", color = c.accent, fontSize = 11.5.sp)
                                        }
                                        TextButton(onClick = { onCancelPresetInstall(preset.id) }) {
                                            Text("Cancel", color = c.textMuted, fontSize = 11.5.sp)
                                        }
                                    }
                                }

                                if (pState is PresetInstallState.Failed) {
                                    Column(
                                        modifier = Modifier.padding(end = 8.dp, top = 2.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = pState.errorMessage,
                                            color = Color(0xFFEF4444),
                                            fontSize = 11.5.sp,
                                            lineHeight = 15.sp
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            TextButton(onClick = { logSheetPresetId = preset.id }) {
                                                Text("View Log", color = c.accent, fontSize = 11.5.sp)
                                            }
                                            TextButton(onClick = { onInstallPreset(preset) }) {
                                                Text("Retry", color = c.accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }

                                if (updateWarn.isNotBlank()) {
                                    Text(
                                        text = updateWarn,
                                        color = c.textMuted,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(end = 8.dp)
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = "Disabled plugins spawn zero child processes (zero idle plugin RAM). Enabled plugins run only in matching Chat/Task turns via PRoot stdio pipes and stop when the turn ends.",
                        color = c.textMuted,
                        fontSize = 11.5.sp,
                        lineHeight = 15.5.sp
                    )

                    // 3. Installed Plugins List
                    Text(
                        text = "Installed (${plugins.size})",
                        color = c.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    if (plugins.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = c.card,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text("No plugins installed", color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Install a verified preset above or inspect a GitHub stdio MCP repository URL.",
                                    color = c.textMuted,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                    } else {
                        plugins.forEach { plugin ->
                            InstalledPluginCard(
                                plugin = plugin,
                                isBusy = isBusy,
                                onToggleEnabled = { onToggleEnabled(plugin.manifest.id, it) },
                                onScopeChange = { chatOn, taskOn ->
                                    onScopeChange(plugin.manifest.id, chatOn, taskOn)
                                },
                                onTest = { onProbePlugin(plugin) },
                                onOpenTools = { toolsDialogPlugin = plugin },
                                onOpenSecrets = { secretsDialogPlugin = plugin },
                                onOpenError = { errorDialogPlugin = plugin },
                                onRequestUninstall = { pendingUninstall = plugin }
                            )
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            cliTools.forEachIndexed { idx, item ->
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
                                        Text(item.name, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            if (item.version.isNotBlank()) "${item.category} · ${item.version}" else item.description,
                                            color = c.textMuted,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    when {
                                        item.isGitHubCli && isGitHubConnected -> Text("Connected", color = Color(0xFF10B981), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        item.isGitHubCli -> TextButton(onClick = onConnectGitHub) { Text("Connect", color = c.accent, fontSize = 12.sp) }
                                        item.installed -> Text("Installed", color = Color(0xFF10B981), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        else -> Text("Missing", color = Color(0xFFF59E0B), fontSize = 12.sp)
                                    }
                                }
                                if (idx < cliTools.lastIndex) {
                                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
                                }
                            }
                        }
                    }
                    SapphirePillButton(text = "Open Terminal to Inspect Tools", onClick = onOpenTerminal, height = 44.dp)
                }
            }
        }
    }

    // Security Review Dialog before untrusted GitHub install
    pendingReview?.let { (repo, plan) ->
        val blocked = plan.verdict == SecurityVerdict.BLOCKED_HTTP_ONLY
        val verdictColor = when (plan.verdict) {
            SecurityVerdict.SAFE_STDIO -> Color(0xFF10B981)
            SecurityVerdict.MANUAL_REVIEW_REQUIRED -> Color(0xFFF59E0B)
            SecurityVerdict.BLOCKED_HTTP_ONLY -> Color(0xFFEF4444)
        }
        val verdictLabel = when (plan.verdict) {
            SecurityVerdict.SAFE_STDIO -> "Verified stdio entrypoint"
            SecurityVerdict.MANUAL_REVIEW_REQUIRED -> "Manual Review Required"
            SecurityVerdict.BLOCKED_HTTP_ONLY -> "Blocked: HTTP/SSE-only server"
        }
        AlertDialog(
            onDismissRequest = onCancelGitHubReview,
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = {
                Text("Review ${repo.owner}/${repo.repo}", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 380.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(verdictLabel, color = verdictColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("License: ${plan.license}", color = c.textPrimary, fontSize = 12.sp)
                    Text("Runtime: ${plan.runtime} (source: ${plan.entrypointSource})", color = c.textPrimary, fontSize = 12.sp)
                    if (plan.command.isNotBlank()) {
                        Text(
                            "Command: ${plan.command} ${plan.args.joinToString(" ")}",
                            color = c.accent,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (plan.installRequirements.isNotEmpty()) {
                        Text("Install requirements:", color = c.textMuted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        plan.installRequirements.forEach { r ->
                            Text("- $r", color = c.textPrimary, fontSize = 11.5.sp)
                        }
                    }
                    if (plan.discoveredSkillRelPaths.isNotEmpty()) {
                        Text(
                            "Bundled skills (untrusted, never override existing): ${plan.discoveredSkillRelPaths.joinToString()}",
                            color = c.textMuted,
                            fontSize = 11.5.sp
                        )
                    }
                    if (plan.securityFindings.isNotEmpty()) {
                        Text("Findings:", color = verdictColor, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        plan.securityFindings.forEach { f ->
                            Text("- $f", color = c.textPrimary, fontSize = 11.sp)
                        }
                    }
                    Text(
                        "Untrusted third-party code runs inside PRoot, which is NOT a complete security sandbox. Installed plugins start OFF.",
                        color = c.textMuted,
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onConfirmGitHubInstall, enabled = !blocked) {
                    Text(
                        if (blocked) "Blocked" else "Install (OFF)",
                        color = if (blocked) c.textMuted else c.accent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelGitHubReview) {
                    Text("Cancel", color = c.textMuted)
                }
            }
        )
    }

    // Genuine MCP Health Check Dialog
    lastHealthCheck?.let { (pluginName, res) ->
        AlertDialog(
            onDismissRequest = onDismissHealthCheck,
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = {
                Text("$pluginName — Health Check", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (res.connected) "Connected (stdio)" else if (res.blockedListeningPort) "Blocked: listening port detected" else "Disconnected",
                        color = if (res.connected) Color(0xFF10B981) else Color(0xFFEF4444),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (res.protocolVersion.isNotBlank()) {
                        Text("MCP protocol: ${res.protocolVersion}", color = c.textPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                    if (res.serverName.isNotBlank()) {
                        Text("Server: ${res.serverName} ${res.serverVersion}".trim(), color = c.textMuted, fontSize = 12.sp)
                    }
                    if (res.connected) {
                        val trunc = if (res.paginationTruncated) " (pagination cap reached)" else ""
                        Text("Tools reported by tools/list: ${res.toolCount}$trunc", color = c.accent, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    }
                    if (res.errorMessage.isNotBlank()) {
                        Text(res.errorMessage, color = Color(0xFFEF4444), fontSize = 12.sp)
                    }
                    if (res.sanitizedStderr.isNotBlank()) {
                        Text("Stderr (redacted, max 64 KB):", color = c.textMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text(res.sanitizedStderr, color = c.textPrimary.copy(alpha = 0.85f), fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                    }
                    Text(
                        "Test process was terminated after check.",
                        color = c.textMuted,
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissHealthCheck) {
                    Text("Close", color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    // Secure Environment Variables Dialog (FLAG_SECURE against screenshots)
    secretsDialogPlugin?.let { activeTarget ->
        val freshPlugin = installedById[activeTarget.manifest.id] ?: activeTarget
        PluginSecretsDialog(
            plugin = freshPlugin,
            onSave = { k, v -> onSaveSecret(freshPlugin.manifest.id, k, v) },
            onDelete = { k -> onDeleteSecret(freshPlugin.manifest.id, k) },
            onDismiss = { secretsDialogPlugin = null }
        )
    }

    toolsDialogPlugin?.let { plugin ->
        val tools = plugin.displayTools
        AlertDialog(
            onDismissRequest = { toolsDialogPlugin = null },
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = { Text("${plugin.manifest.name} — Tools (${tools.size})", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (tools.isEmpty()) {
                        Text("Run Test to query genuine tools/list from this server.", color = c.textMuted, fontSize = 12.5.sp)
                    } else {
                        tools.forEach { t ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(t.name, color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                                if (t.description.isNotBlank()) {
                                    Text(t.description, color = c.textMuted, fontSize = 12.sp)
                                }
                                Text(t.inputSchemaJson, color = c.textPrimary.copy(alpha = 0.85f), fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { toolsDialogPlugin = null }) {
                    Text("Close", color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }

    errorDialogPlugin?.let { plugin ->
        AlertDialog(
            onDismissRequest = { errorDialogPlugin = null },
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = { Text("${plugin.manifest.name} — Last Error Log", color = Color(0xFFEF4444), fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(plugin.lastError, color = c.textPrimary, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = {
                TextButton(onClick = { errorDialogPlugin = null }) {
                    Text("Close", color = c.accent)
                }
            }
        )
    }

    pendingUninstall?.let { plugin ->
        AlertDialog(
            onDismissRequest = { pendingUninstall = null },
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = { Text("Uninstall plugin?", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Stop \"${plugin.manifest.name}\" v${plugin.manifest.version}, remove its files, encrypted secrets, Keystore alias, cached tools, and plugin-owned skills?",
                    color = c.textMuted,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingUninstall = null
                        onUninstallPlugin(plugin.manifest.id)
                    }
                ) {
                    Text("Uninstall", color = Color(0xFFEF4444), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingUninstall = null }) {
                    Text("Cancel", color = c.textMuted)
                }
            }
        )
    }
    logSheetPresetId?.let { presetId ->
        val preset = OfficialPluginPresets.byId(presetId)
        val state = presetInstallStates[presetId]
        val lines = when (state) {
            is PresetInstallState.Installing -> state.logLines
            is PresetInstallState.Failed -> state.logLines
            else -> emptyList()
        }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { logSheetPresetId = null },
            sheetState = sheetState,
            containerColor = if (c.isDark) Color(0xFF141824) else c.card
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Install Log" + (preset?.let { " · ${it.name}" } ?: ""),
                        color = c.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { logSheetPresetId = null }) {
                        Text("Close", color = c.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (lines.isEmpty()) {
                    Text("No log output yet.", color = c.textMuted, fontSize = 12.sp)
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = lines.joinToString("\n"),
                            color = c.textPrimary.copy(alpha = 0.9f),
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InstalledPluginCard(
    plugin: InstalledPlugin,
    isBusy: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onScopeChange: (chatEnabled: Boolean, taskEnabled: Boolean) -> Unit,
    onTest: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenSecrets: () -> Unit,
    onOpenError: () -> Unit,
    onRequestUninstall: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val m = plugin.manifest
    val healthColor = when (plugin.healthStatus) {
        "connected" -> Color(0xFF10B981)
        "blocked_port", "failed" -> Color(0xFFEF4444)
        else -> c.textMuted
    }
    val healthText = when (plugin.healthStatus) {
        "connected" -> buildString {
            append("Connected")
            if (plugin.protocolVersion.isNotBlank()) append(" · ${plugin.protocolVersion}")
            plugin.verifiedToolCount?.let { append(" · $it tools") }
        }
        "blocked_port" -> "Blocked: opened listening port"
        "failed" -> "Health check failed"
        else -> "Not tested yet"
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.card,
        border = BorderStroke(
            1.dp,
            when {
                plugin.healthStatus == "blocked_port" -> Color(0xFFEF4444).copy(alpha = 0.6f)
                plugin.enabled -> c.accent.copy(alpha = 0.55f)
                else -> c.border
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(m.name, color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${m.id} · v${m.version} · ${plugin.effectiveCommand} stdio",
                        color = c.accent,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = plugin.enabled,
                    enabled = !plugin.manualReviewRequired && plugin.healthStatus != "blocked_port",
                    onCheckedChange = onToggleEnabled
                )
            }

            if (m.description.isNotBlank()) {
                Text(m.description, color = c.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(healthText, color = healthColor, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                if (plugin.envKeyNames.isNotEmpty()) {
                    Text(
                        "· ${plugin.envKeyNames.size} secret(s)",
                        color = c.textMuted,
                        fontSize = 11.sp
                    )
                }
            }

            if (plugin.manualReviewRequired) {
                Text(
                    "Manual Review Required — auto-launch disabled until entrypoint is verified.",
                    color = Color(0xFFF59E0B),
                    fontSize = 11.5.sp
                )
            }

            if (plugin.registeredSkillIds.isNotEmpty()) {
                Text(
                    "Skills: ${plugin.registeredSkillIds.joinToString(", ") { "/$it" }}",
                    color = Color(0xFF10B981),
                    fontSize = 11.5.sp
                )
            }

            // Scope toggles: Chat | Task
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScopeToggleChip(
                    label = "Chat",
                    active = plugin.chatEnabled,
                    onClick = { onScopeChange(!plugin.chatEnabled, plugin.taskEnabled) }
                )
                ScopeToggleChip(
                    label = "Task",
                    active = plugin.taskEnabled,
                    onClick = { onScopeChange(plugin.chatEnabled, !plugin.taskEnabled) }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onTest, enabled = !isBusy) {
                    Text("Test", color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = onOpenTools) {
                    val toolLabel = plugin.verifiedToolCount?.let { "Tools ($it)" }
                        ?: "Tools (${plugin.displayTools.size})"
                    Text(toolLabel, color = c.accent, fontSize = 12.sp)
                }
                IconButton(onClick = onOpenSecrets, modifier = Modifier.size(34.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_lock, "Environment secrets", size = 16.dp, tint = c.textPrimary)
                }
                if (plugin.lastError.isNotBlank()) {
                    TextButton(onClick = onOpenError) {
                        Text("Log", color = Color(0xFFEF4444), fontSize = 12.sp)
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = onRequestUninstall, modifier = Modifier.size(34.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_trash, "Uninstall", size = 16.dp, tint = Color(0xFFEF4444))
                }
            }
        }
    }
}

@Composable
private fun ScopeToggleChip(label: String, active: Boolean, onClick: () -> Unit) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (active) c.accent.copy(alpha = 0.16f) else c.chip,
        border = BorderStroke(1.dp, if (active) c.accent.copy(alpha = 0.7f) else c.border),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = "$label: ${if (active) "ON" else "OFF"}",
            color = if (active) c.accent else c.textMuted,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun PluginSecretsDialog(
    plugin: InstalledPlugin,
    onSave: (key: String, value: String) -> Unit,
    onDelete: (key: String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val context = LocalContext.current
    var keyInput by remember { mutableStateOf("") }
    var valueInput by remember { mutableStateOf("") }

    // Protect secret editor against screenshots while open.
    DisposableEffect(context) {
        val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()
        val window = activity?.window
        val hadSecure = window != null &&
            (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            if (!hadSecure) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = if (c.isDark) Color(0xFF141824) else c.card,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CodeGramSvgIcon(R.drawable.ic_shield_lock, null, size = 18.dp, tint = c.accent)
                Text("${plugin.manifest.name} — Secrets", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Encrypted with a dedicated per-plugin Android Keystore AES-256-GCM key. Stored values are never displayed; enter a replacement to update.",
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp
                )
                if (plugin.envKeyNames.isNotEmpty()) {
                    plugin.envKeyNames.forEach { key ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(c.chip, RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(key, color = c.textPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                Text("••••••••", color = c.textMuted, fontSize = 11.sp)
                            }
                            TextButton(onClick = { onDelete(key) }) {
                                Text("Remove", color = Color(0xFFEF4444), fontSize = 11.5.sp)
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = keyInput,
                    onValueChange = { keyInput = it },
                    label = { Text("Variable name (e.g. API_KEY)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = valueInput,
                    onValueChange = { valueInput = it },
                    label = { Text("Secret value (masked)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val k = keyInput.trim()
                    val v = valueInput
                    if (k.isNotEmpty() && v.isNotEmpty()) {
                        onSave(k, v)
                        keyInput = ""
                        valueInput = ""
                    }
                },
                enabled = keyInput.isNotBlank() && valueInput.isNotEmpty()
            ) {
                Text("Save", color = c.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = c.textMuted)
            }
        }
    )
}
