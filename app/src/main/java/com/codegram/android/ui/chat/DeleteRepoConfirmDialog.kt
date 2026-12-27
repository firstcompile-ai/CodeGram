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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.codegram.android.R
import com.codegram.android.data.DeleteRepoConfirmationValidator
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * GitHub-Web-style typed-name confirmation dialog required before deleting any GitHub repository.
 * The red Delete Repository button stays strictly disabled until input matches `<repo-name>`
 * or `owner/repo` verbatim.
 */
@Composable
fun DeleteRepoConfirmDialog(
    ownerRepo: String,
    isDeleting: Boolean,
    needsScopeUpgrade: Boolean,
    errorMessage: String,
    onConfirmDelete: () -> Unit,
    onUpgradePermissions: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val shortName = remember(ownerRepo) { DeleteRepoConfirmationValidator.shortRepoName(ownerRepo) }
    var typed by remember(ownerRepo) { mutableStateOf("") }
    val confirmed = DeleteRepoConfirmationValidator.isConfirmed(ownerRepo, typed)
    val dangerRed = Color(0xFFEF4444)

    Dialog(onDismissRequest = { if (!isDeleting) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = if (c.isDark) Color(0xFF0E1320) else c.card,
            border = BorderStroke(1.dp, dangerRed.copy(alpha = 0.42f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(dangerRed.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_warning, null, size = 18.dp, tint = dangerRed)
                    }
                    Text(
                        text = "Delete GitHub Repository?",
                        color = c.textPrimary,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Text(
                    text = buildAnnotatedString {
                        append("This action is permanent and cannot be undone. It will delete ")
                        withStyle(SpanStyle(color = c.textPrimary, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)) {
                            append(ownerRepo)
                        }
                        append(" including commits, branches, issues, and releases on GitHub.")
                    },
                    color = c.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )

                if (needsScopeUpgrade) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (c.isDark) Color(0xFF0D1938) else Color(0xFFEFF5FF),
                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Your current GitHub token lacks the delete_repo scope.",
                                color = c.textPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            SapphirePillButton(
                                text = "Upgrade GitHub Permissions (Reconnect)",
                                leadingIcon = R.drawable.ic_github,
                                height = 42.dp,
                                onClick = onUpgradePermissions
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = buildAnnotatedString {
                                append("Type ")
                                withStyle(SpanStyle(color = c.textPrimary, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)) {
                                    append(shortName)
                                }
                                append(" to confirm")
                            },
                            color = c.textMuted,
                            fontSize = 12.5.sp
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (c.isDark) Color(0xFF070B14) else c.diffBg)
                                .border(
                                    1.dp,
                                    if (confirmed) dangerRed.copy(alpha = 0.72f) else c.borderStrong,
                                    RoundedCornerShape(12.dp)
                                )
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (typed.isEmpty()) {
                                Text(
                                    text = shortName,
                                    color = c.textMuted.copy(alpha = 0.45f),
                                    fontSize = 13.5.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            BasicTextField(
                                value = typed,
                                onValueChange = { typed = it },
                                singleLine = true,
                                enabled = !isDeleting,
                                textStyle = TextStyle(
                                    color = c.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontFamily = FontFamily.Monospace
                                ),
                                cursorBrush = SolidColor(dangerRed),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                if (errorMessage.isNotBlank()) {
                    Text(errorMessage, color = dangerRed, fontSize = 12.sp)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(enabled = !isDeleting, onClick = onDismiss) {
                        Text("Cancel", color = c.textMuted, fontSize = 13.5.sp)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    if (!needsScopeUpgrade) {
                        val enabled = confirmed && !isDeleting
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (enabled) dangerRed else dangerRed.copy(alpha = 0.25f),
                            modifier = Modifier
                                .height(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = enabled, onClick = onConfirmDelete)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (isDeleting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        color = Color.White,
                                        strokeWidth = 2.dp
                                    )
                                }
                                Text(
                                    text = "Delete Repository",
                                    color = if (enabled) Color.White else Color.White.copy(alpha = 0.55f),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
