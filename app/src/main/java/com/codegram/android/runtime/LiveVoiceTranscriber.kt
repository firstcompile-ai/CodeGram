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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

data class LiveVoiceState(
    val isListening: Boolean = false,
    val isDownloadingModel: Boolean = false,
    val downloadProgressPercent: Int = 0,
    val statusLabel: String = "",
    val language: VoiceLang = VoiceLang.EN_IN,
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
 * Pure JVM-testable Vosk JSON output parser.
 */
object VoskJsonParser {
    fun parseResultText(json: String): String {
        if (json.isBlank()) return ""
        return runCatching {
            JSONObject(json).optString("text", "").trim().replace(Regex("\\s+"), " ")
        }.getOrDefault("")
    }

    fun parsePartialText(json: String): String {
        if (json.isBlank()) return ""
        return runCatching {
            JSONObject(json).optString("partial", "").trim().replace(Regex("\\s+"), " ")
        }.getOrDefault("")
    }
}

/**
 * Pure JVM-testable PCM RMS math, elapsed timer formatting, and duplicate-free
 * continuous multi-segment transcript stitching.
 */
object LiveVoiceTranscriptMerger {
    const val SAMPLE_RATE_HZ = 16_000
    private const val RMS_MIN_DB = -2f
    private const val RMS_MAX_DB = 10f

    fun normalizeRms(rmsdB: Float): Float {
        if (rmsdB.isNaN()) return 0f
        return ((rmsdB - RMS_MIN_DB) / (RMS_MAX_DB - RMS_MIN_DB)).coerceIn(0f, 1f)
    }

    /** Computes real normalized RMS energy (`0f..1f`) directly from 16-bit signed PCM shorts. */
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

    /** Computes real normalized RMS energy (`0f..1f`) directly from little-endian 16-bit mono PCM bytes. */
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

    /**
     * Appends [finalSegment] onto [committed] while deduplicating overlapping boundary words
     * and collapsing redundant spaces cleanly.
     */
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
 * Pure JVM-testable session state controller guarding against:
 * - Stale transcript leakage across `startListening()` / `cancel()` / `stop()`
 * - Concurrent overwrites between the independent elapsed timer and Vosk audio I/O loop
 * - Late chunk resurrection from a previously cancelled/stopped session generation
 */
class LiveVoiceSessionController(initialLang: VoiceLang = VoiceLang.EN_IN) {
    private val generationCounter = AtomicLong(0L)
    private val _state = MutableStateFlow(LiveVoiceState(language = initialLang))
    val state: StateFlow<LiveVoiceState> = _state.asStateFlow()

    val currentGeneration: Long
        get() = generationCounter.get()

    fun beginSession(
        initialDraft: String,
        lang: VoiceLang,
        needsDownload: Boolean
    ): Long {
        val gen = generationCounter.incrementAndGet()
        _state.value = LiveVoiceState(
            isListening = true,
            isDownloadingModel = needsDownload,
            downloadProgressPercent = if (needsDownload) 0 else 100,
            statusLabel = if (needsDownload) "Downloading voice model \u00b7 0%" else "",
            language = lang,
            preVoiceDraft = initialDraft,
            committedText = "",
            livePartialText = "",
            normalizedRms = 0f,
            elapsedSeconds = 0,
            errorMessage = null
        )
        return gen
    }

    fun beginLanguageSwitch(
        targetLang: VoiceLang,
        needsDownload: Boolean
    ): Long {
        val snapshot = _state.value
        val preservedDraft = snapshot.preVoiceDraft
        val preservedCommitted = snapshot.combinedSpokenText
        val preservedElapsed = snapshot.elapsedSeconds
        val gen = generationCounter.incrementAndGet()
        _state.value = LiveVoiceState(
            isListening = true,
            isDownloadingModel = needsDownload,
            downloadProgressPercent = if (needsDownload) 0 else 100,
            statusLabel = if (needsDownload) "Downloading voice model \u00b7 0%" else "",
            language = targetLang,
            preVoiceDraft = preservedDraft,
            committedText = preservedCommitted,
            livePartialText = "",
            normalizedRms = 0f,
            elapsedSeconds = preservedElapsed,
            errorMessage = null
        )
        return gen
    }

    fun setIdleLanguage(lang: VoiceLang) {
        _state.update { it.copy(language = lang) }
    }

    fun updateDownloadProgress(gen: Long, pct: Int, label: String) {
        _state.update { cur ->
            if (gen != generationCounter.get() || !cur.isListening) return@update cur
            cur.copy(
                isDownloadingModel = pct < 100,
                downloadProgressPercent = pct,
                statusLabel = label
            )
        }
    }

    fun markModelReady(gen: Long) {
        _state.update { cur ->
            if (gen != generationCounter.get() || !cur.isListening) return@update cur
            cur.copy(
                isDownloadingModel = false,
                downloadProgressPercent = 100,
                statusLabel = ""
            )
        }
    }

    fun updateElapsed(gen: Long, elapsedSeconds: Int) {
        val safeSecs = elapsedSeconds.coerceAtLeast(0)
        _state.update { cur ->
            if (gen != generationCounter.get() || !cur.isListening) return@update cur
            if (cur.elapsedSeconds == safeSecs) return@update cur
            cur.copy(elapsedSeconds = safeSecs)
        }
    }

    fun applyPartialChunk(gen: Long, partialText: String, targetRms: Float) {
        _state.update { cur ->
            if (gen != generationCounter.get() || !cur.isListening) return@update cur
            val dampedRms = LiveVoiceTranscriptMerger.smoothRms(cur.normalizedRms, targetRms)
            cur.copy(
                livePartialText = partialText,
                normalizedRms = dampedRms
            )
        }
    }

    fun applyFinalChunk(gen: Long, finalText: String, targetRms: Float) {
        _state.update { cur ->
            if (gen != generationCounter.get() || !cur.isListening) return@update cur
            val dampedRms = LiveVoiceTranscriptMerger.smoothRms(cur.normalizedRms, targetRms)
            val merged = if (finalText.isNotEmpty()) {
                LiveVoiceTranscriptMerger.stitchSegment(cur.committedText, finalText)
            } else {
                cur.committedText
            }
            cur.copy(
                committedText = merged,
                livePartialText = "",
                normalizedRms = dampedRms
            )
        }
    }

    fun failSession(gen: Long, message: String): Boolean {
        if (!generationCounter.compareAndSet(gen, gen + 1L)) return false
        _state.update { cur ->
            LiveVoiceState(
                isListening = false,
                isDownloadingModel = false,
                downloadProgressPercent = 0,
                statusLabel = "",
                language = cur.language,
                preVoiceDraft = cur.preVoiceDraft,
                committedText = "",
                livePartialText = "",
                normalizedRms = 0f,
                elapsedSeconds = 0,
                errorMessage = message
            )
        }
        return true
    }

    fun cancel(lang: VoiceLang): String {
        val restored = _state.value.preVoiceDraft
        generationCounter.incrementAndGet()
        _state.value = freshIdleState(lang)
        return restored
    }

    fun invalidateForStop(): Long = generationCounter.incrementAndGet()

    fun completeStop(lang: VoiceLang, flushedFinalText: String, snapshot: LiveVoiceState): String {
        val merged = when {
            flushedFinalText.isNotEmpty() -> LiveVoiceTranscriptMerger.stitchSegment(snapshot.committedText, flushedFinalText)
            snapshot.livePartialText.isNotBlank() -> LiveVoiceTranscriptMerger.stitchSegment(snapshot.committedText, snapshot.livePartialText)
            else -> snapshot.committedText
        }
        val combined = LiveVoiceTranscriptMerger.combineFullTranscript(snapshot.preVoiceDraft, merged, "")
        generationCounter.incrementAndGet()
        _state.value = freshIdleState(lang)
        return combined
    }

    fun reset(lang: VoiceLang) {
        generationCounter.incrementAndGet()
        _state.value = freshIdleState(lang)
    }

    private fun freshIdleState(lang: VoiceLang): LiveVoiceState = LiveVoiceState(
        isListening = false,
        isDownloadingModel = false,
        downloadProgressPercent = 0,
        statusLabel = "",
        language = lang,
        preVoiceDraft = "",
        committedText = "",
        livePartialText = "",
        normalizedRms = 0f,
        elapsedSeconds = 0,
        errorMessage = null
    )
}

/**
 * 100% real, silent, continuous on-device streaming speech-to-text engine powered by
 * Vosk Android (`com.alphacephei:vosk-android:0.3.75`) + raw `AudioRecord` (16kHz, 16-bit mono PCM).
 *
 * - ZERO Android `SpeechRecognizer` / `RecognizerIntent`
 * - ZERO system start/stop beep sounds
 * - ZERO 2-second silence cutoff (runs continuously until user taps Cancel, Stop, or Send)
 * - ZERO fake/mock/simulated words
 * - ~100ms live word-by-word streaming (`en-IN` default & `hi-IN` switchable)
 */
class LiveVoiceTranscriber(
    private val context: Context,
    private val onFatalError: (String) -> Unit = {}
) {
    private val modelManager = VoskModelManager(context.applicationContext)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val timerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val controller = LiveVoiceSessionController()
    val state: StateFlow<LiveVoiceState> = controller.state

    @Volatile
    private var keepListening = false
    @Volatile
    private var startedAtMs = 0L
    @Volatile
    private var activeLang: VoiceLang = VoiceLang.EN_IN

    private val engineLock = Any()
    private var loadedModelLang: VoiceLang? = null
    private var loadedModel: Model? = null
    private var activeRecognizer: Recognizer? = null
    private var activeAudioRecord: AudioRecord? = null

    private var setupJob: Job? = null
    private var captureJob: Job? = null
    private var timerJob: Job? = null

    fun start(initialDraft: String, lang: VoiceLang = activeLang) {
        startListening(initialDraft, lang)
    }

    /**
     * Strictly resets all transient voice fields (`committedText`, `livePartialText`,
     * `elapsedSeconds`, `normalizedRms`) before starting a fresh Vosk session.
     */
    fun startListening(initialDraft: String = "", lang: VoiceLang = activeLang) {
        activeLang = lang
        stopStreamsOnly(cancelSetup = true)
        val needsDownload = !modelManager.isModelReady(lang)
        startedAtMs = System.currentTimeMillis()
        val generation = controller.beginSession(
            initialDraft = initialDraft,
            lang = lang,
            needsDownload = needsDownload
        )
        keepListening = true
        launchElapsedTimer(generation)
        launchModelAndCapture(lang, generation)
    }

    /** Switches live between Indian English (`en-IN`) and Hindi (`hi-IN`) seamlessly. */
    fun switchLanguage(targetLang: VoiceLang) {
        val snapshot = state.value
        val wasActive = snapshot.isListening || keepListening || setupJob?.isActive == true
        if (targetLang == activeLang && wasActive) return
        activeLang = targetLang
        if (!wasActive) {
            controller.setIdleLanguage(targetLang)
            return
        }
        stopStreamsOnly(cancelSetup = true)
        val needsDownload = !modelManager.isModelReady(targetLang)
        val generation = controller.beginLanguageSwitch(targetLang, needsDownload)
        keepListening = true
        launchElapsedTimer(generation)
        launchModelAndCapture(targetLang, generation)
    }

    private fun launchElapsedTimer(generation: Long) {
        timerJob?.cancel()
        timerJob = timerScope.launch {
            while (isActive && keepListening && generation == controller.currentGeneration) {
                val secs = ((System.currentTimeMillis() - startedAtMs) / 1000L).toInt().coerceAtLeast(0)
                controller.updateElapsed(generation, secs)
                delay(250L)
            }
        }
    }

    private fun launchModelAndCapture(lang: VoiceLang, generation: Long) {
        setupJob = ioScope.launch {
            try {
                val result = modelManager.ensureModelReady(lang) { pct, label ->
                    controller.updateDownloadProgress(generation, pct, label)
                }
                if (!isActive || !keepListening || generation != controller.currentGeneration) return@launch

                val modelDir = result.getOrElse { err ->
                    surfaceFatalError(generation, err.message ?: "Failed to load voice model", cancelSetup = false)
                    return@launch
                }

                val model = runCatching {
                    synchronized(engineLock) {
                        if (loadedModelLang == lang && loadedModel != null) {
                            loadedModel!!
                        } else {
                            runCatching { loadedModel?.close() }
                            loadedModel = null
                            loadedModelLang = null
                            Model(modelDir.absolutePath).also {
                                loadedModel = it
                                loadedModelLang = lang
                            }
                        }
                    }
                }.getOrElse { err ->
                    surfaceFatalError(
                        generation,
                        "Voice model failed to initialize: ${err.message ?: "error"}",
                        cancelSetup = false
                    )
                    return@launch
                }

                if (!isActive || !keepListening || generation != controller.currentGeneration) return@launch

                controller.markModelReady(generation)
                beginSilentVoskCapture(model, generation)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                surfaceFatalError(
                    generation,
                    "Voice initialization error: ${t.message ?: t.javaClass.simpleName}",
                    cancelSetup = false
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun beginSilentVoskCapture(model: Model, generation: Long) {
        val sampleRate = LiveVoiceTranscriptMerger.SAMPLE_RATE_HZ
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            surfaceFatalError(generation, "Microphone buffer unavailable ($minBuf)", cancelSetup = false)
            return
        }

        val recognizer = runCatching {
            Recognizer(model, sampleRate.toFloat())
        }.getOrElse { err ->
            surfaceFatalError(
                generation,
                "Voice recognizer unavailable: ${err.message ?: "error"}",
                cancelSetup = false
            )
            return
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
            runCatching { recognizer.close() }
            surfaceFatalError(generation, "Microphone audio unavailable", cancelSetup = false)
            return
        }

        if (!keepListening || generation != controller.currentGeneration) {
            runCatching { recorder.release() }
            runCatching { recognizer.close() }
            return
        }

        synchronized(engineLock) {
            activeRecognizer = recognizer
            activeAudioRecord = recorder
        }

        val startedOk = runCatching {
            recorder.startRecording()
            recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
        }.getOrElse { false }

        if (!startedOk) {
            surfaceFatalError(generation, "Failed to start microphone", cancelSetup = false)
            return
        }

        // Continuous silent ~100ms PCM (3200 bytes @ 16kHz 16-bit mono) -> Vosk loop on Dispatchers.IO.
        // NEVER auto-stops on silence and NEVER blocks the elapsed timer or UI thread.
        captureJob?.cancel()
        captureJob = ioScope.launch {
            val pcmBuffer = ByteArray(PCM_CHUNK_BYTES_100MS)
            try {
                while (isActive && keepListening && generation == controller.currentGeneration) {
                    val bytesRead = try {
                        recorder.read(pcmBuffer, 0, pcmBuffer.size)
                    } catch (t: Throwable) {
                        if (keepListening && generation == controller.currentGeneration) {
                            surfaceFatalError(
                                generation,
                                "Microphone read failed: ${t.message ?: t.javaClass.simpleName}",
                                cancelSetup = false
                            )
                        }
                        break
                    }

                    if (bytesRead < 0) {
                        if (keepListening && generation == controller.currentGeneration) {
                            surfaceFatalError(generation, "Microphone error ($bytesRead)", cancelSetup = false)
                        }
                        break
                    }
                    if (bytesRead == 0) {
                        delay(10L)
                        continue
                    }

                    // Real amplitude energy for 2C Prism Halo + Liquid Voice Dots
                    val targetRms = LiveVoiceTranscriptMerger.computePcmRmsFromBytes(pcmBuffer, bytesRead)

                    // Feed raw 16kHz PCM directly to Vosk streaming recognizer on Dispatchers.IO
                    val outcome = synchronized(engineLock) {
                        if (!keepListening || generation != controller.currentGeneration) return@synchronized null
                        val rec = activeRecognizer ?: return@synchronized null
                        val isFinal = rec.acceptWaveForm(pcmBuffer, bytesRead)
                        if (isFinal) {
                            Pair(true, rec.result.orEmpty())
                        } else {
                            Pair(false, rec.partialResult.orEmpty())
                        }
                    } ?: break

                    if (outcome.first) {
                        val finalText = VoskJsonParser.parseResultText(outcome.second)
                        controller.applyFinalChunk(generation, finalText, targetRms)
                    } else {
                        val partialText = VoskJsonParser.parsePartialText(outcome.second)
                        controller.applyPartialChunk(generation, partialText, targetRms)
                    }
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                surfaceFatalError(
                    generation,
                    "Voice recognition failed: ${t.message ?: t.javaClass.simpleName}",
                    cancelSetup = false
                )
            }
        }
    }

    private fun surfaceFatalError(generation: Long, message: String, cancelSetup: Boolean) {
        if (generation != controller.currentGeneration) return
        stopStreamsOnly(cancelSetup = cancelSetup)
        if (controller.failSession(generation, message)) {
            onFatalError(message)
        }
    }

    /** Cancels listening immediately, discards spoken text, resets state, and restores exact [preVoiceDraft]. */
    fun cancel(): String {
        val restored = controller.cancel(activeLang)
        stopStreamsOnly(cancelSetup = true)
        return restored
    }

    fun stop(): String = stopAndKeepTranscript()

    /**
     * Stops `AudioRecord`, flushes trailing spoken words via `recognizer.finalResult`,
     * resets all transient state cleanly, and returns full combined text (`preVoiceDraft + spoken`).
     */
    fun stopAndKeepTranscript(): String {
        val snapshot = state.value
        keepListening = false
        controller.invalidateForStop()
        val flushedFinalJson = stopAudioAndFlushFinalJson()
        val finalText = VoskJsonParser.parseResultText(flushedFinalJson)
        return controller.completeStop(activeLang, finalText, snapshot)
    }

    private fun stopAudioAndFlushFinalJson(): String {
        setupJob?.cancel()
        setupJob = null
        timerJob?.cancel()
        timerJob = null
        captureJob?.cancel()
        captureJob = null

        val recToRelease: AudioRecord?
        synchronized(engineLock) {
            recToRelease = activeAudioRecord
            activeAudioRecord = null
        }
        runCatching { recToRelease?.stop() }
        runCatching { recToRelease?.release() }

        return synchronized(engineLock) {
            val vRec = activeRecognizer
            activeRecognizer = null
            val flushed = runCatching { vRec?.finalResult.orEmpty() }.getOrDefault("")
            runCatching { vRec?.close() }
            flushed
        }
    }

    private fun stopStreamsOnly(cancelSetup: Boolean) {
        keepListening = false
        if (cancelSetup) {
            setupJob?.cancel()
            setupJob = null
        }
        timerJob?.cancel()
        timerJob = null
        captureJob?.cancel()
        captureJob = null

        val recToRelease: AudioRecord?
        val vRecToClose: Recognizer?
        synchronized(engineLock) {
            recToRelease = activeAudioRecord
            activeAudioRecord = null
            vRecToClose = activeRecognizer
            activeRecognizer = null
        }
        runCatching { recToRelease?.stop() }
        runCatching { recToRelease?.release() }
        runCatching { vRecToClose?.close() }
    }

    fun destroy() {
        controller.reset(activeLang)
        stopStreamsOnly(cancelSetup = true)
        synchronized(engineLock) {
            runCatching { loadedModel?.close() }
            loadedModel = null
            loadedModelLang = null
        }
    }

    companion object {
        // 16,000 samples/s * 2 bytes/sample * 0.1s = 3,200 bytes (~100ms chunk cadence)
        const val PCM_CHUNK_BYTES_100MS = 3_200
    }
}
