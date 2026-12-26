package com.codegram.android

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.PowerManager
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
import com.codegram.android.data.BackupManager
import com.codegram.android.data.ChatAttachment
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.Conversation
import com.codegram.android.data.ConversationFilter
import com.codegram.android.data.EffortLevel
import com.codegram.android.data.InstalledAgent
import com.codegram.android.data.ModelOption
import com.codegram.android.data.SetupProgress
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import com.codegram.android.data.TerminalTabState
import com.codegram.android.pty.DirectPtySession
import com.codegram.android.pty.ForegroundRuntimeService
import com.codegram.android.pty.PtyEvent
import com.codegram.android.runtime.RepairReport
import com.codegram.android.ui.components.AsyncButtonState
import com.codegram.android.ui.components.BackgroundBannerState
import com.codegram.android.ui.components.VerifyButtonStateMachine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class MainUiState(
    val isBootstrapping: Boolean = true,
    val needsSetupRecovery: Boolean = false,
    val currentScreen: AppScreen = AppScreen.ONBOARDING_WELCOME,
    val isDarkTheme: Boolean = true,
    val keepScreenAwake: Boolean = false,
    val terminalFontSizeSp: Float = 13f,
    val isIgnoringBatteryOpt: Boolean = false,
    val hasCrashLog: Boolean = false,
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
    val attachments: List<ChatAttachment> = emptyList(),
    val isGenerating: Boolean = false,
    val pendingApproval: ApprovalRequest? = null,
    val authStatusMessage: String? = null,
    val authInProgress: Boolean = false,
    val oauthLaunching: Boolean = false,
    val verifyButtonState: AsyncButtonState = AsyncButtonState.IDLE,
    val verifyError: String? = null,
    val authShakeTrigger: Int = 0,
    val showBannerReadyFlash: Boolean = false,
    val bannerExpanded: Boolean = false,
    val oauthUrlDetected: String? = null,
    val terminalTabs: List<TerminalTabState> = emptyList(),
    val activeTerminalTabId: String? = null,
    val repairReport: RepairReport? = null,
    val isRepairRunning: Boolean = false,
    val statusToast: String? = null,
    val githubRepoSlug: String = "",
    val workspaceFolders: List<String> = listOf("/root/workspace"),
    val showFolderPicker: Boolean = false,
    val previewFilePath: String? = null,
    val previewFileContent: String? = null,
    val actionMenuMessage: ChatMessage? = null,
    val prefillPrompt: String? = null,
    val conversationFilter: ConversationFilter = ConversationFilter.ALL,
    val actionMenuConversation: Conversation? = null,
    val draftText: String = "",
    val profileDisplayName: String? = null,
    val selectedModelId: String = "default",
    val selectedEffort: EffortLevel = EffortLevel.HIGH,
    val availableModels: List<ModelOption> = listOf(
        ModelOption("default", "CLI Default", "Uses the installed agent's configured default model")
    ),
    val isRefreshingModels: Boolean = false,
    val workspaceFiles: List<String> = emptyList(),
    val isListeningVoice: Boolean = false
)

class CodeGramViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CodeGramApp

    private val db get() = app.database
    private val settings get() = app.settings
    private val launcher get() = app.prootLauncher

    private var authPtySession: DirectPtySession? = null
    private val verifyMachine = VerifyButtonStateMachine()

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    init {
        runSafeStartup()
        observeAppState()
    }

    private fun observeAppState() {
        viewModelScope.launch {
            app.baseSetupProgress.collect { progress ->
                val justCompleted = progress.completed && !_uiState.value.baseRuntimeReady
                _uiState.update { state ->
                    val advance = progress.completed && state.currentScreen == AppScreen.ONBOARDING_BASE_SETUP
                    state.copy(
                        setupProgress = progress,
                        needsSetupRecovery = if (progress.completed) false else state.needsSetupRecovery,
                        baseRuntimeReady = if (progress.completed) true else state.baseRuntimeReady,
                        baseRuntimeSizeBytes = if (progress.diskSizeBytes > 0L) progress.diskSizeBytes else state.baseRuntimeSizeBytes,
                        showBannerReadyFlash = if (justCompleted) true else state.showBannerReadyFlash,
                        currentScreen = if (advance) AppScreen.ONBOARDING_AGENT_PICKER else state.currentScreen
                    )
                }
                if (justCompleted) {
                    viewModelScope.launch {
                        delay(2_600L)
                        _uiState.update { it.copy(showBannerReadyFlash = false) }
                    }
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
        viewModelScope.launch {
            app.activeConversationId.collect { convId ->
                val convs = withContext(Dispatchers.IO) {
                    runCatching { db.listConversations(_uiState.value.searchQuery) }.getOrDefault(_uiState.value.conversations)
                }
                _uiState.update { it.copy(activeConversationId = convId, conversations = convs) }
            }
        }
        viewModelScope.launch {
            app.activeMessages.collect { msgs ->
                _uiState.update { it.copy(messages = msgs) }
            }
        }
        viewModelScope.launch {
            app.isGenerating.collect { gen ->
                _uiState.update { it.copy(isGenerating = gen) }
            }
        }
        viewModelScope.launch {
            app.pendingApproval.collect { req ->
                _uiState.update { it.copy(pendingApproval = req) }
            }
        }
        viewModelScope.launch {
            app.runtimeToast.collect { msg ->
                if (!msg.isNullOrBlank()) {
                    _uiState.update { it.copy(statusToast = msg) }
                    app.clearRuntimeToast()
                }
            }
        }
        viewModelScope.launch {
            app.terminalTabs.collect { tabs ->
                _uiState.update { it.copy(terminalTabs = tabs) }
            }
        }
        viewModelScope.launch {
            app.activeTerminalTabId.collect { id ->
                _uiState.update { it.copy(activeTerminalTabId = id) }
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
                        val keepAwake = settings.keepScreenAwake
                        val fontSp = settings.terminalFontSizeSp
                        val onboardingDone = settings.onboardingComplete
                        val activeAgent = agents.firstOrNull { it.isActive }?.agentId ?: settings.activeAgentId
                        val policy = settings.approvalPolicy
                        val workspace = settings.activeWorkspacePath
                        val repoSlug = settings.githubRepoSlug
                        val profileName = settings.profileDisplayName.takeIf { it.isNotBlank() }
                        val effort = settings.selectedEffortLevel
                        val selectedModel = settings.getSelectedModelId(activeAgent)
                        val cachedModels = buildModelOptions(settings.getCachedModels(activeAgent))
                        val newChatDraft = settings.getDraft("new")
                        val batteryIgnored = checkBatteryOptIgnored()
                        val hasCrash = app.readLastCrashLog() != null

                        val baseReady = markedReady && !interrupted
                        val hasInstalled = agents.isNotEmpty()
                        // Direct launch into clean New Chat once onboarding/runtime is ready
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
                            keepScreenAwake = keepAwake,
                            terminalFontSizeSp = fontSp,
                            isIgnoringBatteryOpt = batteryIgnored,
                            hasCrashLog = hasCrash,
                            baseRuntimeReady = baseReady,
                            baseRuntimeSizeBytes = 0L,
                            setupProgress = app.baseSetupProgress.value,
                            isBaseSetupRunning = runningNow,
                            installedAgents = agents,
                            activeAgentId = activeAgent,
                            agentInstalls = app.agentInstalls.value,
                            approvalPolicy = policy,
                            draftText = newChatDraft,
                            profileDisplayName = profileName,
                            selectedModelId = selectedModel,
                            selectedEffort = effort,
                            availableModels = cachedModels,
                            approvalRules = rules,
                            workspacePath = workspace,
                            conversations = convs,
                            activeConversationId = app.activeConversationId.value,
                            messages = app.activeMessages.value,
                            isGenerating = app.isGenerating.value,
                            pendingApproval = app.pendingApproval.value,
                            terminalTabs = app.terminalTabs.value,
                            activeTerminalTabId = app.activeTerminalTabId.value,
                            githubRepoSlug = repoSlug
                        )
                    }.getOrNull()
                }
            }

            if (loaded != null) {
                _uiState.value = loaded
            } else {
                _uiState.value = MainUiState(
                    isBootstrapping = false,
                    needsSetupRecovery = true,
                    currentScreen = AppScreen.ONBOARDING_BASE_SETUP
                )
            }
            app.ensureAgentBridgeObserver()
        }
    }

    private fun checkBatteryOptIgnored(): Boolean {
        return runCatching {
            val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(app.packageName)
        }.getOrDefault(false)
    }

    fun refreshBatteryOptAndCrashState() {
        _uiState.update {
            it.copy(
                isIgnoringBatteryOpt = checkBatteryOptIgnored(),
                hasCrashLog = app.readLastCrashLog() != null
            )
        }
    }

    fun getLastCrashLog(): String? = app.readLastCrashLog()

    // --- Navigation & Preferences ---

    fun navigateTo(screen: AppScreen) {
        _uiState.update { it.copy(currentScreen = screen, statusToast = null) }
        if (screen == AppScreen.TERMINAL) {
            app.ensureTerminalTabExists()
        }
        if (screen == AppScreen.SETTINGS || screen == AppScreen.AGENTS_MANAGER) {
            refreshRuntimeSize()
            refreshBatteryOptAndCrashState()
        }
    }

    fun toggleTheme(isDark: Boolean) {
        settings.isDarkTheme = isDark
        _uiState.update { it.copy(isDarkTheme = isDark) }
    }

    fun toggleKeepScreenAwake(enabled: Boolean) {
        settings.keepScreenAwake = enabled
        _uiState.update { it.copy(keepScreenAwake = enabled) }
    }

    fun updateTerminalFontSize(sizeSp: Float) {
        val clamped = sizeSp.coerceIn(10f, 22f)
        settings.terminalFontSizeSp = clamped
        _uiState.update { it.copy(terminalFontSizeSp = clamped) }
    }

    fun showToast(message: String) {
        _uiState.update { it.copy(statusToast = message) }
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

    /**
     * In-app background download flow: NEVER minimizes the app.
     * Keeps ForegroundRuntimeService running silently and jumps immediately to Main Chat.
     */
    fun backgroundDownloadToChat() {
        app.backgroundDownloadExplicitlyRequested = true
        ForegroundRuntimeService.start(app, acquireWakeLock = true)
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.MAIN_CHAT,
                bannerExpanded = false,
                statusToast = "Downloading in background — check notification bar"
            )
        }
    }

    fun toggleBannerExpanded() {
        _uiState.update { it.copy(bannerExpanded = !it.bannerExpanded) }
    }

    fun clearVerifyError() {
        if (verifyMachine.state == AsyncButtonState.ERROR) {
            verifyMachine.resetToIdle()
            _uiState.update {
                it.copy(verifyButtonState = verifyMachine.state, verifyError = null)
            }
        }
    }

    fun currentBannerState(): BackgroundBannerState {
        val s = _uiState.value
        return BackgroundBannerState.compute(
            isBaseSetupRunning = s.isBaseSetupRunning,
            setupProgress = s.setupProgress,
            agentInstalls = s.agentInstalls,
            showReadyFlash = s.showBannerReadyFlash
        )
    }

    // --- Onboarding Step 3 / Agents Manager ---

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
        viewModelScope.launch(Dispatchers.IO) {
            val installed = db.listInstalledAgents().any { it.agentId == agentId }
            if (installed) db.setActiveAgent(agentId)
            settings.activeAgentId = agentId
            val modelId = settings.getSelectedModelId(agentId)
            val models = buildModelOptions(settings.getCachedModels(agentId))
            _uiState.update {
                it.copy(
                    activeAgentId = agentId,
                    installedAgents = db.listInstalledAgents(),
                    selectedModelId = modelId,
                    availableModels = models
                )
            }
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
        ForegroundRuntimeService.start(app, acquireWakeLock = true)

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
                oauthLaunching = true,
                authStatusMessage = "Opening browser for ${agentId.displayName}...",
                verifyError = null,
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
                                    oauthLaunching = false,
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
                        _uiState.update { it.copy(authInProgress = false, oauthLaunching = false) }
                        if (ev.code == 0 || launcher.authVault.hasExistingCredentials(agentId)) {
                            completeAgentSignIn(AuthStatus.SIGNED_IN)
                        }
                    }
                    is PtyEvent.Error -> {
                        _uiState.update {
                            it.copy(
                                authInProgress = false,
                                oauthLaunching = false,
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
        if (!verifyMachine.startVerify(rawInput)) {
            if (verifyMachine.state == AsyncButtonState.ERROR) {
                _uiState.update {
                    it.copy(
                        verifyButtonState = verifyMachine.state,
                        verifyError = verifyMachine.errorMessage,
                        authShakeTrigger = it.authShakeTrigger + 1
                    )
                }
            }
            return
        }

        _uiState.update {
            it.copy(
                verifyButtonState = AsyncButtonState.LOADING,
                verifyError = null,
                authStatusMessage = null
            )
        }

        val trimmed = rawInput.trim()
        val agentId = _uiState.value.activeAgentId
        val spec = AgentRegistry.specFor(agentId)

        val looksLikeApiKey = spec.envKeyName != null &&
            (trimmed.startsWith("sk-") || trimmed.startsWith("AIza") || trimmed.startsWith("gsk_") || (trimmed.length >= 28 && !trimmed.contains("http")))

        if (looksLikeApiKey && spec.envKeyName != null) {
            settings.setApiKey(agentId, trimmed)
            viewModelScope.launch {
                verifyMachine.markSuccess()
                _uiState.update { it.copy(verifyButtonState = AsyncButtonState.SUCCESS) }
                delay(360L)
                completeAgentSignIn(AuthStatus.API_KEY)
            }
            return
        }

        val code = SecretMasker.extractOAuthCode(trimmed)
        val liveSession = authPtySession
        if (liveSession != null && liveSession.isRunning) {
            liveSession.sendInput(code + "\r")
            viewModelScope.launch(Dispatchers.IO) {
                delay(1_800L)
                if (launcher.authVault.hasExistingCredentials(agentId) || !liveSession.isRunning) {
                    verifyMachine.markSuccess()
                    _uiState.update { it.copy(verifyButtonState = AsyncButtonState.SUCCESS) }
                    delay(360L)
                    completeAgentSignIn(AuthStatus.SIGNED_IN)
                } else {
                    val err = "Invalid or expired code. Double-check the authorization code and try again."
                    verifyMachine.markError(err)
                    _uiState.update {
                        it.copy(
                            verifyButtonState = AsyncButtonState.ERROR,
                            verifyError = err,
                            authShakeTrigger = it.authShakeTrigger + 1
                        )
                    }
                }
            }
        } else {
            val err = "Tap '${spec.primaryActionLabel}' first to start the live PTY sign-in session."
            verifyMachine.markError(err)
            _uiState.update {
                it.copy(
                    verifyButtonState = AsyncButtonState.ERROR,
                    verifyError = err,
                    authShakeTrigger = it.authShakeTrigger + 1
                )
            }
        }
    }

    private fun completeAgentSignIn(status: AuthStatus) {
        val agentId = _uiState.value.activeAgentId
        viewModelScope.launch(Dispatchers.IO) {
            db.updateAgentAuthStatus(agentId, status)
            settings.onboardingComplete = true
            authPtySession?.close()
            authPtySession = null
            verifyMachine.resetToIdle()
            _uiState.update {
                it.copy(
                    authInProgress = false,
                    oauthLaunching = false,
                    verifyButtonState = AsyncButtonState.IDLE,
                    verifyError = null,
                    authStatusMessage = null,
                    installedAgents = db.listInstalledAgents(),
                    currentScreen = AppScreen.MAIN_CHAT
                )
            }
        }
    }

    fun signOutActiveAgent() {
        val agentId = _uiState.value.activeAgentId
        viewModelScope.launch(Dispatchers.IO) {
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
    }

    // --- Chat & Attachments ---

    fun updateSearchQuery(query: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val list = db.listConversations(query)
            _uiState.update { it.copy(searchQuery = query, conversations = list) }
        }
    }

    fun startNewChat() {
        app.startNewChat()
        val draft = settings.getDraft("new")
        _uiState.update {
            it.copy(
                activeConversationId = null,
                messages = emptyList(),
                attachments = emptyList(),
                draftText = draft,
                currentScreen = AppScreen.MAIN_CHAT
            )
        }
    }

    fun openConversation(conv: Conversation) {
        app.openConversation(conv)
        val draft = settings.getDraft(conv.id)
        val modelId = settings.getSelectedModelId(conv.agentId)
        val models = buildModelOptions(settings.getCachedModels(conv.agentId))
        _uiState.update {
            it.copy(
                activeAgentId = conv.agentId,
                draftText = draft,
                selectedModelId = modelId,
                availableModels = models,
                currentScreen = AppScreen.MAIN_CHAT
            )
        }
    }

    fun attachUri(uri: Uri, displayName: String, isImage: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val saved = app.copyAttachmentToWorkspace(uri, displayName, isImage)
            if (saved != null) {
                _uiState.update { it.copy(attachments = it.attachments + saved) }
            } else {
                _uiState.update { it.copy(statusToast = "Could not attach file.") }
            }
        }
    }

    fun removeAttachment(id: String) {
        _uiState.update { it.copy(attachments = it.attachments.filterNot { a -> a.id == id }) }
    }

    fun sendPrompt(rawPrompt: String) {
        if (!_uiState.value.baseRuntimeReady && _uiState.value.isBaseSetupRunning) {
            val pct = _uiState.value.setupProgress.percent
            _uiState.update {
                it.copy(statusToast = "Linux runtime is still installing ($pct%). Try again once ready.")
            }
            return
        }
        val key = _uiState.value.activeConversationId ?: "new"
        settings.saveDraft(key, "")
        val attached = _uiState.value.attachments
        _uiState.update { it.copy(attachments = emptyList(), draftText = "", currentScreen = AppScreen.MAIN_CHAT) }
        app.sendCodingPrompt(rawPrompt, attached, _uiState.value.activeAgentId)
    }

    fun stopActiveTurn() = app.stopActiveTurn()
    fun respondToApproval(decision: String) = app.respondToApproval(decision)
    fun undoMessageChanges(message: ChatMessage) = app.undoMessageChanges(message)

    // --- Multi-Tab PTY Terminal ---

    fun openNewTerminalTab() = app.openNewTerminalTab()
    fun selectTerminalTab(tabId: String) = app.selectTerminalTab(tabId)
    fun closeTerminalTab(tabId: String) = app.closeTerminalTab(tabId)
    fun reconnectTerminal() = app.reconnectActiveTerminal()
    fun clearTerminal() = app.clearActiveTerminal()
    fun sendTerminalInput(text: String) = app.sendTerminalInput(text)
    fun sendTerminalExtraKey(key: String) = app.sendTerminalExtraKey(key)

    // --- Settings, Soft-Repair, Backup & Restore ---

    fun setApprovalPolicy(policy: ApprovalPolicy) {
        settings.approvalPolicy = policy
        _uiState.update { it.copy(approvalPolicy = policy) }
    }

    fun deleteApprovalRule(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            db.deleteApprovalRule(id)
            _uiState.update { it.copy(approvalRules = db.listApprovalRules()) }
        }
    }

    fun runSoftRepair() {
        if (_uiState.value.isRepairRunning) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRepairRunning = true, repairReport = null) }
            val report = app.softRepairManager.repair()
            val size = withContext(Dispatchers.IO) { launcher.computeRuntimeSizeBytes() }
            _uiState.update {
                it.copy(
                    isRepairRunning = false,
                    repairReport = report,
                    baseRuntimeSizeBytes = size,
                    statusToast = report.summary
                )
            }
        }
    }

    fun exportBackupToUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val json = BackupManager.exportJson(db, settings)
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                } ?: error("Cannot open output stream")
            }
            _uiState.update {
                it.copy(
                    statusToast = if (result.isSuccess) "Backup exported (secrets excluded)" else "Export failed"
                )
            }
        }
    }

    fun importBackupFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val text = app.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: error("Cannot read backup file")
                BackupManager.importJson(text, db, settings)
            }
            val summary = result.getOrNull()
            if (summary != null) {
                _uiState.update {
                    it.copy(
                        isDarkTheme = settings.isDarkTheme,
                        keepScreenAwake = settings.keepScreenAwake,
                        terminalFontSizeSp = settings.terminalFontSizeSp,
                        approvalPolicy = settings.approvalPolicy,
                        conversations = db.listConversations(it.searchQuery),
                        approvalRules = db.listApprovalRules(),
                        statusToast = "Restored ${summary.conversations} chats, ${summary.rules} rules"
                    )
                }
            } else {
                _uiState.update { it.copy(statusToast = "Import failed: invalid backup JSON") }
            }
        }
    }

    fun saveGithubRepoSlug(slug: String) {
        settings.githubRepoSlug = slug.trim()
        _uiState.update { it.copy(githubRepoSlug = slug.trim(), statusToast = "Repository saved.") }
    }

    // --- Phase 2: Project Folder Switcher, File Preview & Long-Press Menu ---

    fun openFolderPicker() {
        viewModelScope.launch(Dispatchers.IO) {
            val baseDir = launcher.workspaceDir
            val discovered = mutableListOf("/root/workspace")
            baseDir.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.sortedBy { it.name.lowercase() }
                ?.forEach { discovered += "/root/workspace/${it.name}" }
            _uiState.update { it.copy(workspaceFolders = discovered, showFolderPicker = true) }
        }
    }

    fun closeFolderPicker() {
        _uiState.update { it.copy(showFolderPicker = false) }
    }

    fun selectWorkspaceFolder(guestPath: String) {
        settings.activeWorkspacePath = guestPath
        _uiState.update {
            it.copy(
                workspacePath = guestPath,
                showFolderPicker = false,
                statusToast = "Workspace: $guestPath"
            )
        }
    }

    fun createWorkspaceFolder(rawName: String) {
        val safe = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_')
        if (safe.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val hostDir = java.io.File(launcher.workspaceDir, safe)
            hostDir.mkdirs()
            val guestPath = "/root/workspace/$safe"
            settings.activeWorkspacePath = guestPath
            _uiState.update {
                it.copy(
                    workspacePath = guestPath,
                    showFolderPicker = false,
                    statusToast = "Created $guestPath"
                )
            }
        }
    }

    fun openFilePreview(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val rel = path.removePrefix("/root/workspace/").removePrefix("./").removePrefix("/")
            if (rel.contains("..")) return@launch
            val candidate = java.io.File(launcher.workspaceDir, rel)
            val rootCanonical = runCatching { launcher.workspaceDir.canonicalPath }.getOrNull() ?: return@launch
            val fileCanonical = runCatching { candidate.canonicalPath }.getOrNull() ?: return@launch
            if (!fileCanonical.startsWith(rootCanonical)) return@launch
            val content = if (candidate.isFile && candidate.canRead()) {
                runCatching { candidate.readText().take(32_000) }.getOrDefault("Unable to read file.")
            } else {
                "File not found in active workspace:\n$rel"
            }
            _uiState.update { it.copy(previewFilePath = path, previewFileContent = content) }
        }
    }

    fun closeFilePreview() {
        _uiState.update { it.copy(previewFilePath = null, previewFileContent = null) }
    }

    fun openMessageMenu(message: ChatMessage) {
        _uiState.update { it.copy(actionMenuMessage = message) }
    }

    fun closeMessageMenu() {
        _uiState.update { it.copy(actionMenuMessage = null) }
    }

    fun prefillComposer(text: String) {
        updateDraft(text)
        _uiState.update { it.copy(prefillPrompt = text) }
    }

    fun clearPrefillPrompt() {
        _uiState.update { it.copy(prefillPrompt = null) }
    }

    // --- Phase 1 Flagship Shell: Drafts, Filter, Conversation Actions, Models, Browser, Mentions, Voice ---

    fun updateDraft(text: String) {
        val key = _uiState.value.activeConversationId ?: "new"
        settings.saveDraft(key, text)
        _uiState.update { it.copy(draftText = text) }
    }

    fun setConversationFilter(filter: ConversationFilter) {
        _uiState.update { it.copy(conversationFilter = filter) }
    }

    fun openConversationActions(conv: Conversation) {
        _uiState.update { it.copy(actionMenuConversation = conv) }
    }

    fun closeConversationActions() {
        _uiState.update { it.copy(actionMenuConversation = null) }
    }

    fun renameConversation(id: String, newTitle: String) {
        viewModelScope.launch(Dispatchers.IO) {
            db.renameConversation(id, newTitle)
            _uiState.update {
                it.copy(
                    conversations = db.listConversations(it.searchQuery),
                    statusToast = "Conversation renamed"
                )
            }
        }
    }

    fun togglePinConversation(conv: Conversation) {
        viewModelScope.launch(Dispatchers.IO) {
            db.setConversationPinned(conv.id, !conv.pinned)
            _uiState.update {
                it.copy(
                    conversations = db.listConversations(it.searchQuery),
                    statusToast = if (!conv.pinned) "Pinned" else "Unpinned"
                )
            }
        }
    }

    fun toggleArchiveConversation(conv: Conversation) {
        viewModelScope.launch(Dispatchers.IO) {
            db.setConversationArchived(conv.id, !conv.archived)
            _uiState.update {
                it.copy(
                    conversations = db.listConversations(it.searchQuery),
                    statusToast = if (!conv.archived) "Archived" else "Unarchived"
                )
            }
        }
    }

    fun deleteConversation(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            db.deleteConversation(id)
            settings.saveDraft(id, "")
            if (_uiState.value.activeConversationId == id) {
                app.startNewChat()
            }
            _uiState.update {
                it.copy(
                    conversations = db.listConversations(it.searchQuery),
                    activeConversationId = if (it.activeConversationId == id) null else it.activeConversationId,
                    messages = if (it.activeConversationId == id) emptyList() else it.messages,
                    draftText = if (it.activeConversationId == id) settings.getDraft("new") else it.draftText,
                    statusToast = "Conversation deleted"
                )
            }
        }
    }

    fun setVoiceListening(listening: Boolean) {
        _uiState.update { it.copy(isListeningVoice = listening) }
    }

    fun selectModel(modelId: String) {
        val agentId = _uiState.value.activeAgentId
        settings.setSelectedModelId(agentId, modelId)
        _uiState.update { it.copy(selectedModelId = modelId, statusToast = "Model updated") }
    }

    fun selectEffort(level: EffortLevel) {
        settings.selectedEffortLevel = level
        _uiState.update { it.copy(selectedEffort = level) }
    }

    /** Queries real models dynamically from the active installed CLI inside PRoot. */
    fun refreshModelsFromCli() {
        val agentId = _uiState.value.activeAgentId
        if (_uiState.value.isRefreshingModels) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isRefreshingModels = true) }
            val cmd = when (agentId) {
                AgentId.AGY -> "export PATH=\"/root/.local/bin:/usr/local/bin:\$PATH\" && agy models 2>/dev/null || agy --help 2>/dev/null | grep -i 'model' || true"
                AgentId.CLAUDE -> "export PATH=\"/usr/local/bin:/root/.local/bin:\$PATH\" && claude --help 2>/dev/null | grep -i 'model' || true"
                AgentId.OPENCODE -> "export PATH=\"/root/.opencode/bin:/root/.local/bin:/usr/local/bin:\$PATH\" && opencode models 2>/dev/null || true"
            }
            val (_, out) = runCatching { launcher.runGuestCommand(cmd, inactivityTimeoutMs = 15_000L) }
                .getOrDefault(-1 to "")
            val parsed = out.lines()
                .map { it.trim().removePrefix("- ").removePrefix("* ").trim() }
                .filter { it.matches(Regex("^[a-z0-9][a-z0-9._:/-]{2,48}$")) }
                .distinct()
                .take(20)
            if (parsed.isNotEmpty()) {
                settings.setCachedModels(agentId, parsed)
                _uiState.update {
                    it.copy(
                        isRefreshingModels = false,
                        availableModels = buildModelOptions(parsed),
                        statusToast = "Loaded ${parsed.size} CLI models"
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isRefreshingModels = false,
                        availableModels = buildModelOptions(emptyList()),
                        statusToast = "Using CLI default model"
                    )
                }
            }
        }
    }

    private fun buildModelOptions(cliModels: List<String>): List<ModelOption> {
        val list = mutableListOf(
            ModelOption("default", "CLI Default", "Uses the installed agent's configured default model")
        )
        cliModels.forEach { m ->
            if (!m.equals("default", ignoreCase = true)) {
                list += ModelOption(m, m, "Reported by installed CLI")
            }
        }
        return list
    }

    fun loadWorkspaceFilesForMentions() {
        viewModelScope.launch(Dispatchers.IO) {
            val root = launcher.workspaceDir
            val results = mutableListOf<String>()
            runCatching {
                root.walkTopDown()
                    .onEnter { dir -> dir.name !in setOf(".git", ".codegram_shadow", "node_modules", "build", ".gradle", ".codegram_attachments") }
                    .filter { it.isFile }
                    .take(150)
                    .forEach { file ->
                        val rel = file.relativeTo(root).path.replace('\\', '/')
                        results += rel
                    }
            }
            _uiState.update { it.copy(workspaceFiles = results.sorted()) }
        }
    }

    fun attachBrowserUrl(url: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val client = OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
            val saved = runCatching {
                val req = Request.Builder().url(url).build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val raw = resp.body?.string().orEmpty()
                    val textOnly = raw
                        .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
                        .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                        .replace(Regex("<[^>]+>"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                        .take(12_000)
                    val attachDir = File(launcher.workspaceDir, ".codegram_attachments").apply { mkdirs() }
                    val name = "web_${System.currentTimeMillis()}.txt"
                    File(attachDir, name).writeText("URL: $url\n\n$textOnly")
                    ChatAttachment(
                        id = UUID.randomUUID().toString(),
                        displayName = url.removePrefix("https://").removePrefix("http://").take(24),
                        guestPath = "/root/workspace/.codegram_attachments/$name",
                        isImage = false
                    )
                }
            }.getOrNull()

            if (saved != null) {
                _uiState.update { it.copy(attachments = it.attachments + saved, statusToast = "Web page attached") }
            } else {
                _uiState.update { it.copy(statusToast = "Could not fetch URL") }
            }
        }
    }

    fun runGitStatusInChat() {
        sendPrompt("Run git status in the active workspace and summarize the repository state.")
    }

    fun createCameraOutputUri(): Uri? {
        return runCatching {
            val dir = File(launcher.workspaceDir, ".codegram_attachments").apply { mkdirs() }
            val photoFile = File(dir, "camera_${System.currentTimeMillis()}.jpg")
            androidx.core.content.FileProvider.getUriForFile(
                app,
                "${app.packageName}.fileprovider",
                photoFile
            )
        }.getOrNull()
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
        super.onCleared()
    }
}
