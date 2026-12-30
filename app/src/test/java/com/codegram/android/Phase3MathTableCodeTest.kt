package com.codegram.android

import com.codegram.android.ui.chat.CodeLineSearchHelper
import com.codegram.android.ui.chat.InlineMathFormatter
import com.codegram.android.ui.chat.MarkdownTableFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Phase3MathTableCodeTest {

    @Test
    fun unicodeMathFormatter_handlesSuperSubscriptsFractionsAndFallback() {
        assertEquals("x\u00B2 + y\u00B2 = z\u00B2", InlineMathFormatter.format("x^2 + y^2 = z^2"))
        assertEquals("GL\u2099", InlineMathFormatter.format("GL_n"))
        assertEquals("x\u2081 + x\u2082 = \u00BE", InlineMathFormatter.format("x_1 + x_2 = 3/4"))
        // Unsupported superscript letter safely falls back to ^z instead of dropping characters
        assertEquals("e^z", InlineMathFormatter.format("e^{z}"))
        assertEquals("\u03BB = \u00BC", InlineMathFormatter.format("""\lambda = 1/4"""))
    }

    @Test
    fun markdownTableFormatterAndCodeSearchHelper_workAccurately() {
        val md = MarkdownTableFormatter.toMarkdown(
            headers = listOf("Name", "Status"),
            rows = listOf(listOf("Auth", "PASS"), listOf("CI", "GREEN"))
        )
        assertEquals(
            "| Name | Status |\n| --- | --- |\n| Auth | PASS |\n| CI | GREEN |",
            md
        )
        assertEquals("Auth | PASS", MarkdownTableFormatter.rowToText(listOf("Auth", "PASS")))

        val code = "val a = 1\nfun run() {\n    val b = a + 2\n}"
        assertEquals(4, CodeLineSearchHelper.filterMatchingLines(code, "").size)
        val matches = CodeLineSearchHelper.filterMatchingLines(code, "VAL")
        assertEquals(listOf(1 to "val a = 1", 3 to "    val b = a + 2"), matches)
        assertTrue(CodeLineSearchHelper.filterMatchingLines(code, "missing").isEmpty())
    }

    @Test
    fun markdownRenderer_wiresTableCopyAndFullscreenCodeViewer() {
        val mdSrc = File("src/main/java/com/codegram/android/ui/chat/MarkdownRenderer.kt")
            .takeIf { it.exists() }
            ?: File("app/src/main/java/com/codegram/android/ui/chat/MarkdownRenderer.kt")
        val text = mdSrc.readText()
        assertTrue(text.contains("fun MarkdownTableCard("))
        assertTrue(text.contains("fun FullscreenCodeViewerDialog("))
        assertTrue(text.contains("R.drawable.ic_fullscreen"))
        assertTrue(text.contains("Copy table"))
        assertTrue(text.contains("Copy row"))
    }
}
