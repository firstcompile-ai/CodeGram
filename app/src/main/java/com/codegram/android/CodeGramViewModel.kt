package com.codegram.android

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.PowerManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.codegram.android.agents.AgentRegistry
import com.codegram.android.agents.SecretMasker
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgentInstallProgress
import com.codegram.android.data.AgentModelDiscoveryParser
import com.codegram.android.data.AgentUsageRollup
import com.codegram.android.data.AgyAccountInfo
import com.codegram.android.data.AgyQuotaParser
import com.codegram.android.data.AgyQuotaSnapshot
import com.codegram.android.data.AgyQuotaSource
import com.codegram.android.data.AppScreen
import com.codegram.android.data.ApprovalPolicy
import com.codegram.android.data.ApprovalRequest
import com.codegram.android.data.ApprovalRule
import com.codegram.android.data.AuthStatus
import com.codegram.android.data.BackupManager
import com.codegram.android.data.BootstrapReadiness
import com.codegram.android.data.ChatAttachment
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.Conversation
import com.codegram.android.data.ConversationFilter
import com.codegram.android.data.DeviceAuthChallenge
import com.codegram.android.data.EffortLevel
import com.codegram.android.data.GitBranchInfo
import com.codegram.android.data.GitHubAuthPhase
import com.codegram.android.data.GitHubAuthUiState
import com.codegram.android.data.GitHubDeviceAuthManager
import com.codegram.android.data.GitHubPollResult
import com.codegram.android.data.GitHubProfile
import com.codegram.android.data.GitHubRepo
import com.codegram.android.data.GitHubRestClient
import com.codegram.android.data.GitStatusEntry
import com.codegram.android.data.InstalledAgent
import com.codegram.android.data.LocalProjectInfo
import com.codegram.android.data.LogoStyle
import com.codegram.android.data.McpServerEntry
import com.codegram.android.data.ModelOption
import com.codegram.android.data.PluginToolItem
import com.codegram.android.data.RealPluginsCatalog
import com.codegram.android.data.RealUsageMetrics
import com.codegram.android.data.SetupProgress
import com.codegram.android.data.StartupBootstrapResolver
import com.codegram.android.data.SubagentTaskInfo
import com.codegram.android.data.ThemeMode
import com.codegram.android.data.ToolStep
import com.codegram.android.data.UnifiedDiffParser
import com.codegram.android.data.UnifiedDiffSummary
import com.codegram.android.data.UsageCalculator
import com.codegram.android.data.WorkflowRun
import com.codegram.android.runtime.StoragePermissionHelper
import kotlinx.coroutines.Job
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import com.codegram.android.data.TerminalTabState
import com.codegram.android.pty.ForegroundRuntimeService
import com.codegram.android.runtime.AuthVerifyOutcome
import com.codegram.android.runtime.PtyAuthManager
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

data class AgyRuntimeCheckItem(
    val label: String,
    val passed: Boolean,
    val detail: String
)

data class AgyRuntimeCheckState(
    val isRunning: Boolean = false,
    val checkedAtMs: Long = 0L,
    val items: List<AgyRuntimeCheckItem> = emptyList(),
    val errorMessage: String? = null
) {
    val hasResult: Boolean get() = items.isNotEmpty() || !errorMessage.isNullOrBlank()
    val allPassed: Boolean get() = items.isNotEmpty() && items.all { it.passed }
}

data class MainUiState(
    val isBootstrapping: Boolean = true,
    val bootstrapState: BootstrapReadiness = BootstrapReadiness.CHECKING,
    val needsSetupRecovery: Boolean = false,
    val currentScreen: AppScreen = AppScreen.MAIN_CHAT,
    val signInReturnScreen: AppScreen = AppScreen.MAIN_CHAT,
    val isDarkTheme: Boolean = true,
    val keepScreenAwake: Boolean = false,
    val terminalFontSizeSp: Float = 13f,
    val isIgnoringBatteryOpt: Boolean = false,
    val cpuWakeLockEnabled: Boolean = true,
    val notificationsGranted: Boolean = true,
    val showFirstOpenSetupPopup: Boolean = false,
    val hasCrashLog: Boolean = false,
    val baseRuntimeReady: Boolean = false,
    val baseRuntimeSizeBytes: Long = 0L,
    val setupProgress: SetupProgress = SetupProgress(),
    val isBaseSetupRunning: Boolean = false,
    val installedAgents: List<InstalledAgent> = emptyList(),
    val activeAgentId: AgentId = AgentId.AGY,
    val agentInstalls: Map<AgentId, AgentInstallProgress> = emptyMap(),
    val approvalPolicy: ApprovalPolicy = ApprovalPolicy.AUTO_EDIT,
    val showFullAccessWarning: Boolean = false,
    val approvalRules: List<ApprovalRule> = emptyList(),
    val workspacePath: String = "/root/workspace",
    val conversations: List<Conversation> = emptyList(),
    val searchQuery: String = "",
    val browserEnabled: Boolean = false,
    val activeConversationId: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    val isLoadingMessages: Boolean = false,
    val attachments: List<ChatAttachment> = emptyList(),
    val isGenerating: Boolean = false,
    val runningConversationIds: Set<String> = emptySet(),
    val activeCiStatus: String = "",
    val pendingApproval: ApprovalRequest? = null,
    val activeCliAuth: com.codegram.android.data.CliAuthSessionState? = null,
    val authStatusMessage: String? = null,
    val authInProgress: Boolean = false,
    val oauthLaunching: Boolean = false,
    val verifyButtonState: AsyncButtonState = AsyncButtonState.IDLE,
    val verifyError: String? = null,
    val authShakeTrigger: Int = 0,
    val authLog: String = "",
    val showBannerReadyFlash: Boolean = false,
    val bannerExpanded: Boolean = false,
    val oauthUrlDetected: String? = null,
    val terminalTabs: List<TerminalTabState> = emptyList(),
    val activeTerminalTabId: String? = null,
    val terminalBadgeToast: com.codegram.android.pty.TerminalBadgeToastEvent? = null,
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
    val sessionMode: com.codegram.android.data.SessionMode = com.codegram.android.data.SessionMode.CHAT,
    val actionMenuConversation: Conversation? = null,
    val draftText: String = "",
    val pastedBlocks: List<com.codegram.android.data.PastedPromptBlock> = emptyList(),
    val activeDraftKey: String = com.codegram.android.data.ComposerDraftKeys.HOME_CHAT,
    val draftChatIds: Set<String> = emptySet(),
    val draftHydrationVersion: Int = 0,
    val profileDisplayName: String? = null,
    val selectedModelId: String = "",
    val selectedEffort: EffortLevel = EffortLevel.HIGH,
    val availableModels: List<ModelOption> = emptyList(),
    val rawModels: List<ModelOption> = emptyList(),
    val isRefreshingModels: Boolean = false,
    val modelDiscoveryError: String? = null,
    val workspaceFiles: List<String> = emptyList(),
    val isListeningVoice: Boolean = false,
    // Phase 2: Project/Branch Sheets, MANAGE_EXTERNAL_STORAGE, Git & CI, MCP & AGENTS.md
    val activeBranch: String = "Default",
    val repoLocked: Boolean = false,
    val pendingDeleteRepoSlug: String? = null,
    val isDeletingRepo: Boolean = false,
    val deleteRepoNeedsScopeUpgrade: Boolean = false,
    val deleteRepoError: String = "",
    val hasAllFilesAccess: Boolean = false,
    val showProjectSheet: Boolean = false,
    val showBranchSheet: Boolean = false,
    val showGitCiSheet: Boolean = false,
    val showMcpAgentsSheet: Boolean = false,
    val localProjects: List<LocalProjectInfo> = emptyList(),
    val gitBranches: List<GitBranchInfo> = emptyList(),
    val isLoadingBranches: Boolean = false,
    val checkingOutBranch: String? = null,
    val isGitHubAuthorized: Boolean = false,
    val githubOAuthClientId: String = "",
    val githubAuthState: GitHubAuthUiState = GitHubAuthUiState(),
    val githubRepos: List<GitHubRepo> = emptyList(),
    val isLoadingRepos: Boolean = false,
    val cloningRepoFullName: String? = null,
    val deviceAuthChallenge: DeviceAuthChallenge? = null,
    val deviceAuthBusy: Boolean = false,
    val githubNeedsReconnect: Boolean = false,
    val createRepoStep: com.codegram.android.data.CreateRepoStep = com.codegram.android.data.CreateRepoStep.IDLE,
    val githubError: String? = null,
    val gitStatusEntries: List<GitStatusEntry> = emptyList(),
    val ciWorkflowRuns: List<WorkflowRun> = emptyList(),
    val isLoadingGitCi: Boolean = false,
    val gitCiError: String? = null,
    val agentsMdExists: Boolean = false,
    val agentsMdContent: String = "",
    val isSavingAgentsMd: Boolean = false,
    val agentsMdSavedFlash: Boolean = false,
    val liveContextPercent: Int = 0,
    val mcpProbeStatuses: Map<String, String> = emptyMap(),
    val mcpServers: List<McpServerEntry> = emptyList(),
    val mcpConfigPath: String = "",
    // Phase 3: Safe Stop, Turn Activity, Review Changes, Full File Viewer, Files, Subagents, Dialogs
    val isStopping: Boolean = false,
    val turnActivitySteps: List<ToolStep>? = null,
    val activeInterview: com.codegram.android.data.InterviewWizardState? = null,
    val pendingInterviewConfirmation: com.codegram.android.data.InterviewWizardState? = null,
    val activePlanItems: List<com.codegram.android.data.TaskChecklistItem> = emptyList(),
    val taskExecutionTrees: Map<String, com.codegram.android.data.TaskExecutionTreeState> = emptyMap(),
    val apkArtifacts: Map<String, com.codegram.android.data.ApkArtifactMeta> = emptyMap(),
    val apkDownloadProgress: Map<String, Int> = emptyMap(),
    val apkDownloadErrors: Map<String, String> = emptyMap(),
    val showBuildStatusSheet: Boolean = false,
    val liveBuildSnapshot: com.codegram.android.data.LiveBuildSnapshot = com.codegram.android.data.LiveBuildSnapshot(),
    val isPollingBuildStatus: Boolean = false,
    val isRerunningBuild: Boolean = false,
    val fullJobLogTitle: String = "",
    val fullJobLogText: String? = null,
    val isLoadingFullJobLog: Boolean = false,
    val fullJobLogError: String? = null,
    val showReviewChanges: Boolean = false,
    val reviewChangesSummary: UnifiedDiffSummary = UnifiedDiffSummary(emptyList(), 0, 0),
    val fullFileViewerPath: String? = null,
    val fullFileViewerContent: String? = null,
    val activeCanvasArtifact: com.codegram.android.data.CanvasArtifact? = null,
    val canvasSourceText: String = "",
    val canvasIsLoading: Boolean = false,
    val canvasAiEditPending: Boolean = false,
    val canvasReloadTick: Int = 0,
    val canvasCanUndo: Boolean = false,
    val canvasCanRedo: Boolean = false,
    val canvasExportBannerMessage: String? = null,
    val showConversationFilesSheet: Boolean = false,
    val showSubagentsSheet: Boolean = false,
    val subagents: List<SubagentTaskInfo> = emptyList(),
    val showRenameDialog: Boolean = false,
    val showDeleteDialog: Boolean = false,
    // Phase 4: Enterprise Settings Suite, Usage, Plugins, Appearance & Biometric Security
    val themeMode: ThemeMode = ThemeMode.DARK,
    val logoStyle: LogoStyle = LogoStyle.FULL_COLOR,
    val biometricLockEnabled: Boolean = false,
    val showSectionTabs: Boolean = false,
    val includePrereleaseUpdates: Boolean = false,
    val usageMetrics: RealUsageMetrics = RealUsageMetrics(),
    val agyQuota: AgyQuotaSnapshot? = null,
    val agyQuotaByAccount: Map<String, AgyQuotaSnapshot> = emptyMap(),
    val agyAccount: AgyAccountInfo = AgyAccountInfo(),
    val agyVaultHasCredentials: Boolean = false,
    val savedAuthAccounts: List<com.codegram.android.data.SavedAuthAccount> = emptyList(),
    val activeAuthAccountId: String? = null,
    val vaultStorageBytes: Long = 0L,
    val safeTempCacheBytes: Long = 0L,
    val agyRuntimeCheck: AgyRuntimeCheckState = AgyRuntimeCheckState(),
    val isLoadingUsage: Boolean = false,
    val customInstructionsEnabled: Boolean = false,
    val customInstructionsText: String = "",
    val customInstructionsSaveState: com.codegram.android.ui.settings.CustomInstructionsSaveState =
        com.codegram.android.ui.settings.CustomInstructionsSaveState.IDLE,
    val customInstructionsSaveError: String = "",
    val memoryBrainState: com.codegram.android.ui.settings.MemoryBrainUiState =
        com.codegram.android.ui.settings.MemoryBrainUiState(),
    val skills: List<com.codegram.android.data.SkillItem> = emptyList(),
    val isSkillsBusy: Boolean = false,
    val skillsProgressText: String = "",
    val skillsErrorMessage: String = "",
    val skillPreviewTitle: String = "",
    val skillPreviewContent: String = "",
    val selectedSkillDetail: com.codegram.android.data.SkillItem? = null,
    val selectedSkillMarkdown: String = "",
    val selectedSkillBundleFiles: List<com.codegram.android.data.SkillBundleFileEntry> = emptyList(),
    val selectedSkillBundleContent: Pair<String, String>? = null,
    val skillUpdateStatus: com.codegram.android.data.SkillUpdateStatus? = null,
    val skillUpdateMessage: String = "",
    val skillUpdateRemoteMarkdown: String? = null,
    val skillUpdateRemoteSha: String = "",
    val pendingRepoSkillPicker: Pair<String, List<com.codegram.android.data.DiscoveredSkillEntry>>? = null,
    val pendingSkillConflict: com.codegram.android.data.SkillConflictCandidate? = null,
    val installedPlugins: List<com.codegram.android.data.InstalledPlugin> = emptyList(),
    val isPluginsBusy: Boolean = false,
    val pluginsErrorMessage: String = "",
    val pluginInstallProgress: String = "",
    val pluginRuntimeInfo: com.codegram.android.data.RuntimeToolchainInfo = com.codegram.android.data.RuntimeToolchainInfo(),
    val presetInstallStates: Map<String, com.codegram.android.data.PresetInstallState> = emptyMap(),
    val pendingGitHubPluginReview: Pair<com.codegram.android.data.ParsedGitHubRepo, com.codegram.android.data.PluginInstallPlan>? = null,
    val lastPluginHealthCheck: Pair<String, com.codegram.android.pty.McpHealthCheckResult>? = null,
    val reaGroupStates: List<com.codegram.android.data.ReaGroupState> = com.codegram.android.data.ReaLogic.defaultStates(),
    val isReaBusy: Boolean = false,
    val pluginTools: List<PluginToolItem> = RealPluginsCatalog.baseTools(),
    val isLoadingPlugins: Boolean = false,
    // Unified Workspace: Files/Editor + rg Search + Git Control + Web Preview + Built APKs
    val filesBrowseDir: String = "/root/workspace",
    val fileEntries: List<com.codegram.android.workspace.WorkspaceFileEntry> = emptyList(),
    val isLoadingFilesDir: Boolean = false,
    val rgSearchQuery: String = "",
    val rgSearchMatches: List<com.codegram.android.workspace.RgSearchMatch> = emptyList(),
    val isSearchingRg: Boolean = false,
    val editorOpenFilePath: String? = null,
    val editorFileKind: com.codegram.android.workspace.FileViewerKind = com.codegram.android.workspace.FileViewerKind.TEXT_EDITABLE,
    val editorBinaryHostPath: String = "",
    val editorBinarySizeBytes: Long = 0L,
    val editorBinaryReason: String = "",
    val editorText: String = "",
    val editorSavedText: String = "",
    val editorHighlightLine: Int? = null,
    val editorCanUndo: Boolean = false,
    val editorCanRedo: Boolean = false,
    val isSavingEditorFile: Boolean = false,
    val gitWorkspaceSnapshot: com.codegram.android.workspace.GitWorkspaceSnapshot = com.codegram.android.workspace.GitWorkspaceSnapshot(),
    val isGitWorkspaceBusy: Boolean = false,
    val gitDiffTitle: String = "",
    val gitDiffText: String = "",
    val gitStatusMessage: String = "",
    val previewCandidates: List<String> = emptyList(),
    val previewSelectedGuestPath: String? = null,
    val isCurrentProjectGitRepo: Boolean = false,
    val isPreviewReady: Boolean = false,
    val runningTerminalJobs: Int = 0,
    val changedFilesCount: Int = 0,
    val detectedBuiltApks: List<com.codegram.android.runtime.BuiltApkInfo> = emptyList(),
    // Notification deep-link & exact-screen resume state
    val openedFromNotificationToDownload: Boolean = false,
    val initialScrollIndex: Int? = null,
    val initialScrollOffset: Int = 0
)

data class SavedResumeSnapshot(
    val routeName: String? = null,
    val chatId: String? = null,
    val modeValue: String? = null,
    val scrollIndex: Int = 0,
    val scrollOffset: Int = 0
)

private data class StartupLoadResult(
    val state: MainUiState,
    val resumeConv: Conversation?,
    val resumeMessages: List<ChatMessage>,
    val resumeTrees: Map<String, com.codegram.android.data.TaskExecutionTreeState>
)

object NotificationDeepLinkRouter {
    fun resolveScreen(
        target: String?,
        isBaseSetupRunning: Boolean,
        isAgentInstallRunning: Boolean,
        baseRuntimeReady: Boolean,
        hasInstalledAgent: Boolean,
        isAgentAuthenticated: Boolean,
        isOnboardingComplete: Boolean = false
    ): AppScreen {
        // While download is actively running, route straight to its live progress screen.
        if (target == ForegroundRuntimeService.TARGET_BASE_SETUP && isBaseSetupRunning) {
            return AppScreen.ONBOARDING_BASE_SETUP
        }
        if (target == ForegroundRuntimeService.TARGET_AGENT_SETUP && isAgentInstallRunning) {
            return AppScreen.ONBOARDING_AGENT_PICKER
        }
        // When download already completed (or no active match), route based on real readiness/auth.
        return when {
            !baseRuntimeReady -> AppScreen.ONBOARDING_BASE_SETUP
            !hasInstalledAgent -> AppScreen.ONBOARDING_AGENT_PICKER
            !isAgentAuthenticated && !isOnboardingComplete -> AppScreen.ONBOARDING_SIGN_IN
            else -> AppScreen.MAIN_CHAT
        }
    }
}

class CodeGramViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CodeGramApp
    private val editorHistory = com.codegram.android.workspace.EditorUndoRedoStack()
    private val handledAutoOpenCmdStepIds = mutableSetOf<String>()
    private val handledAutoOpenFileKeys = mutableSetOf<String>()

    private val db get() = app.database
    private val settings get() = app.settings
    private val launcher get() = app.prootLauncher

    private var devicePollJob: Job? = null
    private var deviceCountdownJob: Job? = null
    private var liveQuotaFetchJob: Job? = null
    private var liveBuildPollJob: Job? = null
    private var postPushGraceUntilMs: Long = 0L
    private var graceBaselineRunId: Long = 0L
    private var draftSaveJob: Job? = null
    private var threadSelectionJob: Job? = null
    private var threadSelectionSeq: Long = 0L
    private var isDraftDirty: Boolean = false
    private var pendingDeepLinkTarget: String? = null
    private var hasPendingDeepLink: Boolean = false
    private val verifyMachine = VerifyButtonStateMachine()

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()
    val liveStatusFlow: StateFlow<String> = app.activeLiveStatusText
    val turnStartedAtFlow: StateFlow<Long> = app.activeTurnStartedAtMs

    init {
        runSafeStartup()
        observeAppState()
    }

    private fun observeAppState() {
        viewModelScope.launch {
            app.ptyAuthManager.snapshot.collect { snap ->
                _uiState.update { state ->
                    if (snap.activeAgentId != null && snap.activeAgentId == state.activeAgentId) {
                        state.copy(
                            authInProgress = snap.isRunning,
                            oauthUrlDetected = snap.detectedUrl ?: state.oauthUrlDetected,
                            authLog = snap.authLog
                        )
                    } else {
                        state
                    }
                }
            }
        }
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
            app.activeSessionMode.collect { mode ->
                _uiState.update { it.copy(sessionMode = mode) }
            }
        }
        viewModelScope.launch {
            app.activeMessages.collect { msgs ->
                _uiState.update { st ->
                    val openSteps = st.turnActivitySteps
                    val syncedSteps = if (openSteps != null && st.isGenerating) {
                        val latestTools = msgs.lastOrNull { it.role == "assistant" && it.toolSteps.isNotEmpty() }
                            ?.let { com.codegram.android.data.TurnActivityFormatter.realToolSteps(it.toolSteps) }
                        if (!latestTools.isNullOrEmpty()) latestTools else openSteps
                    } else {
                        openSteps
                    }
                    st.copy(messages = msgs, turnActivitySteps = syncedSteps)
                }
                recomputeContextualWorkspaceState(checkAutoOpen = true)
            }
        }
        viewModelScope.launch {
            app.isGenerating.collect { gen ->
                _uiState.update { it.copy(isGenerating = gen) }
                recomputeContextualWorkspaceState(checkAutoOpen = gen)
            }
        }
        viewModelScope.launch {
            app.runningChatIds.collect { ids ->
                // Flip Stop -> Send arrow IMMEDIATELY before refreshing conversation rows from SQLite.
                _uiState.update { st ->
                    val activeId = st.activeConversationId
                    val stillGenerating = when {
                        activeId != null && activeId in ids -> true
                        activeId != null && activeId !in ids -> false
                        else -> st.isGenerating && app.isGenerating.value
                    }
                    st.copy(
                        runningConversationIds = ids,
                        isGenerating = stillGenerating,
                        isStopping = if (stillGenerating) st.isStopping else false
                    )
                }
                launch(Dispatchers.IO) {
                    val convs = runCatching { db.listConversations(_uiState.value.searchQuery) }.getOrNull()
                    if (convs != null) {
                        _uiState.update { it.copy(conversations = convs) }
                    }
                }
            }
        }
        viewModelScope.launch {
            app.activeCiStatus.collect { status ->
                _uiState.update {
                    it.copy(
                        activeCiStatus = status,
                        statusToast = if (status.isNotBlank()) status else it.statusToast
                    )
                }
            }
        }
        viewModelScope.launch {
            app.activeInterview.collect { wizard ->
                _uiState.update { it.copy(activeInterview = wizard) }
            }
        }
        viewModelScope.launch {
            app.pendingInterviewConfirmation.collect { pending ->
                _uiState.update { it.copy(pendingInterviewConfirmation = pending) }
            }
        }
        viewModelScope.launch {
            app.activePlanItems.collect { plan ->
                _uiState.update { it.copy(activePlanItems = plan) }
            }
        }
        viewModelScope.launch {
            app.activeSubagents.collect { subs ->
                _uiState.update { it.copy(subagents = subs) }
            }
        }
        viewModelScope.launch {
            app.activeTaskExecutionTrees.collect { trees ->
                _uiState.update { st ->
                    val activeMsgId = st.messages.lastOrNull { it.role == "assistant" }?.id
                    val activeTree = if (activeMsgId != null) trees[activeMsgId] else null
                    val taskTurnFinished = activeTree != null && activeTree.status.isTerminal
                    val nextGenerating = if (taskTurnFinished && !app.isGenerating.value) {
                        false
                    } else if (taskTurnFinished && st.activeConversationId !in app.runningChatIds.value) {
                        false
                    } else {
                        st.isGenerating
                    }
                    st.copy(
                        taskExecutionTrees = trees,
                        isGenerating = nextGenerating,
                        isStopping = if (nextGenerating) st.isStopping else false
                    )
                }
            }
        }
        viewModelScope.launch {
            app.pendingDeleteRepoSlug.collect { slug ->
                if (slug != null) {
                    _uiState.update {
                        it.copy(
                            pendingDeleteRepoSlug = slug,
                            deleteRepoNeedsScopeUpgrade = false,
                            deleteRepoError = ""
                        )
                    }
                    app.consumePendingDeleteRepoSlug()
                }
            }
        }
        viewModelScope.launch {
            app.apkArtifacts.collect { map ->
                _uiState.update { it.copy(apkArtifacts = map) }
            }
        }
        viewModelScope.launch {
            app.apkDownloadProgress.collect { prog ->
                _uiState.update { it.copy(apkDownloadProgress = prog) }
            }
        }
        viewModelScope.launch {
            app.apkDownloadErrors.collect { errs ->
                _uiState.update { it.copy(apkDownloadErrors = errs) }
            }
        }
        app.refreshApkArtifacts()
        viewModelScope.launch {
            app.isStopping.collect { stopping ->
                _uiState.update { it.copy(isStopping = stopping) }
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
                recomputeContextualWorkspaceState(checkAutoOpen = false)
            }
        }
        viewModelScope.launch {
            app.activeTerminalTabId.collect { id ->
                _uiState.update { it.copy(activeTerminalTabId = id) }
            }
        }
        viewModelScope.launch {
            app.terminalBadgeToast.collect { toast ->
                _uiState.update { it.copy(terminalBadgeToast = toast) }
            }
        }
        viewModelScope.launch {
            app.discoveredModels.collect { pair ->
                if (pair != null && pair.first == _uiState.value.activeAgentId) {
                    val raw = pair.second
                    val options = AgentModelDiscoveryParser.buildModelOptions(raw)
                    val err = if (raw.isEmpty()) {
                        app.modelDiscoveryError.value ?: "Antigravity CLI returned no models."
                    } else null
                    val currentSel = _uiState.value.selectedModelId
                    val nextSel = when {
                        options.isEmpty() -> currentSel
                        currentSel.isBlank() || currentSel == "default" ||
                            !AgentModelDiscoveryParser.isValidRealModelId(currentSel) ||
                            raw.none {
                                AgentModelDiscoveryParser.baseModelKey(it.id) == AgentModelDiscoveryParser.baseModelKey(currentSel) ||
                                    AgentModelDiscoveryParser.baseModelKey(it.label) == AgentModelDiscoveryParser.baseModelKey(currentSel)
                            } -> {
                            AgentModelDiscoveryParser.resolveExactCliModelId(
                                options.first().id,
                                _uiState.value.selectedEffort,
                                raw
                            )
                        }
                        else -> currentSel
                    }
                    if (nextSel != currentSel && nextSel.isNotBlank() && nextSel != "default") {
                        settings.setSelectedModelId(pair.first, nextSel)
                    }
                    _uiState.update {
                        it.copy(
                            isRefreshingModels = false,
                            rawModels = raw,
                            availableModels = options,
                            selectedModelId = nextSel,
                            modelDiscoveryError = err,
                            statusToast = if (options.isNotEmpty()) "Loaded ${options.size} models" else err
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            app.liveContextPercent.collect { pct ->
                if (pct > 0) {
                    _uiState.update { state ->
                        state.copy(
                            liveContextPercent = pct,
                            usageMetrics = state.usageMetrics.copy(contextPercent = pct)
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            app.mcpProbeStatus.collect { pair ->
                if (pair != null) {
                    _uiState.update { state ->
                        state.copy(mcpProbeStatuses = state.mcpProbeStatuses + pair)
                    }
                }
            }
        }
        viewModelScope.launch {
            app.usageUpdatedTick.collect { tick ->
                if (tick > 0L) {
                    refreshUsageMetrics(fetchLiveQuota = false)
                }
            }
        }
        viewModelScope.launch {
            app.activeWorkspacePath.collect { path ->
                _uiState.update { it.copy(workspacePath = path) }
                refreshContextualProjectSignals(path)
                val syncedSlug = com.codegram.android.data.LiveBuildRepoDetector.normalizeRepoSlug(settings.githubRepoSlug)
                if (syncedSlug.isNotBlank() &&
                    _uiState.value.activeConversationId != null &&
                    _uiState.value.sessionMode == com.codegram.android.data.SessionMode.TASK
                ) {
                    if (_uiState.value.githubRepoSlug != syncedSlug) {
                        _uiState.update { it.copy(githubRepoSlug = syncedSlug) }
                    }
                    startLiveBuildPolling(syncedSlug, extendGraceWindow = true)
                }
            }
        }
        viewModelScope.launch {
            app.detectedRepoSignal.collect { signal ->
                if (signal == null) return@collect
                val st = _uiState.value
                if (st.sessionMode != com.codegram.android.data.SessionMode.TASK) return@collect
                val activeId = st.activeConversationId
                if (activeId != null && activeId != signal.chatId) return@collect
                val slug = com.codegram.android.data.LiveBuildRepoDetector.normalizeRepoSlug(signal.repoSlug)
                if (slug.isBlank()) return@collect
                val branch = com.codegram.android.data.RepoBindingPolicy.resolveBranch(null, signal.branch)
                val workspace = signal.workspacePath.trim().ifBlank { st.workspacePath }
                val locked = signal.locked
                if (!settings.githubRepoSlug.equals(slug, ignoreCase = true)) {
                    settings.githubRepoSlug = slug
                }
                settings.activeBranch = branch
                settings.activeWorkspacePath = workspace
                app.setActiveWorkspacePath(workspace, repoSlug = slug, branch = branch)
                _uiState.update { state ->
                    val updatedConvs = state.conversations.map { conv ->
                        if (conv.id == signal.chatId) conv.copy(
                            repoFullName = slug,
                            repoBranch = branch,
                            workspacePath = workspace,
                            repoLocked = conv.repoLocked || locked
                        ) else conv
                    }
                    state.copy(
                        githubRepoSlug = slug,
                        workspacePath = workspace,
                        activeBranch = branch,
                        repoLocked = state.repoLocked || locked,
                        conversations = updatedConvs
                    )
                }
                if (signal.isPushOrCi || liveBuildPollJob?.isActive != true) {
                    startLiveBuildPolling(slug, extendGraceWindow = signal.isPushOrCi)
                }
            }
        }
        viewModelScope.launch {
            app.detectedBuiltApks.collect { apks ->
                _uiState.update { it.copy(detectedBuiltApks = apks) }
            }
        }
        viewModelScope.launch {
            app.brainUpdatedTick.collect { tick ->
                if (tick > 0L && _uiState.value.currentScreen == AppScreen.SETTINGS_MEMORY_BRAIN) {
                    refreshMemoryBrain(resetPage = true)
                }
            }
        }
        viewModelScope.launch {
            app.conversationsUpdatedTick.collect { tick ->
                if (tick > 0L) {
                    val convs = withContext(Dispatchers.IO) {
                        db.listConversations(_uiState.value.searchQuery)
                    }
                    _uiState.update { it.copy(conversations = convs) }
                }
            }
        }
        viewModelScope.launch {
            app.cliAuthController.state.collect { cliAuth ->
                _uiState.update { state -> state.copy(activeCliAuth = cliAuth) }
            }
        }
        viewModelScope.launch {
            app.gitHubOAuthManager.authState.collect { ghState ->
                _uiState.update { state ->
                    state.copy(
                        githubAuthState = ghState,
                        isGitHubAuthorized = ghState.phase == GitHubAuthPhase.CONNECTED,
                        deviceAuthChallenge = ghState.challenge,
                        deviceAuthBusy = ghState.phase == GitHubAuthPhase.REQUESTING,
                        githubError = ghState.errorMessage.takeIf { it.isNotBlank() && ghState.phase == GitHubAuthPhase.ERROR }
                    )
                }
            }
        }
        viewModelScope.launch {
            app.gitHubOAuthManager.events.collect { ev ->
                when (ev) {
                    is com.codegram.android.data.GitHubOAuthEvent.Authorized -> {
                        _uiState.update { state ->
                            state.copy(
                                isGitHubAuthorized = true,
                                profileDisplayName = ev.profile?.displayName ?: state.profileDisplayName
                            )
                        }
                        loadGitHubRepos()
                        if (_uiState.value.showGitCiSheet) refreshGitCi()
                    }
                    is com.codegram.android.data.GitHubOAuthEvent.StatusToast -> {
                        showToast(ev.message)
                    }
                }
            }
        }
    }

    @Volatile
    private var pendingSavedResumeState: SavedResumeSnapshot? = null

    fun restoreSavedInstanceState(
        routeName: String?,
        chatId: String?,
        modeValue: String?,
        scrollIndex: Int,
        scrollOffset: Int
    ) {
        pendingSavedResumeState = SavedResumeSnapshot(
            routeName = routeName,
            chatId = chatId?.takeIf { it.isNotBlank() },
            modeValue = modeValue,
            scrollIndex = scrollIndex.coerceAtLeast(0),
            scrollOffset = scrollOffset
        )
    }

    fun onChatScrollPositionChanged(index: Int, offset: Int) {
        val activeId = _uiState.value.activeConversationId ?: return
        app.updateSavedScrollPosition(activeId, index, offset)
    }

    fun onExplicitExit() {
        if (!app.hasActiveWorkspaceWork()) {
            settings.explicitExitToHome = true
            settings.lastActiveChatId = null
            settings.lastScrollIndex = 0
            settings.lastScrollOffset = 0
        } else {
            settings.explicitExitToHome = false
            settings.lastActiveRoute = _uiState.value.currentScreen.name
            _uiState.value.activeConversationId?.let { settings.lastActiveChatId = it }
            settings.lastActiveMode = _uiState.value.sessionMode
        }
    }

    private fun runSafeStartup() {
        viewModelScope.launch {
            // Fast pure-disk readiness check on Dispatchers.IO BEFORE any DB reads or script copying.
            // Initial UI remains strictly CHECKING (splash overlay) until this completes.
            val diskSnapshot = withContext(Dispatchers.IO) {
                val status = runCatching { launcher.detectExistingRuntime() }
                    .getOrElse {
                        com.codegram.android.runtime.ExistingRuntimeStatus(false, false, false, false, false)
                    }
                val marked = runCatching { launcher.isBaseMarkedReady() }.getOrDefault(false)
                val interrupted = if (status.isFullyReady) false else runCatching {
                    launcher.isSetupInterrupted()
                }.getOrDefault(false)
                val hasDpkg = if (status.isFullyReady) true else runCatching {
                    launcher.hasExtractedRootfsWithDpkg()
                }.getOrDefault(false)
                listOf(status, marked, interrupted, hasDpkg)
            }
            val existingStatus = diskSnapshot[0] as com.codegram.android.runtime.ExistingRuntimeStatus
            val markedReady = diskSnapshot[1] as Boolean
            val interrupted = diskSnapshot[2] as Boolean
            val hasDpkgRootfs = diskSnapshot[3] as Boolean
            val diskFullyReady = existingStatus.isFullyReady
            val cachedBaseReady = settings.baseRuntimeReady
            val cachedOnboardingDone = settings.onboardingComplete
            val runningNow = app.isBaseSetupRunning.value

            // Refresh tiny bundled helper scripts (codegram-browser, CLI wrappers, Python bridges)
            // silently in the background without blocking startup, wiping, or re-downloading Linux.
            if (diskFullyReady || existingStatus.hasStage2Rootfs) {
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching {
                        launcher.syncOfflineRuntimeScripts()
                        if (diskFullyReady) {
                            settings.baseRuntimeReady = true
                        }
                    }
                }
            }

            val loaded = withTimeoutOrNull(10_000L) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val agents = db.listInstalledAgents()
                        val convs = db.listConversations()
                        val rules = db.listApprovalRules()
                        val isDark = settings.isDarkTheme
                        val themeMode = settings.themeMode
                        val logoStyle = settings.logoStyle
                        val biometricEnabled = settings.biometricLockEnabled
                        val showSectionTabs = settings.showSectionTabs
                        val includePrereleaseUpdates = settings.includePrereleaseUpdates
                        val keepAwake = settings.keepScreenAwake
                        val fontSp = settings.terminalFontSizeSp
                        val onboardingDone = settings.onboardingComplete
                        val activeAgent = agents.firstOrNull { it.isActive }?.agentId ?: settings.activeAgentId
                        val policy = settings.approvalPolicy
                        val workspace = settings.activeWorkspacePath
                        app.syncActiveWorkspaceFromSettings()
                        // Fresh app launch ALWAYS defaults to No project (never carries over last-used repo).
                        val repoSlug = ""
                        settings.githubRepoSlug = ""
                        val activeBranch = "Default"
                        val hasAllFiles = launcher.hasAllFilesAccess()
                        val hasGhToken = settings.githubToken.isNotBlank()
                        val oauthClientId = settings.githubOAuthClientId.ifBlank { BuildConfig.GITHUB_OAUTH_CLIENT_ID }
                        val savedGhProfile = if (hasGhToken) GitHubProfile.deserialize(settings.githubProfileJson) else null
                        val initialGhAuthState = if (hasGhToken) {
                            GitHubAuthUiState(phase = GitHubAuthPhase.CONNECTED, profile = savedGhProfile)
                        } else {
                            GitHubAuthUiState(phase = GitHubAuthPhase.DISCONNECTED)
                        }
                        val profileName = savedGhProfile?.displayName?.takeIf { it.isNotBlank() }
                            ?: settings.profileDisplayName.takeIf { it.isNotBlank() }
                        val effort = settings.selectedEffortLevel
                        val rawCached = AgentModelDiscoveryParser.deserializeModels(settings.getCachedModels(activeAgent))
                        val cachedModels = AgentModelDiscoveryParser.buildModelOptions(rawCached)
                        val storedModel = settings.getSelectedModelId(activeAgent)
                        val selectedModel = when {
                            storedModel.isNotBlank() && storedModel != "default" && AgentModelDiscoveryParser.isValidRealModelId(storedModel) -> storedModel
                            cachedModels.isNotEmpty() -> AgentModelDiscoveryParser.resolveExactCliModelId(cachedModels.first().id, effort, rawCached)
                            else -> ""
                        }
                        if (selectedModel != storedModel && selectedModel.isNotBlank()) {
                            settings.setSelectedModelId(activeAgent, selectedModel)
                        }
                        // Termux-grade exact-screen resume:
                        // - If a session/build/terminal is active OR Activity was recreated from savedInstanceState,
                        //   land straight back on the exact active route + chatId + mode + scroll position.
                        // - Open clean Chat Home ONLY when no session/build is active and user explicitly exited.
                        val savedState = pendingSavedResumeState
                        val activeRunningChatId = app.mostRecentRunningChatId()
                        val hasLiveWork = app.hasActiveWorkspaceWork() || activeRunningChatId != null || app.isGenerating.value
                        val candidateChatId = when {
                            !savedState?.chatId.isNullOrBlank() -> savedState?.chatId
                            !activeRunningChatId.isNullOrBlank() -> activeRunningChatId
                            hasLiveWork -> settings.lastActiveChatId
                            // Genuine OS process death with no live work/pending OAuth -> clean Home.
                            else -> null
                        }
                        val resumeConv = candidateChatId?.let { cid -> runCatching { db.getConversation(cid) }.getOrNull() }
                        val resumeChatId = when {
                            resumeConv != null -> resumeConv.id
                            candidateChatId != null && app.sessionManager.getHandle(candidateChatId) != null -> candidateChatId
                            else -> null
                        }
                        val resumeMode = when {
                            resumeChatId != null && resumeConv != null -> resumeConv.sessionMode
                            resumeChatId != null && app.sessionManager.getHandle(resumeChatId) != null ->
                                app.sessionManager.getHandle(resumeChatId)!!.sessionMode
                            savedState?.modeValue != null -> com.codegram.android.data.SessionMode.fromValue(savedState.modeValue)
                            hasLiveWork -> settings.lastActiveMode
                            else -> com.codegram.android.data.SessionMode.CHAT
                        }
                        val resumeLiveHandle = resumeChatId?.let { app.sessionManager.getHandle(it) }
                        val resumeMessages: List<ChatMessage> = when {
                            resumeChatId == null -> emptyList()
                            resumeLiveHandle != null -> resumeLiveHandle.messages.value
                            else -> runCatching { db.listMessages(resumeChatId) }.getOrDefault(emptyList())
                        }
                        val resumeTrees: Map<String, com.codegram.android.data.TaskExecutionTreeState> = when {
                            resumeChatId == null -> emptyMap()
                            resumeMode != com.codegram.android.data.SessionMode.TASK -> emptyMap()
                            resumeLiveHandle != null -> resumeLiveHandle.executionTrees.value
                            else -> runCatching { db.listTaskExecutionTreesForChat(resumeChatId) }.getOrDefault(emptyMap())
                        }
                        val resumeWorkspace = when {
                            resumeChatId == null -> com.codegram.android.data.ThreadScopedApkRegistry.DEFAULT_WORKSPACE
                            resumeConv != null -> resumeConv.workspacePath.ifBlank {
                                com.codegram.android.data.ThreadScopedApkRegistry.DEFAULT_WORKSPACE
                            }
                            else -> resumeLiveHandle?.workspacePath?.ifBlank { workspace } ?: workspace
                        }
                        val resumeRepoRaw = when {
                            resumeChatId == null -> ""
                            resumeConv?.repoFullName.isNullOrBlank() -> resumeLiveHandle?.repoSlug.orEmpty()
                            else -> resumeConv?.repoFullName.orEmpty()
                        }
                        val resumeRepo = com.codegram.android.data.LiveBuildRepoDetector.normalizeRepoSlug(resumeRepoRaw)
                        val resumeBranch = resumeConv?.repoBranch?.ifBlank { activeBranch } ?: activeBranch
                        val resumeLocked = resumeChatId != null && com.codegram.android.data.TaskRepoLockPolicy.resolveLockedOnRestore(
                            sessionMode = resumeMode,
                            storedLocked = resumeConv?.repoLocked == true,
                            repoFullName = resumeRepo
                        )
                        if (resumeChatId == null) {
                            settings.githubRepoSlug = ""
                            settings.activeBranch = activeBranch
                            settings.activeWorkspacePath = com.codegram.android.data.ThreadScopedApkRegistry.DEFAULT_WORKSPACE
                            app.syncActiveWorkspaceFromSettings()
                        }
                        val resumeDraftKey = resumeChatId ?: com.codegram.android.data.ComposerDraftKeys.HOME_CHAT
                        val savedComposerDraft = runCatching { db.getComposerDraft(resumeDraftKey) }.getOrNull()
                        val newChatDraft = savedComposerDraft?.inputText
                            ?: settings.getDraft(resumeChatId ?: "new")
                        val restoredPasted = savedComposerDraft?.pastedBlocks.orEmpty()
                        val restoredAttachments = savedComposerDraft?.attachments.orEmpty()
                        val savedDraftIds = runCatching { db.listDraftChatIds() }.getOrDefault(emptySet())
                        val resumeScrollIndex = if (resumeChatId != null) {
                            savedState?.scrollIndex?.takeIf { it > 0 } ?: settings.lastScrollIndex.takeIf { it > 0 }
                        } else null
                        val resumeScrollOffset = if (resumeScrollIndex != null) {
                            savedState?.scrollOffset ?: settings.lastScrollOffset
                        } else 0
                        val hasPendingOAuth = app.gitHubOAuthManager.hasPendingTransaction()
                        val vaultState = runCatching {
                            launcher.authVault.migrateSingleAccountToMultiVaultIfNeeded(launcher.rootfsDir)
                        }.getOrDefault(com.codegram.android.data.MultiAccountVaultState())
                        val startupVaultAccount = vaultState.activeAccount?.toAgyAccountInfo()
                            ?: runCatching { launcher.authVault.readAgyAccountInfo(launcher.rootfsDir) }.getOrNull()
                            ?: AgyAccountInfo()
                        val startupHasVaultCreds = runCatching {
                            launcher.authVault.hasExistingCredentials(AgentId.AGY)
                        }.getOrDefault(false)
                        val startupQuotaByAccount = runCatching {
                            com.codegram.android.data.AgyQuotaCacheByAccount.deserializeMap(settings.agyQuotaCacheByAccountJson)
                        }.getOrDefault(emptyMap())
                        val startupActiveQuota = vaultState.activeAccountId?.let { startupQuotaByAccount[it] }
                            ?: AgyQuotaParser.deserialize(settings.agyQuotaCacheJson)
                        val resumeRoute = com.codegram.android.data.ResumeRoutingResolver.resolveRouteAfterStartup(
                            savedInstanceRoute = savedState?.routeName,
                            lastPersistedRoute = settings.lastActiveRoute,
                            hasLiveWork = hasLiveWork,
                            hasPendingOAuth = hasPendingOAuth,
                            hasResumeChatId = resumeChatId != null
                        )
                        if (resumeChatId != null) {
                            settings.lastActiveChatId = resumeChatId
                            settings.lastActiveMode = resumeMode
                            settings.lastActiveRoute = resumeRoute.name
                            settings.explicitExitToHome = false
                        } else {
                            settings.lastActiveChatId = null
                            settings.lastActiveMode = resumeMode
                        }
                        app.setActiveSessionMode(resumeMode)
                        val batteryIgnored = checkBatteryOptIgnored()
                        val hasCrash = app.readLastCrashLog() != null

                        val hasInstalled = agents.isNotEmpty()
                        // Direct launch into exact active screen (never flashes Onboarding when rootfs exists).
                        val decision = StartupBootstrapResolver.resolve(
                            diskStatus = existingStatus,
                            markedReady = markedReady,
                            cachedBaseReady = cachedBaseReady,
                            interrupted = interrupted,
                            hasExtractedRootfsWithDpkg = hasDpkgRootfs,
                            runningNow = runningNow,
                            hasInstalledAgent = hasInstalled,
                            onboardingDone = onboardingDone,
                            resumeRoute = resumeRoute,
                            dbLoadTimedOut = false
                        )
                        val baseReady = decision.baseRuntimeReady
                        val firstScreen = decision.targetScreen

                        val startupState = MainUiState(
                            isBootstrapping = false,
                            bootstrapState = decision.readiness,
                            needsSetupRecovery = decision.needsSetupRecovery,
                            currentScreen = firstScreen,
                            isDarkTheme = isDark,
                            themeMode = themeMode,
                            logoStyle = logoStyle,
                            biometricLockEnabled = biometricEnabled,
                            showSectionTabs = showSectionTabs,
                            includePrereleaseUpdates = includePrereleaseUpdates,
                            keepScreenAwake = keepAwake,
                            terminalFontSizeSp = fontSp,
                            isIgnoringBatteryOpt = batteryIgnored,
                            cpuWakeLockEnabled = settings.keepCpuWakeLockEnabled,
                            notificationsGranted = checkNotificationsGranted(),
                            showFirstOpenSetupPopup = !settings.backgroundSetupPopupDismissed,
                            hasCrashLog = hasCrash,
                            baseRuntimeReady = baseReady,
                            baseRuntimeSizeBytes = 0L,
                            setupProgress = app.baseSetupProgress.value,
                            isBaseSetupRunning = runningNow,
                            installedAgents = agents,
                            activeAgentId = activeAgent,
                            agentInstalls = app.agentInstalls.value,
                            agyAccount = startupVaultAccount,
                            agyVaultHasCredentials = startupHasVaultCreds,
                            agyQuota = startupActiveQuota,
                            agyQuotaByAccount = startupQuotaByAccount,
                            savedAuthAccounts = vaultState.accounts,
                            activeAuthAccountId = vaultState.activeAccountId,
                            approvalPolicy = policy,
                            draftText = newChatDraft,
                            pastedBlocks = restoredPasted,
                            attachments = restoredAttachments,
                            activeDraftKey = resumeDraftKey,
                            draftChatIds = savedDraftIds,
                            draftHydrationVersion = 1,
                            sessionMode = resumeMode,
                            profileDisplayName = profileName,
                            selectedModelId = selectedModel,
                            selectedEffort = effort,
                            availableModels = cachedModels,
                            rawModels = rawCached,
                            approvalRules = rules,
                            workspacePath = resumeWorkspace,
                            conversations = convs,
                            activeConversationId = resumeChatId,
                            messages = resumeMessages,
                            isLoadingMessages = false,
                            taskExecutionTrees = resumeTrees,
                            initialScrollIndex = resumeScrollIndex,
                            initialScrollOffset = resumeScrollOffset,
                            isGenerating = resumeLiveHandle?.isGenerating?.value ?: app.isGenerating.value,
                            isStopping = resumeLiveHandle?.isStopping?.value ?: false,
                            pendingApproval = resumeLiveHandle?.pendingApproval?.value,
                            activePlanItems = resumeLiveHandle?.activePlanItems?.value?.takeIf { it.isNotEmpty() }
                                ?: com.codegram.android.data.InputBarPlanCardLogic.restorePlanForChat(
                                    rawSavedPlansJson = settings.savedPlanCardsByChatJson,
                                    chatId = resumeChatId,
                                    trees = resumeTrees,
                                    finalizeDeadTurn = resumeLiveHandle == null
                                ),
                            liveContextPercent = resumeLiveHandle?.liveContextPercent?.value ?: 0,
                            activeCiStatus = resumeLiveHandle?.ciStatusText?.value.orEmpty(),
                            terminalTabs = app.terminalTabs.value,
                            activeTerminalTabId = app.activeTerminalTabId.value,
                            githubRepoSlug = resumeRepo,
                            detectedBuiltApks = app.apksForConversation(resumeChatId),
                            activeBranch = resumeBranch,
                            repoLocked = resumeLocked,
                            hasAllFilesAccess = hasAllFiles,
                            customInstructionsEnabled = settings.customInstructionsEnabled,
                            customInstructionsText = settings.customInstructionsText,
                            skills = runCatching { app.skillsDiskManager.listSkills() }.getOrDefault(emptyList()),
                            isGitHubAuthorized = hasGhToken,
                            githubOAuthClientId = oauthClientId,
                            githubAuthState = initialGhAuthState
                        )
                        StartupLoadResult(
                            state = startupState,
                            resumeConv = resumeConv,
                            resumeMessages = resumeMessages,
                            resumeTrees = resumeTrees
                        )
                    }.getOrNull()
                }
            }

            if (loaded != null) {
                val state = loaded.state
                _uiState.value = state
                pendingSavedResumeState = null
                val resumeId = state.activeConversationId
                if (resumeId != null) {
                    val conv = loaded.resumeConv
                    if (conv != null) {
                        runCatching {
                            app.openConversationHydrated(conv, loaded.resumeMessages, loaded.resumeTrees)
                        }
                    } else {
                        runCatching { app.reattachToActiveChatIfPresent(resumeId) }
                    }
                    runCatching { app.recoverActiveTurnOnColdStart(resumeId) }
                }
                if (state.currentScreen == AppScreen.TERMINAL) {
                    runCatching { app.ensureTerminalTabExists() }
                }
                if (state.isGitHubAuthorized) {
                    syncAndRefreshGitHubSessionOnStartup()
                }
                if (state.githubRepoSlug.isNotBlank()) {
                    startLiveBuildPolling()
                }
            } else {
                // Re-use the verified disk snapshot so a slow DB load on APK update never flashes Onboarding.
                val fallbackDecision = StartupBootstrapResolver.resolve(
                    diskStatus = existingStatus,
                    markedReady = markedReady,
                    cachedBaseReady = cachedBaseReady,
                    interrupted = interrupted,
                    hasExtractedRootfsWithDpkg = hasDpkgRootfs,
                    runningNow = runningNow,
                    hasInstalledAgent = false,
                    onboardingDone = cachedOnboardingDone,
                    resumeRoute = AppScreen.MAIN_CHAT,
                    dbLoadTimedOut = true
                )
                _uiState.value = MainUiState(
                    isBootstrapping = false,
                    bootstrapState = fallbackDecision.readiness,
                    needsSetupRecovery = fallbackDecision.needsSetupRecovery,
                    baseRuntimeReady = fallbackDecision.baseRuntimeReady,
                    currentScreen = fallbackDecision.targetScreen,
                    isDarkTheme = settings.isDarkTheme,
                    themeMode = settings.themeMode,
                    isBaseSetupRunning = runningNow,
                    setupProgress = app.baseSetupProgress.value
                )
            }
            app.ensureAgentBridgeObserver()
            if (hasPendingDeepLink) {
                val target = pendingDeepLinkTarget
                hasPendingDeepLink = false
                pendingDeepLinkTarget = null
                applyNotificationDeepLink(target)
            }
        }
    }

    fun handleNotificationDownloadIntent(target: String?) {
        if (_uiState.value.isBootstrapping || _uiState.value.bootstrapState == BootstrapReadiness.CHECKING) {
            hasPendingDeepLink = true
            pendingDeepLinkTarget = target
            return
        }
        applyNotificationDeepLink(target)
    }

    private fun applyNotificationDeepLink(target: String?) {
        val s = _uiState.value
        val activeAgent = s.installedAgents.firstOrNull { it.isActive } ?: s.installedAgents.firstOrNull()
        val isAuthed = (activeAgent != null && activeAgent.authStatus != AuthStatus.SIGNED_OUT) || settings.onboardingComplete
        val isAgentRunning = s.agentInstalls.values.any { it.running }
        val destination = NotificationDeepLinkRouter.resolveScreen(
            target = target,
            isBaseSetupRunning = s.isBaseSetupRunning,
            isAgentInstallRunning = isAgentRunning,
            baseRuntimeReady = s.baseRuntimeReady,
            hasInstalledAgent = s.installedAgents.isNotEmpty(),
            isAgentAuthenticated = isAuthed,
            isOnboardingComplete = settings.onboardingComplete
        )
        val isLiveDownloadDest = (destination == AppScreen.ONBOARDING_BASE_SETUP && s.isBaseSetupRunning) ||
            (destination == AppScreen.ONBOARDING_AGENT_PICKER && isAgentRunning)
        _uiState.update {
            it.copy(
                currentScreen = destination,
                openedFromNotificationToDownload = isLiveDownloadDest
            )
        }
    }

    fun returnToChatFromDownloadScreen() {
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.MAIN_CHAT,
                openedFromNotificationToDownload = false
            )
        }
    }

    private fun checkBatteryOptIgnored(): Boolean {
        return runCatching {
            val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(app.packageName)
        }.getOrDefault(false)
    }

    private fun checkNotificationsGranted(): Boolean {
        val enabled = runCatching {
            androidx.core.app.NotificationManagerCompat.from(app).areNotificationsEnabled()
        }.getOrDefault(true)
        if (!enabled) return false
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            androidx.core.content.ContextCompat.checkSelfPermission(
                app,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else true
    }

    fun toggleCpuWakeLock(enabled: Boolean) {
        settings.keepCpuWakeLockEnabled = enabled
        com.codegram.android.pty.CodeGramWorkspaceService.setWakeLockEnabled(app, enabled)
        _uiState.update { state -> state.copy(cpuWakeLockEnabled = enabled) }
    }

    fun dismissBackgroundSetupPopup() {
        settings.backgroundSetupPopupDismissed = true
        _uiState.update { state -> state.copy(showFirstOpenSetupPopup = false) }
    }

    fun refreshBatteryOptAndCrashState() {
        app.cliAuthController.restorePendingIfNeeded()
        val allFiles = launcher.hasAllFilesAccess()
        _uiState.update { state ->
            state.copy(
                isIgnoringBatteryOpt = checkBatteryOptIgnored(),
                cpuWakeLockEnabled = settings.keepCpuWakeLockEnabled,
                notificationsGranted = checkNotificationsGranted(),
                hasCrashLog = app.readLastCrashLog() != null,
                hasAllFilesAccess = allFiles,
                isGitHubAuthorized = settings.githubToken.isNotBlank()
            )
        }
    }

    fun getLastCrashLog(): String? = app.readLastCrashLog()

    // --- Navigation & Preferences ---

    fun navigateTo(screen: AppScreen) {
        _uiState.update { it.copy(currentScreen = screen, statusToast = null) }
        if (!screen.name.startsWith("ONBOARDING_")) {
            settings.lastActiveRoute = screen.name
            settings.explicitExitToHome = false
        }
        if (screen == AppScreen.TERMINAL) {
            app.ensureTerminalTabExists()
        }
        if (screen == AppScreen.FILES) {
            val targetDir = _uiState.value.filesBrowseDir.ifBlank { _uiState.value.workspacePath }
            browseFilesDir(targetDir)
        }
        if (screen == AppScreen.GIT) {
            refreshGitWorkspace()
        }
        if (screen == AppScreen.PREVIEW) {
            refreshHtmlPreviewCandidates()
        }
        if (screen == AppScreen.SETTINGS || screen == AppScreen.AGENTS_MANAGER || screen == AppScreen.AGENT_ACCOUNT_AUTH) {
            refreshRuntimeSize()
            refreshBatteryOptAndCrashState()
        }
        if (screen == AppScreen.SETTINGS_CUSTOM_INSTRUCTIONS) {
            refreshCustomInstructions()
        }
        if (screen == AppScreen.SETTINGS_MEMORY_BRAIN) {
            refreshMemoryBrain(resetPage = true)
        }
        if (screen == AppScreen.SETTINGS_SKILLS) {
            refreshSkills()
        }
        if (screen == AppScreen.SETTINGS_REA) {
            refreshReaStatus()
        }
        if (screen == AppScreen.SETTINGS_USAGE) {
            refreshUsageMetrics(fetchLiveQuota = true)
        }
        if (screen == AppScreen.SETTINGS_PLUGINS) {
            refreshInstalledPlugins()
            refreshPluginRuntime()
            refreshPluginTools()
        }
    }

    // --- Custom Instructions (empty by default, zero automatic extraction) ---

    fun refreshCustomInstructions() {
        _uiState.update {
            it.copy(
                customInstructionsEnabled = settings.customInstructionsEnabled,
                customInstructionsText = settings.customInstructionsText,
                customInstructionsSaveState = com.codegram.android.ui.settings.CustomInstructionsSaveState.IDLE,
                customInstructionsSaveError = ""
            )
        }
    }

    fun markCustomInstructionsDirty() {
        val current = _uiState.value.customInstructionsSaveState
        if (current != com.codegram.android.ui.settings.CustomInstructionsSaveState.IDLE &&
            current != com.codegram.android.ui.settings.CustomInstructionsSaveState.SAVING
        ) {
            _uiState.update {
                it.copy(
                    customInstructionsSaveState = com.codegram.android.ui.settings.CustomInstructionsSaveState.IDLE,
                    customInstructionsSaveError = ""
                )
            }
        }
    }

    fun saveCustomInstructions(enabled: Boolean, text: String) {
        if (_uiState.value.customInstructionsSaveState == com.codegram.android.ui.settings.CustomInstructionsSaveState.SAVING) {
            return
        }
        val cleaned = text.trim()
        _uiState.update {
            it.copy(
                customInstructionsSaveState = com.codegram.android.ui.settings.CustomInstructionsSaveState.SAVING,
                customInstructionsSaveError = ""
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { settings.saveCustomInstructionsCommit(enabled, cleaned) }
            val committed = result.getOrNull() == true
            if (committed) {
                _uiState.update {
                    it.copy(
                        customInstructionsEnabled = enabled,
                        customInstructionsText = cleaned,
                        customInstructionsSaveState = com.codegram.android.ui.settings.CustomInstructionsSaveState.SAVED,
                        customInstructionsSaveError = ""
                    )
                }
            } else {
                val errMsg = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                    ?: "Failed to persist custom instructions to device storage."
                _uiState.update {
                    it.copy(
                        customInstructionsSaveState = com.codegram.android.ui.settings.CustomInstructionsSaveState.ERROR,
                        customInstructionsSaveError = errMsg
                    )
                }
            }
        }
    }

    // --- Memory & Project Brain (opt-in, OFF by default, SQLite FTS5/FTS4/LIKE) ---

    private var brainPageLimit: Int = 30

    fun refreshMemoryBrain(resetPage: Boolean = false) {
        if (resetPage) brainPageLimit = 30
        val cur = _uiState.value.memoryBrainState
        val activeRepo = com.codegram.android.data.BrainRepoKeyParser.fromGitRemote(_uiState.value.githubRepoSlug)
            ?: com.codegram.android.data.BrainTextUtils.normalizeRepoKey(_uiState.value.githubRepoSlug)
        _uiState.update { it.copy(memoryBrainState = it.memoryBrainState.copy(isLoading = true)) }
        viewModelScope.launch(Dispatchers.IO) {
            val stats = runCatching { db.getBrainStats() }.getOrDefault(com.codegram.android.data.BrainStats())
            val mode = db.ftsMode
            val query = cur.searchQuery.trim()
            val tab = cur.activeTab
            val fetchLimit = brainPageLimit + 1
            val rows = runCatching {
                if (query.isNotEmpty()) {
                    val searched = db.searchMemories(query, includeArchived = tab == com.codegram.android.ui.settings.BrainTab.ARCHIVED, limit = 200)
                    searched.filter { mem ->
                        if (tab == com.codegram.android.ui.settings.BrainTab.ARCHIVED) mem.isArchived
                        else !mem.isArchived && mem.category == tab.toCategoryOrNull()
                    }.take(fetchLimit)
                } else {
                    db.listMemoriesPaged(
                        category = tab.toCategoryOrNull(),
                        archivedOnly = tab == com.codegram.android.ui.settings.BrainTab.ARCHIVED,
                        offset = 0,
                        limit = fetchLimit
                    )
                }
            }.getOrDefault(emptyList())
            val hasMore = rows.size > brainPageLimit
            val page = if (hasMore) rows.take(brainPageLimit) else rows
            _uiState.update {
                it.copy(
                    memoryBrainState = it.memoryBrainState.copy(
                        smartAutoSaveEnabled = settings.brainSmartAutoSaveEnabled,
                        stats = stats,
                        ftsMode = mode,
                        memories = page,
                        hasMore = hasMore,
                        isLoading = false,
                        activeRepoKey = activeRepo
                    )
                )
            }
        }
    }

    fun loadMoreBrainMemories() {
        brainPageLimit += 30
        refreshMemoryBrain(resetPage = false)
    }

    fun setBrainSmartAutoSaveEnabled(enabled: Boolean) {
        settings.brainSmartAutoSaveEnabled = enabled
        _uiState.update {
            it.copy(
                memoryBrainState = it.memoryBrainState.copy(
                    smartAutoSaveEnabled = enabled,
                    statusMessage = if (enabled) "Smart Auto-Save & Recall enabled" else "Smart Auto-Save & Recall disabled",
                    errorMessage = ""
                )
            )
        }
    }

    fun selectBrainTab(tab: com.codegram.android.ui.settings.BrainTab) {
        _uiState.update {
            it.copy(
                memoryBrainState = it.memoryBrainState.copy(
                    activeTab = tab,
                    statusMessage = "",
                    errorMessage = ""
                )
            )
        }
        refreshMemoryBrain(resetPage = true)
    }

    fun searchBrainMemories(query: String) {
        _uiState.update {
            it.copy(memoryBrainState = it.memoryBrainState.copy(searchQuery = query, errorMessage = ""))
        }
        refreshMemoryBrain(resetPage = true)
    }

    fun saveManualBrainMemory(
        existing: com.codegram.android.data.BrainMemory?,
        scope: com.codegram.android.data.BrainScope,
        category: com.codegram.android.data.BrainCategory,
        content: String,
        keywords: String,
        importanceLevel: Int,
        isPinned: Boolean
    ): String? {
        val cleanContent = content.trim()
        val cleanKeywords = keywords.trim()
        if (cleanContent.isEmpty()) return "Content cannot be empty."
        if (com.codegram.android.data.BrainSecretDetector.containsSecret(cleanContent) ||
            com.codegram.android.data.BrainSecretDetector.containsSecret(cleanKeywords)
        ) {
            return com.codegram.android.data.BrainSecretDetector.REJECTED_MESSAGE
        }
        val activeRepo = existing?.repoKey?.takeIf { it.isNotBlank() }
            ?: com.codegram.android.data.BrainRepoKeyParser.fromGitRemote(_uiState.value.githubRepoSlug)
            ?: com.codegram.android.data.BrainTextUtils.normalizeRepoKey(_uiState.value.githubRepoSlug)
        val finalScope = if (scope == com.codegram.android.data.BrainScope.REPO && !activeRepo.isNullOrBlank()) {
            com.codegram.android.data.BrainScope.REPO
        } else {
            com.codegram.android.data.BrainScope.GLOBAL
        }
        val finalRepo = if (finalScope == com.codegram.android.data.BrainScope.REPO) activeRepo else null
        val now = System.currentTimeMillis()
        val memory = if (existing != null) {
            existing.copy(
                scope = finalScope,
                repoKey = finalRepo,
                category = category,
                title = cleanContent.take(48),
                content = cleanContent,
                keywords = cleanKeywords.ifBlank { com.codegram.android.data.BrainTextUtils.extractKeywords(cleanContent) },
                importance = com.codegram.android.data.BrainMemory.importanceFromLevel(importanceLevel),
                isPinned = isPinned,
                isManual = true,
                updatedAt = now,
                lastAccessedAt = now
            )
        } else {
            com.codegram.android.data.BrainMemory(
                scope = finalScope,
                repoKey = finalRepo,
                category = category,
                title = cleanContent.take(48),
                content = cleanContent,
                keywords = cleanKeywords.ifBlank { com.codegram.android.data.BrainTextUtils.extractKeywords(cleanContent) },
                importance = com.codegram.android.data.BrainMemory.importanceFromLevel(importanceLevel),
                isPinned = isPinned,
                isArchived = false,
                isManual = true,
                createdAt = now,
                updatedAt = now,
                lastAccessedAt = now
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                db.upsertMemory(memory)
                com.codegram.android.data.BrainMaintenanceWorker.runMaintenance(db, com.codegram.android.data.BrainMaintenanceWorker.DEFAULT_SOFT_CAP, now)
            }.onSuccess {
                app.notifyBrainUpdated()
                _uiState.update {
                    it.copy(
                        memoryBrainState = it.memoryBrainState.copy(
                            statusMessage = if (existing == null) "Memory saved" else "Memory updated",
                            errorMessage = ""
                        )
                    )
                }
                refreshMemoryBrain(resetPage = existing == null)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        memoryBrainState = it.memoryBrainState.copy(
                            errorMessage = err.message ?: "Failed to save memory."
                        )
                    )
                }
            }
        }
        return null
    }

    fun togglePinBrainMemory(memory: com.codegram.android.data.BrainMemory) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                db.upsertMemory(memory.copy(isPinned = !memory.isPinned, updatedAt = System.currentTimeMillis()))
            }
            app.notifyBrainUpdated()
            refreshMemoryBrain(resetPage = false)
        }
    }

    fun toggleArchiveBrainMemory(memory: com.codegram.android.data.BrainMemory) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                db.upsertMemory(memory.copy(isArchived = !memory.isArchived, updatedAt = System.currentTimeMillis()))
            }
            app.notifyBrainUpdated()
            refreshMemoryBrain(resetPage = false)
        }
    }

    fun deleteBrainMemory(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { db.deleteMemory(id) }
            app.notifyBrainUpdated()
            refreshMemoryBrain(resetPage = false)
        }
    }

    fun exportBrainMemories() {
        _uiState.update { it.copy(memoryBrainState = it.memoryBrainState.copy(isBusy = true, errorMessage = "", statusMessage = "")) }
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching {
                val json = com.codegram.android.data.BrainBackupCodec.exportJson(db)
                com.codegram.android.data.BrainBackupCodec.saveBackupToDownloads(app, json).getOrThrow()
            }
            _uiState.update {
                if (res.isSuccess) {
                    it.copy(
                        memoryBrainState = it.memoryBrainState.copy(
                            isBusy = false,
                            statusMessage = "Exported unencrypted JSON to ${res.getOrThrow()}",
                            errorMessage = ""
                        )
                    )
                } else {
                    it.copy(
                        memoryBrainState = it.memoryBrainState.copy(
                            isBusy = false,
                            errorMessage = res.exceptionOrNull()?.message ?: "Export failed."
                        )
                    )
                }
            }
        }
    }

    fun importBrainMemoriesFromUri(uri: android.net.Uri) {
        _uiState.update { it.copy(memoryBrainState = it.memoryBrainState.copy(isBusy = true, errorMessage = "", statusMessage = "")) }
        viewModelScope.launch(Dispatchers.IO) {
            val maxBytes = com.codegram.android.data.BrainBackupCodec.MAX_BACKUP_BYTES
            val res = runCatching {
                val bytes = app.contentResolver.openInputStream(uri)?.use { stream ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val read = stream.read(buf)
                        if (read <= 0) break
                        total += read
                        require(total <= maxBytes) { "Backup file exceeds ${maxBytes / (1024 * 1024)} MB limit." }
                        out.write(buf, 0, read)
                    }
                    out.toByteArray()
                } ?: error("Could not read selected file.")
                com.codegram.android.data.BrainBackupCodec.importJson(db, String(bytes, Charsets.UTF_8)).getOrThrow()
            }
            if (res.isSuccess) {
                val r = res.getOrThrow()
                app.notifyBrainUpdated()
                _uiState.update {
                    it.copy(
                        memoryBrainState = it.memoryBrainState.copy(
                            isBusy = false,
                            statusMessage = "Imported ${r.imported} new, updated ${r.merged}, skipped ${r.skippedDuplicates} duplicates.",
                            errorMessage = ""
                        )
                    )
                }
                refreshMemoryBrain(resetPage = true)
            } else {
                _uiState.update {
                    it.copy(
                        memoryBrainState = it.memoryBrainState.copy(
                            isBusy = false,
                            errorMessage = res.exceptionOrNull()?.message ?: "Import failed — nothing changed."
                        )
                    )
                }
            }
        }
    }

    // --- Real Skills Manager V2 (~/.codegram/skills/<id>/SKILL.md) ---

    private var pendingSkillCloneDir: java.io.File? = null
    private var pendingSkillCloneCommitSha: String = ""
    private var pendingSkillCloneQueue: ArrayDeque<Pair<com.codegram.android.data.DiscoveredSkillEntry, String>> = ArrayDeque()
    private val skillHttpClient: okhttp3.OkHttpClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    fun refreshSkills() {
        viewModelScope.launch(Dispatchers.IO) {
            val items = runCatching { app.skillsDiskManager.listSkills() }.getOrDefault(emptyList())
            val openId = _uiState.value.selectedSkillDetail?.id
            val updatedOpen = openId?.let { id -> items.firstOrNull { it.id == id } }
            _uiState.update { state ->
                state.copy(
                    skills = items,
                    selectedSkillDetail = updatedOpen
                )
            }
        }
    }

    fun toggleSkillEnabled(skillId: String, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            app.skillsDiskManager.setSkillEnabled(skillId, enabled)
            val items = app.skillsDiskManager.listSkills()
            _uiState.update { state ->
                state.copy(
                    skills = items,
                    selectedSkillDetail = state.selectedSkillDetail?.id?.let { id -> items.firstOrNull { it.id == id } }
                )
            }
        }
    }

    fun toggleSkillPinned(skillId: String, pinned: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            app.skillsDiskManager.setSkillPinned(skillId, pinned)
            val items = app.skillsDiskManager.listSkills()
            _uiState.update { state ->
                state.copy(
                    skills = items,
                    selectedSkillDetail = state.selectedSkillDetail?.id?.let { id -> items.firstOrNull { it.id == id } },
                    statusToast = if (pinned) "Skill pinned (always-on)" else "Skill unpinned"
                )
            }
        }
    }

    fun openSkillDetail(skill: com.codegram.android.data.SkillItem) {
        viewModelScope.launch(Dispatchers.IO) {
            val md = app.skillsDiskManager.readSkillMarkdown(skill.id)
            val bundle = app.skillsDiskManager.listBundleFiles(skill.id)
            _uiState.update { state ->
                state.copy(
                    selectedSkillDetail = skill,
                    selectedSkillMarkdown = md,
                    selectedSkillBundleFiles = bundle,
                    selectedSkillBundleContent = null,
                    skillUpdateStatus = null,
                    skillUpdateMessage = "",
                    skillUpdateRemoteMarkdown = null,
                    skillUpdateRemoteSha = "",
                    skillPreviewTitle = "${skill.name} (/${skill.id})",
                    skillPreviewContent = md
                )
            }
        }
    }

    fun closeSkillDetail() {
        _uiState.update { state ->
            state.copy(
                selectedSkillDetail = null,
                selectedSkillMarkdown = "",
                selectedSkillBundleFiles = emptyList(),
                selectedSkillBundleContent = null,
                skillUpdateStatus = null,
                skillUpdateMessage = "",
                skillUpdateRemoteMarkdown = null,
                skillUpdateRemoteSha = "",
                skillPreviewTitle = "",
                skillPreviewContent = ""
            )
        }
    }

    fun openSkillBundleFile(skillId: String, relativePath: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = app.skillsDiskManager.readBundleFile(skillId, relativePath)
            _uiState.update { state ->
                res.fold(
                    onSuccess = { text ->
                        state.copy(selectedSkillBundleContent = relativePath to text)
                    },
                    onFailure = { err ->
                        state.copy(skillsErrorMessage = err.message ?: "Failed to read bundle file.")
                    }
                )
            }
        }
    }

    fun closeSkillBundleFile() {
        _uiState.update { state -> state.copy(selectedSkillBundleContent = null) }
    }

    fun saveEditedSkillMarkdown(skillId: String, newMarkdown: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = app.skillsDiskManager.saveSkillMarkdown(skillId, newMarkdown)
            val items = app.skillsDiskManager.listSkills()
            _uiState.update { state ->
                res.fold(
                    onSuccess = { updated ->
                        state.copy(
                            skills = items,
                            selectedSkillDetail = updated,
                            selectedSkillMarkdown = newMarkdown,
                            skillsErrorMessage = "",
                            statusToast = "Saved /$skillId (marked locally edited)"
                        )
                    },
                    onFailure = { err ->
                        state.copy(skillsErrorMessage = err.message ?: "Failed to save SKILL.md.")
                    }
                )
            }
        }
    }

    fun createCustomSkill(slug: String, description: String, body: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val safeId = com.codegram.android.data.SkillsLogic.normalizeSkillId(slug)
            val existing = app.skillsDiskManager.listSkills().firstOrNull { it.id == safeId }
            if (existing != null) {
                val md = com.codegram.android.data.SkillsLogic.formatCustomSkillMarkdown(safeId, description, body)
                _uiState.update { state ->
                    state.copy(
                        pendingSkillConflict = com.codegram.android.data.SkillConflictCandidate(
                            incomingId = safeId,
                            incomingName = safeId,
                            existing = existing,
                            incomingMarkdown = md,
                            incomingHash = com.codegram.android.data.SkillHashUtil.sha256Text(md)
                        )
                    )
                }
                return@launch
            }
            val res = app.skillsDiskManager.createCustomSkill(safeId, description, body)
            val items = app.skillsDiskManager.listSkills()
            _uiState.update { state ->
                res.fold(
                    onSuccess = { id ->
                        state.copy(
                            skills = items,
                            skillsErrorMessage = "",
                            statusToast = "Created skill /$id"
                        )
                    },
                    onFailure = { err ->
                        state.copy(skillsErrorMessage = err.message ?: "Failed to create skill.")
                    }
                )
            }
        }
    }

    fun previewSkill(skill: com.codegram.android.data.SkillItem) {
        openSkillDetail(skill)
    }

    fun dismissSkillPreview() {
        closeSkillDetail()
    }

    fun deleteSkill(skillId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            app.skillsDiskManager.deleteSkill(skillId)
            val items = app.skillsDiskManager.listSkills()
            _uiState.update { state ->
                state.copy(
                    skills = items,
                    selectedSkillDetail = if (state.selectedSkillDetail?.id == skillId) null else state.selectedSkillDetail,
                    statusToast = "Skill deleted"
                )
            }
        }
    }

    fun importSkillZipFromUri(uri: Uri, displayName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { state -> state.copy(isSkillsBusy = true, skillsProgressText = "Validating ZIP...", skillsErrorMessage = "") }
            val res = runCatching {
                app.contentResolver.openInputStream(uri)?.use { stream ->
                    app.skillsDiskManager.importFromZipStream(stream, displayName).getOrThrow()
                } ?: error("Could not read selected ZIP file.")
            }
            val items = app.skillsDiskManager.listSkills()
            _uiState.update { state ->
                res.fold(
                    onSuccess = { ids ->
                        state.copy(
                            skills = items,
                            isSkillsBusy = false,
                            skillsProgressText = "",
                            skillsErrorMessage = "",
                            statusToast = "Installed ${ids.size} skill(s): ${ids.joinToString(", ")}"
                        )
                    },
                    onFailure = { err ->
                        state.copy(
                            skills = items,
                            isSkillsBusy = false,
                            skillsProgressText = "",
                            skillsErrorMessage = err.message ?: "Skill ZIP import failed."
                        )
                    }
                )
            }
        }
    }

    fun exportSkillsZipToUri(uri: Uri, skillIds: List<String>?) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { state -> state.copy(isSkillsBusy = true, skillsProgressText = "Exporting backup ZIP...", skillsErrorMessage = "") }
            val res = runCatching {
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    app.skillsDiskManager.exportSkillsZip(skillIds, out).getOrThrow()
                } ?: error("Could not open destination file.")
            }
            _uiState.update { state ->
                res.fold(
                    onSuccess = { count ->
                        state.copy(
                            isSkillsBusy = false,
                            skillsProgressText = "",
                            statusToast = "Exported $count skill(s)"
                        )
                    },
                    onFailure = { err ->
                        state.copy(
                            isSkillsBusy = false,
                            skillsProgressText = "",
                            skillsErrorMessage = err.message ?: "Export failed."
                        )
                    }
                )
            }
        }
    }

    fun importSkillFromGitHub(rawUrl: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { state ->
                state.copy(
                    isSkillsBusy = true,
                    skillsProgressText = "Validating GitHub URL...",
                    skillsErrorMessage = ""
                )
            }
            val targetRes = com.codegram.android.data.GitHubSkillUrlParser.parse(rawUrl)
            if (targetRes.isFailure) {
                _uiState.update { state ->
                    state.copy(
                        isSkillsBusy = false,
                        skillsProgressText = "",
                        skillsErrorMessage = targetRes.exceptionOrNull()?.message ?: "Invalid GitHub URL."
                    )
                }
                return@launch
            }
            when (val target = targetRes.getOrThrow()) {
                is com.codegram.android.data.GitHubSkillTarget.SingleFile -> importSingleGitHubSkillFile(target)
                is com.codegram.android.data.GitHubSkillTarget.Repo -> cloneAndScanGitHubSkillRepo(target)
            }
        }
    }

    private fun fetchBoundedGitHubText(rawUrl: String): Result<String> = runCatching {
        val req = okhttp3.Request.Builder()
            .url(rawUrl)
            .header("User-Agent", "CodeGram-Skills/2.2")
            .build()
        skillHttpClient.newCall(req).execute().use { resp ->
            require(resp.isSuccessful) { "GitHub returned HTTP ${resp.code}." }
            val body = resp.body ?: error("Empty response from GitHub.")
            val maxBytes = 2 * 1024 * 1024
            body.byteStream().use { inp ->
                val buf = ByteArray(8192)
                val out = java.io.ByteArrayOutputStream()
                var total = 0
                var n = inp.read(buf)
                while (n > 0) {
                    total += n
                    require(total <= maxBytes) { "SKILL.md exceeds 2 MB limit." }
                    out.write(buf, 0, n)
                    n = inp.read(buf)
                }
                String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8)
            }
        }
    }

    private fun importSingleGitHubSkillFile(target: com.codegram.android.data.GitHubSkillTarget.SingleFile) {
        _uiState.update { state -> state.copy(skillsProgressText = "Fetching ${target.filePath}...") }
        val fetchRes = fetchBoundedGitHubText(target.rawUrl)
        if (fetchRes.isFailure) {
            _uiState.update { state ->
                state.copy(
                    isSkillsBusy = false,
                    skillsProgressText = "",
                    skillsErrorMessage = fetchRes.exceptionOrNull()?.message ?: "Failed to fetch SKILL.md."
                )
            }
            return
        }
        val markdown = fetchRes.getOrThrow()
        val parentFolder = target.filePath.substringBeforeLast('/', "").substringAfterLast('/').ifBlank { target.repo }
        val slug = com.codegram.android.data.SkillsLogic.normalizeSkillId(parentFolder).ifBlank { "github-skill" }
        val report = com.codegram.android.data.SkillYamlValidator.validate(markdown, slug)
        val existing = app.skillsDiskManager.listSkills().firstOrNull { it.id == slug }
        if (existing != null) {
            _uiState.update { state ->
                state.copy(
                    isSkillsBusy = false,
                    skillsProgressText = "",
                    pendingSkillConflict = com.codegram.android.data.SkillConflictCandidate(
                        incomingId = slug,
                        incomingName = report.name,
                        existing = existing,
                        relativePath = target.filePath,
                        incomingMarkdown = markdown,
                        incomingHash = com.codegram.android.data.SkillHashUtil.sha256Text(markdown)
                    )
                )
            }
            pendingSingleImportMeta = Triple(target.displayUrl, target.ref, target.filePath)
            return
        }
        val res = app.skillsDiskManager.installSingleSkillMarkdown(
            targetId = slug,
            markdown = markdown,
            sourceUrl = target.displayUrl,
            sourceRef = target.ref,
            relativePath = target.filePath
        )
        val items = app.skillsDiskManager.listSkills()
        _uiState.update { state ->
            res.fold(
                onSuccess = { id ->
                    state.copy(
                        skills = items,
                        isSkillsBusy = false,
                        skillsProgressText = "",
                        skillsErrorMessage = "",
                        statusToast = "Installed skill /$id (single file)"
                    )
                },
                onFailure = { err ->
                    state.copy(
                        isSkillsBusy = false,
                        skillsProgressText = "",
                        skillsErrorMessage = err.message ?: "Skill install failed."
                    )
                }
            )
        }
    }

    private var pendingSingleImportMeta: Triple<String, String, String>? = null

    private fun cloneAndScanGitHubSkillRepo(repo: com.codegram.android.data.GitHubSkillTarget.Repo) {
        if (!app.prootLauncher.isRootfsReady()) {
            _uiState.update { state ->
                state.copy(
                    isSkillsBusy = false,
                    skillsProgressText = "",
                    skillsErrorMessage = "Linux runtime is not ready. Finish setup before cloning repositories."
                )
            }
            return
        }
        clearPendingSkillClone()
        val stageName = ".skill_clone_${System.currentTimeMillis()}"
        val guestStage = "/tmp/$stageName"
        val hostStage = java.io.File(app.prootLauncher.rootfsDir, "tmp/$stageName")
        hostStage.parentFile?.mkdirs()

        _uiState.update { state -> state.copy(skillsProgressText = "Shallow-cloning ${repo.owner}/${repo.repo}...") }
        val cloneRes = runCatching {
            val pb = app.prootLauncher.buildProcessBuilder(
                guestCommand = com.codegram.android.data.GitHubSkillUrlParser.buildShallowCloneCommand(repo, guestStage),
                guestCwd = "/root/workspace",
                extraEnv = com.codegram.android.data.GitHubSkillUrlParser.nonInteractiveGitEnv(),
                mergeStderr = true
            )
            val proc = pb.start()
            val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (!proc.waitFor(75L, java.util.concurrent.TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                error("Git clone timed out after 75s.")
            }
            if (proc.exitValue() != 0) {
                error("Git clone failed (exit ${proc.exitValue()}): ${out.take(360).trim()}")
            }
            val shaPb = app.prootLauncher.buildProcessBuilder(
                guestCommand = listOf("git", "-C", guestStage, "rev-parse", "HEAD"),
                guestCwd = "/root/workspace",
                mergeStderr = false
            )
            val shaProc = shaPb.start()
            val shaOut = shaProc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
            shaProc.waitFor(10L, java.util.concurrent.TimeUnit.SECONDS)
            shaOut.take(40)
        }
        if (cloneRes.isFailure) {
            runCatching { hostStage.deleteRecursively() }
            _uiState.update { state ->
                state.copy(
                    isSkillsBusy = false,
                    skillsProgressText = "",
                    skillsErrorMessage = cloneRes.exceptionOrNull()?.message ?: "Git clone failed."
                )
            }
            return
        }
        val commitSha = cloneRes.getOrDefault("")
        _uiState.update { state -> state.copy(skillsProgressText = "Indexing SKILL.md metadata...") }
        val scanRes = com.codegram.android.data.MultiSkillRepoScanner.scan(hostStage, repo.repo)
        if (scanRes.isFailure) {
            runCatching { hostStage.deleteRecursively() }
            _uiState.update { state ->
                state.copy(
                    isSkillsBusy = false,
                    skillsProgressText = "",
                    skillsErrorMessage = scanRes.exceptionOrNull()?.message ?: "Failed to scan repository."
                )
            }
            return
        }
        val found = scanRes.getOrThrow()
        if (found.isEmpty()) {
            runCatching { hostStage.deleteRecursively() }
            _uiState.update { state ->
                state.copy(
                    isSkillsBusy = false,
                    skillsProgressText = "",
                    skillsErrorMessage = "No valid SKILL.md found in ${repo.owner}/${repo.repo}."
                )
            }
            return
        }
        pendingSkillCloneDir = hostStage
        pendingSkillCloneCommitSha = commitSha
        _uiState.update { state ->
            state.copy(
                isSkillsBusy = false,
                skillsProgressText = "",
                pendingRepoSkillPicker = repo.displayUrl to found
            )
        }
    }

    fun cancelRepoSkillPicker() {
        viewModelScope.launch(Dispatchers.IO) {
            clearPendingSkillClone()
            _uiState.update { state -> state.copy(pendingRepoSkillPicker = null, skillsProgressText = "") }
        }
    }

    fun confirmInstallSelectedRepoSkills(selectedIds: Set<String>) {
        val picker = _uiState.value.pendingRepoSkillPicker ?: return
        val cloneDir = pendingSkillCloneDir ?: return
        val (repoUrl, allEntries) = picker
        val chosen = allEntries.filter { it.suggestedId in selectedIds }
        if (chosen.isEmpty()) {
            _uiState.update { state -> state.copy(skillsErrorMessage = "Select at least one skill to install.") }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { state ->
                state.copy(
                    pendingRepoSkillPicker = null,
                    isSkillsBusy = true,
                    skillsProgressText = "Installing ${chosen.size} skill(s)..."
                )
            }
            pendingSkillCloneQueue = ArrayDeque(chosen.map { it to repoUrl })
            drainSkillCloneQueue(cloneDir)
        }
    }

    private fun drainSkillCloneQueue(cloneDir: java.io.File) {
        var installedCount = 0
        while (pendingSkillCloneQueue.isNotEmpty()) {
            val (entry, repoUrl) = pendingSkillCloneQueue.removeFirst()
            val existing = app.skillsDiskManager.listSkills().firstOrNull { it.id == entry.suggestedId }
            if (existing != null) {
                // Pause queue and ask user Skip / Replace / Rename.
                _uiState.update { state ->
                    state.copy(
                        isSkillsBusy = false,
                        skillsProgressText = "",
                        skills = app.skillsDiskManager.listSkills(),
                        pendingSkillConflict = com.codegram.android.data.SkillConflictCandidate(
                            incomingId = entry.suggestedId,
                            incomingName = entry.name,
                            existing = existing,
                            relativePath = entry.relativePath,
                            incomingHash = entry.contentHash
                        )
                    )
                }
                pendingConflictEntry = entry to repoUrl
                return
            }
            val res = app.skillsDiskManager.installFromCloneEntry(
                stagingRepoDir = cloneDir,
                entry = entry,
                targetId = entry.suggestedId,
                repoUrl = repoUrl,
                commitSha = pendingSkillCloneCommitSha
            )
            if (res.isSuccess) installedCount++
        }
        clearPendingSkillClone()
        val items = app.skillsDiskManager.listSkills()
        _uiState.update { state ->
            state.copy(
                skills = items,
                isSkillsBusy = false,
                skillsProgressText = "",
                statusToast = if (installedCount > 0) "Installed $installedCount skill(s)" else "Done"
            )
        }
    }

    private var pendingConflictEntry: Pair<com.codegram.android.data.DiscoveredSkillEntry, String>? = null

    fun resolveSkillConflict(action: com.codegram.android.data.SkillConflictAction, renameTo: String = "") {
        val conflict = _uiState.value.pendingSkillConflict ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val existingIds = app.skillsDiskManager.listSkills().map { it.id }.toSet()
            val targetId = when (action) {
                com.codegram.android.data.SkillConflictAction.SKIP -> null
                com.codegram.android.data.SkillConflictAction.REPLACE -> conflict.incomingId
                com.codegram.android.data.SkillConflictAction.RENAME -> {
                    val norm = com.codegram.android.data.SkillsLogic.normalizeSkillId(renameTo)
                    if (norm.isNotEmpty() && norm !in existingIds) norm
                    else com.codegram.android.data.SkillConflictResolver.findUniqueSlug(conflict.incomingId, existingIds)
                }
            }
            val cloneDir = pendingSkillCloneDir
            val entryPair = pendingConflictEntry
            val singleMeta = pendingSingleImportMeta
            pendingConflictEntry = null
            pendingSingleImportMeta = null

            if (targetId != null) {
                when {
                    cloneDir != null && entryPair != null -> {
                        app.skillsDiskManager.installFromCloneEntry(
                            stagingRepoDir = cloneDir,
                            entry = entryPair.first,
                            targetId = targetId,
                            repoUrl = entryPair.second,
                            commitSha = pendingSkillCloneCommitSha
                        )
                    }
                    conflict.incomingMarkdown.isNotEmpty() && singleMeta != null -> {
                        app.skillsDiskManager.installSingleSkillMarkdown(
                            targetId = targetId,
                            markdown = conflict.incomingMarkdown,
                            sourceUrl = singleMeta.first,
                            sourceRef = singleMeta.second,
                            relativePath = singleMeta.third
                        )
                    }
                    conflict.incomingMarkdown.isNotEmpty() -> {
                        val parsed = com.codegram.android.data.SkillYamlValidator.validate(conflict.incomingMarkdown, targetId)
                        app.skillsDiskManager.createCustomSkill(targetId, parsed.description, conflict.incomingMarkdown.substringAfter("\n---\n", conflict.incomingMarkdown))
                    }
                }
            }

            _uiState.update { state -> state.copy(pendingSkillConflict = null) }
            if (cloneDir != null && pendingSkillCloneQueue.isNotEmpty()) {
                _uiState.update { state -> state.copy(isSkillsBusy = true, skillsProgressText = "Continuing skill install...") }
                drainSkillCloneQueue(cloneDir)
            } else {
                if (cloneDir != null) clearPendingSkillClone()
                val items = app.skillsDiskManager.listSkills()
                _uiState.update { state ->
                    state.copy(
                        skills = items,
                        isSkillsBusy = false,
                        skillsProgressText = "",
                        statusToast = when (action) {
                            com.codegram.android.data.SkillConflictAction.SKIP -> "Skipped /${conflict.incomingId}"
                            com.codegram.android.data.SkillConflictAction.REPLACE -> "Replaced /$targetId"
                            com.codegram.android.data.SkillConflictAction.RENAME -> "Saved as /$targetId"
                        }
                    )
                }
            }
        }
    }

    fun checkSkillForUpdate(skill: com.codegram.android.data.SkillItem) {
        viewModelScope.launch(Dispatchers.IO) {
            if (skill.sourceUrl.isBlank()) {
                _uiState.update { state ->
                    state.copy(
                        skillUpdateStatus = com.codegram.android.data.SkillUpdateStatus.UNKNOWN,
                        skillUpdateMessage = "No GitHub source URL recorded for this skill."
                    )
                }
                return@launch
            }
            _uiState.update { state ->
                state.copy(isSkillsBusy = true, skillsProgressText = "Checking remote update...", skillUpdateMessage = "")
            }
            val parsed = com.codegram.android.data.GitHubSkillUrlParser.parse(skill.sourceUrl)
            if (parsed.isFailure) {
                _uiState.update { state ->
                    state.copy(
                        isSkillsBusy = false,
                        skillsProgressText = "",
                        skillUpdateStatus = com.codegram.android.data.SkillUpdateStatus.UNKNOWN,
                        skillUpdateMessage = "Invalid stored source URL."
                    )
                }
                return@launch
            }
            val rawUrl = when (val t = parsed.getOrThrow()) {
                is com.codegram.android.data.GitHubSkillTarget.SingleFile -> t.rawUrl
                is com.codegram.android.data.GitHubSkillTarget.Repo -> {
                    val rel = skill.relativePath.ifBlank { "SKILL.md" }
                    "https://raw.githubusercontent.com/${t.owner}/${t.repo}/HEAD/$rel"
                }
            }
            val remoteRes = fetchBoundedGitHubText(rawUrl)
            val remoteSha = runCatching {
                val t = parsed.getOrThrow()
                if (t is com.codegram.android.data.GitHubSkillTarget.Repo && app.prootLauncher.isRootfsReady()) {
                    val pb = app.prootLauncher.buildProcessBuilder(
                        guestCommand = listOf("git", "ls-remote", t.canonicalCloneUrl, "HEAD"),
                        guestCwd = "/root/workspace",
                        extraEnv = com.codegram.android.data.GitHubSkillUrlParser.nonInteractiveGitEnv(),
                        mergeStderr = false
                    )
                    val p = pb.start()
                    val out = p.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
                    p.waitFor(10L, java.util.concurrent.TimeUnit.SECONDS)
                    out.substringBefore('\t').take(40)
                } else ""
            }.getOrDefault("")
            val remoteMd = remoteRes.getOrNull().orEmpty()
            val remoteHash = if (remoteMd.isNotEmpty()) com.codegram.android.data.SkillHashUtil.sha256Text(remoteMd) else ""
            val status = com.codegram.android.data.SkillConflictResolver.evaluateUpdate(skill, remoteSha, remoteHash)
            val msg = when (status) {
                com.codegram.android.data.SkillUpdateStatus.UP_TO_DATE -> "Up to date with remote GitHub source."
                com.codegram.android.data.SkillUpdateStatus.UPDATE_AVAILABLE -> "Update available from GitHub."
                com.codegram.android.data.SkillUpdateStatus.LOCAL_EDITS_WITH_UPDATE -> "Remote update available — local edits detected (replace will overwrite them)."
                com.codegram.android.data.SkillUpdateStatus.UNKNOWN -> remoteRes.exceptionOrNull()?.message ?: "Could not reach remote source."
            }
            _uiState.update { state ->
                state.copy(
                    isSkillsBusy = false,
                    skillsProgressText = "",
                    skillUpdateStatus = status,
                    skillUpdateMessage = msg,
                    skillUpdateRemoteMarkdown = remoteMd.takeIf { it.isNotEmpty() },
                    skillUpdateRemoteSha = remoteSha
                )
            }
        }
    }

    fun applySkillRemoteUpdate(skill: com.codegram.android.data.SkillItem) {
        val remoteMd = _uiState.value.skillUpdateRemoteMarkdown ?: return
        val remoteSha = _uiState.value.skillUpdateRemoteSha.ifBlank { skill.sourceRef }
        viewModelScope.launch(Dispatchers.IO) {
            app.skillsDiskManager.installSingleSkillMarkdown(
                targetId = skill.id,
                markdown = remoteMd,
                sourceUrl = skill.sourceUrl,
                sourceRef = remoteSha,
                relativePath = skill.relativePath
            )
            val items = app.skillsDiskManager.listSkills()
            val updated = items.firstOrNull { it.id == skill.id }
            _uiState.update { state ->
                state.copy(
                    skills = items,
                    selectedSkillDetail = updated,
                    selectedSkillMarkdown = remoteMd,
                    skillUpdateStatus = com.codegram.android.data.SkillUpdateStatus.UP_TO_DATE,
                    skillUpdateMessage = "Updated to latest remote version.",
                    skillUpdateRemoteMarkdown = null,
                    statusToast = "Updated /${skill.id}"
                )
            }
        }
    }

    private fun clearPendingSkillClone() {
        val dir = pendingSkillCloneDir
        pendingSkillCloneDir = null
        pendingSkillCloneCommitSha = ""
        pendingSkillCloneQueue.clear()
        pendingConflictEntry = null
        if (dir != null) runCatching { dir.deleteRecursively() }
    }

    // --- Real Zero-Port stdio MCP Plugins Manager V2 (~/.codegram/plugins/) ---

    private var pendingGitHubStagingDir: java.io.File? = null
    private val activePluginHealthProcs = java.util.concurrent.ConcurrentHashMap<String, Process>()
    private val presetInstallJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val presetInstallTokens = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val presetDownloadCalls = java.util.concurrent.ConcurrentHashMap<String, okhttp3.Call>()
    private val presetActiveProcs = java.util.concurrent.ConcurrentHashMap<String, Process>()
    private val presetActiveRunMarkers = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val runtimeHttpClient: okhttp3.OkHttpClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun refreshInstalledPlugins() {
        viewModelScope.launch(Dispatchers.IO) {
            app.pluginsDiskManager.syncEnabledStdioConfig()
            val list = runCatching { app.pluginsDiskManager.listPlugins() }.getOrDefault(emptyList())
            val skills = runCatching { app.skillsDiskManager.listSkills() }.getOrDefault(emptyList())
            _uiState.update { state -> state.copy(installedPlugins = list, skills = skills) }
        }
    }

    fun refreshPluginRuntime() {
        viewModelScope.launch(Dispatchers.IO) {
            val info = probeRuntimeSync()
            _uiState.update { state -> state.copy(pluginRuntimeInfo = info) }
        }
    }

    private fun probeRuntimeSync(): com.codegram.android.data.RuntimeToolchainInfo {
        if (!app.prootLauncher.isRootfsReady()) {
            return com.codegram.android.data.RuntimeToolchainInfo(probed = true)
        }
        app.prootLauncher.ensureBridgeAssets()
        return runCatching {
            val pb = app.prootLauncher.buildProcessBuilder(
                guestCommand = listOf("python3", "/opt/codegram/plugin_mcp_supervisor.py", "--probe-runtime"),
                guestCwd = "/root/workspace",
                mergeStderr = false
            )
            val proc = pb.start()
            val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            proc.waitFor(8L, java.util.concurrent.TimeUnit.SECONDS)
            if (proc.isAlive) proc.destroyForcibly()
            val o = org.json.JSONObject(out.trim().lineSequence().lastOrNull().orEmpty())
            com.codegram.android.data.RuntimeToolchainInfo(
                nodeVersion = o.optString("node_version", ""),
                pythonVersion = o.optString("python_version", ""),
                hasNpx = o.optBoolean("has_npx", false),
                hasUvx = o.optBoolean("has_uvx", false),
                probed = true,
                isolatedNode24Version = o.optString("isolated_node24_version", ""),
                hasIsolatedUvx = o.optBoolean("has_isolated_uvx", false),
                hasFirebaseCached = o.optBoolean("has_firebase_cached", false),
                firebaseCachedJs = o.optString("firebase_cached_js", ""),
                hasMemoryCached = o.optBoolean("has_memory_cached", false),
                memoryCachedJs = o.optString("memory_cached_js", "")
            )
        }.getOrElse {
            com.codegram.android.data.RuntimeToolchainInfo(probed = true)
        }
    }

    fun toggleInstalledPlugin(pluginId: String, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val target = app.pluginsDiskManager.listPlugins().firstOrNull { it.manifest.id == pluginId }
            if (enabled && target != null) {
                if (target.manualReviewRequired) {
                    _uiState.update {
                        it.copy(pluginsErrorMessage = "$pluginId requires manual review and cannot be auto-enabled.")
                    }
                    return@launch
                }
                if (target.healthStatus == "blocked_port") {
                    _uiState.update {
                        it.copy(pluginsErrorMessage = "$pluginId was blocked for opening a listening TCP port.")
                    }
                    return@launch
                }
            }
            app.pluginsDiskManager.setPluginEnabled(pluginId, enabled)
            val list = app.pluginsDiskManager.listPlugins()
            _uiState.update {
                it.copy(
                    installedPlugins = list,
                    pluginsErrorMessage = "",
                    statusToast = if (enabled) "Plugin enabled (active on matching turns)" else "Plugin disabled (0 idle plugin processes)"
                )
            }
        }
    }

    fun setInstalledPluginScope(pluginId: String, chatEnabled: Boolean, taskEnabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            app.pluginsDiskManager.setPluginScope(pluginId, chatEnabled, taskEnabled)
            val list = app.pluginsDiskManager.listPlugins()
            _uiState.update { it.copy(installedPlugins = list) }
        }
    }

    fun savePluginSecret(pluginId: String, key: String, value: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = app.pluginSecretStore.upsertSecret(pluginId, key, value)
            val list = app.pluginsDiskManager.listPlugins()
            _uiState.update { state ->
                res.fold(
                    onSuccess = {
                        state.copy(
                            installedPlugins = list,
                            pluginsErrorMessage = "",
                            statusToast = "Encrypted secret saved (${key.trim()})"
                        )
                    },
                    onFailure = { err ->
                        state.copy(pluginsErrorMessage = err.message ?: "Failed to save secret.")
                    }
                )
            }
        }
    }

    fun removePluginSecret(pluginId: String, key: String) {
        viewModelScope.launch(Dispatchers.IO) {
            app.pluginSecretStore.removeSecret(pluginId, key)
            val list = app.pluginsDiskManager.listPlugins()
            _uiState.update { it.copy(installedPlugins = list, statusToast = "Secret removed ($key)") }
        }
    }

    private fun setPresetState(presetId: String, newState: com.codegram.android.data.PresetInstallState) {
        _uiState.update { state ->
            val prev = state.presetInstallStates[presetId]
            val prevLogs = when (prev) {
                is com.codegram.android.data.PresetInstallState.Installing -> prev.logLines
                is com.codegram.android.data.PresetInstallState.Failed -> prev.logLines
                else -> emptyList()
            }
            val merged = when (newState) {
                is com.codegram.android.data.PresetInstallState.Installing ->
                    if (newState.logLines.isEmpty() && prevLogs.isNotEmpty()) newState.copy(logLines = prevLogs) else newState
                is com.codegram.android.data.PresetInstallState.Failed ->
                    if (newState.logLines.isEmpty() && prevLogs.isNotEmpty()) newState.copy(logLines = prevLogs) else newState
                else -> newState
            }
            state.copy(presetInstallStates = state.presetInstallStates + (presetId to merged))
        }
    }

    private fun setPresetStateFor(presetId: String, token: Long, newState: com.codegram.android.data.PresetInstallState) {
        if (presetInstallTokens[presetId] != token) return
        setPresetState(presetId, newState)
    }

    fun cancelPresetInstall(presetId: String) {
        // Invalidate the active install generation and cancel any in-flight HTTP download.
        presetInstallTokens.remove(presetId)
        presetDownloadCalls.remove(presetId)?.cancel()
        // Genuinely terminate the whole PRoot child process tree (npm/node/uvx), not just UI.
        val proc = presetActiveProcs.remove(presetId)
        val marker = presetActiveRunMarkers.remove(presetId)
        app.prootLauncher.killProcessTree(proc, marker)
        presetInstallJobs[presetId]?.cancel()
        setPresetState(presetId, com.codegram.android.data.PresetInstallState.Idle)
        _uiState.update { state -> state.copy(statusToast = "Install cancelled") }
    }

    fun launchFirebaseLoginInTerminal() {
        val cmd = com.codegram.android.data.IsolatedRuntimes.buildFirebaseLoginCommand(app.prootLauncher.rootfsDir)
        app.openTerminalAndRunCommand(cmd)
        navigateTo(AppScreen.TERMINAL)
    }

    private fun fetchSmallHttpsText(url: String, presetId: String): String {
        require(com.codegram.android.data.IsolatedRuntimes.isApprovedDownloadUrl(url)) {
            "Blocked unapproved download host."
        }
        val req = okhttp3.Request.Builder().url(url).header("User-Agent", "CodeGram-Plugins/2.2").build()
        val call = runtimeHttpClient.newCall(req)
        presetDownloadCalls[presetId] = call
        try {
            call.execute().use { resp ->
                require(resp.isSuccessful) { "HTTP ${resp.code} downloading checksum." }
                return resp.body?.string().orEmpty()
            }
        } finally {
            presetDownloadCalls.remove(presetId, call)
        }
    }

    private fun appendSystemLog(logs: MutableList<String>, text: String) {
        synchronized(logs) {
            com.codegram.android.data.PresetInstallLogic.appendLogLine(logs, "[codegram] $text")
        }
    }

    private fun snapshotLogs(logs: MutableList<String>): List<String> =
        synchronized(logs) { com.codegram.android.data.PresetInstallLogic.tailLogs(logs) }

    private fun downloadVerifiedArchive(
        presetId: String,
        label: String,
        tarballUrl: String,
        checksumUrl: String,
        archiveName: String,
        destFile: java.io.File,
        token: Long,
        logs: MutableList<String>
    ) {
        require(com.codegram.android.data.IsolatedRuntimes.isApprovedDownloadUrl(tarballUrl)) {
            "Blocked unapproved download host."
        }
        appendSystemLog(logs, "Fetching $label checksum...")
        setPresetStateFor(
            presetId,
            token,
            com.codegram.android.data.PresetInstallTransitions.installing(
                "Fetching $label checksum...",
                snapshotLogs(logs)
            )
        )
        val checksumText = fetchSmallHttpsText(checksumUrl, presetId)
        val expectedSha = com.codegram.android.data.IsolatedRuntimes
            .parseExpectedSha256(checksumText, archiveName)
            .getOrThrow()

        val req = okhttp3.Request.Builder().url(tarballUrl).header("User-Agent", "CodeGram-Plugins/2.2").build()
        val call = runtimeHttpClient.newCall(req)
        presetDownloadCalls[presetId] = call
        try {
            destFile.parentFile?.mkdirs()
            destFile.delete()
            call.execute().use { resp ->
                require(resp.isSuccessful) { "HTTP ${resp.code} downloading $label." }
                val body = resp.body ?: error("Empty download response for $label.")
                val total = body.contentLength()
                val md = java.security.MessageDigest.getInstance("SHA-256")
                var received = 0L
                var lastReportMs = 0L
                body.byteStream().use { inp ->
                    destFile.outputStream().use { out ->
                        val buf = ByteArray(16 * 1024)
                        var n = inp.read(buf)
                        while (n > 0) {
                            if (presetInstallTokens[presetId] != token || presetInstallJobs[presetId]?.isActive == false) {
                                throw java.util.concurrent.CancellationException("Cancelled")
                            }
                            out.write(buf, 0, n)
                            md.update(buf, 0, n)
                            received += n
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 200L) {
                                lastReportMs = now
                                val mbDone = "%.1f".format(received / (1024.0 * 1024.0))
                                val pct = if (total > 0L) ((received * 100L) / total).toInt().coerceIn(0, 100) else null
                                val txt = if (total > 0L) {
                                    "Downloading $label ($mbDone / ${"%.1f".format(total / (1024.0 * 1024.0))} MB)..."
                                } else {
                                    "Downloading $label ($mbDone MB)..."
                                }
                                setPresetStateFor(
                                    presetId,
                                    token,
                                    com.codegram.android.data.PresetInstallTransitions.installing(txt, snapshotLogs(logs), pct)
                                )
                            }
                            n = inp.read(buf)
                        }
                    }
                }
                appendSystemLog(logs, "Verifying $label SHA-256...")
                setPresetStateFor(
                    presetId,
                    token,
                    com.codegram.android.data.PresetInstallTransitions.installing(
                        "Verifying $label SHA-256...",
                        snapshotLogs(logs)
                    )
                )
                val actualSha = md.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    destFile.delete()
                    error("SHA-256 verification failed for $label.")
                }
            }
        } catch (e: Exception) {
            destFile.delete()
            throw e
        } finally {
            presetDownloadCalls.remove(presetId, call)
        }
    }

    /**
     * Runs a PRoot command with live stdout+stderr line capture, ANSI/spinner cleanup,
     * phase updates, overall + stall timeouts, and true process-tree cancellation.
     */
    private fun runPresetGuestProcess(
        presetId: String,
        command: List<String>,
        timeoutSeconds: Long,
        extraEnv: Map<String, String> = emptyMap(),
        progressLabel: String,
        idleTimeoutSeconds: Long = 120L,
        token: Long,
        logs: MutableList<String>
    ): String {
        val runMarker = "cginstall-${presetId}-${System.nanoTime()}"
        val mergedEnv = com.codegram.android.data.IsolatedRuntimes.buildSharedInstallEnv() +
            extraEnv +
            mapOf(com.codegram.android.data.IsolatedRuntimes.INSTALL_RUN_MARKER_ENV to runMarker)
        appendSystemLog(logs, "\$ ${command.joinToString(" ")}")
        setPresetStateFor(
            presetId,
            token,
            com.codegram.android.data.PresetInstallTransitions.installing(progressLabel, snapshotLogs(logs))
        )
        val lastUiMs = java.util.concurrent.atomic.AtomicLong(0L)
        val currentPhase = java.util.concurrent.atomic.AtomicReference(progressLabel)
        val startedProc = java.util.concurrent.atomic.AtomicReference<Process?>(null)

        fun flushUi(force: Boolean) {
            val now = System.currentTimeMillis()
            if (!force && now - lastUiMs.get() < 120L) return
            lastUiMs.set(now)
            setPresetStateFor(
                presetId,
                token,
                com.codegram.android.data.PresetInstallTransitions.installing(
                    currentPhase.get(),
                    snapshotLogs(logs)
                )
            )
        }

        try {
            val result = com.codegram.android.data.PresetInstallLogic.runProcess(
                startProcess = {
                    app.prootLauncher.buildProcessBuilder(
                        guestCommand = command,
                        guestCwd = "/root/workspace",
                        extraEnv = mergedEnv,
                        mergeStderr = false
                    ).start()
                },
                timeoutMs = timeoutSeconds * 1000L,
                idleTimeoutMs = idleTimeoutSeconds * 1000L,
                killProcessTree = { proc -> app.prootLauncher.killProcessTree(proc, runMarker) },
                onProcessStarted = { proc ->
                    startedProc.set(proc)
                    presetActiveProcs[presetId] = proc
                    presetActiveRunMarkers[presetId] = runMarker
                },
                isCancelled = {
                    presetInstallTokens[presetId] != token ||
                        presetInstallJobs[presetId]?.isActive == false
                },
                onLine = { line ->
                    synchronized(logs) {
                        com.codegram.android.data.PresetInstallLogic.appendLogLine(logs, line)
                    }
                    val mapped =
                        com.codegram.android.data.PresetInstallLogic.phaseForLogLine(line, currentPhase.get())
                    if (mapped != currentPhase.get()) {
                        currentPhase.set(mapped)
                        flushUi(true)
                    } else {
                        flushUi(false)
                    }
                }
            )
            if (result.cancelled || presetInstallTokens[presetId] != token) {
                throw kotlinx.coroutines.CancellationException("Install cancelled")
            }
            if (result.stalled) {
                val msg = "Install stalled for ${idleTimeoutSeconds}s with no output. Tap Retry."
                appendSystemLog(logs, msg)
                throw IllegalStateException(msg)
            }
            if (result.timedOut) {
                val msg = "Install timed out after ${timeoutSeconds}s. Tap Retry."
                appendSystemLog(logs, msg)
                throw IllegalStateException(msg)
            }
            if (result.exitCode != 0) {
                val logged = snapshotLogs(logs)
                val concise = com.codegram.android.data.PresetInstallLogic.conciseErrorMessage(
                    explicitError = null,
                    logLines = logged,
                    exitCode = result.exitCode,
                    fallback = "${command.firstOrNull() ?: "Command"} failed (exit ${result.exitCode})."
                )
                appendSystemLog(logs, "Exit code ${result.exitCode}: $concise")
                throw IllegalStateException(concise)
            }
            flushUi(true)
            return result.lines.joinToString("\n")
        } finally {
            runCatching { app.prootLauncher.killProcessTree(startedProc.get(), runMarker) }
            startedProc.get()?.let { proc -> presetActiveProcs.remove(presetId, proc) }
            presetActiveRunMarkers.remove(presetId, runMarker)
        }
    }

    private fun verifyFirebaseMcpPreset(
        presetId: String,
        jsPath: String,
        preset: com.codegram.android.data.OfficialPluginPreset,
        token: Long,
        logs: MutableList<String>
    ) {
        val runMarker = "cgverify-${preset.id}-${System.nanoTime()}"
        val mergedEnv = com.codegram.android.data.IsolatedRuntimes.buildSharedInstallEnv() +
            mapOf(com.codegram.android.data.IsolatedRuntimes.INSTALL_RUN_MARKER_ENV to runMarker)
        appendSystemLog(logs, "Verifying MCP initialize (id=1) + tools/list (id=2)...")
        setPresetStateFor(
            presetId,
            token,
            com.codegram.android.data.PresetInstallTransitions.installing(
                com.codegram.android.data.PresetInstallLogic.PHASE_VERIFY_MCP,
                snapshotLogs(logs)
            )
        )
        val pb = app.prootLauncher.buildProcessBuilder(
            guestCommand = listOf("python3", "/opt/codegram/plugin_mcp_supervisor.py", "--run"),
            guestCwd = "/root/workspace",
            extraEnv = mergedEnv,
            mergeStderr = false
        )
        val proc = pb.start()
        presetActiveProcs[presetId] = proc
        presetActiveRunMarkers[presetId] = runMarker
        try {
            val childEnv = mapOf(
                "HOME" to "/root",
                "XDG_CONFIG_HOME" to "/root/.config",
                "UV_CACHE_DIR" to com.codegram.android.data.IsolatedRuntimes.UV_CACHE_GUEST_DIR,
                "npm_config_cache" to com.codegram.android.data.IsolatedRuntimes.NPM_CACHE_GUEST_DIR
            )
            val launchObj = org.json.JSONObject()
                .put("command", "node")
                .put(
                    "args",
                    org.json.JSONArray(
                        listOf(jsPath, "mcp", "--only", "auth,firestore,database,crashlytics")
                    )
                )
                .put("cwd", "/root/workspace")
                .put("env", org.json.JSONObject(childEnv as Map<*, *>))
            proc.outputStream.write((launchObj.toString() + "\n").toByteArray(Charsets.UTF_8))
            proc.outputStream.flush()
            val result = com.codegram.android.data.PresetInstallLogic.verifyMcpInitializeAndToolsList(
                stdout = proc.inputStream,
                stdin = proc.outputStream,
                stderr = proc.errorStream,
                onLogLine = { line ->
                    synchronized(logs) {
                        com.codegram.android.data.PresetInstallLogic.appendLogLine(logs, line)
                    }
                    setPresetStateFor(
                        presetId,
                        token,
                        com.codegram.android.data.PresetInstallTransitions.installing(
                            com.codegram.android.data.PresetInstallLogic.PHASE_VERIFY_MCP,
                            snapshotLogs(logs)
                        )
                    )
                },
                responseTimeoutMs = 120_000L,
                totalTimeoutMs = 240_000L,
                cancelCheck = {
                    presetInstallTokens[presetId] != token ||
                        presetInstallJobs[presetId]?.isActive == false
                }
            )
            if (!result.ok) {
                val msg = "MCP verification failed: ${result.errorMessage}"
                appendSystemLog(logs, msg)
                throw IllegalStateException(msg)
            }
            appendSystemLog(
                logs,
                "MCP verified: server=${result.serverName} version=${result.serverVersion} " +
                    "protocol=${result.protocolVersion} tools=${result.toolCount} " +
                    "(initialize id=1, tools/list id=2)"
            )
            setPresetStateFor(
                presetId,
                token,
                com.codegram.android.data.PresetInstallTransitions.installing(
                    com.codegram.android.data.PresetInstallLogic.PHASE_VERIFY_MCP,
                    snapshotLogs(logs)
                )
            )
        } finally {
            runCatching { proc.outputStream.close() }
            app.prootLauncher.killProcessTree(proc, runMarker)
            presetActiveProcs.remove(presetId, proc)
            presetActiveRunMarkers.remove(presetId, runMarker)
        }
    }

    fun installOfficialPreset(preset: com.codegram.android.data.OfficialPluginPreset) {
        if (presetInstallJobs[preset.id]?.isActive == true) return
        val token = System.nanoTime()
        presetInstallTokens[preset.id] = token
        val logs: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf<String>())
        fun stateFor(next: com.codegram.android.data.PresetInstallState) =
            setPresetStateFor(preset.id, token, next)
        val job = viewModelScope.launch(Dispatchers.IO) {
            val selfJob = coroutineContext[Job]
            try {
                if (!app.prootLauncher.isRootfsReady()) {
                    stateFor(com.codegram.android.data.PresetInstallState.Failed("Linux runtime is not ready."))
                    return@launch
                }
                app.prootLauncher.ensureBridgeAssets()
                com.codegram.android.data.IsolatedRuntimes.ensureInstallCacheDirs(app.prootLauncher.rootfsDir)
                _uiState.update { state -> state.copy(pluginsErrorMessage = "") }
                appendSystemLog(logs, "Preparing ${preset.name} v${preset.pinnedVersion}...")
                stateFor(
                    com.codegram.android.data.PresetInstallTransitions.installing(
                        "Preparing ${preset.name}...",
                        snapshotLogs(logs)
                    )
                )
                val configuredPreset = when (preset.id) {
                    "firebase-mcp" -> {
                        val pkgLabel = com.codegram.android.data.IsolatedRuntimes.compactPackageLabel(preset.packageName)
                        val rtDir = com.codegram.android.data.IsolatedRuntimes.FIREBASE_RUNTIME_GUEST_DIR
                        java.io.File(app.prootLauncher.rootfsDir, rtDir.removePrefix("/")).mkdirs()
                        runPresetGuestProcess(
                            presetId = preset.id,
                            command = com.codegram.android.data.IsolatedRuntimes.buildNpmInstallCommand(
                                npmCmd = "npm",
                                prefixGuestDir = rtDir,
                                packageSpec = "firebase-tools@${preset.pinnedVersion}"
                            ),
                            timeoutSeconds = 900L,
                            idleTimeoutSeconds = 180L,
                            progressLabel = "Installing $pkgLabel@${preset.pinnedVersion}...",
                            token = token,
                            logs = logs
                        )
                        val jsPath = com.codegram.android.data.IsolatedRuntimes
                            .findCachedFirebaseJsGuestPath(app.prootLauncher.rootfsDir)
                            ?: error("Installed firebase-tools binary entrypoint not found.")
                        com.codegram.android.data.IsolatedRuntimes.writeFirebaseWrapper(
                            app.prootLauncher.rootfsDir,
                            jsPath
                        )
                        appendSystemLog(
                            logs,
                            "Created executable wrapper ${com.codegram.android.data.IsolatedRuntimes.FIREBASE_WRAPPER_GUEST_PATH} -> $jsPath"
                        )
                        appendSystemLog(logs, "Verifying firebase-tools@${preset.pinnedVersion} --version via PATH...")
                        stateFor(
                            com.codegram.android.data.PresetInstallTransitions.installing(
                                "Verifying firebase-tools@${preset.pinnedVersion}...",
                                snapshotLogs(logs)
                            )
                        )
                        val versionOutput = runPresetGuestProcess(
                            presetId = preset.id,
                            command = listOf("firebase", "--version"),
                            timeoutSeconds = 90L,
                            idleTimeoutSeconds = 60L,
                            progressLabel = "Verifying firebase-tools@${preset.pinnedVersion}...",
                            token = token,
                            logs = logs
                        )
                        if (!versionOutput.contains(preset.pinnedVersion)) {
                            error("firebase-tools version check failed: expected ${preset.pinnedVersion}.")
                        }
                        verifyFirebaseMcpPreset(preset.id, jsPath, preset, token, logs)
                        preset.copy(
                            command = "node",
                            args = listOf(jsPath, "mcp", "--only", "auth,firestore,database,crashlytics")
                        )
                    }
                    "mcp-server-fetch" -> {
                        val info = probeRuntimeSync()
                        val hasSysUvx = info.hasUvx
                        val hasIsoUvx = com.codegram.android.data.IsolatedRuntimes.hasIsolatedUvx(app.prootLauncher.rootfsDir)
                        if (!hasSysUvx && !hasIsoUvx) {
                            val stageHost = java.io.File(
                                app.prootLauncher.rootfsDir,
                                "tmp/${com.codegram.android.data.IsolatedRuntimes.UV_ARCHIVE_NAME}"
                            )
                            val stageGuest = "/tmp/${com.codegram.android.data.IsolatedRuntimes.UV_ARCHIVE_NAME}"
                            try {
                                downloadVerifiedArchive(
                                    presetId = preset.id,
                                    label = "Astral uv ${com.codegram.android.data.IsolatedRuntimes.UV_VERSION}",
                                    tarballUrl = com.codegram.android.data.IsolatedRuntimes.UV_TARBALL_URL,
                                    checksumUrl = com.codegram.android.data.IsolatedRuntimes.UV_SHA256_URL,
                                    archiveName = com.codegram.android.data.IsolatedRuntimes.UV_ARCHIVE_NAME,
                                    destFile = stageHost,
                                    token = token,
                                    logs = logs
                                )
                                runPresetGuestProcess(
                                    presetId = preset.id,
                                    command = listOf(
                                        "python3", "/opt/codegram/plugin_mcp_supervisor.py",
                                        "--extract-tar",
                                        stageGuest,
                                        com.codegram.android.data.IsolatedRuntimes.UV_GUEST_DIR,
                                        "1"
                                    ),
                                    timeoutSeconds = 120L,
                                    idleTimeoutSeconds = 60L,
                                    progressLabel = "Extracting isolated uv runtime...",
                                    token = token,
                                    logs = logs
                                )
                                java.io.File(app.prootLauncher.rootfsDir, "root/.codegram/runtimes/uv/uv").setExecutable(true, false)
                                java.io.File(app.prootLauncher.rootfsDir, "root/.codegram/runtimes/uv/uvx").setExecutable(true, false)
                            } finally {
                                stageHost.delete()
                            }
                        }
                        val uvxCmd = if (com.codegram.android.data.IsolatedRuntimes.hasIsolatedUvx(app.prootLauncher.rootfsDir)) {
                            com.codegram.android.data.IsolatedRuntimes.UVX_GUEST_BIN
                        } else "uvx"
                        runPresetGuestProcess(
                            presetId = preset.id,
                            command = com.codegram.android.data.IsolatedRuntimes.buildFetchPrewarmCommand(
                                uvxCmd = uvxCmd,
                                version = preset.pinnedVersion
                            ),
                            timeoutSeconds = 600L,
                            idleTimeoutSeconds = 150L,
                            progressLabel = "Caching mcp-server-fetch==${preset.pinnedVersion}...",
                            token = token,
                            logs = logs
                        )
                        preset.copy(
                            command = uvxCmd,
                            args = listOf("--from", "mcp-server-fetch==${preset.pinnedVersion}", "mcp-server-fetch")
                        )
                    }
                    "mcp-server-memory" -> {
                        val info = probeRuntimeSync()
                        val sysMajor = com.codegram.android.data.RuntimeCompatibilityChecker.parseMajorVersion(info.nodeVersion) ?: 0
                        val needIsoNode = sysMajor < 24 &&
                            !com.codegram.android.data.IsolatedRuntimes.hasIsolatedNode24(app.prootLauncher.rootfsDir)
                        if (needIsoNode) {
                            val stageHost = java.io.File(
                                app.prootLauncher.rootfsDir,
                                "tmp/${com.codegram.android.data.IsolatedRuntimes.NODE24_ARCHIVE_NAME}"
                            )
                            val stageGuest = "/tmp/${com.codegram.android.data.IsolatedRuntimes.NODE24_ARCHIVE_NAME}"
                            try {
                                downloadVerifiedArchive(
                                    presetId = preset.id,
                                    label = "Node.js ${com.codegram.android.data.IsolatedRuntimes.NODE24_VERSION}",
                                    tarballUrl = com.codegram.android.data.IsolatedRuntimes.NODE24_TARBALL_URL,
                                    checksumUrl = com.codegram.android.data.IsolatedRuntimes.NODE24_SHASUMS_URL,
                                    archiveName = com.codegram.android.data.IsolatedRuntimes.NODE24_ARCHIVE_NAME,
                                    destFile = stageHost,
                                    token = token,
                                    logs = logs
                                )
                                runPresetGuestProcess(
                                    presetId = preset.id,
                                    command = listOf(
                                        "python3", "/opt/codegram/plugin_mcp_supervisor.py",
                                        "--extract-tar",
                                        stageGuest,
                                        com.codegram.android.data.IsolatedRuntimes.NODE24_GUEST_DIR,
                                        "1"
                                    ),
                                    timeoutSeconds = 180L,
                                    idleTimeoutSeconds = 90L,
                                    progressLabel = "Extracting isolated Node 24 LTS...",
                                    token = token,
                                    logs = logs
                                )
                                java.io.File(app.prootLauncher.rootfsDir, "root/.codegram/runtimes/node24/bin/node").setExecutable(true, false)
                                java.io.File(app.prootLauncher.rootfsDir, "root/.codegram/runtimes/node24/bin/npm").setExecutable(true, false)
                                java.io.File(app.prootLauncher.rootfsDir, "root/.codegram/runtimes/node24/bin/npx").setExecutable(true, false)
                            } finally {
                                stageHost.delete()
                            }
                        }
                        val useIso = com.codegram.android.data.IsolatedRuntimes.hasIsolatedNode24(app.prootLauncher.rootfsDir)
                        val nodeCmd = if (useIso) com.codegram.android.data.IsolatedRuntimes.NODE24_GUEST_BIN else "node"
                        val npmCmd = if (useIso) com.codegram.android.data.IsolatedRuntimes.NODE24_NPM_GUEST_BIN else "npm"
                        val memDir = com.codegram.android.data.IsolatedRuntimes.MEMORY_RUNTIME_GUEST_DIR
                        java.io.File(app.prootLauncher.rootfsDir, memDir.removePrefix("/")).mkdirs()
                        val sharedPath = com.codegram.android.runtime.RuntimeEnvironment.GUEST_PATH
                        val nodePathPrefix = if (useIso) {
                            "${com.codegram.android.data.IsolatedRuntimes.NODE24_GUEST_DIR}/bin:$sharedPath"
                        } else sharedPath
                        val pkgLabel = com.codegram.android.data.IsolatedRuntimes.compactPackageLabel(preset.packageName)
                        runPresetGuestProcess(
                            presetId = preset.id,
                            command = com.codegram.android.data.IsolatedRuntimes.buildNpmInstallCommand(
                                npmCmd = npmCmd,
                                prefixGuestDir = memDir,
                                packageSpec = "@modelcontextprotocol/server-memory@${preset.pinnedVersion}"
                            ),
                            timeoutSeconds = 600L,
                            idleTimeoutSeconds = 150L,
                            extraEnv = mapOf("PATH" to nodePathPrefix),
                            progressLabel = "Installing $pkgLabel@${preset.pinnedVersion}...",
                            token = token,
                            logs = logs
                        )
                        val memJs = com.codegram.android.data.IsolatedRuntimes
                            .findCachedMemoryJsGuestPath(app.prootLauncher.rootfsDir)
                            ?: error("Installed server-memory entrypoint not found.")
                        preset.copy(
                            command = nodeCmd,
                            args = listOf(memJs)
                        )
                    }
                    else -> preset
                }

                appendSystemLog(logs, "Registering ${preset.name}...")
                stateFor(
                    com.codegram.android.data.PresetInstallTransitions.installing(
                        "Registering ${preset.name}...",
                        snapshotLogs(logs)
                    )
                )
                val out = app.pluginsDiskManager.installPreset(configuredPreset).getOrThrow()
                com.codegram.android.data.IsolatedRuntimes.refreshCliWrappers(app.prootLauncher.rootfsDir)
                val list = app.pluginsDiskManager.listPlugins()
                val freshInfo = probeRuntimeSync()
                setPresetStateFor(preset.id, token, com.codegram.android.data.PresetInstallState.Idle)
                _uiState.update { state ->
                    state.copy(
                        installedPlugins = list,
                        pluginRuntimeInfo = freshInfo,
                        statusToast = "${out.action.replaceFirstChar { ch -> ch.uppercase() }} ${preset.name} v${preset.pinnedVersion}"
                    )
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                stateFor(com.codegram.android.data.PresetInstallState.Idle)
            } catch (err: Exception) {
                val msg = err.message?.trim()?.take(260)?.ifBlank { null } ?: "Installation failed."
                appendSystemLog(logs, "Failed: $msg")
                stateFor(
                    com.codegram.android.data.PresetInstallTransitions.failed(
                        error = msg,
                        logLines = snapshotLogs(logs)
                    )
                )
            } finally {
                presetInstallTokens.remove(preset.id, token)
                if (selfJob != null) presetInstallJobs.remove(preset.id, selfJob)
            }
        }
        presetInstallJobs[preset.id] = job
    }

    fun prepareGitHubPluginInstall(rawUrl: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!app.prootLauncher.isRootfsReady()) {
                _uiState.update { it.copy(pluginsErrorMessage = "Linux runtime is not ready.") }
                return@launch
            }
            _uiState.update {
                it.copy(
                    isPluginsBusy = true,
                    pluginInstallProgress = "Validating GitHub URL...",
                    pluginsErrorMessage = ""
                )
            }
            val parsed = com.codegram.android.data.GitHubRepoUrlValidator.validate(rawUrl)
            if (parsed.isFailure) {
                _uiState.update {
                    it.copy(
                        isPluginsBusy = false,
                        pluginInstallProgress = "",
                        pluginsErrorMessage = parsed.exceptionOrNull()?.message ?: "Invalid GitHub URL."
                    )
                }
                return@launch
            }
            val repo = parsed.getOrThrow()
            clearPendingGitHubStaging()
            val stageName = ".clone_${System.currentTimeMillis()}"
            val guestStage = "${com.codegram.android.data.PluginsLogic.GUEST_PLUGINS_ROOT}/$stageName"
            val hostStage = java.io.File(app.pluginsDiskManager.pluginsRootHostDir, stageName)
            app.pluginsDiskManager.pluginsRootHostDir.mkdirs()

            _uiState.update {
                it.copy(pluginInstallProgress = "Shallow-cloning ${repo.owner}/${repo.repo} (--depth 1)...")
            }
            val cloneOutcome = runCatching {
                val pb = app.prootLauncher.buildProcessBuilder(
                    guestCommand = com.codegram.android.data.GitHubRepoUrlValidator.buildShallowCloneCommand(repo, guestStage),
                    guestCwd = "/root/workspace",
                    extraEnv = com.codegram.android.data.GitHubRepoUrlValidator.nonInteractiveGitEnv(),
                    mergeStderr = true
                )
                val proc = pb.start()
                val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val finished = proc.waitFor(60L, java.util.concurrent.TimeUnit.SECONDS)
                if (!finished) {
                    proc.destroyForcibly()
                    error("Git clone timed out after 60s.")
                }
                if (proc.exitValue() != 0) {
                    error("Git clone failed (exit ${proc.exitValue()}): ${out.take(400).trim()}")
                }
            }
            if (cloneOutcome.isFailure) {
                runCatching { hostStage.deleteRecursively() }
                _uiState.update {
                    it.copy(
                        isPluginsBusy = false,
                        pluginInstallProgress = "",
                        pluginsErrorMessage = cloneOutcome.exceptionOrNull()?.message ?: "Git clone failed."
                    )
                }
                return@launch
            }

            _uiState.update { it.copy(pluginInstallProgress = "Scanning manifest, entrypoints & zero-port rules...") }
            val planRes = com.codegram.android.data.GitHubPluginAutoDetector.inspect(hostStage, repo.repo)
            if (planRes.isFailure) {
                runCatching { hostStage.deleteRecursively() }
                _uiState.update {
                    it.copy(
                        isPluginsBusy = false,
                        pluginInstallProgress = "",
                        pluginsErrorMessage = planRes.exceptionOrNull()?.message ?: "Failed to inspect repository."
                    )
                }
                return@launch
            }
            pendingGitHubStagingDir = hostStage
            _uiState.update {
                it.copy(
                    isPluginsBusy = false,
                    pluginInstallProgress = "",
                    pendingGitHubPluginReview = repo to planRes.getOrThrow()
                )
            }
        }
    }

    fun cancelGitHubPluginReview() {
        viewModelScope.launch(Dispatchers.IO) {
            clearPendingGitHubStaging()
            _uiState.update { it.copy(pendingGitHubPluginReview = null, pluginInstallProgress = "") }
        }
    }

    fun confirmGitHubPluginInstall() {
        val review = _uiState.value.pendingGitHubPluginReview ?: return
        val staging = pendingGitHubStagingDir ?: run {
            _uiState.update { it.copy(pendingGitHubPluginReview = null, pluginsErrorMessage = "Staging clone missing.") }
            return
        }
        val (repo, plan) = review
        viewModelScope.launch(Dispatchers.IO) {
            if (plan.verdict == com.codegram.android.data.SecurityVerdict.BLOCKED_HTTP_ONLY) {
                clearPendingGitHubStaging()
                _uiState.update {
                    it.copy(
                        pendingGitHubPluginReview = null,
                        pluginsErrorMessage = "Blocked HTTP/SSE-only server. Zero-port stdio plugins only."
                    )
                }
                return@launch
            }
            _uiState.update {
                it.copy(
                    isPluginsBusy = true,
                    pendingGitHubPluginReview = null,
                    pluginInstallProgress = if (plan.requiresNodeInstall) {
                        "Installing Node dependencies (--ignore-scripts)..."
                    } else {
                        "Installing reviewed plugin files..."
                    },
                    pluginsErrorMessage = ""
                )
            }
            if (plan.requiresNodeInstall && java.io.File(staging, "package.json").isFile) {
                val guestStage = "${com.codegram.android.data.PluginsLogic.GUEST_PLUGINS_ROOT}/${staging.name}"
                val npmRes = runCatching {
                    val pb = app.prootLauncher.buildProcessBuilder(
                        guestCommand = listOf("npm", "install", "--ignore-scripts", "--no-audit", "--no-fund", "--omit=dev"),
                        guestCwd = guestStage,
                        mergeStderr = true
                    )
                    val proc = pb.start()
                    val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val done = proc.waitFor(120L, java.util.concurrent.TimeUnit.SECONDS)
                    if (!done) {
                        proc.destroyForcibly()
                        error("npm install timed out after 120s.")
                    }
                    if (proc.exitValue() != 0) {
                        error("npm install failed (exit ${proc.exitValue()}): ${out.take(400).trim()}")
                    }
                }
                if (npmRes.isFailure) {
                    clearPendingGitHubStaging()
                    _uiState.update {
                        it.copy(
                            isPluginsBusy = false,
                            pluginInstallProgress = "",
                            pluginsErrorMessage = npmRes.exceptionOrNull()?.message ?: "Dependency install failed."
                        )
                    }
                    return@launch
                }
            }
            val res = app.pluginsDiskManager.installFromReviewedClone(staging, plan, repo.displayUrl)
            clearPendingGitHubStaging()
            val list = app.pluginsDiskManager.listPlugins()
            val skills = app.skillsDiskManager.listSkills()
            _uiState.update { state ->
                res.fold(
                    onSuccess = { out ->
                        state.copy(
                            installedPlugins = list,
                            skills = skills,
                            isPluginsBusy = false,
                            pluginInstallProgress = "",
                            pluginsErrorMessage = "",
                            statusToast = "${out.action.replaceFirstChar { ch -> ch.uppercase() }} ${out.pluginId} (OFF until tested)"
                        )
                    },
                    onFailure = { err ->
                        state.copy(
                            installedPlugins = list,
                            isPluginsBusy = false,
                            pluginInstallProgress = "",
                            pluginsErrorMessage = err.message ?: "Plugin install failed."
                        )
                    }
                )
            }
        }
    }

    private fun clearPendingGitHubStaging() {
        val dir = pendingGitHubStagingDir
        pendingGitHubStagingDir = null
        if (dir != null) runCatching { dir.deleteRecursively() }
    }

    fun clearPluginHealthCheckDialog() {
        _uiState.update { it.copy(lastPluginHealthCheck = null) }
    }

    fun installPluginZipFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isPluginsBusy = true, pluginsErrorMessage = "") }
            val res = runCatching {
                app.contentResolver.openInputStream(uri)?.use { stream ->
                    app.pluginsDiskManager.installFromZipStream(stream).getOrThrow()
                } ?: error("Could not read selected plugin ZIP.")
            }
            val list = app.pluginsDiskManager.listPlugins()
            val skills = app.skillsDiskManager.listSkills()
            _uiState.update {
                res.fold(
                    onSuccess = { out ->
                        val verNote = if (out.previousVersion != null) {
                            "${out.action} ${out.pluginId} (${out.previousVersion} -> ${out.version})"
                        } else {
                            "Installed ${out.pluginId} v${out.version}"
                        }
                        it.copy(
                            installedPlugins = list,
                            skills = skills,
                            isPluginsBusy = false,
                            pluginsErrorMessage = "",
                            statusToast = verNote
                        )
                    },
                    onFailure = { err ->
                        it.copy(
                            installedPlugins = list,
                            isPluginsBusy = false,
                            pluginsErrorMessage = err.message ?: "Plugin install failed."
                        )
                    }
                )
            }
        }
    }

    fun probeInstalledPlugin(plugin: com.codegram.android.data.InstalledPlugin) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!app.prootLauncher.isRootfsReady()) {
                _uiState.update { it.copy(pluginsErrorMessage = "Linux runtime is not ready.") }
                return@launch
            }
            val (cmd, args) = app.pluginsDiskManager.resolveLaunch(plugin)
            val check = com.codegram.android.data.CommandSafetyValidator.validate(cmd, args)
            if (!check.allowed) {
                val res = com.codegram.android.pty.McpHealthCheckResult(
                    connected = false,
                    protocolVersion = "",
                    serverName = "",
                    serverVersion = "",
                    tools = emptyList(),
                    toolCount = 0,
                    errorMessage = "Blocked unsafe command: ${check.reason}"
                )
                app.pluginsDiskManager.recordHealthCheckResult(plugin.manifest.id, res)
                _uiState.update {
                    it.copy(
                        installedPlugins = app.pluginsDiskManager.listPlugins(),
                        lastPluginHealthCheck = plugin.manifest.name to res
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    isPluginsBusy = true,
                    pluginInstallProgress = "Running MCP health check for ${plugin.manifest.name}...",
                    pluginsErrorMessage = ""
                )
            }
            app.prootLauncher.ensureBridgeAssets()
            val secretLoad = app.pluginSecretStore.loadForSpawn(plugin.manifest.id)
            val envMap = linkedMapOf<String, String>()
            envMap["UV_CACHE_DIR"] = com.codegram.android.data.IsolatedRuntimes.UV_CACHE_GUEST_DIR
            envMap["npm_config_cache"] = com.codegram.android.data.IsolatedRuntimes.NPM_CACHE_GUEST_DIR
            if (plugin.persistentDataDir.isNotBlank() && plugin.manifest.id == "mcp-server-memory") {
                envMap["MEMORY_FILE_PATH"] = plugin.persistentDataDir
            }
            envMap.putAll(secretLoad.secrets)
            val secretsToRedact = secretLoad.secrets.values

            var proc: Process? = null
            val result = try {
                val pb = app.prootLauncher.buildProcessBuilder(
                    guestCommand = listOf("python3", "/opt/codegram/plugin_mcp_supervisor.py", "--run"),
                    guestCwd = if (java.io.File(plugin.hostDir).isDirectory) plugin.guestDir else "/root/workspace",
                    mergeStderr = false
                )
                val launchedProc = pb.start()
                proc = launchedProc
                activePluginHealthProcs[plugin.manifest.id] = launchedProc
                app.registerMcpProcess(plugin.manifest.id, launchedProc)
                val launchObj = org.json.JSONObject()
                    .put("command", cmd)
                    .put("args", org.json.JSONArray(args))
                    .put("cwd", if (java.io.File(plugin.hostDir).isDirectory) plugin.guestDir else "/root/workspace")
                    .put("env", org.json.JSONObject(envMap as Map<*, *>))
                launchedProc.outputStream.write((launchObj.toString() + "\n").toByteArray(Charsets.UTF_8))
                launchedProc.outputStream.flush()

                com.codegram.android.pty.McpStdioClient.performHealthCheck(
                    stdout = launchedProc.inputStream,
                    stdin = launchedProc.outputStream,
                    stderr = launchedProc.errorStream,
                    processExitCodeProvider = {
                        runCatching { if (!launchedProc.isAlive) launchedProc.exitValue() else null }.getOrNull()
                    },
                    secretValuesToRedact = secretsToRedact,
                    onProgress = { msg ->
                        _uiState.update { state -> state.copy(pluginInstallProgress = msg) }
                    }
                )
            } catch (e: Exception) {
                com.codegram.android.pty.McpHealthCheckResult(
                    connected = false,
                    protocolVersion = "",
                    serverName = "",
                    serverVersion = "",
                    tools = emptyList(),
                    toolCount = 0,
                    errorMessage = com.codegram.android.data.PluginSecretStore.redactSecrets(
                        e.message ?: "Health check failed.",
                        secretsToRedact
                    )
                )
            } finally {
                activePluginHealthProcs.remove(plugin.manifest.id)
                proc?.let { p -> app.unregisterMcpProcess(plugin.manifest.id, p) }
                proc?.let { p ->
                    runCatching { p.outputStream.close() }
                    runCatching { p.destroy() }
                    var waited = 0
                    while (p.isAlive && waited < 1_500) {
                        kotlinx.coroutines.delay(50L)
                        waited += 50
                    }
                    if (p.isAlive) runCatching { p.destroyForcibly() }
                }
            }

            app.pluginsDiskManager.recordHealthCheckResult(plugin.manifest.id, result)
            val list = app.pluginsDiskManager.listPlugins()
            _uiState.update {
                it.copy(
                    installedPlugins = list,
                    isPluginsBusy = false,
                    pluginInstallProgress = "",
                    lastPluginHealthCheck = plugin.manifest.name to result,
                    pluginsErrorMessage = if (!result.connected && result.blockedListeningPort) {
                        "${plugin.manifest.id}: blocked listening TCP port and disabled."
                    } else ""
                )
            }
        }
    }

    fun uninstallInstalledPlugin(pluginId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            activePluginHealthProcs.remove(pluginId)?.let { p ->
                runCatching { p.outputStream.close() }
                runCatching { p.destroy() }
                if (p.isAlive) runCatching { p.destroyForcibly() }
            }
            app.pluginsDiskManager.uninstallPlugin(pluginId)
            val list = app.pluginsDiskManager.listPlugins()
            val skills = app.skillsDiskManager.listSkills()
            _uiState.update {
                it.copy(
                    installedPlugins = list,
                    skills = skills,
                    statusToast = "Plugin uninstalled (secrets & Keystore alias removed)"
                )
            }
        }
    }

    // --- Real Modular On-Demand Reverse Engineering Assistant (REA) ---

    private val reaCancelTokens = java.util.concurrent.ConcurrentHashMap<com.codegram.android.data.ReaToolGroup, java.util.concurrent.atomic.AtomicBoolean>()
    private val reaActiveProcs = java.util.concurrent.ConcurrentHashMap<com.codegram.android.data.ReaToolGroup, Process>()
    private val reaJobs = java.util.concurrent.ConcurrentHashMap<com.codegram.android.data.ReaToolGroup, Job>()

    fun refreshReaStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            val cached = com.codegram.android.data.ReaLogic.decodeStatesJson(settings.reaStatusJson)
            _uiState.update { it.copy(reaGroupStates = cached) }
            if (!app.prootLauncher.isRootfsReady()) return@launch
            _uiState.update { it.copy(isReaBusy = true) }
            app.prootLauncher.ensureBridgeAssets()
            val (_, output) = app.prootLauncher.runGuestCommand(
                shellCommand = com.codegram.android.data.ReaLogic.buildSetupCommand("status").getOrThrow(),
                guestCwd = "/root/workspace",
                inactivityTimeoutMs = 45_000L
            )
            val parsed = com.codegram.android.data.ReaLogic.parseStatusOutput(output)
            val merged = com.codegram.android.data.ReaLogic.mergeStates(cached, parsed)
            settings.reaStatusJson = com.codegram.android.data.ReaLogic.encodeStatesJson(merged)
            _uiState.update { it.copy(reaGroupStates = merged, isReaBusy = reaJobs.isNotEmpty()) }
        }
    }

    fun installReaGroup(group: com.codegram.android.data.ReaToolGroup) {
        runReaGroupAction("install", group)
    }

    fun verifyReaGroup(group: com.codegram.android.data.ReaToolGroup) {
        runReaGroupAction("verify", group)
    }

    fun removeReaGroup(group: com.codegram.android.data.ReaToolGroup) {
        runReaGroupAction("remove", group)
    }

    fun cancelReaGroup(group: com.codegram.android.data.ReaToolGroup) {
        reaCancelTokens[group]?.set(true)
        val proc = reaActiveProcs.remove(group)
        if (proc != null) {
            viewModelScope.launch(Dispatchers.IO) {
                app.prootLauncher.cancelProcess(proc)
            }
        }
        _uiState.update { state ->
            val updated = state.reaGroupStates.map { st ->
                if (st.group == group) com.codegram.android.data.ReaLogic.markCancelled(st) else st
            }
            settings.reaStatusJson = com.codegram.android.data.ReaLogic.encodeStatesJson(updated)
            state.copy(
                reaGroupStates = updated,
                isReaBusy = updated.any { it.status == com.codegram.android.data.ReaInstallStatus.INSTALLING },
                statusToast = "${group.title} cancelled"
            )
        }
    }

    private fun runReaGroupAction(action: String, group: com.codegram.android.data.ReaToolGroup) {
        if (reaJobs[group]?.isActive == true) return
        val cancelToken = java.util.concurrent.atomic.AtomicBoolean(false)
        reaCancelTokens[group] = cancelToken
        val job = viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!app.prootLauncher.isRootfsReady()) {
                    _uiState.update {
                        it.copy(
                            reaGroupStates = it.reaGroupStates.map { st ->
                                if (st.group == group) st.copy(
                                    status = com.codegram.android.data.ReaInstallStatus.ERROR,
                                    lastError = "Linux runtime is not ready.",
                                    verified = false
                                ) else st
                            }
                        )
                    }
                    return@launch
                }
                app.prootLauncher.ensureBridgeAssets()
                val initialGroupState = (_uiState.value.reaGroupStates.firstOrNull { it.group == group }
                    ?: com.codegram.android.data.ReaGroupState(group)).copy(
                    status = if (action == "install") com.codegram.android.data.ReaInstallStatus.INSTALLING else {
                        _uiState.value.reaGroupStates.firstOrNull { it.group == group }?.status
                            ?: com.codegram.android.data.ReaInstallStatus.NOT_INSTALLED
                    },
                    lastError = "",
                    currentStep = when (action) {
                        "install" -> "Starting installation..."
                        "verify" -> "Verifying installed tools..."
                        "remove" -> "Removing ${group.title}..."
                        else -> ""
                    },
                    progressPercent = null,
                    downloadedMb = null,
                    totalMb = null,
                    speedMbps = null,
                    logLines = if (action == "install") emptyList() else {
                        _uiState.value.reaGroupStates.firstOrNull { it.group == group }?.logLines.orEmpty()
                    }
                )
                var liveGroupState = initialGroupState
                _uiState.update {
                    it.copy(
                        isReaBusy = true,
                        reaGroupStates = it.reaGroupStates.map { st ->
                            if (st.group == group) initialGroupState else st
                        }
                    )
                }

                var lastEmitMs = 0L
                val cmd = com.codegram.android.data.ReaLogic.buildSetupCommand(action, group).getOrThrow()
                val (code, output) = app.prootLauncher.runGuestCommand(
                    shellCommand = cmd,
                    guestCwd = "/root/workspace",
                    inactivityTimeoutMs = 180_000L,
                    activityAware = action == "install",
                    cancelSignal = cancelToken,
                    onProcessStarted = { proc ->
                        if (cancelToken.get()) {
                            app.prootLauncher.cancelProcess(proc)
                        } else {
                            reaActiveProcs[group] = proc
                        }
                    },
                    onActivityHeartbeat = { msg ->
                        if (!cancelToken.get()) {
                            liveGroupState = com.codegram.android.data.ReaLogic.applyProgressLine(
                                liveGroupState,
                                "[REA_STEP] $msg"
                            )
                            _uiState.update { state ->
                                state.copy(
                                    reaGroupStates = state.reaGroupStates.map { st ->
                                        if (st.group == group) liveGroupState else st
                                    }
                                )
                            }
                        }
                    },
                    onLine = { line ->
                        if (!cancelToken.get()) {
                            liveGroupState = com.codegram.android.data.ReaLogic.applyProgressLine(liveGroupState, line)
                            val now = System.currentTimeMillis()
                            val urgent = line.startsWith("[REA_STEP]") ||
                                line.startsWith("[REA_DONE]") ||
                                line.startsWith("[REA_ERROR]")
                            if (urgent || now - lastEmitMs >= 120L) {
                                lastEmitMs = now
                                val snap = liveGroupState
                                _uiState.update { state ->
                                    state.copy(
                                        reaGroupStates = state.reaGroupStates.map { st ->
                                            if (st.group == group) snap else st
                                        }
                                    )
                                }
                            }
                        }
                    }
                )

                if (cancelToken.get() || code == -130) {
                    val cancelledState = com.codegram.android.data.ReaLogic.markCancelled(liveGroupState)
                    _uiState.update { state ->
                        val updated = state.reaGroupStates.map { st ->
                            if (st.group == group) cancelledState else st
                        }
                        settings.reaStatusJson = com.codegram.android.data.ReaLogic.encodeStatesJson(updated)
                        state.copy(
                            reaGroupStates = updated,
                            isReaBusy = updated.any { it.status == com.codegram.android.data.ReaInstallStatus.INSTALLING }
                        )
                    }
                    return@launch
                }

                val parsed = com.codegram.android.data.ReaLogic.parseStatusOutput(output)
                val currentWithLive = _uiState.value.reaGroupStates.map { st ->
                    if (st.group == group) liveGroupState else st
                }
                val merged = com.codegram.android.data.ReaLogic.mergeStates(currentWithLive, parsed).map { st ->
                    if (st.group != group) return@map st
                    when {
                        code == 0 && action == "install" -> st.copy(
                            status = if (parsed[group]?.status == com.codegram.android.data.ReaInstallStatus.INSTALLED) {
                                com.codegram.android.data.ReaInstallStatus.INSTALLED
                            } else st.status,
                            verified = parsed[group]?.status == com.codegram.android.data.ReaInstallStatus.INSTALLED,
                            currentStep = if (parsed[group]?.status == com.codegram.android.data.ReaInstallStatus.INSTALLED) "Verified" else st.currentStep,
                            progressPercent = 100,
                            speedMbps = null,
                            lastError = ""
                        )
                        code == 0 && action == "verify" -> st.copy(
                            verified = parsed[group]?.status == com.codegram.android.data.ReaInstallStatus.INSTALLED,
                            currentStep = if (parsed[group]?.status == com.codegram.android.data.ReaInstallStatus.INSTALLED) "Verified" else "Not installed",
                            progressPercent = null,
                            speedMbps = null,
                            lastError = ""
                        )
                        code == 0 && action == "remove" -> st.copy(
                            verified = false,
                            currentStep = "",
                            progressPercent = null,
                            downloadedMb = null,
                            totalMb = null,
                            speedMbps = null,
                            lastError = ""
                        )
                        code != 0 && action == "install" -> {
                            val fallbackErr = output.lines().lastOrNull { it.isNotBlank() && !it.startsWith("[REA_PROGRESS]") }
                                ?.removePrefix("[REA_ERROR]")?.trim()
                                .orEmpty()
                            st.copy(
                                status = com.codegram.android.data.ReaInstallStatus.ERROR,
                                verified = false,
                                currentStep = "Failed",
                                progressPercent = null,
                                speedMbps = null,
                                lastError = st.lastError.ifBlank { fallbackErr.ifBlank { "Exit code $code" } }
                            )
                        }
                        code != 0 && action == "verify" && st.status != com.codegram.android.data.ReaInstallStatus.INSTALLED -> st.copy(
                            status = com.codegram.android.data.ReaInstallStatus.NOT_INSTALLED,
                            verified = false,
                            progressPercent = null,
                            speedMbps = null,
                            lastError = output.lines().lastOrNull { it.isNotBlank() && !it.startsWith("[REA_PROGRESS]") }.orEmpty()
                        )
                        else -> st
                    }
                }
                settings.reaStatusJson = com.codegram.android.data.ReaLogic.encodeStatesJson(merged)
                val toast = when {
                    code == 0 && action == "install" -> "${group.title} installed & verified"
                    code == 0 && action == "remove" -> "${group.title} removed"
                    code == 0 && action == "verify" -> "${group.title} verified"
                    else -> "${group.title} $action finished (exit $code)"
                }
                _uiState.update {
                    it.copy(
                        reaGroupStates = merged,
                        isReaBusy = merged.any { st -> st.status == com.codegram.android.data.ReaInstallStatus.INSTALLING },
                        statusToast = toast
                    )
                }
            } finally {
                reaActiveProcs.remove(group)
                reaCancelTokens.remove(group)
                reaJobs.remove(group)
            }
        }
        reaJobs[group] = job
    }

    fun setShowSectionTabs(enabled: Boolean) {
        settings.showSectionTabs = enabled
        _uiState.update { it.copy(showSectionTabs = enabled) }
    }

    fun setIncludePrereleaseUpdates(enabled: Boolean) {
        settings.includePrereleaseUpdates = enabled
        _uiState.update { it.copy(includePrereleaseUpdates = enabled) }
    }

    private fun refreshContextualProjectSignals(guestPath: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val hostDir = launcher.resolveHostFile(guestPath)
            val isGit = com.codegram.android.workspace.ContextualWorkspaceCoordinator.isGitRepositoryHost(hostDir)
            val htmlList = if (hostDir != null) {
                com.codegram.android.workspace.WorkspaceFileManager.findHtmlPreviewCandidates(hostDir, guestPath)
            } else emptyList()
            _uiState.update { st ->
                val allSteps = st.messages.flatMap { it.toolSteps }
                val ready = com.codegram.android.workspace.ContextualWorkspaceCoordinator.isWebPreviewReady(htmlList, allSteps)
                st.copy(
                    isCurrentProjectGitRepo = isGit,
                    previewCandidates = htmlList,
                    previewSelectedGuestPath = st.previewSelectedGuestPath?.takeIf { it in htmlList } ?: htmlList.firstOrNull(),
                    isPreviewReady = ready
                )
            }
        }
    }

    private fun recomputeContextualWorkspaceState(checkAutoOpen: Boolean) {
        val st = _uiState.value
        val latestAssistant = st.messages.lastOrNull { it.role == "assistant" }
        val latestSteps = latestAssistant?.toolSteps.orEmpty()
        val allSteps = st.messages.flatMap { it.toolSteps }
        val runningJobs = com.codegram.android.workspace.ContextualWorkspaceCoordinator.computeRunningJobCount(
            terminalTabs = st.terminalTabs,
            isGenerating = st.isGenerating,
            latestAssistantSteps = latestSteps
        )
        val changedCount = com.codegram.android.workspace.ContextualWorkspaceCoordinator.countChangedFiles(st.messages)
        val previewReady = com.codegram.android.workspace.ContextualWorkspaceCoordinator.isWebPreviewReady(
            htmlCandidates = st.previewCandidates,
            recentToolSteps = allSteps
        )

        // NEVER auto-open Terminal during agy coding turns or background PTY events.
        // Only update contextual badge counts (runningTerminalJobs, changedFilesCount, isPreviewReady).
        _uiState.update { cur ->
            cur.copy(
                runningTerminalJobs = runningJobs,
                changedFilesCount = changedCount,
                isPreviewReady = previewReady
            )
        }
    }

    fun selectWorkspaceTab(tab: com.codegram.android.ui.components.WorkspaceTab) {
        val target = when (tab) {
            com.codegram.android.ui.components.WorkspaceTab.CHAT -> AppScreen.MAIN_CHAT
            com.codegram.android.ui.components.WorkspaceTab.FILES -> AppScreen.FILES
            com.codegram.android.ui.components.WorkspaceTab.TERMINAL -> AppScreen.TERMINAL
            com.codegram.android.ui.components.WorkspaceTab.GIT -> AppScreen.GIT
            com.codegram.android.ui.components.WorkspaceTab.PREVIEW -> AppScreen.PREVIEW
        }
        navigateTo(target)
    }

    // --- Files Explorer, Built-in Code Editor & ripgrep Search ---

    fun browseFilesDir(guestDir: String) {
        val clean = guestDir.trim().ifBlank { _uiState.value.workspacePath.ifBlank { "/root/workspace" } }
        _uiState.update { it.copy(filesBrowseDir = clean, isLoadingFilesDir = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val res = com.codegram.android.workspace.WorkspaceFileManager.listDirectory(launcher, clean)
            res.onSuccess { list ->
                _uiState.update { it.copy(fileEntries = list, isLoadingFilesDir = false) }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoadingFilesDir = false,
                        statusToast = err.message ?: "Failed to list directory"
                    )
                }
            }
        }
    }

    fun createWorkspaceFile(name: String) {
        val dir = _uiState.value.filesBrowseDir
        viewModelScope.launch(Dispatchers.IO) {
            com.codegram.android.workspace.WorkspaceFileManager.createFile(launcher, dir, name)
                .onSuccess { path ->
                    browseFilesDir(dir)
                    openEditorFile(path, null)
                }
                .onFailure { err -> showToast(err.message ?: "Create file failed") }
        }
    }

    fun createExplorerFolder(name: String) {
        val dir = _uiState.value.filesBrowseDir
        viewModelScope.launch(Dispatchers.IO) {
            com.codegram.android.workspace.WorkspaceFileManager.createFolder(launcher, dir, name)
                .onSuccess { browseFilesDir(dir) }
                .onFailure { err -> showToast(err.message ?: "Create folder failed") }
        }
    }

    fun renameWorkspaceEntry(entry: com.codegram.android.workspace.WorkspaceFileEntry, newName: String) {
        val dir = _uiState.value.filesBrowseDir
        viewModelScope.launch(Dispatchers.IO) {
            com.codegram.android.workspace.WorkspaceFileManager.renameEntry(launcher, entry.guestPath, newName)
                .onSuccess { newPath ->
                    if (_uiState.value.editorOpenFilePath == entry.guestPath) {
                        _uiState.update { it.copy(editorOpenFilePath = newPath) }
                    }
                    browseFilesDir(dir)
                }
                .onFailure { err -> showToast(err.message ?: "Rename failed") }
        }
    }

    fun deleteWorkspaceEntry(entry: com.codegram.android.workspace.WorkspaceFileEntry) {
        val dir = _uiState.value.filesBrowseDir
        viewModelScope.launch(Dispatchers.IO) {
            com.codegram.android.workspace.WorkspaceFileManager.deleteEntry(launcher, entry.guestPath)
                .onSuccess {
                    if (_uiState.value.editorOpenFilePath == entry.guestPath) {
                        closeEditorFile()
                    }
                    browseFilesDir(dir)
                }
                .onFailure { err -> showToast(err.message ?: "Delete failed") }
        }
    }

    fun updateRgSearchQuery(query: String) {
        _uiState.update { it.copy(rgSearchQuery = query) }
    }

    fun runRgSearch(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            _uiState.update { it.copy(rgSearchMatches = emptyList(), isSearchingRg = false) }
            return
        }
        val root = _uiState.value.filesBrowseDir.ifBlank { _uiState.value.workspacePath }
        _uiState.update { it.copy(isSearchingRg = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val matches = com.codegram.android.workspace.WorkspaceFileManager.searchWithRg(launcher, root, clean)
            _uiState.update { it.copy(rgSearchMatches = matches, isSearchingRg = false) }
        }
    }

    fun openEditorFile(guestPath: String, lineNumber: Int?) {
        viewModelScope.launch(Dispatchers.IO) {
            com.codegram.android.workspace.WorkspaceFileManager.openFileSafely(launcher, guestPath)
                .onSuccess { res ->
                    if (res.kind == com.codegram.android.workspace.FileViewerKind.TEXT_EDITABLE) {
                        editorHistory.reset(res.textContent)
                        _uiState.update {
                            it.copy(
                                editorOpenFilePath = guestPath,
                                editorFileKind = res.kind,
                                editorBinaryHostPath = res.hostPath,
                                editorBinarySizeBytes = res.sizeBytes,
                                editorBinaryReason = "",
                                editorText = res.textContent,
                                editorSavedText = res.textContent,
                                editorHighlightLine = lineNumber,
                                editorCanUndo = false,
                                editorCanRedo = false
                            )
                        }
                    } else {
                        // Never load binary or >512 KB content into BasicTextField / SyntaxHighlighter
                        editorHistory.reset("")
                        _uiState.update {
                            it.copy(
                                editorOpenFilePath = guestPath,
                                editorFileKind = res.kind,
                                editorBinaryHostPath = res.hostPath,
                                editorBinarySizeBytes = res.sizeBytes,
                                editorBinaryReason = res.reason,
                                editorText = "",
                                editorSavedText = "",
                                editorHighlightLine = null,
                                editorCanUndo = false,
                                editorCanRedo = false
                            )
                        }
                    }
                }
                .onFailure { err -> showToast(err.message ?: "Could not open file") }
        }
    }

    fun closeEditorFile() {
        editorHistory.reset("")
        _uiState.update {
            it.copy(
                editorOpenFilePath = null,
                editorFileKind = com.codegram.android.workspace.FileViewerKind.TEXT_EDITABLE,
                editorBinaryHostPath = "",
                editorBinarySizeBytes = 0L,
                editorBinaryReason = "",
                editorText = "",
                editorSavedText = "",
                editorHighlightLine = null,
                editorCanUndo = false,
                editorCanRedo = false
            )
        }
    }

    fun updateEditorText(next: String) {
        editorHistory.record(next)
        _uiState.update {
            it.copy(
                editorText = next,
                editorCanUndo = editorHistory.canUndo,
                editorCanRedo = editorHistory.canRedo
            )
        }
    }

    fun undoEditor() {
        val prev = editorHistory.undo() ?: return
        _uiState.update {
            it.copy(
                editorText = prev,
                editorCanUndo = editorHistory.canUndo,
                editorCanRedo = editorHistory.canRedo
            )
        }
    }

    fun redoEditor() {
        val next = editorHistory.redo() ?: return
        _uiState.update {
            it.copy(
                editorText = next,
                editorCanUndo = editorHistory.canUndo,
                editorCanRedo = editorHistory.canRedo
            )
        }
    }

    fun saveEditorFile() {
        val path = _uiState.value.editorOpenFilePath ?: return
        val content = _uiState.value.editorText
        _uiState.update { it.copy(isSavingEditorFile = true) }
        viewModelScope.launch(Dispatchers.IO) {
            com.codegram.android.workspace.WorkspaceFileManager.writeFileContent(launcher, path, content)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            editorSavedText = content,
                            isSavingEditorFile = false,
                            statusToast = "Saved ${path.substringAfterLast('/')}"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isSavingEditorFile = false,
                            statusToast = err.message ?: "Save failed"
                        )
                    }
                }
        }
    }

    fun askAgentAboutFile(guestPath: String, lineNumber: Int?) {
        val ref = if (lineNumber != null) "$guestPath:$lineNumber" else guestPath
        val prompt = "Inspect $ref and help me with it: "
        _uiState.update { it.copy(currentScreen = AppScreen.MAIN_CHAT, draftText = prompt) }
    }

    fun openHtmlInPreview(guestPath: String) {
        _uiState.update {
            val list = (listOf(guestPath) + it.previewCandidates).distinct()
            it.copy(
                currentScreen = AppScreen.PREVIEW,
                previewCandidates = list,
                previewSelectedGuestPath = guestPath
            )
        }
    }

    // --- Real PRoot Git Control ---

    fun refreshGitWorkspace() {
        val cwd = _uiState.value.workspacePath.ifBlank { "/root/workspace" }
        _uiState.update { it.copy(isGitWorkspaceBusy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val snap = com.codegram.android.workspace.GitWorkspaceManager.loadSnapshot(launcher, cwd)
            _uiState.update {
                it.copy(
                    gitWorkspaceSnapshot = snap,
                    isGitWorkspaceBusy = false,
                    activeBranch = snap.branch.ifBlank { it.activeBranch }
                )
            }
        }
    }

    private fun runGitWorkspaceAction(successLabel: String, action: (String) -> Pair<Int, String>) {
        val cwd = _uiState.value.workspacePath.ifBlank { "/root/workspace" }
        _uiState.update { it.copy(isGitWorkspaceBusy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val (code, out) = action(cwd)
            val snap = com.codegram.android.workspace.GitWorkspaceManager.loadSnapshot(launcher, cwd)
            _uiState.update {
                it.copy(
                    gitWorkspaceSnapshot = snap,
                    isGitWorkspaceBusy = false,
                    activeBranch = snap.branch.ifBlank { it.activeBranch },
                    gitStatusMessage = if (code == 0) out.ifBlank { successLabel } else out.ifBlank { "Git command failed ($code)" }
                )
            }
        }
    }

    fun gitInitRepo() = runGitWorkspaceAction("Initialized Git repository") { cwd ->
        com.codegram.android.workspace.GitWorkspaceManager.initRepo(launcher, cwd)
    }

    fun gitStageFile(path: String) = runGitWorkspaceAction("Staged $path") { cwd ->
        com.codegram.android.workspace.GitWorkspaceManager.stageFile(launcher, cwd, path)
    }

    fun gitUnstageFile(path: String) = runGitWorkspaceAction("Unstaged $path") { cwd ->
        com.codegram.android.workspace.GitWorkspaceManager.unstageFile(launcher, cwd, path)
    }

    fun gitStageAll() = runGitWorkspaceAction("Staged all changes") { cwd ->
        com.codegram.android.workspace.GitWorkspaceManager.stageAll(launcher, cwd)
    }

    fun gitUnstageAll() = runGitWorkspaceAction("Unstaged all changes") { cwd ->
        com.codegram.android.workspace.GitWorkspaceManager.unstageAll(launcher, cwd)
    }

    fun gitCommit(message: String) = runGitWorkspaceAction("Committed changes") { cwd ->
        com.codegram.android.workspace.GitWorkspaceManager.commit(launcher, cwd, message)
    }

    fun gitPush() = runGitWorkspaceAction("Pushed to remote") { cwd ->
        com.codegram.android.workspace.GitWorkspaceManager.push(launcher, cwd)
    }

    fun gitPull() = runGitWorkspaceAction("Pulled latest changes") { cwd ->
        com.codegram.android.workspace.GitWorkspaceManager.pull(launcher, cwd)
    }

    fun gitCheckoutBranch(branch: String) = runGitWorkspaceAction("Switched to $branch") { cwd ->
        com.codegram.android.workspace.GitWorkspaceManager.checkoutBranch(launcher, cwd, branch)
    }

    fun gitCreateBranch(branch: String) = runGitWorkspaceAction("Created branch $branch") { cwd ->
        com.codegram.android.workspace.GitWorkspaceManager.createBranch(launcher, cwd, branch)
    }

    fun gitInspectDiff(path: String?, staged: Boolean) {
        val cwd = _uiState.value.workspacePath.ifBlank { "/root/workspace" }
        val title = (path ?: "All changes") + if (staged) " (staged)" else ""
        viewModelScope.launch(Dispatchers.IO) {
            val diff = com.codegram.android.workspace.GitWorkspaceManager.getDiff(launcher, cwd, path, staged)
            _uiState.update { it.copy(gitDiffTitle = title, gitDiffText = diff) }
        }
    }

    // --- Live Web/HTML Preview ---

    fun refreshHtmlPreviewCandidates() {
        val cwd = _uiState.value.workspacePath.ifBlank { "/root/workspace" }
        viewModelScope.launch(Dispatchers.IO) {
            val hostDir = launcher.resolveHostFile(cwd) ?: launcher.workspaceDir
            val list = com.codegram.android.workspace.WorkspaceFileManager.findHtmlPreviewCandidates(hostDir, cwd)
            _uiState.update { st ->
                val selected = st.previewSelectedGuestPath?.takeIf { it in list } ?: list.firstOrNull()
                st.copy(previewCandidates = list, previewSelectedGuestPath = selected)
            }
        }
    }

    fun selectPreviewFile(guestPath: String) {
        _uiState.update { it.copy(previewSelectedGuestPath = guestPath) }
    }

    fun resolveHostFile(guestPath: String): File? = launcher.resolveHostFile(guestPath)

    fun readPreviewHtmlFallback(guestPath: String): String {
        return com.codegram.android.workspace.WorkspaceFileManager
            .readFileContent(launcher, guestPath)
            .getOrDefault("<html><body><pre>Unable to load $guestPath</pre></body></html>")
    }

    fun askAgentToFixPreviewErrors(guestPath: String, errorLog: String) {
        val prompt = "Fix these console errors in $guestPath:\n```\n$errorLog\n```"
        _uiState.update { it.copy(currentScreen = AppScreen.MAIN_CHAT, draftText = prompt) }
    }

    // --- On-Device Built APK Installer ---

    fun installBuiltApk(apk: com.codegram.android.runtime.BuiltApkInfo) {
        val file = File(apk.hostPath)
        com.codegram.android.runtime.AndroidBuildHelper.installApkWithFileProvider(app, file)
            .onSuccess { launched ->
                if (!launched) {
                    showToast("Enable 'Install unknown apps' for CodeGram, then tap Install APK again.")
                }
            }
            .onFailure { err ->
                showToast(err.message ?: "Could not launch APK installer")
            }
    }

    fun dismissBuiltApkCard(apk: com.codegram.android.runtime.BuiltApkInfo? = null) {
        app.dismissDetectedApks(chatId = _uiState.value.activeConversationId, apk = apk)
    }

    fun setThemeMode(mode: ThemeMode) {
        settings.themeMode = mode
        _uiState.update { it.copy(themeMode = mode, isDarkTheme = mode != ThemeMode.LIGHT) }
    }

    fun setLogoStyle(style: LogoStyle) {
        settings.logoStyle = style
        _uiState.update { it.copy(logoStyle = style) }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        settings.biometricLockEnabled = enabled
        _uiState.update {
            it.copy(
                biometricLockEnabled = enabled,
                statusToast = if (enabled) "Biometric Guard enabled" else "Biometric Guard disabled"
            )
        }
    }

    fun refreshUsageMetrics(fetchLiveQuota: Boolean = _uiState.value.currentScreen == AppScreen.SETTINGS_USAGE) {
        viewModelScope.launch(Dispatchers.IO) {
            val vaultState = runCatching {
                launcher.authVault.migrateSingleAccountToMultiVaultIfNeeded(launcher.rootfsDir)
            }.getOrDefault(com.codegram.android.data.MultiAccountVaultState())
            val quotaByAccount = runCatching {
                com.codegram.android.data.AgyQuotaCacheByAccount.deserializeMap(settings.agyQuotaCacheByAccountJson)
            }.getOrDefault(emptyMap())
            val cachedQuota = vaultState.activeAccountId?.let { quotaByAccount[it] }
                ?: AgyQuotaParser.deserialize(settings.agyQuotaCacheJson)
            val activeSlot = vaultState.activeAccount
            val vaultAccount = launcher.authVault.readAgyAccountInfo(launcher.rootfsDir)
            val hasApiKeyAgy = settings.getApiKey(AgentId.AGY).isNotBlank()
            val resolvedAccount = when {
                activeSlot != null -> activeSlot.toAgyAccountInfo().let { slotInfo ->
                    if (slotInfo.email.isBlank() && vaultAccount != null) {
                        vaultAccount.copy(isSignedIn = !activeSlot.needsReauth)
                    } else {
                        slotInfo
                    }
                }
                vaultAccount != null -> vaultAccount
                hasApiKeyAgy -> AgyAccountInfo(email = "", authMethod = "api_key", isSignedIn = true)
                else -> AgyAccountInfo(isSignedIn = false)
            }
            if (fetchLiveQuota) {
                _uiState.update { state ->
                    state.copy(
                        isLoadingUsage = true,
                        agyQuota = state.agyQuota ?: cachedQuota,
                        agyQuotaByAccount = quotaByAccount,
                        agyAccount = resolvedAccount,
                        savedAuthAccounts = vaultState.accounts,
                        activeAuthAccountId = vaultState.activeAccountId
                    )
                }
            }
            val runtimeBytes = launcher.computeRuntimeSizeBytes()
            val cal = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }
            val dayStartMs = cal.timeInMillis
            val turns = runCatching { db.countTodayUserTurns(dayStartMs) }.getOrDefault(0)
            val chars = runCatching { db.sumTodayChars(dayStartMs) }.getOrDefault(0L)
            val totalConvs = runCatching { db.countConversations() }.getOrDefault(0)
            val installedRaw = runCatching { db.listInstalledAgents() }.getOrDefault(emptyList())
            // Sync auth status with real persistent Auth Vault & encrypted API keys (single source of truth).
            val installed = installedRaw.map { entry ->
                val hasVault = launcher.authVault.hasExistingCredentials(entry.agentId)
                val hasApiKey = settings.getApiKey(entry.agentId).isNotBlank()
                val slotNeedsReauth = entry.agentId == AgentId.AGY && activeSlot?.needsReauth == true
                val syncedStatus = when {
                    slotNeedsReauth -> AuthStatus.SIGNED_OUT
                    entry.authStatus == AuthStatus.SIGNED_IN || hasVault -> AuthStatus.SIGNED_IN
                    entry.authStatus == AuthStatus.API_KEY || hasApiKey -> AuthStatus.API_KEY
                    else -> AuthStatus.SIGNED_OUT
                }
                if (syncedStatus != entry.authStatus) {
                    runCatching { db.updateAgentAuthStatus(entry.agentId, syncedStatus) }
                }
                entry.copy(authStatus = syncedStatus)
            }

            val rollups = mutableMapOf<AgentId, AgentUsageRollup>()
            val sessionsByAgent = mutableMapOf<AgentId, Int>()
            val modelLabels = mutableMapOf<AgentId, String>()
            AgentId.entries.forEach { agent ->
                rollups[agent] = runCatching { db.getProviderUsageRollup(agent, dayStartMs) }.getOrDefault(AgentUsageRollup())
                sessionsByAgent[agent] = runCatching { db.countConversationsForAgent(agent) }.getOrDefault(0)
                val cached = AgentModelDiscoveryParser.deserializeModels(settings.getCachedModels(agent))
                val opts = AgentModelDiscoveryParser.buildModelOptions(cached)
                modelLabels[agent] = AgentModelDiscoveryParser.shortModelDisplayName(settings.getSelectedModelId(agent), opts)
            }

            val providers = UsageCalculator.computePerProvider(
                installedAgents = installed,
                rollups = rollups,
                sessionsByAgent = sessionsByAgent,
                activeModelLabels = modelLabels,
                activeAgentId = _uiState.value.activeAgentId,
                activeConversationMessages = _uiState.value.messages
            )
            val metrics = UsageCalculator.compute(
                messages = _uiState.value.messages,
                runtimeSizeBytes = runtimeBytes,
                todayTurns = turns,
                todayChars = chars,
                totalConversations = totalConvs,
                providers = providers
            )
            val effectiveMetrics = if (_uiState.value.activeAgentId == AgentId.AGY && _uiState.value.liveContextPercent > 0) {
                metrics.copy(
                    contextPercent = maxOf(metrics.contextPercent, _uiState.value.liveContextPercent),
                    providers = metrics.providers.map { p ->
                        if (p.agentId == AgentId.AGY) {
                            p.copy(contextPercent = maxOf(p.contextPercent, _uiState.value.liveContextPercent))
                        } else p
                    }
                )
            } else metrics

            _uiState.update { state ->
                state.copy(
                    usageMetrics = effectiveMetrics,
                    baseRuntimeSizeBytes = runtimeBytes,
                    agyQuota = state.agyQuota ?: cachedQuota,
                    agyAccount = resolvedAccount,
                    isLoadingUsage = if (fetchLiveQuota) state.isLoadingUsage else false
                )
            }
            if (fetchLiveQuota) {
                fetchLiveAgyQuota(cachedQuota)
            }
        }
    }

    private fun fetchLiveAgyQuota(cachedFallback: AgyQuotaSnapshot?) {
        if (liveQuotaFetchJob?.isActive == true) return
        liveQuotaFetchJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!launcher.isRootfsReady()) {
                    _uiState.update {
                        it.copy(
                            isLoadingUsage = false,
                            agyQuota = AgyQuotaSnapshot(
                                source = AgyQuotaSource.ERROR,
                                errorMessage = "Linux runtime is not installed yet."
                            )
                        )
                    }
                    return@launch
                }
                val (exitCode, output) = runCatching {
                    launcher.runGuestCommand(
                        shellCommand = "agy usage --json",
                        extraEnv = app.buildAgentEnv(),
                        inactivityTimeoutMs = 30_000L
                    )
                }.getOrElse { e ->
                    -1 to (e.message ?: "Failed to execute agy usage --json")
                }
                val parsed = AgyQuotaParser.parse(output, exitCode)
                if (parsed != null) {
                    settings.agyQuotaCacheJson = AgyQuotaParser.serialize(parsed)
                    val activeAcctId = _uiState.value.activeAuthAccountId
                        ?: runCatching { launcher.authVault.loadVaultState(launcher.rootfsDir).activeAccountId }.getOrNull()
                    val updatedQuotaMapJson = if (!activeAcctId.isNullOrBlank()) {
                        com.codegram.android.data.AgyQuotaCacheByAccount.upsert(
                            settings.agyQuotaCacheByAccountJson,
                            activeAcctId,
                            parsed
                        ).also { settings.agyQuotaCacheByAccountJson = it }
                    } else {
                        settings.agyQuotaCacheByAccountJson
                    }
                    val updatedQuotaMap = com.codegram.android.data.AgyQuotaCacheByAccount.deserializeMap(updatedQuotaMapJson)
                    runCatching { db.updateAgentAuthStatus(AgentId.AGY, AuthStatus.SIGNED_IN) }
                    _uiState.update {
                        it.copy(
                            isLoadingUsage = false,
                            agyQuota = parsed,
                            agyQuotaByAccount = updatedQuotaMap
                        )
                    }
                } else {
                    val failureSource = AgyQuotaParser.classifyFailure(output, exitCode)
                    val friendlyError = AgyQuotaParser.friendlyErrorMessage(failureSource, output)
                    if (failureSource == AgyQuotaSource.SIGNED_OUT) {
                        settings.agyQuotaCacheJson = ""
                        val updatedVault = runCatching { launcher.authVault.markActiveAccountNeedsReauth() }.getOrNull()
                        _uiState.update { state ->
                            state.copy(
                                isLoadingUsage = false,
                                agyAccount = updatedVault?.activeAccount?.toAgyAccountInfo()
                                    ?: AgyAccountInfo(isSignedIn = false),
                                savedAuthAccounts = updatedVault?.accounts ?: state.savedAuthAccounts,
                                activeAuthAccountId = updatedVault?.activeAccountId ?: state.activeAuthAccountId,
                                agyQuota = AgyQuotaSnapshot(
                                    source = AgyQuotaSource.SIGNED_OUT,
                                    errorMessage = friendlyError
                                )
                            )
                        }
                    } else if (cachedFallback != null && cachedFallback.hasQuotaData) {
                        _uiState.update {
                            it.copy(
                                isLoadingUsage = false,
                                agyQuota = cachedFallback.copy(
                                    source = AgyQuotaSource.CACHED,
                                    errorMessage = friendlyError
                                )
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                isLoadingUsage = false,
                                agyQuota = AgyQuotaSnapshot(
                                    source = failureSource,
                                    errorMessage = friendlyError
                                )
                            )
                        }
                    }
                }
            } finally {
                liveQuotaFetchJob = null
            }
        }
    }

    fun refreshPluginTools() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoadingPlugins = true) }
            val ghConnected = settings.githubToken.isNotBlank()
            val probeCmd = "for t in gh node python3 git rg jq ssh; do if command -v \$t >/dev/null 2>&1; then v=\$(\$t --version 2>&1 | head -n1); echo \"OK|\$t|\$v\"; else echo \"NO|\$t|\"; fi; done"
            val (_, out) = runCatching { launcher.runGuestCommand(probeCmd, inactivityTimeoutMs = 15_000L) }
                .getOrDefault(-1 to "")
            val statusMap = out.lines()
                .mapNotNull { line ->
                    val parts = line.split("|", limit = 3)
                    if (parts.size == 3) parts[1] to ((parts[0] == "OK") to parts[2].take(36)) else null
                }
                .toMap()
            val updated = RealPluginsCatalog.baseTools().map { item ->
                val hit = statusMap[item.id]
                item.copy(
                    installed = hit?.first == true,
                    version = hit?.second.orEmpty(),
                    connected = if (item.isGitHubCli) ghConnected else false
                )
            }
            _uiState.update {
                it.copy(isLoadingPlugins = false, pluginTools = updated, isGitHubAuthorized = ghConnected)
            }
        }
    }

    /** Clean Logout: clears ONLY auth tokens/keys; preserves projects, cloned repos & chat history. */
    fun cleanLogoutAndSwitchAccount() {
        devicePollJob?.cancel()
        deviceCountdownJob?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            app.ptyAuthManager.closeSession()
            launcher.authVault.clearAllAccountsAndKeys()
            AgentId.entries.forEach { id ->
                launcher.authVault.clearAgentCredentials(id)
                db.updateAgentAuthStatus(id, AuthStatus.SIGNED_OUT)
            }
            GitHubDeviceAuthManager.wipeCredentialsFromPRoot(launcher.rootfsDir)
            settings.clearAllAuthTokensOnly()
            verifyMachine.resetToIdle()
            _uiState.update { state ->
                state.copy(
                    isGitHubAuthorized = false,
                    githubAuthState = GitHubAuthUiState(phase = GitHubAuthPhase.DISCONNECTED),
                    deviceAuthChallenge = null,
                    deviceAuthBusy = false,
                    githubRepos = emptyList(),
                    profileDisplayName = null,
                    agyQuota = null,
                    agyQuotaByAccount = emptyMap(),
                    agyAccount = AgyAccountInfo(isSignedIn = false),
                    agyVaultHasCredentials = false,
                    savedAuthAccounts = emptyList(),
                    activeAuthAccountId = null,
                    installedAgents = db.listInstalledAgents(),
                    currentScreen = safePostSignOutScreen(state.currentScreen),
                    authInProgress = false,
                    oauthLaunching = false,
                    oauthUrlDetected = null,
                    verifyButtonState = AsyncButtonState.IDLE,
                    verifyError = null,
                    authStatusMessage = "Signed out safely. All projects and chats were preserved."
                )
            }
        }
    }

    private fun safePostSignOutScreen(current: AppScreen): AppScreen = when (current) {
        AppScreen.ONBOARDING_WELCOME,
        AppScreen.ONBOARDING_BASE_SETUP,
        AppScreen.ONBOARDING_AGENT_PICKER,
        AppScreen.ONBOARDING_SIGN_IN,
        AppScreen.AGY_SIGN_IN -> AppScreen.MAIN_CHAT
        else -> current
    }

    fun toggleTheme(isDark: Boolean) {
        settings.isDarkTheme = isDark
        _uiState.update { it.copy(isDarkTheme = isDark) }
    }

    fun submitCliAuthCode(rawCode: String) {
        if (!app.cliAuthController.submitAuthCode(rawCode)) {
            showToast("Could not submit code — attach interactive login first")
        }
    }

    fun startInteractiveCliAuthFromCard(state: com.codegram.android.data.CliAuthSessionState) {
        val cmd = state.commandLabel.trim()
        if (cmd.isEmpty()) return
        val threadId = state.threadId.ifBlank { _uiState.value.activeConversationId.orEmpty() }
        val cwd = _uiState.value.workspacePath.ifBlank { "/root/workspace" }
        viewModelScope.launch(Dispatchers.IO) {
            app.cliAuthController.startInteractiveAuthSession(
                threadId = threadId,
                command = cmd,
                cwd = cwd
            )
        }
    }

    fun reopenCliAuthBrowser(context: Context) {
        app.cliAuthController.reopenBrowser(context)
    }

    fun cancelCliAuth() {
        app.cliAuthController.cancel()
    }

    fun dismissCliAuthCard() {
        app.cliAuthController.dismiss()
    }

    fun toggleKeepScreenAwake(enabled: Boolean) {
        settings.keepScreenAwake = enabled
        _uiState.update { it.copy(keepScreenAwake = enabled) }
    }

    fun updateTerminalFontSize(sizeSp: Float) {
        val clamped = com.codegram.android.pty.TerminalKeyEncoder.clampFontSizeSp(sizeSp)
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

    fun refreshAgyManagerStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            val vaultState = runCatching {
                launcher.authVault.migrateSingleAccountToMultiVaultIfNeeded(launcher.rootfsDir)
            }.getOrDefault(com.codegram.android.data.MultiAccountVaultState())
            val liveInfo = runCatching {
                launcher.authVault.readAgyAccountInfo(launcher.rootfsDir)
            }.getOrNull()
            val activeSlot = vaultState.activeAccount
            val vaultAccount = when {
                activeSlot != null -> activeSlot.toAgyAccountInfo().let { slotInfo ->
                    if (slotInfo.email.isBlank() && liveInfo != null) {
                        liveInfo.copy(isSignedIn = !activeSlot.needsReauth)
                    } else {
                        slotInfo
                    }
                }
                liveInfo != null -> liveInfo
                else -> AgyAccountInfo()
            }
            val hasVaultCreds = runCatching {
                launcher.authVault.hasExistingCredentials(AgentId.AGY)
            }.getOrDefault(false)
            val rawVersion = runCatching {
                app.agentInstaller.verifyVersion(AgentId.AGY)
            }.getOrNull()
            val cleanVersion = rawVersion?.let {
                com.codegram.android.update.AgyCliVersionParser.parseInstalledVersion(it) ?: it.trim()
            }?.takeIf { it.isNotBlank() && !it.contains("claude", ignoreCase = true) }
            if (!cleanVersion.isNullOrBlank()) {
                val existing = db.listInstalledAgents().firstOrNull { it.agentId == AgentId.AGY }
                val desiredAuth = when {
                    activeSlot?.needsReauth == true -> AuthStatus.SIGNED_OUT
                    vaultAccount.isSignedIn -> AuthStatus.SIGNED_IN
                    else -> existing?.authStatus ?: AuthStatus.SIGNED_OUT
                }
                if (existing == null || existing.version != cleanVersion || existing.authStatus != desiredAuth) {
                    db.upsertInstalledAgent(
                        InstalledAgent(
                            agentId = AgentId.AGY,
                            version = cleanVersion,
                            installedAt = existing?.installedAt ?: System.currentTimeMillis(),
                            isActive = true,
                            authStatus = desiredAuth
                        )
                    )
                }
            }
            val prunedQuotaJson = com.codegram.android.data.AgyQuotaCacheByAccount.prune(
                settings.agyQuotaCacheByAccountJson,
                vaultState.accounts.map { it.accountId }.toSet()
            )
            if (prunedQuotaJson != settings.agyQuotaCacheByAccountJson) {
                settings.agyQuotaCacheByAccountJson = prunedQuotaJson
            }
            val quotaByAccount = com.codegram.android.data.AgyQuotaCacheByAccount.deserializeMap(prunedQuotaJson)
            val vaultSummary = runCatching { launcher.authVault.computeVaultStorageSummary() }.getOrNull()
            val tempCacheBytes = runCatching { launcher.computeSafeTempCacheBytes() }.getOrDefault(0L)
            _uiState.update {
                it.copy(
                    installedAgents = db.listInstalledAgents(),
                    agyAccount = vaultAccount,
                    agyVaultHasCredentials = hasVaultCreds,
                    savedAuthAccounts = vaultState.accounts,
                    activeAuthAccountId = vaultState.activeAccountId,
                    agyQuotaByAccount = quotaByAccount,
                    vaultStorageBytes = vaultSummary?.encryptedBytes ?: 0L,
                    safeTempCacheBytes = tempCacheBytes
                )
            }
        }
    }

    /**
     * Backs up the active account into its encrypted slot, marks add-account pending
     * (so Cancel/crash restores it with zero re-login), clears live credential files,
     * and launches official `PtyAuthManager` Google OAuth.
     */
    /** Safely clears disposable temp downloads & apt `.deb` caches without touching RootFS, workspace, or Auth Vault. */
    fun clearSafeRuntimeCaches() {
        viewModelScope.launch(Dispatchers.IO) {
            val freed = runCatching { launcher.clearSafeTempCaches() }.getOrDefault(0L)
            val remaining = runCatching { launcher.computeSafeTempCacheBytes() }.getOrDefault(0L)
            val runtimeBytes = runCatching { launcher.computeRuntimeSizeBytes() }.getOrDefault(_uiState.value.baseRuntimeSizeBytes)
            val freedLabel = com.codegram.android.data.AgyQuotaParser.formatStorageSize(freed)
            _uiState.update {
                it.copy(
                    safeTempCacheBytes = remaining,
                    baseRuntimeSizeBytes = runtimeBytes,
                    statusToast = if (freed > 0L) "Cleared $freedLabel temporary cache" else "Temporary cache already clean"
                )
            }
        }
    }

    fun startAddAgyAccountFlow(returnScreen: AppScreen = AppScreen.AGENT_ACCOUNT_AUTH) {
        viewModelScope.launch(Dispatchers.IO) {
            app.ptyAuthManager.closeSession()
            val prep = launcher.authVault.prepareForAddAccount(rootfsDir = launcher.rootfsDir)
            if (!prep.ready) {
                _uiState.update {
                    it.copy(statusToast = prep.error ?: "Could not prepare Auth Vault for adding an account.")
                }
                return@launch
            }
            launch(Dispatchers.Main) {
                selectActiveAgent(AgentId.AGY)
                openAgentSignIn(returnScreen)
            }
        }
    }

    /**
     * Launches Google OAuth to re-authenticate an expired account in place (matching
     * normalized email updates its existing slot without overwriting other accounts).
     */
    fun startReauthAgyAccount(accountId: String, returnScreen: AppScreen = AppScreen.AGENT_ACCOUNT_AUTH) {
        startAddAgyAccountFlow(returnScreen = returnScreen)
    }

    /**
     * Atomically swaps the selected saved account's encrypted credential snapshot into `agy`'s
     * live auth locations and persists `activeAccountId` with zero re-login.
     */
    fun switchAgyAccount(accountId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            switchAgyAccountAndVerify(accountId)
        }
    }

    /**
     * Performs an atomic Auth Vault account switch and returns the verified result so callers
     * (like Jarvis) NEVER claim an account switched unless `activeAccountId` actually updated.
     */
    suspend fun switchAgyAccountAndVerify(accountId: String): com.codegram.android.data.AccountSwitchResult =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            app.ptyAuthManager.closeSession()
            val res = launcher.authVault.switchToAccount(accountId)
            when (res) {
                is com.codegram.android.data.AccountSwitchResult.Switched -> {
                    val quotaByAccount = com.codegram.android.data.AgyQuotaCacheByAccount.deserializeMap(
                        settings.agyQuotaCacheByAccountJson
                    )
                    val targetCachedQuota = quotaByAccount[res.account.accountId]
                    settings.agyQuotaCacheJson = targetCachedQuota?.let { AgyQuotaParser.serialize(it) }.orEmpty()
                    app.restartAgentBridgeWithFreshEnv()
                    val acct = res.account
                    val nextAuth = if (acct.needsReauth) AuthStatus.SIGNED_OUT else AuthStatus.SIGNED_IN
                    db.updateAgentAuthStatus(AgentId.AGY, nextAuth)
                    val vaultState = launcher.authVault.loadVaultState(launcher.rootfsDir)
                    val hasCreds = launcher.authVault.hasExistingCredentials(AgentId.AGY)
                    val onUsageScreen = _uiState.value.currentScreen == AppScreen.SETTINGS_USAGE
                    _uiState.update {
                        it.copy(
                            installedAgents = db.listInstalledAgents(),
                            agyAccount = acct.toAgyAccountInfo(),
                            agyVaultHasCredentials = hasCreds,
                            savedAuthAccounts = vaultState.accounts,
                            activeAuthAccountId = vaultState.activeAccountId,
                            agyQuota = targetCachedQuota,
                            agyQuotaByAccount = quotaByAccount,
                            statusToast = "Switched to ${acct.displayTitle}"
                        )
                    }
                    if (onUsageScreen) {
                        refreshUsageMetrics(fetchLiveQuota = true)
                    }
                    refreshModelsFromCli()
                    if (vaultState.activeAccountId == res.account.accountId) res
                    else com.codegram.android.data.AccountSwitchResult.Failed("Switch verification failed: active account did not update.")
                }
                is com.codegram.android.data.AccountSwitchResult.MissingAccount -> {
                    val vaultState = launcher.authVault.loadVaultState(launcher.rootfsDir)
                    _uiState.update {
                        it.copy(
                            savedAuthAccounts = vaultState.accounts,
                            activeAuthAccountId = vaultState.activeAccountId,
                            statusToast = "Account not found in Auth Vault"
                        )
                    }
                    res
                }
                is com.codegram.android.data.AccountSwitchResult.Failed -> {
                    val vaultState = launcher.authVault.loadVaultState(launcher.rootfsDir)
                    _uiState.update {
                        it.copy(
                            savedAuthAccounts = vaultState.accounts,
                            activeAuthAccountId = vaultState.activeAccountId,
                            statusToast = res.message
                        )
                    }
                    res
                }
            }
        }

    /**
     * Removes ONLY the specified account's encrypted slot and Keystore key.
     * Never deletes other saved accounts.
     */
    fun removeAgyAccount(accountId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val wasActive = _uiState.value.activeAuthAccountId == accountId
            val removedTitle = _uiState.value.savedAuthAccounts
                .firstOrNull { it.accountId == accountId }?.displayTitle ?: "account"
            val nextVault = launcher.authVault.removeAccount(accountId)
            val updatedQuotaJson = com.codegram.android.data.AgyQuotaCacheByAccount.remove(
                settings.agyQuotaCacheByAccountJson,
                accountId
            )
            settings.agyQuotaCacheByAccountJson = updatedQuotaJson
            val updatedQuotaMap = com.codegram.android.data.AgyQuotaCacheByAccount.deserializeMap(updatedQuotaJson)
            if (wasActive || nextVault.activeAccountId == null) {
                if (wasActive) {
                    app.ptyAuthManager.closeSession()
                    settings.agyQuotaCacheJson = ""
                    settings.clearApiKey(AgentId.AGY)
                    app.restartAgentBridgeWithFreshEnv()
                    db.updateAgentAuthStatus(AgentId.AGY, AuthStatus.SIGNED_OUT)
                }
            }
            val hasCreds = launcher.authVault.hasExistingCredentials(AgentId.AGY)
            val activeInfo = nextVault.activeAccount?.toAgyAccountInfo() ?: AgyAccountInfo()
            _uiState.update {
                it.copy(
                    installedAgents = db.listInstalledAgents(),
                    agyAccount = activeInfo,
                    agyVaultHasCredentials = hasCreds,
                    savedAuthAccounts = nextVault.accounts,
                    activeAuthAccountId = nextVault.activeAccountId,
                    agyQuota = if (wasActive) null else it.agyQuota,
                    agyQuotaByAccount = updatedQuotaMap,
                    statusToast = "Removed $removedTitle"
                )
            }
        }
    }

    fun signOutAgyAccountInPlace() {
        viewModelScope.launch(Dispatchers.IO) {
            app.ptyAuthManager.closeSession()
            val prevActiveId = _uiState.value.activeAuthAccountId
            val nextVault = launcher.authVault.signOutActiveAccount()
            settings.agyQuotaCacheJson = ""
            if (!prevActiveId.isNullOrBlank()) {
                settings.agyQuotaCacheByAccountJson = com.codegram.android.data.AgyQuotaCacheByAccount.remove(
                    settings.agyQuotaCacheByAccountJson,
                    prevActiveId
                )
            }
            val updatedQuotaMap = com.codegram.android.data.AgyQuotaCacheByAccount.deserializeMap(
                settings.agyQuotaCacheByAccountJson
            )
            settings.clearApiKey(AgentId.AGY)
            app.restartAgentBridgeWithFreshEnv()
            db.updateAgentAuthStatus(AgentId.AGY, AuthStatus.SIGNED_OUT)
            val toastMsg = if (nextVault.accounts.isNotEmpty()) {
                "Signed out active account (${nextVault.accounts.size} saved)"
            } else {
                "Signed out of Antigravity CLI"
            }
            _uiState.update {
                it.copy(
                    installedAgents = db.listInstalledAgents(),
                    agyAccount = AgyAccountInfo(),
                    agyVaultHasCredentials = false,
                    savedAuthAccounts = nextVault.accounts,
                    activeAuthAccountId = nextVault.activeAccountId,
                    agyQuota = null,
                    agyQuotaByAccount = updatedQuotaMap,
                    authLog = "",
                    authStatusMessage = toastMsg,
                    statusToast = toastMsg
                )
            }
        }
    }

    fun checkAgyUpdatesOrInstall() {
        val updateState = app.agyCliUpdateManager.state.value
        val installed = _uiState.value.installedAgents.any { it.agentId == AgentId.AGY }
        if (!installed) {
            installAgent(AgentId.AGY)
            return
        }
        if (updateState is com.codegram.android.update.AgyCliUpdateState.UpdateAvailable) {
            installAgent(AgentId.AGY)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val rawVer = runCatching { app.agentInstaller.verifyVersion(AgentId.AGY) }.getOrNull()
            val cleanVer = rawVer?.let {
                com.codegram.android.update.AgyCliVersionParser.parseInstalledVersion(it) ?: it.trim()
            }?.takeIf { it.isNotBlank() && !it.contains("claude", ignoreCase = true) }
            if (!cleanVer.isNullOrBlank()) {
                val existing = db.listInstalledAgents().firstOrNull { it.agentId == AgentId.AGY }
                db.upsertInstalledAgent(
                    InstalledAgent(
                        agentId = AgentId.AGY,
                        version = cleanVer,
                        installedAt = existing?.installedAt ?: System.currentTimeMillis(),
                        isActive = true,
                        authStatus = existing?.authStatus ?: AuthStatus.SIGNED_OUT
                    )
                )
                _uiState.update { it.copy(installedAgents = db.listInstalledAgents()) }
            }
        }
        app.agyCliUpdateManager.checkForUpdates(manual = true)
    }

    fun verifyAgyRuntime() {
        if (_uiState.value.agyRuntimeCheck.isRunning) return
        _uiState.update {
            it.copy(
                agyRuntimeCheck = AgyRuntimeCheckState(isRunning = true)
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val checks = mutableListOf<AgyRuntimeCheckItem>()
            try {
                // 1. Check agy binary in PRoot PATH
                val (binCode, binOut) = launcher.runGuestCommand(
                    shellCommand = "export PATH=\"/root/.local/bin:/usr/local/bin:\$PATH\" && command -v agy",
                    inactivityTimeoutMs = 15_000L
                )
                val binPath = binOut.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                val binOk = binCode == 0 && binPath.isNotBlank()
                checks += AgyRuntimeCheckItem(
                    label = "agy binary",
                    passed = binOk,
                    detail = if (binOk) binPath else "Not found in /root/.local/bin or PATH"
                )

                // 2. Check agy --version (normalized to real semver, e.g. 1.6.4)
                val rawVersion = if (binOk) app.agentInstaller.verifyVersion(AgentId.AGY) else null
                val version = rawVersion?.let {
                    com.codegram.android.update.AgyCliVersionParser.parseInstalledVersion(it) ?: it.trim()
                }?.takeIf { it.isNotBlank() && !it.contains("claude", ignoreCase = true) }
                val verOk = !version.isNullOrBlank()
                checks += AgyRuntimeCheckItem(
                    label = "CLI version",
                    passed = verOk,
                    detail = if (verOk) version!! else "agy --version failed or timed out"
                )
                if (verOk) {
                    val existing = db.listInstalledAgents().firstOrNull { it.agentId == AgentId.AGY }
                    db.upsertInstalledAgent(
                        InstalledAgent(
                            agentId = AgentId.AGY,
                            version = version!!,
                            installedAt = existing?.installedAt ?: System.currentTimeMillis(),
                            isActive = true,
                            authStatus = existing?.authStatus ?: AuthStatus.SIGNED_OUT
                        )
                    )
                }

                // 3. Check agy_acp_client.py bridge asset inside PRoot
                val (acpCode, acpOut) = launcher.runGuestCommand(
                    shellCommand = "test -s /opt/codegram/agy_acp_client.py && echo /opt/codegram/agy_acp_client.py",
                    inactivityTimeoutMs = 15_000L
                )
                val acpOk = acpCode == 0 && acpOut.contains("agy_acp_client.py")
                checks += AgyRuntimeCheckItem(
                    label = "ACP bridge",
                    passed = acpOk,
                    detail = if (acpOk) "/opt/codegram/agy_acp_client.py" else "Missing or empty ACP client"
                )

                // 4. Check real auth credentials in vault / PRoot
                val account = runCatching {
                    launcher.authVault.readAgyAccountInfo(launcher.rootfsDir)
                }.getOrNull() ?: AgyAccountInfo()
                val hasVaultCreds = runCatching {
                    launcher.authVault.hasExistingCredentials(AgentId.AGY)
                }.getOrDefault(false)
                checks += AgyRuntimeCheckItem(
                    label = "Authentication",
                    passed = account.isSignedIn,
                    detail = if (account.isSignedIn) account.displayTitle else "Not signed in — open Account & Authentication"
                )

                _uiState.update {
                    it.copy(
                        installedAgents = db.listInstalledAgents(),
                        agyAccount = account,
                        agyVaultHasCredentials = hasVaultCreds,
                        agyRuntimeCheck = AgyRuntimeCheckState(
                            isRunning = false,
                            checkedAtMs = System.currentTimeMillis(),
                            items = checks
                        )
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        agyRuntimeCheck = AgyRuntimeCheckState(
                            isRunning = false,
                            checkedAtMs = System.currentTimeMillis(),
                            items = checks,
                            errorMessage = t.message ?: "Runtime verification failed"
                        )
                    )
                }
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
                    agyAccount = if (agentId == AgentId.AGY) AgyAccountInfo() else it.agyAccount,
                    agyVaultHasCredentials = if (agentId == AgentId.AGY) false else it.agyVaultHasCredentials,
                    agyRuntimeCheck = if (agentId == AgentId.AGY) AgyRuntimeCheckState() else it.agyRuntimeCheck,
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
        val hasVaultCredentials = _uiState.value.agyVaultHasCredentials ||
            runCatching { launcher.authVault.hasExistingCredentials(active.agentId) }.getOrDefault(false)
        val alreadyAuthenticated = active.authStatus != AuthStatus.SIGNED_OUT || hasVaultCredentials
        if (alreadyAuthenticated) {
            settings.onboardingComplete = true
            viewModelScope.launch(Dispatchers.IO) {
                db.updateAgentAuthStatus(active.agentId, AuthStatus.SIGNED_IN)
                _uiState.update { state ->
                    state.copy(installedAgents = db.listInstalledAgents())
                }
            }
        }
        _uiState.update {
            it.copy(
                activeAgentId = active.agentId,
                currentScreen = if (alreadyAuthenticated) AppScreen.MAIN_CHAT else AppScreen.ONBOARDING_SIGN_IN,
                authStatusMessage = null
            )
        }
    }

    /** Opens the dedicated, post-onboarding Antigravity CLI sign-in screen. */
    fun openAgentSignIn(returnScreen: AppScreen? = null) {
        app.ptyAuthManager.closeSession()
        verifyMachine.resetToIdle()
        _uiState.update { state ->
            val targetReturn = when {
                returnScreen != null && returnScreen != AppScreen.AGY_SIGN_IN -> returnScreen
                state.currentScreen != AppScreen.AGY_SIGN_IN -> state.currentScreen
                else -> AppScreen.MAIN_CHAT
            }
            state.copy(
                signInReturnScreen = targetReturn,
                currentScreen = AppScreen.AGY_SIGN_IN,
                authStatusMessage = null,
                authInProgress = false,
                oauthLaunching = false,
                verifyButtonState = AsyncButtonState.IDLE,
                verifyError = null,
                oauthUrlDetected = null,
                authLog = ""
            )
        }
    }

    /** Cancels the live sign-in PTY session and restores any pending previous account. */
    fun cancelAgentSignIn(returnTo: AppScreen? = null) {
        app.ptyAuthManager.closeSession()
        verifyMachine.resetToIdle()
        viewModelScope.launch(Dispatchers.IO) {
            val restored = launcher.authVault.restorePendingAddAccountIfCancelled()
            if (restored != null) {
                app.restartAgentBridgeWithFreshEnv()
                val vaultState = launcher.authVault.loadVaultState(launcher.rootfsDir)
                val hasCreds = launcher.authVault.hasExistingCredentials(AgentId.AGY)
                _uiState.update {
                    it.copy(
                        agyAccount = restored.toAgyAccountInfo(),
                        agyVaultHasCredentials = hasCreds,
                        savedAuthAccounts = vaultState.accounts,
                        activeAuthAccountId = vaultState.activeAccountId
                    )
                }
            }
        }
        _uiState.update { state ->
            val isAuthScreen = state.currentScreen == AppScreen.AGY_SIGN_IN ||
                state.currentScreen == AppScreen.ONBOARDING_SIGN_IN
            val targetReturn = returnTo ?: when (state.currentScreen) {
                AppScreen.ONBOARDING_SIGN_IN -> AppScreen.ONBOARDING_AGENT_PICKER
                else -> state.signInReturnScreen.takeIf { it != AppScreen.AGY_SIGN_IN } ?: AppScreen.MAIN_CHAT
            }
            state.copy(
                currentScreen = if (isAuthScreen) targetReturn else state.currentScreen,
                authInProgress = false,
                oauthLaunching = false,
                verifyButtonState = AsyncButtonState.IDLE,
                verifyError = null,
                oauthUrlDetected = null,
                authStatusMessage = null
            )
        }
    }

    // --- Onboarding Step 4: Direct PTY OAuth / API Key Sign-In ---

    fun launchAgentOAuth(context: Context) {
        val agentId = _uiState.value.activeAgentId
        ForegroundRuntimeService.start(app, acquireWakeLock = true)
        verifyMachine.resetToIdle()

        _uiState.update {
            it.copy(
                authInProgress = true,
                oauthLaunching = true,
                authStatusMessage = "Opening browser for ${agentId.displayName}...",
                verifyButtonState = AsyncButtonState.IDLE,
                verifyError = null,
                oauthUrlDetected = null,
                authLog = ""
            )
        }

        // Application-scoped PTY stays alive across Custom Tabs / browser switch.
        app.ptyAuthManager.startOAuthSession(
            agentId = agentId,
            cwd = _uiState.value.workspacePath,
            extraEnv = buildAgentEnv(),
            onUrlDetected = { url ->
                viewModelScope.launch(Dispatchers.Main) {
                    _uiState.update {
                        it.copy(
                            oauthUrlDetected = url,
                            oauthLaunching = false,
                            authStatusMessage = "Complete sign-in in browser, then paste the authorization code below."
                        )
                    }
                    val launched = com.codegram.android.runtime.ExternalUrlLauncher.launch(context, url)
                    if (!launched) {
                        _uiState.update { state ->
                            state.copy(
                                authStatusMessage = "Open this URL in your browser to sign in, then paste the authorization code below."
                            )
                        }
                    }
                }
            },
            onAutoCompleted = {
                viewModelScope.launch(Dispatchers.Main) {
                    completeAgentSignIn(AuthStatus.SIGNED_IN)
                }
            },
            onError = { errMessage ->
                viewModelScope.launch(Dispatchers.Main) {
                    _uiState.update {
                        it.copy(
                            authInProgress = false,
                            oauthLaunching = false,
                            authStatusMessage = errMessage
                        )
                    }
                }
            }
        )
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

        if (PtyAuthManager.looksLikeApiKey(agentId, trimmed)) {
            val envName = PtyAuthManager.inferProviderEnvVar(agentId, trimmed)
            if (envName != null) {
                settings.setApiKey(agentId, trimmed)
                settings.setApiKeyEnvName(agentId, envName)
                app.restartAgentBridgeWithFreshEnv()
                viewModelScope.launch {
                    verifyMachine.markSuccess()
                    _uiState.update {
                        it.copy(
                            verifyButtonState = AsyncButtonState.SUCCESS,
                            authStatusMessage = "API key saved securely ($envName)."
                        )
                    }
                    delay(360L)
                    completeAgentSignIn(AuthStatus.API_KEY)
                }
                return
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            when (val outcome = app.ptyAuthManager.submitCodeAndWait(agentId, trimmed)) {
                is AuthVerifyOutcome.Verified -> {
                    verifyMachine.markSuccess()
                    _uiState.update {
                        it.copy(
                            verifyButtonState = AsyncButtonState.SUCCESS,
                            authStatusMessage = outcome.detail
                        )
                    }
                    delay(360L)
                    completeAgentSignIn(AuthStatus.SIGNED_IN)
                }
                is AuthVerifyOutcome.Failed -> {
                    verifyMachine.markError(outcome.message)
                    _uiState.update {
                        it.copy(
                            verifyButtonState = AsyncButtonState.ERROR,
                            verifyError = outcome.message,
                            authLog = outcome.authLog,
                            authShakeTrigger = it.authShakeTrigger + 1
                        )
                    }
                }
            }
        }
    }

    private fun completeAgentSignIn(status: AuthStatus) {
        val agentId = _uiState.value.activeAgentId
        val detectedEmail = app.ptyAuthManager.snapshot.value.detectedEmail
        viewModelScope.launch(Dispatchers.IO) {
            val capturedSlot = if (agentId == AgentId.AGY) {
                launcher.authVault.captureActiveCredentialsAsSlot(
                    rootfsDir = launcher.rootfsDir,
                    fallbackEmail = detectedEmail
                )
            } else null
            val vaultState = launcher.authVault.loadVaultState(launcher.rootfsDir)
            if (agentId == AgentId.AGY) {
                settings.agyQuotaCacheJson = ""
            }
            db.updateAgentAuthStatus(agentId, status)
            settings.onboardingComplete = true
            app.ptyAuthManager.closeSession()
            app.restartAgentBridgeWithFreshEnv()
            verifyMachine.resetToIdle()
            val hasCreds = launcher.authVault.hasExistingCredentials(AgentId.AGY)
            val resolvedAgyAccount = capturedSlot?.toAgyAccountInfo()
                ?: vaultState.activeAccount?.toAgyAccountInfo()
                ?: launcher.authVault.readAgyAccountInfo(launcher.rootfsDir)
                ?: AgyAccountInfo(email = detectedEmail, authMethod = "google_oauth", isSignedIn = true)
            _uiState.update { state ->
                val targetReturn = when {
                    state.currentScreen == AppScreen.ONBOARDING_SIGN_IN -> AppScreen.MAIN_CHAT
                    state.currentScreen == AppScreen.AGY_SIGN_IN ->
                        state.signInReturnScreen.takeIf { it != AppScreen.AGY_SIGN_IN } ?: AppScreen.MAIN_CHAT
                    else -> state.currentScreen
                }
                state.copy(
                    authInProgress = false,
                    oauthLaunching = false,
                    oauthUrlDetected = null,
                    verifyButtonState = AsyncButtonState.IDLE,
                    verifyError = null,
                    authStatusMessage = null,
                    agyAccount = if (agentId == AgentId.AGY) resolvedAgyAccount else state.agyAccount,
                    agyVaultHasCredentials = if (agentId == AgentId.AGY) hasCreds else state.agyVaultHasCredentials,
                    savedAuthAccounts = if (agentId == AgentId.AGY) vaultState.accounts else state.savedAuthAccounts,
                    activeAuthAccountId = if (agentId == AgentId.AGY) vaultState.activeAccountId else state.activeAuthAccountId,
                    agyQuota = if (agentId == AgentId.AGY) null else state.agyQuota,
                    installedAgents = db.listInstalledAgents(),
                    currentScreen = targetReturn,
                    statusToast = if (agentId == AgentId.AGY && capturedSlot != null) {
                        "Signed in as ${capturedSlot.displayTitle}"
                    } else state.statusToast
                )
            }
            // Auto-discover real supported models immediately after successful auth.
            refreshModelsFromCli()
            refreshAgyManagerStatus()
        }
    }

    fun signOutActiveAgent() {
        val agentId = _uiState.value.activeAgentId
        viewModelScope.launch(Dispatchers.IO) {
            app.ptyAuthManager.closeSession()
            val nextVault = if (agentId == AgentId.AGY) {
                settings.agyQuotaCacheJson = ""
                launcher.authVault.signOutActiveAccount()
            } else {
                launcher.authVault.clearAgentCredentials(agentId)
                null
            }
            settings.clearApiKey(agentId)
            app.restartAgentBridgeWithFreshEnv()
            db.updateAgentAuthStatus(agentId, AuthStatus.SIGNED_OUT)
            verifyMachine.resetToIdle()
            _uiState.update { state ->
                state.copy(
                    installedAgents = db.listInstalledAgents(),
                    agyAccount = if (agentId == AgentId.AGY) AgyAccountInfo() else state.agyAccount,
                    agyVaultHasCredentials = if (agentId == AgentId.AGY) false else state.agyVaultHasCredentials,
                    savedAuthAccounts = nextVault?.accounts ?: state.savedAuthAccounts,
                    activeAuthAccountId = if (agentId == AgentId.AGY) nextVault?.activeAccountId else state.activeAuthAccountId,
                    agyQuota = if (agentId == AgentId.AGY) null else state.agyQuota,
                    currentScreen = safePostSignOutScreen(state.currentScreen),
                    authInProgress = false,
                    oauthLaunching = false,
                    oauthUrlDetected = null,
                    verifyButtonState = AsyncButtonState.IDLE,
                    verifyError = null,
                    authLog = "",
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

    private fun snapshotCurrentDraft(st: MainUiState = _uiState.value): com.codegram.android.data.ComposerDraft {
        return com.codegram.android.data.ComposerDraft(
            draftKey = st.activeDraftKey,
            mode = st.sessionMode,
            inputText = st.draftText,
            pastedBlocks = st.pastedBlocks,
            attachments = st.attachments,
            updatedAt = System.currentTimeMillis()
        )
    }

    private fun scheduleDraftAutoSave() {
        isDraftDirty = true
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch(Dispatchers.IO) {
            delay(200L)
            val snap = snapshotCurrentDraft()
            runCatching { db.saveComposerDraft(snap) }
            val ids = runCatching { db.listDraftChatIds() }.getOrDefault(_uiState.value.draftChatIds)
            _uiState.update { it.copy(draftChatIds = ids) }
            isDraftDirty = false
        }
    }

    /** Synchronous lifecycle flush for ON_PAUSE / ON_STOP and screen/tab switches. */
    fun flushCurrentDraftNow() {
        draftSaveJob?.cancel()
        draftSaveJob = null
        val snap = snapshotCurrentDraft()
        if (isDraftDirty || !snap.isEmpty) {
            runCatching { db.saveComposerDraft(snap) }
            val ids = runCatching { db.listDraftChatIds() }.getOrDefault(_uiState.value.draftChatIds)
            _uiState.update { it.copy(draftChatIds = ids) }
            isDraftDirty = false
        }
    }

    private fun loadDraftIntoUi(draftKey: String, mode: com.codegram.android.data.SessionMode) {
        val loaded = runCatching { db.getComposerDraft(draftKey) }.getOrNull()
        val legacyText = if (loaded == null) {
            settings.getDraft(if (draftKey.startsWith("__home_")) "new" else draftKey)
        } else ""
        _uiState.update { st ->
            st.copy(
                activeDraftKey = draftKey,
                sessionMode = mode,
                draftText = loaded?.inputText ?: legacyText,
                pastedBlocks = loaded?.pastedBlocks.orEmpty(),
                attachments = loaded?.attachments.orEmpty(),
                draftHydrationVersion = st.draftHydrationVersion + 1
            )
        }
        isDraftDirty = false
    }

    fun setSessionMode(mode: com.codegram.android.data.SessionMode) {
        val st = _uiState.value
        val activeConvId = st.activeConversationId
        if (activeConvId == null && st.sessionMode != mode) {
            flushCurrentDraftNow()
            app.setActiveSessionMode(mode)
            val nextKey = com.codegram.android.data.ComposerDraftKeys.resolve(null, mode)
            loadDraftIntoUi(nextKey, mode)
            if (mode == com.codegram.android.data.SessionMode.TASK) {
                settings.githubRepoSlug = ""
                settings.activeBranch = "Default"
                _uiState.update {
                    it.copy(
                        githubRepoSlug = "",
                        activeBranch = "Default",
                        repoLocked = false
                    )
                }
            }
        } else {
            app.setActiveSessionMode(mode)
            _uiState.update { it.copy(sessionMode = mode) }
            scheduleDraftAutoSave()
        }
    }

    fun startNewChat() {
        flushCurrentDraftNow()
        stopLiveBuildPolling()
        app.startNewChat()
        settings.githubRepoSlug = ""
        settings.activeBranch = "Default"
        settings.activeWorkspacePath = com.codegram.android.data.ThreadScopedApkRegistry.DEFAULT_WORKSPACE
        val nextKey = com.codegram.android.data.ComposerDraftKeys.HOME_CHAT
        val loaded = runCatching { db.getComposerDraft(nextKey) }.getOrNull()
        val legacyDraft = if (loaded == null) settings.getDraft("new") else ""
        _uiState.update {
            it.copy(
                activeConversationId = null,
                messages = emptyList(),
                attachments = loaded?.attachments.orEmpty(),
                pastedBlocks = loaded?.pastedBlocks.orEmpty(),
                draftText = loaded?.inputText ?: legacyDraft,
                activeDraftKey = nextKey,
                draftHydrationVersion = it.draftHydrationVersion + 1,
                sessionMode = com.codegram.android.data.SessionMode.CHAT,
                githubRepoSlug = "",
                workspacePath = com.codegram.android.data.ThreadScopedApkRegistry.DEFAULT_WORKSPACE,
                activeBranch = "Default",
                repoLocked = false,
                detectedBuiltApks = emptyList(),
                actionMenuMessage = null,
                browserEnabled = false,
                liveBuildSnapshot = com.codegram.android.data.LiveBuildSnapshot(),
                currentScreen = AppScreen.MAIN_CHAT
            )
        }
        isDraftDirty = false
    }

    fun dismissDeleteRepoDialog() {
        _uiState.update {
            it.copy(
                pendingDeleteRepoSlug = null,
                isDeletingRepo = false,
                deleteRepoNeedsScopeUpgrade = false,
                deleteRepoError = ""
            )
        }
    }

    fun upgradeGitHubPermissionsForDelete() {
        dismissDeleteRepoDialog()
        startGitHubDeviceOAuth()
    }

    fun confirmDeletePendingRepo() {
        val slug = _uiState.value.pendingDeleteRepoSlug ?: return
        val token = settings.githubToken
        if (token.isBlank()) {
            _uiState.update {
                it.copy(
                    deleteRepoNeedsScopeUpgrade = true,
                    deleteRepoError = "GitHub is not connected."
                )
            }
            return
        }
        _uiState.update { it.copy(isDeletingRepo = true, deleteRepoError = "") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = GitHubRestClient.deleteRepo(token, slug)
            res.onSuccess {
                val activeConvId = _uiState.value.activeConversationId
                if (_uiState.value.githubRepoSlug.equals(slug, ignoreCase = true)) {
                    settings.githubRepoSlug = ""
                    settings.activeBranch = "Default"
                    if (!activeConvId.isNullOrBlank()) {
                        runCatching {
                            db.updateConversationRepoLock(activeConvId, null, "Default", "/root/workspace", locked = false)
                        }
                    }
                }
                _uiState.update {
                    it.copy(
                        pendingDeleteRepoSlug = null,
                        isDeletingRepo = false,
                        deleteRepoNeedsScopeUpgrade = false,
                        deleteRepoError = "",
                        githubRepoSlug = if (it.githubRepoSlug.equals(slug, ignoreCase = true)) "" else it.githubRepoSlug,
                        repoLocked = if (it.githubRepoSlug.equals(slug, ignoreCase = true)) false else it.repoLocked,
                        statusToast = "Deleted repository $slug"
                    )
                }
            }.onFailure { err ->
                val needsUpgrade = err is GitHubRestClient.MissingDeleteScopeException
                _uiState.update {
                    it.copy(
                        isDeletingRepo = false,
                        deleteRepoNeedsScopeUpgrade = needsUpgrade,
                        deleteRepoError = err.message ?: "Failed to delete repository."
                    )
                }
            }
        }
    }

    private data class ThreadHydration(
        val conv: Conversation,
        val messages: List<ChatMessage>,
        val taskTrees: Map<String, com.codegram.android.data.TaskExecutionTreeState>,
        val draft: com.codegram.android.data.ComposerDraft?,
        val legacyDraft: String,
        val modelId: String,
        val models: List<ModelOption>,
        val repoLocked: Boolean,
        val isGenerating: Boolean,
        val isStopping: Boolean,
        val pendingApproval: ApprovalRequest?,
        val activePlanItems: List<com.codegram.android.data.TaskChecklistItem>,
        val activeCiStatus: String,
        val liveContextPercent: Int
    )

    fun openConversationById(chatId: String) {
        selectThread(chatId)
    }

    fun openConversation(conv: Conversation) {
        selectThread(conv.id, conv)
    }

    /**
     * Single atomic thread activation path used by drawer taps, notification deep links,
     * and startup resume. Loads conversation header + repo lock chip + SQLite/live messages
     * off the main thread and swaps them into UI state in one update, never half-restored.
     */
    fun selectThread(threadId: String, conversationOverride: Conversation? = null) {
        val cleanId = threadId.trim()
        if (cleanId.isEmpty()) return
        flushCurrentDraftNow()
        val seq = ++threadSelectionSeq
        threadSelectionJob?.cancel()
        _uiState.update { it.copy(isLoadingMessages = true) }
        threadSelectionJob = viewModelScope.launch {
            val hydration = withContext(Dispatchers.IO) {
                runCatching {
                    // Always read the fresh SQLite row first so header, lock chip and repo
                    // metadata are never stale relative to messages; fall back to the caller
                    // only for transient unsaved rows.
                    val conv = runCatching { db.getConversation(cleanId) }.getOrNull()
                        ?: conversationOverride
                        ?: return@withContext null
                    val handle = app.sessionManager.getHandle(conv.id)
                    val messages = if (handle != null) {
                        handle.messages.value
                    } else {
                        db.listMessages(conv.id)
                    }
                    val trees = if (conv.sessionMode == com.codegram.android.data.SessionMode.TASK) {
                        if (handle != null) {
                            handle.executionTrees.value
                        } else {
                            runCatching { db.listTaskExecutionTreesForChat(conv.id) }.getOrDefault(emptyMap())
                        }
                    } else {
                        emptyMap()
                    }
                    val draft = runCatching { db.getComposerDraft(conv.id) }.getOrNull()
                    val legacyDraft = if (draft == null) settings.getDraft(conv.id) else ""
                    val modelId = settings.getSelectedModelId(conv.agentId)
                    val models = buildModelOptions(settings.getCachedModels(conv.agentId))
                    val cleanRepo = com.codegram.android.data.LiveBuildRepoDetector.normalizeRepoSlug(conv.repoFullName)
                    if (!conv.repoFullName.isNullOrBlank() && cleanRepo.isBlank()) {
                        runCatching {
                            db.updateConversationRepoLock(
                                id = conv.id,
                                repoFullName = null,
                                branch = conv.repoBranch,
                                workspacePath = conv.workspacePath,
                                locked = conv.repoLocked
                            )
                        }
                    }
                    val hydratedConv = if (cleanRepo.isBlank()) {
                        conv.copy(repoFullName = null)
                    } else {
                        conv.copy(repoFullName = cleanRepo)
                    }
                    val locked = com.codegram.android.data.TaskRepoLockPolicy.resolveLockedOnRestore(
                        sessionMode = hydratedConv.sessionMode,
                        storedLocked = hydratedConv.repoLocked,
                        repoFullName = hydratedConv.repoFullName
                    )
                    ThreadHydration(
                        conv = hydratedConv,
                        messages = messages,
                        taskTrees = trees,
                        draft = draft,
                        legacyDraft = legacyDraft,
                        modelId = modelId,
                        models = models,
                        repoLocked = locked,
                        isGenerating = handle?.isGenerating?.value ?: false,
                        isStopping = handle?.isStopping?.value ?: false,
                        pendingApproval = handle?.pendingApproval?.value,
                        activePlanItems = handle?.activePlanItems?.value?.takeIf { it.isNotEmpty() }
                            ?: com.codegram.android.data.InputBarPlanCardLogic.restorePlanForChat(
                                rawSavedPlansJson = settings.savedPlanCardsByChatJson,
                                chatId = hydratedConv.id,
                                trees = trees,
                                finalizeDeadTurn = handle == null
                            ),
                        activeCiStatus = handle?.ciStatusText?.value.orEmpty(),
                        liveContextPercent = handle?.liveContextPercent?.value ?: 0
                    )
                }.getOrNull()
            }
            if (seq != threadSelectionSeq) return@launch
            if (hydration == null) {
                _uiState.update { if (threadSelectionSeq == seq) it.copy(isLoadingMessages = false) else it }
                return@launch
            }
            applyThreadHydration(hydration)
        }
    }

    private fun applyThreadHydration(h: ThreadHydration) {
        val conv = h.conv
        // Keep app-scope active thread + messages synchronized in the same main-thread turn
        // as the UI update so observers never publish a partial header/empty body.
        app.openConversationHydrated(conv, h.messages, h.taskTrees)
        _uiState.update { st ->
            val mergedConvs = st.conversations.map { if (it.id == conv.id) conv else it }.let { list ->
                if (list.none { it.id == conv.id }) listOf(conv) + list else list
            }
            st.copy(
                activeAgentId = conv.agentId,
                activeConversationId = conv.id,
                messages = h.messages,
                isLoadingMessages = false,
                taskExecutionTrees = h.taskTrees,
                isGenerating = h.isGenerating,
                isStopping = h.isStopping,
                pendingApproval = h.pendingApproval,
                activePlanItems = h.activePlanItems,
                activeCiStatus = h.activeCiStatus,
                liveContextPercent = h.liveContextPercent,
                githubRepoSlug = com.codegram.android.data.LiveBuildRepoDetector.normalizeRepoSlug(conv.repoFullName),
                activeBranch = conv.repoBranch?.trim()?.takeIf { it.isNotBlank() && !it.equals("Default", ignoreCase = true) } ?: "Default",
                workspacePath = conv.workspacePath.ifBlank { com.codegram.android.data.ThreadScopedApkRegistry.DEFAULT_WORKSPACE },
                detectedBuiltApks = app.apksForConversation(conv.id),
                actionMenuMessage = null,
                liveBuildSnapshot = com.codegram.android.data.LiveBuildSnapshot(),
                repoLocked = h.repoLocked,
                activeDraftKey = conv.id,
                draftText = h.draft?.inputText ?: h.legacyDraft,
                pastedBlocks = h.draft?.pastedBlocks.orEmpty(),
                attachments = h.draft?.attachments.orEmpty(),
                draftHydrationVersion = st.draftHydrationVersion + 1,
                selectedModelId = h.modelId,
                availableModels = h.models,
                sessionMode = conv.sessionMode,
                browserEnabled = conv.browserEnabled,
                currentScreen = AppScreen.MAIN_CHAT,
                conversations = mergedConvs
            )
        }
        isDraftDirty = false
        val hydrationSlug = com.codegram.android.data.LiveBuildRepoDetector.normalizeRepoSlug(conv.repoFullName)
        if (conv.sessionMode == com.codegram.android.data.SessionMode.TASK && hydrationSlug.isNotBlank()) {
            startLiveBuildPolling(hydrationSlug, extendGraceWindow = false)
        } else {
            stopLiveBuildPolling()
        }
    }

    private val attachedImageSourceKeys = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val attachedImageHashes = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun attachImageUris(items: List<Pair<Uri, String>>) {
        if (items.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val currentList = _uiState.value.attachments
            val activeIds = currentList.map { it.id }.toSet()
            attachedImageSourceKeys.keys.retainAll(activeIds)
            attachedImageHashes.keys.retainAll(activeIds)

            val existingImageAtts = currentList.filter { it.isImage }
            val existingKeys = attachedImageSourceKeys.values.toSet()
            val existingHashes = mutableSetOf<String>()
            for (att in existingImageAtts) {
                val cached = attachedImageHashes[att.id]
                val hash = cached ?: if (att.hostPath.isNotBlank()) {
                    app.computeFileSha256(att.hostPath)?.also { attachedImageHashes[att.id] = it }
                } else {
                    null
                }
                if (!hash.isNullOrBlank()) existingHashes.add(hash)
            }

            val plan = com.codegram.android.data.MultiPhotoSelectionLogic.planImageBatch(
                existingCount = existingImageAtts.size,
                existingKeys = existingKeys,
                candidateUris = items.map { it.first.toString() }
            )
            if (plan.acceptedUris.isEmpty()) {
                plan.toastMessage?.let { msg -> _uiState.update { it.copy(statusToast = msg) } }
                return@launch
            }

            val byUri = items.associateBy { it.first.toString() }
            val staged = mutableListOf<ChatAttachment>()
            val stagedHashes = mutableMapOf<String, String>()
            val stagedSourceKeys = mutableMapOf<String, String>()
            val batchSeenHashes = existingHashes.toMutableSet()
            var contentDuplicates = 0
            var failedCount = 0

            // Compress sequentially on IO to keep peak bitmap RAM minimal on 4 GB devices.
            for (uriKey in plan.acceptedUris) {
                val (uri, displayName) = byUri[uriKey] ?: continue
                val saved = app.copyAttachmentToWorkspace(uri, displayName, isImage = true)
                if (saved == null) {
                    failedCount++
                    continue
                }
                val hash = app.computeFileSha256(saved.hostPath).orEmpty()
                if (hash.isNotEmpty() && !batchSeenHashes.add(hash)) {
                    runCatching { File(saved.hostPath).delete() }
                    contentDuplicates++
                    continue
                }
                staged.add(saved)
                if (hash.isNotEmpty()) stagedHashes[saved.id] = hash
                stagedSourceKeys[saved.id] = uriKey
            }

            if (staged.isEmpty()) {
                val fallbackToast = when {
                    contentDuplicates > 0 -> "Photo already attached"
                    failedCount > 0 -> "Could not attach photo(s)."
                    else -> plan.toastMessage
                }
                fallbackToast?.let { msg -> _uiState.update { it.copy(statusToast = msg) } }
                return@launch
            }

            var appendResult: com.codegram.android.data.MultiPhotoSelectionLogic.AppendResult? = null
            _uiState.update { state ->
                val result = com.codegram.android.data.MultiPhotoSelectionLogic.appendImagesWithCap(
                    existing = state.attachments,
                    incoming = staged,
                    existingHashes = existingHashes,
                    incomingHashes = stagedHashes
                )
                appendResult = result
                val toast = result.toastMessage ?: com.codegram.android.data.MultiPhotoSelectionLogic.formatSelectionLimitToast(
                    addedCount = result.added.count { it.isImage },
                    totalCount = com.codegram.android.data.MultiPhotoSelectionLogic.imageCount(result.merged),
                    skippedDuplicates = plan.skippedDuplicates + contentDuplicates + result.rejectedDuplicates.size,
                    droppedOverLimit = plan.droppedOverLimit + result.rejectedOverLimit.size
                ) ?: if (failedCount > 0) "Attached ${result.added.size} photo(s); $failedCount failed." else null
                state.copy(
                    attachments = result.merged,
                    statusToast = toast ?: state.statusToast
                )
            }
            appendResult?.let { res ->
                res.added.forEach { att ->
                    stagedSourceKeys[att.id]?.let { attachedImageSourceKeys[att.id] = it }
                    stagedHashes[att.id]?.let { attachedImageHashes[att.id] = it }
                }
                (res.rejectedDuplicates + res.rejectedOverLimit).forEach { rejected ->
                    runCatching { File(rejected.hostPath).delete() }
                }
            }
            scheduleDraftAutoSave()
        }
    }

    fun attachUri(uri: Uri, displayName: String, isImage: Boolean) {
        if (isImage) {
            attachImageUris(listOf(uri to displayName))
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val saved = app.copyAttachmentToWorkspace(uri, displayName, isImage = false)
            if (saved != null) {
                _uiState.update { it.copy(attachments = it.attachments + saved) }
                scheduleDraftAutoSave()
            } else {
                _uiState.update { it.copy(statusToast = "Could not attach file.") }
            }
        }
    }

    fun removeAttachment(id: String) {
        attachedImageSourceKeys.remove(id)
        attachedImageHashes.remove(id)
        _uiState.update {
            it.copy(attachments = com.codegram.android.data.MultiPhotoSelectionLogic.removeAttachmentById(it.attachments, id))
        }
        scheduleDraftAutoSave()
    }

    fun addPastedBlock(block: com.codegram.android.data.PastedPromptBlock) {
        _uiState.update { it.copy(pastedBlocks = it.pastedBlocks + block) }
        // Immediately persist pasted card so nothing is lost on abrupt kill
        flushCurrentDraftNow()
    }

    fun removePastedBlock(id: String) {
        _uiState.update { it.copy(pastedBlocks = it.pastedBlocks.filterNot { b -> b.id == id }) }
        flushCurrentDraftNow()
    }

    private fun hasAuthenticatedActiveAgent(state: MainUiState = _uiState.value): Boolean {
        val active = state.installedAgents.firstOrNull { it.agentId == state.activeAgentId }
            ?: state.installedAgents.firstOrNull { it.isActive }
            ?: state.installedAgents.firstOrNull()
        if (active != null && active.authStatus != AuthStatus.SIGNED_OUT) return true
        if (state.agyAccount.isSignedIn || state.agyVaultHasCredentials) return true
        val agentId = active?.agentId ?: state.activeAgentId
        return runCatching { launcher.authVault.hasExistingCredentials(agentId) }.getOrDefault(false)
    }

    fun promptQueueState(threadId: String?): StateFlow<com.codegram.android.pty.PromptQueueState> =
        app.sessionManager.promptQueueState(threadId.orEmpty())

    fun promotingQueuedPrompt(threadId: String?): StateFlow<com.codegram.android.pty.QueuedPrompt?> =
        app.sessionManager.promotingQueuedPrompt(threadId.orEmpty())

    fun isQueuedSendNextBlocked(threadId: String?): Boolean {
        val id = threadId?.takeIf { it.isNotBlank() } ?: return true
        val st = _uiState.value
        return st.pendingApproval != null ||
            st.pendingInterviewConfirmation != null ||
            app.isQueueDispatchBlocked(id)
    }

    fun enqueuePrompt(rawPrompt: String) {
        if (!_uiState.value.baseRuntimeReady && _uiState.value.isBaseSetupRunning) {
            val pct = _uiState.value.setupProgress.percent
            _uiState.update {
                it.copy(statusToast = "Linux runtime is still installing ($pct%). Try again once ready.")
            }
            return
        }
        val attached = _uiState.value.attachments
        val pasted = _uiState.value.pastedBlocks
        if (rawPrompt.isBlank() && attached.isEmpty() && pasted.isEmpty()) return
        if (!hasAuthenticatedActiveAgent()) {
            _uiState.update { it.copy(statusToast = "Sign in to Antigravity CLI to send prompts.") }
            openAgentSignIn(AppScreen.MAIN_CHAT)
            return
        }
        val threadId = _uiState.value.activeConversationId?.takeIf { it.isNotBlank() }
            ?: app.activeConversationId.value?.takeIf { it.isNotBlank() }
        if (threadId == null) {
            sendPrompt(rawPrompt)
            return
        }
        when (app.sessionManager.enqueueQueuedPrompt(threadId, rawPrompt, attached, pasted)) {
            is com.codegram.android.pty.QueueEnqueueResult.Enqueued -> {
                val outgoingKey = _uiState.value.activeDraftKey
                val legacyKey = _uiState.value.activeConversationId ?: "new"
                draftSaveJob?.cancel()
                draftSaveJob = null
                isDraftDirty = false
                settings.saveDraft(legacyKey, "")
                val shouldLockRepo = com.codegram.android.data.TaskRepoLockPolicy.shouldLockOnPromptDispatch(
                    sessionMode = _uiState.value.sessionMode,
                    repoFullName = _uiState.value.githubRepoSlug,
                    localWorkspacePath = _uiState.value.workspacePath
                )
                attachedImageSourceKeys.clear()
                attachedImageHashes.clear()
                _uiState.update {
                    it.copy(
                        attachments = emptyList(),
                        pastedBlocks = emptyList(),
                        draftText = "",
                        repoLocked = it.repoLocked || shouldLockRepo,
                        draftHydrationVersion = it.draftHydrationVersion + 1,
                        currentScreen = AppScreen.MAIN_CHAT
                    )
                }
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching { db.deleteComposerDraft(outgoingKey) }
                    val ids = runCatching { db.listDraftChatIds() }.getOrDefault(emptySet())
                    _uiState.update { it.copy(draftChatIds = ids) }
                }
            }
            is com.codegram.android.pty.QueueEnqueueResult.RejectedFull -> {
                _uiState.update {
                    it.copy(
                        statusToast = "Queue is full (max 10 prompts).",
                        draftHydrationVersion = it.draftHydrationVersion + 1
                    )
                }
            }
            com.codegram.android.pty.QueueEnqueueResult.RejectedEmpty -> Unit
        }
    }

    fun removeQueuedPrompt(itemId: String) {
        val threadId = _uiState.value.activeConversationId ?: return
        app.sessionManager.removeQueuedPrompt(threadId, itemId)
    }

    fun editQueuedPrompt(itemId: String) {
        val state = _uiState.value
        val threadId = state.activeConversationId ?: return
        val item = app.sessionManager.popQueuedPromptForEdit(threadId, itemId) ?: return
        val merged = com.codegram.android.ui.chat.QueuedPromptEditMerger.mergeIntoDraft(
            existingDraft = state.draftText,
            existingAttachments = state.attachments,
            existingPastedBlocks = state.pastedBlocks,
            queued = item
        )
        draftSaveJob?.cancel()
        draftSaveJob = null
        _uiState.update {
            it.copy(
                draftText = merged.text,
                attachments = merged.attachments,
                pastedBlocks = merged.pastedBlocks,
                draftHydrationVersion = it.draftHydrationVersion + 1,
                statusToast = if (merged.hadExistingDraft) "Draft kept - queued prompt added" else it.statusToast
            )
        }
        val legacyKey = threadId.ifBlank { "new" }
        settings.saveDraft(legacyKey, merged.text)
        scheduleDraftAutoSave()
    }

    fun sendNextQueuedPrompt() {
        val threadId = _uiState.value.activeConversationId ?: return
        app.sessionManager.requestSendNextQueuedPrompt(threadId)
    }

    fun sendPrompt(rawPrompt: String) {
        val state = _uiState.value
        val appActiveId = app.activeConversationId.value
        val activeId = state.activeConversationId?.takeIf { it.isNotBlank() }
            ?: appActiveId?.takeIf { it.isNotBlank() }
        val threadRunning = activeId != null && (
            (state.activeConversationId == activeId && state.isGenerating) ||
                state.runningConversationIds.contains(activeId) ||
                app.sessionManager.isRunning(activeId) ||
                app.sessionManager.promotingQueuedPrompt(activeId).value != null ||
                (appActiveId == activeId && app.isGenerating.value)
            )
        if (threadRunning) {
            enqueuePrompt(rawPrompt)
            return
        }
        if (!_uiState.value.baseRuntimeReady && _uiState.value.isBaseSetupRunning) {
            val pct = _uiState.value.setupProgress.percent
            _uiState.update {
                it.copy(statusToast = "Linux runtime is still installing ($pct%). Try again once ready.")
            }
            return
        }
        val attached = _uiState.value.attachments
        val pasted = _uiState.value.pastedBlocks
        if (rawPrompt.isBlank() && attached.isEmpty() && pasted.isEmpty()) return
        if (!hasAuthenticatedActiveAgent()) {
            _uiState.update { it.copy(statusToast = "Sign in to Antigravity CLI to send prompts.") }
            openAgentSignIn(AppScreen.MAIN_CHAT)
            return
        }
        val outgoingKey = _uiState.value.activeDraftKey
        val legacyKey = _uiState.value.activeConversationId ?: "new"

        draftSaveJob?.cancel()
        draftSaveJob = null
        isDraftDirty = false
        settings.saveDraft(legacyKey, "")
        val shouldLockRepo = com.codegram.android.data.TaskRepoLockPolicy.shouldLockOnPromptDispatch(
            sessionMode = _uiState.value.sessionMode,
            repoFullName = _uiState.value.githubRepoSlug,
            localWorkspacePath = _uiState.value.workspacePath
        )
        attachedImageSourceKeys.clear()
        attachedImageHashes.clear()
        _uiState.update {
            it.copy(
                attachments = emptyList(),
                pastedBlocks = emptyList(),
                draftText = "",
                activePlanItems = emptyList(),
                repoLocked = it.repoLocked || shouldLockRepo,
                draftHydrationVersion = it.draftHydrationVersion + 1,
                currentScreen = AppScreen.MAIN_CHAT
            )
        }
        app.sendCodingPrompt(
            rawPrompt = rawPrompt,
            attachments = attached,
            agentId = _uiState.value.activeAgentId,
            pastedBlocks = pasted,
            browserEnabled = _uiState.value.browserEnabled,
            onUserMessagePersisted = {
                runCatching { db.deleteComposerDraft(outgoingKey) }
                val ids = runCatching { db.listDraftChatIds() }.getOrDefault(emptySet())
                _uiState.update { it.copy(draftChatIds = ids) }
            }
        )
        if (_uiState.value.sessionMode == com.codegram.android.data.SessionMode.TASK &&
            _uiState.value.githubRepoSlug.isNotBlank()
        ) {
            startLiveBuildPolling(_uiState.value.githubRepoSlug, extendGraceWindow = true)
        }
    }

    fun stopActiveTurn() {
        stopLiveBuildPolling()
        _uiState.update {
            it.copy(
                isGenerating = false,
                isStopping = false,
                activeCiStatus = "",
                liveBuildSnapshot = it.liveBuildSnapshot.copy(isAutoFixing = false)
            )
        }
        app.stopActiveTurn()
    }
    fun reconnectStream() = app.reconnectAgentStream()
    fun deleteMessage(messageId: String) {
        app.deleteMessage(messageId)
        _uiState.update { it.copy(statusToast = "Message deleted") }
    }
    fun deleteImageAttachment(messageId: String, attachmentId: String) {
        app.deleteImageAttachment(messageId, attachmentId)
        _uiState.update { it.copy(statusToast = "Image deleted") }
    }
    fun retryMessage(msg: ChatMessage) {
        if (_uiState.value.isGenerating) return
        val targetPrompt = com.codegram.android.data.GeneratedImageExtractor.findPromptForRegenerate(
            messages = _uiState.value.messages,
            target = msg
        )
        if (targetPrompt.isNotBlank()) sendPrompt(targetPrompt)
    }

    fun branchChatFromMessage(targetMsg: ChatMessage) {
        val state = _uiState.value
        val sourceConvId = state.activeConversationId ?: targetMsg.conversationId
        val sourceMsgs = state.messages
        viewModelScope.launch(Dispatchers.IO) {
            val sourceConv = runCatching { db.getConversation(sourceConvId) }.getOrNull()
            val fullMsgs = if (sourceMsgs.any { it.id == targetMsg.id }) {
                sourceMsgs
            } else {
                runCatching { db.listMessages(sourceConvId) }.getOrDefault(sourceMsgs)
            }
            val newConvId = UUID.randomUUID().toString()
            val cloned = com.codegram.android.data.ChatBranchHelper.sliceUpThroughMessage(
                messages = fullMsgs,
                targetMessageId = targetMsg.id,
                newConversationId = newConvId
            )
            if (cloned.isEmpty()) {
                _uiState.update { it.copy(statusToast = "Could not branch from this message") }
                return@launch
            }
            val now = System.currentTimeMillis()
            val newTitle = com.codegram.android.data.ChatBranchHelper.buildBranchTitle(
                sourceConv?.title ?: state.conversations.firstOrNull { it.id == sourceConvId }?.title ?: "Chat"
            )
            val newConv = Conversation(
                id = newConvId,
                title = newTitle,
                agentId = sourceConv?.agentId ?: state.activeAgentId,
                workspacePath = sourceConv?.workspacePath ?: state.workspacePath,
                pinned = false,
                createdAt = now,
                updatedAt = now,
                cliSessionId = "",
                sessionMode = sourceConv?.sessionMode ?: state.sessionMode,
                repoFullName = sourceConv?.repoFullName,
                repoBranch = sourceConv?.repoBranch,
                repoLocked = sourceConv?.repoLocked == true
            )
            runCatching {
                db.upsertConversation(newConv)
                cloned.forEach { db.upsertMessage(it) }
            }.onSuccess {
                val updatedList = runCatching { db.listConversations(_uiState.value.searchQuery) }.getOrDefault(_uiState.value.conversations)
                withContext(Dispatchers.Main) {
                    _uiState.update { it.copy(conversations = updatedList, statusToast = "Branched chat created") }
                    openConversation(newConv)
                }
            }.onFailure { err ->
                _uiState.update { it.copy(statusToast = err.message ?: "Failed to branch chat") }
            }
        }
    }
    fun openTurnActivity(steps: List<ToolStep>) {
        _uiState.update { it.copy(turnActivitySteps = steps) }
    }

    /** Retries a turn whose assistant reply contained invalid codegram-interview JSON. */
    fun retryInvalidInterview(userPrompt: String) {
        app.retryInvalidInterview(userPrompt)
    }

    fun stepBackInterview(selectedOptions: List<String>, customText: String) {
        app.stepBackInterview(selectedOptions, customText)
    }

    fun submitInterviewAnswer(selectedOptions: List<String>, customText: String) {
        app.submitInterviewAnswer(selectedOptions, customText)
    }

    fun skipInterviewAndBuildNow() {
        app.skipInterviewAndBuildNow()
    }

    fun confirmPendingInterviewAndGenerate() {
        app.confirmPendingInterviewAndGenerate()
    }

    fun dismissInterview() {
        app.dismissInterview()
    }

    fun openInterviewFallback(rawAssistantContent: String, userPrompt: String) {
        app.openInterviewFallback(rawAssistantContent, userPrompt)
    }

    fun skipUnparsedInterviewAndBuildNow(userPrompt: String) {
        app.skipUnparsedInterviewAndBuildNow(userPrompt)
    }

    fun downloadApkArtifact(meta: com.codegram.android.data.ApkArtifactMeta) {
        app.downloadApkArtifact(meta)
    }

    fun openBuildStatusSheet() {
        _uiState.update { it.copy(showBuildStatusSheet = true) }
        startLiveBuildPolling(_uiState.value.githubRepoSlug, extendGraceWindow = false)
    }

    fun closeBuildStatusSheet() {
        _uiState.update {
            it.copy(
                showBuildStatusSheet = false,
                fullJobLogText = null,
                fullJobLogTitle = "",
                isLoadingFullJobLog = false,
                fullJobLogError = null
            )
        }
        val st = _uiState.value
        val keepAlive = com.codegram.android.data.LiveBuildRepoDetector.shouldContinuePolling(
            repoSlug = st.githubRepoSlug,
            latest = st.liveBuildSnapshot,
            isSheetOpen = false,
            isTaskTurnActive = st.isGenerating && st.sessionMode == com.codegram.android.data.SessionMode.TASK,
            isAutoFixing = st.liveBuildSnapshot.isAutoFixing,
            postPushGraceUntilMs = postPushGraceUntilMs,
            graceBaselineRunId = graceBaselineRunId
        )
        if (!keepAlive) {
            stopLiveBuildPolling()
        }
    }

    fun refreshBuildStatusOnce() {
        val slug = _uiState.value.githubRepoSlug
        if (slug.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val client = com.codegram.android.data.GitHubLiveBuildMonitor.createRealClient { settings.githubToken }
            val snap = runCatching {
                com.codegram.android.data.GitHubLiveBuildMonitor.pollSnapshotOnce(
                    client = client,
                    repoSlug = slug,
                    previousSnapshot = _uiState.value.liveBuildSnapshot,
                    isAutoFixing = _uiState.value.isGenerating && _uiState.value.liveBuildSnapshot.isAutoFixing
                )
            }.getOrElse { err ->
                _uiState.value.liveBuildSnapshot.copy(errorMessage = err.message ?: "Refresh failed")
            }
            _uiState.update { it.copy(liveBuildSnapshot = snap) }
        }
    }

    fun rerunCurrentBuildRun() {
        val snap = _uiState.value.liveBuildSnapshot
        val slug = snap.repoSlug.ifBlank { _uiState.value.githubRepoSlug }.trim()
        if (slug.isBlank() || snap.runId <= 0L || _uiState.value.isRerunningBuild) return
        _uiState.update { it.copy(isRerunningBuild = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val client = com.codegram.android.data.GitHubLiveBuildMonitor.createRealClient { settings.githubToken }
            val res = client.rerunWorkflowRun(slug, snap.runId)
            res.onSuccess {
                _uiState.update {
                    it.copy(
                        isRerunningBuild = false,
                        statusToast = "Re-run triggered for #${snap.runNumber}"
                    )
                }
                startLiveBuildPolling(slug, extendGraceWindow = true)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isRerunningBuild = false,
                        statusToast = err.message ?: "Failed to re-run workflow"
                    )
                }
            }
        }
    }

    fun openFullJobLogs(job: com.codegram.android.data.LiveBuildJob) {
        val slug = _uiState.value.liveBuildSnapshot.repoSlug.ifBlank { _uiState.value.githubRepoSlug }.trim()
        if (slug.isBlank() || job.id <= 0L) return
        _uiState.update {
            it.copy(
                fullJobLogTitle = "${job.name} · Job ${job.id}",
                fullJobLogText = "",
                isLoadingFullJobLog = true,
                fullJobLogError = null
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val client = com.codegram.android.data.GitHubLiveBuildMonitor.createRealClient { settings.githubToken }
            runCatching { client.fetchFullJobLog(slug, job.id) }
                .onSuccess { logText ->
                    _uiState.update {
                        it.copy(
                            fullJobLogText = logText.ifBlank { "No log output available for this job yet." },
                            isLoadingFullJobLog = false,
                            fullJobLogError = null
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            fullJobLogText = "",
                            isLoadingFullJobLog = false,
                            fullJobLogError = err.message ?: "Failed to load job logs"
                        )
                    }
                }
        }
    }

    fun closeFullJobLogs() {
        _uiState.update {
            it.copy(
                fullJobLogText = null,
                fullJobLogTitle = "",
                isLoadingFullJobLog = false,
                fullJobLogError = null
            )
        }
    }

    fun fixFailedBuildWithAgy(snap: com.codegram.android.data.LiveBuildSnapshot) {
        val prompt = com.codegram.android.data.GitHubLiveBuildMonitor.buildAutoFixPromptFromSnapshot(snap)
        val slug = snap.repoSlug.ifBlank { _uiState.value.githubRepoSlug }
        _uiState.update {
            it.copy(
                showBuildStatusSheet = false,
                liveBuildSnapshot = it.liveBuildSnapshot.copy(isAutoFixing = true)
            )
        }
        sendPrompt(prompt)
        startLiveBuildPolling(slug, extendGraceWindow = true)
    }

    private fun startLiveBuildPolling(
        repoSlug: String = _uiState.value.githubRepoSlug,
        extendGraceWindow: Boolean = false
    ) {
        val slug = repoSlug.trim()
        if (slug.isBlank()) return
        if (!_uiState.value.githubRepoSlug.equals(slug, ignoreCase = true)) {
            settings.githubRepoSlug = slug
            _uiState.update { it.copy(githubRepoSlug = slug) }
        }
        val nowMs = System.currentTimeMillis()
        if (extendGraceWindow) {
            postPushGraceUntilMs = nowMs + com.codegram.android.data.LiveBuildRepoDetector.POST_PUSH_GRACE_WINDOW_MS
            graceBaselineRunId = _uiState.value.liveBuildSnapshot
                .takeIf { it.repoSlug.equals(slug, ignoreCase = true) }
                ?.runId ?: 0L
        }
        liveBuildPollJob?.cancel()
        _uiState.update { it.copy(isPollingBuildStatus = true) }
        val client = com.codegram.android.data.GitHubLiveBuildMonitor.createRealClient { settings.githubToken }
        liveBuildPollJob = com.codegram.android.data.GitHubLiveBuildMonitor.startPollingLoop(
            scope = viewModelScope,
            client = client,
            repoSlugProvider = { _uiState.value.githubRepoSlug.ifBlank { slug } },
            isAutoFixingProvider = {
                _uiState.value.isGenerating && _uiState.value.liveBuildSnapshot.isAutoFixing
            },
            shouldContinue = { latest ->
                val st = _uiState.value
                com.codegram.android.data.LiveBuildRepoDetector.shouldContinuePolling(
                    repoSlug = st.githubRepoSlug.ifBlank { slug },
                    latest = latest,
                    isSheetOpen = st.showBuildStatusSheet,
                    isTaskTurnActive = st.isGenerating && st.sessionMode == com.codegram.android.data.SessionMode.TASK,
                    isAutoFixing = st.liveBuildSnapshot.isAutoFixing,
                    postPushGraceUntilMs = postPushGraceUntilMs,
                    graceBaselineRunId = graceBaselineRunId
                )
            },
            pollIntervalMs = com.codegram.android.data.GitHubLiveBuildMonitor.POLL_INTERVAL_MS,
            onUpdate = { snap ->
                _uiState.update { st ->
                    val autoFixDone = st.liveBuildSnapshot.isAutoFixing &&
                        snap.runId != st.liveBuildSnapshot.runId &&
                        snap.runId > 0L
                    val matchesActiveRepo = snap.repoSlug.isBlank() ||
                        snap.repoSlug.equals(st.githubRepoSlug, ignoreCase = true)
                    if (!matchesActiveRepo) {
                        st
                    } else {
                        st.copy(
                            liveBuildSnapshot = if (autoFixDone) snap.copy(isAutoFixing = false) else snap
                        )
                    }
                }
            }
        ).also { job ->
            job.invokeOnCompletion {
                _uiState.update { it.copy(isPollingBuildStatus = false) }
            }
        }
    }

    private fun stopLiveBuildPolling() {
        liveBuildPollJob?.cancel()
        liveBuildPollJob = null
        _uiState.update { it.copy(isPollingBuildStatus = false) }
    }

    fun downloadDeliverableFile(deliverable: com.codegram.android.data.DeliverableFile) {
        viewModelScope.launch(Dispatchers.IO) {
            val file = java.io.File(deliverable.hostPath)
            val res = com.codegram.android.data.DeliverableManager.saveFileToDownloads(
                context = app,
                sourceFile = file,
                category = deliverable.category,
                targetFileName = deliverable.fileName
            )
            _uiState.update {
                it.copy(
                    statusToast = res.fold(
                        onSuccess = { saved -> "Saved to $saved" },
                        onFailure = { err -> err.message ?: "Download failed" }
                    )
                )
            }
        }
    }

    // --- In-App Canvas Viewer (`Code | Preview`) & Inline AI Edit ---

    private val canvasRevisionStack = com.codegram.android.data.ArtifactRevisionStack()
    private var canvasRevisionKey: String = ""

    private fun artifactRevKey(artifact: com.codegram.android.data.CanvasArtifact): String =
        artifact.guestPath.ifBlank { artifact.hostPath }.lowercase()

    fun openCanvasArtifact(artifact: com.codegram.android.data.CanvasArtifact) {
        _uiState.update {
            it.copy(
                activeCanvasArtifact = artifact,
                canvasSourceText = "",
                canvasIsLoading = true,
                canvasAiEditPending = false,
                canvasCanUndo = false,
                canvasCanRedo = false,
                canvasExportBannerMessage = null
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { db.upsertCanvasArtifact(artifact) }
            val hostFile = java.io.File(artifact.hostPath).takeIf { it.isFile && it.length() > 0L }
                ?: launcher.resolveHostFile(artifact.guestPath)
            val refreshed = if (hostFile != null && hostFile.isFile) {
                com.codegram.android.data.CanvasArtifactLogic.buildArtifact(
                    messageId = artifact.messageId,
                    guestPath = artifact.guestPath,
                    hostFile = hostFile
                ) ?: artifact
            } else artifact
            val rawBytes = hostFile?.takeIf { it.isFile }?.let { f ->
                runCatching { f.readBytes() }.getOrNull()
            }
            val revKey = artifactRevKey(refreshed)
            val (savedRevs, savedIdx) = runCatching { db.loadArtifactRevisions(revKey) }
                .getOrDefault(emptyList<com.codegram.android.data.ArtifactRevision>() to -1)
            canvasRevisionKey = revKey
            canvasRevisionStack.load(savedRevs, savedIdx)
            if (rawBytes != null && rawBytes.isNotEmpty()) {
                if (canvasRevisionStack.push(rawBytes)) {
                    runCatching { db.saveArtifactRevisions(revKey, canvasRevisionStack) }
                }
            }
            val content = if (refreshed.type == com.codegram.android.data.CanvasArtifactType.PDF) {
                ""
            } else {
                rawBytes?.let { String(it, Charsets.UTF_8) }.orEmpty()
            }
            _uiState.update {
                if (it.activeCanvasArtifact?.id == artifact.id) {
                    it.copy(
                        activeCanvasArtifact = refreshed,
                        canvasSourceText = content,
                        canvasIsLoading = false,
                        canvasReloadTick = it.canvasReloadTick + 1,
                        canvasCanUndo = canvasRevisionStack.canUndo,
                        canvasCanRedo = canvasRevisionStack.canRedo
                    )
                } else it
            }
        }
    }

    fun closeCanvasArtifact() {
        _uiState.update {
            it.copy(
                activeCanvasArtifact = null,
                canvasSourceText = "",
                canvasIsLoading = false,
                canvasAiEditPending = false,
                canvasCanUndo = false,
                canvasCanRedo = false,
                canvasExportBannerMessage = null
            )
        }
    }

    fun consumeCanvasExportBanner() {
        _uiState.update { it.copy(canvasExportBannerMessage = null) }
    }

    fun undoCanvasRevision() {
        val active = _uiState.value.activeCanvasArtifact ?: return
        val rev = canvasRevisionStack.undo() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val file = java.io.File(active.hostPath).takeIf { it.parentFile != null }
                ?: launcher.resolveHostFile(active.guestPath)
            if (file != null) {
                canvasRevisionStack.restoreToFile(file, rev)
            }
            if (canvasRevisionKey.isNotBlank()) {
                runCatching { db.saveArtifactRevisions(canvasRevisionKey, canvasRevisionStack) }
            }
            val text = if (active.type == com.codegram.android.data.CanvasArtifactType.PDF) "" else rev.contentText
            val updated = if (file != null && file.isFile) {
                com.codegram.android.data.CanvasArtifactLogic.buildArtifact(active.messageId, active.guestPath, file) ?: active
            } else active
            _uiState.update {
                it.copy(
                    activeCanvasArtifact = updated,
                    canvasSourceText = text,
                    canvasReloadTick = it.canvasReloadTick + 1,
                    canvasCanUndo = canvasRevisionStack.canUndo,
                    canvasCanRedo = canvasRevisionStack.canRedo
                )
            }
        }
    }

    fun redoCanvasRevision() {
        val active = _uiState.value.activeCanvasArtifact ?: return
        val rev = canvasRevisionStack.redo() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val file = java.io.File(active.hostPath).takeIf { it.parentFile != null }
                ?: launcher.resolveHostFile(active.guestPath)
            if (file != null) {
                canvasRevisionStack.restoreToFile(file, rev)
            }
            if (canvasRevisionKey.isNotBlank()) {
                runCatching { db.saveArtifactRevisions(canvasRevisionKey, canvasRevisionStack) }
            }
            val text = if (active.type == com.codegram.android.data.CanvasArtifactType.PDF) "" else rev.contentText
            val updated = if (file != null && file.isFile) {
                com.codegram.android.data.CanvasArtifactLogic.buildArtifact(active.messageId, active.guestPath, file) ?: active
            } else active
            _uiState.update {
                it.copy(
                    activeCanvasArtifact = updated,
                    canvasSourceText = text,
                    canvasReloadTick = it.canvasReloadTick + 1,
                    canvasCanUndo = canvasRevisionStack.canUndo,
                    canvasCanRedo = canvasRevisionStack.canRedo
                )
            }
        }
    }

    fun reloadActiveCanvas() {
        val current = _uiState.value.activeCanvasArtifact ?: return
        openCanvasArtifact(current)
    }

    fun downloadCanvasArtifact(artifact: com.codegram.android.data.CanvasArtifact) {
        viewModelScope.launch(Dispatchers.IO) {
            val file = java.io.File(artifact.hostPath).takeIf { it.isFile && it.length() > 0L }
                ?: launcher.resolveHostFile(artifact.guestPath)
            if (file == null || !file.isFile || file.length() <= 0L) {
                _uiState.update { it.copy(statusToast = "File not found") }
                return@launch
            }
            val res = com.codegram.android.data.DeliverableManager.saveFileToDownloads(
                context = app,
                sourceFile = file,
                category = artifact.category,
                targetFileName = artifact.fileName
            )
            val isCode = artifact.type == com.codegram.android.data.CanvasArtifactType.HTML
            _uiState.update { st ->
                res.fold(
                    onSuccess = {
                        st.copy(canvasExportBannerMessage = if (isCode) "Code exported" else "File exported")
                    },
                    onFailure = { err ->
                        st.copy(statusToast = err.message ?: "Download failed")
                    }
                )
            }
        }
    }

    fun submitCanvasAiEdit(artifact: com.codegram.android.data.CanvasArtifact, instruction: String) {
        val clean = instruction.trim()
        if (clean.isEmpty()) return
        val preBytes = runCatching {
            val f = java.io.File(artifact.hostPath).takeIf { it.isFile }
                ?: launcher.resolveHostFile(artifact.guestPath)
            f?.readBytes()
        }.getOrNull()
        val revKey = artifactRevKey(artifact)
        if (preBytes != null && preBytes.isNotEmpty()) {
            canvasRevisionKey = revKey
            if (canvasRevisionStack.push(preBytes)) {
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching { db.saveArtifactRevisions(revKey, canvasRevisionStack) }
                }
            }
        }
        val prompt = com.codegram.android.data.CanvasArtifactLogic.buildAiEditPrompt(artifact, clean)
        _uiState.update { it.copy(canvasAiEditPending = true) }
        app.sendCodingPrompt(
            rawPrompt = prompt,
            attachments = emptyList(),
            agentId = _uiState.value.activeAgentId,
            bypassInterviewGate = true
        )
        viewModelScope.launch {
            var started = false
            for (i in 0 until 20) {
                if (app.isGenerating.value) {
                    started = true
                    break
                }
                delay(200L)
            }
            if (started) {
                while (app.isGenerating.value) {
                    delay(350L)
                }
            }
            val active = _uiState.value.activeCanvasArtifact
            if (active != null && active.guestPath == artifact.guestPath) {
                val updated = withContext(Dispatchers.IO) {
                    val f = java.io.File(active.hostPath).takeIf { it.isFile && it.length() > 0L }
                        ?: launcher.resolveHostFile(active.guestPath)
                    val art = if (f != null && f.isFile) {
                        com.codegram.android.data.CanvasArtifactLogic.buildArtifact(
                            messageId = active.messageId,
                            guestPath = active.guestPath,
                            hostFile = f
                        ) ?: active
                    } else active
                    runCatching { db.upsertCanvasArtifact(art) }
                    val newBytes = f?.takeIf { it.isFile }?.let { runCatching { it.readBytes() }.getOrNull() }
                    if (newBytes != null && newBytes.isNotEmpty()) {
                        if (canvasRevisionStack.push(newBytes)) {
                            runCatching { db.saveArtifactRevisions(revKey, canvasRevisionStack) }
                        }
                    }
                    val txt = if (art.type == com.codegram.android.data.CanvasArtifactType.PDF) {
                        ""
                    } else {
                        newBytes?.let { String(it, Charsets.UTF_8) }.orEmpty()
                    }
                    art to txt
                }
                _uiState.update {
                    it.copy(
                        activeCanvasArtifact = updated.first,
                        canvasSourceText = updated.second,
                        canvasAiEditPending = false,
                        canvasReloadTick = it.canvasReloadTick + 1,
                        canvasCanUndo = canvasRevisionStack.canUndo,
                        canvasCanRedo = canvasRevisionStack.canRedo,
                        statusToast = "Canvas updated"
                    )
                }
            } else {
                _uiState.update { it.copy(canvasAiEditPending = false) }
            }
        }
    }

    fun closeTurnActivity() {
        _uiState.update { it.copy(turnActivitySteps = null) }
    }
    fun openReviewChanges() {
        val diffs = _uiState.value.messages.flatMap { it.diffs }
        val summary = UnifiedDiffParser.parseFromFileDiffs(diffs)
        _uiState.update { it.copy(showReviewChanges = true, reviewChangesSummary = summary) }
    }
    fun closeReviewChanges() {
        _uiState.update { it.copy(showReviewChanges = false) }
    }
    fun openFullFileViewer(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val activeGuest = _uiState.value.workspacePath.trimEnd('/')
            val activeHost = launcher.resolveHostFile(activeGuest) ?: launcher.workspaceDir
            val rel = path.removePrefix("$activeGuest/").removePrefix("/root/workspace/").removePrefix("./").removePrefix("/")
            if (rel.contains("..")) return@launch
            val candidate = File(activeHost, rel)
            val content = if (candidate.isFile && candidate.canRead()) {
                val header = ByteArray(4096)
                val readLen = runCatching { candidate.inputStream().use { it.read(header) } }.getOrDefault(0).coerceAtLeast(0)
                val kind = com.codegram.android.workspace.WorkspaceFileManager.classifyFile(
                    name = candidate.name,
                    sizeBytes = candidate.length(),
                    headerBytes = header,
                    headerLen = readLen
                )
                when (kind) {
                    com.codegram.android.workspace.FileViewerKind.IMAGE ->
                        "Image file (${com.codegram.android.workspace.WorkspaceFileManager.formatBytes(candidate.length())}). Open it from the Files tab to view it."
                    com.codegram.android.workspace.FileViewerKind.BINARY_UNSUPPORTED ->
                        "Binary file (${com.codegram.android.workspace.WorkspaceFileManager.formatBytes(candidate.length())}). Text preview disabled to prevent freezing."
                    com.codegram.android.workspace.FileViewerKind.TOO_LARGE ->
                        "File exceeds 512 KB preview limit (${com.codegram.android.workspace.WorkspaceFileManager.formatBytes(candidate.length())})."
                    com.codegram.android.workspace.FileViewerKind.TEXT_EDITABLE ->
                        runCatching { candidate.readText().take(64_000) }.getOrDefault("Unable to read file.")
                }
            } else {
                "File not found in active workspace:\n$rel"
            }
            _uiState.update { it.copy(fullFileViewerPath = path, fullFileViewerContent = content) }
        }
    }
    fun openRawTextViewer(title: String, content: String) {
        _uiState.update { it.copy(fullFileViewerPath = title, fullFileViewerContent = content) }
    }
    fun closeFullFileViewer() {
        _uiState.update { it.copy(fullFileViewerPath = null, fullFileViewerContent = null) }
    }
    fun openConversationFilesSheet() { _uiState.update { it.copy(showConversationFilesSheet = true) } }
    fun closeConversationFilesSheet() { _uiState.update { it.copy(showConversationFilesSheet = false) } }
    fun openSubagentsSheet() { _uiState.update { it.copy(showSubagentsSheet = true) } }
    fun closeSubagentsSheet() { _uiState.update { it.copy(showSubagentsSheet = false) } }
    fun openRenameDialog() { _uiState.update { it.copy(showRenameDialog = true) } }
    fun closeRenameDialog() { _uiState.update { it.copy(showRenameDialog = false) } }
    fun openDeleteDialog() { _uiState.update { it.copy(showDeleteDialog = true) } }
    fun closeDeleteDialog() { _uiState.update { it.copy(showDeleteDialog = false) } }
    fun respondToApproval(decision: String) = app.respondToApproval(decision)
    fun undoMessageChanges(message: ChatMessage) = app.undoMessageChanges(message)

    fun copyAgentDiagnostics(onReady: (String) -> Unit) {
        val reqId = app.requestAgentDiagnostics(app.settings.activeAgentId)
        viewModelScope.launch {
            var waited = 0
            while (waited < 40) {
                val pair = app.agentDiagnostics.value
                if (pair != null && pair.first == reqId) {
                    onReady(pair.second)
                    return@launch
                }
                kotlinx.coroutines.delay(150L)
                waited++
            }
            onReady("Timed out waiting for agent diagnostics from PRoot runtime.")
        }
    }

    // --- Multi-Tab PTY Terminal ---

    fun openNewTerminalTab() = app.openNewTerminalTab()
    fun ensureTerminalSessionRunning() = app.ensureTerminalTabExists()
    fun selectTerminalTab(tabId: String) = app.selectTerminalTab(tabId)
    fun closeTerminalTab(tabId: String) = app.closeTerminalTab(tabId)
    fun renameTerminalTab(tabId: String, newName: String) = app.renameTerminalTab(tabId, newName)
    fun clearTerminalBadgeToast() = app.clearTerminalBadgeToast()
    fun reconnectTerminal() = app.reconnectActiveTerminal()
    fun clearTerminal() = app.clearActiveTerminal()
    fun resetTerminal() = app.resetActiveTerminal()
    fun killTerminalProcess() = app.killActiveTerminalProcess()
    fun sendTerminalInput(text: String) = app.sendTerminalInput(text)
    fun sendTerminalKeyEvent(keyCode: Int, event: android.view.KeyEvent): Boolean = app.sendTerminalKeyEvent(keyCode, event)
    fun sendTerminalScrollWheelAlt(up: Boolean, col1Based: Int, row1Based: Int) = app.sendTerminalScrollWheelAlt(up, col1Based, row1Based)
    fun sendTerminalExtraKey(key: String) = app.sendTerminalExtraKey(key)
    fun sendTerminalExtraKeyDoubleTap(key: String) = app.sendTerminalExtraKeyDoubleTap(key)
    fun resizeTerminalTab(tabId: String, cols: Int, rows: Int) = app.resizeTerminalTab(tabId, cols, rows)
    fun resizeTerminalLocalOnly(
        tabId: String,
        cols: Int,
        rows: Int,
        isDark: Boolean
    ): com.codegram.android.pty.TerminalScreenSnapshot? = app.resizeTerminalLocalOnly(tabId, cols, rows, isDark)
    fun sendTerminalSigwinch(tabId: String, cols: Int, rows: Int) = app.sendTerminalSigwinch(tabId, cols, rows)
    fun getTerminalSnapshot(
        tabId: String,
        scrollOffsetRows: Int,
        isDark: Boolean
    ): com.codegram.android.pty.TerminalScreenSnapshot? = app.getTerminalSnapshot(tabId, scrollOffsetRows, isDark)
    fun getTerminalCopyText(tabId: String): String = app.getTerminalCopyText(tabId)
    fun getTerminalSelectedText(
        tabId: String,
        startRow: Int,
        startCol: Int,
        endRow: Int,
        endCol: Int,
        scrollOffsetRows: Int
    ): String = app.getTerminalSelectedText(tabId, startRow, startCol, endRow, endCol, scrollOffsetRows)
    fun pasteIntoTerminal(text: String) = app.pasteIntoActiveTerminal(text)

    // --- Settings, Soft-Repair, Backup & Restore ---

    fun setApprovalPolicy(policy: ApprovalPolicy) {
        if (policy.isFullAccess && !settings.fullAccessWarningAcknowledged) {
            _uiState.update { it.copy(showFullAccessWarning = true) }
            return
        }
        applyApprovalPolicy(policy)
    }

    private fun applyApprovalPolicy(policy: ApprovalPolicy) {
        app.applyApprovalPolicyLive(policy)
        _uiState.update { it.copy(approvalPolicy = policy) }
    }

    fun confirmFullAccessWarning() {
        settings.fullAccessWarningAcknowledged = true
        _uiState.update { it.copy(showFullAccessWarning = false) }
        applyApprovalPolicy(ApprovalPolicy.AUTO)
    }

    fun dismissFullAccessWarning() {
        _uiState.update { it.copy(showFullAccessWarning = false) }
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
        val clean = com.codegram.android.data.LiveBuildRepoDetector.normalizeRepoSlug(slug)
        settings.githubRepoSlug = clean
        _uiState.update { it.copy(githubRepoSlug = clean, statusToast = "Repository saved.") }
        if (clean.isNotBlank() && _uiState.value.sessionMode == com.codegram.android.data.SessionMode.TASK) {
            startLiveBuildPolling(clean, extendGraceWindow = true)
        }
    }

    // --- Phase 2: Project Folder Switcher, File Preview & Long-Press Menu ---

    fun openFolderPicker() {
        openProjectSheet()
    }

    fun closeFolderPicker() {
        _uiState.update { it.copy(showFolderPicker = false, showProjectSheet = false) }
    }

    fun selectWorkspaceFolder(guestPath: String) {
        app.setActiveWorkspacePath(guestPath)
        _uiState.update {
            it.copy(
                workspacePath = guestPath,
                showFolderPicker = false,
                showProjectSheet = false,
                statusToast = "Workspace: $guestPath"
            )
        }
    }

    fun createWorkspaceFolder(rawName: String) {
        createEmptyProject(rawName)
    }

    // --- Phase 2: Project / Branch Bottom Sheets, GitHub REST + Device OAuth, Git & CI, MCP & AGENTS.md ---

    fun openProjectSheet() {
        _uiState.update {
            it.copy(
                showProjectSheet = true,
                hasAllFilesAccess = launcher.hasAllFilesAccess(),
                isGitHubAuthorized = settings.githubToken.isNotBlank(),
                githubError = null
            )
        }
        refreshLocalProjects()
    }

    fun closeProjectSheet() {
        devicePollJob?.cancel()
        _uiState.update { it.copy(showProjectSheet = false, deviceAuthBusy = false) }
    }

    fun refreshLocalProjects() {
        viewModelScope.launch(Dispatchers.IO) {
            val found = mutableListOf<LocalProjectInfo>()
            val roots = buildList {
                if (launcher.hasAllFilesAccess()) {
                    add(StoragePermissionHelper.SHARED_PROJECTS_GUEST_PATH to File(StoragePermissionHelper.SHARED_PROJECTS_HOST_PATH))
                }
                add(StoragePermissionHelper.INTERNAL_WORKSPACE_GUEST_PATH to launcher.workspaceDir)
            }
            for ((guestBase, hostBase) in roots) {
                hostBase.mkdirs()
                val dirs = hostBase.listFiles()
                    ?.filter { it.isDirectory && !it.name.startsWith(".") }
                    ?.sortedBy { it.name.lowercase() }
                    ?: emptyList()
                for (dir in dirs) {
                    val gitConfig = File(dir, ".git/config")
                    val isGit = gitConfig.exists()
                    val remoteUrl = if (isGit) {
                        runCatching {
                            gitConfig.readLines()
                                .firstOrNull { it.trim().startsWith("url =") }
                                ?.substringAfter("url =")?.trim().orEmpty()
                        }.getOrDefault("")
                    } else ""
                    val slug = if (remoteUrl.isNotBlank()) GitHubRestClient.extractRepoSlugFromRemote(remoteUrl) else ""
                    val headFile = File(dir, ".git/HEAD")
                    val branch = if (headFile.exists()) {
                        runCatching {
                            val txt = headFile.readText().trim()
                            if (txt.startsWith("ref: refs/heads/")) txt.removePrefix("ref: refs/heads/") else "HEAD"
                        }.getOrDefault("Default")
                    } else "Default"
                    found += LocalProjectInfo(
                        name = dir.name,
                        guestPath = "$guestBase/${dir.name}",
                        repoSlug = slug,
                        defaultBranch = branch,
                        isGitRepo = isGit
                    )
                }
            }
            _uiState.update { it.copy(localProjects = found) }
        }
    }

    fun selectProject(project: LocalProjectInfo) {
        val branch = project.defaultBranch.ifBlank { "Default" }
        val slug = com.codegram.android.data.LiveBuildRepoDetector.normalizeRepoSlug(project.repoSlug)
        app.setActiveWorkspacePath(project.guestPath, repoSlug = slug, branch = branch)
        _uiState.update {
            it.copy(
                workspacePath = project.guestPath,
                githubRepoSlug = slug,
                activeBranch = branch,
                showProjectSheet = false,
                statusToast = "Project: ${slug.ifBlank { project.name }}"
            )
        }
        if (slug.isNotBlank()) {
            startLiveBuildPolling(slug, extendGraceWindow = true)
        }
    }

    fun clearActiveProject() {
        val fallback = launcher.projectsRootGuestPath()
        app.setActiveWorkspacePath(fallback, repoSlug = "", branch = "Default")
        _uiState.update {
            it.copy(
                workspacePath = fallback,
                githubRepoSlug = "",
                activeBranch = "Default",
                showProjectSheet = false,
                statusToast = "Cleared active project"
            )
        }
    }

    fun createEmptyProject(rawName: String) {
        val safe = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_')
        if (safe.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val hostRoot = launcher.projectsRootHostDir()
            val guestRoot = launcher.projectsRootGuestPath()
            val target = File(hostRoot, safe)
            target.mkdirs()
            val guestPath = "$guestRoot/$safe"
            app.setActiveWorkspacePath(guestPath, repoSlug = "", branch = "Default")
            _uiState.update {
                it.copy(
                    workspacePath = guestPath,
                    githubRepoSlug = "",
                    activeBranch = "Default",
                    showProjectSheet = false,
                    showFolderPicker = false,
                    statusToast = "Created $safe"
                )
            }
        }
    }

    /**
     * Runs a GitHub REST API call with automatic `HTTP 401` recovery via PRoot CLI credentials
     * (`gh/hosts.yml` -> `.git-credentials`), validating against `GET /user` and retrying once.
     */
    private fun <T> executeGitHubWithRecovery(call: (String) -> Result<T>): Result<T> {
        val stored = settings.githubToken
        val candidates = if (launcher.isRootfsReady()) {
            com.codegram.android.data.GitHubTokenResolver.readCandidateTokensFromPRoot(launcher.rootfsDir)
        } else emptyList()
        return com.codegram.android.data.GitHubTokenResolver.executeWith401Retry(
            storedToken = stored,
            cliCandidates = candidates,
            validator = { cand -> GitHubRestClient.fetchAuthenticatedLogin(cand).getOrNull() },
            onRecoveredToken = { recovered, login ->
                settings.githubToken = recovered
                if (launcher.isRootfsReady()) {
                    GitHubDeviceAuthManager.syncCredentialsToPRoot(launcher.rootfsDir, recovered, null)
                }
                _uiState.update {
                    it.copy(
                        isGitHubAuthorized = true,
                        githubNeedsReconnect = false,
                        githubError = null,
                        profileDisplayName = it.profileDisplayName ?: login.takeIf { n -> n.isNotBlank() }
                    )
                }
            },
            onNeedsReconnect = {
                _uiState.update {
                    it.copy(
                        githubNeedsReconnect = true,
                        githubError = "GitHub session expired"
                    )
                }
            },
            call = call
        )
    }

    /** Creates a real GitHub repo (`auto_init = true`, Private default) with fast 3-step progress + auto-select. */
    fun createGitHubRepoProject(rawName: String, description: String, isPrivate: Boolean) {
        val cleanName = rawName.trim()
        if (cleanName.isEmpty()) return
        if (_uiState.value.createRepoStep != com.codegram.android.data.CreateRepoStep.IDLE) return

        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    cloningRepoFullName = cleanName,
                    createRepoStep = com.codegram.android.data.CreateRepoStep.CREATING,
                    githubError = null
                )
            }
            val createRes = executeGitHubWithRecovery { tok ->
                GitHubRestClient.createRepo(tok, cleanName, description, isPrivate = isPrivate, autoInit = true)
            }
            createRes.onSuccess { repo ->
                _uiState.update {
                    it.copy(createRepoStep = com.codegram.android.data.CreateRepoStep.SYNCING)
                }
                val guestWorkspace = com.codegram.android.data.RepoBindingPolicy.canonicalWorkspace(
                    launcher.projectsRootGuestPath(),
                    repo.fullName
                )
                val tok = settings.githubToken
                val authUrl = if (tok.isNotBlank() && repo.cloneUrl.startsWith("https://")) {
                    repo.cloneUrl.replace("https://", "https://x-access-token:${tok}@")
                } else repo.cloneUrl
                val initCmd = com.codegram.android.data.CreateGitHubRepoFlow.buildFastLocalInitCommand(
                    workspaceDir = guestWorkspace,
                    cloneUrl = repo.cloneUrl,
                    defaultBranch = repo.defaultBranch,
                    authCloneUrl = authUrl
                )
                if (launcher.isRootfsReady()) {
                    runCatching {
                        launcher.runGuestCommand(initCmd, guestCwd = "/root", inactivityTimeoutMs = 8_000L)
                    }
                }
                _uiState.update { st ->
                    st.copy(
                        createRepoStep = com.codegram.android.data.CreateRepoStep.READY,
                        githubRepos = com.codegram.android.data.CreateGitHubRepoFlow.prependRepo(st.githubRepos, repo)
                    )
                }
                val activeId = _uiState.value.activeConversationId ?: app.activeConversationId.value
                val activeRow = activeId?.let { runCatching { db.getConversation(it) }.getOrNull() }
                val taskThreadBinding = !activeId.isNullOrBlank() && (
                    activeRow?.sessionMode == com.codegram.android.data.SessionMode.TASK ||
                        _uiState.value.sessionMode == com.codegram.android.data.SessionMode.TASK
                    )
                if (taskThreadBinding) {
                    runCatching {
                        db.updateConversationRepoLock(
                            id = activeId!!,
                            repoFullName = repo.fullName,
                            branch = repo.defaultBranch,
                            workspacePath = guestWorkspace,
                            locked = true
                        )
                    }
                    app.notifyConversationsUpdated()
                }
                val updatedRow = if (taskThreadBinding && !activeId.isNullOrBlank()) {
                    runCatching { db.getConversation(activeId) }.getOrNull()
                } else null
                delay(300L)
                app.setActiveWorkspacePath(guestWorkspace, repoSlug = repo.fullName, branch = repo.defaultBranch)
                _uiState.update { st ->
                    val convs = if (updatedRow != null) {
                        st.conversations.map { if (it.id == updatedRow.id) updatedRow else it }
                    } else st.conversations
                    st.copy(
                        workspacePath = guestWorkspace,
                        githubRepoSlug = repo.fullName,
                        activeBranch = repo.defaultBranch,
                        repoLocked = st.repoLocked || taskThreadBinding,
                        conversations = convs,
                        cloningRepoFullName = null,
                        createRepoStep = com.codegram.android.data.CreateRepoStep.IDLE,
                        showProjectSheet = false,
                        githubError = null,
                        statusToast = "Ready: ${repo.fullName}"
                    )
                }
                startLiveBuildPolling(repo.fullName, extendGraceWindow = true)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        cloningRepoFullName = null,
                        createRepoStep = com.codegram.android.data.CreateRepoStep.IDLE,
                        githubError = err.message ?: "Failed to create GitHub repo",
                        statusToast = err.message ?: "Repo creation failed"
                    )
                }
            }
        }
    }

    fun openTerminalInWorkspace(guestPath: String) {
        app.openTerminalInWorkspace(guestPath)
        _uiState.update { it.copy(currentScreen = AppScreen.TERMINAL) }
    }

    fun launchGhAuthInTerminal() {
        val path = _uiState.value.workspacePath
        app.openTerminalInWorkspace(path)
        _uiState.update { it.copy(currentScreen = AppScreen.TERMINAL, statusToast = "Run: gh auth login") }
        viewModelScope.launch {
            delay(1_200L)
            app.sendTerminalInput("gh auth login\r")
        }
    }

    private fun syncAndRefreshGitHubSessionOnStartup() {
        viewModelScope.launch(Dispatchers.IO) {
            val token = settings.githubToken
            if (token.isBlank()) return@launch
            val cachedProfile = GitHubProfile.deserialize(settings.githubProfileJson)
            if (launcher.isRootfsReady()) {
                GitHubDeviceAuthManager.syncCredentialsToPRoot(launcher.rootfsDir, token, cachedProfile)
            }
            GitHubDeviceAuthManager.fetchUserProfile(token).onSuccess { freshProfile ->
                // Guard against race if user signed out while request was in flight
                if (settings.githubToken != token) return@onSuccess
                settings.githubProfileJson = freshProfile.serialize()
                settings.profileDisplayName = freshProfile.displayName
                if (launcher.isRootfsReady()) {
                    GitHubDeviceAuthManager.syncCredentialsToPRoot(launcher.rootfsDir, token, freshProfile)
                }
                _uiState.update {
                    it.copy(
                        isGitHubAuthorized = true,
                        profileDisplayName = freshProfile.displayName,
                        githubAuthState = GitHubAuthUiState(phase = GitHubAuthPhase.CONNECTED, profile = freshProfile)
                    )
                }
            }
        }
    }

    private fun completeGitHubSignIn(token: String) {
        devicePollJob?.cancel()
        deviceCountdownJob?.cancel()
        app.gitHubOAuthManager.completeAuthorization(token)
    }

    fun saveGitHubPat(token: String) {
        val clean = token.trim()
        if (clean.isEmpty()) return
        devicePollJob?.cancel()
        deviceCountdownJob?.cancel()
        app.gitHubOAuthManager.completeAuthorization(clean)
    }

    fun signOutGitHub() {
        devicePollJob?.cancel()
        deviceCountdownJob?.cancel()
        settings.clearGitHubAuthOnly()
        app.gitHubOAuthManager.onSignedOut()
        viewModelScope.launch(Dispatchers.IO) {
            GitHubDeviceAuthManager.wipeCredentialsFromPRoot(launcher.rootfsDir)
        }
        _uiState.update { state ->
            state.copy(
                isGitHubAuthorized = false,
                githubAuthState = GitHubAuthUiState(phase = GitHubAuthPhase.DISCONNECTED),
                githubRepos = emptyList(),
                deviceAuthChallenge = null,
                deviceAuthBusy = false,
                githubNeedsReconnect = false,
                githubError = null,
                statusToast = "Disconnected from GitHub"
            )
        }
    }

    fun cancelGitHubDeviceOAuth() {
        devicePollJob?.cancel()
        deviceCountdownJob?.cancel()
        app.gitHubOAuthManager.cancelPendingAuth()
    }

    fun startGitHubDeviceOAuth(clientId: String = BuildConfig.GITHUB_OAUTH_CLIENT_ID) {
        val cleanId = clientId.trim().ifBlank {
            BuildConfig.GITHUB_OAUTH_CLIENT_ID.ifBlank { GitHubDeviceAuthManager.DEFAULT_CLIENT_ID }
        }
        devicePollJob?.cancel()
        deviceCountdownJob?.cancel()
        val returnRoute = _uiState.value.currentScreen.name
        app.gitHubOAuthManager.startDeviceOAuth(cleanId, returnRoute)
    }

    private fun startDeviceCountdownLoop(expiresInSec: Int) {
        deviceCountdownJob?.cancel()
        deviceCountdownJob = viewModelScope.launch {
            var remaining = expiresInSec.coerceAtLeast(0)
            while (remaining > 0) {
                delay(1_000L)
                remaining -= 1
                _uiState.update { st ->
                    if (st.githubAuthState.phase == GitHubAuthPhase.WAITING_FOR_USER) {
                        st.copy(githubAuthState = st.githubAuthState.copy(secondsRemaining = remaining))
                    } else {
                        st
                    }
                }
            }
        }
    }

    private fun pollDeviceTokenLoop(clientId: String, challenge: DeviceAuthChallenge) {
        devicePollJob?.cancel()
        devicePollJob = viewModelScope.launch(Dispatchers.IO) {
            var intervalSec = challenge.intervalSec.coerceAtLeast(5)
            val deadlineMs = System.currentTimeMillis() + challenge.expiresInSec * 1000L
            while (System.currentTimeMillis() < deadlineMs) {
                delay(intervalSec * 1000L)
                when (val poll = GitHubDeviceAuthManager.pollAccessToken(clientId, challenge.deviceCode, intervalSec)) {
                    GitHubPollResult.Pending -> Unit
                    is GitHubPollResult.SlowDown -> {
                        intervalSec = poll.nextIntervalSec
                    }
                    GitHubPollResult.Expired -> {
                        deviceCountdownJob?.cancel()
                        _uiState.update {
                            it.copy(
                                deviceAuthChallenge = null,
                                githubError = GitHubDeviceAuthManager.MSG_EXPIRED,
                                githubAuthState = GitHubAuthUiState(
                                    phase = GitHubAuthPhase.ERROR,
                                    errorMessage = GitHubDeviceAuthManager.MSG_EXPIRED
                                )
                            )
                        }
                        return@launch
                    }
                    GitHubPollResult.Denied -> {
                        deviceCountdownJob?.cancel()
                        _uiState.update {
                            it.copy(
                                deviceAuthChallenge = null,
                                githubError = GitHubDeviceAuthManager.MSG_DENIED,
                                githubAuthState = GitHubAuthUiState(
                                    phase = GitHubAuthPhase.ERROR,
                                    errorMessage = GitHubDeviceAuthManager.MSG_DENIED
                                )
                            )
                        }
                        return@launch
                    }
                    is GitHubPollResult.Failed -> {
                        deviceCountdownJob?.cancel()
                        _uiState.update {
                            it.copy(
                                deviceAuthChallenge = null,
                                githubError = poll.message,
                                githubAuthState = GitHubAuthUiState(
                                    phase = GitHubAuthPhase.ERROR,
                                    errorMessage = poll.message
                                )
                            )
                        }
                        return@launch
                    }
                    is GitHubPollResult.Authorized -> {
                        completeGitHubSignIn(poll.accessToken)
                        return@launch
                    }
                }
            }
            deviceCountdownJob?.cancel()
            _uiState.update {
                it.copy(
                    deviceAuthChallenge = null,
                    githubError = GitHubDeviceAuthManager.MSG_EXPIRED,
                    githubAuthState = GitHubAuthUiState(
                        phase = GitHubAuthPhase.ERROR,
                        errorMessage = GitHubDeviceAuthManager.MSG_EXPIRED
                    )
                )
            }
        }
    }

    fun loadGitHubRepos() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoadingRepos = true, githubError = null) }
            executeGitHubWithRecovery { tok -> GitHubRestClient.fetchUserRepos(tok) }
                .onSuccess { repos ->
                    _uiState.update {
                        it.copy(
                            isLoadingRepos = false,
                            isGitHubAuthorized = true,
                            githubNeedsReconnect = false,
                            githubError = null,
                            githubRepos = repos
                        )
                    }
                }
                .onFailure { err ->
                    val expired = com.codegram.android.data.GitHubTokenResolver.isHttp401(err) ||
                        err.message.orEmpty().contains("session expired", ignoreCase = true)
                    _uiState.update {
                        it.copy(
                            isLoadingRepos = false,
                            githubNeedsReconnect = expired || it.githubNeedsReconnect,
                            githubError = if (expired) "GitHub session expired" else (err.message ?: "Failed to load repositories")
                        )
                    }
                }
        }
    }

    fun cloneGitHubRepo(repo: GitHubRepo) {
        if (_uiState.value.cloningRepoFullName != null) return
        val token = settings.githubToken
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(cloningRepoFullName = repo.fullName, githubError = null) }
            val guestRoot = launcher.projectsRootGuestPath()
            val targetGuest = com.codegram.android.data.RepoBindingPolicy.canonicalWorkspace(
                guestRoot,
                repo.fullName
            )
            val authUrl = if (token.isNotBlank() && repo.cloneUrl.startsWith("https://")) {
                repo.cloneUrl.replace("https://", "https://x-access-token:${token}@")
            } else repo.cloneUrl
            val cmd = "mkdir -p \"$guestRoot\" && if [ -d \"$targetGuest/.git\" ]; then git -C \"$targetGuest\" fetch --all --prune; else git clone \"$authUrl\" \"$targetGuest\"; fi"
            val (code, out) = launcher.runGuestCommand(cmd, guestCwd = "/root", inactivityTimeoutMs = 120_000L)
            if (code == 0) {
                val activeId = _uiState.value.activeConversationId ?: app.activeConversationId.value
                val activeRow = activeId?.let { runCatching { db.getConversation(it) }.getOrNull() }
                val taskThreadBinding = !activeId.isNullOrBlank() && (
                    activeRow?.sessionMode == com.codegram.android.data.SessionMode.TASK ||
                        _uiState.value.sessionMode == com.codegram.android.data.SessionMode.TASK
                    )
                if (taskThreadBinding) {
                    runCatching {
                        db.updateConversationRepoLock(
                            id = activeId!!,
                            repoFullName = repo.fullName,
                            branch = repo.defaultBranch,
                            workspacePath = targetGuest,
                            locked = true
                        )
                    }
                    app.notifyConversationsUpdated()
                }
                val updatedRow = if (taskThreadBinding && !activeId.isNullOrBlank()) {
                    runCatching { db.getConversation(activeId) }.getOrNull()
                } else null
                app.setActiveWorkspacePath(targetGuest, repoSlug = repo.fullName, branch = repo.defaultBranch)
                _uiState.update { st ->
                    val convs = if (updatedRow != null) {
                        st.conversations.map { if (it.id == updatedRow.id) updatedRow else it }
                    } else st.conversations
                    st.copy(
                        cloningRepoFullName = null,
                        workspacePath = targetGuest,
                        githubRepoSlug = repo.fullName,
                        activeBranch = repo.defaultBranch,
                        repoLocked = st.repoLocked || taskThreadBinding,
                        conversations = convs,
                        showProjectSheet = false,
                        statusToast = "Cloned ${repo.fullName}"
                    )
                }
                startLiveBuildPolling(repo.fullName, extendGraceWindow = true)
            } else {
                _uiState.update {
                    it.copy(
                        cloningRepoFullName = null,
                        githubError = SecretMasker.mask(out).take(200).ifBlank { "git clone failed ($code)" }
                    )
                }
            }
        }
    }

    fun openBranchSheet() {
        _uiState.update { it.copy(showBranchSheet = true) }
        refreshBranches()
    }

    fun closeBranchSheet() {
        _uiState.update { it.copy(showBranchSheet = false, checkingOutBranch = null) }
    }

    fun refreshBranches() {
        val cwd = _uiState.value.workspacePath
        val defaultBranch = settings.activeBranch.takeIf { it != "Default" } ?: "main"
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoadingBranches = true) }
            val (_, out) = runCatching {
                launcher.runGuestCommand("git branch -a", guestCwd = cwd, inactivityTimeoutMs = 15_000L)
            }.getOrDefault(-1 to "")
            val parsed = GitHubRestClient.parseBranches(out, defaultBranch = defaultBranch)
            _uiState.update { it.copy(isLoadingBranches = false, gitBranches = parsed) }
        }
    }

    fun checkoutBranch(branchName: String) {
        val cwd = _uiState.value.workspacePath
        if (_uiState.value.checkingOutBranch != null) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(checkingOutBranch = branchName) }
            val safeBranch = branchName.replace("'", "")
            val (code, out) = launcher.runGuestCommand(
                "git checkout '$safeBranch'",
                guestCwd = cwd,
                inactivityTimeoutMs = 25_000L
            )
            if (code == 0) {
                settings.activeBranch = branchName
                _uiState.update {
                    it.copy(
                        checkingOutBranch = null,
                        activeBranch = branchName,
                        showBranchSheet = false,
                        statusToast = "Switched to $branchName"
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        checkingOutBranch = null,
                        statusToast = SecretMasker.mask(out).lines().firstOrNull()?.take(80) ?: "Checkout failed"
                    )
                }
            }
        }
    }

    fun openGitCiSheet() {
        _uiState.update { it.copy(showGitCiSheet = true, gitCiError = null) }
        refreshGitCi()
    }

    fun closeGitCiSheet() {
        _uiState.update { it.copy(showGitCiSheet = false) }
    }

    fun refreshGitCi() {
        val cwd = _uiState.value.workspacePath
        val slug = _uiState.value.githubRepoSlug
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoadingGitCi = true, gitCiError = null) }
            val (_, statusOut) = runCatching {
                launcher.runGuestCommand("git status --short", guestCwd = cwd, inactivityTimeoutMs = 15_000L)
            }.getOrDefault(-1 to "")
            val (_, branchOut) = runCatching {
                launcher.runGuestCommand("git rev-parse --abbrev-ref HEAD", guestCwd = cwd, inactivityTimeoutMs = 10_000L)
            }.getOrDefault(-1 to "")
            val cleanBranch = branchOut.lines().firstOrNull()?.trim()
                ?.takeIf { it.isNotBlank() && !it.startsWith("fatal:") } ?: _uiState.value.activeBranch
            val entries = GitHubRestClient.parseGitStatusShort(statusOut)
            var runs = _uiState.value.ciWorkflowRuns
            var errMsg: String? = null
            if (slug.isNotBlank()) {
                GitHubRestClient.fetchActionsRuns(settings.githubToken, slug)
                    .onSuccess { runs = it }
                    .onFailure { errMsg = it.message }
            }
            settings.activeBranch = cleanBranch
            _uiState.update {
                it.copy(
                    isLoadingGitCi = false,
                    activeBranch = cleanBranch,
                    gitStatusEntries = entries,
                    ciWorkflowRuns = runs,
                    gitCiError = errMsg
                )
            }
        }
    }

    fun previewGitDiff(relPath: String) {
        val cwd = _uiState.value.workspacePath
        viewModelScope.launch(Dispatchers.IO) {
            val safe = relPath.replace("'", "")
            val (_, diffOut) = runCatching {
                launcher.runGuestCommand("git diff -- '$safe'", guestCwd = cwd, inactivityTimeoutMs = 15_000L)
            }.getOrDefault(-1 to "")
            val content = if (diffOut.isNotBlank()) {
                diffOut
            } else {
                val hostFile = launcher.resolveHostFile("${cwd.trimEnd('/')}/$relPath")
                if (hostFile != null && hostFile.isFile) runCatching { hostFile.readText().take(24_000) }.getOrDefault("Unable to read file.")
                else "No diff output for $relPath"
            }
            _uiState.update { it.copy(previewFilePath = relPath, previewFileContent = content) }
        }
    }

    fun openMcpAgentsSheet() {
        _uiState.update { it.copy(showMcpAgentsSheet = true, agentsMdSavedFlash = false) }
        loadAgentsMdAndMcp()
    }

    fun closeMcpAgentsSheet() {
        _uiState.update { it.copy(showMcpAgentsSheet = false) }
    }

    private fun loadAgentsMdAndMcp() {
        viewModelScope.launch(Dispatchers.IO) {
            val cwd = _uiState.value.workspacePath
            val hostRoot = launcher.resolveHostFile(cwd) ?: launcher.workspaceDir
            val agentsFile = File(hostRoot, "AGENTS.md")
            val exists = agentsFile.exists()
            val text = if (exists) runCatching { agentsFile.readText() }.getOrDefault("") else ""

            val candidates = listOf(
                File(launcher.authVault.vaultRoot, "agy/mcp.json") to "/root/.agy/mcp.json",
                File(launcher.authVault.vaultRoot, "config/antigravity/mcp.json") to "/root/.config/antigravity/mcp.json",
                File(launcher.authVault.vaultRoot, "antigravity/mcp.json") to "/root/.antigravity/mcp.json"
            )
            var foundPath = ""
            var servers = emptyList<McpServerEntry>()
            for ((hostFile, guestPath) in candidates) {
                if (hostFile.exists() && hostFile.isFile) {
                    val raw = runCatching { hostFile.readText() }.getOrDefault("")
                    val parsed = GitHubRestClient.parseMcpConfig(raw, guestPath)
                    if (parsed.isNotEmpty()) {
                        foundPath = guestPath
                        servers = parsed
                        break
                    }
                }
            }
            _uiState.update {
                it.copy(
                    agentsMdExists = exists,
                    agentsMdContent = text,
                    mcpServers = servers,
                    mcpConfigPath = foundPath
                )
            }
        }
    }

    fun createAgentsMd() {
        val template = "# AGENTS.md\n\n## Project Overview\nDescribe the repository architecture and coding conventions.\n\n## Commands\n- Build:\n- Test:\n"
        saveAgentsMd(template)
    }

    fun saveAgentsMd(content: String) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isSavingAgentsMd = true, agentsMdSavedFlash = false) }
            val cwd = _uiState.value.workspacePath
            val hostRoot = launcher.resolveHostFile(cwd) ?: launcher.workspaceDir
            runCatching {
                hostRoot.mkdirs()
                File(hostRoot, "AGENTS.md").writeText(content)
            }
            _uiState.update {
                it.copy(
                    isSavingAgentsMd = false,
                    agentsMdExists = true,
                    agentsMdContent = content,
                    agentsMdSavedFlash = true,
                    statusToast = "Saved AGENTS.md"
                )
            }
            delay(2_000L)
            _uiState.update { it.copy(agentsMdSavedFlash = false) }
        }
    }

    fun toggleMcpServer(server: McpServerEntry, enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val hostPath = resolveMcpHostFile(server.configPath) ?: return@launch
            if (!hostPath.exists()) return@launch
            val updated = runCatching {
                val raw = hostPath.readText()
                GitHubRestClient.toggleMcpServerInJson(raw, server.name, enabled)
            }.getOrNull() ?: return@launch
            runCatching { hostPath.writeText(updated) }
            loadAgentsMdAndMcp()
        }
    }

    fun addOrUpdateMcpServer(entry: McpServerEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            val targetGuest = entry.configPath.ifBlank { "/root/.agy/mcp.json" }
            val hostPath = resolveMcpHostFile(targetGuest)
                ?: File(launcher.authVault.vaultRoot, "agy/mcp.json")
            runCatching {
                hostPath.parentFile?.mkdirs()
                val raw = if (hostPath.exists()) hostPath.readText() else ""
                hostPath.writeText(GitHubRestClient.upsertMcpServerInJson(raw, entry))
                _uiState.update { it.copy(statusToast = "Saved MCP server: ${entry.name}") }
            }.onFailure { err ->
                _uiState.update { it.copy(statusToast = err.message ?: "Failed to save MCP server") }
            }
            loadAgentsMdAndMcp()
        }
    }

    fun deleteMcpServer(server: McpServerEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            val hostPath = resolveMcpHostFile(server.configPath) ?: return@launch
            if (!hostPath.exists()) return@launch
            runCatching {
                val raw = hostPath.readText()
                hostPath.writeText(GitHubRestClient.deleteMcpServerFromJson(raw, server.name))
                _uiState.update { it.copy(statusToast = "Deleted MCP server: ${server.name}") }
            }
            loadAgentsMdAndMcp()
        }
    }

    fun testMcpServer(server: McpServerEntry) {
        _uiState.update {
            it.copy(mcpProbeStatuses = it.mcpProbeStatuses + (server.name to "Testing connection..."))
        }
        app.stdioAgentBridge.probeMcpServer(
            requestId = UUID.randomUUID().toString(),
            name = server.name,
            transport = server.transport,
            commandOrUrl = server.command,
            args = server.args,
            env = server.env,
            extraEnv = app.buildAgentEnv()
        )
    }

    private fun resolveMcpHostFile(guestPath: String): File? = when {
        guestPath.startsWith("/root/.agy/") -> File(launcher.authVault.vaultRoot, "agy/" + guestPath.removePrefix("/root/.agy/"))
        guestPath.startsWith("/root/.antigravity/") -> File(launcher.authVault.vaultRoot, "antigravity/" + guestPath.removePrefix("/root/.antigravity/"))
        guestPath.startsWith("/root/.config/") -> File(launcher.authVault.vaultRoot, "config/" + guestPath.removePrefix("/root/.config/"))
        else -> null
    }

    fun openFilePreview(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val activeGuest = _uiState.value.workspacePath.trimEnd('/')
            val activeHost = launcher.resolveHostFile(activeGuest) ?: launcher.workspaceDir
            val rel = path.removePrefix("$activeGuest/").removePrefix("/root/workspace/").removePrefix("./").removePrefix("/")
            if (rel.contains("..")) return@launch
            val candidate = java.io.File(activeHost, rel)
            val rootCanonical = runCatching { activeHost.canonicalPath }.getOrNull() ?: return@launch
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

    fun updateDraft(text: String, hydrateComposer: Boolean = false) {
        val key = _uiState.value.activeConversationId ?: "new"
        settings.saveDraft(key, text)
        _uiState.update {
            it.copy(
                draftText = text,
                draftHydrationVersion = if (hydrateComposer) it.draftHydrationVersion + 1 else it.draftHydrationVersion
            )
        }
        scheduleDraftAutoSave()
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
        app.sessionManager.deletePromptQueue(id)
        app.clearSavedPlanForChat(id)
        app.clearSavedSubagentsForChat(id)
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
        val rawEntries = AgentModelDiscoveryParser.deserializeModels(settings.getCachedModels(agentId))
        val exactCliId = AgentModelDiscoveryParser.resolveExactCliModelId(
            selectedModelOrVariant = modelId,
            effort = _uiState.value.selectedEffort,
            rawEntries = rawEntries
        )
        settings.setSelectedModelId(agentId, exactCliId)
        _uiState.update { it.copy(selectedModelId = exactCliId, statusToast = "Model updated") }
    }

    fun selectEffort(level: EffortLevel) {
        val agentId = _uiState.value.activeAgentId
        settings.selectedEffortLevel = level
        val rawEntries = AgentModelDiscoveryParser.deserializeModels(settings.getCachedModels(agentId))
        val resolvedCliId = AgentModelDiscoveryParser.resolveExactCliModelId(
            selectedModelOrVariant = _uiState.value.selectedModelId,
            effort = level,
            rawEntries = rawEntries
        )
        if (resolvedCliId != _uiState.value.selectedModelId) {
            settings.setSelectedModelId(agentId, resolvedCliId)
        }
        _uiState.update { it.copy(selectedEffort = level, selectedModelId = resolvedCliId) }
    }

    /** Queries real models dynamically from the active installed CLI via discover_models. */
    fun refreshModelsFromCli() {
        val agentId = _uiState.value.activeAgentId
        if (_uiState.value.isRefreshingModels) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isRefreshingModels = true, modelDiscoveryError = null) }
            // Primary path: live discover_models action inside agent_stdio_runner.py (`agy models` ONLY)
            runCatching { app.requestModelDiscovery(agentId) }

            // Safety timeout fallback in case bridge is still booting right after auth
            val waitStart = System.currentTimeMillis()
            while (_uiState.value.isRefreshingModels && System.currentTimeMillis() - waitStart < 14_000L) {
                delay(300L)
            }
            if (_uiState.value.isRefreshingModels) {
                // Strictly run ONLY `agy models` (never `--help`!)
                val cmd = "export PATH=\"/root/.local/bin:/usr/local/bin:\$PATH\"; command -v agy >/dev/null 2>&1 || { echo '__CODEGRAM_AGY_MISSING__'; exit 127; }; agy models"
                val (rc, out) = runCatching { launcher.runGuestCommand(cmd, inactivityTimeoutMs = 20_000L) }
                    .getOrDefault(-1 to "")
                val parsed = AgentModelDiscoveryParser.parseCliModelsText(out)
                if (parsed.isNotEmpty()) {
                    settings.setCachedModels(agentId, AgentModelDiscoveryParser.serializeModels(parsed))
                    val built = AgentModelDiscoveryParser.buildModelOptions(parsed)
                    val curSel = _uiState.value.selectedModelId
                    val nextSel = if (curSel.isBlank() || curSel == "default" || !AgentModelDiscoveryParser.isValidRealModelId(curSel)) {
                        AgentModelDiscoveryParser.resolveExactCliModelId(built.first().id, _uiState.value.selectedEffort, parsed).also {
                            settings.setSelectedModelId(agentId, it)
                        }
                    } else curSel
                    _uiState.update {
                        it.copy(
                            isRefreshingModels = false,
                            rawModels = parsed,
                            availableModels = built,
                            selectedModelId = nextSel,
                            modelDiscoveryError = null,
                            statusToast = "Loaded ${built.size} models"
                        )
                    }
                } else {
                    val lower = out.lowercase()
                    val errMsg = when {
                        out.contains("__CODEGRAM_AGY_MISSING__") -> "Antigravity CLI (agy) is not installed."
                        lower.contains("not logged in") || lower.contains("sign in") || lower.contains("login") || lower.contains("unauthenticated") || lower.contains("credentials") ->
                            "Not signed in to Antigravity CLI. Sign in and retry."
                        lower.contains("timeout") || lower.contains("timed out") || lower.contains("network") || lower.contains("unreachable") || lower.contains("connection") ->
                            "Could not reach Antigravity servers. Check your internet connection and retry."
                        rc != 0 -> "Failed to fetch models from agy (exit $rc). Tap Retry to try again."
                        else -> "Antigravity CLI returned no models."
                    }
                    val cachedRaw = AgentModelDiscoveryParser.deserializeModels(settings.getCachedModels(agentId))
                    _uiState.update {
                        it.copy(
                            isRefreshingModels = false,
                            rawModels = cachedRaw,
                            availableModels = AgentModelDiscoveryParser.buildModelOptions(cachedRaw),
                            modelDiscoveryError = errMsg,
                            statusToast = errMsg
                        )
                    }
                }
            }
        }
    }

    private fun buildModelOptions(cachedLines: List<String>): List<ModelOption> {
        val entries = AgentModelDiscoveryParser.deserializeModels(cachedLines)
        return AgentModelDiscoveryParser.buildModelOptions(entries)
    }

    fun loadWorkspaceFilesForMentions() {
        viewModelScope.launch(Dispatchers.IO) {
            val root = launcher.resolveHostFile(_uiState.value.workspacePath) ?: launcher.workspaceDir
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

    fun toggleBrowserEnabled() {
        val next = !_uiState.value.browserEnabled
        val convId = _uiState.value.activeConversationId
        _uiState.update { st ->
            st.copy(
                browserEnabled = next,
                conversations = if (convId != null) {
                    st.conversations.map { if (it.id == convId) it.copy(browserEnabled = next) else it }
                } else st.conversations,
                statusToast = if (next) "Browser Agent ON" else "Browser Agent OFF"
            )
        }
        if (convId != null) {
            viewModelScope.launch(Dispatchers.IO) {
                db.updateConversationBrowserEnabled(convId, next)
            }
        }
        if (!next && (convId == null || app.liveBrowserController.uiState.value.activeConversationId == convId)) {
            app.liveBrowserController.stopActiveSession()
        }
    }

    fun clearBrowserData() {
        app.liveBrowserController.clearAllBrowserData {
            showToast("Browser data cleared")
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

    private fun buildAgentEnv(): Map<String, String> = app.buildAgentEnv()

    override fun onCleared() {
        // Do NOT kill app.ptyAuthManager here; OAuth PTY must survive Activity/ViewModel recreation
        // while the user authorizes in Chrome / Custom Tabs.
        super.onCleared()
    }
}
