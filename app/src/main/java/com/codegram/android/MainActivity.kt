package com.codegram.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import java.util.concurrent.atomic.AtomicBoolean
import com.codegram.android.ui.theme.AmbientGlowBackground
import com.codegram.android.ui.theme.CodeGramThemeTokens
import com.codegram.android.ui.chat.ApprovalDialog
import com.codegram.android.ui.chat.ChatScreen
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
import com.codegram.android.ui.theme.CodeGramTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: CodeGramViewModel by viewModels()
    private val pendingMinimizeAfterPermission = AtomicBoolean(false)
    private var notificationPermissionRequestedOnce = false

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Call moveTaskToBack(true) strictly ONCE when returning from the single permission prompt.
        if (pendingMinimizeAfterPermission.compareAndSet(true, false)) {
            runCatching { moveTaskToBack(true) }
        }
    }

    private fun minimizeWithBackgroundNotification() {
        viewModel.markExplicitBackgroundDownload()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted && !notificationPermissionRequestedOnce) {
                notificationPermissionRequestedOnce = true
                pendingMinimizeAfterPermission.set(true)
                runCatching {
                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }.onFailure {
                    pendingMinimizeAfterPermission.set(false)
                    runCatching { moveTaskToBack(true) }
                }
                // Wait for permission callback; do NOT call moveTaskToBack(true) concurrently.
                return
            }
        }
        runCatching { moveTaskToBack(true) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val state by viewModel.uiState.collectAsState()
            val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
            val scope = rememberCoroutineScope()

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
                            onDownloadInBackground = { minimizeWithBackgroundNotification() },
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
                            onDownloadInBackground = { minimizeWithBackgroundNotification() },
                            onContinue = { viewModel.continueFromAgentPicker() },
                            onBack = { viewModel.navigateTo(AppScreen.ONBOARDING_BASE_SETUP) }
                        )
                    }

                    AppScreen.ONBOARDING_SIGN_IN -> {
                        AgentSignInScreen(
                            activeAgentId = state.activeAgentId,
                            authStatusMessage = state.authStatusMessage,
                            onStartOAuth = { ctx -> viewModel.launchAgentOAuth(ctx) },
                            onVerifyCode = { input -> viewModel.submitAuthCodeOrKey(input) },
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
                                    onSearchChange = { viewModel.updateSearchQuery(it) },
                                    onNewChat = {
                                        scope.launch { drawerState.close() }
                                        viewModel.startNewChat()
                                    },
                                    onOpenConversation = { conv ->
                                        scope.launch { drawerState.close() }
                                        viewModel.openConversation(conv)
                                    },
                                    onNavigate = { target ->
                                        scope.launch { drawerState.close() }
                                        viewModel.navigateTo(target)
                                    }
                                )
                            }
                        ) {
                            ChatScreen(
                                activeAgentId = state.activeAgentId,
                                installedAgents = state.installedAgents,
                                messages = state.messages,
                                isGenerating = state.isGenerating,
                                statusToast = state.statusToast,
                                onOpenDrawer = { scope.launch { drawerState.open() } },
                                onNewChat = { viewModel.startNewChat() },
                                onOpenSettings = { viewModel.navigateTo(AppScreen.SETTINGS) },
                                onSwitchAgent = { viewModel.selectActiveAgent(it) },
                                onOpenAgentsManager = { viewModel.navigateTo(AppScreen.AGENTS_MANAGER) },
                                onOpenTerminal = { viewModel.navigateTo(AppScreen.TERMINAL) },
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
                    }

                    AppScreen.TERMINAL -> {
                        FullTerminalScreen(
                            output = state.terminalOutput,
                            ctrlActive = state.terminalCtrlActive,
                            altActive = state.terminalAltActive,
                            onBack = { viewModel.navigateTo(AppScreen.MAIN_CHAT) },
                            onSwitchToChat = { viewModel.navigateTo(AppScreen.MAIN_CHAT) },
                            onNewSession = { viewModel.restartTerminal() },
                            onClear = { viewModel.clearTerminal() },
                            onSendInput = { viewModel.sendTerminalInput(it) },
                            onExtraKey = { viewModel.sendTerminalExtraKey(it) }
                        )
                    }

                    AppScreen.SETTINGS -> {
                        SettingsScreen(
                            isDarkTheme = state.isDarkTheme,
                            installedAgents = state.installedAgents,
                            activeAgentId = state.activeAgentId,
                            agentInstalls = state.agentInstalls,
                            baseRuntimeReady = state.baseRuntimeReady,
                            baseRuntimeSizeBytes = state.baseRuntimeSizeBytes,
                            isRepairRunning = state.isRepairRunning,
                            approvalPolicy = state.approvalPolicy,
                            onBack = { viewModel.navigateTo(AppScreen.MAIN_CHAT) },
                            onToggleTheme = { viewModel.toggleTheme(it) },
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
