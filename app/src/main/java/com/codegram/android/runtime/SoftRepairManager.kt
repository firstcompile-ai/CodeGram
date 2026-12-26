package com.codegram.android.runtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class RepairReport(
    val ok: Boolean,
    val summary: String,
    val actionsTaken: List<String>
)

/**
 * Zero-redownload soft repair: fixes symlinks, DNS, Python bridges,
 * permissions, and missing base packages without wiping RootFS or Auth Vault.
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
        actions += "Refreshed libtalloc.so.2 symlink"

        launcher.ensureResolvConf()
        actions += "Verified /etc/resolv.conf and /etc/hosts"

        launcher.ensureBridgeAssets()
        actions += "Synced pty_shell.py and agent_stdio_runner.py"

        launcher.authVault.ensureDirectories()
        actions += "Verified scoped persistent Auth Vault directories"

        if (!launcher.isRootfsReady()) {
            return@withContext RepairReport(
                ok = false,
                summary = "RootFS is not extracted yet. Run Base Linux Setup.",
                actionsTaken = actions
            )
        }

        val (checkCode, checkOut) = launcher.runGuestCommand(
            "command -v node >/dev/null && command -v python3 >/dev/null && command -v git >/dev/null && echo OK || echo MISSING"
        )
        if (checkCode != 0 || checkOut.contains("MISSING")) {
            val (fixCode, fixOut) = launcher.runGuestCommand(
                "apt-get update -qq && apt-get install -y --no-install-recommends ca-certificates curl git python3 nodejs npm"
            )
            if (fixCode != 0) {
                return@withContext RepairReport(
                    ok = false,
                    summary = "Package repair failed: ${fixOut.lines().takeLast(2).joinToString(" ")}",
                    actionsTaken = actions
                )
            }
            actions += "Reinstalled missing base packages"
        } else {
            actions += "Verified node, python3, and git binaries"
        }

        RepairReport(
            ok = true,
            summary = "Environment healthy (${actions.size} checks passed)",
            actionsTaken = actions
        )
    }
}
