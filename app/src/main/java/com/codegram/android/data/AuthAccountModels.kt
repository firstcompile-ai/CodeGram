package com.codegram.android.data

import java.util.Locale

data class SavedAuthAccount(
    val accountId: String,
    val email: String = "",
    val authMethod: String = "",
    val displayMeta: String = "",
    val addedAtMs: Long = 0L,
    val lastUsedAtMs: Long = 0L,
    val slotNumber: Int = 1,
    val needsReauth: Boolean = false
) {
    val normalizedEmail: String
        get() = email.trim().lowercase(Locale.US)

    val displayTitle: String
        get() = email.trim().ifBlank { "Account #$slotNumber" }

    val displaySubtitle: String
        get() = displayMeta.trim().ifBlank {
            when {
                authMethod.contains("oauth", ignoreCase = true) ||
                    authMethod.contains("google", ignoreCase = true) -> "Google OAuth"
                authMethod.contains("api", ignoreCase = true) -> "API key"
                else -> "Antigravity CLI"
            }
        }

    val avatarInitial: String
        get() = email.trim().firstOrNull()?.uppercaseChar()?.toString()
            ?: slotNumber.toString()

    fun toAgyAccountInfo(): AgyAccountInfo = AgyAccountInfo(
        email = email,
        authMethod = authMethod,
        isSignedIn = !needsReauth
    )
}

data class MultiAccountVaultState(
    val accounts: List<SavedAuthAccount> = emptyList(),
    val activeAccountId: String? = null,
    val pendingAddPreviousAccountId: String? = null,
    val migratedFromSingleAccount: Boolean = false
) {
    val activeAccount: SavedAuthAccount?
        get() = activeAccountId?.let { id -> accounts.firstOrNull { it.accountId == id } }
}

sealed interface AccountSwitchResult {
    data class Switched(val account: SavedAuthAccount) : AccountSwitchResult
    data class MissingAccount(val accountId: String) : AccountSwitchResult
    data class Failed(val message: String) : AccountSwitchResult
}

object AccountSwitchGuard {
    /** Returns true when a confirmation dialog must be shown before switching accounts. */
    fun shouldWarnBeforeSwitch(isTurnRunning: Boolean): Boolean = isTurnRunning
}
