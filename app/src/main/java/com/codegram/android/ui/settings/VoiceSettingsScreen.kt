package com.codegram.android.ui.settings

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.runtime.GeminiTranscribeModel
import com.codegram.android.runtime.VoiceConnectionTestResult
import com.codegram.android.runtime.VoiceEngineType
import com.codegram.android.runtime.VoiceLanguageMode
import com.codegram.android.runtime.VoiceMicTestState
import com.codegram.android.runtime.VoiceSettingsUiState
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.components.pressScaleAnimation
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.theme.sapphireCardShimmer

@Composable
fun VoiceSettingsScreen(
    uiState: VoiceSettingsUiState,
    groqSavedKey: String,
    geminiSavedKey: String,
    onSelectEngine: (VoiceEngineType) -> Unit,
    onSelectGeminiModel: (GeminiTranscribeModel) -> Unit,
    onSelectLanguageMode: (VoiceLanguageMode) -> Unit,
    onToggleAutoFallback: (Boolean) -> Unit,
    onSaveGroqKey: (String) -> Unit,
    onClearGroqKey: () -> Unit,
    onSaveGeminiKey: (String) -> Unit,
    onClearGeminiKey: () -> Unit,
    onTestConnection: (VoiceEngineType) -> Unit,
    onTestMic: () -> Unit,
    onBack: () -> Unit
) {
    val c = CodeGramThemeTokens.colors

    val heroBrush = if (c.isDark) {
        Brush.verticalGradient(listOf(Color(0xFF0D1938), Color(0xFF091024), Color(0xFF070B16)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFFEFF5FF), Color(0xFFFFFFFF)))
    }
    val heroBorder = if (c.isDark) Color(0xFF4C8BF5).copy(alpha = 0.28f) else Color(0xFF2563EB).copy(alpha = 0.22f)
    val topSheenColor = if (c.isDark) Color(0xFF60A5FA).copy(alpha = 0.28f) else Color(0xFF2563EB).copy(alpha = 0.14f)
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)

    val displayedEngine = uiState.effectiveEngine
    val heroStatusText = when {
        uiState.fallbackNotice.isNotBlank() -> "Fallback"
        displayedEngine == VoiceEngineType.DEVICE_SPEECH && uiState.speechServiceAvailable -> "Ready"
        displayedEngine == VoiceEngineType.DEVICE_SPEECH -> "Unavailable"
        displayedEngine == VoiceEngineType.GROQ_WHISPER && uiState.groqKeyConfigured -> "Ready"
        displayedEngine == VoiceEngineType.GEMINI_TRANSCRIBE && uiState.geminiKeyConfigured -> "Ready"
        else -> "Key Missing"
    }
    val heroStatusColor = when (heroStatusText) {
        "Ready" -> emerald
        else -> amber
    }

    AmbientGlowBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            SubScreenHeader(title = "Voice & Transcription", onBack = onBack)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // Sapphire Hero Card
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, heroBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(heroBrush)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(Color.Transparent, topSheenColor, Color.Transparent)
                                    )
                                )
                        )
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f))
                                        .border(1.dp, c.accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CodeGramSvgIcon(R.drawable.ic_mic, "Voice", size = 22.dp, tint = c.accent)
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = displayedEngine.displayName,
                                        color = c.textPrimary,
                                        fontSize = 16.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = when (displayedEngine) {
                                            VoiceEngineType.DEVICE_SPEECH -> "Phone speech service (may use internet)"
                                            VoiceEngineType.GROQ_WHISPER -> "whisper-large-v3-turbo"
                                            VoiceEngineType.GEMINI_TRANSCRIBE -> uiState.activeGeminiModel.modelId
                                        },
                                        color = c.textMuted,
                                        fontSize = 12.sp,
                                        fontFamily = if (displayedEngine == VoiceEngineType.DEVICE_SPEECH) FontFamily.Default else FontFamily.Monospace
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = heroStatusColor.copy(alpha = if (c.isDark) 0.15f else 0.12f),
                                    border = BorderStroke(1.dp, heroStatusColor.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        text = heroStatusText,
                                        color = heroStatusColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            if (uiState.fallbackNotice.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = amber.copy(alpha = if (c.isDark) 0.14f else 0.10f),
                                    border = BorderStroke(1.dp, amber.copy(alpha = 0.4f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = uiState.fallbackNotice,
                                        color = amber,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                    )
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusPill(uiState.languageMode.displayName, c.accent)
                                StatusPill(
                                    if (uiState.autoFallbackEnabled) "Cloud Fallback ON" else "Fallback OFF",
                                    if (uiState.autoFallbackEnabled) emerald else c.textMuted
                                )
                            }
                        }
                    }
                }

                // Engine Selector Card
                VoiceCardSection(title = "ACTIVE ENGINE") {
                    VoiceEngineType.entries.forEachIndexed { idx, engine ->
                        if (idx > 0) VoiceDivider()
                        val selected = uiState.activeEngine == engine
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectEngine(engine) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .border(
                                        width = if (selected) 6.dp else 1.8.dp,
                                        color = if (selected) c.accent else c.borderStrong,
                                        shape = CircleShape
                                    )
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(engine.displayName, color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                Text(engine.subtitle, color = c.textMuted, fontSize = 12.sp)
                            }
                        }
                    }
                }

                // Language & Fallback Card
                VoiceCardSection(title = "LANGUAGE & FALLBACK") {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Recognition language",
                            color = c.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            VoiceLanguageMode.entries.forEach { mode ->
                                val active = uiState.languageMode == mode
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (active) c.accent.copy(alpha = if (c.isDark) 0.18f else 0.12f) else c.chip,
                                    border = BorderStroke(1.dp, if (active) c.accent else c.border),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onSelectLanguageMode(mode) }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 9.dp, horizontal = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (mode == VoiceLanguageMode.AUTO) "Auto Mix" else mode.displayName,
                                            color = if (active) c.accent else c.textPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = "Android SpeechRecognizer uses en-IN for English and hi-IN for Hindi and Auto Mix (best effort; mixed-language switching depends on the phone speech service).",
                            color = c.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }
                    VoiceDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleAutoFallback(!uiState.autoFallbackEnabled) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Auto Cloud Fallback", color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "On cloud HTTP error or rate limit, try the other configured cloud engine (if its API key is saved).",
                                color = c.textMuted,
                                fontSize = 12.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = uiState.autoFallbackEnabled,
                            onCheckedChange = onToggleAutoFallback
                        )
                    }
                }

                // Cloud API Keys (BYOK) Card
                VoiceCardSection(title = "CLOUD API KEYS (ANDROID KEYSTORE)") {
                    ApiKeyEditorSection(
                        title = "Groq Whisper API Key",
                        hint = "gsk_...",
                        modelLabel = "whisper-large-v3-turbo",
                        savedKey = groqSavedKey,
                        isTesting = uiState.isTestingConnection,
                        onSave = onSaveGroqKey,
                        onClear = onClearGroqKey,
                        onTest = { onTestConnection(VoiceEngineType.GROQ_WHISPER) }
                    )
                    VoiceDivider()
                    Column(modifier = Modifier.padding(top = 12.dp, start = 16.dp, end = 16.dp)) {
                        Text("Gemini Transcribe Model", color = c.textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            GeminiTranscribeModel.entries.forEach { gm ->
                                val active = uiState.activeGeminiModel == gm
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (active) c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f) else c.chip,
                                    border = BorderStroke(1.dp, if (active) c.accent else c.border),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onSelectGeminiModel(gm) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = gm.modelId,
                                            color = if (active) c.accent else c.textPrimary,
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                        if (active) {
                                            CodeGramSvgIcon(R.drawable.ic_check, "Selected", size = 15.dp, tint = c.accent)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    ApiKeyEditorSection(
                        title = "Gemini API Key",
                        hint = "AIza...",
                        modelLabel = uiState.activeGeminiModel.modelId,
                        savedKey = geminiSavedKey,
                        isTesting = uiState.isTestingConnection,
                        onSave = onSaveGeminiKey,
                        onClear = onClearGeminiKey,
                        onTest = { onTestConnection(VoiceEngineType.GEMINI_TRANSCRIBE) }
                    )
                }

                // Live Diagnostics Card
                VoiceCardSection(title = "LIVE DIAGNOSTICS") {
                    DiagnosticsSection(
                        activeEngine = displayedEngine,
                        isTestingConnection = uiState.isTestingConnection,
                        connectionResult = uiState.connectionTestResult,
                        micTestState = uiState.micTestState,
                        onTestConnection = { onTestConnection(displayedEngine) },
                        onTestMic = onTestMic
                    )
                }
            }
        }
    }
}

@Composable
private fun ApiKeyEditorSection(
    title: String,
    hint: String,
    modelLabel: String,
    savedKey: String,
    isTesting: Boolean,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
    onTest: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    var draft by remember(savedKey) { mutableStateOf(savedKey) }
    var visible by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = c.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(modelLabel, color = c.textMuted, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
            }
            StatusPill(
                text = if (savedKey.isNotBlank()) "Saved" else "Not set",
                color = if (savedKey.isNotBlank()) (if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)) else c.textMuted
            )
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = c.chip,
            border = BorderStroke(1.dp, c.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (draft.isEmpty()) {
                        Text(hint, color = c.textMuted.copy(alpha = 0.7f), fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                        textStyle = TextStyle(color = c.textPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                    )
                }
                IconButton(onClick = { visible = !visible }, modifier = Modifier.size(34.dp)) {
                    CodeGramSvgIcon(
                        resId = if (visible) R.drawable.ic_eye_off else R.drawable.ic_eye,
                        contentDescription = if (visible) "Hide key" else "Show key",
                        size = 17.dp,
                        tint = c.textMuted
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionChip("Save", R.drawable.ic_check, c.accent) { onSave(draft) }
            ActionChip("Clear", R.drawable.ic_trash, c.danger) {
                draft = ""
                onClear()
            }
            ActionChip(
                label = if (isTesting) "Testing..." else "Test",
                iconRes = R.drawable.ic_refresh,
                color = c.textPrimary,
                onClick = onTest
            )
        }
    }
}

@Composable
private fun DiagnosticsSection(
    activeEngine: VoiceEngineType,
    isTestingConnection: Boolean,
    connectionResult: VoiceConnectionTestResult?,
    micTestState: VoiceMicTestState,
    onTestConnection: () -> Unit,
    onTestMic: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    val emerald = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)

    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = c.accent.copy(alpha = if (c.isDark) 0.16f else 0.10f),
                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
                modifier = Modifier
                    .weight(1f)
                    .pressScaleAnimation(enabled = !isTestingConnection, pressedScale = 0.96f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = !isTestingConnection, onClick = onTestConnection)
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 11.dp, horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (isTestingConnection) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), color = c.accent, strokeWidth = 2.dp)
                    } else {
                        CodeGramSvgIcon(R.drawable.ic_refresh, null, size = 15.dp, tint = c.accent)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Test Connection", color = c.accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (micTestState.isRunning) c.chip else c.accent,
                modifier = Modifier
                    .weight(1f)
                    .pressScaleAnimation(enabled = !micTestState.isRunning, pressedScale = 0.96f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = !micTestState.isRunning, onClick = onTestMic)
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 11.dp, horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (micTestState.isRunning) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), color = c.accent, strokeWidth = 2.dp)
                    } else {
                        CodeGramSvgIcon(R.drawable.ic_mic, null, size = 15.dp, tint = Color.White)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (micTestState.isRunning) "Testing..." else "Test Mic (3s)",
                        color = if (micTestState.isRunning) c.textPrimary else Color.White,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }

        if (connectionResult != null) {
            val resColor = if (connectionResult.success) emerald else c.danger
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = resColor.copy(alpha = if (c.isDark) 0.12f else 0.08f),
                border = BorderStroke(1.dp, resColor.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val codePart = connectionResult.httpCode?.let { "HTTP $it · " }.orEmpty()
                    Text(
                        text = "${connectionResult.engine.shortLabel}: ${if (connectionResult.success) "Connected" else "Failed"} ($codePart${connectionResult.latencyMs} ms)",
                        color = resColor,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (connectionResult.detail.isNotBlank()) {
                        Text(connectionResult.detail, color = c.textPrimary, fontSize = 12.sp)
                    }
                }
            }
        } else {
            Text(
                text = "Active engine: ${activeEngine.displayName}. Tap Test Connection to check service availability or cloud HTTP status.",
                color = c.textMuted,
                fontSize = 12.sp
            )
        }

        if (micTestState.isRunning) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(micTestState.phaseLabel.ifBlank { "Listening..." }, color = c.accent, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                LinearProgressIndicator(
                    progress = { micTestState.rms.coerceIn(0.05f, 1f) },
                    color = c.accent,
                    trackColor = c.chip,
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                )
                if (micTestState.transcript.isNotBlank()) {
                    Text(micTestState.transcript, color = c.textPrimary, fontSize = 13.sp)
                }
            }
        } else if (!micTestState.errorMessage.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = c.danger.copy(alpha = if (c.isDark) 0.12f else 0.08f),
                border = BorderStroke(1.dp, c.danger.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = micTestState.errorMessage,
                    color = c.danger,
                    fontSize = 12.5.sp,
                    modifier = Modifier.padding(12.dp)
                )
            }
        } else if (micTestState.transcript.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = c.chip,
                border = BorderStroke(1.dp, c.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "${micTestState.engineUsed} · ${micTestState.latencyMs} ms",
                        color = emerald,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(micTestState.transcript, color = c.textPrimary, fontSize = 13.5.sp)
                }
            }
        }
    }
}

@Composable
private fun VoiceCardSection(
    title: String,
    content: @Composable () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            color = c.textMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.7.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Surface(
            modifier = Modifier.fillMaxWidth().sapphireCardShimmer(cornerRadius = 14.dp),
            shape = RoundedCornerShape(14.dp),
            color = c.card,
            border = BorderStroke(1.dp, c.borderStrong.copy(alpha = 0.75f))
        ) {
            Column { content() }
        }
    }
}

@Composable
private fun VoiceDivider() {
    val c = CodeGramThemeTokens.colors
    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.7f)))
}

@Composable
private fun StatusPill(text: String, color: Color) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = if (c.isDark) 0.14f else 0.10f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun ActionChip(
    label: String,
    iconRes: Int,
    color: Color,
    onClick: () -> Unit
) {
    val c = CodeGramThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = color.copy(alpha = if (c.isDark) 0.13f else 0.09f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
        modifier = Modifier
            .pressScaleAnimation(pressedScale = 0.94f)
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            CodeGramSvgIcon(iconRes, label, size = 13.dp, tint = color)
            Text(label, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, softWrap = false)
        }
    }
}
