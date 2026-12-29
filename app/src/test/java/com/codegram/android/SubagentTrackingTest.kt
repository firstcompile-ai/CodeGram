package com.codegram.android

import com.codegram.android.data.StepStatus
import com.codegram.android.data.SubagentTaskInfo
import com.codegram.android.data.SubagentTrackingLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SubagentTrackingTest {

    private fun resolveSource(relPath: String): File {
        val candidates = listOf(
            File("src/main/$relPath"),
            File("app/src/main/$relPath")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Source file not found: $relPath (cwd=${File(".").absolutePath})")
    }

    @Test
    fun upsert_mergesByIdAndChildIdPreservingMetadata() {
        val initial = SubagentTaskInfo(
            id = "call_123",
            role = "Codebase Researcher",
            status = StepStatus.RUNNING,
            summary = "Type: research",
            typeName = "research",
            promptPreview = "Find all references to SubagentsBottomSheet",
            startedAtMs = 1000L
        )
        val afterFirst = SubagentTrackingLogic.upsert(emptyList(), initial)
        assertEquals(1, afterFirst.size)

        val childUpdate = SubagentTaskInfo(
            id = "da8afdf1-f6eb-46f9-a6d8-078e70e7ee8d",
            childId = "da8afdf1-f6eb-46f9-a6d8-078e70e7ee8d",
            role = "Subagent da8afdf1",
            status = StepStatus.RUNNING,
            summary = "ls -la /root/workspace",
            toolCount = 2,
            activeTool = "ls -la /root/workspace"
        )
        // First bind childId explicitly via call_123 update, then update by childId.
        val bound = SubagentTrackingLogic.upsert(
            afterFirst,
            initial.copy(childId = "da8afdf1-f6eb-46f9-a6d8-078e70e7ee8d", toolCount = 1)
        )
        val merged = SubagentTrackingLogic.upsert(bound, childUpdate)
        assertEquals(1, merged.size)
        assertEquals("Codebase Researcher", merged[0].role)
        assertEquals("research", merged[0].typeName)
        assertEquals("Find all references to SubagentsBottomSheet", merged[0].promptPreview)
        assertEquals("da8afdf1-f6eb-46f9-a6d8-078e70e7ee8d", merged[0].childId)
        assertEquals(2, merged[0].toolCount)
        assertEquals("ls -la /root/workspace", merged[0].activeTool)
        assertEquals(1000L, merged[0].startedAtMs)
    }

    @Test
    fun finalize_transitionsRunningSubagentsCleanlyOnAllTerminalStates() {
        val list = listOf(
            SubagentTaskInfo("s1", "Done Agent", StepStatus.DONE, "Finished", toolCount = 3),
            SubagentTaskInfo("s2", "Live Agent", StepStatus.RUNNING, "Running grep", activeTool = "grep")
        )

        val completed = SubagentTrackingLogic.finalizeForCompleted(list)
        assertEquals(StepStatus.DONE, completed[0].status)
        assertEquals(StepStatus.DONE, completed[1].status)
        assertEquals("", completed[1].activeTool)

        val stopped = SubagentTrackingLogic.finalizeForStopped(list)
        assertEquals(StepStatus.DONE, stopped[0].status)
        assertEquals(StepStatus.STOPPED, stopped[1].status)
        assertEquals("", stopped[1].activeTool)

        val failed = SubagentTrackingLogic.finalizeForFailed(list)
        assertEquals(StepStatus.DONE, failed[0].status)
        assertEquals(StepStatus.ERROR, failed[1].status)
        assertEquals("", failed[1].activeTool)

        val restarted = SubagentTrackingLogic.finalizeDeadTurnAfterRestart(list)
        assertEquals(0, SubagentTrackingLogic.activeCount(restarted))
        assertEquals(StepStatus.STOPPED, restarted[1].status)
    }

    @Test
    fun pillLabel_andStatusFromWire_reflectExactRealCounts() {
        assertEquals("1 subagent running", SubagentTrackingLogic.pillLabel(listOf(
            SubagentTaskInfo("1", "R", StepStatus.RUNNING, "")
        )))
        assertEquals("2 subagents running", SubagentTrackingLogic.pillLabel(listOf(
            SubagentTaskInfo("1", "R", StepStatus.RUNNING, ""),
            SubagentTaskInfo("2", "R2", StepStatus.RUNNING, ""),
            SubagentTaskInfo("3", "R3", StepStatus.DONE, "")
        )))
        assertEquals("1 subagent", SubagentTrackingLogic.pillLabel(listOf(
            SubagentTaskInfo("1", "R", StepStatus.DONE, "")
        )))
        assertEquals("2 subagents", SubagentTrackingLogic.pillLabel(listOf(
            SubagentTaskInfo("1", "R", StepStatus.DONE, ""),
            SubagentTaskInfo("2", "R2", StepStatus.ERROR, "")
        )))

        assertEquals(StepStatus.DONE, SubagentTrackingLogic.statusFromWire("completed"))
        assertEquals(StepStatus.ERROR, SubagentTrackingLogic.statusFromWire("failed"))
        assertEquals(StepStatus.STOPPED, SubagentTrackingLogic.statusFromWire("cancelled"))
        assertEquals(StepStatus.RUNNING, SubagentTrackingLogic.statusFromWire("in_progress"))
    }

    @Test
    fun persistence_isolatesChatsAndCapsAtThirty() {
        val map = linkedMapOf<String, List<SubagentTaskInfo>>()
        for (i in 1..38) {
            map["chat_$i"] = listOf(
                SubagentTaskInfo(
                    id = "sub_$i",
                    role = "Worker $i",
                    status = StepStatus.DONE,
                    summary = "Done $i",
                    typeName = "research",
                    toolCount = i
                )
            )
        }
        val decoded = SubagentTrackingLogic.decodeByChat(SubagentTrackingLogic.encodeByChat(map))
        assertEquals(SubagentTrackingLogic.MAX_PERSISTED_CHATS, decoded.size)
        assertNull(decoded["chat_1"])
        assertNotNull(decoded["chat_38"])
        assertEquals("Worker 38", decoded["chat_38"]!![0].role)
        assertEquals(38, decoded["chat_38"]!![0].toolCount)
    }

    @Test
    fun staticWiring_subagentsEndToEndWithoutFakeData() {
        val pySrc = resolveSource("assets/runtime/agy_acp_client.py").readText()
        assertTrue(pySrc.contains("SUBAGENT_TOOL_NAMES"))
        assertTrue(pySrc.contains("def _extract_subagent_child_prefix("))
        assertTrue(pySrc.contains("\"type\": \"subagent_update\""))

        val bridgeSrc = resolveSource("java/com/codegram/android/pty/StdioAgentBridge.kt").readText()
        assertTrue(bridgeSrc.contains("\"subagent_update\" -> parseSubagentUpdate(obj)"))

        val sheetSrc = resolveSource("java/com/codegram/android/ui/chat/Phase3SheetsAndViewers.kt").readText()
        assertTrue(sheetSrc.contains("fun SubagentsLivePill("))
        assertTrue(sheetSrc.contains("R.drawable.ic_check"))
        assertFalse(sheetSrc.contains("moveTaskToBack("))

        val chatSrc = resolveSource("java/com/codegram/android/ui/chat/ChatScreen.kt").readText()
        assertTrue(chatSrc.contains("SubagentsLivePill("))
    }
}
