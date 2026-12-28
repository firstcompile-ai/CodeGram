package com.codegram.android

import com.codegram.android.data.AgentId
import com.codegram.android.data.ApprovalRequest
import com.codegram.android.data.ChatAttachment
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.Conversation
import com.codegram.android.data.InterruptedCheckpoint
import com.codegram.android.data.PastedPromptBlock
import com.codegram.android.data.SessionMode
import com.codegram.android.data.TaskExecutionTreeState
import com.codegram.android.pty.ActiveSessionHandle
import com.codegram.android.pty.AgentEvent
import com.codegram.android.pty.PromptQueueController
import com.codegram.android.pty.QueueEnqueueResult
import com.codegram.android.pty.QueuedPrompt
import com.codegram.android.pty.SessionExecutionManager
import com.codegram.android.pty.SessionLifecycleCallbacks
import com.codegram.android.pty.SessionPersistence
import com.codegram.android.pty.SessionTurnRequest
import com.codegram.android.pty.SessionTurnRunner
import com.codegram.android.data.CommandRunRecord
import com.codegram.android.data.ExecutionTimelineEntry
import com.codegram.android.data.TaskRunStatus
import com.codegram.android.data.ThoughtRecord
import com.codegram.android.ui.chat.ActiveTurnContentPolicy
import com.codegram.android.ui.chat.ChatTimelineItem
import com.codegram.android.ui.chat.ComposerActionButtonLogic
import com.codegram.android.ui.chat.ComposerActionMode
import com.codegram.android.ui.chat.PromptQueueTimelineMerger
import com.codegram.android.ui.chat.QueuedPromptEditMerger
import com.codegram.android.ui.chat.TurnContentLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptQueueTest {

    private fun fakePersistence(): SessionPersistence {
        val lock = Any()
        val messages = mutableListOf<ChatMessage>()
        return object : SessionPersistence {
            override suspend fun ensureConversation(conv: Conversation, isExisting: Boolean) {}
            override suspend fun upsertMessage(message: ChatMessage) {
                synchronized(lock) {
                    messages.removeAll { it.id == message.id }
                    messages += message
                }
            }
            override suspend fun listMessages(chatId: String): List<ChatMessage> =
                synchronized(lock) { messages.filter { it.conversationId == chatId } }
            override suspend fun updateCliSessionId(chatId: String, cliSessionId: String) {}
            override suspend fun recordUsage(chatId: String, event: AgentEvent.Usage) {}
            override suspend fun upsertTaskExecutionTree(tree: TaskExecutionTreeState) {}
            override suspend fun saveInterruptedCheckpoint(checkpoint: InterruptedCheckpoint) {}
            override suspend fun getInterruptedCheckpoint(chatId: String): InterruptedCheckpoint? = null
            override suspend fun clearInterruptedCheckpoint(chatId: String) {}
        }
    }

    private fun fakeCallbacks() = object : SessionLifecycleCallbacks {
        override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {}
        override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) {}
        override fun onApprovalNeeded(chatId: String, request: ApprovalRequest) {}
        override fun onToast(message: String) {}
    }

    private fun cleanRunner(onTurn: suspend (ActiveSessionHandle, SessionTurnRequest, suspend (AgentEvent) -> Unit) -> Unit = { _, _, _ -> }) =
        object : SessionTurnRunner {
            override suspend fun runTurn(
                handle: ActiveSessionHandle,
                request: SessionTurnRequest,
                onEvent: suspend (AgentEvent) -> Unit
            ) {
                onTurn(handle, request, onEvent)
            }
            override fun stop(chatId: String) {}
            override fun sendApproval(chatId: String, requestId: String, decision: String) {}
        }

    private fun startRequest(chatId: String) = SessionTurnRequest(
        chatId = chatId,
        title = "Queue Test",
        agentId = AgentId.AGY,
        workspacePath = "/root/chats/$chatId",
        sessionMode = SessionMode.CHAT,
        promptText = "hello",
        visibleUserText = "hello"
    )

    @Test
    fun fifoAndSingleDispatchPerTurnCompletion() {
        val controller = PromptQueueController()
        assertTrue(controller.enqueue("chat-a", "first") is QueueEnqueueResult.Enqueued)
        assertTrue(controller.enqueue("chat-a", "second") is QueueEnqueueResult.Enqueued)
        assertTrue(controller.enqueue("chat-a", "third") is QueueEnqueueResult.Enqueued)

        val first = controller.onCleanTurnCompleted("chat-a", "turn-1")
        assertEquals("first", first?.text)
        assertEquals(listOf("second", "third"), controller.stateFor("chat-a").value.items.map { it.text })

        // Same completion token must never dispatch a second prompt.
        assertNull(controller.onCleanTurnCompleted("chat-a", "turn-1"))
        assertEquals(listOf("second", "third"), controller.stateFor("chat-a").value.items.map { it.text })

        val second = controller.onCleanTurnCompleted("chat-a", "turn-2")
        assertEquals("second", second?.text)
        assertEquals(listOf("third"), controller.stateFor("chat-a").value.items.map { it.text })
    }

    @Test
    fun turnDoneThenDoneDispatchesExactlyOnce() = runBlocking {
        val dispatched = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val runner = cleanRunner { handle, _, onEvent ->
            onEvent(AgentEvent.Token("done", turnId = handle.activeTurnId))
            onEvent(AgentEvent.TurnDone(turnId = handle.activeTurnId, status = "completed"))
            onEvent(AgentEvent.Done(turnId = handle.activeTurnId, shadowGitRef = ""))
            // A stray duplicate late completion for the same turn must be ignored.
            onEvent(AgentEvent.TurnDone(turnId = handle.activeTurnId, status = "completed"))
            onEvent(AgentEvent.Done(turnId = handle.activeTurnId, shadowGitRef = ""))
        }
        val manager = SessionExecutionManager(
            persistence = fakePersistence(),
            turnRunner = runner,
            callbacks = fakeCallbacks(),
            dispatchQueuedPrompt = { chatId, item ->
                dispatched += chatId to item.text
                true
            }
        )
        manager.enqueueQueuedPrompt("chat-once", "queued-head")
        manager.enqueueQueuedPrompt("chat-once", "queued-second")

        val handle = manager.startSession(startRequest("chat-once"), isExistingConversation = false)
        handle.job?.join()

        assertEquals(listOf("chat-once" to "queued-head"), dispatched)
        assertEquals(listOf("queued-second"), manager.promptQueueState("chat-once").value.items.map { it.text })
        assertFalse(manager.promptQueueState("chat-once").value.isPaused)
    }

    @Test
    fun stopPausesQueueAndLateCompletionCannotDispatch() = runBlocking {
        val dispatched = java.util.Collections.synchronizedList(mutableListOf<String>())
        val controller = PromptQueueController()
        controller.enqueue("chat-stop", "queued")
        controller.pauseForTurn("chat-stop", "turn-stop")
        assertNull(controller.onCleanTurnCompleted("chat-stop", "turn-stop"))
        assertTrue(controller.stateFor("chat-stop").value.isPaused)
        assertEquals(listOf("queued"), controller.stateFor("chat-stop").value.items.map { it.text })

        val started = CompletableDeferred<Unit>()
        val allowLate = CompletableDeferred<Unit>()
        val runner = cleanRunner { handle, _, onEvent ->
            started.complete(Unit)
            onEvent(AgentEvent.Token("partial", turnId = handle.activeTurnId))
            // Simulate a late completion event arriving after Stop.
            allowLate.await()
            onEvent(AgentEvent.Done(turnId = handle.activeTurnId, shadowGitRef = ""))
        }
        val manager = SessionExecutionManager(
            persistence = fakePersistence(),
            turnRunner = runner,
            callbacks = fakeCallbacks(),
            dispatchQueuedPrompt = { _, item ->
                dispatched += item.text
                true
            }
        )
        manager.enqueueQueuedPrompt("chat-stop", "queued-manager")
        val handle = manager.startSession(startRequest("chat-stop"), isExistingConversation = false)
        started.await()
        manager.hardCancelSession("chat-stop")
        allowLate.complete(Unit)
        handle.job?.join()

        assertTrue(manager.promptQueueState("chat-stop").value.isPaused)
        assertEquals(listOf("queued-manager"), manager.promptQueueState("chat-stop").value.items.map { it.text })
        assertTrue(dispatched.isEmpty())
    }

    @Test
    fun errorPausesQueueAndNeverDispatchesNext() = runBlocking {
        val dispatched = java.util.Collections.synchronizedList(mutableListOf<String>())
        val runner = cleanRunner { handle, _, onEvent ->
            onEvent(AgentEvent.Token("starting", turnId = handle.activeTurnId))
            onEvent(AgentEvent.Error("runner failed"))
            onEvent(AgentEvent.TurnDone(turnId = handle.activeTurnId, status = "failed"))
        }
        val manager = SessionExecutionManager(
            persistence = fakePersistence(),
            turnRunner = runner,
            callbacks = fakeCallbacks(),
            dispatchQueuedPrompt = { _, item ->
                dispatched += item.text
                true
            }
        )
        manager.enqueueQueuedPrompt("chat-error", "should-wait")
        val handle = manager.startSession(startRequest("chat-error"), isExistingConversation = false)
        handle.job?.join()

        assertTrue(manager.promptQueueState("chat-error").value.isPaused)
        assertEquals(listOf("should-wait"), manager.promptQueueState("chat-error").value.items.map { it.text })
        assertTrue(dispatched.isEmpty())
    }

    @Test
    fun pendingApprovalAndInterviewBlockSending() {
        val controller = PromptQueueController()
        controller.enqueue("chat-approval", "after-approval")
        // Permission approval pending / finished turn waiting for input: canDispatch=false.
        assertNull(controller.onCleanTurnCompleted("chat-approval", "turn-approval", canDispatch = false))
        assertTrue(controller.stateFor("chat-approval").value.isPaused)
        assertEquals(listOf("after-approval"), controller.stateFor("chat-approval").value.items.map { it.text })
        // Both automatic and manual Send next are blocked while the gate is closed.
        assertNull(
            controller.takeNextForManualSend(
                threadId = "chat-approval",
                isIdle = true,
                canDispatch = false
            )
        )
        assertEquals(listOf("after-approval"), controller.stateFor("chat-approval").value.items.map { it.text })
        // After the interview/approval gate clears, Send next dispatches head and resumes FIFO.
        val sent = controller.takeNextForManualSend(
            threadId = "chat-approval",
            isIdle = true,
            canDispatch = true
        )
        assertEquals("after-approval", sent?.text)
        assertFalse(controller.stateFor("chat-approval").value.isPaused)
        assertTrue(controller.stateFor("chat-approval").value.items.isEmpty())

        // Send next is also blocked while a turn is still running (not idle).
        controller.enqueue("chat-busy", "later")
        controller.pause("chat-busy")
        assertNull(controller.takeNextForManualSend("chat-busy", isIdle = false, canDispatch = true))
        assertEquals(listOf("later"), controller.stateFor("chat-busy").value.items.map { it.text })
        assertTrue(controller.stateFor("chat-busy").value.isPaused)
    }

    @Test
    fun interviewGateBlocksAutomaticDispatchAndSendNextResumes() = runBlocking {
        val dispatched = java.util.Collections.synchronizedList(mutableListOf<String>())
        val sentNext = CompletableDeferred<String>()
        val interviewOpen = java.util.concurrent.atomic.AtomicBoolean(true)
        val runner = cleanRunner { handle, _, onEvent ->
            onEvent(AgentEvent.Token("question", turnId = handle.activeTurnId))
            onEvent(AgentEvent.TurnDone(turnId = handle.activeTurnId, status = "completed"))
            onEvent(AgentEvent.Done(turnId = handle.activeTurnId, shadowGitRef = ""))
        }
        val manager = SessionExecutionManager(
            persistence = fakePersistence(),
            turnRunner = runner,
            callbacks = fakeCallbacks(),
            queueDispatchAllowed = { !interviewOpen.get() },
            dispatchQueuedPrompt = { _, item ->
                dispatched += item.text
                if (!sentNext.isCompleted) sentNext.complete(item.text)
                true
            }
        )
        manager.enqueueQueuedPrompt("chat-interview", "queued-1")
        manager.enqueueQueuedPrompt("chat-interview", "queued-2")
        val handle = manager.startSession(startRequest("chat-interview"), isExistingConversation = false)
        handle.job?.join()

        assertTrue(manager.promptQueueState("chat-interview").value.isPaused)
        assertEquals(listOf("queued-1", "queued-2"), manager.promptQueueState("chat-interview").value.items.map { it.text })
        assertTrue(dispatched.isEmpty())

        // User dismisses the interview sheet, then taps Send next.
        interviewOpen.set(false)
        manager.requestSendNextQueuedPrompt("chat-interview")
        assertEquals("queued-1", withTimeout(3_000L) { sentNext.await() })
        assertEquals(listOf("queued-1"), dispatched)
        assertEquals(listOf("queued-2"), manager.promptQueueState("chat-interview").value.items.map { it.text })
        assertFalse(manager.promptQueueState("chat-interview").value.isPaused)
    }

    @Test
    fun manualMessageWhilePausedSendsNormallyAndQueueStaysPaused() = runBlocking {
        val dispatched = java.util.Collections.synchronizedList(mutableListOf<String>())
        val runner = cleanRunner { handle, _, onEvent ->
            onEvent(AgentEvent.Token("manual reply", turnId = handle.activeTurnId))
            onEvent(AgentEvent.TurnDone(turnId = handle.activeTurnId, status = "completed"))
            onEvent(AgentEvent.Done(turnId = handle.activeTurnId, shadowGitRef = ""))
        }
        val manager = SessionExecutionManager(
            persistence = fakePersistence(),
            turnRunner = runner,
            callbacks = fakeCallbacks(),
            dispatchQueuedPrompt = { _, item ->
                dispatched += item.text
                true
            }
        )
        manager.enqueueQueuedPrompt("chat-manual", "queued-paused")
        manager.pausePromptQueue("chat-manual")
        assertTrue(manager.promptQueueState("chat-manual").value.isPaused)

        val handle = manager.startSession(startRequest("chat-manual"), isExistingConversation = false)
        handle.job?.join()

        assertTrue(manager.promptQueueState("chat-manual").value.isPaused)
        assertEquals(listOf("queued-paused"), manager.promptQueueState("chat-manual").value.items.map { it.text })
        assertTrue(dispatched.isEmpty())
        assertEquals("manual reply", handle.messages.value.lastOrNull { it.role == "assistant" }?.content)
    }

    @Test
    fun threadIsolationAndDeleteClearOnlyTargetThread() {
        val controller = PromptQueueController()
        val flowA = controller.stateFor("chat-a")
        val flowB = controller.stateFor("chat-b")
        assertTrue(flowA === controller.stateFor("chat-a"))
        controller.enqueue("chat-a", "A1")
        controller.enqueue("chat-b", "B1")
        controller.enqueue("chat-b", "B2")

        val aHead = controller.onCleanTurnCompleted("chat-a", "turn-a1")
        assertEquals("A1", aHead?.text)
        assertTrue(flowA.value.items.isEmpty())
        assertEquals(listOf("B1", "B2"), flowB.value.items.map { it.text })

        controller.enqueue("chat-a", "A2")
        assertEquals(listOf("A2"), flowA.value.items.map { it.text })
        assertEquals(listOf("B1", "B2"), flowB.value.items.map { it.text })

        controller.deleteThread("chat-b")
        assertTrue(flowB.value.items.isEmpty())
        assertFalse(flowB.value.isPaused)
        assertEquals(listOf("A2"), flowA.value.items.map { it.text })
    }

    @Test
    fun removeAndEditPreserveRemainingOrder() {
        val controller = PromptQueueController()
        controller.enqueue("chat-order", "one")
        controller.enqueue("chat-order", "two")
        controller.enqueue("chat-order", "three")
        controller.enqueue("chat-order", "four")

        val removed = controller.remove("chat-order", controller.stateFor("chat-order").value.items[1].id)
        assertEquals("two", removed?.text)
        assertEquals(listOf("one", "three", "four"), controller.stateFor("chat-order").value.items.map { it.text })

        val editId = controller.stateFor("chat-order").value.items[1].id
        val popped = controller.popForEdit("chat-order", editId)
        assertEquals("three", popped?.text)
        assertEquals(listOf("one", "four"), controller.stateFor("chat-order").value.items.map { it.text })

        val again = controller.popForEdit("chat-order", controller.stateFor("chat-order").value.items[0].id)
        assertEquals("one", again?.text)
        assertEquals(listOf("four"), controller.stateFor("chat-order").value.items.map { it.text })
        assertNull(controller.popForEdit("chat-order", "missing-id"))

        // Sticky pause survives emptying the queue via remove/edit and applies to new items.
        controller.pause("chat-order")
        val lastId = controller.stateFor("chat-order").value.items.single().id
        controller.remove("chat-order", lastId)
        assertTrue(controller.stateFor("chat-order").value.items.isEmpty())
        assertTrue(controller.stateFor("chat-order").value.isPaused)
        controller.enqueue("chat-order", "five")
        assertTrue(controller.stateFor("chat-order").value.isPaused)
        assertNull(controller.onCleanTurnCompleted("chat-order", "turn-next"))
    }

    @Test
    fun failedDispatchRestoresHeadAndStaysPausedUntilSendNext() = runBlocking {
        val attempts = java.util.Collections.synchronizedList(mutableListOf<String>())
        val allowDispatch = java.util.concurrent.atomic.AtomicBoolean(false)
        val sentNext = CompletableDeferred<String>()
        val runner = cleanRunner { handle, _, onEvent ->
            onEvent(AgentEvent.Token("done", turnId = handle.activeTurnId))
            onEvent(AgentEvent.TurnDone(turnId = handle.activeTurnId, status = "completed"))
            onEvent(AgentEvent.Done(turnId = handle.activeTurnId, shadowGitRef = ""))
        }
        val manager = SessionExecutionManager(
            persistence = fakePersistence(),
            turnRunner = runner,
            callbacks = fakeCallbacks(),
            dispatchQueuedPrompt = { _, item ->
                attempts += item.text
                val ok = allowDispatch.get()
                if (ok && !sentNext.isCompleted) sentNext.complete(item.text)
                ok
            }
        )
        manager.enqueueQueuedPrompt("chat-restore", "head")
        manager.enqueueQueuedPrompt("chat-restore", "tail")
        val handle = manager.startSession(startRequest("chat-restore"), isExistingConversation = false)
        handle.job?.join()

        // Synchronous dispatch failed: head is restored first and the queue stays paused.
        assertEquals(listOf("head"), attempts)
        assertTrue(manager.promptQueueState("chat-restore").value.isPaused)
        assertEquals(
            listOf("head", "tail"),
            manager.promptQueueState("chat-restore").value.items.map { it.text }
        )

        // Manual Send next retries head, resumes FIFO, and leaves tail queued.
        allowDispatch.set(true)
        manager.requestSendNextQueuedPrompt("chat-restore")
        assertEquals("head", withTimeout(3_000L) { sentNext.await() })
        assertEquals(listOf("head", "head"), attempts)
        assertFalse(manager.promptQueueState("chat-restore").value.isPaused)
        assertEquals(listOf("tail"), manager.promptQueueState("chat-restore").value.items.map { it.text })
    }

    @Test
    fun blankAndOverCapItemsAreRejected() {
        val controller = PromptQueueController()
        assertTrue(controller.enqueue("chat-cap", "") is QueueEnqueueResult.RejectedEmpty)
        assertTrue(controller.enqueue("chat-cap", "   \n\t") is QueueEnqueueResult.RejectedEmpty)
        assertTrue(controller.enqueue("", "non-empty") is QueueEnqueueResult.RejectedEmpty)

        for (i in 1..10) {
            val result = controller.enqueue("chat-cap", "prompt-$i")
            assertTrue("prompt-$i should enqueue", result is QueueEnqueueResult.Enqueued)
        }
        val overflow = controller.enqueue("chat-cap", "prompt-11")
        assertEquals(QueueEnqueueResult.RejectedFull, overflow)
        assertEquals(10, controller.stateFor("chat-cap").value.count)
        assertEquals("prompt-1", controller.stateFor("chat-cap").value.items.first().text)

        // Queue state remains isolated for other threads.
        assertTrue(controller.enqueue("chat-other", "ok") is QueueEnqueueResult.Enqueued)
    }

    @Test
    fun queuedItemCapturesAttachmentsAndPastedBlocksForExactPayload() {
        val controller = PromptQueueController()
        val attachment = ChatAttachment(
            id = "att-1",
            displayName = "spec.txt",
            guestPath = "/root/workspace/spec.txt",
            isImage = false,
            hostPath = "/data/spec.txt"
        )
        val pasted = PastedPromptBlock(id = "paste-1", content = "line one\nline two")
        val result = controller.enqueue(
            threadId = "chat-payload",
            text = "caption",
            attachments = listOf(attachment),
            pastedBlocks = listOf(pasted)
        )
        assertTrue(result is QueueEnqueueResult.Enqueued)
        val head = controller.onCleanTurnCompleted("chat-payload", "turn-1")
        assertNotNull(head)
        assertEquals("caption", head?.text)
        assertEquals(listOf(attachment), head?.attachments)
        assertEquals(listOf(pasted), head?.pastedBlocks)
    }

    @Test
    fun composerActionButtonLogicHandlesIdleRunningAndPayloadStates() {
        assertEquals(ComposerActionMode.SEND_IDLE, ComposerActionButtonLogic.resolveMode(isRunningOrHandoff = false, hasPayload = false))
        assertEquals(ComposerActionMode.SEND_IDLE, ComposerActionButtonLogic.resolveMode(isRunningOrHandoff = false, hasPayload = true))
        assertEquals(ComposerActionMode.STOP, ComposerActionButtonLogic.resolveMode(isRunningOrHandoff = true, hasPayload = false))
        assertEquals(ComposerActionMode.SEND_QUEUE, ComposerActionButtonLogic.resolveMode(isRunningOrHandoff = true, hasPayload = true))
    }

    @Test
    fun stopTapGuardBlocksAccidentalStopFor500MsAfterEnqueueSend() {
        val guard = ComposerActionButtonLogic.StopTapGuard(guardMs = 500L)
        assertTrue(guard.allowStopTap(1_000L))
        guard.recordEnqueueSend(2_000L)
        assertFalse(guard.allowStopTap(2_000L))
        assertFalse(guard.allowStopTap(2_250L))
        assertFalse(guard.allowStopTap(2_499L))
        assertTrue(guard.allowStopTap(2_500L))
        assertTrue(guard.allowStopTap(3_000L))
    }

    @Test
    fun timelineMergerUsesSingleStableKeyAcrossPromotionWithZeroGapAndNoDuplicate() {
        val u1 = ChatMessage("u1", "c1", "user", "first", createdAt = 1L)
        val a1 = ChatMessage("a1", "c1", "assistant", "reply 1", createdAt = 2L)
        val q1 = QueuedPrompt(id = "q-stable-1", text = "second")
        val q2 = QueuedPrompt(id = "q-stable-2", text = "third")

        // 1. Before dispatch: queued items sit below active response in FIFO order.
        val before = PromptQueueTimelineMerger.merge(
            messages = listOf(u1, a1),
            queueItems = listOf(q1, q2),
            promotingItem = null
        )
        assertEquals(listOf("u1", "a1", "q-stable-1", "q-stable-2"), before.map { it.stableKey })
        assertTrue(before[2] is ChatTimelineItem.QueuedItem && (before[2] as ChatTimelineItem.QueuedItem).isHead)
        assertFalse((before[3] as ChatTimelineItem.QueuedItem).isHead)

        // 2. Mid-handoff: q1 popped from queueItems, still in promotingItem -> 1 copy, same key.
        val during = PromptQueueTimelineMerger.merge(
            messages = listOf(u1, a1),
            queueItems = listOf(q2),
            promotingItem = q1
        )
        assertEquals(listOf("u1", "a1", "q-stable-1", "q-stable-2"), during.map { it.stableKey })
        assertEquals(1, during.count { it.stableKey == "q-stable-1" })
        assertTrue((during[2] as ChatTimelineItem.QueuedItem).isPromoting)

        // 3. Message inserted with item.id while promotingItem has not yet cleared -> still 1 copy, same key.
        val u2 = ChatMessage(id = "q-stable-1", conversationId = "c1", role = "user", content = "second", createdAt = 3L)
        val a2 = ChatMessage(id = "a2", conversationId = "c1", role = "assistant", content = "", createdAt = 4L)
        val overlap = PromptQueueTimelineMerger.merge(
            messages = listOf(u1, a1, u2, a2),
            queueItems = listOf(q2),
            promotingItem = q1
        )
        assertEquals(listOf("u1", "a1", "q-stable-1", "a2", "q-stable-2"), overlap.map { it.stableKey })
        assertEquals(1, overlap.count { it.stableKey == "q-stable-1" })
        assertTrue(overlap[2] is ChatTimelineItem.MessageItem)

        // 4. After promotion clears: manual message while paused sits above queued items.
        val manual = ChatMessage("m1", "c1", "user", "urgent manual", createdAt = 5L)
        val after = PromptQueueTimelineMerger.merge(
            messages = listOf(u1, a1, u2, a2, manual),
            queueItems = listOf(q2),
            promotingItem = null
        )
        assertEquals(listOf("u1", "a1", "q-stable-1", "a2", "m1", "q-stable-2"), after.map { it.stableKey })
        assertTrue((after.last() as ChatTimelineItem.QueuedItem).isHead)
    }

    @Test
    fun editQueuedPromptAppendsToExistingDraftAndPreservesBothAttachments() {
        val draftAtt = ChatAttachment("d1", "draft.txt", "/root/draft.txt", false, hostPath = "/tmp/draft.txt")
        val queuedAtt = ChatAttachment("q1", "queued.txt", "/root/queued.txt", false, hostPath = "/tmp/queued.txt")
        val draftPaste = PastedPromptBlock("pd1", "existing pasted")
        val queuedPaste = PastedPromptBlock("pq1", "queued pasted")
        val queued = QueuedPrompt("item-1", "follow up", listOf(queuedAtt), listOf(queuedPaste))

        val merged = QueuedPromptEditMerger.mergeIntoDraft(
            existingDraft = "current draft",
            existingAttachments = listOf(draftAtt),
            existingPastedBlocks = listOf(draftPaste),
            queued = queued
        )
        assertTrue(merged.hadExistingDraft)
        assertEquals("current draft\n\nfollow up", merged.text)
        assertEquals(listOf(draftAtt, queuedAtt), merged.attachments)
        assertEquals(listOf(draftPaste, queuedPaste), merged.pastedBlocks)
    }

    @Test
    fun menuActionsOnAlreadyDispatchedItemAreSafeNoOps() {
        val controller = PromptQueueController()
        val first = (controller.enqueue("chat-race", "head") as QueueEnqueueResult.Enqueued).item
        controller.enqueue("chat-race", "second")

        // Item dispatched while menu was open.
        val dispatched = controller.onCleanTurnCompleted("chat-race", "turn-1")
        assertEquals(first.id, dispatched?.id)

        // Late Edit, Remove, and Send next on the already-dispatched item do nothing.
        assertNull(controller.popForEdit("chat-race", first.id))
        assertNull(controller.remove("chat-race", first.id))
        assertNull(controller.takeNextForManualSend("chat-race", isIdle = true, canDispatch = true))
        assertEquals(listOf("second"), controller.stateFor("chat-race").value.items.map { it.text })
    }

    @Test
    fun sessionManagerPreservesQueuedIdAndExposesPromotingDuringHandoff() = runBlocking {
        val promotionObserved = CompletableDeferred<String>()
        val allowDispatchFinish = CompletableDeferred<Unit>()
        var promotedMsgId = ""
        lateinit var manager: SessionExecutionManager
        val runner = cleanRunner { handle, _, onEvent ->
            onEvent(AgentEvent.Token("done", turnId = handle.activeTurnId))
            onEvent(AgentEvent.TurnDone(turnId = handle.activeTurnId, status = "completed"))
            onEvent(AgentEvent.Done(turnId = handle.activeTurnId, shadowGitRef = ""))
        }
        manager = SessionExecutionManager(
            persistence = fakePersistence(),
            turnRunner = runner,
            callbacks = fakeCallbacks(),
            dispatchQueuedPrompt = { chatId, item ->
                val activePromoting = manager.promotingQueuedPrompt(chatId).value
                if (activePromoting != null && !promotionObserved.isCompleted) {
                    promotionObserved.complete(activePromoting.id)
                }
                allowDispatchFinish.await()
                val nextHandle = manager.startSession(
                    SessionTurnRequest(
                        chatId = chatId,
                        title = "Queue Test",
                        agentId = AgentId.AGY,
                        workspacePath = "/root/chats/$chatId",
                        sessionMode = SessionMode.CHAT,
                        promptText = item.text,
                        visibleUserText = item.text,
                        userMessageId = item.id
                    ),
                    isExistingConversation = true
                )
                promotedMsgId = nextHandle.messages.value.firstOrNull { it.role == "user" }?.id.orEmpty()
                true
            }
        )
        val queued = (manager.enqueueQueuedPrompt("chat-handoff", "promoted") as QueueEnqueueResult.Enqueued).item
        val firstHandle = manager.startSession(startRequest("chat-handoff"), isExistingConversation = false)
        assertEquals(queued.id, withTimeout(3_000L) { promotionObserved.await() })
        allowDispatchFinish.complete(Unit)
        firstHandle.job?.join()
        // Wait briefly for the promoted turn's runner job to finish clearing promoting state.
        withTimeout(3_000L) {
            while (manager.promotingQueuedPrompt("chat-handoff").value != null) {
                kotlinx.coroutines.delay(10L)
            }
        }
        assertEquals(queued.id, promotedMsgId)
        assertNull(manager.promotingQueuedPrompt("chat-handoff").value)
        assertTrue(manager.promptQueueState("chat-handoff").value.items.isEmpty())
    }

    @Test
    fun timelineOrderBeforeContentPlacesQueuedAboveStatusRowAtBottom() {
        val hUser = ChatMessage("u0", "c1", "user", "earlier", createdAt = 1L)
        val hAsst = ChatMessage("a0", "c1", "assistant", "earlier reply", createdAt = 2L)
        val u1 = ChatMessage("u1", "c1", "user", "turn 1", createdAt = 3L)
        val a1Empty = ChatMessage("a1", "c1", "assistant", "", createdAt = 4L)
        val q1 = QueuedPrompt("q1", "follow up 1")
        val q2 = QueuedPrompt("q2", "follow up 2")

        val items = PromptQueueTimelineMerger.merge(
            messages = listOf(hUser, hAsst, u1, a1Empty),
            queueItems = listOf(q1, q2),
            activeTurnId = "u1",
            isActiveTurnRunning = true,
            hasActiveTurnContent = false
        )
        assertEquals(listOf("u0", "a0", "u1", "q1", "q2", "status-u1"), items.map { it.stableKey })
        assertTrue(items.last() is ChatTimelineItem.StatusRowItem)
        assertEquals(0, PromptQueueTimelineMerger.trailingQueuedCount(items))
        // List end (bottom spacer = items.size + 1) when status row sits at bottom.
        assertEquals(items.size + 1, PromptQueueTimelineMerger.activeScrollTargetIndex(items))
    }

    @Test
    fun timelineOrderAfterReplyTextPlacesContentAndStatusAboveQueued() {
        val hUser = ChatMessage("u0", "c1", "user", "earlier", createdAt = 1L)
        val hAsst = ChatMessage("a0", "c1", "assistant", "earlier reply", createdAt = 2L)
        val u1 = ChatMessage("u1", "c1", "user", "turn 1", createdAt = 3L)
        val a1Text = ChatMessage("a1", "c1", "assistant", "partial reply", createdAt = 4L)
        val q1 = QueuedPrompt("q1", "follow up 1")
        val q2 = QueuedPrompt("q2", "follow up 2")

        val items = PromptQueueTimelineMerger.merge(
            messages = listOf(hUser, hAsst, u1, a1Text),
            queueItems = listOf(q1, q2),
            activeTurnId = "u1",
            isActiveTurnRunning = true,
            hasActiveTurnContent = true
        )
        assertEquals(listOf("u0", "a0", "u1", "a1", "status-u1", "q1", "q2"), items.map { it.stableKey })
        assertEquals(2, PromptQueueTimelineMerger.trailingQueuedCount(items))
        // Scroll target stops at status row (1-based LazyColumn index = 4 + 1 = 5), never past queued items.
        assertEquals(5, PromptQueueTimelineMerger.activeScrollTargetIndex(items))
    }

    @Test
    fun timelineOrderAfterToolOrApprovalCardWithoutTextCountsAsContent() {
        val u1 = ChatMessage("u1", "c1", "user", "run build", createdAt = 1L)
        val a1Blank = ChatMessage("a1", "c1", "assistant", "", createdAt = 2L)
        val q1 = QueuedPrompt("q1", "next prompt")

        val treeWithCommand = TaskExecutionTreeState(
            chatId = "c1",
            messageId = "a1",
            status = TaskRunStatus.RUNNING,
            entries = listOf(
                ExecutionTimelineEntry.Command(
                    CommandRunRecord(id = "cmd-1", command = "ls -la", isRunning = true)
                )
            )
        )
        assertTrue(ActiveTurnContentPolicy.hasTaskTreeContent(treeWithCommand))
        val withTool = PromptQueueTimelineMerger.merge(
            messages = listOf(u1, a1Blank),
            queueItems = listOf(q1),
            activeTurnId = "u1",
            isActiveTurnRunning = true,
            hasActiveTurnContent = ActiveTurnContentPolicy.evaluateRaw(
                displayContent = "",
                hasTaskExecutionContent = ActiveTurnContentPolicy.hasTaskTreeContent(treeWithCommand)
            )
        )
        assertEquals(listOf("u1", "a1", "status-u1", "q1"), withTool.map { it.stableKey })
        assertEquals(3, PromptQueueTimelineMerger.activeScrollTargetIndex(withTool))

        // Approval card with blank text and no assistant body yet still sits under the prompt that caused it.
        val withApproval = PromptQueueTimelineMerger.merge(
            messages = listOf(u1, a1Blank),
            queueItems = listOf(q1),
            activeTurnId = "u1",
            isActiveTurnRunning = true,
            hasActiveTurnContent = false,
            hasPendingApproval = true,
            hasVisibleActiveAssistantBody = false
        )
        assertEquals(listOf("u1", "approval-u1", "status-u1", "q1"), withApproval.map { it.stableKey })
        assertEquals(3, PromptQueueTimelineMerger.activeScrollTargetIndex(withApproval))

        // Even if not running, an approval card still stays visible and becomes the scroll target.
        val approvalPaused = PromptQueueTimelineMerger.merge(
            messages = listOf(u1, a1Blank),
            queueItems = listOf(q1),
            activeTurnId = "u1",
            isActiveTurnRunning = false,
            hasActiveTurnContent = true,
            hasPendingApproval = true,
            hasVisibleActiveAssistantBody = false
        )
        assertEquals(listOf("u1", "a1", "approval-u1", "q1"), approvalPaused.map { it.stableKey })
        assertEquals(3, PromptQueueTimelineMerger.activeScrollTargetIndex(approvalPaused))
    }

    @Test
    fun turnContentLatchStaysTrueWhenTextPausesAndIgnoresThoughtAndStatus() {
        val thoughtOnlyTree = TaskExecutionTreeState(
            chatId = "c1",
            messageId = "a1",
            status = TaskRunStatus.RUNNING,
            thought = ThoughtRecord(text = "Planning next edit"),
            liveStatusText = "Thinking..."
        )
        assertFalse(ActiveTurnContentPolicy.hasTaskTreeContent(thoughtOnlyTree))
        assertFalse(ActiveTurnContentPolicy.evaluateRaw(displayContent = "   "))

        val latch = TurnContentLatch()
        assertFalse(latch.resolveAndLatch("u1", rawHasContent = false))
        assertTrue(latch.resolveAndLatch("u1", rawHasContent = true))
        // Text goes blank between tools -> stays latched true for u1.
        assertTrue(latch.resolveAndLatch("u1", rawHasContent = false))
        // Next turn starts unlatched.
        assertFalse(latch.resolveAndLatch("u2", rawHasContent = false))
        assertFalse(latch.isLatched("u2"))
    }

    @Test
    fun promotionKeepsSameUserKeyAndStatusKeyWithZeroDuplicates() {
        val u1 = ChatMessage("u1", "c1", "user", "first", createdAt = 1L)
        val a1 = ChatMessage("a1", "c1", "assistant", "reply 1", createdAt = 2L)
        val q1 = QueuedPrompt("q-next", "second")
        val q2 = QueuedPrompt("q-later", "third")

        // Turn 1 finished, q1 promoting (not yet inserted in messages).
        val handoff = PromptQueueTimelineMerger.merge(
            messages = listOf(u1, a1),
            queueItems = listOf(q2),
            promotingItem = q1,
            activeTurnId = q1.id,
            isActiveTurnRunning = true,
            hasActiveTurnContent = false
        )
        assertEquals(listOf("u1", "a1", "q-next", "q-later", "status-q-next"), handoff.map { it.stableKey })
        assertEquals(1, handoff.count { it.stableKey == "q-next" })
        assertTrue((handoff[2] as ChatTimelineItem.QueuedItem).isPromoting)

        // q1 inserted as MessageItem and empty a2 created -> same keys, no duplicates, no blank gap.
        val u2 = ChatMessage("q-next", "c1", "user", "second", createdAt = 3L)
        val a2Empty = ChatMessage("a2", "c1", "assistant", "", createdAt = 4L)
        val started = PromptQueueTimelineMerger.merge(
            messages = listOf(u1, a1, u2, a2Empty),
            queueItems = listOf(q2),
            promotingItem = q1,
            activeTurnId = q1.id,
            isActiveTurnRunning = true,
            hasActiveTurnContent = false
        )
        assertEquals(listOf("u1", "a1", "q-next", "q-later", "status-q-next"), started.map { it.stableKey })
        assertEquals(1, started.count { it.stableKey == "q-next" })
        assertTrue(started[2] is ChatTimelineItem.MessageItem)

        // Turn 2 emits reply -> content and same status key move above q2.
        val a2Text = a2Empty.copy(content = "reply 2")
        val streaming = PromptQueueTimelineMerger.merge(
            messages = listOf(u1, a1, u2, a2Text),
            queueItems = listOf(q2),
            promotingItem = null,
            activeTurnId = q1.id,
            isActiveTurnRunning = true,
            hasActiveTurnContent = true
        )
        assertEquals(listOf("u1", "a1", "q-next", "a2", "status-q-next", "q-later"), streaming.map { it.stableKey })
        assertEquals(1, streaming.count { it.stableKey == "q-next" })
    }

    @Test
    fun stoppedAndErrorClearStatusRowAndPreserveContentWithOwnTurn() {
        val u1 = ChatMessage("u1", "c1", "user", "build", createdAt = 1L)
        val a1Partial = ChatMessage("a1", "c1", "assistant", "partial output", createdAt = 2L)
        val q1 = QueuedPrompt("q1", "queued after stop")

        val stopped = PromptQueueTimelineMerger.merge(
            messages = listOf(u1, a1Partial),
            queueItems = listOf(q1),
            activeTurnId = "u1",
            isActiveTurnRunning = false,
            hasActiveTurnContent = true
        )
        assertEquals(listOf("u1", "a1", "q1"), stopped.map { it.stableKey })
        assertTrue(stopped.none { it is ChatTimelineItem.StatusRowItem })

        // Even when stopped before any text arrived, empty/terminal message stays with its turn and status row clears.
        val a1Empty = ChatMessage("a1", "c1", "assistant", "", createdAt = 2L)
        val failedBeforeText = PromptQueueTimelineMerger.merge(
            messages = listOf(u1, a1Empty),
            queueItems = listOf(q1),
            activeTurnId = "u1",
            isActiveTurnRunning = false,
            hasActiveTurnContent = false
        )
        assertEquals(listOf("u1", "a1", "q1"), failedBeforeText.map { it.stableKey })
        assertTrue(failedBeforeText.none { it is ChatTimelineItem.StatusRowItem })
    }

    @Test
    fun emptyQueueOrderRemainsUnchanged() {
        val u1 = ChatMessage("u1", "c1", "user", "hello", createdAt = 1L)
        val a1 = ChatMessage("a1", "c1", "assistant", "hi", createdAt = 2L)
        val u2 = ChatMessage("u2", "c1", "user", "bye", createdAt = 3L)
        val a2 = ChatMessage("a2", "c1", "assistant", "see ya", createdAt = 4L)

        val merged = PromptQueueTimelineMerger.merge(
            messages = listOf(u1, a1, u2, a2),
            queueItems = emptyList(),
            promotingItem = null,
            activeTurnId = "u2",
            isActiveTurnRunning = false,
            hasActiveTurnContent = true
        )
        assertEquals(listOf("u1", "a1", "u2", "a2"), merged.map { it.stableKey })
        assertTrue(merged.all { it is ChatTimelineItem.MessageItem })
        assertEquals(0, PromptQueueTimelineMerger.trailingQueuedCount(merged))
        assertEquals(merged.size + 1, PromptQueueTimelineMerger.activeScrollTargetIndex(merged))
    }
}
