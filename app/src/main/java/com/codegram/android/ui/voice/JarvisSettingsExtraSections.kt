package com.codegram.android.ui.voice

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.runtime.JarvisAnimIntensity
import com.codegram.android.runtime.JarvisCaptionSize
import com.codegram.android.runtime.JarvisGender
import com.codegram.android.runtime.JarvisHinglishRegister
import com.codegram.android.runtime.JarvisHumanVoiceVibe
import com.codegram.android.runtime.JarvisIdleTimeoutOption
import com.codegram.android.runtime.JarvisLiveUiState
import com.codegram.android.runtime.JarvisNoiseShieldMode
import com.codegram.android.runtime.JarvisOrbStyle
import com.codegram.android.runtime.JarvisOwnerVoiceprint
import com.codegram.android.runtime.JarvisPersonaPreset
import com.codegram.android.runtime.JarvisReactionLevel
import com.codegram.android.runtime.JarvisSphereSize
import com.codegram.android.runtime.JarvisTechMixLevel
import com.codegram.android.runtime.JarvisUserGender
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlinx.coroutines.launch

@Composable
internal fun JarvisPersonalInfoSection(
    uiState: JarvisLiveUiState,
    actions: JarvisSettingsActions
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val brain = uiState.brainConfig
    var userNameDraft by remember(brain.userName) { mutableStateOf(brain.userName) }
    var assistantNameDraft by remember(brain.displayName) { mutableStateOf(brain.displayName) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        JarvisCardGroup(title = "YOUR PROFILE") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Your Name", color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                JarvisTextInput(
                    value = userNameDraft,
                    placeholder = "Enter your name...",
                    singleLine = true,
                    onValueChange = { userNameDraft = it.take(40) }
                )
                JarvisActionButton("Save Your Name", c.accent, Color.White) {
                    actions.onUpdateConfigValue { it.jarvisUserName = userNameDraft.trim().take(40) }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text("Your Gender (grammar addressing)", color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JarvisUserGender.entries.forEach { ug ->
                        JarvisChoiceChip(
                            Modifier.weight(1f),
                            if (ug == JarvisUserGender.UNSPECIFIED) "Neutral" else ug.label,
                            ug == brain.userGender
                        ) {
                            actions.onUpdateConfigValue { it.jarvisUserGender = ug }
                        }
                    }
                }
            }
        }

        JarvisCardGroup(title = "JARVIS IDENTITY & AUTO-GENDER SYNC") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Assistant Name", color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                JarvisTextInput(
                    value = assistantNameDraft,
                    placeholder = "Jarvis",
                    singleLine = true,
                    onValueChange = { assistantNameDraft = it.take(24) }
                )
                JarvisActionButton("Save Assistant Name", c.accent, Color.White) {
                    actions.onUpdateConfigValue { it.jarvisDisplayName = assistantNameDraft.trim().ifBlank { "Jarvis" }.take(24) }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text("Jarvis Gender (syncs grammar + matching voice)", color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                JarvisGender.entries.forEach { g ->
                    val active = brain.jarvisGender == g
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (active) c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f) else c.chip,
                        border = BorderStroke(1.dp, if (active) c.accent else c.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { actions.onSelectJarvisGender(g) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "${g.label} Voice & Grammar",
                                    color = if (active) emerald else c.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (g == JarvisGender.MALE) {
                                        "\"Main aapki kya madad kar sakta hoon!\" · Auto voice: ${g.defaultVoice.voiceName}"
                                    } else {
                                        "\"Main aapki kya madad kar sakti hoon!\" · Auto voice: ${g.defaultVoice.voiceName}"
                                    },
                                    color = c.textMuted,
                                    fontSize = 11.5.sp
                                )
                            }
                            if (active) CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 18.dp, tint = emerald)
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
internal fun JarvisPersonaSection(
    uiState: JarvisLiveUiState,
    actions: JarvisSettingsActions
) {
    val c = CodeGramThemeTokens.colors
    val brain = uiState.brainConfig
    var directiveDraft by remember(brain.customDirective) { mutableStateOf(brain.customDirective) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        JarvisCardGroup(title = "HUMAN CONVERSATION ENGINE") {
            JarvisToggleRow("Natural Human Voice Mode", "Warm lively cadence instead of robotic Q&A", brain.humanStyleEnabled) { checked ->
                actions.onUpdateConfigValue { s -> s.jarvisHumanStyleEnabled = checked }
            }
            JarvisDivider()
            JarvisToggleRow("Natural Turn-Taking Pauses", "Waits politely through thinking pauses", brain.naturalTurnPauses) { checked ->
                actions.onUpdateConfigValue { s -> s.jarvisNaturalTurnPauses = checked }
            }
            JarvisDivider()
            JarvisToggleRow("Organic Acknowledgments", "Natural unscripted cues before slow checks", brain.humanAcknowledgments) { checked ->
                actions.onUpdateConfigValue { s -> s.jarvisHumanAcknowledgments = checked }
            }
            JarvisDivider()
            JarvisToggleRow("Emotion Mirroring", "Matches energy calmly across wins & bugs", brain.emotionMirroring) { checked ->
                actions.onUpdateConfigValue { s -> s.jarvisEmotionMirroring = checked }
            }
            JarvisDivider()
            JarvisToggleRow("Proactive Follow-Up", "Asks one short natural next-step question", brain.proactiveFollowUp) { checked ->
                actions.onUpdateConfigValue { s -> s.jarvisProactiveFollowUp = checked }
            }
        }

        SectionCaption("HUMAN VIBE")
        JarvisCardGroup {
            JarvisHumanVoiceVibe.entries.forEachIndexed { idx, vibe ->
                if (idx > 0) JarvisDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { actions.onUpdateConfigValue { it.jarvisHumanVibe = vibe } }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(vibe.label, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(vibe.subtitle, color = c.textMuted, fontSize = 11.5.sp)
                    }
                    if (vibe == brain.humanVibe) CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 18.dp, tint = c.accent)
                }
            }
        }

        SectionCaption("VOICE REACTIONS LEVEL")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JarvisReactionLevel.entries.forEach { lvl ->
                JarvisChoiceChip(Modifier.weight(1f), lvl.label.substringBefore(" "), lvl == brain.reactionLevel) {
                    actions.onUpdateConfigValue { it.jarvisReactionLevel = lvl }
                }
            }
        }

        JarvisCardGroup(title = "PERSONALITY PRESET (8)") {
            JarvisPersonaPreset.entries.forEachIndexed { idx, preset ->
                if (idx > 0) JarvisDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { actions.onSelectPersona(preset) }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(preset.label, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(preset.subtitle, color = c.textMuted, fontSize = 11.5.sp)
                    }
                    if (preset == brain.persona) CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 18.dp, tint = c.accent)
                }
            }
        }

        JarvisCardGroup(title = "CUSTOM PERSONA DIRECTIVE") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                JarvisTextInput(
                    value = directiveDraft,
                    placeholder = "Extra personal behavior rules for Jarvis...",
                    singleLine = false,
                    onValueChange = { directiveDraft = it }
                )
                JarvisActionButton("Save Directive", c.accent, Color.White) {
                    actions.onUpdateCustomDirective(directiveDraft)
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
internal fun JarvisOrbBubbleSection(
    uiState: JarvisLiveUiState,
    actions: JarvisSettingsActions
) {
    val c = CodeGramThemeTokens.colors
    val brain = uiState.brainConfig

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        JarvisCardGroup(title = "STAGE LOOK") {
            JarvisToggleRow(
                title = "3D Clay Pastel Stage",
                subtitle = "Soft pastel gradient, blurred orbs, clay bubbles & 3D sphere (Settings stays standard theme)",
                checked = brain.clayThemeEnabled
            ) { checked ->
                actions.onUpdateConfigValue { it.jarvisClayThemeEnabled = checked }
            }
        }

        SectionCaption("FLOATING BUBBLE FACE")
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.codegram.android.runtime.JarvisBubbleFaceStyle.entries.forEach { fs ->
                JarvisChoiceChip(label = fs.label, active = fs == brain.bubbleFaceStyle) {
                    actions.onUpdateConfigValue { it.jarvisBubbleFaceStyle = fs }
                }
            }
        }

        JarvisCardGroup(title = "SCREEN VISION (COOL & SAFE)") {
            JarvisSliderRow(
                title = "Auto-Close Eyes",
                valueLabel = if (brain.visionAutoOffSec <= 0) "Off" else "${brain.visionAutoOffSec}s",
                value = brain.visionAutoOffSec.toFloat(),
                range = 0f..600f,
                steps = 9
            ) { v ->
                actions.onUpdateConfigValue { it.jarvisVisionAutoOffSec = ((v / 60f).toInt() * 60).coerceIn(0, 600) }
            }
            Text(
                text = "Double-tap the floating bubble to open/close Jarvis's eyes. Uses <=640px JPEG frames, duplicate skip, screen-off pause, and auto-cool at 42C.",
                color = c.textMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }

        SectionCaption("ORB STYLE")
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JarvisOrbStyle.entries.forEach { st ->
                JarvisChoiceChip(label = st.label, active = st == brain.orbStyle) {
                    actions.onUpdateConfigValue { it.jarvisOrbStyle = st }
                }
            }
        }

        SectionCaption("FLOATING SPHERE SIZE")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JarvisSphereSize.entries.forEach { sz ->
                JarvisChoiceChip(Modifier.weight(1f), "${sz.label} (${sz.dpValue}dp)", sz == brain.sphereSize) {
                    actions.onUpdateConfigValue { it.jarvisSphereSize = sz }
                }
            }
        }

        JarvisCardGroup(title = "GLASS & PHYSICS TUNING") {
            JarvisSliderRow("Glow Intensity", "${(brain.glowIntensity * 100).toInt()}%", brain.glowIntensity, 0.3f..1.3f) { v ->
                actions.onUpdateConfigValue { it.jarvisGlowIntensity = v }
            }
            JarvisDivider()
            JarvisSliderRow("Bounce Restitution", "${(brain.bubbleRestitution * 100).toInt()}%", brain.bubbleRestitution, 0.25f..0.85f) { v ->
                actions.onUpdateConfigValue { it.jarvisBubbleRestitution = v }
            }
            JarvisDivider()
            JarvisSliderRow("Motion Trail Dots", "${brain.bubbleTrailCount}", brain.bubbleTrailCount.toFloat(), 0f..4f, steps = 3) { v ->
                actions.onUpdateConfigValue { it.jarvisBubbleTrailCount = v.toInt().coerceIn(0, 4) }
            }
            JarvisDivider()
            JarvisSliderRow("Mini-Pill Auto-Collapse", "${brain.miniPillCollapseSec}s", brain.miniPillCollapseSec.toFloat(), 2f..8f, steps = 5) { v ->
                actions.onUpdateConfigValue { it.jarvisMiniPillCollapseSec = v.toInt().coerceIn(2, 8) }
            }
        }

        JarvisCardGroup(title = "IDLE SOFT DIM") {
            JarvisToggleRow("Dim Sphere When Idle", "Softly fades alpha to 0.55 when calm", brain.bubbleIdleDimEnabled) { checked ->
                actions.onUpdateConfigValue { s -> s.jarvisBubbleIdleDimEnabled = checked }
            }
            JarvisDivider()
            JarvisSliderRow("Idle Dim Delay", "${brain.bubbleIdleDimDelaySec}s", brain.bubbleIdleDimDelaySec.toFloat(), 3f..12f, steps = 8) { v ->
                actions.onUpdateConfigValue { s -> s.jarvisBubbleIdleDimDelaySec = v.toInt().coerceIn(3, 12) }
            }
        }
        Text(
            text = "Bubble uses free placement (no forced edge snap), 60fps Choreographer loop, and a magnetic bottom-center X dismiss zone.",
            color = c.textMuted,
            fontSize = 11.5.sp
        )
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
internal fun JarvisCustomizationSection(
    uiState: JarvisLiveUiState,
    actions: JarvisSettingsActions
) {
    val brain = uiState.brainConfig

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionCaption("CAPTION TEXT SIZE")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JarvisCaptionSize.entries.forEach { sz ->
                JarvisChoiceChip(Modifier.weight(1f), sz.label, sz == brain.captionSize) {
                    actions.onUpdateConfigValue { it.jarvisCaptionSize = sz }
                }
            }
        }

        SectionCaption("ANIMATION INTENSITY")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JarvisAnimIntensity.entries.forEach { a ->
                JarvisChoiceChip(Modifier.weight(1f), a.label, a == brain.animIntensity) {
                    actions.onUpdateConfigValue { it.jarvisAnimIntensity = a }
                }
            }
        }

        JarvisCardGroup(title = "STAGE LAYOUT & FEEDBACK") {
            JarvisToggleRow("Show Live Captions", "Display streaming conversation bubbles on stage", brain.showTranscripts) { checked ->
                actions.onUpdateConfigValue { s -> s.jarvisShowTranscripts = checked }
            }
            JarvisDivider()
            JarvisToggleRow("Show Telemetry Micro-Chips", "Show tools count, audio route & memory pills", brain.showTelemetryChips) { checked ->
                actions.onUpdateConfigValue { s -> s.jarvisShowTelemetryChips = checked }
            }
            JarvisDivider()
            JarvisToggleRow("Tactile Haptics", "Subtle ticks on bounce, tap & dismiss", brain.hapticsEnabled) { checked ->
                actions.onUpdateConfigValue { s -> s.jarvisHapticsEnabled = checked }
            }
            JarvisDivider()
            JarvisToggleRow("Compact Stage Layout", "Smaller orb to give more space to captions", brain.compactStageLayout) { checked ->
                actions.onUpdateConfigValue { s -> s.jarvisCompactStageLayout = checked }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
internal fun JarvisNoiseHearingSection(
    uiState: JarvisLiveUiState,
    isSessionActive: Boolean,
    actions: JarvisSettingsActions
) {
    val c = CodeGramThemeTokens.colors
    val brain = uiState.brainConfig
    val scope = rememberCoroutineScope()
    var calibrating by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var calibMsg by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        JarvisCardGroup(title = "NOISE SHIELD MODE") {
            JarvisNoiseShieldMode.entries.forEachIndexed { idx, mode ->
                if (idx > 0) JarvisDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { actions.onUpdateConfigValue { it.jarvisNoiseShieldMode = mode } }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(mode.label, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(mode.subtitle, color = c.textMuted, fontSize = 11.5.sp)
                    }
                    if (mode == brain.noiseShieldMode) CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 18.dp, tint = c.accent)
                }
            }
        }

        JarvisCardGroup(title = "MIC GATE & ECHO GUARD") {
            JarvisSliderRow("Mic Sensitivity", "${(brain.noiseSensitivity * 100).toInt()}%", brain.noiseSensitivity, 0.1f..1f) { v ->
                actions.onUpdateConfigValue { it.jarvisNoiseSensitivity = v }
            }
            JarvisDivider()
            JarvisSliderRow("Echo Cooldown (Speaker)", "${brain.echoCooldownMs} ms", brain.echoCooldownMs.toFloat(), 150f..800f) { v ->
                actions.onUpdateConfigValue { it.jarvisEchoCooldownMs = v.toInt().coerceIn(150, 800) }
            }
            JarvisDivider()
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Room Noise Floor: ${"%.3f".format(uiState.diagnostics.noiseFloorRms)}", color = c.textPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                if (calibrating) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
                JarvisActionButton(
                    label = if (calibrating) "Listening..." else "Auto-Calibrate Quiet Room",
                    bg = c.accent,
                    fg = Color.White
                ) {
                    if (!calibrating && !isSessionActive) {
                        calibrating = true
                        calibMsg = ""
                        scope.launch {
                            val floor = actions.onCalibrateNoiseFloor { p -> progress = p }
                            calibrating = false
                            calibMsg = if (floor != null) "Calibrated baseline: ${"%.3f".format(floor)}" else "Stop active call or allow mic first."
                        }
                    } else if (isSessionActive) {
                        calibMsg = "End the live session before calibrating noise floor."
                    }
                }
                if (calibMsg.isNotBlank()) Text(calibMsg, color = c.textMuted, fontSize = 11.5.sp)
            }
        }
        Text(
            text = "Hardware AEC, NoiseSuppressor & AutomaticGainControl stay enabled whenever supported by your device.",
            color = c.textMuted,
            fontSize = 11.5.sp
        )
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
internal fun JarvisOwnerVoiceSection(
    uiState: JarvisLiveUiState,
    isSessionActive: Boolean,
    actions: JarvisSettingsActions
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val brain = uiState.brainConfig
    val enrolled = uiState.diagnostics.ownerVoiceEnrolled
    val scope = rememberCoroutineScope()
    val samples = remember { mutableStateListOf<FloatArray>() }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var lastTestScore by remember { mutableFloatStateOf(uiState.diagnostics.ownerMatchScore) }
    var consistencyPct by remember(enrolled) { mutableStateOf(actions.onLoadOwnerConsistency()) }
    var statusMsg by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = amber.copy(alpha = if (c.isDark) 0.12f else 0.08f),
            border = BorderStroke(1.dp, amber.copy(alpha = 0.40f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Honest Note: Gemini Live API has no built-in Voice Match endpoint. This uses an upgraded local 24-dim MFCC + Pitch F0 DSP filter (zero cloud, lightweight for 4 GB RAM). Better at rejecting background voices — NOT a bank-grade biometric lock.",
                color = c.textPrimary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(12.dp)
            )
        }

        JarvisCardGroup(title = "OWNER VOICE LOCK") {
            JarvisToggleRow(
                title = "Enable Owner-Only Commands",
                subtitle = if (enrolled) "Ignores unknown speakers during live sessions" else "Enroll at least 3 voice samples first",
                checked = brain.ownerVoiceLockEnabled && enrolled
            ) { want ->
                if (want && !enrolled) {
                    statusMsg = "Enroll 3 voice samples below before turning ON."
                } else {
                    actions.onUpdateConfigValue { s -> s.jarvisOwnerVoiceLockEnabled = want }
                }
            }
            JarvisDivider()
            JarvisSliderRow(
                "Strictness Threshold",
                "${(brain.ownerVoiceThreshold * 100).toInt()}%",
                brain.ownerVoiceThreshold,
                0.60f..0.92f
            ) { v ->
                actions.onUpdateConfigValue { it.jarvisOwnerVoiceThreshold = v }
            }
        }

        JarvisCardGroup(title = "ENROLL 24-DIM MFCC VOICE (3-5 SAMPLES)") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Status: ${if (enrolled) "Enrolled" else "Not enrolled"}${consistencyPct?.let { " · Quality $it%" }.orEmpty()} · Draft: ${samples.size}/${JarvisOwnerVoiceprint.MAX_ENROLL_SAMPLES}",
                    color = if (enrolled) emerald else c.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (lastTestScore > 0f) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Last Live Match: ${(lastTestScore * 100f).toInt()}% (Threshold: ${(brain.ownerVoiceThreshold * 100f).toInt()}%)",
                            color = if (lastTestScore >= brain.ownerVoiceThreshold) emerald else c.danger,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        LinearProgressIndicator(
                            progress = { lastTestScore.coerceIn(0f, 1f) },
                            color = if (lastTestScore >= brain.ownerVoiceThreshold) emerald else c.danger,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Text(
                    text = "Speak naturally in Hinglish for ~2 seconds per sample (5 samples recommended for cleaner centroid).",
                    color = c.textMuted,
                    fontSize = 12.sp
                )
                if (busy) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JarvisActionButton(
                        label = if (busy) "Recording..." else "Record Sample",
                        bg = c.accent,
                        fg = Color.White
                    ) {
                        if (isSessionActive) {
                            statusMsg = "End the live Jarvis call first to record samples."
                            return@JarvisActionButton
                        }
                        if (!busy && samples.size < JarvisOwnerVoiceprint.MAX_ENROLL_SAMPLES) {
                            busy = true
                            scope.launch {
                                val vec = actions.onRecordOwnerSample { p -> progress = p }
                                busy = false
                                if (vec != null) {
                                    samples.add(vec)
                                    statusMsg = "Sample ${samples.size} captured."
                                    if (samples.size >= JarvisOwnerVoiceprint.MIN_ENROLL_SAMPLES) {
                                        val saved = actions.onSaveOwnerVoiceprint(samples.toList())
                                        if (saved) {
                                            consistencyPct = actions.onLoadOwnerConsistency()
                                            statusMsg = "24-dim MFCC voiceprint saved & Keystore-encrypted! Record up to 5 samples for best stability."
                                        }
                                    }
                                } else {
                                    statusMsg = "Voice was too quiet or mic unavailable — try speaking louder."
                                }
                            }
                        }
                    }
                    if (enrolled) {
                        JarvisActionButton("Test Voice", c.chip, c.textPrimary) {
                            if (isSessionActive) {
                                statusMsg = "End the live session before running voice test."
                                return@JarvisActionButton
                            }
                            if (!busy) {
                                busy = true
                                scope.launch {
                                    val res = actions.onTestOwnerVoice { p -> progress = p }
                                    busy = false
                                    statusMsg = if (res != null) {
                                        lastTestScore = res.first
                                        val pct = (res.first * 100f).toInt()
                                        if (res.second) "MATCHED ($pct%) — recognized as owner."
                                        else "NOT MATCHED ($pct%) — below threshold."
                                    } else {
                                        "Test failed — try again."
                                    }
                                }
                            }
                        }
                    }
                    if (enrolled || samples.isNotEmpty()) {
                        JarvisActionButton("Clear", c.danger.copy(alpha = 0.14f), c.danger) {
                            samples.clear()
                            actions.onClearOwnerVoiceprint()
                            statusMsg = "Owner voiceprint cleared."
                        }
                    }
                }
                if (statusMsg.isNotBlank()) {
                    Text(statusMsg, color = c.textPrimary, fontSize = 12.sp)
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
internal fun JarvisLanguageSection(
    uiState: JarvisLiveUiState,
    actions: JarvisSettingsActions
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val brain = uiState.brainConfig

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = emerald.copy(alpha = if (c.isDark) 0.12f else 0.08f),
            border = BorderStroke(1.dp, emerald.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("STRICT HINGLISH · PERMANENT LOCK", color = emerald, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Jarvis speaks ONLY natural Roman-script Hinglish (Hindi in English letters + natural English dev terms). Pure English & Devanagari output are permanently locked out.",
                    color = c.textPrimary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }

        JarvisCardGroup(title = "HINGLISH REGISTER") {
            JarvisHinglishRegister.entries.forEachIndexed { idx, reg ->
                if (idx > 0) JarvisDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { actions.onUpdateConfigValue { it.jarvisHinglishRegister = reg } }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(reg.label, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(reg.rule, color = c.textMuted, fontSize = 11.5.sp)
                    }
                    if (reg == brain.hinglishRegister) CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 18.dp, tint = c.accent)
                }
            }
        }

        SectionCaption("TECH-TERM MIX")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JarvisTechMixLevel.entries.forEach { mix ->
                JarvisChoiceChip(Modifier.weight(1f), mix.label, mix == brain.techMixLevel) {
                    actions.onUpdateConfigValue { it.jarvisTechMixLevel = mix }
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
internal fun JarvisBriefingsSection(
    uiState: JarvisLiveUiState,
    actions: JarvisSettingsActions
) {
    val brain = uiState.brainConfig
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        JarvisCardGroup(title = "BRIEFINGS & AUTOPILOT") {
            JarvisToggleRow("1-Line Startup Briefing", "Shares repo, accounts, quota & CI on connect", brain.startupBriefingEnabled) { checked ->
                actions.onUpdateConfigValue { s -> s.jarvisStartupBriefingEnabled = checked }
            }
            JarvisDivider()
            JarvisToggleRow("Low-Quota Backup Offer", "Offers switching accounts between turns when quota drops", brain.lowQuotaAutopilotEnabled) { checked ->
                actions.onUpdateConfigValue { s -> s.jarvisLowQuotaAutopilotEnabled = checked }
            }
            JarvisDivider()
            JarvisSliderRow("Low-Quota Threshold", "${brain.lowQuotaThresholdPct}%", brain.lowQuotaThresholdPct.toFloat(), 5f..40f) { v ->
                actions.onUpdateConfigValue { s -> s.jarvisLowQuotaThresholdPct = v.toInt().coerceIn(5, 40) }
            }
            JarvisDivider()
            JarvisToggleRow("Proactive Step / CI Alerts", "Concise neural updates on completed steps & builds", brain.proactiveAlerts, actions.onToggleProactiveAlerts)
        }

        SectionCaption("IDLE AUTO-PAUSE")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JarvisIdleTimeoutOption.entries.forEach { opt ->
                JarvisChoiceChip(Modifier.weight(1f), opt.label, opt == uiState.idleTimeout) {
                    actions.onSelectIdleTimeout(opt)
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
internal fun JarvisSliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChange: (Float) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(valueLabel, color = c.accent, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onValueChange, valueRange = range, steps = steps)
    }
}
