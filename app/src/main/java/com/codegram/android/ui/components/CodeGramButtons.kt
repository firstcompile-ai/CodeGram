package com.codegram.android.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.ui.theme.CodeGramThemeTokens

/**
 * Reusable animated async pill button supporting Idle -> Loading -> Success -> Error
 * with spring press-bounce, haptic feedback, pulsing loading alpha, and double-tap guard.
 */
@Composable
fun AnimatedAsyncPillButton(
    idleText: String,
    state: AsyncButtonState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loadingText: String = "Working...",
    successText: String = "Done",
    errorText: String = idleText,
    enabled: Boolean = true,
    height: Dp = 52.dp,
    @DrawableRes leadingIcon: Int? = null,
    leadingIconUnspecifiedTint: Boolean = false
) {
    val c = CodeGramThemeTokens.colors
    val interactionSource = remember { MutableInteractionSource() }
    val clickable = enabled && state != AsyncButtonState.LOADING && state != AsyncButtonState.SUCCESS

    val pulseAlpha = if (state == AsyncButtonState.LOADING) {
        val infinite = rememberInfiniteTransition(label = "btnPulse")
        val v by infinite.animateFloat(
            initialValue = 0.80f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 650),
                repeatMode = RepeatMode.Reverse
            ),
            label = "btnPulseAlpha"
        )
        v
    } else 1f

    val bgBrush = when (state) {
        AsyncButtonState.SUCCESS -> Brush.horizontalGradient(
            listOf(Color(0xFF143822), Color(0xFF1D4F30), Color(0xFF143822))
        )
        AsyncButtonState.ERROR -> if (enabled) {
            Brush.horizontalGradient(listOf(c.ctaFill, c.ctaFillHighlight, c.ctaFill))
        } else {
            Brush.horizontalGradient(listOf(c.ctaDisabled, c.ctaDisabled))
        }
        else -> if (enabled || state == AsyncButtonState.LOADING) {
            Brush.horizontalGradient(listOf(c.ctaFill, c.ctaFillHighlight, c.ctaFill))
        } else {
            Brush.horizontalGradient(listOf(c.ctaDisabled, c.ctaDisabled))
        }
    }

    val borderColor = when (state) {
        AsyncButtonState.SUCCESS -> c.success.copy(alpha = 0.85f)
        AsyncButtonState.ERROR -> c.danger.copy(alpha = 0.65f)
        else -> if (enabled || state == AsyncButtonState.LOADING) c.accent.copy(alpha = 0.48f) else c.border
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .pressScaleAnimation(enabled = clickable, interactionSource = interactionSource)
            .alpha(pulseAlpha)
            .clip(RoundedCornerShape(32.dp))
            .background(bgBrush)
            .border(1.dp, borderColor, RoundedCornerShape(32.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = clickable,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = state,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            label = "asyncBtnContent"
        ) { target ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                when (target) {
                    AsyncButtonState.LOADING -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = loadingText,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    AsyncButtonState.SUCCESS -> {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_check),
                            contentDescription = "Success",
                            modifier = Modifier.size(18.dp),
                            tint = c.success
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = successText,
                            color = c.success,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    AsyncButtonState.ERROR -> {
                        Text(
                            text = errorText,
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    AsyncButtonState.IDLE -> {
                        if (leadingIcon != null) {
                            Icon(
                                painter = painterResource(id = leadingIcon),
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = if (leadingIconUnspecifiedTint) Color.Unspecified else Color.White
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                        }
                        Text(
                            text = idleText,
                            color = if (enabled) Color.White else c.textMuted,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
