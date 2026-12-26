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
import androidx.compose.ui.graphics.Color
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
import com.codegram.android.ui.theme.sapphireCardShimmer

/**
 * Clean Navigation Drawer (ZERO fake "CG" badge, ZERO inline AGENTS block):
 *   - New Chat + Search + Filter pills (All | Active | Archived)
 *   - Premium OLED Recent History cards (PINNED & RECENT) with long-press actions
 *   - Bottom dedicated sections: Terminal, Git & CI, Permissions, MCP Servers, Settings
 *
 * Agent switching lives cleanly in the top Chat header and Settings -> Coding agents.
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
    activeConversationId: String? = null,
    onSearchChange: (String) -> Unit,
    onFilterChange: (ConversationFilter) -> Unit,
    onNewChat: () -> Unit,
    onSelectAgent: (AgentId) -> Unit,
    onOpenConversation: (Conversation) -> Unit,
    onConversationLongPress: (Conversation) -> Unit,
    onNavigate: (AppScreen) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    // Keep unused parameters referenced cleanly so callers remain binary/source compatible.
    @Suppress("UNUSED_EXPRESSION")
    installedAgents
    @Suppress("UNUSED_EXPRESSION")
    activeAgentId
    @Suppress("UNUSED_EXPRESSION")
    onSelectAgent

    val filtered = conversations.filter { conv ->
        when (filter) {
            ConversationFilter.ALL -> true
            ConversationFilter.ACTIVE -> !conv.archived
            ConversationFilter.ARCHIVED -> conv.archived
        }
    }
    val pinned = filtered.filter { it.pinned }
    val recent = filtered.filterNot { it.pinned }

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
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Grouped Chat History: Pinned
                    if (pinned.isNotEmpty()) {
                        item {
                            DrawerSectionHeader("PINNED")
                        }
                        items(pinned, key = { "pin-${it.id}" }) { conv ->
                            DrawerConversationCard(
                                conversation = conv,
                                isSelected = activeConversationId != null && conv.id == activeConversationId,
                                onClick = { onOpenConversation(conv) },
                                onLongPress = { onConversationLongPress(conv) }
                            )
                        }
                        item { Spacer(modifier = Modifier.height(6.dp)) }
                    }

                    // Grouped Chat History: Recent
                    item {
                        DrawerSectionHeader("RECENT")
                    }
                    if (recent.isEmpty() && pinned.isEmpty()) {
                        item {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (c.isDark) Color(0xFF101218) else c.card,
                                border = BorderStroke(1.dp, if (c.isDark) Color(0xFF1A1E2A) else c.border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 22.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        text = if (searchQuery.isNotBlank()) "No matching chats" else "No conversations yet",
                                        color = c.textPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = if (searchQuery.isNotBlank()) "Try a different search or filter." else "Start a new chat to begin coding.",
                                        color = c.textMuted,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    } else {
                        items(recent, key = { "conv-${it.id}" }) { conv ->
                            DrawerConversationCard(
                                conversation = conv,
                                isSelected = activeConversationId != null && conv.id == activeConversationId,
                                onClick = { onOpenConversation(conv) },
                                onLongPress = { onConversationLongPress(conv) }
                            )
                        }
                    }

                    item { Spacer(modifier = Modifier.height(10.dp)) }
                }

                // Bottom Dedicated Drawer Sections (zero duplicates)
                Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    DrawerToolItem(
                        iconRes = R.drawable.ic_folder,
                        label = "Files",
                        onClick = { onNavigate(AppScreen.FILES) }
                    )
                    DrawerToolItem(
                        iconRes = R.drawable.ic_terminal,
                        label = "Terminal",
                        trailing = if (activeTerminalCount > 0) "$activeTerminalCount" else null,
                        showActiveDot = activeTerminalCount > 0,
                        onClick = { onNavigate(AppScreen.TERMINAL) }
                    )
                    DrawerToolItem(
                        iconRes = R.drawable.ic_git_branch,
                        label = "Git Control",
                        onClick = { onNavigate(AppScreen.GIT) }
                    )
                    DrawerToolItem(
                        iconRes = R.drawable.ic_globe,
                        label = "Preview",
                        onClick = { onNavigate(AppScreen.PREVIEW) }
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
                        label = "MCP Servers",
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
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp, start = 2.dp)
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerConversationCard(
    conversation: Conversation,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val cardFill = when {
        isSelected && c.isDark -> Color(0xFF141B2D)
        isSelected -> c.userBubble
        c.isDark -> Color(0xFF101218)
        else -> c.card
    }
    val cardBorder = when {
        isSelected && c.isDark -> Color(0xFF263B6B)
        isSelected -> c.accent.copy(alpha = 0.65f)
        c.isDark -> Color(0xFF1A1E2A)
        else -> c.border
    }
    val repoSubtitle = conversation.workspacePath.trimEnd('/').substringAfterLast('/')
        .takeIf { it.isNotBlank() && it != "workspace" }
    val agentBadgeLabel = when (conversation.agentId) {
        AgentId.AGY -> "Antigravity"
        AgentId.CLAUDE -> "Claude"
        AgentId.OPENCODE -> "OpenCode"
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardFill,
        border = BorderStroke(1.dp, cardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .sapphireCardShimmer(cornerRadius = 14.dp, borderHighlight = isSelected)
            .pressScaleAnimation(pressedScale = 0.96f)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Row 1: bold title + subtle pin SVG + muted right-aligned timestamp
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (conversation.pinned) {
                    CodeGramSvgIcon(R.drawable.ic_pin, "Pinned", size = 12.dp, tint = c.accent)
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = conversation.title,
                    color = c.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = RelativeTimeFormatter.format(conversation.updatedAt),
                    color = c.textMuted,
                    fontSize = 11.5.sp
                )
            }

            // Row 2: compact metadata line (repo/folder icon + name + subtle agent badge)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (repoSubtitle != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_folder, null, size = 12.dp, tint = c.textMuted)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = repoSubtitle,
                            color = c.textMuted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (isSelected) c.accent.copy(alpha = 0.16f) else c.chip,
                    border = BorderStroke(0.5.dp, if (isSelected) c.accent.copy(alpha = 0.45f) else c.border)
                ) {
                    Text(
                        text = agentBadgeLabel,
                        color = if (isSelected) c.accent else c.textMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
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
