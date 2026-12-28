package com.codegram.android

import com.codegram.android.runtime.CloudTranscriptParsers
import com.codegram.android.runtime.DeviceSpeechCallbacks
import com.codegram.android.runtime.DeviceSpeechClient
import com.codegram.android.runtime.DeviceSpeechSessionFlow
import com.codegram.android.runtime.GeminiTranscribeModel
import com.codegram.android.runtime.LiveVoiceSessionController
import com.codegram.android.runtime.LiveVoiceTranscriptMerger
import com.codegram.android.runtime.SpeechRecognizerErrorMapper
import com.codegram.android.runtime.SpeechResultPayload
import com.codegram.android.runtime.SpeechTranscriptExtractor
import com.codegram.android.runtime.VoiceEngineSelector
import com.codegram.android.runtime.VoiceEngineType
import com.codegram.android.runtime.VoiceFallbackChain
import com.codegram.android.runtime.VoiceLanguageMode
import com.codegram.android.runtime.WavEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VoiceEngineAndFallbackTest {

    @Test
    fun legacyAndUnknownStoredEnginesMigrateToDeviceSpeechWithoutOfflineWhisper() {
        assertEquals(VoiceEngineType.DEVICE_SPEECH, VoiceEngineSelector.migrateStoredEngine(null))
        assertEquals(VoiceEngineType.DEVICE_SPEECH, VoiceEngineSelector.migrateStoredEngine(""))
        assertEquals(VoiceEngineType.DEVICE_SPEECH, VoiceEngineSelector.migrateStoredEngine("offline_whisper"))
        assertEquals(VoiceEngineType.DEVICE_SPEECH, VoiceEngineSelector.migrateStoredEngine("whisper_cpp"))
        assertEquals(VoiceEngineType.DEVICE_SPEECH, VoiceEngineSelector.migrateStoredEngine("whisper"))
        assertEquals(VoiceEngineType.DEVICE_SPEECH, VoiceEngineSelector.migrateStoredEngine("unknown_engine_xyz"))
        assertEquals(VoiceEngineType.GROQ_WHISPER, VoiceEngineSelector.migrateStoredEngine("groq_whisper"))
        assertEquals(VoiceEngineType.GEMINI_TRANSCRIBE, VoiceEngineSelector.migrateStoredEngine("gemini_transcribe"))

        // Engine list contains zero offline whisper entries
        assertTrue(VoiceEngineType.entries.none { it.id.contains("offline", ignoreCase = true) })
        assertEquals(
            listOf(VoiceEngineType.DEVICE_SPEECH, VoiceEngineType.GROQ_WHISPER, VoiceEngineType.GEMINI_TRANSCRIBE),
            VoiceEngineType.entries
        )

        // Locale mapping (best-effort hi-IN for Auto Mix and Hindi, en-IN for English)
        assertEquals("en-IN", VoiceLanguageMode.ENGLISH.speechRecognizerLocale)
        assertEquals("hi-IN", VoiceLanguageMode.HINDI.speechRecognizerLocale)
        assertEquals("hi-IN", VoiceLanguageMode.AUTO.speechRecognizerLocale)
        assertEquals("gemini-3.5-transcribe-live", GeminiTranscribeModel.GEMINI_3_5_LIVE.modelId)
        assertEquals("gemini-transcribe-live-1", GeminiTranscribeModel.GEMINI_LIVE_1.modelId)
    }

    @Test
    fun missingApiKeyFallsBackToDeviceSpeechAndPreservesConfiguredCloudChoice() {
        val groqNoKey = VoiceEngineSelector.resolveActiveEngine(
            storedEngine = VoiceEngineType.GROQ_WHISPER,
            hasGroqKey = false,
            hasGeminiKey = false
        )
        assertEquals(VoiceEngineType.DEVICE_SPEECH, groqNoKey.engine)
        assertTrue(groqNoKey.usedMissingKeyFallback)
        assertTrue(groqNoKey.statusNotice.contains("Groq"))

        val geminiNoKey = VoiceEngineSelector.resolveActiveEngine(
            storedEngine = VoiceEngineType.GEMINI_TRANSCRIBE,
            hasGroqKey = true,
            hasGeminiKey = false
        )
        assertEquals(VoiceEngineType.DEVICE_SPEECH, geminiNoKey.engine)
        assertTrue(geminiNoKey.usedMissingKeyFallback)
        assertTrue(geminiNoKey.statusNotice.contains("Gemini"))

        val groqWithKey = VoiceEngineSelector.resolveActiveEngine(
            storedEngine = VoiceEngineType.GROQ_WHISPER,
            hasGroqKey = true,
            hasGeminiKey = false
        )
        assertEquals(VoiceEngineType.GROQ_WHISPER, groqWithKey.engine)
        assertFalse(groqWithKey.usedMissingKeyFallback)
        assertEquals("", groqWithKey.statusNotice)
    }

    @Test
    fun cloudFallbackChainKeepsGroqAndGeminiAndExcludesOfflineWhisper() {
        val groqFirst = VoiceFallbackChain.buildChain(
            primaryEngine = VoiceEngineType.GROQ_WHISPER,
            selectedGeminiModel = GeminiTranscribeModel.GEMINI_3_5_LIVE,
            hasGroqKey = true,
            hasGeminiKey = true,
            autoFallbackEnabled = true
        )
        assertEquals(
            listOf(
                VoiceEngineType.GROQ_WHISPER,
                VoiceEngineType.GEMINI_TRANSCRIBE,
                VoiceEngineType.GEMINI_TRANSCRIBE
            ),
            groqFirst.map { it.engine }
        )
        assertEquals(GeminiTranscribeModel.GEMINI_3_5_LIVE, groqFirst[1].geminiModel)
        assertEquals(GeminiTranscribeModel.GEMINI_LIVE_1, groqFirst[2].geminiModel)

        val geminiNoFallback = VoiceFallbackChain.buildChain(
            primaryEngine = VoiceEngineType.GEMINI_TRANSCRIBE,
            selectedGeminiModel = GeminiTranscribeModel.GEMINI_LIVE_1,
            hasGroqKey = true,
            hasGeminiKey = true,
            autoFallbackEnabled = false
        )
        assertEquals(1, geminiNoFallback.size)
        assertEquals(GeminiTranscribeModel.GEMINI_LIVE_1, geminiNoFallback[0].geminiModel)

        val deviceOnly = VoiceFallbackChain.buildChain(
            primaryEngine = VoiceEngineType.DEVICE_SPEECH,
            selectedGeminiModel = GeminiTranscribeModel.GEMINI_3_5_LIVE,
            hasGroqKey = true,
            hasGeminiKey = true,
            autoFallbackEnabled = true
        )
        assertEquals(listOf(VoiceEngineType.DEVICE_SPEECH), deviceOnly.map { it.engine })
    }

    @Test
    fun unavailableRecognizerAndErrorCodesProduceReadableMessagesWithoutCrashing() {
        val unavailableClient = object : DeviceSpeechClient {
            override fun isAvailable(): Boolean = false
            override fun start(languageTag: String, callbacks: DeviceSpeechCallbacks) {
                callbacks.onError(-1, "Android SpeechRecognizer is unavailable on this device.")
            }
            override fun stop() = Unit
            override fun destroy() = Unit
        }
        var reportedError = ""
        assertFalse(unavailableClient.isAvailable())
        unavailableClient.start(VoiceLanguageMode.AUTO.speechRecognizerLocale, object : DeviceSpeechCallbacks {
            override fun onReady() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onPartialResult(text: String) = Unit
            override fun onFinalResult(text: String) = Unit
            override fun onError(errorCode: Int, message: String) {
                reportedError = message
            }
        })
        assertTrue(reportedError.contains("unavailable", ignoreCase = true))

        assertTrue(SpeechRecognizerErrorMapper.mapMessage(SpeechRecognizerErrorMapper.ERROR_NO_MATCH).contains("recognize", ignoreCase = true))
        assertTrue(SpeechRecognizerErrorMapper.mapMessage(SpeechRecognizerErrorMapper.ERROR_SPEECH_TIMEOUT).contains("timeout", ignoreCase = true))
        assertTrue(SpeechRecognizerErrorMapper.mapMessage(SpeechRecognizerErrorMapper.ERROR_RECOGNIZER_BUSY).contains("busy", ignoreCase = true))
        assertTrue(SpeechRecognizerErrorMapper.mapMessage(SpeechRecognizerErrorMapper.ERROR_NETWORK).contains("internet", ignoreCase = true))
        assertTrue(SpeechRecognizerErrorMapper.mapMessage(SpeechRecognizerErrorMapper.ERROR_INSUFFICIENT_PERMISSIONS).contains("permission", ignoreCase = true))
    }

    @Test
    fun wavEncoderProducesValidRiffHeader() {
        val pcm = ByteArray(3200) { (it % 127).toByte() }
        val wav = WavEncoder.pcmToWav(pcm, sampleRate = 16_000, channels = 1, bitsPerSample = 16)
        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        val bb = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(16_000, bb.getInt(24))
        assertEquals(pcm.size, bb.getInt(40))
    }

    @Test
    fun cloudParsersHandleGroqAndGeminiFramesCleanly() {
        assertEquals(
            "mera app bana do please",
            CloudTranscriptParsers.parseGroqTranscript("""{"text": "  mera app   bana do please "}""")
        )
        assertEquals("", CloudTranscriptParsers.parseGroqTranscript("invalid"))

        val autoSetup = CloudTranscriptParsers.buildGeminiSetupPayload(
            GeminiTranscribeModel.GEMINI_3_5_LIVE,
            VoiceLanguageMode.AUTO
        )
        assertTrue(autoSetup.contains("models/gemini-3.5-transcribe-live"))
        assertFalse(autoSetup.contains("languageCodes"))

        val hindiSetup = CloudTranscriptParsers.buildGeminiSetupPayload(
            GeminiTranscribeModel.GEMINI_LIVE_1,
            VoiceLanguageMode.HINDI
        )
        assertTrue(hindiSetup.contains("models/gemini-transcribe-live-1"))
        assertTrue(hindiSetup.contains("hi-IN"))

        assertEquals(true to null, CloudTranscriptParsers.parseGeminiLiveFrame("""{"setupComplete":{}}"""))
        assertEquals(
            false to "hello bhai",
            CloudTranscriptParsers.parseGeminiLiveFrame("""{"serverContent":{"inputTranscription":{"text":"hello bhai"}}}""")
        )
        assertEquals(
            false to "partial text",
            CloudTranscriptParsers.parseGeminiLiveFrame("""{"serverContent":{"interimInputTranscription":{"text":"partial text"}}}""")
        )
        assertEquals(
            "API key invalid",
            CloudTranscriptParsers.extractGeminiErrorMessage("""{"error":{"message":"API key invalid"}}""")
        )
    }

    @Test
    fun pcmRmsStitchingPartialPreservationAndSessionStateGuardsWork() {
        assertEquals(0f, LiveVoiceTranscriptMerger.computePcmRmsFromBytes(ByteArray(1024)), 0.001f)
        val samples = ShortArray(512) { if (it % 2 == 0) 6000 else -6000 }
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) buf.putShort(s)
        val rms = LiveVoiceTranscriptMerger.computePcmRmsFromBytes(buf.array(), buf.array().size)
        assertTrue(rms > 0.2f && rms <= 1f)
        assertEquals("0:07", LiveVoiceTranscriptMerger.formatElapsed(7))
        assertEquals("1:05", LiveVoiceTranscriptMerger.formatElapsed(65))
        assertEquals("hello world how are you", LiveVoiceTranscriptMerger.stitchSegment("hello world", "world how are you"))

        val controller = LiveVoiceSessionController(VoiceEngineType.DEVICE_SPEECH, VoiceLanguageMode.AUTO)
        val g1 = controller.beginSession("Existing draft", VoiceEngineType.DEVICE_SPEECH, VoiceLanguageMode.AUTO)
        controller.updatePartial(g1, "new spoken words")
        assertEquals("Existing draft new spoken words", controller.state.value.combinedFullText)
        controller.updateElapsed(g1, 3)
        controller.updateRms(g1, 0.5f)
        assertEquals(3, controller.state.value.elapsedSeconds)
        assertTrue(controller.state.value.normalizedRms > 0f)

        assertEquals("Existing draft", controller.cancel(VoiceEngineType.DEVICE_SPEECH, VoiceLanguageMode.AUTO))
        assertFalse(controller.state.value.isListening)
        assertEquals(0, controller.state.value.elapsedSeconds)

        // Late timer/partial updates dropped
        controller.updateElapsed(g1, 99)
        controller.updatePartial(g1, "stale")
        assertEquals(0, controller.state.value.elapsedSeconds)
        assertEquals("", controller.state.value.livePartialText)

        val g2 = controller.beginSession("Fix", VoiceEngineType.GROQ_WHISPER, VoiceLanguageMode.AUTO)
        controller.setTranscribing(g2, "Transcribing...")
        assertTrue(controller.state.value.isTranscribing)
        val combined = controller.completeWithTranscript(g2, VoiceEngineType.GROQ_WHISPER, VoiceLanguageMode.AUTO, "login crash")
        assertEquals("Fix login crash", combined)
        assertFalse(controller.state.value.isListening)
        assertFalse(controller.state.value.isTranscribing)
    }

    @Test
    fun stopListeningWaitsForFinalOnResultsAndDeliversTranscriptInsteadOfDroppingIt() {
        val flow = DeviceSpeechSessionFlow("")
        flow.onStopRequested()
        assertTrue(flow.stopRequested)
        assertFalse(flow.finalized)

        // A partial arriving around Stop stays non-final.
        assertEquals("hello wor", flow.onPartialText("hello wor"))
        assertFalse(flow.finalized)

        // Delayed onResults() after stopListening() must still be accepted.
        val outcome = flow.onFinal(
            SpeechResultPayload(recognitionResults = listOf("hello world"))
        )
        assertFalse(outcome.isDuplicate)
        assertNull(outcome.errorMessage)
        assertEquals("hello world", outcome.spokenText)
        assertTrue(flow.finalized)

        // Duplicate late callbacks are ignored rather than overwriting final text.
        val duplicate = flow.onFinal(
            SpeechResultPayload(recognitionResults = listOf("stale text"))
        )
        assertTrue(duplicate.isDuplicate)
        assertEquals("", duplicate.spokenText)
    }

    @Test
    fun emptyFinalListFallsBackToUnstableTextAndLastPartial() {
        assertEquals(
            "unstable transcript",
            SpeechTranscriptExtractor.extractTranscript(
                SpeechResultPayload(
                    recognitionResults = emptyList(),
                    unstableText = "  unstable transcript  "
                )
            )
        )
        assertEquals(
            "legacy result",
            SpeechTranscriptExtractor.extractTranscript(
                SpeechResultPayload(legacyResults = listOf("legacy result"))
            )
        )

        val partialFallbackFlow = DeviceSpeechSessionFlow("")
        assertEquals("partial words", partialFallbackFlow.onPartialText("partial words"))
        val partialFallback = partialFallbackFlow.onFinal(
            SpeechResultPayload(
                recognitionResults = emptyList(),
                unstableText = "",
                legacyResults = listOf("", "   ")
            )
        )
        assertNull(partialFallback.errorMessage)
        assertEquals("partial words", partialFallback.spokenText)

        val unstableFinalFlow = DeviceSpeechSessionFlow("")
        assertEquals("partial prefix", unstableFinalFlow.onPartialText("partial prefix"))
        val unstableFinal = unstableFinalFlow.onFinal(
            SpeechResultPayload(unstableText = "final unstable")
        )
        assertNull(unstableFinal.errorMessage)
        assertEquals("final unstable", unstableFinal.spokenText)

        // Results arriving in UNSTABLE_TEXT while still listening update partials.
        val liveFlow = DeviceSpeechSessionFlow("")
        assertEquals(
            "live partial",
            liveFlow.onPartial(SpeechResultPayload(unstableText = " live partial "))
        )
        assertEquals("live partial", liveFlow.lastPartial)
    }

    @Test
    fun errorNoMatchAndEmptyBundleReturnReadableErrorMessages() {
        val noMatchFlow = DeviceSpeechSessionFlow("")
        val noMatch = noMatchFlow.onError(
            SpeechRecognizerErrorMapper.ERROR_NO_MATCH,
            SpeechRecognizerErrorMapper.mapMessage(SpeechRecognizerErrorMapper.ERROR_NO_MATCH)
        )
        assertTrue(noMatch.spokenText.isBlank())
        assertTrue(noMatch.errorMessage?.contains("recognize", ignoreCase = true) == true)
        assertTrue(noMatchFlow.finalized)

        val emptyBundleFlow = DeviceSpeechSessionFlow("")
        val emptyOutcome = emptyBundleFlow.onFinal(SpeechResultPayload())
        assertTrue(emptyOutcome.spokenText.isBlank())
        assertTrue(emptyOutcome.errorMessage?.contains("recognize", ignoreCase = true) == true)
        assertTrue(emptyOutcome.errorMessage?.isNotBlank() == true)

        val timeoutFlow = DeviceSpeechSessionFlow("")
        timeoutFlow.onStopRequested()
        val timeout = timeoutFlow.onGraceTimeout()
        assertTrue(timeout.errorMessage?.contains("timeout", ignoreCase = true) == true)

        val partialTimeoutFlow = DeviceSpeechSessionFlow("")
        partialTimeoutFlow.onPartialText("still here")
        partialTimeoutFlow.onStopRequested()
        val partialTimeout = partialTimeoutFlow.onGraceTimeout()
        assertNull(partialTimeout.errorMessage)
        assertEquals("still here", partialTimeout.spokenText)
    }

    @Test
    fun existingTypedDraftIsPreservedWhilePartialAndFinalTextAppend() {
        val flow = DeviceSpeechSessionFlow("Existing typed draft")
        val partial = flow.onPartialText("make the button")!!
        assertEquals(
            "Existing typed draft make the button",
            flow.combinePartial(partial)
        )

        val controller = LiveVoiceSessionController(VoiceEngineType.DEVICE_SPEECH, VoiceLanguageMode.AUTO)
        val gen = controller.beginSession(
            "Existing typed draft",
            VoiceEngineType.DEVICE_SPEECH,
            VoiceLanguageMode.AUTO
        )
        controller.updatePartial(gen, partial)
        assertEquals(
            "Existing typed draft make the button",
            controller.state.value.combinedFullText
        )

        val outcome = flow.onFinal(
            SpeechResultPayload(recognitionResults = listOf("make the button bigger"))
        )
        assertNull(outcome.errorMessage)
        assertEquals(
            "Existing typed draft make the button bigger",
            flow.combineFinal(outcome.spokenText)
        )
        val completed = controller.completeWithTranscript(
            gen,
            VoiceEngineType.DEVICE_SPEECH,
            VoiceLanguageMode.AUTO,
            outcome.spokenText
        )
        assertEquals(
            "Existing typed draft make the button bigger",
            completed
        )
        assertEquals("", controller.state.value.preVoiceDraft)
        assertFalse(controller.state.value.isListening)
    }
}
