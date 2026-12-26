package com.codegram.android.runtime

import com.codegram.android.agents.AgentRegistry
import com.codegram.android.agents.SecretMasker
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgentInstallProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn

class AgentInstaller(private val launcher: PRootLauncher) {

    fun installAgent(agentId: AgentId): Flow<AgentInstallProgress> = callbackFlow {
        val spec = AgentRegistry.specFor(agentId)
        trySend(
            AgentInstallProgress(
                agentId = agentId,
                running = true,
                percent = 8,
                statusLine = "Preparing ${agentId.displayName}..."
            )
        )

        var lineCount = 0
        var lastEmitMs = 0L
        val (installCode, installOutput) = launcher.runGuestCommand(
            shellCommand = spec.installCommand,
            inactivityTimeoutMs = 120_000L,
            onLine = { rawLine ->
                val cleaned = SecretMasker.mask(rawLine.trim()).take(56)
                if (cleaned.isNotEmpty()) {
                    lineCount++
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastEmitMs > 280L) {
                        lastEmitMs = nowMs
                        val estPct = (12 + (lineCount * 2).coerceAtMost(66)).coerceIn(12, 78)
                        trySend(
                            AgentInstallProgress(
                                agentId = agentId,
                                running = true,
                                percent = estPct,
                                statusLine = cleaned
                            )
                        )
                    }
                }
            }
        )

        if (installCode != 0) {
            trySend(
                AgentInstallProgress(
                    agentId = agentId,
                    running = false,
                    percent = 12,
                    statusLine = "Install failed",
                    error = SecretMasker.mask(
                        installOutput.lines().takeLast(3).joinToString(" ")
                            .ifBlank { "Install command exited with code $installCode" }
                    )
                )
            )
            close()
            return@callbackFlow
        }

        trySend(
            AgentInstallProgress(
                agentId = agentId,
                running = true,
                percent = 86,
                statusLine = "Verifying ${agentId.displayName}..."
            )
        )

        val (verifyCode, verifyOutput) = launcher.runGuestCommand(
            shellCommand = spec.verifyCommand,
            inactivityTimeoutMs = 30_000L
        )
        if (verifyCode != 0) {
            trySend(
                AgentInstallProgress(
                    agentId = agentId,
                    running = false,
                    percent = 86,
                    statusLine = "Verification failed",
                    error = SecretMasker.mask(verifyOutput.ifBlank { "${agentId.id} --version failed ($verifyCode)" })
                )
            )
            close()
            return@callbackFlow
        }

        val version = verifyOutput.lines().firstOrNull { it.isNotBlank() }?.trim() ?: "installed"
        trySend(
            AgentInstallProgress(
                agentId = agentId,
                running = false,
                percent = 100,
                statusLine = version
            )
        )
        close()
        awaitClose {}
    }.flowOn(Dispatchers.IO)

    fun verifyVersion(agentId: AgentId): String? {
        val spec = AgentRegistry.specFor(agentId)
        val (code, out) = launcher.runGuestCommand(
            shellCommand = spec.verifyCommand,
            inactivityTimeoutMs = 30_000L
        )
        return if (code == 0) out.lines().firstOrNull { it.isNotBlank() }?.trim() else null
    }

    fun removeAgent(agentId: AgentId): Boolean {
        val spec = AgentRegistry.specFor(agentId)
        val (code, _) = launcher.runGuestCommand(
            shellCommand = spec.removeCommand,
            inactivityTimeoutMs = 45_000L
        )
        return code == 0
    }
}
