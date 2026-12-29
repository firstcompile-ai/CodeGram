package com.codegram.android.ui.settings

import android.os.Build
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.OemBatteryGuide
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Clean dismissible one-time setup popup shown on first app open.
 * Covers ONLY: notification permission, unrestricted battery permission, and WakeLock info,
 * plus a short one-line OEM instruction. Never blocks normal app usage if dismissed/denied.
 */
@Composable
fun BackgroundSetupDialog(
    notificationsGranted: Boolean,
    isIgnoringBatteryOpt: Boolean,
    cpuWakeLockEnabled: Boolean,
    onRequestNotifications: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val oemHint = OemBatteryGuide.hintForManufacturer(Build.MANUFACTURER.orEmpty())

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = if (c.isDark) Color(0xFF141824) else c.card,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CodeGramSvgIcon(R.drawable.ic_shield, null, size = 19.dp, tint = c.accent)
                Text(
                    text = "Background Setup",
                    color = c.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Keep terminal sessions, coding runs, and GitHub sign-in alive while switching apps.",
                    color = c.textMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp
                )

                SetupPermissionRow(
                    iconRes = R.drawable.ic_info,
                    title = "Notifications",
                    status = if (notificationsGranted) "Allowed" else "Allow",
                    granted = notificationsGranted,
                    onClick = onRequestNotifications
                )

                SetupPermissionRow(
                    iconRes = R.drawable.ic_battery,
                    title = "Unrestricted Battery",
                    status = if (isIgnoringBatteryOpt) "Unrestricted" else "Allow",
                    granted = isIgnoringBatteryOpt,
                    onClick = onRequestBatteryExemption
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = c.chip.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (cpuWakeLockEnabled) "CPU WakeLock: ON by default" else "CPU WakeLock: OFF",
                            color = c.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Uses PARTIAL_WAKE_LOCK only (no Wi-Fi lock). Toggle anytime in Settings or notification.",
                            color = c.textMuted,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp
                        )
                    }
                }

                Text(
                    text = oemHint,
                    color = c.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = c.accent, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}

@Composable
private fun SetupPermissionRow(
    iconRes: Int,
    title: String,
    status: String,
    granted: Boolean,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val statusColor = if (granted) Color(0xFF10B981) else c.accent
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = c.chip.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, if (granted) Color(0xFF10B981).copy(alpha = 0.45f) else c.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CodeGramSvgIcon(
                resId = if (granted) R.drawable.ic_check_circle else iconRes,
                contentDescription = null,
                size = 18.dp,
                tint = statusColor
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = title,
                color = c.textPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onClick) {
                Text(
                    text = status,
                    color = statusColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
