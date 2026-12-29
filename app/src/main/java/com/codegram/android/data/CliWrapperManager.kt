package com.codegram.android.data

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * Creates executable `/usr/local/bin/<cli>` shims for CLIs installed into CodeGram's
 * isolated runtime directories, npm/npx caches, or `/root/.local/bin`.
 *
 * Safety invariants:
 *  - Never overwrites a non-CodeGram binary or symlink already in `/usr/local/bin`.
 *  - Only writes regular files carrying [WRAPPER_MARKER].
 *  - Idempotent: unchanged shims are left untouched; stale managed shims are refreshed.
 *  - Pure filesystem work, zero network, zero listening ports.
 */
object CliWrapperManager {
    const val WRAPPER_MARKER = "# codegram-cli-wrapper"
    const val USR_LOCAL_BIN_GUEST = "/usr/local/bin"
    private const val LOCAL_BIN_GUEST = "/root/.local/bin"
    private const val RUNTIMES_ROOT_GUEST = "/root/.codegram/runtimes"
    private const val NPX_CACHE_GUEST = "/root/.npm/_npx"

    private val SAFE_NAME_RE = Regex("^[A-Za-z0-9][A-Za-z0-9._+-]{0,63}$")
    private val RESERVED_NAMES = setOf(
        "node", "npm", "npx", "python", "python3", "pip", "pip3",
        "git", "rg", "sh", "bash", "env", "ls", "cat", "rm", "cp", "mv",
        "chmod", "chown", "mkdir", "ln", "sed", "awk", "grep", "find",
        "curl", "wget", "tar", "gzip", "unzip", "ssh", "scp"
    )

    data class WrapperResult(
        val name: String,
        val targetGuestPath: String,
        val created: Boolean,
        val updated: Boolean
    )

    private data class Candidate(
        val name: String,
        val guestPath: String,
        val source: String
    )

    private data class ResolvedTarget(
        val guestPath: String,
        val useNode: Boolean
    )

    fun refresh(rootfsDir: File): List<WrapperResult> {
        if (!rootfsDir.isDirectory) return emptyList()
        val usrLocalBin = File(rootfsDir, USR_LOCAL_BIN_GUEST.removePrefix("/")).apply { mkdirs() }
        val candidates = linkedMapOf<String, Candidate>()

        fun addCandidate(name: String, guestPath: String, source: String) {
            if (!isSafeName(name) || name in RESERVED_NAMES) return
            if (!isAllowedTarget(guestPath)) return
            if (name !in candidates) {
                candidates[name] = Candidate(name, guestPath, source)
            }
        }

        // 1. User/global package-manager binaries (npm prefix, uv tool, pipx, curl installers).
        val localBin = File(rootfsDir, LOCAL_BIN_GUEST.removePrefix("/"))
        localBin.listFiles().orEmpty()
            .sortedBy { it.name }
            .forEach { f ->
                if (isExecutableOrSymlink(f)) {
                    addCandidate(f.name, "$LOCAL_BIN_GUEST/${f.name}", "local-bin")
                }
            }

        // 2. Isolated runtime package bins and direct runtime executables.
        val runtimes = File(rootfsDir, RUNTIMES_ROOT_GUEST.removePrefix("/"))
        runtimes.listFiles().orEmpty()
            .filter { it.isDirectory }
            .sortedBy { it.name }
            .forEach { rt ->
                val pkgBin = File(rt, "node_modules/.bin")
                pkgBin.listFiles().orEmpty()
                    .sortedBy { it.name }
                    .forEach { f ->
                        if (isExecutableOrSymlink(f)) {
                            addCandidate(
                                f.name,
                                "$RUNTIMES_ROOT_GUEST/${rt.name}/node_modules/.bin/${f.name}",
                                "runtime-pkg-bin"
                            )
                        }
                    }

                // Direct runtime executables such as /root/.codegram/runtimes/uv/uvx.
                rt.listFiles().orEmpty()
                    .filter { it.isFile && it.canExecute() && !it.name.startsWith(".") }
                    .sortedBy { it.name }
                    .forEach { f ->
                        addCandidate(f.name, "$RUNTIMES_ROOT_GUEST/${rt.name}/${f.name}", "runtime-root")
                    }

                // Runtime bin dirs: expose non-core CLIs, never shadow system node/npm/npx.
                val rtBin = File(rt, "bin")
                rtBin.listFiles().orEmpty()
                    .sortedBy { it.name }
                    .forEach { f ->
                        if (f.name !in setOf("node", "npm", "npx") && isExecutableOrSymlink(f)) {
                            addCandidate(f.name, "$RUNTIMES_ROOT_GUEST/${rt.name}/bin/${f.name}", "runtime-bin")
                        }
                    }
            }

        // 3. npx cache entries, newest first so the most recently used version wins.
        val npxCache = File(rootfsDir, NPX_CACHE_GUEST.removePrefix("/"))
        npxCache.listFiles().orEmpty()
            .filter { it.isDirectory }
            .sortedByDescending { it.lastModified() }
            .take(50)
            .forEach { hashDir ->
                val binDir = File(hashDir, "node_modules/.bin")
                binDir.listFiles().orEmpty()
                    .sortedBy { it.name }
                    .forEach { f ->
                        if (isExecutableOrSymlink(f)) {
                            addCandidate(
                                f.name,
                                "$NPX_CACHE_GUEST/${hashDir.name}/node_modules/.bin/${f.name}",
                                "npx-cache"
                            )
                        }
                    }
            }

        val results = mutableListOf<WrapperResult>()
        for (candidate in candidates.values) {
            val resolved = resolveTarget(rootfsDir, candidate.guestPath) ?: continue
            val script = buildWrapperScript(resolved.guestPath, resolved.useNode)
            val wrapper = File(usrLocalBin, candidate.name)
            val outcome = writeManagedWrapper(wrapper, script) ?: continue
            results += WrapperResult(
                name = candidate.name,
                targetGuestPath = resolved.guestPath,
                created = outcome.first,
                updated = outcome.second
            )
        }
        return results
    }

    fun buildWrapperScript(targetGuestPath: String, useNode: Boolean = false): String {
        val quoted = shellQuote(targetGuestPath)
        val command = if (useNode) "exec node $quoted \"\$@\"" else "exec $quoted \"\$@\""
        return "#!/bin/sh\n$WRAPPER_MARKER\n$command\n"
    }

    /**
     * Writes [content] to [wrapper] if absent or already CodeGram-managed.
     * Returns Pair(created, updated) or null when a foreign binary/symlink exists.
     */
    fun writeManagedWrapper(wrapper: File, content: String): Pair<Boolean, Boolean>? {
        if (Files.isSymbolicLink(wrapper.toPath())) return null
        if (wrapper.exists() && !wrapper.isFile) return null
        if (wrapper.isFile) {
            val existing = runCatching { wrapper.readText(Charsets.UTF_8) }.getOrNull() ?: return null
            if (!existing.contains(WRAPPER_MARKER)) return null
            if (existing == content) {
                ensureExecutable(wrapper)
                return false to false
            }
            writeExecutableFile(wrapper, content)
            return false to true
        }
        writeExecutableFile(wrapper, content)
        return true to false
    }

    fun writeExecutableFile(file: File, content: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.codegram.tmp.${System.nanoTime()}")
        try {
            tmp.writeText(content, Charsets.UTF_8)
            ensureExecutable(tmp)
            val moved = runCatching {
                Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            }.isSuccess
            if (!moved) {
                val movedFallback = runCatching {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }.isSuccess
                if (!movedFallback) {
                    file.writeText(content, Charsets.UTF_8)
                }
            }
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
        ensureExecutable(file)
    }

    fun ensureExecutable(file: File) {
        val posix = runCatching {
            Files.setPosixFilePermissions(
                file.toPath(),
                PosixFilePermissions.fromString("rwxr-xr-x")
            )
        }.isSuccess
        if (!posix) {
            file.setReadable(true, false)
            file.setWritable(true, false)
            file.setExecutable(true, false)
        }
    }

    private fun resolveTarget(rootfsDir: File, guestPath: String): ResolvedTarget? {
        val hostFile = File(rootfsDir, guestPath.removePrefix("/"))
        if (!hostFile.exists()) return null
        val rootCanonical = runCatching { rootfsDir.canonicalPath }.getOrDefault(rootfsDir.absolutePath)
        val canonical = runCatching { hostFile.canonicalFile }.getOrNull() ?: return null
        val canonicalPath = canonical.path
        if (canonicalPath != rootCanonical && !canonicalPath.startsWith(rootCanonical + File.separator)) {
            return null
        }
        if (!canonical.isFile) return null
        val relative = canonicalPath.removePrefix(rootCanonical).removePrefix(File.separator)
        val canonicalGuest = "/" + relative.replace('\\', '/')
        if (canonicalGuest.startsWith("$USR_LOCAL_BIN_GUEST/")) return null
        if (!isAllowedTarget(canonicalGuest)) return null

        val useNode = isNodeScript(canonical)
        if (!useNode && !canonical.canExecute()) return null
        return ResolvedTarget(canonicalGuest, useNode)
    }

    private fun isNodeScript(file: File): Boolean {
        val lower = file.name.lowercase()
        if (lower.endsWith(".js") || lower.endsWith(".mjs") || lower.endsWith(".cjs")) return true
        return runCatching {
            file.inputStream().use { input ->
                val buf = ByteArray(160)
                val n = input.read(buf)
                if (n <= 0) return@use false
                val firstLine = String(buf, 0, n, Charsets.UTF_8).lineSequence().firstOrNull().orEmpty()
                firstLine.startsWith("#!") && firstLine.contains("node")
            }
        }.getOrDefault(false)
    }

    private fun isExecutableOrSymlink(file: File): Boolean {
        if (Files.isSymbolicLink(file.toPath())) {
            return runCatching { file.canonicalFile.isFile }.getOrDefault(false)
        }
        return file.isFile && file.canExecute()
    }

    private fun isSafeName(name: String): Boolean =
        SAFE_NAME_RE.matches(name) && name != "." && name != ".."

    private fun isAllowedTarget(guestPath: String): Boolean {
        if (!guestPath.startsWith("/")) return false
        if (guestPath.contains("..") || guestPath.contains('\n') || guestPath.contains('\r') || guestPath.contains('\u0000')) {
            return false
        }
        return guestPath.startsWith("/root/.local/") ||
            guestPath.startsWith("$RUNTIMES_ROOT_GUEST/") ||
            guestPath.startsWith("$NPX_CACHE_GUEST/")
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"
}
