package com.codegram.android

import com.codegram.android.data.ChatCopyButtonPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyButtonVisibilityAndScopeTest {

    @Test
    fun hidesCopyOnShortGreetingsAndShowsOnlyOnLongOrStructuredReplies() {
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton("Hello! How can I help you today?"))
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton("Sure, done!"))
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton("Stopped by user.", isStopConfirmation = true))
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton("Quick questions before I build:"))
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton("Here is your app.", hasDeliverableCard = true))

        // Long master prompt (>= 280 chars) shows Copy
        val longPrompt = "Build a complete production-grade Kotlin Android app using Jetpack Compose, Material 3, Room SQLite, " +
            "and offline-first repository architecture. Include OLED-Black Dark Mode, matched Light Mode, " +
            "clean navigation, proper validation, error/empty states, and full unit test coverage across all modules."
        assertTrue(longPrompt.length >= 280)
        assertTrue(ChatCopyButtonPolicy.shouldShowCopyButton(longPrompt))

        // Multi-line (>= 5 non-empty lines) shows Copy
        val multiLine = "Line 1\nLine 2\nLine 3\nLine 4\nLine 5"
        assertTrue(ChatCopyButtonPolicy.shouldShowCopyButton(multiLine))

        // Streaming always hides message-level Copy
        assertFalse(ChatCopyButtonPolicy.shouldShowCopyButton(longPrompt, isStreaming = true))

        // Single-message copy payload strictly returns ONLY that message
        val singlePayload = ChatCopyButtonPolicy.extractSingleMessageCopyPayload(
            cleanDisplayContent = "Only this assistant message",
            fallbackMessageContent = "Fallback single message"
        )
        assertEquals("Only this assistant message", singlePayload)
    }
}
