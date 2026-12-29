package com.codegram.android

import com.codegram.android.data.AccountSwitchGuard
import com.codegram.android.data.AccountSwitchResult
import com.codegram.android.data.AgentId
import com.codegram.android.data.EncryptedPayload
import com.codegram.android.data.PluginKeyCipherBackend
import com.codegram.android.runtime.AuthVaultManager
import com.codegram.android.runtime.PtyAuthManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class MultiAccountAuthVaultTest {

    /**
     * Real JVM AES-256-GCM cipher backend mirroring AndroidKeyStorePluginCipherBackend
     * (per-alias isolated 256-bit keys, random 12-byte IVs, 128-bit GCM auth tag).
     */
    private class JvmAesGcmCipherBackend : PluginKeyCipherBackend {
        private val keys = linkedMapOf<String, SecretKey>()
        val deletedAliases = mutableListOf<String>()

        private fun getOrCreateKey(alias: String): SecretKey =
            keys.getOrPut(alias) {
                KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            }

        override fun encrypt(alias: String, plaintext: ByteArray): EncryptedPayload {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(alias))
            val enc = cipher.doFinal(plaintext)
            return EncryptedPayload(
                ivB64 = Base64.getEncoder().encodeToString(cipher.iv),
                cipherTextB64 = Base64.getEncoder().encodeToString(enc)
            )
        }

        override fun decrypt(alias: String, payload: EncryptedPayload): ByteArray {
            val key = keys[alias] ?: throw IllegalStateException("Key missing for $alias")
            val iv = Base64.getDecoder().decode(payload.ivB64)
            val enc = Base64.getDecoder().decode(payload.cipherTextB64)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return cipher.doFinal(enc)
        }

        override fun hasKey(alias: String): Boolean = keys.containsKey(alias)

        override fun deleteKey(alias: String) {
            keys.remove(alias)
            deletedAliases += alias
        }

        fun keyCount(): Int = keys.size
    }

    private fun writeUnifiedToken(vaultDir: File, email: String, token: String, authMethod: String = "google_oauth") {
        val file = File(vaultDir, AuthVaultManager.AGY_UNIFIED_TOKEN_REL)
        file.parentFile?.mkdirs()
        file.writeText(
            """{"id_token_email":"$email","auth_method":"$authMethod","token":"$token"}""",
            Charsets.UTF_8
        )
    }

    private fun readUnifiedToken(vaultDir: File): String {
        val file = File(vaultDir, AuthVaultManager.AGY_UNIFIED_TOKEN_REL)
        return if (file.isFile) file.readText(Charsets.UTF_8) else ""
    }

    private fun resolveSource(relPath: String): File {
        val direct = File("src/main/java/$relPath")
        if (direct.exists()) return direct
        return File("app/src/main/java/$relPath")
    }

    private fun resolveDrawable(name: String): File {
        val direct = File("src/main/res/drawable/$name")
        if (direct.exists()) return direct
        return File("app/src/main/res/drawable/$name")
    }

    @Test
    fun singleAccountMigration_autoMigratesIntoSlot1WithZeroForcedReloginAndEncryptedStorage() {
        val tmp = Files.createTempDirectory("cg_multi_migrate_").toFile()
        try {
            val rootfs = File(tmp, "rootfs").apply { mkdirs() }
            val vaultDir = File(tmp, "vault")
            val backend = JvmAesGcmCipherBackend()
            val vault = AuthVaultManager(vaultDir, backend)
            vault.ensureDirectories()

            // Existing single-account credentials + shared files that must never be snapshotted/wiped
            writeUnifiedToken(vaultDir, "owner@gmail.com", "secret_tok_single_v1")
            val mcpFile = File(vaultDir, "agy/mcp.json").apply {
                parentFile?.mkdirs()
                writeText("""{"servers":{"local":{}}}""")
            }
            val brainFile = File(vaultDir, "gemini/antigravity-cli/brain/session1/transcript.jsonl").apply {
                parentFile?.mkdirs()
                writeText("""{"role":"user","text":"hello"}""")
            }

            val migrated = vault.migrateSingleAccountToMultiVaultIfNeeded(rootfs, nowMs = 1_000L)
            assertTrue(migrated.migratedFromSingleAccount)
            assertEquals(1, migrated.accounts.size)
            val slot1 = migrated.accounts.first()
            assertEquals(1, slot1.slotNumber)
            assertEquals("owner@gmail.com", slot1.email)
            assertEquals(slot1.accountId, migrated.activeAccountId)
            assertTrue(slot1.displayMeta.contains("Migrated"))

            // Zero forced re-login: live token file remains intact
            assertTrue(vault.hasExistingCredentials(AgentId.AGY))
            assertTrue(readUnifiedToken(vaultDir).contains("secret_tok_single_v1"))

            // Zero plaintext email or token in encrypted index or slot files
            val indexRaw = File(vaultDir, "accounts/index.enc.json").readText(Charsets.UTF_8)
            val slotRaw = File(vaultDir, "accounts/slots/${slot1.accountId}.enc.json").readText(Charsets.UTF_8)
            assertFalse("Encrypted index must not contain plaintext email", indexRaw.contains("owner@gmail.com"))
            assertFalse("Encrypted slot must not contain plaintext token", slotRaw.contains("secret_tok_single_v1"))
            assertEquals(1, org.json.JSONObject(slotRaw).getInt("file_count"))

            // Shared MCP config and brain transcript remain untouched
            assertTrue(mcpFile.exists())
            assertTrue(brainFile.exists())

            // Idempotent across cold restarts
            val reloadedVault = AuthVaultManager(vaultDir, backend)
            val reloaded = reloadedVault.migrateSingleAccountToMultiVaultIfNeeded(rootfs, nowMs = 2_000L)
            assertEquals(1, reloaded.accounts.size)
            assertEquals(slot1.accountId, reloaded.activeAccountId)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun addingFourDistinctAccounts_storesAllFourInIsolatedEncryptedSlotsWithoutOverwrite() {
        val tmp = Files.createTempDirectory("cg_multi_four_").toFile()
        try {
            val rootfs = File(tmp, "rootfs").apply { mkdirs() }
            val vaultDir = File(tmp, "vault")
            val backend = JvmAesGcmCipherBackend()
            val vault = AuthVaultManager(vaultDir, backend)

            val accounts = listOf(
                "alpha@gmail.com" to "tok_alpha_111",
                "beta@gmail.com" to "tok_beta_222",
                "gamma@gmail.com" to "tok_gamma_333",
                "delta@gmail.com" to "tok_delta_444"
            )
            val createdIds = mutableListOf<String>()

            accounts.forEachIndexed { idx, (email, token) ->
                val prep = vault.prepareForAddAccount(rootfsDir = rootfs, nowMs = 1_000L + idx)
                assertTrue("prepareForAddAccount must succeed for $email", prep.ready)
                writeUnifiedToken(vaultDir, email, token)
                val saved = vault.captureActiveCredentialsAsSlot(rootfsDir = rootfs, nowMs = 2_000L + idx)
                assertNotNull(saved)
                assertEquals(idx + 1, saved!!.slotNumber)
                assertEquals(email, saved.email)
                createdIds += saved.accountId
            }

            assertEquals(4, createdIds.distinct().size)
            // 1 index key + 4 unique per-account keys
            assertEquals(5, backend.keyCount())

            val state = vault.loadVaultState(rootfs)
            assertEquals(4, state.accounts.size)
            assertEquals(createdIds.last(), state.activeAccountId)
            assertNull(state.pendingAddPreviousAccountId)

            // Every slot file is encrypted and isolated
            for ((idx, id) in createdIds.withIndex()) {
                val slotFile = File(vaultDir, "accounts/slots/$id.enc.json")
                assertTrue(slotFile.isFile)
                val raw = slotFile.readText(Charsets.UTF_8)
                assertFalse(raw.contains(accounts[idx].second))
            }

            // Switching through all 4 returns each account's exact token intact
            accounts.forEachIndexed { idx, (email, token) ->
                val res = vault.switchToAccount(createdIds[idx], nowMs = 5_000L + idx)
                assertTrue(res is AccountSwitchResult.Switched)
                val live = readUnifiedToken(vaultDir)
                assertTrue("Expected $email in live file, got: $live", live.contains(email))
                assertTrue("Expected $token in live file, got: $live", live.contains(token))
            }
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun instantSwitchAndColdRestart_persistsActiveAccountIdAndSwapsMultiFileSnapshotsAtomically() {
        val tmp = Files.createTempDirectory("cg_multi_switch_").toFile()
        try {
            val rootfs = File(tmp, "rootfs").apply { mkdirs() }
            val vaultDir = File(tmp, "vault")
            val backend = JvmAesGcmCipherBackend()
            val vault = AuthVaultManager(vaultDir, backend)

            // Account 1 has 2 credential files (unified token + extra agy file)
            writeUnifiedToken(vaultDir, "one@gmail.com", "tok_one_initial")
            File(vaultDir, "agy/credentials.json").apply {
                parentFile?.mkdirs()
                writeText("""{"refresh":"extra_one"}""")
            }
            val acct1 = vault.captureActiveCredentialsAsSlot(rootfsDir = rootfs, nowMs = 1_000L)!!

            // Shared files that must survive every swap untouched
            val mcpFile = File(vaultDir, "agy/mcp.json").apply { writeText("""{"shared":"mcp"}""") }
            val settingsFile = File(vaultDir, "gemini/antigravity-cli/settings.json").apply { writeText("""{"mode":"ask"}""") }

            // Account 2 has only 1 credential file
            assertTrue(vault.prepareForAddAccount(rootfsDir = rootfs, nowMs = 2_000L).ready)
            writeUnifiedToken(vaultDir, "two@gmail.com", "tok_two_only")
            val acct2 = vault.captureActiveCredentialsAsSlot(rootfsDir = rootfs, nowMs = 2_500L)!!

            // Switching from 2 -> 1 restores both files of Account 1
            val sw1 = vault.switchToAccount(acct1.accountId, nowMs = 3_000L)
            assertTrue(sw1 is AccountSwitchResult.Switched)
            assertTrue(readUnifiedToken(vaultDir).contains("tok_one_initial"))
            assertEquals("""{"refresh":"extra_one"}""", File(vaultDir, "agy/credentials.json").readText())

            // Simulate agy refreshing Account 1's token in place before switching away
            writeUnifiedToken(vaultDir, "one@gmail.com", "tok_one_refreshed")
            val sw2 = vault.switchToAccount(acct2.accountId, nowMs = 4_000L)
            assertTrue(sw2 is AccountSwitchResult.Switched)
            assertTrue(readUnifiedToken(vaultDir).contains("tok_two_only"))
            assertFalse("Stale extra file from Account 1 must be removed", File(vaultDir, "agy/credentials.json").exists())
            assertTrue(mcpFile.exists())
            assertTrue(settingsFile.exists())

            // Cold restart with a brand-new AuthVaultManager instance resumes exact activeAccountId
            val restarted = AuthVaultManager(vaultDir, backend)
            val resumedState = restarted.loadVaultState(rootfs)
            assertEquals(acct2.accountId, resumedState.activeAccountId)
            assertTrue(readUnifiedToken(vaultDir).contains("tok_two_only"))

            // Switching back to Account 1 restores the refreshed token written earlier
            val swBack = restarted.switchToAccount(acct1.accountId, nowMs = 5_000L)
            assertTrue(swBack is AccountSwitchResult.Switched)
            assertTrue(readUnifiedToken(vaultDir).contains("tok_one_refreshed"))
            assertTrue(File(vaultDir, "agy/credentials.json").exists())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun reAddingSameEmail_updatesExistingSlotInPlaceAndPreservesOtherAccounts() {
        val tmp = Files.createTempDirectory("cg_multi_reauth_").toFile()
        try {
            val rootfs = File(tmp, "rootfs").apply { mkdirs() }
            val vaultDir = File(tmp, "vault")
            val backend = JvmAesGcmCipherBackend()
            val vault = AuthVaultManager(vaultDir, backend)

            writeUnifiedToken(vaultDir, "alice@gmail.com", "tok_alice_v1")
            val alice = vault.captureActiveCredentialsAsSlot(rootfsDir = rootfs, nowMs = 1_000L)!!

            assertTrue(vault.prepareForAddAccount(rootfsDir = rootfs, nowMs = 2_000L).ready)
            writeUnifiedToken(vaultDir, "bob@gmail.com", "tok_bob_v1")
            val bob = vault.captureActiveCredentialsAsSlot(rootfsDir = rootfs, nowMs = 2_500L)!!

            // Mark Bob expired (simulating Google revoking Bob's token)
            val expiredState = vault.markActiveAccountNeedsReauth()!!
            assertFalse(expiredState.accounts.first { it.accountId == alice.accountId }.needsReauth)
            assertTrue(expiredState.accounts.first { it.accountId == bob.accountId }.needsReauth)

            // Re-auth Alice with mixed casing & whitespace — must update slot #1 in place!
            assertTrue(vault.prepareForAddAccount(rootfsDir = rootfs, nowMs = 3_000L).ready)
            writeUnifiedToken(vaultDir, "  Alice@Gmail.com ", "tok_alice_v2_new")
            val updatedAlice = vault.captureActiveCredentialsAsSlot(rootfsDir = rootfs, nowMs = 3_500L)!!

            assertEquals(alice.accountId, updatedAlice.accountId)
            assertEquals(alice.slotNumber, updatedAlice.slotNumber)
            assertEquals(alice.addedAtMs, updatedAlice.addedAtMs)
            assertFalse(updatedAlice.needsReauth)

            val state = vault.loadVaultState(rootfs)
            assertEquals("Must still have exactly 2 slots", 2, state.accounts.size)
            assertEquals(alice.accountId, state.activeAccountId)
            assertTrue(readUnifiedToken(vaultDir).contains("tok_alice_v2_new"))

            // Bob's slot was never overwritten
            assertTrue(vault.switchToAccount(bob.accountId, nowMs = 4_000L) is AccountSwitchResult.Switched)
            assertTrue(readUnifiedToken(vaultDir).contains("tok_bob_v1"))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun removeSingleAccountAndScopedSignOut_preserveAllOtherSavedAccounts() {
        val tmp = Files.createTempDirectory("cg_multi_remove_").toFile()
        try {
            val rootfs = File(tmp, "rootfs").apply { mkdirs() }
            val vaultDir = File(tmp, "vault")
            val backend = JvmAesGcmCipherBackend()
            val vault = AuthVaultManager(vaultDir, backend)

            writeUnifiedToken(vaultDir, "a@gmail.com", "tok_a")
            val a = vault.captureActiveCredentialsAsSlot(rootfsDir = rootfs, nowMs = 1_000L)!!
            assertTrue(vault.prepareForAddAccount(rootfsDir = rootfs, nowMs = 1_100L).ready)
            writeUnifiedToken(vaultDir, "b@gmail.com", "tok_b")
            val b = vault.captureActiveCredentialsAsSlot(rootfsDir = rootfs, nowMs = 1_200L)!!
            assertTrue(vault.prepareForAddAccount(rootfsDir = rootfs, nowMs = 1_300L).ready)
            writeUnifiedToken(vaultDir, "c@gmail.com", "tok_c")
            val c = vault.captureActiveCredentialsAsSlot(rootfsDir = rootfs, nowMs = 1_400L)!!

            // 1. Removing inactive account B deletes ONLY B's slot & key; C stays active with live token
            val afterRemoveB = vault.removeAccount(b.accountId)
            assertEquals(listOf(a.accountId, c.accountId), afterRemoveB.accounts.map { it.accountId })
            assertEquals(c.accountId, afterRemoveB.activeAccountId)
            assertFalse(File(vaultDir, "accounts/slots/${b.accountId}.enc.json").exists())
            assertTrue(backend.deletedAliases.contains(vault.slotKeyAlias(b.accountId)))
            assertTrue(readUnifiedToken(vaultDir).contains("tok_c"))

            // 2. Scoped Sign Out removes ONLY active account C; A remains saved and 1-tap switchable
            val afterSignOutC = vault.signOutActiveAccount()
            assertEquals(listOf(a.accountId), afterSignOutC.accounts.map { it.accountId })
            assertNull(afterSignOutC.activeAccountId)
            assertFalse(vault.hasExistingCredentials(AgentId.AGY))
            assertTrue(File(vaultDir, "accounts/slots/${a.accountId}.enc.json").exists())
            assertFalse(File(vaultDir, "accounts/slots/${c.accountId}.enc.json").exists())

            // Cold restart stays signed out (never auto-switches silently) while keeping A ready
            val restarted = AuthVaultManager(vaultDir, backend)
            val stateAfterRestart = restarted.loadVaultState(rootfs)
            assertNull(stateAfterRestart.activeAccountId)
            assertFalse(restarted.hasExistingCredentials(AgentId.AGY))
            assertEquals(1, stateAfterRestart.accounts.size)

            // 1-tap switch to A works with zero re-login
            assertTrue(restarted.switchToAccount(a.accountId) is AccountSwitchResult.Switched)
            assertTrue(readUnifiedToken(vaultDir).contains("tok_a"))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun cancelPendingAddAccountAndCorruptTargetSwitch_failSafeWithoutLosingActiveAccount() {
        val tmp = Files.createTempDirectory("cg_multi_failsafe_").toFile()
        try {
            val rootfs = File(tmp, "rootfs").apply { mkdirs() }
            val vaultDir = File(tmp, "vault")
            val backend = JvmAesGcmCipherBackend()
            val vault = AuthVaultManager(vaultDir, backend)

            writeUnifiedToken(vaultDir, "keep@gmail.com", "tok_keep_safe")
            val keep = vault.captureActiveCredentialsAsSlot(rootfsDir = rootfs, nowMs = 1_000L)!!

            // Start Add Account (clears live files), then cancel — must restore keep@gmail.com
            val prep = vault.prepareForAddAccount(rootfsDir = rootfs, nowMs = 2_000L)
            assertTrue(prep.ready)
            assertEquals(keep.accountId, prep.previousActiveAccountId)
            assertFalse(vault.hasExistingCredentials(AgentId.AGY))
            val restored = vault.restorePendingAddAccountIfCancelled()
            assertEquals(keep.accountId, restored?.accountId)
            assertTrue(readUnifiedToken(vaultDir).contains("tok_keep_safe"))

            // Simulate app crash mid-Add-Account — next cold load auto-restores keep@gmail.com
            assertTrue(vault.prepareForAddAccount(rootfsDir = rootfs, nowMs = 3_000L).ready)
            val crashedRestart = AuthVaultManager(vaultDir, backend)
            val recovered = crashedRestart.migrateSingleAccountToMultiVaultIfNeeded(rootfs, nowMs = 3_100L)
            assertEquals(keep.accountId, recovered.activeAccountId)
            assertNull(recovered.pendingAddPreviousAccountId)
            assertTrue(readUnifiedToken(vaultDir).contains("tok_keep_safe"))

            // Add second account, then delete its key to simulate corrupt/missing Keystore key
            assertTrue(crashedRestart.prepareForAddAccount(rootfsDir = rootfs, nowMs = 4_000L).ready)
            writeUnifiedToken(vaultDir, "bad@gmail.com", "tok_bad")
            val bad = crashedRestart.captureActiveCredentialsAsSlot(rootfsDir = rootfs, nowMs = 4_500L)!!
            assertTrue(crashedRestart.switchToAccount(keep.accountId, nowMs = 5_000L) is AccountSwitchResult.Switched)
            backend.deleteKey(crashedRestart.slotKeyAlias(bad.accountId))

            val failRes = crashedRestart.switchToAccount(bad.accountId, nowMs = 5_500L)
            assertTrue(failRes is AccountSwitchResult.Failed)
            // Previously active account must remain intact and active
            assertEquals(keep.accountId, crashedRestart.loadVaultState(rootfs).activeAccountId)
            assertTrue(readUnifiedToken(vaultDir).contains("tok_keep_safe"))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun activeTurnSwitchWarningGate_andIconOnlySvgVectorUiContracts() {
        // Pure warning gate for active Chat/Task turn
        assertTrue(AccountSwitchGuard.shouldWarnBeforeSwitch(isTurnRunning = true))
        assertFalse(AccountSwitchGuard.shouldWarnBeforeSwitch(isTurnRunning = false))

        // Completion email extraction helper
        assertEquals(
            "dev.user@gmail.com",
            PtyAuthManager.extractCompletedEmail("Successfully authenticated as dev.user@gmail.com")
        )
        assertEquals(
            "second@example.org",
            PtyAuthManager.extractCompletedEmail("Signed in as second@example.org")
        )
        assertNull(PtyAuthManager.extractCompletedEmail("Waiting for authorization code..."))

        // All required Android Vector Drawable SVG icons exist
        val requiredDrawables = listOf(
            "ic_person_add.xml",
            "ic_check_circle.xml",
            "ic_swap_horiz.xml",
            "ic_delete.xml",
            "ic_logout.xml"
        )
        for (name in requiredDrawables) {
            val file = resolveDrawable(name)
            assertTrue("Missing vector drawable: $name", file.isFile)
            assertTrue("$name must be a <vector> drawable", file.readText(Charsets.UTF_8).contains("<vector"))
        }

        // UI source contracts: SAVED ACCOUNTS list, icon-only 48dp buttons, no Switch Account row
        val screenSrc = resolveSource("com/codegram/android/ui/settings/WorkspaceSubScreens.kt").readText()
        assertTrue(screenSrc.contains("SAVED ACCOUNTS"))
        assertTrue(screenSrc.contains("R.drawable.ic_person_add"))
        assertTrue(screenSrc.contains("R.drawable.ic_check_circle"))
        assertTrue(screenSrc.contains("R.drawable.ic_swap_horiz"))
        assertTrue(screenSrc.contains("R.drawable.ic_delete"))
        assertTrue(screenSrc.contains("R.drawable.ic_logout"))
        assertTrue(screenSrc.contains("AccountSwitchGuard.shouldWarnBeforeSwitch(isTurnRunning)"))
        assertTrue(screenSrc.contains("Modifier.size(48.dp)"))
        assertFalse("Old Switch Account row must be replaced by Add Account", screenSrc.contains("title = \"Switch Account\""))

        // Locked invariant: no moveTaskToBack( or stdbuf
        assertFalse(screenSrc.contains("moveTaskToBack("))
        assertFalse(screenSrc.contains("stdbuf"))
    }
}
