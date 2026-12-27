package com.codegram.android

import com.codegram.android.data.AgentId
import com.codegram.android.data.ApprovalRequest
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.Conversation
import com.codegram.android.data.InterruptedCheckpoint
import com.codegram.android.data.SessionMode
import com.codegram.android.data.TaskExecutionTreeState
import com.codegram.android.pty.ActiveSessionHandle
import com.codegram.android.pty.AgentEvent
import com.codegram.android.pty.SessionExecutionManager
import com.codegram.android.pty.SessionLifecycleCallbacks
import com.codegram.android.pty.SessionPersistence
import com.codegram.android.pty.SessionTurnRequest
import com.codegram.android.pty.SessionTurnRunner
import com.codegram.android.pty.StdioAgentBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TurnDoneInstantResetTest {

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

    @Test
    fun turnDoneImmediatelyClearsRunningStateBeforeProcessCleanupFinishes() = runBlocking {
        // 1. Verify StdioAgentBridge parses explicit turn_done events
        val parsed = StdioAgentBridge.parseEventLine("""{"type":"turn_done","turn_id":"t-9","status":"completed"}""")
        assertTrue(parsed is AgentEvent.TurnDone)
        assertEquals("t-9", (parsed as AgentEvent.TurnDone).turnId)
        assertEquals("completed", parsed.status)

        // 2. Simulate slow post-turn cleanup (process teardown / shadow-git / usage)
        val allowCleanupFinish = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val runner = object : SessionTurnRunner {
            override suspend fun runTurn(
                handle: ActiveSessionHandle,
                request: SessionTurnRequest,
                onEvent: suspend (AgentEvent) -> Unit
            ) {
                started.complete(Unit)
                onEvent(AgentEvent.Token("All set!", turnId = handle.activeTurnId))
                onEvent(AgentEvent.TurnDone(turnId = handle.activeTurnId, status = "completed"))
                // Deliberately block to prove Stop -> Send resets BEFORE runTurn/process returns
                allowCleanupFinish.await()
                onEvent(AgentEvent.Done(handle.activeTurnId, ""))
            }
            override fun stop(chatId: String) {}
            override fun sendApproval(chatId: String, requestId: String, decision: String) {}
        }

        val manager = SessionExecutionManager(fakePersistence(), runner, fakeCallbacks())
        val handle = manager.startSession(
            SessionTurnRequest(
                chatId = "chat-fast-reset",
                title = "Fast Reset",
                agentId = AgentId.AGY,
                workspacePath = "/root/chats/chat-fast-reset",
                sessionMode = SessionMode.CHAT,
                promptText = "hi",
                visibleUserText = "hi"
            ),
            isExistingConversation = false
        )
        started.await()

        // Wait up to 250ms while allowCleanupFinish is STILL blocked
        var clearedWhileCleanupBlocked = false
        for (i in 0 until 25) {
            if (!handle.isGenerating.value && !handle.isStopping.value && "chat-fast-reset" !in manager.runningChatIds.value) {
                clearedWhileCleanupBlocked = true
                break
            }
            delay(10L)
        }
        assertTrue("turn_done must clear isGenerating/isStopping BEFORE cleanup completes", clearedWhileCleanupBlocked)
        assertFalse(handle.isGenerating.value)
        assertFalse(handle.isStopping.value)
        assertFalse("chat-fast-reset" in manager.runningChatIds.value)

        allowCleanupFinish.complete(Unit)
        handle.job?.join()

        // 3. Verify run_status == completed also clears running state immediately
        val allowCleanup2 = CompletableDeferred<Unit>()
        val runner2 = object : SessionTurnRunner {
            override suspend fun runTurn(
                handle: ActiveSessionHandle,
                request: SessionTurnRequest,
                onEvent: suspend (AgentEvent) -> Unit
            ) {
                onEvent(AgentEvent.Token("Done.", turnId = handle.activeTurnId))
                onEvent(AgentEvent.RunStatus("completed"))
                allowCleanup2.await()
            }
            override fun stop(chatId: String) {}
            override fun sendApproval(chatId: String, requestId: String, decision: String) {}
        }
        val manager2 = SessionExecutionManager(fakePersistence(), runner2, fakeCallbacks())
        val handle2 = manager2.startSession(
            SessionTurnRequest(
                chatId = "chat-fast-status",
                title = "Fast Status",
                agentId = AgentId.AGY,
                workspacePath = "/root/chats/chat-fast-status",
                sessionMode = SessionMode.TASK,
                promptText = "build",
                visibleUserText = "build"
            ),
            isExistingConversation = false
        )
        var clearedOnStatus = false
        for (i in 0 until 25) {
            if (!handle2.isGenerating.value && !handle2.isStopping.value && "chat-fast-status" !in manager2.runningChatIds.value) {
                clearedOnStatus = true
                break
            }
            delay(10L)
        }
        assertTrue("run_status=completed must clear running state immediately", clearedOnStatus)
        allowCleanup2.complete(Unit)
        handle2.job?.join()

        // 4. Verify Python runtime explicitly emits turn_done immediately after session/prompt
        val acpPy = listOf(
            File("src/main/assets/runtime/agy_acp_client.py"),
            File("app/src/main/assets/runtime/agy_acp_client.py")
        ).first { it.exists() }.readText()
        assertTrue(acpPy.contains("\"type\": \"turn_done\""))

        val runnerPy = listOf(
            File("src/main/assets/runtime/agent_stdio_runner.py"),
            File("app/src/main/assets/runtime/agent_stdio_runner.py")
        ).first { it.exists() }.readText()
        assertTrue(runnerPy.contains("\"type\": \"turn_done\""))
    }
}
