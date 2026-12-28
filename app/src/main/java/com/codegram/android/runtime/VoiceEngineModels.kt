package com.codegram.android.runtime

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class VoiceEngineType(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val subtitle: String,
    val requiresApiKey: Boolean
) {
    DEVICE_SPEECH(
        id = "device_speech",
        displayName = "Android SpeechRecognizer",
        shortLabel = "Device",
        subtitle = "Uses phone speech service (may use internet) · Zero API key",
        requiresApiKey = false
    ),
    GROQ_WHISPER(
        id = "groq_whisper",
        displayName = "Groq Whisper Large v3 Turbo",
        shortLabel = "Groq",
        subtitle = "Cloud · whisper-large-v3-turbo · BYOK",
        requiresApiKey = true
    ),
    GEMINI_TRANSCRIBE(
        id = "gemini_transcribe",
        displayName = "Gemini Transcribe",
        shortLabel = "Gemini",
        subtitle = "Cloud · Live WebSocket · BYOK",
        requiresApiKey = true
    );

    companion object {
        fun fromId(raw: String?): VoiceEngineType {
            val clean = raw?.trim().orEmpty()
            if (clean.isEmpty()) return DEVICE_SPEECH
            if (clean.equals("offline_whisper", ignoreCase = true) ||
                clean.equals("whisper_cpp", ignoreCase = true) ||
                clean.equals("whisper", ignoreCase = true)
            ) {
                return DEVICE_SPEECH
            }
            return entries.firstOrNull { it.id.equals(clean, ignoreCase = true) } ?: DEVICE_SPEECH
        }
    }
}

enum class GeminiTranscribeModel(
    val modelId: String,
    val displayName: String
) {
    GEMINI_3_5_LIVE("gemini-3.5-transcribe-live", "gemini-3.5-transcribe-live"),
    GEMINI_LIVE_1("gemini-transcribe-live-1", "gemini-transcribe-live-1");

    fun alternate(): GeminiTranscribeModel =
        if (this == GEMINI_3_5_LIVE) GEMINI_LIVE_1 else GEMINI_3_5_LIVE

    companion object {
        fun fromId(raw: String?): GeminiTranscribeModel =
            entries.firstOrNull { it.modelId.equals(raw?.trim(), ignoreCase = true) } ?: GEMINI_3_5_LIVE
    }
}

enum class VoiceLanguageMode(
    val id: String,
    val shortLabel: String,
    val displayName: String,
    val whisperCode: String,
    val speechRecognizerLocale: String
) {
    AUTO("auto", "AUTO", "Auto (EN / HI / Hinglish)", "auto", "hi-IN"),
    ENGLISH("en", "EN", "English", "en", "en-IN"),
    HINDI("hi", "HI", "Hindi", "hi", "hi-IN");

    companion object {
        fun fromId(raw: String?): VoiceLanguageMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

data class ResolvedVoiceEngine(
    val engine: VoiceEngineType,
    val requestedEngine: VoiceEngineType,
    val usedMissingKeyFallback: Boolean,
    val statusNotice: String = ""
)

/**
 * Pure JVM-testable engine migration and active-engine selection logic.
 */
object VoiceEngineSelector {
    fun migrateStoredEngine(rawId: String?): VoiceEngineType = VoiceEngineType.fromId(rawId)

    fun hasRequiredKey(
        engine: VoiceEngineType,
        hasGroqKey: Boolean,
        hasGeminiKey: Boolean
    ): Boolean = when (engine) {
        VoiceEngineType.DEVICE_SPEECH -> true
        VoiceEngineType.GROQ_WHISPER -> hasGroqKey
        VoiceEngineType.GEMINI_TRANSCRIBE -> hasGeminiKey
    }

    /**
     * Never overrides a user's saved cloud engine when its API key is configured.
     * Defaults to Android SpeechRecognizer when no cloud key is set, and falls back
     * to it with a clear notice when a selected cloud engine lacks its key.
     */
    fun resolveActiveEngine(
        storedEngine: VoiceEngineType,
        hasGroqKey: Boolean,
        hasGeminiKey: Boolean
    ): ResolvedVoiceEngine {
        if (!storedEngine.requiresApiKey) {
            return ResolvedVoiceEngine(
                engine = VoiceEngineType.DEVICE_SPEECH,
                requestedEngine = storedEngine,
                usedMissingKeyFallback = false
            )
        }
        if (hasRequiredKey(storedEngine, hasGroqKey, hasGeminiKey)) {
            return ResolvedVoiceEngine(
                engine = storedEngine,
                requestedEngine = storedEngine,
                usedMissingKeyFallback = false
            )
        }
        val keyLabel = if (storedEngine == VoiceEngineType.GROQ_WHISPER) "Groq" else "Gemini"
        return ResolvedVoiceEngine(
            engine = VoiceEngineType.DEVICE_SPEECH,
            requestedEngine = storedEngine,
            usedMissingKeyFallback = true,
            statusNotice = "$keyLabel API key not set — using Android SpeechRecognizer."
        )
    }
}

data class VoiceFallbackStep(
    val engine: VoiceEngineType,
    val geminiModel: GeminiTranscribeModel? = null
) {
    val label: String
        get() = when (engine) {
            VoiceEngineType.DEVICE_SPEECH -> "Android SpeechRecognizer"
            VoiceEngineType.GROQ_WHISPER -> "Groq Whisper v3 Turbo"
            VoiceEngineType.GEMINI_TRANSCRIBE -> "Gemini (${(geminiModel ?: GeminiTranscribeModel.GEMINI_3_5_LIVE).modelId})"
        }
}

object VoiceFallbackChain {
    /**
     * Builds the ordered execution chain for cloud audio capture:
     * - Cloud engines fall back to other configured cloud engines (and alternate Gemini model)
     *   when [autoFallbackEnabled] is true.
     * - [VoiceEngineType.DEVICE_SPEECH] streams directly through Android SpeechRecognizer
     *   (no simultaneous AudioRecord capture), so its chain contains only [VoiceEngineType.DEVICE_SPEECH].
     */
    fun buildChain(
        primaryEngine: VoiceEngineType,
        selectedGeminiModel: GeminiTranscribeModel,
        hasGroqKey: Boolean,
        hasGeminiKey: Boolean,
        autoFallbackEnabled: Boolean
    ): List<VoiceFallbackStep> {
        val steps = mutableListOf<VoiceFallbackStep>()
        fun addUnique(step: VoiceFallbackStep) {
            if (steps.none { it.engine == step.engine && it.geminiModel == step.geminiModel }) {
                steps += step
            }
        }

        when (primaryEngine) {
            VoiceEngineType.DEVICE_SPEECH -> {
                addUnique(VoiceFallbackStep(VoiceEngineType.DEVICE_SPEECH))
            }
            VoiceEngineType.GROQ_WHISPER -> {
                if (hasGroqKey || !autoFallbackEnabled) {
                    addUnique(VoiceFallbackStep(VoiceEngineType.GROQ_WHISPER))
                }
                if (autoFallbackEnabled && hasGeminiKey) {
                    addUnique(VoiceFallbackStep(VoiceEngineType.GEMINI_TRANSCRIBE, selectedGeminiModel))
                    addUnique(VoiceFallbackStep(VoiceEngineType.GEMINI_TRANSCRIBE, selectedGeminiModel.alternate()))
                }
            }
            VoiceEngineType.GEMINI_TRANSCRIBE -> {
                if (hasGeminiKey || !autoFallbackEnabled) {
                    addUnique(VoiceFallbackStep(VoiceEngineType.GEMINI_TRANSCRIBE, selectedGeminiModel))
                }
                if (autoFallbackEnabled) {
                    if (hasGeminiKey) {
                        addUnique(VoiceFallbackStep(VoiceEngineType.GEMINI_TRANSCRIBE, selectedGeminiModel.alternate()))
                    }
                    if (hasGroqKey) addUnique(VoiceFallbackStep(VoiceEngineType.GROQ_WHISPER))
                }
            }
        }
        return steps
    }
}

data class VoiceConnectionTestResult(
    val engine: VoiceEngineType,
    val success: Boolean,
    val httpCode: Int? = null,
    val latencyMs: Long = 0L,
    val detail: String = ""
)

data class VoiceMicTestState(
    val isRunning: Boolean = false,
    val phaseLabel: String = "",
    val rms: Float = 0f,
    val elapsedSeconds: Int = 0,
    val transcript: String = "",
    val engineUsed: String = "",
    val latencyMs: Long = 0L,
    val errorMessage: String? = null
)

data class VoiceSettingsUiState(
    val activeEngine: VoiceEngineType = VoiceEngineType.DEVICE_SPEECH,
    val effectiveEngine: VoiceEngineType = VoiceEngineType.DEVICE_SPEECH,
    val fallbackNotice: String = "",
    val speechServiceAvailable: Boolean = true,
    val activeGeminiModel: GeminiTranscribeModel = GeminiTranscribeModel.GEMINI_3_5_LIVE,
    val languageMode: VoiceLanguageMode = VoiceLanguageMode.AUTO,
    val autoFallbackEnabled: Boolean = true,
    val groqKeyConfigured: Boolean = false,
    val geminiKeyConfigured: Boolean = false,
    val isTestingConnection: Boolean = false,
    val connectionTestResult: VoiceConnectionTestResult? = null,
    val micTestState: VoiceMicTestState = VoiceMicTestState()
)

data class VoiceTranscriptionOutcome(
    val text: String,
    val engineLabel: String,
    val usedFallback: Boolean,
    val latencyMs: Long
)

object WavEncoder {
    /**
     * Wraps raw little-endian 16-bit mono PCM bytes into a valid RIFF/WAVE payload.
     */
    fun pcmToWav(
        pcmBytes: ByteArray,
        sampleRate: Int = 16_000,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = pcmBytes.size
        val chunkSize = 36 + dataSize
        val out = ByteArrayOutputStream(44 + dataSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(chunkSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM fmt chunk size
        header.putShort(1) // AudioFormat = PCM
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign.toShort())
        header.putShort(bitsPerSample.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)
        out.write(header.array())
        out.write(pcmBytes)
        return out.toByteArray()
    }
}
