package com.codegram.android.data

import java.util.UUID

/**
 * Pure JVM-testable helper for "Branch Chat Here":
 * slices conversation messages strictly up through [targetMessageId] and clones them
 * into a fresh conversation ID without mutating the source thread.
 */
object ChatBranchHelper {
    fun sliceUpThroughMessage(
        messages: List<ChatMessage>,
        targetMessageId: String,
        newConversationId: String,
        idFactory: () -> String = { UUID.randomUUID().toString() }
    ): List<ChatMessage> {
        if (messages.isEmpty() || targetMessageId.isBlank() || newConversationId.isBlank()) {
            return emptyList()
        }
        val deduped = messages.distinctBy { it.id }
        val targetIdx = deduped.indexOfFirst { it.id == targetMessageId }
        if (targetIdx < 0) return emptyList()
        return deduped.subList(0, targetIdx + 1).map { msg ->
            msg.copy(
                id = idFactory(),
                conversationId = newConversationId
            )
        }
    }

    fun buildBranchTitle(sourceTitle: String): String {
        val clean = sourceTitle.trim().ifBlank { "Chat" }
        val base = if (clean.startsWith("Branch: ", ignoreCase = true)) clean else "Branch: $clean"
        return base.take(48).trimEnd()
    }

    /**
     * Strictly returns ONLY a single message's clean text for long-press Copy / Share.
     * Strips hidden title and memory markers and never falls back to raw hidden markers
     * or concatenates other thread messages.
     */
    fun formatSingleMessageForCopy(message: ChatMessage): String =
        stripHiddenMarkers(message.content)

    /**
     * Formats persisted thread messages in order as clean Markdown for "Copy full chat".
     * Strips hidden title and memory markers and skips blank placeholders.
     */
    fun formatFullChatMarkdown(messages: List<ChatMessage>): String {
        if (messages.isEmpty()) return ""
        return messages.distinctBy { it.id }
            .mapNotNull { msg ->
                val clean = stripHiddenMarkers(msg.content)
                if (clean.isEmpty()) return@mapNotNull null
                val speaker = if (msg.role == "user") "**You:**" else "**CodeGram:**"
                "$speaker $clean"
            }
            .joinToString("\n\n")
    }

    private fun stripHiddenMarkers(raw: String): String {
        val noMemory = MemoryMarkerLogic.stripMemoryMarkers(raw, isStreaming = false)
        return ChatTitleMarkerLogic.stripTitleMarkers(noMemory, isStreaming = false).trim()
    }
}
