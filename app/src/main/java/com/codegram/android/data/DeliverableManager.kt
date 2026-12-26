package com.codegram.android.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale

enum class DeliverableCategory(val subdir: String, val label: String) {
    APKS("apks", "APK"),
    PROMPTS("prompts", "Prompt"),
    DOCS("docs", "Document")
}

data class DeliverableFile(
    val id: String,
    val fileName: String,
    val guestPath: String,
    val hostPath: String,
    val sizeBytes: Long,
    val category: DeliverableCategory,
    val extension: String,
    val savedRelativePath: String,
    val isHtmlPreviewable: Boolean = false
)

/**
 * Multi-format real deliverable router, path extractor, deduplicator, and
 * organized `Downloads/CodeGram/{apks,prompts,docs}/` MediaStore saver.
 */
object DeliverableManager {
    const val ROOT_FOLDER = "CodeGram"

    private val SUPPORTED_EXTS = setOf("pdf", "md", "txt", "html", "htm", "json", "csv", "zip", "apk")

    private val DELIVERABLE_PATH_RE = Regex(
        "(?:file://)?(/(?:root|tmp|sdcard|storage|home|var)/[^\\s'\"<>()\\[\\]#?`]+\\.(?:pdf|md|txt|html|htm|json|csv|zip|apk))",
        RegexOption.IGNORE_CASE
    )

    fun classifyCategory(fileName: String, hintText: String = ""): DeliverableCategory {
        val lower = fileName.lowercase(Locale.US)
        val ext = lower.substringAfterLast('.', "")
        if (ext == "apk") return DeliverableCategory.APKS
        val hintLower = hintText.lowercase(Locale.US)
        if (ext == "md" && (lower.contains("prompt") || lower.contains("master") || hintLower.contains("master prompt"))) {
            return DeliverableCategory.PROMPTS
        }
        return DeliverableCategory.DOCS
    }

    fun resolveDownloadsRelativePath(category: DeliverableCategory): String =
        "Download/$ROOT_FOLDER/${category.subdir}"

    fun resolveDownloadsDisplayPath(fileName: String, category: DeliverableCategory): String =
        "Downloads/$ROOT_FOLDER/${category.subdir}/${fileName.trim()}"

    fun mimeTypeForExtension(extension: String): String = when (extension.lowercase(Locale.US)) {
        "pdf" -> "application/pdf"
        "md" -> "text/markdown"
        "txt" -> "text/plain"
        "html", "htm" -> "text/html"
        "json" -> "application/json"
        "csv" -> "text/csv"
        "zip" -> "application/zip"
        "apk" -> "application/vnd.android.package-archive"
        else -> "application/octet-stream"
    }

    fun isHtmlFile(fileName: String): Boolean {
        val ext = fileName.lowercase(Locale.US).substringAfterLast('.', "")
        return ext == "html" || ext == "htm"
    }

    fun isSupportedDeliverable(fileName: String): Boolean {
        val ext = fileName.lowercase(Locale.US).substringAfterLast('.', "")
        return ext in SUPPORTED_EXTS
    }

    fun extractDeliverablePaths(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val seen = linkedSetOf<String>()
        for (m in DELIVERABLE_PATH_RE.findAll(text)) {
            val raw = m.groupValues[1].trim().trimEnd('.', ',', ';', ':')
            // Ignore hidden internal/shadow files and Gradle intermediate noise
            val lower = raw.lowercase(Locale.US)
            if (lower.contains("/.codegram_shadow/") || lower.contains("/.git/") || lower.contains("/node_modules/")) {
                continue
            }
            if (isSupportedDeliverable(raw)) {
                seen += raw
            }
        }
        return seen.toList()
    }

    /**
     * Strictly deduplicates deliverable CardViews by canonical guest/host path AND `(fileName, sizeBytes)`
     * so the exact same deliverable file never renders twice in a message.
     */
    fun deduplicateDeliverables(items: List<DeliverableFile>): List<DeliverableFile> {
        val out = mutableListOf<DeliverableFile>()
        val seenPaths = mutableSetOf<String>()
        val seenNameSize = mutableSetOf<Pair<String, Long>>()
        for (item in items) {
            val pathKey = item.hostPath.ifBlank { item.guestPath }.lowercase(Locale.US)
            val nameSizeKey = item.fileName.lowercase(Locale.US) to item.sizeBytes
            if (pathKey.isNotEmpty() && !seenPaths.add(pathKey)) continue
            if (item.sizeBytes > 0L && !seenNameSize.add(nameSizeKey)) continue
            out += item
        }
        return out
    }

    fun buildDeliverable(
        id: String,
        guestPath: String,
        hostFile: File,
        hintText: String = ""
    ): DeliverableFile {
        val name = hostFile.name
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        val cat = classifyCategory(name, hintText)
        return DeliverableFile(
            id = id,
            fileName = name,
            guestPath = guestPath,
            hostPath = hostFile.absolutePath,
            sizeBytes = hostFile.length(),
            category = cat,
            extension = ext,
            savedRelativePath = resolveDownloadsDisplayPath(name, cat),
            isHtmlPreviewable = isHtmlFile(name)
        )
    }

    /**
     * Streams a real file into Android's public `Downloads/CodeGram/{apks,prompts,docs}/` folder.
     */
    fun saveFileToDownloads(
        context: Context,
        sourceFile: File,
        category: DeliverableCategory = classifyCategory(sourceFile.name),
        targetFileName: String = sourceFile.name
    ): Result<String> = runCatching {
        require(sourceFile.isFile && sourceFile.length() > 0L) { "File not found or empty." }
        val ext = targetFileName.substringAfterLast('.', "").lowercase(Locale.US)
        val mime = mimeTypeForExtension(ext)
        val relDir = resolveDownloadsRelativePath(category)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, targetFileName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, relDir)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create MediaStore download entry.")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { inp ->
                        inp.copyTo(out, bufferSize = 32 * 1024)
                    }
                    out.flush()
                } ?: error("Could not open MediaStore stream.")
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "$ROOT_FOLDER/${category.subdir}"
            ).apply { mkdirs() }
            val dest = File(dir, targetFileName)
            FileInputStream(sourceFile).use { inp ->
                FileOutputStream(dest).use { out ->
                    inp.copyTo(out, bufferSize = 32 * 1024)
                    out.flush()
                }
            }
        }
        resolveDownloadsDisplayPath(targetFileName, category)
    }
}
