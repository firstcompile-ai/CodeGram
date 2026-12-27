package com.codegram.android

import com.codegram.android.data.ChatCopyButtonPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CopyButtonVisibilityAndScopeTest {

    @Test
    fun neverShowsMessageLevelCopyButtonBelowRegularReplies() {
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton("Hello! How can I help you today?"))
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton("Sure, done!"))
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton("Stopped by user.", isStopConfirmation = true))
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton("Quick questions before I build:"))
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton("Here is your app.", hasDeliverableCard = true))

        val longReply = "Build a complete production-grade Kotlin Android app using Jetpack Compose, Material 3, Room SQLite, " +
            "and offline-first repository architecture. Include OLED-Black Dark Mode, matched Light Mode, " +
            "clean navigation, proper validation, error/empty states, and full unit test coverage across all modules."
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton(longReply))
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton("Line 1\nLine 2\nLine 3\nLine 4\nLine 5"))
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton(longReply, isStreaming = true))

        // Fenced code blocks & dedicated master-prompt blocks retain compact top-right header Copy
        assertTrue(ChatCopyButtonPolicy.shouldShowBlockCopyHeader("kotlin"))
        assertTrue(ChatCopyButtonPolicy.isMasterPromptBlockLanguage("master-prompt"))
        assertTrue(ChatCopyButtonPolicy.isMasterPromptBlockLanguage("prompt"))
        assertFalse(ChatCopyButtonPolicy.isMasterPromptBlockLanguage("kotlin"))
        assertEquals("MASTER PROMPT", ChatCopyButtonPolicy.formatBlockHeaderLabel("master-prompt"))
        assertEquals("SYSTEM PROMPT", ChatCopyButtonPolicy.formatBlockHeaderLabel("system-prompt"))
        assertEquals("KOTLIN", ChatCopyButtonPolicy.formatBlockHeaderLabel("kotlin"))

        // Single-message copy payload (used on long-press) strictly returns ONLY that message
        assertEquals(
            "Only this assistant message",
            ChatCopyButtonPolicy.extractSingleMessageCopyPayload(
                cleanDisplayContent = "Only this assistant message",
                fallbackMessageContent = "Fallback single message"
            )
        )

        val chatSrc = listOf(
            File("src/main/java/com/codegram/android/ui/chat/ChatScreen.kt"),
            File("app/src/main/java/com/codegram/android/ui/chat/ChatScreen.kt")
        ).first { it.exists() }.readText()
        assertFalse("Message-level Copy button must be removed from ChatScreen.kt", chatSrc.contains("\"Copy response\""))
        assertTrue("Each message bubble must use native SelectionContainer", chatSrc.contains("SelectionContainer {"))
        assertFalse("Message bubbles must not intercept long-press with combinedClickable", chatSrc.contains(".combinedClickable(\n                onClick = {},\n                onLongClick ="))
    }
}
