package com.codegram.android.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.codegram.android.R
import com.codegram.android.data.ApprovalRequest
import com.codegram.android.data.PermissionPolicyClassifier
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Premium native OLED / Midnight Sapphire Permission Approval Card.
 * Renders exact shell command or file path (never raw JSON dumps) with
 * balanced Deny / Allow once / Always allow pill buttons.
 */
@Composable
fun InlinePermissionCard(
    request: ApprovalRequest,
    onSelectOption: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val haptics = LocalHapticFeedback.current
    val (title, isSensitive) = PermissionPolicyClassifier.classifyTitle(request.toolName, request.command)
    val accentColor = if (isSensitive) Color(0xFFF59E0B) else c.accent
    val cardBg = if (c.isDark) Color(0xFF12151E) else Color(0xFFFFFFFF)
    val previewBg = if (c.isDark) Color(0xFF0B0D14) else c.diffBg
    val iconRes = when {
        isSensitive -> R.drawable.ic_shield_alert
        title.contains("Edit", ignoreCase = true) || title.contains("Read", ignoreCase = true) -> R.drawable.ic_edit
        else -> R.drawable.ic_terminal
    }
    val serverOpts = request.options
    val denyId = serverOpts.firstOrNull {
        it.kind.startsWith("reject", true) || it.kind.startsWith("deny", true) || it.optionId.equals("deny", true)
    }?.optionId ?: "deny"
    val allowOnceId = serverOpts.firstOrNull {
        it.kind.equals("allow_once", true) || it.optionId.equals("allow_once", true)
    }?.optionId ?: serverOpts.firstOrNull {
        it.kind.startsWith("allow", true)
    }?.optionId ?: "allow_once"
    val allowAlwaysId = serverOpts.firstOrNull {
        it.kind.equals("allow_always", true) || it.optionId.equals("allow_always", true)
    }?.optionId ?: "allow_session"

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(18.dp),
        color = cardBg,
        border = BorderStroke(1.dp, accentColor.copy(alpha = if (isSensitive) 0.55f else 0.35f)),
        shadowElevation = 6.dp
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(accentColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    CodeGramSvgIcon(
                        resId = iconRes,
                        contentDescription = null,
                        size = 16.dp,
                        tint = accentColor
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = title,
                    color = c.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = accentColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = if (isSensitive) "Sensitive" else "Review",
                        color = accentColor,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 120.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(previewBg)
                    .border(1.dp, c.border.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = request.command.trim(),
                    color = c.textPrimary,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                )
                if (request.cwd.isNotBlank()) {
                    Text(
                        text = request.cwd,
                        color = c.textMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .pressScaleAnimation(pressedScale = 0.95f)
                        .clip(RoundedCornerShape(19.dp))
                        .border(1.dp, c.borderStrong.copy(alpha = 0.8f), RoundedCornerShape(19.dp))
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectOption(denyId)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Deny",
                        color = c.textMuted,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .pressScaleAnimation(pressedScale = 0.95f)
                        .clip(RoundedCornerShape(19.dp))
                        .background(c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f))
                        .border(1.dp, c.accent.copy(alpha = 0.45f), RoundedCornerShape(19.dp))
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectOption(allowOnceId)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Allow once",
                        color = c.accent,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1.1f)
                        .height(38.dp)
                        .pressScaleAnimation(pressedScale = 0.95f)
                        .clip(RoundedCornerShape(19.dp))
                        .background(if (isSensitive) Color(0xFFD97706) else c.ctaFill)
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectOption(allowAlwaysId)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Always allow",
                        color = Color.White,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Exact 1:1 PreToolUse Command Approval Dialog matching screen-07.png.
 */
@Composable
fun ApprovalDialog(
    request: ApprovalRequest,
    onAllowOnce: () -> Unit,
    onAllowSession: () -> Unit,
    onDeny: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Dialog(
        onDismissRequest = onDeny,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)
    ) {
        CompositionLocalProvider(LocalContentColor provides c.textPrimary) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                shape = RoundedCornerShape(22.dp),
                color = c.card,
                border = BorderStroke(1.dp, c.borderStrong)
            ) {
                Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_shield,
                            contentDescription = null,
                            size = 24.dp,
                            tint = Color.Unspecified
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Approve command",
                            color = c.textPrimary,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "${request.agentName} wants to run a shell command in your workspace.",
                        color = c.textMuted,
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    // Monospace command box
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(c.diffBg)
                            .border(1.dp, c.border, RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = request.command,
                            color = c.textPrimary,
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Directory: ${request.cwd}",
                            color = c.textMuted,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Spacer(modifier = Modifier.height(22.dp))

                    SapphirePillButton(
                        text = "Allow Once",
                        onClick = onAllowOnce,
                        height = 48.dp
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .pressScaleAnimation()
                            .clip(RoundedCornerShape(28.dp))
                            .background(c.userBubble)
                            .clickable(onClick = onAllowSession),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Allow Session",
                            color = c.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .pressScaleAnimation()
                            .clip(RoundedCornerShape(28.dp))
                            .border(1.2.dp, c.danger, RoundedCornerShape(28.dp))
                            .clickable(onClick = onDeny),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Deny",
                            color = c.danger,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}
