package com.codegram.android

import com.codegram.android.data.AgentId
import com.codegram.android.data.ApprovalOption
import com.codegram.android.data.ApprovalPolicy
import com.codegram.android.data.ApprovalRequest
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.Conversation
import com.codegram.android.data.LiveStatusLabelFormatter
import com.codegram.android.data.LiveStatusTracker
import com.codegram.android.data.RunningToolSnapshot
import com.codegram.android.data.SessionMode
import com.codegram.android.pty.ActiveSessionHandle
import com.codegram.android.pty.AgentEvent
import com.codegram.android.pty.SessionExecutionManager
import com.codegram.android.pty.SessionLifecycleCallbacks
import com.codegram.android.pty.SessionPersistence
import com.codegram.android.pty.SessionTurnRequest
import com.codegram.android.pty.SessionTurnRunner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStatusLabelFormatterTest {

    @Test
    fun mapsEveryToolCategoryAndMissingTargetsToBareVerbs() {
        val ws = "/root/workspace/demo"

        assertEquals(
            "Exploring app/src",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("1", "list_dir", "list", detail = "$ws/app/src"), ws)
        )
        assertEquals(
            "Exploring",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("1", "list_dir", "list"), ws)
        )
        assertEquals(
            "Searching auth_token",
            LiveStatusLabelFormatter.formatTool(
                RunningToolSnapshot("2", "grep_search", "search", summary = "Searching for auth_token", detail = "$ws/app"),
                ws
            )
        )
        assertEquals(
            "Searching",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("2", "grep_search", "search", summary = "Searching code", detail = "$ws/app"), ws)
        )
        assertEquals(
            "Reading MainActivity.kt",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("3", "read_file", "read", detail = "$ws/app/MainActivity.kt"), ws)
        )
        assertEquals(
            "Reading",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("3", "read_file", "read"), ws)
        )
        // write_file does not prove file is new -> Editing
        assertEquals(
            "Editing notes.md",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("4", "write_file", "write", detail = "$ws/notes.md"), ws)
        )
        // Explicit new file proof -> Creating
        assertEquals(
            "Creating notes.md",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("5", "write_file", "write", detail = "$ws/notes.md", isNewFile = true), ws)
        )
        assertEquals(
            "Creating fresh.kt",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("6", "create_file", "create", detail = "$ws/fresh.kt"), ws)
        )
        assertEquals(
            "Deleting temp.txt",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("7", "delete_file", "delete", detail = "$ws/temp.txt"), ws)
        )
        assertEquals(
            "Deleting",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("7", "delete_file", "delete"), ws)
        )
        assertEquals(
            "Generating image\u2026",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("8", "generate_image", "other", detail = "a car"), ws)
        )
        assertEquals(
            "Browsing developer.android.com",
            LiveStatusLabelFormatter.formatTool(
                RunningToolSnapshot("9", "fetch_url", "other", detail = "https://developer.android.com/guide?token=abc123#top"),
                ws
            )
        )
        assertEquals(
            "Browsing",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("9", "fetch_url", "other"), ws)
        )
        assertEquals(
            "Calling create_issue",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("10", "mcp__github__create_issue", "other"), ws)
        )
        assertEquals(
            "Working\u2026",
            LiveStatusLabelFormatter.formatTool(RunningToolSnapshot("11", "custom_opaque_action", "other"), ws)
        )
    }

    @Test
    fun matchesSpecialShellCommandsAndRedactsSecretsAndMultilineSetup() {
        assertEquals(
            "Building APK",
            LiveStatusLabelFormatter.formatShellCommand("./gradlew assembleDebug --stacktrace")
        )
        assertEquals(
            "Running tests",
            LiveStatusLabelFormatter.formatShellCommand("./gradlew :app:testDebugUnitTest")
        )
        assertEquals(
            "Syncing Git",
            LiveStatusLabelFormatter.formatShellCommand("git pull --ff-only origin main")
        )
        assertEquals(
            "Installing requests",
            LiveStatusLabelFormatter.formatShellCommand("pip3 install -q requests")
        )
        assertEquals(
            "Installing binutils",
            LiveStatusLabelFormatter.formatShellCommand("apt-get install -y --no-install-recommends binutils")
        )
        assertEquals(
            "Running",
            LiveStatusLabelFormatter.formatShellCommand("")
        )

        val multiline = """
            # prepare environment
            export GITHUB_TOKEN=ghp_12345678901234567890
            API_KEY=sk-abcdef1234567890 ./gradlew assembleRelease
        """.trimIndent()
        assertEquals("Building APK", LiveStatusLabelFormatter.formatShellCommand(multiline))

        val secretCurl = LiveStatusLabelFormatter.formatShellCommand(
            """curl -H "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig" "https://api.example.com/v1/data?api_key=TOPSECRET""""
        )
        assertFalse(secretCurl.contains("Bearer", ignoreCase = true))
        assertFalse(secretCurl.contains("Authorization", ignoreCase = true))
        assertFalse(secretCurl.contains("TOPSECRET"))
        assertFalse(secretCurl.contains("?"))
        assertFalse(secretCurl.contains("eyJ"))
        assertTrue(secretCurl.startsWith("Running curl"))
    }

    @Test
    fun tracksParallelToolsIgnoresLateUpdatesAndPermissionOverrides() {
        val tracker = LiveStatusTracker()
        assertEquals("Thinking\u2026", tracker.beginTurn("/root/workspace/app"))
        // Repeated thought chunk emits null (only emits on change)
        assertNull(tracker.onThought())

        assertEquals(
            "Reading A.kt",
            tracker.onToolStart(RunningToolSnapshot("a", "read_file", "read", detail = "/root/workspace/app/A.kt"))
        )
        // Tool B starts while Tool A is still running -> B wins
        assertEquals(
            "Editing B.kt",
            tracker.onToolStart(RunningToolSnapshot("b", "edit_file", "edit", detail = "/root/workspace/app/B.kt"))
        )
        // Update for older still-running Tool A must NOT steal focus from newer Tool B
        assertNull(
            tracker.onToolStart(RunningToolSnapshot("a", "read_file", "read", detail = "/root/workspace/app/A.kt"))
        )
        // Pending approval overrides active tool label
        assertEquals("Waiting for approval", tracker.onPendingApproval(true))
        assertEquals("Editing B.kt", tracker.onPendingApproval(false))

        // Token while tool is running keeps showing active tool
        assertNull(tracker.onToken())

        // Finish B -> falls back to still-running A
        assertEquals("Reading A.kt", tracker.onToolEnd("b"))
        // Late update for finished B is ignored
        assertNull(tracker.onToolStart(RunningToolSnapshot("b", "edit_file", "edit", detail = "/root/workspace/app/B.kt")))
        // Finish A -> falls back to current phase (GENERATING)
        assertEquals("Generating\u2026", tracker.onToolEnd("a"))
        // Repeated token emits null
        assertNull(tracker.onToken())
        // Clear resets to empty
        assertEquals("", tracker.clear())
        assertNull(tracker.clear())
    }

    @Test
    fun redactsAllSecretFormsWithoutLeakingValues() {
        val cases = listOf(
            "API_KEY=abc cmd" to listOf("API_KEY", "abc"),
            "export TOKEN=abc && cmd" to listOf("TOKEN", "abc", "export"),
            """curl -H "Authorization: Bearer abc" https://example.com/status""" to listOf("Authorization", "Bearer", "abc"),
            """curl --header="Authorization: Bearer abc" https://example.com/status""" to listOf("Authorization", "Bearer", "abc", "--header"),
            "tool --token=abc run" to listOf("--token", "abc"),
            "tool --password abc run" to listOf("--password", "abc"),
            "curl https://user:pass@example.com/api" to listOf("user:pass", "pass@"),
            "curl https://example.com/api?token=abc&sig=xyz" to listOf("?", "token=", "abc", "sig=xyz")
        )
        for ((cmd, forbidden) in cases) {
            val label = LiveStatusLabelFormatter.formatShellCommand(cmd)
            assertFalse("Must stay single line for: $cmd", label.contains('\n') || label.contains('\r'))
            for (bad in forbidden) {
                assertFalse("Label '$label' leaked '$bad' from '$cmd'", label.contains(bad, ignoreCase = true))
            }
        }
        val browseHost = LiveStatusLabelFormatter.formatTool(
            RunningToolSnapshot("w1", "fetch_url", "other", detail = "https://user:pass@example.com/api?token=abc&sig=xyz")
        )
        assertEquals("Browsing example.com", browseHost)
    }

    @Test
    fun keepsParallelToolOrderingWhenOlderUpdatesOrFinishes() {
        val tracker = LiveStatusTracker()
        assertEquals("Thinking\u2026", tracker.beginTurn("/root/workspace/app"))
        assertEquals(
            "Reading First.kt",
            tracker.onToolStart(RunningToolSnapshot("t1", "read_file", "read", detail = "/root/workspace/app/First.kt"))
        )
        assertEquals(
            "Editing Second.kt",
            tracker.onToolStart(RunningToolSnapshot("t2", "edit_file", "edit", detail = "/root/workspace/app/Second.kt"))
        )
        // Updating older still-running tool must keep newer tool displayed
        assertNull(
            tracker.onToolStart(RunningToolSnapshot("t1", "read_file", "read", detail = "/root/workspace/app/FirstUpdated.kt"))
        )
        assertEquals("Editing Second.kt", tracker.currentLabel())
        // Finishing older tool must keep newer tool displayed
        assertNull(tracker.onToolEnd("t1"))
        assertEquals("Editing Second.kt", tracker.currentLabel())
        // Finishing newer tool falls back to current phase
        assertEquals("Working\u2026", tracker.onToolEnd("t2"))
    }

    @Test
    fun ignoresLateEventsFromFinishedTools() {
        val tracker = LiveStatusTracker()
        tracker.beginTurn("/root/workspace/app")
        assertEquals(
            "Reading One.kt",
            tracker.onToolStart(RunningToolSnapshot("done-1", "read_file", "read", detail = "/root/workspace/app/One.kt"))
        )
        assertEquals("Working\u2026", tracker.onToolEnd("done-1"))
        assertNull(
            tracker.onToolStart(RunningToolSnapshot("done-1", "edit_file", "edit", detail = "/root/workspace/app/Late.kt"))
        )
        assertEquals("Working\u2026", tracker.currentLabel())
    }

    @Test
    fun permissionPendingShowsWaitingAndAllowOrDenyRestoreState() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val emitRef = CompletableDeferred<suspend (AgentEvent) -> Unit>()
        val mgr = createManager(object : SessionTurnRunner {
            override suspend fun runTurn(
                handle: ActiveSessionHandle,
                request: SessionTurnRequest,
                onEvent: suspend (AgentEvent) -> Unit
            ) {
                emitRef.complete(onEvent)
                release.await()
            }
            override fun stop(chatId: String) { release.complete(Unit) }
            override fun sendApproval(chatId: String, requestId: String, decision: String) = Unit
        })

        val handle = mgr.startSession(
            SessionTurnRequest(
                chatId = "perm-chat",
                title = "Perm test",
                agentId = AgentId.AGY,
                workspacePath = "/root/workspace/app",
                sessionMode = SessionMode.TASK,
                promptText = "edit",
                visibleUserText = "edit",
                approvalPolicy = ApprovalPolicy.ASK
            ),
            isExistingConversation = false
        )
        val emit = withTimeout(2_000L) { emitRef.await() }
        val options = listOf(
            ApprovalOption("allow_once", "Allow once", "allow_once"),
            ApprovalOption("reject_once", "Reject", "reject_once")
        )
        emit(AgentEvent.ToolStart("t1", "edit_file", "Editing", detail = "/root/workspace/app/Main.kt", kind = "edit"))
        assertEquals("Editing Main.kt", handle.liveStatusText.value)

        // Allow restores active tool
        emit(AgentEvent.Approval("req-allow", "edit Main.kt", "/root/workspace/app", "edit_file", options, "edit", "perm-chat"))
        assertEquals("Waiting for approval", handle.liveStatusText.value)
        assertTrue(mgr.respondToApproval("perm-chat", "req-allow", "allow_once"))
        assertEquals("Editing Main.kt", handle.liveStatusText.value)

        // Deny also leaves Waiting for approval and restores active tool
        emit(AgentEvent.Approval("req-deny", "rm tmp.txt", "/root/workspace/app", "run_command", options, "execute", "perm-chat"))
        assertEquals("Waiting for approval", handle.liveStatusText.value)
        assertTrue(mgr.respondToApproval("perm-chat", "req-deny", "reject_once"))
        assertEquals("Editing Main.kt", handle.liveStatusText.value)

        mgr.hardCancelSession("perm-chat")
    }

    @Test
    fun completeCancelErrorAndProcessExitAllClearStatus() = runBlocking {
        // 1. Complete
        val completeMgr = createManager(object : SessionTurnRunner {
            override suspend fun runTurn(handle: ActiveSessionHandle, request: SessionTurnRequest, onEvent: suspend (AgentEvent) -> Unit) {
                onEvent(AgentEvent.ToolStart("c1", "read_file", "Reading", detail = "/root/workspace/app/A.kt", kind = "read"))
                onEvent(AgentEvent.TurnDone(handle.activeTurnId, "completed"))
            }
            override fun stop(chatId: String) = Unit
            override fun sendApproval(chatId: String, requestId: String, decision: String) = Unit
        })
        val hComplete = completeMgr.startSession(sampleRequest("done-chat", 100L), false)
        withTimeout(2_000L) { hComplete.job?.join() }
        assertEquals("", hComplete.liveStatusText.value)

        // 2. Cancel
        val cancelStarted = CompletableDeferred<Unit>()
        val cancelMgr = createManager(object : SessionTurnRunner {
            override suspend fun runTurn(handle: ActiveSessionHandle, request: SessionTurnRequest, onEvent: suspend (AgentEvent) -> Unit) {
                onEvent(AgentEvent.ToolStart("c2", "read_file", "Reading", detail = "/root/workspace/app/B.kt", kind = "read"))
                cancelStarted.complete(Unit)
                awaitCancellation()
            }
            override fun stop(chatId: String) = Unit
            override fun sendApproval(chatId: String, requestId: String, decision: String) = Unit
        })
        val hCancel = cancelMgr.startSession(sampleRequest("cancel-chat", 200L), false)
        withTimeout(2_000L) { cancelStarted.await() }
        assertEquals("Reading B.kt", hCancel.liveStatusText.value)
        cancelMgr.hardCancelSession("cancel-chat")
        withTimeout(2_000L) { hCancel.job?.join() }
        assertEquals("", hCancel.liveStatusText.value)

        // 3. Error event
        val errorMgr = createManager(object : SessionTurnRunner {
            override suspend fun runTurn(handle: ActiveSessionHandle, request: SessionTurnRequest, onEvent: suspend (AgentEvent) -> Unit) {
                onEvent(AgentEvent.ToolStart("c3", "read_file", "Reading", detail = "/root/workspace/app/C.kt", kind = "read"))
                onEvent(AgentEvent.Error("boom"))
            }
            override fun stop(chatId: String) = Unit
            override fun sendApproval(chatId: String, requestId: String, decision: String) = Unit
        })
        val hError = errorMgr.startSession(sampleRequest("err-chat", 300L), false)
        withTimeout(2_000L) { hError.job?.join() }
        assertEquals("", hError.liveStatusText.value)

        // 4. Unexpected process exit (exception thrown by runner)
        val exitMgr = createManager(object : SessionTurnRunner {
            override suspend fun runTurn(handle: ActiveSessionHandle, request: SessionTurnRequest, onEvent: suspend (AgentEvent) -> Unit) {
                onEvent(AgentEvent.ToolStart("c4", "read_file", "Reading", detail = "/root/workspace/app/D.kt", kind = "read"))
                throw IllegalStateException("PRoot exited unexpectedly")
            }
            override fun stop(chatId: String) = Unit
            override fun sendApproval(chatId: String, requestId: String, decision: String) = Unit
        })
        val hExit = exitMgr.startSession(sampleRequest("exit-chat", 400L), false)
        withTimeout(2_000L) { hExit.job?.join() }
        assertEquals("", hExit.liveStatusText.value)
    }

    @Test
    fun twoConcurrentThreadsNeverShareStatusOrTimer() = runBlocking {
        val readyA = CompletableDeferred<Unit>()
        val readyB = CompletableDeferred<Unit>()
        val mgr = createManager(object : SessionTurnRunner {
            override suspend fun runTurn(handle: ActiveSessionHandle, request: SessionTurnRequest, onEvent: suspend (AgentEvent) -> Unit) {
                if (handle.chatId == "chat-A") {
                    onEvent(AgentEvent.ToolStart("ta", "read_file", "Reading", detail = "/root/workspace/app/Alpha.kt", kind = "read"))
                    readyA.complete(Unit)
                } else {
                    onEvent(AgentEvent.ToolStart("tb", "edit_file", "Editing", detail = "/root/workspace/app/Beta.kt", kind = "edit"))
                    readyB.complete(Unit)
                }
                awaitCancellation()
            }
            override fun stop(chatId: String) = Unit
            override fun sendApproval(chatId: String, requestId: String, decision: String) = Unit
        })

        val handleA = mgr.startSession(sampleRequest("chat-A", 1_000L), false)
        val handleB = mgr.startSession(sampleRequest("chat-B", 5_000L), false)
        withTimeout(2_000L) {
            readyA.await()
            readyB.await()
        }

        assertEquals("Reading Alpha.kt", handleA.liveStatusText.value)
        assertEquals("Editing Beta.kt", handleB.liveStatusText.value)
        assertEquals(1_000L, handleA.turnStartedAtMs)
        assertEquals(5_000L, handleB.turnStartedAtMs)

        // Stopping chat-A clears only chat-A; chat-B keeps its own status and timer
        mgr.hardCancelSession("chat-A")
        assertEquals("", handleA.liveStatusText.value)
        assertEquals("Editing Beta.kt", handleB.liveStatusText.value)
        assertEquals(5_000L, handleB.turnStartedAtMs)

        mgr.hardCancelSession("chat-B")
    }

    @Test
    fun multilineAndVeryLongCommandsStayOneSafeLine() {
        val multiline = """
            # comment line
            set -euo pipefail
            cd /root/workspace/app
            export SECRET_TOKEN=ghp_12345678901234567890
            ./gradlew :app:testDebugUnitTest --info
        """.trimIndent()
        val multiLabel = LiveStatusLabelFormatter.formatShellCommand(multiline)
        assertEquals("Running tests", multiLabel)
        assertFalse(multiLabel.contains('\n') || multiLabel.contains('\r'))
        assertFalse(multiLabel.contains("SECRET_TOKEN"))
        assertFalse(multiLabel.contains("/root/workspace"))

        val veryLong = "python3 scripts/process_records.py --input data/very_long_dataset_name_2026_final.json " +
            "--output build/processed_output_file.json --token=supersecret12345 " +
            "--header=\"Authorization: Bearer topsecretvalue\" " +
            "https://user:pass@api.example.com/v2/export?auth=leakyvalue&format=json " +
            "extra_arg_one extra_arg_two extra_arg_three"
        val longLabel = LiveStatusLabelFormatter.formatShellCommand(veryLong)
        assertFalse(longLabel.contains('\n') || longLabel.contains('\r'))
        assertFalse(longLabel.contains("supersecret12345"))
        assertFalse(longLabel.contains("topsecretvalue"))
        assertFalse(longLabel.contains("user:pass"))
        assertFalse(longLabel.contains("leakyvalue"))
        assertFalse(longLabel.contains("?"))
        assertTrue(longLabel.startsWith("Running python3"))
        assertTrue(longLabel.length <= 46)
    }

    private fun sampleRequest(chatId: String, createdAt: Long) = SessionTurnRequest(
        chatId = chatId,
        title = "Title $chatId",
        agentId = AgentId.AGY,
        workspacePath = "/root/workspace/app",
        sessionMode = SessionMode.TASK,
        promptText = "do work",
        visibleUserText = "do work",
        createdAt = createdAt
    )

    private fun createManager(runner: SessionTurnRunner): SessionExecutionManager {
        val persistence = object : SessionPersistence {
            override suspend fun ensureConversation(conv: Conversation, isExisting: Boolean) = Unit
            override suspend fun upsertMessage(message: ChatMessage) = Unit
            override suspend fun listMessages(chatId: String): List<ChatMessage> = emptyList()
            override suspend fun updateCliSessionId(chatId: String, cliSessionId: String) = Unit
            override suspend fun recordUsage(chatId: String, event: AgentEvent.Usage) = Unit
        }
        val callbacks = object : SessionLifecycleCallbacks {
            override fun onActiveCountChanged(activeCount: Int, latestTitle: String) = Unit
            override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) = Unit
            override fun onApprovalNeeded(chatId: String, request: ApprovalRequest) = Unit
            override fun onToast(message: String) = Unit
        }
        return SessionExecutionManager(
            persistence = persistence,
            turnRunner = runner,
            callbacks = callbacks,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            persistDebounceMs = 0L
        )
    }
}
