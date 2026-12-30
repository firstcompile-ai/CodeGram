package com.codegram.android.ui.voice

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.runtime.JarvisConnectionState
import com.codegram.android.runtime.JarvisIdleTimeoutOption
import com.codegram.android.runtime.JarvisLiveModel
import com.codegram.android.runtime.JarvisLiveUiState
import com.codegram.android.runtime.JarvisModelProbeResult
import com.codegram.android.runtime.JarvisThinkingLevel
import com.codegram.android.runtime.JarvisTranscriptEntry
import com.codegram.android.runtime.JarvisVoicePreset
import com.codegram.android.runtime.VoiceLanguageMode
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.LocalCodeGramReduceMotion

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JarvisLiveScreen(
    uiState: JarvisLiveUiState,
    hasGeminiKey: Boolean,
    onStartOrReconnect: () -> Unit,
    onStop: () -> Unit,
    onToggleMute: () -> Unit,
    onInterrupt: () -> Unit,
    onSelectModel: (JarvisLiveModel) -> Unit,
    onSelectVoice: (JarvisVoicePreset) -> Unit,
    onSelectThinkingLevel: (JarvisThinkingLevel) -> Unit,
    onSelectLanguageMode: (VoiceLanguageMode) -> Unit,
    onSelectIdleTimeout: (JarvisIdleTimeoutOption) -> Unit,
    onProbeAllModels: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val reduceMotion = LocalCodeGramReduceMotion.current

    var showModelSheet by remember { mutableStateOf(false) }
    var showConfigSheet by remember { mutableStateOf(false) }

    val isSessionActive = uiState.connectionState in setOf(
        JarvisConnectionState.CONNECTING,
        JarvisConnectionState.LISTENING,
        JarvisConnectionState.SPEAKING,
        JarvisConnectionState.THINKING,
        JarvisConnectionState.TOOL_RUNNING,
        JarvisConnectionState.RESUMING
    )

    val statusColor = when (uiState.connectionState) {
        JarvisConnectionState.LISTENING -> emerald
        JarvisConnectionState.SPEAKING -> c.accent
        JarvisConnectionState.TOOL_RUNNING, JarvisConnectionState.THINKING -> Color(0xFF818CF8)
        JarvisConnectionState.CONNECTING, JarvisConnectionState.RESUMING, JarvisConnectionState.KEY_MISSING -> amber
        JarvisConnectionState.ERROR -> c.danger
        JarvisConnectionState.IDLE -> c.textMuted
    }

    val listState = rememberLazyListState()
    LaunchedEffect(uiState.transcripts.size, uiState.transcripts.lastOrNull()?.text) {
        if (uiState.transcripts.isNotEmpty()) {
            listState.animateScrollToItem(uiState.transcripts.lastIndex)
        }
    }

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top bar: Back | Model Switcher Pill | Settings
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 22.dp, tint = c.textPrimary)
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (c.isDark) Color(0xFF0E1730) else Color(0xFFEEF4FF),
                        border = BorderStroke(1.dp, if (c.isDark) Color(0xFF28417A) else c.accent.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { showModelSheet = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(statusColor)
                            )
                            Text(
                                text = uiState.activeModel.displayName,
                                color = c.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            CodeGramSvgIcon(R.drawable.ic_chevron_down, "Select model", size = 14.dp, tint = c.textMuted)
                        }
                    }
                }

                IconButton(
                    onClick = { showConfigSheet = true },
                    modifier = Modifier.size(48.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_settings, "Jarvis voice settings", size = 21.dp, tint = c.textPrimary)
                }
            }

            // Status / Timer / Key Badge Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = statusColor.copy(alpha = if (c.isDark) 0.14f else 0.10f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (uiState.activeToolLabel.isNotBlank()) {
                                uiState.activeToolLabel
                            } else {
                                uiState.connectionState.label
                            },
                            color = statusColor,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (isSessionActive) {
                            Text(
                                text = formatJarvisDuration(uiState.elapsedSeconds),
                                color = c.textMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }

                val idleLeft = uiState.idleSecondsRemaining
                if (isSessionActive && idleLeft != null && idleLeft <= 60) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = amber.copy(alpha = if (c.isDark) 0.14f else 0.10f),
                        border = BorderStroke(1.dp, amber.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = "Idle ${idleLeft}s",
                            color = amber,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Orb Section
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp),
                contentAlignment = Alignment.Center
            ) {
                JarvisVoiceOrb(
                    connectionState = uiState.connectionState,
                    micRms = uiState.micRms,
                    outputRms = uiState.outputRms,
                    accent = c.accent,
                    emerald = emerald,
                    isDark = c.isDark,
                    reduceMotion = reduceMotion
                )
            }

            // Active Voice Meta Subtitle
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "Jarvis · ${uiState.activeVoice.voiceName} (${uiState.activeVoice.style})",
                    color = c.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = uiState.statusDetail.ifBlank {
                        "${uiState.activeModel.modelId} · ${uiState.languageMode.displayName}"
                    },
                    color = c.textMuted,
                    fontSize = 12.sp,
                    fontFamily = if (uiState.statusDetail.isBlank()) FontFamily.Monospace else FontFamily.Default,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Missing API Key or Error Card (ZERO default Android TTS fallback!)
            if (!hasGeminiKey || uiState.connectionState == JarvisConnectionState.KEY_MISSING) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = amber.copy(alpha = if (c.isDark) 0.12f else 0.09f),
                    border = BorderStroke(1.dp, amber.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Gemini API Key Required",
                            color = amber,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Jarvis streams native 24 kHz Gemini Live audio with zero Android TTS fallback. Save your encrypted Gemini API key in Voice Settings to connect.",
                            color = c.textPrimary,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = c.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(onClick = onOpenVoiceSettings)
                        ) {
                            Text(
                                text = "Open Voice Settings",
                                color = Color.White,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            } else if (uiState.errorMessage.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.danger.copy(alpha = if (c.isDark) 0.12f else 0.08f),
                    border = BorderStroke(1.dp, c.danger.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = uiState.errorMessage,
                            color = c.danger,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = c.chip,
                                border = BorderStroke(1.dp, c.border),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { showModelSheet = true }
                            ) {
                                Text(
                                    text = "Test Models",
                                    color = c.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = c.accent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onStartOrReconnect)
                            ) {
                                Text(
                                    text = "Retry",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Live Dual Transcripts
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                if (uiState.transcripts.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isSessionActive) {
                                "Speak naturally in English, Hindi, or Hinglish.\nAsk Jarvis to run agy tasks, check status, or switch accounts."
                            } else {
                                "Tap the waveform button below to start a live voice session."
                            },
                            color = c.textMuted,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(uiState.transcripts, key = { it.id }) { entry ->
                            JarvisTranscriptBubble(entry)
                        }
                    }
                }
            }

            // Bottom Vector Icon-Only Control Bar (48dp touch targets + contentDescription)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Mute / Unmute
                CircleControlButton(
                    iconRes = if (uiState.isMuted) R.drawable.ic_mic_off else R.drawable.ic_mic,
                    contentDesc = if (uiState.isMuted) "Unmute microphone" else "Mute microphone",
                    bgColor = if (uiState.isMuted) amber.copy(alpha = 0.22f) else c.card,
                    borderColor = if (uiState.isMuted) amber else c.borderStrong,
                    tint = if (uiState.isMuted) amber else c.textPrimary,
                    enabled = isSessionActive,
                    onClick = onToggleMute
                )

                // Primary Start / End Session
                val primaryColor = if (isSessionActive) c.danger else c.accent
                Surface(
                    shape = CircleShape,
                    color = primaryColor,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                    modifier = Modifier
                        .size(66.dp)
                        .pressScaleAnimation(pressedScale = 0.92f)
                        .clip(CircleShape)
                        .clickable {
                            if (isSessionActive) onStop() else onStartOrReconnect()
                        }
                        .semantics {
                            contentDescription = if (isSessionActive) "End Jarvis live session" else "Start Jarvis live session"
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (uiState.connectionState == JarvisConnectionState.CONNECTING ||
                            uiState.connectionState == JarvisConnectionState.RESUMING
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                color = Color.White,
                                strokeWidth = 2.5.dp
                            )
                        } else {
                            CodeGramSvgIcon(
                                resId = if (isSessionActive) R.drawable.ic_close else R.drawable.ic_jarvis_wave,
                                contentDescription = null,
                                size = 26.dp,
                                tint = Color.White
                            )
                        }
                    }
                }

                // Interrupt speaking OR Open Config
                if (uiState.connectionState == JarvisConnectionState.SPEAKING) {
                    CircleControlButton(
                        iconRes = R.drawable.ic_stop_square,
                        contentDesc = "Interrupt Jarvis",
                        bgColor = c.accent.copy(alpha = 0.2f),
                        borderColor = c.accent,
                        tint = c.accent,
                        enabled = true,
                        onClick = onInterrupt
                    )
                } else {
                    CircleControlButton(
                        iconRes = R.drawable.ic_settings,
                        contentDesc = "Open Jarvis model and voice settings",
                        bgColor = c.card,
                        borderColor = c.borderStrong,
                        tint = c.textPrimary,
                        enabled = true,
                        onClick = { showConfigSheet = true }
                    )
                }
            }
        }
    }

    if (showModelSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showModelSheet = false },
            sheetState = sheetState,
            containerColor = if (c.isDark) Color(0xFF0A1020) else Color.White
        ) {
            JarvisModelPickerSheet(
                activeModel = uiState.activeModel,
                probes = uiState.modelProbes,
                isProbing = uiState.isProbingModels,
                hasGeminiKey = hasGeminiKey,
                onProbeAll = onProbeAllModels,
                onSelect = { model ->
                    onSelectModel(model)
                    showModelSheet = false
                }
            )
        }
    }

    if (showConfigSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showConfigSheet = false },
            sheetState = sheetState,
            containerColor = if (c.isDark) Color(0xFF0A1020) else Color.White
        ) {
            JarvisConfigSheet(
                uiState = uiState,
                hasGeminiKey = hasGeminiKey,
                onSelectVoice = onSelectVoice,
                onSelectThinkingLevel = onSelectThinkingLevel,
                onSelectLanguageMode = onSelectLanguageMode,
                onSelectIdleTimeout = onSelectIdleTimeout,
                onOpenVoiceSettings = {
                    showConfigSheet = false
                    onOpenVoiceSettings()
                }
            )
        }
    }
}

@Composable
private fun CircleControlButton(
    iconRes: Int,
    contentDesc: String,
    bgColor: Color,
    borderColor: Color,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (enabled) bgColor else bgColor.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, if (enabled) borderColor else borderColor.copy(alpha = 0.4f)),
        modifier = Modifier
            .size(52.dp)
            .pressScaleAnimation(enabled = enabled, pressedScale = 0.92f)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = contentDesc }
    ) {
        Box(contentAlignment = Alignment.Center) {
            CodeGramSvgIcon(
                resId = iconRes,
                contentDescription = null,
                size = 22.dp,
                tint = if (enabled) tint else tint.copy(alpha = 0.45f)
            )
        }
    }
}

@Composable
private fun JarvisVoiceOrb(
    connectionState: JarvisConnectionState,
    micRms: Float,
    outputRms: Float,
    accent: Color,
    emerald: Color,
    isDark: Boolean,
    reduceMotion: Boolean
) {
    val activeEnergy = when (connectionState) {
        JarvisConnectionState.SPEAKING -> outputRms.coerceIn(0.18f, 1f)
        JarvisConnectionState.LISTENING -> micRms.coerceIn(0.06f, 1f)
        JarvisConnectionState.CONNECTING,
        JarvisConnectionState.RESUMING,
        JarvisConnectionState.THINKING,
        JarvisConnectionState.TOOL_RUNNING -> 0.35f
        else -> 0.05f
    }

    val pulse = if (reduceMotion) {
        0.5f
    } else {
        val transition = rememberInfiniteTransition(label = "jarvisOrb")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "jarvisPulse"
        )
        value
    }

    val coreStart = when (connectionState) {
        JarvisConnectionState.LISTENING -> emerald
        JarvisConnectionState.SPEAKING -> accent
        JarvisConnectionState.TOOL_RUNNING, JarvisConnectionState.THINKING -> Color(0xFF6366F1)
        JarvisConnectionState.ERROR -> Color(0xFFEF4444)
        else -> if (isDark) Color(0xFF1D4ED8) else Color(0xFF2563EB)
    }
    val coreEnd = if (isDark) Color(0xFF0A1638) else Color(0xFF1E3A8A)

    Canvas(modifier = Modifier.size(190.dp)) {
        val center = this.center
        val baseRadius = size.minDimension * 0.25f
        val dynamicBoost = activeEnergy * size.minDimension * 0.14f + pulse * 6.dp.toPx()

        drawCircle(
            color = coreStart.copy(alpha = 0.08f + activeEnergy * 0.12f),
            radius = baseRadius + dynamicBoost + 24.dp.toPx(),
            center = center
        )
        drawCircle(
            color = coreStart.copy(alpha = 0.30f + activeEnergy * 0.20f),
            radius = baseRadius + dynamicBoost + 10.dp.toPx(),
            center = center,
            style = Stroke(width = 1.6.dp.toPx())
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(coreStart.copy(alpha = 0.92f), coreEnd),
                center = center,
                radius = baseRadius + dynamicBoost * 0.4f
            ),
            radius = baseRadius + dynamicBoost * 0.35f,
            center = center
        )
    }
}

@Composable
private fun JarvisTranscriptBubble(entry: JarvisTranscriptEntry) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (entry.isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (entry.isUser) {
                if (c.isDark) Color(0xFF14234A) else Color(0xFFEFF5FF)
            } else {
                c.card
            },
            border = BorderStroke(
                1.dp,
                if (entry.isUser) c.accent.copy(alpha = 0.35f) else c.borderStrong.copy(alpha = 0.6f)
            ),
            modifier = Modifier.widthIn(max = 290.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = if (entry.isUser) "You" else "Jarvis",
                    color = if (entry.isUser) c.accent else c.textMuted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = entry.text,
                    color = c.textPrimary,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp
                )
            }
        }
    }
}

@Composable
private fun JarvisModelPickerSheet(
    activeModel: JarvisLiveModel,
    probes: Map<JarvisLiveModel, JarvisModelProbeResult>,
    isProbing: Boolean,
    hasGeminiKey: Boolean,
    onProbeAll: () -> Unit,
    onSelect: (JarvisLiveModel) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("Gemini Live Voice Models", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("Official bidirectional audio models only", color = c.textMuted, fontSize = 12.sp)
            }
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f),
                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.4f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .clickable(enabled = hasGeminiKey && !isProbing, onClick = onProbeAll)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (isProbing) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), color = c.accent, strokeWidth = 1.8.dp)
                    } else {
                        CodeGramSvgIcon(R.drawable.ic_refresh, "Test all models", size = 13.dp, tint = c.accent)
                    }
                    Text("Test All", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        JarvisLiveModel.entries.forEach { model ->
            val selected = model == activeModel
            val probe = probes[model]
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (selected) c.accent.copy(alpha = if (c.isDark) 0.15f else 0.10f) else c.card,
                border = BorderStroke(1.dp, if (selected) c.accent else c.borderStrong.copy(alpha = 0.65f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onSelect(model) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(model.displayName, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = c.chip,
                                border = BorderStroke(1.dp, c.border)
                            ) {
                                Text(
                                    text = model.badge,
                                    color = c.textMuted,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(model.modelId, color = c.accent, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                        Text(model.subtitle, color = c.textMuted, fontSize = 11.5.sp)
                        if (probe != null) {
                            val probeColor = if (probe.reachable) emerald else c.danger
                            Text(
                                text = if (probe.reachable) {
                                    "Reachable · ${probe.latencyMs} ms"
                                } else {
                                    probe.detail.ifBlank { "Unavailable" }
                                },
                                color = probeColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (selected) {
                        CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 18.dp, tint = c.accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun JarvisConfigSheet(
    uiState: JarvisLiveUiState,
    hasGeminiKey: Boolean,
    onSelectVoice: (JarvisVoicePreset) -> Unit,
    onSelectThinkingLevel: (JarvisThinkingLevel) -> Unit,
    onSelectLanguageMode: (VoiceLanguageMode) -> Unit,
    onSelectIdleTimeout: (JarvisIdleTimeoutOption) -> Unit,
    onOpenVoiceSettings: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Jarvis Voice Settings", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)

        // API key status link
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.65f)),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onOpenVoiceSettings)
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Gemini API Key (Keystore)", color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (hasGeminiKey) "Configured · tap to manage" else "Not set · tap to add key",
                        color = if (hasGeminiKey) emerald else c.danger,
                        fontSize = 12.sp
                    )
                }
                CodeGramSvgIcon(R.drawable.ic_chevron_right, "Open Voice Settings", size = 18.dp, tint = c.textMuted)
            }
        }

        // Language Mode
        Text("LANGUAGE", color = c.textMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VoiceLanguageMode.entries.forEach { mode ->
                val active = mode == uiState.languageMode
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f) else c.chip,
                    border = BorderStroke(1.dp, if (active) c.accent else c.border),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectLanguageMode(mode) }
                ) {
                    Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = if (mode == VoiceLanguageMode.AUTO) "Auto Mix" else mode.displayName,
                            color = if (active) c.accent else c.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                        )
                    }
                }
            }
        }

        // Thinking level (only shown when model supports it, e.g., gemini-4-live)
        if (uiState.activeModel.supportsThinkingLevel) {
            Text("THINKING LEVEL (GEMINI 4 LIVE)", color = c.textMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                JarvisThinkingLevel.entries.forEach { lvl ->
                    val active = lvl == uiState.thinkingLevel
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (active) c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f) else c.chip,
                        border = BorderStroke(1.dp, if (active) c.accent else c.border),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectThinkingLevel(lvl) }
                    ) {
                        Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text(
                                text = lvl.label,
                                color = if (active) c.accent else c.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }

        // Idle Timeout (billing protection)
        Text("AUTO-PAUSE IDLE TIMEOUT", color = c.textMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JarvisIdleTimeoutOption.entries.forEach { opt ->
                val active = opt == uiState.idleTimeout
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f) else c.chip,
                    border = BorderStroke(1.dp, if (active) c.accent else c.border),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectIdleTimeout(opt) }
                ) {
                    Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = opt.label,
                            color = if (active) c.accent else c.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                        )
                    }
                }
            }
        }

        // All 30 Official Prebuilt Voices
        Text(
            text = "GEMINI NEURAL VOICE (${JarvisVoicePreset.entries.size} VOICES)",
            color = c.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.7.sp
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            JarvisVoicePreset.entries.chunked(2).forEach { pair ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { preset ->
                        val active = preset == uiState.activeVoice
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f) else c.card,
                            border = BorderStroke(1.dp, if (active) c.accent else c.border),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelectVoice(preset) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = preset.voiceName,
                                        color = if (active) c.accent else c.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(preset.style, color = c.textMuted, fontSize = 10.5.sp, maxLines = 1)
                                }
                                if (active) {
                                    CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 14.dp, tint = c.accent)
                                }
                            }
                        }
                    }
                    if (pair.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private fun formatJarvisDuration(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val mins = safe / 60
    val secs = safe % 60
    return String.format(java.util.Locale.US, "%d:%02d", mins, secs)
}
