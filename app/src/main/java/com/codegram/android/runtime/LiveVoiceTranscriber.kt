package com.codegram.android.runtime

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

data class LiveVoiceState(
    val isListening: Boolean = false,
    val isPreparingEngine: Boolean = false,
    val setupProgressPercent: Int = 0,
    val setupStatusLabel: String = "",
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
 * Pure JVM-testable PCM energy math, WAV encoder, rolling chunk VAD logic,
 * elapsed formatting, and duplicate-free continuous transcript stitching.
 */
object LiveVoiceTranscriptMerger {
    const val SAMPLE_RATE_HZ = 16_000
    private const val RMS_MIN_DB = -2f
    private const val RMS_MAX_DB = 10f
    const val DEFAULT_VAD_THRESHOLD = 0.05f
    const val MIN_WINDOW_SAMPLES = 12_800   // ~800ms @ 16kHz
    const val MAX_WINDOW_SAMPLES = 19_200   // ~1200ms @ 16kHz

    fun normalizeRms(rmsdB: Float): Float {
        if (rmsdB.isNaN()) return 0f
        return ((rmsdB - RMS_MIN_DB) / (RMS_MAX_DB - RMS_MIN_DB)).coerceIn(0f, 1f)
    }

    /** Computes real normalized RMS energy (`0f..1f`) directly from 16-bit signed PCM samples. */
    fun computePcmRms(samples: ShortArray, length: Int = samples.size): Float {
        if (length <= 0 || samples.isEmpty()) return 0f
        val count = length.coerceAtMost(samples.size)
        var sumSq = 0.0
        for (i in 0 until count) {
            val v = samples[i].toDouble() / 32768.0
            sumSq += v * v
        }
        val rms = sqrt(sumSq / count)
        // Boost typical speech RMS (~0.02..0.25) smoothly into full visual 0f..1f meter range
        return (rms * 4.5).toFloat().coerceIn(0f, 1f)
    }

    fun smoothRms(previous: Float, target: Float, alpha: Float = 0.28f): Float {
        val a = alpha.coerceIn(0.05f, 1f)
        return (previous + (target.coerceIn(0f, 1f) - previous) * a).coerceIn(0f, 1f)
    }

    fun isVoiceActive(normalizedRms: Float, threshold: Float = DEFAULT_VAD_THRESHOLD): Boolean =
        normalizedRms >= threshold

    /**
     * Decides when to dispatch the current rolling PCM buffer to the neural STT engine.
     * NEVER terminates recording — returns true only to emit intermediate chunks.
     */
    fun shouldEmitChunk(
        bufferedSamples: Int,
        hadSpeechInWindow: Boolean,
        silenceMs: Long,
        minWindowSamples: Int = MIN_WINDOW_SAMPLES,
        maxWindowSamples: Int = MAX_WINDOW_SAMPLES
    ): Boolean {
        if (!hadSpeechInWindow || bufferedSamples <= 0) return false
        if (bufferedSamples >= maxWindowSamples) return true
        return bufferedSamples >= minWindowSamples && silenceMs >= 320L
    }

    /** Encodes 16kHz, 16-bit mono PCM shorts into a valid RIFF/WAVE byte array. */
    fun encodeWav16kMono(samples: ShortArray, sampleRate: Int = SAMPLE_RATE_HZ): ByteArray {
        val dataSize = samples.size * 2
        val totalSize = 44 + dataSize
        val out = ByteArrayOutputStream(totalSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(36 + dataSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16)              // PCM subchunk size
        header.putShort(1)             // PCM linear format
        header.putShort(1)             // Mono channel
        header.putInt(sampleRate)      // Sample rate
        header.putInt(sampleRate * 2)  // Byte rate (16-bit mono)
        header.putShort(2)             // Block align
        header.putShort(16)            // Bits per sample
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(dataSize)
        out.write(header.array())
        val pcmBuf = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) pcmBuf.putShort(s)
        out.write(pcmBuf.array())
        return out.toByteArray()
    }

    /**
     * Appends [finalSegment] onto [committed] while deduplicating any overlapping
     * trailing/leading words emitted across rolling neural STT windows.
     */
    fun stitchSegment(committed: String, finalSegment: String): String {
        val base = committed.trim()
        val incoming = finalSegment.trim().replace(Regex("\\s+"), " ")
        if (incoming.isEmpty()) return base
        if (base.isEmpty()) return incoming

        val baseWords = base.split(Regex("\\s+"))
        val inWords = incoming.split(Regex("\\s+"))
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
 * 100% silent continuous `AudioRecord` (16kHz, 16-bit mono PCM) + real on-device ARM64 neural STT
 * (`sherpa-onnx` Whisper multilingual INT8 ONNX — Hindi + English + Hinglish, zero paid API,
 * zero system beep, zero 2-second silence cutoff, zero localhost HTTP ports).
 */
class LiveVoiceTranscriber(
    private val context: Context,
    private val prootLauncher: PRootLauncher,
    private val onFatalError: (String) -> Unit = {}
) {
    private val modelManager = SttModelManager(context, prootLauncher)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(LiveVoiceState())
    val state: StateFlow<LiveVoiceState> = _state.asStateFlow()

    @Volatile
    private var keepListening = false
    @Volatile
    private var startedAtMs = 0L
    @Volatile
    private var audioRecord: AudioRecord? = null
    @Volatile
    private var installedAssets: SttInstalledAssets? = null

    private val pcmLock = Any()
    private val pendingSamples = mutableListOf<Short>()
    private var hadSpeechInPending = false
    private var captureJob: Job? = null
    private var decodeJob: Job? = null
    private var timerJob: Job? = null
    private var setupJob: Job? = null

    fun start(initialDraft: String) {
        if (keepListening || setupJob?.isActive == true) return
        startedAtMs = System.currentTimeMillis()
        _state.value = LiveVoiceState(
            isListening = true,
            isPreparingEngine = !modelManager.isReady(),
            setupProgressPercent = if (modelManager.isReady()) 100 else 0,
            setupStatusLabel = if (modelManager.isReady()) "" else "Preparing voice engine \u00b7 0%",
            preVoiceDraft = initialDraft,
            committedText = "",
            livePartialText = "",
            normalizedRms = 0f,
            elapsedSeconds = 0,
            errorMessage = null
        )

        setupJob = scope.launch {
            val ready = modelManager.ensureInstalled { pct, label ->
                _state.value = _state.value.copy(
                    isListening = true,
                    isPreparingEngine = pct < 100,
                    setupProgressPercent = pct,
                    setupStatusLabel = if (pct < 100) label else ""
                )
            }
            ready.onSuccess { assets ->
                installedAssets = assets
                _state.value = _state.value.copy(
                    isPreparingEngine = false,
                    setupProgressPercent = 100,
                    setupStatusLabel = ""
                )
                beginSilentPcmCapture()
            }.onFailure { err ->
                val msg = err.message ?: "Offline voice engine unavailable"
                stopInternal()
                _state.value = _state.value.copy(
                    isListening = false,
                    isPreparingEngine = false,
                    setupStatusLabel = "",
                    errorMessage = msg,
                    normalizedRms = 0f
                )
                onFatalError(msg)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun beginSilentPcmCapture() {
        val sampleRate = LiveVoiceTranscriptMerger.SAMPLE_RATE_HZ
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(sampleRate / 4)

        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        }.getOrNull()

        if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder?.release() }
            val msg = "Microphone audio unavailable"
            _state.value = _state.value.copy(isListening = false, errorMessage = msg)
            onFatalError(msg)
            return
        }

        audioRecord = recorder
        keepListening = true
        synchronized(pcmLock) {
            pendingSamples.clear()
            hadSpeechInPending = false
        }
        startedAtMs = System.currentTimeMillis()
        runCatching { recorder.startRecording() }.onFailure {
            runCatching { recorder.release() }
            audioRecord = null
            val msg = "Failed to start microphone"
            _state.value = _state.value.copy(isListening = false, errorMessage = msg)
            onFatalError(msg)
            return
        }

        // Live elapsed timer
        timerJob = scope.launch {
            while (isActive && keepListening) {
                val secs = ((System.currentTimeMillis() - startedAtMs) / 1000L).toInt().coerceAtLeast(0)
                _state.value = _state.value.copy(elapsedSeconds = secs)
                delay(500L)
            }
        }

        // Continuous silent PCM capture loop (never auto-stops on silence!)
        captureJob = scope.launch {
            val readBuf = ShortArray(1024)
            var lastVoiceMs = System.currentTimeMillis()
            while (isActive && keepListening) {
                val n = recorder.read(readBuf, 0, readBuf.size)
                if (n <= 0) {
                    delay(10L)
                    continue
                }
                val targetRms = LiveVoiceTranscriptMerger.computePcmRms(readBuf, n)
                val cur = _state.value
                val damped = LiveVoiceTranscriptMerger.smoothRms(cur.normalizedRms, targetRms)
                _state.value = cur.copy(normalizedRms = damped)

                val now = System.currentTimeMillis()
                val speaking = LiveVoiceTranscriptMerger.isVoiceActive(targetRms)
                if (speaking) lastVoiceMs = now
                val silenceMs = (now - lastVoiceMs).coerceAtLeast(0L)

                var chunkToDecode: ShortArray? = null
                synchronized(pcmLock) {
                    for (i in 0 until n) pendingSamples += readBuf[i]
                    if (speaking) hadSpeechInPending = true
                    // Cap silent pre-roll strictly to avoid unbounded memory during long 15s+ pauses
                    if (!hadSpeechInPending && pendingSamples.size > LiveVoiceTranscriptMerger.SAMPLE_RATE_HZ / 2) {
                        val drop = pendingSamples.size - LiveVoiceTranscriptMerger.SAMPLE_RATE_HZ / 2
                        pendingSamples.subList(0, drop).clear()
                    }
                    if (LiveVoiceTranscriptMerger.shouldEmitChunk(
                            bufferedSamples = pendingSamples.size,
                            hadSpeechInWindow = hadSpeechInPending,
                            silenceMs = silenceMs
                        ) && decodeJob?.isActive != true
                    ) {
                        chunkToDecode = pendingSamples.toShortArray()
                        pendingSamples.clear()
                        hadSpeechInPending = false
                    }
                }

                chunkToDecode?.let { samples ->
                    decodeJob = scope.launch {
                        decodeAndStitchChunk(samples)
                    }
                }
            }
        }
    }

    private suspend fun decodeAndStitchChunk(samples: ShortArray) {
        val assets = installedAssets ?: return
        if (samples.size < 1600) return
        val wav = LiveVoiceTranscriptMerger.encodeWav16kMono(samples)
        val text = modelManager.transcribeWavFile(assets, wav).trim()
        if (text.isNotEmpty() && keepListening) {
            val cur = _state.value
            val merged = LiveVoiceTranscriptMerger.stitchSegment(cur.committedText, text)
            _state.value = cur.copy(committedText = merged, livePartialText = "")
        }
    }

    /** Cancels listening, discards spoken transcript, and returns exact pre-voice draft. */
    fun cancel(): String {
        val restored = _state.value.preVoiceDraft
        stopInternal()
        _state.value = LiveVoiceState(isListening = false)
        return restored
    }

    /**
     * Stops listening cleanly, flushes trailing buffered PCM so the final spoken words
     * are never clipped, and returns the full combined transcript (`preVoiceDraft + spoken`).
     */
    fun stopAndKeepTranscript(): String {
        val trailingSamples: ShortArray?
        val hadSpeech: Boolean
        synchronized(pcmLock) {
            hadSpeech = hadSpeechInPending
            trailingSamples = if (hadSpeech && pendingSamples.size >= 1600) {
                pendingSamples.toShortArray()
            } else null
            pendingSamples.clear()
            hadSpeechInPending = false
        }
        val activeAssets = installedAssets
        stopInternal()

        if (trailingSamples != null && activeAssets != null) {
            runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(4_500L) {
                    val wav = LiveVoiceTranscriptMerger.encodeWav16kMono(trailingSamples)
                    val tailText = modelManager.transcribeWavFile(activeAssets, wav).trim()
                    if (tailText.isNotEmpty()) {
                        val cur = _state.value
                        val merged = LiveVoiceTranscriptMerger.stitchSegment(cur.committedText, tailText)
                        _state.value = cur.copy(committedText = merged, livePartialText = "")
                    }
                }
            }
        }
        val combined = _state.value.combinedFullText
        _state.value = LiveVoiceState(isListening = false)
        return combined
    }

    private fun stopInternal() {
        keepListening = false
        setupJob?.cancel()
        setupJob = null
        timerJob?.cancel()
        timerJob = null
        captureJob?.cancel()
        captureJob = null
        decodeJob?.cancel()
        decodeJob = null
        val rec = audioRecord
        audioRecord = null
        runCatching { rec?.stop() }
        runCatching { rec?.release() }
    }

    fun destroy() {
        stopInternal()
        _state.value = LiveVoiceState(isListening = false)
    }
}
