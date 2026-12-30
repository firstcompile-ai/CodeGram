package com.codegram.android

import com.codegram.android.runtime.JarvisBuildRunLedger
import com.codegram.android.runtime.JarvisCiHealingTracker
import com.codegram.android.runtime.JarvisCiRetryDecision
import com.codegram.android.runtime.JarvisCrashLogAnalyzer
import com.codegram.android.runtime.JarvisDiffNarrator
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisMasterPromptIntake
import com.codegram.android.runtime.JarvisProjectPipeline
import com.codegram.android.runtime.JarvisSafetyGate
import com.codegram.android.runtime.JarvisToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisDirectorPhase3Test {

    @Test
    fun ciHealingTrackerEnforcesMaxThreeAttemptsAsksOutsidePlanAndForbidsDeletingTests() {
        assertEquals(3, JarvisCiHealingTracker.MAX_ATTEMPTS)
        assertEquals(
            JarvisCiRetryDecision.AUTO_FIX_AND_RERUN,
            JarvisCiHealingTracker.decideNextAction(isInsideApprovedPlan = true, attemptsUsed = 0)
        )
        assertEquals(
            JarvisCiRetryDecision.AUTO_FIX_AND_RERUN,
            JarvisCiHealingTracker.decideNextAction(isInsideApprovedPlan = true, attemptsUsed = 2)
        )
        assertEquals(
            JarvisCiRetryDecision.STOP_AND_REPORT_MAX_RETRIES,
            JarvisCiHealingTracker.decideNextAction(isInsideApprovedPlan = true, attemptsUsed = 3)
        )
        assertEquals(
            JarvisCiRetryDecision.ASK_USER_FIRST,
            JarvisCiHealingTracker.decideNextAction(isInsideApprovedPlan = false, attemptsUsed = 0)
        )

        val log = """
            > Task :app:compileDebugKotlin FAILED
            e: file:///repo/MainActivity.kt:42:10 Unresolved reference: fooBar with key AIzaSyABCDEF1234567890abcdef
            FAILURE: Build failed with an exception.
        """.trimIndent()
        val root = JarvisCiHealingTracker.extractRootCauseLine(log)
        assertTrue(root.contains("Unresolved reference: fooBar") || root.contains("FAILURE: Build failed"))
        assertFalse(root.contains("AIzaSyABCDEF1234567890abcdef"))

        val fixPrompt = JarvisCiHealingTracker.buildCiFixPrompt(root, attemptNumber = 2)
        assertTrue(fixPrompt.contains("ATTEMPT 2/3"))
        assertTrue(fixPrompt.contains("NEVER make CI pass by deleting, commenting out, or skipping any tests"))
    }

    @Test
    fun diffNarratorCountsLinesFlagsRisksAndRedactsSecrets() {
        val diff = """
            --- a/app/src/main/AndroidManifest.xml
            +++ b/app/src/main/AndroidManifest.xml
            +<uses-permission android:name="android.permission.CAMERA"/>
            +val key = "ghp_1234567890abcdefghij"
            -    @Test
        """.trimIndent()
        val narration = JarvisDiffNarrator.narrate(
            branch = "feat/demo",
            changedFiles = listOf("app/src/main/AndroidManifest.xml"),
            rawDiff = diff
        )
        assertEquals(1, narration.changedFileCount)
        assertEquals(2, narration.additions)
        assertEquals(1, narration.deletions)
        assertTrue(narration.riskyFlags.any { it.contains("permission", ignoreCase = true) })
        assertTrue(narration.riskyFlags.any { it.contains("secret", ignoreCase = true) })
        assertTrue(narration.riskyFlags.any { it.contains("@Test") })
        assertFalse(narration.spokenSummary.contains("ghp_1234567890abcdefghij"))
    }

    @Test
    fun crashLogAnalyzerProducesExactLineAndActionableFix() {
        val out = JarvisCrashLogAnalyzer.analyze(
            "e: file:///src/BackNavigation.kt:54:9 'when' expression must be exhaustive"
        )
        assertTrue(out.errorLine.contains("must be exhaustive"))
        assertTrue(out.suggestedFix.contains("branch", ignoreCase = true))

        val npe = JarvisCrashLogAnalyzer.analyze("java.lang.NullPointerException: Attempt to invoke virtual method")
        assertTrue(npe.errorLine.contains("NullPointerException"))
        assertTrue(npe.suggestedFix.contains("null", ignoreCase = true))
    }

    @Test
    fun masterPromptIntakeDetectsPipelineWordsAndSecretWarning() {
        val meta = JarvisMasterPromptIntake.inspect(
            "Build a modern React web landing page with dark sapphire cards and API key AIzaSyABCDEF1234567890abcdef"
        )
        assertEquals(JarvisProjectPipeline.WEB, meta.detectedPipeline)
        assertTrue(meta.wordCount > 10)
        assertTrue(meta.hasPotentialSecret)
        assertFalse(meta.redactedPreview.contains("AIzaSyABCDEF1234567890abcdef"))
    }

    @Test
    fun buildRunLedgerTracksStepsErrorsFixesCiAndBuildsFactualRecap() {
        val ledger = JarvisBuildRunLedger(
            runId = "run_1",
            title = "Habit Tracker App",
            startedAtMs = System.currentTimeMillis() - 12_000L,
            isActive = true
        )
            .withStep("Scaffolded Compose UI", isError = false)
            .withStep("Compile error in TimerView.kt", isError = true)
            .withStep("Fixed missing import in TimerView.kt", isError = false)
            .withCiStatus("Green: run #42", isFailure = false)
            .copy(apkSummary = "CodeGram-debug.apk (14 MB)")
            .finalizeRecap(isError = false, wasStopped = false, outcomeSummary = "Verified build completed.")

        assertFalse(ledger.isActive)
        assertTrue(ledger.isFinished)
        assertTrue(ledger.finalRecapText.contains("Completed"))
        assertTrue(ledger.finalRecapText.contains("Steps completed (2)"))
        assertTrue(ledger.finalRecapText.contains("Issues encountered (1)"))
        assertTrue(ledger.finalRecapText.contains("Fixes applied (1)"))
        assertTrue(ledger.finalRecapText.contains("Green: run #42"))
        assertTrue(ledger.finalRecapText.contains("CodeGram-debug.apk"))
    }

    @Test
    fun mergePrRequiresExplicitOnScreenTapOnlyAndRegistryHasAll26Tools() {
        assertEquals(
            "merge",
            JarvisSafetyGate.classifySensitiveAction(
                JarvisLiveProtocol.TOOL_MERGE_PR,
                mapOf("target" to "feat/demo")
            )
        )
        assertTrue(JarvisSafetyGate.requiresOnScreenTap("merge"))
        assertEquals(35, JarvisLiveProtocol.ALL_TOOL_NAMES.size)
        JarvisLiveProtocol.ALL_TOOL_NAMES.forEach { name ->
            val spec = JarvisToolRegistry.specFor(name)
            assertNotNull("Missing tool spec for $name", spec)
        }
    }

    @Test
    fun toolsCompatTierKeepsAllToolsWithoutNonBlockingAndOmitsSchedulingWhenNull() {
        val compatTier = com.codegram.android.runtime.JarvisSetupTier.FULL.nextFallback()
        assertEquals(com.codegram.android.runtime.JarvisSetupTier.TOOLS_COMPAT, compatTier)
        val coreTier = compatTier!!.nextFallback()
        assertEquals(com.codegram.android.runtime.JarvisSetupTier.TOOLS_CORE, coreTier)
        assertEquals(
            com.codegram.android.runtime.JarvisSetupTier.MINIMAL,
            coreTier!!.nextFallback()
        )
        assertEquals(null, com.codegram.android.runtime.JarvisSetupTier.MINIMAL.nextFallback())

        // Zero-arg tools MUST omit `parameters` so Gemini Live v1beta never rejects empty `properties: {}`
        val fullRaw = JarvisLiveProtocol.buildSetupPayload(
            model = com.codegram.android.runtime.JarvisLiveModel.GEMINI_LIVE_1,
            voice = com.codegram.android.runtime.JarvisVoicePreset.CHARON,
            languageMode = com.codegram.android.runtime.VoiceLanguageMode.AUTO,
            setupTier = com.codegram.android.runtime.JarvisSetupTier.FULL
        )
        val fullDecls = org.json.JSONObject(fullRaw).getJSONObject("setup")
            .getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals(35, fullDecls.length())
        for (i in 0 until fullDecls.length()) {
            val d = fullDecls.getJSONObject(i)
            if (d.has("parameters")) {
                assertTrue(
                    "Tool ${d.getString("name")} must not send empty parameters.properties",
                    d.getJSONObject("parameters").getJSONObject("properties").length() > 0
                )
            }
        }

        val raw = JarvisLiveProtocol.buildSetupPayload(
            model = com.codegram.android.runtime.JarvisLiveModel.GEMINI_LIVE_1,
            voice = com.codegram.android.runtime.JarvisVoicePreset.CHARON,
            languageMode = com.codegram.android.runtime.VoiceLanguageMode.AUTO,
            setupTier = com.codegram.android.runtime.JarvisSetupTier.TOOLS_COMPAT
        )
        val setup = org.json.JSONObject(raw).getJSONObject("setup")
        assertFalse(setup.has("contextWindowCompression"))
        assertFalse(setup.has("sessionResumption"))
        val decls = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals(35, decls.length())
        assertFalse(decls.getJSONObject(0).has("behavior"))

        val coreRaw = JarvisLiveProtocol.buildSetupPayload(
            model = com.codegram.android.runtime.JarvisLiveModel.GEMINI_LIVE_1,
            voice = com.codegram.android.runtime.JarvisVoicePreset.CHARON,
            languageMode = com.codegram.android.runtime.VoiceLanguageMode.AUTO,
            setupTier = com.codegram.android.runtime.JarvisSetupTier.TOOLS_CORE
        )
        val coreDecls = org.json.JSONObject(coreRaw).getJSONObject("setup")
            .getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        assertEquals(JarvisLiveProtocol.CORE_TOOL_NAMES.size, coreDecls.length())

        val compatResp = org.json.JSONObject(
            JarvisLiveProtocol.buildToolResponseMessage("c1", "open_screen", mapOf("ok" to true), scheduling = null)
        )
        val fr = compatResp.getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertFalse(fr.has("scheduling"))
        assertFalse(fr.getJSONObject("response").has("scheduling"))

        val scheduledResp = org.json.JSONObject(
            JarvisLiveProtocol.buildToolResponseMessage("c2", "open_screen", mapOf("ok" to true), scheduling = "WHEN_IDLE")
        )
        val fr2 = scheduledResp.getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertFalse(fr2.has("scheduling"))
        assertEquals("WHEN_IDLE", fr2.getJSONObject("response").getString("scheduling"))
    }

    @Test
    fun masterPromptIntentDetectsAutoSheetTriggersAndSafetyGateAvoidsFalsePositives() {
        assertTrue(JarvisMasterPromptIntake.isMasterPromptRequest("bhai mujhe apna khud ka prompt dena hai"))
        assertTrue(JarvisMasterPromptIntake.isMasterPromptRequest("I have a detailed master prompt to paste"))
        assertTrue(JarvisMasterPromptIntake.isMasterPromptRequest("mera bada prompt bhejna hai"))
        // Devanagari Hindi STT emitted by Gemini Live inputAudioTranscription
        assertTrue(JarvisMasterPromptIntake.isMasterPromptRequest("मुझे अपना प्रॉम्प्ट देना है"))
        assertTrue(JarvisMasterPromptIntake.isMasterPromptRequest("मास्टर प्रॉम्प्ट खोल दो"))
        assertTrue(JarvisMasterPromptIntake.isMasterPromptRequest("अपना खुद का प्रॉम्प्ट पेस्ट करना है"))
        assertFalse(JarvisMasterPromptIntake.isMasterPromptRequest("what is a prompt"))
        assertFalse(JarvisMasterPromptIntake.isMasterPromptRequest("show my last prompt"))
        assertFalse(JarvisMasterPromptIntake.isMasterPromptRequest("प्रॉम्प्ट क्या होता है"))

        // Harmless coding requests MUST NOT get trapped inside confirmation gates
        assertEquals(
            null,
            JarvisSafetyGate.classifySensitiveAction(
                JarvisLiveProtocol.TOOL_SEND_TO_AGY,
                mapOf("prompt" to "explain how to deploy this app cleanly")
            )
        )
        assertEquals(
            null,
            JarvisSafetyGate.classifySensitiveAction(
                JarvisLiveProtocol.TOOL_SEND_TO_AGY,
                mapOf("prompt" to "explain git push workflow to me")
            )
        )
        assertEquals(
            null,
            JarvisSafetyGate.classifySensitiveAction(
                JarvisLiveProtocol.TOOL_SEND_TO_AGY,
                mapOf("prompt" to "fix the arrow -> icon alignment in Compose")
            )
        )
        assertEquals(
            "write_command",
            JarvisSafetyGate.classifySensitiveAction(
                JarvisLiveProtocol.TOOL_SEND_TO_AGY,
                mapOf("prompt" to "git push origin feat/demo")
            )
        )
    }
}
