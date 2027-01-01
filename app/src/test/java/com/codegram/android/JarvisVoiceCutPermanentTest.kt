package com.codegram.android

import com.codegram.android.runtime.JarvisAudioFocusPolicy
import com.codegram.android.runtime.JarvisDebouncedBargeInDetector
import com.codegram.android.runtime.JarvisPcmFadeHelper
import com.codegram.android.runtime.JarvisPlaybackBufferPolicy
import com.codegram.android.runtime.JarvisPlaybackFrameTracker
import com.codegram.android.runtime.JarvisTurnPlaybackQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JarvisVoiceCutPermanentTest {

    @Test
    fun jitterPrebufferCushionsOnsetAndDrainsAllBytesWithoutDrop() {
        val preBytes = JarvisPlaybackBufferPolicy.PREBUFFER_BYTES // 7,680 B (~160ms @ 24kHz)
        val queue = JarvisTurnPlaybackQueue(prebufferBytes = preBytes, maxQueueBytes = 200_000)

        // Chunk 1 (3,000 B < 7,680 B): held back until pre-buffer cushion fills
        val turnId = queue.enqueue(ByteArray(3_000) { 1 })
        assertTrue(turnId > 0L)
        assertNull("Chunk 1 below pre-buffer threshold must wait", queue.tryPollReady())

        // Chunk 2 (3,000 B -> 6,000 B < 7,680 B): still cushioning
        assertEquals(turnId, queue.enqueue(ByteArray(3_000) { 2 }, turnId))
        assertNull("Chunk 2 still below pre-buffer threshold must wait", queue.tryPollReady())

        // Chunk 3 (3,000 B -> 9,000 B >= 7,680 B): gate opens cleanly!
        assertEquals(turnId, queue.enqueue(ByteArray(3_000) { 3 }, turnId))
        assertTrue(queue.markTurnComplete(turnId))

        var drainedBytes = 0
        var sawEndOfTurn = false
        val seenTags = mutableListOf<Byte>()
        while (true) {
            val next = queue.tryPollReady() ?: break
            if (next.isEndOfTurn) {
                sawEndOfTurn = true
                assertEquals(turnId, next.turnId)
            } else {
                drainedBytes += next.data.size
                seenTags += next.data[0]
            }
        }
        assertEquals("Zero bytes may be dropped during normal drain", 9_000, drainedBytes)
        assertEquals(listOf<Byte>(1, 2, 3), seenTags)
        assertTrue("End-of-turn marker must arrive after all PCM chunks", sawEndOfTurn)
        assertEquals(0L, queue.droppedBytes())
        assertTrue("Peak queue ms should reflect buffered audio", queue.peakQueueMs() >= 160L)
    }

    @Test
    fun shortUtteranceBelowPrebufferFlushesImmediatelyOnTurnComplete() {
        val queue = JarvisTurnPlaybackQueue(prebufferBytes = 7_680, maxQueueBytes = 100_000)
        val turnId = queue.enqueue(ByteArray(2_400) { 7 }) // 50ms ("Haan")
        assertNull(queue.tryPollReady())

        assertTrue(queue.markTurnComplete(turnId))
        val audio = queue.tryPollReady()
        assertNotNull("Short utterance must release immediately on markTurnComplete", audio)
        assertFalse(audio!!.isEndOfTurn)
        assertEquals(2_400, audio.data.size)

        val eot = queue.tryPollReady()
        assertNotNull(eot)
        assertTrue(eot!!.isEndOfTurn)
    }

    @Test
    fun staleTurnIdCancelEnqueueAndCompleteCannotAffectNewerActiveTurn() {
        val queue = JarvisTurnPlaybackQueue(prebufferBytes = 100, maxQueueBytes = 100_000)
        val turn1 = queue.enqueue(ByteArray(500) { 1 })
        assertTrue(queue.markTurnComplete(turn1))

        val turn2 = queue.enqueue(ByteArray(1_000) { 2 })
        assertTrue(turn2 > turn1)

        // Delayed cancel from turn 1 MUST be ignored completely!
        assertFalse("Stale cancel must return false", queue.cancelIfCurrent(turn1))
        assertTrue("Turn 2 audio must remain intact", queue.hasPendingForTurn(turn2))

        // Cancelling active turn 2 works and rejects any late turn 2 chunks/complete signals.
        assertTrue(queue.cancelIfCurrent(turn2))
        assertEquals("Late chunk for cancelled turn 2 must be rejected", 0L, queue.enqueue(ByteArray(500) { 9 }, turn2))
        assertFalse("Late complete for cancelled turn 2 must be rejected", queue.markTurnComplete(turn2))

        // Turn 3 starts cleanly after cancellation.
        val turn3 = queue.enqueue(ByteArray(1_200) { 3 })
        assertTrue(turn3 > turn2)
        val chunk = queue.tryPollReady()
        assertNotNull(chunk)
        assertEquals(turn3, chunk!!.turnId)
        assertEquals(3.toByte(), chunk.data[0])
    }

    @Test
    fun boundedQueueTracksExactDroppedBytesOnOverflow() {
        val queue = JarvisTurnPlaybackQueue(prebufferBytes = 50, maxQueueBytes = 1_000)
        val turn = queue.enqueue(ByteArray(600) { 1 })
        queue.enqueue(ByteArray(600) { 2 }, turn)
        assertEquals(600L, queue.droppedBytes())
        assertEquals(600L, queue.queuedBytes())
    }

    @Test
    fun debouncedBargeInIgnoresShortSpikesAndEchoBurstsAndTriggersOnSustainedSpeech() {
        val detector = JarvisDebouncedBargeInDetector(
            baseThresholdRms = 0.24f,
            echoGuardMultiplier = 1.30f,
            sustainedMs = 200L
        )
        // Single loud spike on loudspeaker (below echo-aware threshold 0.40 * 1.3 = 0.52)
        assertFalse(
            detector.evaluate(
                micRms = 0.45f,
                outputRms = 0.40f,
                isJarvisSpeaking = true,
                isPureFullDuplex = false,
                autoBargeInEnabled = true,
                nowMs = 1_000L
            )
        )
        // Short 100ms spike above threshold that drops away before 200ms debounce
        assertFalse(detector.evaluate(0.65f, 0.30f, true, false, true, nowMs = 2_000L))
        assertFalse(detector.evaluate(0.65f, 0.30f, true, false, true, nowMs = 2_100L))
        assertFalse(detector.evaluate(0.05f, 0.30f, true, false, true, nowMs = 2_150L))
        assertEquals("Suppressed false barge-in spike must be counted", 1, detector.suppressedCount())

        // Sustained human speech >= 200ms cleanly triggers barge-in
        assertFalse(detector.evaluate(0.65f, 0.30f, true, false, true, nowMs = 3_000L))
        assertFalse(detector.evaluate(0.65f, 0.30f, true, false, true, nowMs = 3_150L))
        assertTrue(detector.evaluate(0.65f, 0.30f, true, false, true, nowMs = 3_210L))
    }

    @Test
    fun fadeOutRampMathClampsSafelyWithZeroOverflowOrNaN() {
        // Extreme Short.MIN_VALUE and Short.MAX_VALUE ramp cleanly to 0
        val rampNeg = JarvisPcmFadeHelper.buildFadeOutRamp(Short.MIN_VALUE, sampleRateHz = 24_000, fadeMs = 20L)
        assertEquals(480 * 2, rampNeg.size)
        val firstNeg = ((rampNeg[1].toInt() shl 8) or (rampNeg[0].toInt() and 0xFF)).toShort()
        val lastNeg = JarvisPcmFadeHelper.readLastSample(rampNeg)
        assertEquals(Short.MIN_VALUE, firstNeg)
        assertEquals(0.toShort(), lastNeg)

        val pcm = ByteArray(960 * 2) // 40ms @ 24kHz
        for (i in 0 until 960) {
            val s = if (i % 2 == 0) Short.MAX_VALUE.toInt() else Short.MIN_VALUE.toInt()
            pcm[i * 2] = (s and 0xFF).toByte()
            pcm[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        val fadedSamples = JarvisPcmFadeHelper.applyFadeOutPcm16Le(pcm, pcm.size, sampleRateHz = 24_000, fadeMs = 20L)
        assertEquals(480, fadedSamples)
        assertEquals(0.toShort(), JarvisPcmFadeHelper.readLastSample(pcm))

        // Safe on empty / odd-length arrays
        assertEquals(0, JarvisPcmFadeHelper.applyFadeOutPcm16Le(ByteArray(0)))
        assertEquals(0, JarvisPcmFadeHelper.applyFadeOutPcm16Le(ByteArray(1)))
        val rms = JarvisPcmFadeHelper.computePcm16RmsFast(pcm, pcm.size)
        assertFalse(rms.isNaN())
        assertTrue(rms in 0f..1f)
    }

    @Test
    fun playbackFrameTrackerTracksDrainAndHandlesWrapAndReset() {
        val tracker = JarvisPlaybackFrameTracker(sampleRateHz = 24_000)
        tracker.onBytesWritten(24_000 * 2) // 1000ms (24,000 frames)
        assertEquals(1_000L, tracker.remainingMs(0))
        assertEquals(500L, tracker.remainingMs(12_000))
        assertEquals(0L, tracker.remainingMs(24_000))

        // Reset simulates flush() before next turn
        tracker.reset()
        tracker.onBytesWritten(4_800) // 100ms (2,400 frames)
        assertEquals(100L, tracker.remainingMs(0))
        assertEquals(0L, tracker.remainingMs(2_400))
    }

    @Test
    fun audioFocusPolicyTransitionsWithoutKillingSession() {
        val duck = JarvisAudioFocusPolicy.onFocusChange(JarvisAudioFocusPolicy.FOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals(JarvisAudioFocusPolicy.PlaybackAction.DUCK, duck.action)
        assertEquals(0.25f, duck.gain, 0.001f)
        assertTrue(duck.shouldResumeWhenGained)

        val transient = JarvisAudioFocusPolicy.onFocusChange(JarvisAudioFocusPolicy.FOCUS_LOSS_TRANSIENT)
        assertEquals(JarvisAudioFocusPolicy.PlaybackAction.PAUSE_SOFT, transient.action)
        assertTrue(transient.shouldResumeWhenGained)

        val gain = JarvisAudioFocusPolicy.onFocusChange(JarvisAudioFocusPolicy.FOCUS_GAIN)
        assertEquals(JarvisAudioFocusPolicy.PlaybackAction.PLAY_FULL, gain.action)
        assertEquals(1.0f, gain.gain, 0.001f)
    }

    @Test
    fun jarvisAudioEngineUsesZeroAndroidTextToSpeech() {
        val base = listOf(File("app/src/main/java"), File("src/main/java")).first { it.exists() }
        val files = listOf(
            "com/codegram/android/runtime/JarvisAudioPlaybackCore.kt",
            "com/codegram/android/runtime/JarvisAudioEngine.kt",
            "com/codegram/android/runtime/JarvisLiveController.kt",
            "com/codegram/android/voice/JarvisLiveService.kt"
        )
        files.forEach { rel ->
            val src = File(base, rel).readText()
            assertFalse("No android.speech.tts import allowed in $rel", src.contains("android.speech.tts"))
            assertFalse("No TextToSpeech constructor allowed in $rel", src.contains("TextToSpeech("))
        }
    }
}
