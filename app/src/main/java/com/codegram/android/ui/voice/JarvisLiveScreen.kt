package com.codegram.android.ui.voice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
import com.codegram.android.runtime.JarvisLiveUiState
import com.codegram.android.runtime.JarvisTranscriptEntry
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.LocalCodeGramReduceMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Clean, flagship **Jarvis Live Voice** stage with a living harmonic Aurora Orb.
 * All configuration (Models & Key, Voice & Audio, Long-Term Memory, AI Smart Brain,
 * Tools & Permissions, Diagnostics) lives neatly inside the dedicated Settings Hub (`ic_settings`).
 * Zero Android `TextToSpeech` anywhere.
 */
@Composable
fun JarvisLiveScreen(
    uiState: JarvisLiveUiState,
    geminiSavedKey: String,
    onStartOrReconnect: () -> Unit,
    onStop: () -> Unit,
    onToggleMute: () -> Unit,
    onInterrupt: () -> Unit,
    onApproveOnScreen: () -> Unit = {},
    onDenyPending: () -> Unit = {},
    onDismissDirectorPlan: () -> Unit = {},
    onOpenMasterPrompt: () -> Unit = {},
    onDismissBuildRecap: () -> Unit = {},
    settingsActions: JarvisSettingsActions,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val reduceMotion = LocalCodeGramReduceMotion.current

    var settingsOpen by remember { mutableStateOf(false) }
    var settingsEntrySection by remember { mutableStateOf(JarvisSettingsSection.HUB) }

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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            AnimatedContent(
                targetState = settingsOpen,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "jarvisStageOrSettings",
                modifier = Modifier.fillMaxSize()
            ) { showSettings ->
                if (showSettings) {
                    JarvisSettingsRouter(
                        initialSection = settingsEntrySection,
                        uiState = uiState,
                        geminiSavedKey = geminiSavedKey,
                        isSessionActive = isSessionActive,
                        actions = settingsActions,
                        onCloseHub = { settingsOpen = false }
                    )
                } else {
                    JarvisCleanStage(
                        uiState = uiState,
                        hasGeminiKey = hasGeminiKey,
                        isSessionActive = isSessionActive,
                        statusColor = statusColor,
                        emerald = emerald,
                        amber = amber,
                        reduceMotion = reduceMotion,
                        onBack = onBack,
                        onOpenSettings = { section ->
                            settingsEntrySection = section
                            settingsOpen = true
                        },
                        onStartOrReconnect = onStartOrReconnect,
                        onStop = onStop,
                        onToggleMute = onToggleMute,
                        onInterrupt = onInterrupt,
                        onApproveOnScreen = onApproveOnScreen,
                        onDenyPending = onDenyPending,
                        onDismissDirectorPlan = onDismissDirectorPlan,
                        onOpenMasterPrompt = onOpenMasterPrompt,
                        onDismissBuildRecap = onDismissBuildRecap,
                        onSendTestHello = settingsActions.onSendTestHello
                    )
                }
            }
        }
    }
}

@Composable
private fun JarvisCleanStage(
    uiState: JarvisLiveUiState,
    hasGeminiKey: Boolean,
    isSessionActive: Boolean,
    statusColor: Color,
    emerald: Color,
    amber: Color,
    reduceMotion: Boolean,
    onBack: () -> Unit,
    onOpenSettings: (JarvisSettingsSection) -> Unit,
    onStartOrReconnect: () -> Unit,
    onStop: () -> Unit,
    onToggleMute: () -> Unit,
    onInterrupt: () -> Unit,
    onApproveOnScreen: () -> Unit,
    onDenyPending: () -> Unit,
    onDismissDirectorPlan: () -> Unit,
    onOpenMasterPrompt: () -> Unit,
    onDismissBuildRecap: () -> Unit,
    onSendTestHello: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val listState = rememberLazyListState()
    LaunchedEffect(uiState.transcripts.size, uiState.transcripts.lastOrNull()?.text) {
        if (uiState.transcripts.isNotEmpty()) {
            listState.animateScrollToItem(uiState.transcripts.lastIndex)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Ultra-Clean Minimal Header: Back | Jarvis title | Settings Gear
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 22.dp, tint = c.textPrimary)
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onOpenSettings(JarvisSettingsSection.MODELS) }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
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
                        text = "Jarvis",
                        color = c.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "${uiState.activeModel.displayName} · ${uiState.activeVoice.voiceName}",
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onOpenMasterPrompt,
                modifier = Modifier.size(48.dp)
            ) {
                CodeGramSvgIcon(R.drawable.ic_paste, "Paste Master Prompt", size = 20.dp, tint = c.textPrimary)
            }

            IconButton(
                onClick = { onOpenSettings(JarvisSettingsSection.HUB) },
                modifier = Modifier.size(48.dp)
            ) {
                CodeGramSvgIcon(R.drawable.ic_settings, "Open Jarvis Settings", size = 22.dp, tint = c.textPrimary)
            }
        }

        // Living Harmonic Aurora Orb
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(255.dp),
            contentAlignment = Alignment.Center
        ) {
            JarvisLivingAuroraOrb(
                connectionState = uiState.connectionState,
                micRms = uiState.micRms,
                outputRms = uiState.outputRms,
                isDark = c.isDark,
                reduceMotion = reduceMotion
            )
        }

        // Clean Status & Single Active Meta Row
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = if (uiState.activeToolLabel.isNotBlank()) {
                    uiState.activeToolLabel.replaceFirstChar { it.uppercase() }
                } else {
                    uiState.connectionState.label
                },
                color = statusColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.2.sp
            )

            if (isSessionActive) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = formatJarvisTime(uiState.elapsedSeconds),
                        color = c.textMuted,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Text("·", color = c.textMuted, fontSize = 12.sp)
                    Text(
                        text = uiState.diagnostics.audioRoute,
                        color = emerald,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    val idleLeft = uiState.idleSecondsRemaining
                    if (idleLeft != null && idleLeft <= 60) {
                        Text("·", color = c.textMuted, fontSize = 12.sp)
                        Text(
                            text = "Idle ${idleLeft}s",
                            color = amber,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            } else if (uiState.memories.isNotEmpty() && uiState.brainConfig.injectMemories) {
                Text(
                    text = "${uiState.brainConfig.persona.label} · ${uiState.memories.size} memories ready",
                    color = c.textMuted,
                    fontSize = 12.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Quiet Inline Alert only when action is needed
        val pendingConfirm = uiState.pendingConfirmation
        val directorPlan = uiState.directorPlan
        val finishedLedger = uiState.buildRunLedger?.takeIf { it.isFinished }
        if (pendingConfirm != null) {
            JarvisSafetyConfirmCard(
                pending = pendingConfirm,
                onApprove = onApproveOnScreen,
                onDeny = onDenyPending,
                modifier = Modifier.padding(horizontal = 18.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
        } else if (finishedLedger != null) {
            JarvisRunRecapCard(
                ledger = finishedLedger,
                onDismiss = onDismissBuildRecap,
                modifier = Modifier.padding(horizontal = 18.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
        } else if (directorPlan != null) {
            JarvisDirectorPlanCard(
                plan = directorPlan,
                onDismiss = onDismissDirectorPlan,
                modifier = Modifier.padding(horizontal = 18.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
        } else if (!hasGeminiKey || uiState.connectionState == JarvisConnectionState.KEY_MISSING) {
            InlineNoticeCard(
                title = "Gemini API Key Needed",
                body = "Add your key inside Jarvis Settings to connect live 24 kHz voice (zero Android TTS).",
                actionLabel = "Open Models & Key",
                color = amber,
                onAction = { onOpenSettings(JarvisSettingsSection.MODELS) }
            )
            Spacer(modifier = Modifier.height(8.dp))
        } else if (uiState.errorMessage.isNotBlank()) {
            InlineNoticeCard(
                title = "Connection Issue",
                body = uiState.errorMessage,
                actionLabel = "Retry",
                color = c.danger,
                secondaryLabel = "Diagnostics",
                onSecondary = { onOpenSettings(JarvisSettingsSection.DIAGNOSTICS) },
                onAction = onStartOrReconnect
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        // Spacious Live Caption Stream
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
        ) {
            if (uiState.transcripts.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (isSessionActive) {
                            "Listening in ${uiState.languageMode.displayName}."
                        } else {
                            "Tap the waveform to talk."
                        },
                        color = c.textMuted,
                        fontSize = 13.5.sp,
                        textAlign = TextAlign.Center
                    )
                    if (isSessionActive && uiState.diagnostics.setupCompleted) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = c.accent.copy(alpha = if (c.isDark) 0.16f else 0.10f),
                            border = BorderStroke(1.dp, c.accent.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(onClick = onSendTestHello)
                        ) {
                            Text(
                                text = "Say Hello Test",
                                color = c.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(uiState.transcripts, key = { it.id }) { entry ->
                        JarvisCaptionBubble(entry)
                    }
                }
            }
        }

        // Ultra-Clean Vector Icon-Only Bottom Dock
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 22.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OrbDockButton(
                iconRes = if (uiState.isMuted) R.drawable.ic_mic_off else R.drawable.ic_mic,
                contentDesc = if (uiState.isMuted) "Unmute mic" else "Mute mic",
                bg = if (uiState.isMuted) amber.copy(alpha = 0.22f) else c.card,
                border = if (uiState.isMuted) amber else c.borderStrong,
                tint = if (uiState.isMuted) amber else c.textPrimary,
                enabled = isSessionActive,
                onClick = onToggleMute
            )

            Surface(
                shape = CircleShape,
                color = if (isSessionActive) c.danger else c.accent,
                border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.18f)),
                modifier = Modifier
                    .size(68.dp)
                    .pressScaleAnimation(pressedScale = 0.92f)
                    .clip(CircleShape)
                    .clickable { if (isSessionActive) onStop() else onStartOrReconnect() }
                    .semantics {
                        contentDescription = if (isSessionActive) "End Jarvis session" else "Start Jarvis session"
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
                            size = 27.dp,
                            tint = Color.White
                        )
                    }
                }
            }

            OrbDockButton(
                iconRes = R.drawable.ic_stop_square,
                contentDesc = "Interrupt speaking",
                bg = if (uiState.connectionState == JarvisConnectionState.SPEAKING) c.accent.copy(alpha = 0.2f) else c.card,
                border = if (uiState.connectionState == JarvisConnectionState.SPEAKING) c.accent else c.borderStrong,
                tint = if (uiState.connectionState == JarvisConnectionState.SPEAKING) c.accent else c.textMuted,
                enabled = isSessionActive,
                onClick = onInterrupt
            )
        }
    }
}

/**
 * Multi-layered harmonic Aurora Orb reacting smoothly to real-time mic & speaker PCM RMS.
 * Freezes gently when Android Reduce Motion (`ANIMATOR_DURATION_SCALE == 0f`) is enabled.
 */
@Composable
private fun JarvisLivingAuroraOrb(
    connectionState: JarvisConnectionState,
    micRms: Float,
    outputRms: Float,
    isDark: Boolean,
    reduceMotion: Boolean
) {
    val energy = when (connectionState) {
        JarvisConnectionState.SPEAKING -> outputRms.coerceIn(0.22f, 1f)
        JarvisConnectionState.LISTENING -> micRms.coerceIn(0.08f, 1f)
        JarvisConnectionState.THINKING,
        JarvisConnectionState.TOOL_RUNNING,
        JarvisConnectionState.CONNECTING,
        JarvisConnectionState.RESUMING -> 0.42f
        else -> 0.06f
    }

    val transition = rememberInfiniteTransition(label = "jarvisAurora")
    val animBreathe by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "jarvisBreathe"
    )
    val animAngleDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 9000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "jarvisOrbit"
    )
    val breathe = if (reduceMotion) 0.5f else animBreathe
    val phaseRad = if (reduceMotion) 0f else (animAngleDeg * PI / 180.0).toFloat()

    val palette = when (connectionState) {
        JarvisConnectionState.LISTENING -> Triple(Color(0xFF34D399), Color(0xFF06B6D4), Color(0xFF064E3B))
        JarvisConnectionState.SPEAKING -> Triple(Color(0xFF60A5FA), Color(0xFF818CF8), Color(0xFF0A1638))
        JarvisConnectionState.THINKING,
        JarvisConnectionState.TOOL_RUNNING -> Triple(Color(0xFFA78BFA), Color(0xFF38BDF8), Color(0xFF1E1B4B))
        JarvisConnectionState.CONNECTING,
        JarvisConnectionState.RESUMING,
        JarvisConnectionState.KEY_MISSING -> Triple(Color(0xFFFBBF24), Color(0xFFF97316), Color(0xFF451A03))
        JarvisConnectionState.ERROR -> Triple(Color(0xFFF87171), Color(0xFFEF4444), Color(0xFF450A0A))
        JarvisConnectionState.IDLE -> if (isDark) {
            Triple(Color(0xFF3B82F6), Color(0xFF0EA5E9), Color(0xFF0A1638))
        } else {
            Triple(Color(0xFF2563EB), Color(0xFF0284C7), Color(0xFF1E3A8A))
        }
    }

    Canvas(modifier = Modifier.size(236.dp)) {
        val center = this.center
        val coreBase = size.minDimension * 0.23f
        val energyPx = energy * 20.dp.toPx()
        val breathePx = breathe * 6.dp.toPx()
        val coreRadius = coreBase + energyPx * 0.42f + breathePx * 0.4f

        // 1. Soft ambient aurora bloom
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    palette.first.copy(alpha = 0.24f + energy * 0.18f),
                    palette.second.copy(alpha = 0.10f + energy * 0.08f),
                    Color.Transparent
                ),
                center = center,
                radius = size.minDimension * 0.50f
            ),
            radius = size.minDimension * 0.50f,
            center = center
        )

        // 2. Three gentle harmonic wave rings
        for (ring in 0..2) {
            val offset = ring * 14.dp.toPx()
            val alpha = (0.34f - ring * 0.09f) + energy * 0.16f
            drawCircle(
                color = (if (ring % 2 == 0) palette.first else palette.second).copy(alpha = alpha.coerceIn(0.06f, 0.65f)),
                radius = coreRadius + offset + energyPx * 0.55f + breathePx * 0.5f,
                center = center,
                style = Stroke(width = (1.8f - ring * 0.4f).dp.toPx())
            )
        }

        // 3. Twelve radial harmonic equalizer ticks around outer orbit
        val tickCount = 12
        val innerOrbit = coreRadius + 16.dp.toPx() + energyPx * 0.45f
        for (i in 0 until tickCount) {
            val theta = phaseRad + (i * (2.0 * PI / tickCount)).toFloat()
            val wave = ((sin(theta * 3f + phaseRad * 2f) + 1f) * 0.5f)
            val tickLen = 3.dp.toPx() + wave * energy * 14.dp.toPx()
            val start = Offset(
                center.x + cos(theta) * innerOrbit,
                center.y + sin(theta) * innerOrbit
            )
            val end = Offset(
                center.x + cos(theta) * (innerOrbit + tickLen),
                center.y + sin(theta) * (innerOrbit + tickLen)
            )
            drawLine(
                color = palette.first.copy(alpha = 0.35f + wave * 0.45f * energy.coerceAtLeast(0.35f)),
                start = start,
                end = end,
                strokeWidth = 2.2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }

        // 4. Orbiting highlight dot
        val dotRadius = coreRadius + 28.dp.toPx() + energyPx * 0.4f
        val dotCenter = Offset(
            center.x + cos(phaseRad) * dotRadius,
            center.y + sin(phaseRad) * dotRadius
        )
        drawCircle(
            color = palette.second.copy(alpha = 0.85f),
            radius = 3.2.dp.toPx(),
            center = dotCenter
        )

        // 5. Liquid luminous inner sphere
        val shimmerOffset = Offset(
            center.x + cos(phaseRad) * coreRadius * 0.35f,
            center.y - coreRadius * 0.32f
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (isDark) 0.55f else 0.72f),
                    palette.first,
                    palette.second.copy(alpha = 0.88f),
                    palette.third
                ),
                center = shimmerOffset,
                radius = coreRadius * 1.45f
            ),
            radius = coreRadius,
            center = center
        )

        // 6. Crisp specular rim
        drawCircle(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.48f),
                    palette.first.copy(alpha = 0.12f),
                    palette.second.copy(alpha = 0.35f)
                )
            ),
            radius = coreRadius,
            center = center,
            style = Stroke(width = 1.2.dp.toPx())
        )
    }
}

@Composable
private fun InlineNoticeCard(
    title: String,
    body: String,
    actionLabel: String,
    color: Color,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    onAction: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = color.copy(alpha = if (c.isDark) 0.12f else 0.08f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(body, color = c.textPrimary, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = color,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onAction)
                ) {
                    Text(
                        text = actionLabel,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                if (!secondaryLabel.isNullOrBlank() && onSecondary != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = c.chip,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onSecondary)
                    ) {
                        Text(
                            text = secondaryLabel,
                            color = c.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun JarvisCaptionBubble(entry: JarvisTranscriptEntry) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (entry.isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (entry.isUser) {
                if (c.isDark) Color(0xFF14234A) else Color(0xFFEFF5FF)
            } else {
                c.card
            },
            border = BorderStroke(
                1.dp,
                if (entry.isUser) c.accent.copy(alpha = 0.35f) else c.borderStrong.copy(alpha = 0.55f)
            ),
            modifier = Modifier.widthIn(max = 290.dp)
        ) {
            Text(
                text = entry.text,
                color = c.textPrimary,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
            )
        }
    }
}

@Composable
private fun OrbDockButton(
    iconRes: Int,
    contentDesc: String,
    bg: Color,
    border: Color,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (enabled) bg else bg.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, if (enabled) border else border.copy(alpha = 0.4f)),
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
                tint = if (enabled) tint else tint.copy(alpha = 0.42f)
            )
        }
    }
}

private fun formatJarvisTime(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    return String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60)
}

@Composable
private fun JarvisDirectorPlanCard(
    plan: com.codegram.android.runtime.JarvisProjectPlan,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (c.isDark) Color(0xFF0B142C) else Color(0xFFF4F7FF),
        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.38f))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${plan.brief.projectName.ifBlank { "New Project" }} · ${plan.pipeline.label}",
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_close, "Dismiss plan card", size = 15.dp, tint = c.textMuted)
                }
            }
            Text(
                text = "${plan.phase.label} · ${plan.steps.size} steps" +
                    if (plan.assignedWorkers > 0) " · ${plan.assignedWorkers} workers" else "",
                color = if (plan.isApproved) emerald else c.accent,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium
            )
            if (plan.statusMessage.isNotBlank()) {
                Text(
                    text = plan.statusMessage,
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
