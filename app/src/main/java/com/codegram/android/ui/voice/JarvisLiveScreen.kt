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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.runtime.JarvisConnectionState
import com.codegram.android.runtime.JarvisIdleTimeoutOption
import com.codegram.android.runtime.JarvisLiveModel
import com.codegram.android.runtime.JarvisLiveUiState
import com.codegram.android.runtime.JarvisThinkingLevel
import com.codegram.android.runtime.JarvisTranscriptEntry
import com.codegram.android.runtime.JarvisVoicePreset
import com.codegram.android.runtime.VoiceLanguageMode
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.LocalCodeGramReduceMotion

private enum class JarvisHubTab(val label: String) {
    LIVE("Live"),
    MODELS("Models & Key"),
    VOICES("Voices"),
    DIAGNOSTICS("Debug")
}

/**
 * Dedicated standalone **Jarvis Live Voice** section — completely separate from Chat & Voice Dictation.
 * Uses ONLY official Gemini Live bidirectional audio models (zero Android `TextToSpeech`).
 */
@Composable
fun JarvisLiveScreen(
    uiState: JarvisLiveUiState,
    geminiSavedKey: String,
    onStartOrReconnect: () -> Unit,
    onStop: () -> Unit,
    onToggleMute: () -> Unit,
    onInterrupt: () -> Unit,
    onSendTestHello: () -> Unit,
    onSelectModel: (JarvisLiveModel) -> Unit,
    onSelectVoice: (JarvisVoicePreset) -> Unit,
    onSelectThinkingLevel: (JarvisThinkingLevel) -> Unit,
    onSelectLanguageMode: (VoiceLanguageMode) -> Unit,
    onSelectIdleTimeout: (JarvisIdleTimeoutOption) -> Unit,
    onSaveGeminiKey: (String) -> Unit,
    onClearGeminiKey: () -> Unit,
    onProbeAllModels: () -> Unit,
    onCopyDiagnostics: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val reduceMotion = LocalCodeGramReduceMotion.current

    var activeTab by remember { mutableStateOf(JarvisHubTab.LIVE) }
    val hasGeminiKey = geminiSavedKey.isNotBlank()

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

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Dedicated Jarvis Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 22.dp, tint = c.textPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Jarvis",
                            color = c.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = statusColor.copy(alpha = if (c.isDark) 0.14f else 0.10f),
                            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.42f))
                        ) {
                            Text(
                                text = uiState.connectionState.label,
                                color = statusColor,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = "${uiState.activeModel.modelId} · ${uiState.activeVoice.voiceName}",
                        color = c.textMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (activeTab == JarvisHubTab.DIAGNOSTICS) {
                    IconButton(onClick = onCopyDiagnostics, modifier = Modifier.size(48.dp)) {
                        CodeGramSvgIcon(R.drawable.ic_copy, "Copy Jarvis diagnostics", size = 19.dp, tint = c.textPrimary)
                    }
                } else {
                    Spacer(modifier = Modifier.width(8.dp))
                }
            }

            // Dedicated 4-Tab Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                JarvisHubTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f) else c.chip,
                        border = BorderStroke(1.dp, if (selected) c.accent else c.border),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { activeTab = tab }
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = tab.label,
                                color = if (selected) c.accent else c.textMuted,
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            when (activeTab) {
                JarvisHubTab.LIVE -> JarvisLiveTab(
                    modifier = Modifier.weight(1f),
                    uiState = uiState,
                    hasGeminiKey = hasGeminiKey,
                    isSessionActive = isSessionActive,
                    emerald = emerald,
                    amber = amber,
                    reduceMotion = reduceMotion,
                    onStartOrReconnect = onStartOrReconnect,
                    onStop = onStop,
                    onToggleMute = onToggleMute,
                    onInterrupt = onInterrupt,
                    onSendTestHello = onSendTestHello,
                    onOpenModelsTab = { activeTab = JarvisHubTab.MODELS },
                    onOpenDiagnosticsTab = { activeTab = JarvisHubTab.DIAGNOSTICS }
                )

                JarvisHubTab.MODELS -> JarvisModelsAndKeyTab(
                    modifier = Modifier.weight(1f),
                    uiState = uiState,
                    geminiSavedKey = geminiSavedKey,
                    emerald = emerald,
                    onSelectModel = onSelectModel,
                    onSelectThinkingLevel = onSelectThinkingLevel,
                    onSelectLanguageMode = onSelectLanguageMode,
                    onSelectIdleTimeout = onSelectIdleTimeout,
                    onSaveGeminiKey = onSaveGeminiKey,
                    onClearGeminiKey = onClearGeminiKey,
                    onProbeAllModels = onProbeAllModels
                )

                JarvisHubTab.VOICES -> JarvisVoicesTab(
                    modifier = Modifier.weight(1f),
                    activeVoice = uiState.activeVoice,
                    onSelectVoice = onSelectVoice
                )

                JarvisHubTab.DIAGNOSTICS -> JarvisDiagnosticsTab(
                    modifier = Modifier.weight(1f),
                    uiState = uiState,
                    emerald = emerald,
                    amber = amber,
                    onCopyDiagnostics = onCopyDiagnostics,
                    onSendTestHello = onSendTestHello,
                    isSessionActive = isSessionActive
                )
            }
        }
    }
}

@Composable
private fun JarvisLiveTab(
    modifier: Modifier,
    uiState: JarvisLiveUiState,
    hasGeminiKey: Boolean,
    isSessionActive: Boolean,
    emerald: Color,
    amber: Color,
    reduceMotion: Boolean,
    onStartOrReconnect: () -> Unit,
    onStop: () -> Unit,
    onToggleMute: () -> Unit,
    onInterrupt: () -> Unit,
    onSendTestHello: () -> Unit,
    onOpenModelsTab: () -> Unit,
    onOpenDiagnosticsTab: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val listState = rememberLazyListState()
    LaunchedEffect(uiState.transcripts.size, uiState.transcripts.lastOrNull()?.text) {
        if (uiState.transcripts.isNotEmpty()) {
            listState.animateScrollToItem(uiState.transcripts.lastIndex)
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        // Live meta pills (route + setup mode + timer + audio received)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isSessionActive) {
                SmallBadge(formatJarvisDuration(uiState.elapsedSeconds), c.textPrimary, c.chip, c.border)
                Spacer(modifier = Modifier.width(6.dp))
                SmallBadge(uiState.diagnostics.audioRoute, emerald, emerald.copy(alpha = 0.12f), emerald.copy(alpha = 0.35f))
                Spacer(modifier = Modifier.width(6.dp))
                val rxKb = uiState.diagnostics.rxAudioBytes / 1024L
                SmallBadge("RX ${rxKb}KB", c.accent, c.accent.copy(alpha = 0.12f), c.accent.copy(alpha = 0.35f))
                val idleLeft = uiState.idleSecondsRemaining
                if (idleLeft != null && idleLeft <= 60) {
                    Spacer(modifier = Modifier.width(6.dp))
                    SmallBadge("Idle ${idleLeft}s", amber, amber.copy(alpha = 0.12f), amber.copy(alpha = 0.4f))
                }
            } else {
                SmallBadge("Gemini Live · Zero Android TTS", c.textMuted, c.chip, c.border)
            }
        }

        // Reactive Orb
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(185.dp),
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

        Text(
            text = uiState.statusDetail.ifBlank {
                "Model: ${uiState.activeModel.displayName} · Voice: ${uiState.activeVoice.voiceName}"
            },
            color = c.textMuted,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
        )

        // Missing key or error callout
        if (!hasGeminiKey || uiState.connectionState == JarvisConnectionState.KEY_MISSING) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = amber.copy(alpha = if (c.isDark) 0.12f else 0.08f),
                border = BorderStroke(1.dp, amber.copy(alpha = 0.42f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Gemini API Key Required", color = amber, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Add your encrypted Gemini API key in the Models & Key tab right inside Jarvis.",
                        color = c.textPrimary,
                        fontSize = 12.sp
                    )
                    Surface(
                        shape = RoundedCornerShape(9.dp),
                        color = c.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .clickable(onClick = onOpenModelsTab)
                    ) {
                        Text(
                            text = "Open Models & Key",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        } else if (uiState.errorMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = c.danger.copy(alpha = if (c.isDark) 0.12f else 0.08f),
                border = BorderStroke(1.dp, c.danger.copy(alpha = 0.42f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(uiState.errorMessage, color = c.danger, fontSize = 12.sp, lineHeight = 17.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallActionChip("Retry", c.accent, Color.White, onClick = onStartOrReconnect)
                        SmallActionChip("Check Models", c.chip, c.textPrimary, onClick = onOpenModelsTab)
                        SmallActionChip("Debug Log", c.chip, c.textPrimary, onClick = onOpenDiagnosticsTab)
                    }
                }
            }
        } else if (isSessionActive && uiState.diagnostics.setupCompleted) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                SmallActionChip(
                    label = "Test Voice (Say Hello)",
                    bg = c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f),
                    fg = c.accent,
                    onClick = onSendTestHello
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Live Dual Transcripts
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            if (uiState.transcripts.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (isSessionActive) {
                            "Speak in English, Hindi, or Hinglish — or tap Test Voice (Say Hello) above."
                        } else {
                            "Tap the blue waveform button to start your live Gemini session."
                        },
                        color = c.textMuted,
                        fontSize = 12.5.sp,
                        textAlign = TextAlign.Center,
                        lineHeight = 18.sp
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

        // Vector Icon-Only Control Bar (48dp+ touch targets)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircleControlButton(
                iconRes = if (uiState.isMuted) R.drawable.ic_mic_off else R.drawable.ic_mic,
                contentDesc = if (uiState.isMuted) "Unmute microphone" else "Mute microphone",
                bgColor = if (uiState.isMuted) amber.copy(alpha = 0.22f) else c.card,
                borderColor = if (uiState.isMuted) amber else c.borderStrong,
                tint = if (uiState.isMuted) amber else c.textPrimary,
                enabled = isSessionActive,
                onClick = onToggleMute
            )

            val primaryColor = if (isSessionActive) c.danger else c.accent
            Surface(
                shape = CircleShape,
                color = primaryColor,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                modifier = Modifier
                    .size(66.dp)
                    .pressScaleAnimation(pressedScale = 0.92f)
                    .clip(CircleShape)
                    .clickable { if (isSessionActive) onStop() else onStartOrReconnect() }
                    .semantics {
                        contentDescription = if (isSessionActive) "End Jarvis live session" else "Start Jarvis live session"
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (uiState.connectionState == JarvisConnectionState.CONNECTING ||
                        uiState.connectionState == JarvisConnectionState.RESUMING
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp), color = Color.White, strokeWidth = 2.5.dp)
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

            CircleControlButton(
                iconRes = R.drawable.ic_stop_square,
                contentDesc = "Interrupt Jarvis speaking",
                bgColor = if (uiState.connectionState == JarvisConnectionState.SPEAKING) c.accent.copy(alpha = 0.2f) else c.card,
                borderColor = if (uiState.connectionState == JarvisConnectionState.SPEAKING) c.accent else c.borderStrong,
                tint = if (uiState.connectionState == JarvisConnectionState.SPEAKING) c.accent else c.textMuted,
                enabled = isSessionActive,
                onClick = onInterrupt
            )
        }
    }
}

@Composable
private fun JarvisModelsAndKeyTab(
    modifier: Modifier,
    uiState: JarvisLiveUiState,
    geminiSavedKey: String,
    emerald: Color,
    onSelectModel: (JarvisLiveModel) -> Unit,
    onSelectThinkingLevel: (JarvisThinkingLevel) -> Unit,
    onSelectLanguageMode: (VoiceLanguageMode) -> Unit,
    onSelectIdleTimeout: (JarvisIdleTimeoutOption) -> Unit,
    onSaveGeminiKey: (String) -> Unit,
    onClearGeminiKey: () -> Unit,
    onProbeAllModels: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var keyDraft by remember(geminiSavedKey) { mutableStateOf(geminiSavedKey) }
    var showKey by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Standalone Encrypted Gemini API Key Editor
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("GEMINI API KEY (KEYSTORE)", color = c.textMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                    SmallBadge(
                        text = if (geminiSavedKey.isNotBlank()) "Saved" else "Not set",
                        fg = if (geminiSavedKey.isNotBlank()) emerald else c.danger,
                        bg = (if (geminiSavedKey.isNotBlank()) emerald else c.danger).copy(alpha = 0.12f),
                        border = (if (geminiSavedKey.isNotBlank()) emerald else c.danger).copy(alpha = 0.38f)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.chip,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (keyDraft.isEmpty()) {
                                Text("AIza...", color = c.textMuted.copy(alpha = 0.7f), fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                            }
                            BasicTextField(
                                value = keyDraft,
                                onValueChange = { keyDraft = it },
                                singleLine = true,
                                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                                textStyle = TextStyle(color = c.textPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                                cursorBrush = SolidColor(c.accent),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp)
                            )
                        }
                        IconButton(onClick = { showKey = !showKey }, modifier = Modifier.size(40.dp)) {
                            CodeGramSvgIcon(
                                resId = if (showKey) R.drawable.ic_eye_off else R.drawable.ic_eye,
                                contentDescription = if (showKey) "Hide key" else "Show key",
                                size = 18.dp,
                                tint = c.textMuted
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallActionChip("Save Key", c.accent, Color.White) { onSaveGeminiKey(keyDraft) }
                    SmallActionChip("Clear", c.danger.copy(alpha = 0.14f), c.danger) {
                        keyDraft = ""
                        onClearGeminiKey()
                    }
                }
            }
        }

        // All 5 Official Gemini Live Models + Reachability Probe
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("GEMINI LIVE MODELS (${JarvisLiveModel.entries.size})", color = c.textMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f),
                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.4f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .clickable(enabled = geminiSavedKey.isNotBlank() && !uiState.isProbingModels, onClick = onProbeAllModels)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (uiState.isProbingModels) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), color = c.accent, strokeWidth = 1.8.dp)
                    } else {
                        CodeGramSvgIcon(R.drawable.ic_refresh, "Test all models", size = 13.dp, tint = c.accent)
                    }
                    Text("Test All", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        JarvisLiveModel.entries.forEach { model ->
            val selected = model == uiState.activeModel
            val probe = uiState.modelProbes[model]
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (selected) c.accent.copy(alpha = if (c.isDark) 0.15f else 0.10f) else c.card,
                border = BorderStroke(1.dp, if (selected) c.accent else c.borderStrong.copy(alpha = 0.65f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onSelectModel(model) }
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
                            SmallBadge(model.badge, c.textMuted, c.chip, c.border)
                        }
                        Text(model.modelId, color = c.accent, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                        Text(model.subtitle, color = c.textMuted, fontSize = 11.5.sp)
                        if (probe != null) {
                            Text(
                                text = if (probe.reachable) {
                                    "Reachable · HTTP ${probe.httpCode ?: 200} · ${probe.latencyMs} ms"
                                } else {
                                    "HTTP ${probe.httpCode ?: "ERR"} · ${probe.detail}"
                                },
                                color = if (probe.reachable) emerald else c.danger,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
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

        // Language
        Text("LANGUAGE", color = c.textMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VoiceLanguageMode.entries.forEach { mode ->
                val active = mode == uiState.languageMode
                OptionChip(
                    modifier = Modifier.weight(1f),
                    label = if (mode == VoiceLanguageMode.AUTO) "Auto Mix" else mode.displayName,
                    active = active,
                    onClick = { onSelectLanguageMode(mode) }
                )
            }
        }

        // Thinking level for gemini-4-live
        if (uiState.activeModel.supportsThinkingLevel) {
            Text("THINKING LEVEL (GEMINI 4 LIVE)", color = c.textMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                JarvisThinkingLevel.entries.forEach { lvl ->
                    OptionChip(
                        modifier = Modifier.weight(1f),
                        label = lvl.label,
                        active = lvl == uiState.thinkingLevel,
                        onClick = { onSelectThinkingLevel(lvl) }
                    )
                }
            }
        }

        // Auto-pause idle timeout
        Text("AUTO-PAUSE IDLE TIMEOUT", color = c.textMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JarvisIdleTimeoutOption.entries.forEach { opt ->
                OptionChip(
                    modifier = Modifier.weight(1f),
                    label = opt.label,
                    active = opt == uiState.idleTimeout,
                    onClick = { onSelectIdleTimeout(opt) }
                )
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
private fun JarvisVoicesTab(
    modifier: Modifier,
    activeVoice: JarvisVoicePreset,
    onSelectVoice: (JarvisVoicePreset) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "ALL ${JarvisVoicePreset.entries.size} GEMINI NEURAL VOICES",
            color = c.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp
        )
        JarvisVoicePreset.entries.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { preset ->
                    val active = preset == activeVoice
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (active) c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f) else c.card,
                        border = BorderStroke(1.dp, if (active) c.accent else c.borderStrong.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelectVoice(preset) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = preset.voiceName,
                                    color = if (active) c.accent else c.textPrimary,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(preset.style, color = c.textMuted, fontSize = 11.sp, maxLines = 1)
                            }
                            if (active) {
                                CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 15.dp, tint = c.accent)
                            }
                        }
                    }
                }
                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
private fun JarvisDiagnosticsTab(
    modifier: Modifier,
    uiState: JarvisLiveUiState,
    emerald: Color,
    amber: Color,
    isSessionActive: Boolean,
    onCopyDiagnostics: () -> Unit,
    onSendTestHello: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val d = uiState.diagnostics

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("LIVE PROTOCOL COUNTERS", color = c.textMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                DiagRow("Setup mode", d.setupMode, if (d.setupMode == "Minimal") amber else c.textPrimary)
                DiagRow("setupComplete", if (d.setupCompleted) "YES" else "NO", if (d.setupCompleted) emerald else c.textMuted)
                DiagRow("Audio route", d.audioRoute, if (d.audioRoute == "Speaker" || d.audioRoute == "Bluetooth" || d.audioRoute == "Headset") emerald else c.textPrimary)
                DiagRow("TX audio chunks", d.txAudioChunks.toString(), c.textPrimary)
                DiagRow("RX text frames", d.rxTextFrames.toString(), c.textPrimary)
                DiagRow("RX binary frames", d.rxBinaryFrames.toString(), c.textPrimary)
                DiagRow("RX audio bytes", "${d.rxAudioBytes} B", if (d.rxAudioBytes > 0L) emerald else c.textMuted)
                DiagRow("Resumed count", uiState.sessionResumedCount.toString(), c.textPrimary)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmallActionChip("Copy Diagnostics", c.accent, Color.White, onClick = onCopyDiagnostics)
            if (isSessionActive && d.setupCompleted) {
                SmallActionChip("Send Hello Ping", c.chip, c.textPrimary, onClick = onSendTestHello)
            }
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (c.isDark) Color(0xFF070B14) else c.chip,
            border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("EVENT LOG (API KEY REDACTED)", color = c.textMuted, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                if (d.eventLog.isEmpty()) {
                    Text("No events yet. Start a session or tap Test All in Models & Key.", color = c.textMuted, fontSize = 12.sp)
                } else {
                    d.eventLog.reversed().forEach { line ->
                        Text(line, color = c.textPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 15.sp)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
private fun DiagRow(label: String, value: String, valueColor: Color) {
    val c = CodeGramThemeTokens.colors
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = c.textMuted, fontSize = 12.5.sp)
        Text(value, color = valueColor, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun OptionChip(
    modifier: Modifier = Modifier,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (active) c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f) else c.chip,
        border = BorderStroke(1.dp, if (active) c.accent else c.border)
    ) {
        Box(modifier = Modifier.padding(vertical = 9.dp, horizontal = 6.dp), contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = if (active) c.accent else c.textPrimary,
                fontSize = 12.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SmallBadge(text: String, fg: Color, bg: Color, border: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
        border = BorderStroke(1.dp, border)
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun SmallActionChip(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = bg,
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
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

    Canvas(modifier = Modifier.size(170.dp)) {
        val center = this.center
        val baseRadius = size.minDimension * 0.25f
        val dynamicBoost = activeEnergy * size.minDimension * 0.14f + pulse * 6.dp.toPx()

        drawCircle(
            color = coreStart.copy(alpha = 0.08f + activeEnergy * 0.12f),
            radius = baseRadius + dynamicBoost + 22.dp.toPx(),
            center = center
        )
        drawCircle(
            color = coreStart.copy(alpha = 0.30f + activeEnergy * 0.20f),
            radius = baseRadius + dynamicBoost + 9.dp.toPx(),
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
                Text(entry.text, color = c.textPrimary, fontSize = 13.5.sp, lineHeight = 18.sp)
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
