package com.codegram.android

import com.codegram.android.runtime.JarvisBrainConfig
import com.codegram.android.runtime.JarvisBrainEngine
import com.codegram.android.runtime.JarvisLiveModel
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisMemoryCategory
import com.codegram.android.runtime.JarvisMemoryItem
import com.codegram.android.runtime.JarvisPersonaPreset
import com.codegram.android.runtime.JarvisResponseStyle
import com.codegram.android.runtime.JarvisServerEvent
import com.codegram.android.runtime.JarvisSessionJournalEntry
import com.codegram.android.runtime.JarvisThinkingLevel
import com.codegram.android.runtime.JarvisToolPolicy
import com.codegram.android.runtime.JarvisTranscriptEntry
import com.codegram.android.runtime.JarvisVoicePreset
import com.codegram.android.runtime.JarvisVoiceStyleGroup
import com.codegram.android.runtime.VoiceLanguageMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JarvisLiveTest {

    @Test
    fun onlyOfficialGeminiLiveVoiceModelsAreIncludedAndAllFourRequestedExist() {
        val ids = JarvisLiveModel.entries.map { it.modelId }
        assertTrue(ids.contains("gemini-live-1"))
        assertTrue(ids.contains("gemini-live-duplex-1"))
        assertTrue(ids.contains("gemini-4-live"))
        assertTrue(ids.contains("gemini-3.8-live"))
        assertTrue(ids.contains("gemini-3.1-flash-live-preview"))
        assertEquals(5, ids.size)

        // Ensure zero TTS-only, STT-only, or non-Gemini entries slipped in
        assertTrue(ids.none { it.contains("transcribe", ignoreCase = true) })
        assertTrue(ids.none { it.contains("-tts", ignoreCase = true) })
        assertTrue(ids.none { it.contains("whisper", ignoreCase = true) })
        assertTrue(ids.none { it.contains("eleven", ignoreCase = true) })
        assertTrue(ids.all { it.startsWith("gemini-") })

        // Unknown / blank falls back safely to stable GA gemini-live-1
        assertEquals(JarvisLiveModel.GEMINI_LIVE_1, JarvisLiveModel.fromId(null))
        assertEquals(JarvisLiveModel.GEMINI_LIVE_1, JarvisLiveModel.fromId("unknown-model"))
        assertEquals(JarvisLiveModel.GEMINI_4_LIVE, JarvisLiveModel.fromId("gemini-4-live"))
        assertTrue(JarvisLiveModel.GEMINI_4_LIVE.supportsThinkingLevel)
        assertFalse(JarvisLiveModel.GEMINI_LIVE_1.supportsThinkingLevel)
        assertFalse(JarvisLiveModel.GEMINI_LIVE_DUPLEX_1.supportsThinkingLevel)
    }

    @Test
    fun allThirtyOfficialPrebuiltVoicesAreAvailableWithUniqueNames() {
        val names = JarvisVoicePreset.entries.map { it.voiceName }
        assertEquals(30, names.size)
        assertEquals(30, names.distinct().size)
        assertTrue(names.contains("Charon"))
        assertTrue(names.contains("Orus"))
        assertTrue(names.contains("Puck"))
        assertTrue(names.contains("Zephyr"))
        assertTrue(names.contains("Kore"))
        assertTrue(names.contains("Aoede"))
        assertTrue(names.contains("Sulafat"))
        assertEquals(JarvisVoicePreset.CHARON, JarvisVoicePreset.fromName("does-not-exist"))
        assertEquals(JarvisVoicePreset.ORUS, JarvisVoicePreset.fromName("orus"))
    }

    @Test
    fun setupPayloadIncludesAudioModalityVoiceCompressionResumptionAndNonBlockingTools() {
        val raw = JarvisLiveProtocol.buildSetupPayload(
            model = JarvisLiveModel.GEMINI_LIVE_DUPLEX_1,
            voice = JarvisVoicePreset.CHARON,
            languageMode = VoiceLanguageMode.AUTO,
            thinkingLevel = JarvisThinkingLevel.MEDIUM,
            resumptionHandle = "resume_tok_123",
            customPersonaNote = "Keep answers crisp."
        )
        val setup = JSONObject(raw).getJSONObject("setup")
        assertEquals("models/gemini-live-duplex-1", setup.getString("model"))

        val gen = setup.getJSONObject("generationConfig")
        assertEquals("AUDIO", gen.getJSONArray("responseModalities").getString(0))
        assertEquals(
            "Charon",
            gen.getJSONObject("speechConfig")
                .getJSONObject("voiceConfig")
                .getJSONObject("prebuiltVoiceConfig")
                .getString("voiceName")
        )
        // Thinking config omitted when model does not advertise thinkingLevel support
        assertFalse(gen.has("thinkingConfig"))

        assertTrue(setup.has("inputAudioTranscription"))
        assertTrue(setup.has("outputAudioTranscription"))
        assertTrue(setup.getJSONObject("contextWindowCompression").has("slidingWindow"))
        assertEquals("resume_tok_123", setup.getJSONObject("sessionResumption").getString("handle"))

        val sysText = setup.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        assertTrue(sysText.contains("Hinglish"))
        assertTrue(sysText.contains("Keep answers crisp."))

        val declarations = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals(36, declarations.length())
        // Per verified LiveModelCapabilities: gemini-live-1 omits behavior=NON_BLOCKING by default
        for (i in 0 until declarations.length()) {
            assertFalse(declarations.getJSONObject(i).has("behavior"))
        }
    }

    @Test
    fun setupPayloadIncludesThinkingConfigOnlyForGemini4Live() {
        val raw = JarvisLiveProtocol.buildSetupPayload(
            model = JarvisLiveModel.GEMINI_4_LIVE,
            voice = JarvisVoicePreset.ORUS,
            languageMode = VoiceLanguageMode.ENGLISH,
            thinkingLevel = JarvisThinkingLevel.HIGH,
            resumptionHandle = null
        )
        val setup = JSONObject(raw).getJSONObject("setup")
        assertEquals("models/gemini-4-live", setup.getString("model"))
        assertEquals(
            "HIGH",
            setup.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel")
        )
        assertFalse(setup.getJSONObject("sessionResumption").has("handle"))

        val minimalRaw = JarvisLiveProtocol.buildSetupPayload(
            model = JarvisLiveModel.GEMINI_4_LIVE,
            voice = JarvisVoicePreset.CHARON,
            languageMode = VoiceLanguageMode.AUTO,
            thinkingLevel = JarvisThinkingLevel.HIGH,
            minimal = true
        )
        val minSetup = JSONObject(minimalRaw).getJSONObject("setup")
        assertEquals("models/gemini-4-live", minSetup.getString("model"))
        assertEquals("AUDIO", minSetup.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0))
        assertFalse(minSetup.getJSONObject("generationConfig").has("thinkingConfig"))
        assertFalse(minSetup.has("contextWindowCompression"))
        assertFalse(minSetup.has("sessionResumption"))
        assertFalse(minSetup.has("tools"))
        assertTrue(minSetup.has("inputAudioTranscription"))
        assertTrue(minSetup.has("outputAudioTranscription"))
    }

    @Test
    fun parseServerFrameHandlesAudioTranscriptsInterruptedGoAwayResumptionToolsAndErrors() {
        assertEquals(
            listOf(JarvisServerEvent.SetupComplete),
            JarvisLiveProtocol.parseServerFrame("""{"setupComplete":{}}""")
        )

        val audioFrame = """
            {
              "serverContent": {
                "inputTranscription": {"text": "bhai quota check karo"},
                "outputTranscription": {"text": "Check kar raha hoon"},
                "modelTurn": {
                  "parts": [
                    {"inlineData": {"mimeType": "audio/pcm;rate=24000", "data": "AQIDBA=="}},
                    {"text": "ignored text"}
                  ]
                },
                "interrupted": true,
                "turnComplete": true
              }
            }
        """.trimIndent()
        val parsed = JarvisLiveProtocol.parseServerFrame(audioFrame)
        assertTrue(parsed.contains(JarvisServerEvent.Interrupted))
        assertTrue(parsed.contains(JarvisServerEvent.InputTranscript("bhai quota check karo")))
        assertTrue(parsed.contains(JarvisServerEvent.OutputTranscript("Check kar raha hoon")))
        assertTrue(parsed.contains(JarvisServerEvent.AudioChunk("AQIDBA==")))
        assertTrue(parsed.contains(JarvisServerEvent.TurnComplete))

        val goAwayEvents = JarvisLiveProtocol.parseServerFrame(
            """{"goAway":{"timeLeft":"30s"},"sessionResumptionUpdate":{"newHandle":"h_99","resumable":true}}"""
        )
        assertTrue(goAwayEvents.contains(JarvisServerEvent.ResumptionUpdate("h_99", true)))
        assertTrue(goAwayEvents.contains(JarvisServerEvent.GoAway("30s")))

        val toolEvents = JarvisLiveProtocol.parseServerFrame(
            """{"toolCall":{"functionCalls":[{"id":"c1","name":"send_to_agy","args":{"prompt":"fix build","mode":"task"}}]}}"""
        )
        val tc = toolEvents.filterIsInstance<JarvisServerEvent.ToolCalls>().single().calls.single()
        assertEquals("c1", tc.id)
        assertEquals("send_to_agy", tc.name)
        assertEquals("fix build", tc.args["prompt"])
        assertEquals("task", tc.args["mode"])

        val err = JarvisLiveProtocol.parseServerFrame(
            """{"error":{"code":403,"message":"API key invalid"}}"""
        ).filterIsInstance<JarvisServerEvent.Error>().single()
        assertEquals("HTTP 403: API key invalid", err.message)
    }

    @Test
    fun realtimeAudioAndToolResponseMessagesMatchBidiSchema() {
        val audioJson = JSONObject(JarvisLiveProtocol.buildRealtimeAudioMessage("AAAA"))
        val ri = audioJson.getJSONObject("realtimeInput")
        assertFalse("Must use non-deprecated realtimeInput.audio", ri.has("mediaChunks"))
        val audioObj = ri.getJSONObject("audio")
        assertEquals("audio/pcm;rate=16000", audioObj.getString("mimeType"))
        assertEquals("AAAA", audioObj.getString("data"))

        val endJson = JSONObject(JarvisLiveProtocol.buildAudioStreamEndMessage())
        assertTrue(endJson.getJSONObject("realtimeInput").getBoolean("audioStreamEnd"))

        val toolResp = JSONObject(
            JarvisLiveProtocol.buildToolResponseMessage("c1", "open_screen", mapOf("ok" to true, "screen" to "TERMINAL"))
        )
        val fr = toolResp.getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("c1", fr.getString("id"))
        assertEquals("open_screen", fr.getString("name"))
        assertTrue(fr.getJSONObject("response").getBoolean("ok"))
        assertEquals("TERMINAL", fr.getJSONObject("response").getString("screen"))
    }

    @Test
    fun apiKeyRedactionAndToolPoliciesProtectSecretsAndActiveTurns() {
        val secret = "AIzaSySecretKey999"
        val leaked = "Failed wss://example.com/ws?key=$secret with $secret"
        val clean = JarvisLiveProtocol.redactApiKey(leaked, secret)
        assertFalse(clean.contains(secret))
        assertTrue(clean.contains("[REDACTED]"))

        assertFalse(JarvisToolPolicy.canSwitchAccountNow(isTurnRunning = true))
        assertTrue(JarvisToolPolicy.canSwitchAccountNow(isTurnRunning = false))

        assertEquals("MAIN_CHAT", JarvisToolPolicy.parseTargetScreen("chat"))
        assertEquals("JARVIS_LIVE", JarvisToolPolicy.parseTargetScreen("jarvis"))
        assertEquals("TERMINAL", JarvisToolPolicy.parseTargetScreen("shell"))
        assertEquals("SETTINGS_USAGE", JarvisToolPolicy.parseTargetScreen("quota"))
        assertEquals("AGENT_ACCOUNT_AUTH", JarvisToolPolicy.parseTargetScreen("accounts"))
        assertNull(JarvisToolPolicy.parseTargetScreen("nonexistent_screen"))

        assertEquals("task", JarvisToolPolicy.parseSessionMode("TASK"))
        assertEquals("chat", JarvisToolPolicy.parseSessionMode(null))

        val accounts = listOf(
            JarvisToolPolicy.AccountRef("acc_1", "alpha@gmail.com", "alpha@gmail.com", true),
            JarvisToolPolicy.AccountRef("acc_2", "work@company.com", "work@company.com", false)
        )
        assertEquals("acc_2", JarvisToolPolicy.resolveAccountByQuery(accounts, "work")?.accountId)
        assertEquals("acc_1", JarvisToolPolicy.resolveAccountByQuery(accounts, "acc_1")?.accountId)
        assertNull(JarvisToolPolicy.resolveAccountByQuery(accounts, "unknown"))
    }

    @Test
    fun appSourceContainsZeroDefaultAndroidTextToSpeechUsage() {
        val mainJavaDir = File("app/src/main/java").takeIf { it.isDirectory }
            ?: File("src/main/java")
        assertTrue("Expected main java dir at ${mainJavaDir.absolutePath}", mainJavaDir.isDirectory)
        val offenders = mainJavaDir.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { file ->
                val text = file.readText()
                text.contains("android.speech.tts") || Regex("""\bTextToSpeech\s*\(""").containsMatchIn(text)
            }
            .map { it.name }
            .toList()
        assertNotNull(offenders)
        assertTrue("Default Android TTS is forbidden in Jarvis/CodeGram: $offenders", offenders.isEmpty())
    }

    @Test
    fun longTermMemoryBlocksSecretsDeduplicatesAndPreservesPinnedOnCapacity() {
        val (afterSecret, rejected) = JarvisBrainEngine.addOrMergeMemory(
            existing = emptyList(),
            rawContent = "My key is AIzaSyABCDEF1234567890abcdef",
            category = JarvisMemoryCategory.FACT
        )
        assertNull(rejected)
        assertTrue(afterSecret.isEmpty())
        assertTrue(JarvisBrainEngine.containsSensitiveSecret("password=supersecret"))
        assertTrue(JarvisBrainEngine.containsSensitiveSecret("ghp_1234567890abcdefghij"))
        assertFalse(JarvisBrainEngine.containsSensitiveSecret("I prefer Kotlin and Jetpack Compose"))

        val (list1, added) = JarvisBrainEngine.addOrMergeMemory(
            existing = emptyList(),
            rawContent = "User prefers Hinglish concise replies",
            category = JarvisMemoryCategory.PREFERENCE,
            importance = 3,
            nowMs = 100L
        )
        assertNotNull(added)
        val (list2, merged) = JarvisBrainEngine.addOrMergeMemory(
            existing = list1,
            rawContent = "user prefers hinglish concise replies!",
            category = JarvisMemoryCategory.PREFERENCE,
            importance = 5,
            pinned = true,
            nowMs = 200L
        )
        assertEquals(1, list2.size)
        assertEquals(5, merged!!.importance)
        assertTrue(merged.pinned)
        assertEquals(1, merged.hitCount)

        // Serialization round-trip drops nothing safe
        val roundTripped = JarvisBrainEngine.deserializeMemories(JarvisBrainEngine.serializeMemories(list2))
        assertEquals(1, roundTripped.size)
        assertEquals(merged.content, roundTripped.first().content)

        // Capacity enforcement retains pinned item even when adding > 200 unpinned memories
        var pool = list2
        for (i in 1..205) {
            pool = JarvisBrainEngine.addOrMergeMemory(
                existing = pool,
                rawContent = "Project detail note number $i for testing capacity",
                category = JarvisMemoryCategory.PROJECT,
                importance = 2,
                nowMs = 1000L + i
            ).first
        }
        assertEquals(JarvisBrainEngine.MAX_MEMORIES, pool.size)
        assertTrue(pool.any { it.pinned && it.content.contains("Hinglish", ignoreCase = true) })
    }

    @Test
    fun brainSearchForgetSystemPromptFusionAndVoiceFiltersWorkCleanly() {
        var mems = JarvisBrainEngine.addOrMergeMemory(
            emptyList(), "Building CodeGram Android app in Kotlin", JarvisMemoryCategory.PROJECT, 5, true, nowMs = 10L
        ).first
        mems = JarvisBrainEngine.addOrMergeMemory(
            mems, "Prefers evening workout reminders", JarvisMemoryCategory.ROUTINE, 2, false, nowMs = 20L
        ).first

        val searchHit = JarvisBrainEngine.searchMemories(mems, "kotlin codegram")
        assertEquals(1, searchHit.size)
        assertTrue(searchHit.first().content.contains("CodeGram"))

        val (afterForget, removed) = JarvisBrainEngine.deleteMatchingQuery(mems, "workout")
        assertEquals(1, removed.size)
        assertEquals(1, afterForget.size)

        val journal = JarvisBrainEngine.appendJournalEntry(
            emptyList(),
            JarvisSessionJournalEntry(
                id = "jj_1",
                startedAtMs = 5000L,
                durationSeconds = 95,
                modelId = "gemini-live-1",
                voiceName = "Charon",
                turnCount = 4,
                snippet = JarvisBrainEngine.buildSessionSnippet(
                    listOf(
                        JarvisTranscriptEntry("1", true, "Build status check karo"),
                        JarvisTranscriptEntry("2", false, "CI green hai")
                    )
                )
            )
        )
        assertEquals(1, JarvisBrainEngine.deserializeJournal(JarvisBrainEngine.serializeJournal(journal)).size)

        val sysPrompt = JarvisBrainEngine.buildFullSystemInstruction(
            brainConfig = JarvisBrainConfig(
                persona = JarvisPersonaPreset.CO_FOUNDER,
                customDirective = "Always push back on bloat.",
                responseStyle = JarvisResponseStyle.CONCISE,
                autoLearn = true,
                injectMemories = true,
                injectCustomInstructions = true,
                injectAppContext = true,
                saveSessionJournal = true,
                enabledTools = setOf(JarvisLiveProtocol.TOOL_REMEMBER_MEMORY, JarvisLiveProtocol.TOOL_GET_APP_STATUS)
            ),
            languageMode = VoiceLanguageMode.AUTO,
            memories = afterForget,
            journal = journal,
            customInstructions = "Never skip unit tests.",
            liveAppContext = "Repo=firstcompile-ai/CodeGram, Branch=main"
        )
        assertTrue(sysPrompt.contains("co-founder"))
        assertTrue(sysPrompt.contains("Always push back on bloat."))
        assertTrue(sysPrompt.contains("remember_memory"))
        assertTrue(sysPrompt.contains("CodeGram on Android"))
        assertTrue(sysPrompt.contains("Hinglish"))
        assertTrue(sysPrompt.contains("Never skip unit tests."))
        assertTrue(sysPrompt.contains("Repo=firstcompile-ai/CodeGram"))
        assertTrue(sysPrompt.contains("CI green hai"))

        // Tool filtering omits disabled tools from setup payload
        val filteredSetup = JSONObject(
            JarvisLiveProtocol.buildSetupPayload(
                model = JarvisLiveModel.GEMINI_LIVE_1,
                voice = JarvisVoicePreset.CHARON,
                languageMode = VoiceLanguageMode.AUTO,
                enabledTools = setOf(JarvisLiveProtocol.TOOL_GET_APP_STATUS)
            )
        ).getJSONObject("setup")
        val fns = filteredSetup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals(1, fns.length())
        assertEquals(JarvisLiveProtocol.TOOL_GET_APP_STATUS, fns.getJSONObject(0).getString("name"))

        // Voice filter groups
        assertEquals(30, JarvisBrainEngine.filterVoices("", JarvisVoiceStyleGroup.ALL).size)
        assertTrue(JarvisBrainEngine.filterVoices("char", JarvisVoiceStyleGroup.ALL).any { it == JarvisVoicePreset.CHARON })
        assertTrue(JarvisBrainEngine.filterVoices("", JarvisVoiceStyleGroup.FIRM).contains(JarvisVoicePreset.ORUS))
    }
}
