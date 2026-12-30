package com.codegram.android

import com.codegram.android.runtime.CodeGramKnowledgeManifest
import com.codegram.android.runtime.JarvisBrainConfig
import com.codegram.android.runtime.JarvisBrainEngine
import com.codegram.android.runtime.JarvisGender
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisOwnerVoiceprint
import com.codegram.android.runtime.JarvisPersonaPreset
import com.codegram.android.runtime.JarvisToolContractRegistry
import com.codegram.android.runtime.JarvisToolPolicy
import com.codegram.android.runtime.JarvisUserGender
import com.codegram.android.runtime.JarvisVoiceCatalog
import com.codegram.android.runtime.JarvisVoiceGender
import com.codegram.android.runtime.JarvisVoiceprintFeatureExtractor
import com.codegram.android.runtime.VoiceLanguageMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

class JarvisContractsGenderCompanionTest {

    @Test
    fun toolContractsJsonIsValidCompactAndProtectsLockedTools() {
        val file = listOf(
            File("app/src/main/assets/${JarvisToolContractRegistry.ASSET_PATH}"),
            File("src/main/assets/${JarvisToolContractRegistry.ASSET_PATH}")
        ).firstOrNull { it.exists() }
        assertNotNull("tool_contracts.json asset must exist", file)

        val catalog = JarvisToolContractRegistry.parseJson(file!!.readText())
        val errors = catalog.validate()
        assertTrue("Contract validation errors: $errors", errors.isEmpty())
        assertEquals(500, catalog.maxTargetTools)
        assertEquals(36, catalog.directCount())
        assertTrue("All 36 live Gemini tools must have contracts", JarvisLiveProtocol.ALL_TOOL_NAMES.all { catalog.findContract(it) != null })
        assertTrue("Gateway automation tools must exist", catalog.findContract("gw.whatsapp_message") != null)
        assertTrue("Gateway battery tool must exist", catalog.findContract("gw.get_battery") != null)
        assertTrue("Must keep real-device PASS locked tools", catalog.lockedCount() >= 10)
    }

    @Test
    fun genderLockAutoSyncsMatchingVoiceAndInjectsHindiGrammarAndUserProfile() {
        assertEquals(JarvisVoiceGender.MALE, JarvisVoiceCatalog.genderOf(JarvisGender.MALE.defaultVoice))
        assertEquals(JarvisVoiceGender.FEMALE, JarvisVoiceCatalog.genderOf(JarvisGender.FEMALE.defaultVoice))

        val femalePrompt = JarvisBrainEngine.buildFullSystemInstruction(
            brainConfig = JarvisBrainConfig(
                displayName = "Anaya",
                userName = "Shahid",
                userGender = JarvisUserGender.MALE,
                jarvisGender = JarvisGender.FEMALE,
                persona = JarvisPersonaPreset.GIRLFRIEND
            ),
            languageMode = VoiceLanguageMode.AUTO,
            memories = emptyList(),
            journal = emptyList()
        )
        assertTrue(femalePrompt.contains("You are Anaya,"))
        assertTrue(femalePrompt.contains("SELF-GENDER LOCK (FEMALE)"))
        assertTrue(femalePrompt.contains("kar sakti hoon"))
        assertTrue(femalePrompt.contains("Shahid"))
        assertTrue(femalePrompt.contains("nakhre"))
        assertTrue(femalePrompt.contains("RADICAL HONESTY RULE"))
        assertTrue(femalePrompt.contains("CodeGram App Knowledge"))
    }

    @Test
    fun accountQueryResolverSupportsDoosraOtherBackupAndSlotIndex() {
        val accts = listOf(
            JarvisToolPolicy.AccountRef("a1", "Primary", "one@gmail.com", isActive = true),
            JarvisToolPolicy.AccountRef("a2", "Backup Work", "two@gmail.com", isActive = false),
            JarvisToolPolicy.AccountRef("a3", "Third", "three@gmail.com", isActive = false)
        )
        assertEquals("a2", JarvisToolPolicy.resolveAccountByQuery(accts, "doosra")?.accountId)
        assertEquals("a2", JarvisToolPolicy.resolveAccountByQuery(accts, "other")?.accountId)
        assertEquals("a2", JarvisToolPolicy.resolveAccountByQuery(accts, "backup")?.accountId)
        assertEquals("a2", JarvisToolPolicy.resolveAccountByQuery(accts, "")?.accountId)
        assertEquals("a3", JarvisToolPolicy.resolveAccountByQuery(accts, "#3")?.accountId)
        assertEquals("a3", JarvisToolPolicy.resolveAccountByQuery(accts, "account 3")?.accountId)
        assertEquals("a2", JarvisToolPolicy.resolveAccountByQuery(accts, "two@gmail.com")?.accountId)
    }

    @Test
    fun mfcc24DimVoiceprintStronglySeparatesDistinctVoicesAndSavesConsistency() {
        fun synth(freq: Double, amp: Double, n: Int = 3200): ByteArray {
            val out = ByteArray(n * 2)
            for (i in 0 until n) {
                val v = (amp * sin(2.0 * PI * freq * i / 16000.0) * 32767.0).toInt().coerceIn(-32768, 32767)
                out[i * 2] = (v and 0xFF).toByte()
                out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
            }
            return out
        }

        val loudA = synth(190.0, 0.35)
        val quietA = synth(190.0, 0.12)
        val voiceB = synth(295.0, 0.35)

        val vA1 = JarvisVoiceprintFeatureExtractor.extractNormalized(loudA, loudA.size)!!
        val vA2 = JarvisVoiceprintFeatureExtractor.extractNormalized(quietA, quietA.size)!!
        val vB = JarvisVoiceprintFeatureExtractor.extractNormalized(voiceB, voiceB.size)!!

        assertEquals(24, vA1.size)
        val sameSim = JarvisVoiceprintFeatureExtractor.cosineSimilarity(vA1.toList(), vA2.toList())
        val diffSim = JarvisVoiceprintFeatureExtractor.cosineSimilarity(vA1.toList(), vB.toList())
        assertTrue("Expected volume-invariant match > 0.99, got $sameSim", sameSim > 0.99f)
        assertTrue("Expected MFCC separation < 0.60, got $diffSim", diffSim < 0.60f)

        val avg = JarvisVoiceprintFeatureExtractor.averageVectors(listOf(vA1, vA2))!!
        val consistency = JarvisVoiceprintFeatureExtractor.computeConsistency(listOf(vA1, vA2), avg)
        assertTrue(consistency > 0.99f)
        val restored = JarvisOwnerVoiceprint.fromJson(
            JarvisOwnerVoiceprint(avg, sampleCount = 5, enrolledAtMs = 999L, consistencyScore = consistency).toJson()
        )
        assertNotNull(restored)
        assertEquals(5, restored!!.sampleCount)
        assertTrue(restored.consistencyScore > 0.99f)
    }

    @Test
    fun knowledgeManifestExplicitlyDocumentsRealLimitations() {
        val block = CodeGramKnowledgeManifest.buildCompactKnowledgeBlock()
        assertTrue(block.contains("NOT bank-grade biometric"))
        assertTrue(block.contains("no built-in voice enrollment API"))
        assertTrue(block.contains("Alarms/Calls/SMS/Calendar"))
        assertTrue(block.contains("zero Android TTS"))
    }
}
