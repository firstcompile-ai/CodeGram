package com.codegram.android

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import com.codegram.android.ui.components.BackgroundBannerState
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.codegram.android.data.AppScreen
import com.codegram.android.pty.ForegroundRuntimeService
import com.codegram.android.ui.chat.ApprovalDialog
import com.codegram.android.ui.chat.ChatScreen
import com.codegram.android.ui.chat.CodePreviewBottomSheet
import com.codegram.android.ui.chat.MessageActionsBottomSheet
import com.codegram.android.ui.chat.ProjectFolderPickerSheet
import com.codegram.android.ui.drawer.NavigationDrawerContent
import com.codegram.android.ui.onboarding.AgentPickerScreen
import com.codegram.android.ui.onboarding.AgentSignInScreen
import com.codegram.android.ui.onboarding.BaseSetupScreen
import com.codegram.android.ui.onboarding.WelcomeScreen
import com.codegram.android.ui.settings.AgentsManagerScreen
import com.codegram.android.ui.settings.GitHubBuilderScreen
import com.codegram.android.ui.settings.McpPluginsScreen
import com.codegram.android.ui.settings.PermissionsScreen
import com.codegram.android.ui.settings.SettingsScreen
import com.codegram.android.ui.terminal.FullTerminalScreen
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramTheme
import com.codegram.android.ui.theme.CodeGramThemeTokens
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : ComponentActivity() {
    private val viewModel: CodeGramViewModel by viewModels()
    private val pendingMinimizeAfterPermission = AtomicBoolean(false)
    private var notificationPermissionRequestedOnce = false

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        pendingMinimizeAfterPermission.set(false)
    }

    private val imagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val name = queryDisplayName(uri) ?: "screenshot_${System.currentTimeMillis()}.png"
            viewModel.attachUri(uri, name, isImage = true)
        }
    }

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val name = queryDisplayName(uri) ?: "attachment_${System.currentTimeMillis()}"
            viewModel.attachUri(uri, name, isImage = false)
        }
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportBackupToUri(uri)
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importBackupFromUri(uri)
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    /**
     * In-app background download flow: NEVER minimizes the app or calls finish().
     * Navigates immediately to Main Chat while ForegroundRuntimeService continues
     * silently with an IMPORTANCE_LOW live progress notification.
     */
    private fun continueDownloadInBackgroundInApp() {
        if (!ForegroundRuntimeService.isRunning) {
            ForegroundRuntimeService.start(this, acquireWakeLock = true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted && !notificationPermissionRequestedOnce) {
                notificationPermissionRequestedOnce = true
                runCatching {
                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
        viewModel.backgroundDownloadToChat()
    }

    private fun requestBatteryOptimizationExemption() {
        runCatching {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        }.onFailure {
            runCatching {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }

    private fun copyCrashLogToClipboard() {
        val log = viewModel.getLastCrashLog()
        if (log.isNullOrBlank()) {
            viewModel.showToast("No crash log found.")
            return
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("CodeGram Crash Log", log))
        viewModel.showToast("Crash log copied to clipboard.")
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshBatteryOptAndCrashState()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val state by viewModel.uiState.collectAsState()
            val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
            val scope = rememberCoroutineScope()

            LaunchedEffect(state.keepScreenAwake) {
                if (state.keepScreenAwake) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            CodeGramTheme(darkTheme = state.isDarkTheme) {
                if (state.isBootstrapping) {
                    val c = CodeGramThemeTokens.colors
                    AmbientGlowBackground {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_codegram_mark),
                                contentDescription = "CodeGram",
                                modifier = Modifier.size(92.dp)
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = "CodeGram",
                                color = c.textPrimary,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(20.dp))
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                color = c.accent,
                                strokeWidth = 2.dp
                            )
                        }
                    }
                    return@CodeGramTheme
                }

                when (state.currentScreen) {
                    AppScreen.ONBOARDING_WELCOME -> {
                        WelcomeScreen(
                            onGetStarted = { viewModel.navigateTo(AppScreen.ONBOARDING_BASE_SETUP) }
                        )
                    }

                    AppScreen.ONBOARDING_BASE_SETUP -> {
                        BaseSetupScreen(
                            progress = state.setupProgress,
                            isRunning = state.isBaseSetupRunning,
                            needsRecovery = state.needsSetupRecovery,
                            isRepairRunning = state.isRepairRunning,
                            onStartOrRetry = { viewModel.startBaseLinuxSetup(resetFirst = false) },
                            onResetAndRetry = { viewModel.startBaseLinuxSetup(resetFirst = true) },
                            onSoftRepair = { viewModel.runSoftRepair() },
                            onDownloadInBackground = { continueDownloadInBackgroundInApp() },
                            onBack = { viewModel.navigateTo(AppScreen.ONBOARDING_WELCOME) }
                        )
                    }

                    AppScreen.ONBOARDING_AGENT_PICKER -> {
                        AgentPickerScreen(
                            installedAgents = state.installedAgents,
                            activeAgentId = state.activeAgentId,
                            installProgress = state.agentInstalls,
                            onDownloadAgent = { viewModel.installAgent(it) },
                            onSelectAgent = { viewModel.selectActiveAgent(it) },
                            onDownloadInBackground = { continueDownloadInBackgroundInApp() },
                            onContinue = { viewModel.continueFromAgentPicker() },
                            onBack = { viewModel.navigateTo(AppScreen.ONBOARDING_BASE_SETUP) }
                        )
                    }

                    AppScreen.ONBOARDING_SIGN_IN -> {
                        AgentSignInScreen(
                            activeAgentId = state.activeAgentId,
                            authStatusMessage = state.authStatusMessage,
                            verifyButtonState = state.verifyButtonState,
                            verifyError = state.verifyError,
                            authShakeTrigger = state.authShakeTrigger,
                            oauthLaunching = state.oauthLaunching,
                            onStartOAuth = { ctx -> viewModel.launchAgentOAuth(ctx) },
                            onVerifyCode = { input -> viewModel.submitAuthCodeOrKey(input) },
                            onClearVerifyError = { viewModel.clearVerifyError() },
                            onSwitchAgent = { viewModel.navigateTo(AppScreen.ONBOARDING_AGENT_PICKER) },
                            onBack = { viewModel.navigateTo(AppScreen.ONBOARDING_AGENT_PICKER) }
                        )
                    }

                    AppScreen.MAIN_CHAT -> {
                        ModalNavigationDrawer(
                            drawerState = drawerState,
                            drawerContent = {
                                NavigationDrawerContent(
                                    searchQuery = state.searchQuery,
                                    conversations = state.conversations,
                                    installedCount = state.installedAgents.size,
                                    activeAgentId = state.activeAgentId,
                                    activeTerminalCount = state.terminalTabs.size,
                                    workspaceFolderName = state.workspacePath.trimEnd('/').substringAfterLast('/').ifBlank { "workspace" },
                                    onSearchChange = { viewModel.updateSearchQuery(it) },
                                    onNewChat = {
                                        scope.launch { drawerState.close() }
                                        viewModel.startNewChat()
                                    },
                                    onOpenConversation = { conv ->
                                        scope.launch { drawerState.close() }
                                        viewModel.openConversation(conv)
                                    },
                                    onOpenFolderPicker = {
                                        scope.launch { drawerState.close() }
                                        viewModel.openFolderPicker()
                                    },
                                    onNavigate = { target ->
                                        scope.launch { drawerState.close() }
                                        viewModel.navigateTo(target)
                                    }
                                )
                            }
                        ) {
                            val bannerState = BackgroundBannerState.compute(
                                isBaseSetupRunning = state.isBaseSetupRunning,
                                setupProgress = state.setupProgress,
                                agentInstalls = state.agentInstalls,
                                showReadyFlash = state.showBannerReadyFlash
                            )
                            ChatScreen(
                                activeAgentId = state.activeAgentId,
                                installedAgents = state.installedAgents,
                                messages = state.messages,
                                attachments = state.attachments,
                                isGenerating = state.isGenerating,
                                statusToast = state.statusToast,
                                workspacePath = state.workspacePath,
                                prefillPrompt = state.prefillPrompt,
                                bannerState = bannerState,
                                setupProgress = state.setupProgress,
                                bannerExpanded = state.bannerExpanded,
                                onPrefillConsumed = { viewModel.clearPrefillPrompt() },
                                onToggleBanner = { viewModel.toggleBannerExpanded() },
                                onOpenSetupDetails = { viewModel.navigateTo(AppScreen.ONBOARDING_BASE_SETUP) },
                                onRetrySetup = { viewModel.startBaseLinuxSetup(resetFirst = false) },
                                onOpenFolderPicker = { viewModel.openFolderPicker() },
                                onOpenFilePreview = { viewModel.openFilePreview(it) },
                                onMessageLongPress = { viewModel.openMessageMenu(it) },
                                onOpenDrawer = { scope.launch { drawerState.open() } },
                                onNewChat = { viewModel.startNewChat() },
                                onOpenSettings = { viewModel.navigateTo(AppScreen.SETTINGS) },
                                onSwitchAgent = { viewModel.selectActiveAgent(it) },
                                onOpenAgentsManager = { viewModel.navigateTo(AppScreen.AGENTS_MANAGER) },
                                onAttachImage = {
                                    runCatching {
                                        imagePickerLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }
                                },
                                onAttachFile = {
                                    runCatching { filePickerLauncher.launch(arrayOf("*/*")) }
                                },
                                onRemoveAttachment = { viewModel.removeAttachment(it) },
                                onSendPrompt = { viewModel.sendPrompt(it) },
                                onStop = { viewModel.stopActiveTurn() },
                                onUndo = { viewModel.undoMessageChanges(it) },
                                onDismissToast = { viewModel.clearToast() }
                            )
                        }

                        state.pendingApproval?.let { req ->
                            ApprovalDialog(
                                request = req,
                                onAllowOnce = { viewModel.respondToApproval("allow_once") },
                                onAllowSession = { viewModel.respondToApproval("allow_session") },
                                onDeny = { viewModel.respondToApproval("deny") }
                            )
                        }

                        if (state.showFolderPicker) {
                            ProjectFolderPickerSheet(
                                currentPath = state.workspacePath,
                                folders = state.workspaceFolders,
                                onSelectFolder = { viewModel.selectWorkspaceFolder(it) },
                                onCreateFolder = { viewModel.createWorkspaceFolder(it) },
                                onDismiss = { viewModel.closeFolderPicker() }
                            )
                        }

                        if (state.previewFilePath != null && state.previewFileContent != null) {
                            CodePreviewBottomSheet(
                                filePath = state.previewFilePath!!,
                                content = state.previewFileContent!!,
                                onDismiss = { viewModel.closeFilePreview() }
                            )
                        }

                        state.actionMenuMessage?.let { targetMsg ->
                            MessageActionsBottomSheet(
                                message = targetMsg,
                                onDismiss = { viewModel.closeMessageMenu() },
                                onCopyFull = {
                                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("CodeGram Message", targetMsg.content))
                                    viewModel.showToast("Message copied")
                                },
                                onCopyCodeOnly = { code ->
                                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("CodeGram Code", code))
                                    viewModel.showToast("Code copied")
                                },
                                onEditAndResend = { prompt ->
                                    viewModel.prefillComposer(prompt)
                                }
                            )
                        }
                    }

                    AppScreen.TERMINAL -> {
                        FullTerminalScreen(
                            tabs = state.terminalTabs,
                            activeTabId = state.activeTerminalTabId,
                            fontSizeSp = state.terminalFontSizeSp,
                            keepScreenAwake = state.keepScreenAwake,
                            onFontSizeChange = { viewModel.updateTerminalFontSize(it) },
                            onToggleKeepAwake = { viewModel.toggleKeepScreenAwake(it) },
                            onBack = { viewModel.navigateTo(AppScreen.MAIN_CHAT) },
                            onSwitchToChat = { viewModel.navigateTo(AppScreen.MAIN_CHAT) },
                            onNewTab = { viewModel.openNewTerminalTab() },
                            onSelectTab = { viewModel.selectTerminalTab(it) },
                            onCloseTab = { viewModel.closeTerminalTab(it) },
                            onReconnect = { viewModel.reconnectTerminal() },
                            onClear = { viewModel.clearTerminal() },
                            onSendInput = { viewModel.sendTerminalInput(it) },
                            onExtraKey = { viewModel.sendTerminalExtraKey(it) }
                        )
                    }

                    AppScreen.SETTINGS -> {
                        SettingsScreen(
                            isDarkTheme = state.isDarkTheme,
                            keepScreenAwake = state.keepScreenAwake,
                            isIgnoringBatteryOpt = state.isIgnoringBatteryOpt,
                            hasCrashLog = state.hasCrashLog,
                            installedAgents = state.installedAgents,
                            activeAgentId = state.activeAgentId,
                            agentInstalls = state.agentInstalls,
                            baseRuntimeReady = state.baseRuntimeReady,
                            baseRuntimeSizeBytes = state.baseRuntimeSizeBytes,
                            isRepairRunning = state.isRepairRunning,
                            approvalPolicy = state.approvalPolicy,
                            onBack = { viewModel.navigateTo(AppScreen.MAIN_CHAT) },
                            onToggleTheme = { viewModel.toggleTheme(it) },
                            onToggleKeepAwake = { viewModel.toggleKeepScreenAwake(it) },
                            onRequestBatteryExemption = { requestBatteryOptimizationExemption() },
                            onCopyCrashLog = { copyCrashLogToClipboard() },
                            onExportBackup = {
                                runCatching { exportBackupLauncher.launch("codegram-backup.json") }
                            },
                            onImportBackup = {
                                runCatching { importBackupLauncher.launch(arrayOf("application/json", "*/*")) }
                            },
                            onManageAgents = { viewModel.navigateTo(AppScreen.AGENTS_MANAGER) },
                            onDownloadAgent = { viewModel.installAgent(it) },
                            onSoftRepair = { viewModel.runSoftRepair() },
                            onOpenPermissions = { viewModel.navigateTo(AppScreen.PERMISSIONS) },
                            onSignOut = { viewModel.signOutActiveAgent() }
                        )
                    }

                    AppScreen.AGENTS_MANAGER -> {
                        AgentsManagerScreen(
                            installedAgents = state.installedAgents,
                            activeAgentId = state.activeAgentId,
                            installProgress = state.agentInstalls,
                            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) },
                            onInstall = { viewModel.installAgent(it) },
                            onSetActive = { viewModel.selectActiveAgent(it) },
                            onRemove = { viewModel.removeAgent(it) },
                            onSignInAgent = { agentId ->
                                viewModel.selectActiveAgent(agentId)
                                viewModel.navigateTo(AppScreen.ONBOARDING_SIGN_IN)
                            }
                        )
                    }

                    AppScreen.PERMISSIONS -> {
                        PermissionsScreen(
                            policy = state.approvalPolicy,
                            rules = state.approvalRules,
                            onBack = { viewModel.navigateTo(AppScreen.SETTINGS) },
                            onSelectPolicy = { viewModel.setApprovalPolicy(it) },
                            onDeleteRule = { viewModel.deleteApprovalRule(it) }
                        )
                    }

                    AppScreen.GITHUB_BUILDER -> {
                        GitHubBuilderScreen(
                            repoSlug = state.githubRepoSlug,
                            onBack = { viewModel.navigateTo(AppScreen.MAIN_CHAT) },
                            onSaveRepo = { viewModel.saveGithubRepoSlug(it) },
                            onOpenTerminal = { viewModel.navigateTo(AppScreen.TERMINAL) }
                        )
                    }

                    AppScreen.MCP_PLUGINS -> {
                        McpPluginsScreen(
                            onBack = { viewModel.navigateTo(AppScreen.MAIN_CHAT) },
                            onOpenTerminal = { viewModel.navigateTo(AppScreen.TERMINAL) }
                        )
                    }
                }
            }
        }
    }
}
