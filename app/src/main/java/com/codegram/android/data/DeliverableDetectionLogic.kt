package com.codegram.android.data

import java.io.File
import java.util.Locale

data class DeliverableFileStamp(
    val relativePath: String,
    val sizeBytes: Long,
    val modifiedMs: Long
)

/**
 * Real deliverable detection based strictly on disk state and actual tool calls.
 *
 * - Never guesses deliverables from user prompt keywords or assistant prose.
 * - Snapshots the project workspace before a turn and diffs it afterward.
 * - Ignores VCS/build/dependency/cache/temp noise.
 * - Probes exact extension and MIME type from the real file on disk.
 */
object DeliverableDetectionLogic {
    val DOC_EXTENSIONS = setOf("pdf", "md", "txt", "html", "htm", "json", "csv", "zip", "apk")
    val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif")
    val SUPPORTED_EXTENSIONS = DOC_EXTENSIONS + IMAGE_EXTENSIONS

    private const val GENERATED_IMAGES_GUEST_PREFIX = "/root/.codegram_generated_images/"
    private const val MAX_SCAN_DEPTH = 10
    private const val MAX_SCAN_FILES = 4000

    private val IGNORED_DIR_NAMES = setOf(
        ".git",
        "build",
        ".gradle",
        "node_modules",
        ".cache",
        "cache",
        "caches",
        "__pycache__",
        ".codegram_shadow",
        ".codegram_uploads",
        ".idea",
        ".kotlin",
        "tmp",
        ".tmp",
        "temp",
        ".temp",
        ".pytest_cache",
        ".mypy_cache",
        ".ruff_cache",
        ".npm",
        ".yarn",
        ".next",
        ".nuxt",
        ".dart_tool",
        ".terraform",
        "coverage",
        ".coverage"
    )

    private val IGNORED_FILE_SUFFIXES = listOf(
        ".tmp",
        ".temp",
        ".log",
        ".lock",
        ".swp",
        ".swo",
        ".part",
        ".crdownload",
        "~"
    )

    private val IGNORED_FILE_NAMES = setOf(".ds_store", "thumbs.db", "desktop.ini")
    private val TEMP_FILE_NAME_RE = Regex("(?i)^(tmp|temp)([._-].*)?$")
    private val DELIVERABLE_TOKEN_RE = Regex(
        "(?i)(?<![A-Za-z0-9_.-])((?:file://)?(?:/|\\./)?[A-Za-z0-9_./\\-]*\\.(?:pdf|md|txt|html|htm|json|csv|zip|apk|png|jpg|jpeg|webp|gif))(?![A-Za-z0-9_])"
    )

    fun extensionOf(fileName: String): String =
        fileName.substringAfterLast('/').substringAfterLast('.', "").lowercase(Locale.US)

    fun isSupportedDeliverableName(fileName: String): Boolean =
        extensionOf(fileName) in SUPPORTED_EXTENSIONS

    fun isImageFileName(fileName: String): Boolean =
        extensionOf(fileName) in IMAGE_EXTENSIONS

    fun hasTraversal(path: String): Boolean =
        path.replace('\\', '/').split('/').any { it == ".." }

    fun normalizeRelativePath(relativePath: String): String =
        relativePath.replace('\\', '/')
            .split('/')
            .filter { it.isNotEmpty() && it != "." }
            .joinToString("/")

    private fun isIgnoredDirectoryName(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower in IGNORED_DIR_NAMES || lower.startsWith(".") || lower.endsWith(".cache")
    }

    /**
     * True for VCS, build output, dependency folders, caches, hidden metadata and temp files.
     * `/root/.codegram_generated_images/...` is explicitly allowed because it holds real
     * generated image files copied by the runtime.
     */
    fun isIgnoredPath(rawPath: String): Boolean {
        val norm = rawPath.replace('\\', '/').trim()
        if (norm.isBlank()) return true
        if (norm.startsWith(GENERATED_IMAGES_GUEST_PREFIX)) return false
        val parts = norm.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty()) return true
        for (i in 0 until parts.lastIndex) {
            val seg = parts[i].lowercase(Locale.US)
            if (seg in IGNORED_DIR_NAMES || seg.startsWith(".") || seg.endsWith(".cache")) return true
        }
        val name = parts.last().lowercase(Locale.US)
        if (name in IGNORED_FILE_NAMES || name.startsWith(".")) return true
        if (com.codegram.android.runtime.AndroidBuildHelper.isJunkApkArtifact(name)) return true
        if (TEMP_FILE_NAME_RE.matches(name)) return true
        return IGNORED_FILE_SUFFIXES.any { name.endsWith(it) }
    }

    fun resolveHostWorkspaceDir(guestWorkspace: String, rootfsDir: File, workspaceDir: File): File? {
        val clean = guestWorkspace.trim()
            .removePrefix("file://")
            .substringBefore('?')
            .substringBefore('#')
            .trimEnd('/')
        if (clean.isEmpty() || hasTraversal(clean)) return null
        return when {
            clean == "/root" -> rootfsDir
            clean == "/root/workspace" -> workspaceDir
            clean.startsWith("/root/workspace/") -> File(workspaceDir, clean.removePrefix("/root/workspace/"))
            clean.startsWith("/root/") -> File(rootfsDir, clean.removePrefix("/"))
            else -> null
        }
    }

    fun guestPathForRelative(guestWorkspace: String, relativePath: String): String {
        val base = guestWorkspace.trim().removePrefix("file://").trimEnd('/')
        val rel = normalizeRelativePath(relativePath)
        return when {
            rel.isEmpty() -> base
            base.isEmpty() -> "/$rel"
            else -> "$base/$rel"
        }
    }

    private fun scanDirectory(
        root: File,
        dir: File,
        canonicalRootPath: String,
        depth: Int,
        out: MutableMap<String, DeliverableFileStamp>,
        counter: IntArray
    ) {
        if (depth > MAX_SCAN_DEPTH || counter[0] >= MAX_SCAN_FILES) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (counter[0] >= MAX_SCAN_FILES) return
            val name = child.name
            if (child.isDirectory) {
                if (isIgnoredDirectoryName(name)) continue
                val canonical = runCatching { child.canonicalPath }.getOrNull() ?: continue
                if (canonical != canonicalRootPath && !canonical.startsWith(canonicalRootPath + File.separator)) continue
                scanDirectory(root, child, canonicalRootPath, depth + 1, out, counter)
            } else if (child.isFile) {
                if (!isSupportedDeliverableName(name)) continue
                val rel = runCatching { child.relativeTo(root).invariantSeparatorsPath }.getOrNull() ?: continue
                val normalized = normalizeRelativePath(rel)
                if (normalized.isEmpty() || isIgnoredPath(normalized)) continue
                out[normalized] = DeliverableFileStamp(
                    relativePath = normalized,
                    sizeBytes = child.length(),
                    modifiedMs = child.lastModified()
                )
                counter[0]++
            }
        }
    }

    fun snapshotDirectory(root: File?): Map<String, DeliverableFileStamp> {
        if (root == null || !root.isDirectory) return emptyMap()
        val canonicalRootPath = runCatching { root.canonicalPath }.getOrNull() ?: return emptyMap()
        val out = linkedMapOf<String, DeliverableFileStamp>()
        scanDirectory(root, root, canonicalRootPath, 0, out, intArrayOf(0))
        return out
    }

    /**
     * Returns real deliverable files that were newly created or modified between [before]
     * and the current disk state. Change detection is purely snapshot-based, so shell
     * commands that write real files are detected even if they preserve old mtimes.
     */
    fun detectChangedFiles(
        before: Map<String, DeliverableFileStamp>,
        root: File?
    ): List<File> {
        if (root == null || !root.isDirectory) return emptyList()
        val after = snapshotDirectory(root)
        val changed = mutableListOf<File>()
        for ((rel, stamp) in after) {
            val prev = before[rel]
            val modified = prev == null ||
                prev.sizeBytes != stamp.sizeBytes ||
                prev.modifiedMs != stamp.modifiedMs
            if (!modified) continue
            val file = File(root, rel)
            if (!file.isFile || file.length() <= 0L) continue
            changed += file
        }
        return changed.sortedBy { it.invariantSeparatorsPath }
    }

    fun isSuccessfulToolResult(ok: Boolean, status: StepStatus, exitCode: Int?): Boolean =
        ok && status == StepStatus.DONE && (exitCode == null || exitCode == 0)

    fun isWriteOrImageTool(toolName: String, kind: String, summary: String = ""): Boolean {
        val name = toolName.trim().lowercase(Locale.US)
        val k = kind.trim().lowercase(Locale.US)
        val text = "$name $summary".lowercase(Locale.US)
        if (k in setOf("edit", "write")) return true
        if (name in setOf(
                "write_file", "write_to_file", "edit_file", "replace_file_content",
                "multi_replace_file_content", "sed_file", "notebook_edit"
            )
        ) return true
        return text.contains("generate_image") ||
            text.contains("create_image") ||
            text.contains("image_gen") ||
            text.contains("imagen") ||
            text.contains("draw_image") ||
            text.contains("render_image")
    }

    /**
     * Extracts explicit deliverable paths/names from a real tool call detail/summary/command.
     * Relative paths are resolved against [guestWorkspace].
     */
    fun extractCandidateGuestPaths(text: String, guestWorkspace: String): List<String> {
        if (text.isBlank()) return emptyList()
        val base = guestWorkspace.trim().removePrefix("file://").trimEnd('/')
        val out = linkedSetOf<String>()
        for (match in DELIVERABLE_TOKEN_RE.findAll(text)) {
            var token = match.groupValues[1].trim().trim('"', '\'', '`', ',', ';', ':', ')', ']', '}')
            if (token.isBlank()) continue
            if (token.startsWith("http://", ignoreCase = true) || token.startsWith("https://", ignoreCase = true)) continue
            if (token.startsWith("file://")) token = token.removePrefix("file://")
            if (token.isBlank() || hasTraversal(token)) continue
            val guest = when {
                token.startsWith("/") -> token
                base.isNotEmpty() -> "$base/$token"
                else -> "/$token"
            }
            if (!isSupportedDeliverableName(guest)) continue
            if (isIgnoredPath(guest)) continue
            out += guest
        }
        return out.toList()
    }

    fun extractDeliverableFileNames(text: String): List<String> =
        extractCandidateGuestPaths(text, "").map { it.substringAfterLast('/') }.filter { it.isNotBlank() }

    fun mimeTypeForExtension(extension: String): String = when (extension.lowercase(Locale.US)) {
        "pdf" -> "application/pdf"
        "md", "markdown" -> "text/markdown"
        "txt" -> "text/plain"
        "html", "htm" -> "text/html"
        "json" -> "application/json"
        "csv" -> "text/csv"
        "zip" -> "application/zip"
        "apk" -> "application/vnd.android.package-archive"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "application/octet-stream"
    }

    private fun sniffMime(header: ByteArray, extension: String): String? {
        if (header.size >= 5) {
            val ascii = String(header, Charsets.ISO_8859_1)
            if (ascii.startsWith("%PDF-")) return "application/pdf"
            if (ascii.startsWith("GIF87a") || ascii.startsWith("GIF89a")) return "image/gif"
            if (header.size >= 12 && ascii.startsWith("RIFF") && ascii.substring(8, 12) == "WEBP") {
                return "image/webp"
            }
        }
        if (header.size >= 8 &&
            header[0] == 0x89.toByte() &&
            header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() &&
            header[3] == 0x47.toByte() &&
            header[4] == 0x0D.toByte() &&
            header[5] == 0x0A.toByte() &&
            header[6] == 0x1A.toByte() &&
            header[7] == 0x0A.toByte()
        ) {
            return "image/png"
        }
        if (header.size >= 3 &&
            header[0] == 0xFF.toByte() &&
            header[1] == 0xD8.toByte() &&
            header[2] == 0xFF.toByte()
        ) {
            return "image/jpeg"
        }
        if (header.size >= 4 &&
            header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            (header[2] == 0x03.toByte() || header[2] == 0x05.toByte() || header[2] == 0x07.toByte())
        ) {
            return if (extension == "apk") "application/vnd.android.package-archive" else "application/zip"
        }
        if (header.isNotEmpty()) {
            val leading = String(header, Charsets.UTF_8)
                .removePrefix("\uFEFF")
                .trimStart()
                .lowercase(Locale.US)
            if (leading.startsWith("<!doctype html") || leading.startsWith("<html")) {
                return "text/html"
            }
        }
        return null
    }

    /** Reads the exact MIME type from the real file bytes first, then extension fallback. */
    fun probeMimeType(file: File): String {
        val ext = extensionOf(file.name)
        val sniffed = runCatching {
            if (!file.isFile || file.length() <= 0L) return@runCatching null
            val header = ByteArray(16)
            val read = file.inputStream().use { it.read(header) }
            if (read > 0) sniffMime(header.copyOf(read), ext) else null
        }.getOrNull()
        if (!sniffed.isNullOrBlank()) return sniffed
        return mimeTypeForExtension(ext)
    }

    fun badgeForFileName(fileName: String, mimeType: String = ""): String {
        val ext = extensionOf(fileName)
        val mime = mimeType.lowercase(Locale.US)
        return when {
            mime.startsWith("image/") || ext in IMAGE_EXTENSIONS -> "IMG"
            mime == "application/pdf" || ext == "pdf" -> "PDF"
            mime == "text/html" || ext == "html" || ext == "htm" -> "HTML"
            mime == "text/markdown" || ext == "md" -> "MD"
            mime == "text/plain" || ext == "txt" -> "TXT"
            ext == "json" -> "JSON"
            ext == "csv" -> "CSV"
            ext == "zip" -> "ZIP"
            ext == "apk" -> "APK"
            else -> ext.uppercase(Locale.US).ifBlank { "FILE" }
        }
    }

    fun badgeForFile(file: File): String =
        badgeForFileName(file.name, probeMimeType(file))
}
