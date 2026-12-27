package com.codegram.android

import com.codegram.android.runtime.LiveVoiceState
import com.codegram.android.runtime.LiveVoiceTranscriptMerger
import com.codegram.android.runtime.SttModelManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveVoiceTranscriptMergerTest {

    @Test
    fun stitchesContinuousSegmentsWithoutDuplicateBoundaryWords() {
        val s1 = LiveVoiceTranscriptMerger.stitchSegment("", "hello world")
        assertEquals("hello world", s1)

        // Exact overlapping word across rolling window is deduplicated
        val s2 = LiveVoiceTranscriptMerger.stitchSegment(s1, "world how are you")
        assertEquals("hello world how are you", s2)

        // Multi-word overlap deduplication
        val s3 = LiveVoiceTranscriptMerger.stitchSegment(s2, "are you doing today")
        assertEquals("hello world how are you doing today", s3)

        // Non-overlapping Hindi/Hinglish segment appends cleanly
        val s4 = LiveVoiceTranscriptMerger.stitchSegment(s3, "mera app bana do")
        assertEquals("hello world how are you doing today mera app bana do", s4)
    }

    @Test
    fun preservesPreVoiceDraftOnCancelAndCombinesAllTextOnStop() {
        val state = LiveVoiceState(
            isListening = true,
            preVoiceDraft = "Fix login bug in",
            committedText = "MainActivity",
            livePartialText = "please"
        )
        assertEquals("Fix login bug in", state.preVoiceDraft)
        assertEquals("Fix login bug in MainActivity please", state.combinedFullText)
        assertEquals("MainActivity please", state.combinedSpokenText)
    }

    @Test
    fun normalizesRmsComputesPcmEnergyEncodesWavAndHandlesLongPauses() {
        assertEquals(0f, LiveVoiceTranscriptMerger.normalizeRms(-10f), 0.001f)
        assertEquals(0.5f, LiveVoiceTranscriptMerger.normalizeRms(4f), 0.001f)
        assertEquals(1f, LiveVoiceTranscriptMerger.normalizeRms(10f), 0.001f)
        assertEquals(0f, LiveVoiceTranscriptMerger.normalizeRms(Float.NaN), 0.001f)

        // Silent PCM buffer gives 0f; loud PCM tone stays strictly inside (0f..1f]
        val silence = ShortArray(1024)
        assertEquals(0f, LiveVoiceTranscriptMerger.computePcmRms(silence), 0.001f)
        val speech = ShortArray(1024) { if (it % 2 == 0) 6000 else -6000 }
        val speechRms = LiveVoiceTranscriptMerger.computePcmRms(speech)
        assertTrue(speechRms > 0.2f && speechRms <= 1f)
        assertTrue(LiveVoiceTranscriptMerger.isVoiceActive(speechRms))
        assertFalse(LiveVoiceTranscriptMerger.isVoiceActive(0f))

        // Valid 44-byte RIFF/WAVE header + 16-bit mono PCM payload
        val wav = LiveVoiceTranscriptMerger.encodeWav16kMono(speech)
        assertEquals(44 + speech.size * 2, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))

        // Continuous multi-pause buffering: silence-only buffer never emits/stops
        assertFalse(LiveVoiceTranscriptMerger.shouldEmitChunk(16_000, hadSpeechInWindow = false, silenceMs = 15_000L))
        assertFalse(LiveVoiceTranscriptMerger.shouldEmitChunk(8_000, hadSpeechInWindow = true, silenceMs = 400L))
        assertTrue(LiveVoiceTranscriptMerger.shouldEmitChunk(13_000, hadSpeechInWindow = true, silenceMs = 350L))
        assertTrue(LiveVoiceTranscriptMerger.shouldEmitChunk(19_200, hadSpeechInWindow = true, silenceMs = 0L))

        // Timer formatting
        assertEquals("0:00", LiveVoiceTranscriptMerger.formatElapsed(0))
        assertEquals("0:07", LiveVoiceTranscriptMerger.formatElapsed(7))
        assertEquals("1:05", LiveVoiceTranscriptMerger.formatElapsed(65))

        // sherpa-onnx stdout parser extracts real JSON text and ignores init noise
        val sampleOut = "Init complete\n{\"text\": \"hello bhai app bana do\", \"tokens\": []}\n"
        assertEquals("hello bhai app bana do", SttModelManager.parseSherpaStdout(sampleOut))
    }
}
