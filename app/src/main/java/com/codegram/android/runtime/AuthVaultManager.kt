package com.codegram.android.runtime

import android.content.Context
import com.codegram.android.data.AgentId
import java.io.File

/**
 * Persistent Antigravity Auth Vault.
 *
 * Strictly bind-mounts ONLY the scoped auth/config paths:
 *   /root/.config
 *   /root/.local/state
 *   /root/.antigravity
 *   /root/.agy
 *   /root/.gemini
 *
 * Never bind-mounts /root/.local/share wholesale.
 */
class AuthVaultManager(
    val vaultRoot: File
) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, "agent_auth_vault"))

    private val scopedMappings: List<Pair<String, String>> = listOf(
        "config" to "/root/.config",
        "local_state" to "/root/.local/state",
        "antigravity" to "/root/.antigravity",
        "agy" to "/root/.agy",
        "gemini" to "/root/.gemini"
    )

    @Volatile
    private var geminiMigrated = false

    fun ensureDirectories() {
        if (!vaultRoot.exists()) vaultRoot.mkdirs()
        for ((localRel, _) in scopedMappings) {
            val dir = File(vaultRoot, localRel)
            if (!dir.exists()) dir.mkdirs()
        }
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
        val dirsToCheck = when (agentId) {
            AgentId.AGY -> listOf(
                "gemini/antigravity-cli",
                "gemini",
                "antigravity",
                "agy",
                "config/antigravity",
                "config/agy"
            )
        }
        return dirsToCheck.any { rel ->
            val f = File(vaultRoot, rel)
            f.exists() && (f.isFile && f.length() > 0L || (f.isDirectory && !f.list().isNullOrEmpty()))
        }
    }

    /**
     * Reads ONLY non-secret account metadata (`id_token_email`, `auth_method`) from the
     * Antigravity Auth Vault (or legacy rootfs `.gemini` if not yet migrated).
     * Never exposes or logs the OAuth token itself.
     */
    fun readAgyAccountInfo(rootfsDir: File? = null): com.codegram.android.data.AgyAccountInfo? {
        val candidates = buildList {
            add(File(vaultRoot, "gemini/antigravity-cli/antigravity-oauth-token-unified"))
            if (rootfsDir != null) {
                add(File(rootfsDir, "root/.gemini/antigravity-cli/antigravity-oauth-token-unified"))
            }
        }
        for (file in candidates) {
            if (file.isFile && file.length() > 0L) {
                val parsed = runCatching {
                    com.codegram.android.data.AgyQuotaParser.parseAccountInfoFromJson(file.readText(Charsets.UTF_8))
                }.getOrNull()
                if (parsed != null) return parsed
            }
        }
        return null
    }

    fun clearAgentCredentials(agentId: AgentId) {
        val targets = when (agentId) {
            AgentId.AGY -> listOf("gemini", "antigravity", "agy", "config/antigravity", "config/agy")
        }
        for (rel in targets) {
            File(vaultRoot, rel).deleteRecursively()
        }
        ensureDirectories()
    }

    fun clearAll() {
        vaultRoot.deleteRecursively()
        geminiMigrated = false
        ensureDirectories()
    }

    data class MigrationResult(
        val copiedFiles: Int,
        val skippedFiles: Int,
        val verified: Boolean,
        val note: String
    )
}
