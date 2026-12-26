package com.codegram.android.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.SetupProgress
import com.codegram.android.data.StageStatus
import com.codegram.android.ui.components.BackgroundBannerState
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.formatMb
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Slim live In-App Download Progress Banner displayed directly below the top bar
 * on Main Chat while Base Linux or Agent downloads run in ForegroundRuntimeService.
 */
@Composable
fun InAppDownloadBanner(
    banner: BackgroundBannerState,
    setupProgress: SetupProgress,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenDetails: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val animatedPct by animateFloatAsState(
        targetValue = (banner.percent / 100f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 260),
        label = "bannerProgress"
    )

    AnimatedVisibility(
        visible = banner.visible,
        enter = expandVertically(tween(220)) + fadeIn(tween(200)),
        exit = shrinkVertically(tween(260)) + fadeOut(tween(220)),
        modifier = modifier
    ) {
        val borderColor = when {
            banner.isReadyFlash -> c.success.copy(alpha = 0.72f)
            banner.isError -> c.danger.copy(alpha = 0.7f)
            else -> Color(0xFF3B82F6).copy(alpha = 0.55f)
        }
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = c.card,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .pressScaleAnimation(pressedScale = 0.985f)
                .clickable(onClick = onToggleExpand)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when {
                        banner.isReadyFlash -> CodeGramSvgIcon(
                            resId = R.drawable.ic_check_circle,
                            contentDescription = "Ready",
                            size = 18.dp,
                            tint = Color.Unspecified
                        )
                        banner.isError -> CodeGramSvgIcon(
                            resId = R.drawable.ic_error_circle,
                            contentDescription = "Error",
                            size = 18.dp,
                            tint = Color.Unspecified
                        )
                        else -> CodeGramSvgIcon(
                            resId = R.drawable.ic_background_dl,
                            contentDescription = "Downloading",
                            size = 18.dp,
                            tint = c.accent
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = banner.telemetryLine,
                        color = when {
                            banner.isReadyFlash -> c.success
                            banner.isError -> c.danger
                            else -> c.textPrimary
                        },
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    CodeGramSvgIcon(
                        resId = if (expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right,
                        contentDescription = null,
                        size = 15.dp,
                        tint = c.textMuted
                    )
                }

                if (!banner.isReadyFlash) {
                    Spacer(modifier = Modifier.height(7.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(c.border)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(animatedPct)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(3.dp))
                                .background(
                                    Brush.horizontalGradient(
                                        if (banner.isError) listOf(c.danger, c.danger)
                                        else listOf(Color(0xFF22D3EE), Color(0xFF3B82F6))
                                    )
                                )
                        )
                    }
                }

                AnimatedVisibility(visible = expanded && !banner.isReadyFlash) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (setupProgress.activeFile.isNotBlank()) {
                            Text(
                                text = setupProgress.activeFile,
                                color = c.textMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (setupProgress.diskSizeBytes > 0L) {
                            Text(
                                text = "On disk: ${formatMb(setupProgress.diskSizeBytes)}",
                                color = c.textMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        setupProgress.stages.forEach { st ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                when (st.status) {
                                    StageStatus.DONE -> CodeGramSvgIcon(R.drawable.ic_check, null, size = 12.dp, tint = c.success)
                                    StageStatus.RUNNING -> CircularProgressIndicator(modifier = Modifier.size(11.dp), color = c.accent, strokeWidth = 1.6.dp)
                                    StageStatus.ERROR -> CodeGramSvgIcon(R.drawable.ic_error_circle, null, size = 12.dp, tint = Color.Unspecified)
                                    StageStatus.PENDING -> Spacer(modifier = Modifier.size(12.dp))
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = st.title,
                                    color = if (st.status == StageStatus.PENDING) c.textMuted else c.textPrimary,
                                    fontSize = 11.5.sp
                                )
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "View full progress",
                                color = c.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .pressScaleAnimation()
                                    .clickable(onClick = onOpenDetails)
                                    .padding(vertical = 4.dp)
                            )
                            if (banner.isError) {
                                Text(
                                    text = "Retry",
                                    color = c.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .pressScaleAnimation()
                                        .clickable(onClick = onRetry)
                                        .padding(vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
