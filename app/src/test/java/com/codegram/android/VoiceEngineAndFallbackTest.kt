package com.codegram.android

import com.codegram.android.runtime.CloudTranscriptParsers
import com.codegram.android.runtime.GeminiTranscribeModel
import com.codegram.android.runtime.LiveVoiceSessionController
import com.codegram.android.runtime.LiveVoiceTranscriptMerger
import com.codegram.android.runtime.VoiceEngineType
import com.codegram.android.runtime.VoiceFallbackChain
import com.codegram.android.runtime.VoiceLanguageMode
import com.codegram.android.runtime.WavEncoder
import com.codegram.android.runtime.WhisperModelVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VoiceEngineAndFallbackTest {

    @Test
    fun whisperModelMetadataMatchesVerifiedHuggingFaceFiles() {
        assertEquals("ggml-base.bin", WhisperModelVariant.BASE.fileName)
        assertEquals(147_951_465L, WhisperModelVariant.BASE.exactSizeBytes)
        assertEquals(64, WhisperModelVariant.BASE.sha256.length)
        assertEquals("ggml-small-q5_1.bin", WhisperModelVariant.SMALL_Q5_1.fileName)
        assertEquals(190_085_487L, WhisperModelVariant.SMALL_Q5_1.exactSizeBytes)
        assertEquals("ggml-small.bin", WhisperModelVariant.SMALL.fileName)
        assertEquals(487_601_967L, WhisperModelVariant.SMALL.exactSizeBytes)
        assertTrue(WhisperModelVariant.BASE.downloadUrl.startsWith("https://huggingface.co/ggerganov/whisper.cpp/resolve/main/"))
        assertEquals(VoiceEngineType.OFFLINE_WHISPER, VoiceEngineType.fromId(null))
        assertEquals(VoiceLanguageMode.AUTO, VoiceLanguageMode.fromId(null))
        assertEquals("gemini-3.5-transcribe-live", GeminiTranscribeModel.GEMINI_3_5_LIVE.modelId)
        assertEquals("gemini-transcribe-live-1", GeminiTranscribeModel.GEMINI_LIVE_1.modelId)
    }

    @Test
    fun fallbackChainOrdersCloudModelsAndEndsWithOfflineWhisper() {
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
                VoiceEngineType.GEMINI_TRANSCRIBE,
                VoiceEngineType.OFFLINE_WHISPER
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

        val offlineDefault = VoiceFallbackChain.buildChain(
            primaryEngine = VoiceEngineType.OFFLINE_WHISPER,
            selectedGeminiModel = GeminiTranscribeModel.GEMINI_3_5_LIVE,
            hasGroqKey = false,
            hasGeminiKey = false,
            autoFallbackEnabled = true
        )
        assertEquals(listOf(VoiceEngineType.OFFLINE_WHISPER), offlineDefault.map { it.engine })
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
    fun pcmRmsStitchingAndSessionStateGuardsWork() {
        assertEquals(0f, LiveVoiceTranscriptMerger.computePcmRmsFromBytes(ByteArray(1024)), 0.001f)
        val samples = ShortArray(512) { if (it % 2 == 0) 6000 else -6000 }
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) buf.putShort(s)
        val rms = LiveVoiceTranscriptMerger.computePcmRmsFromBytes(buf.array(), buf.array().size)
        assertTrue(rms > 0.2f && rms <= 1f)
        assertEquals("0:07", LiveVoiceTranscriptMerger.formatElapsed(7))
        assertEquals("1:05", LiveVoiceTranscriptMerger.formatElapsed(65))
        assertEquals("hello world how are you", LiveVoiceTranscriptMerger.stitchSegment("hello world", "world how are you"))

        val controller = LiveVoiceSessionController(VoiceEngineType.OFFLINE_WHISPER, VoiceLanguageMode.AUTO)
        val g1 = controller.beginSession("Existing draft", VoiceEngineType.OFFLINE_WHISPER, VoiceLanguageMode.AUTO)
        controller.updateElapsed(g1, 3)
        controller.updateRms(g1, 0.5f)
        assertEquals(3, controller.state.value.elapsedSeconds)
        assertTrue(controller.state.value.normalizedRms > 0f)

        assertEquals("Existing draft", controller.cancel(VoiceEngineType.OFFLINE_WHISPER, VoiceLanguageMode.AUTO))
        assertFalse(controller.state.value.isListening)
        assertEquals(0, controller.state.value.elapsedSeconds)

        // Late timer update dropped
        controller.updateElapsed(g1, 99)
        assertEquals(0, controller.state.value.elapsedSeconds)

        val g2 = controller.beginSession("Fix", VoiceEngineType.GROQ_WHISPER, VoiceLanguageMode.AUTO)
        controller.setTranscribing(g2, "Transcribing...")
        assertTrue(controller.state.value.isTranscribing)
        val combined = controller.completeWithTranscript(g2, VoiceEngineType.GROQ_WHISPER, VoiceLanguageMode.AUTO, "login crash")
        assertEquals("Fix login crash", combined)
        assertFalse(controller.state.value.isListening)
        assertFalse(controller.state.value.isTranscribing)
    }
}
