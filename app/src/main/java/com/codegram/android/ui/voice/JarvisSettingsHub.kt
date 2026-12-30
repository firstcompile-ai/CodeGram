package com.codegram.android.ui.voice

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.runtime.JarvisBrainEngine
import com.codegram.android.runtime.JarvisContextWindowPreset
import com.codegram.android.runtime.JarvisDeviceTestStatus
import com.codegram.android.runtime.JarvisGender
import com.codegram.android.runtime.JarvisIdleTimeoutOption
import com.codegram.android.runtime.JarvisLiveModel
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisLiveUiState
import com.codegram.android.runtime.JarvisMemoryCategory
import com.codegram.android.runtime.JarvisMemoryItem
import com.codegram.android.runtime.JarvisPersonaPreset
import com.codegram.android.runtime.JarvisResponseStyle
import com.codegram.android.runtime.JarvisThinkingLevel
import com.codegram.android.runtime.JarvisToolContractCatalog
import com.codegram.android.runtime.JarvisToolRisk
import com.codegram.android.runtime.JarvisVoiceCatalog
import com.codegram.android.runtime.JarvisVoicePreset
import com.codegram.android.runtime.JarvisVoiceStyleGroup
import com.codegram.android.runtime.JarvisVoiceTab
import com.codegram.android.runtime.JarvisDuplexMode
import com.codegram.android.data.SettingsStore
import com.codegram.android.runtime.VoiceLanguageMode
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.sapphireCardShimmer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class JarvisSettingsSection(val title: String) {
    HUB("Jarvis Settings"),
    PERSONAL_INFO("Personal Info & Gender"),
    PERSONA("Persona & Human Style"),
    ORB_BUBBLE("Orb & Bubble"),
    CUSTOMIZATION("Customization"),
    VOICE("Voices & Full-Duplex"),
    NOISE("Noise & Hearing"),
    OWNER_VOICE("Owner Voice ID"),
    LANGUAGE("Language"),
    MEMORY("Long-Term Memory"),
    BRAIN("AI Smart Brain"),
    MODELS("Models & API Key"),
    TOOLS("Tools & Security"),
    BRIEFINGS("Briefings & Automation"),
    DIAGNOSTICS("Live Diagnostics")
}

data class JarvisSettingsActions(
    val onSelectModel: (JarvisLiveModel) -> Unit,
    val onSelectVoice: (JarvisVoicePreset) -> Unit,
    val onSelectThinkingLevel: (JarvisThinkingLevel) -> Unit,
    val onSelectLanguageMode: (VoiceLanguageMode) -> Unit,
    val onSelectIdleTimeout: (JarvisIdleTimeoutOption) -> Unit,
    val onSaveGeminiKey: (String) -> Unit,
    val onClearGeminiKey: () -> Unit,
    val onProbeAllModels: () -> Unit,
    val onSelectPersona: (JarvisPersonaPreset) -> Unit,
    val onUpdateCustomDirective: (String) -> Unit,
    val onSelectResponseStyle: (JarvisResponseStyle) -> Unit,
    val onToggleAutoLearn: (Boolean) -> Unit,
    val onToggleInjectMemories: (Boolean) -> Unit,
    val onToggleInjectCustomInstructions: (Boolean) -> Unit,
    val onToggleInjectAppContext: (Boolean) -> Unit,
    val onToggleSaveSessionJournal: (Boolean) -> Unit,
    val onTogglePreferSpeaker: (Boolean) -> Unit,
    val onToggleAutoBargeIn: (Boolean) -> Unit,
    val onToggleProactiveAlerts: (Boolean) -> Unit,
    val onToggleToolEnabled: (String, Boolean) -> Unit,
    val onAddMemory: (String, JarvisMemoryCategory, Int, Boolean) -> Boolean,
    val onUpdateMemory: (String, String, JarvisMemoryCategory, Int, Boolean) -> Boolean,
    val onToggleMemoryPin: (String) -> Unit,
    val onDeleteMemory: (String) -> Unit,
    val onClearAllMemories: () -> Unit,
    val onExportMemories: () -> Unit,
    val onClearSessionJournal: () -> Unit,
    val onSendTestHello: () -> Unit,
    val onCopyDiagnostics: () -> Unit,
    val onUpdateConfigValue: ((SettingsStore) -> Unit) -> Unit = {},
    val onRecordOwnerSample: suspend ((Float) -> Unit) -> FloatArray? = { null },
    val onSaveOwnerVoiceprint: (List<FloatArray>) -> Boolean = { false },
    val onTestOwnerVoice: suspend ((Float) -> Unit) -> Pair<Float, Boolean>? = { null },
    val onClearOwnerVoiceprint: () -> Unit = {},
    val onCalibrateNoiseFloor: suspend ((Float) -> Unit) -> Float? = { null },
    val onOpenAccessibilitySettings: () -> Unit = {},
    val onRefreshAccessibilityState: () -> Unit = {},
    val onSelectJarvisGender: (JarvisGender) -> Unit = {},
    val onLoadToolContracts: () -> JarvisToolContractCatalog? = { null },
    val onLoadOwnerConsistency: () -> Int? = { null },
    val onClearTranscripts: () -> Unit = {},
    val onCopyText: (String, String) -> Unit = { _, _ -> },
    val onCreateVoiceSession: () -> Unit = {},
    val onSwitchVoiceSession: (String) -> Unit = {},
    val onRenameVoiceSession: (String, String) -> Unit = { _, _ -> },
    val onDeleteVoiceSession: (String) -> Unit = {}
)

@Composable
internal fun JarvisSettingsRouter(
    initialSection: JarvisSettingsSection = JarvisSettingsSection.HUB,
    uiState: JarvisLiveUiState,
    geminiSavedKey: String,
    isSessionActive: Boolean,
    actions: JarvisSettingsActions,
    showHubBackButton: Boolean = true,
    onCloseHub: () -> Unit
) {
    var section by remember(initialSection) { mutableStateOf(initialSection) }
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)

    BackHandler(enabled = true) {
        if (section == JarvisSettingsSection.HUB) onCloseHub() else section = JarvisSettingsSection.HUB
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Sub-screen / Hub Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (section == JarvisSettingsSection.HUB && !showHubBackButton) 18.dp else 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (section != JarvisSettingsSection.HUB || showHubBackButton) {
                IconButton(
                    onClick = {
                        if (section == JarvisSettingsSection.HUB) onCloseHub() else section = JarvisSettingsSection.HUB
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    CodeGramSvgIcon(R.drawable.ic_back, "Back", size = 22.dp, tint = c.textPrimary)
                }
            }
            Text(
                text = section.title,
                color = c.textPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (section == JarvisSettingsSection.DIAGNOSTICS) {
                IconButton(onClick = actions.onCopyDiagnostics, modifier = Modifier.size(48.dp)) {
                    CodeGramSvgIcon(R.drawable.ic_copy, "Copy diagnostics", size = 19.dp, tint = c.textPrimary)
                }
            }
        }

        AnimatedContent(
            targetState = section,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "jarvisSettingsNav",
            modifier = Modifier.weight(1f)
        ) { current ->
            when (current) {
                JarvisSettingsSection.HUB -> JarvisHubIndex(
                    uiState = uiState,
                    hasGeminiKey = geminiSavedKey.isNotBlank(),
                    emerald = emerald,
                    amber = amber,
                    actions = actions,
                    onOpen = { section = it }
                )

                JarvisSettingsSection.PERSONAL_INFO -> JarvisPersonalInfoSection(uiState, actions)
                JarvisSettingsSection.PERSONA -> JarvisPersonaSection(uiState, actions)
                JarvisSettingsSection.ORB_BUBBLE -> JarvisOrbBubbleSection(uiState, actions)
                JarvisSettingsSection.CUSTOMIZATION -> JarvisCustomizationSection(uiState, actions)
                JarvisSettingsSection.NOISE -> JarvisNoiseHearingSection(uiState, isSessionActive, actions)
                JarvisSettingsSection.OWNER_VOICE -> JarvisOwnerVoiceSection(uiState, isSessionActive, actions)
                JarvisSettingsSection.LANGUAGE -> JarvisLanguageSection(uiState, actions)
                JarvisSettingsSection.BRIEFINGS -> JarvisBriefingsSection(uiState, actions)

                JarvisSettingsSection.MODELS -> JarvisModelsSection(
                    uiState = uiState,
                    geminiSavedKey = geminiSavedKey,
                    emerald = emerald,
                    onSaveKey = actions.onSaveGeminiKey,
                    onClearKey = actions.onClearGeminiKey,
                    onProbeAll = actions.onProbeAllModels,
                    onSelectModel = actions.onSelectModel,
                    onSelectThinkingLevel = actions.onSelectThinkingLevel
                )

                JarvisSettingsSection.VOICE -> JarvisVoiceAudioSection(
                    uiState = uiState,
                    onSelectVoice = actions.onSelectVoice,
                    onSelectLanguage = actions.onSelectLanguageMode,
                    onSelectStyle = actions.onSelectResponseStyle,
                    onSelectIdle = actions.onSelectIdleTimeout,
                    onToggleSpeaker = actions.onTogglePreferSpeaker,
                    onToggleBargeIn = actions.onToggleAutoBargeIn,
                    onToggleProactiveAlerts = actions.onToggleProactiveAlerts,
                    onUpdateConfigValue = actions.onUpdateConfigValue
                )

                JarvisSettingsSection.MEMORY -> JarvisMemorySection(
                    memories = uiState.memories,
                    emerald = emerald,
                    onAdd = actions.onAddMemory,
                    onUpdate = actions.onUpdateMemory,
                    onTogglePin = actions.onToggleMemoryPin,
                    onDelete = actions.onDeleteMemory,
                    onClearAll = actions.onClearAllMemories,
                    onExport = actions.onExportMemories
                )

                JarvisSettingsSection.BRAIN -> JarvisBrainSection(
                    uiState = uiState,
                    onSelectStyle = actions.onSelectResponseStyle,
                    onUpdateConfigValue = actions.onUpdateConfigValue,
                    onToggleAutoLearn = actions.onToggleAutoLearn,
                    onToggleInjectMemories = actions.onToggleInjectMemories,
                    onToggleInjectCustomInstructions = actions.onToggleInjectCustomInstructions,
                    onToggleInjectAppContext = actions.onToggleInjectAppContext,
                    onToggleSaveJournal = actions.onToggleSaveSessionJournal,
                    onClearJournal = actions.onClearSessionJournal
                )

                JarvisSettingsSection.TOOLS -> JarvisToolsSection(
                    enabledTools = uiState.brainConfig.enabledTools,
                    isAccessibilityEnabled = uiState.diagnostics.isAccessibilityEnabled,
                    onOpenAccessibilitySettings = actions.onOpenAccessibilitySettings,
                    onRefreshAccessibilityState = actions.onRefreshAccessibilityState,
                    onLoadToolContracts = actions.onLoadToolContracts,
                    onToggleTool = actions.onToggleToolEnabled
                )

                JarvisSettingsSection.DIAGNOSTICS -> JarvisDiagSection(
                    uiState = uiState,
                    emerald = emerald,
                    amber = amber,
                    isSessionActive = isSessionActive,
                    onCopy = actions.onCopyDiagnostics,
                    onSendHello = actions.onSendTestHello
                )
            }
        }
    }
}

@Composable
private fun JarvisHubIndex(
    uiState: JarvisLiveUiState,
    hasGeminiKey: Boolean,
    emerald: Color,
    amber: Color,
    actions: JarvisSettingsActions,
    onOpen: (JarvisSettingsSection) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val pinnedCount = uiState.memories.count { it.pinned }
    val contracts = remember { actions.onLoadToolContracts() }
    var search by remember { mutableStateOf("") }
    val q = search.trim().lowercase(Locale.US)
    fun matches(vararg words: String): Boolean = q.isEmpty() || words.any { it.lowercase(Locale.US).contains(q) }
    val isGf = uiState.brainConfig.persona == JarvisPersonaPreset.GIRLFRIEND

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Flagship OLED/Sapphire Hero Card
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = if (c.isDark) Color(0xFF0A1638) else Color(0xFFEEF4FF),
            border = BorderStroke(1.dp, c.accent.copy(alpha = if (c.isDark) 0.42f else 0.28f)),
            modifier = Modifier
                .fillMaxWidth()
                .sapphireCardShimmer(cornerRadius = 20.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(c.accent.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        CodeGramSvgIcon(R.drawable.ic_jarvis_wave, null, size = 23.dp, tint = c.accent)
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = uiState.brainConfig.displayName.ifBlank { "Jarvis" },
                            color = c.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${uiState.activeModel.displayName} · ${uiState.activeVoice.voiceName} (${uiState.brainConfig.jarvisGender.label})",
                            color = c.textMuted,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    JarvisPill(
                        text = if (hasGeminiKey) "Ready" else "No Key",
                        fg = if (hasGeminiKey) emerald else amber,
                        bg = (if (hasGeminiKey) emerald else amber).copy(alpha = 0.14f)
                    )
                }

                // 1-Tap Quick Gender & Companion Mode Controls
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JarvisChoiceChip(Modifier.weight(1f), "Male", uiState.brainConfig.jarvisGender == JarvisGender.MALE) {
                        actions.onSelectJarvisGender(JarvisGender.MALE)
                    }
                    JarvisChoiceChip(Modifier.weight(1f), "Female", uiState.brainConfig.jarvisGender == JarvisGender.FEMALE) {
                        actions.onSelectJarvisGender(JarvisGender.FEMALE)
                    }
                    JarvisChoiceChip(
                        Modifier.weight(1.2f),
                        if (isGf) "GF Mode ON" else "GF Mode",
                        isGf
                    ) {
                        actions.onSelectPersona(if (isGf) JarvisPersonaPreset.CLASSIC else JarvisPersonaPreset.GIRLFRIEND)
                    }
                }
            }
        }

        // Live Settings Search Bar
        JarvisTextInput(
            value = search,
            placeholder = "Search settings (gender, GF, voice, tools, MFCC)...",
            onValueChange = { search = it }
        )

        data class HubRowSpec(
            val icon: Int,
            val title: String,
            val subtitle: String,
            val keywords: List<String>,
            val badge: String? = null,
            val accent: Color? = null,
            val target: JarvisSettingsSection
        )

        val groups = listOf(
            "IDENTITY & STYLE" to listOf(
                HubRowSpec(
                    R.drawable.ic_person_add,
                    "Personal Info & Gender",
                    "${uiState.brainConfig.userName.ifBlank { "Set your name" }} · ${uiState.brainConfig.userGender.label} · ${uiState.brainConfig.jarvisGender.label}",
                    listOf("personal", "name", "user", "gender", "male", "female"),
                    badge = uiState.brainConfig.jarvisGender.label,
                    accent = emerald,
                    target = JarvisSettingsSection.PERSONAL_INFO
                ),
                HubRowSpec(
                    R.drawable.ic_sparkle,
                    "Persona & Girlfriend Mode",
                    "${uiState.brainConfig.persona.label} · ${uiState.brainConfig.reactionLevel.label}",
                    listOf("persona", "girlfriend", "gf", "companion", "human", "nakhre"),
                    badge = if (isGf) "GF" else null,
                    accent = Color(0xFFF472B6),
                    target = JarvisSettingsSection.PERSONA
                ),
                HubRowSpec(
                    R.drawable.ic_jarvis_wave,
                    "Orb & 3D Clay Stage",
                    "${uiState.brainConfig.orbStyle.label} · ${if (uiState.brainConfig.clayThemeEnabled) "Clay Pastel" else "OLED/Light"}",
                    listOf("orb", "bubble", "clay", "3d", "stage"),
                    badge = if (uiState.brainConfig.clayThemeEnabled) "Clay" else null,
                    target = JarvisSettingsSection.ORB_BUBBLE
                ),
                HubRowSpec(
                    R.drawable.ic_edit,
                    "Customization",
                    "${uiState.brainConfig.captionSize.label} text · ${uiState.brainConfig.animIntensity.label} motion",
                    listOf("customization", "text", "caption", "haptic", "anim"),
                    target = JarvisSettingsSection.CUSTOMIZATION
                )
            ),
            "VOICE & HEARING" to listOf(
                HubRowSpec(
                    R.drawable.ic_mic,
                    "Voices & Full-Duplex",
                    "${uiState.activeVoice.voiceName} (${JarvisVoiceCatalog.genderOf(uiState.activeVoice).label}) · ${uiState.brainConfig.duplexMode.label}",
                    listOf("voice", "duplex", "male", "female", "earbuds", "speaker", "audio"),
                    badge = uiState.activeVoice.voiceName,
                    target = JarvisSettingsSection.VOICE
                ),
                HubRowSpec(
                    R.drawable.ic_shield_lock,
                    "Noise & Hearing",
                    "${uiState.brainConfig.noiseShieldMode.label} shield · ${uiState.brainConfig.turnPauseMs}ms pause",
                    listOf("noise", "hearing", "mic", "echo", "vad"),
                    target = JarvisSettingsSection.NOISE
                ),
                HubRowSpec(
                    R.drawable.ic_permission_shield,
                    "Owner Voice ID (MFCC)",
                    if (uiState.brainConfig.ownerVoiceLockEnabled && uiState.diagnostics.ownerVoiceEnrolled) "Lock ON · 24-dim MFCC"
                    else if (uiState.diagnostics.ownerVoiceEnrolled) "Enrolled · Lock OFF"
                    else "Not enrolled (OFF)",
                    listOf("owner", "voiceprint", "mfcc", "lock", "biometric"),
                    badge = if (uiState.brainConfig.ownerVoiceLockEnabled && uiState.diagnostics.ownerVoiceEnrolled) "ON" else "OFF",
                    accent = if (uiState.brainConfig.ownerVoiceLockEnabled && uiState.diagnostics.ownerVoiceEnrolled) emerald else amber,
                    target = JarvisSettingsSection.OWNER_VOICE
                ),
                HubRowSpec(
                    R.drawable.ic_globe,
                    "Language",
                    "Strict Hinglish LOCKED · ${uiState.brainConfig.hinglishRegister.label}",
                    listOf("language", "hinglish", "hindi"),
                    badge = "Locked",
                    target = JarvisSettingsSection.LANGUAGE
                )
            ),
            "INTELLIGENCE & MODELS" to listOf(
                HubRowSpec(
                    R.drawable.ic_brain,
                    "AI Smart Brain",
                    "${uiState.brainConfig.responseStyle.label} · ${uiState.sessionJournal.size} journal notes",
                    listOf("brain", "journal", "style", "smart", "context"),
                    target = JarvisSettingsSection.BRAIN
                ),
                HubRowSpec(
                    R.drawable.ic_lock,
                    "Models & API Key",
                    "${JarvisLiveModel.entries.size} live models · ${uiState.activeModel.modelId}",
                    listOf("model", "key", "api", "gemini"),
                    badge = if (hasGeminiKey) "OK" else "Missing",
                    accent = if (hasGeminiKey) emerald else c.danger,
                    target = JarvisSettingsSection.MODELS
                )
            ),
            "TOOLS & HEALTH" to listOf(
                HubRowSpec(
                    R.drawable.ic_shield_alert,
                    "Tools, Contracts & A11y",
                    if (contracts != null && contracts.tools.isNotEmpty()) {
                        "${contracts.tools.size}/${contracts.maxTargetTools} contracts · ${contracts.lockedCount()} locked"
                    } else {
                        "${uiState.brainConfig.enabledTools.size}/${JarvisLiveProtocol.ALL_TOOL_NAMES.size} tools"
                    },
                    listOf("tools", "contract", "lock", "accessibility", "whatsapp", "youtube", "security"),
                    badge = if (uiState.diagnostics.isAccessibilityEnabled) "A11y ON" else "A11y OFF",
                    accent = if (uiState.diagnostics.isAccessibilityEnabled) emerald else amber,
                    target = JarvisSettingsSection.TOOLS
                ),
                HubRowSpec(
                    R.drawable.ic_refresh,
                    "Briefings & Automation",
                    "Low-quota ${uiState.brainConfig.lowQuotaThresholdPct}% · Auto-pause ${uiState.idleTimeout.label}",
                    listOf("briefing", "quota", "auto", "pause"),
                    target = JarvisSettingsSection.BRIEFINGS
                ),
                HubRowSpec(
                    R.drawable.ic_info,
                    "Live Diagnostics",
                    "VAD gate, owner %, frames & redacted log",
                    listOf("diag", "log", "frame", "debug", "telemetry"),
                    target = JarvisSettingsSection.DIAGNOSTICS
                )
            )
        )

        groups.forEach { (groupTitle, rows) ->
            val visible = if (q.isEmpty()) rows else rows.filter { row ->
                row.title.lowercase(Locale.US).contains(q) ||
                    row.subtitle.lowercase(Locale.US).contains(q) ||
                    row.keywords.any { it.contains(q) }
            }
            if (visible.isNotEmpty()) {
                JarvisCardGroup(title = groupTitle) {
                    visible.forEachIndexed { idx, row ->
                        if (idx > 0) JarvisDivider()
                        JarvisNavRow(
                            iconRes = row.icon,
                            title = row.title,
                            subtitle = row.subtitle,
                            badge = row.badge,
                            badgeColor = row.accent ?: c.accent,
                            onClick = { onOpen(row.target) }
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
private fun JarvisModelsSection(
    uiState: JarvisLiveUiState,
    geminiSavedKey: String,
    emerald: Color,
    onSaveKey: (String) -> Unit,
    onClearKey: () -> Unit,
    onProbeAll: () -> Unit,
    onSelectModel: (JarvisLiveModel) -> Unit,
    onSelectThinkingLevel: (JarvisThinkingLevel) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var draft by remember(geminiSavedKey) { mutableStateOf(geminiSavedKey) }
    var visible by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        JarvisCardGroup(title = "ANDROID KEYSTORE API KEY") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Gemini Live API Key", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    JarvisPill(
                        text = if (geminiSavedKey.isNotBlank()) "Saved" else "Missing",
                        fg = if (geminiSavedKey.isNotBlank()) emerald else c.danger,
                        bg = (if (geminiSavedKey.isNotBlank()) emerald else c.danger).copy(alpha = 0.14f)
                    )
                }
                JarvisTextInput(
                    value = draft,
                    placeholder = "AIza...",
                    monospace = true,
                    password = !visible,
                    onValueChange = { draft = it },
                    trailing = {
                        IconButton(onClick = { visible = !visible }, modifier = Modifier.size(40.dp)) {
                            CodeGramSvgIcon(if (visible) R.drawable.ic_eye_off else R.drawable.ic_eye, "Toggle key visibility", size = 18.dp, tint = c.textMuted)
                        }
                    }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JarvisActionButton("Save Key", c.accent, Color.White) { onSaveKey(draft) }
                    JarvisActionButton("Clear", c.danger.copy(alpha = 0.14f), c.danger) {
                        draft = ""
                        onClearKey()
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            SectionCaption("GEMINI LIVE MODELS (${JarvisLiveModel.entries.size})")
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = c.accent.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.38f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .clickable(enabled = geminiSavedKey.isNotBlank() && !uiState.isProbingModels, onClick = onProbeAll)
            ) {
                Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (uiState.isProbingModels) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), color = c.accent, strokeWidth = 1.8.dp)
                    } else {
                        CodeGramSvgIcon(R.drawable.ic_refresh, "Test all", size = 13.dp, tint = c.accent)
                    }
                    Text("Test All", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        JarvisCardGroup {
            JarvisLiveModel.entries.forEachIndexed { idx, model ->
                if (idx > 0) JarvisDivider()
                val selected = model == uiState.activeModel
                val probe = uiState.modelProbes[model]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectModel(model) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(model.displayName, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            JarvisPill(model.badge, c.textMuted, c.chip)
                        }
                        Text(model.modelId, color = c.accent, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                        Text(model.subtitle, color = c.textMuted, fontSize = 11.5.sp)
                        if (probe != null) {
                            Text(
                                text = if (probe.reachable) "Reachable · HTTP ${probe.httpCode ?: 200} · ${probe.latencyMs}ms"
                                else "HTTP ${probe.httpCode ?: "ERR"} · ${probe.detail}",
                                color = if (probe.reachable) emerald else c.danger,
                                fontSize = 11.sp,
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

        if (uiState.activeModel.supportsThinkingLevel) {
            SectionCaption("THINKING LEVEL (GEMINI 4 LIVE)")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                JarvisThinkingLevel.entries.forEach { lvl ->
                    JarvisChoiceChip(Modifier.weight(1f), lvl.label, lvl == uiState.thinkingLevel) {
                        onSelectThinkingLevel(lvl)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
private fun JarvisVoiceAudioSection(
    uiState: JarvisLiveUiState,
    onSelectVoice: (JarvisVoicePreset) -> Unit,
    onSelectLanguage: (VoiceLanguageMode) -> Unit,
    onSelectStyle: (JarvisResponseStyle) -> Unit,
    onSelectIdle: (JarvisIdleTimeoutOption) -> Unit,
    onToggleSpeaker: (Boolean) -> Unit,
    onToggleBargeIn: (Boolean) -> Unit,
    onToggleProactiveAlerts: (Boolean) -> Unit,
    onUpdateConfigValue: ((SettingsStore) -> Unit) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var search by remember { mutableStateOf("") }
    var voiceTab by remember { mutableStateOf(JarvisVoiceTab.MALE) }
    var group by remember { mutableStateOf(JarvisVoiceStyleGroup.ALL) }
    val filteredVoices = remember(voiceTab, search, group) {
        JarvisVoiceCatalog.filterVoices(voiceTab, search, group)
    }
    val brain = uiState.brainConfig

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        JarvisCardGroup(title = "TRUE FULL-DUPLEX (LISTEN + SPEAK TOGETHER)") {
            JarvisDuplexMode.entries.forEachIndexed { idx, dm ->
                if (idx > 0) JarvisDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onUpdateConfigValue { it.jarvisDuplexMode = dm } }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(dm.label, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(dm.subtitle, color = c.textMuted, fontSize = 11.5.sp)
                    }
                    if (dm == brain.duplexMode) CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 18.dp, tint = c.accent)
                }
            }
            JarvisDivider()
            JarvisSliderRow("Turn-Taking Pause", "${brain.turnPauseMs} ms", brain.turnPauseMs.toFloat(), 320f..1000f) { v ->
                onUpdateConfigValue { it.jarvisTurnPauseMs = v.toInt().coerceIn(320, 1000) }
            }
            JarvisDivider()
            JarvisSliderRow("Barge-In Trigger Chunks", "${brain.bargeInChunks}", brain.bargeInChunks.toFloat(), 1f..4f, steps = 2) { v ->
                onUpdateConfigValue { it.jarvisBargeInChunks = v.toInt().coerceIn(1, 4) }
            }
        }

        JarvisCardGroup(title = "AUDIO ROUTING") {
            JarvisToggleRow("Prefer Loudspeaker", "Main speaker when no headset/BT is connected", brain.preferSpeaker, onToggleSpeaker)
            JarvisDivider()
            JarvisToggleRow("Instant Soft Barge-In", "Stops Jarvis smoothly whenever you speak", brain.autoBargeIn, onToggleBargeIn)
        }

        SectionCaption("GEMINI NEURAL VOICES (${filteredVoices.size}) · STRICT VOICE LOCK")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JarvisChoiceChip(Modifier.weight(1f), "Male (15)", voiceTab == JarvisVoiceTab.MALE) { voiceTab = JarvisVoiceTab.MALE }
            JarvisChoiceChip(Modifier.weight(1f), "Female (14)", voiceTab == JarvisVoiceTab.FEMALE) { voiceTab = JarvisVoiceTab.FEMALE }
            JarvisChoiceChip(Modifier.weight(1f), "All (30)", voiceTab == JarvisVoiceTab.ALL) { voiceTab = JarvisVoiceTab.ALL }
        }
        JarvisTextInput(value = search, placeholder = "Search voice name or tone...", onValueChange = { search = it })
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            JarvisVoiceStyleGroup.entries.forEach { g ->
                JarvisChoiceChip(label = g.label, active = g == group) { group = g }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            filteredVoices.chunked(2).forEach { pair ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { preset ->
                        val active = preset == uiState.activeVoice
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
                                verticalAlignment = Alignment.CenterVertically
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
                                if (active) CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 15.dp, tint = c.accent)
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
internal fun JarvisMemorySection(
    memories: List<JarvisMemoryItem>,
    emerald: Color,
    onAdd: (String, JarvisMemoryCategory, Int, Boolean) -> Boolean,
    onUpdate: (String, String, JarvisMemoryCategory, Int, Boolean) -> Boolean,
    onTogglePin: (String) -> Unit,
    onDelete: (String) -> Unit,
    onClearAll: () -> Unit,
    onExport: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var search by remember { mutableStateOf("") }
    var filterCat by remember { mutableStateOf<JarvisMemoryCategory?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<JarvisMemoryItem?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val filtered = remember(memories, search, filterCat) {
        JarvisBrainEngine.searchMemories(memories, search, filterCat)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Stats & Actions Bar
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            JarvisActionButton("Add Memory", c.accent, Color.White) {
                editingItem = null
                showEditor = true
            }
            JarvisActionButton("Export", c.chip, c.textPrimary, onClick = onExport)
            if (memories.isNotEmpty()) {
                JarvisActionButton("Clear All", c.danger.copy(alpha = 0.14f), c.danger) {
                    showClearConfirm = true
                }
            }
        }

        Text(
            text = "${memories.size}/${JarvisBrainEngine.MAX_MEMORIES} encrypted memories · API keys and passwords are automatically blocked.",
            color = c.textMuted,
            fontSize = 11.5.sp
        )

        JarvisTextInput(value = search, placeholder = "Search memories...", onValueChange = { search = it })

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            JarvisChoiceChip(label = "All", active = filterCat == null) { filterCat = null }
            JarvisMemoryCategory.entries.forEach { cat ->
                JarvisChoiceChip(label = cat.label, active = filterCat == cat) { filterCat = cat }
            }
        }

        if (filtered.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = c.card,
                border = BorderStroke(1.dp, c.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (memories.isEmpty()) {
                        "No memories yet. Tap Add Memory or tell Jarvis what to remember during a live session."
                    } else {
                        "No memories matched your filter."
                    },
                    color = c.textMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(18.dp)
                )
            }
        } else {
            filtered.forEach { item ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = c.card,
                    border = BorderStroke(1.dp, if (item.pinned) c.accent.copy(alpha = 0.55f) else c.borderStrong.copy(alpha = 0.65f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            JarvisPill(item.category.label, c.accent, c.accent.copy(alpha = 0.12f))
                            JarvisPill("P${item.importance}", emerald, emerald.copy(alpha = 0.12f))
                            if (item.source == "jarvis") {
                                JarvisPill("Auto", c.textMuted, c.chip)
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            IconButton(onClick = { onTogglePin(item.id) }, modifier = Modifier.size(34.dp)) {
                                CodeGramSvgIcon(
                                    R.drawable.ic_pin,
                                    if (item.pinned) "Unpin memory" else "Pin memory",
                                    size = 16.dp,
                                    tint = if (item.pinned) c.accent else c.textMuted
                                )
                            }
                            IconButton(
                                onClick = {
                                    editingItem = item
                                    showEditor = true
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                CodeGramSvgIcon(R.drawable.ic_edit, "Edit memory", size = 16.dp, tint = c.textMuted)
                            }
                            IconButton(onClick = { onDelete(item.id) }, modifier = Modifier.size(34.dp)) {
                                CodeGramSvgIcon(R.drawable.ic_trash, "Delete memory", size = 16.dp, tint = c.danger)
                            }
                        }
                        Text(item.content, color = c.textPrimary, fontSize = 13.5.sp, lineHeight = 18.sp)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }

    if (showEditor) {
        MemoryEditorDialog(
            initial = editingItem,
            onDismiss = { showEditor = false },
            onSave = { content, category, importance, pinned ->
                val ok = if (editingItem == null) {
                    onAdd(content, category, importance, pinned)
                } else {
                    onUpdate(editingItem!!.id, content, category, importance, pinned)
                }
                if (ok) showEditor = false
                ok
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear all Jarvis memories?") },
            text = { Text("This deletes all ${memories.size} saved long-term memories permanently.") },
            confirmButton = {
                TextButton(onClick = { showClearConfirm = false; onClearAll() }) {
                    Text("Clear All", color = c.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun MemoryEditorDialog(
    initial: JarvisMemoryItem?,
    onDismiss: () -> Unit,
    onSave: (String, JarvisMemoryCategory, Int, Boolean) -> Boolean
) {
    val c = CodeGramThemeTokens.colors
    var content by remember(initial) { mutableStateOf(initial?.content.orEmpty()) }
    var category by remember(initial) { mutableStateOf(initial?.category ?: JarvisMemoryCategory.FACT) }
    var importance by remember(initial) { mutableIntStateOf(initial?.importance ?: 3) }
    var pinned by remember(initial) { mutableStateOf(initial?.pinned ?: false) }
    var error by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add Long-Term Memory" else "Edit Memory") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                JarvisTextInput(
                    value = content,
                    placeholder = "e.g. Always explain Kotlin code with short examples",
                    singleLine = false,
                    onValueChange = { content = it; error = "" }
                )
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    JarvisMemoryCategory.entries.forEach { cat ->
                        JarvisChoiceChip(label = cat.label, active = cat == category) { category = cat }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Priority:", color = c.textMuted, fontSize = 12.sp)
                    (1..5).forEach { p ->
                        JarvisChoiceChip(label = "$p", active = p == importance) { importance = p }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Pin to top context", color = c.textPrimary, fontSize = 13.sp)
                    Switch(checked = pinned, onCheckedChange = { pinned = it })
                }
                if (error.isNotBlank()) {
                    Text(error, color = c.danger, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val ok = onSave(content, category, importance, pinned)
                if (!ok) {
                    error = "Enter at least 3 characters (API keys/passwords are blocked)."
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun JarvisBrainSection(
    uiState: JarvisLiveUiState,
    onSelectStyle: (JarvisResponseStyle) -> Unit,
    onUpdateConfigValue: ((SettingsStore) -> Unit) -> Unit,
    onToggleAutoLearn: (Boolean) -> Unit,
    onToggleInjectMemories: (Boolean) -> Unit,
    onToggleInjectCustomInstructions: (Boolean) -> Unit,
    onToggleInjectAppContext: (Boolean) -> Unit,
    onToggleSaveJournal: (Boolean) -> Unit,
    onClearJournal: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val brain = uiState.brainConfig
    val isDuplexModel = uiState.activeModel == JarvisLiveModel.GEMINI_LIVE_DUPLEX_1

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        JarvisCardGroup(title = "CHATGPT-STYLE CONTEXT WINDOW") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JarvisContextWindowPreset.entries.forEach { preset ->
                        JarvisChoiceChip(Modifier.weight(1f), preset.shortBadge, preset == brain.contextPreset) {
                            onUpdateConfigValue { it.jarvisContextPreset = preset }
                        }
                    }
                }
                Text(
                    text = brain.contextPreset.subtitle,
                    color = c.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = if (isDuplexModel) {
                        "Note: ${uiState.activeModel.displayName} uses local rolling summary (server compression not supported on this model)."
                    } else {
                        "Server sliding window active (${brain.contextPreset.triggerTokens / 1000}k -> ${brain.contextPreset.targetTokens / 1000}k) + local rolling recap."
                    },
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Memories injected", color = c.textMuted, fontSize = 11.5.sp)
                    Text("${uiState.diagnostics.memoriesLoadedCount}/${uiState.memories.size} (Top-K)", color = emerald, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Est. active context", color = c.textMuted, fontSize = 11.5.sp)
                    Text("~${uiState.diagnostics.estimatedContextChars} chars (${uiState.transcripts.size} turns)", color = c.textPrimary, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                }
                if (uiState.activeRollingSummary.isNotBlank()) {
                    Surface(shape = RoundedCornerShape(10.dp), color = c.chip, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("ROLLING RECAP (ACTIVE SESSION)", color = c.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text(uiState.activeRollingSummary, color = c.textPrimary, fontSize = 11.5.sp, lineHeight = 15.sp)
                        }
                    }
                }
            }
        }

        SectionCaption("RESPONSE STYLE")
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JarvisResponseStyle.entries.forEach { st ->
                JarvisChoiceChip(Modifier.weight(1f), st.label, st == brain.responseStyle) {
                    onSelectStyle(st)
                }
            }
        }

        JarvisCardGroup(title = "SMART BRAIN INTELLIGENCE") {
            JarvisToggleRow("Auto-Learn Durable Facts", "Jarvis silently saves preferences and project goals via memory tool", brain.autoLearn, onToggleAutoLearn)
            JarvisDivider()
            JarvisToggleRow("Recall Long-Term Memory", "Inject pinned & top memories into every session", brain.injectMemories, onToggleInjectMemories)
            JarvisDivider()
            JarvisToggleRow("Use CodeGram Instructions", "Also honor your global Custom Instructions", brain.injectCustomInstructions, onToggleInjectCustomInstructions)
            JarvisDivider()
            JarvisToggleRow("Live App Context", "Share repo, branch, active account & quota at connect", brain.injectAppContext, onToggleInjectAppContext)
            JarvisDivider()
            JarvisToggleRow("Episodic Session Journal", "Remember short summaries of recent voice sessions", brain.saveSessionJournal, onToggleSaveJournal)
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            SectionCaption("RECENT SESSIONS (${uiState.sessionJournal.size})")
            if (uiState.sessionJournal.isNotEmpty()) {
                JarvisActionButton("Clear", c.danger.copy(alpha = 0.14f), c.danger, onClick = onClearJournal)
            }
        }

        if (uiState.sessionJournal.isEmpty()) {
            Surface(shape = RoundedCornerShape(14.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth()) {
                Text("Session summaries appear here after each live conversation.", color = c.textMuted, fontSize = 12.5.sp, modifier = Modifier.padding(14.dp))
            }
        } else {
            uiState.sessionJournal.take(10).forEach { entry ->
                val dateText = remember(entry.startedAtMs) {
                    SimpleDateFormat("MMM d · HH:mm", Locale.US).format(Date(entry.startedAtMs))
                }
                Surface(shape = RoundedCornerShape(12.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("$dateText · ${entry.durationSeconds}s · ${entry.voiceName}", color = c.accent, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        Text(entry.snippet, color = c.textPrimary, fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
private fun JarvisToolsSection(
    enabledTools: Set<String>,
    isAccessibilityEnabled: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onRefreshAccessibilityState: () -> Unit,
    onLoadToolContracts: () -> JarvisToolContractCatalog?,
    onToggleTool: (String, Boolean) -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val catalog = remember { onLoadToolContracts() }
    var selectedDomain by remember { mutableStateOf("all") }
    val items = listOf(
        Triple(JarvisLiveProtocol.TOOL_SEND_TO_AGY, "Run agy Prompts", "Dispatch chat or coding tasks to Antigravity CLI"),
        Triple(JarvisLiveProtocol.TOOL_STOP_ACTIVE_TURN, "Stop Active Turn", "Cancel running agy tasks by voice"),
        Triple(JarvisLiveProtocol.TOOL_GET_APP_STATUS, "Read Status & Quota", "Check repo, branch, account & cached quota"),
        Triple(JarvisLiveProtocol.TOOL_LIST_SAVED_ACCOUNTS, "List Saved Accounts", "Read Auth Vault account labels (never tokens)"),
        Triple(JarvisLiveProtocol.TOOL_SWITCH_ACCOUNT, "Switch Account", "Swap saved accounts when no turn is running"),
        Triple(JarvisLiveProtocol.TOOL_OPEN_SCREEN, "Navigate Screens", "Open Chat, Terminal, Files, Git, Usage, Settings"),
        Triple(JarvisLiveProtocol.TOOL_REMEMBER_MEMORY, "Save Memory", "Store durable non-secret facts automatically"),
        Triple(JarvisLiveProtocol.TOOL_RECALL_MEMORY, "Recall Memory", "Search encrypted long-term memory mid-call"),
        Triple(JarvisLiveProtocol.TOOL_FORGET_MEMORY, "Forget Memory", "Delete matching memories on voice request"),
        Triple(JarvisLiveProtocol.TOOL_READ_TERMINAL_TAIL, "Read Terminal Tail", "Inspect last 40 redacted terminal lines"),
        Triple(JarvisLiveProtocol.TOOL_GET_GIT_STATUS_AND_DIFF, "Git Status & Diff", "Read branch, changes & truncated diff"),
        Triple(JarvisLiveProtocol.TOOL_READ_ACTIVE_FILE, "Read Active File", "Inspect open file in Files editor"),
        Triple(JarvisLiveProtocol.TOOL_RUN_BUILD_CHECK, "Run Build Check", "Read live build/CI status snapshot"),
        Triple(JarvisLiveProtocol.TOOL_TRIGGER_CI, "Trigger CI (Dual Confirm)", "Always requires spoken + on-screen approval"),
        Triple(JarvisLiveProtocol.TOOL_START_PROJECT_DISCOVERY, "Project Discovery", "4-question brief and pipeline plan builder"),
        Triple(JarvisLiveProtocol.TOOL_EXECUTE_APPROVED_PLAN, "Execute Project Plan", "Run approved Android/Web/Backend pipeline via agy"),
        Triple(JarvisLiveProtocol.TOOL_GET_DIRECTOR_STATUS, "Director Status", "Read active plan steps and task progress"),
        Triple(JarvisLiveProtocol.TOOL_STEER_ACTIVE_TURN, "Steer Active Turn", "Safe cancel-and-resume keeping completed work"),
        Triple(JarvisLiveProtocol.TOOL_DISPATCH_PARALLEL_SUBAGENTS, "Parallel Subagents", "2 workers (4GB) / 3 workers (larger RAM)"),
        Triple(JarvisLiveProtocol.TOOL_REQUEST_MASTER_PROMPT_SHEET, "Master Prompt Sheet", "Open verbatim paste bottom sheet over any screen"),
        Triple(JarvisLiveProtocol.TOOL_NARRATE_GIT_DIFF, "Narrate Git Diff", "Summarize changed files, +/- counts & risky lines"),
        Triple(JarvisLiveProtocol.TOOL_READ_BUILD_OR_CRASH_LOG, "Read Crash / Build Log", "Exact failing line with plain-language fix"),
        Triple(JarvisLiveProtocol.TOOL_REVIEW_PR_DIFF, "Voice PR Review", "Short branch diff summary before merge"),
        Triple(JarvisLiveProtocol.TOOL_MERGE_PR, "Merge PR (Tap Required)", "ALWAYS requires explicit on-screen tap approval"),
        Triple(JarvisLiveProtocol.TOOL_BROWSER_CONTROL, "Browser Control", "Drive existing codegram-browser inline WebView"),
        Triple(JarvisLiveProtocol.TOOL_LIST_MCP_TOOLS, "List MCP Tools", "Read connected zero-port stdio MCP plugins"),
        Triple(JarvisLiveProtocol.TOOL_COMPARE_ACCOUNTS_QUOTA, "Compare Accounts Quota", "Compare cached quota across all saved accounts"),
        Triple(JarvisLiveProtocol.TOOL_VERIFY_AND_INSTALL_APK, "Verify & Install APK", "SHA-256/cert verify + system install dialog (voice confirm)"),
        Triple(JarvisLiveProtocol.TOOL_DELETE_APK_ARTIFACT, "Delete APK Artifact", "Delete built APK inside allowed folders (voice confirm)"),
        Triple(JarvisLiveProtocol.TOOL_LIST_INSTALLED_APPS, "List Installed Apps", "List launcher-visible apps on device"),
        Triple(JarvisLiveProtocol.TOOL_GET_APP_INFO, "Get App Info", "Read package name & version of an app"),
        Triple(JarvisLiveProtocol.TOOL_LAUNCH_APP, "Launch App", "Open any launcher-visible app by voice"),
        Triple(JarvisLiveProtocol.TOOL_UNINSTALL_APP, "Uninstall App", "Open Android system uninstall dialog (voice confirm)"),
        Triple(JarvisLiveProtocol.TOOL_GET_SYSTEM_STATS, "System Telemetry", "Battery, charging, thermal, storage, RAM, swap & device info"),
        Triple(JarvisLiveProtocol.TOOL_DEVICE_CONTROL_GATEWAY, "Device & Hardware Control", "Time, network, torch, volume, mute/vibrate, brightness, Wi-Fi/BT/DND & panels"),
        Triple(JarvisLiveProtocol.TOOL_RESOLVE_PENDING_CONFIRMATION, "Natural Intent Confirm", "Approves/cancels pending action from natural user speech")
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (catalog != null && catalog.tools.isNotEmpty()) {
            JarvisCardGroup(title = "TOOL CONTRACT REGISTRY (${catalog.tools.size}/${catalog.maxTargetTools} TARGET)") {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${catalog.directCount()}/${catalog.maxActiveGeminiDeclarations} Gemini live · ${catalog.gatewayCount()} gateway",
                            color = c.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        JarvisPill(
                            text = "${catalog.lockedCount()} Locked PASS",
                            fg = emerald,
                            bg = emerald.copy(alpha = 0.14f)
                        )
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        JarvisChoiceChip(label = "All", active = selectedDomain == "all") { selectedDomain = "all" }
                        catalog.domains.forEach { d ->
                            JarvisChoiceChip(label = d.id, active = selectedDomain == d.id) { selectedDomain = d.id }
                        }
                    }
                    catalog.toolsByDomain(selectedDomain).take(24).forEach { contract ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(contract.id, color = c.textPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                                Text("v${contract.version} · ${contract.risk.name} · ${contract.routedVia}", color = c.textMuted, fontSize = 10.5.sp)
                            }
                            JarvisPill(
                                text = contract.deviceTestStatus.label,
                                fg = if (contract.locked) emerald else if (contract.risk == JarvisToolRisk.DESTRUCTIVE) c.danger else amber,
                                bg = (if (contract.locked) emerald else if (contract.risk == JarvisToolRisk.DESTRUCTIVE) c.danger else amber).copy(alpha = 0.14f)
                            )
                        }
                    }
                }
            }
        }
        JarvisCardGroup(title = "SCOPED ACCESSIBILITY (WHATSAPP & YOUTUBE)") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Jarvis Voice Actions", color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Armed-flag only (10s WhatsApp Send, 15s YouTube play). Zero background clicks.",
                            color = c.textMuted,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp
                        )
                    }
                    JarvisPill(
                        text = if (isAccessibilityEnabled) "ON" else "OFF",
                        fg = if (isAccessibilityEnabled) emerald else amber,
                        bg = (if (isAccessibilityEnabled) emerald else amber).copy(alpha = 0.14f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    JarvisActionButton(
                        label = if (isAccessibilityEnabled) "Manage Accessibility" else "Enable Accessibility",
                        bg = if (isAccessibilityEnabled) c.chip else c.accent,
                        fg = if (isAccessibilityEnabled) c.textPrimary else Color.White,
                        onClick = onOpenAccessibilitySettings
                    )
                    IconButton(onClick = onRefreshAccessibilityState, modifier = Modifier.size(48.dp)) {
                        CodeGramSvgIcon(R.drawable.ic_refresh, "Refresh accessibility status", size = 18.dp, tint = c.textPrimary)
                    }
                }
            }
        }
        JarvisCardGroup(title = "NON_BLOCKING VOICE TOOLS") {
            items.forEachIndexed { idx, (name, title, desc) ->
                if (idx > 0) JarvisDivider()
                JarvisToggleRow(title = title, subtitle = desc, checked = name in enabledTools) {
                    onToggleTool(name, it)
                }
            }
        }
        Text(
            text = "Disabled tools are omitted from the Gemini Live setup payload. Reconnect an active session to apply tool changes.",
            color = CodeGramThemeTokens.colors.textMuted,
            fontSize = 11.5.sp
        )
    }
}

@Composable
private fun JarvisDiagSection(
    uiState: JarvisLiveUiState,
    emerald: Color,
    amber: Color,
    isSessionActive: Boolean,
    onCopy: () -> Unit,
    onSendHello: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val d = uiState.diagnostics

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        JarvisCardGroup(title = "PROTOCOL COUNTERS") {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DiagMetric("Setup mode", d.setupMode, if (d.setupMode == "Minimal Audio") amber else c.textPrimary)
                DiagMetric("setupComplete", if (d.setupCompleted) "YES" else "NO", if (d.setupCompleted) emerald else c.textMuted)
                DiagMetric("Audio route", d.audioRoute, if (d.audioRoute != "Default") emerald else c.textPrimary)
                DiagMetric("Noise gate", if (d.noiseGateOpen) "OPEN" else "CLOSED", if (d.noiseGateOpen) emerald else c.textMuted)
                DiagMetric("Noise floor", "%.3f".format(d.noiseFloorRms), c.textPrimary)
                DiagMetric("Owner voice", if (d.ownerVoiceEnrolled) "${(d.ownerMatchScore * 100).toInt()}% (${if (d.ownerVoiceMatched) "OK" else "BLOCK"})" else "Not enrolled", if (d.ownerVoiceMatched) emerald else c.danger)
                DiagMetric("Barge-in flush", "${d.bargeInLatencyMs} ms", if (d.bargeInLatencyMs in 1..300) emerald else c.textPrimary)
                DiagMetric("Adaptive style", d.effectiveStyleLabel, c.textPrimary)
                DiagMetric("Project bucket", d.activeProjectRepoKey, c.accent)
                DiagMetric("Language mirror", d.detectedLanguageLabel, c.textPrimary)
                DiagMetric("Memories loaded", "${d.memoriesLoadedCount} / ${uiState.memories.size}", c.textPrimary)
                DiagMetric("Enabled tools", "${d.enabledToolsCount}", c.textPrimary)
                DiagMetric("TX audio chunks", "${d.txAudioChunks}", c.textPrimary)
                DiagMetric("RX text / binary", "${d.rxTextFrames} / ${d.rxBinaryFrames}", c.textPrimary)
                DiagMetric("RX audio bytes", "${d.rxAudioBytes} B", if (d.rxAudioBytes > 0L) emerald else c.textMuted)
                DiagMetric("Resumed count", "${uiState.sessionResumedCount}", c.textPrimary)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JarvisActionButton("Copy Diagnostics", c.accent, Color.White, onClick = onCopy)
            if (isSessionActive && d.setupCompleted) {
                JarvisActionButton("Send Hello Ping", c.chip, c.textPrimary, onClick = onSendHello)
            }
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (c.isDark) Color(0xFF060A14) else c.chip,
            border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionCaption("EVENT LOG (KEY REDACTED)")
                if (d.eventLog.isEmpty()) {
                    Text("No events yet.", color = c.textMuted, fontSize = 12.sp)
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
internal fun JarvisCardGroup(title: String? = null, content: @Composable () -> Unit) {
    val c = CodeGramThemeTokens.colors
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        if (!title.isNullOrBlank()) SectionCaption(title)
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.72f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column { content() }
        }
    }
}

@Composable
internal fun SectionCaption(text: String) {
    Text(
        text = text,
        color = CodeGramThemeTokens.colors.textMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.7.sp,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

@Composable
internal fun JarvisDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(CodeGramThemeTokens.colors.border.copy(alpha = 0.7f))
    )
}

@Composable
private fun JarvisNavRow(
    iconRes: Int,
    title: String,
    subtitle: String,
    badge: String? = null,
    badgeColor: Color = CodeGramThemeTokens.colors.accent,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(badgeColor.copy(alpha = if (c.isDark) 0.16f else 0.11f)),
            contentAlignment = Alignment.Center
        ) {
            CodeGramSvgIcon(iconRes, null, size = 18.dp, tint = badgeColor)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = c.textMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!badge.isNullOrBlank()) {
            JarvisPill(text = badge, fg = badgeColor, bg = badgeColor.copy(alpha = if (c.isDark) 0.15f else 0.11f))
        }
        CodeGramSvgIcon(R.drawable.ic_chevron_right, null, size = 18.dp, tint = c.textMuted)
    }
}

@Composable
internal fun JarvisToggleRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val c = CodeGramThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = c.textMuted, fontSize = 11.5.sp, lineHeight = 15.sp)
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun DiagMetric(label: String, value: String, valueColor: Color) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = CodeGramThemeTokens.colors.textMuted, fontSize = 12.5.sp)
        Text(value, color = valueColor, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun JarvisTextInput(
    value: String,
    placeholder: String,
    monospace: Boolean = false,
    password: Boolean = false,
    singleLine: Boolean = true,
    onValueChange: (String) -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = c.chip,
        border = BorderStroke(1.dp, c.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = if (trailing != null) 4.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = c.textMuted.copy(alpha = 0.7f),
                        fontSize = 13.sp,
                        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = singleLine,
                    maxLines = if (singleLine) 1 else 4,
                    visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                    textStyle = TextStyle(
                        color = c.textPrimary,
                        fontSize = 13.sp,
                        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default
                    ),
                    cursorBrush = SolidColor(c.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp)
                )
            }
            trailing?.invoke()
        }
    }
}

@Composable
internal fun JarvisChoiceChip(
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
        Box(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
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
private fun JarvisPill(text: String, fg: Color, bg: Color) {
    Surface(shape = RoundedCornerShape(999.dp), color = bg) {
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
internal fun JarvisActionButton(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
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
