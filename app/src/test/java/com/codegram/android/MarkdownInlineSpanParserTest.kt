package com.codegram.android

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.codegram.android.agents.CodingAgentSystemPromptEngine
import com.codegram.android.data.AgentId
import com.codegram.android.ui.chat.MarkdownBlock
import com.codegram.android.ui.chat.MarkdownParser
import com.codegram.android.ui.chat.buildInlineStyled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
