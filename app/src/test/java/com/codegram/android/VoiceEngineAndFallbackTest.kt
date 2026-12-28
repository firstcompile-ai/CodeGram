package com.codegram.android

import com.codegram.android.runtime.CloudTranscriptParsers
import com.codegram.android.runtime.ContinuousDictationController
import com.codegram.android.runtime.ContinuousSpeechListener
import com.codegram.android.runtime.ContinuousSpeechRecognizer
import com.codegram.android.runtime.DeviceSpeechCallbacks
import com.codegram.android.runtime.DeviceSpeechClient
import com.codegram.android.runtime.DeviceSpeechSessionFlow
import com.codegram.android.runtime.DictationEndReason
import com.codegram.android.runtime.DictationEndResult
import com.codegram.android.runtime.GeminiTranscribeModel
import com.codegram.android.runtime.LiveVoiceSessionController
import com.codegram.android.runtime.LiveVoiceTranscriptMerger
import com.codegram.android.runtime.ScheduledVoiceTask
import com.codegram.android.runtime.SpeechRecognizerErrorMapper
import com.codegram.android.runtime.SpeechResultPayload
import com.codegram.android.runtime.SpeechTranscriptExtractor
import com.codegram.android.runtime.VoiceDelayedScheduler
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

    @Test
    fun continuousDictationCommitsThreeSegmentsInOrderWithoutDoubleAppend() {
        val h = newDictationHarness(initialDraft = "Draft")
        assertTrue(h.controller.isActive)
        val seg1 = h.segment()
        h.partial("first", seg1)
        assertEquals("Draft first", h.controller.combinedText)
        h.final("first", seg1)
        assertEquals("Draft first", h.controller.combinedText)
        assertEquals(listOf("first"), h.controller.committedSegments.map { it.text })

        // Duplicate final for the same segment ID is ignored.
        val staleListener = h.recognizer.activeListener!!
        staleListener.onFinalResult(seg1, SpeechResultPayload(recognitionResults = listOf("first")))
        assertEquals("Draft first", h.controller.combinedText)

        h.scheduler.advanceBy(250)
        val seg2 = h.segment()
        assertTrue(seg2 > seg1)
        h.final("second", seg2)
        h.scheduler.advanceBy(250)
        val seg3 = h.segment()
        assertTrue(seg3 > seg2)
        h.final("third", seg3)

        assertEquals("Draft first second third", h.controller.combinedText)
        assertEquals(listOf(seg1, seg2, seg3), h.controller.committedSegments.map { it.id })
        assertEquals(listOf("first", "second", "third"), h.controller.committedSegments.map { it.text })
        assertEquals(listOf(1L, 2L, 3L), h.recognizer.startedSegmentIds)
        assertEquals(0, h.recognizer.destroyCalls)
        assertEquals(0, h.recognizer.cancelAndDestroyCalls)
    }

    @Test
    fun continuousDictationPreservesIdenticalRepeatedSpeechWithoutTextDeDuplication() {
        val h = newDictationHarness()
        h.final("hello")
        h.scheduler.advanceBy(250)
        h.final("hello")
        h.scheduler.advanceBy(250)
        h.final("hello")

        assertEquals("hello hello hello", h.controller.combinedText)
        assertEquals(listOf("hello", "hello", "hello"), h.controller.committedSegments.map { it.text })
        assertTrue(h.ended.isEmpty())
    }

    @Test
    fun duplicateAndStaleCallbacksFromOldSegmentIdsAreIgnored() {
        val h = newDictationHarness()
        val seg1 = h.segment()
        val listener1 = h.recognizer.activeListener!!
        h.partial("one", seg1)
        h.final("one", seg1)
        val afterFirst = h.controller.combinedText

        // Duplicate final / late partial / late error for finalized ID.
        listener1.onFinalResult(seg1, SpeechResultPayload(recognitionResults = listOf("one")))
        listener1.onPartialResult(seg1, "stale")
        listener1.onError(seg1, SpeechRecognizerErrorMapper.ERROR_NETWORK, "late error")
        assertEquals(afterFirst, h.controller.combinedText)

        h.scheduler.advanceBy(250)
        val seg2 = h.segment()
        assertTrue(seg2 > seg1)

        // Old listener and old ID callbacks must not touch the new segment.
        listener1.onFinalResult(seg1, SpeechResultPayload(recognitionResults = listOf("old")))
        h.recognizer.activeListener!!.onPartialResult(seg1, "old partial")
        h.recognizer.activeListener!!.onFinalResult(seg1, SpeechResultPayload(recognitionResults = listOf("old final")))
        assertEquals(afterFirst, h.controller.combinedText)
        assertTrue(h.ended.isEmpty())

        h.final("two", seg2)
        assertEquals("one two", h.controller.combinedText)
    }

    @Test
    fun silenceRestartsKeepCommittedTextAndContinueListening() {
        val h = newDictationHarness()
        h.final("kept")
        h.scheduler.advanceBy(250)
        val seg2 = h.segment()
        val startsBeforeMatchError = h.recognizer.startCalls

        h.error(SpeechRecognizerErrorMapper.ERROR_NO_MATCH, seg = seg2)
        assertEquals("kept", h.controller.combinedText)
        assertTrue(h.controller.isActive)
        assertTrue(h.ended.isEmpty())
        h.scheduler.advanceBy(ContinuousDictationController.SILENCE_ERROR_RESTART_DELAY_MS - 1)
        assertEquals(startsBeforeMatchError, h.recognizer.startCalls)
        h.scheduler.advanceBy(1)
        assertEquals(startsBeforeMatchError + 1, h.recognizer.startCalls)
        val seg3 = h.segment()
        assertTrue(seg3 > seg2)

        val startsBeforeTimeoutError = h.recognizer.startCalls
        h.error(SpeechRecognizerErrorMapper.ERROR_SPEECH_TIMEOUT, seg = seg3)
        assertEquals("kept", h.controller.combinedText)
        assertTrue(h.controller.isActive)
        assertTrue(h.ended.isEmpty())
        h.scheduler.advanceBy(ContinuousDictationController.SILENCE_ERROR_RESTART_DELAY_MS - 1)
        assertEquals(startsBeforeTimeoutError, h.recognizer.startCalls)
        h.scheduler.advanceBy(1)
        assertEquals(startsBeforeTimeoutError + 1, h.recognizer.startCalls)
        val seg4 = h.segment()
        h.final("still talking", seg4)
        assertEquals("kept still talking", h.controller.combinedText)
        assertTrue(h.ended.isEmpty())
    }

    @Test
    fun partialTranscriptIsCommittedBeforeRestartableAndFatalErrors() {
        val h = newDictationHarness(initialDraft = "Draft")
        val seg = h.segment()
        h.partial("half sentence", seg)
        h.error(SpeechRecognizerErrorMapper.ERROR_SERVER, seg = seg)

        assertEquals("Draft half sentence", h.controller.combinedText)
        assertEquals(listOf("half sentence"), h.controller.committedSegments.map { it.text })
        assertTrue(h.controller.isActive)
        h.scheduler.advanceBy(250)
        val seg2 = h.segment()
        h.final("whole", seg2)
        assertEquals("Draft half sentence whole", h.controller.combinedText)

        val fatal = newDictationHarness(initialDraft = "Draft")
        val fatalSeg = fatal.segment()
        fatal.partial("saved on fatal", fatalSeg)
        fatal.error(SpeechRecognizerErrorMapper.ERROR_NETWORK, seg = fatalSeg)
        assertFalse(fatal.controller.isActive)
        assertEquals("Draft saved on fatal", fatal.controller.combinedText)
        assertEquals("Draft saved on fatal", fatal.ended.single().combinedText)
        assertTrue(fatal.ended.single().errorMessage!!.contains("code 2"))
    }

    @Test
    fun threeConsecutiveTransientErrorsStopAndSuccessfulResultResetsCount() {
        val h = newDictationHarness()
        h.error(SpeechRecognizerErrorMapper.ERROR_SERVER)
        assertTrue(h.controller.isActive)
        assertTrue(h.ended.isEmpty())
        h.scheduler.advanceBy(250)
        h.error(SpeechRecognizerErrorMapper.ERROR_SERVER)
        assertTrue(h.controller.isActive)
        assertTrue(h.ended.isEmpty())
        h.scheduler.advanceBy(500)
        h.error(SpeechRecognizerErrorMapper.ERROR_SERVER)

        assertFalse(h.controller.isActive)
        assertEquals(1, h.ended.size)
        val result = h.ended.single()
        assertEquals(DictationEndReason.ERROR, result.reason)
        assertTrue(result.errorMessage!!.contains("code 4"))
        assertTrue(h.recognizer.destroyCalls >= 1)
        val startsAtStop = h.recognizer.startCalls
        h.scheduler.advanceBy(5_000)
        assertEquals(startsAtStop, h.recognizer.startCalls)

        // A successful result resets the consecutive error counter.
        val reset = newDictationHarness()
        reset.error(SpeechRecognizerErrorMapper.ERROR_SERVER)
        reset.scheduler.advanceBy(250)
        reset.final("ok")
        reset.scheduler.advanceBy(250)
        reset.error(SpeechRecognizerErrorMapper.ERROR_SERVER)
        assertTrue(reset.controller.isActive)
        reset.scheduler.advanceBy(250)
        reset.error(SpeechRecognizerErrorMapper.ERROR_SERVER)
        assertTrue(reset.controller.isActive)
        reset.scheduler.advanceBy(500)
        reset.error(SpeechRecognizerErrorMapper.ERROR_SERVER)
        assertFalse(reset.controller.isActive)
        assertEquals("ok", reset.ended.single().combinedText)
    }

    @Test
    fun sixtySecondSilenceLimitStopsWithShortReadableMessageKeepingCommittedText() {
        val h = newDictationHarness()
        h.final("early words")
        h.scheduler.advanceBy(250)
        assertTrue(h.controller.isActive)

        h.scheduler.advanceBy(59_749)
        assertTrue(h.controller.isActive)
        h.scheduler.advanceBy(1)

        assertFalse(h.controller.isActive)
        val result = h.ended.single()
        assertEquals(DictationEndReason.SILENCE_TIMEOUT, result.reason)
        assertEquals("early words", result.combinedText)
        assertTrue(result.errorMessage!!.contains("60"))
        assertTrue(result.errorMessage.contains("code"))
        assertTrue(h.recognizer.destroyCalls >= 1)
    }

    @Test
    fun fatalErrorCodesStopImmediatelyAndKeepPartialWithCodeInMessage() {
        val fatalCodes = listOf(
            SpeechRecognizerErrorMapper.ERROR_INSUFFICIENT_PERMISSIONS,
            SpeechRecognizerErrorMapper.ERROR_NETWORK,
            SpeechRecognizerErrorMapper.ERROR_AUDIO,
            SpeechRecognizerErrorMapper.ERROR_TOO_MANY_REQUESTS,
            SpeechRecognizerErrorMapper.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizerErrorMapper.ERROR_LANGUAGE_UNAVAILABLE,
            999
        )
        for (code in fatalCodes) {
            val h = newDictationHarness(initialDraft = "Draft")
            val seg = h.segment()
            h.partial("partial words", seg)
            h.error(code, seg = seg)
            assertFalse("code $code must stop session", h.controller.isActive)
            val result = h.ended.single()
            assertEquals("Draft partial words", result.combinedText)
            assertTrue(result.errorMessage!!.contains("code $code"))
            assertTrue(h.recognizer.destroyCalls >= 1)
            h.scheduler.advanceBy(10_000)
            assertEquals(1, h.recognizer.startCalls)
        }
    }

    @Test
    fun stopWaitsForFinalResultOrTimesOutUsingLastPartial() {
        val h = newDictationHarness(initialDraft = "Draft")
        val seg = h.segment()
        h.partial("hello wor", seg)
        assertTrue(h.controller.stop())
        assertTrue(h.controller.isStopping)
        assertEquals(1, h.recognizer.stopListeningCalls)
        assertFalse(h.controller.stop())
        assertEquals(1_000L, ContinuousDictationController.DEFAULT_STOP_WAIT_MS)
        h.scheduler.advanceBy(ContinuousDictationController.DEFAULT_STOP_WAIT_MS - 1)
        assertTrue(h.ended.isEmpty())

        h.final("hello world", seg)
        assertFalse(h.controller.isActive)
        val result = h.ended.single()
        assertEquals(DictationEndReason.STOPPED, result.reason)
        assertNull(result.errorMessage)
        assertEquals("Draft hello world", result.combinedText)
        assertEquals(1, h.recognizer.destroyCalls)
        h.scheduler.advanceBy(5_000)
        assertEquals(1, h.recognizer.startCalls)
        assertEquals(1, h.ended.size)

        val timeout = newDictationHarness(initialDraft = "Draft")
        val timeoutSeg = timeout.segment()
        timeout.partial("last partial", timeoutSeg)
        assertTrue(timeout.controller.stop())
        timeout.scheduler.advanceBy(ContinuousDictationController.DEFAULT_STOP_WAIT_MS - 1)
        assertTrue(timeout.ended.isEmpty())
        timeout.scheduler.advanceBy(1)
        val timeoutResult = timeout.ended.single()
        assertEquals(DictationEndReason.STOPPED, timeoutResult.reason)
        assertNull(timeoutResult.errorMessage)
        assertEquals("Draft last partial", timeoutResult.combinedText)
        assertFalse(timeout.controller.isActive)
        assertEquals(1, timeout.recognizer.destroyCalls)
        timeout.scheduler.advanceBy(5_000)
        assertEquals(1, timeout.recognizer.startCalls)
    }

    @Test
    fun sendStopsThenSendsExactlyOnceAndIgnoresRepeatTaps() {
        val h = newDictationHarness(initialDraft = "Draft")
        val seg = h.segment()
        h.partial("send this", seg)
        assertTrue(h.controller.send())
        assertFalse(h.controller.send())
        assertFalse(h.controller.stop())
        assertEquals(1, h.recognizer.stopListeningCalls)
        assertTrue(h.ended.isEmpty())

        h.final("send this now", seg)
        assertEquals(1, h.ended.size)
        val result = h.ended.single()
        assertEquals(DictationEndReason.SENT, result.reason)
        assertTrue(result.sendRequested)
        assertNull(result.errorMessage)
        assertEquals("Draft send this now", result.combinedText)
        assertFalse(h.controller.send())
        assertFalse(h.controller.stop())
        h.scheduler.advanceBy(5_000)
        assertEquals(1, h.ended.size)
        assertEquals(1, h.recognizer.destroyCalls)

        val timeoutSend = newDictationHarness(initialDraft = "Draft")
        val timeoutSeg = timeoutSend.segment()
        timeoutSend.partial("partial send", timeoutSeg)
        assertTrue(timeoutSend.controller.send())
        timeoutSend.scheduler.advanceBy(ContinuousDictationController.DEFAULT_STOP_WAIT_MS - 1)
        assertTrue(timeoutSend.ended.isEmpty())
        timeoutSend.scheduler.advanceBy(1)
        assertEquals(1, timeoutSend.ended.size)
        assertTrue(timeoutSend.ended.single().sendRequested)
        assertEquals("Draft partial send", timeoutSend.ended.single().combinedText)
        timeoutSend.scheduler.advanceBy(5_000)
        assertEquals(1, timeoutSend.ended.size)
    }

    @Test
    fun cancelRestoresOriginalDraftAndKillsPendingRestartsAndPendingSend() {
        val h = newDictationHarness(initialDraft = "Original typed draft")
        val seg = h.segment()
        val listener = h.recognizer.activeListener!!
        h.partial("spoken", seg)
        h.error(SpeechRecognizerErrorMapper.ERROR_SERVER, seg = seg)
        assertEquals("Original typed draft spoken", h.controller.combinedText)
        assertTrue(h.controller.isActive)

        val restored = h.controller.cancel()
        assertEquals("Original typed draft", restored)
        assertEquals("Original typed draft", h.controller.combinedText)
        assertFalse(h.controller.isActive)
        assertEquals(1, h.recognizer.destroyCalls)
        val startsAfterCancel = h.recognizer.startCalls
        listener.onPartialResult(seg, "late partial")
        listener.onFinalResult(seg, SpeechResultPayload(recognitionResults = listOf("late final")))
        listener.onError(seg, SpeechRecognizerErrorMapper.ERROR_NETWORK, "late error")
        h.scheduler.advanceBy(5_000)
        assertEquals("Original typed draft", h.controller.combinedText)
        assertEquals(startsAfterCancel, h.recognizer.startCalls)
        assertTrue(h.ended.isEmpty())

        val pendingStop = newDictationHarness(initialDraft = "Stop draft")
        pendingStop.partial("pending stop", pendingStop.segment())
        assertTrue(pendingStop.controller.stop())
        assertTrue(pendingStop.controller.isStopping)
        val restoredStop = pendingStop.controller.cancel()
        assertEquals("Stop draft", restoredStop)
        assertEquals("Stop draft", pendingStop.controller.combinedText)
        pendingStop.scheduler.advanceBy(5_000)
        assertTrue(pendingStop.ended.isEmpty())
        assertEquals(1, pendingStop.recognizer.destroyCalls)

        val pendingSend = newDictationHarness(initialDraft = "Draft")
        pendingSend.partial("pending send", pendingSend.segment())
        assertTrue(pendingSend.controller.send())
        assertTrue(pendingSend.controller.isStopping)
        val restoredPending = pendingSend.controller.cancel()
        assertEquals("Draft", restoredPending)
        pendingSend.scheduler.advanceBy(5_000)
        assertTrue(pendingSend.ended.isEmpty())
        assertEquals(1, pendingSend.recognizer.destroyCalls)
    }

    @Test
    fun onStopEndsSessionImmediatelyPreservesTextAndNeverSends() {
        val h = newDictationHarness(initialDraft = "Draft")
        val seg = h.segment()
        h.partial("partial words", seg)
        h.final("first sentence", seg)
        h.scheduler.advanceBy(250)
        val seg2 = h.segment()
        h.partial("second partial", seg2)

        val preserved = h.controller.endForBackground()
        assertEquals("Draft first sentence second partial", preserved)
        assertFalse(h.controller.isActive)
        assertTrue(h.controller.isEnded)
        assertEquals("Draft first sentence second partial", h.controller.combinedText)
        assertEquals(1, h.recognizer.destroyCalls)
        assertEquals(0, h.recognizer.stopListeningCalls)
        assertTrue(h.ended.isEmpty())

        val starts = h.recognizer.startCalls
        h.scheduler.advanceBy(10_000)
        assertEquals(starts, h.recognizer.startCalls)
        assertTrue(h.ended.isEmpty())
    }

    @Test
    fun manualTypingEndsSessionAndKeepsEditedText() {
        val h = newDictationHarness(initialDraft = "Draft")
        h.partial("spoken", h.segment())
        val kept = h.controller.endForManualEdit("Draft edited by hand")
        assertEquals("Draft edited by hand", kept)
        assertEquals("Draft edited by hand", h.controller.combinedText)
        assertFalse(h.controller.isActive)
        assertEquals(1, h.recognizer.destroyCalls)
        val starts = h.recognizer.startCalls
        h.scheduler.advanceBy(5_000)
        assertEquals(starts, h.recognizer.startCalls)
        assertTrue(h.ended.isEmpty())
    }

    @Test
    fun recognizerIsReusedAcrossSegmentsAndRecreatedOnlyAfterClientOrBusy() {
        val h = newDictationHarness()
        h.final("a")
        h.scheduler.advanceBy(250)
        h.final("b")
        h.scheduler.advanceBy(250)
        assertEquals(3, h.recognizer.startCalls)
        assertEquals(0, h.recognizer.destroyCalls)
        assertEquals(0, h.recognizer.cancelAndDestroyCalls)

        h.error(SpeechRecognizerErrorMapper.ERROR_SERVER)
        assertEquals(0, h.recognizer.cancelAndDestroyCalls)
        assertEquals(0, h.recognizer.destroyCalls)
        h.scheduler.advanceBy(250)
        h.error(SpeechRecognizerErrorMapper.ERROR_CLIENT)
        assertEquals(1, h.recognizer.cancelAndDestroyCalls)
        assertTrue(h.controller.isActive)
        h.scheduler.advanceBy(500)
        h.final("c")
        h.scheduler.advanceBy(250)
        h.error(SpeechRecognizerErrorMapper.ERROR_RECOGNIZER_BUSY)
        assertEquals(2, h.recognizer.cancelAndDestroyCalls)
        assertTrue(h.controller.isActive)
        assertEquals(0, h.recognizer.destroyCalls)
    }

    @Test
    fun testMicSingleShotSessionFinalizesOnceAndNeverRestarts() {
        val timeoutFlow = DeviceSpeechSessionFlow("")
        assertEquals("mic partial", timeoutFlow.onPartialText("mic partial"))
        timeoutFlow.onStopRequested()
        val timeoutOutcome = timeoutFlow.onGraceTimeout()
        assertEquals("mic partial", timeoutOutcome.spokenText)
        assertTrue(timeoutFlow.finalized)
        assertTrue(timeoutFlow.onFinalText("late final").isDuplicate)
        assertNull(timeoutFlow.onPartialText("more partial"))
        assertTrue(timeoutFlow.onError(SpeechRecognizerErrorMapper.ERROR_NO_MATCH, "late").isDuplicate)

        val finalFlow = DeviceSpeechSessionFlow("")
        finalFlow.onStopRequested()
        val finalOutcome = finalFlow.onFinalText("mic done")
        assertEquals("mic done", finalOutcome.spokenText)
        assertTrue(finalFlow.onFinalText("again").isDuplicate)
        assertTrue(finalFlow.onGraceTimeout().isDuplicate)
    }

    @Test
    fun stopAndSendDuringRestartGapFinishImmediatelyWithoutWaiting() {
        val stopGap = newDictationHarness(initialDraft = "Draft")
        val stopSeg = stopGap.segment()
        stopGap.partial("gap words", stopSeg)
        stopGap.final("gap words", stopSeg)
        val stopStarts = stopGap.recognizer.startCalls
        assertTrue(stopGap.controller.stop())
        assertFalse(stopGap.controller.isActive)
        assertEquals(1, stopGap.ended.size)
        val stopResult = stopGap.ended.single()
        assertEquals(DictationEndReason.STOPPED, stopResult.reason)
        assertNull(stopResult.errorMessage)
        assertFalse(stopResult.sendRequested)
        assertEquals("Draft gap words", stopResult.combinedText)
        assertEquals(0, stopGap.recognizer.stopListeningCalls)
        assertEquals(1, stopGap.recognizer.destroyCalls)
        stopGap.scheduler.advanceBy(5_000)
        assertEquals(stopStarts, stopGap.recognizer.startCalls)
        assertEquals(1, stopGap.ended.size)

        val sendGap = newDictationHarness(initialDraft = "Draft")
        val sendSeg = sendGap.segment()
        sendGap.partial("send gap", sendSeg)
        sendGap.final("send gap", sendSeg)
        val sendStarts = sendGap.recognizer.startCalls
        assertTrue(sendGap.controller.send())
        assertFalse(sendGap.controller.send())
        assertFalse(sendGap.controller.stop())
        assertFalse(sendGap.controller.isActive)
        assertEquals(1, sendGap.ended.size)
        val sendResult = sendGap.ended.single()
        assertEquals(DictationEndReason.SENT, sendResult.reason)
        assertTrue(sendResult.sendRequested)
        assertNull(sendResult.errorMessage)
        assertEquals("Draft send gap", sendResult.combinedText)
        assertEquals(0, sendGap.recognizer.stopListeningCalls)
        sendGap.scheduler.advanceBy(5_000)
        assertEquals(sendStarts, sendGap.recognizer.startCalls)
        assertEquals(1, sendGap.ended.size)
    }

    @Test
    fun recoverableErrorsDuringStopOrSendFinishNormallyWithoutErrorOrDroppedSend() {
        val recoverableCodes = listOf(
            SpeechRecognizerErrorMapper.ERROR_NO_MATCH,
            SpeechRecognizerErrorMapper.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizerErrorMapper.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizerErrorMapper.ERROR_CLIENT
        )
        for (code in recoverableCodes) {
            val stopH = newDictationHarness(initialDraft = "Draft")
            val stopSeg = stopH.segment()
            stopH.partial("stop words", stopSeg)
            assertTrue(stopH.controller.stop())
            stopH.error(code, seg = stopSeg)
            assertFalse(stopH.controller.isActive)
            val stopResult = stopH.ended.single()
            assertEquals(DictationEndReason.STOPPED, stopResult.reason)
            assertNull(stopResult.errorMessage)
            assertFalse(stopResult.sendRequested)
            assertEquals("Draft stop words", stopResult.combinedText)
            assertEquals(1, stopH.recognizer.destroyCalls)
            assertEquals(0, stopH.recognizer.cancelAndDestroyCalls)
            stopH.scheduler.advanceBy(5_000)
            assertEquals(1, stopH.ended.size)

            val sendH = newDictationHarness(initialDraft = "Draft")
            val sendSeg = sendH.segment()
            sendH.partial("send words", sendSeg)
            assertTrue(sendH.controller.send())
            sendH.error(code, seg = sendSeg)
            assertFalse(sendH.controller.isActive)
            val sendResult = sendH.ended.single()
            assertEquals(DictationEndReason.SENT, sendResult.reason)
            assertTrue(sendResult.sendRequested)
            assertNull(sendResult.errorMessage)
            assertEquals("Draft send words", sendResult.combinedText)
            assertEquals(1, sendH.recognizer.destroyCalls)
            sendH.scheduler.advanceBy(5_000)
            assertEquals(1, sendH.ended.size)
        }
    }

    @Test
    fun fatalErrorDuringPendingSendAbortsSendKeepsTextAndShowsCodedError() {
        val h = newDictationHarness(initialDraft = "Draft")
        val seg = h.segment()
        h.partial("saved words", seg)
        assertTrue(h.controller.send())
        h.error(SpeechRecognizerErrorMapper.ERROR_NETWORK, seg = seg)

        assertFalse(h.controller.isActive)
        val result = h.ended.single()
        assertEquals(DictationEndReason.ERROR, result.reason)
        assertFalse(result.sendRequested)
        assertTrue(result.errorMessage!!.contains("code 2"))
        assertEquals("Draft saved words", result.combinedText)
        assertTrue(h.recognizer.destroyCalls >= 1)
        h.scheduler.advanceBy(5_000)
        assertEquals(1, h.ended.size)
    }

    @Test
    fun transientBusyIsSilentRecreatesRecognizerAndOnlySurfacesAtFailureCap() {
        val h = newDictationHarness(initialDraft = "Draft")
        val seg1 = h.segment()
        h.partial("keep", seg1)
        h.error(SpeechRecognizerErrorMapper.ERROR_RECOGNIZER_BUSY, seg = seg1)
        assertTrue(h.controller.isActive)
        assertTrue(h.ended.isEmpty())
        assertEquals("Draft keep", h.controller.combinedText)
        assertEquals(1, h.recognizer.cancelAndDestroyCalls)
        val startsAfterFirst = h.recognizer.startCalls
        h.scheduler.advanceBy(249)
        assertEquals(startsAfterFirst, h.recognizer.startCalls)
        h.scheduler.advanceBy(1)
        assertEquals(startsAfterFirst + 1, h.recognizer.startCalls)

        val seg2 = h.segment()
        h.partial("more", seg2)
        h.error(SpeechRecognizerErrorMapper.ERROR_RECOGNIZER_BUSY, seg = seg2)
        assertTrue(h.controller.isActive)
        assertTrue(h.ended.isEmpty())
        assertEquals("Draft keep more", h.controller.combinedText)
        assertEquals(2, h.recognizer.cancelAndDestroyCalls)
        val startsAfterSecond = h.recognizer.startCalls
        h.scheduler.advanceBy(499)
        assertEquals(startsAfterSecond, h.recognizer.startCalls)
        h.scheduler.advanceBy(1)
        assertEquals(startsAfterSecond + 1, h.recognizer.startCalls)

        val seg3 = h.segment()
        h.partial("last", seg3)
        h.error(SpeechRecognizerErrorMapper.ERROR_RECOGNIZER_BUSY, seg = seg3)
        assertFalse(h.controller.isActive)
        val result = h.ended.single()
        assertEquals(DictationEndReason.ERROR, result.reason)
        assertTrue(result.errorMessage!!.contains("code 8"))
        assertEquals("Draft keep more last", result.combinedText)
        assertTrue(h.recognizer.destroyCalls >= 1)
        h.scheduler.advanceBy(5_000)
        assertEquals(1, h.ended.size)
    }
}

private class FakeVoiceScheduler : VoiceDelayedScheduler {
    private class Task(
        val id: Long,
        val dueAt: Long,
        val action: () -> Unit,
        var cancelled: Boolean = false,
        var executed: Boolean = false
    )

    private val tasks = mutableListOf<Task>()
    private var nextId = 1L
    var nowMs: Long = 0L
        private set

    override fun schedule(delayMs: Long, action: () -> Unit): ScheduledVoiceTask {
        val task = Task(nextId++, nowMs + delayMs.coerceAtLeast(0L), action)
        tasks.add(task)
        return object : ScheduledVoiceTask {
            override fun cancel() {
                task.cancelled = true
            }
        }
    }

    fun advanceBy(ms: Long) {
        val target = nowMs + ms.coerceAtLeast(0L)
        while (true) {
            val next = tasks
                .filter { !it.cancelled && !it.executed && it.dueAt <= target }
                .minWithOrNull(compareBy<Task> { it.dueAt }.thenBy { it.id })
                ?: break
            nowMs = next.dueAt.coerceAtLeast(nowMs)
            next.executed = true
            next.action()
        }
        nowMs = target
    }
}

private class FakeContinuousRecognizer : ContinuousSpeechRecognizer {
    override fun isAvailable(): Boolean = true

    val startedSegmentIds = mutableListOf<Long>()
    var startCalls: Int = 0
    var stopListeningCalls: Int = 0
    var cancelAndDestroyCalls: Int = 0
    var destroyCalls: Int = 0
    var activeSegmentId: Long? = null
    var activeListener: ContinuousSpeechListener? = null
    var activeLanguageTag: String? = null

    override fun startListening(
        segmentId: Long,
        languageTag: String,
        listener: ContinuousSpeechListener
    ) {
        startCalls += 1
        activeSegmentId = segmentId
        activeListener = listener
        activeLanguageTag = languageTag
        startedSegmentIds += segmentId
    }

    override fun stopListening() {
        stopListeningCalls += 1
    }

    override fun cancelAndDestroy() {
        cancelAndDestroyCalls += 1
        activeSegmentId = null
        activeListener = null
    }

    override fun destroy() {
        destroyCalls += 1
        activeSegmentId = null
        activeListener = null
    }
}

private class DictationHarness(
    val recognizer: FakeContinuousRecognizer,
    val scheduler: FakeVoiceScheduler,
    val controller: ContinuousDictationController,
    val ended: MutableList<DictationEndResult>
) {
    fun segment(): Long = recognizer.activeSegmentId ?: error("No active recognizer segment")

    fun partial(text: String, segmentId: Long = segment()) {
        recognizer.activeListener!!.onPartialResult(segmentId, text)
    }

    fun final(text: String, segmentId: Long = segment()) {
        val payload = if (text.isBlank()) {
            SpeechResultPayload()
        } else {
            SpeechResultPayload(recognitionResults = listOf(text))
        }
        recognizer.activeListener!!.onFinalResult(segmentId, payload)
    }

    fun error(code: Int, seg: Long = segment()) {
        recognizer.activeListener!!.onError(seg, code, SpeechRecognizerErrorMapper.mapMessage(code))
    }
}

private fun newDictationHarness(initialDraft: String = ""): DictationHarness {
    val recognizer = FakeContinuousRecognizer()
    val scheduler = FakeVoiceScheduler()
    val ended = mutableListOf<DictationEndResult>()
    val controller = ContinuousDictationController(
        recognizer = recognizer,
        scheduler = scheduler,
        languageTag = VoiceLanguageMode.AUTO.speechRecognizerLocale,
        onSessionEnded = { ended += it }
    )
    controller.start(initialDraft)
    return DictationHarness(recognizer, scheduler, controller, ended)
}
