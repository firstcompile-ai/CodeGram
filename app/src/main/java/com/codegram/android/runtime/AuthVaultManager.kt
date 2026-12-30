package com.codegram.android.runtime

import android.content.Context
import com.codegram.android.data.AccountSwitchResult
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgyAccountInfo
import com.codegram.android.data.AgyQuotaParser
import com.codegram.android.data.AndroidKeyStorePluginCipherBackend
import com.codegram.android.data.EncryptedPayload
import com.codegram.android.data.MultiAccountVaultState
import com.codegram.android.data.PluginKeyCipherBackend
import com.codegram.android.data.SavedAuthAccount
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Base64
import java.util.Locale
import java.util.UUID

/**
 * Persistent Multi-Account Encrypted Antigravity Auth Vault.
 *
 * Strictly bind-mounts ONLY the scoped auth/config paths:
 *   /root/.config
 *   /root/.local/state
 *   /root/.antigravity
 *   /root/.agy
 *   /root/.gemini
 *
 * Never bind-mounts /root/.local/share wholesale.
 *
 * Multi-account encrypted storage (outside PRoot bind-mounts):
 *   accounts/index.enc.json             — AES-256-GCM encrypted metadata + activeAccountId
 *   accounts/slots/<accountId>.enc.json — per-account AES-256-GCM encrypted credential snapshot
 *
 * Each account uses its own non-exportable Android Keystore key alias so adding,
 * switching, or removing one account never overwrites or wipes another account.
 */
class AuthVaultManager(
    val vaultRoot: File,
    private val cipherBackend: PluginKeyCipherBackend = AndroidKeyStorePluginCipherBackend()
) {
    constructor(context: Context) : this(
        File(context.applicationContext.filesDir, "agent_auth_vault"),
        AndroidKeyStorePluginCipherBackend()
    )

    private val scopedMappings: List<Pair<String, String>> = listOf(
        "config" to "/root/.config",
        "local_state" to "/root/.local/state",
        "antigravity" to "/root/.antigravity",
        "agy" to "/root/.agy",
        "gemini" to "/root/.gemini"
    )

    private val accountsDir: File get() = File(vaultRoot, "accounts")
    private val slotsDir: File get() = File(accountsDir, "slots")
    private val indexFile: File get() = File(accountsDir, "index.enc.json")

    private val vaultLock = Any()

    @Volatile
    private var geminiMigrated = false

    fun ensureDirectories() {
        if (!vaultRoot.exists()) vaultRoot.mkdirs()
        for ((localRel, _) in scopedMappings) {
            val dir = File(vaultRoot, localRel)
            if (!dir.exists()) dir.mkdirs()
        }
        if (!accountsDir.exists()) accountsDir.mkdirs()
        if (!slotsDir.exists()) slotsDir.mkdirs()
    }

    /**
     * Safely migrates existing rootfs `/root/.gemini` into the persistent Auth Vault BEFORE
     * the first bind-mount.
     *
     * Safety invariants:
     * - Never overwrites newer vault files with older/empty source files.
     * - Never deletes source files before verifying every copied file exists with matching size.
     * - Leaves source intact if any file fails to copy or verify.
     */
    fun migrateLegacyGeminiDir(rootfsDir: File): MigrationResult {
        ensureDirectories()
        val legacySrc = File(rootfsDir, "root/.gemini")
        val vaultDest = File(vaultRoot, "gemini")
        if (!legacySrc.exists() || !legacySrc.isDirectory) {
            geminiMigrated = true
            return MigrationResult(copiedFiles = 0, skippedFiles = 0, verified = true, note = "no legacy .gemini")
        }
        val sourceFiles = legacySrc.walkTopDown().filter { it.isFile }.toList()
        if (sourceFiles.isEmpty()) {
            geminiMigrated = true
            return MigrationResult(copiedFiles = 0, skippedFiles = 0, verified = true, note = "legacy .gemini empty")
        }

        var copied = 0
        var skipped = 0
        for (srcFile in sourceFiles) {
            val rel = srcFile.relativeTo(legacySrc).path
            val dstFile = File(vaultDest, rel)
            dstFile.parentFile?.mkdirs()
            // Preserve newer or identical vault data — never clobber with older/empty data.
            if (dstFile.exists() && dstFile.length() > 0L && dstFile.lastModified() >= srcFile.lastModified()) {
                skipped++
                continue
            }
            runCatching {
                srcFile.inputStream().use { input ->
                    dstFile.outputStream().use { output -> input.copyTo(output) }
                }
                dstFile.setLastModified(srcFile.lastModified())
                copied++
            }.onFailure {
                return MigrationResult(
                    copiedFiles = copied,
                    skippedFiles = skipped,
                    verified = false,
                    note = "copy failed on $rel: ${it.message}"
                )
            }
        }

        // Verify every source file now exists in vault with non-zero/matching length before marking done.
        for (srcFile in sourceFiles) {
            val rel = srcFile.relativeTo(legacySrc).path
            val dstFile = File(vaultDest, rel)
            if (!dstFile.exists()) {
                return MigrationResult(copied, skipped, verified = false, note = "verify missing $rel")
            }
            val dstNewer = dstFile.lastModified() > srcFile.lastModified()
            if (!dstNewer && dstFile.length() != srcFile.length()) {
                return MigrationResult(copied, skipped, verified = false, note = "verify size mismatch $rel")
            }
        }

        geminiMigrated = true
        return MigrationResult(
            copiedFiles = copied,
            skippedFiles = skipped,
            verified = true,
            note = "migrated $copied, preserved $skipped"
        )
    }

    fun ensureLegacyGeminiMigratedOnce(rootfsDir: File) {
        if (!geminiMigrated) {
            synchronized(this) {
                if (!geminiMigrated) {
                    migrateLegacyGeminiDir(rootfsDir)
                }
            }
        }
    }

    /** Returns PRoot `-b host:guest` argument pairs for every scoped auth path. */
    fun bindMountArgs(): List<String> {
        ensureDirectories()
        val args = mutableListOf<String>()
        for ((localRel, guestPath) in scopedMappings) {
            val hostPath = File(vaultRoot, localRel).absolutePath
            args += "-b"
            args += "$hostPath:$guestPath"
        }
        return args
    }

    fun guestMountTargets(): List<String> = scopedMappings.map { it.second }

    fun hasExistingCredentials(agentId: AgentId): Boolean {
        ensureDirectories()
        return when (agentId) {
            AgentId.AGY -> hasLiveCredentialFiles()
        }
    }

    /**
     * Reads ONLY non-secret account metadata (`id_token_email`, `auth_method`) from the
     * Antigravity Auth Vault (or legacy rootfs `.gemini` if not yet migrated).
     * Never exposes or logs the OAuth token itself.
     */
    fun readAgyAccountInfo(rootfsDir: File? = null): AgyAccountInfo? {
        val candidates = buildList {
            add(File(vaultRoot, AGY_UNIFIED_TOKEN_REL))
            if (rootfsDir != null) {
                add(File(rootfsDir, "root/.gemini/antigravity-cli/antigravity-oauth-token-unified"))
            }
        }
        for (file in candidates) {
            if (file.isFile && file.length() > 0L) {
                val parsed = runCatching {
                    AgyQuotaParser.parseAccountInfoFromJson(file.readText(Charsets.UTF_8))
                }.getOrNull()
                if (parsed != null) return parsed
            }
        }
        return null
    }

    /**
     * Clears ONLY the live bind-mounted credential dirs (preserves encrypted multi-account
     * slots under `accounts/` unless [clearAll] is explicitly called).
     */
    fun clearAgentCredentials(agentId: AgentId) {
        synchronized(vaultLock) {
            val targets = when (agentId) {
                AgentId.AGY -> listOf("gemini", "antigravity", "agy", "config/antigravity", "config/agy")
            }
            for (rel in targets) {
                File(vaultRoot, rel).deleteRecursively()
            }
            ensureDirectories()
        }
    }

    fun clearAll() {
        synchronized(vaultLock) {
            val oldIndex = readIndexOrNull()
            oldIndex?.accounts?.forEach { acct ->
                runCatching { cipherBackend.deleteKey(slotKeyAlias(acct.accountId)) }
            }
            runCatching { cipherBackend.deleteKey(INDEX_KEY_ALIAS) }
            vaultRoot.deleteRecursively()
            geminiMigrated = false
            ensureDirectories()
        }
    }

    // -------------------------------------------------------------------------
    // Multi-Account Encrypted Auth Vault
    // -------------------------------------------------------------------------

    fun slotKeyAlias(accountId: String): String {
        val safe = sanitizeAccountId(accountId)
        return "codegram_auth_slot_${safe}_v1"
    }

    private fun slotFileFor(accountId: String): File {
        return File(slotsDir, "${sanitizeAccountId(accountId)}.enc.json")
    }

    /**
     * Auto-migrates existing single-account live Auth Vault credentials into encrypted
     * slot #1 on first load (zero forced re-login), and recovers cleanly if the app
     * was killed mid-Add-Account or live files went missing while an active slot exists.
     */
    fun migrateSingleAccountToMultiVaultIfNeeded(
        rootfsDir: File? = null,
        nowMs: Long = System.currentTimeMillis()
    ): MultiAccountVaultState = synchronized(vaultLock) {
        ensureDirectories()
        if (rootfsDir != null) {
            ensureLegacyGeminiMigratedOnce(rootfsDir)
        }

        val existing = readIndexOrNull()
        if (existing != null && existing.migratedFromSingleAccount) {
            // Recover cleanly if app was terminated while adding a new account.
            val pendingPrevId = existing.pendingAddPreviousAccountId
            if (!pendingPrevId.isNullOrBlank() && !hasLiveCredentialFiles()) {
                val restored = restorePendingAddAccountLocked(existing)
                return restored
            }
            // Resume exact persisted active account if live credential files are absent.
            val activeId = existing.activeAccountId
            if (!activeId.isNullOrBlank() && !hasLiveCredentialFiles()) {
                val activeAcct = existing.accounts.firstOrNull { it.accountId == activeId }
                val snapshot = activeAcct?.let { readSlotSnapshotOrNull(it.accountId) }
                if (snapshot != null && snapshot.isNotEmpty()) {
                    applySnapshotAtomically(snapshot)
                }
            }
            return existing
        }

        // First load after upgrading from single-account Auth Vault.
        val liveSnapshot = collectLiveCredentialSnapshot()
        if (liveSnapshot.isNotEmpty()) {
            val info = readAgyAccountInfo(rootfsDir)
            val accountId = generateAccountId()
            val slot = SavedAuthAccount(
                accountId = accountId,
                email = info?.email.orEmpty().trim(),
                authMethod = info?.authMethod.orEmpty().ifBlank { "google_oauth" },
                displayMeta = buildDisplayMeta(
                    authMethod = info?.authMethod.orEmpty().ifBlank { "google_oauth" },
                    migrated = true
                ),
                addedAtMs = nowMs,
                lastUsedAtMs = nowMs,
                slotNumber = 1,
                needsReauth = false
            )
            val wroteSlot = writeSlotSnapshotVerified(accountId, liveSnapshot)
            if (wroteSlot) {
                val migratedState = MultiAccountVaultState(
                    accounts = listOf(slot),
                    activeAccountId = accountId,
                    pendingAddPreviousAccountId = null,
                    migratedFromSingleAccount = true
                )
                writeIndexAtomically(migratedState)
                return migratedState
            }
            // Fail safe: never delete or alter live single-account credentials.
            return MultiAccountVaultState(
                accounts = emptyList(),
                activeAccountId = null,
                pendingAddPreviousAccountId = null,
                migratedFromSingleAccount = false
            )
        }

        // No live credentials present yet; only finalize empty migration when rootfsDir was checked
        // or an index already existed so we never skip a future legacy rootfs migration.
        val emptyState = MultiAccountVaultState(
            accounts = emptyList(),
            activeAccountId = null,
            pendingAddPreviousAccountId = null,
            migratedFromSingleAccount = rootfsDir != null || existing != null
        )
        if (emptyState.migratedFromSingleAccount) {
            writeIndexAtomically(emptyState)
        }
        return emptyState
    }

    fun loadVaultState(rootfsDir: File? = null): MultiAccountVaultState =
        migrateSingleAccountToMultiVaultIfNeeded(rootfsDir)

    /**
     * Captures the live `agy` credential files into an encrypted per-account slot.
     * - If an account with the same normalized email already exists, updates that slot IN PLACE.
     * - Otherwise creates a brand-new encrypted slot without overwriting any existing account.
     * Marks the saved/updated slot active and persists `activeAccountId`.
     */
    fun captureActiveCredentialsAsSlot(
        rootfsDir: File? = null,
        fallbackEmail: String = "",
        fallbackAuthMethod: String = "google_oauth",
        displayMetaOverride: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): SavedAuthAccount? = synchronized(vaultLock) {
        ensureDirectories()
        val liveSnapshot = collectLiveCredentialSnapshot()
        if (liveSnapshot.isEmpty()) return null

        val current = readIndexOrNull() ?: MultiAccountVaultState(migratedFromSingleAccount = true)
        val parsedInfo = readAgyAccountInfo(rootfsDir)
        val email = parsedInfo?.email?.trim().orEmpty().ifBlank { fallbackEmail.trim() }
        val authMethod = parsedInfo?.authMethod?.trim().orEmpty().ifBlank { fallbackAuthMethod.trim() }.ifBlank { "google_oauth" }
        val normEmail = email.lowercase(Locale.US)

        val existingMatch = if (normEmail.isNotBlank()) {
            current.accounts.firstOrNull { it.normalizedEmail == normEmail }
        } else {
            null
        }

        val targetAccount = if (existingMatch != null) {
            existingMatch.copy(
                email = email.ifBlank { existingMatch.email },
                authMethod = authMethod,
                displayMeta = displayMetaOverride.trim().ifBlank {
                    buildDisplayMeta(authMethod = authMethod, migrated = false)
                },
                lastUsedAtMs = nowMs,
                needsReauth = false
            )
        } else {
            val nextSlot = (current.accounts.maxOfOrNull { it.slotNumber } ?: 0) + 1
            SavedAuthAccount(
                accountId = generateAccountId(),
                email = email,
                authMethod = authMethod,
                displayMeta = displayMetaOverride.trim().ifBlank {
                    buildDisplayMeta(authMethod = authMethod, migrated = false)
                },
                addedAtMs = nowMs,
                lastUsedAtMs = nowMs,
                slotNumber = nextSlot,
                needsReauth = false
            )
        }

        if (!writeSlotSnapshotVerified(targetAccount.accountId, liveSnapshot)) {
            return null
        }

        val updatedAccounts = if (existingMatch != null) {
            current.accounts.map { if (it.accountId == targetAccount.accountId) targetAccount else it }
        } else {
            current.accounts + targetAccount
        }

        val nextState = current.copy(
            accounts = updatedAccounts,
            activeAccountId = targetAccount.accountId,
            pendingAddPreviousAccountId = null,
            migratedFromSingleAccount = true
        )
        if (!writeIndexAtomically(nextState)) return null
        return targetAccount
    }

    /**
     * Atomically swaps the selected saved account's encrypted credential snapshot into `agy`'s
     * live auth locations and persists `activeAccountId` with zero re-login.
     */
    fun switchToAccount(
        accountId: String,
        nowMs: Long = System.currentTimeMillis()
    ): AccountSwitchResult = synchronized(vaultLock) {
        ensureDirectories()
        val current = readIndexOrNull() ?: return AccountSwitchResult.MissingAccount(accountId)
        val target = current.accounts.firstOrNull { it.accountId == accountId }
            ?: return AccountSwitchResult.MissingAccount(accountId)

        // Already active and live credentials exist — only ensure timestamp is fresh.
        if (current.activeAccountId == target.accountId && hasLiveCredentialFiles()) {
            val touched = target.copy(lastUsedAtMs = nowMs)
            val next = current.copy(
                accounts = current.accounts.map { if (it.accountId == touched.accountId) touched else it },
                pendingAddPreviousAccountId = null
            )
            writeIndexAtomically(next)
            return AccountSwitchResult.Switched(touched)
        }

        // 1. Decrypt target snapshot FIRST (fail-closed: never touch live files on decrypt failure).
        val targetSnapshot = readSlotSnapshotOrNull(target.accountId)
        if (targetSnapshot == null || targetSnapshot.isEmpty()) {
            val flagged = target.copy(needsReauth = true)
            val next = current.copy(
                accounts = current.accounts.map { if (it.accountId == flagged.accountId) flagged else it }
            )
            writeIndexAtomically(next)
            return AccountSwitchResult.Failed(
                "Saved credentials for ${target.displayTitle} could not be decrypted. Please re-authenticate."
            )
        }

        // 2. Preserve any refreshed token written by `agy` to the currently active slot before swapping away.
        var workingState = snapshotCurrentActiveSlotLocked(current, nowMs)

        // 3. Atomically swap credential files with full rollback on error.
        val swapOk = applySnapshotAtomically(targetSnapshot)
        if (!swapOk) {
            return AccountSwitchResult.Failed("Failed to swap credentials for ${target.displayTitle}.")
        }

        val updatedTarget = target.copy(lastUsedAtMs = nowMs)
        workingState = workingState.copy(
            accounts = workingState.accounts.map {
                if (it.accountId == updatedTarget.accountId) updatedTarget else it
            },
            activeAccountId = updatedTarget.accountId,
            pendingAddPreviousAccountId = null,
            migratedFromSingleAccount = true
        )
        if (!writeIndexAtomically(workingState)) {
            return AccountSwitchResult.Failed("Swapped files but failed to persist active account selection.")
        }
        return AccountSwitchResult.Switched(updatedTarget)
    }

    /**
     * Prepares the live Auth Vault for adding a new Google account via `agy login`:
     * 1. Snapshots & verifies the currently active account into its encrypted slot.
     * 2. Persists `pendingAddPreviousAccountId` so Cancel / crash restores it automatically.
     * 3. Clears ONLY live credential-scoped files so `agy login` performs a clean OAuth flow.
     * Never deletes encrypted account slots, `mcp.json`, `settings.json`, or `brain/`.
     */
    fun prepareForAddAccount(
        rootfsDir: File? = null,
        nowMs: Long = System.currentTimeMillis()
    ): PrepareAddResult = synchronized(vaultLock) {
        var state = migrateSingleAccountToMultiVaultIfNeeded(rootfsDir, nowMs)
        // If an add-account attempt is already pending, preserve the original previous account id.
        if (!state.pendingAddPreviousAccountId.isNullOrBlank()) {
            deleteLiveCredentialFilesOnly()
            return PrepareAddResult(ready = true, previousActiveAccountId = state.pendingAddPreviousAccountId)
        }

        val liveSnapshot = collectLiveCredentialSnapshot()
        if (liveSnapshot.isNotEmpty()) {
            if (state.activeAccountId == null) {
                val captured = captureActiveCredentialsAsSlot(rootfsDir = rootfsDir, nowMs = nowMs)
                    ?: return PrepareAddResult(ready = false, previousActiveAccountId = null, error = "Could not back up current credentials.")
                state = readIndexOrNull() ?: state.copy(
                    accounts = state.accounts + captured,
                    activeAccountId = captured.accountId
                )
            } else {
                state = snapshotCurrentActiveSlotLocked(state, nowMs)
                val activeId = state.activeAccountId
                val backupCheck = activeId?.let { readSlotSnapshotOrNull(it) }
                if (backupCheck == null || backupCheck.isEmpty()) {
                    return PrepareAddResult(
                        ready = false,
                        previousActiveAccountId = activeId,
                        error = "Could not verify encrypted backup of active account."
                    )
                }
            }
        }

        val prevId = state.activeAccountId
        val next = state.copy(pendingAddPreviousAccountId = prevId)
        if (!writeIndexAtomically(next)) {
            return PrepareAddResult(ready = false, previousActiveAccountId = prevId, error = "Could not persist pending add-account state.")
        }
        deleteLiveCredentialFilesOnly()
        return PrepareAddResult(ready = true, previousActiveAccountId = prevId)
    }

    /**
     * Restores the previously active account if an Add Account OAuth flow was cancelled
     * before completion. Zero re-login required.
     */
    fun restorePendingAddAccountIfCancelled(): SavedAuthAccount? = synchronized(vaultLock) {
        val current = readIndexOrNull() ?: return null
        val prevId = current.pendingAddPreviousAccountId ?: return null
        val updated = restorePendingAddAccountLocked(current)
        return updated.accounts.firstOrNull { it.accountId == prevId }
    }

    /**
     * Removes ONLY the specified account's encrypted slot and Keystore key.
     * Never deletes any other saved account.
     * If removing the active account, clears live credential files and sets `activeAccountId = null`.
     */
    fun removeAccount(accountId: String): MultiAccountVaultState = synchronized(vaultLock) {
        ensureDirectories()
        val current = readIndexOrNull() ?: return MultiAccountVaultState(migratedFromSingleAccount = true)
        val removed = current.accounts.firstOrNull { it.accountId == accountId } ?: return current

        deleteSlotAndKey(removed.accountId)

        val remaining = current.accounts.filterNot { it.accountId == removed.accountId }
        val wasActive = current.activeAccountId == removed.accountId
        if (wasActive) {
            deleteLiveCredentialFilesOnly()
        }
        val nextPending = if (current.pendingAddPreviousAccountId == removed.accountId) {
            null
        } else {
            current.pendingAddPreviousAccountId
        }
        val next = current.copy(
            accounts = remaining,
            activeAccountId = if (wasActive) null else current.activeAccountId,
            pendingAddPreviousAccountId = nextPending,
            migratedFromSingleAccount = true
        )
        writeIndexAtomically(next)
        return next
    }

    /**
     * Signs out ONLY the active account: clears live credential files, deletes the active
     * account's encrypted slot/key, and sets `activeAccountId = null`.
     * All other saved accounts remain completely intact and 1-tap switchable.
     */
    fun signOutActiveAccount(): MultiAccountVaultState = synchronized(vaultLock) {
        ensureDirectories()
        val current = readIndexOrNull()
        val activeId = current?.activeAccountId
        deleteLiveCredentialFilesOnly()
        if (current == null) {
            return MultiAccountVaultState(migratedFromSingleAccount = true)
        }
        if (activeId.isNullOrBlank()) {
            val next = current.copy(pendingAddPreviousAccountId = null)
            writeIndexAtomically(next)
            return next
        }
        deleteSlotAndKey(activeId)
        val remaining = current.accounts.filterNot { it.accountId == activeId }
        val next = current.copy(
            accounts = remaining,
            activeAccountId = null,
            pendingAddPreviousAccountId = if (current.pendingAddPreviousAccountId == activeId) null else current.pendingAddPreviousAccountId,
            migratedFromSingleAccount = true
        )
        writeIndexAtomically(next)
        return next
    }

    /**
     * Marks ONLY the active account as needing re-authentication when Google itself
     * revokes or expires that account's token. Never wipes other saved accounts.
     */
    fun markActiveAccountNeedsReauth(): MultiAccountVaultState? = synchronized(vaultLock) {
        val current = readIndexOrNull() ?: return null
        val activeId = current.activeAccountId ?: return current
        val updated = current.accounts.map { acct ->
            if (acct.accountId == activeId) acct.copy(needsReauth = true) else acct
        }
        val next = current.copy(accounts = updated)
        writeIndexAtomically(next)
        return next
    }

    /** Removes all accounts and keys (explicit full reset / Clean Logout only). */
    fun clearAllAccountsAndKeys() = synchronized(vaultLock) {
        val current = readIndexOrNull()
        current?.accounts?.forEach { acct -> deleteSlotAndKey(acct.accountId) }
        runCatching { cipherBackend.deleteKey(INDEX_KEY_ALIAS) }
        if (indexFile.exists()) indexFile.delete()
        slotsDir.listFiles()?.forEach { it.delete() }
        deleteLiveCredentialFilesOnly()
        ensureDirectories()
    }

    // -------------------------------------------------------------------------
    // Internal Snapshot & Encryption Helpers
    // -------------------------------------------------------------------------

    private fun restorePendingAddAccountLocked(current: MultiAccountVaultState): MultiAccountVaultState {
        val prevId = current.pendingAddPreviousAccountId
        if (!prevId.isNullOrBlank()) {
            val prevSnapshot = readSlotSnapshotOrNull(prevId)
            if (prevSnapshot != null && prevSnapshot.isNotEmpty()) {
                applySnapshotAtomically(prevSnapshot)
            } else {
                deleteLiveCredentialFilesOnly()
            }
        }
        val next = current.copy(
            activeAccountId = prevId?.takeIf { id -> current.accounts.any { it.accountId == id } }
                ?: current.activeAccountId,
            pendingAddPreviousAccountId = null
        )
        writeIndexAtomically(next)
        return next
    }

    private fun snapshotCurrentActiveSlotLocked(
        current: MultiAccountVaultState,
        nowMs: Long
    ): MultiAccountVaultState {
        val activeId = current.activeAccountId ?: return current
        val activeAcct = current.accounts.firstOrNull { it.accountId == activeId } ?: return current
        val liveSnapshot = collectLiveCredentialSnapshot()
        if (liveSnapshot.isEmpty()) return current

        val liveInfo = readAgyAccountInfo(rootfsDir = null)
        val liveNormEmail = liveInfo?.email?.trim()?.lowercase(Locale.US).orEmpty()
        // Never overwrite Slot A with credentials belonging to a different email.
        if (activeAcct.normalizedEmail.isNotBlank() &&
            liveNormEmail.isNotBlank() &&
            activeAcct.normalizedEmail != liveNormEmail
        ) {
            return current
        }

        if (!writeSlotSnapshotVerified(activeAcct.accountId, liveSnapshot)) {
            return current
        }
        val emailOwnerConflict = liveNormEmail.isNotBlank() &&
            current.accounts.any { it.accountId != activeAcct.accountId && it.normalizedEmail == liveNormEmail }
        val resolvedEmail = if (activeAcct.email.isBlank() && liveNormEmail.isNotBlank() && !emailOwnerConflict) {
            liveInfo?.email?.trim().orEmpty()
        } else {
            activeAcct.email
        }
        val updatedAcct = activeAcct.copy(
            email = resolvedEmail,
            authMethod = liveInfo?.authMethod?.takeIf { it.isNotBlank() } ?: activeAcct.authMethod,
            lastUsedAtMs = nowMs
        )
        val next = current.copy(
            accounts = current.accounts.map { if (it.accountId == updatedAcct.accountId) updatedAcct else it }
        )
        writeIndexAtomically(next)
        return next
    }

    private fun hasLiveCredentialFiles(): Boolean = collectLiveCredentialFiles().isNotEmpty()

    private fun collectLiveCredentialSnapshot(): List<CredentialFileEntry> {
        var totalBytes = 0L
        val entries = mutableListOf<CredentialFileEntry>()
        for (file in collectLiveCredentialFiles()) {
            val size = file.length()
            if (size <= 0L || size > MAX_SINGLE_CRED_FILE_BYTES) continue
            if (totalBytes + size > MAX_TOTAL_SNAPSHOT_BYTES) break
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: continue
            val rel = file.relativeTo(vaultRoot).invariantSeparatorsPath
            if (!isAllowedCredentialRelPath(rel)) continue
            entries += CredentialFileEntry(
                relPath = rel,
                bytes = bytes,
                lastModifiedMs = file.lastModified()
            )
            totalBytes += bytes.size.toLong()
        }
        return entries
    }

    private fun collectLiveCredentialFiles(): List<File> {
        if (!vaultRoot.exists()) return emptyList()
        val found = linkedMapOf<String, File>()

        // 1. Direct files inside `gemini/` (e.g., oauth_creds.json, google_accounts.json)
        val geminiRoot = File(vaultRoot, "gemini")
        if (geminiRoot.isDirectory) {
            geminiRoot.listFiles()?.forEach { f ->
                if (isEligibleCredentialFile(f)) {
                    found[f.relativeTo(vaultRoot).invariantSeparatorsPath] = f
                }
            }
        }

        // 2. Scoped auth subdirectories (strictly skipping brain/, logs/, cache/, tmp/, skills/, mcp.json, settings.json).
        for (relDir in RECURSIVE_CRED_DIRS) {
            val root = File(vaultRoot, relDir)
            if (!root.isDirectory) continue
            root.walkTopDown()
                .maxDepth(3)
                .onEnter { dir -> dir == root || dir.name.lowercase(Locale.US) !in EXCLUDED_DIR_NAMES }
                .filter { isEligibleCredentialFile(it) }
                .forEach { f ->
                    val rel = f.relativeTo(vaultRoot).invariantSeparatorsPath
                    if (isAllowedCredentialRelPath(rel)) {
                        found[rel] = f
                    }
                }
        }

        return found.values.sortedBy { it.relativeTo(vaultRoot).invariantSeparatorsPath }
    }

    private fun isEligibleCredentialFile(file: File): Boolean {
        if (!file.isFile) return false
        val nameLower = file.name.lowercase(Locale.US)
        if (nameLower in EXCLUDED_FILE_NAMES) return false
        if (EXCLUDED_SUFFIXES.any { nameLower.endsWith(it) }) return false
        val size = file.length()
        return size > 0L && size <= MAX_SINGLE_CRED_FILE_BYTES
    }

    private fun isAllowedCredentialRelPath(relPath: String): Boolean {
        val clean = relPath.replace('\\', '/')
        if (clean.isBlank() || clean.startsWith("/") || clean.contains("..")) return false
        val parts = clean.split('/')
        if (parts.any { it.isBlank() || it == "." || it == ".." }) return false
        val fileName = parts.last().lowercase(Locale.US)
        if (fileName in EXCLUDED_FILE_NAMES) return false
        if (EXCLUDED_SUFFIXES.any { fileName.endsWith(it) }) return false
        if (parts.dropLast(1).any { it.lowercase(Locale.US) in EXCLUDED_DIR_NAMES }) return false
        val allowedPrefix = clean.startsWith("gemini/antigravity-cli/") ||
            (parts.size == 2 && parts[0] == "gemini") ||
            clean.startsWith("antigravity/") ||
            clean.startsWith("agy/") ||
            clean.startsWith("config/antigravity/") ||
            clean.startsWith("config/agy/") ||
            clean.startsWith("local_state/antigravity/") ||
            clean.startsWith("local_state/agy/")
        return allowedPrefix
    }

    private fun resolveSafeVaultTarget(relPath: String): File? {
        if (!isAllowedCredentialRelPath(relPath)) return null
        val target = File(vaultRoot, relPath)
        val canonicalRoot = runCatching { vaultRoot.canonicalPath }.getOrNull() ?: return null
        val canonicalTarget = runCatching { target.canonicalPath }.getOrNull() ?: return null
        if (!canonicalTarget.startsWith(canonicalRoot + File.separator)) return null
        return target
    }

    private fun applySnapshotAtomically(snapshot: List<CredentialFileEntry>): Boolean {
        val validatedTargets = mutableListOf<Pair<CredentialFileEntry, File>>()
        for (entry in snapshot) {
            val dest = resolveSafeVaultTarget(entry.relPath) ?: return false
            validatedTargets += entry to dest
        }

        // Capture current live files in memory so we can roll back on any unexpected I/O error.
        val previousBackup = collectLiveCredentialSnapshot()
        val stagedPairs = mutableListOf<Pair<File, File>>()
        val targetRelSet = validatedTargets.map { it.first.relPath }.toSet()

        try {
            // Stage all new files first before deleting/replacing anything live.
            for ((entry, dest) in validatedTargets) {
                dest.parentFile?.mkdirs()
                val tmp = File(dest.parentFile, ".${dest.name}.cg_swap.tmp")
                FileOutputStream(tmp).use { fos ->
                    fos.write(entry.bytes)
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }
                if (entry.lastModifiedMs > 0L) {
                    runCatching { tmp.setLastModified(entry.lastModifiedMs) }
                }
                stagedPairs += tmp to dest
            }
            val stagedTmpPaths = stagedPairs.mapNotNull { (tmp, _) ->
                runCatching { tmp.canonicalPath }.getOrNull()
            }.toSet()

            // Remove old credential files not present in the new account's snapshot.
            for (existingFile in collectLiveCredentialFiles()) {
                val rel = existingFile.relativeTo(vaultRoot).invariantSeparatorsPath
                val canon = runCatching { existingFile.canonicalPath }.getOrNull()
                if (rel !in targetRelSet && canon !in stagedTmpPaths) {
                    existingFile.delete()
                }
            }

            // Atomically move each staged temp file into place.
            for ((tmp, dest) in stagedPairs) {
                if (!tmp.renameTo(dest)) {
                    dest.writeBytes(tmp.readBytes())
                    tmp.delete()
                }
            }
            // Restore modified timestamps after rename/copy.
            for ((entry, dest) in validatedTargets) {
                if (entry.lastModifiedMs > 0L) {
                    runCatching { dest.setLastModified(entry.lastModifiedMs) }
                }
            }
            ensureDirectories()
            return true
        } catch (_: Exception) {
            stagedPairs.forEach { (tmp, _) -> runCatching { tmp.delete() } }
            runCatching { restoreRawBackupUnsafe(previousBackup) }
            return false
        }
    }

    private fun restoreRawBackupUnsafe(backup: List<CredentialFileEntry>) {
        deleteLiveCredentialFilesOnly()
        for (entry in backup) {
            val dest = resolveSafeVaultTarget(entry.relPath) ?: continue
            dest.parentFile?.mkdirs()
            dest.writeBytes(entry.bytes)
            if (entry.lastModifiedMs > 0L) {
                dest.setLastModified(entry.lastModifiedMs)
            }
        }
    }

    private fun deleteLiveCredentialFilesOnly() {
        for (file in collectLiveCredentialFiles()) {
            runCatching { file.delete() }
        }
        ensureDirectories()
    }

    private fun deleteSlotAndKey(accountId: String) {
        val file = slotFileFor(accountId)
        if (file.exists()) file.delete()
        runCatching { cipherBackend.deleteKey(slotKeyAlias(accountId)) }
    }

    private fun writeSlotSnapshotVerified(
        accountId: String,
        entries: List<CredentialFileEntry>
    ): Boolean = runCatching {
        ensureDirectories()
        val filesArr = JSONArray()
        val encoder = Base64.getEncoder()
        for (entry in entries) {
            filesArr.put(
                JSONObject().apply {
                    put("rel", entry.relPath)
                    put("data", encoder.encodeToString(entry.bytes))
                    put("mtime", entry.lastModifiedMs)
                }
            )
        }
        val plainBytes = JSONObject().apply {
            put("v", 1)
            put("account_id", accountId)
            put("files", filesArr)
        }.toString().toByteArray(Charsets.UTF_8)

        val encrypted = cipherBackend.encrypt(slotKeyAlias(accountId), plainBytes)
        val envelope = JSONObject().apply {
            put("v", 1)
            put("iv", encrypted.ivB64)
            put("ct", encrypted.cipherTextB64)
            put("file_count", entries.size)
        }.toString().toByteArray(Charsets.UTF_8)

        val target = slotFileFor(accountId)
        if (!writeBytesAtomically(target, envelope)) return false

        // Verify decryption roundtrip before reporting success so we never risk losing an account.
        val verified = readSlotSnapshotOrNull(accountId)
        verified != null && verified.size == entries.size
    }.getOrDefault(false)

    private fun readSlotSnapshotOrNull(accountId: String): List<CredentialFileEntry>? = runCatching {
        val file = slotFileFor(accountId)
        if (!file.isFile || file.length() == 0L) return null
        val env = JSONObject(file.readText(Charsets.UTF_8))
        val iv = env.optString("iv", "")
        val ct = env.optString("ct", "")
        if (iv.isBlank() || ct.isBlank()) return null
        val plainBytes = cipherBackend.decrypt(
            slotKeyAlias(accountId),
            EncryptedPayload(ivB64 = iv, cipherTextB64 = ct)
        )
        val obj = JSONObject(String(plainBytes, Charsets.UTF_8))
        val filesArr = obj.optJSONArray("files") ?: return null
        val decoder = Base64.getDecoder()
        val result = mutableListOf<CredentialFileEntry>()
        for (i in 0 until filesArr.length()) {
            val item = filesArr.optJSONObject(i) ?: continue
            val rel = item.optString("rel", "")
            val dataB64 = item.optString("data", "")
            if (rel.isBlank() || dataB64.isBlank() || !isAllowedCredentialRelPath(rel)) continue
            val bytes = decoder.decode(dataB64)
            result += CredentialFileEntry(
                relPath = rel,
                bytes = bytes,
                lastModifiedMs = item.optLong("mtime", 0L)
            )
        }
        result
    }.getOrNull()

    private fun writeIndexAtomically(state: MultiAccountVaultState): Boolean = runCatching {
        ensureDirectories()
        val arr = JSONArray()
        for (acct in state.accounts) {
            arr.put(
                JSONObject().apply {
                    put("account_id", acct.accountId)
                    put("email", acct.email)
                    put("auth_method", acct.authMethod)
                    put("display_meta", acct.displayMeta)
                    put("added_at_ms", acct.addedAtMs)
                    put("last_used_at_ms", acct.lastUsedAtMs)
                    put("slot_number", acct.slotNumber)
                    put("needs_reauth", acct.needsReauth)
                }
            )
        }
        val plainBytes = JSONObject().apply {
            put("v", 1)
            put("migrated_v1", state.migratedFromSingleAccount)
            put("active_account_id", state.activeAccountId.orEmpty())
            put("pending_add_prev_id", state.pendingAddPreviousAccountId.orEmpty())
            put("accounts", arr)
        }.toString().toByteArray(Charsets.UTF_8)

        val encrypted = cipherBackend.encrypt(INDEX_KEY_ALIAS, plainBytes)
        val envelope = JSONObject().apply {
            put("v", 1)
            put("iv", encrypted.ivB64)
            put("ct", encrypted.cipherTextB64)
        }.toString().toByteArray(Charsets.UTF_8)
        writeBytesAtomically(indexFile, envelope)
    }.getOrDefault(false)

    private fun readIndexOrNull(): MultiAccountVaultState? = runCatching {
        if (!indexFile.isFile || indexFile.length() == 0L) return null
        val env = JSONObject(indexFile.readText(Charsets.UTF_8))
        val iv = env.optString("iv", "")
        val ct = env.optString("ct", "")
        if (iv.isBlank() || ct.isBlank()) return null
        val plainBytes = cipherBackend.decrypt(
            INDEX_KEY_ALIAS,
            EncryptedPayload(ivB64 = iv, cipherTextB64 = ct)
        )
        val obj = JSONObject(String(plainBytes, Charsets.UTF_8))
        val arr = obj.optJSONArray("accounts") ?: JSONArray()
        val accounts = mutableListOf<SavedAuthAccount>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("account_id", "").trim()
            if (id.isBlank()) continue
            accounts += SavedAuthAccount(
                accountId = id,
                email = item.optString("email", ""),
                authMethod = item.optString("auth_method", ""),
                displayMeta = item.optString("display_meta", ""),
                addedAtMs = item.optLong("added_at_ms", 0L),
                lastUsedAtMs = item.optLong("last_used_at_ms", 0L),
                slotNumber = item.optInt("slot_number", i + 1).coerceAtLeast(1),
                needsReauth = item.optBoolean("needs_reauth", false)
            )
        }
        val activeId = obj.optString("active_account_id", "").takeIf { it.isNotBlank() }
        val pendingPrevId = obj.optString("pending_add_prev_id", "").takeIf { it.isNotBlank() }
        MultiAccountVaultState(
            accounts = accounts.sortedBy { it.slotNumber },
            activeAccountId = activeId?.takeIf { id -> accounts.any { it.accountId == id } },
            pendingAddPreviousAccountId = pendingPrevId?.takeIf { id -> accounts.any { it.accountId == id } },
            migratedFromSingleAccount = obj.optBoolean("migrated_v1", false)
        )
    }.getOrNull()

    private fun writeBytesAtomically(target: File, bytes: ByteArray): Boolean = runCatching {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(bytes)
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
        true
    }.getOrDefault(false)

    private fun buildDisplayMeta(authMethod: String, migrated: Boolean): String {
        val base = when {
            authMethod.contains("oauth", ignoreCase = true) ||
                authMethod.contains("google", ignoreCase = true) -> "Google OAuth"
            authMethod.contains("api", ignoreCase = true) -> "API key"
            else -> "Antigravity CLI"
        }
        return if (migrated) "$base · Migrated" else base
    }

    private fun generateAccountId(): String =
        "acct_" + UUID.randomUUID().toString().replace("-", "").take(16).lowercase(Locale.US)

    private fun sanitizeAccountId(accountId: String): String =
        accountId.lowercase(Locale.US).replace(Regex("[^a-z0-9_-]"), "_").take(48).ifBlank { "default" }

    private data class CredentialFileEntry(
        val relPath: String,
        val bytes: ByteArray,
        val lastModifiedMs: Long
    )

    data class PrepareAddResult(
        val ready: Boolean,
        val previousActiveAccountId: String?,
        val error: String? = null
    )

    data class MigrationResult(
        val copiedFiles: Int,
        val skippedFiles: Int,
        val verified: Boolean,
        val note: String
    )

    data class VaultStorageSummary(
        val slotCount: Int,
        val encryptedBytes: Long
    )

    /**
     * Read-only diagnostic summary of encrypted Auth Vault storage.
     * NEVER reads, decrypts, logs, or exposes any token, email, or Keystore material.
     */
    fun computeVaultStorageSummary(): VaultStorageSummary = synchronized(vaultLock) {
        val slots = slotsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".enc.json") }.orEmpty()
        val indexBytes = if (indexFile.isFile) indexFile.length() else 0L
        val slotBytes = slots.sumOf { it.length() }
        VaultStorageSummary(
            slotCount = slots.size,
            encryptedBytes = indexBytes + slotBytes
        )
    }

    companion object {
        const val INDEX_KEY_ALIAS = "codegram_auth_vault_index_v1"
        const val AGY_UNIFIED_TOKEN_REL = "gemini/antigravity-cli/antigravity-oauth-token-unified"
        private const val MAX_SINGLE_CRED_FILE_BYTES = 1L * 1024L * 1024L
        private const val MAX_TOTAL_SNAPSHOT_BYTES = 4L * 1024L * 1024L

        private val RECURSIVE_CRED_DIRS = listOf(
            "gemini/antigravity-cli",
            "antigravity",
            "agy",
            "config/antigravity",
            "config/agy",
            "local_state/antigravity",
            "local_state/agy"
        )
        private val EXCLUDED_DIR_NAMES = setOf(
            "brain", "logs", "log", "cache", "caches", "tmp", "temp",
            "history", "skills", "plugins", "extensions", "generated_images",
            "node_modules", "conversations", "sessions", "__pycache__"
        )
        private val EXCLUDED_FILE_NAMES = setOf("mcp.json", "settings.json")
        private val EXCLUDED_SUFFIXES = listOf(".lock", ".pid", ".log", ".tmp")
    }
}
