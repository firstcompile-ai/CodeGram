package com.codegram.android.runtime

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

interface DeviceSpeechCallbacks {
    fun onReady()
    fun onRmsChanged(rmsdB: Float)
    fun onPartialResult(text: String)
    fun onFinalResult(text: String)
    fun onError(errorCode: Int, message: String)
}

interface DeviceSpeechClient {
    fun isAvailable(): Boolean
    fun start(languageTag: String, callbacks: DeviceSpeechCallbacks)
    fun stop()
    fun destroy()
}

/**
 * Pure JVM-testable mapper from Android `SpeechRecognizer.ERROR_*` integer codes
 * to concise user-facing error messages. Uses SDK constant ints directly so JVM
 * unit tests require no Android stubbing.
 */
object SpeechRecognizerErrorMapper {
    const val ERROR_NETWORK_TIMEOUT = 1
    const val ERROR_NETWORK = 2
    const val ERROR_AUDIO = 3
    const val ERROR_SERVER = 4
    const val ERROR_CLIENT = 5
    const val ERROR_SPEECH_TIMEOUT = 6
    const val ERROR_NO_MATCH = 7
    const val ERROR_RECOGNIZER_BUSY = 8
    const val ERROR_INSUFFICIENT_PERMISSIONS = 9
    const val ERROR_TOO_MANY_REQUESTS = 10
    const val ERROR_SERVER_DISCONNECTED = 11
    const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
    const val ERROR_LANGUAGE_UNAVAILABLE = 13

    fun mapMessage(errorCode: Int): String = when (errorCode) {
        ERROR_NETWORK_TIMEOUT -> "Speech service timed out. Check your connection and try again."
        ERROR_NETWORK -> "Network error. The phone speech service may require internet."
        ERROR_AUDIO -> "Microphone audio error. Please try again."
        ERROR_SERVER -> "Phone speech service returned an error. Please try again."
        ERROR_CLIENT -> "Speech recognition stopped."
        ERROR_SPEECH_TIMEOUT -> "No speech heard before timeout."
        ERROR_NO_MATCH -> "Could not recognize speech. Try speaking clearly."
        ERROR_RECOGNIZER_BUSY -> "Speech service is busy. Wait a moment and try again."
        ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission denied."
        ERROR_TOO_MANY_REQUESTS -> "Too many speech requests. Wait a moment and try again."
        ERROR_SERVER_DISCONNECTED -> "Speech service disconnected. Please try again."
        ERROR_LANGUAGE_NOT_SUPPORTED -> "Selected language is not supported by the phone speech service."
        ERROR_LANGUAGE_UNAVAILABLE -> "Selected language is unavailable on the phone speech service."
        else -> "Speech recognition failed (code $errorCode)."
    }
}

/**
 * Raw transcript candidates extracted from a `SpeechRecognizer` results Bundle.
 * Pure data holder so extraction rules remain testable on the JVM.
 */
data class SpeechResultPayload(
    val recognitionResults: List<String> = emptyList(),
    val unstableText: String = "",
    val legacyResults: List<String> = emptyList()
)

/**
 * Pure JVM-testable extraction of the best transcript from recognizer bundles.
 * Handles `RESULTS_RECOGNITION`, `UNSTABLE_TEXT`, legacy `EXTRA_RESULTS`, and
 * finally the last non-empty partial transcript when the final list is empty.
 */
object SpeechTranscriptExtractor {
    const val KEY_RESULTS_RECOGNITION = "android.speech.extra.RESULTS_RECOGNITION"
    const val KEY_UNSTABLE_TEXT = "android.speech.extra.UNSTABLE_TEXT"
    const val KEY_RESULTS_LEGACY = "android.speech.extra.RESULTS"
    const val EMPTY_TRANSCRIPT_MESSAGE = "Could not recognize speech. Try speaking clearly."

    fun extractTranscript(
        payload: SpeechResultPayload?,
        lastPartial: String = ""
    ): String {
        if (payload != null) {
            payload.recognitionResults
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it }
            payload.unstableText
                .trim()
                .takeIf { it.isNotEmpty() }
                ?.let { return it }
            payload.legacyResults
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it }
        }
        return lastPartial.trim()
    }
}

data class DeviceSpeechOutcome(
    val spokenText: String,
    val errorMessage: String? = null,
    val isDuplicate: Boolean = false
)

/**
 * Pure JVM-testable device speech session state machine.
 *
 * Critical invariant: calling [onStopRequested] never finalizes or invalidates
 * the session. A delayed `onResults()` arriving after `stopListening()` must
 * still be delivered; only [onFinal]/[onError]/[onGraceTimeout] finalize once.
 */
class DeviceSpeechSessionFlow(
    val initialDraft: String = "",
    private val emptyTranscriptMessage: String = SpeechTranscriptExtractor.EMPTY_TRANSCRIPT_MESSAGE,
    private val timeoutErrorMessage: String = "No speech heard before timeout."
) {
    private var lastPartialInternal: String = ""
    private var stopRequestedInternal: Boolean = false
    private var finalizedInternal: Boolean = false

    val lastPartial: String
        get() = synchronized(this) { lastPartialInternal }

    val stopRequested: Boolean
        get() = synchronized(this) { stopRequestedInternal }

    val finalized: Boolean
        get() = synchronized(this) { finalizedInternal }

    @Synchronized
    fun onPartial(payload: SpeechResultPayload?): String? {
        if (finalizedInternal) return null
        val resolved = SpeechTranscriptExtractor.extractTranscript(payload, lastPartialInternal)
        if (resolved.isBlank()) return null
        lastPartialInternal = resolved
        return resolved
    }

    @Synchronized
    fun onPartialText(text: String): String? {
        if (finalizedInternal) return null
        val clean = text.trim()
        if (clean.isEmpty()) return null
        lastPartialInternal = clean
        return clean
    }

    @Synchronized
    fun combinePartial(partial: String): String =
        LiveVoiceTranscriptMerger.combineFullTranscript(initialDraft, "", partial)

    @Synchronized
    fun combineFinal(spokenText: String): String =
        LiveVoiceTranscriptMerger.combineFullTranscript(initialDraft, "", spokenText)

    @Synchronized
    fun onStopRequested() {
        if (finalizedInternal) return
        stopRequestedInternal = true
    }

    @Synchronized
    fun onFinal(payload: SpeechResultPayload?): DeviceSpeechOutcome {
        if (finalizedInternal) {
            return DeviceSpeechOutcome("", timeoutErrorMessage, isDuplicate = true)
        }
        finalizedInternal = true
        val text = SpeechTranscriptExtractor.extractTranscript(payload, lastPartialInternal)
        return if (text.isBlank()) {
            DeviceSpeechOutcome("", emptyTranscriptMessage)
        } else {
            DeviceSpeechOutcome(text, null)
        }
    }

    @Synchronized
    fun onFinalText(text: String): DeviceSpeechOutcome {
        val clean = text.trim()
        val payload = if (clean.isEmpty()) {
            SpeechResultPayload()
        } else {
            SpeechResultPayload(recognitionResults = listOf(clean))
        }
        return onFinal(payload)
    }

    @Synchronized
    fun onError(errorCode: Int, message: String?): DeviceSpeechOutcome {
        if (finalizedInternal) {
            return DeviceSpeechOutcome("", timeoutErrorMessage, isDuplicate = true)
        }
        finalizedInternal = true
        val readable = message?.trim()?.takeIf { it.isNotEmpty() }
            ?: SpeechRecognizerErrorMapper.mapMessage(errorCode)
        return DeviceSpeechOutcome("", readable)
    }

    @Synchronized
    fun onGraceTimeout(): DeviceSpeechOutcome {
        if (finalizedInternal) {
            return DeviceSpeechOutcome("", timeoutErrorMessage, isDuplicate = true)
        }
        finalizedInternal = true
        val fallback = lastPartialInternal.trim()
        return if (fallback.isNotBlank()) {
            DeviceSpeechOutcome(fallback, null)
        } else {
            DeviceSpeechOutcome("", timeoutErrorMessage)
        }
    }
}

/**
 * Real Android `SpeechRecognizer` wrapper enforcing:
 * - Create / start / stop / destroy strictly on the main thread
 * - Strictly one active recognizer session at a time
 * - `stop()` only calls `stopListening()`; it never cancels, destroys, or
 *   invalidates the session so delayed `onResults()`/`onError()` callbacks
 *   still reach the caller. Destruction happens only on terminal callbacks or
 *   explicit `destroy()`
 * - Safe guards when recognition service is unavailable or throws on OEM builds
 */
class AndroidDeviceSpeechClient(context: Context) : DeviceSpeechClient, ContinuousSpeechRecognizer {
    private enum class Mode { NONE, SINGLE_SHOT, CONTINUOUS }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var callbackToken = 0L
    private var recognizer: SpeechRecognizer? = null
    private var mode: Mode = Mode.NONE
    private var lastPartial = ""

    override fun isAvailable(): Boolean =
        runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)

    override fun start(languageTag: String, callbacks: DeviceSpeechCallbacks) {
        runOnMain {
            destroyRecognizerInternal(cancelActive = true)
            mode = Mode.SINGLE_SHOT
            startSingleShotInternal(sanitizeLanguageTag(languageTag), callbacks, allowLocaleRetry = true)
        }
    }

    private fun startSingleShotInternal(
        languageTag: String,
        callbacks: DeviceSpeechCallbacks,
        allowLocaleRetry: Boolean
    ) {
        lastPartial = ""
        mode = Mode.SINGLE_SHOT
        val myToken = ++callbackToken
        if (!isAvailable()) {
            callbacks.onError(-1, "Android SpeechRecognizer is unavailable on this device.")
            return
        }
        val sr = try {
            recognizer ?: SpeechRecognizer.createSpeechRecognizer(appContext).also {
                recognizer = it
            }
        } catch (t: Throwable) {
            callbacks.onError(-2, "Could not start phone speech service: ${t.message ?: t.javaClass.simpleName}")
            return
        }
        sr.setRecognitionListener(object : RecognitionListener {
            private fun isCurrent(): Boolean = myToken == callbackToken && mode == Mode.SINGLE_SHOT

            override fun onReadyForSpeech(params: Bundle?) {
                if (isCurrent()) callbacks.onReady()
            }

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) {
                if (isCurrent()) callbacks.onRmsChanged(rmsdB)
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                if (!isCurrent()) return
                if (allowLocaleRetry && isLanguageError(error)) {
                    val deviceDefault = defaultLocaleTag()
                    if (!deviceDefault.equals(languageTag, ignoreCase = true)) {
                        destroyRecognizerInternal(cancelActive = true)
                        startSingleShotInternal(deviceDefault, callbacks, allowLocaleRetry = false)
                        return
                    }
                }
                destroyRecognizerInternal(cancelActive = true)
                callbacks.onError(error, SpeechRecognizerErrorMapper.mapMessage(error))
            }

            override fun onResults(results: Bundle?) {
                if (!isCurrent()) return
                val payload = extractPayload(results)
                val text = SpeechTranscriptExtractor.extractTranscript(payload, lastPartial)
                destroyRecognizerInternal(cancelActive = false)
                callbacks.onFinalResult(text)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!isCurrent()) return
                val payload = extractPayload(partialResults)
                val text = SpeechTranscriptExtractor.extractTranscript(payload, lastPartial)
                if (text.isNotBlank()) {
                    lastPartial = text
                    callbacks.onPartialResult(text)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        try {
            sr.startListening(buildRecognizerIntent(languageTag))
        } catch (t: Throwable) {
            destroyRecognizerInternal(cancelActive = true)
            callbacks.onError(-3, "Could not start listening: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    /**
     * Continuous dictation start. Reuses the existing `SpeechRecognizer` across
     * segments/results/transient errors; only creates one when none exists (for
     * example after an explicit destroy/recreate following CLIENT/RECOGNIZER_BUSY).
     */
    override fun startListening(
        segmentId: Long,
        languageTag: String,
        listener: ContinuousSpeechListener
    ) {
        runOnMain {
            if (mode != Mode.CONTINUOUS) {
                destroyRecognizerInternal(cancelActive = true)
                mode = Mode.CONTINUOUS
            }
            startContinuousInternal(
                segmentId = segmentId,
                languageTag = sanitizeLanguageTag(languageTag),
                listener = listener,
                allowLocaleRetry = true
            )
        }
    }

    private fun startContinuousInternal(
        segmentId: Long,
        languageTag: String,
        listener: ContinuousSpeechListener,
        allowLocaleRetry: Boolean
    ) {
        lastPartial = ""
        mode = Mode.CONTINUOUS
        val myToken = ++callbackToken
        if (!isAvailable()) {
            listener.onError(segmentId, -1, "Android SpeechRecognizer is unavailable on this device.")
            return
        }
        val sr = try {
            recognizer ?: SpeechRecognizer.createSpeechRecognizer(appContext).also {
                recognizer = it
            }
        } catch (t: Throwable) {
            listener.onError(
                segmentId,
                -2,
                "Could not start phone speech service: ${t.message ?: t.javaClass.simpleName}"
            )
            return
        }
        sr.setRecognitionListener(object : RecognitionListener {
            private fun isCurrent(): Boolean = myToken == callbackToken && mode == Mode.CONTINUOUS

            override fun onReadyForSpeech(params: Bundle?) {
                if (isCurrent()) listener.onReady(segmentId)
            }

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) {
                if (isCurrent()) listener.onRmsChanged(segmentId, rmsdB)
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() = Unit

            override fun onError(error: Int) {
                if (!isCurrent()) return
                if (allowLocaleRetry && isLanguageError(error)) {
                    val deviceDefault = defaultLocaleTag()
                    if (!deviceDefault.equals(languageTag, ignoreCase = true)) {
                        startContinuousInternal(
                            segmentId = segmentId,
                            languageTag = deviceDefault,
                            listener = listener,
                            allowLocaleRetry = false
                        )
                        return
                    }
                }
                callbackToken += 1
                listener.onError(segmentId, error, SpeechRecognizerErrorMapper.mapMessage(error))
            }

            override fun onResults(results: Bundle?) {
                if (!isCurrent()) return
                val payload = extractPayload(results)
                callbackToken += 1
                // Keep the recognizer alive for reuse by the next continuous segment.
                listener.onFinalResult(segmentId, payload)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!isCurrent()) return
                val payload = extractPayload(partialResults)
                val text = SpeechTranscriptExtractor.extractTranscript(payload, "")
                if (text.isNotBlank()) {
                    lastPartial = text
                    listener.onPartialResult(segmentId, text)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        try {
            sr.startListening(buildRecognizerIntent(languageTag))
        } catch (t: Throwable) {
            destroyRecognizerInternal(cancelActive = true)
            mode = Mode.NONE
            listener.onError(
                segmentId,
                -3,
                "Could not start listening: ${t.message ?: t.javaClass.simpleName}"
            )
        }
    }

    override fun stop() {
        runOnMain { stopListeningOnMain() }
    }

    override fun stopListening() {
        runOnMain { stopListeningOnMain() }
    }

    private fun stopListeningOnMain() {
        // Keep the session and recognizer alive: Google Speech Services
        // delivers onResults() asynchronously after stopListening().
        runCatching { recognizer?.stopListening() }
    }

    override fun cancelAndDestroy() {
        runOnMain {
            mode = Mode.NONE
            destroyRecognizerInternal(cancelActive = true)
        }
    }

    override fun destroy() {
        runOnMain {
            mode = Mode.NONE
            destroyRecognizerInternal(cancelActive = true)
        }
    }

    private fun destroyRecognizerInternal(cancelActive: Boolean) {
        callbackToken += 1
        lastPartial = ""
        val old = recognizer
        recognizer = null
        if (old != null) {
            if (cancelActive) runCatching { old.cancel() }
            runCatching { old.destroy() }
        }
    }

    private fun buildRecognizerIntent(languageTag: String): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
        }

    private fun extractPayload(bundle: Bundle?): SpeechResultPayload {
        if (bundle == null) return SpeechResultPayload()
        val recognition = runCatching {
            bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        }.getOrNull().orEmpty()
        val legacy = runCatching {
            bundle.getStringArrayList(SpeechTranscriptExtractor.KEY_RESULTS_LEGACY)
        }.getOrNull().orEmpty()
        val unstable = runCatching {
            when (val raw = bundle.get(SpeechTranscriptExtractor.KEY_UNSTABLE_TEXT)) {
                is String -> raw
                is ArrayList<*> -> raw.filterIsInstance<String>().firstOrNull { it.isNotBlank() } ?: ""
                is Array<*> -> raw.filterIsInstance<String>().firstOrNull { it.isNotBlank() } ?: ""
                else -> ""
            }
        }.getOrDefault("")
        return SpeechResultPayload(
            recognitionResults = recognition,
            unstableText = unstable,
            legacyResults = legacy
        )
    }

    private fun isLanguageError(errorCode: Int): Boolean =
        errorCode == SpeechRecognizerErrorMapper.ERROR_LANGUAGE_NOT_SUPPORTED ||
            errorCode == SpeechRecognizerErrorMapper.ERROR_LANGUAGE_UNAVAILABLE

    private fun sanitizeLanguageTag(raw: String): String {
        val clean = raw.trim()
        return if (clean.isNotEmpty()) clean else defaultLocaleTag()
    }

    private fun defaultLocaleTag(): String = runCatching {
        val tag = Locale.getDefault().toLanguageTag()
        if (tag.isNotBlank() && !tag.equals("und", ignoreCase = true)) tag else "en-IN"
    }.getOrDefault("en-IN")

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
