package com.codegram.android.runtime

import android.content.Context
import com.codegram.android.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Host bridge allowing Jarvis's `NON_BLOCKING` function calls to safely control CodeGram
 * without coupling the WebSocket runtime to UI or ViewModel internals.
 */
interface JarvisToolHost {
    suspend fun sendToAgy(prompt: String, mode: String): Map<String, Any?>
    suspend fun stopActiveTurn(): Map<String, Any?>
    suspend fun getAppStatus(): Map<String, Any?>
    suspend fun listSavedAccounts(): Map<String, Any?>
    suspend fun switchAccount(query: String): Map<String, Any?>
    suspend fun openScreen(screen: String): Map<String, Any?>
    suspend fun readTerminalTail(): Map<String, Any?> = mapOf("ok" to false, "error" to "Terminal unavailable")
    suspend fun getGitStatusAndDiff(path: String?): Map<String, Any?> = mapOf("ok" to false, "error" to "Git unavailable")
    suspend fun readActiveFile(): Map<String, Any?> = mapOf("ok" to false, "error" to "No active file")
    suspend fun runBuildCheck(): Map<String, Any?> = mapOf("ok" to false, "error" to "Build status unavailable")
    suspend fun triggerCi(reason: String): Map<String, Any?> = mapOf("ok" to false, "error" to "CI trigger unavailable")
    suspend fun steerActiveTurn(instruction: String, plan: JarvisProjectPlan?): Map<String, Any?> =
        mapOf("ok" to false, "error" to "No active turn to steer")
    suspend fun dispatchParallelSubagents(assignments: List<JarvisSubagentAssignment>, plan: JarvisProjectPlan?): Map<String, Any?> =
        mapOf("ok" to false, "error" to "Subagent dispatch unavailable")
    suspend fun narrateGitDiff(path: String?): Map<String, Any?> =
        mapOf("ok" to false, "error" to "Git diff narration unavailable")
    suspend fun readBuildOrCrashLog(): Map<String, Any?> =
        mapOf("ok" to false, "error" to "No build or crash log available")
    suspend fun reviewPrDiff(): Map<String, Any?> =
        mapOf("ok" to false, "error" to "PR diff unavailable")
    suspend fun mergePr(target: String): Map<String, Any?> =
        mapOf("ok" to false, "error" to "Merge unavailable")
    suspend fun browserControl(action: String, url: String?): Map<String, Any?> =
        mapOf("ok" to false, "error" to "Browser unavailable")
    suspend fun listMcpTools(): Map<String, Any?> =
        mapOf("ok" to false, "error" to "MCP plugin registry unavailable")
    suspend fun compareAccountsQuota(): Map<String, Any?> =
        mapOf("ok" to false, "error" to "Account quota data unavailable")
    suspend fun verifyAndInstallApk(apkPath: String?): Map<String, Any?> =
        mapOf("ok" to false, "error" to "APK installer unavailable")
    suspend fun deleteApkArtifact(apkPath: String): Map<String, Any?> =
        mapOf("ok" to false, "error" to "APK delete unavailable")
    suspend fun listInstalledApps(): Map<String, Any?> =
        mapOf("ok" to false, "error" to "App list unavailable")
    suspend fun getAppInfo(query: String): Map<String, Any?> =
        mapOf("ok" to false, "error" to "App info unavailable")
    suspend fun launchApp(query: String): Map<String, Any?> =
        mapOf("ok" to false, "error" to "App launch unavailable")
    suspend fun uninstallApp(query: String): Map<String, Any?> =
        mapOf("ok" to false, "error" to "Uninstall unavailable")
    suspend fun getSystemStats(): Map<String, Any?> =
        mapOf("ok" to false, "error" to "System stats unavailable")
    suspend fun deviceControl(action: String, args: Map<String, String>): Map<String, Any?> =
        mapOf("ok" to false, "error" to "Device control unavailable")
    fun getDeviceTotalRamMb(): Long = 4_096L
}

interface JarvisLifecycleCallbacks {
    fun onSessionActiveChanged(isActive: Boolean, isMuted: Boolean, statusText: String)
}

/**
 * Full-duplex Gemini Live API controller for Jarvis (`BidiGenerateContent`).
 * Fixes:
 * - Handles BOTH text AND binary (`ByteString`) WebSocket JSON frames from Google Live API.
 * - Uses current `realtimeInput.audio` schema (+ `audioStreamEnd` on mute).
 * - Gates audio TX strictly on `setupComplete`.
 * - Automatically retries once with `minimal` setup if a model rejects optional/preview fields
 *   before `setupComplete` (preserving 24 kHz native audio + dual captions).
 * - Routes loudspeaker cleanly via `JarvisAudioEngine` and logs redacted live diagnostics.
 * - ZERO Android `TextToSpeech`.
 */
class JarvisLiveController(
    context: Context,
    private val settings: SettingsStore,
    private val toolHost: JarvisToolHost,
    private val lifecycleCallbacks: JarvisLifecycleCallbacks? = null,
    private val database: com.codegram.android.data.CodeGramDatabase? = null,
    private val projectRepoKeyProvider: () -> String = { "local/default" },
    private val isBuildOrDebugActiveProvider: () -> Boolean = { false },
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
) {
    private val appContext = context.applicationContext
    private val audioEngine = JarvisAudioEngine(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val alertQueue = JarvisProactiveAlertQueue()
    val screenVisionEngine = ScreenVisionEngine()
    @Volatile
    var inAppPixelCopyFallback: (((String?) -> Unit) -> Unit)? = null

    private fun loadOwnerVoiceprint(): JarvisOwnerVoiceprint? =
        JarvisOwnerVoiceprint.fromJson(settings.jarvisOwnerVoiceprintJson)

    private fun pushAudioEngineConfig(config: JarvisBrainConfig = _state.value.brainConfig) {
        val profile = loadOwnerVoiceprint()
        audioEngine.updateNoiseAndOwnerConfig(
            mode = config.noiseShieldMode,
            sensitivity = config.noiseSensitivity,
            baselineFloor = config.noiseFloorRms,
            echoCooldownMs = config.echoCooldownMs.toLong(),
            turnPauseMs = config.turnPauseMs.toLong(),
            bargeInThreshold = config.bargeInThreshold,
            bargeInChunks = config.bargeInChunks,
            duplex = config.duplexMode,
            ownerLock = config.ownerVoiceLockEnabled,
            ownerThreshold = config.ownerVoiceThreshold,
            profile = profile
        )
        _state.update {
            it.copy(
                diagnostics = it.diagnostics.copy(
                    ownerVoiceEnrolled = profile != null,
                    noiseFloorRms = config.noiseFloorRms
                )
            )
        }
    }

    private fun loadBrainConfigFromSettings(): JarvisBrainConfig = JarvisBrainConfig(
        displayName = settings.jarvisDisplayName,
        userName = settings.jarvisUserName,
        userGender = settings.jarvisUserGender,
        jarvisGender = settings.jarvisGender,
        persona = settings.jarvisPersonaPreset,
        customDirective = settings.jarvisCustomDirective,
        responseStyle = settings.jarvisResponseStyle,
        hinglishRegister = settings.jarvisHinglishRegister,
        techMixLevel = settings.jarvisTechMixLevel,
        humanStyleEnabled = settings.jarvisHumanStyleEnabled,
        humanVibe = settings.jarvisHumanVibe,
        reactionLevel = settings.jarvisReactionLevel,
        duplexMode = settings.jarvisDuplexMode,
        bargeInChunks = settings.jarvisBargeInChunks,
        naturalTurnPauses = settings.jarvisNaturalTurnPauses,
        humanAcknowledgments = settings.jarvisHumanAcknowledgments,
        emotionMirroring = settings.jarvisEmotionMirroring,
        proactiveFollowUp = settings.jarvisProactiveFollowUp,
        turnPauseMs = settings.jarvisTurnPauseMs,
        noiseShieldMode = settings.jarvisNoiseShieldMode,
        noiseSensitivity = settings.jarvisNoiseSensitivity,
        noiseFloorRms = settings.jarvisNoiseFloorRms,
        echoCooldownMs = settings.jarvisEchoCooldownMs,
        bargeInThreshold = settings.jarvisBargeInThreshold,
        ownerVoiceLockEnabled = settings.jarvisOwnerVoiceLockEnabled,
        ownerVoiceThreshold = settings.jarvisOwnerVoiceThreshold,
        orbStyle = settings.jarvisOrbStyle,
        bubbleFaceStyle = settings.jarvisBubbleFaceStyle,
        visionAutoOffSec = settings.jarvisVisionAutoOffSec,
        clayThemeEnabled = settings.jarvisClayThemeEnabled,
        sphereSize = settings.jarvisSphereSize,
        glowIntensity = settings.jarvisGlowIntensity,
        bubbleRestitution = settings.jarvisBubbleRestitution,
        bubbleTrailCount = settings.jarvisBubbleTrailCount,
        bubbleIdleDimEnabled = settings.jarvisBubbleIdleDimEnabled,
        bubbleIdleDimDelaySec = settings.jarvisBubbleIdleDimDelaySec,
        miniPillCollapseSec = settings.jarvisMiniPillCollapseSec,
        captionSize = settings.jarvisCaptionSize,
        showTranscripts = settings.jarvisShowTranscripts,
        showTelemetryChips = settings.jarvisShowTelemetryChips,
        hapticsEnabled = settings.jarvisHapticsEnabled,
        animIntensity = settings.jarvisAnimIntensity,
        compactStageLayout = settings.jarvisCompactStageLayout,
        startupBriefingEnabled = settings.jarvisStartupBriefingEnabled,
        lowQuotaAutopilotEnabled = settings.jarvisLowQuotaAutopilotEnabled,
        lowQuotaThresholdPct = settings.jarvisLowQuotaThresholdPct,
        autoLearn = settings.jarvisAutoLearn,
        contextPreset = settings.jarvisContextPreset,
        injectMemories = settings.jarvisInjectMemories,
        injectCustomInstructions = settings.jarvisInjectCustomInstructions,
        injectAppContext = settings.jarvisInjectAppContext,
        saveSessionJournal = settings.jarvisSaveSessionJournal,
        preferSpeaker = settings.jarvisPreferSpeaker,
        autoBargeIn = settings.jarvisAutoBargeIn,
        proactiveAlerts = settings.jarvisProactiveAlerts,
        enabledTools = settings.jarvisEnabledTools
    )

    private val _state = MutableStateFlow(
        JarvisLiveUiState(
            activeModel = settings.jarvisLiveModel,
            activeVoice = settings.jarvisVoicePreset,
            thinkingLevel = settings.jarvisThinkingLevel,
            languageMode = settings.voiceLanguageMode,
            idleTimeout = settings.jarvisIdleTimeout,
            brainConfig = loadBrainConfigFromSettings(),
            memories = loadProjectScopedMemories(),
            sessionJournal = JarvisBrainEngine.deserializeJournal(settings.jarvisSessionJournalJson),
            directorPlan = JarvisDirectorEngine.deserializePlan(settings.jarvisDirectorPlanJson)
        )
    )
    val state: StateFlow<JarvisLiveUiState> = _state.asStateFlow()

    @Volatile
    private var lastDetectedLanguage: JarvisDetectedLanguage = JarvisDetectedLanguage.ENGLISH
    @Volatile
    private var ciAttemptsUsed: Int = 0
    @Volatile
    private var lastMasterPromptDismissedAtMs: Long = 0L
    @Volatile
    private var lastFastPathKey: String = ""
    @Volatile
    private var lastFastPathAtMs: Long = 0L
    @Volatile
    private var startupBriefingSentForGen: Long = -1L
    @Volatile
    private var lowQuotaOfferedThisSession: Boolean = false
    @Volatile
    private var turnsSinceLastSummary: Int = 0
    @Volatile
    private var reactionMood: JarvisFaceMood? = null
    @Volatile
    private var reactionExpiresAtMs: Long = 0L
    @Volatile
    private var lastVisionVoiceTriggerMs: Long = 0L
    @Volatile
    private var lastVisionVoiceAction: JarvisVisionVoiceTrigger.Action? = null

    fun triggerMoodReaction(mood: JarvisFaceMood, holdMs: Long = JarvisEmotionClassifier.REACTION_HOLD_MS) {
        val now = System.currentTimeMillis()
        reactionMood = mood
        reactionExpiresAtMs = now + holdMs
        _state.update { st ->
            st.copy(
                faceMood = JarvisEmotionClassifier.resolveMood(
                    connectionState = st.connectionState,
                    visionState = st.visionState,
                    isMuted = st.isMuted,
                    reactionMood = reactionMood,
                    reactionExpiresAtMs = reactionExpiresAtMs,
                    nowMs = now
                )
            )
        }
        if (sessionActive.get()) {
            val st = _state.value
            val status = if (st.visionState.isEyesOpen) "Watching · ${st.connectionState.label}" else st.connectionState.label
            lifecycleCallbacks?.onSessionActiveChanged(true, st.isMuted, status)
        }
    }

    fun logVisionDebug(message: String) {
        logEvent("Vision: $message")
    }

    fun sendVisionFrameBase64(base64Jpeg: String): Boolean {
        if (!sessionActive.get() || !setupCompleted.get() || base64Jpeg.isBlank()) return false
        val ws = activeSocket ?: return false
        val sent = runCatching { ws.send(JarvisLiveProtocol.buildRealtimeVideoMessage(base64Jpeg)) }.getOrDefault(false)
        if (sent) {
            touchActivity()
            _state.update { it.copy(visionFramesSent = it.visionFramesSent + 1L) }
        }
        return sent
    }

    fun onVisionStateChanged(
        state: JarvisVisionState,
        tempC: Float = _state.value.visionTempC,
        framesSent: Long = _state.value.visionFramesSent,
        framesSkipped: Long = _state.value.visionFramesSkipped,
        note: String = ""
    ) {
        val now = System.currentTimeMillis()
        if (state == JarvisVisionState.THERMAL_PAUSED) {
            reactionMood = JarvisFaceMood.THERMAL_PAUSED
            reactionExpiresAtMs = now + 5_000L
        }
        _state.update { st ->
            val resolvedMood = JarvisEmotionClassifier.resolveMood(
                connectionState = st.connectionState,
                visionState = state,
                isMuted = st.isMuted,
                reactionMood = reactionMood,
                reactionExpiresAtMs = reactionExpiresAtMs,
                nowMs = now
            )
            st.copy(
                visionState = state,
                faceMood = resolvedMood,
                visionTempC = if (tempC > 0f) tempC else st.visionTempC,
                visionFramesSent = framesSent,
                visionFramesSkipped = framesSkipped,
                statusDetail = if (note.isNotBlank()) note else st.statusDetail
            )
        }
        if (note.isNotBlank()) {
            logEvent("Vision: $note")
        }
        if (sessionActive.get()) {
            val st = _state.value
            val status = when {
                state.isEyesOpen -> "Watching screen · ${if (st.isMuted) "Muted" else st.connectionState.label}"
                state == JarvisVisionState.THERMAL_PAUSED -> "Cooling down (eyes paused)"
                st.isMuted -> "Muted"
                else -> st.connectionState.label
            }
            lifecycleCallbacks?.onSessionActiveChanged(true, st.isMuted, status)
        }
    }

    fun openVision(oneShot: Boolean = false) {
        if (!sessionActive.get()) {
            logEvent("Vision requested while session inactive")
            return
        }
        if (com.codegram.android.voice.JarvisVisionService.isRunning) {
            com.codegram.android.voice.JarvisVisionService.requestForceFrame(appContext)
            return
        }
        val fallback = inAppPixelCopyFallback
        if (oneShot && fallback != null) {
            screenVisionEngine.onPixelCopyStarted()
            onVisionStateChanged(JarvisVisionState.WATCHING, note = "Capturing current CodeGram screen")
            fallback.invoke { b64 ->
                if (b64 != null && sendVisionFrameBase64(b64)) {
                    screenVisionEngine.onFrameSent()
                    logVisionDebug("TX PixelCopy in-app frame (${b64.length * 3 / 4 / 1024}KB)")
                    screenVisionEngine.onStopped()
                    onVisionStateChanged(JarvisVisionState.OFF, note = "In-app screen sent")
                } else {
                    screenVisionEngine.onRequestConsent()
                    com.codegram.android.voice.JarvisVisionPermissionActivity.launchViaPendingIntent(appContext, oneShot = true)
                }
            }
            return
        }
        screenVisionEngine.onRequestConsent()
        com.codegram.android.voice.JarvisVisionPermissionActivity.launchViaPendingIntent(appContext, oneShot = oneShot)
    }

    fun closeVision() {
        com.codegram.android.voice.JarvisVisionService.stop(appContext)
        screenVisionEngine.onStopped()
        onVisionStateChanged(JarvisVisionState.OFF, note = "Eyes closed")
    }

    fun toggleVision() {
        if (_state.value.visionState.isEyesOpen || com.codegram.android.voice.JarvisVisionService.isRunning) {
            closeVision()
        } else {
            openVision(oneShot = false)
        }
    }

    init {
        migrateLegacyJarvisMemoriesIntoSqliteOnce()
        hydrateVoiceSessions()
    }

    private fun hydrateVoiceSessions() {
        val loaded = JarvisMultiSessionEngine.deserializeSessions(settings.jarvisVoiceSessionsJson)
        val savedId = settings.jarvisActiveSessionId
        val active = loaded.firstOrNull { it.id == savedId }
            ?: loaded.firstOrNull()
            ?: JarvisMultiSessionEngine.createEmptySession(
                modelId = _state.value.activeModel.modelId,
                voiceName = _state.value.activeVoice.voiceName,
                personaId = _state.value.brainConfig.persona.id
            )
        val normalized = if (loaded.any { it.id == active.id }) loaded else listOf(active) + loaded
        settings.jarvisActiveSessionId = active.id
        settings.jarvisVoiceSessionsJson = JarvisMultiSessionEngine.serializeSessions(normalized)
        _state.update {
            it.copy(
                voiceSessions = normalized,
                activeVoiceSessionId = active.id,
                activeVoiceSessionTitle = active.title,
                activeRollingSummary = active.rollingSummary,
                transcripts = active.transcripts,
                toolEvents = active.toolEvents,
                diagnostics = it.diagnostics.copy(
                    contextPresetLabel = it.brainConfig.contextPreset.label
                )
            )
        }
    }

    private fun persistActiveVoiceSession(forceSummary: Boolean = false) {
        val st = _state.value
        val activeId = st.activeVoiceSessionId.ifBlank { return }
        val existing = st.voiceSessions.firstOrNull { it.id == activeId }
        val shouldSummarize = forceSummary || turnsSinceLastSummary >= JarvisMultiSessionEngine.SUMMARY_EVERY_N_TURNS
        val nextSummary = if (shouldSummarize) {
            turnsSinceLastSummary = 0
            JarvisMultiSessionEngine.buildRollingSummary(st.transcripts, st.toolEvents, st.activeRollingSummary)
        } else {
            st.activeRollingSummary
        }
        val derivedTitle = if (existing == null || existing.title == "New Chat") {
            JarvisMultiSessionEngine.deriveSmartTitle(st.transcripts, fallback = "New Chat")
        } else {
            existing.title
        }
        val record = JarvisVoiceSessionRecord(
            id = activeId,
            title = derivedTitle,
            createdAtMs = existing?.createdAtMs ?: System.currentTimeMillis(),
            updatedAtMs = System.currentTimeMillis(),
            modelId = st.activeModel.modelId,
            voiceName = st.activeVoice.voiceName,
            personaId = st.brainConfig.persona.id,
            rollingSummary = nextSummary,
            transcripts = st.transcripts,
            toolEvents = st.toolEvents
        )
        val updatedList = JarvisMultiSessionEngine.upsertSession(st.voiceSessions, record)
        settings.jarvisVoiceSessionsJson = JarvisMultiSessionEngine.serializeSessions(updatedList)
        _state.update {
            it.copy(
                voiceSessions = updatedList,
                activeVoiceSessionTitle = derivedTitle,
                activeRollingSummary = nextSummary
            )
        }
    }

    fun createNewVoiceSession() {
        persistActiveVoiceSession(forceSummary = true)
        val st = _state.value
        val fresh = JarvisMultiSessionEngine.createEmptySession(
            modelId = st.activeModel.modelId,
            voiceName = st.activeVoice.voiceName,
            personaId = st.brainConfig.persona.id
        )
        val nextList = JarvisMultiSessionEngine.upsertSession(st.voiceSessions, fresh)
        settings.jarvisActiveSessionId = fresh.id
        settings.jarvisVoiceSessionsJson = JarvisMultiSessionEngine.serializeSessions(nextList)
        activeUserTurnId = null
        activeJarvisTurnId = null
        turnsSinceLastSummary = 0
        resumptionHandle = null
        _state.update {
            it.copy(
                voiceSessions = nextList,
                activeVoiceSessionId = fresh.id,
                activeVoiceSessionTitle = fresh.title,
                activeRollingSummary = "",
                transcripts = emptyList(),
                toolEvents = emptyList(),
                diagnostics = it.diagnostics.copy(estimatedContextChars = 0)
            )
        }
        logEvent("Started new voice session: ${fresh.id}")
        if (sessionActive.get()) reconnectFresh()
    }

    fun switchVoiceSession(sessionId: String) {
        if (sessionId == _state.value.activeVoiceSessionId) return
        persistActiveVoiceSession(forceSummary = true)
        val target = _state.value.voiceSessions.firstOrNull { it.id == sessionId } ?: return
        settings.jarvisActiveSessionId = target.id
        activeUserTurnId = null
        activeJarvisTurnId = null
        turnsSinceLastSummary = 0
        resumptionHandle = null
        _state.update {
            it.copy(
                activeVoiceSessionId = target.id,
                activeVoiceSessionTitle = target.title,
                activeRollingSummary = target.rollingSummary,
                transcripts = target.transcripts,
                toolEvents = target.toolEvents
            )
        }
        logEvent("Switched to voice session: ${target.title}")
        if (sessionActive.get()) reconnectFresh()
    }

    fun renameVoiceSession(sessionId: String, newTitle: String) {
        val next = JarvisMultiSessionEngine.renameSession(_state.value.voiceSessions, sessionId, newTitle)
        settings.jarvisVoiceSessionsJson = JarvisMultiSessionEngine.serializeSessions(next)
        _state.update { st ->
            st.copy(
                voiceSessions = next,
                activeVoiceSessionTitle = if (st.activeVoiceSessionId == sessionId) {
                    next.firstOrNull { it.id == sessionId }?.title ?: st.activeVoiceSessionTitle
                } else st.activeVoiceSessionTitle
            )
        }
    }

    fun deleteVoiceSession(sessionId: String) {
        val deletingActive = sessionId == _state.value.activeVoiceSessionId
        val remaining = JarvisMultiSessionEngine.deleteSession(_state.value.voiceSessions, sessionId)
        val nextActive = if (deletingActive) {
            remaining.firstOrNull() ?: JarvisMultiSessionEngine.createEmptySession(
                modelId = _state.value.activeModel.modelId,
                voiceName = _state.value.activeVoice.voiceName,
                personaId = _state.value.brainConfig.persona.id
            )
        } else {
            remaining.firstOrNull { it.id == _state.value.activeVoiceSessionId }
        }
        val normalized = if (nextActive != null && remaining.none { it.id == nextActive.id }) {
            listOf(nextActive) + remaining
        } else {
            remaining
        }
        settings.jarvisVoiceSessionsJson = JarvisMultiSessionEngine.serializeSessions(normalized)
        if (deletingActive && nextActive != null) {
            settings.jarvisActiveSessionId = nextActive.id
            activeUserTurnId = null
            activeJarvisTurnId = null
            turnsSinceLastSummary = 0
            resumptionHandle = null
            _state.update {
                it.copy(
                    voiceSessions = normalized,
                    activeVoiceSessionId = nextActive.id,
                    activeVoiceSessionTitle = nextActive.title,
                    activeRollingSummary = nextActive.rollingSummary,
                    transcripts = nextActive.transcripts,
                    toolEvents = nextActive.toolEvents
                )
            }
            if (sessionActive.get()) reconnectFresh()
        } else {
            _state.update { it.copy(voiceSessions = normalized) }
        }
    }

    private fun currentRepoKey(): String = projectRepoKeyProvider().trim().ifBlank { "local/default" }

    private fun loadProjectScopedMemories(): List<JarvisMemoryItem> {
        val db = database ?: return JarvisBrainEngine.deserializeMemories(settings.jarvisLongTermMemoryJson)
        val rows = db.listMemoriesForProject(currentRepoKey(), includeGlobal = true, includeArchived = false)
        return rows.map { JarvisProjectMemoryIsolation.fromBrainMemory(it) }
    }

    private fun migrateLegacyJarvisMemoriesIntoSqliteOnce() {
        val db = database ?: return
        val raw = settings.jarvisLongTermMemoryJson
        if (raw.isBlank()) return
        runCatching {
            val legacy = JarvisBrainEngine.deserializeMemories(raw)
            val repoKey = currentRepoKey()
            legacy.forEach { item ->
                db.upsertMemory(JarvisProjectMemoryIsolation.toBrainMemory(item, repoKey))
            }
            settings.jarvisLongTermMemoryJson = ""
        }
    }

    private val sessionActive = AtomicBoolean(false)
    private val setupCompleted = AtomicBoolean(false)
    private val generation = AtomicLong(0L)
    private val txChunks = AtomicLong(0L)
    private val rxText = AtomicLong(0L)
    private val rxBinary = AtomicLong(0L)
    private val rxAudio = AtomicLong(0L)

    @Volatile
    private var activeSocket: WebSocket? = null
    @Volatile
    private var activeApiKey: String = ""
    @Volatile
    private var resumptionHandle: String? = null
    @Volatile
    private var startedAtMs: Long = 0L
    @Volatile
    private var lastActivityAtMs: Long = 0L
    @Volatile
    private var reconnectAttempts: Int = 0
    @Volatile
    private var activeSetupTier: JarvisSetupTier = JarvisSetupTier.FULL
    @Volatile
    private var isResumingPending: Boolean = false
    @Volatile
    private var activeUserTurnId: String? = null
    @Volatile
    private var activeJarvisTurnId: String? = null
    @Volatile
    private var activeAudioTurnId: Long = 0L
    @Volatile
    private var pendingDrainTurnId: Long = 0L
    @Volatile
    private var audioStartedForGen: Long = -1L

    private var timerJob: Job? = null
    private var reconnectJob: Job? = null

    fun syncPreferences() {
        migrateLegacyJarvisMemoriesIntoSqliteOnce()
        val repoKey = currentRepoKey()
        val accEnabled = com.codegram.android.voice.JarvisAccessibilityService.isEnabled(appContext)
        _state.update {
            it.copy(
                activeModel = settings.jarvisLiveModel,
                activeVoice = settings.jarvisVoicePreset,
                thinkingLevel = settings.jarvisThinkingLevel,
                languageMode = settings.voiceLanguageMode,
                idleTimeout = settings.jarvisIdleTimeout,
                brainConfig = loadBrainConfigFromSettings(),
                memories = loadProjectScopedMemories(),
                sessionJournal = JarvisBrainEngine.deserializeJournal(settings.jarvisSessionJournalJson),
                directorPlan = JarvisDirectorEngine.deserializePlan(settings.jarvisDirectorPlanJson),
                diagnostics = it.diagnostics.copy(
                    activeProjectRepoKey = repoKey,
                    isAccessibilityEnabled = accEnabled
                )
            )
        }
    }

    fun openAccessibilitySettings() {
        com.codegram.android.voice.JarvisAccessibilityService.openAccessibilitySettings(appContext)
    }

    fun selectJarvisGender(gender: JarvisGender) {
        settings.jarvisGender = gender
        val currentVoiceGender = JarvisVoiceCatalog.genderOf(_state.value.activeVoice)
        val expectedVoiceGender = if (gender == JarvisGender.FEMALE) JarvisVoiceGender.FEMALE else JarvisVoiceGender.MALE
        val nextVoice = if (currentVoiceGender != expectedVoiceGender) gender.defaultVoice else _state.value.activeVoice
        if (nextVoice != _state.value.activeVoice) {
            settings.jarvisVoicePreset = nextVoice
        }
        val nextConfig = loadBrainConfigFromSettings()
        _state.update { it.copy(brainConfig = nextConfig, activeVoice = nextVoice) }
        logEvent("Jarvis gender -> ${gender.label} (voice=${nextVoice.voiceName})")
        if (sessionActive.get()) {
            resumptionHandle = null
            reconnectFresh()
        }
    }

    fun loadToolContracts(): JarvisToolContractCatalog =
        JarvisToolContractRegistry.getCachedOrLoad {
            appContext.assets.open(JarvisToolContractRegistry.ASSET_PATH).bufferedReader().use { it.readText() }
        }

    fun getOwnerVoiceConsistencyPct(): Int? =
        loadOwnerVoiceprint()?.let { (it.consistencyScore * 100f).toInt().coerceIn(0, 100) }

    fun clearTranscriptsOnly() {
        activeUserTurnId = null
        activeJarvisTurnId = null
        turnsSinceLastSummary = 0
        _state.update { it.copy(transcripts = emptyList(), toolEvents = emptyList(), activeRollingSummary = "") }
        persistActiveVoiceSession(forceSummary = true)
        logEvent("Transcript cleared")
    }

    // --- Long-Term Memory CRUD (consolidated into SQLite `brain_memories`, strictly per-repo!) ---

    fun addMemory(
        content: String,
        category: JarvisMemoryCategory,
        importance: Int = 3,
        pinned: Boolean = false,
        source: String = "user"
    ): JarvisMemoryItem? {
        val current = loadProjectScopedMemories()
        val (updated, saved) = JarvisBrainEngine.addOrMergeMemory(
            existing = current,
            rawContent = content,
            category = category,
            importance = importance,
            pinned = pinned,
            source = source
        )
        if (saved == null) {
            logEvent("Memory rejected (empty or sensitive secret)")
            return null
        }
        val db = database
        if (db != null) {
            db.upsertMemory(JarvisProjectMemoryIsolation.toBrainMemory(saved, currentRepoKey()))
            _state.update { it.copy(memories = loadProjectScopedMemories()) }
        } else {
            persistMemories(updated)
        }
        logEvent("Memory saved (${saved.category.label}, repo=${currentRepoKey()})")
        return saved
    }

    fun updateMemory(
        id: String,
        content: String,
        category: JarvisMemoryCategory,
        importance: Int,
        pinned: Boolean
    ): Boolean {
        val updated = JarvisBrainEngine.updateMemory(
            existing = _state.value.memories,
            id = id,
            newContent = content,
            newCategory = category,
            newImportance = importance,
            newPinned = pinned
        ) ?: return false
        val db = database
        if (db != null) {
            val target = updated.firstOrNull { it.id == id } ?: return false
            db.upsertMemory(JarvisProjectMemoryIsolation.toBrainMemory(target, currentRepoKey()))
            _state.update { it.copy(memories = loadProjectScopedMemories()) }
        } else {
            persistMemories(updated)
        }
        logEvent("Memory updated")
        return true
    }

    fun toggleMemoryPin(id: String) {
        val toggled = JarvisBrainEngine.togglePin(_state.value.memories, id)
        val db = database
        if (db != null) {
            toggled.firstOrNull { it.id == id }?.let { item ->
                db.upsertMemory(JarvisProjectMemoryIsolation.toBrainMemory(item, currentRepoKey()))
            }
            _state.update { it.copy(memories = loadProjectScopedMemories()) }
        } else {
            persistMemories(toggled)
        }
    }

    fun deleteMemory(id: String) {
        val db = database
        if (db != null) {
            db.deleteMemory(id)
            _state.update { it.copy(memories = loadProjectScopedMemories()) }
        } else {
            persistMemories(JarvisBrainEngine.deleteById(_state.value.memories, id))
        }
        logEvent("Memory deleted")
    }

    fun clearAllMemories() {
        val db = database
        if (db != null) {
            loadProjectScopedMemories().forEach { db.deleteMemory(it.id) }
            _state.update { it.copy(memories = emptyList()) }
        } else {
            persistMemories(emptyList())
        }
        logEvent("Scoped memories cleared for ${currentRepoKey()}")
    }

    fun exportMemoriesJson(): String = JarvisBrainEngine.serializeMemories(_state.value.memories)

    fun clearSessionJournal() {
        settings.jarvisSessionJournalJson = ""
        _state.update { it.copy(sessionJournal = emptyList()) }
        logEvent("Session journal cleared")
    }

    private fun persistMemories(items: List<JarvisMemoryItem>) {
        settings.jarvisLongTermMemoryJson = JarvisBrainEngine.serializeMemories(items)
        _state.update { it.copy(memories = items) }
    }

    // --- AI Smart Brain & Tools Config ---

    fun selectPersona(preset: JarvisPersonaPreset) {
        settings.jarvisPersonaPreset = preset
        _state.update { it.copy(brainConfig = it.brainConfig.copy(persona = preset)) }
    }

    fun updateCustomDirective(text: String) {
        val clean = text.trim().take(600)
        settings.jarvisCustomDirective = clean
        _state.update { it.copy(brainConfig = it.brainConfig.copy(customDirective = clean)) }
    }

    fun selectResponseStyle(style: JarvisResponseStyle) {
        settings.jarvisResponseStyle = style
        _state.update { it.copy(brainConfig = it.brainConfig.copy(responseStyle = style)) }
    }

    fun updateBrainToggle(
        autoLearn: Boolean? = null,
        injectMemories: Boolean? = null,
        injectCustomInstructions: Boolean? = null,
        injectAppContext: Boolean? = null,
        saveSessionJournal: Boolean? = null,
        preferSpeaker: Boolean? = null,
        autoBargeIn: Boolean? = null,
        proactiveAlerts: Boolean? = null
    ) {
        autoLearn?.let { settings.jarvisAutoLearn = it }
        injectMemories?.let { settings.jarvisInjectMemories = it }
        injectCustomInstructions?.let { settings.jarvisInjectCustomInstructions = it }
        injectAppContext?.let { settings.jarvisInjectAppContext = it }
        saveSessionJournal?.let { settings.jarvisSaveSessionJournal = it }
        preferSpeaker?.let { settings.jarvisPreferSpeaker = it }
        autoBargeIn?.let { settings.jarvisAutoBargeIn = it }
        proactiveAlerts?.let { settings.jarvisProactiveAlerts = it }
        _state.update { it.copy(brainConfig = loadBrainConfigFromSettings()) }
        pushAudioEngineConfig()
    }

    fun updateFullConfig(apply: () -> Unit) {
        apply()
        val next = loadBrainConfigFromSettings()
        _state.update { it.copy(brainConfig = next) }
        pushAudioEngineConfig(next)
    }

    suspend fun captureOwnerEnrollSample(onProgress: (Float) -> Unit = {}): FloatArray? {
        if (sessionActive.get()) return null
        val (vec, _) = audioEngine.captureVoiceSample(durationMs = 2_200L, onProgress = onProgress)
        return vec
    }

    fun saveEnrolledOwnerVoiceprint(samples: List<FloatArray>): Boolean {
        val avg = JarvisVoiceprintFeatureExtractor.averageVectors(samples) ?: return false
        val consistency = JarvisVoiceprintFeatureExtractor.computeConsistency(samples, avg)
        val profile = JarvisOwnerVoiceprint(
            features = avg,
            sampleCount = samples.size,
            enrolledAtMs = System.currentTimeMillis(),
            consistencyScore = consistency
        )
        settings.jarvisOwnerVoiceprintJson = profile.toJson()
        pushAudioEngineConfig()
        logEvent("Owner MFCC voiceprint enrolled (${samples.size} samples, consistency=${(consistency * 100).toInt()}%)")
        return true
    }

    suspend fun testOwnerVoiceSample(onProgress: (Float) -> Unit = {}): Pair<Float, Boolean>? {
        if (sessionActive.get()) return null
        val profile = loadOwnerVoiceprint() ?: return null
        val (vec, _) = audioEngine.captureVoiceSample(durationMs = 2_000L, onProgress = onProgress)
        if (vec == null) return 0f to false
        val score = JarvisVoiceprintFeatureExtractor.cosineSimilarity(vec.toList(), profile.features)
        val matched = score >= settings.jarvisOwnerVoiceThreshold
        _state.update {
            it.copy(diagnostics = it.diagnostics.copy(ownerMatchScore = score, ownerVoiceMatched = matched))
        }
        return score to matched
    }

    fun clearOwnerVoiceprint() {
        settings.jarvisOwnerVoiceprintJson = ""
        settings.jarvisOwnerVoiceLockEnabled = false
        val next = loadBrainConfigFromSettings()
        _state.update {
            it.copy(
                brainConfig = next,
                diagnostics = it.diagnostics.copy(ownerVoiceEnrolled = false, ownerMatchScore = 0f, ownerVoiceMatched = true)
            )
        }
        pushAudioEngineConfig(next)
        logEvent("Owner voiceprint cleared")
    }

    suspend fun calibrateRoomNoiseFloor(onProgress: (Float) -> Unit = {}): Float? {
        if (sessionActive.get()) return null
        val (_, rmsSamples) = audioEngine.captureVoiceSample(durationMs = 2_000L, onProgress = onProgress)
        if (rmsSamples.isEmpty()) return null
        val floor = JarvisVoiceActivityGate.calibrateNoiseFloor(rmsSamples)
        settings.jarvisNoiseFloorRms = floor
        val next = loadBrainConfigFromSettings()
        _state.update { it.copy(brainConfig = next) }
        pushAudioEngineConfig(next)
        logEvent("Noise floor calibrated: ${"%.3f".format(floor)}")
        return floor
    }

    fun isSessionActive(): Boolean = sessionActive.get()

    fun setSurfaceMode(mode: JarvisSurfaceMode) {
        _state.update { it.copy(surfaceMode = mode) }
    }

    fun toggleMiniPill() {
        _state.update { it.copy(surfaceMode = JarvisSurfaceTransitions.onOrbTapped(it.surfaceMode)) }
    }

    fun enqueueProactiveAlert(priority: JarvisAlertPriority, message: String) {
        if (!sessionActive.get() || !_state.value.brainConfig.proactiveAlerts) return
        alertQueue.enqueue(priority, message)
        _state.update { it.copy(pendingAlertsCount = alertQueue.pendingCount()) }
    }

    fun approvePendingOnScreen() {
        val current = _state.value.pendingConfirmation ?: return
        val now = System.currentTimeMillis()
        if (JarvisSafetyGate.isExpired(current, now)) {
            denyPendingConfirmation("Confirmation expired after 60 seconds. Please ask again.")
            return
        }
        val updated = current.copy(onScreenApproved = true, spokenConfirmed = true, needsReAskAfterReconnect = false)
        _state.update { it.copy(pendingConfirmation = updated) }
        executeApprovedPending(updated)
    }

    fun denyPendingConfirmation(reason: String = "User denied the action.") {
        val current = _state.value.pendingConfirmation ?: return
        _state.update {
            it.copy(
                pendingConfirmation = null,
                activeToolLabel = "",
                connectionState = if (it.outputRms > 0.02f) {
                    JarvisConnectionState.SPEAKING
                } else {
                    JarvisConnectionState.LISTENING
                },
                statusDetail = "Listening"
            )
        }
        logEvent("Action denied: ${current.actionType}")
        activeSocket?.let { ws ->
            sendToolResponse(
                ws = ws,
                id = current.toolCallId,
                name = current.toolName,
                fields = mapOf("ok" to false, "denied" to true, "message" to reason)
            )
        }
    }

    fun dismissDirectorPlan() {
        persistDirectorPlan(null)
        logEvent("Director plan dismissed")
    }

    fun openMasterPromptSheet(note: String = "") {
        _state.update { it.copy(masterPromptSheetRequestNote = note.trim()) }
        logEvent("Master prompt sheet opened")
    }

    fun dismissMasterPromptSheet() {
        lastMasterPromptDismissedAtMs = System.currentTimeMillis()
        _state.update { it.copy(masterPromptSheetRequestNote = null) }
    }

    fun dismissBuildRecap() {
        _state.update { it.copy(buildRunLedger = null) }
    }

    fun submitMasterPrompt(rawPrompt: String): Boolean {
        val exactPrompt = rawPrompt.trim()
        if (exactPrompt.length < 5) return false
        val now = System.currentTimeMillis()
        val meta = JarvisMasterPromptIntake.inspect(exactPrompt)
        ciAttemptsUsed = 0
        val ledger = JarvisBuildRunLedger(
            runId = "run_${UUID.randomUUID().toString().take(8)}",
            title = meta.redactedPreview.take(60),
            startedAtMs = now,
            isActive = true
        )
        val brief = JarvisDiscoveryBrief(
            projectName = meta.redactedPreview.take(40).ifBlank { "Master Prompt Build" },
            projectTypeRaw = meta.detectedPipeline.id,
            style = "As specified in master prompt",
            keyFeatures = "Verbatim master prompt (${meta.wordCount} words)"
        )
        val plan = JarvisDirectorEngine.createPlan(brief, nowMs = now).copy(
            phase = JarvisDirectorPhase.EXECUTING,
            spokenApproved = true,
            onScreenApproved = true,
            approvedAtMs = now,
            activeTaskId = ledger.runId,
            statusMessage = "Master prompt sent verbatim to agy (${meta.wordCount} words)",
            updatedAtMs = now
        )
        persistDirectorPlan(plan)
        _state.update {
            it.copy(
                buildRunLedger = ledger,
                masterPromptSheetRequestNote = null
            )
        }
        logEvent("Master prompt dispatched verbatim (${meta.wordCount} words, ${meta.detectedPipeline.label})")

        scope.launch {
            val res = runCatching { toolHost.sendToAgy(exactPrompt, "task") }
                .getOrElse { err ->
                    mapOf("ok" to false, "error" to JarvisLiveProtocol.redactApiKey(err.message ?: "Dispatch failed", activeApiKey))
                }
            if (res["ok"] == false) {
                val errMsg = res["error"]?.toString().orEmpty().ifBlank { "Dispatch failed" }
                _state.update { cur ->
                    val updatedLedger = cur.buildRunLedger?.takeIf { it.isActive }
                        ?.withStep(errMsg, isError = true)
                    cur.copy(buildRunLedger = updatedLedger ?: cur.buildRunLedger)
                }
                enqueueProactiveAlert(JarvisAlertPriority.CI, "Failed to start master prompt: ${errMsg.take(60)}")
                return@launch
            }
            val ws = activeSocket
            if (sessionActive.get() && setupCompleted.get() && ws != null) {
                val notice = "The user submitted a ${meta.wordCount}-word master prompt (${meta.detectedPipeline.label}) directly to agy. " +
                    "Preview: ${meta.redactedPreview}. Monitor live updates and when finished give a factual start-to-end recap."
                runCatching { ws.send(JarvisLiveProtocol.buildTextTurnMessage(notice)) }
            }
            enqueueProactiveAlert(
                JarvisAlertPriority.BUILD,
                "Master prompt sent to agy. Monitoring ${meta.detectedPipeline.label} build live."
            )
        }
        return true
    }

    fun recordBuildStep(label: String, isError: Boolean) {
        _state.update { cur ->
            val ledger = cur.buildRunLedger?.takeIf { it.isActive } ?: return@update cur
            cur.copy(buildRunLedger = ledger.withStep(label, isError))
        }
    }

    fun recordCiOutcome(
        green: Boolean,
        summary: String,
        logTail: String = "",
        wasStopped: Boolean = false,
        allowAutoHealDispatch: Boolean = true
    ) {
        val safeSummary = JarvisToolOutputSanitizer.redactSecrets(summary).take(160)
        _state.update { cur ->
            val ledger = cur.buildRunLedger?.takeIf { it.isActive } ?: return@update cur
            cur.copy(buildRunLedger = ledger.withCiStatus(safeSummary, isFailure = !green && !wasStopped))
        }
        if (wasStopped) return
        if (green) {
            ciAttemptsUsed = 0
            return
        }
        val rootCause = JarvisCiHealingTracker.extractRootCauseLine(logTail.ifBlank { summary })
        val hasApprovedPlan = _state.value.directorPlan?.let {
            it.isApproved && it.phase == JarvisDirectorPhase.EXECUTING
        } == true
        when (JarvisCiHealingTracker.decideNextAction(hasApprovedPlan, ciAttemptsUsed)) {
            JarvisCiRetryDecision.AUTO_FIX_AND_RERUN -> {
                if (allowAutoHealDispatch) {
                    ciAttemptsUsed++
                    val attempt = ciAttemptsUsed
                    logEvent("Self-healing CI auto-fix attempt $attempt/${JarvisCiHealingTracker.MAX_ATTEMPTS}")
                    enqueueProactiveAlert(
                        JarvisAlertPriority.CI,
                        "CI failed: ${rootCause.take(55)}. Fixing attempt $attempt of ${JarvisCiHealingTracker.MAX_ATTEMPTS}."
                    )
                    val fixPrompt = JarvisCiHealingTracker.buildCiFixPrompt(rootCause, attempt)
                    scope.launch {
                        runCatching { toolHost.sendToAgy(fixPrompt, "task") }
                    }
                }
            }
            JarvisCiRetryDecision.STOP_AND_REPORT_MAX_RETRIES -> {
                logEvent("Self-healing CI reached max ${JarvisCiHealingTracker.MAX_ATTEMPTS} attempts; stopping.")
                enqueueProactiveAlert(
                    JarvisAlertPriority.CI,
                    "CI still failing after ${JarvisCiHealingTracker.MAX_ATTEMPTS} attempts. Stopping: ${rootCause.take(55)}"
                )
            }
            JarvisCiRetryDecision.ASK_USER_FIRST -> {
                enqueueProactiveAlert(
                    JarvisAlertPriority.CI,
                    "CI failed: ${rootCause.take(55)}. Should I fix it?"
                )
            }
        }
    }

    fun finalizeBuildRunLedger(
        isError: Boolean,
        wasStopped: Boolean,
        outcomeSummary: String,
        apkSummary: String = ""
    ) {
        var finalized: JarvisBuildRunLedger? = null
        var updatedPlanToPersist: JarvisProjectPlan? = null
        _state.update { cur ->
            val ledger = cur.buildRunLedger?.takeIf { it.isActive } ?: return@update cur
            val withApk = if (apkSummary.isNotBlank()) ledger.copy(apkSummary = apkSummary.take(120)) else ledger
            finalized = withApk.finalizeRecap(isError, wasStopped, outcomeSummary)
            val nextPlanPhase = when {
                wasStopped -> JarvisDirectorPhase.PAUSED
                isError -> JarvisDirectorPhase.FAILED
                else -> JarvisDirectorPhase.COMPLETED
            }
            val nextPlan = cur.directorPlan?.copy(
                phase = nextPlanPhase,
                statusMessage = finalized!!.title + " — " + nextPlanPhase.label,
                updatedAtMs = System.currentTimeMillis()
            )
            updatedPlanToPersist = nextPlan
            cur.copy(
                buildRunLedger = finalized,
                directorPlan = nextPlan ?: cur.directorPlan
            )
        }
        updatedPlanToPersist?.let {
            settings.jarvisDirectorPlanJson = JarvisDirectorEngine.serializePlan(it)
        }
        val done = finalized ?: return
        val statusWord = when {
            wasStopped -> "stopped"
            isError -> "failed"
            else -> "completed"
        }
        val issueText = if (done.errorsSeen.isEmpty()) "zero errors recorded" else "${done.errorsSeen.size} issue(s)"
        val fixText = if (done.fixesApplied.isEmpty()) "" else ", ${done.fixesApplied.size} fix(es)"
        enqueueProactiveAlert(
            JarvisAlertPriority.CI,
            "Run $statusWord: ${done.completedSteps.size} steps, $issueText$fixText. Full recap is ready on screen."
        )
    }

    private fun persistDirectorPlan(plan: JarvisProjectPlan?) {
        settings.jarvisDirectorPlanJson = JarvisDirectorEngine.serializePlan(plan)
        _state.update { it.copy(directorPlan = plan) }
    }

    private suspend fun executeApprovedPendingSuspend(consumed: JarvisPendingConfirmation, now: Long): Map<String, Any?> =
        runCatching {
            kotlinx.coroutines.withTimeoutOrNull(12_000L) {
                when (consumed.toolName) {
                    JarvisLiveProtocol.TOOL_TRIGGER_CI ->
                        toolHost.triggerCi(consumed.args["reason"].orEmpty())
                    JarvisLiveProtocol.TOOL_MERGE_PR ->
                        toolHost.mergePr(consumed.args["target"].orEmpty())
                    JarvisLiveProtocol.TOOL_VERIFY_AND_INSTALL_APK ->
                        toolHost.verifyAndInstallApk(consumed.args["apk_path"]?.takeIf { it.isNotBlank() })
                    JarvisLiveProtocol.TOOL_DELETE_APK_ARTIFACT ->
                        toolHost.deleteApkArtifact(consumed.args["apk_path"].orEmpty())
                    JarvisLiveProtocol.TOOL_UNINSTALL_APP ->
                        toolHost.uninstallApp(consumed.args["app_query"].orEmpty())
                    JarvisLiveProtocol.TOOL_SWITCH_ACCOUNT ->
                        toolHost.switchAccount(consumed.args["account_query"].orEmpty())
                    JarvisLiveProtocol.TOOL_EXECUTE_APPROVED_PLAN -> {
                        val activePlan = _state.value.directorPlan
                        if (activePlan == null || activePlan.planId != consumed.args["plan_id"].orEmpty()) {
                            mapOf("ok" to false, "error" to "Plan ID mismatch or no active plan.")
                        } else {
                            val approvedPlan = activePlan.copy(
                                phase = JarvisDirectorPhase.EXECUTING,
                                spokenApproved = true,
                                onScreenApproved = true,
                                approvedAtMs = now,
                                activeTaskId = "task_${UUID.randomUUID().toString().take(8)}",
                                statusMessage = "Running ${activePlan.pipeline.label} via agy",
                                updatedAtMs = now
                            )
                            persistDirectorPlan(approvedPlan)
                            val prompt = JarvisDirectorEngine.buildAgyExecutionPrompt(approvedPlan)
                            val dispatchRes = toolHost.sendToAgy(prompt, "task")
                            enqueueProactiveAlert(
                                JarvisAlertPriority.BUILD,
                                "Started ${approvedPlan.brief.projectName} (${approvedPlan.pipeline.label})."
                            )
                            dispatchRes + mapOf("plan_id" to approvedPlan.planId, "task_id" to approvedPlan.activeTaskId)
                        }
                    }
                    JarvisLiveProtocol.TOOL_SEND_TO_AGY -> {
                        val prompt = consumed.args["prompt"].orEmpty().trim()
                        val mode = JarvisToolPolicy.parseSessionMode(consumed.args["mode"])
                        JarvisDirectToolRouter.executeSystemStatsOrDelegate(
                            toolName = consumed.toolName,
                            args = consumed.args,
                            nativeStatsProvider = { toolHost.getSystemStats() },
                            delegateToAgy = { p -> toolHost.sendToAgy(p, mode) }
                        )
                    }
                    else -> mapOf("ok" to false, "error" to "Unsupported gated action")
                }
            } ?: mapOf("ok" to false, "error" to "Action timed out after 12s.")
        }.getOrElse { err ->
            mapOf("ok" to false, "error" to JarvisLiveProtocol.redactApiKey(err.message ?: "Execution failed", activeApiKey))
        }

    private fun executeApprovedPending(pending: JarvisPendingConfirmation) {
        val now = System.currentTimeMillis()
        if (!JarvisSafetyGate.canExecuteVoiceOnly(pending, pending.actionType, pending.target, now)) {
            denyPendingConfirmation("Confirmation invalid, expired, or already used.")
            return
        }
        // Single-use consumption before async execution so duplicate signals can never re-run.
        val consumed = pending.copy(consumed = true)
        _state.update {
            it.copy(
                pendingConfirmation = null,
                connectionState = JarvisConnectionState.TOOL_RUNNING,
                activeToolLabel = consumed.toolName.replace('_', ' '),
                statusDetail = "Running ${consumed.toolName}..."
            )
        }
        logEvent("Confirmation consumed -> executing ${consumed.toolName} (${consumed.target})")
        scope.launch {
            val res = executeApprovedPendingSuspend(consumed, now)
            logEvent("Approved action done: ${consumed.toolName} ok=${res["ok"]}")
            resetIdleListeningState()
        }
    }

    private fun resetIdleListeningState() {
        _state.update {
            it.copy(
                activeToolLabel = "",
                connectionState = if (it.outputRms > 0.02f) {
                    JarvisConnectionState.SPEAKING
                } else {
                    JarvisConnectionState.LISTENING
                },
                statusDetail = if (activeSetupTier == JarvisSetupTier.MINIMAL) {
                    "Voice-only (tools unsupported on model)"
                } else {
                    "Listening"
                }
            )
        }
    }

    private fun sendToolResponse(
        ws: WebSocket,
        id: String,
        name: String,
        fields: Map<String, Any?>,
        tag: String = ""
    ) {
        val msg = JarvisLiveProtocol.buildToolResponseMessage(id, name, fields, scheduling = null)
        val ok = runCatching { ws.send(msg) }.getOrDefault(false)
        val suffix = if (tag.isNotBlank()) " ($tag)" else ""
        val statusTag = "ok=${fields["ok"] ?: "n/a"}" + (fields["error"]?.toString()?.take(60)?.let { " err=$it" }.orEmpty())
        if (ok) {
            logEvent("TX toolResponse$suffix: $name [$statusTag]")
        } else {
            logEvent("TX toolResponse DROPPED$suffix: $name [$statusTag]")
        }
    }

    fun toggleToolEnabled(toolName: String, enabled: Boolean) {
        val next = _state.value.brainConfig.enabledTools.toMutableSet()
        if (enabled) next.add(toolName) else next.remove(toolName)
        settings.jarvisEnabledTools = next
        _state.update { it.copy(brainConfig = it.brainConfig.copy(enabledTools = next)) }
    }

    fun selectModel(model: JarvisLiveModel) {
        settings.jarvisLiveModel = model
        _state.update { it.copy(activeModel = model) }
        logEvent("Model selected: ${model.modelId}")
        if (sessionActive.get()) {
            resumptionHandle = null
            activeSetupTier = JarvisSetupTier.FULL
            reconnectFresh()
        }
    }

    fun selectVoice(voice: JarvisVoicePreset) {
        settings.jarvisVoicePreset = voice
        _state.update { it.copy(activeVoice = voice) }
        logEvent("Voice selected: ${voice.voiceName}")
        if (sessionActive.get()) {
            resumptionHandle = null
            reconnectFresh()
        }
    }

    fun selectThinkingLevel(level: JarvisThinkingLevel) {
        settings.jarvisThinkingLevel = level
        _state.update { it.copy(thinkingLevel = level) }
        if (sessionActive.get() && _state.value.activeModel.supportsThinkingLevel) {
            resumptionHandle = null
            reconnectFresh()
        }
    }

    fun selectLanguageMode(mode: VoiceLanguageMode) {
        settings.voiceLanguageMode = mode
        _state.update { it.copy(languageMode = mode) }
        if (sessionActive.get()) {
            resumptionHandle = null
            reconnectFresh()
        }
    }

    fun selectIdleTimeout(option: JarvisIdleTimeoutOption) {
        settings.jarvisIdleTimeout = option
        lastActivityAtMs = System.currentTimeMillis()
        _state.update {
            it.copy(
                idleTimeout = option,
                idleSecondsRemaining = option.timeoutSeconds.takeIf { s -> s > 0 && sessionActive.get() }
            )
        }
    }

    fun startSession() {
        syncPreferences()
        val key = settings.geminiApiKey.trim()
        if (key.isEmpty()) {
            _state.update {
                it.copy(
                    connectionState = JarvisConnectionState.KEY_MISSING,
                    errorMessage = "Save a Gemini API key in the Models & Key tab to start Jarvis Live.",
                    statusDetail = "Zero Android TTS fallback."
                )
            }
            return
        }

        stopSession(keepTranscripts = true)
        activeApiKey = key
        resumptionHandle = null
        reconnectAttempts = 0
        activeSetupTier = JarvisSetupTier.FULL
        isResumingPending = false
        lastMasterPromptDismissedAtMs = 0L
        lastFastPathKey = ""
        lastFastPathAtMs = 0L
        startupBriefingSentForGen = -1L
        lowQuotaOfferedThisSession = false
        setupCompleted.set(false)
        txChunks.set(0L)
        rxText.set(0L)
        rxBinary.set(0L)
        rxAudio.set(0L)
        sessionActive.set(true)
        startedAtMs = System.currentTimeMillis()
        lastActivityAtMs = startedAtMs

        val gen = generation.incrementAndGet()
        _state.update {
            it.copy(
                connectionState = JarvisConnectionState.CONNECTING,
                statusDetail = "Connecting to ${it.activeModel.modelId}...",
                errorMessage = "",
                isMuted = false,
                elapsedSeconds = 0,
                sessionResumedCount = 0,
                idleSecondsRemaining = it.idleTimeout.timeoutSeconds.takeIf { s -> s > 0 },
                diagnostics = JarvisDiagnosticsSnapshot(setupMode = JarvisSetupTier.FULL.label)
            )
        }
        logEvent("Starting WS for ${_state.value.activeModel.modelId} (${_state.value.activeVoice.voiceName})")
        lifecycleCallbacks?.onSessionActiveChanged(true, false, "Connecting...")
        startTimerLoop()
        openWebSocket(gen, handleToResume = null, tier = JarvisSetupTier.FULL)
    }

    fun stopSession(keepTranscripts: Boolean = true) {
        val wasActive = sessionActive.get()
        val prevTranscripts = _state.value.transcripts
        val prevDuration = _state.value.elapsedSeconds
        val prevStarted = startedAtMs
        val prevModel = _state.value.activeModel.modelId
        val prevVoice = _state.value.activeVoice.voiceName
        val shouldSaveJournal = wasActive && _state.value.brainConfig.saveSessionJournal && prevTranscripts.isNotEmpty()

        sessionActive.set(false)
        setupCompleted.set(false)
        generation.incrementAndGet()
        isResumingPending = false
        reconnectJob?.cancel()
        reconnectJob = null
        timerJob?.cancel()
        timerJob = null

        val socket = activeSocket
        activeSocket = null
        runCatching { socket?.close(1000, "user_stop") }

        audioEngine.stop()
        com.codegram.android.voice.JarvisVisionService.stop(appContext)
        screenVisionEngine.onDisconnected()
        audioStartedForGen = -1L
        activeAudioTurnId = 0L
        pendingDrainTurnId = 0L
        activeUserTurnId = null
        activeJarvisTurnId = null
        reactionMood = null
        reactionExpiresAtMs = 0L
        resumptionHandle = null

        val nextJournal = if (shouldSaveJournal) {
            val entry = JarvisSessionJournalEntry(
                id = "jj_${UUID.randomUUID().toString().take(8)}",
                startedAtMs = prevStarted.takeIf { it > 0L } ?: System.currentTimeMillis(),
                durationSeconds = prevDuration,
                modelId = prevModel,
                voiceName = prevVoice,
                turnCount = prevTranscripts.size,
                snippet = JarvisBrainEngine.buildSessionSnippet(prevTranscripts)
            )
            val updated = JarvisBrainEngine.appendJournalEntry(_state.value.sessionJournal, entry)
            settings.jarvisSessionJournalJson = JarvisBrainEngine.serializeJournal(updated)
            updated
        } else {
            _state.value.sessionJournal
        }

        _state.update {
            it.copy(
                connectionState = JarvisConnectionState.IDLE,
                surfaceMode = JarvisSurfaceMode.HIDDEN,
                visionState = JarvisVisionState.OFF,
                faceMood = JarvisFaceMood.SLEEP,
                pendingConfirmation = null,
                pendingAlertsCount = 0,
                micRms = 0f,
                outputRms = 0f,
                activeToolLabel = "",
                statusDetail = "",
                idleSecondsRemaining = null,
                sessionJournal = nextJournal,
                transcripts = if (keepTranscripts) it.transcripts else emptyList(),
                toolEvents = if (keepTranscripts) it.toolEvents else emptyList(),
                diagnostics = it.diagnostics.copy(
                    setupCompleted = false
                )
            )
        }
        persistActiveVoiceSession(forceSummary = true)
        alertQueue.clear()
        lifecycleCallbacks?.onSessionActiveChanged(false, false, "Off")
    }

    fun toggleMute() {
        val next = !_state.value.isMuted
        audioEngine.setMuted(next)
        if (next && setupCompleted.get()) {
            runCatching { activeSocket?.send(JarvisLiveProtocol.buildAudioStreamEndMessage()) }
            logEvent("Mic muted -> sent audioStreamEnd")
        } else if (!next) {
            logEvent("Mic unmuted")
        }
        _state.update { it.copy(isMuted = next, micRms = if (next) 0f else it.micRms) }
        if (sessionActive.get()) {
            lifecycleCallbacks?.onSessionActiveChanged(true, next, if (next) "Muted" else _state.value.connectionState.label)
        }
    }

    fun interruptSpeaking() {
        val turnToCancel = activeAudioTurnId.takeIf { it > 0L }
        activeAudioTurnId = 0L
        pendingDrainTurnId = 0L
        val latencyMs = audioEngine.interruptTurn(turnToCancel)
        touchActivity()
        logEvent("Playback flushed (barge-in ${latencyMs}ms)")
        if (sessionActive.get()) {
            _state.update {
                it.copy(
                    connectionState = JarvisConnectionState.LISTENING,
                    outputRms = 0f,
                    statusDetail = "Listening",
                    diagnostics = it.diagnostics.copy(bargeInLatencyMs = latencyMs)
                )
            }
        }
    }

    /**
     * Sends a brief text turn over the live WebSocket so the user can test
     * Gemini's 24 kHz native voice output immediately without talking into the mic.
     */
    fun sendTestHello() {
        val ws = activeSocket
        if (!sessionActive.get() || ws == null || !setupCompleted.get()) {
            logEvent("Hello test skipped (session not ready)")
            return
        }
        touchActivity()
        val ok = runCatching {
            ws.send(JarvisLiveProtocol.buildTextTurnMessage("Say hello briefly in one short sentence."))
        }.getOrDefault(false)
        logEvent("Sent test hello turn: ok=$ok")
        if (ok) {
            _state.update {
                it.copy(
                    connectionState = JarvisConnectionState.THINKING,
                    statusDetail = "Waiting for voice reply..."
                )
            }
        }
    }

    fun probeAllModels() {
        val key = settings.geminiApiKey.trim()
        if (key.isEmpty()) {
            _state.update {
                it.copy(
                    connectionState = if (sessionActive.get()) it.connectionState else JarvisConnectionState.KEY_MISSING,
                    errorMessage = "Save a Gemini API key first to test live voice models."
                )
            }
            return
        }
        if (_state.value.isProbingModels) return
        _state.update { it.copy(isProbingModels = true) }
        logEvent("Probing all 5 Gemini Live models...")
        scope.launch {
            val results = JarvisLiveModel.entries.map { model ->
                async { probeSingleModel(key, model) }
            }.awaitAll()
            results.forEach { r ->
                logEvent("Probe ${r.model.modelId}: ${if (r.reachable) "OK" else "FAIL"} (${r.httpCode ?: "net"} ${r.latencyMs}ms)")
            }
            _state.update {
                it.copy(
                    isProbingModels = false,
                    modelProbes = results.associateBy { r -> r.model }
                )
            }
        }
    }

    fun buildDiagnosticsReport(): String {
        val s = _state.value
        val d = s.diagnostics
        return buildString {
            appendLine("CodeGram Jarvis Live Diagnostics")
            appendLine("Model: ${s.activeModel.modelId}")
            appendLine("Voice: ${s.activeVoice.voiceName} (${s.activeVoice.style})")
            appendLine("Language: ${s.languageMode.id}")
            appendLine("State: ${s.connectionState.name}")
            appendLine("Setup mode: ${d.setupMode} (completed=${d.setupCompleted})")
            appendLine("Audio route: ${d.audioRoute}")
            appendLine("Vision state: ${s.visionState.name} (sent=${s.visionFramesSent}, skipped=${s.visionFramesSkipped}, temp=${"%.1f".format(Locale.US, s.visionTempC)}C)")
            appendLine("Face style/mood: ${s.brainConfig.bubbleFaceStyle.id} / ${s.faceMood.name}")
            appendLine("Output sample rate: ${d.outputSampleRateHz} Hz")
            appendLine("Playback underruns: ${d.underrunCount}")
            appendLine("Dropped PCM bytes: ${d.droppedBytes}")
            appendLine("Queue peak: ${d.queuePeakMs} ms")
            appendLine("False barge-in suppressed: ${d.falseBargeInSuppressed}")
            appendLine("Barge-in latency: ${d.bargeInLatencyMs} ms")
            appendLine("Adaptive style: ${d.effectiveStyleLabel}")
            appendLine("Project bucket: ${d.activeProjectRepoKey}")
            appendLine("Detected language: ${d.detectedLanguageLabel}")
            appendLine("Memories loaded: ${d.memoriesLoadedCount} / ${s.memories.size} total")
            appendLine("Enabled tools: ${d.enabledToolsCount}")
            appendLine("TX audio chunks: ${d.txAudioChunks}")
            appendLine("RX text frames: ${d.rxTextFrames}")
            appendLine("RX binary frames: ${d.rxBinaryFrames}")
            appendLine("RX audio bytes: ${d.rxAudioBytes}")
            appendLine("Resumed count: ${s.sessionResumedCount}")
            if (s.errorMessage.isNotBlank()) {
                appendLine("Error: ${JarvisLiveProtocol.redactApiKey(s.errorMessage, activeApiKey)}")
            }
            if (s.modelProbes.isNotEmpty()) {
                appendLine("Model probes:")
                s.modelProbes.values.forEach { p ->
                    appendLine("  - ${p.model.modelId}: reachable=${p.reachable} http=${p.httpCode ?: "n/a"} ${p.latencyMs}ms ${p.detail}")
                }
            }
            if (d.eventLog.isNotEmpty()) {
                appendLine("Recent events:")
                d.eventLog.forEach { appendLine("  $it") }
            }
        }
    }

    fun destroy() {
        stopSession(keepTranscripts = false)
    }

    private fun reconnectFresh() {
        if (!sessionActive.get()) return
        setupCompleted.set(false)
        val gen = generation.incrementAndGet()
        reconnectJob?.cancel()
        val oldSocket = activeSocket
        activeSocket = null
        runCatching { oldSocket?.close(1000, "config_change") }
        _state.update {
            it.copy(
                connectionState = JarvisConnectionState.RESUMING,
                statusDetail = "Switching to ${it.activeModel.modelId}...",
                diagnostics = it.diagnostics.copy(
                    setupMode = activeSetupTier.label,
                    setupCompleted = false
                )
            )
        }
        openWebSocket(gen, handleToResume = null, tier = activeSetupTier)
    }

    private fun openWebSocket(gen: Long, handleToResume: String?, tier: JarvisSetupTier) {
        val key = activeApiKey
        if (key.isEmpty() || !sessionActive.get() || gen != generation.get()) return

        val wsUrl = "${JarvisLiveProtocol.LIVE_WS_URL}?key=$key"
        val req = Request.Builder()
            .url(wsUrl)
            .header("User-Agent", "CodeGram-Android")
            .build()

        val ws = httpClient.newWebSocket(
            req,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (gen != generation.get() || !sessionActive.get()) {
                        webSocket.close(1000, "stale")
                        return
                    }
                    scope.launch {
                        if (gen != generation.get() || !sessionActive.get()) return@launch
                        runCatching {
                            val liveSnap = _state.value
                            val brain = liveSnap.brainConfig
                            val appCtxSummary = if (brain.injectAppContext) {
                                runCatching {
                                    val st = toolHost.getAppStatus()
                                    "Mode=${st["mode"]}, ActiveAccount=${st["active_account"]}, Repo=${st["repo"]}, Branch=${st["branch"]}, Quota=${st["quota_summary"]}, TurnRunning=${st["is_turn_running"]}"
                                }.getOrDefault("")
                            } else {
                                ""
                            }
                            val memoriesForSession = if (brain.injectMemories) loadProjectScopedMemories() else emptyList()
                            val journalForSession = if (brain.saveSessionJournal) liveSnap.sessionJournal else emptyList()
                            val effectiveStyle = JarvisAdaptiveStyleResolver.resolveEffectiveStyle(
                                configured = JarvisAdaptiveStyleMode.AUTO,
                                isBuildOrDebugActive = isBuildOrDebugActiveProvider(),
                                isPlanningActive = !isBuildOrDebugActiveProvider()
                            )
                            val sysPrompt = JarvisBrainEngine.buildFullSystemInstruction(
                                brainConfig = brain,
                                languageMode = liveSnap.languageMode,
                                memories = memoriesForSession,
                                journal = journalForSession,
                                customInstructions = settings.activeCustomInstructions(),
                                liveAppContext = appCtxSummary,
                                rollingSummary = liveSnap.activeRollingSummary
                            ) + "\n\n" + JarvisAdaptiveStyleResolver.promptRuleFor(effectiveStyle) +
                                "\nActive project bucket: ${currentRepoKey()} (isolated, never reference other repos)." +
                                "\nScreen Vision: Whenever live screen JPEG frames arrive over realtimeInput.mediaChunks, inspect them directly and describe or debug what is visible on screen accurately. Only say you cannot see the screen if no frames have arrived yet."
                            val routeNow = audioEngine.detectPreferredRouteLabel(brain.preferSpeaker)
                            val pureHeadsetNow = brain.duplexMode == JarvisDuplexMode.PURE_HEADSET ||
                                (brain.duplexMode == JarvisDuplexMode.AUTO && (routeNow == "Bluetooth" || routeNow == "Headset"))
                            val preset = brain.contextPreset
                            val setup = JarvisLiveProtocol.buildSetupPayload(
                                model = liveSnap.activeModel,
                                voice = liveSnap.activeVoice,
                                languageMode = liveSnap.languageMode,
                                thinkingLevel = liveSnap.thinkingLevel,
                                // Strict Voice Lock: never carry a resumption handle when voice could drift across tiers/reconnects
                                resumptionHandle = if (tier == JarvisSetupTier.FULL &&
                                    JarvisReconnectBackoff.supportsBidiResumptionHandle(liveSnap.activeModel)
                                ) {
                                    handleToResume
                                } else {
                                    null
                                },
                                systemInstructionOverride = sysPrompt,
                                enabledTools = brain.enabledTools,
                                setupTier = tier,
                                turnSilenceDurationMs = if (tier == JarvisSetupTier.FULL) brain.turnPauseMs else null,
                                // ChatGPT-grade speaker protection: prevent loudspeaker echo from triggering server self-cutoffs!
                                autoBargeIn = brain.autoBargeIn && pureHeadsetNow,
                                compressionTriggerTokens = preset.triggerTokens,
                                compressionTargetTokens = preset.targetTokens
                            )
                            val topKCount = if (brain.injectMemories) {
                                JarvisMultiSessionEngine.selectTopKRelevantMemories(
                                    memoriesForSession,
                                    liveSnap.activeRollingSummary,
                                    preset
                                ).size
                            } else 0
                            val estChars = JarvisMultiSessionEngine.estimateContextChars(
                                sysPrompt.length,
                                liveSnap.activeRollingSummary,
                                liveSnap.transcripts
                            )
                            val declaredToolCount = when (tier) {
                                JarvisSetupTier.MINIMAL -> 0
                                JarvisSetupTier.TOOLS_CORE -> brain.enabledTools.intersect(JarvisLiveProtocol.CORE_TOOL_NAMES).ifEmpty { JarvisLiveProtocol.CORE_TOOL_NAMES }.size
                                JarvisSetupTier.FULL, JarvisSetupTier.TOOLS_COMPAT -> brain.enabledTools.size
                            }
                            _state.update {
                                it.copy(
                                    memories = memoriesForSession,
                                    diagnostics = it.diagnostics.copy(
                                        setupMode = tier.label,
                                        memoriesLoadedCount = topKCount,
                                        enabledToolsCount = declaredToolCount,
                                        effectiveStyleLabel = effectiveStyle.label,
                                        activeProjectRepoKey = currentRepoKey(),
                                        estimatedContextChars = estChars,
                                        contextPresetLabel = preset.label
                                    )
                                )
                            }
                            val sent = webSocket.send(setup)
                            logEvent("WS open (HTTP ${response.code}), ${tier.label.uppercase(Locale.US)} setup sent=$sent (mem=${memoriesForSession.size}, tools=$declaredToolCount)")
                            if (!sent) {
                                retryWithNextSetupTier(gen, "Failed to send ${tier.label} setup payload")
                            }
                        }.onFailure { err ->
                            val msg = JarvisLiveProtocol.redactApiKey(err.message ?: "setup_build_failed", activeApiKey)
                            logEvent("Setup error on ${tier.label}: $msg")
                            if (activeSetupTier.nextFallback() != null) {
                                retryWithNextSetupTier(gen, msg)
                            } else {
                                failSession("Setup failed: $msg")
                            }
                        }
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (gen != generation.get() || !sessionActive.get()) return
                    val count = rxText.incrementAndGet()
                    _state.update { it.copy(diagnostics = it.diagnostics.copy(rxTextFrames = count)) }
                    handleServerFrame(gen, webSocket, text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (gen != generation.get() || !sessionActive.get()) return
                    val count = rxBinary.incrementAndGet()
                    _state.update { it.copy(diagnostics = it.diagnostics.copy(rxBinaryFrames = count)) }
                    handleServerFrame(gen, webSocket, bytes.utf8())
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, null)
                    if (gen != generation.get() || !sessionActive.get()) return
                    val cleanReason = JarvisLiveProtocol.redactApiKey(reason, activeApiKey)
                    logEvent("WS closing ($code): ${cleanReason.ifBlank { "no reason" }}")
                    if (!setupCompleted.get() && activeSetupTier.nextFallback() != null) {
                        retryWithNextSetupTier(gen, "Server closed ($code: ${cleanReason.ifBlank { "rejected" }})")
                    } else if (isResumingPending && !resumptionHandle.isNullOrBlank()) {
                        scheduleResume(gen)
                    } else if (code != 1000 && reconnectAttempts < JarvisReconnectBackoff.MAX_ATTEMPTS) {
                        scheduleResume(gen)
                    } else {
                        failSession("Live session closed ($code): ${cleanReason.ifBlank { "disconnected" }}")
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (gen != generation.get() || !sessionActive.get()) return
                    val codePart = response?.code?.let { "HTTP $it: " }.orEmpty()
                    val msg = JarvisLiveProtocol.redactApiKey(
                        "${codePart}${t.message?.take(140) ?: "connection failed"}",
                        activeApiKey
                    )
                    logEvent("WS failure: $msg")
                    if (!setupCompleted.get() && activeSetupTier.nextFallback() != null && response?.code in listOf(400, 404)) {
                        retryWithNextSetupTier(gen, msg)
                    } else if (reconnectAttempts < JarvisReconnectBackoff.MAX_ATTEMPTS) {
                        scheduleResume(gen)
                    } else {
                        failSession(msg)
                    }
                }
            }
        )
        activeSocket = ws
    }

    private fun retryWithNextSetupTier(previousGen: Long, reason: String) {
        if (!sessionActive.get() || previousGen != generation.get()) return
        val nextTier = activeSetupTier.nextFallback() ?: return
        activeSetupTier = nextTier
        setupCompleted.set(false)
        val nextGen = generation.incrementAndGet()
        val oldSocket = activeSocket
        activeSocket = null
        runCatching { oldSocket?.close(1000, "retry_${nextTier.name.lowercase(Locale.US)}") }
        logEvent("Retrying with ${nextTier.label.uppercase(Locale.US)} setup after: ${reason.take(80)}")
        _state.update {
            it.copy(
                connectionState = JarvisConnectionState.CONNECTING,
                statusDetail = "Retrying (${nextTier.label})...",
                diagnostics = it.diagnostics.copy(setupMode = nextTier.label, setupCompleted = false)
            )
        }
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(300L)
            if (sessionActive.get() && generation.get() == nextGen) {
                openWebSocket(nextGen, handleToResume = null, tier = nextTier)
            }
        }
    }

    private fun handleServerFrame(gen: Long, webSocket: WebSocket, rawJson: String) {
        val events = JarvisLiveProtocol.parseServerFrame(rawJson)
        if (events.isEmpty()) {
            logEvent("RX unrecognized frame: ${JarvisLiveProtocol.redactApiKey(rawJson.take(90), activeApiKey)}")
            return
        }
        for (event in events) {
            if (gen != generation.get() || !sessionActive.get()) return
            when (event) {
                is JarvisServerEvent.Error -> {
                    val safe = JarvisLiveProtocol.redactApiKey(event.message, activeApiKey)
                    logEvent("RX error: $safe")
                    if (!setupCompleted.get() && activeSetupTier.nextFallback() != null) {
                        retryWithNextSetupTier(gen, safe)
                    } else {
                        failSession(safe)
                    }
                    return
                }

                JarvisServerEvent.SetupComplete -> {
                    setupCompleted.set(true)
                    reconnectAttempts = 0
                    isResumingPending = false
                    touchActivity()
                    logEvent("RX setupComplete (${activeSetupTier.label})")
                    ensureAudioEngineStarted(gen)
                    _state.update {
                        it.copy(
                            connectionState = JarvisConnectionState.LISTENING,
                            statusDetail = if (activeSetupTier == JarvisSetupTier.MINIMAL) {
                                "Voice-only (tools unsupported on model)"
                            } else {
                                "Listening · ${it.activeModel.displayName}"
                            },
                            errorMessage = "",
                            diagnostics = it.diagnostics.copy(
                                setupCompleted = true,
                                setupMode = activeSetupTier.label
                            )
                        )
                    }
                    lifecycleCallbacks?.onSessionActiveChanged(true, _state.value.isMuted, "Listening")
                    if (startupBriefingSentForGen != gen &&
                        _state.value.brainConfig.proactiveAlerts &&
                        _state.value.brainConfig.startupBriefingEnabled
                    ) {
                        startupBriefingSentForGen = gen
                        scope.launch {
                            delay(800L)
                            if (!sessionActive.get() || gen != generation.get() || !setupCompleted.get()) return@launch
                            // Never interrupt live speech or toolCall framing with clientContent
                            if (_state.value.connectionState != JarvisConnectionState.LISTENING ||
                                _state.value.activeToolLabel.isNotBlank()
                            ) {
                                return@launch
                            }
                            sendStartupBriefingAndQuotaCheck(webSocket)
                        }
                    }
                }

                is JarvisServerEvent.ResumptionUpdate -> {
                    if (event.resumable || event.newHandle.isNotBlank()) {
                        resumptionHandle = event.newHandle
                    }
                }

                is JarvisServerEvent.GoAway -> {
                    logEvent("RX goAway (${event.timeLeftRaw})")
                    if (!resumptionHandle.isNullOrBlank() && !isResumingPending) {
                        isResumingPending = true
                        _state.update {
                            it.copy(
                                connectionState = JarvisConnectionState.RESUMING,
                                statusDetail = "Refreshing live session..."
                            )
                        }
                        scheduleResume(gen, delayMs = 250L)
                    }
                }

                is JarvisServerEvent.AudioChunk -> {
                    touchActivity()
                    pendingDrainTurnId = 0L
                    val currentTurn = activeAudioTurnId.takeIf { it > 0L }
                    val (assignedTurnId, queued) = audioEngine.enqueuePlaybackBase64ForTurn(
                        event.base64Pcm24k,
                        turnId = currentTurn
                    )
                    if (assignedTurnId > 0L && assignedTurnId != activeAudioTurnId) {
                        activeAudioTurnId = assignedTurnId
                    }
                    if (queued > 0) {
                        val total = rxAudio.addAndGet(queued.toLong())
                        _state.update { it.copy(diagnostics = it.diagnostics.copy(rxAudioBytes = total)) }
                    }
                    if (_state.value.connectionState != JarvisConnectionState.SPEAKING) {
                        logEvent("RX audio stream started (turn=$assignedTurnId)")
                        _state.update {
                            it.copy(
                                connectionState = JarvisConnectionState.SPEAKING,
                                statusDetail = "Speaking"
                            )
                        }
                    }
                }

                is JarvisServerEvent.InputTranscript -> {
                    touchActivity()
                    if (!audioEngine.isLastSpeakerOwner()) {
                        logEvent("Blocked non-owner voice command")
                        return
                    }
                    appendTranscriptChunk(isUser = true, text = event.text)
                    _state.update { it.copy(diagnostics = it.diagnostics.copy(detectedLanguageLabel = "Strict Hinglish")) }
                    val nowTs = System.currentTimeMillis()
                    val activeTurnText = _state.value.transcripts.lastOrNull { it.isUser && !it.isFinal }?.text.orEmpty()
                    val combinedUtterance = if (activeTurnText.length >= event.text.length) activeTurnText else event.text

                    // Natural Intent Confirmation runs via Gemini Live `resolve_pending_confirmation` tool
                    // (zero hardcoded catchphrases!). We still check 60s expiry cleanly here.
                    val pending = _state.value.pendingConfirmation
                    if (pending != null) {
                        if (JarvisSafetyGate.isExpired(pending, nowTs)) {
                            denyPendingConfirmation("Confirmation expired after 60 seconds.")
                        }
                        return
                    }

                    // Pure local UI trigger ONLY (no mid-turn clientContent injected into WebSocket!)
                    // Never interleave clientContent while Gemini Live is listening/generating toolCall
                    // so `toolCall -> toolResponse` framing stays 100% intact on all Live models.
                    val fastAction = JarvisFastPathRouter.route(combinedUtterance)
                        ?: JarvisFastPathRouter.route(event.text)
                    if (fastAction is JarvisFastPathAction.MasterPromptSheet) {
                        if (_state.value.masterPromptSheetRequestNote == null &&
                            (nowTs - lastMasterPromptDismissedAtMs) > MASTER_PROMPT_REOPEN_COOLDOWN_MS
                        ) {
                            openMasterPromptSheet("Paste your complete prompt here and confirm to start agy.")
                        }
                    }
                    val visionCmd = JarvisVisionVoiceTrigger.classify(combinedUtterance)
                        ?: JarvisVisionVoiceTrigger.classify(event.text)
                    if (visionCmd != null && (visionCmd != lastVisionVoiceAction || (nowTs - lastVisionVoiceTriggerMs) > 2_500L)) {
                        lastVisionVoiceAction = visionCmd
                        lastVisionVoiceTriggerMs = nowTs
                        when (visionCmd) {
                            JarvisVisionVoiceTrigger.Action.CLOSE -> closeVision()
                            JarvisVisionVoiceTrigger.Action.OPEN_LIVE -> openVision(oneShot = false)
                            JarvisVisionVoiceTrigger.Action.OPEN_ONCE -> openVision(oneShot = true)
                        }
                    }
                }

                is JarvisServerEvent.OutputTranscript -> {
                    touchActivity()
                    appendTranscriptChunk(isUser = false, text = event.text)
                    JarvisEmotionClassifier.detectCue(event.text)?.let { cue ->
                        triggerMoodReaction(cue)
                    }
                }

                JarvisServerEvent.Interrupted -> {
                    val allowInterrupt = _state.value.brainConfig.autoBargeIn &&
                        audioEngine.isPureFullDuplexActive()
                    if (allowInterrupt) {
                        val interruptedTurn = activeAudioTurnId.takeIf { it > 0L }
                        activeAudioTurnId = 0L
                        pendingDrainTurnId = 0L
                        audioEngine.interruptTurn(interruptedTurn)
                        finalizeActiveTurnTranscript(isUser = false)
                        touchActivity()
                        logEvent("RX interrupted (real user barge-in, turn=${interruptedTurn ?: 0L})")
                        _state.update {
                            it.copy(
                                connectionState = JarvisConnectionState.LISTENING,
                                outputRms = 0f,
                                statusDetail = "Listening"
                            )
                        }
                    } else {
                        audioEngine.recordSuppressedBargeIn()
                        logEvent("RX interrupted (suppressed echo self-cutoff)")
                    }
                }

                JarvisServerEvent.TurnComplete -> {
                    finalizeActiveTurnTranscript(isUser = true)
                    finalizeActiveTurnTranscript(isUser = false)
                    touchActivity()
                    val finishedTurn = activeAudioTurnId
                    activeAudioTurnId = 0L
                    if (finishedTurn > 0L) {
                        // Publish pendingDrainTurnId BEFORE enqueueing end-of-turn marker so fast
                        // playbackThread drains can never race ahead of the state assignment.
                        pendingDrainTurnId = finishedTurn
                    }
                    val marked = if (finishedTurn > 0L) audioEngine.markTurnComplete(finishedTurn) else false
                    val pendingNow = marked || audioEngine.hasPendingPlayback()
                    logEvent("RX turnComplete (turn=$finishedTurn pendingDrain=$pendingNow)")
                    if (finishedTurn > 0L && pendingNow) {
                        // waiting for playbackThread hardware tail drain callback
                    } else {
                        if (pendingDrainTurnId == finishedTurn) pendingDrainTurnId = 0L
                        if (_state.value.activeToolLabel.isBlank()) {
                            _state.update {
                                it.copy(
                                    connectionState = JarvisConnectionState.LISTENING,
                                    statusDetail = "Listening"
                                )
                            }
                        }
                    }
                }

                is JarvisServerEvent.ToolCalls -> {
                    touchActivity()
                    event.calls.forEach { call ->
                        logEvent("RX toolCall: ${call.name}")
                        dispatchToolCall(gen, webSocket, call)
                    }
                }
            }
        }
    }

    private fun ensureAudioEngineStarted(gen: Long) {
        if (audioStartedForGen == gen) return
        audioStartedForGen = gen
        pushAudioEngineConfig()
        val ok = audioEngine.start(
            preferSpeaker = _state.value.brainConfig.preferSpeaker,
            isSpeakingProvider = {
                _state.value.connectionState == JarvisConnectionState.SPEAKING ||
                    _state.value.outputRms > 0.03f ||
                    audioEngine.hasPendingPlayback()
            },
            autoBargeInProvider = { _state.value.brainConfig.autoBargeIn },
            onLocalSpeechBargeIn = {
                if (gen == generation.get() && sessionActive.get() && audioEngine.isPureFullDuplexActive()) {
                    interruptSpeaking()
                }
            },
            onPlaybackDrainedTurn = { drainedTurnId ->
                if (gen == generation.get() && sessionActive.get() &&
                    pendingDrainTurnId > 0L && drainedTurnId == pendingDrainTurnId &&
                    activeAudioTurnId == 0L
                ) {
                    pendingDrainTurnId = 0L
                    if (_state.value.activeToolLabel.isBlank() && _state.value.connectionState == JarvisConnectionState.SPEAKING) {
                        _state.update {
                            it.copy(
                                connectionState = JarvisConnectionState.LISTENING,
                                outputRms = 0f,
                                statusDetail = "Listening"
                            )
                        }
                    }
                }
            },
            onTurnTelemetry = { telemetry ->
                if (gen != generation.get()) return@start
                logEvent("Audio telemetry: ${telemetry.toLogSummary()}")
                _state.update {
                    it.copy(
                        diagnostics = it.diagnostics.copy(
                            underrunCount = it.diagnostics.underrunCount + telemetry.underrunCount,
                            droppedBytes = it.diagnostics.droppedBytes + telemetry.droppedBytes,
                            queuePeakMs = maxOf(it.diagnostics.queuePeakMs, telemetry.queuePeakMs),
                            falseBargeInSuppressed = it.diagnostics.falseBargeInSuppressed + telemetry.falseBargeInSuppressed,
                            outputSampleRateHz = telemetry.sampleRateHz,
                            audioRoute = telemetry.routeLabel
                        )
                    )
                }
            },
            onMicChunkBase64 = { b64 ->
                if (gen != generation.get() || !sessionActive.get() || !setupCompleted.get()) return@start
                val ws = activeSocket ?: return@start
                val sent = ws.send(JarvisLiveProtocol.buildRealtimeAudioMessage(b64))
                if (sent) {
                    val count = txChunks.incrementAndGet()
                    if (count <= 3L || count % 10L == 0L) {
                        _state.update { it.copy(diagnostics = it.diagnostics.copy(txAudioChunks = count)) }
                    }
                }
            },
            onMicRms = { rms ->
                if (gen != generation.get() || !sessionActive.get()) return@start
                if (rms > 0.14f) touchActivity()
                _state.update { it.copy(micRms = rms) }
            },
            onOutputRms = { rms ->
                if (gen != generation.get() || !sessionActive.get()) return@start
                _state.update { it.copy(outputRms = rms) }
            },
            onRouteChanged = { route ->
                if (gen != generation.get()) return@start
                logEvent("Audio route: $route (pureDuplex=${audioEngine.isPureFullDuplexActive()}, aec=${audioEngine.isAecActive()}, ns=${audioEngine.isNsActive()})")
                _state.update { it.copy(diagnostics = it.diagnostics.copy(audioRoute = route)) }
            },
            onNoiseTelemetry = { gateOpen, floor ->
                if (gen != generation.get() || !sessionActive.get()) return@start
                _state.update {
                    it.copy(diagnostics = it.diagnostics.copy(noiseGateOpen = gateOpen, noiseFloorRms = floor))
                }
            },
            onOwnerTelemetry = { score, matched ->
                if (gen != generation.get() || !sessionActive.get()) return@start
                _state.update {
                    it.copy(diagnostics = it.diagnostics.copy(ownerMatchScore = score, ownerVoiceMatched = matched))
                }
            },
            onError = { err ->
                if (gen == generation.get() && sessionActive.get()) {
                    failSession(err)
                }
            }
        )
        if (!ok && sessionActive.get() && gen == generation.get()) {
            audioStartedForGen = -1L
        }
    }

    private fun dispatchToolCall(gen: Long, webSocket: WebSocket, call: JarvisToolCall) {
        val sensitiveType = JarvisSafetyGate.classifySensitiveAction(call.name, call.args)
        if (sensitiveType != null) {
            val title = when (sensitiveType) {
                "trigger_ci" -> "Trigger GitHub Actions CI?"
                "merge" -> "Merge PR (On-Screen Tap Required)"
                "deploy" -> "Deploy (On-Screen Tap Required)"
                "delete" -> "Delete (On-Screen Tap Required)"
                "uninstall" -> "Uninstall App (On-Screen Tap Required)"
                "install" -> "Install APK?"
                "account_switch" -> "Switch Saved Account?"
                "execute_plan" -> "Approve Project Plan?"
                "force_push" -> "Destructive Git Action"
                else -> "Write / Mutating Command"
            }
            val detail = call.args["target"]
                ?: call.args["app_query"]
                ?: call.args["apk_path"]
                ?: call.args["reason"]
                ?: call.args["account_query"]
                ?: call.args["prompt"]
                ?: call.args["command"]
                ?: call.name
            val target = call.args["target"]
                ?: call.args["app_query"]
                ?: call.args["apk_path"]
                ?: call.args["account_query"]
                ?: call.args["path"]
                ?: call.args["reason"]
                ?: call.args["command"]
                ?: call.args["prompt"]
                ?: call.name
            val pending = JarvisPendingConfirmation(
                id = "jc_${UUID.randomUUID().toString().take(8)}",
                toolCallId = call.id,
                toolName = call.name,
                actionType = sensitiveType,
                title = title,
                detail = JarvisToolOutputSanitizer.redactAndTruncate(detail, 260),
                target = target.take(200),
                args = call.args,
                requiresOnScreenTapOnly = false
            )
            _state.update {
                it.copy(
                    pendingConfirmation = pending,
                    activeToolLabel = "Waiting for voice approval",
                    statusDetail = "Natural voice confirmation (60s)"
                )
            }
            logEvent("Voice-only safety gate holding ${call.name} ($sensitiveType, target=${pending.target.take(40)})")
            // ALWAYS reply immediately to the toolCall ID so Gemini Live framing NEVER hangs or errors!
            // Zero mid-tool clientContent injection.
            sendToolResponse(
                webSocket,
                call.id,
                call.name,
                mapOf(
                    "ok" to false,
                    "status" to "awaiting_user_confirmation",
                    "action" to sensitiveType,
                    "target" to pending.target.take(120),
                    "message" to "Ask the user briefly in natural Hinglish whether to approve or cancel this exact action: $title (${pending.detail.take(80)}). Wait for their reply, then call resolve_pending_confirmation with decision 'approve' or 'cancel'."
                ),
                tag = "gated"
            )
            return
        }

        val chipId = "tc_${UUID.randomUUID().toString().take(8)}"
        val chipDisplayName = if (call.name == JarvisLiveProtocol.TOOL_DEVICE_CONTROL_GATEWAY) {
            call.args["action"]?.trim()?.takeIf { it.isNotEmpty() } ?: call.name
        } else {
            call.name
        }
        val runningChip = JarvisToolChipEvent(
            id = chipId,
            toolName = chipDisplayName,
            resultText = "running...",
            status = JarvisToolChipStatus.RUNNING
        )
        _state.update {
            it.copy(
                connectionState = JarvisConnectionState.TOOL_RUNNING,
                activeToolLabel = chipDisplayName.replace('_', ' '),
                statusDetail = "Running $chipDisplayName...",
                toolEvents = (it.toolEvents + runningChip).takeLast(20)
            )
        }
        scope.launch {
            val resultMap: Map<String, Any?> = runCatching {
                kotlinx.coroutines.withTimeoutOrNull(12_000L) {
                when (call.name) {
                    JarvisLiveProtocol.TOOL_SEND_TO_AGY -> {
                        val prompt = call.args["prompt"].orEmpty().trim()
                        val mode = JarvisToolPolicy.parseSessionMode(call.args["mode"])
                        if (prompt.isEmpty()) {
                            mapOf("ok" to false, "error" to "Empty prompt")
                        } else {
                            JarvisDirectToolRouter.executeSystemStatsOrDelegate(
                                toolName = call.name,
                                args = call.args,
                                nativeStatsProvider = { toolHost.getSystemStats() },
                                delegateToAgy = { p -> toolHost.sendToAgy(p, mode) }
                            )
                        }
                    }

                    JarvisLiveProtocol.TOOL_STOP_ACTIVE_TURN -> toolHost.stopActiveTurn()
                    JarvisLiveProtocol.TOOL_GET_APP_STATUS -> toolHost.getAppStatus()
                    JarvisLiveProtocol.TOOL_LIST_SAVED_ACCOUNTS -> toolHost.listSavedAccounts()
                    JarvisLiveProtocol.TOOL_SWITCH_ACCOUNT -> {
                        val q = call.args["account_query"].orEmpty().trim()
                        toolHost.switchAccount(q)
                    }

                    JarvisLiveProtocol.TOOL_OPEN_SCREEN -> {
                        val screen = call.args["screen"].orEmpty().trim()
                        toolHost.openScreen(screen)
                    }

                    JarvisLiveProtocol.TOOL_READ_TERMINAL_TAIL -> toolHost.readTerminalTail()
                    JarvisLiveProtocol.TOOL_GET_GIT_STATUS_AND_DIFF ->
                        toolHost.getGitStatusAndDiff(call.args["path"]?.takeIf { it.isNotBlank() })
                    JarvisLiveProtocol.TOOL_READ_ACTIVE_FILE -> toolHost.readActiveFile()
                    JarvisLiveProtocol.TOOL_RUN_BUILD_CHECK -> toolHost.runBuildCheck()
                    JarvisLiveProtocol.TOOL_TRIGGER_CI ->
                        mapOf("ok" to false, "error" to "Blocked: dual confirmation required")
                    JarvisLiveProtocol.TOOL_MERGE_PR ->
                        mapOf("ok" to false, "error" to "Blocked: on-screen tap confirmation required")
                    JarvisLiveProtocol.TOOL_REQUEST_MASTER_PROMPT_SHEET -> {
                        val note = call.args["note"]?.trim().orEmpty()
                        openMasterPromptSheet(note)
                        mapOf(
                            "ok" to true,
                            "status" to "sheet_opened",
                            "message" to "Master Prompt bottom sheet opened on user's current screen."
                        )
                    }
                    JarvisLiveProtocol.TOOL_NARRATE_GIT_DIFF ->
                        toolHost.narrateGitDiff(call.args["path"]?.takeIf { it.isNotBlank() })
                    JarvisLiveProtocol.TOOL_READ_BUILD_OR_CRASH_LOG ->
                        toolHost.readBuildOrCrashLog()
                    JarvisLiveProtocol.TOOL_REVIEW_PR_DIFF ->
                        toolHost.reviewPrDiff()
                    JarvisLiveProtocol.TOOL_BROWSER_CONTROL ->
                        toolHost.browserControl(
                            call.args["action"].orEmpty().trim(),
                            call.args["url"]?.takeIf { it.isNotBlank() }
                        )
                    JarvisLiveProtocol.TOOL_LIST_MCP_TOOLS ->
                        toolHost.listMcpTools()
                    JarvisLiveProtocol.TOOL_COMPARE_ACCOUNTS_QUOTA ->
                        toolHost.compareAccountsQuota()
                    JarvisLiveProtocol.TOOL_VERIFY_AND_INSTALL_APK ->
                        mapOf("ok" to false, "error" to "Blocked: voice confirmation required")
                    JarvisLiveProtocol.TOOL_DELETE_APK_ARTIFACT ->
                        mapOf("ok" to false, "error" to "Blocked: voice confirmation required")
                    JarvisLiveProtocol.TOOL_LIST_INSTALLED_APPS ->
                        toolHost.listInstalledApps()
                    JarvisLiveProtocol.TOOL_GET_APP_INFO ->
                        toolHost.getAppInfo(call.args["app_query"].orEmpty().trim())
                    JarvisLiveProtocol.TOOL_LAUNCH_APP ->
                        toolHost.launchApp(call.args["app_query"].orEmpty().trim())
                    JarvisLiveProtocol.TOOL_UNINSTALL_APP ->
                        mapOf("ok" to false, "error" to "Blocked: voice confirmation required")
                    JarvisLiveProtocol.TOOL_GET_SYSTEM_STATS ->
                        toolHost.getSystemStats()
                    JarvisLiveProtocol.TOOL_DEVICE_CONTROL_GATEWAY ->
                        toolHost.deviceControl(call.args["action"].orEmpty(), call.args)
                    JarvisLiveProtocol.TOOL_RESOLVE_PENDING_CONFIRMATION -> {
                        if (!audioEngine.isLastSpeakerOwner()) {
                            mapOf("ok" to false, "error" to "Blocked: speaker voice did not match enrolled owner.")
                        } else {
                            val pending = _state.value.pendingConfirmation
                                ?: return@withTimeoutOrNull mapOf("ok" to false, "error" to "No pending action to resolve.")
                            val now = System.currentTimeMillis()
                            if (JarvisSafetyGate.isExpired(pending, now)) {
                                denyPendingConfirmation("Confirmation expired after 60 seconds.")
                                mapOf("ok" to false, "error" to "Confirmation expired after 60 seconds.")
                            } else {
                                val decision = call.args["decision"].orEmpty().trim().lowercase(Locale.US)
                                when (decision) {
                                    "approve", "yes", "confirm", "proceed" -> {
                                        val approved = pending.copy(spokenConfirmed = true, needsReAskAfterReconnect = false, consumed = true)
                                        _state.update { it.copy(pendingConfirmation = null) }
                                        val execRes = executeApprovedPendingSuspend(approved, now)
                                        execRes + mapOf("resolved" to "approved", "action" to pending.actionType)
                                    }
                                    "cancel", "deny", "no", "abort", "reject" -> {
                                        denyPendingConfirmation("Cancelled by user intent.")
                                        mapOf("ok" to true, "resolved" to "cancelled", "action" to pending.actionType)
                                    }
                                    else -> mapOf("ok" to false, "error" to "Decision must be 'approve' or 'cancel'.")
                                }
                            }
                        }
                    }
                    JarvisLiveProtocol.TOOL_EXECUTE_APPROVED_PLAN ->
                        mapOf("ok" to false, "error" to "Blocked: plan approval required")
                    JarvisLiveProtocol.TOOL_START_PROJECT_DISCOVERY -> {
                        val prevBrief = _state.value.directorPlan?.brief ?: JarvisDiscoveryBrief()
                        val mergedBrief = JarvisDiscoveryBrief(
                            projectName = call.args["name"]?.trim()?.takeIf { it.isNotEmpty() } ?: prevBrief.projectName,
                            projectTypeRaw = call.args["type"]?.trim()?.takeIf { it.isNotEmpty() } ?: prevBrief.projectTypeRaw,
                            style = call.args["style"]?.trim()?.takeIf { it.isNotEmpty() } ?: prevBrief.style,
                            keyFeatures = call.args["features"]?.trim()?.takeIf { it.isNotEmpty() } ?: prevBrief.keyFeatures
                        )
                        val plan = JarvisDirectorEngine.createPlan(mergedBrief)
                        persistDirectorPlan(plan)
                        val missing = mergedBrief.missingQuestions()
                        mapOf(
                            "ok" to true,
                            "plan_id" to plan.planId,
                            "phase" to plan.phase.id,
                            "pipeline" to plan.pipeline.label,
                            "missing_questions" to missing.joinToString(" | "),
                            "steps" to plan.steps.joinToString("; ") { "${it.title} (${it.acceptanceCriteria})" }
                        )
                    }
                    JarvisLiveProtocol.TOOL_GET_DIRECTOR_STATUS -> {
                        val plan = _state.value.directorPlan
                            ?: return@withTimeoutOrNull mapOf("ok" to true, "phase" to "idle", "message" to "No active director plan.")
                        mapOf(
                            "ok" to true,
                            "plan_id" to plan.planId,
                            "project" to plan.brief.projectName,
                            "pipeline" to plan.pipeline.label,
                            "phase" to plan.phase.id,
                            "approved" to plan.isApproved,
                            "active_task_id" to plan.activeTaskId,
                            "workers" to plan.assignedWorkers,
                            "steps" to "${plan.currentStepIndex}/${plan.steps.size}"
                        )
                    }
                    JarvisLiveProtocol.TOOL_STEER_ACTIVE_TURN -> {
                        val instruction = call.args["instruction"].orEmpty().trim()
                        if (instruction.isEmpty()) {
                            mapOf("ok" to false, "error" to "Empty steering instruction")
                        } else {
                            val plan = _state.value.directorPlan
                            val updatedPlan = plan?.copy(
                                steerHistory = (plan.steerHistory + instruction.take(140)).takeLast(12),
                                statusMessage = "Steered: ${instruction.take(80)}",
                                updatedAtMs = System.currentTimeMillis()
                            )
                            if (updatedPlan != null) persistDirectorPlan(updatedPlan)
                            toolHost.steerActiveTurn(instruction, updatedPlan)
                        }
                    }
                    JarvisLiveProtocol.TOOL_DISPATCH_PARALLEL_SUBAGENTS -> {
                        val rawTasks = call.args["tasks_csv"].orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }
                        val plan = _state.value.directorPlan
                        val totalRamMb = toolHost.getDeviceTotalRamMb()
                        val assignments = JarvisDirectorEngine.assignParallelSubagents(
                            rawTasks = rawTasks,
                            totalRamMb = totalRamMb,
                            projectSlug = plan?.brief?.projectName ?: currentRepoKey()
                        )
                        if (assignments.isEmpty()) {
                            mapOf("ok" to false, "error" to "Provide at least one non-empty task.")
                        } else {
                            val updatedPlan = plan?.copy(
                                assignedWorkers = assignments.size,
                                statusMessage = "Dispatched ${assignments.size} parallel workers",
                                updatedAtMs = System.currentTimeMillis()
                            )
                            if (updatedPlan != null) persistDirectorPlan(updatedPlan)
                            val res = toolHost.dispatchParallelSubagents(assignments, updatedPlan)
                            enqueueProactiveAlert(
                                JarvisAlertPriority.STEP,
                                "Dispatched ${assignments.size} isolated workers."
                            )
                            res + mapOf(
                                "worker_count" to assignments.size,
                                "max_allowed_for_ram" to JarvisDirectorEngine.maxWorkersForRamMb(totalRamMb),
                                "worktrees" to assignments.joinToString(", ") { it.worktreeBranch }
                            )
                        }
                    }

                    JarvisLiveProtocol.TOOL_REMEMBER_MEMORY -> {
                        val content = call.args["content"].orEmpty().trim()
                        val cat = JarvisMemoryCategory.fromId(call.args["category"])
                        val imp = call.args["importance"]?.toIntOrNull() ?: 3
                        val saved = addMemory(content, cat, imp, pinned = false, source = "jarvis")
                        if (saved != null) {
                            mapOf("ok" to true, "id" to saved.id, "category" to saved.category.label, "content" to saved.content)
                        } else {
                            mapOf("ok" to false, "error" to "Memory rejected (empty or contains a sensitive key/secret).")
                        }
                    }

                    JarvisLiveProtocol.TOOL_RECALL_MEMORY -> {
                        val q = call.args["query"].orEmpty().trim()
                        val matches = JarvisBrainEngine.searchMemories(_state.value.memories, q, limit = 6)
                        mapOf(
                            "ok" to true,
                            "count" to matches.size,
                            "memories" to if (matches.isEmpty()) {
                                "No matching memories found."
                            } else {
                                matches.joinToString("; ") { "(${it.category.label}) ${it.content}" }
                            }
                        )
                    }

                    JarvisLiveProtocol.TOOL_FORGET_MEMORY -> {
                        val q = call.args["query"].orEmpty().trim()
                        val (updated, removed) = JarvisBrainEngine.deleteMatchingQuery(_state.value.memories, q)
                        if (removed.isEmpty()) {
                            mapOf("ok" to false, "error" to "No memory matched '$q'.")
                        } else {
                            val db = database
                            if (db != null) {
                                removed.forEach { db.deleteMemory(it.id) }
                                _state.update { it.copy(memories = loadProjectScopedMemories()) }
                            } else {
                                persistMemories(updated)
                            }
                            logEvent("Memory forgotten by Jarvis")
                            mapOf("ok" to true, "removed" to removed.first().content)
                        }
                    }

                    else -> {
                        val hwAlias = JarvisHardwarePolicy.resolveAliasAction(call.name)
                        val lower = call.name.trim().lowercase(Locale.US)
                        when {
                            JarvisDirectToolRouter.isSystemStatsTool(call.name) -> toolHost.getSystemStats()
                            lower == "open_app" -> toolHost.launchApp(
                                (call.args["name"] ?: call.args["app_query"] ?: call.args["app"]).orEmpty().trim()
                            )
                            lower == "remember" -> {
                                val fact = (call.args["fact"] ?: call.args["content"]).orEmpty().trim()
                                val saved = addMemory(fact, JarvisMemoryCategory.FACT, 3, pinned = false, source = "jarvis")
                                if (saved != null) mapOf("ok" to true, "message" to "yaad rakh liya: ${saved.content}")
                                else mapOf("ok" to false, "error" to "Memory rejected (empty or secret).")
                            }
                            lower == "forget" -> {
                                val q = (call.args["about"] ?: call.args["query"]).orEmpty().trim()
                                val (updated, removed) = JarvisBrainEngine.deleteMatchingQuery(_state.value.memories, q)
                                if (removed.isEmpty()) mapOf("ok" to false, "error" to "No memory matched '$q'.")
                                else {
                                    val db = database
                                    if (db != null) {
                                        removed.forEach { db.deleteMemory(it.id) }
                                        _state.update { it.copy(memories = loadProjectScopedMemories()) }
                                    } else {
                                        persistMemories(updated)
                                    }
                                    mapOf("ok" to true, "message" to "bhool gaya: ${removed.first().content}")
                                }
                            }
                            lower == "list_memories" -> {
                                val mems = _state.value.memories
                                mapOf(
                                    "ok" to true,
                                    "count" to mems.size,
                                    "memories" to if (mems.isEmpty()) "Koi memory saved nahi hai." else mems.joinToString("; ") { it.content }
                                )
                            }
                            hwAlias != null -> toolHost.deviceControl(hwAlias, call.args)
                            else -> mapOf("ok" to false, "error" to "Unknown tool: ${call.name}")
                        }
                    }
                }
                } ?: mapOf("ok" to false, "error" to "Tool '${call.name}' timed out after 12s.")
            }.getOrElse { err ->
                mapOf(
                    "ok" to false,
                    "error" to JarvisLiveProtocol.redactApiKey(err.message ?: "Tool execution failed", activeApiKey)
                )
            }

            val chipOk = resultMap["ok"] == true
            val chipDetail = (
                resultMap["message"]
                    ?: resultMap["summary"]
                    ?: resultMap["error"]
                    ?: resultMap["status"]
                    ?: if (chipOk) "done" else "failed"
                ).toString().replace(Regex("""\s+"""), " ").trim().take(72)
            _state.update { st ->
                st.copy(
                    toolEvents = st.toolEvents.map { ev ->
                        if (ev.id == chipId) ev.copy(
                            resultText = chipDetail,
                            status = if (chipOk) JarvisToolChipStatus.SUCCESS else JarvisToolChipStatus.FAILED
                        ) else ev
                    }
                )
            }
            triggerMoodReaction(if (chipOk) JarvisFaceMood.HAPPY else JarvisFaceMood.ANGRY, holdMs = 2_600L)

            if (gen == generation.get() && sessionActive.get()) {
                sendToolResponse(webSocket, call.id, call.name, resultMap)
                resetIdleListeningState()
            }
        }
    }

    private fun scheduleResume(previousGen: Long, delayMs: Long? = null) {
        val supportsHandle = JarvisReconnectBackoff.supportsBidiResumptionHandle(_state.value.activeModel)
        val handle = if (supportsHandle) resumptionHandle?.takeIf { it.isNotBlank() } else null
        reconnectAttempts++
        val computedDelay = delayMs ?: JarvisReconnectBackoff.computeDelayMs(
            attempt = reconnectAttempts,
            jitterUnit = kotlin.random.Random.nextDouble()
        )
        val nextGen = generation.incrementAndGet()
        reconnectJob?.cancel()
        val oldSocket = activeSocket
        activeSocket = null
        runCatching { oldSocket?.close(1000, "resuming") }
        setupCompleted.set(false)
        val now = System.currentTimeMillis()
        _state.update {
            it.copy(
                connectionState = JarvisConnectionState.RESUMING,
                sessionResumedCount = it.sessionResumedCount + 1,
                pendingConfirmation = it.pendingConfirmation?.let { p ->
                    JarvisSafetyGate.resetForReconnect(p, now)
                },
                statusDetail = "Resuming in ${computedDelay}ms ($reconnectAttempts/${JarvisReconnectBackoff.MAX_ATTEMPTS})..."
            )
        }
        logEvent("Reconnect #$reconnectAttempts in ${computedDelay}ms (handle=${handle != null})")
        reconnectJob = scope.launch {
            delay(computedDelay)
            if (sessionActive.get() && generation.get() == nextGen) {
                openWebSocket(nextGen, handleToResume = handle, tier = activeSetupTier)
            }
        }
    }

    private fun failSession(message: String) {
        val safe = JarvisLiveProtocol.redactApiKey(message, activeApiKey)
        logEvent("Session error: $safe")
        sessionActive.set(false)
        setupCompleted.set(false)
        generation.incrementAndGet()
        isResumingPending = false
        reconnectJob?.cancel()
        reconnectJob = null
        timerJob?.cancel()
        timerJob = null
        val socket = activeSocket
        activeSocket = null
        runCatching { socket?.close(1000, "error") }
        audioEngine.stop()
        com.codegram.android.voice.JarvisVisionService.stop(appContext)
        screenVisionEngine.onDisconnected()
        audioStartedForGen = -1L
        activeAudioTurnId = 0L
        pendingDrainTurnId = 0L

        _state.update {
            it.copy(
                connectionState = JarvisConnectionState.ERROR,
                surfaceMode = JarvisSurfaceMode.HIDDEN,
                pendingConfirmation = null,
                pendingAlertsCount = 0,
                errorMessage = safe,
                statusDetail = "Disconnected",
                micRms = 0f,
                outputRms = 0f,
                activeToolLabel = "",
                idleSecondsRemaining = null,
                diagnostics = it.diagnostics.copy(
                    setupCompleted = false
                )
            )
        }
        persistActiveVoiceSession(forceSummary = true)
        alertQueue.clear()
        lifecycleCallbacks?.onSessionActiveChanged(false, false, "Error")
    }

    private fun startTimerLoop() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive && sessionActive.get()) {
                val now = System.currentTimeMillis()
                val elapsed = ((now - startedAtMs) / 1000L).toInt().coerceAtLeast(0)
                val limit = settings.jarvisIdleTimeout.timeoutSeconds
                val remaining = if (limit > 0) {
                    (limit - ((now - lastActivityAtMs) / 1000L).toInt()).coerceAtLeast(0)
                } else {
                    null
                }
                val snap = _state.value
                snap.pendingConfirmation?.let { pending ->
                    if (JarvisSafetyGate.isExpired(pending, now)) {
                        denyPendingConfirmation("Confirmation expired after 60 seconds. Please ask again.")
                    }
                }
                val readyAlert = if (setupCompleted.get() && snap.brainConfig.proactiveAlerts) {
                    val isSpeaking = snap.connectionState == JarvisConnectionState.SPEAKING || snap.outputRms > 0.04f
                    val isMidTurn = snap.connectionState in setOf(
                        JarvisConnectionState.THINKING,
                        JarvisConnectionState.TOOL_RUNNING,
                        JarvisConnectionState.RESUMING
                    ) || snap.pendingConfirmation != null
                    alertQueue.pollNextIfReady(isSpeaking, isMidTurn, now)
                } else {
                    null
                }
                if (readyAlert != null) {
                    val ws = activeSocket
                    if (ws != null) {
                        val prompt = "Give one very short calm spoken update (under 14 words, no markdown): ${readyAlert.message}"
                        runCatching { ws.send(JarvisLiveProtocol.buildTextTurnMessage(prompt)) }
                        logEvent("Proactive alert spoken (${readyAlert.priority.name})")
                    }
                }
                _state.update {
                    val resolvedMood = JarvisEmotionClassifier.resolveMood(
                        connectionState = it.connectionState,
                        visionState = it.visionState,
                        isMuted = it.isMuted,
                        reactionMood = reactionMood,
                        reactionExpiresAtMs = reactionExpiresAtMs,
                        nowMs = now
                    )
                    it.copy(
                        elapsedSeconds = elapsed,
                        idleSecondsRemaining = remaining,
                        pendingAlertsCount = alertQueue.pendingCount(),
                        faceMood = resolvedMood
                    )
                }
                if (remaining != null && remaining <= 0) {
                    stopSession(keepTranscripts = true)
                    logEvent("Auto-paused after idle timeout")
                    _state.update {
                        it.copy(statusDetail = "Paused after idle timeout to save API usage")
                    }
                    break
                }
                delay(1000L)
            }
        }
    }

    private fun touchActivity() {
        lastActivityAtMs = System.currentTimeMillis()
    }

    private fun logEvent(message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "[$ts] ${JarvisLiveProtocol.redactApiKey(message, activeApiKey)}"
        _state.update { current ->
            val updated = (current.diagnostics.eventLog + line).takeLast(MAX_EVENT_LOG)
            current.copy(diagnostics = current.diagnostics.copy(eventLog = updated))
        }
    }

    private fun appendTranscriptChunk(isUser: Boolean, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        _state.update { current ->
            val list = current.transcripts.toMutableList()
            val activeId = if (isUser) activeUserTurnId else activeJarvisTurnId
            val idx = if (activeId != null) list.indexOfLast { it.id == activeId } else -1
            if (idx >= 0 && !list[idx].isFinal) {
                val existing = list[idx]
                val merged = JarvisBrainEngine.mergeTranscriptOverlap(existing.text, clean)
                list[idx] = existing.copy(text = merged)
            } else {
                val newId = UUID.randomUUID().toString()
                if (isUser) activeUserTurnId = newId else activeJarvisTurnId = newId
                list += JarvisTranscriptEntry(id = newId, isUser = isUser, text = clean, isFinal = false)
            }
            val capped = if (list.size > MAX_TRANSCRIPTS) list.takeLast(MAX_TRANSCRIPTS) else list
            current.copy(transcripts = capped)
        }
    }

    private fun finalizeActiveTurnTranscript(isUser: Boolean) {
        val id = (if (isUser) activeUserTurnId else activeJarvisTurnId) ?: return
        if (isUser) activeUserTurnId = null else activeJarvisTurnId = null
        _state.update { current ->
            val updated = current.transcripts.map {
                if (it.id == id) it.copy(isFinal = true) else it
            }
            current.copy(transcripts = updated)
        }
        turnsSinceLastSummary++
        persistActiveVoiceSession(forceSummary = false)
    }

    private suspend fun probeSingleModel(apiKey: String, model: JarvisLiveModel): JarvisModelProbeResult =
        withContext(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            runCatching {
                val url = "${JarvisLiveProtocol.MODELS_BASE_URL}/${model.modelId}?key=$apiKey"
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "CodeGram-Android")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                    val body = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        JarvisModelProbeResult(
                            model = model,
                            reachable = true,
                            httpCode = resp.code,
                            latencyMs = latency,
                            detail = "Available on your key"
                        )
                    } else {
                        val apiErr = runCatching {
                            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty()
                        }.getOrDefault("")
                        JarvisModelProbeResult(
                            model = model,
                            reachable = false,
                            httpCode = resp.code,
                            latencyMs = latency,
                            detail = JarvisLiveProtocol.redactApiKey(
                                apiErr.take(90).ifBlank { "HTTP ${resp.code}" },
                                apiKey
                            )
                        )
                    }
                }
            }.getOrElse { err ->
                JarvisModelProbeResult(
                    model = model,
                    reachable = false,
                    latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                    detail = JarvisLiveProtocol.redactApiKey(err.message?.take(90) ?: "Network error", apiKey)
                )
            }
        }

    private suspend fun sendStartupBriefingAndQuotaCheck(webSocket: WebSocket) {
        val status = runCatching { toolHost.getAppStatus() }.getOrDefault(emptyMap())
        val build = runCatching { toolHost.runBuildCheck() }.getOrDefault(emptyMap())
        val accounts = runCatching { toolHost.compareAccountsQuota() }.getOrDefault(emptyMap())
        val briefing = JarvisQuotaAutopilot.buildStartupBriefing(
            repo = status["repo"]?.toString().orEmpty(),
            branch = status["branch"]?.toString().orEmpty(),
            savedAccountsCount = (accounts["count"] as? Int) ?: (status["saved_account_count"] as? Int) ?: 0,
            activeAccount = status["active_account"]?.toString().orEmpty(),
            quotaSummary = status["quota_summary"]?.toString().orEmpty(),
            ciStatus = build["active_ci_status"]?.toString().orEmpty()
        )
        val weeklyPct = accounts["active_weekly_pct"] as? Int
        val fiveHourPct = accounts["active_5h_pct"] as? Int
        val healthyInactive = (accounts["healthy_inactive_count"] as? Int) ?: 0
        val turnRunning = status["is_turn_running"] == true
        val offerSwitch = _state.value.brainConfig.lowQuotaAutopilotEnabled &&
            !lowQuotaOfferedThisSession && !turnRunning && healthyInactive > 0 && (
            (weeklyPct != null && weeklyPct <= _state.value.brainConfig.lowQuotaThresholdPct) ||
                (fiveHourPct != null && fiveHourPct <= _state.value.brainConfig.lowQuotaThresholdPct)
            )
        if (offerSwitch) {
            lowQuotaOfferedThisSession = true
        }
        val prompt = buildString {
            append("Give a crisp 1-sentence startup status greeting using ONLY these exact live facts: ")
            append(briefing)
            if (offerSwitch) {
                val bestBackup = accounts["recommended_backup"]?.toString().orEmpty().ifBlank { "a backup account" }
                append(" Also mention quota is low and ask if the user wants to switch to $bestBackup.")
            }
        }
        runCatching { webSocket.send(JarvisLiveProtocol.buildTextTurnMessage(prompt)) }
        logEvent("Startup briefing sent (lowQuotaOffer=$offerSwitch)")
    }

    private fun dispatchFastPathAction(gen: Long, webSocket: WebSocket, action: JarvisFastPathAction) {
        logEvent("FastPath triggered: ${action::class.simpleName}")
        scope.launch {
            val factSummary: String = runCatching {
                when (action) {
                    JarvisFastPathAction.ListAccounts -> {
                        val res = toolHost.listSavedAccounts()
                        "Saved accounts (${res["count"] ?: 0}): ${res["accounts"] ?: "none"}"
                    }
                    JarvisFastPathAction.CompareAccountsQuota -> {
                        val res = toolHost.compareAccountsQuota()
                        "Account quota comparison: ${res["summary"] ?: res["error"] ?: "unavailable"}"
                    }
                    JarvisFastPathAction.CheckQuota -> {
                        val st = toolHost.getAppStatus()
                        "Current quota for ${st["active_account"]}: ${st["quota_summary"]}. Saved accounts: ${st["saved_account_count"]}."
                    }
                    is JarvisFastPathAction.SwitchAccount -> {
                        val pending = JarvisPendingConfirmation(
                            id = "jc_${UUID.randomUUID().toString().take(8)}",
                            toolCallId = "fast_${System.currentTimeMillis()}",
                            toolName = JarvisLiveProtocol.TOOL_SWITCH_ACCOUNT,
                            actionType = "account_switch",
                            title = "Switch Saved Account?",
                            detail = action.query,
                            target = action.query,
                            args = mapOf("account_query" to action.query),
                            requiresOnScreenTapOnly = false
                        )
                        _state.update {
                            it.copy(
                                pendingConfirmation = pending,
                                activeToolLabel = "Waiting for voice approval",
                                statusDetail = "Confirm account switch by voice (60s)"
                            )
                        }
                        "Ask the user briefly in your own natural Hinglish words whether to switch to the '${action.query}' account, then call resolve_pending_confirmation based on their answer."
                    }
                    is JarvisFastPathAction.OpenScreen -> {
                        val res = toolHost.openScreen(action.screen)
                        if (res["ok"] == true) "Opened ${res["screen"]} screen." else "Failed: ${res["error"]}"
                    }
                    JarvisFastPathAction.BuildStatus -> {
                        val res = toolHost.runBuildCheck()
                        "Build status: CI=${res["active_ci_status"] ?: res["ci_status"]}, running=${res["is_generating"] ?: res["is_build_running"]}, APKs=${res["detected_apks"]}"
                    }
                    JarvisFastPathAction.GitSummary -> {
                        val res = toolHost.narrateGitDiff(null)
                        if (res["ok"] == true) res["summary"]?.toString().orEmpty() else "Git error: ${res["error"]}"
                    }
                    JarvisFastPathAction.SystemStats -> {
                        val res = toolHost.getSystemStats()
                        "Device ${res["manufacturer"]} ${res["model"]} (Android ${res["androidVersion"]} / API ${res["sdkInt"]}, ABI=${res["supportedAbis"]}), " +
                            "Battery ${res["battery"]} (charging=${res["isCharging"]}, plugged=${res["pluggedType"]}, temp=${res["battery_temp"]}, voltage=${res["voltageMv"]}mV, thermal=${res["thermalStatus"]}), " +
                            "RAM used ${res["ramUsedMb"]}MB/${res["ramTotalMb"]}MB (${res["ramUsedPercent"]}%, free=${res["ramAvailableMb"]}MB, lowMem=${res["isLowMemory"]}), " +
                            "Storage free ${res["storage_free"]} / used ${res["storageUsedGb"]}GB / total ${res["storage_total"]}, " +
                            "Swap ${res["swap_zram"]}, LoadAvg=${res["loadAvg"]}."
                    }
                    JarvisFastPathAction.StopActiveTurn -> {
                        toolHost.stopActiveTurn()
                        "Stopped active agy turn."
                    }
                    JarvisFastPathAction.MasterPromptSheet -> "Opened Master Prompt bottom sheet."
                }
            }.getOrElse { err ->
                "Action error: ${JarvisLiveProtocol.redactApiKey(err.message ?: "failed", activeApiKey)}"
            }
            if (gen == generation.get() && sessionActive.get()) {
                val safe = JarvisToolOutputSanitizer.redactAndTruncate(factSummary, 700)
                val msg = if (action is JarvisFastPathAction.SwitchAccount) safe else "Report this exact live result concisely in one sentence (no guessing): $safe"
                runCatching { webSocket.send(JarvisLiveProtocol.buildTextTurnMessage(msg)) }
            }
        }
    }

    companion object {
        private const val MAX_RESUME_ATTEMPTS = 3
        private const val MAX_TRANSCRIPTS = 60
        private const val MAX_EVENT_LOG = 30
        private const val MASTER_PROMPT_REOPEN_COOLDOWN_MS = 15_000L
        private const val FAST_PATH_COOLDOWN_MS = 3_000L
    }
}
