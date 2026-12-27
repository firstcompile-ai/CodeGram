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
    OFFLINE_WHISPER(
        id = "offline_whisper",
        displayName = "Offline whisper.cpp",
        shortLabel = "Whisper",
        subtitle = "On-device ARM64 · Zero API key · Hinglish-capable",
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
        fun fromId(raw: String?): VoiceEngineType =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: OFFLINE_WHISPER
    }
}

enum class WhisperModelVariant(
    val id: String,
    val displayName: String,
    val fileName: String,
    val exactSizeBytes: Long,
    val sha256: String,
    val approxSizeLabel: String,
    val description: String
) {
    BASE(
        id = "base",
        displayName = "Whisper Base",
        fileName = "ggml-base.bin",
        exactSizeBytes = 147_951_465L,
        sha256 = "60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe",
        approxSizeLabel = "148 MB",
        description = "Recommended default · fast multilingual & Hinglish"
    ),
    SMALL_Q5_1(
        id = "small_q5_1",
        displayName = "Whisper Small (Q5_1)",
        fileName = "ggml-small-q5_1.bin",
        exactSizeBytes = 190_085_487L,
        sha256 = "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb",
        approxSizeLabel = "190 MB",
        description = "Quantized 5-bit · stronger Hindi/Hinglish accuracy"
    ),
    SMALL(
        id = "small",
        displayName = "Whisper Small (Full)",
        fileName = "ggml-small.bin",
        exactSizeBytes = 487_601_967L,
        sha256 = "1be3a9b2063867b937e64e2ec7483364a79917e157fa98c5d94b5c1fffea987b",
        approxSizeLabel = "488 MB",
        description = "Full precision F16 · highest offline accuracy"
    );

    val downloadUrl: String
        get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$fileName"

    companion object {
        fun fromId(raw: String?): WhisperModelVariant =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: BASE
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
    val whisperCode: String
) {
    AUTO("auto", "AUTO", "Auto (EN / HI / Hinglish)", "auto"),
    ENGLISH("en", "EN", "English", "en"),
    HINDI("hi", "HI", "Hindi", "hi");

    companion object {
        fun fromId(raw: String?): VoiceLanguageMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

data class VoiceFallbackStep(
    val engine: VoiceEngineType,
    val geminiModel: GeminiTranscribeModel? = null
) {
    val label: String
        get() = when (engine) {
            VoiceEngineType.OFFLINE_WHISPER -> "Offline whisper.cpp"
            VoiceEngineType.GROQ_WHISPER -> "Groq Whisper v3 Turbo"
            VoiceEngineType.GEMINI_TRANSCRIBE -> "Gemini (${(geminiModel ?: GeminiTranscribeModel.GEMINI_3_5_LIVE).modelId})"
        }
}

object VoiceFallbackChain {
    /**
     * Builds the ordered execution chain:
     * - Starts with [primaryEngine]
     * - If [autoFallbackEnabled] is true, adds other configured cloud engines (and alternate Gemini model),
     *   ending with Offline `whisper.cpp` as the zero-network safety net.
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
            VoiceEngineType.OFFLINE_WHISPER -> {
                addUnique(VoiceFallbackStep(VoiceEngineType.OFFLINE_WHISPER))
                if (autoFallbackEnabled) {
                    if (hasGroqKey) addUnique(VoiceFallbackStep(VoiceEngineType.GROQ_WHISPER))
                    if (hasGeminiKey) {
                        addUnique(VoiceFallbackStep(VoiceEngineType.GEMINI_TRANSCRIBE, selectedGeminiModel))
                        addUnique(VoiceFallbackStep(VoiceEngineType.GEMINI_TRANSCRIBE, selectedGeminiModel.alternate()))
                    }
                }
            }
            VoiceEngineType.GROQ_WHISPER -> {
                if (hasGroqKey || !autoFallbackEnabled) {
                    addUnique(VoiceFallbackStep(VoiceEngineType.GROQ_WHISPER))
                }
                if (autoFallbackEnabled) {
                    if (hasGeminiKey) {
                        addUnique(VoiceFallbackStep(VoiceEngineType.GEMINI_TRANSCRIBE, selectedGeminiModel))
                        addUnique(VoiceFallbackStep(VoiceEngineType.GEMINI_TRANSCRIBE, selectedGeminiModel.alternate()))
                    }
                    addUnique(VoiceFallbackStep(VoiceEngineType.OFFLINE_WHISPER))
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
                    addUnique(VoiceFallbackStep(VoiceEngineType.OFFLINE_WHISPER))
                }
            }
        }
        return steps
    }
}

sealed interface WhisperModelStatus {
    data object NotDownloaded : WhisperModelStatus
    data class Downloading(val percent: Int, val downloadedBytes: Long, val totalBytes: Long) : WhisperModelStatus
    data object Verifying : WhisperModelStatus
    data class Ready(val sizeBytes: Long, val verified: Boolean = false) : WhisperModelStatus
    data class Error(val message: String) : WhisperModelStatus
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
    val activeEngine: VoiceEngineType = VoiceEngineType.OFFLINE_WHISPER,
    val activeWhisperVariant: WhisperModelVariant = WhisperModelVariant.BASE,
    val activeGeminiModel: GeminiTranscribeModel = GeminiTranscribeModel.GEMINI_3_5_LIVE,
    val languageMode: VoiceLanguageMode = VoiceLanguageMode.AUTO,
    val autoFallbackEnabled: Boolean = true,
    val groqKeyConfigured: Boolean = false,
    val geminiKeyConfigured: Boolean = false,
    val modelStatuses: Map<WhisperModelVariant, WhisperModelStatus> = emptyMap(),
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
