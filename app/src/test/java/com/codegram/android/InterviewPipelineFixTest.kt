package com.codegram.android

import com.codegram.android.agents.CodingAgentSystemPromptEngine
import com.codegram.android.data.AgentId
import com.codegram.android.data.InterviewBlockSanitizer
import com.codegram.android.data.InterviewParser
import com.codegram.android.data.InterviewTriggerDetector
import com.codegram.android.data.SessionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class InterviewPipelineFixTest {

    @Test
    fun parsesUnderscoreAndHyphenAndJsonInterviewBlocksTolerantly() {
        val underscoreRaw = """
            Quick questions before we build:
            ```codegram_interview
            {
              "project_type": "android_app",
              "title": "Habit Tracker",
              "language": "en",
              "questions": [
                {
                  "id": "q1",
                  "question": "Which theme?",
                  "options": [{"label": "OLED Dark"}, {"label": "Light Mode"},],
                },
                {
                  "id": "q2",
                  "text": "Storage mode?",
                  "options": ["Offline SQLite", "Cloud Sync",],
                  "type": "multi",
                },
              ],
            }
            ```
        """.trimIndent()

        val (spec1, cleaned1) = InterviewBlockSanitizer.extractInterviewSpecFallback(underscoreRaw)
        assertNotNull(spec1)
        assertEquals(2, spec1!!.questions.size)
        assertEquals(listOf("OLED Dark", "Light Mode"), spec1.questions[0].options)
        assertTrue(spec1.questions[1].multiSelect)
        assertFalse(cleaned1.contains("codegram_interview"))
        assertFalse(InterviewBlockSanitizer.containsUnparsedInterviewBlock(underscoreRaw))

        // Normal ```json blocks (even with questions/options keys) are left untouched
        val plainJsonRaw = """
            ```json
            {
              "questions": [
                { "text": "Preferred stack?", "options": ["Kotlin + Compose", "React"] }
              ]
            }
            ```
        """.trimIndent()
        val (spec2, cleaned2) = InterviewBlockSanitizer.extractInterviewSpecFallback(plainJsonRaw)
        assertNull(spec2)
        assertEquals(plainJsonRaw, cleaned2)
        assertFalse(InterviewBlockSanitizer.containsAnyInterviewSchema(plainJsonRaw))
        assertFalse(InterviewBlockSanitizer.containsUnparsedInterviewBlock(plainJsonRaw))
        assertEquals(plainJsonRaw, InterviewBlockSanitizer.sanitizeForDisplay(plainJsonRaw))

        // Case-insensitive hyphenated fence, mid-stream before closing fence
        val uppercaseStreaming = """
            Preparing questions...
            ```CODEGRAM-INTERVIEW
            {"project_type":"pdf","title":"Guide","questions":[{"id":"q1","text":"Topics?
        """.trimIndent()
        assertTrue(InterviewBlockSanitizer.containsInProgressInterviewBlock(uppercaseStreaming))
        assertEquals("Preparing questions...", InterviewBlockSanitizer.sanitizeForDisplay(uppercaseStreaming))
        val (upperSpec, cleanedUpper) = InterviewBlockSanitizer.extractInterviewSpecFallback(uppercaseStreaming)
        assertNull(upperSpec)
        assertFalse(cleanedUpper.contains("project_type"))

        // Small/low-effort model quirks inside codegram-interview fence (curly quotes, trailing commas, missing optional fields)
        val quirkyRaw = "```codegram-interview\n" +
            "// auto generated\n" +
            "{\u201Cquestions\u201D:[{\u201Cprompt\u201D:\u201CPlatform?\u201D,\u201Cchoices\u201D:[\u201CAndroid\u201D,\u201CWeb\u201D,],},],}\n" +
            "```"
        val (quirkySpec, cleanedQuirky) = InterviewBlockSanitizer.extractInterviewSpecFallback(quirkyRaw)
        assertNotNull(quirkySpec)
        assertEquals(1, quirkySpec!!.questions.size)
        assertEquals("Platform?", quirkySpec.questions[0].text)
        assertEquals(listOf("Android", "Web"), quirkySpec.questions[0].options)
        assertEquals("", cleanedQuirky)
        val sysPrompt = CodingAgentSystemPromptEngine.buildSystemPrompt(AgentId.AGY, "/root/workspace")
        assertTrue(sysPrompt.contains("```codegram-interview"))
        assertTrue(sysPrompt.contains("\"multi_select\":false"))
    }

    @Test
    fun unparseableOrZeroQuestionInterviewBlockIsNeverSilentlySwallowed() {
        val broken = """
            Let's lock in specs:
            ```codegram_interview
            { "questions": [ ] }
            ```
        """.trimIndent()
        val (spec, _) = InterviewBlockSanitizer.extractInterviewSpecFallback(broken)
        assertNull(spec)
        assertTrue(InterviewBlockSanitizer.containsUnparsedInterviewBlock(broken))

        val fallback = InterviewParser.buildFallbackSpec("build an app", SessionMode.TASK)
        assertTrue(fallback.questions.isNotEmpty())
    }

    @Test
    fun concreteDetailedSpecSkipsInterviewAndPromptEngineEnforcesImmediateCoding() {
        val concretePrompt = """
            Build an Android app named PulseNotes using Kotlin, Jetpack Compose, Material 3, and Room SQLite.
            Features: offline notes CRUD, live search and filter, dark mode, and backup export.
            Workflow: create a new GitHub repository, push to main, and run GitHub Actions assembleDebug APK build immediately.
        """.trimIndent()
        assertTrue(InterviewTriggerDetector.hasConcreteBuildSpec(concretePrompt))
        assertFalse(InterviewTriggerDetector.shouldTriggerPopupInterview(concretePrompt))

        // Underspecified prompts still trigger the adaptive interview popup
        assertTrue(InterviewTriggerDetector.shouldTriggerPopupInterview("build me an app"))
        assertTrue(InterviewTriggerDetector.shouldTriggerPopupInterview("ek notes app ka master prompt banana hai"))

        // System prompt explicitly instructs immediate coding for concrete specs
        val sysPrompt = CodingAgentSystemPromptEngine.buildSystemPrompt(AgentId.AGY, "/root/workspace")
        assertTrue(sysPrompt.contains("Concrete Spec Immediate Execution"))
        assertTrue(sysPrompt.contains("start creating the repository/project files and writing real code immediately"))

        // CodeGramApp guards newly opened interview from same-turn deliverable auto-cancel
        val appSrc = listOf(
            File("src/main/java/com/codegram/android/CodeGramApp.kt"),
            File("app/src/main/java/com/codegram/android/CodeGramApp.kt")
        ).first { it.exists() }.readText()
        assertTrue(appSrc.contains("openedInterviewThisTurn"))
        assertTrue(appSrc.contains("!openedInterviewThisTurn &&"))
        assertTrue(appSrc.contains("hasDeliverableCreated = true"))
    }

    @Test
    fun wizardStepBackPreservesSelectionsAndCustomInputWithoutDuplicates() {
        val spec = com.codegram.android.data.InterviewSpec(
            projectType = "android_app",
            title = "App Setup",
            questions = listOf(
                com.codegram.android.data.InterviewQuestion("q1", "Theme?", listOf("OLED Dark", "Light")),
                com.codegram.android.data.InterviewQuestion("q2", "Auth?", listOf("None", "GitHub OAuth")),
                com.codegram.android.data.InterviewQuestion("q3", "Extra?", listOf("Charts", "Export"))
            )
        )
        var wizard = com.codegram.android.data.InterviewWizardState(spec = spec, originalPrompt = "build app")
        // Step 1 -> Step 2
        wizard = wizard.submitCurrentAnswer(listOf("OLED Dark"), "Pure black")
        assertEquals(1, wizard.currentIndex)
        // Step 2: pick accidentally and type draft, then tap Back to Step 1
        wizard = wizard.stepBack(listOf("GitHub OAuth"), "Need device flow")
        assertEquals(0, wizard.currentIndex)
        assertEquals(listOf("OLED Dark"), wizard.answerFor("q1")?.selectedOptions)
        assertEquals("Pure black", wizard.answerFor("q1")?.customText)
        assertEquals(listOf("GitHub OAuth"), wizard.answerFor("q2")?.selectedOptions)
        assertEquals("Need device flow", wizard.answerFor("q2")?.customText)
        // Revise Step 1 and advance back to Step 2 — draft stays intact & no duplicate answer rows
        wizard = wizard.submitCurrentAnswer(listOf("Light"), "Crisp white")
        assertEquals(1, wizard.currentIndex)
        assertEquals(2, wizard.answers.size)
        assertEquals(listOf("Light"), wizard.answerFor("q1")?.selectedOptions)
        assertEquals("Crisp white", wizard.answerFor("q1")?.customText)
        assertEquals(listOf("GitHub OAuth"), wizard.answerFor("q2")?.selectedOptions)
        assertEquals("Need device flow", wizard.answerFor("q2")?.customText)
        // Step 1 Back is a safe no-op
        val atStart = wizard.stepBack(listOf("Light"), "").let { it.stepBack(listOf("Light"), "") }
        assertEquals(0, atStart.currentIndex)
    }

    @Test
    fun skipUnparsedInterviewDismissesErrorCardCleanlyBeforePostingSkippedState() {
        val appSrc = listOf(
            File("src/main/java/com/codegram/android/CodeGramApp.kt"),
            File("app/src/main/java/com/codegram/android/CodeGramApp.kt")
        ).first { it.exists() }.readText()
        assertTrue(appSrc.contains("private fun clearUnparsedInterviewErrorCards()"))
        val skipIdx = appSrc.indexOf("fun skipUnparsedInterviewAndBuildNow(")
        assertTrue(skipIdx >= 0)
        val nextFunIdx = appSrc.indexOf("\n    fun ", skipIdx + 4).takeIf { it > skipIdx } ?: appSrc.length
        val skipBody = appSrc.substring(skipIdx, nextFunIdx)
        val clearCall = skipBody.indexOf("clearUnparsedInterviewErrorCards()")
        val finalizeCall = skipBody.indexOf("finalizeInterviewAndStartBuildLocked(skippedState)")
        assertTrue(clearCall in 0 until finalizeCall)
    }

    @Test
    fun parsesHydrogenLowMalformedAndVariantExpenseTrackerPayloadsWithoutSwallowingJson() {
        // 1. Unescaped inner quotes, inline // comments, Python True/False/None, URL preserved
        val unescapedAndComments = """
            Mujhe kuch sawal poochne hain:
            ```codegram-interview
            {
              "project_type": "website", // expense tracker
              "title": "Personal Expense Tracker",
              "language": "hinglish",
              "questions": [
                {
                  "id": "q1",
                  "text": "Kya aapko "Dark Mode" ya "Light Mode" theme pasand hai?",
                  "options": ["OLED "Dark" Mode", "Clean Light", "Auto (https://example.com)"],
                  "multi_select": False,
                  "allow_custom": True,
                },
                {
                  "id": "q2",
                  "label": "Data kahan save karna hai?",
                  "suggested_options": "LocalStorage, IndexedDB, JSON Export",
                  "multiSelect": "true",
                },
              ],
            }
            ```
        """.trimIndent()
        val (s1, c1) = InterviewBlockSanitizer.extractInterviewSpecFallback(unescapedAndComments)
        assertNotNull(s1)
        assertEquals(2, s1!!.questions.size)
        assertTrue(s1.questions[0].text.contains("\"Dark Mode\""))
        assertEquals(listOf("OLED \"Dark\" Mode", "Clean Light", "Auto (https://example.com)"), s1.questions[0].options)
        assertFalse(s1.questions[0].multiSelect)
        assertTrue(s1.questions[1].multiSelect)
        assertEquals(listOf("LocalStorage", "IndexedDB", "JSON Export"), s1.questions[1].options)
        assertEquals("Mujhe kuch sawal poochne hain:", c1)

        // 2. Single-quoted JSON with payload/items wrapper and missing closing fence
        val singleQuotedNoClosingFence = """
            Quick setup:
            ```codegram_interview
            {'payload': {'title': 'Expense Tracker', 'items': [{'prompt': 'Currency?', 'choices': ['INR', 'USD'], 'type': 'checkbox'}]}}
        """.trimIndent()
        val (s2, c2) = InterviewBlockSanitizer.extractInterviewSpecFallback(singleQuotedNoClosingFence)
        assertNotNull(s2)
        assertEquals("Expense Tracker", s2!!.title)
        assertEquals(1, s2.questions.size)
        assertEquals(listOf("INR", "USD"), s2.questions[0].options)
        assertTrue(s2.questions[0].multiSelect)
        assertEquals("Quick setup:", c2)

        // 3. Single-line fence without newline after tag
        val singleLineFence = """```codegram-interview {"questions":[{"text":"Charts?","options":["Pie","Bar"]}]}```"""
        val (s3, c3) = InterviewBlockSanitizer.extractInterviewSpecFallback(singleLineFence)
        assertNotNull(s3)
        assertEquals(1, s3!!.questions.size)
        assertEquals("", c3)

        // 4. Diagnostic captures failure reason and masks secrets on unparseable payload
        assertNull(InterviewParser.parseSpecJson("{invalid ghp_1234567890abcdefghijklmnopqrstuvwx}"))
        assertTrue(InterviewParser.lastParseFailureDiagnostic.contains("codegram-interview parse failed"))
        assertFalse(InterviewParser.lastParseFailureDiagnostic.contains("ghp_1234567890abcdefghijklmnopqrstuvwx"))

        // 5. Normal ```json code blocks remain untouched
        val normalJson = """
            ```json
            {"items":[{"prompt":"Keep me visible","choices":["A","B"]}]}
            ```
        """.trimIndent()
        val (s5, c5) = InterviewBlockSanitizer.extractInterviewSpecFallback(normalJson)
        assertNull(s5)
        assertEquals(normalJson, c5)
    }
}
