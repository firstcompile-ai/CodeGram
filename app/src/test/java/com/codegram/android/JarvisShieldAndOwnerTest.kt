package com.codegram.android

import com.codegram.android.runtime.JarvisAudioPreRollBuffer
import com.codegram.android.runtime.JarvisBrainConfig
import com.codegram.android.runtime.JarvisBrainEngine
import com.codegram.android.runtime.JarvisLiveModel
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisNoiseShieldMode
import com.codegram.android.runtime.JarvisOwnerVoiceprint
import com.codegram.android.runtime.JarvisPersonaPreset
import com.codegram.android.runtime.JarvisReactionLevel
import com.codegram.android.runtime.JarvisSetupTier
import com.codegram.android.runtime.JarvisSilenceKeepalivePolicy
import com.codegram.android.runtime.JarvisToolRegistry
import com.codegram.android.runtime.JarvisVoiceActivityGate
import com.codegram.android.runtime.JarvisVoiceCatalog
import com.codegram.android.runtime.JarvisVoiceGender
import com.codegram.android.runtime.JarvisVoicePreset
import com.codegram.android.runtime.JarvisVoiceTab
import com.codegram.android.runtime.JarvisVoiceprintFeatureExtractor
import com.codegram.android.runtime.VoiceLanguageMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class JarvisShieldAndOwnerTest {

    private fun synthPcm16(freqHz: Double, amplitude: Double, samples: Int = 1600, sampleRateHz: Int = 16_000): ByteArray {
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val s = (sin(2.0 * PI * freqHz * i / sampleRateHz) * amplitude * 32767.0)
                .toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
            out[i * 2] = (s.toInt() and 0xFF).toByte()
            out[i * 2 + 1] = ((s.toInt() shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun voiceCatalogIsolates15Male14FemaleAnd1NeutralExactly() {
        val males = JarvisVoiceCatalog.filterVoices(JarvisVoiceTab.MALE)
        val females = JarvisVoiceCatalog.filterVoices(JarvisVoiceTab.FEMALE)
        val all = JarvisVoiceCatalog.filterVoices(JarvisVoiceTab.ALL)

        assertEquals(30, all.size)
        assertEquals(15, males.size)
        assertEquals(14, females.size)
        assertTrue(males.all { JarvisVoiceCatalog.genderOf(it) == JarvisVoiceGender.MALE })
        assertTrue(females.all { JarvisVoiceCatalog.genderOf(it) == JarvisVoiceGender.FEMALE })
        val neutral = all.filter { JarvisVoiceCatalog.genderOf(it) == JarvisVoiceGender.NEUTRAL }
        assertEquals(listOf("Zubenelgenubi"), neutral.map { it.voiceName })
        assertTrue(males.map { it.voiceName }.intersect(females.map { it.voiceName }.toSet()).isEmpty())
    }

    @Test
    fun voiceActivityGatePassesSoftSpeechConsonantsWithSnappyHangoverAndBlocksFanNoise() {
        val gate = JarvisVoiceActivityGate(
            mode = JarvisNoiseShieldMode.BALANCED,
            sensitivity = 0.72f,
            baselineNoiseFloor = 0.012f,
            echoCooldownMs = 220L,
            hangoverMs = 320L
        )
        val quietFan = synthPcm16(freqHz = 120.0, amplitude = 0.008)
        val dQuiet = gate.evaluate(quietFan, quietFan.size, rms = 0.008f, isJarvisSpeaking = false, nowMs = 1_000L)
        assertFalse(dQuiet.isSpeechFrame)
        assertFalse(dQuiet.allowTx)

        // Realistic soft speech at arm's length (rms ~ 0.028) passes immediately
        val softVoice = synthPcm16(freqHz = 400.0, amplitude = 0.04)
        val dSoft = gate.evaluate(softVoice, softVoice.size, rms = 0.028f, isJarvisSpeaking = false, nowMs = 2_000L)
        assertTrue(dSoft.isSpeechFrame)
        assertTrue(dSoft.allowTx)

        // High-ZCR consonant ("s/sh/ch") passes without clipping
        val sibilant = synthPcm16(freqHz = 5200.0, amplitude = 0.08)
        val dConsonant = gate.evaluate(sibilant, sibilant.size, rms = 0.04f, isJarvisSpeaking = false, nowMs = 2_050L)
        assertTrue(dConsonant.isSpeechFrame)

        // Snappy hangover stays open at +200ms, closes at +450ms (zero double delay!)
        val dHang = gate.evaluate(quietFan, quietFan.size, rms = 0.008f, isJarvisSpeaking = false, nowMs = 2_300L)
        assertFalse(dHang.isSpeechFrame)
        assertTrue(dHang.allowTx)

        val dClosed = gate.evaluate(quietFan, quietFan.size, rms = 0.008f, isJarvisSpeaking = false, nowMs = 2_500L)
        assertFalse(dClosed.allowTx)

        // Echo cooldown blocks self-trigger right after Jarvis stops speaking
        gate.evaluate(softVoice, softVoice.size, rms = 0.24f, isJarvisSpeaking = true, nowMs = 5_000L)
        val dEcho = gate.evaluate(softVoice, softVoice.size, rms = 0.24f, isJarvisSpeaking = false, nowMs = 5_100L)
        assertFalse(dEcho.isSpeechFrame)

        // Calibration uses 70th percentile and clamps spikes
        val calibrated = JarvisVoiceActivityGate.calibrateNoiseFloor(listOf(0.01f, 0.012f, 0.015f, 0.02f, 0.022f, 0.50f))
        assertTrue(calibrated in 0.018f..0.025f)
    }

    @Test
    fun preRollBufferAndSilenceKeepalivePreventClippedOnsetsAndVadStall() {
        val pre = JarvisAudioPreRollBuffer(capacity = 3)
        pre.push(byteArrayOf(1), 1)
        pre.push(byteArrayOf(2), 1)
        pre.push(byteArrayOf(3), 1)
        pre.push(byteArrayOf(4), 1)
        assertEquals(3, pre.size())
        assertEquals(listOf<Byte>(2, 3, 4), pre.drainAll().map { it[0] })
        assertEquals(0, pre.size())

        val policy = JarvisSilenceKeepalivePolicy(activeSilenceWindowMs = 1_800L, idleKeepaliveIntervalMs = 250L)
        policy.onSpeechSent(1_000L)
        // Within 1.8s after speech, emit every zero-silence frame so server VAD never stalls
        assertTrue(policy.shouldEmitZeroSilence(1_050L))
        assertTrue(policy.shouldEmitZeroSilence(1_100L))
        assertTrue(policy.shouldEmitZeroSilence(2_700L))
        // After 1.8s idle window, throttle to 1 keepalive frame every 250ms
        assertFalse(policy.shouldEmitZeroSilence(2_850L))
        assertFalse(policy.shouldEmitZeroSilence(2_900L))
        assertTrue(policy.shouldEmitZeroSilence(2_960L))
    }

    @Test
    fun offlineVoiceprintExtractorProducesNormalized10DimVectorAndRoundTripsJson() {
        val voiceA = synthPcm16(freqHz = 190.0, amplitude = 0.35, samples = 3200)
        val voiceAQuiet = synthPcm16(freqHz = 190.0, amplitude = 0.12, samples = 3200)
        val voiceB = synthPcm16(freqHz = 295.0, amplitude = 0.35, samples = 3200)

        val vecA1 = JarvisVoiceprintFeatureExtractor.extractNormalized(voiceA, voiceA.size)
        val vecA2 = JarvisVoiceprintFeatureExtractor.extractNormalized(voiceAQuiet, voiceAQuiet.size)
        val vecB = JarvisVoiceprintFeatureExtractor.extractNormalized(voiceB, voiceB.size)

        assertNotNull(vecA1)
        assertNotNull(vecA2)
        assertNotNull(vecB)
        assertEquals(JarvisVoiceprintFeatureExtractor.FEATURE_DIM, vecA1!!.size)

        val norm = sqrt(vecA1.sumOf { (it * it).toDouble() }).toFloat()
        assertEquals(1.0f, norm, 0.01f)
        // Volume-invariant: quiet vs loud same voice remains strongly matched
        assertTrue(JarvisVoiceprintFeatureExtractor.cosineSimilarity(vecA1.toList(), vecA2!!.toList()) > 0.99f)
        assertTrue(JarvisVoiceprintFeatureExtractor.cosineSimilarity(vecA1.toList(), vecB!!.toList()) < 0.98f)

        val avg = JarvisVoiceprintFeatureExtractor.averageVectors(listOf(vecA1, vecA2))
        assertNotNull(avg)
        val profile = JarvisOwnerVoiceprint(features = avg!!, sampleCount = 3, enrolledAtMs = 123456L)
        val restored = JarvisOwnerVoiceprint.fromJson(profile.toJson())
        assertNotNull(restored)
        assertEquals(3, restored!!.sampleCount)
        assertEquals(123456L, restored.enrolledAtMs)
        assertTrue(JarvisVoiceprintFeatureExtractor.matchesOwner(vecA1.toList(), restored, 0.78f))
        assertFalse(JarvisBrainConfig().ownerVoiceLockEnabled)
    }

    @Test
    fun strictHinglishLockPersonasReactionsAndZeroHardcodedConfirmWordsInPrompt() {
        assertEquals(9, JarvisPersonaPreset.entries.size)
        assertEquals(3, JarvisReactionLevel.entries.size)

        val prompt = JarvisBrainEngine.buildFullSystemInstruction(
            brainConfig = JarvisBrainConfig(
                persona = JarvisPersonaPreset.ARCHITECT,
                reactionLevel = JarvisReactionLevel.EXPRESSIVE,
                humanStyleEnabled = true
            ),
            languageMode = VoiceLanguageMode.ENGLISH, // Strict Hinglish lock overrides pure English
            memories = emptyList(),
            journal = emptyList()
        )
        assertTrue(prompt.contains("PERMANENT STRICT LANGUAGE LOCK"))
        assertTrue(prompt.contains("Roman-script Hinglish"))
        assertTrue(prompt.contains("NEVER reply in pure English"))
        assertTrue(prompt.contains("resolve_pending_confirmation"))
        assertTrue(prompt.contains("NATURAL VOICE-ONLY"))
        assertFalse(prompt.lowercase().contains("haan confirm"))
        assertFalse(prompt.lowercase().contains("haan samjha"))
        assertFalse(prompt.lowercase().contains("ek second"))
    }

    @Test
    fun allFourSetupTiersPinSelectedVoiceAndSendTurnSilenceOnlyInFull() {
        val tiers = listOf(
            JarvisSetupTier.FULL,
            JarvisSetupTier.TOOLS_COMPAT,
            JarvisSetupTier.TOOLS_CORE,
            JarvisSetupTier.MINIMAL
        )
        tiers.forEach { tier ->
            val raw = JarvisLiveProtocol.buildSetupPayload(
                model = JarvisLiveModel.GEMINI_LIVE_1,
                voice = JarvisVoicePreset.FENRIR,
                languageMode = VoiceLanguageMode.AUTO,
                setupTier = tier,
                turnSilenceDurationMs = 480
            )
            val setup = JSONObject(raw).getJSONObject("setup")
            val voiceName = setup.getJSONObject("generationConfig")
                .getJSONObject("speechConfig")
                .getJSONObject("voiceConfig")
                .getJSONObject("prebuiltVoiceConfig")
                .getString("voiceName")
            assertEquals("Voice must remain strictly pinned on tier $tier", "Fenrir", voiceName)
            assertEquals(
                "realtimeInputConfig only sent on FULL tier",
                tier == JarvisSetupTier.FULL,
                setup.has("realtimeInputConfig")
            )
            if (tier == JarvisSetupTier.FULL) {
                val rt = setup.getJSONObject("realtimeInputConfig")
                assertEquals("START_OF_ACTIVITY_INTERRUPTS", rt.getString("activityHandling"))
                val aad = rt.getJSONObject("automaticActivityDetection")
                assertFalse(aad.getBoolean("disabled"))
                assertEquals("START_SENSITIVITY_HIGH", aad.getString("startOfSpeechSensitivity"))
                assertEquals("END_SENSITIVITY_HIGH", aad.getString("endOfSpeechSensitivity"))
                assertEquals(140, aad.getInt("prefixPaddingMs"))
                assertEquals(480, aad.getInt("silenceDurationMs"))
                val comp = setup.getJSONObject("contextWindowCompression")
                assertEquals("28000", comp.getString("triggerTokens"))
                assertEquals("12000", comp.getJSONObject("slidingWindow").getString("targetTokens"))
            }
        }
        // Duplex model omits unsupported contextWindowCompression & sessionResumption
        val duplexSetup = JSONObject(
            JarvisLiveProtocol.buildSetupPayload(
                model = JarvisLiveModel.GEMINI_LIVE_DUPLEX_1,
                voice = JarvisVoicePreset.FENRIR,
                languageMode = VoiceLanguageMode.AUTO
            )
        ).getJSONObject("setup")
        assertFalse(duplexSetup.has("contextWindowCompression"))
        assertFalse(duplexSetup.has("sessionResumption"))

        // Tool response omits nulls and truncates huge strings safely
        val respJson = JSONObject(
            JarvisLiveProtocol.buildToolResponseMessage(
                id = "c42",
                name = "get_system_stats",
                responseFields = mapOf("ok" to true, "nullKey" to null, "big" to "a".repeat(3_000))
            )
        ).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0).getJSONObject("response")
        assertTrue(respJson.getBoolean("ok"))
        assertFalse(respJson.has("nullKey"))
        assertTrue(respJson.getString("big").length < 2_600)
        assertTrue(JarvisLiveProtocol.TOOL_RESOLVE_PENDING_CONFIRMATION in JarvisLiveProtocol.ALL_TOOL_NAMES)
        assertEquals(36, JarvisLiveProtocol.ALL_TOOL_NAMES.size)
        assertNotNull(JarvisToolRegistry.specFor(JarvisLiveProtocol.TOOL_RESOLVE_PENDING_CONFIRMATION))

        // Speaker echo guard stops Jarvis from cutting itself off mid-sentence on loudspeaker
        assertFalse(JarvisBrainConfig().startupBriefingEnabled)
        assertEquals(3, JarvisBrainConfig().bargeInChunks)
        assertTrue(
            com.codegram.android.runtime.JarvisBargeInController.isLikelySpeakerEcho(
                micRms = 0.25f,
                speakerOutputRms = 0.22f,
                isSpeakingNow = true,
                isPureFullDuplex = false
            )
        )
        assertFalse(
            com.codegram.android.runtime.JarvisBargeInController.isLikelySpeakerEcho(
                micRms = 0.55f,
                speakerOutputRms = 0.22f,
                isSpeakingNow = true,
                isPureFullDuplex = false
            )
        )
        // Headset / Bluetooth keeps instant full-duplex barge-in
        assertFalse(
            com.codegram.android.runtime.JarvisBargeInController.isLikelySpeakerEcho(
                micRms = 0.12f,
                speakerOutputRms = 0.22f,
                isSpeakingNow = true,
                isPureFullDuplex = true
            )
        )
        // Speaker setup sends NO_INTERRUPTION so server VAD never cuts Jarvis off from echo
        val speakerSetup = JSONObject(
            JarvisLiveProtocol.buildSetupPayload(
                model = JarvisLiveModel.GEMINI_LIVE_1,
                voice = JarvisVoicePreset.FENRIR,
                languageMode = VoiceLanguageMode.AUTO,
                turnSilenceDurationMs = 580,
                autoBargeIn = false
            )
        ).getJSONObject("setup")
        assertEquals("NO_INTERRUPTION", speakerSetup.getJSONObject("realtimeInputConfig").getString("activityHandling"))
    }
}
