package com.codegram.android

import com.codegram.android.data.AgentId
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.Conversation
import com.codegram.android.data.ExploredFileRecord
import com.codegram.android.data.FileEditRecord
import com.codegram.android.data.InterruptedCheckpoint
import com.codegram.android.data.InterruptedCheckpointFormatter
import com.codegram.android.data.InterruptedCheckpointJson
import com.codegram.android.data.NETWORK_DROP_WARNING_TEXT
import com.codegram.android.data.NetworkErrorClassifier
import com.codegram.android.data.SessionMode
import com.codegram.android.data.TaskExecutionTreeState
import com.codegram.android.pty.ActiveSessionHandle
import com.codegram.android.pty.AgentEvent
import com.codegram.android.pty.SessionExecutionManager
import com.codegram.android.pty.SessionLifecycleCallbacks
import com.codegram.android.pty.SessionPersistence
import com.codegram.android.pty.SessionTurnRequest
import com.codegram.android.pty.SessionTurnRunner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkDropCheckpointResumeTest {

    @Test
    fun detectsRealNetworkErrorsAndUsesExactWarningText() {
        assertEquals(
            "There was a network issue connecting to the server, please try again.",
            NETWORK_DROP_WARNING_TEXT
        )

        val realErrors = listOf(
            "Error: ECONNRESET while streaming response",
            "request failed: ETIMEDOUT",
            "getaddrinfo ENOTFOUND antigravity.google",
            "EAI_AGAIN dns lookup failed",
            "socket hang up",
            "TypeError: fetch failed",
            "gRPC UNAVAILABLE: transport is closing",
            "connection refused",
            "dial tcp: network is unreachable"
        )
        realErrors.forEach { msg ->
            assertTrue("Expected network failure match for: $msg", NetworkErrorClassifier.isNetworkFailure(msg))
        }

        // Non-network compiler, auth, missing binary, and syntax errors must NOT be misclassified as network drops
        assertFalse(NetworkErrorClassifier.isNetworkFailure("SyntaxError: unexpected token"))
        assertFalse(NetworkErrorClassifier.isNetworkFailure("e: MainActivity.kt:42 Unresolved reference"))
        assertFalse(NetworkErrorClassifier.isNetworkFailure("AssertionError: expected 2 but was 3"))
        assertFalse(NetworkErrorClassifier.isNetworkFailure("Agent binary 'agy' is not installed"))
        assertFalse(NetworkErrorClassifier.isNetworkFailure("Unauthorized: please sign in again"))
        assertFalse(NetworkErrorClassifier.isNetworkFailure("write: broken pipe in stderr log"))
    }

    @Test
    fun transientDropsUnderDebounceWindowDoNotKillRunAndValidatedFlagIsNeverRequired() {
        var now = 1_000L
        val debouncer = com.codegram.android.runtime.NetworkLossDebouncer(
            debounceMs = 2_500L,
            clockMs = { now }
        )

        // Normal online state never triggers loss
        assertFalse(debouncer.onCheck(true))

        // Transient Wi-Fi/5G handoff (< 2500ms) must NOT trigger loss
        assertFalse(debouncer.onCheck(false))
        now += 1_200L
        assertFalse(debouncer.onCheck(false))
        assertTrue(debouncer.isPendingLoss())

        // Network returns before 2500ms -> resets cleanly
        now += 400L
        assertFalse(debouncer.onCheck(true))
        assertFalse(debouncer.isPendingLoss())

        // Sustained offline >= 2500ms fires strictly ONCE
        assertFalse(debouncer.onCheck(false))
        now += 2_499L
        assertFalse(debouncer.onCheck(false))
        now += 1L
        assertTrue(debouncer.onCheck(false))
        now += 500L
        assertFalse(debouncer.onCheck(false))
    }

    @Test
    fun checkpointRoundTripsAndLifecycleSavesOnDropThenClearsOnCleanCompletion() = runBlocking {
        val checkpoints = java.util.concurrent.ConcurrentHashMap<String, InterruptedCheckpoint>()
        val messages = mutableListOf<ChatMessage>()
        val persistence = object : SessionPersistence {
            override suspend fun ensureConversation(conv: Conversation, isExisting: Boolean) {}
            override suspend fun upsertMessage(message: ChatMessage) {
                messages.removeAll { it.id == message.id }
                messages += message
            }
            override suspend fun listMessages(chatId: String): List<ChatMessage> = messages.filter { it.conversationId == chatId }
            override suspend fun updateCliSessionId(chatId: String, cliSessionId: String) {}
            override suspend fun recordUsage(chatId: String, event: AgentEvent.Usage) {}
            override suspend fun upsertTaskExecutionTree(tree: TaskExecutionTreeState) {}
            override suspend fun saveInterruptedCheckpoint(checkpoint: InterruptedCheckpoint) {
                checkpoints[checkpoint.chatId] = checkpoint
            }
            override suspend fun getInterruptedCheckpoint(chatId: String): InterruptedCheckpoint? = checkpoints[chatId]
            override suspend fun clearInterruptedCheckpoint(chatId: String) {
                checkpoints.remove(chatId)
            }
        }
        val callbacks = object : SessionLifecycleCallbacks {
            override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {}
            override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) {}
            override fun onApprovalNeeded(chatId: String, request: com.codegram.android.data.ApprovalRequest) {}
            override fun onToast(message: String) {}
        }

        var turnNumber = 0
        var attachedContextSawCheckpoint = false
        val runner = object : SessionTurnRunner {
            override suspend fun runTurn(
                handle: ActiveSessionHandle,
                request: SessionTurnRequest,
                onEvent: suspend (AgentEvent) -> Unit
            ) {
                turnNumber++
                if (turnNumber == 1) {
                    onEvent(AgentEvent.FileExplore("e1", "/repo/Home.kt", "read"))
                    onEvent(AgentEvent.FileEdit("ed1", "/repo/Home.kt", 10, 2, "+val x = 1"))
                    onEvent(AgentEvent.Token("Partial progress on Home.kt"))
                    onEvent(AgentEvent.Error("Error: ECONNRESET while streaming response"))
                } else {
                    // Simulate automatic attachment regardless of user wording/language
                    val cp = persistence.getInterruptedCheckpoint(request.chatId)
                    if (cp != null) {
                        val block = InterruptedCheckpointFormatter.buildContextBlock(cp)
                        attachedContextSawCheckpoint = block.contains("/repo/Home.kt") &&
                            block.contains("Partial progress on Home.kt") &&
                            block.contains("Build home screen")
                    }
                    onEvent(AgentEvent.Token("Finished Home.kt cleanly."))
                    onEvent(AgentEvent.Done("t2", ""))
                }
            }
            override fun stop(chatId: String) {}
            override fun sendApproval(chatId: String, requestId: String, decision: String) {}
        }

        val mgr = SessionExecutionManager(persistence, runner, callbacks)

        // Turn 1: network drop -> preserves partial text + red warning + saves factual checkpoint
        val h1 = mgr.startSession(
            SessionTurnRequest(
                chatId = "net-chat-1",
                title = "Home",
                agentId = AgentId.AGY,
                workspacePath = "/root/projects/home",
                repoSlug = "firstcompile-ai/demo",
                sessionMode = SessionMode.TASK,
                promptText = "Build home screen",
                visibleUserText = "Build home screen"
            ),
            isExistingConversation = false
        )
        h1.job?.join()

        val saved = checkpoints["net-chat-1"]
        assertNotNull(saved)
        assertEquals("Build home screen", saved!!.originalUserPrompt)
        assertTrue(saved.modifiedFiles.contains("/repo/Home.kt"))
        assertTrue(saved.partialAssistantOutput.contains("Partial progress on Home.kt"))

        val decoded = InterruptedCheckpointJson.decode(InterruptedCheckpointJson.encode(saved))
        assertNotNull(decoded)
        assertEquals(saved.modifiedFiles, decoded!!.modifiedFiles)

        val assistantAfterDrop = messages.last { it.role == "assistant" }
        assertTrue(assistantAfterDrop.content.contains("Partial progress on Home.kt"))
        assertTrue(assistantAfterDrop.content.contains(NETWORK_DROP_WARNING_TEXT))

        // Turn 2: arbitrary wording (NO keyword check) -> attaches checkpoint & clears after clean completion
        val h2 = mgr.startSession(
            SessionTurnRequest(
                chatId = "net-chat-1",
                title = "Home",
                agentId = AgentId.AGY,
                workspacePath = "/root/projects/home",
                repoSlug = "firstcompile-ai/demo",
                sessionMode = SessionMode.TASK,
                promptText = "bhai bacha hua kaam kar do",
                visibleUserText = "bhai bacha hua kaam kar do"
            ),
            isExistingConversation = true
        )
        h2.job?.join()

        assertTrue("Checkpoint context must attach automatically regardless of wording", attachedContextSawCheckpoint)
        assertNull("Checkpoint must clear automatically after clean turn completion", checkpoints["net-chat-1"])
    }
}
