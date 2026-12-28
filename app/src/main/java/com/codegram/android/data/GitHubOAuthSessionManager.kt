package com.codegram.android.data

import com.codegram.android.runtime.PRootLauncher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

sealed interface GitHubOAuthEvent {
    data class Authorized(
        val accessToken: String,
        val profile: GitHubProfile?,
        val returnRoute: String
    ) : GitHubOAuthEvent

    data class StatusToast(val message: String) : GitHubOAuthEvent
}

/**
 * Application-scoped owner for GitHub OAuth Device Flow persistence, polling,
 * and idempotent recovery across browser switches, Activity recreation, and process kill.
 * Never depends on MainActivity or ViewModel lifecycle.
 */
class GitHubOAuthSessionManager(
    private val settings: SettingsStore,
    private val launcher: PRootLauncher,
    private val scope: CoroutineScope
) {
    private val _authState = MutableStateFlow(loadInitialAuthState())
    val authState: StateFlow<GitHubAuthUiState> = _authState.asStateFlow()

    private val _events = MutableSharedFlow<GitHubOAuthEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<GitHubOAuthEvent> = _events.asSharedFlow()

    private val pollJobRef = AtomicReference<Job?>(null)
    private val countdownJobRef = AtomicReference<Job?>(null)
    private val exchangeInFlight = AtomicBoolean(false)
    private val pollLoopRunning = AtomicBoolean(false)
    private val instantCheckInFlight = AtomicBoolean(false)

    private fun loadInitialAuthState(): GitHubAuthUiState {
        val tok = settings.githubToken
        if (tok.isNotBlank()) {
            val profile = GitHubProfile.deserialize(settings.githubProfileJson)
            return GitHubAuthUiState(phase = GitHubAuthPhase.CONNECTED, profile = profile)
        }
        val pending = loadPendingTransaction()
        if (pending != null && !pending.isExpired()) {
            return GitHubAuthUiState(
                phase = GitHubAuthPhase.WAITING_FOR_USER,
                challenge = pending.toDeviceAuthChallenge(),
                secondsRemaining = pending.secondsRemaining(),
                statusMessage = GitHubDeviceAuthManager.MSG_WAITING
            )
        }
        return GitHubAuthUiState(phase = GitHubAuthPhase.DISCONNECTED)
    }

    fun loadPendingTransaction(): OAuthPendingTransaction? {
        val raw = settings.pendingGitHubOAuthJson
        val tx = OAuthPendingTransaction.deserialize(raw) ?: return null
        if (tx.isExpired()) {
            settings.clearPendingGitHubOAuth()
            return null
        }
        return tx
    }

    fun hasPendingTransaction(): Boolean = loadPendingTransaction() != null

    fun isPollingActive(): Boolean = pollJobRef.get()?.isActive == true

    fun startDeviceOAuth(clientId: String, returnRoute: String) {
        val cleanId = clientId.trim().ifBlank { GitHubDeviceAuthManager.DEFAULT_CLIENT_ID }
        settings.githubOAuthClientId = cleanId
        stopPollingJobsOnly()
        _authState.value = GitHubAuthUiState(phase = GitHubAuthPhase.REQUESTING)

        scope.launch(Dispatchers.IO) {
            val res = GitHubDeviceAuthManager.requestDeviceCode(cleanId)
            res.onSuccess { challenge ->
                val now = System.currentTimeMillis()
                val tx = OAuthPendingTransaction(
                    clientId = cleanId,
                    deviceCode = challenge.deviceCode,
                    userCode = challenge.userCode,
                    verificationUri = challenge.verificationUri,
                    returnRoute = returnRoute.ifBlank { AppScreen.SETTINGS.name },
                    intervalSec = challenge.intervalSec.coerceAtLeast(5),
                    createdAtMs = now,
                    expiresAtMs = now + challenge.expiresInSec.coerceAtLeast(60) * 1000L
                )
                // Persist synchronously (encrypted via TokenCipher + commit()) BEFORE browser opens!
                val saved = settings.savePendingGitHubOAuthCommit(tx.serialize())
                if (!saved) {
                    _authState.value = GitHubAuthUiState(
                        phase = GitHubAuthPhase.ERROR,
                        errorMessage = "Could not persist pending OAuth session safely."
                    )
                    return@onSuccess
                }
                _authState.value = GitHubAuthUiState(
                    phase = GitHubAuthPhase.WAITING_FOR_USER,
                    challenge = tx.toDeviceAuthChallenge(now),
                    secondsRemaining = tx.secondsRemaining(now),
                    statusMessage = GitHubDeviceAuthManager.MSG_WAITING
                )
                startCountdownAndPoll(tx)
            }.onFailure { err ->
                _authState.value = GitHubAuthUiState(
                    phase = GitHubAuthPhase.ERROR,
                    errorMessage = err.message ?: "Device OAuth failed"
                )
            }
        }
    }

    /**
     * Single shared, idempotent recovery handler called from:
     *  - MainActivity.onCreate()
     *  - MainActivity.onNewIntent()
     *  - Lifecycle ON_RESUME
     */
    fun recoverPendingIfNeeded(
        @Suppress("UNUSED_PARAMETER") trigger: String,
        callbackState: String? = null
    ) {
        if (settings.githubToken.isNotBlank()) {
            settings.clearPendingGitHubOAuth()
            stopPollingJobsOnly()
            val profile = GitHubProfile.deserialize(settings.githubProfileJson)
            if (_authState.value.phase != GitHubAuthPhase.CONNECTED) {
                _authState.value = GitHubAuthUiState(phase = GitHubAuthPhase.CONNECTED, profile = profile)
            }
            return
        }
        val raw = settings.pendingGitHubOAuthJson
        val tx = OAuthPendingTransaction.deserialize(raw)
        if (tx == null) {
            if (raw.isNotBlank()) settings.clearPendingGitHubOAuth()
            return
        }
        if (tx.isExpired()) {
            settings.clearPendingGitHubOAuth()
            stopPollingJobsOnly()
            _authState.value = GitHubAuthUiState(
                phase = GitHubAuthPhase.ERROR,
                errorMessage = GitHubDeviceAuthManager.MSG_EXPIRED
            )
            return
        }
        if (!callbackState.isNullOrBlank() && callbackState != tx.stateToken) {
            // Reject mismatched OAuth state callbacks silently without clearing valid pending tx.
            return
        }

        val now = System.currentTimeMillis()
        _authState.value = GitHubAuthUiState(
            phase = GitHubAuthPhase.WAITING_FOR_USER,
            challenge = tx.toDeviceAuthChallenge(now),
            secondsRemaining = tx.secondsRemaining(now),
            statusMessage = GitHubDeviceAuthManager.MSG_WAITING
        )
        if (!isPollingActive()) {
            startCountdownAndPoll(tx)
        }
        // Trigger one immediate non-duplicate poll on return from browser.
        if (instantCheckInFlight.compareAndSet(false, true)) {
            scope.launch(Dispatchers.IO) {
                try {
                    if (settings.githubToken.isNotBlank() || exchangeInFlight.get()) return@launch
                    when (val poll = GitHubDeviceAuthManager.pollAccessToken(tx.clientId, tx.deviceCode, tx.intervalSec)) {
                        is GitHubPollResult.Authorized -> completeAuthorization(poll.accessToken, tx)
                        GitHubPollResult.Expired -> failPendingExpired()
                        GitHubPollResult.Denied -> failPendingDenied()
                        else -> Unit
                    }
                } finally {
                    instantCheckInFlight.set(false)
                }
            }
        }
    }

    private fun startCountdownAndPoll(tx: OAuthPendingTransaction) {
        if (!pollLoopRunning.compareAndSet(false, true)) return
        countdownJobRef.getAndSet(
            scope.launch {
                while (true) {
                    val left = tx.secondsRemaining(System.currentTimeMillis())
                    if (_authState.value.phase == GitHubAuthPhase.WAITING_FOR_USER) {
                        _authState.value = _authState.value.copy(secondsRemaining = left)
                    }
                    if (left <= 0) break
                    delay(1_000L)
                }
            }
        )?.cancel()

        pollJobRef.getAndSet(
            scope.launch(Dispatchers.IO) {
                try {
                    var intervalSec = tx.intervalSec.coerceAtLeast(5)
                    while (System.currentTimeMillis() < tx.expiresAtMs) {
                        delay(intervalSec * 1000L)
                        if (settings.githubToken.isNotBlank()) {
                            settings.clearPendingGitHubOAuth()
                            return@launch
                        }
                        if (exchangeInFlight.get()) return@launch
                        when (val poll = GitHubDeviceAuthManager.pollAccessToken(tx.clientId, tx.deviceCode, intervalSec)) {
                            GitHubPollResult.Pending -> Unit
                            is GitHubPollResult.SlowDown -> intervalSec = poll.nextIntervalSec
                            GitHubPollResult.Expired -> {
                                failPendingExpired()
                                return@launch
                            }
                            GitHubPollResult.Denied -> {
                                failPendingDenied()
                                return@launch
                            }
                            is GitHubPollResult.Failed -> {
                                // Keep pending tx intact across transient network drops while switching apps.
                                _authState.value = _authState.value.copy(
                                    statusMessage = "Waiting for network to finish GitHub sign-in..."
                                )
                            }
                            is GitHubPollResult.Authorized -> {
                                completeAuthorization(poll.accessToken, tx)
                                return@launch
                            }
                        }
                    }
                    failPendingExpired()
                } finally {
                    pollLoopRunning.set(false)
                }
            }
        )?.cancel()
    }

    private fun failPendingExpired() {
        stopPollingJobsOnly()
        settings.clearPendingGitHubOAuth()
        _authState.value = GitHubAuthUiState(
            phase = GitHubAuthPhase.ERROR,
            errorMessage = GitHubDeviceAuthManager.MSG_EXPIRED
        )
    }

    private fun failPendingDenied() {
        stopPollingJobsOnly()
        settings.clearPendingGitHubOAuth()
        _authState.value = GitHubAuthUiState(
            phase = GitHubAuthPhase.ERROR,
            errorMessage = GitHubDeviceAuthManager.MSG_DENIED
        )
    }

    /** Idempotent single-flight completion shared by polling, browser resume, and PAT save. */
    fun completeAuthorization(rawToken: String, pendingTx: OAuthPendingTransaction? = null) {
        val clean = GitHubTokenResolver.sanitizeToken(rawToken)
        if (clean.isEmpty()) return
        if (!exchangeInFlight.compareAndSet(false, true)) return
        try {
            stopPollingJobsOnly()
            settings.saveGitHubTokenCommit(clean)
            settings.clearPendingGitHubOAuth()
            val prevProfile = _authState.value.profile ?: GitHubProfile.deserialize(settings.githubProfileJson)
            _authState.value = GitHubAuthUiState(
                phase = GitHubAuthPhase.CONNECTED,
                profile = prevProfile
            )
            scope.launch(Dispatchers.IO) {
                val profile = GitHubDeviceAuthManager.fetchUserProfile(clean).getOrNull()
                if (settings.githubToken != clean) return@launch
                if (profile != null) {
                    settings.githubProfileJson = profile.serialize()
                    settings.profileDisplayName = profile.displayName
                }
                if (launcher.isRootfsReady()) {
                    GitHubDeviceAuthManager.syncCredentialsToPRoot(launcher.rootfsDir, clean, profile)
                }
                val finalProfile = profile ?: prevProfile
                _authState.value = GitHubAuthUiState(
                    phase = GitHubAuthPhase.CONNECTED,
                    profile = finalProfile
                )
                _events.tryEmit(
                    GitHubOAuthEvent.Authorized(
                        accessToken = clean,
                        profile = finalProfile,
                        returnRoute = pendingTx?.returnRoute ?: AppScreen.SETTINGS.name
                    )
                )
                _events.tryEmit(
                    GitHubOAuthEvent.StatusToast(
                        if (finalProfile != null && finalProfile.login.isNotBlank()) {
                            "Connected as @${finalProfile.login}"
                        } else {
                            "GitHub connected"
                        }
                    )
                )
            }
        } finally {
            exchangeInFlight.set(false)
        }
    }

    fun onSignedOut() {
        stopPollingJobsOnly()
        settings.clearPendingGitHubOAuth()
        _authState.value = GitHubAuthUiState(phase = GitHubAuthPhase.DISCONNECTED)
    }

    fun cancelPendingAuth() {
        stopPollingJobsOnly()
        settings.clearPendingGitHubOAuth()
        _authState.value = GitHubAuthUiState(phase = GitHubAuthPhase.DISCONNECTED)
    }

    /** Stops polling coroutines on Exit without wiping a still-valid pending transaction. */
    fun stopPollingForExit() {
        stopPollingJobsOnly()
    }

    private fun stopPollingJobsOnly() {
        countdownJobRef.getAndSet(null)?.cancel()
        pollJobRef.getAndSet(null)?.cancel()
        pollLoopRunning.set(false)
    }
}
