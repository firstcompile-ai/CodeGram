package com.codegram.android.ui.drawer

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.AppScreen
import com.codegram.android.data.Conversation
import com.codegram.android.data.ConversationFilter
import com.codegram.android.data.HistoryMenuState
import com.codegram.android.data.MenuHistoryLogic
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Full-screen, single-scroll OLED Menu Overlay inspired by modern Gemini navigation:
 * - Pinned Top Header: bold CodeGram title + Search toggle + Close (X)
 * - ONE unified LazyColumn holding workspace links (Files, Terminal, Git, Preview, More)
 *   AND collapsible, filterable single-line Chat History rows (46dp)
 * - Smooth transparent-to-background bottom gradient fade with floating Settings gear
 *   and accent blue Chat pill button.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NavigationDrawerContent(
    searchQuery: String,
    filter: ConversationFilter,
    conversations: List<Conversation>,
    activeTerminalCount: Int = 0,
    isJarvisActive: Boolean = false,
    activeConversationId: String? = null,
    generatingConversationId: String? = null,
    runningConversationIds: Set<String> = emptySet(),
    draftChatIds: Set<String> = emptySet(),
    onSearchChange: (String) -> Unit,
    onFilterChange: (ConversationFilter) -> Unit,
    onNewChat: () -> Unit,
    onOpenConversation: (Conversation) -> Unit,
    onConversationLongPress: (Conversation) -> Unit,
    onOpenFiles: () -> Unit = {},
    onOpenGit: () -> Unit = {},
    onOpenPreview: () -> Unit = {},
    onNavigate: (AppScreen) -> Unit,
    onClose: () -> Unit = {}
) {
    val c = CodeGramThemeTokens.colors
    val menuBg = if (c.isDark) Color(0xFF000000) else c.canvasTop
    val surfaceElev = if (c.isDark) Color(0xFF141822) else c.card
    val selectedPillBg = if (c.isDark) Color(0xFF141B2D) else c.userBubble

    var menuState by remember { mutableStateOf(HistoryMenuState()) }
    var filterMenuOpen by remember { mutableStateOf(false) }

    // Priority 1 (inside Menu): close inline search bar & clear query before closing the Menu.
    BackHandler(enabled = menuState.searchOpen) {
        menuState = menuState.toggleSearch()
        if (searchQuery.isNotEmpty()) {
            onSearchChange("")
        }
    }

    val filtered = remember(conversations, filter, searchQuery) {
        MenuHistoryLogic.filterConversations(conversations, filter, searchQuery)
    }

    val chevronAngle by animateFloatAsState(
        targetValue = if (menuState.historyExpanded) 90f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "historyChevron"
    )

    CompositionLocalProvider(LocalContentColor provides c.textPrimary) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(menuBg)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // 1. Pinned Top Header: CodeGram title + Search SVG + Close (X) SVG
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "CodeGram",
                        color = c.textPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            menuState = menuState.toggleSearch()
                            if (!menuState.searchOpen && searchQuery.isNotEmpty()) {
                                onSearchChange("")
                            }
                        }
                    ) {
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_search,
                            contentDescription = "Search conversations",
                            size = 22.dp,
                            tint = if (menuState.searchOpen) c.accent else c.textPrimary
                        )
                    }
                    IconButton(onClick = onClose) {
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_close,
                            contentDescription = "Close menu",
                            size = 22.dp,
                            tint = c.textPrimary
                        )
                    }
                }

                // Inline live search bar toggled by the Search icon
                AnimatedVisibility(
                    visible = menuState.searchOpen,
                    enter = expandVertically(tween(180)) + fadeIn(tween(150)),
                    exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                            .height(44.dp)
                            .background(surfaceElev, RoundedCornerShape(22.dp))
                            .border(1.dp, c.border, RoundedCornerShape(22.dp))
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CodeGramSvgIcon(R.drawable.ic_search, null, size = 16.dp, tint = c.textMuted)
                            Spacer(modifier = Modifier.width(10.dp))
                            Box(modifier = Modifier.weight(1f)) {
                                if (searchQuery.isEmpty()) {
                                    Text("Search chats...", color = c.textMuted, fontSize = 14.5.sp)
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
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { onSearchChange("") },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    CodeGramSvgIcon(R.drawable.ic_close, "Clear search", size = 16.dp, tint = c.textMuted)
                                }
                            }
                        }
                    }
                }

                // 2. Single Unified LazyColumn (workspace links + collapsible chat history)
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 104.dp)
                ) {
                    // Section A — Compact Top Workspace Links (clean, borderless rows)
                    item(key = "ws-files") {
                        MenuWorkspaceRow(
                            iconRes = R.drawable.ic_folder,
                            label = "Files",
                            onClick = onOpenFiles
                        )
                    }
                    item(key = "ws-terminal") {
                        MenuWorkspaceRow(
                            iconRes = R.drawable.ic_terminal,
                            label = "Terminal",
                            activeCount = activeTerminalCount,
                            showActiveDot = activeTerminalCount > 0,
                            onClick = { onNavigate(AppScreen.TERMINAL) }
                        )
                    }
                    item(key = "ws-git") {
                        MenuWorkspaceRow(
                            iconRes = R.drawable.ic_git_branch,
                            label = "Git",
                            onClick = onOpenGit
                        )
                    }
                    item(key = "ws-jarvis") {
                        MenuWorkspaceRow(
                            iconRes = R.drawable.ic_jarvis_wave,
                            label = "Jarvis",
                            showActiveDot = isJarvisActive,
                            onClick = { onNavigate(AppScreen.JARVIS_LIVE) }
                        )
                    }
                    item(key = "ws-more") {
                        Column {
                            MenuWorkspaceRow(
                                iconRes = R.drawable.ic_more_horiz,
                                label = "More",
                                trailingChevronExpanded = menuState.moreExpanded,
                                onClick = { menuState = menuState.toggleMore() }
                            )
                            AnimatedVisibility(
                                visible = menuState.moreExpanded,
                                enter = expandVertically(tween(180)) + fadeIn(tween(150)),
                                exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp)
                                ) {
                                    MenuWorkspaceRow(
                                        iconRes = R.drawable.ic_cloud_build,
                                        label = "Git & CI",
                                        compact = true,
                                        onClick = { onNavigate(AppScreen.GITHUB_BUILDER) }
                                    )
                                    MenuWorkspaceRow(
                                        iconRes = R.drawable.ic_shield_lock,
                                        label = "Permissions",
                                        compact = true,
                                        onClick = { onNavigate(AppScreen.PERMISSIONS) }
                                    )
                                    MenuWorkspaceRow(
                                        iconRes = R.drawable.ic_plugin_puzzle,
                                        label = "MCP Servers",
                                        compact = true,
                                        onClick = { onNavigate(AppScreen.MCP_PLUGINS) }
                                    )
                                    MenuWorkspaceRow(
                                        iconRes = R.drawable.ic_usage_chart,
                                        label = "Usage",
                                        compact = true,
                                        onClick = { onNavigate(AppScreen.SETTINGS_USAGE) }
                                    )
                                }
                            }
                        }
                    }

                    // Subtle spacer separating workspace links from chat history
                    item(key = "history-spacer") {
                        Spacer(modifier = Modifier.height(14.dp))
                    }

                    // Section B — Collapsible Chat History Header ("All" + Filter Funnel Icon)
                    item(key = "history-header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { menuState = menuState.toggleHistory() }
                                    .padding(vertical = 8.dp, horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = filter.label,
                                    color = c.textMuted,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.2.sp
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                CodeGramSvgIcon(
                                    resId = R.drawable.ic_chevron_right,
                                    contentDescription = if (menuState.historyExpanded) "Collapse history" else "Expand history",
                                    size = 15.dp,
                                    tint = c.textMuted,
                                    modifier = Modifier.rotate(chevronAngle)
                                )
                            }

                            Box {
                                IconButton(
                                    onClick = { filterMenuOpen = true },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    CodeGramSvgIcon(
                                        resId = R.drawable.ic_filter,
                                        contentDescription = "Filter conversations",
                                        size = 18.dp,
                                        tint = if (filter != ConversationFilter.ALL) c.accent else c.textMuted
                                    )
                                }
                                DropdownMenu(
                                    expanded = filterMenuOpen,
                                    onDismissRequest = { filterMenuOpen = false },
                                    containerColor = surfaceElev
                                ) {
                                    ConversationFilter.entries.forEach { option ->
                                        val selected = option == filter
                                        DropdownMenuItem(
                                            text = {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Text(
                                                        text = option.label,
                                                        color = if (selected) c.accent else c.textPrimary,
                                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                        fontSize = 14.sp
                                                    )
                                                    if (selected) {
                                                        CodeGramSvgIcon(R.drawable.ic_check, null, size = 15.dp, tint = c.accent)
                                                    }
                                                }
                                            },
                                            onClick = {
                                                filterMenuOpen = false
                                                onFilterChange(option)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Section C — High-Density Clean Chat History Rows (46dp single-line)
                    if (menuState.historyExpanded) {
                        if (filtered.isEmpty()) {
                            item(key = "history-empty") {
                                Text(
                                    text = if (searchQuery.isNotBlank()) "No matching chats" else "No conversations yet",
                                    color = c.textMuted,
                                    fontSize = 13.5.sp,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)
                                )
                            }
                        } else {
                            items(filtered, key = { "conv-${it.id}" }) { conv ->
                                val isSelected = activeConversationId != null && conv.id == activeConversationId
                                val isRunningTurn = conv.id in runningConversationIds ||
                                    (generatingConversationId != null && conv.id == generatingConversationId)
                                MenuConversationRow(
                                    conversation = conv,
                                    isSelected = isSelected,
                                    isRunning = isRunningTurn,
                                    hasDraft = conv.id in draftChatIds,
                                    selectedBg = selectedPillBg,
                                    onClick = { onOpenConversation(conv) },
                                    onLongPress = { onConversationLongPress(conv) }
                                )
                            }
                        }
                    }
                }
            }

            // 3. Floating Bottom Bar with Smooth Transparent-to-Background Gradient Fade
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.45f to menuBg.copy(alpha = 0.86f),
                            1.0f to menuBg
                        )
                    )
                    .padding(horizontal = 20.dp, vertical = 16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Bottom-Left: 48dp Circular Settings Gear Button
                    Surface(
                        shape = CircleShape,
                        color = surfaceElev,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier
                            .size(48.dp)
                            .pressScaleAnimation(pressedScale = 0.92f)
                            .clip(CircleShape)
                            .clickable { onNavigate(AppScreen.SETTINGS) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_settings,
                                contentDescription = "Settings",
                                size = 21.dp,
                                tint = c.textPrimary
                            )
                        }
                    }

                    // Bottom-Right: Accent Blue Pill "Chat" Button
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = c.accent,
                        modifier = Modifier
                            .height(48.dp)
                            .pressScaleAnimation(pressedScale = 0.94f)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onNewChat)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CodeGramSvgIcon(
                                resId = R.drawable.ic_new_chat,
                                contentDescription = null,
                                size = 19.dp,
                                tint = Color.White
                            )
                            Text(
                                text = "Chat",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuWorkspaceRow(
    @DrawableRes iconRes: Int,
    label: String,
    activeCount: Int = 0,
    showActiveDot: Boolean = false,
    compact: Boolean = false,
    trailingChevronExpanded: Boolean? = null,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val rowHeight = if (compact) 42.dp else 48.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight)
            .clip(RoundedCornerShape(12.dp))
            .pressScaleAnimation(pressedScale = 0.985f)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CodeGramSvgIcon(
            resId = iconRes,
            contentDescription = null,
            size = if (compact) 18.dp else 20.dp,
            tint = if (compact) c.textMuted else c.textPrimary.copy(alpha = 0.92f)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = label,
            color = if (compact) c.textPrimary.copy(alpha = 0.88f) else c.textPrimary,
            fontSize = if (compact) 14.5.sp else 15.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (showActiveDot) {
            Box(
                modifier = Modifier
                    .padding(end = 6.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF10B981))
            )
        }
        if (activeCount > 0) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xFF10B981).copy(alpha = 0.16f),
                border = BorderStroke(1.dp, Color(0xFF10B981).copy(alpha = 0.45f))
            ) {
                Text(
                    text = "$activeCount",
                    color = Color(0xFF10B981),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp)
                )
            }
        }
        if (trailingChevronExpanded != null) {
            val angle by animateFloatAsState(
                targetValue = if (trailingChevronExpanded) 90f else 0f,
                animationSpec = tween(durationMillis = 160),
                label = "moreChevron"
            )
            CodeGramSvgIcon(
                resId = R.drawable.ic_chevron_right,
                contentDescription = null,
                size = 15.dp,
                tint = c.textMuted,
                modifier = Modifier.rotate(angle)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MenuConversationRow(
    conversation: Conversation,
    isSelected: Boolean,
    isRunning: Boolean,
    hasDraft: Boolean = false,
    selectedBg: Color,
    onClick: () -> Unit,
    onLongPress: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) selectedBg else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (conversation.pinned) {
            CodeGramSvgIcon(
                resId = R.drawable.ic_pin,
                contentDescription = "Pinned",
                size = 13.dp,
                tint = if (isSelected) c.accent else c.textMuted
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = conversation.title,
            color = if (isSelected) c.textPrimary else c.textPrimary.copy(alpha = 0.88f),
            fontSize = 15.sp,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (hasDraft) {
            Spacer(modifier = Modifier.width(6.dp))
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (c.isDark) Color(0xFF1F2A3E) else Color(0xFFFEF3C7),
                border = BorderStroke(1.dp, if (c.isDark) Color(0xFF33476A) else Color(0xFFF59E0B).copy(alpha = 0.4f))
            ) {
                Text(
                    text = "Draft",
                    color = if (c.isDark) Color(0xFF93C5FD) else Color(0xFFB45309),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    maxLines = 1
                )
            }
        }
        if (conversation.sessionMode == com.codegram.android.data.SessionMode.TASK) {
            Spacer(modifier = Modifier.width(6.dp))
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = c.accent.copy(alpha = if (c.isDark) 0.16f else 0.11f),
                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.35f))
            ) {
                Text(
                    text = "Task",
                    color = c.accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    maxLines = 1
                )
            }
        }
        if (isRunning) {
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(c.accent)
            )
        }
    }
}
