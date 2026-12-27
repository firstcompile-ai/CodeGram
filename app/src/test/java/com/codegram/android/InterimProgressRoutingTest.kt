package com.codegram.android

import com.codegram.android.data.AgentId
import com.codegram.android.data.ApprovalPolicy
import com.codegram.android.data.ApprovalRequest
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.Conversation
import com.codegram.android.data.InterruptedCheckpoint
import com.codegram.android.data.SessionMode
import com.codegram.android.data.TaskExecutionTreeJson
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
import org.junit.Assert.assertTrue
import org.junit.Test

class InterimProgressRoutingTest {

    private fun fakePersistence() = object : SessionPersistence {
        override suspend fun ensureConversation(conv: Conversation, isExisting: Boolean) {}
        override suspend fun upsertMessage(message: ChatMessage) {}
        override suspend fun listMessages(chatId: String): List<ChatMessage> = emptyList()
        override suspend fun updateCliSessionId(chatId: String, cliSessionId: String) {}
        override suspend fun recordUsage(chatId: String, event: AgentEvent.Usage) {}
        override suspend fun upsertTaskExecutionTree(tree: TaskExecutionTreeState) {}
        override suspend fun saveInterruptedCheckpoint(checkpoint: InterruptedCheckpoint) {}
        override suspend fun getInterruptedCheckpoint(chatId: String): InterruptedCheckpoint? = null
        override suspend fun clearInterruptedCheckpoint(chatId: String) {}
    }

    private val noopCallbacks = object : SessionLifecycleCallbacks {
        override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {}
        override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) {}
        override fun onApprovalNeeded(chatId: String, request: ApprovalRequest) {}
        override fun onToast(message: String) {}
    }

    @Test
    fun routesInterimProgressIntoExecutionTreeAndKeepsOnlyFinalReplyInBubble() {
        runBlocking {
            val runner = object : SessionTurnRunner {
                override suspend fun runTurn(
                    handle: ActiveSessionHandle,
                    request: SessionTurnRequest,
                    onEvent: suspend (AgentEvent) -> Unit
                ) {
                    val tid = handle.activeTurnId
                    onEvent(AgentEvent.Token("Ab repo check karke APK build karunga.", turnId = tid))
                    onEvent(AgentEvent.CommandStart("c1", "git status", "/root/repo"))
                    onEvent(AgentEvent.CommandDone("c1", "git status", 0, 120L, "/root/repo"))
                    onEvent(AgentEvent.Token("Tests green hain, ab APK build karunga.", turnId = tid))
                    onEvent(AgentEvent.CommandStart("c2", "./gradlew assembleDebug", "/root/repo"))
                    onEvent(AgentEvent.CommandDone("c2", "./gradlew assembleDebug", 0, 5000L, "/root/repo"))
                    onEvent(AgentEvent.Token("Build pass ho gaya! APK ready hai.", turnId = tid))
                    onEvent(AgentEvent.Done(tid, ""))
                }
                override fun stop(chatId: String) {}
                override fun sendApproval(chatId: String, requestId: String, decision: String) {}
            }
            val mgr = SessionExecutionManager(fakePersistence(), runner, noopCallbacks)
            val handle = mgr.startSession(
                SessionTurnRequest(
                    chatId = "task-spam-1",
                    title = "Build APK",
                    agentId = AgentId.AGY,
                    workspacePath = "/root/repo",
                    sessionMode = SessionMode.TASK,
                    promptText = "build apk",
                    visibleUserText = "build apk",
                    approvalPolicy = ApprovalPolicy.AUTO_EDIT
                ),
                isExistingConversation = false
            )
            handle.job?.join()

            val assistant = handle.messages.value.last { it.role == "assistant" }
            assertEquals("Build pass ho gaya! APK ready hai.", assistant.content)
            assertFalse(assistant.content.contains("APK build karunga"))

            val tree = handle.executionTrees.value[assistant.id]!!
            assertEquals(2, tree.interimUpdates.size)
            assertTrue(tree.interimUpdates[0].contains("Ab repo check"))
            assertTrue(tree.interimUpdates[1].contains("Tests green hain"))
            assertEquals("", tree.liveStatusText)

            val decoded = TaskExecutionTreeJson.decode(TaskExecutionTreeJson.encode(tree))!!
            assertEquals(2, decoded.interimUpdates.size)
        }
    }

    @Test
    fun restoresLastInterimReplyWhenNoTextFollowsFinalToolCall() {
        runBlocking {
            val runner = object : SessionTurnRunner {
                override suspend fun runTurn(
                    handle: ActiveSessionHandle,
                    request: SessionTurnRequest,
                    onEvent: suspend (AgentEvent) -> Unit
                ) {
                    val tid = handle.activeTurnId
                    onEvent(AgentEvent.Token("Saved final file successfully.", turnId = tid))
                    onEvent(AgentEvent.ToolStart("t1", "notify", "Finished"))
                    onEvent(AgentEvent.Done(tid, ""))
                }
                override fun stop(chatId: String) {}
                override fun sendApproval(chatId: String, requestId: String, decision: String) {}
            }
            val mgr = SessionExecutionManager(fakePersistence(), runner, noopCallbacks)
            val handle = mgr.startSession(
                SessionTurnRequest(
                    chatId = "task-fallback-1",
                    title = "Save",
                    agentId = AgentId.AGY,
                    workspacePath = "/root/repo",
                    sessionMode = SessionMode.TASK,
                    promptText = "save",
                    visibleUserText = "save",
                    approvalPolicy = ApprovalPolicy.AUTO_EDIT
                ),
                isExistingConversation = false
            )
            handle.job?.join()

            val assistant = handle.messages.value.last { it.role == "assistant" }
            assertEquals("Saved final file successfully.", assistant.content)
        }
    }
}
