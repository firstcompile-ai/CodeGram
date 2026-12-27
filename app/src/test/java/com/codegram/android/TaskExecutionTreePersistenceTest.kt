package com.codegram.android

import com.codegram.android.data.AgentId
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.Conversation
import com.codegram.android.data.ExploredFileRecord
import com.codegram.android.data.FileEditRecord
import com.codegram.android.data.PlanStepStatus
import com.codegram.android.data.SessionMode
import com.codegram.android.data.TaskChecklistItem
import com.codegram.android.data.TaskExecutionTreeJson
import com.codegram.android.data.TaskExecutionTreeReducer
import com.codegram.android.data.TaskExecutionTreeState
import com.codegram.android.data.TaskRunStatus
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

class TaskExecutionTreePersistenceTest {

    @Test
    fun jsonRoundTripPreservesFullTaskExecutionTree() {
        var tree = TaskExecutionTreeState(
            chatId = "task-chat-1",
            messageId = "msg-42",
            startedAtMs = 10_000L
        )
        tree = TaskExecutionTreeReducer.applyThoughtDelta(tree, "Inspecting module", "Inspecting module", 2_400L)
        tree = TaskExecutionTreeReducer.upsertExplore(tree, ExploredFileRecord("e1", "/repo/Main.kt", "read"))
        tree = TaskExecutionTreeReducer.upsertCommandStart(tree, "c1", "pytest", "/repo")
        tree = TaskExecutionTreeReducer.appendCommandOutput(tree, "c1", "pytest", "3 passed\n", "")
        tree = TaskExecutionTreeReducer.finishCommand(tree, "c1", "pytest", 0, 1_100L, "/repo")
        tree = TaskExecutionTreeReducer.upsertFileEdit(tree, FileEditRecord("ed1", "/repo/Main.kt", 4, 2, "@@ -1 +1 @@\n-a\n+b"))
        tree = TaskExecutionTreeReducer.applyPlan(
            tree,
            listOf(
                TaskChecklistItem("p1", "Inspect", done = true, active = false),
                TaskChecklistItem("p2", "Test", done = true, active = false)
            )
        )
        tree = TaskExecutionTreeReducer.applyRunStatus(tree, TaskRunStatus.COMPLETED, nowMs = 15_000L)

        val encoded = TaskExecutionTreeJson.encode(tree)
        val decoded = TaskExecutionTreeJson.decode(encoded)
        assertNotNull(decoded)
        assertEquals("task-chat-1", decoded!!.chatId)
        assertEquals("msg-42", decoded.messageId)
        assertEquals(TaskRunStatus.COMPLETED, decoded.status)
        assertEquals(5_000L, decoded.elapsedMs())
        assertEquals(2_400L, decoded.thought.durationMs)
        assertEquals(3, decoded.entries.size)
        assertEquals(2, decoded.planSteps.size)
        assertEquals(PlanStepStatus.COMPLETED, decoded.planSteps[0].status)
    }

    @Test
    fun chatModeNeverPersistsOrPopulatesTaskExecutionTrees() = runBlocking {
        val savedTrees = linkedMapOf<Pair<String, String>, TaskExecutionTreeState>()
        val persistence = object : SessionPersistence {
            override suspend fun ensureConversation(conv: Conversation, isExisting: Boolean) {}
            override suspend fun upsertMessage(message: ChatMessage) {}
            override suspend fun listMessages(chatId: String): List<ChatMessage> = emptyList()
            override suspend fun updateCliSessionId(chatId: String, cliSessionId: String) {}
            override suspend fun recordUsage(chatId: String, event: AgentEvent.Usage) {}
            override suspend fun upsertTaskExecutionTree(tree: TaskExecutionTreeState) {
                savedTrees[tree.chatId to tree.messageId] = tree
            }
        }
        val runner = object : SessionTurnRunner {
            override suspend fun runTurn(
                handle: com.codegram.android.pty.ActiveSessionHandle,
                request: SessionTurnRequest,
                onEvent: suspend (AgentEvent) -> Unit
            ) {
                onEvent(AgentEvent.ThoughtDelta("Real thought", "Reasoning", 900L))
                onEvent(AgentEvent.FileExplore("e1", "/repo/A.kt", "read"))
                onEvent(AgentEvent.CommandStart("c1", "echo ok", "/repo"))
                onEvent(AgentEvent.CommandOutput("c1", "echo ok", "ok\n", ""))
                onEvent(AgentEvent.CommandDone("c1", "echo ok", 0, 120L, "/repo"))
                onEvent(AgentEvent.Token("Done"))
                onEvent(AgentEvent.Done("t1", ""))
            }
            override fun stop(chatId: String) {}
            override fun sendApproval(chatId: String, requestId: String, decision: String) {}
        }
        val callbacks = object : SessionLifecycleCallbacks {
            override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {}
            override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) {}
            override fun onApprovalNeeded(chatId: String, request: com.codegram.android.data.ApprovalRequest) {}
            override fun onToast(message: String) {}
        }

        val mgr = SessionExecutionManager(persistence, runner, callbacks)

        // 1. Chat mode turn MUST save zero execution trees
        val chatHandle = mgr.startSession(
            SessionTurnRequest(
                chatId = "chat-only-1",
                title = "Chat",
                agentId = AgentId.AGY,
                workspacePath = "/root/workspace",
                sessionMode = SessionMode.CHAT,
                promptText = "Hi",
                visibleUserText = "Hi"
            ),
            isExistingConversation = false
        )
        chatHandle.job?.join()
        assertTrue(chatHandle.executionTrees.value.isEmpty())
        assertNull(savedTrees.keys.firstOrNull { it.first == "chat-only-1" })

        // 2. Task mode turn MUST persist full execution tree keyed by (chatId, messageId)
        val taskHandle = mgr.startSession(
            SessionTurnRequest(
                chatId = "task-1",
                title = "Task",
                agentId = AgentId.AGY,
                workspacePath = "/root/workspace",
                sessionMode = SessionMode.TASK,
                promptText = "Fix bug",
                visibleUserText = "Fix bug"
            ),
            isExistingConversation = false
        )
        taskHandle.job?.join()
        val msgId = taskHandle.currentAssistantMsgId!!
        val persisted = savedTrees["task-1" to msgId]
        assertNotNull(persisted)
        assertFalse(taskHandle.executionTrees.value.isEmpty())
        assertEquals(TaskRunStatus.COMPLETED, persisted!!.status)
        assertEquals(2, persisted.entries.size)
        assertEquals("Real thought", persisted.thought.text)
    }

    @Test
    fun planUpdateFlushesTaskTreeImmediatelyAndPreservesFailedStoppedStatuses() = runBlocking {
        val savedTrees = linkedMapOf<Pair<String, String>, TaskExecutionTreeState>()
        val midTurnFlush = kotlinx.coroutines.CompletableDeferred<TaskExecutionTreeState>()
        var doneEmitted = false
        val persistence = object : SessionPersistence {
            override suspend fun ensureConversation(conv: Conversation, isExisting: Boolean) {}
            override suspend fun upsertMessage(message: ChatMessage) {}
            override suspend fun listMessages(chatId: String): List<ChatMessage> = emptyList()
            override suspend fun updateCliSessionId(chatId: String, cliSessionId: String) {}
            override suspend fun recordUsage(chatId: String, event: AgentEvent.Usage) {}
            override suspend fun upsertTaskExecutionTree(tree: TaskExecutionTreeState) {
                savedTrees[tree.chatId to tree.messageId] = tree
                if (tree.chatId == "task-plan-1" && !doneEmitted && tree.planSteps.size == 3 && !midTurnFlush.isCompleted) {
                    midTurnFlush.complete(tree)
                }
            }
        }
        val runner = object : SessionTurnRunner {
            override suspend fun runTurn(
                handle: com.codegram.android.pty.ActiveSessionHandle,
                request: SessionTurnRequest,
                onEvent: suspend (AgentEvent) -> Unit
            ) {
                onEvent(
                    AgentEvent.PlanUpdate(
                        items = listOf(
                            TaskChecklistItem("p1", "Prepare", done = true),
                            TaskChecklistItem("p2", "Compile", done = false, failed = true),
                            TaskChecklistItem("p3", "Upload", done = false, stopped = true)
                        ),
                        sessionId = request.chatId
                    )
                )
                val flushed = kotlinx.coroutines.withTimeout(2_000L) { midTurnFlush.await() }
                assertEquals(3, flushed.planSteps.size)
                doneEmitted = true
                onEvent(AgentEvent.Done("t2", ""))
            }
            override fun stop(chatId: String) {}
            override fun sendApproval(chatId: String, requestId: String, decision: String) {}
        }
        val callbacks = object : SessionLifecycleCallbacks {
            override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {}
            override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) {}
            override fun onApprovalNeeded(chatId: String, request: com.codegram.android.data.ApprovalRequest) {}
            override fun onToast(message: String) {}
        }

        val mgr = SessionExecutionManager(persistence, runner, callbacks)
        val handle = mgr.startSession(
            SessionTurnRequest(
                chatId = "task-plan-1",
                title = "Plan Flush",
                agentId = AgentId.AGY,
                workspacePath = "/root/workspace",
                sessionMode = SessionMode.TASK,
                promptText = "Build app",
                visibleUserText = "Build app"
            ),
            isExistingConversation = false
        )
        handle.job?.join()

        assertTrue(midTurnFlush.isCompleted)
        val roundTripped = TaskExecutionTreeJson.decode(
            TaskExecutionTreeJson.encode(savedTrees["task-plan-1" to handle.currentAssistantMsgId!!]!!)
        )!!
        assertEquals(PlanStepStatus.COMPLETED, roundTripped.planSteps[0].status)
        assertEquals(PlanStepStatus.FAILED, roundTripped.planSteps[1].status)
        assertEquals(PlanStepStatus.STOPPED, roundTripped.planSteps[2].status)
    }
}
