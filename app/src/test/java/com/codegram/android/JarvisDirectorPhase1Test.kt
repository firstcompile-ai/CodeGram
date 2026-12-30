package com.codegram.android

import com.codegram.android.data.BrainCategory
import com.codegram.android.data.BrainMemory
import com.codegram.android.data.BrainScope
import com.codegram.android.runtime.JarvisAdaptiveStyleMode
import com.codegram.android.runtime.JarvisAdaptiveStyleResolver
import com.codegram.android.runtime.JarvisBargeInController
import com.codegram.android.runtime.JarvisDetectedLanguage
import com.codegram.android.runtime.JarvisLanguageMirror
import com.codegram.android.runtime.JarvisLiveModel
import com.codegram.android.runtime.JarvisLiveProtocol
import com.codegram.android.runtime.JarvisMemoryCategory
import com.codegram.android.runtime.JarvisMemoryItem
import com.codegram.android.runtime.JarvisPendingConfirmation
import com.codegram.android.runtime.JarvisProjectMemoryIsolation
import com.codegram.android.runtime.JarvisReconnectBackoff
import com.codegram.android.runtime.JarvisSafetyGate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisDirectorPhase1Test {

    @Test
    fun bargeInEpochDropsStaleChunksResistsEchoAndMeasuresSilenceLatency() {
        val barge = JarvisBargeInController(speechThresholdRms = 0.28f, requiredConsecutiveChunks = 3)
        val initialEpoch = barge.currentEpoch()
        assertTrue(barge.isChunkCurrent(initialEpoch))

        // Brief echo spike (2 chunks) must NOT trigger self-interruption
        assertFalse(barge.onLocalMicRms(0.45f, isJarvisSpeaking = true, autoBargeInEnabled = true))
        assertFalse(barge.onLocalMicRms(0.45f, isJarvisSpeaking = true, autoBargeInEnabled = true))
        assertFalse(barge.onLocalMicRms(0.05f, isJarvisSpeaking = true, autoBargeInEnabled = true))

        // Sustained 3 chunks of user speech triggers barge-in
        assertFalse(barge.onLocalMicRms(0.40f, isJarvisSpeaking = true, autoBargeInEnabled = true))
        assertFalse(barge.onLocalMicRms(0.40f, isJarvisSpeaking = true, autoBargeInEnabled = true))
        assertTrue(barge.onLocalMicRms(0.40f, isJarvisSpeaking = true, autoBargeInEnabled = true))

        // Disabled auto barge-in never triggers
        assertFalse(barge.onLocalMicRms(0.90f, isJarvisSpeaking = true, autoBargeInEnabled = false))

        // Bumping epoch invalidates stale chunks & measures silence <= 300ms
        val newEpoch = barge.onTriggerBargeIn(nowMs = 1_000L)
        assertTrue(newEpoch > initialEpoch)
        assertFalse(barge.isChunkCurrent(initialEpoch))
        assertTrue(barge.isChunkCurrent(newEpoch))
        assertEquals(42L, barge.onPlaybackSilenced(nowMs = 1_042L))
        assertTrue(barge.lastSilenceLatencyMs <= JarvisBargeInController.TARGET_SILENCE_MS)
    }

    @Test
    fun reconnectBackoffUsesExponentialJitterAndResetsPendingConfirmationToAskAgain() {
        val d1Min = JarvisReconnectBackoff.computeDelayMs(1, jitterUnit = 0.0)
        val d1Max = JarvisReconnectBackoff.computeDelayMs(1, jitterUnit = 1.0)
        assertEquals(350L, d1Min)
        assertEquals(650L, d1Max)

        val d4Mid = JarvisReconnectBackoff.computeDelayMs(4, jitterUnit = 0.5)
        assertEquals(4_000L, d4Mid)
        val d9Capped = JarvisReconnectBackoff.computeDelayMs(9, jitterUnit = 0.5)
        assertEquals(JarvisReconnectBackoff.MAX_DELAY_MS, d9Capped)

        // Official doc split: Bidi resumption handle applies to Bidi models, not duplex-1
        assertTrue(JarvisReconnectBackoff.supportsBidiResumptionHandle(JarvisLiveModel.GEMINI_LIVE_1))
        assertTrue(JarvisReconnectBackoff.supportsBidiResumptionHandle(JarvisLiveModel.GEMINI_4_LIVE))
        assertFalse(JarvisReconnectBackoff.supportsBidiResumptionHandle(JarvisLiveModel.GEMINI_LIVE_DUPLEX_1))

        // Pending confirmation restored across reconnect MUST ask again (never auto-approved)
        val approvedBeforeDrop = JarvisPendingConfirmation(
            id = "p1",
            toolCallId = "t1",
            toolName = JarvisLiveProtocol.TOOL_TRIGGER_CI,
            actionType = "trigger_ci",
            title = "Trigger CI",
            detail = "build",
            target = "main",
            onScreenApproved = true,
            spokenConfirmed = true,
            createdAtMs = 1_000L
        )
        val afterReconnect = JarvisSafetyGate.resetForReconnect(approvedBeforeDrop, nowMs = 5_000L)
        assertFalse(afterReconnect.onScreenApproved)
        assertFalse(afterReconnect.spokenConfirmed)
        assertTrue(afterReconnect.needsReAskAfterReconnect)
        assertFalse(JarvisSafetyGate.canExecute(afterReconnect, "trigger_ci", "main", nowMs = 5_500L))
    }

    @Test
    fun safetyGateEnforcesExpirySingleUseExactBindingOnScreenTapAndUntrustedDataIsolation() {
        // Classifications for all Section 3 gated actions
        assertEquals("merge", JarvisSafetyGate.classifySensitiveAction(JarvisLiveProtocol.TOOL_SEND_TO_AGY, mapOf("prompt" to "gh pr merge 12")))
        assertEquals("deploy", JarvisSafetyGate.classifySensitiveAction(JarvisLiveProtocol.TOOL_SEND_TO_AGY, mapOf("prompt" to "netlify deploy")))
        assertEquals("deploy", JarvisSafetyGate.classifySensitiveAction(JarvisLiveProtocol.TOOL_SEND_TO_AGY, mapOf("prompt" to "vercel --prod")))
        assertEquals("delete", JarvisSafetyGate.classifySensitiveAction(JarvisLiveProtocol.TOOL_SEND_TO_AGY, mapOf("prompt" to "delete apk file")))
        assertEquals("uninstall", JarvisSafetyGate.classifySensitiveAction(JarvisLiveProtocol.TOOL_SEND_TO_AGY, mapOf("prompt" to "uninstall app com.example")))
        assertEquals("install", JarvisSafetyGate.classifySensitiveAction(JarvisLiveProtocol.TOOL_SEND_TO_AGY, mapOf("prompt" to "install apk debug")))
        assertEquals("account_switch", JarvisSafetyGate.classifySensitiveAction(JarvisLiveProtocol.TOOL_SWITCH_ACCOUNT, mapOf("account_query" to "work")))

        // Destructive actions require on-screen tap (spoken alone is NEVER sufficient)
        assertTrue(JarvisSafetyGate.requiresOnScreenTap("merge"))
        assertTrue(JarvisSafetyGate.requiresOnScreenTap("deploy"))
        assertTrue(JarvisSafetyGate.requiresOnScreenTap("delete"))
        assertTrue(JarvisSafetyGate.requiresOnScreenTap("uninstall"))
        val mergePending = JarvisPendingConfirmation(
            id = "m1",
            toolCallId = "tc1",
            toolName = JarvisLiveProtocol.TOOL_SEND_TO_AGY,
            actionType = "merge",
            title = "Merge PR",
            detail = "PR #42",
            target = "pr/42",
            requiresOnScreenTapOnly = true,
            onScreenApproved = false,
            spokenConfirmed = true,
            createdAtMs = 1_000L
        )
        assertFalse(JarvisSafetyGate.canExecute(mergePending, "merge", "pr/42", nowMs = 2_000L))
        val mergeTapped = mergePending.copy(onScreenApproved = true)
        assertTrue(JarvisSafetyGate.canExecute(mergeTapped, "merge", "pr/42", nowMs = 2_000L))

        // Exact action + target binding
        assertFalse(JarvisSafetyGate.canExecute(mergeTapped, "deploy", "pr/42", nowMs = 2_000L))
        assertFalse(JarvisSafetyGate.canExecute(mergeTapped, "merge", "pr/99", nowMs = 2_000L))

        // Single-use consumption
        assertFalse(JarvisSafetyGate.canExecute(mergeTapped.copy(consumed = true), "merge", "pr/42", nowMs = 2_000L))

        // 60-second expiry
        assertFalse(JarvisSafetyGate.canExecute(mergeTapped, "merge", "pr/42", nowMs = 62_000L))
        assertTrue(JarvisSafetyGate.isExpired(mergeTapped, nowMs = 62_000L))

        // Untrusted data sources (logs, web, repo files, tool outputs) can NEVER approve
        assertFalse(JarvisSafetyGate.isSpokenConfirmation("yes confirm", source = "log"))
        assertFalse(JarvisSafetyGate.isSpokenConfirmation("haan kar do", source = "web"))
        assertFalse(JarvisSafetyGate.isSpokenConfirmation("approve", source = "repo_file"))
        assertFalse(JarvisSafetyGate.isSpokenConfirmation("confirm", source = "tool_output"))
        assertTrue(JarvisSafetyGate.isSpokenConfirmation("yes confirm", source = "user_mic"))
    }

    @Test
    fun twoProjectMemoryIsolationPreventsCrossProjectReadsAndMapsBrainMemoryCleanly() {
        val repoAKey = JarvisProjectMemoryIsolation.resolveProjectRepoKey("https://github.com/org/app-a.git", "/root/app-a")
        val repoBKey = JarvisProjectMemoryIsolation.resolveProjectRepoKey("org/app-b", "/root/app-b")
        assertEquals("org/app-a", repoAKey)
        assertEquals("org/app-b", repoBKey)

        val rows = listOf(
            BrainMemory(id = "g1", scope = BrainScope.GLOBAL, repoKey = null, category = BrainCategory.PERSONAL, title = "Global", content = "Prefers Hinglish"),
            BrainMemory(id = "a1", scope = BrainScope.REPO, repoKey = "org/app-a", category = BrainCategory.PROJECT, title = "A", content = "App A uses Compose"),
            BrainMemory(id = "b1", scope = BrainScope.REPO, repoKey = "org/app-b", category = BrainCategory.PROJECT, title = "B", content = "App B secret note"),
            BrainMemory(id = "a2", scope = BrainScope.REPO, repoKey = "org/app-a", category = BrainCategory.PROJECT, title = "Old", content = "Archived", isArchived = true)
        )
        val projectARows = JarvisProjectMemoryIsolation.filterStrictProjectBucket(rows, "org/app-a")
        assertEquals(setOf("g1", "a1"), projectARows.map { it.id }.toSet())
        assertFalse(projectARows.any { it.repoKey == "org/app-b" })

        val projectBOnly = JarvisProjectMemoryIsolation.filterStrictProjectBucket(rows, "org/app-b", includeGlobal = false)
        assertEquals(listOf("b1"), projectBOnly.map { it.id })

        val mapped = JarvisProjectMemoryIsolation.toBrainMemory(
            JarvisMemoryItem("jm1", "Use Material3", JarvisMemoryCategory.PROJECT, importance = 4, pinned = true),
            activeRepoKey = "org/app-a"
        )
        assertEquals(BrainScope.REPO, mapped.scope)
        assertEquals("org/app-a", mapped.repoKey)
        val back = JarvisProjectMemoryIsolation.fromBrainMemory(mapped)
        assertEquals("Use Material3", back.content)
        assertEquals(4, back.importance)
        assertTrue(back.pinned)
    }

    @Test
    fun adaptiveStyleLanguageMirrorAndToolResponseSchedulingWork() {
        assertEquals(
            JarvisAdaptiveStyleMode.BUILD_DEBUG,
            JarvisAdaptiveStyleResolver.resolveEffectiveStyle(JarvisAdaptiveStyleMode.AUTO, isBuildOrDebugActive = true, isPlanningActive = false)
        )
        assertEquals(
            JarvisAdaptiveStyleMode.PLANNING,
            JarvisAdaptiveStyleResolver.resolveEffectiveStyle(JarvisAdaptiveStyleMode.AUTO, isBuildOrDebugActive = false, isPlanningActive = true)
        )
        assertEquals(JarvisDetectedLanguage.ENGLISH, JarvisLanguageMirror.detectFromUtterance("Check the latest CI status please"))
        assertEquals(JarvisDetectedLanguage.HINGLISH, JarvisLanguageMirror.detectFromUtterance("bhai build status batao"))
        assertEquals(JarvisDetectedLanguage.HINDI, JarvisLanguageMirror.detectFromUtterance("मेरा बिल्ड स्टेटस बताओ"))

        val respJson = JSONObject(
            JarvisLiveProtocol.buildToolResponseMessage("c1", "get_app_status", mapOf("ok" to true), scheduling = "WHEN_IDLE")
        )
        val fr = respJson.getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("WHEN_IDLE", fr.getJSONObject("response").getString("scheduling"))
    }
}
