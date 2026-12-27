package com.codegram.android.ui.chat

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.data.SessionMode
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Gemini-style floating segmented sliding pill toggle (`Chat` | `Task`).
 */
@Composable
fun ChatTaskSlidingPill(
    activeMode: SessionMode,
    onSelectMode: (SessionMode) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val totalWidth = 176.dp
    val halfWidth = 84.dp
    val pillOffset by animateDpAsState(
        targetValue = if (activeMode == SessionMode.CHAT) 0.dp else halfWidth,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "chatTaskSlide"
    )
    val trackBg = if (c.isDark) Color(0xFF121621) else Color(0xFFECEFF6)
    val activePillBg = if (c.isDark) Color(0xFF1C2742) else Color.White
    val activeBorder = if (c.isDark) c.accent.copy(alpha = 0.55f) else c.borderStrong

    Box(
        modifier = modifier
            .width(totalWidth)
            .height(38.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(trackBg)
            .border(1.dp, c.border.copy(alpha = 0.8f), RoundedCornerShape(999.dp))
            .padding(4.dp)
    ) {
        // Spring-animated sliding active pill
        Box(
            modifier = Modifier
                .offset(x = pillOffset)
                .width(halfWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(999.dp))
                .background(activePillBg)
                .border(1.dp, activeBorder, RoundedCornerShape(999.dp))
        )

        Row(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
            SessionMode.entries.forEach { mode ->
                val selected = mode == activeMode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSelectMode(mode) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = mode.label,
                        color = if (selected) c.textPrimary else c.textMuted,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
fun ModeQuickSuggestionRow(
    @DrawableRes iconRes: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (c.isDark) Color(0xFF10141F) else c.card,
        border = BorderStroke(1.dp, c.border.copy(alpha = 0.8f)),
        modifier = modifier
            .fillMaxWidth()
            .pressScaleAnimation(pressedScale = 0.985f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CodeGramSvgIcon(
                resId = iconRes,
                contentDescription = null,
                size = 16.dp,
                tint = c.accent
            )
            Text(
                text = label,
                color = c.textPrimary.copy(alpha = 0.92f),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
