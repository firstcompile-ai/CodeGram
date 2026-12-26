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
 * permissions, and missing minimal base packages without wiping RootFS or Auth Vault.
 */
class SoftRepairManager(private val launcher: PRootLauncher) {

    private val aptFlags =
        "-o APT::Sandbox::User=root " +
            "-o Acquire::Retries=3 " +
            "-o Acquire::http::Timeout=25 " +
            "-o Acquire::https::Timeout=25 " +
            "-o Dpkg::Options::=\"--force-confdef\" " +
            "-o Dpkg::Options::=\"--force-confold\" " +
            "-o Dpkg::Options::=\"--force-unsafe-io\""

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
            shellCommand = "export PATH=\"/usr/local/bin:\$PATH\" && command -v node >/dev/null && command -v npm >/dev/null && command -v python3 >/dev/null && command -v git >/dev/null && command -v rg >/dev/null && command -v curl >/dev/null && command -v jq >/dev/null && echo OK || echo MISSING",
            inactivityTimeoutMs = 30_000L
        )
        if (checkCode != 0 || checkOut.contains("MISSING")) {
            BaseLinuxInstaller.writeDpkgNoDocConfig(launcher.rootfsDir)
            val envPrefix = "DEBIAN_FRONTEND=noninteractive APT_LISTCHANGES_FRONTEND=none NEEDRESTART_MODE=a LANG=C.UTF-8"
            val essentialPackages =
                "ca-certificates curl git python3 python3-pip xz-utils tar gzip unzip ripgrep jq openssh-client procps findutils"
            val (fixCode, fixOut) = launcher.runGuestCommand(
                shellCommand = "$envPrefix apt-get ${BaseLinuxInstaller.FAST_APT_FLAGS} update -qq && $envPrefix apt-get ${BaseLinuxInstaller.FAST_APT_FLAGS} install -y --no-install-recommends $essentialPackages && apt-get clean && rm -rf /var/cache/apt/archives/*.deb /var/lib/apt/lists/* /tmp/*",
                inactivityTimeoutMs = 120_000L
            )
            if (fixCode != 0) {
                return@withContext RepairReport(
                    ok = false,
                    summary = "Package repair failed: ${fixOut.lines().takeLast(2).joinToString(" ")}",
                    actionsTaken = actions
                )
            }
            actions += "Repaired developer toolchain and cleaned apt caches"
        } else {
            actions += "Verified node, npm, python3, git, rg, jq, and curl binaries"
        }

        RepairReport(
            ok = true,
            summary = "Environment healthy (${actions.size} checks passed)",
            actionsTaken = actions
        )
    }
}
