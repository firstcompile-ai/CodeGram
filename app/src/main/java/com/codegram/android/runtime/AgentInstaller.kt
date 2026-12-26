package com.codegram.android.runtime

import com.codegram.android.agents.AgentRegistry
import com.codegram.android.agents.SecretMasker
import com.codegram.android.data.AgentId
import com.codegram.android.data.AgentInstallProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

class AgentInstaller(private val launcher: PRootLauncher) {

    fun installAgent(agentId: AgentId): Flow<AgentInstallProgress> = flow {
        val spec = AgentRegistry.specFor(agentId)
        emit(
            AgentInstallProgress(
                agentId = agentId,
                running = true,
                percent = 12,
                statusLine = "Preparing ${agentId.displayName}..."
            )
        )

        var pct = 18
        val (installCode, installOutput) = launcher.runGuestCommand(
            shellCommand = spec.installCommand,
            onLine = { /* real-time stdout streamed inside loop below */ }
        )

        // Check output & run explicit verify command
        if (installCode != 0) {
            emit(
                AgentInstallProgress(
                    agentId = agentId,
                    running = false,
                    percent = pct,
                    statusLine = "Install failed",
                    error = SecretMasker.mask(
                        installOutput.lines().takeLast(3).joinToString(" ")
                            .ifBlank { "Install command exited with code $installCode" }
                    )
                )
            )
            return@flow
        }

        emit(
            AgentInstallProgress(
                agentId = agentId,
                running = true,
                percent = 82,
                statusLine = "Verifying ${agentId.displayName}..."
            )
        )

        val (verifyCode, verifyOutput) = launcher.runGuestCommand(spec.verifyCommand)
        if (verifyCode != 0) {
            emit(
                AgentInstallProgress(
                    agentId = agentId,
                    running = false,
                    percent = 82,
                    statusLine = "Verification failed",
                    error = SecretMasker.mask(verifyOutput.ifBlank { "${agentId.id} --version failed ($verifyCode)" })
                )
            )
            return@flow
        }

        val version = verifyOutput.lines().firstOrNull { it.isNotBlank() }?.trim() ?: "installed"
        emit(
            AgentInstallProgress(
                agentId = agentId,
                running = false,
                percent = 100,
                statusLine = version
            )
        )
    }.flowOn(Dispatchers.IO)

    fun verifyVersion(agentId: AgentId): String? {
        val spec = AgentRegistry.specFor(agentId)
        val (code, out) = launcher.runGuestCommand(spec.verifyCommand)
        return if (code == 0) out.lines().firstOrNull { it.isNotBlank() }?.trim() else null
    }

    fun removeAgent(agentId: AgentId): Boolean {
        val spec = AgentRegistry.specFor(agentId)
        val (code, _) = launcher.runGuestCommand(spec.removeCommand)
        return code == 0
    }
}
