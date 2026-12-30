package com.codegram.android.runtime

import com.codegram.android.agents.AgentRegistry
import com.codegram.android.agents.SecretMasker
import com.codegram.android.data.AgentId
import com.codegram.android.pty.DirectPtySession
import com.codegram.android.pty.PtyEvent
import com.codegram.android.pty.PtySessionHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class PtyAuthSnapshot(
    val activeAgentId: AgentId? = null,
    val sessionStarted: Boolean = false,
    val isRunning: Boolean = false,
    val detectedUrl: String? = null,
    val exitCode: Int? = null,
    val authLog: String = "",
    val lastErrorLine: String? = null,
    val completionDetected: Boolean = false,
    val detectedEmail: String = ""
)

sealed interface AuthVerifyOutcome {
    data class Verified(val detail: String) : AuthVerifyOutcome
    data class Failed(val message: String, val authLog: String) : AuthVerifyOutcome
}

/**
 * Application-scoped persistent PTY OAuth session manager.
 *
 * Lives on CodeGramApp (never inside a Composable or ViewModel) so opening Chrome /
 * Custom Tabs for Google OAuth NEVER kills or respawns the live
 * PRoot PTY process waiting on stdin.
 */
class PtyAuthManager(
    private val vaultRootProvider: () -> File,
    private val ensureResolvConfFn: () -> Unit,
    private val sessionFactory: (agentId: AgentId, cwd: String, extraEnv: Map<String, String>) -> PtySessionHandle,
    private val probeAuthFn: (agentId: AgentId) -> Boolean
) {
    constructor(launcher: PRootLauncher) : this(
        vaultRootProvider = { launcher.authVault.vaultRoot },
        ensureResolvConfFn = { launcher.ensureResolvConf(forceWrite = true) },
        sessionFactory = { agentId, cwd, extraEnv ->
            val spec = AgentRegistry.specFor(agentId)
            DirectPtySession(
                launcher = launcher,
                mode = "exec",
                command = spec.loginCommand,
                cwd = cwd,
                extraEnv = extraEnv
            )
        },
        probeAuthFn = { agentId ->
            val spec = AgentRegistry.specFor(agentId)
            val (code, out) = try {
                launcher.runGuestCommand(spec.verifyCommand, inactivityTimeoutMs = 15_000L)
            } catch (_: Exception) {
                -1 to ""
            }
            code == 0 && out.isNotBlank()
        }
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var liveSession: PtySessionHandle? = null
    private val rawBuffer = StringBuilder()

    private val _snapshot = MutableStateFlow(PtyAuthSnapshot())
    val snapshot: StateFlow<PtyAuthSnapshot> = _snapshot.asStateFlow()

    fun isLiveSessionRunning(): Boolean = liveSession?.isRunning == true

    fun startOAuthSession(
        agentId: AgentId,
        cwd: String,
        extraEnv: Map<String, String> = emptyMap(),
        onUrlDetected: (String) -> Unit,
        onAutoCompleted: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        closeSession()
        synchronized(rawBuffer) { rawBuffer.clear() }
        ensureResolvConfFn()

        val session = sessionFactory(agentId, cwd, extraEnv)
        liveSession = session
        _snapshot.value = PtyAuthSnapshot(
            activeAgentId = agentId,
            sessionStarted = true,
            isRunning = true
        )

        var urlDispatched = false
        scope.launch {
            session.events.collect { ev ->
                when (ev) {
                    is PtyEvent.Ready -> {
                        _snapshot.update { it.copy(isRunning = true) }
                    }
                    is PtyEvent.Output -> {
                        val combined = synchronized(rawBuffer) {
                            rawBuffer.append(ev.data)
                            if (rawBuffer.length > 16_000) {
                                rawBuffer.delete(0, rawBuffer.length - 12_000)
                            }
                            rawBuffer.toString()
                        }
                        val maskedLog = SecretMasker.mask(combined).takeLast(4_000)
                        val maybeUrl = if (!urlDispatched) SecretMasker.extractAuthUrl(combined) else null
                        val completed = ev.data.lines().any { isCompletionLine(it) }
                        val emailFromChunk = ev.data.lines().firstNotNullOfOrNull { extractCompletedEmail(it) }
                        val errLine = ev.data.lines().firstOrNull { isAuthErrorLine(it) }?.trim()
                            ?.let { SecretMasker.mask(it).take(180) }

                        _snapshot.update {
                            it.copy(
                                detectedUrl = maybeUrl ?: it.detectedUrl,
                                authLog = maskedLog,
                                completionDetected = it.completionDetected || completed,
                                lastErrorLine = errLine ?: it.lastErrorLine,
                                detectedEmail = emailFromChunk ?: it.detectedEmail
                            )
                        }
                        if (maybeUrl != null && !urlDispatched) {
                            urlDispatched = true
                            onUrlDetected(maybeUrl)
                        }
                        if (completed && agentId != AgentId.AGY) {
                            onAutoCompleted()
                        }
                    }
                    is PtyEvent.Exited -> {
                        _snapshot.update {
                            it.copy(isRunning = false, exitCode = ev.code)
                        }
                    }
                    is PtyEvent.Error -> {
                        val masked = SecretMasker.mask(ev.message)
                        _snapshot.update {
                            it.copy(isRunning = false, lastErrorLine = masked)
                        }
                        onError(masked)
                    }
                }
            }
        }
        session.start(cols = 100, rows = 30)
    }

    /**
     * Submits the cleaned authorization code + CRLF directly into the LIVE PTY stdin
     * and polls up to 45 seconds for real CLI completion, real vault credential changes,
     * or real CLI error output.
     */
    suspend fun submitCodeAndWait(
        agentId: AgentId,
        rawInput: String,
        timeoutMs: Long = VERIFY_TIMEOUT_MS,
        pollIntervalMs: Long = 500L
    ): AuthVerifyOutcome {
        val spec = AgentRegistry.specFor(agentId)
        val session = liveSession

        // Wait briefly only if the PTY process is still in the middle of spawning.
        var spawnWaitMs = 0L
        while (session != null && session.isStarting && spawnWaitMs < 3_000L) {
            delay(50L)
            spawnWaitMs += 50L
        }

        if (session == null || !session.isRunning) {
            val prevLog = _snapshot.value.authLog
            val message = if (_snapshot.value.sessionStarted) {
                "Auth session closed — tap ${spec.primaryActionLabel} to start a fresh sign-in."
            } else {
                "Tap '${spec.primaryActionLabel}' first to start the live PTY sign-in session."
            }
            return AuthVerifyOutcome.Failed(message, prevLog)
        }

        val cleanedCode = normalizeSubmittedCode(rawInput)
        if (cleanedCode.isBlank()) {
            return AuthVerifyOutcome.Failed("Paste the authorization code first.", _snapshot.value.authLog)
        }

        val beforeStamp = captureVaultCredentialStamp(agentId)
        _snapshot.update { it.copy(lastErrorLine = null, completionDetected = false) }

        // Synchronously flush cleaned code + CRLF directly into the live PTY stdin.
        val wrote = session.sendInputAndFlush(buildPtyStdinPayload(cleanedCode))
        if (!wrote) {
            return AuthVerifyOutcome.Failed(
                "Auth session closed — tap ${spec.primaryActionLabel} to start a fresh sign-in.",
                _snapshot.value.authLog
            )
        }

        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            delay(pollIntervalMs)
            val snap = _snapshot.value
            val afterStamp = captureVaultCredentialStamp(agentId)
            val vaultUpdated = afterStamp != beforeStamp && hasRealCredentialFile(agentId)

            if (vaultUpdated || snap.completionDetected) {
                return AuthVerifyOutcome.Verified("Credentials verified in persistent Auth Vault.")
            }

            if (!session.isRunning) {
                val exit = snap.exitCode
                if (exit == 0 && (hasRealCredentialFile(agentId) || (probeAuthFn(agentId) && hasRealCredentialFile(agentId)))) {
                    return AuthVerifyOutcome.Verified("Authenticated successfully.")
                }
                val realErr = snap.lastErrorLine
                    ?: extractMostUsefulErrorLine(snap.authLog)
                    ?: if (exit != null) "Auth CLI exited with code $exit." else "Auth session closed — tap ${spec.primaryActionLabel} to start a fresh sign-in."
                return AuthVerifyOutcome.Failed(realErr, snap.authLog)
            }

            if (snap.lastErrorLine != null) {
                return AuthVerifyOutcome.Failed(snap.lastErrorLine, snap.authLog)
            }
        }

        val snap = _snapshot.value
        val realErr = snap.lastErrorLine
            ?: "Timed out waiting for ${agentId.displayName} to finish token exchange. Check auth log and try again."
        return AuthVerifyOutcome.Failed(realErr, snap.authLog)
    }

    private fun vaultDirsFor(agentId: AgentId): List<File> {
        val root = vaultRootProvider()
        val rels = when (agentId) {
            AgentId.AGY -> listOf("antigravity", "agy", "config/antigravity", "config/agy")
        }
        return rels.map { File(root, it) }
    }

    private fun vaultFilesToCheck(agentId: AgentId): List<File> {
        val root = vaultRootProvider()
        return when (agentId) {
            AgentId.AGY -> listOf(
                File(root, AuthVaultManager.AGY_UNIFIED_TOKEN_REL),
                File(root, "gemini/antigravity-cli/state.json")
            )
        }
    }

    private fun captureVaultCredentialStamp(agentId: AgentId): Long {
        var stamp = 0L
        for (f in vaultFilesToCheck(agentId)) {
            if (f.isFile) {
                stamp = stamp xor (f.lastModified() * 31L + f.length())
            }
        }
        for (dir in vaultDirsFor(agentId)) {
            if (!dir.exists()) continue
            dir.walkTopDown().maxDepth(4).filter { it.isFile }.forEach { f ->
                stamp = stamp xor (f.lastModified() * 31L + f.length())
            }
        }
        return stamp
    }

    private fun hasRealCredentialFile(agentId: AgentId): Boolean {
        val directHit = vaultFilesToCheck(agentId).any { f ->
            f.isFile && f.length() > 16L
        }
        if (directHit) return true
        return vaultDirsFor(agentId).any { dir ->
            dir.exists() && dir.walkTopDown().maxDepth(4).any { f ->
                f.isFile && f.length() > 16L &&
                    !f.name.endsWith(".lock") &&
                    !f.name.endsWith(".tmp") &&
                    !f.name.endsWith(".log") &&
                    !f.name.endsWith(".pid")
            }
        }
    }

    fun closeSession() {
        runCatching { liveSession?.close() }
        liveSession = null
        _snapshot.update { it.copy(isRunning = false) }
    }

    companion object {
        const val VERIFY_TIMEOUT_MS = 45_000L

        fun normalizeSubmittedCode(rawInput: String): String {
            return SecretMasker.extractOAuthCode(rawInput)
                .replace("\r", "")
                .replace("\n", "")
                .trim()
        }

        fun buildPtyStdinPayload(cleanedCode: String): String = "${cleanedCode.trim()}\r\n"

        fun inferProviderEnvVar(agentId: AgentId, apiKey: String): String? {
            val k = apiKey.trim()
            if (k.isEmpty()) return null
            return when (agentId) {
                AgentId.AGY -> null
            }
        }

        fun looksLikeApiKey(agentId: AgentId, rawInput: String): Boolean {
            if (agentId == AgentId.AGY) return false
            val t = rawInput.trim()
            if (t.contains("http://") || t.contains("https://") || t.contains("code=")) return false
            return t.startsWith("sk-") ||
                t.startsWith("AIza") ||
                t.startsWith("gsk_") ||
                (t.length >= 32 && !t.contains(" "))
        }

        private val COMPLETION_EMAIL_RE = Regex(
            "(?i)(?:signed in as|authenticated as|logged in as)\\s+([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})"
        )

        fun extractCompletedEmail(line: String): String? =
            COMPLETION_EMAIL_RE.find(line)?.groupValues?.getOrNull(1)?.trim()

        fun isCompletionLine(line: String): Boolean {
            val l = line.lowercase()
            return l.contains("logged in") ||
                l.contains("successfully authenticated") ||
                l.contains("authentication successful") ||
                l.contains("signed in as") ||
                l.contains("credentials saved") ||
                l.contains("login succeeded")
        }

        fun isAuthErrorLine(line: String): Boolean {
            val l = line.lowercase().trim()
            if (l.isEmpty()) return false
            return l.contains("invalid_grant") ||
                l.contains("invalid code") ||
                l.contains("invalid authorization") ||
                l.contains("code has expired") ||
                l.contains("token expired") ||
                l.contains("access_denied") ||
                l.contains("authentication failed") ||
                l.contains("login failed") ||
                (l.startsWith("error:") && !l.contains("0 error"))
        }

        fun extractMostUsefulErrorLine(authLog: String): String? {
            return authLog.lines()
                .map { it.trim() }
                .lastOrNull { isAuthErrorLine(it) || it.contains("failed", true) || it.contains("error", true) }
                ?.take(180)
        }
    }
}
