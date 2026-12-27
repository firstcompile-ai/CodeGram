package com.codegram.android.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.codegram.android.R
import com.codegram.android.data.GitHubAccountDisplayFormatter
import com.codegram.android.data.GitHubAuthPhase
import com.codegram.android.data.GitHubAuthUiState
import com.codegram.android.data.GitHubDeviceAuthManager
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay

private val ConnectedGreen = Color(0xFF10B981)
private val DangerRed = Color(0xFFEF4444)

/**
 * Reusable zero-backend GitHub OAuth Device Flow Auth Card (OLED Dark + Light Mode).
 * Supports Disconnected, Live Code Verification, Connected (avatar + @login + Disconnect),
 * and optional masked Personal Access Token fallback for power users.
 */
@Composable
fun GitHubAuthCard(
    authState: GitHubAuthUiState,
    onStartDeviceFlow: () -> Unit,
    onCancelDeviceFlow: () -> Unit,
    onOpenVerificationUrl: (String) -> Unit,
    onSavePat: (String) -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    var showPatInput by remember { mutableStateOf(false) }
    var patDraft by remember { mutableStateOf("") }
    var codeCopiedFlash by remember { mutableStateOf(false) }
    var showDisconnectConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(codeCopiedFlash) {
        if (codeCopiedFlash) {
            delay(1_800L)
            codeCopiedFlash = false
        }
    }

    val heroBrush = if (c.isDark) {
        Brush.verticalGradient(listOf(Color(0xFF0D1938), Color(0xFF091024), Color(0xFF070B16)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFEFF5FF), Color(0xFFFFFFFF)))
    }
    val heroBorder = when (authState.phase) {
        GitHubAuthPhase.CONNECTED -> if (c.isDark) Color(0xFF4C8BF5).copy(alpha = 0.28f) else Color(0xFF2563EB).copy(alpha = 0.22f)
        GitHubAuthPhase.WAITING_FOR_USER, GitHubAuthPhase.REQUESTING -> c.accent.copy(alpha = 0.50f)
        GitHubAuthPhase.ERROR -> DangerRed.copy(alpha = 0.45f)
        GitHubAuthPhase.DISCONNECTED -> if (c.isDark) Color(0xFF4C8BF5).copy(alpha = 0.24f) else Color(0xFF2563EB).copy(alpha = 0.20f)
    }
    val topSheenColor = if (c.isDark) Color(0xFF60A5FA).copy(alpha = 0.26f) else Color(0xFF2563EB).copy(alpha = 0.14f)
    val connectedTextEmerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val cutoutColor = if (c.isDark) Color(0xFF0A1228) else Color(0xFFF6F9FF)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, heroBorder),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(heroBrush)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Subtle 1.dp top-edge sapphire highlight sheen
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color.Transparent, topSheenColor, Color.Transparent)
                        )
                    )
            )
            when (authState.phase) {
            GitHubAuthPhase.CONNECTED -> {
                val profile = authState.profile
                val display = remember(profile) { GitHubAccountDisplayFormatter.format(profile) }
                val disconnectInteraction = remember { MutableInteractionSource() }
                val disconnectPressed by disconnectInteraction.collectIsPressedAsState()
                val ghostBg = when {
                    disconnectPressed -> DangerRed.copy(alpha = if (c.isDark) 0.16f else 0.10f)
                    c.isDark -> Color.White.copy(alpha = 0.04f)
                    else -> Color(0xFF0F172A).copy(alpha = 0.03f)
                }
                val ghostBorder = when {
                    disconnectPressed -> DangerRed.copy(alpha = 0.38f)
                    c.isDark -> Color.White.copy(alpha = 0.10f)
                    else -> Color(0xFF0F172A).copy(alpha = 0.10f)
                }
                val ghostText = if (disconnectPressed) Color(0xFFF87171) else c.textMuted

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 15.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 44.dp circular avatar (Coil + crisp initials fallback) + 13.dp emerald dot
                    Box(modifier = Modifier.size(44.dp)) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(if (c.isDark) Color(0xFF162447) else Color(0xFFDBEAFE))
                                .border(1.dp, heroBorder, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = display.initials,
                                color = if (c.isDark) Color(0xFFBFDBFE) else Color(0xFF1D4ED8),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (!profile?.avatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = ImageRequest.Builder(ctx)
                                        .data(profile!!.avatarUrl)
                                        .crossfade(200)
                                        .dispatcher(Dispatchers.IO)
                                        .build(),
                                    contentDescription = display.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(44.dp).clip(CircleShape)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(13.dp)
                                .align(Alignment.BottomEnd)
                                .clip(CircleShape)
                                .background(connectedTextEmerald)
                                .border(2.dp, cutoutColor, CircleShape)
                        )
                    }

                    // Middle: real display name (zero duplication) + Octocat SVG / @username + Connected status on its own line
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = display.title,
                            color = c.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            CodeGramSvgIcon(
                                R.drawable.ic_github,
                                null,
                                size = 12.dp,
                                tint = c.textMuted
                            )
                            Text(
                                text = display.subtitlePrefix,
                                color = c.textMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = display.statusWord,
                            color = connectedTextEmerald,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    // Right: clean quiet ghost Disconnect action button
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ghostBg,
                        border = BorderStroke(1.dp, ghostBorder),
                        modifier = Modifier
                            .pressScaleAnimation(pressedScale = 0.95f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(
                                interactionSource = disconnectInteraction,
                                indication = null
                            ) { showDisconnectConfirm = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_logout, null, size = 13.dp, tint = ghostText)
                            Text(
                                text = "Disconnect",
                                color = ghostText,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            GitHubAuthPhase.REQUESTING -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = c.accent, strokeWidth = 2.dp)
                    Text("Requesting GitHub device code\u2026", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }

            GitHubAuthPhase.WAITING_FOR_USER -> {
                val challenge = authState.challenge
                val userCode = challenge?.userCode.orEmpty()
                val verifyUri = challenge?.verificationUri ?: GitHubDeviceAuthManager.DEFAULT_VERIFICATION_URI

                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_github, null, size = 18.dp, tint = c.textPrimary)
                            Text("Verify on GitHub", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                        if (authState.secondsRemaining > 0) {
                            Text(
                                text = GitHubDeviceAuthManager.formatCountdown(authState.secondsRemaining),
                                color = c.textMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    // Large crisp 8-character monospace code (tap to copy)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (c.isDark) Color(0xFF0A0F1D) else c.chip,
                        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressScaleAnimation(pressedScale = 0.97f)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                if (userCode.isNotBlank()) {
                                    clipboard.setText(AnnotatedString(userCode))
                                    codeCopiedFlash = true
                                }
                            }
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 14.dp, horizontal = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = userCode,
                                color = c.textPrimary,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 2.5.sp,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = if (codeCopiedFlash) "Code copied!" else "Tap code to copy",
                                color = if (codeCopiedFlash) ConnectedGreen else c.textMuted,
                                fontSize = 11.5.sp
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(13.dp), color = c.accent, strokeWidth = 1.8.dp)
                        Text(
                            text = authState.statusMessage.ifBlank { GitHubDeviceAuthManager.MSG_WAITING },
                            color = c.textMuted,
                            fontSize = 12.5.sp
                        )
                    }

                    SapphirePillButton(
                        text = "Copy Code & Open GitHub",
                        leadingIcon = R.drawable.ic_external_link,
                        height = 46.dp,
                        onClick = {
                            if (userCode.isNotBlank()) {
                                clipboard.setText(AnnotatedString(userCode))
                                codeCopiedFlash = true
                            }
                            onOpenVerificationUrl(verifyUri)
                        }
                    )

                    Text(
                        text = "Cancel",
                        color = c.textMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onCancelDeviceFlow)
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
            }

            GitHubAuthPhase.DISCONNECTED, GitHubAuthPhase.ERROR -> {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(c.accent.copy(alpha = if (c.isDark) 0.14f else 0.10f)),
                            contentAlignment = Alignment.Center
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_github, "GitHub", size = 20.dp, tint = c.textPrimary)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("GitHub", color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Clone private repos, push code & watch Actions CI",
                                color = c.textMuted,
                                fontSize = 12.sp
                            )
                        }
                    }

                    if (authState.phase == GitHubAuthPhase.ERROR && authState.errorMessage.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(DangerRed.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                                .border(1.dp, DangerRed.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CodeGramSvgIcon(R.drawable.ic_warning, null, size = 15.dp, tint = DangerRed)
                            Text(authState.errorMessage, color = DangerRed, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        }
                    }

                    SapphirePillButton(
                        text = if (authState.phase == GitHubAuthPhase.ERROR) "Try Again — Connect GitHub" else "Connect GitHub",
                        leadingIcon = R.drawable.ic_github,
                        height = 44.dp,
                        onClick = onStartDeviceFlow
                    )

                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (showPatInput) "Hide Personal Access Token" else "Sign in with Personal Access Token",
                            color = c.accent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showPatInput = !showPatInput }
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }

                    AnimatedVisibility(
                        visible = showPatInput,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(42.dp)
                                    .background(c.diffBg, RoundedCornerShape(12.dp))
                                    .border(1.dp, c.border, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (patDraft.isEmpty()) {
                                    Text("ghp_...", color = c.textMuted, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                                }
                                BasicTextField(
                                    value = patDraft,
                                    onValueChange = { patDraft = it },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    textStyle = TextStyle(color = c.textPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                                    cursorBrush = SolidColor(c.accent),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (patDraft.isNotBlank()) c.accent else c.ctaDisabled,
                                modifier = Modifier
                                    .height(42.dp)
                                    .clickable(enabled = patDraft.isNotBlank()) {
                                        onSavePat(patDraft.trim())
                                        patDraft = ""
                                        showPatInput = false
                                    }
                            ) {
                                Box(modifier = Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                                    Text("Save", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    if (showDisconnectConfirm) {
        AlertDialog(
            onDismissRequest = { showDisconnectConfirm = false },
            containerColor = if (c.isDark) Color(0xFF141824) else c.card,
            title = { Text("Disconnect GitHub?", color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "This removes your saved GitHub token from Android Keystore and clears PRoot git credentials. Local repos and chats are safely preserved.",
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDisconnectConfirm = false
                        onDisconnect()
                    }
                ) {
                    Text("Disconnect", color = DangerRed, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisconnectConfirm = false }) {
                    Text("Cancel", color = c.textMuted)
                }
            }
        )
    }
}
