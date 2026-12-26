package com.codegram.android.runtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class RepairReport(
    val ok: Boolean,
    val summary: String,
    val actionsTaken: List<String>
)

/**
 * Strictly 100% ZERO-DOWNLOAD soft repair:
 * Refreshes live libtalloc.so.2 symlink, /etc/resolv.conf, /etc/hosts, bundled Python bridges,
 * /usr/local/bin helper scripts + executable permissions, and /etc/profile.d GID guard.
 *
 * NEVER runs apt-get, NEVER downloads over the network, and NEVER deletes rootfs or Auth Vault.
 */
class SoftRepairManager(private val launcher: PRootLauncher) {

    suspend fun repair(): RepairReport = withContext(Dispatchers.IO) {
        val actions = mutableListOf<String>()

        if (!launcher.areNativeBinariesReady()) {
            return@withContext RepairReport(
                ok = false,
                summary = "Native ARM64 PRoot binaries are missing.",
                actionsTaken = actions
            )
        }

        launcher.ensureVersionedLibSymlinks()
        actions += "Refreshed libtalloc.so.2 symlink from live nativeLibraryDir"

        launcher.ensureResolvConf(forceWrite = true)
        actions += "Repaired /etc/resolv.conf and /etc/hosts"

        launcher.syncOfflineRuntimeScripts()
        actions += "Synced offline bridge and /usr/local/bin helper scripts (0 MB download)"

        launcher.authVault.ensureDirectories()
        actions += "Verified scoped persistent Auth Vault directories"

        val status = launcher.detectExistingRuntime()
        if (!status.hasStage2Rootfs) {
            return@withContext RepairReport(
                ok = false,
                summary = "RootFS is not extracted yet. Run Base Linux Setup.",
                actionsTaken = actions
            )
        }

        if (status.isFullyReady) {
            launcher.markBaseReady()
            actions += "Verified node, python3, git, and rg binaries on disk (0 MB download)"
            RepairReport(
                ok = true,
                summary = "Environment healthy (${actions.size} offline checks passed)",
                actionsTaken = actions
            )
        } else {
            val missing = status.missingBinaries.joinToString(", ")
            actions += "Detected missing toolchain binaries on disk: $missing"
            RepairReport(
                ok = false,
                summary = "Offline repair complete; missing binaries: $missing. Open Setup to install only what is missing.",
                actionsTaken = actions
            )
        }
    }
}
