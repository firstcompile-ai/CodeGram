package com.codegram.android.ui.settings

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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.InstalledPlugin
import com.codegram.android.data.PluginToolItem
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

@Composable
fun PluginsManagerScreen(
    plugins: List<InstalledPlugin>,
    cliTools: List<PluginToolItem>,
    isBusy: Boolean,
    errorMessage: String,
    isGitHubConnected: Boolean,
    onInstallZip: () -> Unit,
    onToggleEnabled: (String, Boolean) -> Unit,
    onProbePlugin: (InstalledPlugin) -> Unit,
    onUninstallPlugin: (String) -> Unit,
    onConnectGitHub: () -> Unit,
    onRefresh: () -> Unit,
    onOpenTerminal: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var selectedTab by remember { mutableIntStateOf(0) }
    var toolsDialogPlugin by remember { mutableStateOf<InstalledPlugin?>(null) }
    var errorDialogPlugin by remember { mutableStateOf<InstalledPlugin?>(null) }
    var pendingUninstall by remember { mutableStateOf<InstalledPlugin?>(null) }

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
                    .padding(18.dp),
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
                    SapphirePillButton(
                        text = "Install Plugin ZIP (manifest.json)",
                        onClick = onInstallZip,
                        height = 44.dp
                    )

                    if (errorMessage.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFFEF4444).copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                errorMessage,
                                color = Color(0xFFEF4444),
                                fontSize = 12.5.sp,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    Text(
                        text = "Zero localhost ports: enabled plugins run only as stdio MCP child processes (node/python3) during active turns. Disabled plugins consume 0 MB RAM.",
                        color = c.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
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
                                Text("No plugins installed", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "Install a plugin ZIP with manifest.json (node or python3 stdio entry). Optional skills/ folders auto-register into Skills.",
                                    color = c.textMuted,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                    } else {
                        plugins.forEach { plugin ->
                            val m = plugin.manifest
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = c.card,
                                border = BorderStroke(1.dp, if (plugin.enabled) c.accent.copy(alpha = 0.5f) else c.border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(m.name, color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                "${m.id} · v${m.version} · ${m.runtime} stdio",
                                                color = c.accent,
                                                fontSize = 11.5.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                        Switch(
                                            checked = plugin.enabled,
                                            onCheckedChange = { onToggleEnabled(m.id, it) }
                                        )
                                    }
                                    if (m.description.isNotBlank()) {
                                        Text(m.description, color = c.textMuted, fontSize = 12.5.sp, lineHeight = 17.sp)
                                    }
                                    if (plugin.registeredSkillIds.isNotEmpty()) {
                                        Text(
                                            "Bundled skills: ${plugin.registeredSkillIds.joinToString(", ") { "/$it" }}",
                                            color = Color(0xFF10B981),
                                            fontSize = 11.5.sp
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        TextButton(onClick = { toolsDialogPlugin = plugin }) {
                                            Text("Tools (${m.mcpTools.size})", color = c.accent, fontSize = 12.sp)
                                        }
                                        TextButton(onClick = { onProbePlugin(plugin) }, enabled = !isBusy) {
                                            Text("Probe", color = c.textPrimary, fontSize = 12.sp)
                                        }
                                        if (plugin.lastError.isNotBlank()) {
                                            TextButton(onClick = { errorDialogPlugin = plugin }) {
                                                Text("Error Log", color = Color(0xFFEF4444), fontSize = 12.sp)
                                            }
                                        }
                                        Spacer(modifier = Modifier.weight(1f))
                                        IconButton(
                                            onClick = { pendingUninstall = plugin },
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            CodeGramSvgIcon(R.drawable.ic_trash, "Uninstall", size = 16.dp, tint = Color(0xFFEF4444))
                                        }
                                    }
                                }
                            }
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

    toolsDialogPlugin?.let { plugin ->
        AlertDialog(
            onDismissRequest = { toolsDialogPlugin = null },
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = { Text("${plugin.manifest.name} — Tools & Schema", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (plugin.manifest.mcpTools.isEmpty()) {
                        Text("No static mcp_tools declared in manifest.json.", color = c.textMuted, fontSize = 12.5.sp)
                    } else {
                        plugin.manifest.mcpTools.forEach { t ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(t.name, color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                                if (t.description.isNotBlank()) {
                                    Text(t.description, color = c.textMuted, fontSize = 12.sp)
                                }
                                Text(t.inputSchemaJson, color = c.textPrimary.copy(alpha = 0.85f), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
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
                    "Remove \"${plugin.manifest.name}\" v${plugin.manifest.version} and any bundled plugin skills?",
                    color = c.textMuted,
                    fontSize = 13.5.sp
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
}
