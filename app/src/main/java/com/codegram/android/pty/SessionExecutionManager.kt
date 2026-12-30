package com.codegram.android.pty

import com.codegram.android.data.AgentId
import com.codegram.android.data.ApprovalDecisionResolver
import com.codegram.android.data.ApprovalPolicy
import com.codegram.android.data.ApprovalRequest
import com.codegram.android.data.AssistantStreamAccumulator
import com.codegram.android.data.BuildMilestoneTracker
import com.codegram.android.data.CanvasArtifact
import com.codegram.android.data.ChatAttachment
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.CommandRunRecord
import com.codegram.android.data.Conversation
import com.codegram.android.data.ExploredFileRecord
import com.codegram.android.data.FileDiff
import com.codegram.android.data.FileEditRecord
import com.codegram.android.data.InputBarPlanCardLogic
import com.codegram.android.data.InterruptedCheckpoint
import com.codegram.android.data.LiveStatusTracker
import com.codegram.android.data.NETWORK_DROP_WARNING_TEXT
import com.codegram.android.data.NetworkErrorClassifier
import com.codegram.android.data.PastedPromptBlock
import com.codegram.android.data.PermissionDecision
import com.codegram.android.data.PermissionPolicyClassifier
import com.codegram.android.data.PlanStepStatus
import com.codegram.android.data.RunningToolSnapshot
import com.codegram.android.data.SessionMode
import com.codegram.android.data.StepStatus
import com.codegram.android.data.SubagentTaskInfo
import com.codegram.android.data.SubagentTrackingLogic
import com.codegram.android.data.TaskChecklistItem
import com.codegram.android.data.TaskExecutionTreeReducer
import com.codegram.android.data.TaskExecutionTreeState
import com.codegram.android.data.TaskRunStatus
import com.codegram.android.data.ThoughtHeadingParser
import com.codegram.android.data.ToolStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SessionTurnRequest(
    val chatId: String,
    val title: String,
    val agentId: AgentId,
    val workspacePath: String,
    val repoSlug: String = "",
    val branch: String = "main",
    val sessionMode: SessionMode = SessionMode.CHAT,
    val promptText: String,
    val visibleUserText: String,
    val hiddenBackendPrompt: String? = null,
    val bypassInterviewGate: Boolean = false,
    val skipUserMessageInsert: Boolean = false,
    val attachments: List<ChatAttachment> = emptyList(),
    val pastedBlocks: List<PastedPromptBlock> = emptyList(),
    val existingMessages: List<ChatMessage> = emptyList(),
    val cliSessionId: String = "",
    val approvalPolicy: ApprovalPolicy = ApprovalPolicy.AUTO_EDIT,
    val createdAt: Long = System.currentTimeMillis(),
    val isExistingLockedProject: Boolean = false,
    val isTurn1: Boolean = false,
    val userMessageId: String? = null,
    val onUserMessagePersisted: (() -> Unit)? = null,
    val browserEnabled: Boolean = false
)

interface SessionPersistence {
    suspend fun ensureConversation(conv: Conversation, isExisting: Boolean)
    suspend fun upsertMessage(message: ChatMessage)
    suspend fun listMessages(chatId: String): List<ChatMessage>
    suspend fun updateCliSessionId(chatId: String, cliSessionId: String)
    suspend fun recordUsage(chatId: String, event: AgentEvent.Usage)
    suspend fun upsertTaskExecutionTree(tree: TaskExecutionTreeState) {}
    suspend fun saveInterruptedCheckpoint(checkpoint: InterruptedCheckpoint) {}
    suspend fun getInterruptedCheckpoint(chatId: String): InterruptedCheckpoint? = null
    suspend fun clearInterruptedCheckpoint(chatId: String) {}
    fun savePlanCard(chatId: String, items: List<TaskChecklistItem>) {}
    fun saveSubagents(chatId: String, items: List<SubagentTaskInfo>) {}
}

interface SessionLifecycleCallbacks {
    fun onActiveCountChanged(activeCount: Int, latestTitle: String)
    fun onBuildFinished(chatId: String, title: String, summary: String, isError: Boolean, wasStopped: Boolean)
    fun onApprovalNeeded(chatId: String, request: ApprovalRequest)
    fun onToast(message: String)
    fun onTurnJournalEvent(
        chatId: String,
        title: String,
        startedAtMs: Long,
        statusLabel: String,
        isRunning: Boolean,
        isError: Boolean = false,
        wasStopped: Boolean = false
    ) {}
}

interface SessionTurnRunner {
    suspend fun runTurn(
        handle: ActiveSessionHandle,
        request: SessionTurnRequest,
        onEvent: suspend (AgentEvent) -> Unit
    )
    fun stop(chatId: String)
    fun sendApproval(chatId: String, requestId: String, decision: String)
    fun updateApprovalPolicy(chatId: String, policy: ApprovalPolicy) {}
}

/**
 * Per-chat live execution handle stored inside [SessionExecutionManager].
 * Survives Back presses, chat switches, New Chat taps, and Activity recreation.
 */
class ActiveSessionHandle(
    val chatId: String,
    val title: String,
    val agentId: AgentId,
    val workspacePath: String,
    val repoSlug: String = "",
    val sessionMode: SessionMode = SessionMode.CHAT,
    @Volatile var approvalPolicy: ApprovalPolicy = ApprovalPolicy.AUTO_EDIT,
    initialMessages: List<ChatMessage> = emptyList()
) {
    val messages: MutableStateFlow<List<ChatMessage>> = MutableStateFlow(initialMessages)
    val isGenerating: MutableStateFlow<Boolean> = MutableStateFlow(true)
    val isStopping: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val pendingApproval: MutableStateFlow<ApprovalRequest?> = MutableStateFlow(null)
    val activePlanItems: MutableStateFlow<List<TaskChecklistItem>> = MutableStateFlow(emptyList())
    val activeSubagents: MutableStateFlow<List<SubagentTaskInfo>> = MutableStateFlow(emptyList())
    val executionTrees: MutableStateFlow<Map<String, TaskExecutionTreeState>> = MutableStateFlow(emptyMap())
    val liveContextPercent: MutableStateFlow<Int> = MutableStateFlow(0)
    val ciStatusText: MutableStateFlow<String> = MutableStateFlow("")
    val liveStatusText: MutableStateFlow<String> = MutableStateFlow("")
    val liveStatusTracker: LiveStatusTracker = LiveStatusTracker()
    val activeThoughtBuffer: MutableStateFlow<String> = MutableStateFlow("")
    val autoFixSuppressedForTurn: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val queuedSteerPrompts: MutableList<String> = mutableListOf()
    val pendingMemoryPayloads: MutableList<String> = mutableListOf()

    @Volatile
    var pendingTurnUserText: String = ""

    @Volatile
    var pendingTurnRepoKey: String? = null

    @Volatile
    var turnStartedAtMs: Long = System.currentTimeMillis()

    @Volatile
    var ciWatchJob: Job? = null

    @Volatile
    var currentAssistantMsgId: String? = null

    @Volatile
    var activeTurnId: String = UUID.randomUUID().toString()

    // Layer 2 strict per-turn buffers: NEVER seeded from earlier assistant turns
    val turnBuffer: StringBuilder = StringBuilder()
    val turnArtifacts: LinkedHashMap<String, CanvasArtifact> = LinkedHashMap()

    @Volatile
    var lastInterimText: String = ""

    fun resetTurnState(turnId: String = UUID.randomUUID().toString()) {
        activeTurnId = turnId
        lastInterimText = ""
        turnStartedAtMs = System.currentTimeMillis()
        synchronized(turnBuffer) { turnBuffer.setLength(0) }
        synchronized(pendingMemoryPayloads) { pendingMemoryPayloads.clear() }
        pendingTurnUserText = ""
        pendingTurnRepoKey = null
        val nextStatus = liveStatusTracker.beginTurn(workspacePath)
        if (nextStatus != null) liveStatusText.value = nextStatus
        synchronized(turnArtifacts) { turnArtifacts.clear() }
    }

    fun recordTurnArtifact(artifact: CanvasArtifact) {
        val key = artifact.hostPath.ifBlank { artifact.guestPath }.lowercase()
        if (key.isEmpty()) return
        synchronized(turnArtifacts) {
            turnArtifacts[key] = artifact
        }
    }

    @Volatile
    var lastPersistMs: Long = 0L

    @Volatile
    var pendingPersistJob: Job? = null

    @Volatile
    var pendingCheckpointJob: Job? = null

    @Volatile
    var job: Job? = null
}

/**
 * Singleton Application-scoped Termux-grade parallel execution manager.
 *
 * - Runs unlimited concurrent `chatId` sessions inside `ConcurrentHashMap<String, ActiveSessionHandle>`.
 * - Never cancels a running turn when the UI navigates Back or switches to another chat.
 * - Debounces streaming SQLite persistence (~500ms) and flushes immediately on tool milestones,
 *   errors, Stop, or completion.
 * - Stops ONLY the targeted `chatId` when the user taps Stop.
 */
class SessionExecutionManager(
    private val persistence: SessionPersistence,
    private val turnRunner: SessionTurnRunner,
    private val callbacks: SessionLifecycleCallbacks,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val persistDebounceMs: Long = 500L,
    private val queueDispatchAllowed: (String) -> Boolean = { true },
    private val dispatchQueuedPrompt: suspend (String, QueuedPrompt) -> Boolean = { _, _ -> false }
) {
    private val activeSessions = ConcurrentHashMap<String, ActiveSessionHandle>()
    private val promptQueue = PromptQueueController()
    private val queueDispatchMutex = Mutex()
    private val promotingFlows = ConcurrentHashMap<String, MutableStateFlow<QueuedPrompt?>>()
    private val promotingViews = ConcurrentHashMap<String, StateFlow<QueuedPrompt?>>()
    private val cancelledAtByChat = ConcurrentHashMap<String, Long>()
    private val suppressedAutoFixChats = ConcurrentHashMap.newKeySet<String>()
    private val deniedApprovalRequestIds = ConcurrentHashMap.newKeySet<String>()
    private val checkpointGenByChat = ConcurrentHashMap<String, AtomicLong>()

    private val _runningChatIds = MutableStateFlow<Set<String>>(emptySet())
    val runningChatIds: StateFlow<Set<String>> = _runningChatIds.asStateFlow()

    fun promptQueueState(threadId: String): StateFlow<PromptQueueState> = promptQueue.stateFor(threadId)

    fun promotingQueuedPrompt(threadId: String): StateFlow<QueuedPrompt?> {
        val key = threadId.ifBlank { "" }
        return promotingViews.computeIfAbsent(key) { promotingFlowFor(it).asStateFlow() }
    }

    private fun promotingFlowFor(threadId: String): MutableStateFlow<QueuedPrompt?> =
        promotingFlows.computeIfAbsent(threadId) { MutableStateFlow(null) }

    private fun setPromoting(threadId: String, item: QueuedPrompt?) {
        if (threadId.isBlank()) return
        promotingFlowFor(threadId).value = item
    }

    fun enqueueQueuedPrompt(
        threadId: String,
        text: String,
        attachments: List<ChatAttachment> = emptyList(),
        pastedBlocks: List<PastedPromptBlock> = emptyList()
    ): QueueEnqueueResult = promptQueue.enqueue(threadId, text, attachments, pastedBlocks)

    fun removeQueuedPrompt(threadId: String, itemId: String): QueuedPrompt? =
        promptQueue.remove(threadId, itemId)

    fun popQueuedPromptForEdit(threadId: String, itemId: String): QueuedPrompt? =
        promptQueue.popForEdit(threadId, itemId)

    fun deletePromptQueue(threadId: String) {
        setPromoting(threadId, null)
        promptQueue.deleteThread(threadId)
    }

    fun pausePromptQueue(threadId: String, turnId: String? = null) =
        promptQueue.pauseForTurn(threadId, turnId)

    fun requestSendNextQueuedPrompt(threadId: String) {
        scope.launch { dispatchManualQueuedHead(threadId) }
    }

    private suspend fun dispatchManualQueuedHead(threadId: String) {
        queueDispatchMutex.withLock {
            val idle = !isRunning(threadId) && activeSessions[threadId]?.isGenerating?.value != true
            val canDispatch = idle &&
                queueDispatchAllowed(threadId) &&
                activeSessions[threadId]?.pendingApproval?.value == null
            val candidateHead = if (idle && canDispatch) {
                promptQueue.stateFor(threadId).value.let { if (it.isPaused) it.head else null }
            } else null
            if (candidateHead != null) {
                setPromoting(threadId, candidateHead)
            }
            val item = promptQueue.takeNextForManualSend(
                threadId = threadId,
                isIdle = idle,
                canDispatch = canDispatch
            )
            if (item == null) {
                if (candidateHead != null) setPromoting(threadId, null)
                return
            }
            setPromoting(threadId, item)
            val sent = runCatching { dispatchQueuedPrompt(threadId, item) }.getOrDefault(false)
            if (!sent) {
                promptQueue.restoreHead(threadId, item)
            }
            setPromoting(threadId, null)
        }
    }

    private suspend fun dispatchQueuedAfterCleanCompletion(threadId: String, turnId: String) {
        queueDispatchMutex.withLock {
            val idle = !isRunning(threadId) && activeSessions[threadId]?.isGenerating?.value != true
            // A new manual turn may have started during the tiny post-turn housekeeping window.
            // Leave the queue untouched so it dispatches after that turn's clean completion.
            if (!idle) {
                setPromoting(threadId, null)
                return
            }
            val canDispatch =
                queueDispatchAllowed(threadId) &&
                    activeSessions[threadId]?.pendingApproval?.value == null
            val candidateHead = if (canDispatch) {
                promptQueue.stateFor(threadId).value.let { if (!it.isPaused) it.head else null }
            } else null
            if (candidateHead != null) {
                setPromoting(threadId, candidateHead)
            }
            val item = promptQueue.onCleanTurnCompleted(
                threadId = threadId,
                turnId = turnId,
                canDispatch = canDispatch
            )
            if (item == null) {
                setPromoting(threadId, null)
                return
            }
            setPromoting(threadId, item)
            val sent = runCatching { dispatchQueuedPrompt(threadId, item) }.getOrDefault(false)
            if (!sent) {
                promptQueue.restoreHead(threadId, item)
            }
            setPromoting(threadId, null)
        }
    }

    fun getHandle(chatId: String): ActiveSessionHandle? = activeSessions[chatId]

    fun isRunning(chatId: String): Boolean = activeSessions[chatId]?.isGenerating?.value == true

    fun activeCount(): Int = activeSessions.size

    fun mostRecentActiveChatId(): String? =
        activeSessions.values.firstOrNull { it.isGenerating.value }?.chatId
            ?: activeSessions.keys.firstOrNull()

    /**
     * Loads full message history for `chatId`: returns live in-flight `StateFlow` messages
     * when running, otherwise reads directly from SQLite. Never returns empty for a running chat.
     */
    suspend fun loadMessagesForChat(chatId: String): List<ChatMessage> {
        val active = activeSessions[chatId]
        if (active != null) {
            return active.messages.value
        }
        return persistence.listMessages(chatId)
    }

    /**
     * Starts an isolated parallel execution job for `request.chatId`.
     * Immediately persists user + initial assistant message rows BEFORE launching `agy`.
     */
    fun startSession(
        request: SessionTurnRequest,
        isExistingConversation: Boolean,
        postTurnCiHook: (suspend (ActiveSessionHandle, String) -> Unit)? = null
    ): ActiveSessionHandle {
        // Prevent double-launching the exact same chatId simultaneously while allowing other chats freely.
        activeSessions[request.chatId]?.let { existing ->
            if (existing.isGenerating.value) return existing
        }

        val baseList = request.existingMessages.filter { it.conversationId == request.chatId }
        val ids = baseList.mapTo(mutableSetOf()) { it.id }
        val seeded = baseList.toMutableList()
        val userMsg = if (!request.skipUserMessageInsert) {
            ChatMessage(
                id = request.userMessageId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                conversationId = request.chatId,
                role = "user",
                content = request.visibleUserText,
                createdAt = request.createdAt,
                attachments = request.attachments,
                pastedBlocks = request.pastedBlocks
            ).also {
                if (ids.add(it.id)) seeded += it
            }
        } else null
        val assistantMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            conversationId = request.chatId,
            role = "assistant",
            content = "",
            createdAt = request.createdAt + 1L
        )
        if (ids.add(assistantMsg.id)) seeded += assistantMsg

        val handle = ActiveSessionHandle(
            chatId = request.chatId,
            title = request.title,
            agentId = request.agentId,
            workspacePath = request.workspacePath,
            repoSlug = request.repoSlug,
            sessionMode = request.sessionMode,
            approvalPolicy = request.approvalPolicy,
            initialMessages = seeded
        ).also {
            it.currentAssistantMsgId = assistantMsg.id
            it.turnStartedAtMs = request.createdAt
            it.liveStatusText.value = it.liveStatusTracker.beginTurn(request.workspacePath).orEmpty()
            if (request.sessionMode == SessionMode.TASK) {
                it.executionTrees.value = mapOf(
                    assistantMsg.id to TaskExecutionTreeState(
                        chatId = request.chatId,
                        messageId = assistantMsg.id,
                        status = TaskRunStatus.RUNNING,
                        startedAtMs = request.createdAt
                    )
                )
            }
        }

        activeSessions[request.chatId] = handle
        refreshRunningIds(request.title)
        runCatching {
            callbacks.onTurnJournalEvent(
                chatId = request.chatId,
                title = request.title,
                startedAtMs = handle.turnStartedAtMs,
                statusLabel = "Starting build...",
                isRunning = true
            )
        }

        handle.job = scope.launch {
            var finishError: String? = null
            var wasStopped = false
            var wasNetworkDrop = false
            try {
                // Zero-loss rule: persist conversation + user + initial assistant rows BEFORE spawning CLI.
                persistence.ensureConversation(
                    Conversation(
                        id = request.chatId,
                        title = request.title,
                        agentId = request.agentId,
                        workspacePath = request.workspacePath,
                        pinned = false,
                        createdAt = request.createdAt,
                        updatedAt = request.createdAt
                    ),
                    isExisting = isExistingConversation
                )
                if (userMsg != null) {
                    persistence.upsertMessage(userMsg)
                }
                persistence.upsertMessage(assistantMsg)
                request.onUserMessagePersisted?.invoke()

                turnRunner.runTurn(handle, request) { event ->
                    when (event) {
                        is AgentEvent.Token -> {
                            // Strictly drop late or replayed chunks belonging to a prior turn_id
                            if (event.turnId.isNotBlank() && event.turnId != handle.activeTurnId) {
                                return@runTurn
                            }
                            if (event.text.isNotBlank() && handle.activeThoughtBuffer.value.isNotEmpty()) {
                                handle.activeThoughtBuffer.value = ""
                            }
                            if (event.text.isNotEmpty()) {
                                syncLiveStatus(handle, handle.liveStatusTracker.onToken())
                            }
                            val merged = synchronized(handle.turnBuffer) {
                                val next = AssistantStreamAccumulator.mergeToken(handle.turnBuffer.toString(), event.text)
                                handle.turnBuffer.setLength(0)
                                handle.turnBuffer.append(next)
                                next
                            }
                            updateAssistant(handle) { msg -> msg.copy(content = merged) }
                            scheduleDebouncedPersist(handle)
                        }
                        is AgentEvent.ThoughtDelta -> {
                            syncLiveStatus(handle, handle.liveStatusTracker.onThought())
                            handle.activeThoughtBuffer.update { it + event.text }
                            updateAssistant(handle) { msg ->
                                val nextThoughts = msg.thoughtsText + event.text
                                val nextHeading = event.heading.ifBlank {
                                    ThoughtHeadingParser.extractLatestHeading(nextThoughts)
                                }.ifBlank { msg.currentThoughtHeading }
                                msg.copy(
                                    thoughtsText = nextThoughts,
                                    currentThoughtHeading = nextHeading,
                                    thinkingDurationMs = maxOf(msg.thinkingDurationMs, event.elapsedMs)
                                )
                            }
                            updateTaskTree(handle, flushNow = false) { tree ->
                                TaskExecutionTreeReducer.applyThoughtDelta(tree, event.text, event.heading, event.elapsedMs)
                            }
                            scheduleDebouncedPersist(handle)
                        }
                        is AgentEvent.ThoughtDone -> {
                            handle.activeThoughtBuffer.value = ""
                            updateAssistant(handle) { msg ->
                                msg.copy(thinkingDurationMs = maxOf(msg.thinkingDurationMs, event.durationMs))
                            }
                            updateTaskTree(handle, flushNow = true) { tree ->
                                TaskExecutionTreeReducer.applyThoughtDone(tree, event.durationMs, event.text)
                            }
                            flushAssistantNow(handle)
                        }
                        is AgentEvent.FileExplore -> {
                            routeInterimTextToExecutionTree(handle)
                            val mappedTool = when (event.action.lowercase()) {
                                "list" -> "list_dir"
                                "search" -> "grep_search"
                                else -> "read_file"
                            }
                            syncLiveStatus(
                                handle,
                                handle.liveStatusTracker.onToolStart(
                                    RunningToolSnapshot(
                                        callId = event.id,
                                        tool = mappedTool,
                                        kind = event.action,
                                        detail = event.path,
                                        cwd = handle.workspacePath
                                    )
                                )
                            )
                            updateTaskTree(handle, flushNow = false) { tree ->
                                TaskExecutionTreeReducer.upsertExplore(
                                    tree,
                                    ExploredFileRecord(id = event.id, path = event.path, action = event.action)
                                )
                            }
                        }
                        is AgentEvent.CommandStart -> {
                            routeInterimTextToExecutionTree(handle)
                            syncLiveStatus(
                                handle,
                                handle.liveStatusTracker.onToolStart(
                                    RunningToolSnapshot(
                                        callId = event.id,
                                        tool = "run_command",
                                        kind = "execute",
                                        detail = event.command,
                                        cwd = event.cwd
                                    )
                                )
                            )
                            updateTaskTree(handle, flushNow = false) { tree ->
                                TaskExecutionTreeReducer.upsertCommandStart(tree, event.id, event.command, event.cwd)
                            }
                        }
                        is AgentEvent.CommandOutput -> {
                            updateTaskTree(handle, flushNow = false) { tree ->
                                TaskExecutionTreeReducer.appendCommandOutput(
                                    tree,
                                    event.id,
                                    event.command,
                                    event.stdoutDelta,
                                    event.stderrDelta
                                )
                            }
                        }
                        is AgentEvent.CommandDone -> {
                            syncLiveStatus(handle, handle.liveStatusTracker.onToolEnd(event.id))
                            updateTaskTree(handle, flushNow = true) { tree ->
                                TaskExecutionTreeReducer.finishCommand(
                                    tree,
                                    event.id,
                                    event.command,
                                    event.exitCode,
                                    event.durationMs,
                                    event.cwd
                                )
                            }
                            persistStepCheckpointAsync(handle, request)
                        }
                        is AgentEvent.FileEdit -> {
                            routeInterimTextToExecutionTree(handle)
                            syncLiveStatus(handle, handle.liveStatusTracker.onToolEnd(event.id))
                            updateTaskTree(handle, flushNow = true) { tree ->
                                TaskExecutionTreeReducer.upsertFileEdit(
                                    tree,
                                    FileEditRecord(
                                        id = event.id,
                                        path = event.path,
                                        addedLines = event.addedLines,
                                        removedLines = event.removedLines,
                                        unifiedDiff = event.unifiedDiff
                                    )
                                )
                            }
                            persistStepCheckpointAsync(handle, request)
                        }
                        is AgentEvent.RunStatus -> {
                            val mapped = TaskRunStatus.fromWire(event.status)
                            updateTaskTree(handle, flushNow = mapped.isTerminal) { tree ->
                                TaskExecutionTreeReducer.applyRunStatus(tree, mapped, event.errorMessage)
                            }
                            persistStepCheckpointAsync(handle, request)
                            if (mapped == TaskRunStatus.STOPPED || mapped == TaskRunStatus.FAILED) {
                                promptQueue.pauseForTurn(handle.chatId, handle.activeTurnId)
                            }
                            if (mapped.isTerminal) {
                                // Immediately unlock composer Stop -> Send arrow before post-turn housekeeping.
                                releaseComposerRunningStateImmediately(handle)
                            }
                        }
                        is AgentEvent.TurnDone -> {
                            if (event.turnId.isBlank() || event.turnId == handle.activeTurnId) {
                                val mapped = TaskRunStatus.fromWire(event.status)
                                if (mapped == TaskRunStatus.STOPPED) {
                                    wasStopped = true
                                }
                                if (mapped == TaskRunStatus.STOPPED || mapped == TaskRunStatus.FAILED) {
                                    promptQueue.pauseForTurn(handle.chatId, event.turnId.ifBlank { handle.activeTurnId })
                                }
                                syncLiveStatus(handle, handle.liveStatusTracker.clear())
                                updateTaskTree(handle, flushNow = false) { tree ->
                                    TaskExecutionTreeReducer.applyRunStatus(tree, mapped, "")
                                }
                                // Unlock composer Stop -> Send arrow instantaneously (<5ms).
                                releaseComposerRunningStateImmediately(handle)
                            }
                        }
                        is AgentEvent.ToolStart -> {
                            routeInterimTextToExecutionTree(handle)
                            syncLiveStatus(
                                handle,
                                handle.liveStatusTracker.onToolStart(
                                    RunningToolSnapshot(
                                        callId = event.callId,
                                        tool = event.tool,
                                        kind = event.kind,
                                        summary = event.summary,
                                        detail = event.detail,
                                        cwd = event.cwd,
                                        isNewFile = event.tool.equals("create_file", ignoreCase = true) ||
                                            event.tool.equals("new_file", ignoreCase = true) ||
                                            event.kind.equals("create", ignoreCase = true)
                                    )
                                )
                            )
                            val step = ToolStep(
                                id = event.callId,
                                label = event.summary,
                                status = StepStatus.RUNNING,
                                kind = event.kind,
                                command = event.detail,
                                cwd = event.cwd
                            )
                            upsertToolStep(handle, step, flushNow = false)
                            val lowerTool = event.tool.lowercase()
                            val lowerKind = event.kind.lowercase()
                            if (lowerKind in listOf("read", "search") || lowerTool in listOf("read_file", "view_file", "list_dir", "grep_search", "find_by_name")) {
                                if (event.detail.isNotBlank()) {
                                    updateTaskTree(handle, flushNow = false) { tree ->
                                        TaskExecutionTreeReducer.upsertExplore(
                                            tree,
                                            ExploredFileRecord(id = event.callId, path = event.detail, action = lowerKind.ifBlank { "read" })
                                        )
                                    }
                                }
                            } else if (lowerKind == "execute" || lowerTool in listOf("run_command", "run_shell_command", "bash", "shell", "execute")) {
                                updateTaskTree(handle, flushNow = false) { tree ->
                                    TaskExecutionTreeReducer.upsertCommandStart(tree, event.callId, event.detail.ifBlank { event.summary }, event.cwd)
                                }
                            }
                        }
                        is AgentEvent.ToolEnd -> {
                            syncLiveStatus(handle, handle.liveStatusTracker.onToolEnd(event.callId))
                            val step = ToolStep(
                                id = event.callId,
                                label = event.summary,
                                status = event.status,
                                durationMs = event.durationMs,
                                exitCode = event.exitCode,
                                kind = event.kind,
                                command = event.detail,
                                cwd = event.cwd,
                                output = event.outputPreview,
                                diffText = event.diffText
                            )
                            upsertToolStep(handle, step, flushNow = true)
                            persistStepCheckpointAsync(handle, request)
                            val lowerTool = event.tool.lowercase()
                            val lowerKind = event.kind.lowercase()
                            if (lowerKind == "execute" || lowerTool in listOf("run_command", "run_shell_command", "bash", "shell", "execute")) {
                                updateTaskTree(handle, flushNow = true) { tree ->
                                    var next = tree
                                    val existingCmd = next.entries
                                        .filterIsInstance<com.codegram.android.data.ExecutionTimelineEntry.Command>()
                                        .firstOrNull { it.record.id == event.callId }?.record
                                    val alreadyHasOutput = existingCmd != null && (existingCmd.stdout.isNotBlank() || existingCmd.stderr.isNotBlank())
                                    if (!alreadyHasOutput && event.outputPreview.isNotBlank()) {
                                        next = TaskExecutionTreeReducer.appendCommandOutput(
                                            next,
                                            event.callId,
                                            event.detail.ifBlank { event.summary },
                                            stdoutDelta = event.outputPreview,
                                            stderrDelta = ""
                                        )
                                    }
                                    TaskExecutionTreeReducer.finishCommand(
                                        next,
                                        event.callId,
                                        event.detail.ifBlank { event.summary },
                                        event.exitCode,
                                        event.durationMs,
                                        event.cwd
                                    )
                                }
                            } else if (lowerKind in listOf("edit", "write") || lowerTool in listOf("write_file", "write_to_file", "edit_file", "replace_file_content", "multi_replace_file_content")) {
                                if (event.detail.isNotBlank()) {
                                    updateTaskTree(handle, flushNow = true) { tree ->
                                        TaskExecutionTreeReducer.upsertFileEdit(
                                            tree,
                                            FileEditRecord(
                                                id = event.callId,
                                                path = event.detail,
                                                unifiedDiff = event.diffText
                                            )
                                        )
                                    }
                                }
                            }
                        }
                        is AgentEvent.Step -> {
                            upsertToolStep(handle, event.toolStep, flushNow = event.toolStep.status != StepStatus.RUNNING)
                        }
                        is AgentEvent.Diff -> {
                            appendDiff(handle, event.diff)
                        }
                        is AgentEvent.Approval -> {
                            val req = ApprovalRequest(
                                requestId = event.requestId,
                                command = event.command,
                                cwd = event.cwd,
                                agentName = request.agentId.displayName,
                                toolName = event.toolName,
                                kind = event.kind,
                                options = event.options
                            )
                            // Genuine per-turn policy enforcement (defense-in-depth over the Python ACP client).
                            // Full Access never surfaces cards; Auto Edit only auto-allows classifier-safe actions.
                            val autoAllow = when (handle.approvalPolicy) {
                                ApprovalPolicy.AUTO -> true
                                ApprovalPolicy.AUTO_EDIT, ApprovalPolicy.ASK -> PermissionPolicyClassifier.decide(
                                    policy = handle.approvalPolicy,
                                    toolName = req.toolName,
                                    kind = req.kind,
                                    targetOrCommand = req.command,
                                    workspacePath = handle.workspacePath
                                ) == PermissionDecision.ALLOW
                            }
                            if (autoAllow) {
                                val allowId = ApprovalDecisionResolver.allowOptionId(req.options)
                                    ?: if (req.options.isEmpty()) "allow_once" else null
                                // If the server offered no allow option, cancel instead of guessing.
                                turnRunner.sendApproval(
                                    handle.chatId,
                                    req.requestId,
                                    allowId ?: ApprovalDecisionResolver.CANCEL
                                )
                                return@runTurn
                            }
                            // Never leave an earlier approval dangling unanswered.
                            handle.pendingApproval.value?.let { prev ->
                                if (prev.requestId != req.requestId) {
                                    turnRunner.sendApproval(
                                        handle.chatId,
                                        prev.requestId,
                                        ApprovalDecisionResolver.resolve(prev.options, ApprovalDecisionResolver.CANCEL)
                                    )
                                }
                            }
                            handle.pendingApproval.value = req
                            syncLiveStatus(handle, handle.liveStatusTracker.onPendingApproval(true))
                            callbacks.onApprovalNeeded(handle.chatId, req)
                        }
                        is AgentEvent.PlanUpdate -> {
                            handle.activePlanItems.value = event.items
                            if (event.items.isNotEmpty()) {
                                runCatching { persistence.savePlanCard(handle.chatId, event.items) }
                                val summary = InputBarPlanCardLogic.summarize(event.items)
                                if (summary != null) {
                                    runCatching {
                                        callbacks.onTurnJournalEvent(
                                            chatId = handle.chatId,
                                            title = handle.title,
                                            startedAtMs = handle.turnStartedAtMs,
                                            statusLabel = "${summary.countLabel} · ${summary.currentStepLabel}",
                                            isRunning = true
                                        )
                                    }
                                }
                            }
                            updateTaskTree(handle, flushNow = true) { tree ->
                                TaskExecutionTreeReducer.applyPlan(tree, event.items)
                            }
                            persistStepCheckpointAsync(handle, request)
                        }
                        is AgentEvent.SubagentUpdate -> {
                            val updated = SubagentTrackingLogic.upsert(handle.activeSubagents.value, event.info)
                            handle.activeSubagents.value = updated
                            if (updated.isNotEmpty()) {
                                runCatching { persistence.saveSubagents(handle.chatId, updated) }
                            }
                        }
                        is AgentEvent.SessionId -> {
                            persistence.updateCliSessionId(handle.chatId, event.cliSessionId)
                        }
                        is AgentEvent.Usage -> {
                            if (event.contextPercent >= 0) {
                                handle.liveContextPercent.value = event.contextPercent.coerceIn(0, 100)
                            }
                            persistence.recordUsage(handle.chatId, event)
                        }
                        is AgentEvent.Error -> {
                            promptQueue.pauseForTurn(handle.chatId, handle.activeTurnId)
                            syncLiveStatus(handle, handle.liveStatusTracker.clear())
                            finalizeAndPersistPlan(handle) { InputBarPlanCardLogic.finalizeForFailed(it) }
                            finalizeAndPersistSubagents(handle) { SubagentTrackingLogic.finalizeForFailed(it) }
                            if (NetworkErrorClassifier.isNetworkFailure(event.message)) {
                                wasNetworkDrop = true
                                finishError = NETWORK_DROP_WARNING_TEXT
                                drainPendingCheckpoint(handle)
                                persistCheckpoint(handle, request)
                                appendErrorAndFlush(handle, NETWORK_DROP_WARNING_TEXT)
                            } else {
                                finishError = event.message
                                appendErrorAndFlush(handle, event.message)
                            }
                        }
                        is AgentEvent.Stopped -> {
                            wasStopped = true
                            promptQueue.pauseForTurn(handle.chatId, handle.activeTurnId)
                            syncLiveStatus(handle, handle.liveStatusTracker.clear())
                            finalizeAndPersistPlan(handle) { InputBarPlanCardLogic.finalizeForStopped(it) }
                            finalizeAndPersistSubagents(handle) { SubagentTrackingLogic.finalizeForStopped(it) }
                            markStoppedAndFlush(handle)
                        }
                        is AgentEvent.Done -> {
                            // Unlock composer immediately while persistence/housekeeping finishes asynchronously.
                            releaseComposerRunningStateImmediately(handle)
                            val finalized = synchronized(handle.turnBuffer) {
                                val source = if (handle.turnBuffer.isNotEmpty()) handle.turnBuffer.toString() else ""
                                source
                            }
                            val fallbackInterim = handle.lastInterimText
                            handle.lastInterimText = ""
                            updateTaskTree(handle, flushNow = false) { tree ->
                                TaskExecutionTreeReducer.clearLiveStatusText(tree)
                            }
                            updateAssistant(handle) { msg ->
                                val base = when {
                                    finalized.isNotBlank() -> finalized
                                    msg.content.isNotBlank() -> msg.content
                                    fallbackInterim.isNotBlank() -> fallbackInterim
                                    else -> ""
                                }
                                msg.copy(
                                    content = com.codegram.android.data.MemoryMarkerLogic.stripMemoryMarkers(
                                        AssistantStreamAccumulator.deduplicateRepeatedBlocks(base),
                                        isStreaming = false
                                    ),
                                    shadowGitRef = event.shadowGitRef
                                )
                            }
                            flushAssistantNow(handle)
                        }
                        else -> Unit
                    }
                }

                // Release composer running state immediately before any git/CI housekeeping.
                releaseComposerRunningStateImmediately(handle)

                if (!wasStopped && !handle.isStopping.value && !isAutoFixSuppressed(handle.chatId) && finishError == null && postTurnCiHook != null) {
                    val promptSnap = request.promptText
                    handle.ciWatchJob?.cancel()
                    handle.ciWatchJob = scope.launch(Dispatchers.IO) {
                        runCatching { postTurnCiHook(handle, promptSnap) }
                    }
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                wasStopped = true
                finalizeAndPersistPlan(handle) { InputBarPlanCardLogic.finalizeForStopped(it) }
                finalizeAndPersistSubagents(handle) { SubagentTrackingLogic.finalizeForStopped(it) }
                markStoppedAndFlush(handle)
            } catch (t: Throwable) {
                finishError = t.message ?: "Execution failed"
                finalizeAndPersistPlan(handle) { InputBarPlanCardLogic.finalizeForFailed(it) }
                finalizeAndPersistSubagents(handle) { SubagentTrackingLogic.finalizeForFailed(it) }
                appendErrorAndFlush(handle, finishError!!)
            } finally {
                handle.pendingPersistJob?.cancel()
                val finalStatus = when {
                    wasStopped -> TaskRunStatus.STOPPED
                    !finishError.isNullOrBlank() -> TaskRunStatus.FAILED
                    else -> TaskRunStatus.COMPLETED
                }
                when (finalStatus) {
                    TaskRunStatus.FAILED -> {
                        finalizeAndPersistPlan(handle) { InputBarPlanCardLogic.finalizeForFailed(it) }
                        finalizeAndPersistSubagents(handle) { SubagentTrackingLogic.finalizeForFailed(it) }
                    }
                    TaskRunStatus.STOPPED -> {
                        finalizeAndPersistPlan(handle) { InputBarPlanCardLogic.finalizeForStopped(it) }
                        finalizeAndPersistSubagents(handle) { SubagentTrackingLogic.finalizeForStopped(it) }
                    }
                    TaskRunStatus.COMPLETED -> {
                        finalizeAndPersistPlan(handle) { InputBarPlanCardLogic.finalizeForStopped(it) }
                        finalizeAndPersistSubagents(handle) { SubagentTrackingLogic.finalizeForCompleted(it) }
                    }
                    else -> Unit
                }
                // Keep Stop active continuously across clean Turn N -> queued Turn N+1 handoff.
                if (finalStatus == TaskRunStatus.COMPLETED &&
                    handle.pendingApproval.value == null &&
                    queueDispatchAllowed(handle.chatId)
                ) {
                    val qSnap = promptQueue.stateFor(handle.chatId).value
                    if (!qSnap.isPaused && qSnap.head != null) {
                        setPromoting(handle.chatId, qSnap.head)
                    }
                }
                // Ensure composer is unlocked FIRST before awaiting SQLite flush housekeeping.
                releaseComposerRunningStateImmediately(handle)
                handle.ciStatusText.value = ""
                if (wasNetworkDrop) {
                    drainPendingCheckpoint(handle)
                    persistCheckpoint(handle, request)
                } else if (!wasStopped && finishError.isNullOrBlank()) {
                    drainPendingCheckpoint(handle)
                    runCatching { persistence.clearInterruptedCheckpoint(handle.chatId) }
                } else {
                    drainPendingCheckpoint(handle)
                }
                updateTaskTree(handle, flushNow = false) { tree ->
                    TaskExecutionTreeReducer.applyRunStatus(tree, finalStatus, finishError.orEmpty())
                }
                flushTaskTreeNow(handle)
                flushAssistantNow(handle)
                callbacks.onBuildFinished(
                    chatId = request.chatId,
                    title = request.title,
                    summary = when {
                        wasStopped -> "Stopped by user."
                        !finishError.isNullOrBlank() -> finishError!!.take(120)
                        else -> "Task complete — tap to view."
                    },
                    isError = !finishError.isNullOrBlank(),
                    wasStopped = wasStopped
                )
                if (finalStatus == TaskRunStatus.COMPLETED) {
                    dispatchQueuedAfterCleanCompletion(handle.chatId, handle.activeTurnId)
                } else {
                    promptQueue.pauseForTurn(handle.chatId, handle.activeTurnId)
                }
            }
        }
        return handle
    }

    /**
     * Appends a standalone assistant status/completion message (e.g., CI summary + APK path)
     * and persists it immediately to SQLite.
     */
    suspend fun appendSystemSummaryMessage(handle: ActiveSessionHandle, markdownText: String) {
        val summaryMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            conversationId = handle.chatId,
            role = "assistant",
            content = markdownText,
            createdAt = System.currentTimeMillis()
        )
        handle.messages.update { it + summaryMsg }
        persistence.upsertMessage(summaryMsg)
    }

    /**
     * Stops ONLY the specified `chatId` without touching any other running chat.
     */
    fun isAutoFixSuppressed(chatId: String): Boolean =
        chatId in suppressedAutoFixChats || activeSessions[chatId]?.autoFixSuppressedForTurn?.value == true

    fun clearAutoFixSuppression(chatId: String) {
        suppressedAutoFixChats.remove(chatId)
    }

    fun cancelledAtMs(chatId: String): Long = cancelledAtByChat[chatId] ?: 0L

    /**
     * Hard multi-layer cancellation isolated strictly to [chatId]:
     * 1. Marks auto-fix suppressed & records cancelled timestamp so late CI results never restart `agy`.
     * 2. Cancels `ciWatchJob` immediately.
     * 3. Purges queued follow-up steer messages for this `chatId`.
     * 4. Sends process-group stop (`SIGINT -> SIGTERM -> SIGKILL` to `-pgid`) & cancels turn job.
     * 5. Resets live UI indicators immediately (zero impact on other parallel chats).
     */
    fun hardCancelSession(chatId: String, nowMs: Long = System.currentTimeMillis()) {
        suppressedAutoFixChats.add(chatId)
        cancelledAtByChat[chatId] = nowMs
        setPromoting(chatId, null)
        promptQueue.pauseForTurn(chatId, activeSessions[chatId]?.activeTurnId)
        val handle = activeSessions[chatId] ?: return
        handle.autoFixSuppressedForTurn.value = true
        handle.isStopping.value = true
        handle.ciWatchJob?.cancel()
        handle.ciWatchJob = null
        synchronized(handle.queuedSteerPrompts) {
            handle.queuedSteerPrompts.clear()
        }
        cancelPendingApproval(handle)
        finalizeAndPersistPlan(handle) { InputBarPlanCardLogic.finalizeForStopped(it) }
        finalizeAndPersistSubagents(handle) { SubagentTrackingLogic.finalizeForStopped(it) }
        turnRunner.stop(chatId)
        handle.job?.cancel()
        handle.activeThoughtBuffer.value = ""
        handle.ciStatusText.value = ""
        syncLiveStatus(handle, handle.liveStatusTracker.clear())
        handle.isGenerating.value = false
        handle.isStopping.value = false
    }

    fun stopSession(chatId: String) {
        hardCancelSession(chatId)
    }

    fun stopAllSessions() {
        activeSessions.keys.toList().forEach { stopSession(it) }
    }

    /**
     * Immediately halts every running session when Android ConnectivityManager reports
     * validated internet loss, preserving partial output/tree/files and saving a factual checkpoint.
     */
    fun handleNetworkLostOnAllActive() {
        activeSessions.values.toList().forEach { handle ->
            if (!handle.isGenerating.value) return@forEach
            promptQueue.pauseForTurn(handle.chatId, handle.activeTurnId)
            val msgId = handle.currentAssistantMsgId
            val tree = if (msgId != null) handle.executionTrees.value[msgId] else null
            val partial = if (msgId != null) handle.messages.value.firstOrNull { it.id == msgId }?.content.orEmpty() else ""
            val cp = buildCheckpointFromHandle(handle, originalPrompt = "", tree = tree, partialOutput = partial)
            scope.launch {
                runCatching { persistence.saveInterruptedCheckpoint(cp) }
                appendErrorAndFlush(handle, NETWORK_DROP_WARNING_TEXT)
            }
            updateTaskTree(handle, flushNow = true) { t ->
                TaskExecutionTreeReducer.applyRunStatus(t, TaskRunStatus.FAILED, NETWORK_DROP_WARNING_TEXT)
            }
            finalizeAndPersistPlan(handle) { InputBarPlanCardLogic.finalizeForFailed(it) }
            finalizeAndPersistSubagents(handle) { SubagentTrackingLogic.finalizeForFailed(it) }
            turnRunner.stop(handle.chatId)
            handle.job?.cancel()
            handle.activeThoughtBuffer.value = ""
            handle.ciStatusText.value = ""
            syncLiveStatus(handle, handle.liveStatusTracker.clear())
            handle.isGenerating.value = false
            handle.isStopping.value = false
        }
    }

    private fun persistStepCheckpointAsync(handle: ActiveSessionHandle, request: SessionTurnRequest) {
        if (handle.sessionMode != SessionMode.TASK) return
        val gen = checkpointGenByChat.computeIfAbsent(handle.chatId) { AtomicLong(0L) }.get()
        handle.pendingCheckpointJob?.cancel()
        handle.pendingCheckpointJob = scope.launch(Dispatchers.IO) {
            persistCheckpoint(handle, request, expectedGen = gen)
        }
    }

    private suspend fun drainPendingCheckpoint(handle: ActiveSessionHandle) {
        checkpointGenByChat.computeIfAbsent(handle.chatId) { AtomicLong(0L) }.incrementAndGet()
        val pending = handle.pendingCheckpointJob
        handle.pendingCheckpointJob = null
        if (pending != null) {
            pending.cancel()
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                pending.join()
            }
        }
    }

    private suspend fun persistCheckpoint(
        handle: ActiveSessionHandle,
        request: SessionTurnRequest,
        expectedGen: Long? = null
    ) {
        val msgId = handle.currentAssistantMsgId
        val tree = if (msgId != null) handle.executionTrees.value[msgId] else null
        val partial = if (msgId != null) handle.messages.value.firstOrNull { it.id == msgId }?.content.orEmpty() else ""
        val cp = buildCheckpointFromHandle(
            handle = handle,
            originalPrompt = request.visibleUserText.ifBlank { request.promptText },
            tree = tree,
            partialOutput = partial,
            branch = request.branch
        )
        if (expectedGen != null && checkpointGenByChat[handle.chatId]?.get() != expectedGen) {
            return
        }
        runCatching { persistence.saveInterruptedCheckpoint(cp) }
    }

    private fun buildCheckpointFromHandle(
        handle: ActiveSessionHandle,
        originalPrompt: String,
        tree: TaskExecutionTreeState?,
        partialOutput: String,
        branch: String = "main"
    ): InterruptedCheckpoint {
        val completedSteps = buildList {
            tree?.planSteps?.filter { it.status == PlanStepStatus.COMPLETED }?.forEach { add(it.title) }
            if (isEmpty() && tree != null) {
                tree.entries.forEach { entry ->
                    when (entry) {
                        is com.codegram.android.data.ExecutionTimelineEntry.Explore -> add("Explored ${entry.record.displayName}")
                        is com.codegram.android.data.ExecutionTimelineEntry.Command ->
                            if (!entry.record.isRunning) add("Ran ${entry.record.shortLabel}")
                        is com.codegram.android.data.ExecutionTimelineEntry.Edit -> add("Edited ${entry.record.displayName}")
                    }
                }
            }
        }
        val remainingSteps = tree?.planSteps
            ?.filter { it.status != PlanStepStatus.COMPLETED }
            ?.map { it.title }
            .orEmpty()
        val modifiedFiles = buildList {
            tree?.entries
                ?.filterIsInstance<com.codegram.android.data.ExecutionTimelineEntry.Edit>()
                ?.forEach { add(it.record.path) }
            val msg = handle.currentAssistantMsgId?.let { id ->
                handle.messages.value.firstOrNull { it.id == id }
            }
            msg?.diffs?.forEach { d -> if (d.file.isNotBlank() && d.file !in this) add(d.file) }
        }.distinct()
        val lastBuild = handle.ciStatusText.value.ifBlank {
            tree?.status?.name.orEmpty()
        }
        return InterruptedCheckpoint(
            chatId = handle.chatId,
            sessionMode = handle.sessionMode,
            originalUserPrompt = originalPrompt,
            completedSteps = completedSteps,
            remainingSteps = remainingSteps,
            modifiedFiles = modifiedFiles,
            partialAssistantOutput = partialOutput.replace(NETWORK_DROP_WARNING_TEXT, "").trim(),
            repoFullName = handle.repoSlug,
            branch = branch.ifBlank { "main" },
            lastBuildState = lastBuild,
            workspacePath = handle.workspacePath
        )
    }

    /**
     * Thread-safely pushes an updated [ApprovalPolicy] live into active Chat/Task sessions
     * mid-turn and auto-resolves any currently pending permission card allowed by the new mode.
     * Never overrides a card the user has already denied.
     */
    fun updateApprovalPolicy(policy: ApprovalPolicy, sessionId: String? = null): List<String> {
        val targets = if (sessionId.isNullOrBlank()) {
            activeSessions.values.toList()
        } else {
            listOfNotNull(activeSessions[sessionId])
        }
        val autoResolved = mutableListOf<String>()
        for (handle in targets) {
            handle.approvalPolicy = policy
            turnRunner.updateApprovalPolicy(handle.chatId, policy)
            val pending = handle.pendingApproval.value ?: continue
            if (pending.requestId in deniedApprovalRequestIds) continue
            val allowByNewMode = when (policy) {
                ApprovalPolicy.AUTO -> true
                ApprovalPolicy.AUTO_EDIT -> PermissionPolicyClassifier.decide(
                    policy = policy,
                    toolName = pending.toolName,
                    kind = pending.kind,
                    targetOrCommand = pending.command,
                    workspacePath = handle.workspacePath
                ) == PermissionDecision.ALLOW
                ApprovalPolicy.ASK -> false
            }
            if (allowByNewMode) {
                val allowId = ApprovalDecisionResolver.allowOptionId(pending.options)
                    ?: if (pending.options.isEmpty()) "allow_once" else null
                if (allowId != null && handle.pendingApproval.compareAndSet(pending, null)) {
                    turnRunner.sendApproval(handle.chatId, pending.requestId, allowId)
                    syncLiveStatus(handle, handle.liveStatusTracker.onPendingApproval(false))
                    autoResolved += pending.requestId
                }
            }
        }
        return autoResolved
    }

    fun respondToApproval(chatId: String, requestId: String, decision: String): Boolean {
        val handle = activeSessions[chatId] ?: return false
        val pending = handle.pendingApproval.value ?: return false
        if (pending.requestId != requestId) return false
        // Unknown/blank/denied decisions always resolve to a real reject option or cancel.
        val resolved = ApprovalDecisionResolver.resolve(pending.options, decision)
        val allowId = ApprovalDecisionResolver.allowOptionId(pending.options)
        val isAllow = (allowId != null && resolved == allowId) ||
            (pending.options.isEmpty() && resolved in setOf("allow_once", "allow_session", "allow_always", "allow"))
        if (!isAllow) {
            deniedApprovalRequestIds.add(requestId)
        }
        turnRunner.sendApproval(chatId, requestId, resolved)
        handle.pendingApproval.value = null
        syncLiveStatus(handle, handle.liveStatusTracker.onPendingApproval(false))
        return true
    }

    private fun cancelPendingApproval(handle: ActiveSessionHandle) {
        val pending = handle.pendingApproval.value ?: return
        val resolved = ApprovalDecisionResolver.resolve(pending.options, ApprovalDecisionResolver.CANCEL)
        turnRunner.sendApproval(handle.chatId, pending.requestId, resolved)
        handle.pendingApproval.value = null
        syncLiveStatus(handle, handle.liveStatusTracker.onPendingApproval(false))
    }

    private fun syncLiveStatus(handle: ActiveSessionHandle, nextLabel: String?) {
        if (nextLabel != null && handle.liveStatusText.value != nextLabel) {
            handle.liveStatusText.value = nextLabel
            runCatching {
                callbacks.onTurnJournalEvent(
                    chatId = handle.chatId,
                    title = handle.title,
                    startedAtMs = handle.turnStartedAtMs,
                    statusLabel = nextLabel,
                    isRunning = handle.isGenerating.value
                )
            }
        }
    }

    private fun refreshRunningIds(latestTitle: String) {
        val keys = activeSessions.keys.toSet()
        _runningChatIds.value = keys
        val title = latestTitle.ifBlank { activeSessions.values.firstOrNull()?.title.orEmpty() }
        callbacks.onActiveCountChanged(keys.size, title)
    }

    fun appendBuildMilestone(handle: ActiveSessionHandle, rawText: String) {
        val prevCount = handle.messages.value.firstOrNull { it.id == handle.currentAssistantMsgId }?.buildMilestones?.size ?: 0
        updateAssistant(handle) { msg ->
            msg.copy(buildMilestones = BuildMilestoneTracker.appendUnique(msg.buildMilestones, rawText))
        }
        val nextCount = handle.messages.value.firstOrNull { it.id == handle.currentAssistantMsgId }?.buildMilestones?.size ?: 0
        if (nextCount > prevCount) {
            scheduleDebouncedPersist(handle)
        }
    }

    /**
     * Routes mid-turn progress prose emitted BEFORE a subsequent tool call out of the visible
     * main chat bubble and into the collapsible Execution Tree / single replaceable live status
     * header. Never discards `codegram-interview` JSON blocks. Preserves `lastInterimText` so
     * a turn ending right after a tool call with zero trailing prose never finishes blank.
     */
    private fun routeInterimTextToExecutionTree(handle: ActiveSessionHandle) {
        val interim = synchronized(handle.turnBuffer) {
            val current = handle.turnBuffer.toString()
            if (current.isBlank()) return
            if (current.contains("codegram-interview", ignoreCase = true) ||
                current.contains("codegram_interview", ignoreCase = true)
            ) {
                return
            }
            handle.turnBuffer.setLength(0)
            current.trim()
        }
        if (interim.isEmpty()) return
        handle.lastInterimText = interim
        updateAssistant(handle) { msg -> msg.copy(content = "") }
        if (handle.sessionMode == SessionMode.TASK) {
            updateTaskTree(handle, flushNow = false) { tree ->
                TaskExecutionTreeReducer.recordInterimProgress(tree, interim)
            }
        }
    }

    private fun updateAssistant(handle: ActiveSessionHandle, transform: (ChatMessage) -> ChatMessage) {
        val id = handle.currentAssistantMsgId ?: return
        handle.messages.update { list ->
            list.map { msg -> if (msg.id == id) transform(msg) else msg }
        }
    }

    private fun upsertToolStep(handle: ActiveSessionHandle, step: ToolStep, flushNow: Boolean) {
        updateAssistant(handle) { msg ->
            val mutable = msg.toolSteps.toMutableList()
            val idx = mutable.indexOfFirst { it.id == step.id }
            if (idx >= 0) {
                val prev = mutable[idx]
                mutable[idx] = prev.copy(
                    label = step.label.ifBlank { prev.label },
                    status = step.status,
                    durationMs = if (step.durationMs > 0L) step.durationMs else prev.durationMs,
                    exitCode = step.exitCode ?: prev.exitCode,
                    detail = step.detail.ifBlank { prev.detail },
                    kind = step.kind.ifBlank { prev.kind },
                    command = step.command.ifBlank { prev.command },
                    cwd = step.cwd.ifBlank { prev.cwd },
                    output = step.output.ifBlank { prev.output },
                    diffText = step.diffText.ifBlank { prev.diffText }
                )
            } else {
                mutable += step
            }
            msg.copy(toolSteps = mutable)
        }
        if (flushNow) {
            scope.launch { flushAssistantNow(handle) }
        } else {
            scheduleDebouncedPersist(handle)
        }
    }

    private suspend fun appendDiff(handle: ActiveSessionHandle, diff: FileDiff) {
        val id = handle.currentAssistantMsgId ?: return
        var updated: ChatMessage? = null
        handle.messages.update { list ->
            list.map { msg ->
                if (msg.id == id && msg.diffs.none { it.file.equals(diff.file, ignoreCase = true) }) {
                    val next = msg.copy(diffs = msg.diffs + diff)
                    updated = next
                    next
                } else msg
            }
        }
        updated?.let { persistence.upsertMessage(it) }
    }

    private suspend fun appendErrorAndFlush(handle: ActiveSessionHandle, errorText: String) {
        updateAssistant(handle) { msg ->
            val content = when {
                msg.content.isBlank() -> errorText
                msg.content.contains(errorText) -> msg.content
                else -> msg.content + "\n\n" + errorText
            }
            msg.copy(content = content)
        }
        flushAssistantNow(handle)
    }

    private suspend fun markStoppedAndFlush(handle: ActiveSessionHandle) {
        updateAssistant(handle) { msg ->
            val updatedSteps = msg.toolSteps.map { st ->
                if (st.status == StepStatus.RUNNING) st.copy(status = StepStatus.STOPPED) else st
            }
            val nextContent = if (msg.content.isBlank()) "User cancelled agent execution." else msg.content
            msg.copy(content = nextContent, toolSteps = updatedSteps)
        }
        flushAssistantNow(handle)
    }

    private fun scheduleDebouncedPersist(handle: ActiveSessionHandle) {
        val now = System.currentTimeMillis()
        if (now - handle.lastPersistMs >= persistDebounceMs) {
            handle.lastPersistMs = now
            scope.launch { flushAssistantNow(handle) }
            return
        }
        if (handle.pendingPersistJob?.isActive == true) return
        handle.pendingPersistJob = scope.launch {
            delay(persistDebounceMs)
            handle.lastPersistMs = System.currentTimeMillis()
            flushAssistantNow(handle)
        }
    }

    private fun updateTaskTree(
        handle: ActiveSessionHandle,
        flushNow: Boolean,
        transform: (TaskExecutionTreeState) -> TaskExecutionTreeState
    ) {
        if (handle.sessionMode != SessionMode.TASK) return
        val msgId = handle.currentAssistantMsgId ?: return
        handle.executionTrees.update { map ->
            val current = map[msgId] ?: TaskExecutionTreeState(
                chatId = handle.chatId,
                messageId = msgId,
                status = TaskRunStatus.RUNNING
            )
            map + (msgId to transform(current))
        }
        if (flushNow) {
            scope.launch { flushTaskTreeNow(handle) }
        }
    }

    private suspend fun flushTaskTreeNow(handle: ActiveSessionHandle) {
        if (handle.sessionMode != SessionMode.TASK) return
        val msgId = handle.currentAssistantMsgId ?: return
        val tree = handle.executionTrees.value[msgId] ?: return
        if (!tree.hasAnyRealData && tree.status == TaskRunStatus.RUNNING) return
        runCatching { persistence.upsertTaskExecutionTree(tree) }
    }

    private fun finalizeAndPersistPlan(
        handle: ActiveSessionHandle,
        transform: (List<TaskChecklistItem>) -> List<TaskChecklistItem>
    ) {
        val current = handle.activePlanItems.value
        if (current.isEmpty()) return
        val updated = transform(current)
        if (updated != current) {
            handle.activePlanItems.value = updated
        }
        runCatching { persistence.savePlanCard(handle.chatId, updated) }
    }

    private fun finalizeAndPersistSubagents(
        handle: ActiveSessionHandle,
        transform: (List<SubagentTaskInfo>) -> List<SubagentTaskInfo>
    ) {
        val current = handle.activeSubagents.value
        if (current.isEmpty()) return
        val updated = transform(current)
        if (updated != current) {
            handle.activeSubagents.value = updated
        }
        runCatching { persistence.saveSubagents(handle.chatId, updated) }
    }

    private fun releaseComposerRunningStateImmediately(handle: ActiveSessionHandle) {
        val wasActive = handle.isGenerating.value || handle.isStopping.value || activeSessions[handle.chatId] === handle
        cancelPendingApproval(handle)
        handle.isStopping.value = false
        handle.isGenerating.value = false
        handle.activeThoughtBuffer.value = ""
        handle.pendingApproval.value = null
        syncLiveStatus(handle, handle.liveStatusTracker.clear())
        // Never let a finishing old handle evict a newer turn started on the same thread.
        if (activeSessions[handle.chatId] === handle) {
            activeSessions.remove(handle.chatId)
        }
        if (wasActive) {
            refreshRunningIds("")
        }
    }

    private suspend fun flushAssistantNow(handle: ActiveSessionHandle) {
        val id = handle.currentAssistantMsgId ?: return
        val snap = handle.messages.value.firstOrNull { it.id == id } ?: return
        runCatching { persistence.upsertMessage(snap) }
        if (handle.sessionMode == SessionMode.TASK) {
            flushTaskTreeNow(handle)
        }
    }
}
