package com.codegram.android.runtime

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.concurrent.atomic.AtomicLong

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
 * Real Android `SpeechRecognizer` wrapper enforcing:
 * - Create / start / stop / destroy strictly on the main thread
 * - Strictly one active recognizer session at a time
 * - Clean destruction on final result, error, stop/cancel, and screen exit
 * - Safe guards when recognition service is unavailable or throws on OEM builds
 */
class AndroidDeviceSpeechClient(context: Context) : DeviceSpeechClient {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionSeq = AtomicLong(0L)
    private var recognizer: SpeechRecognizer? = null

    override fun isAvailable(): Boolean =
        runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)

    override fun start(languageTag: String, callbacks: DeviceSpeechCallbacks) {
        runOnMain {
            destroyInternal()
            val mySession = sessionSeq.incrementAndGet()
            if (!isAvailable()) {
                callbacks.onError(-1, "Android SpeechRecognizer is unavailable on this device.")
                return@runOnMain
            }
            val sr = try {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            } catch (t: Throwable) {
                callbacks.onError(-2, "Could not start phone speech service: ${t.message ?: t.javaClass.simpleName}")
                return@runOnMain
            }
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (mySession == sessionSeq.get()) callbacks.onReady()
                }

                override fun onBeginningOfSpeech() = Unit

                override fun onRmsChanged(rmsdB: Float) {
                    if (mySession == sessionSeq.get()) callbacks.onRmsChanged(rmsdB)
                }

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() = Unit

                override fun onError(error: Int) {
                    if (mySession != sessionSeq.get()) return
                    destroyInternal()
                    callbacks.onError(error, SpeechRecognizerErrorMapper.mapMessage(error))
                }

                override fun onResults(results: Bundle?) {
                    if (mySession != sessionSeq.get()) return
                    val text = extractTopTranscript(results)
                    destroyInternal()
                    callbacks.onFinalResult(text)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (mySession != sessionSeq.get()) return
                    val text = extractTopTranscript(partialResults)
                    if (text.isNotBlank()) callbacks.onPartialResult(text)
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            try {
                sr.startListening(intent)
            } catch (t: Throwable) {
                destroyInternal()
                callbacks.onError(-3, "Could not start listening: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    override fun stop() {
        runOnMain {
            runCatching { recognizer?.stopListening() }
        }
    }

    override fun destroy() {
        runOnMain {
            destroyInternal()
        }
    }

    private fun destroyInternal() {
        sessionSeq.incrementAndGet()
        val old = recognizer
        recognizer = null
        if (old != null) {
            runCatching { old.cancel() }
            runCatching { old.destroy() }
        }
    }

    private fun extractTopTranscript(bundle: Bundle?): String {
        val list = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        return list.firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
