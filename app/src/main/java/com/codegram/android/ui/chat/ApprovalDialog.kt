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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.codegram.android.R
import com.codegram.android.data.ApprovalRequest
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Inline permission card anchored inside Chat so pending ACP requests survive
 * screen/tab changes and render the exact options the server sent.
 */
@Composable
fun InlinePermissionCard(
    request: ApprovalRequest,
    onSelectOption: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        color = c.card,
        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.65f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CodeGramSvgIcon(
                    resId = R.drawable.ic_shield,
                    contentDescription = null,
                    size = 18.dp,
                    tint = c.accent
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (request.toolName.isNotBlank()) "Allow ${request.toolName}?" else "Permission required",
                    color = c.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = request.agentName,
                    color = c.textMuted,
                    fontSize = 11.sp
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.diffBg)
                    .border(1.dp, c.border, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = request.command,
                    color = c.textPrimary,
                    fontSize = 12.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = request.cwd,
                    color = c.textMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            val serverOpts = request.options
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (serverOpts.isNotEmpty()) {
                    serverOpts.forEach { opt ->
                        val isDeny = opt.kind.startsWith("reject", true) ||
                            opt.kind.startsWith("deny", true) ||
                            opt.optionId.equals("deny", true)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .pressScaleAnimation(pressedScale = 0.96f)
                                .clip(RoundedCornerShape(20.dp))
                                .then(
                                    if (isDeny) {
                                        Modifier.border(1.dp, c.danger, RoundedCornerShape(20.dp))
                                    } else {
                                        Modifier.background(c.ctaFill)
                                    }
                                )
                                .clickable { onSelectOption(opt.optionId) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = opt.name.ifBlank { opt.optionId },
                                color = if (isDeny) c.danger else Color.White,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .pressScaleAnimation(pressedScale = 0.96f)
                            .clip(RoundedCornerShape(20.dp))
                            .border(1.dp, c.danger, RoundedCornerShape(20.dp))
                            .clickable { onSelectOption("deny") },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Deny", color = c.danger, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .pressScaleAnimation(pressedScale = 0.96f)
                            .clip(RoundedCornerShape(20.dp))
                            .background(c.ctaFill)
                            .clickable { onSelectOption("allow_once") },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Allow once", color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    }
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
