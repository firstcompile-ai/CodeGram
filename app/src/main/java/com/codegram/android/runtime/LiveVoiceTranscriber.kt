package com.codegram.android.runtime

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.codegram.android.data.SettingsStore
import dev.ffmpegkit.whisper.Whisper
import dev.ffmpegkit.whisper.WhisperConfig
import dev.ffmpegkit.whisper.WhisperModel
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

data class LiveVoiceState(
    val isListening: Boolean = false,
    val isTranscribing: Boolean = false,
    val activeEngine: VoiceEngineType = VoiceEngineType.OFFLINE_WHISPER,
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
 * and concurrent updates between the elapsed timer and AudioRecord capture loop.
 */
class LiveVoiceSessionController(
    initialEngine: VoiceEngineType = VoiceEngineType.OFFLINE_WHISPER,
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
 * Real silent 16 kHz AudioRecord capture + multi-engine Hinglish transcription runtime:
 * 1. Offline on-device `whisper.cpp` (default, zero API key, `ggml-base.bin` / `small-q5_1` / `small`)
 * 2. Groq Whisper Large v3 Turbo (`whisper-large-v3-turbo`, BYOK)
 * 3. Gemini Transcribe (`gemini-3.5-transcribe-live` / `gemini-transcribe-live-1`, BYOK)
 *
 * Includes real automatic fallback chain on HTTP error / rate limit / offline,
 * zero system beep, zero 2-second silence cutoff, and zero fake/stubbed transcripts.
 */
class LiveVoiceTranscriber(
    context: Context,
    private val settings: SettingsStore,
    private val onFatalError: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    val modelManager = WhisperModelManager(appContext)
    private val groqClient = GroqWhisperClient()
    private val geminiClient = GeminiTranscribeClient()

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val timerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val controller = LiveVoiceSessionController(
        initialEngine = settings.voiceEngine,
        initialLanguageMode = settings.voiceLanguageMode
    )
    val state: StateFlow<LiveVoiceState> = controller.state

    private val _connectionTestResult = MutableStateFlow<VoiceConnectionTestResult?>(null)
    val connectionTestResult: StateFlow<VoiceConnectionTestResult?> = _connectionTestResult.asStateFlow()

    private val _isTestingConnection = MutableStateFlow(false)
    val isTestingConnection: StateFlow<Boolean> = _isTestingConnection.asStateFlow()

    private val _micTestState = MutableStateFlow(VoiceMicTestState())
    val micTestState: StateFlow<VoiceMicTestState> = _micTestState.asStateFlow()

    private val whisperMutex = Mutex()
    private var loadedVariant: WhisperModelVariant? = null
    private var loadedModel: WhisperModel? = null

    @Volatile
    private var keepRecording = false
    @Volatile
    private var startedAtMs = 0L
    @Volatile
    private var activeRecorder: AudioRecord? = null
    @Volatile
    private var activeGeneration: Long = 0L

    private val pcmLock = Any()
    private val pcmBufferStream = ByteArrayOutputStream(64 * 1024)

    private var captureJob: Job? = null
    private var transcribeJob: Job? = null
    private var timerJob: Job? = null
    private var micTestJob: Job? = null

    init {
        ioScope.launch {
            modelManager.cleanupLegacyVoskModels()
        }
    }

    fun syncSettings() {
        controller.syncPreferences(settings.voiceEngine, settings.voiceLanguageMode)
        modelManager.refreshStatuses()
    }

    fun start(initialDraft: String) {
        startListening(initialDraft)
    }

    @SuppressLint("MissingPermission")
    fun startListening(initialDraft: String = "") {
        stopStreamsOnly(cancelTranscribe = true)
        val engine = settings.voiceEngine
        val langMode = settings.voiceLanguageMode
        synchronized(pcmLock) {
            pcmBufferStream.reset()
        }
        startedAtMs = System.currentTimeMillis()
        val generation = controller.beginSession(
            initialDraft = initialDraft,
            engine = engine,
            languageMode = langMode
        )
        activeGeneration = generation
        keepRecording = true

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
     * Stops recording and runs transcription through the configured engine + auto-fallback chain.
     * Calls [onComplete] on the main thread with the combined `preVoiceDraft + transcript` so
     * the composer inserts it for review before sending.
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
                val restored = controller.cancel(settings.voiceEngine, settings.voiceLanguageMode)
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
                    val restored = controller.cancel(settings.voiceEngine, settings.voiceLanguageMode)
                    withContext(Dispatchers.Main) {
                        onFatalError("No speech detected (${outcome.engineLabel})")
                        onComplete(restored, "")
                    }
                    return@onSuccess
                }
                val combined = controller.completeWithTranscript(
                    gen = generation,
                    engine = settings.voiceEngine,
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
        val restored = controller.cancel(settings.voiceEngine, settings.voiceLanguageMode)
        stopStreamsOnly(cancelTranscribe = true)
        synchronized(pcmLock) {
            pcmBufferStream.reset()
        }
        return restored
    }

    fun testConnection(targetEngine: VoiceEngineType = settings.voiceEngine) {
        if (_isTestingConnection.value) return
        _isTestingConnection.value = true
        ioScope.launch {
            val res = when (targetEngine) {
                VoiceEngineType.OFFLINE_WHISPER -> testOfflineWhisper()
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

    private suspend fun testOfflineWhisper(): VoiceConnectionTestResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val variant = settings.whisperModelVariant
        val file = modelManager.modelFile(variant)
        if (!modelManager.isModelInstalled(variant)) {
            return@withContext VoiceConnectionTestResult(
                engine = VoiceEngineType.OFFLINE_WHISPER,
                success = false,
                latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                detail = "${variant.displayName} not downloaded yet"
            )
        }
        val sysInfo = runCatching { Whisper.getSystemInfo() }.getOrElse { err ->
            return@withContext VoiceConnectionTestResult(
                engine = VoiceEngineType.OFFLINE_WHISPER,
                success = false,
                latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                detail = "Native library error: ${err.message ?: err.javaClass.simpleName}"
            )
        }
        val sizeOk = file.length() == variant.exactSizeBytes
        VoiceConnectionTestResult(
            engine = VoiceEngineType.OFFLINE_WHISPER,
            success = sizeOk,
            latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            detail = if (sizeOk) {
                "${variant.displayName} ready · ${sysInfo.lineSequence().firstOrNull()?.take(36) ?: "ARM64"}"
            } else {
                "${variant.displayName} size mismatch — tap Verify"
            }
        )
    }

    /** Records ~2.8s silently via 16 kHz AudioRecord and transcribes live inside Settings. */
    @SuppressLint("MissingPermission")
    fun runMicTest(durationMs: Long = 2_800L) {
        if (_micTestState.value.isRunning) return
        micTestJob?.cancel()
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

    private suspend fun transcribePcmWithFallback(
        pcmBytes: ByteArray,
        onStatus: (String) -> Unit
    ): Result<VoiceTranscriptionOutcome> = withContext(Dispatchers.IO) {
        val groqKey = settings.groqApiKey
        val geminiKey = settings.geminiApiKey
        val langMode = settings.voiceLanguageMode
        val chain = VoiceFallbackChain.buildChain(
            primaryEngine = settings.voiceEngine,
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
                VoiceEngineType.OFFLINE_WHISPER -> transcribeOfflineWhisper(wavBytes, langMode)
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

    private suspend fun transcribeOfflineWhisper(
        wavBytes: ByteArray,
        languageMode: VoiceLanguageMode
    ): Result<Pair<String, Long>> = withContext(Dispatchers.IO) {
        val variant = modelManager.findBestInstalledVariant(settings.whisperModelVariant)
            ?: return@withContext Result.failure(
                IllegalStateException(
                    "Offline ${settings.whisperModelVariant.displayName} not downloaded. Open Settings -> Voice & Transcription."
                )
            )
        val modelFile = modelManager.modelFile(variant)
        val tempWav = File(appContext.cacheDir, "codegram_voice_${System.currentTimeMillis()}.wav")
        val started = System.currentTimeMillis()
        try {
            tempWav.writeBytes(wavBytes)
            whisperMutex.withLock {
                val model = if (loadedVariant == variant && loadedModel?.isValid == true) {
                    loadedModel!!
                } else {
                    runCatching { loadedModel?.let { Whisper.releaseModel(it) } }
                    loadedModel = null
                    loadedVariant = null
                    Whisper.loadModel(appContext, modelFile.absolutePath).also {
                        loadedModel = it
                        loadedVariant = variant
                    }
                }
                val config = WhisperConfig(
                    language = languageMode.whisperCode,
                    translate = false,
                    threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
                    printTimestamps = false
                )
                val res = Whisper.transcribe(model, tempWav.absolutePath, config)
                val clean = res.text
                    .replace(Regex("""\[[0-9:.]+\s*-->\s*[0-9:.]+\]"""), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                Result.success(clean to (System.currentTimeMillis() - started).coerceAtLeast(1L))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { tempWav.delete() }
        }
    }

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
        captureJob?.cancel()
        captureJob = null
        if (cancelTranscribe) {
            transcribeJob?.cancel()
            transcribeJob = null
        }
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
        controller.reset(settings.voiceEngine, settings.voiceLanguageMode)
        stopStreamsOnly(cancelTranscribe = true)
        micTestJob?.cancel()
        micTestJob = null
        ioScope.launch {
            whisperMutex.withLock {
                runCatching { loadedModel?.let { Whisper.releaseModel(it) } }
                loadedModel = null
                loadedVariant = null
            }
        }
    }

    companion object {
        // 16,000 samples/s * 2 bytes/sample * 0.1s = 3,200 bytes (~100ms chunk cadence)
        const val PCM_CHUNK_BYTES_100MS = 3_200
        // Require at least ~0.4s of audio before submitting to STT
        const val MIN_PCM_BYTES = 12_800
        // Cap recording buffer at 5 minutes (~9.6 MB PCM) for 4 GB RAM safety
        const val MAX_PCM_BYTES = 16_000 * 2 * 300
    }
}
