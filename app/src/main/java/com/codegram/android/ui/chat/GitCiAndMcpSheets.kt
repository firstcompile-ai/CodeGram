package com.codegram.android.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.GitHubAuthUiState
import com.codegram.android.data.GitHubRestClient
import com.codegram.android.data.GitStatusEntry
import com.codegram.android.data.McpServerEntry
import com.codegram.android.data.WorkflowRun
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.GitHubAuthCard
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.sapphireCardShimmer
import com.codegram.android.ui.theme.sapphireTextShimmer

/**
 * Git & GitHub Actions Bottom Sheet (Drawer -> "Git & CI").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitCiBottomSheet(
    hasProject: Boolean,
    projectLabel: String,
    activeBranch: String,
    repoSlug: String,
    changedFiles: List<GitStatusEntry>,
    ciRuns: List<WorkflowRun>,
    isLoading: Boolean,
    errorMessage: String?,
    githubAuthState: GitHubAuthUiState = GitHubAuthUiState(),
    onStartGitHubDeviceFlow: () -> Unit = {},
    onCancelGitHubDeviceFlow: () -> Unit = {},
    onOpenGitHubUrl: (String) -> Unit = {},
    onSaveGitHubPat: (String) -> Unit = {},
    onDisconnectGitHub: () -> Unit = {},
    onOpenBranchSwitcher: () -> Unit,
    onOpenProjectPicker: () -> Unit,
    onPreviewDiff: (String) -> Unit,
    onRefresh: () -> Unit,
    onOpenTerminal: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (c.isDark) Color(0xFF11131A) else c.card,
        contentColor = c.textPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SheetHeaderRow(
                title = "Git & CI",
                subtitle = if (hasProject) projectLabel else "No project selected",
                onClose = onDismiss
            )

            GitHubAuthCard(
                authState = githubAuthState,
                onStartDeviceFlow = onStartGitHubDeviceFlow,
                onCancelDeviceFlow = onCancelGitHubDeviceFlow,
                onOpenVerificationUrl = onOpenGitHubUrl,
                onSavePat = onSaveGitHubPat,
                onDisconnect = onDisconnectGitHub
            )

            if (!hasProject) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_git_branch, null, size = 28.dp, tint = c.textMuted)
                        Text("No active project", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Select or clone a repository to view git status, diffs, and GitHub Actions CI runs.",
                            color = c.textMuted,
                            fontSize = 12.5.sp
                        )
                        SapphirePillButton(
                            text = "Select Project",
                            onClick = {
                                onDismiss()
                                onOpenProjectPicker()
                            },
                            height = 44.dp
                        )
                    }
                }
            } else {
                // Active branch card + Refresh + Open in Terminal
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressScaleAnimation(pressedScale = 0.98f)
                        .clickable {
                            onDismiss()
                            onOpenBranchSwitcher()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_git_branch, null, size = 18.dp, tint = c.accent)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Active branch", color = c.textMuted, fontSize = 11.sp)
                            Text(activeBranch, color = c.textPrimary, fontSize = 14.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                        }
                        Text("Switch", color = c.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                // Changed files (git status --short)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("CHANGED FILES (${changedFiles.size})", color = c.textMuted, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable(enabled = !isLoading, onClick = onRefresh)
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(13.dp), color = c.accent, strokeWidth = 2.dp)
                        } else {
                            CodeGramSvgIcon(R.drawable.ic_refresh, "Refresh", size = 14.dp, tint = c.accent)
                        }
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Refresh", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }

                if (changedFiles.isEmpty()) {
                    Text("Working tree clean.", color = c.textMuted, fontSize = 13.sp)
                } else {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            changedFiles.forEachIndexed { idx, entry ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .pressScaleAnimation(pressedScale = 0.98f)
                                        .clickable { onPreviewDiff(entry.path) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (entry.code.contains("D")) c.danger.copy(alpha = 0.16f) else c.accent.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = entry.code,
                                            color = if (entry.code.contains("D")) c.danger else c.accent,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = entry.path,
                                        color = c.textPrimary,
                                        fontSize = 13.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    CodeGramSvgIcon(R.drawable.ic_chevron_right, null, size = 15.dp, tint = c.textMuted)
                                }
                                if (idx < changedFiles.lastIndex) {
                                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
                                }
                            }
                        }
                    }
                }

                // GitHub Actions CI Runs
                Text("GITHUB ACTIONS RUNS", color = c.textMuted, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp)
                if (!errorMessage.isNullOrBlank()) {
                    Text(errorMessage, color = c.danger, fontSize = 12.sp)
                }
                if (repoSlug.isBlank()) {
                    Text("No GitHub origin remote detected for CI runs.", color = c.textMuted, fontSize = 13.sp)
                } else if (ciRuns.isEmpty() && !isLoading) {
                    Text("No recent workflow runs found.", color = c.textMuted, fontSize = 13.sp)
                } else if (ciRuns.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            ciRuns.forEachIndexed { idx, run ->
                                val dotColor = when {
                                    run.status != "completed" -> c.accent
                                    run.conclusion == "success" -> c.success
                                    else -> c.danger
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(dotColor))
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = run.name,
                                            color = c.textPrimary,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${run.headSha} · ${run.headBranch} · ${run.conclusion.ifBlank { run.status }}",
                                            color = c.textMuted,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = GitHubRestClient.formatDuration(run.durationSec),
                                        color = c.textMuted,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                if (idx < ciRuns.lastIndex) {
                                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
                                }
                            }
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.chip,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressScaleAnimation(pressedScale = 0.98f)
                        .clickable {
                            onDismiss()
                            onOpenTerminal()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_terminal, null, size = 17.dp, tint = c.accent)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Open in Terminal", color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

/**
 * Real MCP Servers Bottom Sheet (Drawer -> "MCP Servers"):
 *   - Supports stdio (command, args, env) and sse / streamable-http (URL, headers).
 *   - Persists directly into real CLI MCP JSON config inside PRoot Auth Vault.
 *   - Real "Test" probe executes MCP initialize + tools/list inside PRoot.
 *   - STRICTLY ZERO AGENTS.md tab, ZERO GitHub MCP.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun McpAgentsBottomSheet(
    agentsMdExists: Boolean = false,
    agentsMdContent: String = "",
    isSavingAgentsMd: Boolean = false,
    agentsMdSavedFlash: Boolean = false,
    mcpServers: List<McpServerEntry>,
    mcpConfigPath: String,
    mcpProbeStatuses: Map<String, String> = emptyMap(),
    onCreateAgentsMd: () -> Unit = {},
    onSaveAgentsMd: (String) -> Unit = {},
    onToggleMcpServer: (McpServerEntry, Boolean) -> Unit,
    onAddOrUpdateMcpServer: (McpServerEntry) -> Unit = {},
    onDeleteMcpServer: (McpServerEntry) -> Unit = {},
    onTestMcpServer: (McpServerEntry) -> Unit = {},
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showForm by remember { mutableStateOf(false) }
    var editingName by remember { mutableStateOf("") }
    var transport by remember { mutableStateOf("stdio") }
    var commandOrUrl by remember { mutableStateOf("") }
    var argsText by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = if (c.isDark) Color(0xFF11131A) else c.card,
        contentColor = c.textPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SheetHeaderRow(
                title = "MCP Servers",
                subtitle = if (mcpConfigPath.isNotBlank()) mcpConfigPath else "Real stdio & HTTP/SSE servers",
                onClose = onDismiss
            )

            if (showForm) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Add / Edit MCP Server", color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("stdio", "streamable-http", "sse").forEach { mode ->
                                val active = transport == mode
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (active) c.ctaFill.copy(alpha = 0.45f) else c.chip,
                                    border = BorderStroke(1.dp, if (active) c.accent else c.border),
                                    modifier = Modifier.clickable { transport = mode }
                                ) {
                                    Text(
                                        mode,
                                        color = if (active) c.textPrimary else c.textMuted,
                                        fontSize = 11.5.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                        SheetTextInput(value = editingName, placeholder = "Server name (e.g. filesystem)", onValueChange = { editingName = it })
                        SheetTextInput(
                            value = commandOrUrl,
                            placeholder = if (transport == "stdio") "Command (e.g. npx or python3)" else "https://example.com/mcp",
                            onValueChange = { commandOrUrl = it }
                        )
                        if (transport == "stdio") {
                            SheetTextInput(value = argsText, placeholder = "Args (space-separated)", onValueChange = { argsText = it })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = c.chip,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .clickable { showForm = false }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("Cancel", color = c.textPrimary, fontSize = 13.5.sp)
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = c.ctaFill,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .clickable(enabled = editingName.isNotBlank() && commandOrUrl.isNotBlank()) {
                                        val entry = McpServerEntry(
                                            name = editingName.trim(),
                                            command = commandOrUrl.trim(),
                                            enabled = true,
                                            configPath = mcpConfigPath.ifBlank { "/root/.agy/mcp.json" },
                                            transport = transport,
                                            args = argsText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                                        )
                                        onAddOrUpdateMcpServer(entry)
                                        editingName = ""
                                        commandOrUrl = ""
                                        argsText = ""
                                        showForm = false
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("Save", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            } else {
                SapphirePillButton(
                    text = "Add MCP Server",
                    leadingIcon = R.drawable.ic_plus,
                    onClick = {
                        editingName = ""
                        commandOrUrl = ""
                        argsText = ""
                        transport = "stdio"
                        showForm = true
                    },
                    height = 44.dp
                )
            }

            if (mcpServers.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No MCP servers configured yet. Tap Add MCP Server to configure real stdio or HTTP/SSE tools.",
                        color = c.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .sapphireCardShimmer(cornerRadius = 14.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        mcpServers.forEachIndexed { idx, server ->
                            val probeStatus = mcpProbeStatuses[server.name]
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(server.name, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            text = "${server.transport} · ${server.command}${if (server.args.isNotEmpty()) " " + server.args.joinToString(" ") else ""}",
                                            color = c.textMuted,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Switch(
                                        checked = server.enabled,
                                        onCheckedChange = { checked -> onToggleMcpServer(server, checked) }
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "Test / List Tools",
                                        color = c.accent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.clickable { onTestMcpServer(server) }
                                    )
                                    Text(
                                        "Edit",
                                        color = c.textPrimary,
                                        fontSize = 12.sp,
                                        modifier = Modifier.clickable {
                                            editingName = server.name
                                            commandOrUrl = server.command
                                            transport = server.transport
                                            argsText = server.args.joinToString(" ")
                                            showForm = true
                                        }
                                    )
                                    Text(
                                        "Delete",
                                        color = c.danger,
                                        fontSize = 12.sp,
                                        modifier = Modifier.clickable { onDeleteMcpServer(server) }
                                    )
                                }
                                if (!probeStatus.isNullOrBlank()) {
                                    Text(
                                        text = probeStatus,
                                        color = if (probeStatus.startsWith("Error")) c.danger else c.success,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = if (probeStatus.startsWith("Testing")) Modifier.sapphireTextShimmer() else Modifier
                                    )
                                }
                            }
                            if (idx < mcpServers.lastIndex) {
                                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
                            }
                        }
                    }
                }
            }
        }
    }
}
