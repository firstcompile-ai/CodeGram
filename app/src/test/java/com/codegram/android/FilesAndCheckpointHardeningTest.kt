package com.codegram.android

import com.codegram.android.agents.CodingAgentSystemPromptEngine
import com.codegram.android.data.AgentId
import com.codegram.android.data.BuildStatusChipState
import com.codegram.android.data.BuildStatusChipStateMachine
import com.codegram.android.data.InterruptedCheckpoint
import com.codegram.android.data.InterruptedCheckpointFormatter
import com.codegram.android.data.InterruptedCheckpointJson
import com.codegram.android.data.LiveBuildSnapshot
import com.codegram.android.data.SessionMode
import com.codegram.android.workspace.FileViewerKind
import com.codegram.android.workspace.WorkspaceFileManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilesAndCheckpointHardeningTest {

    @Test
    fun classifiesImagesBinariesOversizedAndTextFilesSafely() {
        assertEquals(FileViewerKind.IMAGE, WorkspaceFileManager.classifyFile("shot.png", 1024L))
        assertEquals(FileViewerKind.IMAGE, WorkspaceFileManager.classifyFile("photo.JPG", 5_000_000L))
        assertEquals(FileViewerKind.IMAGE, WorkspaceFileManager.classifyFile("anim.gif", 200_000L))
        assertEquals(FileViewerKind.IMAGE, WorkspaceFileManager.classifyFile("hero.webp", 200_000L))

        assertEquals(FileViewerKind.BINARY_UNSUPPORTED, WorkspaceFileManager.classifyFile("app-debug.apk", 12_000L))
        assertEquals(FileViewerKind.BINARY_UNSUPPORTED, WorkspaceFileManager.classifyFile("libwhisper.so", 50_000L))
        assertEquals(FileViewerKind.BINARY_UNSUPPORTED, WorkspaceFileManager.classifyFile("bundle.zip", 1000L))
        assertEquals(
            FileViewerKind.BINARY_UNSUPPORTED,
            WorkspaceFileManager.classifyFile("mystery.dat", 128L, byteArrayOf(0x41, 0x00, 0x42, 0x43))
        )

        assertEquals(
            FileViewerKind.TOO_LARGE,
            WorkspaceFileManager.classifyFile("huge.log", (WorkspaceFileManager.MAX_EDITABLE_BYTES + 1).toLong())
        )
        assertEquals(
            FileViewerKind.TEXT_EDITABLE,
            WorkspaceFileManager.classifyFile("MainActivity.kt", 12_000L, "package com.codegram\n".toByteArray())
        )
    }

    @Test
    fun checkpointRoundTripsBranchAndBuildStateAndInstructsGitStatusResume() {
        val cp = InterruptedCheckpoint(
            chatId = "task-99",
            sessionMode = SessionMode.TASK,
            originalUserPrompt = "Build PulseNotes APK",
            completedSteps = listOf("Created repo", "Added Room DAO"),
            remainingSteps = listOf("Run CI build", "Verify APK"),
            modifiedFiles = listOf("app/build.gradle.kts"),
            repoFullName = "firstcompile-ai/PulseNotes",
            branch = "main",
            lastBuildState = "IN_PROGRESS",
            workspacePath = "/root/chats/task-99/PulseNotes"
        )
        val encoded = InterruptedCheckpointJson.encode(cp)
        val decoded = InterruptedCheckpointJson.decode(encoded)
        assertNotNull(decoded)
        assertEquals("main", decoded!!.branch)
        assertEquals("IN_PROGRESS", decoded.lastBuildState)
        assertEquals("firstcompile-ai/PulseNotes", decoded.repoFullName)
        assertEquals(listOf("Created repo", "Added Room DAO"), decoded.completedSteps)

        val block = InterruptedCheckpointFormatter.buildContextBlock(decoded)
        assertTrue(block.contains("git status"))
        assertTrue(block.contains("Active branch: main"))
        assertTrue(block.contains("Last build state: IN_PROGRESS"))
    }

    @Test
    fun buildStatusChipShowsOnlyInTaskModeAndHidesOnSuccess() {
        val running = LiveBuildSnapshot(
            repoSlug = "firstcompile-ai/Demo",
            runId = 42L,
            status = "in_progress"
        )
        assertTrue(
            BuildStatusChipStateMachine.resolve(SessionMode.TASK, "firstcompile-ai/Demo", running) is BuildStatusChipState.Running
        )
        assertEquals(
            BuildStatusChipState.Hidden,
            BuildStatusChipStateMachine.resolve(SessionMode.CHAT, "firstcompile-ai/Demo", running)
        )

        val failed = running.copy(status = "completed", conclusion = "failure")
        val failedState = BuildStatusChipStateMachine.resolve(SessionMode.TASK, "firstcompile-ai/Demo", failed)
        assertTrue(failedState is BuildStatusChipState.FailedAutoFixing)
        assertEquals("Fixing Build...", (failedState as BuildStatusChipState.FailedAutoFixing).label)

        val passed = running.copy(status = "completed", conclusion = "success")
        assertEquals(
            BuildStatusChipState.Hidden,
            BuildStatusChipStateMachine.resolve(SessionMode.TASK, "firstcompile-ai/Demo", passed)
        )
    }

    @Test
    fun systemPromptIncludesAutonomousApkMonitorLoopWithoutForbiddenPatterns() {
        val sys = CodingAgentSystemPromptEngine.buildSystemPrompt(
            AgentId.AGY,
            "/root/workspace",
            sessionMode = com.codegram.android.data.SessionMode.TASK
        )
        assertTrue(sys.contains("gh run watch"))
        assertTrue(sys.contains("--log-failed"))
        assertTrue(sys.contains("conclusion == \"success\""))
        assertFalse(sys.contains("stdbuf"))
    }
}
