package com.codegram.android

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.codegram.android.agents.CodingAgentSystemPromptEngine
import com.codegram.android.data.AgentId
import com.codegram.android.ui.chat.InlineMathFormatter
import com.codegram.android.ui.chat.MarkdownBlock
import com.codegram.android.ui.chat.MarkdownParser
import com.codegram.android.ui.chat.buildInlineStyled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MarkdownInlineSpanParserTest {

    @Test
    fun rendersItalicBoldCodeAndBulletsWithoutRawDelimiters() {
        val annotated = buildInlineStyled(
            text = "This is *italic*, **bold**, _underlined_, `code`, and snake_case_var.",
            isDark = true,
            defaultColor = Color.White
        )
        val plain = annotated.text
        assertFalse("Raw * delimiter must be stripped: $plain", plain.contains("*"))
        assertTrue(plain.contains("italic"))
        assertTrue(plain.contains("bold"))
        assertTrue(plain.contains("underlined"))
        assertTrue(plain.contains("snake_case_var"))

        val italicStart = plain.indexOf("italic")
        assertTrue(
            annotated.spanStyles.any {
                it.start <= italicStart && it.end >= italicStart + "italic".length &&
                    it.item.fontStyle == FontStyle.Italic
            }
        )

        val underStart = plain.indexOf("underlined")
        assertTrue(
            annotated.spanStyles.any {
                it.start <= underStart && it.end >= underStart + "underlined".length &&
                    it.item.fontStyle == FontStyle.Italic
            }
        )

        val boldStart = plain.indexOf("bold")
        assertTrue(
            annotated.spanStyles.any {
                it.start <= boldStart && it.end >= boldStart + "bold".length &&
                    it.item.fontWeight == FontWeight.SemiBold
            }
        )

        val snakeStart = plain.indexOf("snake_case_var")
        assertFalse(
            annotated.spanStyles.any {
                it.start <= snakeStart && it.end >= snakeStart + "snake_case_var".length &&
                    it.item.fontStyle == FontStyle.Italic
            }
        )

        // Bullet lists parse cleanly without losing list markers
        val blocks = MarkdownParser.parseBlocks("- first *item*\n* second **item**")
        assertEquals(2, blocks.size)
        assertTrue(blocks[0] is MarkdownBlock.BulletItem)
        assertTrue(blocks[1] is MarkdownBlock.BulletItem)

        // System prompt forbids leaking internal mode disclaimers
        val sys = CodingAgentSystemPromptEngine.buildSystemPrompt(AgentId.AGY, "/root/chats/c1")
        assertTrue(sys.contains("Follow Chat vs Task mode constraints silently"))
        assertTrue(sys.contains("meta-disclaimers"))
    }

    @Test
    fun parsesH4ToH6HeadingsCleanlyWithoutLiteralHashCharacters() {
        val sample = """
            Intro line
            #### Fourth Level
            ##### Fifth Level
            ###### Sixth Level
            Closing paragraph
        """.trimIndent()

        val blocks = MarkdownParser.parseBlocks(sample)
        assertEquals(5, blocks.size)
        assertEquals(MarkdownBlock.Paragraph("Intro line"), blocks[0])
        assertEquals(MarkdownBlock.Heading(4, "Fourth Level"), blocks[1])
        assertEquals(MarkdownBlock.Heading(5, "Fifth Level"), blocks[2])
        assertEquals(MarkdownBlock.Heading(6, "Sixth Level"), blocks[3])
        assertEquals(MarkdownBlock.Paragraph("Closing paragraph"), blocks[4])
        assertTrue(blocks.filterIsInstance<MarkdownBlock.Heading>().none { it.text.contains("#") })
    }

    @Test
    fun rendersWrappedAndComplexLinksAcrossAllBlockTypesAsClickableBlueText() {
        val accent = Color(0xFF4F8BFF)
        val raw = """
            ## [Euler's Identity, History & Proof](https://en.wikipedia.org/wiki/Euler%27s_identity?lang=en&ref=chat#history)

            1. Read [Euler's Identity, Proof, and
               Applications](https://example.com/papers/euler-identity?version=2&sort=asc) for details.
            2. **[O'Reilly's Guide, 2026](
               https://example.com/books/kotlin-coroutines-flow?utm_source=app&page=3
            )** — recommended
            3. Check [Part [1]: Advanced Topics](https://example.com/a-b/c_(d_(e))?x=1&y=2-3 "Hover") and **bold [Link With Star](https://example.com/foo*bar?a=1)**.

            - Bullet with [Developer's Blog, Vol. 2](https://example.com/dev-blog/2026-release?tab=notes&id=42)
            * Italic _[Underscore's Link](https://example.com/my_path_here?k=v)_

            > Quoted [Source's Title, Ch. 4](https://example.com/quote-source?sec=4)

            | [Header Link](https://example.com/hdr-1?a=1) | Notes |
            | --- | --- |
            | [Cell's Link](https://example.com/cell-1?b=2) | [Wrapped](<https://example.com/angle-path?c=3>) |

            Paragraph with [What's New,
            2026 Edition](https://kotlinlang.org/docs/whats-new.html?q=flow&v=2#top).
        """.trimIndent()

        val blocks = MarkdownParser.parseBlocks(raw)
        val heading = blocks.filterIsInstance<MarkdownBlock.Heading>().single()
        val numbered = blocks.filterIsInstance<MarkdownBlock.NumberedItem>()
        val bullets = blocks.filterIsInstance<MarkdownBlock.BulletItem>()
        val quote = blocks.filterIsInstance<MarkdownBlock.Blockquote>().single()
        val table = blocks.filterIsInstance<MarkdownBlock.TableBlock>().single()
        val para = blocks.filterIsInstance<MarkdownBlock.Paragraph>().single()

        assertEquals(3, numbered.size)
        assertEquals(2, bullets.size)

        fun assertLink(
            text: String,
            expectedDisplay: String,
            expectedUrls: List<String>
        ) {
            val styled = buildInlineStyled(
                text = text,
                isDark = true,
                defaultColor = Color.White,
                accentColor = accent
            )
            assertFalse("Raw link syntax leaked in: ${styled.text}", styled.text.contains("]("))
            assertFalse("Raw https:// leaked in: ${styled.text}", styled.text.contains("https://"))
            assertEquals(expectedDisplay, styled.text)
            val anns = styled.getStringAnnotations(tag = "URL_LINK", start = 0, end = styled.length)
            assertEquals("URL count mismatch for '$text'", expectedUrls.size, anns.size)
            assertEquals(expectedUrls, anns.map { it.item })
            anns.forEach { ann ->
                assertTrue(
                    "Link '${styled.text.substring(ann.start, ann.end)}' must be blue & underlined",
                    styled.spanStyles.any {
                        it.start <= ann.start && it.end >= ann.end &&
                            it.item.color == accent &&
                            it.item.textDecoration == TextDecoration.Underline
                    }
                )
            }
        }

        // Heading
        assertLink(
            heading.text,
            "Euler's Identity, History & Proof",
            listOf("https://en.wikipedia.org/wiki/Euler%27s_identity?lang=en&ref=chat#history")
        )
        // Ordered list items (wrapped label, 3-line wrapped URL inside bold, nested brackets/parens/title/star URL)
        assertLink(
            numbered[0].text,
            "Read Euler's Identity, Proof, and Applications for details.",
            listOf("https://example.com/papers/euler-identity?version=2&sort=asc")
        )
        assertLink(
            numbered[1].text,
            "O'Reilly's Guide, 2026 — recommended",
            listOf("https://example.com/books/kotlin-coroutines-flow?utm_source=app&page=3")
        )
        assertLink(
            numbered[2].text,
            "Check Part [1]: Advanced Topics and bold Link With Star.",
            listOf(
                "https://example.com/a-b/c_(d_(e))?x=1&y=2-3",
                "https://example.com/foo*bar?a=1"
            )
        )
        // Bullets
        assertLink(
            bullets[0].text,
            "Bullet with Developer's Blog, Vol. 2",
            listOf("https://example.com/dev-blog/2026-release?tab=notes&id=42")
        )
        assertLink(
            bullets[1].text,
            "Italic Underscore's Link",
            listOf("https://example.com/my_path_here?k=v")
        )
        // Blockquote
        assertLink(
            quote.text,
            "Quoted Source's Title, Ch. 4",
            listOf("https://example.com/quote-source?sec=4")
        )
        // Table headers & cells
        assertLink(table.headers[0], "Header Link", listOf("https://example.com/hdr-1?a=1"))
        assertLink(table.rows[0][0], "Cell's Link", listOf("https://example.com/cell-1?b=2"))
        assertLink(table.rows[0][1], "Wrapped", listOf("https://example.com/angle-path?c=3"))
        // Wrapped paragraph
        assertLink(
            para.text,
            "Paragraph with What's New, 2026 Edition.",
            listOf("https://kotlinlang.org/docs/whats-new.html?q=flow&v=2#top")
        )

        // Verify TableBlock header composable uses InlineLinkedText (not plain Text)
        val mdSrc = File("src/main/java/com/codegram/android/ui/chat/MarkdownRenderer.kt")
            .takeIf { it.exists() }
            ?: File("app/src/main/java/com/codegram/android/ui/chat/MarkdownRenderer.kt")
        val tableHeaderSection = mdSrc.readText()
            .substringAfter("block.headers.forEach { header ->")
            .substringBefore("block.rows.forEach")
        assertTrue("Table header must render via InlineLinkedText", tableHeaderSection.contains("InlineLinkedText("))
    }

    @Test
    fun formatsSimpleInlineLatexCleanlyWhileLeavingPricesAndShellVarsUntouched() {
        // Direct formatter checks (rich Unicode subscripts, superscripts & common fractions)
        assertEquals("GL\u2099", InlineMathFormatter.format("GL_n"))
        assertEquals("\u03BB = \u00BC", InlineMathFormatter.format("""\lambda = 1/4"""))
        assertEquals("\u03BB/4", InlineMathFormatter.format("""\frac{\lambda}{4}"""))
        assertEquals("\u00BC", InlineMathFormatter.format("""\frac{1}{4}"""))
        assertEquals("\u00BD", InlineMathFormatter.format("""\frac{1}{2}"""))
        assertEquals("\u03B1 \u2264 \u03B2", InlineMathFormatter.format("""\alpha \leq \beta"""))
        assertEquals("dim(GL\u2099(\u211D)) = n\u00B2", InlineMathFormatter.format("""\dim(GL_{n}(\mathbb{R})) = n^{2}"""))
        assertEquals("x\u207F\u207A\u00B9", InlineMathFormatter.format("x^{n+1}"))
        assertEquals("a\u1D62,\u2C7C", InlineMathFormatter.format("a_{i,j}"))
        assertEquals("\u221A2", InlineMathFormatter.format("""\sqrt{2}"""))
        assertEquals("\u221A(x + 1)", InlineMathFormatter.format("""\sqrt{x + 1}"""))

        // Inline rendering with math inside prose, bold, link label, and display $$...$$
        val styled = buildInlineStyled(
            text = "Group \$GL_n\$, eigenvalue \$\\lambda = 1/4\$, bold **\$\\alpha + \\beta\$**, [On \$GL_n\$ and \$\\lambda = 1/4\$](https://example.com/math-notes?t=1), and \$\$x^2 + y^2 = z^2\$\$.",
            isDark = true,
            defaultColor = Color.White
        )
        assertFalse("Raw $ delimiter must not leak for inline math: ${styled.text}", styled.text.contains("$"))
        assertTrue(styled.text.contains("Group GL\u2099,"))
        assertTrue(styled.text.contains("eigenvalue \u03BB = \u00BC,"))
        assertTrue(styled.text.contains("bold \u03B1 + \u03B2,"))
        assertTrue(styled.text.contains("On GL\u2099 and \u03BB = \u00BC"))
        assertTrue(styled.text.contains("x\u00B2 + y\u00B2 = z\u00B2."))

        // Subscript inside $GL_n$ must NOT be turned into italic
        val glStart = styled.text.indexOf("GL\u2099")
        assertFalse(
            styled.spanStyles.any {
                it.start <= glStart && it.end >= glStart + "GL\u2099".length &&
                    it.item.fontStyle == FontStyle.Italic
            }
        )

        // Link label with inline math stays clickable
        val anns = styled.getStringAnnotations(tag = "URL_LINK", start = 0, end = styled.length)
        assertEquals(1, anns.size)
        assertEquals("https://example.com/math-notes?t=1", anns[0].item)
        assertEquals("On GL\u2099 and \u03BB = \u00BC", styled.text.substring(anns[0].start, anns[0].end))

        // Prices & shell variables MUST remain 100% untouched
        val untouchedCases = listOf(
            "Price is \$5.",
            "Between \$5 and \$10.",
            "Range \$5-\$10 or \$5,\$10 or \$5/\$10.",
            "Save \$10 to \$20 on orders over \$50.",
            "Single \$5\$ stays literal.",
            "echo \$HOME",
            "Copy from \$HOME/\$USER and \$PATH:\$HOME.",
            "Compare \$HOME and \$PATH with \$A=\$B.",
            "Use \${HOME}/bin today."
        )
        for (sample in untouchedCases) {
            val out = buildInlineStyled(sample, isDark = true, defaultColor = Color.White).text
            assertEquals("Must NOT alter price/shell var: $sample", sample, out)
        }

        // Backticked inline code stays literal for both `$GL_n$` and `$HOME`
        val codeStyled = buildInlineStyled("Run `\$HOME` or write `\$GL_n\$`.", isDark = true, defaultColor = Color.White)
        assertTrue(codeStyled.text.contains("\$HOME"))
        assertTrue(codeStyled.text.contains("\$GL_n\$"))
    }
}
