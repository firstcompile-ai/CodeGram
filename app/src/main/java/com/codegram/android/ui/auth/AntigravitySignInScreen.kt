package com.codegram.android.ui.auth

import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.AgentId
import com.codegram.android.ui.components.AnimatedAsyncPillButton
import com.codegram.android.ui.components.AsyncButtonState
import com.codegram.android.ui.components.CodeGramMotion
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlin.math.roundToInt

/**
 * Dedicated post-onboarding Antigravity CLI sign-in screen.
 *
 * This screen is intentionally outside the onboarding flow: signing out or switching
 * accounts never sends a returning user back through onboarding steps.
 */
@Composable
fun AntigravitySignInScreen(
    activeAgentId: AgentId = AgentId.AGY,
    authStatusMessage: String?,
    verifyButtonState: AsyncButtonState,
    verifyError: String?,
    authShakeTrigger: Int,
    oauthLaunching: Boolean,
    oauthUrlDetected: String? = null,
    onStartOAuth: (android.content.Context) -> Unit,
    onVerifyCode: (String) -> Unit,
    onClearVerifyError: () -> Unit,
    onCancel: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val context = LocalContext.current
    var codeInput by remember(activeAgentId) { mutableStateOf("") }
    val shakeOffset = remember { Animatable(0f) }
    val isBusy = oauthLaunching || verifyButtonState == AsyncButtonState.LOADING

    LaunchedEffect(authShakeTrigger) {
        if (authShakeTrigger > 0) {
            shakeOffset.snapTo(18f)
            shakeOffset.animateTo(0f, animationSpec = CodeGramMotion.shakeSpring)
        }
    }

    AmbientGlowBackground {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            val minScreenHeight = maxHeight
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = minScreenHeight)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onCancel,
                        enabled = !isBusy
                    ) {
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_back,
                            contentDescription = "Back",
                            size = 22.dp,
                            tint = if (isBusy) c.textMuted else c.textPrimary
                        )
                    }
                    Text(
                        text = "Antigravity CLI",
                        color = c.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = onCancel,
                        enabled = !isBusy
                    ) {
                        Text(
                            text = "Cancel",
                            color = if (isBusy) c.textMuted else c.accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = c.card,
                        border = BorderStroke(1.dp, c.border)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 22.dp, vertical = 26.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(76.dp)
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(
                                        Brush.linearGradient(
                                            if (c.isDark) {
                                                listOf(Color(0xFF132B66), Color(0xFF0A163D))
                                            } else {
                                                listOf(Color(0xFFDBEAFE), Color(0xFFEFF6FF))
                                            }
                                        )
                                    )
                                    .border(1.dp, c.accent.copy(alpha = 0.35f), RoundedCornerShape(24.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_codegram_mark),
                                    contentDescription = "Antigravity CLI",
                                    modifier = Modifier.size(42.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(18.dp))

                            Text(
                                text = "Sign in to continue using Antigravity CLI",
                                color = c.textPrimary,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                lineHeight = 30.sp
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            Text(
                                text = "Connect your Google account through the live on-device PTY session. Your projects, chats, and existing credentials stay safely on this device.",
                                color = c.textMuted,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                textAlign = TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(22.dp))

                            if (oauthLaunching || (authStatusMessage != null && verifyError == null)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(c.diffBg)
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (oauthLaunching) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            color = c.accent,
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        CodeGramSvgIcon(
                                            resId = R.drawable.ic_info,
                                            contentDescription = null,
                                            size = 16.dp,
                                            tint = c.accent
                                        )
                                    }
                                    Text(
                                        text = authStatusMessage ?: "Opening browser for Antigravity CLI...",
                                        color = c.textMuted,
                                        fontSize = 12.5.sp,
                                        lineHeight = 17.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Spacer(modifier = Modifier.height(16.dp))
                            }

                            AnimatedAsyncPillButton(
                                idleText = "Continue with Google",
                                loadingText = "Opening browser...",
                                state = if (oauthLaunching) AsyncButtonState.LOADING else AsyncButtonState.IDLE,
                                onClick = { onStartOAuth(context) },
                                enabled = !isBusy,
                                height = 52.dp,
                                leadingIcon = R.drawable.ic_google_g,
                                leadingIconUnspecifiedTint = true
                            )

                            if (!oauthUrlDetected.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = "Open sign-in link in browser",
                                    color = c.accent,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    textDecoration = TextDecoration.Underline,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            runCatching {
                                                CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(oauthUrlDetected))
                                            }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 5.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(20.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(modifier = Modifier.weight(1f).height(1.dp).background(c.border))
                                Text("or paste authorization code", color = c.textMuted, fontSize = 12.sp)
                                Box(modifier = Modifier.weight(1f).height(1.dp).background(c.border))
                            }

                            Spacer(modifier = Modifier.height(18.dp))

                            val inputBorder = if (!verifyError.isNullOrBlank()) c.danger else c.border
                            Box(
                                modifier = Modifier
                                    .offset { IntOffset(shakeOffset.value.roundToInt(), 0) }
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .background(c.diffBg, RoundedCornerShape(10.dp))
                                    .border(1.dp, inputBorder, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (codeInput.isEmpty()) {
                                    Text(
                                        text = "Authorization code",
                                        color = c.textMuted,
                                        fontSize = 15.sp
                                    )
                                }
                                BasicTextField(
                                    value = codeInput,
                                    onValueChange = {
                                        codeInput = it
                                        if (!verifyError.isNullOrBlank()) onClearVerifyError()
                                    },
                                    singleLine = true,
                                    textStyle = TextStyle(color = c.textPrimary, fontSize = 15.sp),
                                    cursorBrush = SolidColor(c.accent),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            AnimatedAsyncPillButton(
                                idleText = "Verify",
                                loadingText = "Verifying...",
                                successText = "Verified",
                                errorText = "Retry Verify",
                                state = verifyButtonState,
                                onClick = { onVerifyCode(codeInput) },
                                enabled = codeInput.isNotBlank(),
                                height = 50.dp
                            )

                            if (!verifyError.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(14.dp))
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = c.danger.copy(alpha = 0.10f),
                                    border = BorderStroke(1.dp, c.danger.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = verifyError,
                                            color = c.danger,
                                            fontSize = 12.5.sp,
                                            textAlign = TextAlign.Center,
                                            lineHeight = 17.sp
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = c.accent.copy(alpha = 0.14f),
                                            border = BorderStroke(1.dp, c.accent.copy(alpha = 0.42f)),
                                            modifier = Modifier
                                                .pressScaleAnimation(pressedScale = 0.95f)
                                                .clip(RoundedCornerShape(999.dp))
                                                .clickable(enabled = !isBusy) {
                                                    onClearVerifyError()
                                                    onStartOAuth(context)
                                                }
                                        ) {
                                            Text(
                                                text = "Retry sign-in",
                                                color = c.accent,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_shield_lock,
                            contentDescription = null,
                            size = 14.dp,
                            tint = c.textMuted
                        )
                        Text(
                            text = "Credentials are encrypted and stored only in the on-device Auth Vault.",
                            color = c.textMuted,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(modifier = Modifier.height(20.dp))
                }
            }
        }
    }
}
