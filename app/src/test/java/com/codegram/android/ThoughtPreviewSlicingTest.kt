package com.codegram.android

import com.codegram.android.data.RealThoughtHoldTracker
import com.codegram.android.data.TaskExecutionTreeReducer
import com.codegram.android.data.TaskExecutionTreeState
import com.codegram.android.data.ThoughtPreviewFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThoughtPreviewSlicingTest {

    @Test
    fun startsCleanlyFromSentenceBoundaryAndNeverSlicesMidWord() {
        val raw = "Some earlier context about prematurely exiting (me. Planning next steps for Gradle build."
        val preview = ThoughtPreviewFormatter.latestCleanPreview(raw)
        assertEquals("Planning next steps for Gradle build.", preview)
        assertFalse(preview.contains("turely"))
        assertFalse(preview.contains("(me."))

        val held = RealThoughtHoldTracker.resolveDisplayedThought(
            isStreaming = true,
            hasFinalAnswerContent = false,
            hasDeliverableCard = false,
            rawThoughtText = raw,
            heldThoughtText = ""
        )
        assertEquals("Planning next steps for Gradle build...", held)
    }

    @Test
    fun longSingleSentenceWithoutPunctuationSlicesAtSafeWordBoundary() {
        val longThought =
            "currently inspecting every single configuration parameter across the entire multi module repository because prematurely stopping could break the final assembly output verification"
        val preview = ThoughtPreviewFormatter.latestCleanPreview(longThought, maxChars = 70)
        assertTrue(preview.length <= 70)
        assertFalse(preview.startsWith("rrently"))
        assertFalse(preview.startsWith("turely"))
        // Leading token must be a full word from the original text.
        val firstWord = preview.substringBefore(' ')
        assertTrue("Expected full word '$firstWord' in original text", " $longThought ".contains(" $firstWord "))
    }

    @Test
    fun livePreviewRespectsNewlineBoundaryAndUnmatchedParens() {
        var state = TaskExecutionTreeState(chatId = "c1", messageId = "m1", startedAtMs = 1L)
        state = TaskExecutionTreeReducer.applyThoughtDelta(
            state,
            "First paragraph about something.\n(Inspecting build.gradle.kts for signing config"
        )
        assertEquals("Inspecting build.gradle.kts for signing config", state.livePreviewText)
        assertFalse(state.livePreviewText.startsWith("("))

        // Long running command truncates cleanly at word boundary.
        state = TaskExecutionTreeReducer.upsertCommandStart(
            state,
            "cmd-1",
            "./gradlew :app:testDebugUnitTest :app:assembleDebug --build-cache --parallel --no-daemon --stacktrace --info",
            "/root/workspace"
        )
        assertTrue(state.livePreviewText.endsWith("..."))
        assertTrue(state.livePreviewText.length <= 96)
        assertFalse(state.livePreviewText.contains("--stackt..."))
    }
}
