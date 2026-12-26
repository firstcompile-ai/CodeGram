package com.codegram.android.ui.drawer

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.AgentId
import com.codegram.android.data.AppScreen
import com.codegram.android.data.Conversation
import com.codegram.android.data.ConversationFilter
import com.codegram.android.data.InstalledAgent
import com.codegram.android.data.RelativeTimeFormatter
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Flagship Navigation Drawer (ZERO fake "CG" badge, ZERO duplicate buttons):
 *   - New Chat + Search + Filter pills (All | Active | Archived)
 *   - Dedicated per-agent sections (Antigravity CLI, Claude Code, OpenCode)
 *   - Grouped auto-titled chat history (Pinned & Idle / Active) with long-press actions
 *   - Bottom dedicated sections: Terminal, Git & CI, Permissions, MCP & AGENTS.md, Settings
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NavigationDrawerContent(
    searchQuery: String,
    filter: ConversationFilter,
    conversations: List<Conversation>,
    installedAgents: List<InstalledAgent>,
    activeAgentId: AgentId,
    activeTerminalCount: Int = 0,
    onSearchChange: (String) -> Unit,
    onFilterChange: (ConversationFilter) -> Unit,
    onNewChat: () -> Unit,
    onSelectAgent: (AgentId) -> Unit,
    onOpenConversation: (Conversation) -> Unit,
    onConversationLongPress: (Conversation) -> Unit,
    onNavigate: (AppScreen) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val installedIds = installedAgents.map { it.agentId }.toSet()

    val filtered = conversations.filter { conv ->
        val matchesAgent = conv.agentId == activeAgentId
        val matchesFilter = when (filter) {
            ConversationFilter.ALL -> true
            ConversationFilter.ACTIVE -> !conv.archived
            ConversationFilter.ARCHIVED -> conv.archived
        }
        matchesAgent && matchesFilter
    }
    val pinned = filtered.filter { it.pinned }
    val idleOrActive = filtered.filterNot { it.pinned }

    CompositionLocalProvider(LocalContentColor provides c.textPrimary) {
        Surface(
            modifier = Modifier
                .fillMaxHeight()
                .width(316.dp),
            color = c.drawerBg,
            border = BorderStroke(1.dp, c.border.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // + New Chat full-pill button
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = c.userBubble,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .height(44.dp)
                        .pressScaleAnimation(pressedScale = 0.97f)
                        .clickable(onClick = onNewChat)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_plus, null, size = 18.dp, tint = c.textPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("New Chat", color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                    }
                }

                // Search conversations
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .height(42.dp)
                        .background(c.card, RoundedCornerShape(10.dp))
                        .border(1.dp, c.borderStrong.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CodeGramSvgIcon(R.drawable.ic_search, "Search", size = 16.dp, tint = c.textMuted)
                        Spacer(modifier = Modifier.width(9.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text("Search conversations", color = c.textMuted, fontSize = 14.sp)
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = onSearchChange,
                                singleLine = true,
                                textStyle = TextStyle(color = c.textPrimary, fontSize = 14.sp),
                                cursorBrush = SolidColor(c.accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                // Filter pills: All | Active | Archived
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ConversationFilter.entries.forEach { option ->
                        val selected = option == filter
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (selected) c.ctaFill.copy(alpha = 0.45f) else c.chip,
                            border = BorderStroke(1.dp, if (selected) c.accent else c.border),
                            modifier = Modifier
                                .pressScaleAnimation(pressedScale = 0.94f)
                                .clickable { onFilterChange(option) }
                        ) {
                            Text(
                                text = option.label,
                                color = if (selected) c.textPrimary else c.textMuted,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    // Dedicated Per-Agent Sections
                    item {
                        DrawerSectionHeader("AGENTS")
                    }
                    items(AgentId.entries, key = { it.id }) { agent ->
                        val isActive = agent == activeAgentId
                        val isInstalled = agent in installedIds
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isActive) c.ctaFill.copy(alpha = 0.25f) else c.drawerBg,
                            border = if (isActive) BorderStroke(1.dp, c.accent.copy(alpha = 0.65f)) else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                                .pressScaleAnimation(pressedScale = 0.98f)
                                .clickable { onSelectAgent(agent) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                isActive -> c.accent
                                                isInstalled -> c.success
                                                else -> c.borderStrong
                                            }
                                        )
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = agent.displayName,
                                    color = if (isActive) c.textPrimary else c.textMuted,
                                    fontSize = 14.sp,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (isInstalled) "Ready" else "Setup",
                                    color = if (isInstalled) c.success else c.textMuted,
                                    fontSize = 11.5.sp
                                )
                            }
                        }
                    }

                    // Grouped Chat History: Pinned
                    if (pinned.isNotEmpty()) {
                        item {
                            Spacer(modifier = Modifier.height(14.dp))
                            DrawerSectionHeader("PINNED")
                        }
                        items(pinned, key = { "pin-${it.id}" }) { conv ->
                            DrawerConversationRow(
                                conversation = conv,
                                onClick = { onOpenConversation(conv) },
                                onLongPress = { onConversationLongPress(conv) }
                            )
                        }
                    }

                    // Grouped Chat History: Idle / Active
                    item {
                        Spacer(modifier = Modifier.height(14.dp))
                        DrawerSectionHeader("IDLE / ACTIVE")
                    }
                    if (idleOrActive.isEmpty() && pinned.isEmpty()) {
                        item {
                            Text(
                                text = "No conversations for ${activeAgentId.shortHeader}",
                                color = c.textMuted.copy(alpha = 0.72f),
                                fontSize = 13.sp,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    } else {
                        items(idleOrActive, key = { "conv-${it.id}" }) { conv ->
                            DrawerConversationRow(
                                conversation = conv,
                                onClick = { onOpenConversation(conv) },
                                onLongPress = { onConversationLongPress(conv) }
                            )
                        }
                    }

                    item { Spacer(modifier = Modifier.height(12.dp)) }
                }

                // Bottom Dedicated Drawer Sections (zero duplicates)
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    DrawerToolItem(
                        iconRes = R.drawable.ic_terminal,
                        label = "Terminal",
                        trailing = if (activeTerminalCount > 0) "$activeTerminalCount" else null,
                        showActiveDot = activeTerminalCount > 0,
                        onClick = { onNavigate(AppScreen.TERMINAL) }
                    )
                    DrawerToolItem(
                        iconRes = R.drawable.ic_cloud_build,
                        label = "Git & CI",
                        onClick = { onNavigate(AppScreen.GITHUB_BUILDER) }
                    )
                    DrawerToolItem(
                        iconRes = R.drawable.ic_shield_lock,
                        label = "Permissions",
                        onClick = { onNavigate(AppScreen.PERMISSIONS) }
                    )
                    DrawerToolItem(
                        iconRes = R.drawable.ic_plugin_puzzle,
                        label = "MCP & AGENTS.md",
                        onClick = { onNavigate(AppScreen.MCP_PLUGINS) }
                    )
                    DrawerToolItem(
                        iconRes = R.drawable.ic_settings,
                        label = "Settings",
                        onClick = { onNavigate(AppScreen.SETTINGS) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerSectionHeader(text: String) {
    val c = CodeGramThemeTokens.colors
    Text(
        text = text,
        color = c.textMuted,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerConversationRow(
    conversation: Conversation,
    onClick: () -> Unit,
    onLongPress: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val repoSubtitle = conversation.workspacePath.trimEnd('/').substringAfterLast('/')
        .takeIf { it.isNotBlank() && it != "workspace" }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(horizontal = 4.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (conversation.pinned) {
            CodeGramSvgIcon(R.drawable.ic_pin, null, size = 13.dp, tint = c.accent)
            Spacer(modifier = Modifier.width(6.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = conversation.title,
                color = c.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (repoSubtitle != null) {
                Text(
                    text = repoSubtitle,
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = RelativeTimeFormatter.format(conversation.updatedAt),
            color = c.textMuted,
            fontSize = 11.5.sp
        )
    }
}

@Composable
private fun DrawerToolItem(
    @DrawableRes iconRes: Int,
    label: String,
    trailing: String? = null,
    showActiveDot: Boolean = false,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScaleAnimation(pressedScale = 0.98f)
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CodeGramSvgIcon(iconRes, null, size = 19.dp, tint = c.textPrimary.copy(alpha = 0.9f))
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            color = c.textPrimary,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        if (showActiveDot) {
            Box(
                modifier = Modifier
                    .padding(end = 6.dp)
                    .size(7.dp)
                    .background(c.success, CircleShape)
            )
        }
        if (trailing != null) {
            Text(trailing, color = c.success, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}
