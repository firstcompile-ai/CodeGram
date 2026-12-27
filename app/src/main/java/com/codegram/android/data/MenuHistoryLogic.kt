package com.codegram.android.data

import java.util.Locale

/**
 * Pure JVM filtering & collapsible state helpers for the full-screen Gemini-style
 * Navigation Menu overlay. Zero Compose/Android dependencies so every branch is unit-testable.
 */
data class HistoryMenuState(
    val historyExpanded: Boolean = true,
    val moreExpanded: Boolean = false,
    val searchOpen: Boolean = false
) {
    fun toggleHistory(): HistoryMenuState = copy(historyExpanded = !historyExpanded)
    fun toggleMore(): HistoryMenuState = copy(moreExpanded = !moreExpanded)
    fun toggleSearch(): HistoryMenuState = copy(searchOpen = !searchOpen)
    fun closeSearch(): HistoryMenuState = copy(searchOpen = false)
}

object MenuHistoryLogic {
    /**
     * Filters conversations by [ConversationFilter] (`All` / `Active` / `Archived`)
     * AND live case-insensitive [searchQuery] matching title or workspace folder name.
     */
    fun filterConversations(
        conversations: List<Conversation>,
        filter: ConversationFilter,
        searchQuery: String
    ): List<Conversation> {
        val q = searchQuery.trim().lowercase(Locale.US)
        return conversations.filter { conv ->
            val matchesFilter = when (filter) {
                ConversationFilter.ALL -> true
                ConversationFilter.CHATS -> !conv.archived && conv.sessionMode == SessionMode.CHAT
                ConversationFilter.TASKS -> !conv.archived && conv.sessionMode == SessionMode.TASK
                ConversationFilter.ARCHIVED -> conv.archived
            }
            if (!matchesFilter) return@filter false
            if (q.isEmpty()) return@filter true
            conv.title.lowercase(Locale.US).contains(q) ||
                conv.workspacePath.lowercase(Locale.US).contains(q)
        }
    }
}
