package com.codegram.android.runtime

import android.content.Context
import com.codegram.android.data.CliAuthPhase
import com.codegram.android.data.CliAuthPromptParser
import com.codegram.android.data.CliAuthSessionState
import com.codegram.android.data.CliWrapperManager
import com.codegram.android.data.SettingsStore
import com.codegram.android.pty.DirectPtySession
import com.codegram.android.pty.PtyEvent
import com.codegram.android.pty.PtySessionHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Application-scoped controller for live interactive CLI login flows.
 *
 * Keeps waiting CLI login PTY processes alive across app minimize, switching to Chrome,
 * and Activity recreation. Stores strictly non-secret metadata in SettingsStore
 * (TokenCipher AES-256-GCM) and never echoes pasted codes or tokens into logs/chat DB.
 */
class CliAuthSessionController(
    context: Context,
    private val launcher: PRootLauncher,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
    private val autoOpenUrl: (url: String, attemptId: String) -> Unit = { url, attemptId ->
        ExternalUrlDispatcher.openAuto(context.applicationContext, url, attemptId)
    },
    private val manualOpenUrl: (context: Context, url: String) -> Unit = { ctx, url ->
        ExternalUrlDispatcher.openManual(ctx, url)
    }
) {
    private val _state = MutableStateFlow<CliAuthSessionState?>(restoreNonSecretPending())
    val state: StateFlow<CliAuthSessionState?> = _state.asStateFlow()

    private val activePtyRef = AtomicReference<PtySessionHandle?>(null)
    private val outputJobRef = AtomicReference<Job?>(null)
    private val outputBuffer = StringBuilder()
    private val bufferLock = Any()

    private fun restoreNonSecretPending(): CliAuthSessionState? {
        val raw = settings.pendingCliAuthJson
        val restored = CliAuthSessionState.deserialize(raw) ?: return null
        if (restored.isExpired() || !restored.phase.isActive) {
            settings.clearPendingCliAuth()
            return null
        }
        return restored.copy(hasOwnedPtyStdin = false)
    }

    /** Called on resume/create so returning from Chrome keeps the inline auth card live. */
    fun restorePendingIfNeeded() {
        val current = _state.value
        val hasLivePty = activePtyRef.get()?.isRunning == true
        if (current != null && hasLivePty) return
        val restored = restoreNonSecretPending()
        if (restored != null) {
            _state.value = restored.copy(hasOwnedPtyStdin = hasLivePty)
        }
    }

    fun hasActiveSession(): Boolean {
        val st = _state.value
        return (activePtyRef.get()?.isRunning == true) || (st != null && st.phase.isActive && !st.isExpired())
    }

    /**
     * Launches an interactive CLI login command inside a persistent Application-scoped PTY
     * so minimizing or switching to Chrome never kills the waiting login process.
     */
    fun startInteractiveAuthSession(
        threadId: String,
        command: String,
        cwd: String = "/root/workspace",
        ptyFactory: (attemptId: String) -> PtySessionHandle = { attemptId ->
            launcher.ensureBridgeAssets()
            CliWrapperManager.refresh(launcher.rootfsDir)
            val env = RuntimeEnvironment.sharedGuestEnv() + mapOf(
                "CODEGRAM_AUTH_ATTEMPT_ID" to attemptId,
                "CODEGRAM_CLI_BRIDGE_DIR" to CliBridgeProtocol.GUEST_BRIDGE_DIR
            )
            DirectPtySession(
                launcher = launcher,
                mode = "exec",
                command = command,
                cwd = cwd,
                extraEnv = env
            )
        }
    ): CliAuthSessionState {
        cancelInternal(updateToCancelled = false)
        val attemptId = "cli-${UUID.randomUUID().toString().take(12)}"
        val now = System.currentTimeMillis()
        val initial = CliAuthSessionState(
            attemptId = attemptId,
            threadId = threadId,
            commandLabel = CliAuthPromptParser.redactSecrets(command.trim()).take(120),
            phase = CliAuthPhase.WAITING_BROWSER,
            hasOwnedPtyStdin = true,
            startedAtMs = now,
            updatedAtMs = now
        )
        synchronized(bufferLock) { outputBuffer.clear() }
        persistNonSecret(initial)
        _state.value = initial

        val session = ptyFactory(attemptId)
        activePtyRef.set(session)
        outputJobRef.set(
            scope.launch(Dispatchers.IO) {
                session.events.collect { ev ->
                    if (activePtyRef.get() !== session) return@collect
                    when (ev) {
                        is PtyEvent.Ready -> Unit
                        is PtyEvent.Output -> processRawOutput(ev.data, fromOwnedPty = true)
                        is PtyEvent.Error -> markFailed(CliAuthPromptParser.redactSecrets(ev.message))
                        is PtyEvent.Exited -> handlePtyExited(ev.code)
                    }
                }
            }
        )
        session.start(cols = 120, rows = 36)
        return initial
    }

    /** Observes command start from an active `agy` turn without stealing ownership from live PTYs. */
    fun observeCommandStart(threadId: String, commandId: String, command: String) {
        if (!CliAuthPromptParser.isCliAuthLoginCommand(command)) return
        if (activePtyRef.get()?.isRunning == true) return
        val existing = _state.value
        if (existing != null && existing.attemptId == commandId && existing.phase.isActive) return
        val now = System.currentTimeMillis()
        synchronized(bufferLock) { outputBuffer.clear() }
        val next = CliAuthSessionState(
            attemptId = commandId.ifBlank { "agy-${UUID.randomUUID().toString().take(10)}" },
            threadId = threadId,
            commandLabel = CliAuthPromptParser.redactSecrets(command.trim()).take(120),
            phase = CliAuthPhase.WAITING_BROWSER,
            hasOwnedPtyStdin = false,
            startedAtMs = now,
            updatedAtMs = now
        )
        persistNonSecret(next)
        _state.value = next
    }

    /** Observes live stdout/stderr emitted by an `agy` tool command to surface auth URLs/codes. */
    fun observeCommandOutput(
        threadId: String,
        commandId: String,
        command: String,
        stdoutDelta: String,
        stderrDelta: String
    ) {
        val combined = buildString {
            if (stdoutDelta.isNotEmpty()) append(stdoutDelta)
            if (stderrDelta.isNotEmpty()) {
                if (isNotEmpty()) append('\n')
                append(stderrDelta)
            }
        }
        if (combined.isBlank()) return
        val current = _state.value
        val matchesCurrent = current != null && (current.attemptId == commandId || (commandId.isBlank() && current.threadId == threadId))
        if (!matchesCurrent && !CliAuthPromptParser.isCliAuthLoginCommand(command) && CliAuthPromptParser.parseChunk(combined) == null) {
            return
        }
        if (!matchesCurrent) {
            observeCommandStart(threadId, commandId, command)
        }
        processRawOutput(combined, fromOwnedPty = false)
    }

    fun observeCommandDone(commandId: String, exitCode: Int?) {
        val current = _state.value ?: return
        if (current.attemptId != commandId || current.hasOwnedPtyStdin) return
        if (current.phase == CliAuthPhase.SIGNED_IN || current.phase == CliAuthPhase.CANCELLED) return
        if (exitCode == 0) {
            val done = current.copy(
                phase = CliAuthPhase.SIGNED_IN,
                expectsCodeInput = false,
                updatedAtMs = System.currentTimeMillis()
            )
            _state.value = done
            settings.clearPendingCliAuth()
        } else if (exitCode != null && exitCode != 0 && current.phase.isActive) {
            markFailed("Login exited with code $exitCode.")
        }
    }

    private fun processRawOutput(raw: String, fromOwnedPty: Boolean) {
        val snapshot = synchronized(bufferLock) {
            outputBuffer.append(raw)
            if (outputBuffer.length > MAX_BUFFER_CHARS) {
                outputBuffer.delete(0, outputBuffer.length - MAX_BUFFER_CHARS)
            }
            outputBuffer.toString()
        }
        val detection = CliAuthPromptParser.parseChunk(snapshot) ?: return
        val current = _state.value ?: return
        val now = System.currentTimeMillis()

        val newUrl = detection.loginUrl?.takeIf { it.isNotBlank() } ?: current.loginUrl
        val urlChanged = !detection.loginUrl.isNullOrBlank() && detection.loginUrl != current.loginUrl
        if (urlChanged) {
            runCatching { autoOpenUrl(newUrl, current.attemptId) }
        }

        val newDeviceCode = detection.deviceCode ?: current.deviceCode
        val newExpectsCode = detection.expectsCodeInput || current.expectsCodeInput
        val newAccount = detection.accountLabel?.takeIf { it.isNotBlank() } ?: current.accountLabel

        val newPhase = when {
            detection.accountLabel != null -> CliAuthPhase.SIGNED_IN
            detection.isFailure -> CliAuthPhase.FAILED
            newExpectsCode -> CliAuthPhase.WAITING_AUTH_CODE
            newDeviceCode.isNotBlank() -> CliAuthPhase.WAITING_DEVICE_CODE
            newUrl.isNotBlank() -> CliAuthPhase.WAITING_BROWSER
            else -> current.phase
        }

        val updated = current.copy(
            phase = newPhase,
            loginUrl = newUrl,
            deviceCode = newDeviceCode,
            expectsCodeInput = newExpectsCode && newPhase != CliAuthPhase.SIGNED_IN,
            hasOwnedPtyStdin = fromOwnedPty || (activePtyRef.get()?.isRunning == true),
            accountLabel = newAccount,
            errorMessage = if (newPhase == CliAuthPhase.FAILED) detection.failureLine.orEmpty() else "",
            updatedAtMs = now
        )
        if (updated != current) {
            _state.value = updated
            if (newPhase.isActive) {
                persistNonSecret(updated)
            } else {
                settings.clearPendingCliAuth()
            }
        }
    }

    private fun handlePtyExited(exitCode: Int) {
        val current = _state.value ?: return
        if (current.phase == CliAuthPhase.CANCELLED) return
        activePtyRef.set(null)
        outputJobRef.getAndSet(null)?.cancel()
        if (current.phase == CliAuthPhase.SIGNED_IN) {
            _state.value = current.copy(hasOwnedPtyStdin = false, updatedAtMs = System.currentTimeMillis())
            settings.clearPendingCliAuth()
            return
        }
        if (exitCode == 0) {
            val done = current.copy(
                phase = CliAuthPhase.SIGNED_IN,
                hasOwnedPtyStdin = false,
                expectsCodeInput = false,
                updatedAtMs = System.currentTimeMillis()
            )
            _state.value = done
            settings.clearPendingCliAuth()
        } else {
            markFailed("CLI login exited (code $exitCode).")
        }
    }

    /**
     * Submits a pasted authorization code or token directly to the waiting PTY stdin.
     * NEVER logs, echoes, or writes the code to SQLite or SharedPreferences.
     */
    fun submitAuthCode(rawCode: String): Boolean {
        val cleaned = rawCode.trim().replace("\r", "").replace("\n", "")
        if (cleaned.isEmpty()) return false
        val session = activePtyRef.get()
        if (session == null || !session.isRunning) {
            val current = _state.value
            if (current != null) {
                _state.value = current.copy(
                    hasOwnedPtyStdin = false,
                    errorMessage = "Tap 'Run Login Here' to attach a live interactive stdin session.",
                    updatedAtMs = System.currentTimeMillis()
                )
            }
            return false
        }
        val ok = session.sendInputAndFlush("$cleaned\r")
        if (ok) {
            _state.value?.let { cur ->
                val verifying = cur.copy(
                    phase = CliAuthPhase.VERIFYING,
                    errorMessage = "",
                    updatedAtMs = System.currentTimeMillis()
                )
                _state.value = verifying
                persistNonSecret(verifying)
            }
        }
        return ok
    }

    fun reopenBrowser(context: Context) {
        val url = _state.value?.loginUrl.orEmpty()
        if (url.isNotBlank()) {
            manualOpenUrl(context, url)
        }
    }

    fun cancel() {
        cancelInternal(updateToCancelled = true)
    }

    fun dismiss() {
        val current = _state.value
        if (current != null && current.hasOwnedPtyStdin && current.phase.isActive) {
            cancelInternal(updateToCancelled = false)
        }
        settings.clearPendingCliAuth()
        _state.value = null
    }

    fun stopForAppExit() {
        cancelInternal(updateToCancelled = false)
    }

    private fun markFailed(reason: String) {
        activePtyRef.set(null)
        outputJobRef.getAndSet(null)?.cancel()
        settings.clearPendingCliAuth()
        val current = _state.value ?: return
        _state.value = current.copy(
            phase = CliAuthPhase.FAILED,
            hasOwnedPtyStdin = false,
            errorMessage = CliAuthPromptParser.redactSecrets(reason).take(220),
            updatedAtMs = System.currentTimeMillis()
        )
    }

    private fun cancelInternal(updateToCancelled: Boolean) {
        val job = outputJobRef.getAndSet(null)
        job?.cancel()
        val proc = activePtyRef.getAndSet(null)
        runCatching { proc?.close() }
        settings.clearPendingCliAuth()
        if (updateToCancelled) {
            val current = _state.value
            if (current != null) {
                _state.value = current.copy(
                    phase = CliAuthPhase.CANCELLED,
                    hasOwnedPtyStdin = false,
                    expectsCodeInput = false,
                    updatedAtMs = System.currentTimeMillis()
                )
            }
        }
    }

    private fun persistNonSecret(state: CliAuthSessionState) {
        runCatching { settings.savePendingCliAuthCommit(state.serializeNonSecret()) }
    }

    companion object {
        private const val MAX_BUFFER_CHARS = 8_192
    }
}
