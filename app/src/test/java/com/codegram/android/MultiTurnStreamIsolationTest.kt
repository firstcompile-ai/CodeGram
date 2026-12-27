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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MultiTurnStreamIsolationTest {

    @Test
    fun turn2StartsStrictlyWithNewTextAndDropsLateTurn1Tokens() = runBlocking {
        val messagesLock = Any()
        val messages = mutableListOf<ChatMessage>()
        val persistence = object : SessionPersistence {
            override suspend fun ensureConversation(conv: Conversation, isExisting: Boolean) {}
            override suspend fun upsertMessage(message: ChatMessage) {
                synchronized(messagesLock) {
                    messages.removeAll { it.id == message.id }
                    messages += message
                }
            }
            override suspend fun listMessages(chatId: String): List<ChatMessage> =
                synchronized(messagesLock) {
                    messages.filter { it.conversationId == chatId }
                }
            override suspend fun updateCliSessionId(chatId: String, cliSessionId: String) {}
            override suspend fun recordUsage(chatId: String, event: AgentEvent.Usage) {}
            override suspend fun upsertTaskExecutionTree(tree: TaskExecutionTreeState) {}
            override suspend fun saveInterruptedCheckpoint(checkpoint: InterruptedCheckpoint) {}
            override suspend fun getInterruptedCheckpoint(chatId: String): InterruptedCheckpoint? = null
            override suspend fun clearInterruptedCheckpoint(chatId: String) {}
        }
        val callbacks = object : SessionLifecycleCallbacks {
            override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {}
            override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) {}
            override fun onApprovalNeeded(chatId: String, request: ApprovalRequest) {}
            override fun onToast(message: String) {}
        }

        var turnIndex = 0
        var firstTurnId = ""
        val runner = object : SessionTurnRunner {
            override suspend fun runTurn(
                handle: ActiveSessionHandle,
                request: SessionTurnRequest,
                onEvent: suspend (AgentEvent) -> Unit
            ) {
                turnIndex++
                if (turnIndex == 1) {
                    firstTurnId = handle.activeTurnId
                    onEvent(AgentEvent.Token("Hi! How can I help you today?", turnId = handle.activeTurnId))
                    onEvent(AgentEvent.Done(handle.activeTurnId, ""))
                } else {
                    // Simulate a late/stale chunk from Turn 1 leaking into Turn 2
                    onEvent(AgentEvent.Token("Hi! How can I help you today?", turnId = firstTurnId))
                    onEvent(AgentEvent.Token("Main kaafi saari cheezein kar sakta hoon.", turnId = handle.activeTurnId))
                    onEvent(AgentEvent.Done(handle.activeTurnId, ""))
                }
            }
            override fun stop(chatId: String) {}
            override fun sendApproval(chatId: String, requestId: String, decision: String) {}
        }

        val manager = SessionExecutionManager(persistence, runner, callbacks)

        val h1 = manager.startSession(
            SessionTurnRequest(
                chatId = "chat-iso",
                title = "Iso",
                agentId = AgentId.AGY,
                workspacePath = "/root/chats/chat-iso",
                sessionMode = SessionMode.CHAT,
                promptText = "hi",
                visibleUserText = "hi"
            ),
            isExistingConversation = false
        )
        h1.job?.join()

        val h2 = manager.startSession(
            SessionTurnRequest(
                chatId = "chat-iso",
                title = "Iso",
                agentId = AgentId.AGY,
                workspacePath = "/root/chats/chat-iso",
                sessionMode = SessionMode.CHAT,
                promptText = "kya kar sakte ho",
                visibleUserText = "kya kar sakte ho",
                existingMessages = synchronized(messagesLock) { messages.toList() }
            ),
            isExistingConversation = true
        )
        h2.job?.join()

        val assistants = synchronized(messagesLock) { messages.filter { it.role == "assistant" } }
        assertEquals(2, assistants.size)
        assertEquals("Hi! How can I help you today?", assistants[0].content)
        assertTrue(
            "Turn 2 must start strictly with 'Main' without Turn 1 prefix, got: ${assistants[1].content}",
            assistants[1].content.startsWith("Main")
        )
        assertFalse(assistants[1].content.contains("How can I help you today?"))

        // Verify StdioAgentBridge preserves turn_id on Token events
        val parsed = StdioAgentBridge.parseEventLine("""{"type":"token","text":"hello","turn_id":"t-42"}""")
        assertTrue(parsed is AgentEvent.Token)
        assertEquals("t-42", (parsed as AgentEvent.Token).turnId)

        // Verify ACP client tags tokens with turn_id and clears buffer per turn
        val acpFile = listOf(
            File("src/main/assets/runtime/agy_acp_client.py"),
            File("app/src/main/assets/runtime/agy_acp_client.py")
        ).first { it.exists() }.readText()
        assertTrue(acpFile.contains("self._active_turn_id"))
        assertTrue(acpFile.contains("\"turn_id\": self._active_turn_id"))
        assertTrue(acpFile.contains("self._turn_text_buffer = \"\""))
    }
}
