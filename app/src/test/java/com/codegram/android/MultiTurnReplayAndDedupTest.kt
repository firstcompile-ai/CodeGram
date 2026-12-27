package com.codegram.android

import com.codegram.android.data.ApkArtifactMeta
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.TurnReplayDedupLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MultiTurnReplayAndDedupTest {

    @Test
    fun acpClientEnforcesAcceptingPromptOutputGateDuringSessionLoad() {
        val acpPy = listOf(
            File("src/main/assets/runtime/agy_acp_client.py"),
            File("app/src/main/assets/runtime/agy_acp_client.py")
        ).first { it.exists() }.readText()

        assertTrue(acpPy.contains("self._accepting_prompt_output: bool = False"))
        assertTrue(acpPy.contains("if not self._accepting_prompt_output:"))
        assertTrue(acpPy.contains("self._accepting_prompt_output = True"))
        assertTrue(acpPy.contains("self._accepting_prompt_output = False"))
    }

    @Test
    fun scopesDeliverableFilesStrictlyToCurrentTurn() {
        assertFalse(TurnReplayDedupLogic.isFileFromCurrentTurn(fileLastModifiedMs = 1_000L, turnStartedAtMillis = 5_000L))
        assertTrue(TurnReplayDedupLogic.isFileFromCurrentTurn(fileLastModifiedMs = 5_000L, turnStartedAtMillis = 5_000L))
        assertTrue(TurnReplayDedupLogic.isFileFromCurrentTurn(fileLastModifiedMs = 9_500L, turnStartedAtMillis = 5_000L))
    }

    @Test
    fun deduplicatesApkCardsAndCiRunChipsPerThreadAcrossFollowUpReplies() {
        val runUrl = "https://github.com/firstcompile-ai/PulseNotes/actions/runs/123456"
        val m1 = ChatMessage(
            id = "a1",
            conversationId = "c1",
            role = "assistant",
            content = "Build passed! Run #1: $runUrl",
            createdAt = 1000L
        )
        val m2 = ChatMessage(
            id = "a2",
            conversationId = "c1",
            role = "assistant",
            content = "Glad you liked it! Still referencing $runUrl",
            createdAt = 5000L
        )
        val apkMap = mapOf(
            "firstcompile-ai/PulseNotes:123456" to ApkArtifactMeta(
                id = "firstcompile-ai/PulseNotes:123456",
                repoSlug = "firstcompile-ai/PulseNotes",
                runId = 123456L,
                runNumber = 1,
                fileName = "PulseNotes-debug-1.apk",
                stagedPath = "/data/files/apks/PulseNotes-debug-1.apk",
                htmlUrl = runUrl
            )
        )
        val apkOwners = TurnReplayDedupLogic.resolveFirstMessageIdByApkCard(listOf(m1, m2), apkMap)
        assertEquals(setOf("a1"), apkOwners.keys)
        assertFalse("a2" in apkOwners)

        val ciOwners = TurnReplayDedupLogic.resolveFirstMessageIdByCiChip(listOf(m1, m2))
        assertEquals(setOf("a1"), ciOwners)
    }

    @Test
    fun filtersFileChipsStrictlyToCurrentTurnEditsAndNeverPreExistingFiles() {
        val acpPy = listOf(
            File("src/main/assets/runtime/agy_acp_client.py"),
            File("app/src/main/assets/runtime/agy_acp_client.py")
        ).first { it.exists() }.readText()
        assertFalse(acpPy.contains("allow_older=True"))
        assertFalse(acpPy.contains("_turn_started_wall - 10.0"))
        assertFalse(acpPy.contains("_turn_started_wall - 1.0"))

        val mtimes = mapOf(
            "build.yml" to 1_000L,
            "pty_test.txt" to 2_500L,
            "NewFile.kt" to 5_000L,
            "EditedFile.kt" to 7_200L
        )
        val chips = TurnReplayDedupLogic.filterCurrentTurnFileChips(
            diffPaths = listOf("build.yml", "NewFile.kt"),
            editedTreePaths = listOf("pty_test.txt", "EditedFile.kt", "NewFile.kt"),
            turnStartedAtMillis = 5_000L,
            resolveLastModifiedMs = { mtimes[it] }
        )
        assertEquals(listOf("NewFile.kt", "EditedFile.kt"), chips)
    }
}
