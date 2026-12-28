package com.codegram.android.pty

import com.codegram.android.data.ChatAttachment
import com.codegram.android.data.PastedPromptBlock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Immutable snapshot of one queued composer prompt. The complete send payload is captured
 * at enqueue time so attachments and pasted blocks never depend on live composer state.
 */
data class QueuedPrompt(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val attachments: List<ChatAttachment> = emptyList(),
    val pastedBlocks: List<PastedPromptBlock> = emptyList()
) {
    val isEmpty: Boolean
        get() = text.isBlank() && attachments.isEmpty() && pastedBlocks.isEmpty()

    fun previewLine(maxChars: Int = 120): String {
        val raw = text.trim().lineSequence().firstOrNull()?.trim().orEmpty().ifBlank {
            pastedBlocks.firstOrNull()?.previewSnippet(1)?.trim().orEmpty()
        }.ifBlank {
            attachments.firstOrNull()?.displayName.orEmpty()
        }.ifBlank { "Prompt" }
        return if (raw.length <= maxChars) raw else raw.take(maxChars - 1).trimEnd() + "..."
    }
}

data class PromptQueueState(
    val threadId: String = "",
    val items: List<QueuedPrompt> = emptyList(),
    val isPaused: Boolean = false
) {
    val isEmpty: Boolean get() = items.isEmpty()
    val count: Int get() = items.size
    val head: QueuedPrompt? get() = items.firstOrNull()
}

sealed interface QueueEnqueueResult {
    data class Enqueued(val item: QueuedPrompt) : QueueEnqueueResult
    data object RejectedEmpty : QueueEnqueueResult
    data object RejectedFull : QueueEnqueueResult
}

/**
 * Pure JVM-testable, in-memory, per-thread FIFO prompt queue state machine.
 *
 * Lifecycle rules:
 * - Every thread owns a stable [StateFlow]; mutations to one thread never touch another.
 * - A clean turn completion token can pop/dispatch at most one head item, exactly once.
 * - Stopped/Error/process-exit pauses are sticky for both the queue and that turn token.
 * - Removing/popping an item preserves relative order of the remaining items.
 * - Maximum capacity is [MAX_ITEMS]; blank payloads are rejected.
 */
class PromptQueueController(
    private val maxItems: Int = MAX_ITEMS
) {
    private val lock = Any()
    private val flows = ConcurrentHashMap<String, MutableStateFlow<PromptQueueState>>()
    private val flowViews = ConcurrentHashMap<String, StateFlow<PromptQueueState>>()
    private val processedTurnIds = ConcurrentHashMap<String, LinkedHashSet<String>>()

    fun stateFor(threadId: String): StateFlow<PromptQueueState> {
        val key = threadId.ifBlank { "" }
        return flowViews.computeIfAbsent(key) { flowFor(it).asStateFlow() }
    }

    fun enqueue(
        threadId: String,
        text: String,
        attachments: List<ChatAttachment> = emptyList(),
        pastedBlocks: List<PastedPromptBlock> = emptyList(),
        id: String = UUID.randomUUID().toString()
    ): QueueEnqueueResult {
        return synchronized(lock) {
            if (threadId.isBlank()) return QueueEnqueueResult.RejectedEmpty
            val item = QueuedPrompt(
                id = id,
                text = text,
                attachments = attachments.toList(),
                pastedBlocks = pastedBlocks.toList()
            )
            if (item.isEmpty) return QueueEnqueueResult.RejectedEmpty
            val flow = flowFor(threadId)
            val current = flow.value
            if (current.items.size >= maxItems) return QueueEnqueueResult.RejectedFull
            flow.value = current.copy(items = current.items + item)
            QueueEnqueueResult.Enqueued(item)
        }
    }

    fun remove(threadId: String, itemId: String): QueuedPrompt? {
        return synchronized(lock) {
            val flow = flowFor(threadId)
            val current = flow.value
            val removed = current.items.firstOrNull { it.id == itemId } ?: return null
            val remaining = current.items.filterNot { it.id == itemId }
            // Keep the sticky paused flag even if the last item is removed/edited; only an
            // explicit Send next success or thread deletion may resume the queue.
            flow.value = current.copy(items = remaining)
            removed
        }
    }

    /** Removes an item so the composer can host it for editing without changing other items' order. */
    fun popForEdit(threadId: String, itemId: String): QueuedPrompt? = remove(threadId, itemId)

    /** Stops/Errors/process-exit: sticky pause, and the interrupted turn token can never dispatch later. */
    fun pauseForTurn(threadId: String, turnId: String? = null) {
        synchronized(lock) {
            if (threadId.isBlank()) return
            if (!turnId.isNullOrBlank()) markTurnProcessed(threadId, turnId)
            val flow = flowFor(threadId)
            val current = flow.value
            if (current.items.isNotEmpty() || current.isPaused) {
                flow.value = current.copy(isPaused = true)
            }
        }
    }

    fun pause(threadId: String) = pauseForTurn(threadId, null)

    /**
     * Called once (or more defensively) when a turn ends cleanly.
     * Returns the head item only when the queue is unpaused, has work, dispatch is allowed,
     * and this completion token has never been handled before.
     */
    fun onCleanTurnCompleted(
        threadId: String,
        turnId: String,
        canDispatch: Boolean = true
    ): QueuedPrompt? {
        return synchronized(lock) {
            if (threadId.isBlank() || turnId.isBlank()) return null
            if (!markTurnProcessed(threadId, turnId)) return null
            val flow = flowFor(threadId)
            val current = flow.value
            if (!canDispatch) {
                if (current.items.isNotEmpty() || current.isPaused) {
                    flow.value = current.copy(isPaused = true)
                }
                return null
            }
            if (current.isPaused || current.items.isEmpty()) return null
            val head = current.items.first()
            flow.value = current.copy(items = current.items.drop(1))
            head
        }
    }

    /** Manual Send next: only while paused + idle + dispatch safe. Resumes FIFO on success. */
    fun takeNextForManualSend(
        threadId: String,
        isIdle: Boolean,
        canDispatch: Boolean = true
    ): QueuedPrompt? {
        return synchronized(lock) {
            if (!isIdle || !canDispatch) return null
            val flow = flowFor(threadId)
            val current = flow.value
            if (!current.isPaused || current.items.isEmpty()) return null
            val head = current.items.first()
            flow.value = current.copy(items = current.items.drop(1), isPaused = false)
            head
        }
    }

    /** Restores a head item after a synchronous dispatch failure and keeps the queue paused. */
    fun restoreHead(threadId: String, item: QueuedPrompt) = synchronized(lock) {
        val flow = flowFor(threadId)
        val current = flow.value
        val items = if (current.items.any { it.id == item.id }) {
            current.items
        } else {
            listOf(item) + current.items
        }
        flow.value = current.copy(items = items.take(maxItems), isPaused = true)
    }

    fun deleteThread(threadId: String) = synchronized(lock) {
        if (threadId.isNotBlank()) {
            processedTurnIds.remove(threadId)
            flowFor(threadId).value = PromptQueueState(threadId = threadId)
        }
    }

    private fun flowFor(threadId: String): MutableStateFlow<PromptQueueState> =
        flows.computeIfAbsent(threadId) { id -> MutableStateFlow(PromptQueueState(threadId = id)) }

    /** Returns true when the token was new, false for duplicate TurnDone/Done or late completions. */
    private fun markTurnProcessed(threadId: String, turnId: String): Boolean {
        val set = processedTurnIds.computeIfAbsent(threadId) { LinkedHashSet() }
        if (!set.add(turnId)) return false
        while (set.size > MAX_PROCESSED_TURN_IDS) {
            val oldest = set.firstOrNull() ?: break
            set.remove(oldest)
        }
        return true
    }

    companion object {
        const val MAX_ITEMS = 10
        private const val MAX_PROCESSED_TURN_IDS = 64
    }
}
