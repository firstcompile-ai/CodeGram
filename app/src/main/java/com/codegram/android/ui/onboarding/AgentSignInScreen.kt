package com.codegram.android.ui.onboarding

import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.agents.AgentRegistry
import com.codegram.android.data.AgentId
import com.codegram.android.ui.components.AnimatedAsyncPillButton
import com.codegram.android.ui.components.AsyncButtonState
import com.codegram.android.ui.components.CodeGramMotion
import com.codegram.android.ui.components.OnboardingProgressHeader
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlin.math.roundToInt

@Composable
fun AgentSignInScreen(
    activeAgentId: AgentId,
    authStatusMessage: String?,
    verifyButtonState: AsyncButtonState,
    verifyError: String?,
    authShakeTrigger: Int,
    oauthLaunching: Boolean,
    oauthUrlDetected: String? = null,
    authLog: String = "",
    onStartOAuth: (android.content.Context) -> Unit,
    onVerifyCode: (String) -> Unit,
    onClearVerifyError: () -> Unit,
    onSwitchAgent: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val context = LocalContext.current
    val spec = AgentRegistry.specFor(activeAgentId)
    var codeInput by remember(activeAgentId) { mutableStateOf("") }
    var showAuthLog by remember { mutableStateOf(false) }
    val shakeOffset = remember { Animatable(0f) }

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
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                OnboardingProgressHeader(
                    step = 4,
                    totalSteps = 4,
                    showBack = true,
                    onBack = onBack
                )

                // Exact centered card layout matching screen-04.png
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 16.dp),
                    shape = RoundedCornerShape(22.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.border)
                ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = c.userBubble
                    ) {
                        Text(
                            text = spec.id.displayName,
                            color = c.accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    Text(
                        text = spec.signInTitle,
                        color = c.textPrimary,
                        fontSize = 25.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = spec.signInSubtitle,
                        color = c.textMuted,
                        fontSize = 14.5.sp,
                        lineHeight = 21.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )

                    Spacer(modifier = Modifier.height(28.dp))

                    // ONE sapphire primary OAuth button with inline spinner while opening browser
                    AnimatedAsyncPillButton(
                        idleText = spec.primaryActionLabel,
                        loadingText = "Opening browser...",
                        state = if (oauthLaunching) AsyncButtonState.LOADING else AsyncButtonState.IDLE,
                        onClick = { onStartOAuth(context) },
                        height = 52.dp,
                        leadingIcon = if (activeAgentId == AgentId.AGY) R.drawable.ic_google_g else R.drawable.ic_terminal,
                        leadingIconUnspecifiedTint = activeAgentId == AgentId.AGY
                    )

                    Spacer(modifier = Modifier.height(22.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(1.dp)
                                .background(c.border)
                        )
                        Text(
                            text = spec.dividerLabel,
                            color = c.textMuted,
                            fontSize = 12.sp
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(1.dp)
                                .background(c.border)
                        )
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    // Clean rounded Authorization code input field with damped-spring shake on error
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
                                text = spec.codePlaceholder,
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
                            textStyle = TextStyle(
                                color = c.textPrimary,
                                fontSize = 15.sp
                            ),
                            cursorBrush = SolidColor(c.accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // ONE matching sapphire Verify pill with Idle -> Verifying -> Verified / Error states
                    AnimatedAsyncPillButton(
                        idleText = "Verify",
                        loadingText = "Verifying...",
                        successText = "Verified",
                        errorText = "Retry Verify",
                        state = verifyButtonState,
                        onClick = { onVerifyCode(codeInput) },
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
                            Text(
                                text = verifyError,
                                color = c.danger,
                                fontSize = 12.5.sp,
                                textAlign = TextAlign.Center,
                                lineHeight = 17.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    } else if (!authStatusMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = authStatusMessage,
                            color = c.textMuted,
                            fontSize = 12.5.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 17.sp
                        )
                    }

                    if (!oauthUrlDetected.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Open sign-in link in browser",
                            color = c.accent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            textDecoration = TextDecoration.Underline,
                            modifier = Modifier
                                .clickable {
                                    runCatching {
                                        CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(oauthUrlDetected))
                                    }
                                }
                                .padding(vertical = 4.dp)
                        )
                    }

                    if (authLog.isNotBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = if (showAuthLog) "Hide auth log" else "Show auth log",
                            color = c.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clickable { showAuthLog = !showAuthLog }
                                .padding(vertical = 4.dp)
                        )
                        AnimatedVisibility(visible = showAuthLog) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 150.dp)
                                    .background(c.diffBg, RoundedCornerShape(10.dp))
                                    .border(1.dp, c.border, RoundedCornerShape(10.dp))
                                    .verticalScroll(rememberScrollState())
                                    .horizontalScroll(rememberScrollState())
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = authLog,
                                    color = c.textMuted,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = "Switch agent",
                color = c.textMuted,
                fontSize = 14.5.sp,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .pressScaleAnimation()
                    .clickable(onClick = onSwitchAgent)
                    .padding(top = 12.dp, bottom = 24.dp, start = 8.dp, end = 8.dp)
            )
            }
        }
    }
}
