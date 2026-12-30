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
import org.json.JSONObject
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
}

/**
 * Full-duplex Gemini Live API controller for Jarvis (`BidiGenerateContent`).
 * Completely separate from `GeminiTranscribeClient` (dictation) and uses ZERO Android `TextToSpeech`.
 */
class JarvisLiveController(
    context: Context,
    private val settings: SettingsStore,
    private val toolHost: JarvisToolHost,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // keep live WebSocket open
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
) {
    private val audioEngine = JarvisAudioEngine(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(
        JarvisLiveUiState(
            activeModel = settings.jarvisLiveModel,
            activeVoice = settings.jarvisVoicePreset,
            thinkingLevel = settings.jarvisThinkingLevel,
            languageMode = settings.voiceLanguageMode,
            idleTimeout = settings.jarvisIdleTimeout
        )
    )
    val state: StateFlow<JarvisLiveUiState> = _state.asStateFlow()

    private val sessionActive = AtomicBoolean(false)
    private val generation = AtomicLong(0L)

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
    private var isResumingPending: Boolean = false
    @Volatile
    private var activeUserTurnId: String? = null
    @Volatile
    private var activeJarvisTurnId: String? = null
    @Volatile
    private var audioStartedForGen: Long = -1L

    private var timerJob: Job? = null
    private var reconnectJob: Job? = null

    fun syncPreferences() {
        _state.update {
            it.copy(
                activeModel = settings.jarvisLiveModel,
                activeVoice = settings.jarvisVoicePreset,
                thinkingLevel = settings.jarvisThinkingLevel,
                languageMode = settings.voiceLanguageMode,
                idleTimeout = settings.jarvisIdleTimeout
            )
        }
    }

    fun selectModel(model: JarvisLiveModel) {
        settings.jarvisLiveModel = model
        _state.update { it.copy(activeModel = model) }
        if (sessionActive.get()) {
            resumptionHandle = null
            reconnectFresh()
        }
    }

    fun selectVoice(voice: JarvisVoicePreset) {
        settings.jarvisVoicePreset = voice
        _state.update { it.copy(activeVoice = voice) }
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
                    errorMessage = "Save a Gemini API key in Voice Settings to start Jarvis Live.",
                    statusDetail = "No Android TTS fallback is used."
                )
            }
            return
        }

        stopSession(keepTranscripts = false)
        activeApiKey = key
        resumptionHandle = null
        reconnectAttempts = 0
        isResumingPending = false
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
                idleSecondsRemaining = it.idleTimeout.timeoutSeconds.takeIf { s -> s > 0 }
            )
        }
        startTimerLoop(gen)
        openWebSocket(gen, handleToResume = null)
    }

    fun stopSession(keepTranscripts: Boolean = true) {
        sessionActive.set(false)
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
        audioStartedForGen = -1L
        activeUserTurnId = null
        activeJarvisTurnId = null
        resumptionHandle = null

        _state.update {
            it.copy(
                connectionState = JarvisConnectionState.IDLE,
                micRms = 0f,
                outputRms = 0f,
                activeToolLabel = "",
                statusDetail = "",
                idleSecondsRemaining = null,
                transcripts = if (keepTranscripts) it.transcripts else emptyList()
            )
        }
    }

    fun toggleMute() {
        val next = !_state.value.isMuted
        audioEngine.setMuted(next)
        _state.update { it.copy(isMuted = next, micRms = if (next) 0f else it.micRms) }
    }

    fun interruptSpeaking() {
        audioEngine.flushPlayback()
        touchActivity()
        if (sessionActive.get()) {
            _state.update {
                it.copy(
                    connectionState = JarvisConnectionState.LISTENING,
                    outputRms = 0f,
                    statusDetail = "Listening"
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
        scope.launch {
            val results = JarvisLiveModel.entries.map { model ->
                async { probeSingleModel(key, model) }
            }.awaitAll()
            _state.update {
                it.copy(
                    isProbingModels = false,
                    modelProbes = results.associateBy { r -> r.model }
                )
            }
        }
    }

    fun clearErrorAndRetry() {
        startSession()
    }

    fun destroy() {
        stopSession(keepTranscripts = false)
    }

    private fun reconnectFresh() {
        if (!sessionActive.get()) return
        val gen = generation.incrementAndGet()
        reconnectJob?.cancel()
        val oldSocket = activeSocket
        activeSocket = null
        runCatching { oldSocket?.close(1000, "config_change") }
        _state.update {
            it.copy(
                connectionState = JarvisConnectionState.RESUMING,
                statusDetail = "Switching to ${it.activeModel.modelId}..."
            )
        }
        openWebSocket(gen, handleToResume = null)
    }

    private fun openWebSocket(gen: Long, handleToResume: String?) {
        val key = activeApiKey
        if (key.isEmpty() || !sessionActive.get() || gen != generation.get()) return

        val snap = _state.value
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
                    val setup = JarvisLiveProtocol.buildSetupPayload(
                        model = snap.activeModel,
                        voice = snap.activeVoice,
                        languageMode = snap.languageMode,
                        thinkingLevel = snap.thinkingLevel,
                        resumptionHandle = handleToResume,
                        customPersonaNote = settings.activeCustomInstructions()
                    )
                    webSocket.send(setup)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (gen != generation.get() || !sessionActive.get()) return
                    handleServerFrame(gen, webSocket, text)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, null)
                    if (gen != generation.get() || !sessionActive.get()) return
                    val cleanReason = JarvisLiveProtocol.redactApiKey(reason, activeApiKey)
                    if (isResumingPending && !resumptionHandle.isNullOrBlank()) {
                        scheduleResume(gen)
                    } else if (code != 1000 && !resumptionHandle.isNullOrBlank() && reconnectAttempts < MAX_RESUME_ATTEMPTS) {
                        scheduleResume(gen)
                    } else {
                        failSession("Live session closed ($code): ${cleanReason.ifBlank { "disconnected" }}")
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (gen != generation.get() || !sessionActive.get()) return
                    val codePart = response?.code?.let { "HTTP $it: " }.orEmpty()
                    val msg = JarvisLiveProtocol.redactApiKey(
                        "${codePart}${t.message?.take(120) ?: "connection failed"}",
                        activeApiKey
                    )
                    if (!resumptionHandle.isNullOrBlank() && reconnectAttempts < MAX_RESUME_ATTEMPTS) {
                        scheduleResume(gen)
                    } else {
                        failSession(msg)
                    }
                }
            }
        )
        activeSocket = ws
    }

    private fun handleServerFrame(gen: Long, webSocket: WebSocket, rawJson: String) {
        val events = JarvisLiveProtocol.parseServerFrame(rawJson)
        for (event in events) {
            when (event) {
                is JarvisServerEvent.Error -> {
                    val safe = JarvisLiveProtocol.redactApiKey(event.message, activeApiKey)
                    failSession(safe)
                    return
                }

                JarvisServerEvent.SetupComplete -> {
                    reconnectAttempts = 0
                    isResumingPending = false
                    touchActivity()
                    ensureAudioEngineStarted(gen)
                    _state.update {
                        it.copy(
                            connectionState = JarvisConnectionState.LISTENING,
                            statusDetail = "Listening · ${it.activeModel.displayName}",
                            errorMessage = ""
                        )
                    }
                }

                is JarvisServerEvent.ResumptionUpdate -> {
                    if (event.resumable || event.newHandle.isNotBlank()) {
                        resumptionHandle = event.newHandle
                    }
                }

                is JarvisServerEvent.GoAway -> {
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
                    audioEngine.enqueuePlaybackBase64(event.base64Pcm24k)
                    if (_state.value.connectionState != JarvisConnectionState.SPEAKING) {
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
                    appendTranscriptChunk(isUser = true, text = event.text)
                }

                is JarvisServerEvent.OutputTranscript -> {
                    touchActivity()
                    appendTranscriptChunk(isUser = false, text = event.text)
                }

                JarvisServerEvent.Interrupted -> {
                    audioEngine.flushPlayback()
                    finalizeActiveTurnTranscript(isUser = false)
                    touchActivity()
                    _state.update {
                        it.copy(
                            connectionState = JarvisConnectionState.LISTENING,
                            outputRms = 0f,
                            statusDetail = "Listening"
                        )
                    }
                }

                JarvisServerEvent.TurnComplete -> {
                    finalizeActiveTurnTranscript(isUser = true)
                    finalizeActiveTurnTranscript(isUser = false)
                    touchActivity()
                    if (_state.value.activeToolLabel.isBlank()) {
                        _state.update {
                            it.copy(
                                connectionState = JarvisConnectionState.LISTENING,
                                statusDetail = "Listening"
                            )
                        }
                    }
                }

                is JarvisServerEvent.ToolCalls -> {
                    touchActivity()
                    event.calls.forEach { call ->
                        dispatchToolCall(gen, webSocket, call)
                    }
                }
            }
        }
    }

    private fun ensureAudioEngineStarted(gen: Long) {
        if (audioStartedForGen == gen) return
        audioStartedForGen = gen
        val ok = audioEngine.start(
            onMicChunkBase64 = { b64 ->
                if (!sessionActive.get()) return@start
                val ws = activeSocket ?: return@start
                ws.send(JarvisLiveProtocol.buildRealtimeAudioMessage(b64))
            },
            onMicRms = { rms ->
                if (!sessionActive.get()) return@start
                if (rms > 0.14f) touchActivity()
                _state.update { it.copy(micRms = rms) }
            },
            onOutputRms = { rms ->
                if (!sessionActive.get()) return@start
                _state.update { it.copy(outputRms = rms) }
            },
            onError = { err ->
                if (sessionActive.get()) {
                    failSession(err)
                }
            }
        )
        if (!ok && sessionActive.get() && gen == generation.get()) {
            audioStartedForGen = -1L
        }
    }

    private fun dispatchToolCall(gen: Long, webSocket: WebSocket, call: JarvisToolCall) {
        _state.update {
            it.copy(
                connectionState = JarvisConnectionState.TOOL_RUNNING,
                activeToolLabel = call.name.replace('_', ' '),
                statusDetail = "Running ${call.name}..."
            )
        }
        scope.launch {
            val resultMap: Map<String, Any?> = runCatching {
                when (call.name) {
                    JarvisLiveProtocol.TOOL_SEND_TO_AGY -> {
                        val prompt = call.args["prompt"].orEmpty().trim()
                        val mode = JarvisToolPolicy.parseSessionMode(call.args["mode"])
                        if (prompt.isEmpty()) {
                            mapOf("ok" to false, "error" to "Empty prompt")
                        } else {
                            toolHost.sendToAgy(prompt, mode)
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

                    else -> mapOf("ok" to false, "error" to "Unknown tool: ${call.name}")
                }
            }.getOrElse { err ->
                mapOf(
                    "ok" to false,
                    "error" to JarvisLiveProtocol.redactApiKey(err.message ?: "Tool execution failed", activeApiKey)
                )
            }

            if (gen == generation.get() && sessionActive.get()) {
                val msg = JarvisLiveProtocol.buildToolResponseMessage(call.id, call.name, resultMap)
                runCatching { webSocket.send(msg) }
                _state.update {
                    it.copy(
                        activeToolLabel = "",
                        connectionState = if (it.outputRms > 0.02f) {
                            JarvisConnectionState.SPEAKING
                        } else {
                            JarvisConnectionState.LISTENING
                        },
                        statusDetail = "Listening"
                    )
                }
            }
        }
    }

    private fun scheduleResume(previousGen: Long, delayMs: Long = 800L) {
        val handle = resumptionHandle?.takeIf { it.isNotBlank() } ?: return
        reconnectAttempts++
        val nextGen = generation.incrementAndGet()
        reconnectJob?.cancel()
        val oldSocket = activeSocket
        activeSocket = null
        runCatching { oldSocket?.close(1000, "resuming") }
        _state.update {
            it.copy(
                connectionState = JarvisConnectionState.RESUMING,
                sessionResumedCount = it.sessionResumedCount + 1,
                statusDetail = "Resuming session ($reconnectAttempts/$MAX_RESUME_ATTEMPTS)..."
            )
        }
        reconnectJob = scope.launch {
            delay(delayMs)
            if (sessionActive.get() && generation.get() == nextGen) {
                audioStartedForGen = nextGen
                openWebSocket(nextGen, handleToResume = handle)
            }
        }
    }

    private fun failSession(message: String) {
        val safe = JarvisLiveProtocol.redactApiKey(message, activeApiKey)
        sessionActive.set(false)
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
        audioStartedForGen = -1L

        _state.update {
            it.copy(
                connectionState = JarvisConnectionState.ERROR,
                errorMessage = safe,
                statusDetail = "Disconnected",
                micRms = 0f,
                outputRms = 0f,
                activeToolLabel = "",
                idleSecondsRemaining = null
            )
        }
    }

    private fun startTimerLoop(initialGen: Long) {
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
                _state.update {
                    it.copy(elapsedSeconds = elapsed, idleSecondsRemaining = remaining)
                }
                if (remaining != null && remaining <= 0) {
                    stopSession(keepTranscripts = true)
                    _state.update {
                        it.copy(
                            statusDetail = "Paused after idle timeout to save API usage"
                        )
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

    private fun appendTranscriptChunk(isUser: Boolean, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        _state.update { current ->
            val list = current.transcripts.toMutableList()
            val activeId = if (isUser) activeUserTurnId else activeJarvisTurnId
            val idx = if (activeId != null) list.indexOfLast { it.id == activeId } else -1
            if (idx >= 0 && !list[idx].isFinal) {
                val existing = list[idx]
                val merged = if (existing.text.endsWith(clean)) {
                    existing.text
                } else {
                    "${existing.text} $clean".replace(Regex("\\s+"), " ").trim()
                }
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

    companion object {
        private const val MAX_RESUME_ATTEMPTS = 3
        private const val MAX_TRANSCRIPTS = 60
    }
}
