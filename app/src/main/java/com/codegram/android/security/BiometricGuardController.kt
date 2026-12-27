package com.codegram.android.security

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Immutable snapshot of the root Biometric Guard gate.
 *
 * Security invariant: whenever [isEnabled] is `true` and [isUnlocked] is `false`,
 * [isLocked] is strictly `true` and the root UI MUST render ONLY the Lock Screen.
 */
data class BiometricGuardState(
    val isEnabled: Boolean = false,
    val isUnlocked: Boolean = false,
    val isPromptShowing: Boolean = false,
    val lastAuthError: String? = null
) {
    val isLocked: Boolean
        get() = isEnabled && !isUnlocked

    val drawerGesturesEnabled: Boolean
        get() = !isLocked
}

/**
 * Pure JVM-testable state machine enforcing strict Biometric Guard lock semantics:
 * - Unlocks ONLY inside `onAuthSucceeded()`
 * - Cancels, dismissals, and failures ALWAYS keep `isUnlocked = false`
 * - Backgrounding re-locks automatically when enabled
 * - Prevents infinite re-prompt loops when a user cancels the system prompt
 */
class BiometricGuardController(initialEnabled: Boolean = false) {
    private val _state = MutableStateFlow(
        BiometricGuardState(
            isEnabled = initialEnabled,
            isUnlocked = !initialEnabled
        )
    )
    val state: StateFlow<BiometricGuardState> = _state.asStateFlow()

    @Volatile
    private var shouldAutoPromptOnForeground: Boolean = initialEnabled

    val isLocked: Boolean
        get() = _state.value.isLocked

    /** Syncs setting toggle without kicking the user out mid-tap in Settings. */
    fun onConfigChanged(enabled: Boolean) {
        _state.update { cur ->
            if (!enabled) {
                shouldAutoPromptOnForeground = false
                BiometricGuardState(
                    isEnabled = false,
                    isUnlocked = true,
                    isPromptShowing = false,
                    lastAuthError = null
                )
            } else if (!cur.isEnabled) {
                // Newly enabled while already inside Settings: stay unlocked until next background/launch.
                shouldAutoPromptOnForeground = false
                cur.copy(isEnabled = true, lastAuthError = null)
            } else {
                cur
            }
        }
    }

    fun onPromptLaunched() {
        shouldAutoPromptOnForeground = false
        _state.update { it.copy(isPromptShowing = true, lastAuthError = null) }
    }

    /** The ONLY transition permitted to unlock the app when Biometric Guard is enabled. */
    fun onAuthSucceeded() {
        shouldAutoPromptOnForeground = false
        _state.update { cur ->
            cur.copy(
                isUnlocked = true,
                isPromptShowing = false,
                lastAuthError = null
            )
        }
    }

    fun onAuthFailed(message: String = "Authentication failed. Try again.") {
        shouldAutoPromptOnForeground = false
        _state.update { cur ->
            cur.copy(
                isUnlocked = false,
                lastAuthError = message
            )
        }
    }

    fun onAuthErrorOrCancelled(isUserCancelled: Boolean, message: String?) {
        shouldAutoPromptOnForeground = false
        _state.update { cur ->
            cur.copy(
                isUnlocked = false,
                isPromptShowing = false,
                lastAuthError = if (isUserCancelled) null else message?.takeIf { it.isNotBlank() }
            )
        }
    }

    fun onBiometricUnavailable(message: String) {
        shouldAutoPromptOnForeground = false
        _state.update { cur ->
            cur.copy(
                isUnlocked = false,
                isPromptShowing = false,
                lastAuthError = message
            )
        }
    }

    /** Called when Activity stops (user switches apps / turns screen off). Does NOT interrupt services. */
    fun onAppBackgrounded() {
        _state.update { cur ->
            if (!cur.isEnabled) return@update cur
            // If the system PIN/credential prompt itself triggered onStop(), stay locked without auto-re-looping.
            if (!cur.isPromptShowing) {
                shouldAutoPromptOnForeground = true
            }
            cur.copy(isUnlocked = false)
        }
    }

    fun consumeAutoPromptOnForeground(): Boolean {
        if (!_state.value.isLocked || _state.value.isPromptShowing) return false
        if (!shouldAutoPromptOnForeground) return false
        shouldAutoPromptOnForeground = false
        return true
    }
}
