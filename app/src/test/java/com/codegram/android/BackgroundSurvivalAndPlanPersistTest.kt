package com.codegram.android

import com.codegram.android.data.ActiveTurnJournalLogic
import com.codegram.android.data.ActiveTurnRecord
import com.codegram.android.data.ActiveTurnStatus
import com.codegram.android.data.InputBarPlanCardLogic
import com.codegram.android.data.PlanStepRecord
import com.codegram.android.data.PlanStepStatus
import com.codegram.android.data.TaskChecklistItem
import com.codegram.android.data.TaskExecutionTreeState
import com.codegram.android.data.TurnRecoveryOutcome
import com.codegram.android.data.WorkspaceServicePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BackgroundSurvivalAndPlanPersistTest {

    @Test
    fun planCardRoundTripsAcrossSimulatedProcessDeathAndRehydratesWithFallback() {
        val steps = listOf(
            TaskChecklistItem(id = "s1", label = "Inspect repo", done = true),
            TaskChecklistItem(id = "s2", label = "Run Gradle CI", done = false, active = true),
            TaskChecklistItem(id = "s3", label = "Verify APK", done = false)
        )
        val encoded = InputBarPlanCardLogic.encodePlansByChat(mapOf("chat-42" to steps))
        // Dead turn after process death marks in_progress step stopped (never stuck spinning)
        val restored = InputBarPlanCardLogic.restorePlanForChat(
            rawSavedPlansJson = encoded,
            chatId = "chat-42",
            trees = emptyMap(),
            finalizeDeadTurn = true
        )
        assertEquals(3, restored.size)
        assertTrue(restored[0].done)
        assertFalse(restored[1].active)
        assertTrue(restored[1].stopped)
        assertEquals("1/3 steps", InputBarPlanCardLogic.summarize(restored)?.countLabel)

        // Live handle preserves active step untouched
        val live = InputBarPlanCardLogic.restorePlanForChat(
            rawSavedPlansJson = encoded,
            chatId = "chat-42",
            trees = emptyMap(),
            finalizeDeadTurn = false
        )
        assertTrue(live[1].active)

        // Falls back cleanly to latest TaskExecutionTree planSteps when JSON map lacks chat
        val tree = TaskExecutionTreeState(
            chatId = "chat-99",
            messageId = "m1",
            startedAtMs = 1_000L,
            planSteps = listOf(
                PlanStepRecord(id = "p1", title = "Step A", status = PlanStepStatus.COMPLETED),
                PlanStepRecord(id = "p2", title = "Step B", status = PlanStepStatus.IN_PROGRESS)
            )
        )
        val fromTree = InputBarPlanCardLogic.restorePlanForChat(
            rawSavedPlansJson = "",
            chatId = "chat-99",
            trees = mapOf("t1" to tree),
            finalizeDeadTurn = true
        )
        assertEquals(2, fromTree.size)
        assertTrue(fromTree[0].done)
        assertTrue(fromTree[1].stopped)
    }

    @Test
    fun activeTurnJournalHandlesAliveCompletedAndDeadRecoveryAtomically() {
        val running = ActiveTurnRecord(
            chatId = "chat-1",
            threadTitle = "Build Music App",
            turnStartedAtMs = 10_000L,
            pid = 4242L,
            status = ActiveTurnStatus.RUNNING,
            latestStatusLabel = "2/5 steps · Writing UI",
            logFilePath = "/tmp/turn.log",
            updatedAtMs = 12_000L
        )
        val tempDir = kotlin.io.path.createTempDirectory("cg_turn_journal_").toFile()
        try {
            val file = File(tempDir, "active_turn_journal.json")
            assertTrue(ActiveTurnJournalLogic.writeAtomically(file, running))
            val readBack = ActiveTurnJournalLogic.readFromFile(file)
            assertNotNull(readBack)
            assertEquals("chat-1", readBack!!.chatId)
            assertEquals("Build Music App", readBack.threadTitle)
            assertEquals(ActiveTurnStatus.RUNNING, readBack.status)

            // Alive PID or live handle reattaches cleanly
            assertEquals(
                TurnRecoveryOutcome.REATTACH_LIVE,
                ActiveTurnJournalLogic.evaluateRecovery(readBack, isPidAlive = true, hasLiveHandle = false, hasCompletedAssistantInDb = false)
            )
            assertEquals(
                TurnRecoveryOutcome.REATTACH_LIVE,
                ActiveTurnJournalLogic.evaluateRecovery(readBack, isPidAlive = false, hasLiveHandle = true, hasCompletedAssistantInDb = false)
            )
            // Completed status or finished output syncs final state
            assertEquals(
                TurnRecoveryOutcome.SYNC_FINAL,
                ActiveTurnJournalLogic.evaluateRecovery(
                    readBack.copy(status = ActiveTurnStatus.COMPLETED),
                    isPidAlive = false, hasLiveHandle = false, hasCompletedAssistantInDb = true
                )
            )
            assertEquals(
                TurnRecoveryOutcome.SYNC_FINAL,
                ActiveTurnJournalLogic.evaluateRecovery(readBack, isPidAlive = false, hasLiveHandle = false, hasCompletedAssistantInDb = true)
            )
            // Dead OS-killed process marks honestly as Paused by system
            assertEquals(
                TurnRecoveryOutcome.MARK_PAUSED_BY_SYSTEM,
                ActiveTurnJournalLogic.evaluateRecovery(readBack, isPidAlive = false, hasLiveHandle = false, hasCompletedAssistantInDb = false)
            )
            assertEquals("Paused by system (tap to resume)", ActiveTurnJournalLogic.PAUSED_BY_SYSTEM_LABEL)
            assertNull(ActiveTurnJournalLogic.decode("{bad"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun onTaskRemovedPolicyNeverKillsActiveTurn() {
        assertFalse(WorkspaceServicePolicy.shouldKillOnTaskRemoved(hasActiveTurn = true))
        assertTrue(WorkspaceServicePolicy.shouldKillOnTaskRemoved(hasActiveTurn = false))
    }
}
