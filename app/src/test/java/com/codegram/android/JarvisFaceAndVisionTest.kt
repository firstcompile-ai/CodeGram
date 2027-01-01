package com.codegram.android

import com.codegram.android.runtime.JarvisBubbleFaceStyle
import com.codegram.android.runtime.JarvisConnectionState
import com.codegram.android.runtime.JarvisEmotionClassifier
import com.codegram.android.runtime.JarvisFaceMood
import com.codegram.android.runtime.JarvisFrameChangeDetector
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisThermalPolicy
import com.codegram.android.runtime.JarvisVisionState
import com.codegram.android.runtime.JarvisVisionVoiceTrigger
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JarvisFaceAndVisionTest {

    @Test
    fun thermalPolicyProtectsPhoneAgainstOverheatingAndScreenOffWaste() {
        // Cool active screen
        val normal = JarvisThermalPolicy.evaluate(33.5f, JarvisThermalPolicy.THERMAL_STATUS_NONE, true, unchangedStreak = 0)
        assertEquals(JarvisVisionState.WATCHING, normal.visionState)
        assertEquals(JarvisThermalPolicy.INTERVAL_NORMAL_MS, normal.nextIntervalMs)
        assertFalse(normal.shouldPauseCapture)

        // Static screen slows down cadence
        val idle = JarvisThermalPolicy.evaluate(34.0f, JarvisThermalPolicy.THERMAL_STATUS_NONE, true, unchangedStreak = 5)
        assertEquals(JarvisVisionState.WATCHING, idle.visionState)
        assertEquals(JarvisThermalPolicy.INTERVAL_IDLE_MS, idle.nextIntervalMs)

        // Warm throttle at >= 39C or THERMAL_STATUS_LIGHT
        val warm = JarvisThermalPolicy.evaluate(39.8f, JarvisThermalPolicy.THERMAL_STATUS_NONE, true, unchangedStreak = 0)
        assertEquals(JarvisVisionState.THROTTLED_WARM, warm.visionState)
        assertEquals(JarvisThermalPolicy.INTERVAL_WARM_MS, warm.nextIntervalMs)
        assertFalse(warm.shouldPauseCapture)

        // Hot auto-pause at >= 42C or THERMAL_STATUS_SEVERE+
        val hotTemp = JarvisThermalPolicy.evaluate(42.3f, JarvisThermalPolicy.THERMAL_STATUS_NONE, true, unchangedStreak = 0)
        assertEquals(JarvisVisionState.THERMAL_PAUSED, hotTemp.visionState)
        assertTrue(hotTemp.shouldPauseCapture)

        val modWarm = JarvisThermalPolicy.evaluate(36.0f, JarvisThermalPolicy.THERMAL_STATUS_MODERATE, true, unchangedStreak = 0)
        assertEquals(JarvisVisionState.THROTTLED_WARM, modWarm.visionState)
        assertFalse(modWarm.shouldPauseCapture)

        val hotStatus = JarvisThermalPolicy.evaluate(36.0f, JarvisThermalPolicy.THERMAL_STATUS_SEVERE, true, unchangedStreak = 0)
        assertEquals(JarvisVisionState.THERMAL_PAUSED, hotStatus.visionState)
        assertTrue(hotStatus.shouldPauseCapture)

        // Screen OFF immediately pauses
        val screenOff = JarvisThermalPolicy.evaluate(32.0f, JarvisThermalPolicy.THERMAL_STATUS_NONE, false, unchangedStreak = 0)
        assertEquals(JarvisVisionState.SCREEN_OFF_PAUSED, screenOff.visionState)
        assertTrue(screenOff.shouldPauseCapture)
    }

    @Test
    fun frameChangeDetectorSkipsStaticScreensAndForcesFirstOrManualFrame() {
        val staticA = IntArray(64) { if (it < 32) 10 else 200 }
        val staticB = IntArray(64) { if (it < 32) 11 else 199 }
        val changed = IntArray(64) { if (it % 2 == 0) 20 else 220 }

        val hA = JarvisFrameChangeDetector.computeSignature(staticA)
        val hB = JarvisFrameChangeDetector.computeSignature(staticB)
        val hC = JarvisFrameChangeDetector.computeSignature(changed)

        assertTrue("First frame must always send", JarvisFrameChangeDetector.shouldSendFrame(null, hA))
        assertFalse("Identical screen must skip encode/upload", JarvisFrameChangeDetector.shouldSendFrame(hA, hB))
        assertTrue("Force flag bypasses duplicate skip", JarvisFrameChangeDetector.shouldSendFrame(hA, hB, forceSend = true))
        assertTrue("Changed screen must send", JarvisFrameChangeDetector.shouldSendFrame(hA, hC))
    }

    @Test
    fun emotionClassifierDetectsEnglishAndHinglishMoodsWithPriority() {
        assertEquals(JarvisFaceMood.HAPPY, JarvisEmotionClassifier.detectCue("Shaandar kaam ho gaya bhai!"))
        assertEquals(JarvisFaceMood.SAD, JarvisEmotionClassifier.detectCue("Sorry bro, ye nahi ho paya."))
        assertEquals(JarvisFaceMood.ANGRY, JarvisEmotionClassifier.detectCue("Error: build failed, blocked!"))
        assertEquals(JarvisFaceMood.SURPRISED, JarvisEmotionClassifier.detectCue("Arre wah, unbelievable result!"))
        assertEquals(JarvisFaceMood.CONFUSED, JarvisEmotionClassifier.detectCue("Hmm samajh nahi aaya kaunsa file."))
        assertNull(JarvisEmotionClassifier.detectCue("Okay."))

        // Thermal pause always overrides transient emotion
        assertEquals(
            JarvisFaceMood.THERMAL_PAUSED,
            JarvisEmotionClassifier.resolveMood(
                connectionState = JarvisConnectionState.SPEAKING,
                visionState = JarvisVisionState.THERMAL_PAUSED,
                isMuted = false,
                reactionMood = JarvisFaceMood.HAPPY,
                reactionExpiresAtMs = 9_999L,
                nowMs = 1_000L
            )
        )
        // Expired reaction returns smoothly to SPEAKING
        assertEquals(
            JarvisFaceMood.SPEAKING,
            JarvisEmotionClassifier.resolveMood(
                connectionState = JarvisConnectionState.SPEAKING,
                visionState = JarvisVisionState.WATCHING,
                isMuted = false,
                reactionMood = JarvisFaceMood.HAPPY,
                reactionExpiresAtMs = 2_000L,
                nowMs = 5_000L
            )
        )
        // Closed eyes + muted = SLEEP
        assertEquals(
            JarvisFaceMood.SLEEP,
            JarvisEmotionClassifier.resolveMood(
                connectionState = JarvisConnectionState.LISTENING,
                visionState = JarvisVisionState.OFF,
                isMuted = true,
                reactionMood = null,
                reactionExpiresAtMs = 0L,
                nowMs = 1_000L
            )
        )
    }

    @Test
    fun voiceTriggerClassifiesLookAndCloseCommandsWithoutFalsePositives() {
        assertEquals(JarvisVisionVoiceTrigger.Action.OPEN_ONCE, JarvisVisionVoiceTrigger.classify("bhai zara dekho screen par kya error hai"))
        assertEquals(JarvisVisionVoiceTrigger.Action.OPEN_ONCE, JarvisVisionVoiceTrigger.classify("look at my screen"))
        assertEquals(JarvisVisionVoiceTrigger.Action.OPEN_LIVE, JarvisVisionVoiceTrigger.classify("aankhein kholo aur dekhte raho"))
        assertEquals(JarvisVisionVoiceTrigger.Action.CLOSE, JarvisVisionVoiceTrigger.classify("ab dekhna band karo"))
        assertEquals(JarvisVisionVoiceTrigger.Action.CLOSE, JarvisVisionVoiceTrigger.classify("eyes close kar do"))
        assertNull(JarvisVisionVoiceTrigger.classify("aaj weather kaisa hai"))
    }

    @Test
    fun realtimeVideoMessageMatchesGeminiLiveSchemaAndFaceStyleDefaultsToCyberVisor() {
        val raw = JarvisLiveProtocol.buildRealtimeVideoMessage("AQIDBA==")
        val chunks = JSONObject(raw).getJSONObject("realtimeInput").getJSONArray("mediaChunks")
        assertEquals(1, chunks.length())
        val video = chunks.getJSONObject(0)
        assertEquals("image/jpeg", video.getString("mimeType"))
        assertEquals("AQIDBA==", video.getString("data"))

        assertEquals(JarvisBubbleFaceStyle.CYBER_VISOR, JarvisBubbleFaceStyle.fromId(null))
        assertEquals(JarvisBubbleFaceStyle.MINI_BOT, JarvisBubbleFaceStyle.fromId("mini_bot"))
        assertEquals(JarvisBubbleFaceStyle.CLASSIC_ORB, JarvisBubbleFaceStyle.fromId("classic_orb"))
        assertEquals(3, JarvisBubbleFaceStyle.entries.size)
    }

    @Test
    fun visionFilesObeySafetyRules() {
        val base = listOf(File("app/src/main/java"), File("src/main/java")).first { it.exists() }
        val appSrc = File(base, "com/codegram/android/CodeGramApp.kt").readText()
        assertFalse("CodeGramApp.kt must never call startActivity(", appSrc.contains("startActivity("))

        val visionSrc = File(base, "com/codegram/android/voice/JarvisVisionService.kt").readText()
        assertTrue("MediaProjection must registerCallback before createVirtualDisplay",
            visionSrc.indexOf("projection.registerCallback(") in 1 until visionSrc.indexOf("projection.createVirtualDisplay("))
        assertTrue("Must call startForeground with MEDIA_PROJECTION before getMediaProjection",
            visionSrc.indexOf("FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION") < visionSrc.indexOf("getMediaProjection"))

        val manifestFile = listOf(File("app/src/main/AndroidManifest.xml"), File("src/main/AndroidManifest.xml")).first { it.exists() }
        val manifest = manifestFile.readText()
        val actStart = manifest.indexOf(".voice.JarvisVisionPermissionActivity")
        assertTrue("JarvisVisionPermissionActivity must be declared in manifest", actStart >= 0)
        val actBlock = manifest.substring(actStart, (actStart + 350).coerceAtMost(manifest.length))
        assertFalse("JarvisVisionPermissionActivity must NOT use noHistory=true or ActivityResult never fires", actBlock.contains("noHistory=\"true\""))
    }

    @Test
    fun namePronunciationAndTranscriptOverlapDedupeWorkCleanly() {
        assertEquals(
            "Mohammad Shahid",
            com.codegram.android.runtime.JarvisBrainEngine.formatNameForSpeech("Md. Shahid")
        )
        assertEquals(
            "Mohammad Ali",
            com.codegram.android.runtime.JarvisBrainEngine.formatNameForSpeech("Mohd. Ali")
        )
        assertEquals(
            "Anaya",
            com.codegram.android.runtime.JarvisBrainEngine.formatNameForSpeech("Anaya")
        )
        assertEquals(
            "Main check kar rahi hoon",
            com.codegram.android.runtime.JarvisBrainEngine.mergeTranscriptOverlap(
                "Main check kar",
                "kar rahi hoon"
            )
        )
        assertEquals(
            "Haan ho gaya",
            com.codegram.android.runtime.JarvisBrainEngine.mergeTranscriptOverlap(
                "Haan ho gaya",
                "Haan ho gaya."
            )
        )
        assertEquals(
            "Abhi screen dekh rahi hoon bhai",
            com.codegram.android.runtime.JarvisBrainEngine.mergeTranscriptOverlap(
                "Abhi screen dekh",
                "Abhi screen dekh rahi hoon bhai"
            )
        )
    }
}
