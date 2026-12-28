package com.codegram.android.runtime

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.codegram.android.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

data class LiveVoiceState(
    val isListening: Boolean = false,
    val isTranscribing: Boolean = false,
    val activeEngine: VoiceEngineType = VoiceEngineType.DEVICE_SPEECH,
    val languageMode: VoiceLanguageMode = VoiceLanguageMode.AUTO,
    val statusLabel: String = "",
    val preVoiceDraft: String = "",
    val committedText: String = "",
    val livePartialText: String = "",
    val normalizedRms: Float = 0f,
    val elapsedSeconds: Int = 0,
    val errorMessage: String? = null
) {
    val combinedSpokenText: String
        get() = LiveVoiceTranscriptMerger.combineFullTranscript("", committedText, livePartialText)

    val combinedFullText: String
        get() = LiveVoiceTranscriptMerger.combineFullTranscript(preVoiceDraft, committedText, livePartialText)
}

/**
 * Pure JVM-testable PCM RMS math, elapsed timer formatting, and duplicate-free
 * transcript stitching.
 */
object LiveVoiceTranscriptMerger {
    const val SAMPLE_RATE_HZ = 16_000
    private const val RMS_MIN_DB = -2f
    private const val RMS_MAX_DB = 10f

    fun normalizeRms(rmsdB: Float): Float {
        if (rmsdB.isNaN()) return 0f
        return ((rmsdB - RMS_MIN_DB) / (RMS_MAX_DB - RMS_MIN_DB)).coerceIn(0f, 1f)
    }

    fun computePcmRms(samples: ShortArray, length: Int = samples.size): Float {
        if (length <= 0 || samples.isEmpty()) return 0f
        val count = length.coerceAtMost(samples.size)
        var sumSq = 0.0
        for (i in 0 until count) {
            val v = samples[i].toDouble() / 32768.0
            sumSq += v * v
        }
        val rms = sqrt(sumSq / count)
        return (rms * 4.5).toFloat().coerceIn(0f, 1f)
    }

    fun computePcmRmsFromBytes(pcmBytes: ByteArray, bytesRead: Int = pcmBytes.size): Float {
        val usable = (bytesRead.coerceAtMost(pcmBytes.size)) / 2
        if (usable <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until usable) {
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort()
            val v = sample.toDouble() / 32768.0
            sumSq += v * v
        }
        val rms = sqrt(sumSq / usable)
        return (rms * 4.5).toFloat().coerceIn(0f, 1f)
    }

    fun smoothRms(previous: Float, target: Float, alpha: Float = 0.28f): Float {
        val a = alpha.coerceIn(0.05f, 1f)
        return (previous + (target.coerceIn(0f, 1f) - previous) * a).coerceIn(0f, 1f)
    }

    fun stitchSegment(committed: String, finalSegment: String): String {
        val base = committed.trim().replace(Regex("\\s+"), " ")
        val incoming = finalSegment.trim().replace(Regex("\\s+"), " ")
        if (incoming.isEmpty()) return base
        if (base.isEmpty()) return incoming

        val baseWords = base.split(' ')
        val inWords = incoming.split(' ')
        val maxOverlap = minOf(6, baseWords.size, inWords.size)
        var overlap = 0
        for (len in maxOverlap downTo 1) {
            val tail = baseWords.takeLast(len)
            val head = inWords.take(len)
            val matches = tail.indices.all { i ->
                tail[i].equals(head[i], ignoreCase = true)
            }
            if (matches) {
                overlap = len
                break
            }
        }
        val remainder = inWords.drop(overlap)
        return if (remainder.isEmpty()) base else "$base ${remainder.joinToString(" ")}"
    }

    fun combineFullTranscript(preVoiceDraft: String, committed: String, partial: String = ""): String {
        val spoken = stitchSegment(committed, partial)
        val draft = preVoiceDraft.trimEnd()
        return when {
            draft.isEmpty() -> spoken
            spoken.isEmpty() -> draft
            else -> "$draft $spoken"
        }
    }

    fun formatElapsed(seconds: Int): String {
        val s = seconds.coerceAtLeast(0)
        return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
    }
}

/**
 * Pure JVM-testable session state controller guarding against stale transcript leakage
 * and concurrent updates between the elapsed timer and active capture engine.
 */
class LiveVoiceSessionController(
    initialEngine: VoiceEngineType = VoiceEngineType.DEVICE_SPEECH,
    initialLanguageMode: VoiceLanguageMode = VoiceLanguageMode.AUTO
) {
    private val generationCounter = AtomicLong(0L)
    private val _state = MutableStateFlow(
        LiveVoiceState(activeEngine = initialEngine, languageMode = initialLanguageMode)
    )
    val state: StateFlow<LiveVoiceState> = _state.asStateFlow()

    val currentGeneration: Long
        get() = generationCounter.get()

    fun beginSession(
        initialDraft: String,
        engine: VoiceEngineType,
        languageMode: VoiceLanguageMode
    ): Long {
        val gen = generationCounter.incrementAndGet()
        _state.value = LiveVoiceState(
            isListening = true,
            isTranscribing = false,
            activeEngine = engine,
            languageMode = languageMode,
            statusLabel = "Listening (${engine.shortLabel})",
            preVoiceDraft = initialDraft,
            committedText = "",
            livePartialText = "",
            normalizedRms = 0f,
            elapsedSeconds = 0,
            errorMessage = null
        )
        return gen
    }

    fun setTranscribing(gen: Long, statusLabel: String) {
        _state.update { cur ->
            if (gen != generationCounter.get()) return@update cur
            cur.copy(
                isListening = true,
                isTranscribing = true,
                statusLabel = statusLabel,
                normalizedRms = 0f
            )
        }
    }

    fun updatePartial(gen: Long, partialText: String) {
        val clean = partialText.trim().replace(Regex("\\s+"), " ")
        _state.update { cur ->
            if (gen != generationCounter.get() || !cur.isListening) return@update cur
            cur.copy(livePartialText = clean)
        }
    }

    fun syncPreferences(engine: VoiceEngineType, languageMode: VoiceLanguageMode) {
        _state.update { cur ->
            if (cur.isListening || cur.isTranscribing) cur
            else cur.copy(activeEngine = engine, languageMode = languageMode)
        }
    }

    fun updateElapsed(gen: Long, elapsedSeconds: Int) {
        val safeSecs = elapsedSeconds.coerceAtLeast(0)
        _state.update { cur ->
            if (gen != generationCounter.get() || !cur.isListening || cur.isTranscribing) return@update cur
            if (cur.elapsedSeconds == safeSecs) return@update cur
            cur.copy(elapsedSeconds = safeSecs)
        }
    }

    fun updateRms(gen: Long, targetRms: Float) {
        _state.update { cur ->
            if (gen != generationCounter.get() || !cur.isListening || cur.isTranscribing) return@update cur
            cur.copy(normalizedRms = LiveVoiceTranscriptMerger.smoothRms(cur.normalizedRms, targetRms))
        }
    }

    fun failSession(gen: Long, message: String): Boolean {
        if (!generationCounter.compareAndSet(gen, gen + 1L)) return false
        _state.update { cur ->
            freshIdleState(cur.activeEngine, cur.languageMode).copy(errorMessage = message)
        }
        return true
    }

    fun cancel(engine: VoiceEngineType, languageMode: VoiceLanguageMode): String {
        val restored = _state.value.preVoiceDraft
        generationCounter.incrementAndGet()
        _state.value = freshIdleState(engine, languageMode)
        return restored
    }

    fun completeWithTranscript(
        gen: Long,
        engine: VoiceEngineType,
        languageMode: VoiceLanguageMode,
        transcript: String
    ): String {
        val snapshot = _state.value
        val combined = LiveVoiceTranscriptMerger.combineFullTranscript(
            preVoiceDraft = snapshot.preVoiceDraft,
            committed = transcript,
            partial = ""
        )
        if (gen == generationCounter.get()) {
            generationCounter.incrementAndGet()
            _state.value = freshIdleState(engine, languageMode)
        }
        return combined
    }

    fun reset(engine: VoiceEngineType, languageMode: VoiceLanguageMode) {
        generationCounter.incrementAndGet()
        _state.value = freshIdleState(engine, languageMode)
    }

    private fun freshIdleState(
        engine: VoiceEngineType,
        languageMode: VoiceLanguageMode
    ): LiveVoiceState = LiveVoiceState(
        isListening = false,
        isTranscribing = false,
        activeEngine = engine,
        languageMode = languageMode,
        statusLabel = "",
        preVoiceDraft = "",
        committedText = "",
        livePartialText = "",
        normalizedRms = 0f,
        elapsedSeconds = 0,
        errorMessage = null
    )
}

/**
 * Multi-engine voice transcription runtime:
 * 1. Android SpeechRecognizer (default when no cloud key is set; uses phone speech service, may use internet)
 * 2. Groq Whisper Large v3 Turbo (`whisper-large-v3-turbo`, BYOK, silent 16 kHz AudioRecord)
 * 3. Gemini Transcribe (`gemini-3.5-transcribe-live` / `gemini-transcribe-live-1`, BYOK, silent 16 kHz AudioRecord)
 *
 * Offline whisper.cpp has been removed. Leftover `filesDir/whisper_models` files are cleaned up
 * once off the main thread. Never records with AudioRecord while SpeechRecognizer is active.
 */
class LiveVoiceTranscriber(
    context: Context,
    private val settings: SettingsStore,
    private val speechClient: DeviceSpeechClient = AndroidDeviceSpeechClient(context),
    private val onFatalError: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val groqClient = GroqWhisperClient()
    private val geminiClient = GeminiTranscribeClient()

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val timerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val controller = LiveVoiceSessionController(
        initialEngine = resolveActiveEngine().engine,
        initialLanguageMode = settings.voiceLanguageMode
    )
    val state: StateFlow<LiveVoiceState> = controller.state

    private val _connectionTestResult = MutableStateFlow<VoiceConnectionTestResult?>(null)
    val connectionTestResult: StateFlow<VoiceConnectionTestResult?> = _connectionTestResult.asStateFlow()

    private val _isTestingConnection = MutableStateFlow(false)
    val isTestingConnection: StateFlow<Boolean> = _isTestingConnection.asStateFlow()

    private val _micTestState = MutableStateFlow(VoiceMicTestState())
    val micTestState: StateFlow<VoiceMicTestState> = _micTestState.asStateFlow()

    @Volatile
    private var keepRecording = false
    @Volatile
    private var startedAtMs = 0L
    @Volatile
    private var activeRecorder: AudioRecord? = null
    @Volatile
    private var activeGeneration: Long = 0L
    @Volatile
    private var activeUsesDeviceSpeech = false
    @Volatile
    private var activeDeviceFlow: DeviceSpeechSessionFlow? = null
    @Volatile
    private var micTestFlow: DeviceSpeechSessionFlow? = null
    @Volatile
    private var activeDeviceFallbackUsed = false
    @Volatile
    private var pendingDeviceComplete: ((String, String) -> Unit)? = null
    @Volatile
    private var activePartialCallback: ((String) -> Unit)? = null

    private val pcmLock = Any()
    private val pcmBufferStream = ByteArrayOutputStream(64 * 1024)

    private var captureJob: Job? = null
    private var transcribeJob: Job? = null
    private var timerJob: Job? = null
    private var deviceFinalizeJob: Job? = null
    private var micTestJob: Job? = null
    private var micTestUsesDeviceSpeech = false

    init {
        ioScope.launch {
            cleanupLeftoverWhisperModelsOnce()
        }
    }

    private fun cleanupLeftoverWhisperModelsOnce() {
        if (settings.whisperModelsCleanedV1) return
        runCatching {
            val dir = File(appContext.filesDir, "whisper_models")
            if (dir.exists()) {
                dir.deleteRecursively()
            }
        }
        runCatching {
            settings.whisperModelsCleanedV1 = true
        }
    }

    fun resolveActiveEngine(): ResolvedVoiceEngine = VoiceEngineSelector.resolveActiveEngine(
        storedEngine = settings.voiceEngine,
        hasGroqKey = settings.groqApiKey.isNotBlank(),
        hasGeminiKey = settings.geminiApiKey.isNotBlank()
    )

    fun isDeviceSpeechAvailable(): Boolean = speechClient.isAvailable()

    fun syncSettings() {
        controller.syncPreferences(resolveActiveEngine().engine, settings.voiceLanguageMode)
    }

    fun start(
        initialDraft: String,
        onPartialCombined: ((String) -> Unit)? = null,
        onAutoComplete: ((String, String) -> Unit)? = null
    ) {
        startListening(initialDraft, onPartialCombined, onAutoComplete)
    }

    @SuppressLint("MissingPermission")
    fun startListening(
        initialDraft: String = "",
        onPartialCombined: ((String) -> Unit)? = null,
        onAutoComplete: ((String, String) -> Unit)? = null
    ) {
        stopMicTest()
        stopStreamsOnly(cancelTranscribe = true)

        if (!hasRecordAudioPermission()) {
            onFatalError("Microphone permission denied")
            return
        }

        val resolved = resolveActiveEngine()
        val engine = resolved.engine
        val langMode = settings.voiceLanguageMode
        activePartialCallback = onPartialCombined
        pendingDeviceComplete = onAutoComplete
        activeDeviceFlow = null
        activeDeviceFallbackUsed = resolved.usedMissingKeyFallback

        startedAtMs = System.currentTimeMillis()
        val generation = controller.beginSession(
            initialDraft = initialDraft,
            engine = engine,
            languageMode = langMode
        )
        activeGeneration = generation
        keepRecording = true

        if (engine == VoiceEngineType.DEVICE_SPEECH) {
            activeUsesDeviceSpeech = true
            startDeviceSpeechSession(generation, initialDraft, langMode, resolved)
            return
        }

        activeUsesDeviceSpeech = false
        synchronized(pcmLock) {
            pcmBufferStream.reset()
        }
        launchElapsedTimer(generation)
        captureJob = ioScope.launch {
            val sampleRate = LiveVoiceTranscriptMerger.SAMPLE_RATE_HZ
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                surfaceFatalError(generation, "Microphone buffer unavailable ($minBuf)")
                return@launch
            }
            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    (minBuf * 2).coerceAtLeast(sampleRate / 2)
                )
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder?.release() }
                surfaceFatalError(generation, "Microphone audio unavailable")
                return@launch
            }
            if (!keepRecording || generation != controller.currentGeneration) {
                runCatching { recorder.release() }
                return@launch
            }

            activeRecorder = recorder
            val startedOk = runCatching {
                recorder.startRecording()
                recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
            }.getOrElse { false }

            if (!startedOk) {
                runCatching { recorder.release() }
                activeRecorder = null
                surfaceFatalError(generation, "Failed to start microphone")
                return@launch
            }

            val chunk = ByteArray(PCM_CHUNK_BYTES_100MS)
            try {
                while (isActive && keepRecording && generation == controller.currentGeneration) {
                    val read = try {
                        recorder.read(chunk, 0, chunk.size)
                    } catch (t: Throwable) {
                        if (keepRecording && generation == controller.currentGeneration) {
                            surfaceFatalError(generation, "Microphone read failed: ${t.message ?: t.javaClass.simpleName}")
                        }
                        break
                    }
                    if (read < 0) {
                        if (keepRecording && generation == controller.currentGeneration) {
                            surfaceFatalError(generation, "Microphone error ($read)")
                        }
                        break
                    }
                    if (read == 0) {
                        delay(10L)
                        continue
                    }
                    val rms = LiveVoiceTranscriptMerger.computePcmRmsFromBytes(chunk, read)
                    controller.updateRms(generation, rms)
                    synchronized(pcmLock) {
                        if (pcmBufferStream.size() + read <= MAX_PCM_BYTES) {
                            pcmBufferStream.write(chunk, 0, read)
                        }
                    }
                }
            } finally {
                if (activeRecorder === recorder) {
                    activeRecorder = null
                }
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }
        }
    }

    private fun startDeviceSpeechSession(
        generation: Long,
        initialDraft: String,
        langMode: VoiceLanguageMode,
        resolved: ResolvedVoiceEngine
    ) {
        if (!speechClient.isAvailable()) {
            pendingDeviceComplete = null
            activePartialCallback = null
            surfaceFatalError(generation, "Android SpeechRecognizer is unavailable on this device.")
            return
        }
        launchElapsedTimer(generation)
        val badge = if (resolved.usedMissingKeyFallback) {
            "Android SpeechRecognizer (fallback)"
        } else {
            "Android SpeechRecognizer"
        }
        val flow = DeviceSpeechSessionFlow(initialDraft = initialDraft)
        activeDeviceFlow = flow
        speechClient.start(
            languageTag = langMode.speechRecognizerLocale,
            callbacks = object : DeviceSpeechCallbacks {
                override fun onReady() = Unit

                override fun onRmsChanged(rmsdB: Float) {
                    if (generation != controller.currentGeneration) return
                    controller.updateRms(generation, LiveVoiceTranscriptMerger.normalizeRms(rmsdB))
                }

                override fun onPartialResult(text: String) {
                    if (generation != controller.currentGeneration) return
                    val clean = flow.onPartialText(text) ?: return
                    controller.updatePartial(generation, clean)
                    activePartialCallback?.invoke(flow.combinePartial(clean))
                }

                override fun onFinalResult(text: String) {
                    if (generation != controller.currentGeneration) return
                    val outcome = flow.onFinalText(text)
                    if (outcome.isDuplicate) return
                    if (!outcome.errorMessage.isNullOrBlank()) {
                        finalizeDeviceSpeechSession(
                            generation,
                            initialDraft,
                            "",
                            badge,
                            outcome.errorMessage
                        )
                    } else {
                        finalizeDeviceSpeechSession(
                            generation,
                            initialDraft,
                            outcome.spokenText,
                            badge,
                            null
                        )
                    }
                }

                override fun onError(errorCode: Int, message: String) {
                    if (generation != controller.currentGeneration) return
                    val outcome = flow.onError(errorCode, message)
                    if (outcome.isDuplicate) return
                    finalizeDeviceSpeechSession(
                        generation,
                        initialDraft,
                        "",
                        badge,
                        outcome.errorMessage ?: message
                    )
                }
            }
        )
    }

    private fun finalizeDeviceSpeechSession(
        generation: Long,
        initialDraft: String,
        spokenText: String,
        engineBadge: String,
        errorMessage: String?
    ) {
        deviceFinalizeJob?.cancel()
        deviceFinalizeJob = null
        keepRecording = false
        timerJob?.cancel()
        timerJob = null
        activeUsesDeviceSpeech = false
        activeDeviceFlow = null
        runCatching { speechClient.destroy() }
        val onComplete = pendingDeviceComplete
        val onPartial = activePartialCallback
        pendingDeviceComplete = null
        activePartialCallback = null
        val langMode = settings.voiceLanguageMode
        val resolvedEngine = resolveActiveEngine().engine

        if (!errorMessage.isNullOrBlank()) {
            controller.failSession(generation, errorMessage)
            ioScope.launch(Dispatchers.Main) {
                onPartial?.invoke(initialDraft)
                onFatalError(errorMessage)
                onComplete?.invoke(initialDraft, "")
            }
            return
        }

        if (spokenText.isBlank()) {
            controller.cancel(resolvedEngine, langMode)
            ioScope.launch(Dispatchers.Main) {
                onPartial?.invoke(initialDraft)
                onFatalError("Could not recognize speech. Try speaking clearly.")
                onComplete?.invoke(initialDraft, "")
            }
            return
        }

        val combined = controller.completeWithTranscript(
            gen = generation,
            engine = resolvedEngine,
            languageMode = langMode,
            transcript = spokenText
        )
        ioScope.launch(Dispatchers.Main) {
            if (onComplete != null) {
                onComplete(combined, engineBadge)
            } else {
                onPartial?.invoke(combined)
            }
        }
    }

    private fun launchElapsedTimer(generation: Long) {
        timerJob?.cancel()
        timerJob = timerScope.launch {
            while (isActive && keepRecording && generation == controller.currentGeneration) {
                val secs = ((System.currentTimeMillis() - startedAtMs) / 1000L).toInt().coerceAtLeast(0)
                controller.updateElapsed(generation, secs)
                delay(250L)
            }
        }
    }

    /**
     * Stops recording and finishes transcription.
     * - For Android SpeechRecognizer: stops listening and waits briefly for `onFinalResult`,
     *   falling back to the latest partial transcript if no final callback arrives.
     * - For Groq / Gemini: runs the cloud fallback chain on captured 16 kHz PCM.
     */
    fun stopAndTranscribe(
        onComplete: (combinedText: String, engineUsed: String) -> Unit
    ) {
        val snap = state.value
        if (!snap.isListening || snap.isTranscribing) return
        val generation = activeGeneration
        keepRecording = false
        timerJob?.cancel()
        timerJob = null

        if (activeUsesDeviceSpeech) {
            pendingDeviceComplete = onComplete
            controller.setTranscribing(generation, "Finalizing speech...")
            val flow = activeDeviceFlow
            flow?.onStopRequested()
            speechClient.stop()
            val badge = if (activeDeviceFallbackUsed) {
                "Android SpeechRecognizer (fallback)"
            } else {
                "Android SpeechRecognizer"
            }
            deviceFinalizeJob?.cancel()
            deviceFinalizeJob = ioScope.launch {
                delay(DEVICE_SPEECH_STOP_GRACE_MS)
                withContext(Dispatchers.Main) {
                    if (generation == controller.currentGeneration && activeUsesDeviceSpeech) {
                        val outcome = flow?.onGraceTimeout()
                        if (outcome != null && !outcome.isDuplicate &&
                            outcome.errorMessage.isNullOrBlank() &&
                            outcome.spokenText.isNotBlank()
                        ) {
                            finalizeDeviceSpeechSession(
                                generation,
                                snap.preVoiceDraft,
                                outcome.spokenText,
                                badge,
                                null
                            )
                        } else {
                            finalizeDeviceSpeechSession(
                                generation,
                                snap.preVoiceDraft,
                                "",
                                badge,
                                outcome?.errorMessage ?: "No speech heard before timeout."
                            )
                        }
                    }
                }
            }
            return
        }

        val rec = activeRecorder
        activeRecorder = null
        captureJob?.cancel()
        captureJob = null

        controller.setTranscribing(generation, "Preparing audio...")

        transcribeJob?.cancel()
        transcribeJob = ioScope.launch {
            if (rec != null) {
                runCatching { rec.stop() }
                runCatching { rec.release() }
            }
            val pcmBytes = synchronized(pcmLock) {
                pcmBufferStream.toByteArray().also { pcmBufferStream.reset() }
            }
            if (pcmBytes.size < MIN_PCM_BYTES) {
                val restored = controller.cancel(resolveActiveEngine().engine, settings.voiceLanguageMode)
                withContext(Dispatchers.Main) {
                    onFatalError("Recording too short — speak for at least 1 second")
                    onComplete(restored, "")
                }
                return@launch
            }

            val result = transcribePcmWithFallback(pcmBytes) { label ->
                controller.setTranscribing(generation, label)
            }

            result.onSuccess { outcome ->
                if (outcome.text.isBlank()) {
                    val restored = controller.cancel(resolveActiveEngine().engine, settings.voiceLanguageMode)
                    withContext(Dispatchers.Main) {
                        onFatalError("No speech detected (${outcome.engineLabel})")
                        onComplete(restored, "")
                    }
                    return@onSuccess
                }
                val combined = controller.completeWithTranscript(
                    gen = generation,
                    engine = resolveActiveEngine().engine,
                    languageMode = settings.voiceLanguageMode,
                    transcript = outcome.text
                )
                val badge = if (outcome.usedFallback) "${outcome.engineLabel} (fallback)" else outcome.engineLabel
                withContext(Dispatchers.Main) {
                    onComplete(combined, badge)
                }
            }.onFailure { err ->
                val msg = err.message ?: "Transcription failed"
                val restored = snap.preVoiceDraft
                controller.failSession(generation, msg)
                withContext(Dispatchers.Main) {
                    onFatalError(msg)
                    onComplete(restored, "")
                }
            }
        }
    }

    fun cancel(): String {
        val restored = controller.cancel(resolveActiveEngine().engine, settings.voiceLanguageMode)
        stopStreamsOnly(cancelTranscribe = true)
        synchronized(pcmLock) {
            pcmBufferStream.reset()
        }
        return restored
    }

    fun testConnection(targetEngine: VoiceEngineType = resolveActiveEngine().engine) {
        if (_isTestingConnection.value) return
        _isTestingConnection.value = true
        ioScope.launch {
            val res = when (targetEngine) {
                VoiceEngineType.DEVICE_SPEECH -> testDeviceSpeechAvailability()
                VoiceEngineType.GROQ_WHISPER -> groqClient.testConnection(settings.groqApiKey)
                VoiceEngineType.GEMINI_TRANSCRIBE -> geminiClient.testConnection(
                    apiKey = settings.geminiApiKey,
                    model = settings.geminiTranscribeModel
                )
            }
            _connectionTestResult.value = res
            _isTestingConnection.value = false
        }
    }

    private fun testDeviceSpeechAvailability(): VoiceConnectionTestResult {
        val started = System.currentTimeMillis()
        val available = speechClient.isAvailable()
        return VoiceConnectionTestResult(
            engine = VoiceEngineType.DEVICE_SPEECH,
            success = available,
            latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            detail = if (available) {
                "Phone speech service is available (may use internet)."
            } else {
                "Android SpeechRecognizer is unavailable on this device."
            }
        )
    }

    /** Tests live mic input for ~3s using the resolved active engine (never mixes AudioRecord + SpeechRecognizer). */
    @SuppressLint("MissingPermission")
    fun runMicTest(durationMs: Long = 3_000L) {
        if (_micTestState.value.isRunning) return
        stopStreamsOnly(cancelTranscribe = true)
        micTestJob?.cancel()

        if (!hasRecordAudioPermission()) {
            _micTestState.value = VoiceMicTestState(errorMessage = "Microphone permission denied.")
            return
        }

        val resolved = resolveActiveEngine()
        if (resolved.engine == VoiceEngineType.DEVICE_SPEECH) {
            runDeviceSpeechMicTest(durationMs, resolved)
            return
        }

        micTestUsesDeviceSpeech = false
        _micTestState.value = VoiceMicTestState(isRunning = true, phaseLabel = "Recording (3s)...")
        micTestJob = ioScope.launch {
            val sampleRate = LiveVoiceTranscriptMerger.SAMPLE_RATE_HZ
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                _micTestState.value = VoiceMicTestState(errorMessage = "Microphone buffer unavailable ($minBuf)")
                return@launch
            }
            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    (minBuf * 2).coerceAtLeast(sampleRate / 2)
                )
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder?.release() }
                _micTestState.value = VoiceMicTestState(errorMessage = "Microphone audio unavailable")
                return@launch
            }

            val baos = ByteArrayOutputStream(sampleRate * 2 * 3)
            val startMs = System.currentTimeMillis()
            try {
                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    _micTestState.value = VoiceMicTestState(errorMessage = "Failed to start microphone")
                    return@launch
                }
                val chunk = ByteArray(PCM_CHUNK_BYTES_100MS)
                while (isActive && System.currentTimeMillis() - startMs < durationMs) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read > 0) {
                        baos.write(chunk, 0, read)
                        val rms = LiveVoiceTranscriptMerger.computePcmRmsFromBytes(chunk, read)
                        val elapsed = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
                        _micTestState.update {
                            it.copy(rms = rms, elapsedSeconds = elapsed, phaseLabel = "Recording...")
                        }
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }

            val pcm = baos.toByteArray()
            if (pcm.size < MIN_PCM_BYTES) {
                _micTestState.value = VoiceMicTestState(errorMessage = "Captured audio too short")
                return@launch
            }

            _micTestState.update { it.copy(rms = 0f, phaseLabel = "Transcribing...") }
            val result = transcribePcmWithFallback(pcm) { status ->
                _micTestState.update { it.copy(phaseLabel = status) }
            }
            result.onSuccess { outcome ->
                _micTestState.value = VoiceMicTestState(
                    isRunning = false,
                    transcript = outcome.text.ifBlank { "(No speech detected)" },
                    engineUsed = if (outcome.usedFallback) "${outcome.engineLabel} (fallback)" else outcome.engineLabel,
                    latencyMs = outcome.latencyMs
                )
            }.onFailure { err ->
                _micTestState.value = VoiceMicTestState(
                    isRunning = false,
                    errorMessage = err.message ?: "Transcription failed"
                )
            }
        }
    }

    private fun runDeviceSpeechMicTest(durationMs: Long, resolved: ResolvedVoiceEngine) {
        if (!speechClient.isAvailable()) {
            _micTestState.value = VoiceMicTestState(
                isRunning = false,
                errorMessage = "Android SpeechRecognizer is unavailable on this device."
            )
            return
        }
        micTestUsesDeviceSpeech = true
        val startMs = System.currentTimeMillis()
        val langMode = settings.voiceLanguageMode
        val engineLabel = if (resolved.usedMissingKeyFallback) {
            "Android SpeechRecognizer (fallback)"
        } else {
            "Android SpeechRecognizer"
        }
        val flow = DeviceSpeechSessionFlow("")
        micTestFlow = flow
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        _micTestState.value = VoiceMicTestState(isRunning = true, phaseLabel = "Listening (3s)...")

        fun finishSuccess(spoken: String) {
            if (!finished.compareAndSet(false, true)) return
            micTestUsesDeviceSpeech = false
            micTestFlow = null
            micTestJob?.cancel()
            micTestJob = null
            speechClient.destroy()
            _micTestState.value = VoiceMicTestState(
                isRunning = false,
                transcript = spoken.trim().ifBlank { "(No speech detected)" },
                engineUsed = engineLabel,
                latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            )
        }

        fun finishError(message: String) {
            if (!finished.compareAndSet(false, true)) return
            micTestUsesDeviceSpeech = false
            micTestFlow = null
            micTestJob?.cancel()
            micTestJob = null
            speechClient.destroy()
            _micTestState.value = VoiceMicTestState(
                isRunning = false,
                errorMessage = message.ifBlank { "Speech recognition failed." }
            )
        }

        speechClient.start(
            languageTag = langMode.speechRecognizerLocale,
            callbacks = object : DeviceSpeechCallbacks {
                override fun onReady() {
                    if (!finished.get() && micTestFlow === flow) {
                        _micTestState.update { it.copy(phaseLabel = "Listening (3s)...") }
                    }
                }

                override fun onRmsChanged(rmsdB: Float) {
                    if (!finished.get() && micTestFlow === flow) {
                        val elapsed = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(0)
                        _micTestState.update {
                            it.copy(
                                rms = LiveVoiceTranscriptMerger.normalizeRms(rmsdB),
                                elapsedSeconds = elapsed
                            )
                        }
                    }
                }

                override fun onPartialResult(text: String) {
                    if (finished.get() || micTestFlow !== flow) return
                    val clean = flow.onPartialText(text) ?: return
                    _micTestState.update { it.copy(transcript = clean) }
                }

                override fun onFinalResult(text: String) {
                    if (finished.get() || micTestFlow !== flow) return
                    val outcome = flow.onFinalText(text)
                    if (outcome.isDuplicate) return
                    val err = outcome.errorMessage
                    if (err != null) {
                        finishError(err)
                    } else {
                        finishSuccess(outcome.spokenText)
                    }
                }

                override fun onError(errorCode: Int, message: String) {
                    if (finished.get() || micTestFlow !== flow) return
                    val outcome = flow.onError(errorCode, message)
                    if (outcome.isDuplicate) return
                    finishError(outcome.errorMessage ?: message)
                }
            }
        )

        micTestJob = ioScope.launch {
            delay(durationMs)
            if (!finished.get() && micTestFlow === flow) {
                flow.onStopRequested()
                _micTestState.update { it.copy(phaseLabel = "Finalizing...") }
                speechClient.stop()
                delay(DEVICE_SPEECH_STOP_GRACE_MS)
                if (!finished.get() && micTestFlow === flow) {
                    val outcome = flow.onGraceTimeout()
                    if (!outcome.isDuplicate) {
                        val err = outcome.errorMessage
                        if (err != null) {
                            finishError(err)
                        } else {
                            finishSuccess(outcome.spokenText)
                        }
                    }
                }
            }
        }
    }

    fun stopMicTest() {
        val wasDevice = micTestUsesDeviceSpeech
        micTestUsesDeviceSpeech = false
        micTestFlow = null
        micTestJob?.cancel()
        micTestJob = null
        if (wasDevice) {
            speechClient.destroy()
        }
        if (_micTestState.value.isRunning) {
            _micTestState.value = VoiceMicTestState(isRunning = false)
        }
    }

    private suspend fun transcribePcmWithFallback(
        pcmBytes: ByteArray,
        onStatus: (String) -> Unit
    ): Result<VoiceTranscriptionOutcome> = withContext(Dispatchers.IO) {
        val groqKey = settings.groqApiKey
        val geminiKey = settings.geminiApiKey
        val langMode = settings.voiceLanguageMode
        val chain = VoiceFallbackChain.buildChain(
            primaryEngine = resolveActiveEngine().engine,
            selectedGeminiModel = settings.geminiTranscribeModel,
            hasGroqKey = groqKey.isNotBlank(),
            hasGeminiKey = geminiKey.isNotBlank(),
            autoFallbackEnabled = settings.voiceAutoFallback
        )
        if (chain.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No voice engine configured"))
        }

        val errors = mutableListOf<String>()
        val wavBytes by lazy { WavEncoder.pcmToWav(pcmBytes, LiveVoiceTranscriptMerger.SAMPLE_RATE_HZ) }

        for ((idx, step) in chain.withIndex()) {
            val isFallback = idx > 0
            onStatus(if (isFallback) "Fallback: ${step.label}..." else "Transcribing (${step.label})...")

            val stepResult: Result<Pair<String, Long>> = when (step.engine) {
                VoiceEngineType.GROQ_WHISPER -> groqClient.transcribeWav(
                    wavBytes = wavBytes,
                    apiKey = groqKey,
                    languageMode = langMode
                )
                VoiceEngineType.GEMINI_TRANSCRIBE -> geminiClient.transcribePcm(
                    pcmBytes = pcmBytes,
                    apiKey = geminiKey,
                    model = step.geminiModel ?: settings.geminiTranscribeModel,
                    languageMode = langMode
                )
                VoiceEngineType.DEVICE_SPEECH -> Result.failure(
                    IllegalStateException("Android SpeechRecognizer runs live and cannot transcribe buffered audio.")
                )
            }

            if (stepResult.isSuccess) {
                val (text, latency) = stepResult.getOrThrow()
                return@withContext Result.success(
                    VoiceTranscriptionOutcome(
                        text = text.trim(),
                        engineLabel = step.label,
                        usedFallback = isFallback,
                        latencyMs = latency
                    )
                )
            } else {
                errors += "${step.label}: ${stepResult.exceptionOrNull()?.message ?: "failed"}"
            }
        }

        Result.failure(
            IllegalStateException(errors.lastOrNull() ?: "All transcription engines failed")
        )
    }

    private fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun surfaceFatalError(generation: Long, message: String) {
        if (generation != controller.currentGeneration) return
        stopStreamsOnly(cancelTranscribe = false)
        if (controller.failSession(generation, message)) {
            onFatalError(message)
        }
    }

    private fun stopStreamsOnly(cancelTranscribe: Boolean) {
        keepRecording = false
        timerJob?.cancel()
        timerJob = null
        deviceFinalizeJob?.cancel()
        deviceFinalizeJob = null
        captureJob?.cancel()
        captureJob = null
        if (cancelTranscribe) {
            transcribeJob?.cancel()
            transcribeJob = null
        }
        if (activeUsesDeviceSpeech) {
            activeUsesDeviceSpeech = false
            speechClient.destroy()
        }
        pendingDeviceComplete = null
        activePartialCallback = null
        activeDeviceFlow = null
        val rec = activeRecorder
        activeRecorder = null
        if (rec != null) {
            ioScope.launch {
                runCatching { rec.stop() }
                runCatching { rec.release() }
            }
        }
    }

    fun destroy() {
        controller.reset(resolveActiveEngine().engine, settings.voiceLanguageMode)
        stopStreamsOnly(cancelTranscribe = true)
        stopMicTest()
        speechClient.destroy()
    }

    companion object {
        // Short grace period after stopListening() so Google Speech Services can
        // deliver its asynchronous onResults()/onError() callback before cleanup.
        const val DEVICE_SPEECH_STOP_GRACE_MS = 4_000L
        // 16,000 samples/s * 2 bytes/sample * 0.1s = 3,200 bytes (~100ms chunk cadence)
        const val PCM_CHUNK_BYTES_100MS = 3_200
        // Require at least ~0.4s of audio before submitting to cloud STT
        const val MIN_PCM_BYTES = 12_800
        // Cap cloud recording buffer at 5 minutes (~9.6 MB PCM) for 4 GB RAM safety
        const val MAX_PCM_BYTES = 16_000 * 2 * 300
    }
}
