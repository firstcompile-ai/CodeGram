package com.codegram.android.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.ui.theme.CodeGramThemeTokens
import java.util.Locale

@Composable
fun CodeGramSvgIcon(
    @DrawableRes resId: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    tint: Color = LocalContentColor.current
) {
    Icon(
        painter = painterResource(id = resId),
        contentDescription = contentDescription,
        modifier = modifier.size(size),
        tint = tint
    )
}

@Composable
fun CgMonogramBadge(
    onClick: (() -> Unit)? = null,
    size: Dp = 34.dp
) {
    val c = CodeGramThemeTokens.colors
    val base = Modifier
        .size(size)
        .clip(CircleShape)
        .background(c.tealBadgeBg)
        .border(1.dp, c.tealBadgeText.copy(alpha = 0.28f), CircleShape)
    val mod = if (onClick != null) base.pressScaleAnimation().clickable(onClick = onClick) else base
    Box(modifier = mod, contentAlignment = Alignment.Center) {
        Text(
            text = "CG",
            color = c.tealBadgeText,
            fontSize = if (size >= 38.dp) 14.sp else 12.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.3.sp
        )
    }
}

@Composable
fun SapphirePillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 52.dp,
    @DrawableRes leadingIcon: Int? = null,
    leadingIconUnspecifiedTint: Boolean = false
) {
    val c = CodeGramThemeTokens.colors
    val bgBrush = if (enabled) {
        Brush.horizontalGradient(listOf(c.ctaFill, c.ctaFillHighlight, c.ctaFill))
    } else {
        Brush.horizontalGradient(listOf(c.ctaDisabled, c.ctaDisabled))
    }
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .pressScaleAnimation(enabled = enabled, interactionSource = interactionSource)
            .clip(RoundedCornerShape(32.dp))
            .background(bgBrush)
            .border(
                width = 1.dp,
                color = if (enabled) c.accent.copy(alpha = 0.45f) else c.border,
                shape = RoundedCornerShape(32.dp)
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (leadingIcon != null) {
                Icon(
                    painter = painterResource(id = leadingIcon),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = if (leadingIconUnspecifiedTint) Color.Unspecified else Color.White
                )
                Spacer(modifier = Modifier.width(10.dp))
            }
            Text(
                text = text,
                color = if (enabled) Color.White else c.textMuted,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun OnboardingProgressHeader(
    step: Int,
    totalSteps: Int = 4,
    showBack: Boolean = false,
    onBack: () -> Unit = {}
) {
    val c = CodeGramThemeTokens.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        if (!showBack) {
            // Exact Step 1 layout: full-width 4-segment bar + left-aligned caption
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (i in 1..totalSteps) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (i <= step) c.accent else c.border)
                    )
                }
            }
            Text(
                text = "Step $step of $totalSteps",
                color = c.textMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
            )
        } else {
            // Exact Steps 2-4 layout: back arrow + centered Step X of 4 + 4-segment bar + hairline
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_back,
                        contentDescription = "Back",
                        tint = c.textPrimary
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Step $step of $totalSteps",
                        color = c.textMuted,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.width(196.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        for (i in 1..totalSteps) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(if (i <= step) c.accent else c.border)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.width(48.dp))
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(c.border.copy(alpha = 0.65f))
            )
        }
    }
}

@Composable
fun ChatTerminalTogglePill(
    isTerminalActive: Boolean,
    onSelectChat: () -> Unit,
    onSelectTerminal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = if (isTerminalActive) c.chip else Color.Transparent,
        border = if (isTerminalActive) BorderStroke(1.dp, c.borderStrong) else null
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val chatBg = if (!isTerminalActive) c.chip else Color.Transparent
            val chatBorder = if (!isTerminalActive) BorderStroke(1.dp, c.borderStrong) else null
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = chatBg,
                border = chatBorder,
                modifier = Modifier.pressScaleAnimation().clickable(onClick = onSelectChat)
            ) {
                Text(
                    text = "Chat",
                    color = if (!isTerminalActive) c.textPrimary else c.textMuted,
                    fontSize = 13.sp,
                    fontWeight = if (!isTerminalActive) FontWeight.Medium else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
            val termBg = if (isTerminalActive) c.canvasTop.copy(alpha = 0.65f) else Color.Transparent
            val termBorder = if (isTerminalActive) BorderStroke(1.dp, c.borderStrong) else null
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = termBg,
                border = termBorder,
                modifier = Modifier.pressScaleAnimation().clickable(onClick = onSelectTerminal)
            ) {
                Text(
                    text = "Terminal",
                    color = if (isTerminalActive) c.textPrimary else c.textMuted,
                    fontSize = 13.sp,
                    fontWeight = if (isTerminalActive) FontWeight.Medium else FontWeight.Normal,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }
    }
}

fun formatMb(bytes: Long): String {
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}

fun formatSpeedMbPerSec(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0.0 MB/s"
    val mbps = bytesPerSec.toDouble() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB/s", mbps)
}

fun formatDurationSec(ms: Long): String {
    return if (ms < 1000L) {
        String.format(Locale.US, "%.1fs", ms / 1000.0)
    } else {
        String.format(Locale.US, "%.1fs", ms / 1000.0)
    }
}
