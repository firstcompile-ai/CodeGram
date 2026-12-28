package com.codegram.android.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens

enum class CustomInstructionsSaveState {
    IDLE,
    SAVING,
    SAVED,
    ERROR
}

/**
 * Minimal empty-by-default Custom Instructions settings screen.
 * Contains zero hardcoded personal rules or defaults; user text is injected
 * verbatim as a top-priority directive only when enabled and non-empty.
 */
@Composable
fun CustomInstructionsScreen(
    initialEnabled: Boolean,
    initialText: String,
    saveState: CustomInstructionsSaveState = CustomInstructionsSaveState.IDLE,
    saveError: String = "",
    onDirty: () -> Unit = {},
    onSave: (enabled: Boolean, text: String) -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val haptic = LocalHapticFeedback.current
    var enabled by remember(initialEnabled) { mutableStateOf(initialEnabled) }
    var text by remember(initialText) { mutableStateOf(initialText) }
    val hasChanges = enabled != initialEnabled || text != initialText

    val effectiveState = when {
        saveState == CustomInstructionsSaveState.SAVING -> CustomInstructionsSaveState.SAVING
        hasChanges && saveState == CustomInstructionsSaveState.SAVED -> CustomInstructionsSaveState.IDLE
        else -> saveState
    }

    LaunchedEffect(saveState) {
        if (saveState == CustomInstructionsSaveState.SAVED) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    val buttonBg by animateColorAsState(
        targetValue = when (effectiveState) {
            CustomInstructionsSaveState.SAVED -> if (c.isDark) Color(0xFF0A2E22) else Color(0xFFDCFCE7)
            CustomInstructionsSaveState.SAVING -> c.ctaFill.copy(alpha = 0.72f)
            CustomInstructionsSaveState.ERROR -> if (c.isDark) Color(0xFF3A1215) else Color(0xFFFEE2E2)
            CustomInstructionsSaveState.IDLE -> if (hasChanges) c.ctaFill else c.ctaDisabled
        },
        animationSpec = tween(220),
        label = "ciSaveBg"
    )
    val buttonBorder by animateColorAsState(
        targetValue = when (effectiveState) {
            CustomInstructionsSaveState.SAVED -> if (c.isDark) Color(0xFF10B981).copy(alpha = 0.7f) else Color(0xFF059669).copy(alpha = 0.55f)
            CustomInstructionsSaveState.SAVING -> c.accent.copy(alpha = 0.55f)
            CustomInstructionsSaveState.ERROR -> Color(0xFFEF4444).copy(alpha = 0.65f)
            CustomInstructionsSaveState.IDLE -> if (hasChanges) c.accent.copy(alpha = 0.45f) else c.border
        },
        animationSpec = tween(220),
        label = "ciSaveBorder"
    )
    val buttonContentColor by animateColorAsState(
        targetValue = when (effectiveState) {
            CustomInstructionsSaveState.SAVED -> if (c.isDark) Color(0xFF34D399) else Color(0xFF047857)
            CustomInstructionsSaveState.SAVING -> Color.White
            CustomInstructionsSaveState.ERROR -> if (c.isDark) Color(0xFFFCA5A5) else Color(0xFFB91C1C)
            CustomInstructionsSaveState.IDLE -> if (hasChanges) Color.White else c.textMuted
        },
        animationSpec = tween(220),
        label = "ciSaveContent"
    )
    val canClickSave = effectiveState != CustomInstructionsSaveState.SAVING &&
        (hasChanges || effectiveState == CustomInstructionsSaveState.ERROR)

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.canvasTop.copy(alpha = 0.85f))
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 22.dp, tint = c.textPrimary)
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Custom Instructions",
                    color = c.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(c.border.copy(alpha = 0.65f))
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.75f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                enabled = !enabled
                                onDirty()
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Enable Custom Instructions",
                                color = c.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = if (enabled) "Applied on every Chat and Task turn" else "Off",
                                color = c.textMuted,
                                fontSize = 12.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = enabled,
                            onCheckedChange = {
                                enabled = it
                                onDirty()
                            }
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "INSTRUCTIONS",
                        color = c.textMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.7.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 180.dp)
                            .background(c.card, RoundedCornerShape(14.dp))
                            .border(1.dp, c.borderStrong.copy(alpha = 0.75f), RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        if (text.isEmpty()) {
                            Text(
                                text = "Write your own rules for the assistant...",
                                color = c.textMuted.copy(alpha = 0.7f),
                                fontSize = 14.sp
                            )
                        }
                        BasicTextField(
                            value = text,
                            onValueChange = {
                                text = it
                                onDirty()
                            },
                            textStyle = TextStyle(
                                color = c.textPrimary,
                                fontSize = 14.sp,
                                lineHeight = 20.sp
                            ),
                            cursorBrush = SolidColor(c.accent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 152.dp)
                        )
                    }
                    Text(
                        text = "Empty by default. When enabled and non-empty, your text is injected as a top-priority directive on every Chat and Task turn.",
                        color = c.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val interactionSource = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(32.dp))
                            .background(buttonBg)
                            .border(1.dp, buttonBorder, RoundedCornerShape(32.dp))
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                enabled = canClickSave,
                                onClick = { onSave(enabled, text) }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        AnimatedContent(
                            targetState = effectiveState,
                            transitionSpec = {
                                (fadeIn(tween(200)) + scaleIn(tween(200), initialScale = 0.92f)) togetherWith fadeOut(tween(150))
                            },
                            label = "ciSaveContentAnim"
                        ) { target ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                when (target) {
                                    CustomInstructionsSaveState.SAVING -> {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            color = buttonContentColor,
                                            strokeWidth = 2.dp
                                        )
                                        Text(
                                            text = "Saving...",
                                            color = buttonContentColor,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    CustomInstructionsSaveState.SAVED -> {
                                        CodeGramSvgIcon(
                                            resId = R.drawable.ic_check,
                                            contentDescription = "Saved",
                                            size = 18.dp,
                                            tint = buttonContentColor
                                        )
                                        Text(
                                            text = "Saved",
                                            color = buttonContentColor,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    CustomInstructionsSaveState.ERROR -> {
                                        Text(
                                            text = "Save",
                                            color = buttonContentColor,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    CustomInstructionsSaveState.IDLE -> {
                                        Text(
                                            text = if (hasChanges) "Save" else "Saved",
                                            color = buttonContentColor,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (effectiveState == CustomInstructionsSaveState.ERROR && saveError.isNotBlank()) {
                        Text(
                            text = saveError,
                            color = Color(0xFFEF4444),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                }
            }
        }
    }
}
