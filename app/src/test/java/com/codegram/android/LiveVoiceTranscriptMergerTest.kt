package com.codegram.android

import android.speech.SpeechRecognizer
import com.codegram.android.runtime.LiveVoiceState
import com.codegram.android.runtime.LiveVoiceTranscriptMerger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveVoiceTranscriptMergerTest {

    @Test
    fun stitchesContinuousSegmentsWithoutDuplicateBoundaryWords() {
        val s1 = LiveVoiceTranscriptMerger.stitchSegment("", "hello world")
        assertEquals("hello world", s1)

        // Exact overlapping word across restart is deduplicated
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
    fun normalizesRmsStrictlyBetweenZeroAndOneAndFormatsTimer() {
        assertEquals(0f, LiveVoiceTranscriptMerger.normalizeRms(-10f), 0.001f)
        assertEquals(0f, LiveVoiceTranscriptMerger.normalizeRms(-2f), 0.001f)
        assertEquals(0.5f, LiveVoiceTranscriptMerger.normalizeRms(4f), 0.001f)
        assertEquals(1f, LiveVoiceTranscriptMerger.normalizeRms(10f), 0.001f)
        assertEquals(1f, LiveVoiceTranscriptMerger.normalizeRms(25f), 0.001f)
        assertEquals(0f, LiveVoiceTranscriptMerger.normalizeRms(Float.NaN), 0.001f)

        assertEquals("0:00", LiveVoiceTranscriptMerger.formatElapsed(0))
        assertEquals("0:07", LiveVoiceTranscriptMerger.formatElapsed(7))
        assertEquals("1:05", LiveVoiceTranscriptMerger.formatElapsed(65))

        assertTrue(LiveVoiceTranscriptMerger.isRecoverableSilenceError(SpeechRecognizer.ERROR_NO_MATCH))
        assertTrue(LiveVoiceTranscriptMerger.isRecoverableSilenceError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertFalse(LiveVoiceTranscriptMerger.isRecoverableSilenceError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
    }
}
