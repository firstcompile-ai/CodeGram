package com.codegram.android

import com.codegram.android.data.GitHubLiveBuildMonitor
import com.codegram.android.data.LiveBuildRepoDetector
import com.codegram.android.data.LiveBuildSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveBuildMonitorUpgradeTest {

    @Test
    fun detectsRepoSlugsAndPushEventsFromLiveTaskOutput() {
        assertEquals(
            "firstcompile-ai/PulseNotes",
            LiveBuildRepoDetector.extractRepoSlug("Watch run: https://github.com/firstcompile-ai/PulseNotes/actions/runs/987654")
        )
        assertEquals(
            "firstcompile-ai/NewApp",
            LiveBuildRepoDetector.extractRepoSlug("gh repo create --private firstcompile-ai/NewApp --source=. --push")
        )
        assertEquals(
            "firstcompile-ai/DemoRepo",
            LiveBuildRepoDetector.extractRepoSlug("To https://github.com/firstcompile-ai/DemoRepo.git\n   a1b2c3d..e4f5g6h main -> main")
        )
        assertTrue(LiveBuildRepoDetector.isPushOrCiEvent("git push -u origin main"))
        assertTrue(LiveBuildRepoDetector.isPushOrCiEvent("gh repo create firstcompile-ai/NewApp"))
        assertTrue(LiveBuildRepoDetector.isPushOrCiEvent("https://github.com/a/b/actions/runs/123"))
        assertFalse(LiveBuildRepoDetector.isPushOrCiEvent("ls -la"))
    }

    @Test
    fun keepsPollingDuringActiveTaskTurnAndPostPushGraceWindow() {
        val now = 100_000L
        val graceUntil = now + LiveBuildRepoDetector.POST_PUSH_GRACE_WINDOW_MS

        // Stays alive when no run is queued yet inside 60s grace window
        assertTrue(
            LiveBuildRepoDetector.shouldContinuePolling(
                repoSlug = "firstcompile-ai/NewApp",
                latest = null,
                isSheetOpen = false,
                isTaskTurnActive = false,
                isAutoFixing = false,
                postPushGraceUntilMs = graceUntil,
                graceBaselineRunId = 0L,
                nowMs = now
            )
        )

        // Stays alive if previous PASSED run #1 has not yet been replaced by pushed run #2
        val oldPassed = LiveBuildSnapshot(
            repoSlug = "firstcompile-ai/NewApp",
            runId = 10L,
            status = "completed",
            conclusion = "success"
        )
        assertTrue(
            LiveBuildRepoDetector.shouldContinuePolling(
                repoSlug = "firstcompile-ai/NewApp",
                latest = oldPassed,
                isSheetOpen = false,
                isTaskTurnActive = false,
                isAutoFixing = false,
                postPushGraceUntilMs = graceUntil,
                graceBaselineRunId = 10L,
                nowMs = now
            )
        )

        // Stops once NEW run #2 passes
        val newPassed = oldPassed.copy(runId = 11L)
        assertFalse(
            LiveBuildRepoDetector.shouldContinuePolling(
                repoSlug = "firstcompile-ai/NewApp",
                latest = newPassed,
                isSheetOpen = false,
                isTaskTurnActive = false,
                isAutoFixing = false,
                postPushGraceUntilMs = graceUntil,
                graceBaselineRunId = 10L,
                nowMs = now
            )
        )

        // Stays alive while Task turn is active even after grace window expires
        assertTrue(
            LiveBuildRepoDetector.shouldContinuePolling(
                repoSlug = "firstcompile-ai/NewApp",
                latest = newPassed,
                isSheetOpen = false,
                isTaskTurnActive = true,
                isAutoFixing = false,
                postPushGraceUntilMs = now - 1_000L,
                graceBaselineRunId = 10L,
                nowMs = now
            )
        )

        // Stops once grace expired, turn finished, sheet closed, and build passed
        assertFalse(
            LiveBuildRepoDetector.shouldContinuePolling(
                repoSlug = "firstcompile-ai/NewApp",
                latest = newPassed,
                isSheetOpen = false,
                isTaskTurnActive = false,
                isAutoFixing = false,
                postPushGraceUntilMs = now - 1_000L,
                graceBaselineRunId = 10L,
                nowMs = now
            )
        )
    }

    @Test
    fun parsesJobTimingAndDurationFromJobsApiPayload() {
        val json = """
            {
              "jobs": [
                {
                  "id": 42,
                  "name": "Build Signed Debug APK",
                  "status": "completed",
                  "conclusion": "success",
                  "started_at": "2026-12-27T15:00:00Z",
                  "completed_at": "2026-12-27T15:02:15Z",
                  "steps": [
                    {
                      "number": 1,
                      "name": "Checkout",
                      "status": "completed",
                      "conclusion": "success",
                      "started_at": "2026-12-27T15:00:00Z",
                      "completed_at": "2026-12-27T15:00:05Z"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val jobs = GitHubLiveBuildMonitor.parseJobsAndStepsJson(json)
        assertEquals(1, jobs.size)
        assertEquals(135L, jobs[0].durationSec)
        assertEquals(5L, jobs[0].steps[0].durationSec)
        assertEquals(1, jobs[0].steps[0].number)
    }
}
