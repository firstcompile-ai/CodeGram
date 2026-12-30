package com.codegram.android.runtime

import android.content.Context
import android.system.Os
import com.codegram.android.data.IsolatedRuntimes
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class ExistingRuntimeStatus(
    val hasStage2Rootfs: Boolean,
    val hasNode: Boolean,
    val hasPython3: Boolean,
    val hasGit: Boolean,
    val hasRipgrep: Boolean
) {
    val hasStage3Toolchain: Boolean get() = hasNode && hasPython3 && hasGit && hasRipgrep
    val isFullyReady: Boolean get() = hasStage2Rootfs && hasStage3Toolchain
    val shouldDownloadRootfs: Boolean get() = !hasStage2Rootfs
    val shouldDownloadNode: Boolean get() = !hasNode
    val shouldRunAptInstall: Boolean get() = !hasStage3Toolchain
    val missingBinaries: List<String>
        get() = buildList {
            if (!hasNode) add("node")
            if (!hasPython3) add("python3")
            if (!hasGit) add("git")
            if (!hasRipgrep) add("rg")
        }
}

class PRootLauncher(private val context: Context) {
    private val appContext = context.applicationContext

    // Always resolve nativeLibraryDir dynamically — Android rotates /data/app/... on EVERY APK update.
    val nativeLibDir: File get() = File(appContext.applicationInfo.nativeLibraryDir)
    val prootBinary: File get() = File(nativeLibDir, "libproot.so")
    val prootLoader: File get() = File(nativeLibDir, "libproot_loader.so")
    val tallocLib: File get() = File(nativeLibDir, "libtalloc.so")
    val shmemLib: File get() = File(nativeLibDir, "libandroid-shmem.so")

    val runtimeRoot: File = File(appContext.filesDir, "linux_runtime")
    val rootfsDir: File = File(runtimeRoot, "rootfs")
    val tmpDir: File = File(runtimeRoot, "tmp")
    val prootLibsDir: File = File(runtimeRoot, "proot_libs")
    val workspaceDir: File = File(appContext.filesDir, "workspace")
    val generatedImagesDir: File = File(appContext.filesDir, "generated_images")
    val cliBridgeDir: File = File(appContext.filesDir, CliBridgeProtocol.HOST_BRIDGE_DIR_NAME)
    val setupInProgressMarker: File = File(runtimeRoot, ".setup_in_progress")
    val baseReadyMarker: File = File(runtimeRoot, ".base_ready_v1")
    val authVault = AuthVaultManager(appContext)

    @Volatile
    private var activeCommandProcess: Process? = null
    private val bridgeAssetsLock = Any()

    private fun writeBytesAtomicallyIfChanged(newBytes: ByteArray, destFile: File, executable: Boolean = true) {
        runCatching {
            if (destFile.isFile && destFile.length() == newBytes.size.toLong()) {
                val identical = runCatching { destFile.readBytes().contentEquals(newBytes) }.getOrDefault(false)
                if (identical) {
                    if (executable && !destFile.canExecute()) {
                        destFile.setExecutable(true, false)
                    }
                    return
                }
            }
            val tmp = File(destFile.parentFile, ".${destFile.name}.tmp")
            tmp.writeBytes(newBytes)
            if (executable) tmp.setExecutable(true, false)
            if (!tmp.renameTo(destFile)) {
                destFile.writeBytes(newBytes)
                if (executable) destFile.setExecutable(true, false)
                tmp.delete()
            }
        }
    }

    private fun writeAssetAtomicallyIfChanged(assetPath: String, destFile: File, executable: Boolean = true) {
        runCatching {
            val newBytes = appContext.assets.open(assetPath).use { it.readBytes() }
            writeBytesAtomicallyIfChanged(newBytes, destFile, executable = executable)
        }
    }

    fun markSetupInProgress() {
        runCatching {
            runtimeRoot.mkdirs()
            val tmp = File(runtimeRoot, ".setup_in_progress.tmp")
            tmp.writeText(System.currentTimeMillis().toString())
            if (!tmp.renameTo(setupInProgressMarker)) {
                setupInProgressMarker.writeText(System.currentTimeMillis().toString())
                tmp.delete()
            }
            if (baseReadyMarker.exists()) {
                baseReadyMarker.delete()
            }
        }
    }

    fun markBaseReady() {
        runCatching {
            runtimeRoot.mkdirs()
            val tmp = File(runtimeRoot, ".base_ready_v1.tmp")
            tmp.writeText("v1:${System.currentTimeMillis()}")
            if (!tmp.renameTo(baseReadyMarker)) {
                baseReadyMarker.writeText("v1:${System.currentTimeMillis()}")
                tmp.delete()
            }
            if (setupInProgressMarker.exists()) {
                setupInProgressMarker.delete()
            }
        }
    }

    fun isBaseMarkedReady(): Boolean =
        baseReadyMarker.exists() && !setupInProgressMarker.exists()

    fun isSetupInterrupted(): Boolean =
        setupInProgressMarker.exists()

    /**
     * Kills any active child process we spawned plus any orphaned PRoot processes
     * belonging to this app UID left behind after a force-close.
     */
    fun killOrphanPRootProcesses() {
        runCatching {
            activeCommandProcess?.let { proc ->
                proc.destroy()
                if (proc.isAlive) proc.destroyForcibly()
            }
            activeCommandProcess = null
        }

        val myPid = android.os.Process.myPid()
        val myUid = android.os.Process.myUid()
        runCatching {
            val procDir = File("/proc")
            val entries = procDir.listFiles() ?: return@runCatching
            for (entry in entries) {
                val pid = entry.name.toIntOrNull() ?: continue
                if (pid == myPid) continue
                val statusFile = File(entry, "status")
                if (!statusFile.canRead()) continue
                val uidLine = runCatching {
                    statusFile.useLines { lines -> lines.firstOrNull { it.startsWith("Uid:") } }
                }.getOrNull() ?: continue
                val procUid = uidLine.removePrefix("Uid:").trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull()
                if (procUid != myUid) continue
                val cmdline = runCatching {
                    File(entry, "cmdline").readBytes().toString(Charsets.UTF_8)
                }.getOrDefault("")
                if (cmdline.contains("libproot.so")) {
                    runCatching { Os.kill(pid, android.system.OsConstants.SIGKILL) }
                }
            }
        }
    }

    /** Removes stale apt/dpkg lock files inside rootfs after an unexpected kill. */
    fun removeStaleAptLocks() {
        val lockPaths = listOf(
            "var/lib/dpkg/lock",
            "var/lib/dpkg/lock-frontend",
            "var/cache/apt/archives/lock",
            "var/lib/apt/lists/lock"
        )
        for (rel in lockPaths) {
            runCatching {
                val f = File(rootfsDir, rel)
                if (f.exists()) f.delete()
            }
        }
    }

    fun hasExtractedRootfsWithDpkg(): Boolean {
        val hasShell = File(rootfsDir, "bin/sh").exists() || File(rootfsDir, "bin/bash").exists()
        val hasDpkg = File(rootfsDir, "usr/bin/dpkg").exists()
        return rootfsDir.isDirectory && hasShell && hasDpkg
    }

    /** Wipes only the broken rootfs and setup markers; preserves Auth Vault and workspace. */
    fun resetBaseRuntime() {
        killOrphanPRootProcesses()
        removeStaleAptLocks()
        runCatching {
            File(runtimeRoot, "rootfs_download.tar.gz").delete()
            File(runtimeRoot, "node_arm64.tar.xz").delete()
            rootfsDir.deleteRecursively()
            baseReadyMarker.delete()
            setupInProgressMarker.delete()
        }
        runtimeRoot.mkdirs()
    }

    fun areNativeBinariesReady(): Boolean {
        return prootBinary.exists() && prootBinary.canExecute() &&
            prootLoader.exists() && prootLoader.canExecute()
    }

    fun isRootfsReady(): Boolean {
        val sh = File(rootfsDir, "bin/sh")
        val bash = File(rootfsDir, "bin/bash")
        return rootfsDir.isDirectory && (sh.exists() || bash.exists())
    }

    /** Real disk verification of heavy persistent RootFS + Stage 3 toolchain (zero network). */
    fun detectExistingRuntime(): ExistingRuntimeStatus = detectExistingRuntimeAt(rootfsDir)

    /**
     * Lightweight offline script sync (<100ms, 0 bytes network):
     * Refreshes ONLY tiny bundled APK assets (Python bridges, pkg/termux helpers,
     * SDK installer, DNS resolv.conf, clean /etc/profile.d GID guard, and dynamic
     * libtalloc.so.2 symlink). NEVER deletes or invalidates existing RootFS or APT packages.
     */
    fun syncOfflineRuntimeScripts(): Boolean {
        ensureRuntimeLayout()
        removeStaleAptLocks()
        val status = detectExistingRuntime()
        if (status.isFullyReady) {
            markBaseReady()
        }
        return status.isFullyReady
    }

    companion object {
        private fun hasBinary(rootfs: File, name: String): Boolean {
            return listOf("usr/local/bin/$name", "usr/bin/$name", "bin/$name").any { rel ->
                val f = File(rootfs, rel)
                f.exists() && (f.isFile || f.length() > 0L)
            }
        }

        /**
         * Pure, unit-testable disk check distinguishing heavy persistent RootFS + toolchain
         * from tiny offline helper scripts refreshed on APK update.
         */
        fun detectExistingRuntimeAt(rootfs: File): ExistingRuntimeStatus {
            val hasShell = File(rootfs, "bin/bash").exists() || File(rootfs, "usr/bin/env").exists()
            val hasOsRelease = File(rootfs, "etc/os-release").exists()
            return ExistingRuntimeStatus(
                hasStage2Rootfs = rootfs.isDirectory && hasShell && hasOsRelease,
                hasNode = hasBinary(rootfs, "node"),
                hasPython3 = hasBinary(rootfs, "python3"),
                hasGit = hasBinary(rootfs, "git"),
                hasRipgrep = hasBinary(rootfs, "rg")
            )
        }
    }

    fun ensureRuntimeLayout() {
        runtimeRoot.mkdirs()
        rootfsDir.mkdirs()
        tmpDir.mkdirs()
        workspaceDir.mkdirs()
        prootLibsDir.mkdirs()
        cliBridgeDir.mkdirs()
        File(cliBridgeDir, CliBridgeProtocol.HOST_URL_SPOOL_DIR_NAME).mkdirs()
        File(cliBridgeDir, com.codegram.android.data.BrowserBridgeProtocol.HOST_BROWSER_DIR_NAME).mkdirs()
        authVault.ensureDirectories()
        ensureVersionedLibSymlinks()
        ensureResolvConf()
        ensureBridgeAssets()
        ensureGuestMountStubs()
    }

    /**
     * Termux proot declares DT_NEEDED libtalloc.so.2, while Android APK packaging
     * only extracts lib*.so without numeric suffixes. Create a private symlink
     * inside filesDir/linux_runtime/proot_libs and prepend it to LD_LIBRARY_PATH.
     */
    fun ensureVersionedLibSymlinks() {
        if (!tallocLib.exists()) return
        val link = File(prootLibsDir, "libtalloc.so.2")
        runCatching {
            if (link.exists() || isSymlink(link)) {
                link.delete()
            }
            Os.symlink(tallocLib.absolutePath, link.absolutePath)
        }
    }

    private fun isSymlink(file: File): Boolean {
        return runCatching {
            val lstat = Os.lstat(file.absolutePath)
            android.system.OsConstants.S_ISLNK(lstat.st_mode)
        }.getOrDefault(false)
    }

    fun ensureResolvConf(forceWrite: Boolean = false) {
        val etcDir = File(rootfsDir, "etc")
        if (!etcDir.exists()) etcDir.mkdirs()
        val resolv = File(etcDir, "resolv.conf")
        if (forceWrite || !resolv.exists() || resolv.length() == 0L) {
            resolv.writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        }
        val hosts = File(etcDir, "hosts")
        if (!hosts.exists() || hosts.length() == 0L) {
            hosts.writeText("127.0.0.1 localhost\n::1 localhost\n")
        }
    }

    fun ensureBridgeAssets() {
        synchronized(bridgeAssetsLock) {
            val targetDir = File(rootfsDir, "opt/codegram")
            targetDir.mkdirs()
            File(rootfsDir, com.codegram.android.data.TerminalUrlBridge.RELATIVE_SPOOL_PATH).mkdirs()
            val assets = listOf(
                "pty_shell.py",
                "agent_stdio_runner.py",
                "agy_acp_client.py",
                "plugin_mcp_supervisor.py",
                "codegram_env.py",
                "codegram_browser_mcp.py"
            )
            for (name in assets) {
                val outFile = File(targetDir, name)
                writeAssetAtomicallyIfChanged("runtime/$name", outFile, executable = true)
            }
            // Provision idempotent on-demand ARM64 Android SDK installer (never run during onboarding).
            val usrLocalBin = File(rootfsDir, "usr/local/bin").apply { mkdirs() }
            val helperScripts = listOf(
                "codegram-install-android-sdk",
                "rea-setup.sh",
                "pkg",
                "termux-clipboard-set",
                "termux-clipboard-get",
                "termux-open-url",
                "codegram-open-url",
                "codegram-browser",
                "browser"
            )
            for (name in helperScripts) {
                val outScript = File(usrLocalBin, name)
                writeAssetAtomicallyIfChanged("runtime/$name", outScript, executable = true)
            }
            // Write clean Termux-style shell profile (prompt + GID silence safety net).
            val profileDir = File(rootfsDir, "etc/profile.d").apply { mkdirs() }
            val envHint = File(profileDir, "codegram-workspace.sh")
            val profileBytes = ("""
                export HOME="/root"
                export XDG_CONFIG_HOME="/root/.config"
                export XDG_CACHE_HOME="/root/.cache"
                export XDG_DATA_HOME="/root/.local/share"
                export npm_config_cache="/root/.npm"
                export NPM_CONFIG_CACHE="/root/.npm"
                export npm_config_prefix="/usr/local"
                export NPM_CONFIG_PREFIX="/usr/local"
                export UV_CACHE_DIR="/root/.cache/uv"
                export PIP_CACHE_DIR="/root/.cache/pip"
                export UV_TOOL_BIN_DIR="/usr/local/bin"
                export PIPX_BIN_DIR="/usr/local/bin"
                export PATH="/usr/local/bin:/root/.local/bin:${'$'}PATH"
                export PS1='\[\033[01;32m\]root@codegram\[\033[00m\]:\[\033[01;34m\]\w\[\033[00m\]# '
                if [ -r /etc/group ] && [ -w /etc/group ]; then
                  for _cg_gid in $(id -G 2>/dev/null || true); do
                    if ! grep -q ":${'$'}_cg_gid:" /etc/group 2>/dev/null; then
                      echo "aid_${'$'}_cg_gid:x:${'$'}_cg_gid:" >> /etc/group 2>/dev/null || true
                    fi
                  done
                  unset _cg_gid
                fi
                """.trimIndent() + "\n").toByteArray(Charsets.UTF_8)
            writeBytesAtomicallyIfChanged(profileBytes, envHint, executable = false)
            // Refresh executable /usr/local/bin shims for runtime-installed CLIs.
            runCatching { IsolatedRuntimes.refreshCliWrappers(rootfsDir) }
        }
    }

    private fun resolveDetectedToolchainEnv(): Map<String, String> {
        val detected = linkedMapOf<String, String>()
        val javaCandidates = listOf(
            "usr/lib/jvm/java-17-openjdk-arm64",
            "usr/lib/jvm/default-java"
        )
        val javaHome = javaCandidates.firstOrNull { File(rootfsDir, "$it/bin/java").exists() }
            ?.let { "/$it" }
            ?: run {
                val jvmDir = File(rootfsDir, "usr/lib/jvm")
                jvmDir.listFiles()
                    ?.sortedBy { it.name }
                    ?.firstOrNull { File(it, "bin/java").exists() }
                    ?.let { "/usr/lib/jvm/${it.name}" }
            }
        if (javaHome != null) detected["JAVA_HOME"] = javaHome

        val sdkCandidates = listOf("opt/android-sdk", "root/android-sdk", "root/Android/Sdk")
        val androidHome = sdkCandidates.firstOrNull { File(rootfsDir, it).isDirectory }?.let { "/$it" }
        if (androidHome != null) {
            detected["ANDROID_HOME"] = androidHome
            detected["ANDROID_SDK_ROOT"] = androidHome
        }
        return detected
    }

    private fun ensureGuestMountStubs() {
        for (target in authVault.guestMountTargets()) {
            val rel = target.removePrefix("/")
            File(rootfsDir, rel).mkdirs()
        }
        File(rootfsDir, "root/workspace").mkdirs()
        File(rootfsDir, "root/.local/bin").mkdirs()
        File(rootfsDir, "root/.local/share").mkdirs()
        File(rootfsDir, "root/.cache").mkdirs()
        File(rootfsDir, "root/.npm").mkdirs()
        File(rootfsDir, CliBridgeProtocol.GUEST_URL_SPOOL_DIR.removePrefix("/")).mkdirs()
        File(rootfsDir, "sdcard").mkdirs()
        File(rootfsDir, "tmp").mkdirs()
    }

    fun hasAllFilesAccess(): Boolean = StoragePermissionHelper.hasAllFilesAccess(appContext)

    fun projectsRootGuestPath(): String =
        StoragePermissionHelper.preferredProjectsRootGuest(hasAllFilesAccess())

    fun projectsRootHostDir(): File =
        StoragePermissionHelper.preferredProjectsRootHost(hasAllFilesAccess(), workspaceDir)

    /**
     * Maps a guest PRoot path (/sdcard/... or /root/workspace/...) to its real host File.
     */
    fun resolveHostFile(guestPath: String): File? {
        val clean = guestPath.trim().removePrefix("file://").substringBefore('?').substringBefore('#')
        if (clean.contains("..")) return null
        return when {
            clean == "/sdcard" -> {
                val real = File("/storage/emulated/0")
                if (hasAllFilesAccess() && real.exists()) real else File(rootfsDir, "sdcard")
            }
            clean.startsWith("/sdcard/") -> {
                val rel = clean.removePrefix("/sdcard/")
                val real = File("/storage/emulated/0", rel)
                val guestStub = File(rootfsDir, "sdcard/$rel")
                when {
                    guestStub.exists() && (!hasAllFilesAccess() || !real.exists()) -> guestStub
                    real.exists() -> real
                    guestStub.exists() -> guestStub
                    else -> real
                }
            }
            clean == "/root/workspace" -> workspaceDir
            clean.startsWith("/root/workspace/") -> File(workspaceDir, clean.removePrefix("/root/workspace/"))
            clean.startsWith("/root/.codegram_generated_images/") -> {
                File(generatedImagesDir, clean.removePrefix("/root/.codegram_generated_images/"))
            }
            clean.startsWith("/root/.gemini/") -> {
                val rel = clean.removePrefix("/root/.gemini/")
                File(authVault.vaultRoot, "gemini/$rel").takeIf { it.exists() }
                    ?: File(rootfsDir, "root/.gemini/$rel").takeIf { it.exists() }
                    ?: File(authVault.vaultRoot, "gemini/$rel")
            }
            clean.startsWith("/root/.agy/") -> {
                val rel = clean.removePrefix("/root/.agy/")
                File(authVault.vaultRoot, "agy/$rel").takeIf { it.exists() }
                    ?: File(rootfsDir, "root/.agy/$rel").takeIf { it.exists() }
                    ?: File(authVault.vaultRoot, "agy/$rel")
            }
            clean.startsWith("/root/.antigravity/") -> {
                val rel = clean.removePrefix("/root/.antigravity/")
                File(authVault.vaultRoot, "antigravity/$rel").takeIf { it.exists() }
                    ?: File(rootfsDir, "root/.antigravity/$rel").takeIf { it.exists() }
                    ?: File(authVault.vaultRoot, "antigravity/$rel")
            }
            clean.startsWith("/root/.config/") -> {
                val rel = clean.removePrefix("/root/.config/")
                File(authVault.vaultRoot, "config/$rel").takeIf { it.exists() }
                    ?: File(rootfsDir, "root/.config/$rel").takeIf { it.exists() }
            }
            clean.startsWith("/root/.local/state/") -> {
                val rel = clean.removePrefix("/root/.local/state/")
                File(authVault.vaultRoot, "local_state/$rel").takeIf { it.exists() }
                    ?: File(rootfsDir, "root/.local/state/$rel").takeIf { it.exists() }
            }
            clean.startsWith("/") -> {
                // Direct host file inside app private storage (already copied)
                val direct = File(clean)
                if (clean.startsWith(appContext.filesDir.absolutePath) && direct.exists()) {
                    direct
                } else {
                    File(rootfsDir, clean.removePrefix("/")).takeIf { it.exists() }
                }
            }
            else -> null
        }
    }

    /**
     * Copies a real image file from anywhere inside the PRoot rootfs or Auth Vault bind-mounts
     * into private Android storage (`filesDir/generated_images/`), ensuring Android can always
     * read, preview, share, and persist it across app restarts without ever referencing `/root/...`.
     */
    fun copyToGeneratedImages(guestPath: String, displayNameHint: String = ""): File? {
        val srcFile = resolveHostFile(guestPath) ?: return null
        if (!srcFile.isFile || srcFile.length() <= 1024L) return null
        val sniffedMime = com.codegram.android.data.DeliverableDetectionLogic.probeMimeType(srcFile)
        if (!sniffedMime.startsWith("image/")) return null
        val ext = when (sniffedMime.lowercase()) {
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            "image/png" -> "png"
            else -> srcFile.extension.lowercase().let {
                if (it in setOf("jpg", "jpeg", "png", "webp")) it else return null
            }
        }
        generatedImagesDir.mkdirs()
        // If already stored inside filesDir/generated_images/, return directly without duplicating.
        val canonicalGen = runCatching { generatedImagesDir.canonicalPath }.getOrDefault(generatedImagesDir.absolutePath)
        val canonicalSrc = runCatching { srcFile.canonicalPath }.getOrDefault(srcFile.absolutePath)
        if (canonicalSrc.startsWith(canonicalGen + File.separator)) {
            return srcFile
        }
        val hashSuffix = com.codegram.android.data.GeneratedImageExtractor.computeSha256(srcFile)
            .take(8)
            .ifBlank { Integer.toHexString(canonicalSrc.hashCode() xor srcFile.length().toInt()) }
        val destFile = File(generatedImagesDir, "img_${System.currentTimeMillis()}_$hashSuffix.$ext")
        return runCatching {
            srcFile.inputStream().use { inp ->
                destFile.outputStream().use { out -> inp.copyTo(out) }
            }
            destFile.setLastModified(srcFile.lastModified())
            if (destFile.isFile && destFile.length() > 1024L) destFile else {
                destFile.delete()
                null
            }
        }.getOrNull()
    }

    fun buildProcessBuilder(
        guestCommand: List<String>,
        guestCwd: String = "/root/workspace",
        extraEnv: Map<String, String> = emptyMap(),
        mergeStderr: Boolean = false
    ): ProcessBuilder {
        ensureRuntimeLayout()
        generatedImagesDir.mkdirs()

        val cmd = mutableListOf(
            prootBinary.absolutePath,
            "--link2symlink",
            "-0",
            "-r", rootfsDir.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "${workspaceDir.absolutePath}:/root/workspace",
            "-b", "${generatedImagesDir.absolutePath}:/root/.codegram_generated_images",
            "-b", "${cliBridgeDir.absolutePath}:${CliBridgeProtocol.GUEST_BRIDGE_DIR}",
            "-b", "${tmpDir.absolutePath}:/dev/shm"
        )
        cmd.addAll(StoragePermissionHelper.storageBindMountArgs(hasAllFilesAccess()))
        authVault.ensureLegacyGeminiMigratedOnce(rootfsDir)
        cmd.addAll(authVault.bindMountArgs())
        cmd += listOf("-w", guestCwd, "/usr/bin/env", "-i")
        val guestEnv = linkedMapOf(
            "USER" to "root",
            "LOGNAME" to "root",
            "TERM" to "xterm-256color",
            "COLORTERM" to "truecolor",
            "LANG" to "C.UTF-8",
            "TMPDIR" to "/tmp",
            "DEBIAN_FRONTEND" to "noninteractive",
            "APT_LISTCHANGES_FRONTEND" to "none",
            "NEEDRESTART_MODE" to "a"
        )
        guestEnv.putAll(RuntimeEnvironment.sharedGuestEnv())
        val toolchainEnv = resolveDetectedToolchainEnv()
        val mergedPathParts = mutableListOf<String>()
        toolchainEnv["JAVA_HOME"]?.let { mergedPathParts += "$it/bin" }
        toolchainEnv["ANDROID_HOME"]?.let {
            mergedPathParts += "$it/cmdline-tools/latest/bin"
            mergedPathParts += "$it/platform-tools"
        }
        if (mergedPathParts.isNotEmpty()) {
            val basePath = guestEnv["PATH"] ?: RuntimeEnvironment.GUEST_PATH
            guestEnv["PATH"] = "${mergedPathParts.joinToString(":")}:$basePath"
        }
        for ((k, v) in toolchainEnv) {
            if (k !in extraEnv) guestEnv[k] = v
        }
        for ((k, v) in extraEnv) {
            guestEnv[k] = v
        }
        for ((k, v) in guestEnv) {
            cmd += "$k=$v"
        }
        cmd.addAll(guestCommand)

        val pb = ProcessBuilder(cmd)
        pb.directory(workspaceDir)
        pb.redirectErrorStream(mergeStderr)
        val env = pb.environment()
        env["PROOT_LOADER"] = prootLoader.absolutePath
        env["PROOT_TMP_DIR"] = tmpDir.absolutePath
        env["PROOT_NO_SECCOMP"] = "1"
        env["LD_LIBRARY_PATH"] = "${prootLibsDir.absolutePath}:${nativeLibDir.absolutePath}"
        return pb
    }

    fun computeRuntimeSizeBytes(): Long {
        if (!runtimeRoot.exists()) return 0L
        return runCatching {
            runtimeRoot.walkTopDown()
                .filter { it.isFile && !isSymlink(it) }
                .sumOf { it.length() }
        }.getOrDefault(0L)
    }

    /**
     * Computes bytes occupied ONLY by safe disposable temp downloads and apt package archives.
     * Never counts RootFS binaries, user workspace files, or the encrypted Auth Vault.
     */
    fun computeSafeTempCacheBytes(): Long {
        var total = 0L
        val singleFiles = listOf(
            File(runtimeRoot, "rootfs_download.tar.gz"),
            File(runtimeRoot, "node_arm64.tar.xz")
        )
        for (f in singleFiles) {
            if (f.isFile) total += f.length()
        }
        val aptArchives = File(rootfsDir, "var/cache/apt/archives")
        if (aptArchives.isDirectory) {
            aptArchives.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".deb")) total += f.length()
            }
        }
        val aptPartial = File(rootfsDir, "var/lib/apt/lists/partial")
        if (aptPartial.isDirectory) {
            aptPartial.listFiles()?.forEach { f ->
                if (f.isFile) total += f.length()
            }
        }
        return total
    }

    /**
     * Safely clears ONLY disposable temp downloads and apt `.deb` caches.
     * NEVER deletes RootFS binaries, user workspace files, or Auth Vault slots/keys.
     */
    fun clearSafeTempCaches(): Long {
        var freed = 0L
        val singleFiles = listOf(
            File(runtimeRoot, "rootfs_download.tar.gz"),
            File(runtimeRoot, "node_arm64.tar.xz")
        )
        for (f in singleFiles) {
            if (f.isFile) {
                val len = f.length()
                if (runCatching { f.delete() }.getOrDefault(false)) freed += len
            }
        }
        val aptArchives = File(rootfsDir, "var/cache/apt/archives")
        if (aptArchives.isDirectory) {
            aptArchives.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".deb")) {
                    val len = f.length()
                    if (runCatching { f.delete() }.getOrDefault(false)) freed += len
                }
            }
        }
        val aptPartial = File(rootfsDir, "var/lib/apt/lists/partial")
        if (aptPartial.isDirectory) {
            aptPartial.listFiles()?.forEach { f ->
                if (f.isFile) {
                    val len = f.length()
                    if (runCatching { f.delete() }.getOrDefault(false)) freed += len
                }
            }
        }
        return freed
    }

    /**
     * Quick filesystem mutation signature used by the activity-aware watchdog so
     * healthy silent dpkg extraction/configuration is never falsely killed.
     */
    private fun quickRootfsActivityStamp(): Long {
        val dpkgStatus = File(rootfsDir, "var/lib/dpkg/status")
        val dpkgUpdates = File(rootfsDir, "var/lib/dpkg/updates")
        val aptArchives = File(rootfsDir, "var/cache/apt/archives")
        val m1 = if (dpkgStatus.exists()) dpkgStatus.lastModified() xor dpkgStatus.length() else 0L
        val m2 = runCatching { dpkgUpdates.listFiles()?.size?.toLong() ?: 0L }.getOrDefault(0L)
        val m3 = runCatching { aptArchives.listFiles()?.sumOf { it.length() } ?: 0L }.getOrDefault(0L)
        return m1 xor (m2 shl 16) xor m3
    }

    fun cancelProcess(proc: Process?) {
        if (proc == null) return
        runCatching {
            if (proc.isAlive) proc.destroy()
            var waited = 0
            while (proc.isAlive && waited < 1_000) {
                Thread.sleep(50L)
                waited += 50
            }
            if (proc.isAlive) proc.destroyForcibly()
        }
    }

    /**
     * Kills a spawned PRoot process and its full descendant tree. When [runMarker] is
     * present in the root argv/env, /proc is scanned for that exact run marker so child
     * processes inside PRoot (npm/node/uvx) are also terminated even if reparented.
     */
    fun killProcessTree(proc: Process?, runMarker: String? = null) {
        val myPid = android.os.Process.myPid()
        val myUid = android.os.Process.myUid()
        val pidsToKill = linkedSetOf<Int>()
        if (!runMarker.isNullOrBlank()) runCatching {
            val procDir = File("/proc")
            val entries = procDir.listFiles() ?: emptyArray()
            val ppidByPid = mutableMapOf<Int, Int>()
            val roots = mutableSetOf<Int>()
            for (entry in entries) {
                val pid = entry.name.toIntOrNull() ?: continue
                if (pid <= 1 || pid == myPid) continue
                val statusFile = File(entry, "status")
                if (!statusFile.canRead()) continue
                val uidLine = runCatching {
                    statusFile.useLines { lines -> lines.firstOrNull { it.startsWith("Uid:") } }
                }.getOrNull() ?: continue
                val uid = uidLine.removePrefix("Uid:").trim().split(Regex("\\s+")).firstOrNull()?.toIntOrNull()
                if (uid != myUid) continue
                val stat = runCatching { File(entry, "stat").readText() }.getOrNull()
                if (!stat.isNullOrBlank()) {
                    val rparen = stat.lastIndexOf(')')
                    if (rparen >= 0) {
                        val rest = stat.substring(rparen + 2).trim().split(Regex("\\s+"))
                        val ppid = rest.getOrNull(1)?.toIntOrNull()
                        if (ppid != null && ppid > 0) ppidByPid[pid] = ppid
                    }
                }
                if (!runMarker.isNullOrBlank()) {
                    val cmdline = runCatching { File(entry, "cmdline").readBytes().toString(Charsets.UTF_8) }.getOrDefault("")
                    val environ = runCatching { File(entry, "environ").readBytes().toString(Charsets.UTF_8) }.getOrDefault("")
                    if (cmdline.contains(runMarker) || environ.contains(runMarker)) roots.add(pid)
                }
            }
            val childrenByParent = mutableMapOf<Int, MutableList<Int>>()
            ppidByPid.forEach { (pid, ppid) ->
                childrenByParent.getOrPut(ppid) { mutableListOf() }.add(pid)
            }
            val queue = ArrayDeque<Int>()
            queue.addAll(roots)
            val seen = mutableSetOf<Int>()
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                if (!seen.add(cur)) continue
                pidsToKill.add(cur)
                childrenByParent[cur]?.forEach { child -> if (child !in seen) queue.add(child) }
            }
        }
        if (pidsToKill.isNotEmpty()) {
            pidsToKill.forEach { pid ->
                runCatching { Os.kill(pid, android.system.OsConstants.SIGTERM) }
            }
            var waited = 0
            while (waited < 400 && pidsToKill.any { File("/proc/$it").exists() }) {
                runCatching { Thread.sleep(50L) }
                waited += 50
            }
            pidsToKill.forEach { pid ->
                if (File("/proc/$pid").exists()) {
                    runCatching { Os.kill(pid, android.system.OsConstants.SIGKILL) }
                }
            }
        }
        if (proc != null) {
            runCatching {
                if (proc.isAlive) proc.destroy()
                var waited = 0
                while (proc.isAlive && waited < 600) {
                    Thread.sleep(50L)
                    waited += 50
                }
                if (proc.isAlive) proc.destroyForcibly()
            }
        }
    }

    /**
     * Runs a shell command inside PRoot with a per-command inactivity watchdog.
     * When [activityAware] is true, every 15s the watchdog also checks /var/lib/dpkg/status
     * mtime and apt/dpkg directory activity; if mutating, it resets the idle timer instead
     * of falsely killing a healthy install.
     */
    fun runGuestCommand(
        shellCommand: String,
        guestCwd: String = "/root/workspace",
        extraEnv: Map<String, String> = emptyMap(),
        inactivityTimeoutMs: Long = 90_000L,
        activityAware: Boolean = false,
        cancelSignal: AtomicBoolean? = null,
        onProcessStarted: ((Process) -> Unit)? = null,
        onActivityHeartbeat: ((String) -> Unit)? = null,
        onLine: ((String) -> Unit)? = null
    ): Pair<Int, String> {
        if (cancelSignal?.get() == true) {
            return -130 to "Cancelled by user"
        }
        val shellBin = if (File(rootfsDir, "bin/bash").exists()) "/bin/bash" else "/bin/sh"
        val shellFlag = if (shellBin.endsWith("bash")) "-lc" else "-c"
        val pb = buildProcessBuilder(
            guestCommand = listOf(shellBin, shellFlag, shellCommand),
            guestCwd = guestCwd,
            extraEnv = extraEnv,
            mergeStderr = true
        )
        val proc = pb.start()
        activeCommandProcess = proc
        onProcessStarted?.invoke(proc)
        if (cancelSignal?.get() == true) {
            cancelProcess(proc)
            if (activeCommandProcess === proc) activeCommandProcess = null
            return -130 to "Cancelled by user"
        }
        val sb = StringBuilder()
        val lastActivityMs = AtomicLong(System.currentTimeMillis())
        val lastStamp = AtomicLong(if (activityAware) quickRootfsActivityStamp() else 0L)
        val timedOut = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        val finished = AtomicBoolean(false)

        val watchdog = Thread {
            var ticks = 0
            while (!finished.get()) {
                try {
                    Thread.sleep(250L)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                if (cancelSignal?.get() == true && !finished.get()) {
                    cancelled.set(true)
                    cancelProcess(proc)
                    return@Thread
                }
                ticks++
                if (activityAware && !finished.get() && ticks % 60 == 0) {
                    val currentStamp = quickRootfsActivityStamp()
                    if (currentStamp != lastStamp.get()) {
                        lastStamp.set(currentStamp)
                        lastActivityMs.set(System.currentTimeMillis())
                        onActivityHeartbeat?.invoke("Configuring packages...")
                    }
                }
                if (!finished.get() && System.currentTimeMillis() - lastActivityMs.get() > inactivityTimeoutMs) {
                    timedOut.set(true)
                    cancelProcess(proc)
                    return@Thread
                }
            }
        }.apply {
            isDaemon = true
            name = "codegram-proot-watchdog"
            start()
        }

        try {
            proc.inputStream.bufferedReader().use { reader ->
                var line = reader.readLine()
                while (line != null) {
                    if (cancelSignal?.get() == true) {
                        cancelled.set(true)
                        cancelProcess(proc)
                        break
                    }
                    lastActivityMs.set(System.currentTimeMillis())
                    sb.appendLine(line)
                    onLine?.invoke(line)
                    line = reader.readLine()
                }
            }
            val code = proc.waitFor()
            if (cancelled.get() || cancelSignal?.get() == true) {
                return -130 to "Cancelled by user"
            }
            if (timedOut.get()) {
                return -124 to "Timed out after ${inactivityTimeoutMs / 1000}s with no output. Tap Retry to resume."
            }
            return code to sb.toString().trim()
        } catch (e: Exception) {
            if (cancelled.get() || cancelSignal?.get() == true) {
                return -130 to "Cancelled by user"
            }
            if (timedOut.get()) {
                return -124 to "Timed out after ${inactivityTimeoutMs / 1000}s with no output. Tap Retry to resume."
            }
            return -1 to (e.message ?: "PRoot command failed")
        } finally {
            finished.set(true)
            watchdog.interrupt()
            if (activeCommandProcess === proc) {
                activeCommandProcess = null
            }
        }
    }
}
