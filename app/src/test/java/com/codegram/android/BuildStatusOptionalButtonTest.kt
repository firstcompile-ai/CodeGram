package com.codegram.android

import com.codegram.android.data.GitHubLiveBuildMonitor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BuildStatusOptionalButtonTest {

    @Test
    fun parseLatestRunJsonPrioritizesActiveRunOverNewerCompletedRun() {
        val json = """
            {
              "workflow_runs": [
                {
                  "id": 1002,
                  "run_number": 12,
                  "name": "Lint Check",
                  "head_branch": "main",
                  "event": "push",
                  "status": "completed",
                  "conclusion": "success",
                  "html_url": "https://github.com/org/app/actions/runs/1002",
                  "head_sha": "aaa"
                },
                {
                  "id": 1001,
                  "run_number": 11,
                  "name": "Android Debug Build",
                  "head_branch": "feat/demo",
                  "event": "workflow_dispatch",
                  "status": "in_progress",
                  "conclusion": null,
                  "html_url": "https://github.com/org/app/actions/runs/1001",
                  "head_sha": "bbb"
                }
              ]
            }
        """.trimIndent()
        val snap = GitHubLiveBuildMonitor.parseLatestRunJson(json, "org/app")
        assertNotNull(snap)
        assertEquals(1001L, snap!!.runId)
        assertEquals("in_progress", snap.status)
        assertEquals("Android Debug Build", snap.workflowName)
    }

    @Test
    fun parseLatestRunJsonFallsBackToNewestWhenNoneActive() {
        val json = """
            {
              "workflow_runs": [
                {
                  "id": 2002,
                  "run_number": 20,
                  "name": "Release Build",
                  "head_branch": "main",
                  "event": "push",
                  "status": "completed",
                  "conclusion": "success",
                  "html_url": "https://github.com/org/app/actions/runs/2002",
                  "head_sha": "ccc"
                }
              ]
            }
        """.trimIndent()
        val snap = GitHubLiveBuildMonitor.parseLatestRunJson(json, "org/app")
        assertNotNull(snap)
        assertEquals(2002L, snap!!.runId)
    }

    @Test
    fun stripShowsOptionalBuildStatusLabelAndMonitorPollsFiveRuns() {
        val base = File("app/src/main/java").takeIf { it.isDirectory } ?: File("src/main/java")
        val strip = File(base, "com/codegram/android/ui/workspace/ContextualWorkspaceStrip.kt").readText()
        val monitor = File(base, "com/codegram/android/data/GitHubLiveBuildMonitor.kt").readText()
        assertTrue(strip.contains("Build Status"))
        assertTrue(strip.contains("R.drawable.ic_cloud_build"))
        assertTrue(strip.contains("onOpenBuildStatus"))
        assertTrue(monitor.contains("actions/runs?per_page=5"))
    }
}
