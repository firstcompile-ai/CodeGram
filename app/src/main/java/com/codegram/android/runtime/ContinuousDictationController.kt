package com.codegram.android.runtime

/**
 * Small scheduling abstraction so the continuous dictation controller can be
 * exercised deterministically on the JVM with a fake clock while production
 * posts every delayed action to the Android main looper.
 */
interface ScheduledVoiceTask {
    fun cancel()
}

interface VoiceDelayedScheduler {
    fun schedule(delayMs: Long, action: () -> Unit): ScheduledVoiceTask
}

interface ContinuousSpeechListener {
    fun onReady(segmentId: Long)
    fun onRmsChanged(segmentId: Long, rmsdB: Float)
    fun onPartialResult(segmentId: Long, text: String)
    fun onFinalResult(segmentId: Long, payload: SpeechResultPayload)
    fun onError(segmentId: Long, errorCode: Int, message: String)
}

/**
 * Continuous device-speech recognizer contract. Implementations may reuse one
 * underlying `SpeechRecognizer` across segments; [cancelAndDestroy] is reserved
 * for recovery from `ERROR_CLIENT` / `ERROR_RECOGNIZER_BUSY` (and final cleanup).
 */
interface ContinuousSpeechRecognizer {
    fun isAvailable(): Boolean
    fun startListening(
        segmentId: Long,
        languageTag: String,
        listener: ContinuousSpeechListener
    )
    fun stopListening()
    fun cancelAndDestroy()
    fun destroy()
}

data class DictationSegment(
    val id: Long,
    val text: String
)

enum class DictationEndReason {
    STOPPED,
    SENT,
    ERROR,
    SILENCE_TIMEOUT,
    BACKGROUND,
    MANUAL_EDIT,
    CANCELLED
}

data class DictationEndResult(
    val combinedText: String,
    val errorMessage: String? = null,
    val reason: DictationEndReason,
    val sendRequested: Boolean = false
)

/**
 * Pure, JVM-testable continuous dictation session controller.
 *
 * Text is always composed as `originalDraft + committedSegments + currentPartial`
 * with clean spacing. Segments have monotonically increasing IDs; callbacks from
 * old IDs, duplicate finals for the same ID, and repeated Stop/Send taps are
 * ignored. Speech is never de-duplicated by comparing words, so repeated speech
 * such as "hello hello" is preserved exactly.
 */
class ContinuousDictationController(
    private val recognizer: ContinuousSpeechRecognizer,
    private val scheduler: VoiceDelayedScheduler,
    private val languageTag: String,
    private val silenceTimeoutMs: Long = DEFAULT_SILENCE_TIMEOUT_MS,
    private val stopWaitMs: Long = DEFAULT_STOP_WAIT_MS,
    private val onTextChanged: (combinedText: String, committedText: String, partialText: String) -> Unit = { _, _, _ -> },
    private val onRmsChanged: (Float) -> Unit = {},
    private val onSessionEnded: (DictationEndResult) -> Unit = {}
) {
    private var originalDraftInternal: String = ""
    private val committedInternal = mutableListOf<DictationSegment>()
    private var currentPartialInternal: String = ""
    private var activeSegmentIdInternal: Long? = null
    private var nextSegmentIdInternal: Long = 1L

    private var activeInternal: Boolean = false
    private var stoppingInternal: Boolean = false
    private var sendRequestedInternal: Boolean = false
    private var endedInternal: Boolean = false

    private var consecutiveTransientErrors: Int = 0
    private var lastSilenceErrorCode: Int = SpeechRecognizerErrorMapper.ERROR_SPEECH_TIMEOUT

    private var restartTask: ScheduledVoiceTask? = null
    private var silenceTask: ScheduledVoiceTask? = null
    private var stopWaitTask: ScheduledVoiceTask? = null

    val isActive: Boolean
        get() = synchronized(this) { activeInternal && !endedInternal }

    val isStopping: Boolean
        get() = synchronized(this) { stoppingInternal }

    val isEnded: Boolean
        get() = synchronized(this) { endedInternal }

    val originalDraft: String
        get() = synchronized(this) { originalDraftInternal }

    val activeSegmentId: Long?
        get() = synchronized(this) { activeSegmentIdInternal }

    val currentPartialText: String
        get() = synchronized(this) { currentPartialInternal }

    val committedSegments: List<DictationSegment>
        get() = synchronized(this) { committedInternal.toList() }

    val combinedText: String
        get() = synchronized(this) { composeTextLocked() }

    private val recognitionListener = object : ContinuousSpeechListener {
        override fun onReady(segmentId: Long) {
            // Listening state intentionally stays active across silent restarts.
        }

        override fun onRmsChanged(segmentId: Long, rmsdB: Float) {
            val deliver = synchronized(this@ContinuousDictationController) {
                if (!activeInternal || endedInternal) return
                if (segmentId != activeSegmentIdInternal) return
                true
            }
            if (deliver) this@ContinuousDictationController.onRmsChanged(rmsdB)
        }

        override fun onPartialResult(segmentId: Long, text: String) {
            onPartialResultInternal(segmentId, text)
        }

        override fun onFinalResult(segmentId: Long, payload: SpeechResultPayload) {
            onFinalResultInternal(segmentId, payload)
        }

        override fun onError(segmentId: Long, errorCode: Int, message: String) {
            onErrorInternal(segmentId, errorCode, message)
        }
    }

    @Synchronized
    fun start(initialDraft: String): Boolean {
        cancelAllTasksLocked()
        originalDraftInternal = initialDraft
        committedInternal.clear()
        currentPartialInternal = ""
        activeSegmentIdInternal = null
        nextSegmentIdInternal = 1L
        activeInternal = true
        stoppingInternal = false
        sendRequestedInternal = false
        endedInternal = false
        consecutiveTransientErrors = 0
        lastSilenceErrorCode = SpeechRecognizerErrorMapper.ERROR_SPEECH_TIMEOUT

        if (!recognizer.isAvailable()) {
            val message = "Android SpeechRecognizer is unavailable on this device. (code -1)"
            finishErrorLocked(message, DictationEndReason.ERROR)
            return false
        }

        scheduleSilenceWatchdogLocked()
        startNextSegmentLocked()
        return true
    }

    @Synchronized
    fun stop(): Boolean {
        return requestStopLocked(send = false)
    }

    @Synchronized
    fun send(): Boolean {
        return requestStopLocked(send = true)
    }

    /**
     * Cancels timers/restarts/pending send, destroys the recognizer, and restores
     * the original draft synchronously.
     */
    @Synchronized
    fun cancel(): String {
        val restored = originalDraftInternal
        if (endedInternal) {
            return restored
        }
        cancelAllTasksLocked()
        activeInternal = false
        stoppingInternal = false
        sendRequestedInternal = false
        endedInternal = true
        activeSegmentIdInternal = null
        currentPartialInternal = ""
        committedInternal.clear()
        recognizer.destroy()
        return restored
    }

    /**
     * Stops the microphone immediately (ON_STOP / screen dispose / thread switch),
     * keeps all captured text, cancels pending sends and never emits a send callback.
     */
    @Synchronized
    fun endForBackground(): String {
        val preserved = composeTextLocked()
        if (endedInternal) return preserved
        val segmentId = activeSegmentIdInternal
        if (segmentId != null && currentPartialInternal.isNotBlank()) {
            committedInternal.add(
                DictationSegment(segmentId, normalizeSpeechText(currentPartialInternal))
            )
        }
        activeSegmentIdInternal = null
        currentPartialInternal = ""
        cancelAllTasksLocked()
        activeInternal = false
        stoppingInternal = false
        sendRequestedInternal = false
        endedInternal = true
        recognizer.destroy()
        return preserved
    }

    /**
     * Ends the session immediately when the user manually edits the composer.
     * The edited text wins and no stale speech callback can overwrite it.
     */
    @Synchronized
    fun endForManualEdit(editedText: String): String {
        cancelAllTasksLocked()
        activeInternal = false
        stoppingInternal = false
        sendRequestedInternal = false
        endedInternal = true
        activeSegmentIdInternal = null
        originalDraftInternal = editedText
        committedInternal.clear()
        currentPartialInternal = ""
        recognizer.destroy()
        return editedText
    }

    private fun requestStopLocked(send: Boolean): Boolean {
        if (!activeInternal || endedInternal || stoppingInternal) return false
        stoppingInternal = true
        sendRequestedInternal = send
        cancelRestartTaskLocked()
        cancelSilenceTaskLocked()
        if (activeSegmentIdInternal == null) {
            // No active recognizer segment (for example during the 250 ms
            // inter-segment delay): nothing to finalize, finish immediately.
            finishStopLocked(errorMessage = null)
            return true
        }
        recognizer.stopListening()
        stopWaitTask?.cancel()
        stopWaitTask = scheduler.schedule(stopWaitMs) {
            onStopTimeoutDue()
        }
        return true
    }

    @Synchronized
    private fun onStopTimeoutDue() {
        stopWaitTask = null
        if (!activeInternal || endedInternal || !stoppingInternal) return
        val segmentId = activeSegmentIdInternal
        activeSegmentIdInternal = null
        if (segmentId != null && currentPartialInternal.isNotBlank()) {
            committedInternal.add(
                DictationSegment(segmentId, normalizeSpeechText(currentPartialInternal))
            )
            currentPartialInternal = ""
            notifyTextChangedLocked()
        }
        finishStopLocked(errorMessage = null)
    }

    @Synchronized
    private fun onPartialResultInternal(segmentId: Long, text: String) {
        if (!activeInternal || endedInternal) return
        if (segmentId != activeSegmentIdInternal) return
        val clean = normalizeSpeechText(text)
        if (clean.isEmpty()) return
        currentPartialInternal = clean
        if (!stoppingInternal) {
            resetSilenceWatchdogLocked()
        }
        notifyTextChangedLocked()
    }

    @Synchronized
    private fun onFinalResultInternal(segmentId: Long, payload: SpeechResultPayload) {
        if (!activeInternal || endedInternal) return
        if (segmentId != activeSegmentIdInternal) return

        // Mark this segment finalized before any further callback can arrive.
        activeSegmentIdInternal = null
        val finalText = normalizeSpeechText(
            SpeechTranscriptExtractor.extractTranscript(payload, currentPartialInternal)
        )
        if (finalText.isNotEmpty()) {
            committedInternal.add(DictationSegment(segmentId, finalText))
            currentPartialInternal = ""
            consecutiveTransientErrors = 0
            resetSilenceWatchdogLocked()
        } else {
            currentPartialInternal = ""
        }
        notifyTextChangedLocked()

        if (stoppingInternal) {
            finishStopLocked(errorMessage = null)
            return
        }
        scheduleRestartLocked(RESULT_RESTART_DELAY_MS)
    }

    @Synchronized
    private fun onErrorInternal(segmentId: Long, errorCode: Int, message: String) {
        if (!activeInternal || endedInternal) return
        if (segmentId != activeSegmentIdInternal) return

        activeSegmentIdInternal = null
        if (currentPartialInternal.isNotBlank()) {
            committedInternal.add(
                DictationSegment(segmentId, normalizeSpeechText(currentPartialInternal))
            )
            currentPartialInternal = ""
            notifyTextChangedLocked()
        }

        val readable = readableErrorWithCode(errorCode, message)
        val recoverable = isRecoverableError(errorCode)

        if (stoppingInternal) {
            // Errors such as NO_MATCH/SPEECH_TIMEOUT/BUSY are normal when
            // stopListening() is called. Finish as a regular Stop/Send with the
            // best available text instead of flashing an error or dropping Send.
            finishStopLocked(errorMessage = if (recoverable) null else readable)
            return
        }

        when (errorCode) {
            SpeechRecognizerErrorMapper.ERROR_NO_MATCH,
            SpeechRecognizerErrorMapper.ERROR_SPEECH_TIMEOUT -> {
                lastSilenceErrorCode = errorCode
                scheduleRestartLocked(SILENCE_ERROR_RESTART_DELAY_MS)
            }

            SpeechRecognizerErrorMapper.ERROR_CLIENT,
            SpeechRecognizerErrorMapper.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizerErrorMapper.ERROR_SERVER,
            SpeechRecognizerErrorMapper.ERROR_SERVER_DISCONNECTED,
            SpeechRecognizerErrorMapper.ERROR_NETWORK_TIMEOUT -> {
                consecutiveTransientErrors += 1
                if (consecutiveTransientErrors >= MAX_CONSECUTIVE_TRANSIENT_ERRORS) {
                    finishErrorLocked(readable, DictationEndReason.ERROR)
                    return
                }
                if (errorCode == SpeechRecognizerErrorMapper.ERROR_CLIENT ||
                    errorCode == SpeechRecognizerErrorMapper.ERROR_RECOGNIZER_BUSY
                ) {
                    // Only these two errors require recreating the recognizer.
                    recognizer.cancelAndDestroy()
                }
                val delay = TRANSIENT_BACKOFF_MS[consecutiveTransientErrors - 1]
                scheduleRestartLocked(delay)
            }

            else -> {
                // INSUFFICIENT_PERMISSIONS, NETWORK, AUDIO, TOO_MANY_REQUESTS,
                // language errors (after one-time locale retry), and unknown codes.
                finishErrorLocked(readable, DictationEndReason.ERROR)
            }
        }
    }

    private fun isRecoverableError(errorCode: Int): Boolean = when (errorCode) {
        SpeechRecognizerErrorMapper.ERROR_NO_MATCH,
        SpeechRecognizerErrorMapper.ERROR_SPEECH_TIMEOUT,
        SpeechRecognizerErrorMapper.ERROR_CLIENT,
        SpeechRecognizerErrorMapper.ERROR_RECOGNIZER_BUSY,
        SpeechRecognizerErrorMapper.ERROR_SERVER,
        SpeechRecognizerErrorMapper.ERROR_SERVER_DISCONNECTED,
        SpeechRecognizerErrorMapper.ERROR_NETWORK_TIMEOUT -> true
        else -> false
    }

    private fun startNextSegmentLocked() {
        if (!activeInternal || endedInternal || stoppingInternal) return
        restartTask = null
        val segmentId = nextSegmentIdInternal++
        activeSegmentIdInternal = segmentId
        currentPartialInternal = ""
        recognizer.startListening(segmentId, languageTag, recognitionListener)
    }

    private fun scheduleRestartLocked(delayMs: Long) {
        cancelRestartTaskLocked()
        restartTask = scheduler.schedule(delayMs) {
            onRestartDue()
        }
    }

    @Synchronized
    private fun onRestartDue() {
        restartTask = null
        if (!activeInternal || endedInternal || stoppingInternal) return
        if (activeSegmentIdInternal != null) return
        startNextSegmentLocked()
    }

    private fun scheduleSilenceWatchdogLocked() {
        cancelSilenceTaskLocked()
        silenceTask = scheduler.schedule(silenceTimeoutMs) {
            onSilenceTimeoutDue()
        }
    }

    private fun resetSilenceWatchdogLocked() {
        lastSilenceErrorCode = SpeechRecognizerErrorMapper.ERROR_SPEECH_TIMEOUT
        if (!activeInternal || endedInternal || stoppingInternal) return
        scheduleSilenceWatchdogLocked()
    }

    @Synchronized
    private fun onSilenceTimeoutDue() {
        silenceTask = null
        if (!activeInternal || endedInternal || stoppingInternal) return

        val code = lastSilenceErrorCode
        val message = "No speech heard for 60s (code $code)."
        val segmentId = activeSegmentIdInternal
        activeSegmentIdInternal = null
        if (segmentId != null && currentPartialInternal.isNotBlank()) {
            committedInternal.add(
                DictationSegment(segmentId, normalizeSpeechText(currentPartialInternal))
            )
        }
        currentPartialInternal = ""
        notifyTextChangedLocked()
        finishErrorLocked(message, DictationEndReason.SILENCE_TIMEOUT)
    }

    private fun finishStopLocked(errorMessage: String?) {
        cancelAllTasksLocked()
        activeSegmentIdInternal = null
        activeInternal = false
        stoppingInternal = false
        endedInternal = true
        val requestedSend = if (errorMessage.isNullOrBlank()) sendRequestedInternal else false
        sendRequestedInternal = false
        recognizer.destroy()
        val reason = when {
            !errorMessage.isNullOrBlank() -> DictationEndReason.ERROR
            requestedSend -> DictationEndReason.SENT
            else -> DictationEndReason.STOPPED
        }
        onSessionEnded(
            DictationEndResult(
                combinedText = composeTextLocked(),
                errorMessage = errorMessage,
                reason = reason,
                sendRequested = requestedSend
            )
        )
    }

    private fun finishErrorLocked(message: String, reason: DictationEndReason) {
        cancelAllTasksLocked()
        activeSegmentIdInternal = null
        activeInternal = false
        stoppingInternal = false
        endedInternal = true
        sendRequestedInternal = false
        recognizer.destroy()
        onSessionEnded(
            DictationEndResult(
                combinedText = composeTextLocked(),
                errorMessage = message,
                reason = reason,
                sendRequested = false
            )
        )
    }

    private fun cancelRestartTaskLocked() {
        restartTask?.cancel()
        restartTask = null
    }

    private fun cancelSilenceTaskLocked() {
        silenceTask?.cancel()
        silenceTask = null
    }

    private fun cancelStopWaitTaskLocked() {
        stopWaitTask?.cancel()
        stopWaitTask = null
    }

    private fun cancelAllTasksLocked() {
        cancelRestartTaskLocked()
        cancelSilenceTaskLocked()
        cancelStopWaitTaskLocked()
    }

    private fun notifyTextChangedLocked() {
        val committedText = committedInternal.joinToString(" ") { it.text }
        onTextChanged(composeTextLocked(), committedText, currentPartialInternal)
    }

    private fun composeTextLocked(): String =
        LiveVoiceTranscriptMerger.combineDictationParts(
            originalDraft = originalDraftInternal,
            committedParts = committedInternal.map { it.text },
            currentPartial = currentPartialInternal
        )

    private fun readableErrorWithCode(errorCode: Int, message: String): String {
        val base = message.trim().takeIf { it.isNotEmpty() }
            ?: SpeechRecognizerErrorMapper.mapMessage(errorCode)
        return if (Regex("\\(code\\s+\\d+\\)").containsMatchIn(base)) {
            base
        } else {
            "$base (code $errorCode)"
        }
    }

    private fun normalizeSpeechText(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ")

    companion object {
        const val DEFAULT_SILENCE_TIMEOUT_MS = 60_000L
        const val DEFAULT_STOP_WAIT_MS = 1_000L
        const val RESULT_RESTART_DELAY_MS = 250L
        const val SILENCE_ERROR_RESTART_DELAY_MS = 150L
        const val MAX_CONSECUTIVE_TRANSIENT_ERRORS = 3
        val TRANSIENT_BACKOFF_MS = longArrayOf(250L, 500L, 1000L)
    }
}
