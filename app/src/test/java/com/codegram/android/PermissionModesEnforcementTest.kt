package com.codegram.android

import com.codegram.android.data.AgentId
import com.codegram.android.data.ApprovalDecisionResolver
import com.codegram.android.data.ApprovalOption
import com.codegram.android.data.ApprovalPolicy
import com.codegram.android.data.ApprovalRequest
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.Conversation
import com.codegram.android.data.InterruptedCheckpoint
import com.codegram.android.data.PermissionDecision
import com.codegram.android.data.PermissionPolicyClassifier
import com.codegram.android.data.SessionMode
import com.codegram.android.data.TaskExecutionTreeState
import com.codegram.android.pty.ActiveSessionHandle
import com.codegram.android.pty.AgentEvent
import com.codegram.android.pty.SessionExecutionManager
import com.codegram.android.pty.SessionLifecycleCallbacks
import com.codegram.android.pty.SessionPersistence
import com.codegram.android.pty.SessionTurnRequest
import com.codegram.android.pty.SessionTurnRunner
import com.codegram.android.pty.StdioAgentBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PermissionModesEnforcementTest {

    private fun fakePersistence() = object : SessionPersistence {
        override suspend fun ensureConversation(conv: Conversation, isExisting: Boolean) {}
        override suspend fun upsertMessage(message: ChatMessage) {}
        override suspend fun listMessages(chatId: String): List<ChatMessage> = emptyList()
        override suspend fun updateCliSessionId(chatId: String, cliSessionId: String) {}
        override suspend fun recordUsage(chatId: String, event: AgentEvent.Usage) {}
        override suspend fun upsertTaskExecutionTree(tree: TaskExecutionTreeState) {}
        override suspend fun saveInterruptedCheckpoint(checkpoint: InterruptedCheckpoint) {}
        override suspend fun getInterruptedCheckpoint(chatId: String): InterruptedCheckpoint? = null
        override suspend fun clearInterruptedCheckpoint(chatId: String) {}
    }

    private val standardOptions = listOf(
        ApprovalOption(optionId = "deny-id", name = "Deny", kind = "reject_once"),
        ApprovalOption(optionId = "allow-id", name = "Allow once", kind = "allow_once")
    )

    @Test
    fun classifierEnforcesWorkspaceBoundaryAndAllThreeModes() {
        val clf = PermissionPolicyClassifier
        val ws = "/root/workspace"

        // Ask: only safe reads inside workspace auto-allow.
        assertEquals(PermissionDecision.ALLOW, clf.decide(ApprovalPolicy.ASK, "read_file", "read", "$ws/Main.kt", ws))
        assertEquals(PermissionDecision.ASK, clf.decide(ApprovalPolicy.ASK, "read_file", "read", "/etc/passwd", ws))
        assertEquals(PermissionDecision.ASK, clf.decide(ApprovalPolicy.ASK, "edit_file", "edit", "$ws/Main.kt", ws))
        assertEquals(PermissionDecision.ASK, clf.decide(ApprovalPolicy.ASK, "run_command", "execute", "git status", ws))

        // Auto Edit: edits inside workspace and routine dev commands; sensitive/traversal still ask.
        assertEquals(PermissionDecision.ALLOW, clf.decide(ApprovalPolicy.AUTO_EDIT, "edit_file", "edit", "$ws/Main.kt", ws))
        assertEquals(PermissionDecision.ASK, clf.decide(ApprovalPolicy.AUTO_EDIT, "edit_file", "edit", "$ws/../../etc/hosts", ws))
        assertEquals(PermissionDecision.ASK, clf.decide(ApprovalPolicy.AUTO_EDIT, "write_file", "write", "/root/outside.txt", ws))
        assertEquals(PermissionDecision.ALLOW, clf.decide(ApprovalPolicy.AUTO_EDIT, "run_command", "execute", "python3 -m py_compile app.py", ws))
        assertEquals(PermissionDecision.ASK, clf.decide(ApprovalPolicy.AUTO_EDIT, "run_command", "execute", "rm -rf build/", ws))

        // Full Access: everything allowed without cards.
        assertEquals(PermissionDecision.ALLOW, clf.decide(ApprovalPolicy.AUTO, "run_command", "execute", "rm -rf /tmp/x", ws))
        assertEquals(PermissionDecision.ALLOW, clf.decide(ApprovalPolicy.AUTO, "edit_file", "edit", "/etc/hosts", ws))
    }

    @Test
    fun approvalResolverNeverAllowsUnknownOrCancelledDecisions() {
        val allow = ApprovalDecisionResolver.resolve(standardOptions, "allow_once")
        assertEquals("allow-id", allow)
        val deny = ApprovalDecisionResolver.resolve(standardOptions, "deny")
        assertEquals("deny-id", deny)
        assertEquals("deny-id", ApprovalDecisionResolver.resolve(standardOptions, ""))
        assertEquals("deny-id", ApprovalDecisionResolver.resolve(standardOptions, "totally-unknown"))
        assertEquals("deny-id", ApprovalDecisionResolver.resolve(standardOptions, ApprovalDecisionResolver.CANCEL))

        val noAllowOptions = listOf(ApprovalOption(optionId = "r1", name = "Reject", kind = "reject_once"))
        val blocked = ApprovalDecisionResolver.resolve(noAllowOptions, "allow_once")
        assertFalse(blocked == "allow_once")
        // No allow option exists: resolve to explicit cancellation, never the allow request.
        assertEquals(ApprovalDecisionResolver.CANCEL, blocked)
    }

    @Test
    fun sessionManagerAutoAllowsOnlyFullAccessAndNeverUsesStaleDecisions() {
        runBlocking {
        // Full Access auto-approves the permission request in Kotlin with zero UI cards.
        val sent = java.util.Collections.synchronizedList(mutableListOf<Triple<String, String, String>>())
        var autoCards = 0
        val autoRunner = object : SessionTurnRunner {
            override suspend fun runTurn(
                handle: ActiveSessionHandle,
                request: SessionTurnRequest,
                onEvent: suspend (AgentEvent) -> Unit
            ) {
                onEvent(
                    AgentEvent.Approval(
                        requestId = "full-1",
                        command = "rm -rf /tmp/old",
                        cwd = "/root/workspace",
                        toolName = "run_command",
                        options = standardOptions,
                        kind = "execute",
                        sessionId = handle.chatId
                    )
                )
                onEvent(AgentEvent.Token("ok", turnId = handle.activeTurnId))
                onEvent(AgentEvent.Done(handle.activeTurnId, ""))
            }
            override fun stop(chatId: String) {}
            override fun sendApproval(chatId: String, requestId: String, decision: String) {
                sent += Triple(chatId, requestId, decision)
            }
        }
        val autoCallbacks = object : SessionLifecycleCallbacks {
            override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {}
            override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) {}
            override fun onApprovalNeeded(chatId: String, request: ApprovalRequest) { autoCards++ }
            override fun onToast(message: String) {}
        }
        val autoMgr = SessionExecutionManager(fakePersistence(), autoRunner, autoCallbacks)
        val autoHandle = autoMgr.startSession(
            SessionTurnRequest(
                chatId = "chat-full",
                title = "Full",
                agentId = AgentId.AGY,
                workspacePath = "/root/workspace",
                sessionMode = SessionMode.CHAT,
                promptText = "do it",
                visibleUserText = "do it",
                approvalPolicy = ApprovalPolicy.AUTO
            ),
            isExistingConversation = false
        )
        autoHandle.job?.join()
        assertEquals(0, autoCards)
        assertEquals(listOf(Triple("chat-full", "full-1", "allow-id")), sent.toList())

        // Auto Edit does NOT auto-allow a destructive command; unknown/stale decisions are rejected safely.
        sent.clear()
        var cards = 0
        val gate = CompletableDeferred<Unit>()
        val runner = object : SessionTurnRunner {
            override suspend fun runTurn(
                handle: ActiveSessionHandle,
                request: SessionTurnRequest,
                onEvent: suspend (AgentEvent) -> Unit
            ) {
                onEvent(
                    AgentEvent.Approval(
                        requestId = "req-1",
                        command = "rm -rf build/",
                        cwd = "/root/workspace",
                        toolName = "run_command",
                        options = standardOptions,
                        kind = "execute",
                        sessionId = handle.chatId
                    )
                )
                gate.await()
                onEvent(AgentEvent.Done(handle.activeTurnId, ""))
            }
            override fun stop(chatId: String) {}
            override fun sendApproval(chatId: String, requestId: String, decision: String) {
                sent += Triple(chatId, requestId, decision)
            }
        }
        val approvalSeen = CompletableDeferred<ApprovalRequest>()
        val callbacks = object : SessionLifecycleCallbacks {
            override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {}
            override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) {}
            override fun onApprovalNeeded(chatId: String, request: ApprovalRequest) {
                cards++
                approvalSeen.complete(request)
            }
            override fun onToast(message: String) {}
        }
        val mgr = SessionExecutionManager(fakePersistence(), runner, callbacks)
        val handle = mgr.startSession(
            SessionTurnRequest(
                chatId = "chat-edit",
                title = "Edit",
                agentId = AgentId.AGY,
                workspacePath = "/root/workspace",
                sessionMode = SessionMode.CHAT,
                promptText = "clean",
                visibleUserText = "clean",
                approvalPolicy = ApprovalPolicy.AUTO_EDIT
            ),
            isExistingConversation = false
        )
        val req = withTimeout(3_000L) { approvalSeen.await() }
        assertNotNull(req)
        assertEquals(1, cards)
        assertTrue(sent.isEmpty())

        // Wrong request id cannot answer the active approval.
        assertFalse(mgr.respondToApproval("chat-edit", "stale-id", "allow_once"))
        assertTrue(sent.isEmpty())

        // Unknown decision never maps to allow; it resolves to the reject option.
        assertTrue(mgr.respondToApproval("chat-edit", "req-1", "not-a-valid-choice"))
        assertEquals(listOf(Triple("chat-edit", "req-1", "deny-id")), sent.toList())

        // Duplicate/stale answer after consumption is ignored.
        assertFalse(mgr.respondToApproval("chat-edit", "req-1", "allow_once"))
        assertEquals(1, sent.size)

        gate.complete(Unit)
        handle.job?.join()
        }
    }

    @Test
    fun cancelPendingApprovalSendsNonAllowOutcomeAndBridgeParsesKindSession() {
        runBlocking {
        val sent = java.util.Collections.synchronizedList(mutableListOf<String>())
        val gate = CompletableDeferred<Unit>()
        val runner = object : SessionTurnRunner {
            override suspend fun runTurn(
                handle: ActiveSessionHandle,
                request: SessionTurnRequest,
                onEvent: suspend (AgentEvent) -> Unit
            ) {
                onEvent(
                    AgentEvent.Approval(
                        requestId = "req-cancel",
                        command = "rm -rf /tmp/x",
                        cwd = "/root/workspace",
                        toolName = "run_command",
                        options = standardOptions,
                        kind = "execute",
                        sessionId = handle.chatId
                    )
                )
                gate.await()
            }
            override fun stop(chatId: String) {}
            override fun sendApproval(chatId: String, requestId: String, decision: String) {
                sent += decision
            }
        }
        val seen = CompletableDeferred<Unit>()
        val callbacks = object : SessionLifecycleCallbacks {
            override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {}
            override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) {}
            override fun onApprovalNeeded(chatId: String, request: ApprovalRequest) { seen.complete(Unit) }
            override fun onToast(message: String) {}
        }
        val mgr = SessionExecutionManager(fakePersistence(), runner, callbacks)
        mgr.startSession(
            SessionTurnRequest(
                chatId = "chat-cancel",
                title = "Cancel",
                agentId = AgentId.AGY,
                workspacePath = "/root/workspace",
                sessionMode = SessionMode.CHAT,
                promptText = "x",
                visibleUserText = "x",
                approvalPolicy = ApprovalPolicy.ASK
            ),
            isExistingConversation = false
        )
        withTimeout(3_000L) { seen.await() }
        mgr.hardCancelSession("chat-cancel")
        assertEquals(listOf("deny-id"), sent.toList())
        gate.complete(Unit)

        val parsed = StdioAgentBridge.parseEventLine(
            """{"type":"approval_request","request_id":"r-9","session_id":"chat-9","command":"rm -rf x","cwd":"/root/workspace","tool_name":"run_command","tool_kind":"execute","options":[{"option_id":"allow-id","name":"Allow","kind":"allow_once"},{"option_id":"deny-id","name":"Deny","kind":"reject_once"}]}"""
        )
        assertTrue(parsed is AgentEvent.Approval)
        val approval = parsed as AgentEvent.Approval
        assertEquals("chat-9", approval.sessionId)
        assertEquals("execute", approval.kind)
        assertEquals("allow-id", ApprovalDecisionResolver.allowOptionId(approval.options))
        }
    }

    @Test
    fun pythonAndUiSourceContractsForGenuineModes() {
        val acpPath = listOf(
            File("src/main/assets/runtime/agy_acp_client.py"),
            File("app/src/main/assets/runtime/agy_acp_client.py")
        ).first { it.exists() }
        val acpSrc = acpPath.readText()
        assertTrue(acpSrc.contains("\"tool_kind\": str(tool_call.get(\"kind\") or \"\")"))
        assertTrue(acpSrc.contains("\"session_id\": str(self._active_conv_id or \"\")"))
        assertTrue(acpSrc.contains("auto_cancel_no_allow_option"))
        assertTrue(acpSrc.contains("cancelled_or_timeout"))
        assertTrue(acpSrc.contains("invalid_option_cancelled"))
        assertTrue(acpSrc.contains("target_mode = \"auto\" if (is_full and \"auto\" in valid_vals) else \"default\""))

        val runnerPath = listOf(
            File("src/main/assets/runtime/agent_stdio_runner.py"),
            File("app/src/main/assets/runtime/agent_stdio_runner.py")
        ).first { it.exists() }
        val runnerSrc = runnerPath.readText()
        assertTrue(runnerSrc.contains("\"tool_kind\": \"execute\""))
        assertTrue(runnerSrc.contains("unknown decision NEVER executes"))
        assertTrue(runnerSrc.contains("policy_norm not in (\"full_access\", \"auto\", \"turbo\", \"yolo\")"))

        val vmSrc = listOf(
            File("src/main/java/com/codegram/android/CodeGramViewModel.kt"),
            File("app/src/main/java/com/codegram/android/CodeGramViewModel.kt")
        ).first { it.exists() }.readText()
        assertTrue(vmSrc.contains("showFullAccessWarning"))
        assertTrue(vmSrc.contains("confirmFullAccessWarning"))
        assertTrue(vmSrc.contains("settings.fullAccessWarningAcknowledged"))

        val appSrc = listOf(
            File("src/main/java/com/codegram/android/CodeGramApp.kt"),
            File("app/src/main/java/com/codegram/android/CodeGramApp.kt")
        ).first { it.exists() }.readText()
        assertTrue(appSrc.contains("val turnApprovalPolicy = settings.approvalPolicy"))
        assertTrue(appSrc.contains("approvalPolicy = turnApprovalPolicy"))
        assertTrue(appSrc.contains("policy = handle.approvalPolicy"))
        assertTrue(appSrc.contains("fun applyApprovalPolicyLive("))
    }

    @Test
    fun midTurnPermissionSyncAutoResolvesEligibleCardsInChatAndTaskWithoutOverridingDeny() {
        runBlocking {
            for (mode in listOf(SessionMode.CHAT, SessionMode.TASK)) {
                val sent = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String>>())
                val syncedPolicies = java.util.Collections.synchronizedList(mutableListOf<ApprovalPolicy>())
                val gate = CompletableDeferred<Unit>()
                val runner = object : SessionTurnRunner {
                    override suspend fun runTurn(
                        handle: ActiveSessionHandle,
                        request: SessionTurnRequest,
                        onEvent: suspend (AgentEvent) -> Unit
                    ) {
                        onEvent(
                            AgentEvent.Approval(
                                requestId = "edit-${mode.value}",
                                command = "/root/workspace/App.kt",
                                cwd = "/root/workspace",
                                toolName = "edit_file",
                                options = standardOptions,
                                kind = "edit",
                                sessionId = handle.chatId
                            )
                        )
                        gate.await()
                        onEvent(AgentEvent.Done(handle.activeTurnId, ""))
                    }
                    override fun stop(chatId: String) {}
                    override fun sendApproval(chatId: String, requestId: String, decision: String) {
                        sent += requestId to decision
                    }
                    override fun updateApprovalPolicy(chatId: String, policy: ApprovalPolicy) {
                        syncedPolicies += policy
                    }
                }
                val approvalSeen = CompletableDeferred<Unit>()
                val callbacks = object : SessionLifecycleCallbacks {
                    override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {}
                    override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) {}
                    override fun onApprovalNeeded(chatId: String, request: ApprovalRequest) { approvalSeen.complete(Unit) }
                    override fun onToast(message: String) {}
                }
                val mgr = SessionExecutionManager(fakePersistence(), runner, callbacks)
                val chatId = "live-${mode.value}"
                val handle = mgr.startSession(
                    SessionTurnRequest(
                        chatId = chatId,
                        title = mode.name,
                        agentId = AgentId.AGY,
                        workspacePath = "/root/workspace",
                        sessionMode = mode,
                        promptText = "edit",
                        visibleUserText = "edit",
                        approvalPolicy = ApprovalPolicy.ASK
                    ),
                    isExistingConversation = false
                )
                withTimeout(3_000L) { approvalSeen.await() }
                assertTrue(sent.isEmpty())

                val resolved = mgr.updateApprovalPolicy(ApprovalPolicy.AUTO_EDIT, sessionId = chatId)
                assertEquals(listOf("edit-${mode.value}"), resolved)
                assertEquals(listOf(ApprovalPolicy.AUTO_EDIT), syncedPolicies.toList())
                assertEquals(listOf("edit-${mode.value}" to "allow-id"), sent.toList())
                assertEquals(null, handle.pendingApproval.value)
                gate.complete(Unit)
                handle.job?.join()
            }

            // Switching to Full Access must NOT override a card the user already denied.
            val deniedSent = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String>>())
            val denyGate = CompletableDeferred<Unit>()
            val denyRunner = object : SessionTurnRunner {
                override suspend fun runTurn(
                    handle: ActiveSessionHandle,
                    request: SessionTurnRequest,
                    onEvent: suspend (AgentEvent) -> Unit
                ) {
                    onEvent(
                        AgentEvent.Approval(
                            requestId = "deny-first",
                            command = "rm -rf build/",
                            cwd = "/root/workspace",
                            toolName = "run_command",
                            options = standardOptions,
                            kind = "execute",
                            sessionId = handle.chatId
                        )
                    )
                    denyGate.await()
                }
                override fun stop(chatId: String) {}
                override fun sendApproval(chatId: String, requestId: String, decision: String) {
                    deniedSent += requestId to decision
                }
            }
            val seen = CompletableDeferred<Unit>()
            val mgr = SessionExecutionManager(
                fakePersistence(),
                denyRunner,
                object : SessionLifecycleCallbacks {
                    override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {}
                    override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) {}
                    override fun onApprovalNeeded(chatId: String, request: ApprovalRequest) { seen.complete(Unit) }
                    override fun onToast(message: String) {}
                }
            )
            mgr.startSession(
                SessionTurnRequest(
                    chatId = "chat-deny",
                    title = "Deny",
                    agentId = AgentId.AGY,
                    workspacePath = "/root/workspace",
                    sessionMode = SessionMode.TASK,
                    promptText = "rm",
                    visibleUserText = "rm",
                    approvalPolicy = ApprovalPolicy.ASK
                ),
                isExistingConversation = false
            )
            withTimeout(3_000L) { seen.await() }
            assertTrue(mgr.respondToApproval("chat-deny", "deny-first", "deny"))
            val resolvedAfterDeny = mgr.updateApprovalPolicy(ApprovalPolicy.AUTO, sessionId = "chat-deny")
            assertTrue(resolvedAfterDeny.isEmpty())
            assertEquals(listOf("deny-first" to "deny-id"), deniedSent.toList())
            denyGate.complete(Unit)
        }
    }

    @Test
    fun bidirectionalMidTurnSwitch_fullAccessToAskAndBackEnforcesLiveMode() {
        runBlocking {
            val sent = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String>>())
            val cardSeen = java.util.Collections.synchronizedList(mutableListOf<String>())
            val step1Done = CompletableDeferred<Unit>()
            val step2Start = CompletableDeferred<Unit>()
            val step3Start = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val editCardArrived = CompletableDeferred<Unit>()
            val cmdCardArrived = CompletableDeferred<Unit>()

            val runner = object : SessionTurnRunner {
                override suspend fun runTurn(
                    handle: ActiveSessionHandle,
                    request: SessionTurnRequest,
                    onEvent: suspend (AgentEvent) -> Unit
                ) {
                    // 1. Under Full Access: destructive command auto-allowed immediately.
                    onEvent(
                        AgentEvent.Approval(
                            requestId = "auto-1",
                            command = "rm -rf /tmp/old",
                            cwd = "/root/workspace",
                            toolName = "run_command",
                            options = standardOptions,
                            kind = "execute",
                            sessionId = handle.chatId
                        )
                    )
                    step1Done.complete(Unit)

                    // 2. After switching Full Access -> Ask mid-turn: edit MUST prompt, read MUST still auto-allow!
                    step2Start.await()
                    onEvent(
                        AgentEvent.Approval(
                            requestId = "read-2",
                            command = "/root/workspace/Main.kt",
                            cwd = "/root/workspace",
                            toolName = "read_file",
                            options = standardOptions,
                            kind = "read",
                            sessionId = handle.chatId
                        )
                    )
                    onEvent(
                        AgentEvent.Approval(
                            requestId = "edit-2",
                            command = "/root/workspace/Main.kt",
                            cwd = "/root/workspace",
                            toolName = "edit_file",
                            options = standardOptions,
                            kind = "edit",
                            sessionId = handle.chatId
                        )
                    )
                    // 3. Switch Ask -> Full Access mid-turn: pending edit-2 MUST auto-resolve immediately.
                    step3Start.await()
                    onEvent(
                        AgentEvent.Approval(
                            requestId = "cmd-3",
                            command = "echo done",
                            cwd = "/root/workspace",
                            toolName = "run_command",
                            options = standardOptions,
                            kind = "execute",
                            sessionId = handle.chatId
                        )
                    )
                    finish.await()
                    onEvent(AgentEvent.Done(handle.activeTurnId, ""))
                }
                override fun stop(chatId: String) {}
                override fun sendApproval(chatId: String, requestId: String, decision: String) {
                    sent += requestId to decision
                }
            }
            val mgr = SessionExecutionManager(
                fakePersistence(),
                runner,
                object : SessionLifecycleCallbacks {
                    override fun onActiveCountChanged(activeCount: Int, latestTitle: String) {}
                    override fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean) {}
                    override fun onApprovalNeeded(chatId: String, request: ApprovalRequest) {
                        cardSeen += request.requestId
                        if (request.requestId == "edit-2") editCardArrived.complete(Unit)
                        if (request.requestId == "cmd-3") cmdCardArrived.complete(Unit)
                    }
                    override fun onToast(message: String) {}
                }
            )
            val handle = mgr.startSession(
                SessionTurnRequest(
                    chatId = "bidi-1",
                    title = "Bidi",
                    agentId = AgentId.AGY,
                    workspacePath = "/root/workspace",
                    sessionMode = SessionMode.TASK,
                    promptText = "run",
                    visibleUserText = "run",
                    approvalPolicy = ApprovalPolicy.AUTO
                ),
                isExistingConversation = false
            )

            withTimeout(3_000L) { step1Done.await() }
            assertEquals(listOf("auto-1" to "allow-id"), sent.toList())
            assertTrue(cardSeen.isEmpty())

            // Mid-turn downgrade: Full Access -> Ask
            mgr.updateApprovalPolicy(ApprovalPolicy.ASK, sessionId = "bidi-1")
            step2Start.complete(Unit)
            withTimeout(3_000L) { editCardArrived.await() }
            // Read was auto-allowed even under Ask; edit surfaced a card and was NOT auto-allowed yet.
            assertEquals(listOf("edit-2"), cardSeen.toList())
            assertTrue(sent.any { it == ("read-2" to "allow-id") })
            assertFalse(sent.any { it.first == "edit-2" })

            // Mid-turn upgrade: Ask -> Full Access auto-resolves pending edit-2 AND auto-allows cmd-3.
            val resolved = mgr.updateApprovalPolicy(ApprovalPolicy.AUTO, sessionId = "bidi-1")
            assertEquals(listOf("edit-2"), resolved)
            assertTrue(sent.any { it == ("edit-2" to "allow-id") })
            step3Start.complete(Unit)
            finish.complete(Unit)
            handle.job?.join()
            assertTrue(sent.any { it == ("cmd-3" to "allow-id") })
            assertEquals(listOf("edit-2"), cardSeen.toList())
        }
    }
}
