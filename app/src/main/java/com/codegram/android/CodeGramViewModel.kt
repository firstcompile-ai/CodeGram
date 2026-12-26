package com.codegram.android

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.codegram.android.agents.AgentRegistry
import com.codegram.android.agents.SecretMasker
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgentInstallProgress
import com.codegram.android.data.AppScreen
import com.codegram.android.data.ApprovalPolicy
import com.codegram.android.data.ApprovalRequest
import com.codegram.android.data.ApprovalRule
import com.codegram.android.data.AuthStatus
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.Conversation
import com.codegram.android.data.FileDiff
import com.codegram.android.data.InstalledAgent
import com.codegram.android.data.SetupProgress
import com.codegram.android.data.StepStatus
import com.codegram.android.data.ToolStep
import com.codegram.android.pty.AgentEvent
import com.codegram.android.pty.DirectPtySession
import com.codegram.android.pty.ForegroundRuntimeService
import com.codegram.android.pty.PtyEvent
import com.codegram.android.runtime.RepairReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

data class MainUiState(
    val isBootstrapping: Boolean = true,
    val needsSetupRecovery: Boolean = false,
    val currentScreen: AppScreen = AppScreen.ONBOARDING_WELCOME,
    val isDarkTheme: Boolean = true,
    val baseRuntimeReady: Boolean = false,
    val baseRuntimeSizeBytes: Long = 0L,
    val setupProgress: SetupProgress = SetupProgress(),
    val isBaseSetupRunning: Boolean = false,
    val installedAgents: List<InstalledAgent> = emptyList(),
    val activeAgentId: AgentId = AgentId.AGY,
    val agentInstalls: Map<AgentId, AgentInstallProgress> = emptyMap(),
    val approvalPolicy: ApprovalPolicy = ApprovalPolicy.ASK,
    val approvalRules: List<ApprovalRule> = emptyList(),
    val workspacePath: String = "/root/workspace",
    val conversations: List<Conversation> = emptyList(),
    val searchQuery: String = "",
    val activeConversationId: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    val isGenerating: Boolean = false,
    val pendingApproval: ApprovalRequest? = null,
    val authStatusMessage: String? = null,
    val authInProgress: Boolean = false,
    val oauthUrlDetected: String? = null,
    val terminalOutput: String = "",
    val terminalSessionLabel: String = "bash",
    val terminalCtrlActive: Boolean = false,
    val terminalAltActive: Boolean = false,
    val repairReport: RepairReport? = null,
    val isRepairRunning: Boolean = false,
    val statusToast: String? = null,
    val githubRepoSlug: String = ""
)

class CodeGramViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CodeGramApp

    // Accessed lazily off the Main Thread during startup.
    private val db get() = app.database
    private val settings get() = app.settings
    private val launcher get() = app.prootLauncher
    private val bridge get() = app.stdioAgentBridge

    private var authPtySession: DirectPtySession? = null
    private var terminalPtySession: DirectPtySession? = null
    private var currentAssistantMsgId: String? = null
    private var activeTurnId: String? = null

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    init {
        // Render first Compose frame immediately (<100ms); run all I/O on Dispatchers.IO.
        runSafeStartup()
        observeBackgroundInstalls()
    }

    private fun observeBackgroundInstalls() {
        viewModelScope.launch {
            app.baseSetupProgress.collect { progress ->
                _uiState.update { state ->
                    val advance = progress.completed && state.currentScreen == AppScreen.ONBOARDING_BASE_SETUP
                    state.copy(
                        setupProgress = progress,
                        needsSetupRecovery = if (progress.completed) false else state.needsSetupRecovery,
                        baseRuntimeReady = if (progress.completed) true else state.baseRuntimeReady,
                        baseRuntimeSizeBytes = if (progress.diskSizeBytes > 0L) progress.diskSizeBytes else state.baseRuntimeSizeBytes,
                        currentScreen = if (advance) AppScreen.ONBOARDING_AGENT_PICKER else state.currentScreen
                    )
                }
            }
        }
        viewModelScope.launch {
            app.isBaseSetupRunning.collect { running ->
                _uiState.update { state ->
                    state.copy(
                        isBaseSetupRunning = running,
                        needsSetupRecovery = if (running) false else state.needsSetupRecovery
                    )
                }
            }
        }
        viewModelScope.launch {
            app.agentInstalls.collect { installs ->
                val refreshed = withContext(Dispatchers.IO) {
                    runCatching { db.listInstalledAgents() }.getOrDefault(emptyList())
                }
                _uiState.update { state ->
                    state.copy(
                        agentInstalls = installs,
                        installedAgents = refreshed,
                        activeAgentId = refreshed.firstOrNull { it.isActive }?.agentId ?: state.activeAgentId
                    )
                }
            }
        }
    }

    private fun runSafeStartup() {
        viewModelScope.launch {
            val loaded = withTimeoutOrNull(3_000L) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val interrupted = launcher.isSetupInterrupted()
                        val markedReady = launcher.isBaseMarkedReady()
                        val runningNow = app.isBaseSetupRunning.value
                        val agents = db.listInstalledAgents()
                        val convs = db.listConversations()
                        val rules = db.listApprovalRules()
                        val isDark = settings.isDarkTheme
                        val onboardingDone = settings.onboardingComplete
                        val activeAgent = agents.firstOrNull { it.isActive }?.agentId ?: settings.activeAgentId
                        val policy = settings.approvalPolicy
                        val workspace = settings.activeWorkspacePath
                        val repoSlug = settings.githubRepoSlug

                        // Atomic marker check: never hang verifying or walking a half-installed rootfs
                        val baseReady = markedReady && !interrupted
                        val hasInstalled = agents.isNotEmpty()
                        val firstScreen = when {
                            runningNow -> AppScreen.ONBOARDING_BASE_SETUP
                            interrupted -> AppScreen.ONBOARDING_BASE_SETUP
                            onboardingDone && baseReady && hasInstalled -> AppScreen.MAIN_CHAT
                            baseReady && hasInstalled -> AppScreen.ONBOARDING_SIGN_IN
                            baseReady -> AppScreen.ONBOARDING_AGENT_PICKER
                            !markedReady && launcher.hasExtractedRootfsWithDpkg() -> AppScreen.ONBOARDING_BASE_SETUP
                            else -> AppScreen.ONBOARDING_WELCOME
                        }

                        MainUiState(
                            isBootstrapping = false,
                            needsSetupRecovery = interrupted && !runningNow,
                            currentScreen = firstScreen,
                            isDarkTheme = isDark,
                            baseRuntimeReady = baseReady,
                            baseRuntimeSizeBytes = 0L, // Computed lazily off Main Thread only in Settings
                            setupProgress = app.baseSetupProgress.value,
                            isBaseSetupRunning = runningNow,
                            installedAgents = agents,
                            activeAgentId = activeAgent,
                            agentInstalls = app.agentInstalls.value,
                            approvalPolicy = policy,
                            approvalRules = rules,
                            workspacePath = workspace,
                            conversations = convs,
                            githubRepoSlug = repoSlug
                        )
                    }.getOrNull()
                }
            }

            if (loaded != null) {
                _uiState.value = loaded
                observeAgentBridge()
            } else {
                // Hard timeout or unexpected I/O failure fallback: NEVER leave a black screen.
                _uiState.value = MainUiState(
                    isBootstrapping = false,
                    needsSetupRecovery = true,
                    currentScreen = AppScreen.ONBOARDING_BASE_SETUP
                )
                observeAgentBridge()
            }
        }
    }

    private fun observeAgentBridge() {
        viewModelScope.launch {
            bridge.events.collect { event ->
                when (event) {
                    is AgentEvent.Ready -> Unit
                    is AgentEvent.Token -> appendAssistantToken(event.text)
                    is AgentEvent.Step -> upsertAssistantStep(event.toolStep)
                    is AgentEvent.Diff -> appendAssistantDiff(event.diff)
                    is AgentEvent.Approval -> {
                        val agentName = _uiState.value.activeAgentId.displayName
                        _uiState.update {
                            it.copy(
                                pendingApproval = ApprovalRequest(
                                    requestId = event.requestId,
                                    command = event.command,
                                    cwd = event.cwd,
                                    agentName = agentName
                                )
                            )
                        }
                    }
                    is AgentEvent.Done -> finalizeAssistantTurn(event.shadowGitRef, null)
                    is AgentEvent.Stopped -> finalizeAssistantTurn("", "Stopped by user.")
                    is AgentEvent.UndoResult -> {
                        _uiState.update { it.copy(statusToast = event.message) }
                    }
                    is AgentEvent.Error -> finalizeAssistantTurn("", event.message)
                }
            }
        }
    }

    // --- Navigation ---

    fun navigateTo(screen: AppScreen) {
        _uiState.update { it.copy(currentScreen = screen, statusToast = null) }
        if (screen == AppScreen.TERMINAL) {
            ensureTerminalStarted()
        }
        if (screen == AppScreen.SETTINGS || screen == AppScreen.AGENTS_MANAGER) {
            refreshRuntimeSize()
        }
    }

    fun toggleTheme(isDark: Boolean) {
        settings.isDarkTheme = isDark
        _uiState.update { it.copy(isDarkTheme = isDark) }
    }

    fun clearToast() {
        _uiState.update { it.copy(statusToast = null) }
    }

    // --- Onboarding Step 2: Base Linux Runtime Setup ---

    fun startBaseLinuxSetup(resetFirst: Boolean = false) {
        _uiState.update { it.copy(needsSetupRecovery = false) }
        app.startBaseLinuxSetup(resetFirst = resetFirst)
    }

    fun markExplicitBackgroundDownload() {
        app.backgroundDownloadExplicitlyRequested = true
    }

    // --- Onboarding Step 3 / Agents Manager: Real On-Demand Agent Installer ---

    fun installAgent(agentId: AgentId) {
        app.startAgentInstall(agentId) {
            refreshRuntimeSize()
            _uiState.update {
                it.copy(
                    installedAgents = db.listInstalledAgents(),
                    statusToast = "${agentId.displayName} installed"
                )
            }
        }
    }

    fun removeAgent(agentId: AgentId) {
        viewModelScope.launch(Dispatchers.IO) {
            app.agentInstaller.removeAgent(agentId)
            launcher.authVault.clearAgentCredentials(agentId)
            settings.clearApiKey(agentId)
            db.deleteInstalledAgent(agentId)
            val remaining = db.listInstalledAgents()
            val nextActive = remaining.firstOrNull { it.isActive }?.agentId ?: remaining.firstOrNull()?.agentId ?: AgentId.AGY
            if (remaining.isNotEmpty()) {
                db.setActiveAgent(nextActive)
                settings.activeAgentId = nextActive
            }
            _uiState.update {
                it.copy(
                    installedAgents = db.listInstalledAgents(),
                    activeAgentId = nextActive,
                    agentInstalls = it.agentInstalls - agentId,
                    statusToast = "${agentId.displayName} removed"
                )
            }
            refreshRuntimeSize()
        }
    }

    fun selectActiveAgent(agentId: AgentId) {
        val installed = _uiState.value.installedAgents.any { it.agentId == agentId }
        if (installed) {
            db.setActiveAgent(agentId)
        }
        settings.activeAgentId = agentId
        _uiState.update {
            it.copy(
                activeAgentId = agentId,
                installedAgents = db.listInstalledAgents()
            )
        }
    }

    fun continueFromAgentPicker() {
        if (_uiState.value.installedAgents.isEmpty()) return
        val active = _uiState.value.installedAgents.firstOrNull { it.isActive } ?: _uiState.value.installedAgents.first()
        settings.activeAgentId = active.agentId
        _uiState.update {
            it.copy(
                activeAgentId = active.agentId,
                currentScreen = AppScreen.ONBOARDING_SIGN_IN,
                authStatusMessage = null
            )
        }
    }

    // --- Onboarding Step 4: Direct PTY OAuth / API Key Sign-In ---

    fun launchAgentOAuth(context: Context) {
        val agentId = _uiState.value.activeAgentId
        val spec = AgentRegistry.specFor(agentId)
        ForegroundRuntimeService.start(app)

        authPtySession?.close()
        val session = DirectPtySession(
            launcher = launcher,
            mode = "exec",
            command = spec.loginCommand,
            cwd = _uiState.value.workspacePath,
            extraEnv = buildAgentEnv()
        )
        authPtySession = session

        _uiState.update {
            it.copy(
                authInProgress = true,
                authStatusMessage = "Starting direct PTY login for ${agentId.displayName}...",
                oauthUrlDetected = null
            )
        }

        val buffer = StringBuilder()
        viewModelScope.launch {
            session.events.collect { ev ->
                when (ev) {
                    is PtyEvent.Ready -> Unit
                    is PtyEvent.Output -> {
                        buffer.append(ev.data)
                        val maybeUrl = SecretMasker.extractAuthUrl(buffer.toString())
                        if (maybeUrl != null && _uiState.value.oauthUrlDetected != maybeUrl) {
                            _uiState.update {
                                it.copy(
                                    oauthUrlDetected = maybeUrl,
                                    authStatusMessage = "Complete sign-in in browser, then paste the authorization code below."
                                )
                            }
                            runCatching {
                                CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(maybeUrl))
                            }
                        }
                        if (agentId != AgentId.AGY && ev.data.contains("logged in", ignoreCase = true)) {
                            completeAgentSignIn(AuthStatus.SIGNED_IN)
                        }
                    }
                    is PtyEvent.Exited -> {
                        _uiState.update { it.copy(authInProgress = false) }
                        if (ev.code == 0 || launcher.authVault.hasExistingCredentials(agentId)) {
                            completeAgentSignIn(AuthStatus.SIGNED_IN)
                        }
                    }
                    is PtyEvent.Error -> {
                        _uiState.update {
                            it.copy(
                                authInProgress = false,
                                authStatusMessage = ev.message
                            )
                        }
                    }
                }
            }
        }
        session.start(cols = 100, rows = 30)
    }

    fun submitAuthCodeOrKey(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(authStatusMessage = "Paste your authorization code or callback URL.") }
            return
        }
        val agentId = _uiState.value.activeAgentId
        val spec = AgentRegistry.specFor(agentId)

        // Check if user provided a direct API key for Claude Code or OpenCode
        val looksLikeApiKey = spec.envKeyName != null &&
            (trimmed.startsWith("sk-") || trimmed.startsWith("AIza") || trimmed.startsWith("gsk_") || trimmed.length >= 28 && !trimmed.contains("http"))

        if (looksLikeApiKey && spec.envKeyName != null) {
            settings.setApiKey(agentId, trimmed)
            completeAgentSignIn(AuthStatus.API_KEY)
            return
        }

        val code = SecretMasker.extractOAuthCode(trimmed)
        val liveSession = authPtySession
        if (liveSession != null && liveSession.isRunning) {
            _uiState.update { it.copy(authStatusMessage = "Verifying authorization code via PTY...") }
            liveSession.sendInput(code + "\r")
            // Also verify vault credentials shortly after sending code
            viewModelScope.launch(Dispatchers.IO) {
                kotlinx.coroutines.delay(1800)
                if (launcher.authVault.hasExistingCredentials(agentId) || !liveSession.isRunning) {
                    completeAgentSignIn(AuthStatus.SIGNED_IN)
                }
            }
        } else {
            _uiState.update {
                it.copy(authStatusMessage = "Tap '${spec.primaryActionLabel}' first to start the live PKCE PTY session.")
            }
        }
    }

    private fun completeAgentSignIn(status: AuthStatus) {
        val agentId = _uiState.value.activeAgentId
        db.updateAgentAuthStatus(agentId, status)
        settings.onboardingComplete = true
        authPtySession?.close()
        authPtySession = null
        _uiState.update {
            it.copy(
                authInProgress = false,
                authStatusMessage = null,
                installedAgents = db.listInstalledAgents(),
                currentScreen = AppScreen.MAIN_CHAT
            )
        }
    }

    fun signOutActiveAgent() {
        val agentId = _uiState.value.activeAgentId
        launcher.authVault.clearAgentCredentials(agentId)
        settings.clearApiKey(agentId)
        db.updateAgentAuthStatus(agentId, AuthStatus.SIGNED_OUT)
        _uiState.update {
            it.copy(
                installedAgents = db.listInstalledAgents(),
                currentScreen = AppScreen.ONBOARDING_SIGN_IN,
                authStatusMessage = "Signed out of ${agentId.displayName}."
            )
        }
    }

    // --- Chat & NDJSON Stdio Runner ---

    fun updateSearchQuery(query: String) {
        _uiState.update {
            it.copy(
                searchQuery = query,
                conversations = db.listConversations(query)
            )
        }
    }

    fun startNewChat() {
        _uiState.update {
            it.copy(
                activeConversationId = null,
                messages = emptyList(),
                currentScreen = AppScreen.MAIN_CHAT
            )
        }
    }

    fun openConversation(conv: Conversation) {
        val msgs = db.listMessages(conv.id)
        _uiState.update {
            it.copy(
                activeConversationId = conv.id,
                activeAgentId = conv.agentId,
                messages = msgs,
                currentScreen = AppScreen.MAIN_CHAT
            )
        }
    }

    fun sendPrompt(rawPrompt: String) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() || _uiState.value.isGenerating) return
        ForegroundRuntimeService.start(app)

        val now = System.currentTimeMillis()
        val agentId = _uiState.value.activeAgentId
        val convId = _uiState.value.activeConversationId ?: UUID.randomUUID().toString()
        val existingConv = _uiState.value.conversations.firstOrNull { it.id == convId }
        val conv = existingConv?.copy(updatedAt = now, agentId = agentId) ?: Conversation(
            id = convId,
            title = prompt.take(42),
            agentId = agentId,
            workspacePath = _uiState.value.workspacePath,
            pinned = false,
            createdAt = now,
            updatedAt = now
        )
        db.upsertConversation(conv)

        val userMsg = ChatMessage(
            id = UUID.randomUUID().toString(),
            conversationId = convId,
            role = "user",
            content = prompt,
            createdAt = now
        )
        db.upsertMessage(userMsg)

        val assistantId = UUID.randomUUID().toString()
        val turnId = UUID.randomUUID().toString()
        val assistantMsg = ChatMessage(
            id = assistantId,
            conversationId = convId,
            role = "assistant",
            content = "",
            createdAt = now + 1
        )
        db.upsertMessage(assistantMsg)

        currentAssistantMsgId = assistantId
        activeTurnId = turnId

        _uiState.update {
            it.copy(
                activeConversationId = convId,
                conversations = db.listConversations(it.searchQuery),
                messages = db.listMessages(convId),
                isGenerating = true,
                currentScreen = AppScreen.MAIN_CHAT
            )
        }

        bridge.sendChat(
            sessionId = convId,
            agentId = agentId,
            workspace = _uiState.value.workspacePath,
            prompt = prompt,
            turnId = turnId,
            policy = _uiState.value.approvalPolicy,
            extraEnv = buildAgentEnv()
        )
    }

    fun stopActiveTurn() {
        val convId = _uiState.value.activeConversationId ?: return
        bridge.stop(convId)
    }

    fun respondToApproval(decision: String) {
        val req = _uiState.value.pendingApproval ?: return
        bridge.sendApprovalDecision(req.requestId, decision)
        if (decision == "allow_session") {
            db.addApprovalRule(req.command.take(80), "session")
        }
        _uiState.update {
            it.copy(
                pendingApproval = null,
                approvalRules = db.listApprovalRules()
            )
        }
    }

    fun undoMessageChanges(message: ChatMessage) {
        if (message.shadowGitRef.isBlank()) {
            _uiState.update { it.copy(statusToast = "No ShadowGit checkpoint for this turn.") }
            return
        }
        bridge.undo(_uiState.value.workspacePath, message.shadowGitRef)
    }

    private fun appendAssistantToken(text: String) {
        val id = currentAssistantMsgId ?: return
        _uiState.update { state ->
            val updated = state.messages.map { msg ->
                if (msg.id == id) {
                    val next = msg.copy(content = msg.content + text)
                    db.upsertMessage(next)
                    next
                } else msg
            }
            state.copy(messages = updated)
        }
    }

    private fun upsertAssistantStep(step: ToolStep) {
        val id = currentAssistantMsgId ?: return
        _uiState.update { state ->
            val updated = state.messages.map { msg ->
                if (msg.id == id) {
                    val mutable = msg.toolSteps.toMutableList()
                    val idx = mutable.indexOfFirst { it.id == step.id }
                    if (idx >= 0) {
                        mutable[idx] = step
                    } else {
                        mutable += step
                    }
                    val next = msg.copy(toolSteps = mutable)
                    db.upsertMessage(next)
                    next
                } else msg
            }
            state.copy(messages = updated)
        }
    }

    private fun appendAssistantDiff(diff: FileDiff) {
        val id = currentAssistantMsgId ?: return
        _uiState.update { state ->
            val updated = state.messages.map { msg ->
                if (msg.id == id) {
                    val next = msg.copy(diffs = msg.diffs + diff)
                    db.upsertMessage(next)
                    next
                } else msg
            }
            state.copy(messages = updated)
        }
    }

    private fun finalizeAssistantTurn(shadowRef: String, errorText: String?) {
        val id = currentAssistantMsgId
        if (id != null) {
            _uiState.update { state ->
                val updated = state.messages.map { msg ->
                    if (msg.id == id) {
                        val content = if (!errorText.isNullOrBlank() && msg.content.isBlank()) {
                            errorText
                        } else if (!errorText.isNullOrBlank()) {
                            msg.content + "\n\n" + errorText
                        } else msg.content
                        val next = msg.copy(content = content, shadowGitRef = shadowRef)
                        db.upsertMessage(next)
                        next
                    } else msg
                }
                state.copy(messages = updated, isGenerating = false)
            }
        } else {
            _uiState.update { it.copy(isGenerating = false) }
        }
        currentAssistantMsgId = null
        activeTurnId = null
    }

    // --- Full Interactive Linux PTY Terminal ---

    fun ensureTerminalStarted() {
        if (terminalPtySession?.isRunning == true) return
        if (!launcher.isRootfsReady()) {
            _uiState.update {
                it.copy(terminalOutput = "Linux runtime is not installed yet. Complete Base Linux Setup first.\n")
            }
            return
        }
        ForegroundRuntimeService.start(app)
        val session = DirectPtySession(
            launcher = launcher,
            mode = "shell",
            cwd = _uiState.value.workspacePath,
            extraEnv = buildAgentEnv()
        )
        terminalPtySession = session
        viewModelScope.launch {
            session.events.collect { ev ->
                when (ev) {
                    is PtyEvent.Ready -> Unit
                    is PtyEvent.Output -> {
                        _uiState.update { state ->
                            val combined = state.terminalOutput + ev.data
                            // Keep terminal buffer bounded for smooth Compose rendering
                            val trimmed = if (combined.length > 48_000) combined.takeLast(40_000) else combined
                            state.copy(terminalOutput = trimmed)
                        }
                    }
                    is PtyEvent.Exited -> {
                        _uiState.update {
                            it.copy(terminalOutput = it.terminalOutput + "\n[Session exited with code ${ev.code}]\n")
                        }
                    }
                    is PtyEvent.Error -> {
                        _uiState.update {
                            it.copy(terminalOutput = it.terminalOutput + "\n[PTY error: ${ev.message}]\n")
                        }
                    }
                }
            }
        }
        session.start(cols = 80, rows = 28)
    }

    fun restartTerminal() {
        terminalPtySession?.close()
        terminalPtySession = null
        _uiState.update { it.copy(terminalOutput = "") }
        ensureTerminalStarted()
    }

    fun clearTerminal() {
        _uiState.update { it.copy(terminalOutput = "") }
    }

    fun sendTerminalInput(text: String) {
        val state = _uiState.value
        val transformed = when {
            state.terminalCtrlActive && text.length == 1 -> {
                val ch = text.lowercase()[0]
                if (ch in 'a'..'z') ((ch - 'a' + 1).toChar()).toString() else text
            }
            state.terminalAltActive -> "\u001B$text"
            else -> text
        }
        if (state.terminalCtrlActive || state.terminalAltActive) {
            _uiState.update { it.copy(terminalCtrlActive = false, terminalAltActive = false) }
        }
        terminalPtySession?.sendInput(transformed)
    }

    fun toggleTerminalCtrl() {
        _uiState.update { it.copy(terminalCtrlActive = !it.terminalCtrlActive) }
    }

    fun toggleTerminalAlt() {
        _uiState.update { it.copy(terminalAltActive = !it.terminalAltActive) }
    }

    fun sendTerminalExtraKey(key: String) {
        when (key) {
            "ESC" -> terminalPtySession?.sendInput("\u001B")
            "TAB" -> terminalPtySession?.sendInput("\t")
            "CTRL" -> toggleTerminalCtrl()
            "ALT" -> toggleTerminalAlt()
            "UP" -> terminalPtySession?.sendInput("\u001B[A")
            "DOWN" -> terminalPtySession?.sendInput("\u001B[B")
            "LEFT" -> terminalPtySession?.sendInput("\u001B[D")
            "RIGHT" -> terminalPtySession?.sendInput("\u001B[C")
            "|" -> terminalPtySession?.sendInput("|")
            "/" -> terminalPtySession?.sendInput("/")
        }
    }

    // --- Settings, Soft-Repair, Permissions, GitHub Builder ---

    fun setApprovalPolicy(policy: ApprovalPolicy) {
        settings.approvalPolicy = policy
        _uiState.update { it.copy(approvalPolicy = policy) }
    }

    fun deleteApprovalRule(id: Long) {
        db.deleteApprovalRule(id)
        _uiState.update { it.copy(approvalRules = db.listApprovalRules()) }
    }

    fun runSoftRepair() {
        if (_uiState.value.isRepairRunning) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRepairRunning = true, repairReport = null) }
            val report = app.softRepairManager.repair()
            _uiState.update {
                it.copy(
                    isRepairRunning = false,
                    repairReport = report,
                    baseRuntimeSizeBytes = launcher.computeRuntimeSizeBytes(),
                    statusToast = report.summary
                )
            }
        }
    }

    fun saveGithubRepoSlug(slug: String) {
        settings.githubRepoSlug = slug.trim()
        _uiState.update { it.copy(githubRepoSlug = slug.trim(), statusToast = "Repository saved.") }
    }

    private fun refreshRuntimeSize() {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = launcher.computeRuntimeSizeBytes()
            _uiState.update { it.copy(baseRuntimeSizeBytes = bytes) }
        }
    }

    private fun buildAgentEnv(): Map<String, String> {
        val env = mutableMapOf<String, String>()
        for (spec in AgentRegistry.all) {
            val key = spec.envKeyName ?: continue
            val value = settings.getApiKey(spec.id)
            if (value.isNotBlank()) env[key] = value
        }
        return env
    }

    override fun onCleared() {
        authPtySession?.close()
        terminalPtySession?.close()
        bridge.shutdown()
        super.onCleared()
    }
}
