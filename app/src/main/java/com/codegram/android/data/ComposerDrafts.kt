package com.codegram.android.data

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class PastedPromptBlock(
    val id: String,
    val content: String,
    val charCount: Int = content.length,
    val lineCount: Int = content.lines().size,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun previewSnippet(maxLines: Int = 3): String {
        if (content.isBlank()) return ""
        return content.lines()
            .take(maxLines)
            .joinToString("\n") { it.trim() }
            .trim()
    }

    fun badgeLabel(): String =
        if (lineCount <= 1) "PASTED \u00b7 $charCount chars" else "PASTED \u00b7 $lineCount lines"
}

data class ComposerDraft(
    val draftKey: String,
    val mode: SessionMode = SessionMode.CHAT,
    val inputText: String = "",
    val pastedBlocks: List<PastedPromptBlock> = emptyList(),
    val attachments: List<ChatAttachment> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    val isEmpty: Boolean
        get() = inputText.isEmpty() && pastedBlocks.isEmpty() && attachments.isEmpty()
}

object ComposerDraftKeys {
    const val HOME_CHAT = "__home_chat__"
    const val HOME_TASK = "__home_task__"

    fun resolve(activeConversationId: String?, mode: SessionMode): String {
        val cid = activeConversationId?.trim().orEmpty()
        if (cid.isNotEmpty()) return cid
        return if (mode == SessionMode.TASK) HOME_TASK else HOME_CHAT
    }
}

object PastedBlocksJson {
    fun encode(blocks: List<PastedPromptBlock>): String {
        if (blocks.isEmpty()) return "[]"
        val arr = JSONArray()
        for (b in blocks) {
            arr.put(
                JSONObject().apply {
                    put("id", b.id)
                    put("content", b.content)
                    put("char_count", b.charCount)
                    put("line_count", b.lineCount)
                    put("created_at", b.createdAt)
                }
            )
        }
        return arr.toString()
    }

    fun decode(json: String?): List<PastedPromptBlock> {
        if (json.isNullOrBlank() || json == "[]") return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            List(arr.length()) { idx ->
                val obj = arr.getJSONObject(idx)
                val content = obj.optString("content", "")
                PastedPromptBlock(
                    id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                    content = content,
                    charCount = obj.optInt("char_count", content.length),
                    lineCount = obj.optInt("line_count", content.lines().size),
                    createdAt = obj.optLong("created_at", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }
}

/**
 * Pure JVM-testable single-step bulk paste detector.
 * Converts ONLY pasted blocks >= 400 chars OR >= 8 lines (7+ newlines) into a PastedPromptBlock.
 * Regular character-by-character typing and short pastes remain inside the input box.
 */
object PasteDetectionLogic {
    const val MIN_PASTE_CHARS = 400
    const val MIN_PASTE_NEWLINES = 7 // 7 newlines = 8 lines

    data class PasteDetectionResult(
        val remainingText: String,
        val extractedBlock: PastedPromptBlock,
        val newCursorPosition: Int
    )

    fun detectBulkPaste(
        oldText: String,
        newText: String,
        nowMs: Long = System.currentTimeMillis(),
        idFactory: () -> String = { UUID.randomUUID().toString() }
    ): PasteDetectionResult? {
        if (newText.length <= oldText.length) return null
        val addedTotal = newText.length - oldText.length
        if (addedTotal < 8) return null // fast-path for normal typing

        var prefixLen = 0
        val minLen = minOf(oldText.length, newText.length)
        while (prefixLen < minLen && oldText[prefixLen] == newText[prefixLen]) {
            prefixLen++
        }
        var oldEnd = oldText.length
        var newEnd = newText.length
        while (oldEnd > prefixLen && newEnd > prefixLen && oldText[oldEnd - 1] == newText[newEnd - 1]) {
            oldEnd--
            newEnd--
        }

        val inserted = newText.substring(prefixLen, newEnd)
        val newlineCount = inserted.count { it == '\n' }
        val isBulk = inserted.length >= MIN_PASTE_CHARS || newlineCount >= MIN_PASTE_NEWLINES
        if (!isBulk) return null

        val remaining = newText.removeRange(prefixLen, newEnd)
        val block = PastedPromptBlock(
            id = idFactory(),
            content = inserted,
            charCount = inserted.length,
            lineCount = inserted.lines().size,
            createdAt = nowMs
        )
        return PasteDetectionResult(
            remainingText = remaining,
            extractedBlock = block,
            newCursorPosition = prefixLen.coerceIn(0, remaining.length)
        )
    }
}

/**
 * Pure helper assembling the complete prompt sent to `agy` verbatim (zero truncation),
 * while UI retains compact structured `pastedBlocks`.
 */
object SentPromptAssembly {
    fun combineForCli(typedText: String, pastedBlocks: List<PastedPromptBlock>): String {
        val parts = mutableListOf<String>()
        val trimmed = typedText.trim()
        if (trimmed.isNotEmpty()) parts += trimmed
        for (block in pastedBlocks) {
            if (block.content.isNotEmpty()) {
                parts += block.content
            }
        }
        return parts.joinToString("\n\n")
    }
}

interface ComposerDraftStore {
    fun saveComposerDraft(draft: ComposerDraft)
    fun getComposerDraft(draftKey: String): ComposerDraft?
    fun deleteComposerDraft(draftKey: String)
}

interface ResumeStateStore {
    var lastActiveChatId: String?
    var lastActiveMode: SessionMode
}

sealed interface LaunchResumeTarget {
    data class OpenChat(val chatId: String, val mode: SessionMode, val draft: ComposerDraft?) : LaunchResumeTarget
    data class OpenHome(val mode: SessionMode, val draft: ComposerDraft?) : LaunchResumeTarget
}

class ComposerDraftManager(
    private val draftStore: ComposerDraftStore,
    private val resumeStore: ResumeStateStore
) {
    fun saveDraft(draft: ComposerDraft) {
        if (draft.isEmpty) {
            draftStore.deleteComposerDraft(draft.draftKey)
        } else {
            draftStore.saveComposerDraft(draft)
        }
    }

    fun loadDraft(draftKey: String, fallbackMode: SessionMode): ComposerDraft {
        return draftStore.getComposerDraft(draftKey)
            ?: ComposerDraft(draftKey = draftKey, mode = fallbackMode)
    }

    fun clearAfterSend(draftKey: String) {
        draftStore.deleteComposerDraft(draftKey)
    }

    fun recordHomeMode(mode: SessionMode) {
        resumeStore.lastActiveChatId = null
        resumeStore.lastActiveMode = mode
    }

    fun recordOpenChat(chatId: String, mode: SessionMode) {
        resumeStore.lastActiveChatId = chatId
        resumeStore.lastActiveMode = mode
    }

    fun resolveLaunchTarget(chatExists: (String) -> SessionMode?): LaunchResumeTarget {
        val savedChatId = resumeStore.lastActiveChatId?.takeIf { it.isNotBlank() }
        if (savedChatId != null) {
            val mode = chatExists(savedChatId)
            if (mode != null) {
                return LaunchResumeTarget.OpenChat(
                    chatId = savedChatId,
                    mode = mode,
                    draft = draftStore.getComposerDraft(savedChatId)
                )
            }
            // Deleted chat -> fall back gracefully to Home in saved mode
            resumeStore.lastActiveChatId = null
        }
        val mode = resumeStore.lastActiveMode
        val homeKey = ComposerDraftKeys.resolve(null, mode)
        return LaunchResumeTarget.OpenHome(
            mode = mode,
            draft = draftStore.getComposerDraft(homeKey)
        )
    }
}
