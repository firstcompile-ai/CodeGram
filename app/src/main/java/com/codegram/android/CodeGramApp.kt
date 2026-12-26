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
    // Strictly lazy so Application.onCreate() performs ZERO disk, SQLite, or process work.
    val database: CodeGramDatabase by lazy { CodeGramDatabase(this) }
    val settings: SettingsStore by lazy { SettingsStore(this) }
    val prootLauncher: PRootLauncher by lazy { PRootLauncher(this) }
    val baseLinuxInstaller: BaseLinuxInstaller by lazy { BaseLinuxInstaller(prootLauncher) }
    val agentInstaller: AgentInstaller by lazy { AgentInstaller(prootLauncher) }
    val softRepairManager: SoftRepairManager by lazy { SoftRepairManager(prootLauncher) }
    val stdioAgentBridge: StdioAgentBridge by lazy { StdioAgentBridge(prootLauncher) }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var baseSetupJob: Job? = null
    private val agentInstallJobs = mutableMapOf<AgentId, Job>()

    private val _baseSetupProgress = MutableStateFlow(SetupProgress())
    val baseSetupProgress: StateFlow<SetupProgress> = _baseSetupProgress.asStateFlow()

    private val _isBaseSetupRunning = MutableStateFlow(false)
    val isBaseSetupRunning: StateFlow<Boolean> = _isBaseSetupRunning.asStateFlow()

    private val _agentInstalls = MutableStateFlow<Map<AgentId, AgentInstallProgress>>(emptyMap())
    val agentInstalls: StateFlow<Map<AgentId, AgentInstallProgress>> = _agentInstalls.asStateFlow()

    @Volatile
    var backgroundDownloadExplicitlyRequested: Boolean = false

    fun isAnyDownloadRunning(): Boolean =
        _isBaseSetupRunning.value || _agentInstalls.value.values.any { it.running }

    /**
     * Called from ForegroundRuntimeService.onTaskRemoved() when the user swipes the app away
     * without tapping "Download in background". Cancels active jobs and cleans orphan PRoot locks.
     */
    fun cancelActiveDownloadsAndCleanup() {
        backgroundDownloadExplicitlyRequested = false
        baseSetupJob?.cancel()
        baseSetupJob = null
        agentInstallJobs.values.forEach { it.cancel() }
        agentInstallJobs.clear()
        _isBaseSetupRunning.value = false
        appScope.launch {
            prootLauncher.killOrphanPRootProcesses()
            prootLauncher.removeStaleAptLocks()
        }
    }

    /**
     * Runs Base Linux setup in an application-scoped coroutine backed by
     * ForegroundRuntimeService + partial WakeLock so downloads survive backgrounding.
     */
    fun startBaseLinuxSetup(resetFirst: Boolean = false) {
        if (_isBaseSetupRunning.value) return
        backgroundDownloadExplicitlyRequested = false
        ForegroundRuntimeService.start(this, acquireWakeLock = true)
        _isBaseSetupRunning.value = true
        _baseSetupProgress.value = SetupProgress()

        baseSetupJob = appScope.launch {
            try {
                baseLinuxInstaller.install(resetFirst = resetFirst).collect { progress ->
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
                        backgroundDownloadExplicitlyRequested = false
                        ForegroundRuntimeService.postCompletion(
                            context = this@CodeGramApp,
                            title = "CodeGram setup complete",
                            body = "CodeGram setup complete — Tap to continue"
                        )
                        ForegroundRuntimeService.releaseWakeLock(this@CodeGramApp)
                    } else if (progress.error != null) {
                        _isBaseSetupRunning.value = false
                        backgroundDownloadExplicitlyRequested = false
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
                if (!isAnyDownloadRunning()) {
                    backgroundDownloadExplicitlyRequested = false
                    ForegroundRuntimeService.releaseWakeLock(this@CodeGramApp)
                }
            }
        }
    }

    /**
     * Runs on-demand coding agent installation in the application scope with
     * ForegroundRuntimeService + WakeLock and live notification updates.
     */
    fun startAgentInstall(agentId: AgentId, onInstalled: () -> Unit = {}) {
        if (_agentInstalls.value[agentId]?.running == true) return
        backgroundDownloadExplicitlyRequested = false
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
                if (!isAnyDownloadRunning()) {
                    backgroundDownloadExplicitlyRequested = false
                    ForegroundRuntimeService.releaseWakeLock(this@CodeGramApp)
                }
            }
        }
        agentInstallJobs[agentId] = job
    }
}
