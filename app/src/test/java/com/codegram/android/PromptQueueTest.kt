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
import com.codegram.android.pty.SessionExecutionManager
import com.codegram.android.pty.SessionLifecycleCallbacks
import com.codegram.android.pty.SessionPersistence
import com.codegram.android.pty.SessionTurnRequest
import com.codegram.android.pty.SessionTurnRunner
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
}
