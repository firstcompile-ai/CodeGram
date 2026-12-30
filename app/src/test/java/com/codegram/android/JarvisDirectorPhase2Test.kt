package com.codegram.android

import com.codegram.android.runtime.JarvisDirectorEngine
import com.codegram.android.runtime.JarvisDirectorPhase
import com.codegram.android.runtime.JarvisDiscoveryBrief
import com.codegram.android.runtime.JarvisLiveModel
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisProjectPipeline
import com.codegram.android.runtime.JarvisSafetyGate
import com.codegram.android.runtime.JarvisToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisDirectorPhase2Test {

    @Test
    fun discoveryAsksFourQuestionsAndBuildsAllThreePipelinesWithAcceptanceCriteria() {
        val empty = JarvisDiscoveryBrief()
        assertEquals(4, empty.missingQuestions().size)
        assertFalse(empty.isComplete)

        val partial = empty.copy(projectName = "PulseNotes", projectTypeRaw = "android")
        assertEquals(2, partial.missingQuestions().size)
        assertEquals(JarvisDirectorPhase.DISCOVERY, JarvisDirectorEngine.createPlan(partial).phase)

        val androidPlan = JarvisDirectorEngine.createPlan(
            JarvisDiscoveryBrief("PulseNotes", "Android Compose app", "OLED Dark", "offline notes, search")
        )
        assertEquals(JarvisProjectPipeline.ANDROID, androidPlan.pipeline)
        assertEquals(JarvisDirectorPhase.AWAITING_PLAN_APPROVAL, androidPlan.phase)
        assertEquals(5, androidPlan.steps.size)
        assertTrue(androidPlan.steps.all { it.acceptanceCriteria.isNotBlank() })
        assertTrue(JarvisDirectorEngine.buildAgyExecutionPrompt(androidPlan).contains("Never delete or skip tests"))

        val webPlan = JarvisDirectorEngine.createPlan(
            JarvisDiscoveryBrief("OrbitSite", "React web app", "minimal light", "landing, pricing")
        )
        assertEquals(JarvisProjectPipeline.WEB, webPlan.pipeline)
        assertTrue(webPlan.steps.any { it.title.contains("WebPreview") })

        val backendPlan = JarvisDirectorEngine.createPlan(
            JarvisDiscoveryBrief("RelayBot", "Python API bot", "clean modular", "webhooks, alerts")
        )
        assertEquals(JarvisProjectPipeline.BACKEND, backendPlan.pipeline)
        assertTrue(backendPlan.steps.any { it.title.contains("deploy guide", ignoreCase = true) })
    }

    @Test
    fun planPersistenceSurvivesColdRestartAndPlanExecutionRequiresApproval() {
        val plan = JarvisDirectorEngine.createPlan(
            JarvisDiscoveryBrief("TaskFlow", "android", "Midnight Sapphire", "tasks, reminders"),
            nowMs = 1_000L
        ).copy(
            phase = JarvisDirectorPhase.EXECUTING,
            spokenApproved = true,
            onScreenApproved = true,
            activeTaskId = "task_abc",
            steerHistory = listOf("Use compact cards"),
            assignedWorkers = 2
        )
        val json = JarvisDirectorEngine.serializePlan(plan)
        val restored = JarvisDirectorEngine.deserializePlan(json)
        assertNotNull(restored)
        assertEquals(plan.planId, restored!!.planId)
        assertEquals(JarvisDirectorPhase.EXECUTING, restored.phase)
        assertEquals("task_abc", restored.activeTaskId)
        assertTrue(restored.isApproved)
        assertEquals(listOf("Use compact cards"), restored.steerHistory)
        assertEquals(2, restored.assignedWorkers)

        assertEquals(
            "execute_plan",
            JarvisSafetyGate.classifySensitiveAction(
                JarvisLiveProtocol.TOOL_EXECUTE_APPROVED_PLAN,
                mapOf("plan_id" to plan.planId)
            )
        )
    }

    @Test
    fun steeringPreservesCompletedWorkAndParallelSubagentsRespectRamCaps() {
        val plan = JarvisDirectorEngine.createPlan(
            JarvisDiscoveryBrief("QuickCalc", "android", "light", "scientific mode")
        )
        val steer = JarvisDirectorEngine.buildSteeringPrompt(plan, "Switch to OLED dark cards")
        assertTrue(steer.contains("KEEP COMPLETED WORK"))
        assertTrue(steer.contains("do NOT revert"))
        assertTrue(steer.contains("Switch to OLED dark cards"))

        // 4 GB RAM device -> strictly max 2 workers
        assertEquals(2, JarvisDirectorEngine.maxWorkersForRamMb(3_800L))
        assertEquals(2, JarvisDirectorEngine.maxWorkersForRamMb(4_096L))
        // Larger RAM device -> max 3 workers
        assertEquals(3, JarvisDirectorEngine.maxWorkersForRamMb(6_144L))
        assertEquals(3, JarvisDirectorEngine.maxWorkersForRamMb(8_192L))

        val tasks = listOf("Build auth UI", "Build room db", "Add unit tests", "Update docs")
        val w4 = JarvisDirectorEngine.assignParallelSubagents(tasks, totalRamMb = 4_096L, projectSlug = "QuickCalc")
        assertEquals(2, w4.size)
        assertEquals(w4.map { it.worktreeBranch }.distinct().size, w4.size)
        assertEquals(w4.map { it.ownedPathScope }.distinct().size, w4.size)

        val w8 = JarvisDirectorEngine.assignParallelSubagents(tasks, totalRamMb = 8_192L, projectSlug = "QuickCalc")
        assertEquals(3, w8.size)
        val prompt = JarvisDirectorEngine.buildParallelSubagentsPrompt(w8, plan)
        assertTrue(prompt.contains("invoke_subagent"))
        assertTrue(prompt.contains("wt/quickcalc-w1"))
        assertTrue(prompt.contains("wt/quickcalc-w3"))
    }

    @Test
    fun toolRegistryDefinesFullContractForEveryJarvisTool() {
        val allNames = JarvisLiveProtocol.ALL_TOOL_NAMES
        assertEquals(35, allNames.size)
        for (name in allNames) {
            val spec = JarvisToolRegistry.specFor(name)
            assertNotNull("Missing tool spec for $name", spec)
            assertTrue("Timeout must be positive for $name", spec!!.timeoutMs > 0L)
            assertTrue("Output must be documented for $name", spec.output.isNotBlank())
            assertTrue("Error message must be documented for $name", spec.errorMessage.isNotBlank())
        }
        assertTrue(JarvisToolRegistry.supportsAsyncNonBlocking(JarvisLiveModel.GEMINI_LIVE_1))
    }
}
