package com.codegram.android

import com.codegram.android.agents.CodingAgentSystemPromptEngine
import com.codegram.android.data.AgentId
import com.codegram.android.data.ChatBranchHelper
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.SessionMode
import com.codegram.android.ui.chat.CodeBlockLanguageFormatter
import com.codegram.android.ui.chat.SyntaxHighlighter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OutputCodeBlockAndBranchTest {

    private fun resolveSource(relPath: String): File = listOf(
        File("src/main/java/$relPath"),
        File("app/src/main/java/$relPath")
    ).first { it.exists() }

    @Test
    fun syntaxHighlighterHandlesEmptyUnknownUnclosedQuotesAndCommentsAndSql() {
        // Empty input
        assertEquals("", SyntaxHighlighter.highlight("", "kotlin", isDark = true).text)

        // Unknown / empty language falls back cleanly to plain monospace preserving exact text
        val unknown = SyntaxHighlighter.highlight("foo bar 123", "brainfuck", isDark = true)
        assertEquals("foo bar 123", unknown.text)
        val blankLang = SyntaxHighlighter.highlight("plain text", "", isDark = false)
        assertEquals("plain text", blankLang.text)

        // Unclosed double quote, single quote, and template literal never crash and preserve text
        val unclosedQuote = SyntaxHighlighter.highlight("val s = \"hello world", "kotlin", isDark = true)
        assertEquals("val s = \"hello world", unclosedQuote.text)
        assertTrue(unclosedQuote.spanStyles.any { it.start == 8 && it.end == unclosedQuote.length })

        val unclosedSingle = SyntaxHighlighter.highlight("x = 'unterminated\ny = 42", "python", isDark = false)
        assertEquals("x = 'unterminated\ny = 42", unclosedSingle.text)

        // Unclosed block comment and HTML comment highlight safely through EOF
        val unclosedBlock = SyntaxHighlighter.highlight("val a = 1 /* unclosed comment", "kotlin", isDark = true)
        assertEquals("val a = 1 /* unclosed comment", unclosedBlock.text)
        assertTrue(unclosedBlock.spanStyles.any { it.start == 10 && it.end == unclosedBlock.length })

        val unclosedHtml = SyntaxHighlighter.highlight("<div><!-- open comment", "html", isDark = true)
        assertEquals("<div><!-- open comment", unclosedHtml.text)
        assertTrue(unclosedHtml.spanStyles.any { it.start == 5 && it.end == unclosedHtml.length })

        // Unclosed JSON string
        val unclosedJson = SyntaxHighlighter.highlight("{\"key\": \"val", "json", isDark = true)
        assertEquals("{\"key\": \"val", unclosedJson.text)

        // SQL case-insensitive keywords + `--` line comments
        val sql = SyntaxHighlighter.highlight("select id from users -- note", "sql", isDark = true)
        assertEquals("select id from users -- note", sql.text)
        assertTrue(sql.spanStyles.size >= 3)

        // Canonical language labels
        assertEquals("KOTLIN", CodeBlockLanguageFormatter.canonicalLabel("kt"))
        assertEquals("PYTHON", CodeBlockLanguageFormatter.canonicalLabel("py"))
        assertEquals("BASH", CodeBlockLanguageFormatter.canonicalLabel("sh"))
        assertEquals("JAVASCRIPT", CodeBlockLanguageFormatter.canonicalLabel("js"))
        assertEquals("TYPESCRIPT", CodeBlockLanguageFormatter.canonicalLabel("ts"))
        assertEquals("SQL", CodeBlockLanguageFormatter.canonicalLabel("sqlite"))
        assertEquals("HTML", CodeBlockLanguageFormatter.canonicalLabel("htm"))
        assertEquals("TEXT", CodeBlockLanguageFormatter.canonicalLabel(""))
        assertEquals("MASTER PROMPT", CodeBlockLanguageFormatter.canonicalLabel("master-prompt"))
    }

    @Test
    fun branchHelperSlicesInclusivelyClonesIdsAndLeavesSourceUntouched() {
        val m1 = ChatMessage("m1", "old", "user", "First prompt", createdAt = 1L)
        val m2 = ChatMessage("m2", "old", "assistant", "First reply", createdAt = 2L)
        val m3 = ChatMessage("m3", "old", "user", "Second prompt", createdAt = 3L)
        val m4 = ChatMessage("m4", "old", "assistant", "Second reply", createdAt = 4L)
        val source = listOf(m1, m2, m3, m4)

        var counter = 0
        val branched = ChatBranchHelper.sliceUpThroughMessage(
            messages = source,
            targetMessageId = "m2",
            newConversationId = "new-chat",
            idFactory = { "clone-${++counter}" }
        )
        assertEquals(2, branched.size)
        assertEquals(listOf("clone-1", "clone-2"), branched.map { it.id })
        assertTrue(branched.all { it.conversationId == "new-chat" })
        assertEquals(listOf("First prompt", "First reply"), branched.map { it.content })
        // Source messages remain intact
        assertEquals(listOf("m1", "m2", "m3", "m4"), source.map { it.id })
        assertTrue(source.all { it.conversationId == "old" })

        // Missing ID or blank target yields empty list safely
        assertTrue(ChatBranchHelper.sliceUpThroughMessage(source, "missing", "new-chat").isEmpty())
        assertTrue(ChatBranchHelper.sliceUpThroughMessage(source, "", "new-chat").isEmpty())
        assertTrue(ChatBranchHelper.sliceUpThroughMessage(emptyList(), "m1", "new-chat").isEmpty())

        // Duplicate source IDs are deduplicated safely
        val withDup = listOf(m1, m1, m2)
        assertEquals(2, ChatBranchHelper.sliceUpThroughMessage(withDup, "m2", "c2").size)

        // Branch title helper avoids double prefix and respects length limit
        assertEquals("Branch: My Chat", ChatBranchHelper.buildBranchTitle("My Chat"))
        assertEquals("Branch: My Chat", ChatBranchHelper.buildBranchTitle("Branch: My Chat"))
        assertTrue(ChatBranchHelper.buildBranchTitle("A".repeat(80)).length <= 48)
    }

    @Test
    fun formattingTypographyCodeBlockAndActionSheetContracts() {
        val prompt = CodingAgentSystemPromptEngine.buildSystemPrompt(
            agentId = AgentId.AGY,
            workspacePath = "/root/workspace",
            sessionMode = SessionMode.CHAT
        )
        assertTrue(prompt.contains("detail mein batao"))
        assertTrue(prompt.contains("###"))
        assertTrue(prompt.contains("Custom Instructions"))

        val mdSrc = resolveSource("com/codegram/android/ui/chat/MarkdownRenderer.kt").readText()
        assertTrue(mdSrc.contains("lineHeight = 24.sp"))
        assertTrue(mdSrc.contains("remember(code, language, c.isDark)"))
        assertTrue(mdSrc.contains("0xFF060E26"))
        assertTrue(mdSrc.contains("0xFF0B1944"))
        assertTrue(mdSrc.contains("0xFFF4F7FB"))
        assertTrue(mdSrc.contains("0xFFE8EEF7"))
        assertTrue(mdSrc.contains("R.drawable.ic_line_numbers"))
        assertTrue(mdSrc.contains("R.drawable.ic_text_wrap"))
        assertTrue(mdSrc.contains("var showLineNumbers by remember { mutableStateOf(false) }"))
        assertTrue(mdSrc.contains("var wrapLines by remember { mutableStateOf(false) }"))
        assertTrue(mdSrc.contains("delay(1_800L)"))

        val sheetSrc = resolveSource("com/codegram/android/ui/chat/CodePreviewSheet.kt").readText()
        assertTrue(sheetSrc.contains("BottomSheetDefaults.DragHandle"))
        assertTrue(sheetSrc.contains("\"Branch Chat Here\""))
        assertTrue(sheetSrc.contains("\"Share\""))
        assertTrue(sheetSrc.contains("\"Regenerate\""))
        assertFalse(sheetSrc.contains("moveTaskToBack("))
    }

    @Test
    fun chatModePromptScopesTwoLineLimitToPostDeliverableOnly() {
        val directive = com.codegram.android.data.ChatModeClutterFilter.buildChatModeDeliverableDirective()
        assertFalse(directive.contains("STRICTLY keep your chat reply to a warm, concise 1 to 2 line summary"))
        assertTrue(directive.contains("ONLY AFTER creating a deliverable file"))
        assertTrue(directive.contains("Do NOT apply this 1 to 2 line limit to normal Chat Q&A"))
        assertTrue(directive.contains("FOR NORMAL CHAT Q&A"))
        assertTrue(directive.contains("###"))
        assertTrue(directive.contains("Custom Instructions"))

        val interviewGuidance = com.codegram.android.data.InterviewParser.buildInterviewGuidanceBlock(
            userPrompt = "build a pdf",
            sessionMode = SessionMode.CHAT
        )
        assertTrue(interviewGuidance.contains("post-deliverable ONLY"))
        assertTrue(interviewGuidance.contains("normal Chat Q&A"))
    }

    @Test
    fun actionSheetRemovesDeleteAndCopyFullChatFormatsCleanMarkdown() {
        val sheetSrc = resolveSource("com/codegram/android/ui/chat/CodePreviewSheet.kt").readText()
        val sheetBody = sheetSrc.substringAfter("fun MessageActionsBottomSheet(").substringBefore("private fun ActionSheetRow(")
        assertFalse("Message actions sheet must not show Delete row", sheetBody.contains("label = \"Delete\""))
        assertTrue(sheetBody.contains("\"Copy\""))
        assertTrue(sheetBody.contains("\"Copy Code Only\""))
        assertTrue(sheetBody.contains("\"Regenerate\""))
        assertTrue(sheetBody.contains("\"Branch Chat Here\""))
        assertTrue(sheetBody.contains("\"Share\""))

        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("\"Copy full chat\""))
        assertTrue(chatSrc.contains("formatFullChatMarkdown"))

        val formatted = ChatBranchHelper.formatFullChatMarkdown(
            listOf(
                ChatMessage("1", "c1", "user", "Hello", createdAt = 1L),
                ChatMessage("2", "c1", "assistant", "<!--codegram-title:Greeting-->\nHi there!\n<!--codegram-memory:{\"memories\":[]}-->", createdAt = 2L),
                ChatMessage("3", "c1", "assistant", "   ", createdAt = 3L),
                ChatMessage("2", "c1", "assistant", "Duplicate ignored", createdAt = 4L)
            )
        )
        assertEquals("**You:** Hello\n\n**CodeGram:** Hi there!", formatted)
        assertEquals("", ChatBranchHelper.formatFullChatMarkdown(emptyList()))
    }

    @Test
    fun singleMessageCopyIsStrictlyIsolatedFromFullChatCopy() {
        val userMsg = ChatMessage("u1", "c1", "user", "Explain Kotlin data classes", createdAt = 1L)
        val assistantMsg = ChatMessage(
            "a1",
            "c1",
            "assistant",
            "<!--codegram-title:Kotlin Data Classes-->\nA data class holds state.\n<!--codegram-memory:{\"memories\":[]}-->",
            createdAt = 2L
        )
        val markerOnlyMsg = ChatMessage(
            "a2",
            "c1",
            "assistant",
            "<!--codegram-title:Hidden--><!--codegram-memory:{\"memories\":[]}-->",
            createdAt = 3L
        )
        val thread = listOf(userMsg, assistantMsg, markerOnlyMsg)

        // Single-message copy returns ONLY the selected message without speaker prefix or siblings
        val singleUser = ChatBranchHelper.formatSingleMessageForCopy(userMsg)
        assertEquals("Explain Kotlin data classes", singleUser)
        assertFalse(singleUser.contains("A data class holds state."))
        assertFalse(singleUser.contains("**You:**"))

        val singleAssistant = ChatBranchHelper.formatSingleMessageForCopy(assistantMsg)
        assertEquals("A data class holds state.", singleAssistant)
        assertFalse(singleAssistant.contains("Explain Kotlin data classes"))
        assertFalse(singleAssistant.contains("codegram-title"))
        assertFalse(singleAssistant.contains("codegram-memory"))
        assertFalse(singleAssistant.contains("**CodeGram:**"))

        // Marker-only message never falls back to leaking raw hidden markers
        assertEquals("", ChatBranchHelper.formatSingleMessageForCopy(markerOnlyMsg))

        // Full-chat copy stays strictly separate and includes both turns with speaker prefixes
        val fullChat = ChatBranchHelper.formatFullChatMarkdown(thread)
        assertEquals(
            "**You:** Explain Kotlin data classes\n\n**CodeGram:** A data class holds state.",
            fullChat
        )

        // Verify wiring contract: MessageActionsBottomSheet uses single-message helper and never formatFullChatMarkdown
        val sheetSrc = resolveSource("com/codegram/android/ui/chat/CodePreviewSheet.kt").readText()
        val sheetBody = sheetSrc.substringAfter("fun MessageActionsBottomSheet(").substringBefore("private fun ActionSheetRow(")
        assertTrue(sheetBody.contains("formatSingleMessageForCopy(message)"))
        assertTrue(sheetBody.contains("onCopySingleMessage(singleCopyText)"))
        assertFalse(sheetBody.contains("onCopyFull"))
        assertFalse(sheetBody.contains("formatFullChatMarkdown"))

        val mainSrc = listOf(
            File("src/main/java/com/codegram/android/MainActivity.kt"),
            File("app/src/main/java/com/codegram/android/MainActivity.kt")
        ).first { it.exists() }.readText()
        val menuBlock = mainSrc.substringAfter("state.actionMenuMessage?.let").substringBefore("state.turnActivitySteps?.let")
        assertTrue(menuBlock.contains("androidx.compose.runtime.key(targetMsg.id, targetMsg.content)"))
        assertTrue(menuBlock.contains("onCopySingleMessage"))
        assertFalse(menuBlock.contains("formatFullChatMarkdown"))
    }

    @Test
    fun nativePerMessageSelectionAndGeminiIconActionRowContracts() {
        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        // Persisted user bubble must NOT hijack long-press when allowTextSelection is true
        val userBubbleSection = chatSrc.substringAfter("fun UserBubble(").substringBefore("/**\n * Minimal, compact inline thinking indicator")
        assertTrue(userBubbleSection.contains("if (!allowTextSelection)"))
        assertTrue(userBubbleSection.contains("SelectionContainer {"))
        assertEquals(
            "Only queued non-selectable branch may attach combinedClickable inside UserBubble",
            1,
            Regex("\\.combinedClickable\\(").findAll(userBubbleSection.substringAfter("val surfaceModifier =")).count()
        )

        // AssistantTurnBlock must NOT hijack long-press on its outer Column, must wrap body in SelectionContainer,
        // and must show compact icon-only Copy + 3-dot row ONLY when !isStreaming
        val assistantSection = chatSrc.substringAfter("fun AssistantTurnBlock(").substringBefore("private fun LiveActivityCard(")
        val outerColHeader = assistantSection.substringAfter("var copiedMessage by remember").substringBefore("if (showTaskHud && taskExecutionTree != null)")
        assertFalse(outerColHeader.contains("combinedClickable"))
        assertTrue(assistantSection.contains("SelectionContainer {\n                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {"))
        assertTrue(assistantSection.contains("val showAssistantActionRow = !isStreaming && ("))
        assertTrue(assistantSection.contains("formatSingleMessageForCopy(message)"))
        assertTrue(assistantSection.contains("R.drawable.ic_more_horiz"))
        assertTrue(assistantSection.contains("R.drawable.ic_copy"))
        assertTrue(assistantSection.contains("R.drawable.ic_check"))
        assertTrue(assistantSection.contains("delay(1_800L)"))
        assertTrue(assistantSection.contains("onNotify(\"Message copied\")"))
        assertTrue(assistantSection.contains(".size(40.dp)"))

        // LazyColumn itself must NEVER be wrapped in SelectionContainer
        val beforeLazy = chatSrc.substringBefore("LazyColumn(").takeLast(300)
        assertFalse(beforeLazy.contains("SelectionContainer"))

        // Code block header & line-number gutter remain non-selectable so Lines/Wrap/Copy stay clickable
        val mdSrc = resolveSource("com/codegram/android/ui/chat/MarkdownRenderer.kt").readText()
        val codeBlockSection = mdSrc.substringAfter("fun FencedCodeBlockCard(").substringBefore("fun CodeHeaderActionChip(")
        assertEquals(2, Regex("DisableSelection \\{").findAll(codeBlockSection).count())
    }
}
