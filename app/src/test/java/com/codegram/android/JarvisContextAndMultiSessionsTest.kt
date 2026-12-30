package com.codegram.android

import com.codegram.android.runtime.JarvisBrainConfig
import com.codegram.android.runtime.JarvisBrainEngine
import com.codegram.android.runtime.JarvisContextWindowPreset
import com.codegram.android.runtime.JarvisLiveModel
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisMemoryCategory
import com.codegram.android.runtime.JarvisMemoryItem
import com.codegram.android.runtime.JarvisMultiSessionEngine
import com.codegram.android.runtime.JarvisToolChipEvent
import com.codegram.android.runtime.JarvisToolChipStatus
import com.codegram.android.runtime.JarvisTranscriptEntry
import com.codegram.android.runtime.VoiceLanguageMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisContextAndMultiSessionsTest {

    @Test
    fun contextPresetsWireIntoSetupPayloadAndOmitOnDuplexModel() {
        val fastSetup = JSONObject(
            JarvisLiveProtocol.buildSetupPayload(
                model = JarvisLiveModel.GEMINI_LIVE_1,
                voice = com.codegram.android.runtime.JarvisVoicePreset.CHARON,
                languageMode = VoiceLanguageMode.AUTO,
                compressionTriggerTokens = JarvisContextWindowPreset.FAST.triggerTokens,
                compressionTargetTokens = JarvisContextWindowPreset.FAST.targetTokens,
                turnSilenceDurationMs = JarvisBrainConfig().turnPauseMs
            )
        ).getJSONObject("setup")

        val comp = fastSetup.getJSONObject("contextWindowCompression")
        assertEquals("16000", comp.getString("triggerTokens"))
        assertEquals("8000", comp.getJSONObject("slidingWindow").getString("targetTokens"))

        val aad = fastSetup.getJSONObject("realtimeInputConfig").getJSONObject("automaticActivityDetection")
        assertEquals(380, aad.getInt("silenceDurationMs"))
        assertEquals("START_SENSITIVITY_HIGH", aad.getString("startOfSpeechSensitivity"))
        assertEquals(140, aad.getInt("prefixPaddingMs"))

        val duplexSetup = JSONObject(
            JarvisLiveProtocol.buildSetupPayload(
                model = JarvisLiveModel.GEMINI_LIVE_DUPLEX_1,
                voice = com.codegram.android.runtime.JarvisVoicePreset.AOEDE,
                languageMode = VoiceLanguageMode.AUTO,
                compressionTriggerTokens = 48_000,
                compressionTargetTokens = 20_000
            )
        ).getJSONObject("setup")
        assertFalse(duplexSetup.has("contextWindowCompression"))
    }

    @Test
    fun topKMemorySelectionCapsContextAndIncludesPinnedAndRelevantItems() {
        val mems = listOf(
            JarvisMemoryItem("m1", "User likes Kotlin Compose", JarvisMemoryCategory.PREFERENCE, importance = 3, pinned = true, updatedAtMs = 10),
            JarvisMemoryItem("m2", "CodeGram uses GitHub Actions CI", JarvisMemoryCategory.PROJECT, importance = 4, pinned = false, updatedAtMs = 20),
            JarvisMemoryItem("m3", "Coffee without sugar", JarvisMemoryCategory.FACT, importance = 2, pinned = false, updatedAtMs = 30),
            JarvisMemoryItem("m4", "Morning walk routine", JarvisMemoryCategory.ROUTINE, importance = 2, pinned = false, updatedAtMs = 40),
            JarvisMemoryItem("m5", "Dark OLED theme preferred", JarvisMemoryCategory.PREFERENCE, importance = 5, pinned = false, updatedAtMs = 50),
            JarvisMemoryItem("m6", "Prefers concise Hinglish", JarvisMemoryCategory.PREFERENCE, importance = 5, pinned = false, updatedAtMs = 60)
        )
        val selected = JarvisMultiSessionEngine.selectTopKRelevantMemories(
            allMemories = mems,
            topicQuery = "GitHub Actions CI build",
            preset = JarvisContextWindowPreset.FAST
        )
        assertEquals(5, selected.size)
        assertTrue(selected.any { it.id == "m1" }) // pinned
        assertTrue(selected.any { it.id == "m2" }) // topic relevant

        val prompt = JarvisBrainEngine.buildFullSystemInstruction(
            brainConfig = JarvisBrainConfig(contextPreset = JarvisContextWindowPreset.FAST),
            languageMode = VoiceLanguageMode.AUTO,
            memories = mems,
            journal = emptyList(),
            rollingSummary = "Topics: GitHub Actions CI build"
        )
        assertTrue(prompt.contains("Current session rolling recap"))
        assertTrue(prompt.contains("top 5/6"))
    }

    @Test
    fun rollingSummaryExcludesSecretsAndIncludesCompletedTools() {
        val transcripts = listOf(
            JarvisTranscriptEntry("t1", true, "Mera api key AIzaSySecretKey123456789012345 hai", true),
            JarvisTranscriptEntry("t2", true, "Torch on kar do please", true),
            JarvisTranscriptEntry("t3", false, "Torch on kar diya hai.", true)
        )
        val tools = listOf(
            JarvisToolChipEvent("c1", "set_torch", "torch on", JarvisToolChipStatus.SUCCESS)
        )
        val summary = JarvisMultiSessionEngine.buildRollingSummary(transcripts, tools)
        assertFalse(summary.contains("AIzaSy"))
        assertTrue(summary.contains("Torch on kar do"))
        assertTrue(summary.contains("set_torch(torch on)"))
    }

    @Test
    fun multiSessionCrudRenameDeleteAndRoundTripPreserveIsolation() {
        val s1 = JarvisMultiSessionEngine.createEmptySession("Session One", nowMs = 100L).copy(
            transcripts = listOf(JarvisTranscriptEntry("a", true, "Hello Jarvis", true)),
            rollingSummary = "Topics: Hello Jarvis"
        )
        val s2 = JarvisMultiSessionEngine.createEmptySession("New Chat", nowMs = 200L).copy(
            title = JarvisMultiSessionEngine.deriveSmartTitle(
                listOf(JarvisTranscriptEntry("b", true, "Fix Gradle build error please", true))
            ),
            transcripts = listOf(JarvisTranscriptEntry("b", true, "Fix Gradle build error please", true))
        )
        var list = JarvisMultiSessionEngine.upsertSession(emptyList(), s1)
        list = JarvisMultiSessionEngine.upsertSession(list, s2)
        assertEquals(2, list.size)
        assertEquals("Fix Gradle build error please", list.first().title)

        list = JarvisMultiSessionEngine.renameSession(list, s1.id, "Renamed Voice Thread")
        val json = JarvisMultiSessionEngine.serializeSessions(list)
        val restored = JarvisMultiSessionEngine.deserializeSessions(json)
        assertEquals(2, restored.size)
        assertEquals("Renamed Voice Thread", restored.firstOrNull { it.id == s1.id }?.title)

        val afterDelete = JarvisMultiSessionEngine.deleteSession(restored, s1.id)
        assertEquals(1, afterDelete.size)
        assertEquals(s2.id, afterDelete.first().id)
    }
}
