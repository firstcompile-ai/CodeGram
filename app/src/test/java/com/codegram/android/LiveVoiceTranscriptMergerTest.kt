package com.codegram.android

import com.codegram.android.runtime.LiveVoiceSessionController
import com.codegram.android.runtime.LiveVoiceState
import com.codegram.android.runtime.LiveVoiceTranscriptMerger
import com.codegram.android.runtime.VoiceLang
import com.codegram.android.runtime.VoskJsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LiveVoiceTranscriptMergerTest {

    @Test
    fun voskJsonParserExtractsPartialAndFinalTextCleanly() {
        assertEquals("hello code", VoskJsonParser.parsePartialText("""{"partial" : "hello code"}"""))
        assertEquals("hello code gram", VoskJsonParser.parseResultText("""{"text" : "  hello   code gram  "}"""))
        assertEquals("", VoskJsonParser.parsePartialText("""{"partial" : ""}"""))
        assertEquals("", VoskJsonParser.parseResultText("not-json"))
        assertEquals("नमस्ते भाई", VoskJsonParser.parseResultText("""{"text" : "नमस्ते भाई"}"""))
    }

    @Test
    fun stitchesContinuousSegmentsWithoutDuplicateSpacesOrWords() {
        val s1 = LiveVoiceTranscriptMerger.stitchSegment("", "hello   world")
        assertEquals("hello world", s1)

        val s2 = LiveVoiceTranscriptMerger.stitchSegment(s1, "world how are you")
        assertEquals("hello world how are you", s2)

        val s3 = LiveVoiceTranscriptMerger.stitchSegment(s2, "are you doing today")
        assertEquals("hello world how are you doing today", s3)

        val s4 = LiveVoiceTranscriptMerger.stitchSegment(s3, "mera app bana do")
        assertEquals("hello world how are you doing today mera app bana do", s4)
    }

    @Test
    fun preservesPreVoiceDraftOnCancelAndCombinesAllTextOnStop() {
        val state = LiveVoiceState(
            isListening = true,
            language = VoiceLang.EN_IN,
            preVoiceDraft = "Fix login bug in",
            committedText = "MainActivity",
            livePartialText = "please"
        )
        assertEquals("Fix login bug in", state.preVoiceDraft)
        assertEquals("Fix login bug in MainActivity please", state.combinedFullText)
        assertEquals("MainActivity please", state.combinedSpokenText)
        assertEquals(VoiceLang.HI_IN, VoiceLang.EN_IN.toggled())
        assertEquals(VoiceLang.EN_IN, VoiceLang.HI_IN.toggled())
    }

    @Test
    fun computesRealPcmRmsFromBytesAndShortsBetweenZeroAndOne() {
        // Silence yields 0f
        val silentShorts = ShortArray(1024)
        assertEquals(0f, LiveVoiceTranscriptMerger.computePcmRms(silentShorts), 0.001f)
        assertEquals(0f, LiveVoiceTranscriptMerger.computePcmRmsFromBytes(ByteArray(2048)), 0.001f)

        // Loud 16-bit little-endian PCM frame yields real normalized RMS inside (0f..1f]
        val samples = ShortArray(1024) { if (it % 2 == 0) 6000 else -6000 }
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) buf.putShort(s)
        val byteRms = LiveVoiceTranscriptMerger.computePcmRmsFromBytes(buf.array(), buf.array().size)
        val shortRms = LiveVoiceTranscriptMerger.computePcmRms(samples, samples.size)
        assertEquals(shortRms, byteRms, 0.001f)
        assertTrue(byteRms > 0.2f && byteRms <= 1f)

        // dB RMS bounds + NaN guard
        assertEquals(0f, LiveVoiceTranscriptMerger.normalizeRms(-10f), 0.001f)
        assertEquals(0.5f, LiveVoiceTranscriptMerger.normalizeRms(4f), 0.001f)
        assertEquals(1f, LiveVoiceTranscriptMerger.normalizeRms(10f), 0.001f)
        assertEquals(0f, LiveVoiceTranscriptMerger.normalizeRms(Float.NaN), 0.001f)

        assertEquals("0:00", LiveVoiceTranscriptMerger.formatElapsed(0))
        assertEquals("0:07", LiveVoiceTranscriptMerger.formatElapsed(7))
        assertEquals("1:05", LiveVoiceTranscriptMerger.formatElapsed(65))
        assertFalse(LiveVoiceState().isDownloadingModel)
    }

    @Test
    fun freshStartResetsAllTransientFieldsAfterCancelAndStopAndDropsStaleChunks() {
        val controller = LiveVoiceSessionController(VoiceLang.EN_IN)

        // Session 1: speak text, advance timer, then cancel
        val g1 = controller.beginSession(initialDraft = "Existing draft", lang = VoiceLang.EN_IN, needsDownload = false)
        controller.updateElapsed(g1, 1)
        controller.applyPartialChunk(g1, "hello", 0.4f)
        controller.updateElapsed(g1, 4)
        controller.applyFinalChunk(g1, "hello world", 0.5f)
        controller.applyPartialChunk(g1, "stale tail", 0.3f)

        // Independent timer and Vosk audio updates must never overwrite each other
        assertEquals(4, controller.state.value.elapsedSeconds)
        assertEquals("hello world", controller.state.value.committedText)
        assertEquals("stale tail", controller.state.value.livePartialText)
        assertTrue(controller.state.value.normalizedRms > 0f)

        val restoredDraft = controller.cancel(VoiceLang.EN_IN)
        assertEquals("Existing draft", restoredDraft)
        assertFalse(controller.state.value.isListening)
        assertEquals("", controller.state.value.committedText)
        assertEquals("", controller.state.value.livePartialText)
        assertEquals(0, controller.state.value.elapsedSeconds)
        assertEquals(0f, controller.state.value.normalizedRms, 0.0001f)

        // Late chunks from cancelled session 1 must be ignored
        controller.applyFinalChunk(g1, "ghost words", 0.9f)
        controller.applyPartialChunk(g1, "ghost partial", 0.9f)
        controller.updateElapsed(g1, 99)
        assertEquals("", controller.state.value.committedText)
        assertEquals("", controller.state.value.livePartialText)
        assertEquals(0, controller.state.value.elapsedSeconds)
        assertEquals(0f, controller.state.value.normalizedRms, 0.0001f)

        // Session 2: fresh start, speak, stop keeping transcript
        val g2 = controller.beginSession(initialDraft = "", lang = VoiceLang.EN_IN, needsDownload = false)
        controller.updateElapsed(g2, 2)
        controller.applyPartialChunk(g2, "build app", 0.6f)
        val snap = controller.state.value
        controller.invalidateForStop()
        val combined = controller.completeStop(VoiceLang.EN_IN, "build app now", snap)
        assertEquals("build app now", combined)

        // State must be completely reset after stop
        assertFalse(controller.state.value.isListening)
        assertEquals("", controller.state.value.committedText)
        assertEquals("", controller.state.value.livePartialText)
        assertEquals(0, controller.state.value.elapsedSeconds)
        assertEquals(0f, controller.state.value.normalizedRms, 0.0001f)

        // Session 3: new Mic tap starts completely clean with zero carryover from session 2
        val g3 = controller.beginSession(initialDraft = "", lang = VoiceLang.EN_IN, needsDownload = false)
        assertTrue(controller.state.value.isListening)
        assertEquals("", controller.state.value.committedText)
        assertEquals("", controller.state.value.livePartialText)
        assertEquals(0, controller.state.value.elapsedSeconds)
        assertEquals(0f, controller.state.value.normalizedRms, 0.0001f)

        // Late chunk from session 2 must be dropped in session 3
        controller.applyFinalChunk(g2, "build app now", 0.8f)
        assertEquals("", controller.state.value.committedText)

        // Real error surfacing must stop listening, reset transient fields, and ignore duplicate failure
        assertTrue(controller.failSession(g3, "Microphone audio unavailable"))
        assertFalse(controller.failSession(g3, "Duplicate error"))
        assertFalse(controller.state.value.isListening)
        assertEquals("", controller.state.value.committedText)
        assertEquals("", controller.state.value.livePartialText)
        assertEquals(0, controller.state.value.elapsedSeconds)
        assertEquals(0f, controller.state.value.normalizedRms, 0.0001f)
        assertEquals("Microphone audio unavailable", controller.state.value.errorMessage)
    }
}
