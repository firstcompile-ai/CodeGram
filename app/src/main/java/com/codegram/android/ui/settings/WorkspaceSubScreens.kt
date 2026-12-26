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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.agents.AgentRegistry
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgentInstallProgress
import com.codegram.android.data.ApprovalPolicy
import com.codegram.android.data.ApprovalRule
import com.codegram.android.data.InstalledAgent
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

@Composable
internal fun SubScreenHeader(title: String, onBack: () -> Unit) {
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
        Text(text = title, color = c.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
}

@Composable
fun AgentsManagerScreen(
    installedAgents: List<InstalledAgent>,
    activeAgentId: AgentId,
    installProgress: Map<AgentId, AgentInstallProgress>,
    onBack: () -> Unit,
    onInstall: (AgentId) -> Unit,
    onSetActive: (AgentId) -> Unit,
    onRemove: (AgentId) -> Unit,
    onSignInAgent: (AgentId) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val installedMap = installedAgents.associateBy { it.agentId }

    AmbientGlowBackground {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            SubScreenHeader(title = "Agents Manager", onBack = onBack)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                AgentRegistry.all.forEach { spec ->
                    val installed = installedMap[spec.id]
                    val progress = installProgress[spec.id]
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = c.card,
                        border = BorderStroke(
                            if (installed != null && spec.id == activeAgentId) 1.4.dp else 1.dp,
                            if (installed != null && spec.id == activeAgentId) c.accent else c.border
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(spec.id.displayName, color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = installed?.version ?: spec.subtitle,
                                        color = if (installed != null) c.success else c.textMuted,
                                        fontSize = 12.5.sp
                                    )
                                }
                                if (progress?.running == true) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = c.accent, strokeWidth = 2.dp)
                                }
                            }

                            if (progress?.error != null) {
                                Text(progress.error, color = c.danger, fontSize = 12.sp)
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (installed == null) {
                                    SapphirePillButton(
                                        text = "Download & Verify",
                                        onClick = { onInstall(spec.id) },
                                        enabled = progress?.running != true,
                                        height = 42.dp
                                    )
                                } else {
                                    if (spec.id != activeAgentId) {
                                        Surface(
                                            shape = RoundedCornerShape(20.dp),
                                            color = c.ctaFill,
                                            modifier = Modifier.clickable { onSetActive(spec.id) }
                                        ) {
                                            Text("Set Active", color = c.textPrimary, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                                        }
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = c.userBubble,
                                        modifier = Modifier.clickable { onSignInAgent(spec.id) }
                                    ) {
                                        Text("Auth", color = c.textPrimary, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = c.userBubble,
                                        modifier = Modifier.clickable { onInstall(spec.id) }
                                    ) {
                                        Text("Update", color = c.textPrimary, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        border = BorderStroke(1.dp, c.danger),
                                        color = c.card,
                                        modifier = Modifier.clickable { onRemove(spec.id) }
                                    ) {
                                        Text("Remove", color = c.danger, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                                    }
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
