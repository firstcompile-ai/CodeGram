package com.codegram.android.workspace

import com.codegram.android.runtime.PRootLauncher
import java.io.File

data class WorkspaceFileEntry(
    val name: String,
    val guestPath: String,
    val hostPath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val lastModified: Long = 0L
) {
    val extension: String
        get() = if (isDirectory) "" else name.substringAfterLast('.', "").lowercase()

    fun formattedSize(): String {
        if (isDirectory) return ""
        return when {
            sizeBytes < 1024L -> "$sizeBytes B"
            sizeBytes < 1024L * 1024L -> "${sizeBytes / 1024L} KB"
            else -> String.format(java.util.Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0))
        }
    }
}

data class RgSearchMatch(
    val relativePath: String,
    val guestPath: String,
    val lineNumber: Int,
    val snippet: String
)

/**
 * Bounded Undo/Redo history stack for the built-in monospace Code Editor.
 */
class EditorUndoRedoStack(private val maxDepth: Int = 60) {
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var current: String = ""

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun reset(initialText: String) {
        undoStack.clear()
        redoStack.clear()
        current = initialText
    }

    fun record(nextText: String) {
        if (nextText == current) return
        undoStack.addLast(current)
        while (undoStack.size > maxDepth) undoStack.removeFirst()
        redoStack.clear()
        current = nextText
    }

    fun undo(): String? {
        if (undoStack.isEmpty()) return null
        redoStack.addLast(current)
        current = undoStack.removeLast()
        return current
    }

    fun redo(): String? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(current)
        current = redoStack.removeLast()
        return current
    }
}

/**
 * Pure filesystem + ripgrep search helpers for CodeGram's Files Explorer & Code Editor.
 * Uses direct host File I/O for `/root/workspace` and `/sdcard`, with PRoot fallback for
 * guest-only paths like `/opt/...` or `/etc/...`.
 */
object WorkspaceFileManager {
    private val IGNORED_SEARCH_DIRS = setOf(
        ".git", ".gradle", ".codegram_shadow", "node_modules", "build", ".codegram_uploads"
    )
    private const val MAX_EDITABLE_BYTES = 512 * 1024 // 512 KB cap for smooth mobile editing

    fun shellQuote(raw: String): String = "'" + raw.replace("'", "'\"'\"'") + "'"

    fun parentGuestPath(guestPath: String): String {
        val clean = guestPath.trim().trimEnd('/')
        if (clean.isEmpty() || clean == "/") return "/"
        val idx = clean.lastIndexOf('/')
        return if (idx <= 0) "/" else clean.substring(0, idx)
    }

    fun joinGuestPath(dir: String, name: String): String {
        val base = dir.trimEnd('/')
        val cleanName = name.trim().trimStart('/')
        return if (base.isEmpty()) "/$cleanName" else "$base/$cleanName"
    }

    fun isSafeEntryName(name: String): Boolean {
        val clean = name.trim()
        return clean.isNotEmpty() &&
            clean != "." &&
            clean != ".." &&
            !clean.contains('/') &&
            !clean.contains('\\') &&
            !clean.contains('\u0000')
    }

    fun listHostDirectory(hostDir: File, guestDir: String): List<WorkspaceFileEntry> {
        if (!hostDir.isDirectory) return emptyList()
        val children = hostDir.listFiles() ?: return emptyList()
        return children
            .filter { it.name != ".codegram_shadow" }
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
            .map { file ->
                WorkspaceFileEntry(
                    name = file.name,
                    guestPath = joinGuestPath(guestDir, file.name),
                    hostPath = file.absolutePath,
                    isDirectory = file.isDirectory,
                    sizeBytes = if (file.isFile) file.length() else 0L,
                    lastModified = file.lastModified()
                )
            }
    }

    fun listDirectory(launcher: PRootLauncher, guestDir: String): Result<List<WorkspaceFileEntry>> {
        val cleanGuest = guestDir.trim().ifBlank { "/root/workspace" }
        val host = launcher.resolveHostFile(cleanGuest)
        if (host != null && host.isDirectory) {
            return Result.success(listHostDirectory(host, cleanGuest))
        }
        val cmd = "find ${shellQuote(cleanGuest)} -mindepth 1 -maxdepth 1 -printf '%y\\t%s\\t%T@\\t%f\\n' 2>/dev/null"
        val (code, out) = launcher.runGuestCommand(cmd, inactivityTimeoutMs = 15_000L)
        if (code != 0) {
            return Result.failure(IllegalStateException(out.ifBlank { "Cannot list directory: $cleanGuest" }))
        }
        val entries = out.lineSequence()
            .mapNotNull { line ->
                val parts = line.split('\t', limit = 4)
                if (parts.size < 4) return@mapNotNull null
                val name = parts[3].trim()
                if (name.isEmpty()) return@mapNotNull null
                val isDir = parts[0] == "d"
                val size = parts[1].toLongOrNull() ?: 0L
                val mtime = ((parts[2].toDoubleOrNull() ?: 0.0) * 1000.0).toLong()
                WorkspaceFileEntry(
                    name = name,
                    guestPath = joinGuestPath(cleanGuest, name),
                    hostPath = "",
                    isDirectory = isDir,
                    sizeBytes = if (isDir) 0L else size,
                    lastModified = mtime
                )
            }
            .sortedWith(compareByDescending<WorkspaceFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
            .toList()
        return Result.success(entries)
    }

    fun readFileContent(launcher: PRootLauncher, guestPath: String): Result<String> {
        val host = launcher.resolveHostFile(guestPath)
        if (host != null && host.isFile) {
            return runCatching {
                if (host.length() > MAX_EDITABLE_BYTES) {
                    host.inputStream().bufferedReader(Charsets.UTF_8).use { r ->
                        val buf = CharArray(MAX_EDITABLE_BYTES)
                        val n = r.read(buf)
                        if (n > 0) String(buf, 0, n) else ""
                    }
                } else {
                    host.readText(Charsets.UTF_8)
                }
            }
        }
        val (code, out) = launcher.runGuestCommand(
            shellCommand = "head -c $MAX_EDITABLE_BYTES ${shellQuote(guestPath)}",
            inactivityTimeoutMs = 15_000L
        )
        return if (code == 0) Result.success(out) else Result.failure(IllegalStateException(out.ifBlank { "Read failed" }))
    }

    fun writeFileContent(launcher: PRootLauncher, guestPath: String, content: String): Result<Unit> {
        val host = launcher.resolveHostFile(guestPath)
        if (host != null) {
            return runCatching {
                host.parentFile?.mkdirs()
                host.writeText(content, Charsets.UTF_8)
            }
        }
        val encoded = java.util.Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8))
        val (code, out) = launcher.runGuestCommand(
            shellCommand = "mkdir -p \"$(dirname ${shellQuote(guestPath)})\" && printf '%s' ${shellQuote(encoded)} | base64 -d > ${shellQuote(guestPath)}",
            inactivityTimeoutMs = 15_000L
        )
        return if (code == 0) Result.success(Unit) else Result.failure(IllegalStateException(out.ifBlank { "Save failed" }))
    }

    fun createFileHost(parentHostDir: File, name: String): Result<File> {
        if (!isSafeEntryName(name)) return Result.failure(IllegalArgumentException("Invalid file name"))
        return runCatching {
            val target = File(parentHostDir, name.trim())
            if (target.exists()) error("Already exists: ${target.name}")
            target.parentFile?.mkdirs()
            if (!target.createNewFile()) error("Could not create file")
            target
        }
    }

    fun createFolderHost(parentHostDir: File, name: String): Result<File> {
        if (!isSafeEntryName(name)) return Result.failure(IllegalArgumentException("Invalid folder name"))
        return runCatching {
            val target = File(parentHostDir, name.trim())
            if (target.exists()) error("Already exists: ${target.name}")
            if (!target.mkdirs()) error("Could not create folder")
            target
        }
    }

    fun renameHostEntry(target: File, newName: String): Result<File> {
        if (!isSafeEntryName(newName)) return Result.failure(IllegalArgumentException("Invalid name"))
        return runCatching {
            val parent = target.parentFile ?: error("No parent directory")
            val dest = File(parent, newName.trim())
            if (dest.exists()) error("Already exists: ${dest.name}")
            if (!target.renameTo(dest)) error("Rename failed")
            dest
        }
    }

    fun deleteHostEntry(target: File): Result<Unit> {
        return runCatching {
            if (!target.exists()) error("File not found")
            val ok = if (target.isDirectory) target.deleteRecursively() else target.delete()
            if (!ok) error("Delete failed")
        }
    }

    fun createFile(launcher: PRootLauncher, parentGuestDir: String, name: String): Result<String> {
        if (!isSafeEntryName(name)) return Result.failure(IllegalArgumentException("Invalid file name"))
        val guestPath = joinGuestPath(parentGuestDir, name.trim())
        val host = launcher.resolveHostFile(parentGuestDir)
        if (host != null) return createFileHost(host, name).map { guestPath }
        val (code, out) = launcher.runGuestCommand("touch ${shellQuote(guestPath)}", inactivityTimeoutMs = 10_000L)
        return if (code == 0) Result.success(guestPath) else Result.failure(IllegalStateException(out.ifBlank { "Create failed" }))
    }

    fun createFolder(launcher: PRootLauncher, parentGuestDir: String, name: String): Result<String> {
        if (!isSafeEntryName(name)) return Result.failure(IllegalArgumentException("Invalid folder name"))
        val guestPath = joinGuestPath(parentGuestDir, name.trim())
        val host = launcher.resolveHostFile(parentGuestDir)
        if (host != null) return createFolderHost(host, name).map { guestPath }
        val (code, out) = launcher.runGuestCommand("mkdir -p ${shellQuote(guestPath)}", inactivityTimeoutMs = 10_000L)
        return if (code == 0) Result.success(guestPath) else Result.failure(IllegalStateException(out.ifBlank { "Create folder failed" }))
    }

    fun renameEntry(launcher: PRootLauncher, guestPath: String, newName: String): Result<String> {
        if (!isSafeEntryName(newName)) return Result.failure(IllegalArgumentException("Invalid name"))
        val newGuest = joinGuestPath(parentGuestPath(guestPath), newName.trim())
        val host = launcher.resolveHostFile(guestPath)
        if (host != null) return renameHostEntry(host, newName).map { newGuest }
        val (code, out) = launcher.runGuestCommand(
            "mv ${shellQuote(guestPath)} ${shellQuote(newGuest)}",
            inactivityTimeoutMs = 10_000L
        )
        return if (code == 0) Result.success(newGuest) else Result.failure(IllegalStateException(out.ifBlank { "Rename failed" }))
    }

    fun deleteEntry(launcher: PRootLauncher, guestPath: String): Result<Unit> {
        val host = launcher.resolveHostFile(guestPath)
        if (host != null) return deleteHostEntry(host)
        val (code, out) = launcher.runGuestCommand("rm -rf ${shellQuote(guestPath)}", inactivityTimeoutMs = 10_000L)
        return if (code == 0) Result.success(Unit) else Result.failure(IllegalStateException(out.ifBlank { "Delete failed" }))
    }

    /** Parses `rg --line-number --no-heading --color=never` output lines into [RgSearchMatch]. */
    fun parseRgOutput(output: String, rootGuestDir: String, maxMatches: Int = 80): List<RgSearchMatch> {
        val matches = mutableListOf<RgSearchMatch>()
        for (rawLine in output.lineSequence()) {
            if (matches.size >= maxMatches) break
            val line = rawLine.trimEnd('\r')
            if (line.isBlank()) continue
            val firstColon = line.indexOf(':')
            if (firstColon <= 0) continue
            val secondColon = line.indexOf(':', firstColon + 1)
            if (secondColon <= firstColon + 1) continue
            val rel = line.substring(0, firstColon).removePrefix("./")
            val lineNum = line.substring(firstColon + 1, secondColon).toIntOrNull() ?: continue
            val snippet = line.substring(secondColon + 1).trim().take(160)
            matches += RgSearchMatch(
                relativePath = rel,
                guestPath = joinGuestPath(rootGuestDir, rel),
                lineNumber = lineNum.coerceAtLeast(1),
                snippet = snippet
            )
        }
        return matches
    }

    fun searchWithRg(launcher: PRootLauncher, rootGuestDir: String, query: String): List<RgSearchMatch> {
        val clean = query.trim()
        if (clean.isEmpty()) return emptyList()
        if (launcher.isRootfsReady()) {
            val cmd = "rg --line-number --no-heading --color=never --smart-case --fixed-strings --max-count 20 " +
                "--glob '!.git' --glob '!node_modules' --glob '!.gradle' --glob '!build' " +
                "${shellQuote(clean)} ."
            val (code, out) = launcher.runGuestCommand(
                shellCommand = cmd,
                guestCwd = rootGuestDir,
                inactivityTimeoutMs = 15_000L
            )
            if (code == 0 || (code == 1 && out.isBlank())) {
                return parseRgOutput(out, rootGuestDir)
            }
        }
        // Fast host fallback when PRoot rootfs isn't ready yet
        val hostRoot = launcher.resolveHostFile(rootGuestDir) ?: return emptyList()
        val matches = mutableListOf<RgSearchMatch>()
        val lowerQuery = clean.lowercase()
        runCatching {
            hostRoot.walkTopDown()
                .onEnter { d -> d.name !in IGNORED_SEARCH_DIRS }
                .filter { it.isFile && it.length() in 1..256_000L }
                .forEach { file ->
                    if (matches.size >= 80) return@forEach
                    val rel = file.relativeTo(hostRoot).path.replace('\\', '/')
                    runCatching {
                        file.useLines { lines ->
                            lines.forEachIndexed { idx, text ->
                                if (matches.size < 80 && text.lowercase().contains(lowerQuery)) {
                                    matches += RgSearchMatch(
                                        relativePath = rel,
                                        guestPath = joinGuestPath(rootGuestDir, rel),
                                        lineNumber = idx + 1,
                                        snippet = text.trim().take(160)
                                    )
                                }
                            }
                        }
                    }
                }
        }
        return matches
    }

    /** Finds local HTML entrypoints inside [hostDir] with `index.html` ranked first. */
    fun findHtmlPreviewCandidates(hostDir: File, guestRootDir: String): List<String> {
        if (!hostDir.isDirectory) return emptyList()
        val found = mutableListOf<String>()
        runCatching {
            hostDir.walkTopDown()
                .maxDepth(4)
                .onEnter { d -> d.name !in setOf(".git", "node_modules", ".gradle", ".codegram_shadow") }
                .filter { it.isFile && (it.name.endsWith(".html", true) || it.name.endsWith(".htm", true)) }
                .forEach { file ->
                    val rel = file.relativeTo(hostDir).path.replace('\\', '/')
                    found += joinGuestPath(guestRootDir, rel)
                }
        }
        return found.sortedWith(
            compareBy<String> { path ->
                val lower = path.lowercase()
                when {
                    lower.endsWith("/index.html") && lower.count { it == '/' } == guestRootDir.trimEnd('/').count { it == '/' } + 1 -> 0
                    lower.endsWith("/dist/index.html") -> 1
                    lower.endsWith("/public/index.html") -> 2
                    lower.endsWith("/build/index.html") -> 3
                    lower.endsWith("/index.html") -> 4
                    else -> 5
                }
            }.thenBy { it.lowercase() }
        ).take(25)
    }
}
