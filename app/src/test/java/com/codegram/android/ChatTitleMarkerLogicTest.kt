package com.codegram.android

import com.codegram.android.agents.CodingAgentSystemPromptEngine
import com.codegram.android.data.ChatTitleMarkerLogic
import com.codegram.android.data.StreamingTitleMarkerFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTitleMarkerLogicTest {

    @Test
    fun extractsAndStripsTitleMarkerOutsideCodeBlocksOnly() {
        val raw = "<!--codegram-title: Fix Gradle Signing Config-->\nHere is the fix.\n\n```html\n<!-- header comment -->\n<!--codegram-title: Keep Inside Code-->\n```"
        val res = ChatTitleMarkerLogic.processText(raw, isStreaming = false)
        assertEquals("Fix Gradle Signing Config", res.extractedTitle)
        assertFalse(res.cleanedText.startsWith("<!--codegram-title:"))
        assertTrue(res.cleanedText.contains("Here is the fix."))
        assertTrue(res.cleanedText.contains("<!-- header comment -->"))
        assertTrue(res.cleanedText.contains("<!--codegram-title: Keep Inside Code-->"))
    }

    @Test
    fun preservesNormalHtmlCommentsAndInlineCode() {
        val raw = "Use `<!--codegram-title: Demo-->` in docs.\n<!-- regular comment -->\nDone."
        val res = ChatTitleMarkerLogic.processText(raw, isStreaming = false)
        assertNull(res.extractedTitle)
        assertEquals(raw, res.cleanedText)
    }

    @Test
    fun stripsIncompleteMidStreamMarkersAcrossChunkBoundaries() {
        var captured: String? = null
        val filter = StreamingTitleMarkerFilter { captured = it }
        val c1 = filter.feed("<!--code")
        assertEquals("", c1)
        val c2 = filter.feed("gram-title: Hinglish APK")
        assertEquals("", c2)
        val c3 = filter.feed(" Help-->\nBilkul, check ")
        assertEquals("Bilkul, check ", c3)
        assertEquals("Hinglish APK Help", captured)
        val c4 = filter.feed("kar raha hun.")
        assertEquals("kar raha hun.", c4)
        assertEquals("", filter.finish())

        // Static mid-stream helper also suppresses incomplete opening marker
        val mid = ChatTitleMarkerLogic.stripTitleMarkers("<!--codegram-title: Partial", isStreaming = true)
        assertEquals("", mid)
        val midPrefix = ChatTitleMarkerLogic.stripTitleMarkers("Hello <!--code", isStreaming = true)
        assertEquals("Hello ", midPrefix)
    }

    @Test
    fun clampsLongTitleAtWordBoundaryAndPromptDirectiveMatchesSpec() {
        val raw = "<!--codegram-title: Build A Full Featured Android Application With Midnight Sapphire Theme-->\nOk."
        val title = ChatTitleMarkerLogic.extractTitle(raw)
        assertTrue(title != null && title.length <= ChatTitleMarkerLogic.MAX_TITLE_CHARS)
        val directive = CodingAgentSystemPromptEngine.buildTurn1TitleDirective()
        assertTrue(directive.contains("<!--codegram-title:"))
        assertTrue(directive.contains("48"))
        assertTrue(directive.contains("Hinglish"))
    }
}
