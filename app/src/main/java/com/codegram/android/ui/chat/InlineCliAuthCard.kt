package com.codegram.android.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.CliAuthPhase
import com.codegram.android.data.CliAuthSessionState
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Minimal, clean inline CLI sign-in card rendered inside Chat & Task.
 * Supports device code copy, masked authorization code submission straight to PTY stdin,
 * manual Open Browser reopen, Cancel, and verified Signed in confirmation.
 * Vector drawables only, zero emojis, zero raw token echo.
 */
@Composable
fun InlineCliAuthCard(
    authState: CliAuthSessionState,
    onOpenBrowser: () -> Unit,
    onSubmitCode: (String) -> Unit,
    onStartInteractiveHere: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    var codeInput by remember(authState.attemptId) { mutableStateOf("") }
    var copiedFlash by remember(authState.deviceCode) { mutableStateOf(false) }

    val borderColor = when (authState.phase) {
        CliAuthPhase.SIGNED_IN -> Color(0xFF10B981).copy(alpha = 0.55f)
        CliAuthPhase.FAILED -> Color(0xFFEF4444).copy(alpha = 0.55f)
        CliAuthPhase.CANCELLED -> c.border
        else -> c.accent.copy(alpha = 0.55f)
    }
    val titleText = when (authState.phase) {
        CliAuthPhase.SIGNED_IN -> "Signed in"
        CliAuthPhase.CANCELLED -> "CLI sign-in cancelled"
        CliAuthPhase.FAILED -> "CLI sign-in failed"
        CliAuthPhase.VERIFYING -> "Verifying code..."
        else -> "CLI Sign-In"
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (c.isDark) Color(0xFF12151E) else c.card,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (authState.phase) {
                    CliAuthPhase.SIGNED_IN -> CodeGramSvgIcon(
                        R.drawable.ic_check_circle, "Signed in", size = 18.dp, tint = Color(0xFF10B981)
                    )
                    CliAuthPhase.FAILED -> CodeGramSvgIcon(
                        R.drawable.ic_error_circle, "Failed", size = 18.dp, tint = Color(0xFFEF4444)
                    )
                    CliAuthPhase.VERIFYING -> CircularProgressIndicator(
                        modifier = Modifier.size(16.dp), color = c.accent, strokeWidth = 2.dp
                    )
                    else -> CodeGramSvgIcon(
                        R.drawable.ic_shield_lock, "CLI sign-in", size = 18.dp, tint = c.accent
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = titleText,
                        color = c.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitle = when {
                        authState.phase == CliAuthPhase.SIGNED_IN && authState.accountLabel.isNotBlank() ->
                            authState.accountLabel
                        authState.commandLabel.isNotBlank() -> authState.commandLabel
                        else -> ""
                    }
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            color = if (authState.phase == CliAuthPhase.SIGNED_IN) Color(0xFF10B981) else c.textMuted,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (!authState.phase.isActive) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        CodeGramSvgIcon(R.drawable.ic_close, "Dismiss", size = 16.dp, tint = c.textMuted)
                    }
                }
            }

            if (authState.deviceCode.isNotBlank() && authState.phase.isActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.chip, RoundedCornerShape(10.dp))
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = authState.deviceCode,
                            color = c.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 1.5.sp
                        )
                        if (copiedFlash) {
                            Text("Copied", color = Color(0xFF10B981), fontSize = 10.5.sp)
                        }
                    }
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(authState.deviceCode))
                        copiedFlash = true
                    }) {
                        CodeGramSvgIcon(R.drawable.ic_copy, null, size = 14.dp, tint = c.accent)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Copy", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (authState.expectsCodeInput && authState.phase.isActive) {
                if (authState.hasOwnedPtyStdin) {
                    OutlinedTextField(
                        value = codeInput,
                        onValueChange = { codeInput = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("Paste auth code") },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else if (authState.commandLabel.isNotBlank()) {
                    Text(
                        text = "This CLI needs an interactive stdin session to paste your code.",
                        color = c.textMuted,
                        fontSize = 11.5.sp
                    )
                }
            }

            if (authState.errorMessage.isNotBlank()) {
                Text(
                    text = authState.errorMessage,
                    color = Color(0xFFEF4444),
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp
                )
            }

            if (authState.phase.isActive) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (authState.loginUrl.isNotBlank()) {
                        TextButton(onClick = onOpenBrowser) {
                            CodeGramSvgIcon(R.drawable.ic_external_link, null, size = 14.dp, tint = c.accent)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Open Browser", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (authState.expectsCodeInput && !authState.hasOwnedPtyStdin && authState.commandLabel.isNotBlank()) {
                        TextButton(onClick = onStartInteractiveHere) {
                            CodeGramSvgIcon(R.drawable.ic_terminal, null, size = 14.dp, tint = c.accent)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Run Login Here", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = onCancel) {
                        Text("Cancel", color = c.textMuted, fontSize = 12.sp)
                    }
                    if (authState.expectsCodeInput && authState.hasOwnedPtyStdin) {
                        TextButton(
                            enabled = codeInput.isNotBlank() && authState.phase != CliAuthPhase.VERIFYING,
                            onClick = {
                                val submitted = codeInput
                                codeInput = ""
                                onSubmitCode(submitted)
                            }
                        ) {
                            Text(
                                "Verify",
                                color = if (codeInput.isNotBlank()) c.accent else c.textMuted,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}
