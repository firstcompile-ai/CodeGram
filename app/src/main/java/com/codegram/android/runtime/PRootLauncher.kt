package com.codegram.android.runtime

import android.content.Context
import android.system.Os
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class PRootLauncher(private val context: Context) {
    private val appContext = context.applicationContext
    val nativeLibDir: File = File(appContext.applicationInfo.nativeLibraryDir)
    val prootBinary: File = File(nativeLibDir, "libproot.so")
    val prootLoader: File = File(nativeLibDir, "libproot_loader.so")
    val tallocLib: File = File(nativeLibDir, "libtalloc.so")
    val shmemLib: File = File(nativeLibDir, "libandroid-shmem.so")

    val runtimeRoot: File = File(appContext.filesDir, "linux_runtime")
    val rootfsDir: File = File(runtimeRoot, "rootfs")
    val tmpDir: File = File(runtimeRoot, "tmp")
    val prootLibsDir: File = File(runtimeRoot, "proot_libs")
    val workspaceDir: File = File(appContext.filesDir, "workspace")
    val authVault = AuthVaultManager(appContext)

    fun areNativeBinariesReady(): Boolean {
        return prootBinary.exists() && prootBinary.canExecute() &&
            prootLoader.exists() && prootLoader.canExecute()
    }

    fun isRootfsReady(): Boolean {
        val sh = File(rootfsDir, "bin/sh")
        val bash = File(rootfsDir, "bin/bash")
        return rootfsDir.isDirectory && (sh.exists() || bash.exists())
    }

    fun ensureRuntimeLayout() {
        runtimeRoot.mkdirs()
        rootfsDir.mkdirs()
        tmpDir.mkdirs()
        workspaceDir.mkdirs()
        prootLibsDir.mkdirs()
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

    fun ensureResolvConf() {
        val etcDir = File(rootfsDir, "etc")
        if (!etcDir.exists()) etcDir.mkdirs()
        val resolv = File(etcDir, "resolv.conf")
        if (!resolv.exists() || resolv.length() == 0L) {
            resolv.writeText(
                "nameserver 1.1.1.1\nnameserver 8.8.8.8\nnameserver 9.9.9.9\n"
            )
        }
        val hosts = File(etcDir, "hosts")
        if (!hosts.exists() || hosts.length() == 0L) {
            hosts.writeText("127.0.0.1 localhost\n::1 localhost\n")
        }
    }

    fun ensureBridgeAssets() {
        val targetDir = File(rootfsDir, "opt/codegram")
        targetDir.mkdirs()
        val assets = listOf("pty_shell.py", "agent_stdio_runner.py")
        for (name in assets) {
            val outFile = File(targetDir, name)
            runCatching {
                appContext.assets.open("runtime/$name").use { input ->
                    outFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                outFile.setExecutable(true, false)
            }
        }
    }

    private fun ensureGuestMountStubs() {
        for (target in authVault.guestMountTargets()) {
            val rel = target.removePrefix("/")
            File(rootfsDir, rel).mkdirs()
        }
        File(rootfsDir, "root/workspace").mkdirs()
        File(rootfsDir, "root/.local/bin").mkdirs()
        File(rootfsDir, "tmp").mkdirs()
    }

    fun buildProcessBuilder(
        guestCommand: List<String>,
        guestCwd: String = "/root/workspace",
        extraEnv: Map<String, String> = emptyMap(),
        mergeStderr: Boolean = false
    ): ProcessBuilder {
        ensureRuntimeLayout()

        val cmd = mutableListOf(
            prootBinary.absolutePath,
            "--link2symlink",
            "-0",
            "-r", rootfsDir.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "${workspaceDir.absolutePath}:/root/workspace",
            "-b", "${tmpDir.absolutePath}:/dev/shm"
        )
        cmd.addAll(authVault.bindMountArgs())
        cmd += listOf("-w", guestCwd, "/usr/bin/env", "-i")
        cmd += listOf(
            "HOME=/root",
            "USER=root",
            "LOGNAME=root",
            "TERM=xterm-256color",
            "COLORTERM=truecolor",
            "LANG=C.UTF-8",
            "TMPDIR=/tmp",
            "DEBIAN_FRONTEND=noninteractive",
            "APT_LISTCHANGES_FRONTEND=none",
            "NEEDRESTART_MODE=a",
            "PATH=/root/.local/bin:/root/.opencode/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
        )
        for ((k, v) in extraEnv) {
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
     * Runs a shell command inside PRoot with a per-command inactivity watchdog.
     * If no stdout/stderr line arrives within [inactivityTimeoutMs], the child process
     * is terminated cleanly instead of hanging forever.
     */
    fun runGuestCommand(
        shellCommand: String,
        guestCwd: String = "/root/workspace",
        extraEnv: Map<String, String> = emptyMap(),
        inactivityTimeoutMs: Long = 90_000L,
        onLine: ((String) -> Unit)? = null
    ): Pair<Int, String> {
        val shellBin = if (File(rootfsDir, "bin/bash").exists()) "/bin/bash" else "/bin/sh"
        val shellFlag = if (shellBin.endsWith("bash")) "-lc" else "-c"
        val pb = buildProcessBuilder(
            guestCommand = listOf(shellBin, shellFlag, shellCommand),
            guestCwd = guestCwd,
            extraEnv = extraEnv,
            mergeStderr = true
        )
        val proc = pb.start()
        val sb = StringBuilder()
        val lastActivityMs = AtomicLong(System.currentTimeMillis())
        val timedOut = AtomicBoolean(false)
        val finished = AtomicBoolean(false)

        val watchdog = Thread {
            while (!finished.get()) {
                try {
                    Thread.sleep(1_000L)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                if (!finished.get() && System.currentTimeMillis() - lastActivityMs.get() > inactivityTimeoutMs) {
                    timedOut.set(true)
                    proc.destroy()
                    try {
                        Thread.sleep(1_500L)
                    } catch (_: InterruptedException) {
                        // ignore
                    }
                    if (proc.isAlive) proc.destroyForcibly()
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
                    lastActivityMs.set(System.currentTimeMillis())
                    sb.appendLine(line)
                    onLine?.invoke(line)
                    line = reader.readLine()
                }
            }
            val code = proc.waitFor()
            if (timedOut.get()) {
                return -124 to "Timed out after ${inactivityTimeoutMs / 1000}s with no output. Tap Retry to resume."
            }
            return code to sb.toString().trim()
        } catch (e: Exception) {
            if (timedOut.get()) {
                return -124 to "Timed out after ${inactivityTimeoutMs / 1000}s with no output. Tap Retry to resume."
            }
            return -1 to (e.message ?: "PRoot command failed")
        } finally {
            finished.set(true)
            watchdog.interrupt()
        }
    }
}
