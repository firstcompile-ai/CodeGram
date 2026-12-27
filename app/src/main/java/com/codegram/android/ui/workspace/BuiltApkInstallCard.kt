package com.codegram.android.ui.workspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.runtime.BuiltApkInfo
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Interactive 1-Tap Install APK card displayed automatically when a local ARM64
 * Android Gradle build produces an `.apk` output inside the active workspace.
 */
@Composable
fun BuiltApkInstallCard(
    apk: BuiltApkInfo,
    onInstall: (BuiltApkInfo) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (c.isDark) Color(0xFF0E1D17) else Color(0xFFECFDF5),
        border = BorderStroke(1.dp, Color(0xFF22C55E).copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CodeGramSvgIcon(
                resId = R.drawable.ic_check_circle,
                contentDescription = "APK ready",
                size = 20.dp,
                tint = Color(0xFF22C55E)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = apk.fileName,
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (apk.displaySavedPath.isNotBlank()) {
                        "${apk.formattedSize()} \u00b7 ${apk.displaySavedPath}"
                    } else {
                        "${apk.formattedSize()} \u00b7 Built locally on ARM64"
                    },
                    color = c.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xFF16A34A),
                modifier = Modifier
                    .pressScaleAnimation(pressedScale = 0.94f)
                    .clickable { onInstall(apk) }
            ) {
                Text(
                    text = "Install APK",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
            IconButton(onClick = onDismiss) {
                CodeGramSvgIcon(R.drawable.ic_close, "Dismiss", size = 14.dp, tint = c.textMuted)
            }
        }
    }
}
