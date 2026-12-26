package com.codegram.android.ui.onboarding

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.OnboardingProgressHeader
import com.codegram.android.ui.components.SapphirePillButton
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

@Composable
fun WelcomeScreen(onGetStarted: () -> Unit) {
    val c = CodeGramThemeTokens.colors

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            OnboardingProgressHeader(step = 1, totalSteps = 4, showBack = false)

            Spacer(modifier = Modifier.weight(1f))

            Image(
                painter = painterResource(id = R.drawable.ic_codegram_mark),
                contentDescription = "CodeGram emblem",
                modifier = Modifier.size(138.dp)
            )

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = "CodeGram",
                color = c.textPrimary,
                fontSize = 36.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "On-device Linux coding for developers.\nChoose your CLI agent and code anywhere.",
                color = c.textMuted,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp)
            )

            Spacer(modifier = Modifier.weight(1f))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp)
            ) {
                WelcomeFeatureRow(
                    iconRes = R.drawable.ic_terminal,
                    label = "On-device ARM64 Linux runtime"
                )
                WelcomeFeatureRow(
                    iconRes = R.drawable.ic_layers,
                    label = "Antigravity CLI, Claude Code, OpenCode"
                )
                WelcomeFeatureRow(
                    iconRes = R.drawable.ic_code,
                    label = "Direct PTY terminal and chat workspace"
                )
            }

            Spacer(modifier = Modifier.height(34.dp))

            SapphirePillButton(
                text = "Get Started",
                onClick = onGetStarted,
                modifier = Modifier.padding(horizontal = 20.dp),
                height = 54.dp
            )

            Spacer(modifier = Modifier.height(26.dp))
        }
    }
}

@Composable
private fun WelcomeFeatureRow(iconRes: Int, label: String) {
    val c = CodeGramThemeTokens.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        CodeGramSvgIcon(
            resId = iconRes,
            contentDescription = null,
            size = 22.dp,
            tint = c.textPrimary.copy(alpha = 0.88f)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = label,
            color = c.textPrimary.copy(alpha = 0.94f),
            fontSize = 15.sp,
            fontWeight = FontWeight.Normal
        )
    }
}
