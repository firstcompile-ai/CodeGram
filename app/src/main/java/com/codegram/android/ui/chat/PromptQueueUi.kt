package com.codegram.android.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codegram.android.R
import com.codegram.android.data.ChatAttachment
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.PastedPromptBlock
import com.codegram.android.pty.PromptQueueState
import com.codegram.android.pty.QueuedPrompt
import com.codegram.android.ui.components.CodeGramSvgIcon
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlinx.coroutines.flow.StateFlow

enum class ComposerActionMode {
    SEND_IDLE,
    SEND_QUEUE,
    STOP
}

/**
 * Pure JVM-testable state and accidental-double-tap Stop guard for the single composer action button.
 */
object ComposerActionButtonLogic {
    const val STOP_GUARD_MS = 500L

    fun resolveMode(isRunningOrHandoff: Boolean, hasPayload: Boolean): ComposerActionMode = when {
        !isRunningOrHandoff -> ComposerActionMode.SEND_IDLE
        hasPayload -> ComposerActionMode.SEND_QUEUE
        else -> ComposerActionMode.STOP
    }

    class StopTapGuard(private val guardMs: Long = STOP_GUARD_MS) {
        @Volatile
        private var lastEnqueueAtMs: Long = -1L

        fun recordEnqueueSend(nowMs: Long) {
            lastEnqueueAtMs = nowMs
        }

        fun allowStopTap(nowMs: Long): Boolean {
            val recorded = lastEnqueueAtMs
            if (recorded < 0L) return true
            val elapsed = nowMs - recorded
            return elapsed < 0L || elapsed >= guardMs
        }
    }
}

sealed interface ChatTimelineItem {
    val stableKey: String

    data class MessageItem(val message: ChatMessage) : ChatTimelineItem {
        override val stableKey: String get() = message.id
    }

    data class QueuedItem(
        val item: QueuedPrompt,
        val isHead: Boolean,
        val isPromoting: Boolean
    ) : ChatTimelineItem {
        override val stableKey: String get() = item.id
    }
}

/**
 * Pure JVM-testable timeline merger guaranteeing:
 * - One stable LazyColumn key (`item.id`) both before and after promotion.
 * - Never zero copies and never two copies of a prompt during handoff.
 * - Queued bubbles stay strictly in FIFO order below real messages (including the active response).
 * - Manual messages sent while paused sit above queued bubbles.
 */
object PromptQueueTimelineMerger {
    fun merge(
        messages: List<ChatMessage>,
        queueItems: List<QueuedPrompt>,
        promotingItem: QueuedPrompt? = null
    ): List<ChatTimelineItem> {
        val uniqueMessages = messages.distinctBy { it.id }
        val messageIds = uniqueMessages.mapTo(HashSet(uniqueMessages.size)) { it.id }
        val pending = ArrayList<Pair<QueuedPrompt, Boolean>>(queueItems.size + 1)
        val seenPending = HashSet<String>(queueItems.size + 1)
        if (promotingItem != null && promotingItem.id !in messageIds && seenPending.add(promotingItem.id)) {
            pending += promotingItem to true
        }
        for (q in queueItems) {
            if (q.id !in messageIds && seenPending.add(q.id)) {
                pending += q to false
            }
        }
        val out = ArrayList<ChatTimelineItem>(uniqueMessages.size + pending.size)
        for (msg in uniqueMessages) {
            out += ChatTimelineItem.MessageItem(msg)
        }
        for ((idx, pair) in pending.withIndex()) {
            out += ChatTimelineItem.QueuedItem(
                item = pair.first,
                isHead = idx == 0,
                isPromoting = pair.second
            )
        }
        return out
    }
}

data class MergedDraftPayload(
    val text: String,
    val attachments: List<ChatAttachment>,
    val pastedBlocks: List<PastedPromptBlock>,
    val hadExistingDraft: Boolean
)

object QueuedPromptEditMerger {
    fun mergeIntoDraft(
        existingDraft: String,
        existingAttachments: List<ChatAttachment>,
        existingPastedBlocks: List<PastedPromptBlock>,
        queued: QueuedPrompt
    ): MergedDraftPayload {
        val hasExisting = existingDraft.isNotBlank() ||
            existingAttachments.isNotEmpty() ||
            existingPastedBlocks.isNotEmpty()
        val combinedText = when {
            existingDraft.isBlank() -> queued.text
            queued.text.isBlank() -> existingDraft
            else -> existingDraft.trimEnd() + "\n\n" + queued.text.trim()
        }
        return MergedDraftPayload(
            text = combinedText,
            attachments = existingAttachments + queued.attachments,
            pastedBlocks = existingPastedBlocks + queued.pastedBlocks,
            hadExistingDraft = hasExisting
        )
    }
}

/**
 * Compact paused pill shown above the composer ONLY when the queue is paused and non-empty.
 */
@Composable
fun PausedPromptQueuePill(
    queueStateFlow: StateFlow<PromptQueueState>?,
    isRunningOrHandoff: Boolean,
    isBlockedByGate: Boolean,
    onSendNextQueuedPrompt: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (queueStateFlow == null) return
    val queueState by queueStateFlow.collectAsState()
    if (!queueState.isPaused || queueState.items.isEmpty()) return
    val c = CodeGramThemeTokens.colors
    val amber = if (c.isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val canSendNext = !isRunningOrHandoff && !isBlockedByGate

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 8.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = if (c.isDark) Color(0xFF0A163D).copy(alpha = 0.72f) else c.chip,
            border = BorderStroke(1.dp, amber.copy(alpha = if (c.isDark) 0.45f else 0.55f))
        ) {
            Row(
                modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Paused",
                    color = amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (canSendNext) c.accent.copy(alpha = if (c.isDark) 0.22f else 0.14f) else Color.Transparent,
                    modifier = Modifier
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(enabled = canSendNext) { onSendNextQueuedPrompt() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        CodeGramSvgIcon(
                            resId = R.drawable.ic_send_up,
                            contentDescription = "Send next",
                            size = 14.dp,
                            tint = if (canSendNext) c.accent else c.textMuted.copy(alpha = 0.42f)
                        )
                        Text(
                            text = "Send next",
                            color = if (canSendNext) c.accent else c.textMuted.copy(alpha = 0.42f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
