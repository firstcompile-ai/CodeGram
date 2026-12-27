package com.codegram.android.ui.security

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Full-screen OLED-Black + Deep Midnight Sapphire Biometric Guard Lock Screen.
 * Rendered exclusively when Biometric Guard is locked so Home, Chat, Drawer, and
 * Settings are NEVER composed underneath.
 */
@Composable
fun CodeGramBiometricLockScreen(
    authError: String?,
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val bgBrush = if (c.isDark) {
        Brush.verticalGradient(
            listOf(
                Color(0xFF000000),
                Color(0xFF0A163D),
                Color(0xFF0D1D52),
                Color(0xFF000000)
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color(0xFFF8FAFC),
                Color(0xFFEFF6FF),
                Color(0xFFFFFFFF)
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgBrush)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = CircleShape,
                color = if (c.isDark) Color(0xFF0D1D52).copy(alpha = 0.72f) else Color(0xFFDBEAFE),
                border = BorderStroke(
                    1.dp,
                    if (c.isDark) Color(0xFF3B82F6).copy(alpha = 0.42f) else Color(0xFF93C5FD)
                ),
                modifier = Modifier.size(84.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    CodeGramSvgIcon(
                        resId = R.drawable.ic_codegram_mark,
                        contentDescription = "CodeGram",
                        size = 44.dp,
                        tint = if (c.isDark) Color(0xFF60A5FA) else Color(0xFF1D4ED8)
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "CodeGram is locked",
                color = if (c.isDark) Color(0xFFF8FAFC) else Color(0xFF0F172A),
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Verify with biometrics or device credentials to access your chats, workspace, and tokens.",
                color = if (c.isDark) Color(0xFF94A3B8) else Color(0xFF475569),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center
            )

            if (!authError.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (c.isDark) Color(0xFF450A0A).copy(alpha = 0.55f) else Color(0xFFFEE2E2),
                    border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.45f))
                ) {
                    Text(
                        text = authError,
                        color = if (c.isDark) Color(0xFFFCA5A5) else Color(0xFFB91C1C),
                        fontSize = 12.5.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(30.dp))

            Button(
                onClick = onUnlock,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF2563EB),
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .height(52.dp)
            ) {
                CodeGramSvgIcon(
                    resId = R.drawable.ic_shield_lock,
                    contentDescription = null,
                    size = 18.dp,
                    tint = Color.White
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Unlock",
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
