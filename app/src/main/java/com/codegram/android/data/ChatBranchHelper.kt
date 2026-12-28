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
}
