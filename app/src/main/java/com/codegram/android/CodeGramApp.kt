package com.codegram.android

import android.app.Application
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgentInstallProgress
import com.codegram.android.data.AuthStatus
import com.codegram.android.data.CodeGramDatabase
import com.codegram.android.data.InstalledAgent
import com.codegram.android.data.SettingsStore
import com.codegram.android.data.SetupProgress
import com.codegram.android.data.TelemetryMode
import com.codegram.android.pty.ForegroundRuntimeService
import com.codegram.android.pty.StdioAgentBridge
import com.codegram.android.runtime.AgentInstaller
import com.codegram.android.runtime.BaseLinuxInstaller
import com.codegram.android.runtime.PRootLauncher
import com.codegram.android.runtime.SoftRepairManager
import com.codegram.android.ui.components.formatMb
import com.codegram.android.ui.components.formatSpeedMbPerSec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class CodeGramApp : Application() {
    lateinit var database: CodeGramDatabase
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var prootLauncher: PRootLauncher
        private set
    lateinit var baseLinuxInstaller: BaseLinuxInstaller
        private set
    lateinit var agentInstaller: AgentInstaller
        private set
    lateinit var softRepairManager: SoftRepairManager
        private set
    lateinit var stdioAgentBridge: StdioAgentBridge
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var baseSetupJob: Job? = null
    private val agentInstallJobs = mutableMapOf<AgentId, Job>()

    private val _baseSetupProgress = MutableStateFlow(SetupProgress())
    val baseSetupProgress: StateFlow<SetupProgress> = _baseSetupProgress.asStateFlow()

    private val _isBaseSetupRunning = MutableStateFlow(false)
    val isBaseSetupRunning: StateFlow<Boolean> = _isBaseSetupRunning.asStateFlow()

    private val _agentInstalls = MutableStateFlow<Map<AgentId, AgentInstallProgress>>(emptyMap())
    val agentInstalls: StateFlow<Map<AgentId, AgentInstallProgress>> = _agentInstalls.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        database = CodeGramDatabase(this)
        settings = SettingsStore(this)
        prootLauncher = PRootLauncher(this)
        baseLinuxInstaller = BaseLinuxInstaller(prootLauncher)
        agentInstaller = AgentInstaller(prootLauncher)
        softRepairManager = SoftRepairManager(prootLauncher)
        stdioAgentBridge = StdioAgentBridge(prootLauncher)
    }

    /**
     * Runs Base Linux setup in an application-scoped coroutine backed by
     * ForegroundRuntimeService + partial WakeLock so downloads never stop when minimized.
     */
    fun startBaseLinuxSetup() {
        if (_isBaseSetupRunning.value) return
        ForegroundRuntimeService.start(this, acquireWakeLock = true)
        _isBaseSetupRunning.value = true
        _baseSetupProgress.value = SetupProgress()

        baseSetupJob = appScope.launch {
            try {
                baseLinuxInstaller.install().collect { progress ->
                    _baseSetupProgress.value = progress
                    val notifBody = when (progress.telemetryMode) {
                        TelemetryMode.HTTP_DOWNLOAD ->
                            "${formatMb(progress.downloadedBytes)} / ${formatMb(progress.totalBytes)} · ${formatSpeedMbPerSec(progress.bytesPerSec)}"
                        TelemetryMode.DISK_INSTALL ->
                            progress.activeFile.ifBlank { "On disk: ${formatMb(progress.diskSizeBytes)}" }
                        else -> progress.activeFile.ifBlank { "Working..." }
                    }
                    if (!progress.completed && progress.error == null) {
                        ForegroundRuntimeService.updateProgress(
                            context = this@CodeGramApp,
                            title = progress.stageTitle,
                            body = notifBody,
                            percent = progress.percent
                        )
                    }
                    if (progress.completed) {
                        settings.baseRuntimeReady = true
                        _isBaseSetupRunning.value = false
                        ForegroundRuntimeService.postCompletion(
                            context = this@CodeGramApp,
                            title = "CodeGram setup complete",
                            body = "CodeGram setup complete — Tap to continue"
                        )
                        ForegroundRuntimeService.releaseWakeLock(this@CodeGramApp)
                    } else if (progress.error != null) {
                        _isBaseSetupRunning.value = false
                        ForegroundRuntimeService.postError(
                            context = this@CodeGramApp,
                            title = "CodeGram setup paused",
                            body = progress.error
                        )
                        ForegroundRuntimeService.releaseWakeLock(this@CodeGramApp)
                    }
                }
            } finally {
                _isBaseSetupRunning.value = false
                ForegroundRuntimeService.releaseWakeLock(this@CodeGramApp)
            }
        }
    }

    /**
     * Runs on-demand coding agent installation in the application scope with
     * ForegroundRuntimeService + WakeLock and live notification updates.
     */
    fun startAgentInstall(agentId: AgentId, onInstalled: () -> Unit = {}) {
        if (_agentInstalls.value[agentId]?.running == true) return
        ForegroundRuntimeService.start(this, acquireWakeLock = true)

        val job = appScope.launch {
            try {
                agentInstaller.installAgent(agentId).collect { progress ->
                    _agentInstalls.update { it + (agentId to progress) }
                    if (progress.running) {
                        ForegroundRuntimeService.updateProgress(
                            context = this@CodeGramApp,
                            title = "Installing ${agentId.displayName}",
                            body = progress.statusLine,
                            percent = progress.percent
                        )
                    } else if (progress.error == null && progress.percent == 100) {
                        val existing = database.listInstalledAgents()
                        val makeActive = existing.isEmpty() || settings.activeAgentId == agentId
                        val hasAuth = prootLauncher.authVault.hasExistingCredentials(agentId) ||
                            settings.getApiKey(agentId).isNotBlank()
                        database.upsertInstalledAgent(
                            InstalledAgent(
                                agentId = agentId,
                                version = progress.statusLine,
                                isActive = makeActive,
                                authStatus = if (hasAuth) AuthStatus.SIGNED_IN else AuthStatus.SIGNED_OUT,
                                installedAt = System.currentTimeMillis()
                            )
                        )
                        if (makeActive) settings.activeAgentId = agentId
                        ForegroundRuntimeService.postCompletion(
                            context = this@CodeGramApp,
                            title = "${agentId.displayName} ready",
                            body = "CodeGram setup complete — Tap to continue"
                        )
                        onInstalled()
                    } else if (progress.error != null) {
                        ForegroundRuntimeService.postError(
                            context = this@CodeGramApp,
                            title = "${agentId.displayName} install failed",
                            body = progress.error
                        )
                    }
                }
            } finally {
                agentInstallJobs.remove(agentId)
                if (!_isBaseSetupRunning.value && _agentInstalls.value.values.none { it.running }) {
                    ForegroundRuntimeService.releaseWakeLock(this@CodeGramApp)
                }
            }
        }
        agentInstallJobs[agentId] = job
    }
}
