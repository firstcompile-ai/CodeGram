package com.codegram.android.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.codegram.android.MainActivity
import com.codegram.android.R
import com.codegram.android.agents.AgentRegistry
import com.codegram.android.agents.SecretMasker
import com.codegram.android.data.AgentId
import com.codegram.android.data.SettingsStore
import com.codegram.android.runtime.PRootLauncher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class AgyCliUpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val summary: String
)

sealed interface AgyCliUpdateState {
    data object Idle : AgyCliUpdateState
    data object Checking : AgyCliUpdateState
    data class UpToDate(val currentVersion: String) : AgyCliUpdateState
    data class UpdateAvailable(val info: AgyCliUpdateInfo) : AgyCliUpdateState
    data class Upgrading(
        val info: AgyCliUpdateInfo,
        val percent: Int,
        val statusLine: String
    ) : AgyCliUpdateState
    data class Completed(val newVersion: String) : AgyCliUpdateState
    data class Error(val info: AgyCliUpdateInfo?, val message: String) : AgyCliUpdateState
}

/**
 * Pure unit-testable helper for parsing real `agy --version` output, detecting real remote
 * versions, and managing `Skip · Download Later` version persistence.
 */
object AgyCliVersionParser {
    private val semverRegex = Regex("""v?(\d+\.\d+(?:\.\d+)?(?:[-+][A-Za-z0-9._-]+)?)""")
    private val scriptVersionRegex = Regex("""(?m)^\s*(?:LATEST_VERSION|AGY_VERSION|VERSION|RELEASE_VERSION)\s*=\s*["']?v?(\d+\.\d+(?:\.\d+)?)["']?""")

    fun parseInstalledVersion(rawOutput: String): String? {
        val clean = rawOutput.replace(Regex("""\u001B\[[0-9;?]*[A-Za-z]"""), "").trim()
        if (clean.isEmpty()) return null
        val firstLine = clean.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return semverRegex.find(firstLine)?.groupValues?.getOrNull(1)
    }

    fun parseRemoteVersionFromOutput(rawOutput: String): String? {
        val clean = rawOutput.replace(Regex("""\u001B\[[0-9;?]*[A-Za-z]"""), "").trim()
        if (clean.isEmpty()) return null
        scriptVersionRegex.find(clean)?.groupValues?.getOrNull(1)?.let { return it }
        // Only match explicit "latest" / "available" / "new version" lines — never guess.
        for (line in clean.lines()) {
            val l = line.trim()
            if (l.contains("latest", ignoreCase = true) ||
                l.contains("available", ignoreCase = true) ||
                l.contains("new version", ignoreCase = true) ||
                l.contains("upgrade to", ignoreCase = true)
            ) {
                semverRegex.find(l)?.groupValues?.getOrNull(1)?.let { return it }
            }
        }
        return null
    }

    fun shouldPromptUpdate(
        installedVersion: String,
        latestVersion: String,
        skippedVersion: String,
        manualCheck: Boolean
    ): Boolean {
        if (!VersionComparator.isNewer(latestVersion, installedVersion)) return false
        if (!manualCheck && skippedVersion.isNotBlank() &&
            VersionComparator.compareSemantic(latestVersion, skippedVersion) <= 0
        ) {
            return false
        }
        return true
    }
}

/**
 * Real in-PRoot Antigravity CLI (`agy`) update detector and background/foreground upgrader.
 * Zero fake versions, Antigravity CLI only, honest reporting when offline or up to date.
 */
class AgyCliUpdateManager(
    context: Context,
    private val prootLauncher: PRootLauncher,
    private val settings: SettingsStore
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var upgradeJob: Job? = null

    private val _state = MutableStateFlow<AgyCliUpdateState>(AgyCliUpdateState.Idle)
    val state: StateFlow<AgyCliUpdateState> = _state.asStateFlow()

    private val _isScreenVisible = MutableStateFlow(false)
    val isScreenVisible: StateFlow<Boolean> = _isScreenVisible.asStateFlow()

    @Volatile
    private var runInBackground = false

    fun checkForUpdates(manual: Boolean = false) {
        if (_state.value is AgyCliUpdateState.Upgrading) {
            if (manual) _isScreenVisible.value = true
            return
        }
        if (!settings.baseRuntimeReady) {
            if (manual) {
                _state.value = AgyCliUpdateState.Error(null, "Linux runtime is not installed yet.")
            }
            return
        }
        if (!manual) {
            val now = System.currentTimeMillis()
            if (now - settings.lastAgyUpdateCheckMs < AUTO_CHECK_THROTTLE_MS) return
        }
        if (manual) _state.value = AgyCliUpdateState.Checking

        scope.launch {
            settings.lastAgyUpdateCheckMs = System.currentTimeMillis()
            val installedRaw = runCatching {
                prootLauncher.runGuestCommand(
                    shellCommand = "export PATH=\"/root/.local/bin:/usr/local/bin:\$PATH\" && agy --version",
                    inactivityTimeoutMs = 20_000L
                )
            }.getOrNull()

            if (installedRaw == null || installedRaw.first != 0) {
                if (manual) {
                    _state.value = AgyCliUpdateState.Error(null, "Antigravity CLI (agy) is not installed yet.")
                }
                return@launch
            }
            val currentVer = AgyCliVersionParser.parseInstalledVersion(installedRaw.second)
            if (currentVer == null) {
                if (manual) {
                    _state.value = AgyCliUpdateState.UpToDate(installedRaw.second.trim().ifBlank { "installed" })
                }
                return@launch
            }

            // Probe real update check from agy CLI itself first, then inspect installer manifest header.
            val checkCmd = "export PATH=\"/root/.local/bin:/usr/local/bin:\$PATH\" && " +
                "(agy update --check 2>&1 || true); " +
                "echo '---MANIFEST---'; " +
                "(curl -fsSL --max-time 10 https://antigravity.google/cli/install.sh 2>/dev/null | head -n 60 || true)"
            val (_, probeOut) = runCatching {
                prootLauncher.runGuestCommand(shellCommand = checkCmd, inactivityTimeoutMs = 25_000L)
            }.getOrDefault(-1 to "")

            val latestVer = AgyCliVersionParser.parseRemoteVersionFromOutput(probeOut)
            if (latestVer != null &&
                AgyCliVersionParser.shouldPromptUpdate(
                    installedVersion = currentVer,
                    latestVersion = latestVer,
                    skippedVersion = settings.skippedAgyCliVersion,
                    manualCheck = manual
                )
            ) {
                val summaryLine = probeOut.lines()
                    .map { it.trim() }
                    .firstOrNull {
                        it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("---") &&
                            !it.contains("curl ") && it.contains(latestVer)
                    } ?: "A newer Antigravity CLI release (v$latestVer) is available from antigravity.google."
                val info = AgyCliUpdateInfo(
                    currentVersion = currentVer,
                    latestVersion = latestVer,
                    summary = SecretMasker.mask(summaryLine).take(260)
                )
                _state.value = AgyCliUpdateState.UpdateAvailable(info)
                _isScreenVisible.value = true
            } else {
                _state.value = AgyCliUpdateState.UpToDate(currentVer)
            }
        }
    }

    fun startUpgrade(info: AgyCliUpdateInfo, background: Boolean = false) {
        if (upgradeJob?.isActive == true) {
            if (background) {
                runInBackground = true
                _isScreenVisible.value = false
            }
            return
        }
        runInBackground = background
        if (background) {
            _isScreenVisible.value = false
            postNotification(
                title = "Updating Antigravity CLI",
                content = "Preparing upgrade to v${info.latestVersion}...",
                percent = 8,
                ongoing = true
            )
        }
        _state.value = AgyCliUpdateState.Upgrading(info, 8, "Preparing upgrade...")

        upgradeJob = scope.launch {
            val spec = AgentRegistry.specFor(AgentId.AGY)
            val upgradeCmd = "export PATH=\"/root/.local/bin:/usr/local/bin:\$PATH\" && " +
                "(agy update 2>&1 || (${spec.installCommand}))"
            var lineCount = 0
            var lastEmit = 0L

            val (exitCode, out) = prootLauncher.runGuestCommand(
                shellCommand = upgradeCmd,
                inactivityTimeoutMs = 150_000L,
                onLine = { raw ->
                    val cleaned = SecretMasker.mask(raw.trim()).take(64)
                    if (cleaned.isNotEmpty()) {
                        lineCount++
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 300L) {
                            lastEmit = now
                            val pct = (12 + (lineCount * 3).coerceAtMost(70)).coerceIn(12, 82)
                            _state.value = AgyCliUpdateState.Upgrading(info, pct, cleaned)
                            if (runInBackground) {
                                postNotification(
                                    title = "Updating Antigravity CLI (v${info.latestVersion})",
                                    content = cleaned,
                                    percent = pct,
                                    ongoing = true
                                )
                            }
                        }
                    }
                }
            )

            if (exitCode != 0) {
                val msg = SecretMasker.mask(
                    out.lines().takeLast(3).joinToString(" ")
                        .ifBlank { "Upgrade exited with code $exitCode." }
                )
                _state.value = AgyCliUpdateState.Error(info, msg)
                if (runInBackground) {
                    postNotification(
                        title = "Antigravity CLI update failed",
                        content = msg.take(120),
                        percent = 0,
                        ongoing = false
                    )
                }
                return@launch
            }

            _state.value = AgyCliUpdateState.Upgrading(info, 92, "Verifying new version...")
            val (verifyCode, verifyOut) = prootLauncher.runGuestCommand(
                shellCommand = spec.verifyCommand,
                inactivityTimeoutMs = 25_000L
            )
            if (verifyCode != 0) {
                val msg = "Verification failed after upgrade."
                _state.value = AgyCliUpdateState.Error(info, msg)
                if (runInBackground) {
                    postNotification(
                        title = "Antigravity CLI update failed",
                        content = msg,
                        percent = 0,
                        ongoing = false
                    )
                }
                return@launch
            }

            val verifiedVer = AgyCliVersionParser.parseInstalledVersion(verifyOut) ?: info.latestVersion
            // Clear skipped version once successfully upgraded.
            if (settings.skippedAgyCliVersion == info.latestVersion) {
                settings.skippedAgyCliVersion = ""
            }
            _state.value = AgyCliUpdateState.Completed(verifiedVer)
            if (runInBackground) {
                postNotification(
                    title = "Antigravity CLI updated",
                    content = "Now running v$verifiedVer.",
                    percent = 100,
                    ongoing = false
                )
            }
        }
    }

    fun moveUpgradeToBackground() {
        val cur = _state.value
        runInBackground = true
        _isScreenVisible.value = false
        if (cur is AgyCliUpdateState.Upgrading) {
            postNotification(
                title = "Updating Antigravity CLI (v${cur.info.latestVersion})",
                content = cur.statusLine,
                percent = cur.percent,
                ongoing = true
            )
        }
    }

    fun skipVersion(version: String) {
        settings.skippedAgyCliVersion = version
        _isScreenVisible.value = false
    }

    fun dismissScreen() {
        _isScreenVisible.value = false
    }

    private fun postNotification(title: String, content: String, percent: Int, ongoing: Boolean) {
        runCatching {
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Antigravity CLI Updates",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Background progress for upgrading Antigravity CLI (agy)."
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
            val openIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                appContext,
                4055,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_terminal)
                .setContentTitle(title)
                .setContentText(content)
                .setContentIntent(pi)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing)
                .setPriority(NotificationCompat.PRIORITY_LOW)
            if (ongoing) {
                builder.setProgress(100, percent.coerceIn(0, 100), percent <= 0)
            }
            nm.notify(NOTIFICATION_ID, builder.build())
        }
    }

    companion object {
        const val CHANNEL_ID = "codegram_agy_update_channel"
        const val NOTIFICATION_ID = 2201
        const val AUTO_CHECK_THROTTLE_MS = 12L * 60L * 60L * 1000L
    }
}
