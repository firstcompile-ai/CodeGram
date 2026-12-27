package com.codegram.android

import com.codegram.android.data.ExecutionEventGroup
import com.codegram.android.data.ExploredFileRecord
import com.codegram.android.data.FileEditRecord
import com.codegram.android.data.PlanStepStatus
import com.codegram.android.data.TaskExecutionFormatters
import com.codegram.android.data.TaskExecutionTreeReducer
import com.codegram.android.data.TaskExecutionTreeState
import com.codegram.android.data.TaskRunStatus
import com.codegram.android.pty.AgentEvent
import com.codegram.android.pty.StdioAgentBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TaskExecutionEventParserTest {

    @Test
    fun parsesAllStructuredTaskExecutionEventsAndStripsAnsi() {
        val td = StdioAgentBridge.parseEventLine(
            """{"type":"thought_delta","text":"**Checking build**\nInspecting gradle","heading":"Checking build","elapsed_ms":1250}"""
        ) as AgentEvent.ThoughtDelta
        assertEquals("Checking build", td.heading)
        assertEquals(1250L, td.elapsedMs)

        val tdone = StdioAgentBridge.parseEventLine(
            """{"type":"thought_done","durationMs":4200,"text":"Final reasoning"}"""
        ) as AgentEvent.ThoughtDone
        assertEquals(4200L, tdone.durationMs)
        assertEquals("Final reasoning", tdone.text)

        val exp = StdioAgentBridge.parseEventLine(
            """{"type":"file_explore","id":"e1","path":"/root/repo/MainActivity.kt","action":"read"}"""
        ) as AgentEvent.FileExplore
        assertEquals("e1", exp.id)
        assertEquals("/root/repo/MainActivity.kt", exp.path)
        assertEquals("read", exp.action)

        val cs = StdioAgentBridge.parseEventLine(
            """{"type":"command_start","id":"c1","command":"./gradlew testDebugUnitTest","cwd":"/root/repo"}"""
        ) as AgentEvent.CommandStart
        assertEquals("c1", cs.id)
        assertEquals("./gradlew testDebugUnitTest", cs.command)

        val co = StdioAgentBridge.parseEventLine(
            """{"type":"command_output","id":"c1","stdoutDelta":"\u001b[32mBUILD SUCCESSFUL\u001b[0m\n","stderrDelta":""}"""
        ) as AgentEvent.CommandOutput
        assertTrue(co.stdoutDelta.contains("BUILD SUCCESSFUL"))

        val cd = StdioAgentBridge.parseEventLine(
            """{"type":"command_done","id":"c1","exitCode":0,"durationMs":18500}"""
        ) as AgentEvent.CommandDone
        assertEquals(0, cd.exitCode)
        assertEquals(18500L, cd.durationMs)

        val edit = StdioAgentBridge.parseEventLine(
            """{"type":"file_edit","id":"ed1","path":"/root/repo/App.kt","addedLines":12,"removedLines":3,"unifiedDiff":"@@ -1 +1 @@\n-old\n+new"}"""
        ) as AgentEvent.FileEdit
        assertEquals(12, edit.addedLines)
        assertEquals(3, edit.removedLines)

        val plan = StdioAgentBridge.parseEventLine(
            """{"type":"plan_update","steps":[{"id":"s1","title":"Inspect repo","status":"completed"},{"id":"s2","title":"Edit code","status":"in_progress"},{"id":"s3","title":"Verify CI","status":"pending"}]}"""
        ) as AgentEvent.PlanUpdate
        assertEquals(3, plan.items.size)
        assertTrue(plan.items[0].done)
        assertTrue(plan.items[1].active)
        assertFalse(plan.items[2].done)

        val rs = StdioAgentBridge.parseEventLine(
            """{"type":"run_status","status":"completed"}"""
        ) as AgentEvent.RunStatus
        assertEquals("completed", rs.status)
    }

    @Test
    fun groupsConsecutiveEventsDeduplicatesByIdAndCapsOutput() {
        var state = TaskExecutionTreeState(chatId = "chat-1", messageId = "msg-1", startedAtMs = 1000L)
        state = TaskExecutionTreeReducer.applyThoughtDelta(state, "\u001b[36mAnalyzing repo\u001b[0m", "Analyzing", 1500L)
        state = TaskExecutionTreeReducer.upsertExplore(state, ExploredFileRecord("e1", "/repo/FileA.kt", "read"))
        state = TaskExecutionTreeReducer.upsertExplore(state, ExploredFileRecord("e2", "/repo/FileB.kt", "read"))
        state = TaskExecutionTreeReducer.upsertExplore(state, ExploredFileRecord("e3", "/repo/FileC.kt", "read"))
        // Upsert same ID must NOT duplicate
        state = TaskExecutionTreeReducer.upsertExplore(state, ExploredFileRecord("e2", "/repo/FileB.kt", "search"))

        state = TaskExecutionTreeReducer.upsertCommandStart(state, "c1", "ls -la", "/repo")
        state = TaskExecutionTreeReducer.appendCommandOutput(state, "c1", "ls -la", "\u001b[32mfile.kt\u001b[0m\n", "")
        state = TaskExecutionTreeReducer.finishCommand(state, "c1", "ls -la", 0, 220L, "/repo")
        state = TaskExecutionTreeReducer.upsertCommandStart(state, "c2", "git status", "/repo")
        state = TaskExecutionTreeReducer.finishCommand(state, "c2", "git status", 0, 140L, "/repo")

        state = TaskExecutionTreeReducer.upsertFileEdit(state, FileEditRecord("ed1", "/repo/Main.kt", 10, 2, "+val a = 1"))
        state = TaskExecutionTreeReducer.upsertFileEdit(state, FileEditRecord("ed2", "/repo/Util.kt", 5, 1, "+val b = 2"))
        state = TaskExecutionTreeReducer.upsertFileEdit(state, FileEditRecord("ed3", "/repo/Ui.kt", 3, 0, "+val c = 3"))

        state = TaskExecutionTreeReducer.applyRunStatus(state, TaskRunStatus.COMPLETED, nowMs = 8000L)

        // ANSI stripped cleanly
        assertFalse(state.thought.text.contains("\u001b"))
        val groups = state.groupedRows()
        assertEquals(3, groups.size)

        val expGroup = groups[0] as ExecutionEventGroup.ExploredFiles
        assertEquals(3, expGroup.files.size)
        assertEquals("Explored 3 files (FileA.kt, FileB.kt, +1)", expGroup.summaryLabel)

        val cmdGroup = groups[1] as ExecutionEventGroup.RanCommands
        assertEquals(2, cmdGroup.commands.size)
        assertFalse(cmdGroup.commands[0].stdout.contains("\u001b"))
        assertEquals("Ran 2 commands (ls -la · git status)", cmdGroup.summaryLabel)

        val editGroup = groups[2] as ExecutionEventGroup.EditedFiles
        assertEquals(3, editGroup.edits.size)
        assertEquals("Edited 3 files (Main.kt, Util.kt, +1)", editGroup.summaryLabel)

        // Capping large output preserves head + tail and flags truncated
        val huge = "A".repeat(10_000) + "MIDDLE" + "Z".repeat(25_000)
        val (capped, truncated) = TaskExecutionTreeReducer.capOutput(huge)
        assertTrue(truncated)
        assertTrue(capped.startsWith("AAAA"))
        assertTrue(capped.endsWith("ZZZZ"))
        assertTrue(capped.contains("truncated"))
        assertNotNull(TaskExecutionFormatters.formatElapsed(state.elapsedMs()))
        assertEquals("7s", TaskExecutionFormatters.formatElapsed(state.elapsedMs()))
    }

    @Test
    fun parsesPlanContentStringsFailedStoppedAndSessionId() {
        val plan = StdioAgentBridge.parseEventLine(
            """{"type":"plan","session_id":"chat-42","entries":[{"id":"p1","content":"Clone repo","status":"completed"},{"id":"p2","label":"Run tests","status":"failed"},{"id":"p3","title":"Deploy","status":"cancelled"},"Verify APK"]}"""
        ) as AgentEvent.PlanUpdate
        assertEquals("chat-42", plan.sessionId)
        assertEquals(4, plan.items.size)
        assertEquals("Clone repo", plan.items[0].label)
        assertTrue(plan.items[0].done)
        assertEquals("Run tests", plan.items[1].label)
        assertTrue(plan.items[1].failed)
        assertFalse(plan.items[1].done)
        assertEquals("Deploy", plan.items[2].label)
        assertTrue(plan.items[2].stopped)
        assertEquals("Verify APK", plan.items[3].label)
        assertFalse(plan.items[3].done)
        assertFalse(plan.items[3].active)
        assertFalse(plan.items[3].failed)
        assertFalse(plan.items[3].stopped)
    }

    @Test
    fun transitionsInProgressPlanStepsOnFailedAndStoppedRunStatus() {
        var state = TaskExecutionTreeState(chatId = "c1", messageId = "m1", startedAtMs = 100L)
        state = TaskExecutionTreeReducer.applyPlan(
            state,
            listOf(
                com.codegram.android.data.TaskChecklistItem("s1", "Setup", done = true),
                com.codegram.android.data.TaskChecklistItem("s2", "Build", done = false, active = true),
                com.codegram.android.data.TaskChecklistItem("s3", "Ship", done = false)
            )
        )
        val stopped = TaskExecutionTreeReducer.applyRunStatus(state, TaskRunStatus.STOPPED, nowMs = 500L)
        assertEquals(PlanStepStatus.COMPLETED, stopped.planSteps[0].status)
        assertEquals(PlanStepStatus.STOPPED, stopped.planSteps[1].status)
        assertEquals(PlanStepStatus.PENDING, stopped.planSteps[2].status)

        val failed = TaskExecutionTreeReducer.applyRunStatus(state, TaskRunStatus.FAILED, "boom", nowMs = 600L)
        assertEquals(PlanStepStatus.COMPLETED, failed.planSteps[0].status)
        assertEquals(PlanStepStatus.FAILED, failed.planSteps[1].status)
        assertEquals(PlanStepStatus.PENDING, failed.planSteps[2].status)
    }

    @Test
    fun liveThoughtAndToolStepNeverFreezeOnFirstLine() {
        var state = TaskExecutionTreeState(chatId = "c-live", messageId = "m-live", startedAtMs = 100L)
        state = TaskExecutionTreeReducer.applyThoughtDelta(state, "**Inspecting**\nStep one", "Inspecting", 500L)
        assertEquals("Step one", state.thought.latestLinePreview)
        assertEquals("Step one", state.livePreviewText)
        state = TaskExecutionTreeReducer.applyThoughtDelta(state, "\nStep two: reading manifest", "Inspecting", 900L)
        assertEquals("Step two: reading manifest", state.thought.latestLinePreview)
        assertEquals("Step two: reading manifest", state.livePreviewText)
        state = TaskExecutionTreeReducer.upsertCommandStart(state, "cmd1", "./gradlew testDebugUnitTest", "/repo")
        assertEquals("./gradlew testDebugUnitTest", state.livePreviewText)
        assertEquals("Step two: reading manifest", state.thought.latestLinePreview)
        state = TaskExecutionTreeReducer.finishCommand(state, "cmd1", "./gradlew testDebugUnitTest", 0, 1200L, "/repo")
        assertEquals("Step two: reading manifest", state.livePreviewText)
        state = TaskExecutionTreeReducer.applyPlan(
            state,
            listOf(
                com.codegram.android.data.TaskChecklistItem("p1", "Build APK", done = false, active = true),
                com.codegram.android.data.TaskChecklistItem("p2", "Verify", done = false)
            )
        )
        assertEquals("Build APK", state.livePreviewText)

        val hudSrc = resolveSource("com/codegram/android/ui/components/TaskExecutionTreeHud.kt").readText()
        assertTrue(hudSrc.contains("state.thought.latestLinePreview"))
        assertTrue(hudSrc.contains("state.livePreviewText"))
    }

    @Test
    fun taskModePromptEnforcesAutomaticPlanChecklistOnlyInTaskMode() {
        val taskPrompt = com.codegram.android.agents.CodingAgentSystemPromptEngine.buildSystemPrompt(
            agentId = com.codegram.android.data.AgentId.AGY,
            workspacePath = "/root/workspace",
            sessionMode = com.codegram.android.data.SessionMode.TASK
        )
        val chatPrompt = com.codegram.android.agents.CodingAgentSystemPromptEngine.buildSystemPrompt(
            agentId = com.codegram.android.data.AgentId.AGY,
            workspacePath = "/root/workspace",
            sessionMode = com.codegram.android.data.SessionMode.CHAT
        )
        assertTrue(taskPrompt.contains("update_plan"))
        assertTrue(taskPrompt.contains("update_steps"))
        assertTrue(taskPrompt.contains("todo"))
        assertTrue(taskPrompt.contains("X/Y steps"))
        assertFalse(chatPrompt.contains("[Task Mode Automatic Plan Checklist]"))
    }

    private fun resolveSource(relJavaPath: String): File {
        val fromApp = File("src/main/java/$relJavaPath")
        if (fromApp.exists()) return fromApp
        val fromRoot = File("app/src/main/java/$relJavaPath")
        assertTrue("Expected source file not found: $relJavaPath", fromRoot.exists())
        return fromRoot
    }
}
