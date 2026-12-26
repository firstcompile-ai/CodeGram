package com.codegram.android.runtime

import android.content.Context
import com.codegram.android.data.AgentId
import java.io.File

/**
 * Persistent Multi-Agent Auth Vault.
 *
 * Strictly bind-mounts ONLY the scoped auth/config paths:
 *   /root/.config
 *   /root/.local/state
 *   /root/.antigravity
 *   /root/.agy
 *   /root/.claude
 *
 * Never bind-mounts /root/.local/share wholesale.
 */
class AuthVaultManager(context: Context) {
    val vaultRoot: File = File(context.applicationContext.filesDir, "agent_auth_vault")

    private val scopedMappings: List<Pair<String, String>> = listOf(
        "config" to "/root/.config",
        "local_state" to "/root/.local/state",
        "antigravity" to "/root/.antigravity",
        "agy" to "/root/.agy",
        "claude" to "/root/.claude"
    )

    fun ensureDirectories() {
        if (!vaultRoot.exists()) vaultRoot.mkdirs()
        for ((localRel, _) in scopedMappings) {
            val dir = File(vaultRoot, localRel)
            if (!dir.exists()) dir.mkdirs()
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
            AgentId.AGY -> listOf("antigravity", "agy", "config/antigravity", "config/agy")
            AgentId.CLAUDE -> listOf("claude", "config/claude")
            AgentId.OPENCODE -> listOf("config/opencode", "local_state/opencode")
        }
        return dirsToCheck.any { rel ->
            val f = File(vaultRoot, rel)
            f.exists() && (f.isFile && f.length() > 0L || (f.isDirectory && !f.list().isNullOrEmpty()))
        }
    }

    fun clearAgentCredentials(agentId: AgentId) {
        val targets = when (agentId) {
            AgentId.AGY -> listOf("antigravity", "agy", "config/antigravity", "config/agy")
            AgentId.CLAUDE -> listOf("claude", "config/claude")
            AgentId.OPENCODE -> listOf("config/opencode", "local_state/opencode")
        }
        for (rel in targets) {
            File(vaultRoot, rel).deleteRecursively()
        }
        ensureDirectories()
    }

    fun clearAll() {
        vaultRoot.deleteRecursively()
        ensureDirectories()
    }
}
