package com.codegram.android

import com.codegram.android.runtime.JarvisAudioEngine
import com.codegram.android.runtime.JarvisLiveModel
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisVoicePreset
import com.codegram.android.runtime.VoiceLanguageMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisAudioReliabilityTest {

    @Test
    fun speakerGuardMutesMicTxStrictlyOnlyOnLoudspeakerWhileSpeaking() {
        assertTrue(JarvisAudioEngine.shouldSendSpeakerGuardSilence(isSpeakingNow = true, isPureFullDuplex = false))
        assertFalse(JarvisAudioEngine.shouldSendSpeakerGuardSilence(isSpeakingNow = false, isPureFullDuplex = false))
        assertFalse(JarvisAudioEngine.shouldSendSpeakerGuardSilence(isSpeakingNow = true, isPureFullDuplex = true))
        assertFalse(JarvisAudioEngine.shouldSendSpeakerGuardSilence(isSpeakingNow = false, isPureFullDuplex = true))
    }

    @Test
    fun serverVadSensitivityAdaptsBetweenHeadsetAndLoudspeaker() {
        val speakerSetup = JSONObject(
            JarvisLiveProtocol.buildSetupPayload(
                model = JarvisLiveModel.GEMINI_LIVE_1,
                voice = JarvisVoicePreset.CHARON,
                languageMode = VoiceLanguageMode.AUTO,
                turnSilenceDurationMs = 380,
                autoBargeIn = false
            )
        ).getJSONObject("setup").getJSONObject("realtimeInputConfig")
        assertEquals("NO_INTERRUPTION", speakerSetup.getString("activityHandling"))
        val spkAad = speakerSetup.getJSONObject("automaticActivityDetection")
        assertEquals("START_SENSITIVITY_LOW", spkAad.getString("startOfSpeechSensitivity"))
        assertEquals(180, spkAad.getInt("prefixPaddingMs"))

        val headsetSetup = JSONObject(
            JarvisLiveProtocol.buildSetupPayload(
                model = JarvisLiveModel.GEMINI_LIVE_1,
                voice = JarvisVoicePreset.AOEDE,
                languageMode = VoiceLanguageMode.AUTO,
                turnSilenceDurationMs = 380,
                autoBargeIn = true
            )
        ).getJSONObject("setup").getJSONObject("realtimeInputConfig")
        assertEquals("START_OF_ACTIVITY_INTERRUPTS", headsetSetup.getString("activityHandling"))
        val hsAad = headsetSetup.getJSONObject("automaticActivityDetection")
        assertEquals("START_SENSITIVITY_HIGH", hsAad.getString("startOfSpeechSensitivity"))
        assertEquals(140, hsAad.getInt("prefixPaddingMs"))
    }
}
