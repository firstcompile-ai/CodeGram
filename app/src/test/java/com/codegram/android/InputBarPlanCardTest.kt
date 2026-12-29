package com.codegram.android

import com.codegram.android.data.ChecklistBarPolicy
import com.codegram.android.data.InputBarPlanCardLogic
import com.codegram.android.data.PlanStepRecord
import com.codegram.android.data.PlanStepStatus
import com.codegram.android.data.SessionMode
import com.codegram.android.data.TaskChecklistItem
import com.codegram.android.data.TaskExecutionTreeState
import com.codegram.android.data.TaskRunStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class InputBarPlanCardTest {

    private fun resolveSource(relPath: String): File {
        val candidates = listOf(
            File("src/main/java/$relPath"),
            File("app/src/main/java/$relPath")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Source file not found: $relPath (cwd=${File(".").absolutePath})")
    }

    @Test
    fun noPlan_isHiddenAndSummaryIsNull() {
        assertNull(InputBarPlanCardLogic.summarize(emptyList()))
        assertFalse(ChecklistBarPolicy.shouldShow(SessionMode.CHAT, true, emptyList()))
        assertFalse(ChecklistBarPolicy.shouldShow(SessionMode.CHAT, false, emptyList()))
        assertFalse(ChecklistBarPolicy.shouldShow(SessionMode.TASK, true, emptyList()))
        assertFalse(ChecklistBarPolicy.shouldShow(SessionMode.TASK, false, emptyList()))
    }

    @Test
    fun stepCounts_updateLiveWithNoFixedCap_andAllDoneShowsTotalOverTotal() {
        val steps = (1..14).map { idx ->
            TaskChecklistItem(
                id = "s$idx",
                label = "Step $idx",
                done = idx <= 4,
                active = idx == 5
            )
        }
        val running = InputBarPlanCardLogic.summarize(steps)
        assertNotNull(running)
        assertEquals(14, running!!.totalCount)
        assertEquals(4, running.doneCount)
        assertEquals("4/14 steps", running.countLabel)
        assertEquals(4, running.currentStepIndex)
        assertEquals("Step 5", running.currentStepLabel)
        assertTrue(running.hasActive)
        assertFalse(running.allDone)

        val completed = steps.map { it.copy(done = true, active = false) }
        val doneSummary = InputBarPlanCardLogic.summarize(completed)!!
        assertTrue(doneSummary.allDone)
        assertFalse(doneSummary.hasActive)
        assertEquals("14/14 steps", doneSummary.countLabel)
        assertEquals(1f, doneSummary.progressFraction, 0.0001f)
    }

    @Test
    fun stoppedAndFailed_neverLeaveStepActive() {
        val items = listOf(
            TaskChecklistItem("1", "Inspect repo", done = true, active = false),
            TaskChecklistItem("2", "Edit code", done = false, active = true),
            TaskChecklistItem("3", "Run CI", done = false, active = false)
        )
        val stopped = InputBarPlanCardLogic.finalizeForStopped(items)
        assertTrue(stopped[0].done)
        assertFalse(stopped[1].active)
        assertTrue(stopped[1].stopped)
        assertFalse(stopped[1].failed)
        assertFalse(stopped[2].active)
        val stoppedSummary = InputBarPlanCardLogic.summarize(stopped)!!
        assertFalse(stoppedSummary.hasActive)
        assertTrue(stoppedSummary.hasStopped)
        assertEquals(1, stoppedSummary.currentStepIndex)

        val failed = InputBarPlanCardLogic.finalizeForFailed(items)
        assertFalse(failed[1].active)
        assertTrue(failed[1].failed)
        assertFalse(failed[1].stopped)
        val failedSummary = InputBarPlanCardLogic.summarize(failed)!!
        assertFalse(failedSummary.hasActive)
        assertTrue(failedSummary.hasFailed)
        assertEquals(1, failedSummary.currentStepIndex)
    }

    @Test
    fun perChatIsolation_newPlanReplacesOld_andCapsPersistedChats() {
        val planA1 = listOf(TaskChecklistItem("a1", "Old plan A", done = false, active = true))
        val planA2 = listOf(
            TaskChecklistItem("a2", "New plan A step 1", done = true, active = false),
            TaskChecklistItem("a3", "New plan A step 2", done = false, active = true)
        )
        val planB = listOf(TaskChecklistItem("b1", "Plan B", done = true, active = false))

        val map = linkedMapOf(
            "chatA" to planA1,
            "chatB" to planB
        )
        map["chatA"] = planA2 // New plan replaces old plan for chatA only
        val encoded = InputBarPlanCardLogic.encodePlansByChat(map)
        val decoded = InputBarPlanCardLogic.decodePlansByChat(encoded)

        assertEquals(2, decoded.size)
        assertEquals(2, decoded["chatA"]!!.size)
        assertEquals("New plan A step 1", decoded["chatA"]!![0].label)
        assertEquals(1, decoded["chatB"]!!.size)
        assertEquals("Plan B", decoded["chatB"]!![0].label)

        // Verify persisted chat cap (MAX_PERSISTED_CHATS = 30) keeps most recent chats
        val many = linkedMapOf<String, List<TaskChecklistItem>>()
        for (i in 1..40) {
            many["chat_$i"] = listOf(TaskChecklistItem("id$i", "Step $i", done = true))
        }
        val cappedDecoded = InputBarPlanCardLogic.decodePlansByChat(InputBarPlanCardLogic.encodePlansByChat(many))
        assertEquals(InputBarPlanCardLogic.MAX_PERSISTED_CHATS, cappedDecoded.size)
        assertNull(cappedDecoded["chat_1"])
        assertNotNull(cappedDecoded["chat_40"])
    }

    @Test
    fun restoreAfterRestart_neverShowsDeadTurnAsActive() {
        val persistedRunning = listOf(
            TaskChecklistItem("1", "Fetch", done = true),
            TaskChecklistItem("2", "Build", done = false, active = true)
        )
        val restored = InputBarPlanCardLogic.finalizeDeadTurnAfterRestart(persistedRunning)
        assertFalse(restored.any { it.active })
        assertTrue(restored[1].stopped)

        val olderTree = TaskExecutionTreeState(
            chatId = "c1",
            messageId = "m1",
            status = TaskRunStatus.COMPLETED,
            startedAtMs = 1000L,
            finishedAtMs = 2000L,
            planSteps = listOf(PlanStepRecord("old1", "Old step", PlanStepStatus.COMPLETED))
        )
        val latestTree = TaskExecutionTreeState(
            chatId = "c1",
            messageId = "m2",
            status = TaskRunStatus.RUNNING,
            startedAtMs = 3000L,
            finishedAtMs = null,
            planSteps = listOf(
                PlanStepRecord("n1", "Prep", PlanStepStatus.COMPLETED),
                PlanStepRecord("n2", "Running before crash", PlanStepStatus.IN_PROGRESS)
            )
        )
        val extracted = InputBarPlanCardLogic.extractLatestPlanForChat(
            trees = mapOf("m1" to olderTree, "m2" to latestTree),
            finalizeDeadTurn = true
        )
        assertEquals(2, extracted.size)
        assertEquals("Prep", extracted[0].label)
        assertTrue(extracted[0].done)
        assertFalse(extracted[1].active)
        assertTrue(extracted[1].stopped)
    }

    @Test
    fun staticWiring_planMovedFromTimelineToInputBar_withoutRegressions() {
        val hudSrc = resolveSource("com/codegram/android/ui/components/TaskExecutionTreeHud.kt").readText()
        assertFalse(hudSrc.contains("PlanChecklistTree(\n                        steps = state.planSteps"))

        val chatSrc = resolveSource("com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertFalse(chatSrc.contains("DockedTaskChecklistPill("))
        assertTrue(chatSrc.contains("InputBarPlanCardHeader("))
        assertTrue(chatSrc.contains("InputBarPlanOverlayPopup("))
        assertFalse(chatSrc.contains("moveTaskToBack("))

        val managerSrc = resolveSource("com/codegram/android/pty/SessionExecutionManager.kt").readText()
        assertTrue(managerSrc.contains("savePlanCard("))
        assertTrue(managerSrc.contains("finalizeForStopped("))
        assertTrue(managerSrc.contains("finalizeForFailed("))

        val cardSrc = resolveSource("com/codegram/android/ui/chat/InputBarPlanCard.kt").readText()
        // Never tint two-tone ic_check_circle solidly; use emerald circle + crisp white ic_check vector.
        assertFalse(cardSrc.contains("ic_check_circle"))
        assertTrue(cardSrc.contains("R.drawable.ic_check"))
        assertTrue(cardSrc.contains("SpinningSapphireStepIndicator"))
        assertTrue(cardSrc.contains("AnimatedContent"))
        assertTrue(cardSrc.contains("animateContentSize"))
        assertTrue(cardSrc.contains("rotationZ = chevronRotation"))
    }

    @Test
    fun isRowVisuallyActive_spinsDuringRunningTurnEvenIfPending_andNeverWhenStoppedOrIdle() {
        val pendingSteps = listOf(
            TaskChecklistItem("1", "Create folder", done = true, active = false),
            TaskChecklistItem("2", "Run and verify hello.py", done = false, active = false),
            TaskChecklistItem("3", "Summarize", done = false, active = false)
        )
        val pendingSummary = InputBarPlanCardLogic.summarize(pendingSteps)!!
        assertEquals(1, pendingSummary.currentStepIndex)
        assertFalse(pendingSummary.hasActive)

        // Running turn with no explicit active step: current pending row spins, later pending row stays idle.
        assertTrue(InputBarPlanCardLogic.isRowVisuallyActive(pendingSteps[1], isCurrent = true, pendingSummary, isRunning = true))
        assertFalse(InputBarPlanCardLogic.isRowVisuallyActive(pendingSteps[2], isCurrent = false, pendingSummary, isRunning = true))
        assertFalse(InputBarPlanCardLogic.isRowVisuallyActive(pendingSteps[0], isCurrent = false, pendingSummary, isRunning = true))

        // Idle / stopped / restarted turn: NEVER spin a pending row.
        assertFalse(InputBarPlanCardLogic.isRowVisuallyActive(pendingSteps[1], isCurrent = true, pendingSummary, isRunning = false))

        // Explicit active step wins even if isRunning toggles false momentarily.
        val explicitSteps = listOf(
            TaskChecklistItem("1", "Create folder", done = true, active = false),
            TaskChecklistItem("2", "Run hello.py", done = false, active = false),
            TaskChecklistItem("3", "Verify", done = false, active = true)
        )
        val explicitSummary = InputBarPlanCardLogic.summarize(explicitSteps)!!
        assertFalse(InputBarPlanCardLogic.isRowVisuallyActive(explicitSteps[1], isCurrent = false, explicitSummary, isRunning = true))
        assertTrue(InputBarPlanCardLogic.isRowVisuallyActive(explicitSteps[2], isCurrent = true, explicitSummary, isRunning = true))

        // Stopped/failed plan: NEVER spin any row.
        val stoppedSteps = InputBarPlanCardLogic.finalizeForStopped(explicitSteps)
        val stoppedSummary = InputBarPlanCardLogic.summarize(stoppedSteps)!!
        assertFalse(InputBarPlanCardLogic.isRowVisuallyActive(stoppedSteps[1], isCurrent = false, stoppedSummary, isRunning = true))
        assertFalse(InputBarPlanCardLogic.isRowVisuallyActive(stoppedSteps[2], isCurrent = true, stoppedSummary, isRunning = true))
    }
}
