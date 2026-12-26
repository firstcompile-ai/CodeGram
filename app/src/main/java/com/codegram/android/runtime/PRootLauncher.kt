package com.codegram.android.runtime

import android.content.Context
import android.system.Os
import java.io.File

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
        return runtimeRoot.walkTopDown()
            .filter { it.isFile && !isSymlink(it) }
            .sumOf { it.length() }
    }

    fun runGuestCommand(
        shellCommand: String,
        guestCwd: String = "/root/workspace",
        extraEnv: Map<String, String> = emptyMap(),
        onLine: ((String) -> Unit)? = null
    ): Pair<Int, String> {
        val pb = buildProcessBuilder(
            guestCommand = listOf("/bin/bash", "-lc", shellCommand),
            guestCwd = guestCwd,
            extraEnv = extraEnv,
            mergeStderr = true
        )
        val proc = pb.start()
        val sb = StringBuilder()
        proc.inputStream.bufferedReader().use { reader ->
            var line = reader.readLine()
            while (line != null) {
                sb.appendLine(line)
                onLine?.invoke(line)
                line = reader.readLine()
            }
        }
        val code = proc.waitFor()
        return code to sb.toString().trim()
    }
}
