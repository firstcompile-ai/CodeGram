package com.codegram.android.ui.drawer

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
import com.codegram.android.ui.components.CgMonogramBadge
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

@Composable
fun NavigationDrawerContent(
    searchQuery: String,
    conversations: List<Conversation>,
    installedCount: Int,
    activeAgentId: AgentId,
    activeTerminalCount: Int = 0,
    workspaceFolderName: String = "workspace",
    onSearchChange: (String) -> Unit,
    onNewChat: () -> Unit,
    onOpenConversation: (Conversation) -> Unit,
    onOpenFolderPicker: () -> Unit = {},
    onNavigate: (AppScreen) -> Unit
) {
    val c = CodeGramThemeTokens.colors

    CompositionLocalProvider(LocalContentColor provides c.textPrimary) {
        Surface(
            modifier = Modifier
                .fillMaxHeight()
                .width(310.dp),
            color = c.drawerBg,
            border = BorderStroke(1.dp, c.border.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Search chats input matching screen-08.png
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp)
                        .height(44.dp)
                        .background(c.card, RoundedCornerShape(10.dp))
                        .border(1.dp, c.borderStrong.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_search,
                            contentDescription = "Search",
                            size = 18.dp,
                            tint = c.textMuted
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = "Search chats...",
                                    color = c.textMuted,
                                    fontSize = 14.5.sp
                                )
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = onSearchChange,
                                singleLine = true,
                                textStyle = TextStyle(color = c.textPrimary, fontSize = 14.5.sp),
                                cursorBrush = SolidColor(c.accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                // + New Chat full-pill button
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = c.userBubble,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .height(46.dp)
                        .clickable(onClick = onNewChat)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_plus,
                            contentDescription = null,
                            size = 18.dp,
                            tint = c.textPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "New Chat",
                            color = c.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                ) {
                    item {
                        Text(
                            text = "RECENT",
                            color = c.textMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.8.sp,
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                    }

                    if (conversations.isEmpty()) {
                        item {
                            Text(
                                text = "No conversations yet",
                                color = c.textMuted.copy(alpha = 0.72f),
                                fontSize = 13.5.sp,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    } else {
                        items(conversations.take(6), key = { it.id }) { conv ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenConversation(conv) }
                                    .padding(vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = conv.title,
                                    color = c.textPrimary,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = c.chip,
                                    border = BorderStroke(1.dp, c.border)
                                ) {
                                    Text(
                                        text = conv.agentId.id,
                                        color = c.textMuted,
                                        fontSize = 11.5.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(14.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(c.border)
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Text(
                            text = "WORKSPACE",
                            color = c.textMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.8.sp,
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                    }

                    item {
                        DrawerWorkspaceItem(
                            iconRes = R.drawable.ic_terminal,
                            label = "Terminal",
                            trailing = if (activeTerminalCount > 0) "$activeTerminalCount active" else null,
                            showActiveDot = activeTerminalCount > 0,
                            onClick = { onNavigate(AppScreen.TERMINAL) }
                        )
                        DrawerWorkspaceItem(
                            iconRes = R.drawable.ic_file_code,
                            label = "Project Folder",
                            trailing = workspaceFolderName,
                            onClick = onOpenFolderPicker
                        )
                        DrawerWorkspaceItem(
                            iconRes = R.drawable.ic_bot_agents,
                            label = "Agents Manager",
                            trailing = "$installedCount installed",
                            onClick = { onNavigate(AppScreen.AGENTS_MANAGER) }
                        )
                        DrawerWorkspaceItem(
                            iconRes = R.drawable.ic_cloud_build,
                            label = "GitHub Cloud Builder",
                            onClick = { onNavigate(AppScreen.GITHUB_BUILDER) }
                        )
                        DrawerWorkspaceItem(
                            iconRes = R.drawable.ic_plugin_puzzle,
                            label = "MCP & Plugins",
                            onClick = { onNavigate(AppScreen.MCP_PLUGINS) }
                        )
                        DrawerWorkspaceItem(
                            iconRes = R.drawable.ic_shield_lock,
                            label = "Permissions",
                            onClick = { onNavigate(AppScreen.PERMISSIONS) }
                        )
                        DrawerWorkspaceItem(
                            iconRes = R.drawable.ic_settings,
                            label = "Settings",
                            onClick = { onNavigate(AppScreen.SETTINGS) }
                        )
                    }
                }

                // Bottom footer anchored with hairline divider
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(c.border)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onNavigate(AppScreen.SETTINGS) }
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CgMonogramBadge(size = 38.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "CodeGram",
                            color = c.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${activeAgentId.displayName} active",
                            color = c.textMuted,
                            fontSize = 12.5.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerWorkspaceItem(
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
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CodeGramSvgIcon(
            resId = iconRes,
            contentDescription = null,
            size = 21.dp,
            tint = c.textPrimary.copy(alpha = 0.9f)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = label,
            color = c.textPrimary,
            fontSize = 15.sp,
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
            Text(
                text = trailing,
                color = if (showActiveDot) c.success else c.textMuted,
                fontSize = 12.5.sp
            )
        }
    }
}
