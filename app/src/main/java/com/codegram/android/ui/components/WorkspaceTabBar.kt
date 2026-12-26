package com.codegram.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.ui.theme.CodeGramThemeTokens

enum class WorkspaceTab(val label: String, val iconRes: Int) {
    CHAT("Chat", R.drawable.ic_sparkle),
    FILES("Files", R.drawable.ic_folder),
    TERMINAL("Terminal", R.drawable.ic_terminal),
    GIT("Git", R.drawable.ic_git_branch),
    PREVIEW("Preview", R.drawable.ic_globe);

    companion object {
        /** Returns ONLY tabs that are real and fully implemented in the current build. */
        fun implementedTabs(
            filesEnabled: Boolean = false,
            gitEnabled: Boolean = false,
            previewEnabled: Boolean = false
        ): List<WorkspaceTab> = buildList {
            add(CHAT)
            if (filesEnabled) add(FILES)
            add(TERMINAL)
            if (gitEnabled) add(GIT)
            if (previewEnabled) add(PREVIEW)
        }
    }
}

/**
 * Compact OLED workspace switcher bar showing ONLY implemented tabs (Phase 1: Chat & Terminal).
 * Switching tabs preserves all chat state, drafts, and live PTY terminal sessions.
 */
@Composable
fun WorkspaceTabBar(
    activeTab: WorkspaceTab,
    terminalTabCount: Int,
    onSelectTab: (WorkspaceTab) -> Unit,
    modifier: Modifier = Modifier,
    visibleTabs: List<WorkspaceTab> = WorkspaceTab.implementedTabs()
) {
    val c = CodeGramThemeTokens.colors
    if (visibleTabs.size < 2) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        visibleTabs.forEach { tab ->
            val selected = tab == activeTab
            val bgColor = if (selected) {
                if (c.isDark) Color(0xFF142142) else c.accent.copy(alpha = 0.14f)
            } else {
                if (c.isDark) Color(0xFF0E1118) else c.chip
            }
            val borderColor = if (selected) c.accent.copy(alpha = 0.65f) else c.border.copy(alpha = 0.6f)
            val contentColor = if (selected) (if (c.isDark) Color.White else c.accent) else c.textMuted

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = bgColor,
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier
                    .pressScaleAnimation(pressedScale = 0.95f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelectTab(tab) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CodeGramSvgIcon(
                        resId = tab.iconRes,
                        contentDescription = tab.label,
                        size = 13.dp,
                        tint = if (selected) c.accent else c.textMuted
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = tab.label,
                        color = contentColor,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                    if (tab == WorkspaceTab.TERMINAL && terminalTabCount > 0) {
                        Spacer(modifier = Modifier.width(5.dp))
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (selected) c.accent else c.borderStrong)
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = terminalTabCount.toString(),
                                color = if (selected) Color.White else c.textPrimary,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}
