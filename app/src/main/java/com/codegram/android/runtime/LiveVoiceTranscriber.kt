package com.codegram.android.runtime

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class LiveVoiceState(
    val isListening: Boolean = false,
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
 * Pure JVM-testable helper for continuous speech stitching, RMS normalization,
 * elapsed formatting, and recoverable silence-error classification.
 */
object LiveVoiceTranscriptMerger {
    private const val RMS_MIN_DB = -2f
    private const val RMS_MAX_DB = 10f

    fun normalizeRms(rmsdB: Float): Float {
        if (rmsdB.isNaN()) return 0f
        return ((rmsdB - RMS_MIN_DB) / (RMS_MAX_DB - RMS_MIN_DB)).coerceIn(0f, 1f)
    }

    fun smoothRms(previous: Float, target: Float, alpha: Float = 0.28f): Float {
        val a = alpha.coerceIn(0.05f, 1f)
        return (previous + (target.coerceIn(0f, 1f) - previous) * a).coerceIn(0f, 1f)
    }

    /**
     * Appends [finalSegment] onto [committed] while deduplicating any overlapping
     * trailing/leading words emitted by Android SpeechRecognizer across restarts.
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

    fun isRecoverableSilenceError(errorCode: Int): Boolean =
        errorCode == SpeechRecognizer.ERROR_NO_MATCH || errorCode == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
}

/**
 * Real, zero-popup, continuous headless Android SpeechRecognizer engine.
 * Supports Hindi + English + Hinglish naturally via the device locale without
 * ever launching a system voice dialog or paid cloud API.
 */
class LiveVoiceTranscriber(
    private val context: Context,
    private val onFatalError: (String) -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var keepListening = false
    private var startedAtMs = 0L

    private val _state = MutableStateFlow(LiveVoiceState())
    val state: StateFlow<LiveVoiceState> = _state.asStateFlow()

    private val timerTick = object : Runnable {
        override fun run() {
            if (!keepListening) return
            val secs = ((System.currentTimeMillis() - startedAtMs) / 1000L).toInt().coerceAtLeast(0)
            _state.value = _state.value.copy(elapsedSeconds = secs)
            mainHandler.postDelayed(this, 500L)
        }
    }

    private fun buildIntent(): Intent {
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000L)
        }
    }

    fun start(initialDraft: String) {
        mainHandler.post {
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                val msg = "Speech recognition unavailable on this device"
                _state.value = LiveVoiceState(isListening = false, errorMessage = msg)
                onFatalError(msg)
                return@post
            }
            keepListening = true
            startedAtMs = System.currentTimeMillis()
            _state.value = LiveVoiceState(
                isListening = true,
                preVoiceDraft = initialDraft,
                committedText = "",
                livePartialText = "",
                normalizedRms = 0f,
                elapsedSeconds = 0,
                errorMessage = null
            )
            mainHandler.removeCallbacks(timerTick)
            mainHandler.postDelayed(timerTick, 500L)
            startRecognizerCycle()
        }
    }

    private fun startRecognizerCycle() {
        if (!keepListening) return
        runCatching {
            recognizer?.destroy()
            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onRmsChanged(rmsdB: Float) {
                    if (!keepListening) return
                    val cur = _state.value
                    val target = LiveVoiceTranscriptMerger.normalizeRms(rmsdB)
                    val damped = LiveVoiceTranscriptMerger.smoothRms(cur.normalizedRms, target)
                    _state.value = cur.copy(normalizedRms = damped)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!keepListening) return
                    val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (text.isNotEmpty()) {
                        _state.value = _state.value.copy(livePartialText = text)
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (!keepListening) return
                    val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    val cur = _state.value
                    val candidate = best.ifBlank { cur.livePartialText }
                    val merged = LiveVoiceTranscriptMerger.stitchSegment(cur.committedText, candidate)
                    _state.value = cur.copy(
                        committedText = merged,
                        livePartialText = ""
                    )
                    // Seamlessly continue listening across pauses until user taps Cancel / Stop / Send.
                    scheduleRestart(120L)
                }

                override fun onEndOfSpeech() {
                    // Do not terminate here — wait for onResults or onError to drive continuous loop.
                }

                override fun onError(error: Int) {
                    if (!keepListening) return
                    if (LiveVoiceTranscriptMerger.isRecoverableSilenceError(error)) {
                        val cur = _state.value
                        val flushed = if (cur.livePartialText.isNotBlank()) {
                            LiveVoiceTranscriptMerger.stitchSegment(cur.committedText, cur.livePartialText)
                        } else cur.committedText
                        _state.value = cur.copy(committedText = flushed, livePartialText = "", normalizedRms = 0f)
                        scheduleRestart(180L)
                    } else if (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                        scheduleRestart(260L)
                    } else {
                        val msg = when (error) {
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required"
                            SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error"
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Voice network error — check connection"
                            else -> "Voice input stopped"
                        }
                        stopInternal()
                        _state.value = _state.value.copy(isListening = false, errorMessage = msg, normalizedRms = 0f)
                        onFatalError(msg)
                    }
                }
            })
            recognizer = sr
            sr.startListening(buildIntent())
        }.onFailure {
            stopInternal()
            val msg = "Voice input failed to start"
            _state.value = LiveVoiceState(isListening = false, errorMessage = msg)
            onFatalError(msg)
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!keepListening) return
        mainHandler.postDelayed({
            if (keepListening) startRecognizerCycle()
        }, delayMs)
    }

    /** Cancels listening, discards spoken transcript, and returns exact pre-voice draft. */
    fun cancel(): String {
        val restored = _state.value.preVoiceDraft
        stopInternal()
        _state.value = LiveVoiceState(isListening = false)
        return restored
    }

    /** Stops listening and returns the full combined transcript (`preVoiceDraft + spoken`). */
    fun stopAndKeepTranscript(): String {
        val combined = _state.value.combinedFullText
        stopInternal()
        _state.value = LiveVoiceState(isListening = false)
        return combined
    }

    private fun stopInternal() {
        keepListening = false
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { recognizer?.stopListening() }
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    fun destroy() {
        mainHandler.post {
            stopInternal()
            _state.value = LiveVoiceState(isListening = false)
        }
    }
}
