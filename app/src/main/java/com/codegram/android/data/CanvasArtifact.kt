package com.codegram.android.data

import java.io.File
import java.util.Locale

enum class CanvasArtifactType(
    val value: String,
    val label: String,
    val supportsCodeTab: Boolean
) {
    HTML("html", "HTML Website", true),
    PDF("pdf", "PDF Document", false),
    MARKDOWN("md", "Markdown", true),
    TEXT("txt", "Plain Text", true),
    IMAGE("img", "Image", false);

    companion object {
        fun fromValue(raw: String?): CanvasArtifactType = when (raw?.trim()?.lowercase(Locale.US)) {
            "html", "htm" -> HTML
            "pdf" -> PDF
            "md", "markdown" -> MARKDOWN
            "img", "image", "png", "jpg", "jpeg", "webp", "gif" -> IMAGE
            else -> TEXT
        }
    }
}

enum class CanvasTab(val label: String) {
    CODE("Code"),
    PREVIEW("Preview")
}

data class CanvasArtifact(
    val id: String,
    val messageId: String,
    val title: String,
    val fileName: String,
    val guestPath: String,
    val hostPath: String,
    val type: CanvasArtifactType,
    val sizeBytes: Long,
    val category: DeliverableCategory,
    val savedDisplayPath: String,
    val updatedAt: Long = 0L,
    val extension: String = "",
    val mimeType: String = ""
)

/**
 * Pure JVM-testable logic for CodeGram's In-Chat Canvas Artifact CardView and
 * Full-Screen In-App Canvas Viewer (`Code | Preview`).
 */
object CanvasArtifactLogic {
    private val CANVAS_EXTS = setOf(
        "html", "htm", "pdf", "md", "txt",
        "png", "jpg", "jpeg", "webp", "gif"
    )
    private val HTML_TITLE_RE = Regex("(?is)<title[^>]*>(.*?)</title>")
    private val MD_H1_RE = Regex("(?m)^#\\s+(.+?)\\s*$")

    fun isCanvasFile(fileName: String): Boolean {
        val ext = fileName.lowercase(Locale.US).substringAfterLast('.', "")
        return ext in CANVAS_EXTS
    }

    fun typeForFileName(fileName: String): CanvasArtifactType? {
        val ext = fileName.lowercase(Locale.US).substringAfterLast('.', "")
        return when (ext) {
            "html", "htm" -> CanvasArtifactType.HTML
            "pdf" -> CanvasArtifactType.PDF
            "md" -> CanvasArtifactType.MARKDOWN
            "txt" -> CanvasArtifactType.TEXT
            "png", "jpg", "jpeg", "webp", "gif" -> CanvasArtifactType.IMAGE
            else -> null
        }
    }

    fun badgeFor(artifact: CanvasArtifact): String {
        val diskFile = File(artifact.hostPath)
        val name = artifact.fileName.ifBlank { diskFile.name }
        val mime = artifact.mimeType.ifBlank {
            if (diskFile.isFile && diskFile.length() > 0L) {
                DeliverableDetectionLogic.probeMimeType(diskFile)
            } else {
                DeliverableDetectionLogic.mimeTypeForExtension(
                    artifact.extension.ifBlank { DeliverableDetectionLogic.extensionOf(name) }
                )
            }
        }
        return DeliverableDetectionLogic.badgeForFileName(name, mime)
    }

    /**
     * Suppresses duplicate `IMG` deliverable cards above a message's inline generated-image
     * preview(s) (e.g. `Img 1798...` hash card and `Car` card). Preserves all non-image
     * deliverables (`PDF`, `HTML`, `MD`, `TXT`) and keeps `IMG` cards when no inline image exists.
     */
    fun filterOutDuplicateInlineImages(
        artifacts: List<CanvasArtifact>,
        inlineImages: List<ChatAttachment>
    ): List<CanvasArtifact> {
        val deduped = deduplicateArtifacts(artifacts)
        if (inlineImages.none { it.isImage && it.hostPath.isNotBlank() }) return deduped
        return deduped.filterNot { it.type == CanvasArtifactType.IMAGE }
    }

    /** Always default to Preview tab cleanly for every Canvas file type. */
    fun defaultTabFor(type: CanvasArtifactType): CanvasTab = CanvasTab.PREVIEW

    /** Binary PDFs show Preview + page counter only; HTML/MD/TXT show Code | Preview. */
    fun canShowCodeTab(type: CanvasArtifactType): Boolean = type.supportsCodeTab

    fun downloadCategoryFor(fileName: String, hintText: String = ""): DeliverableCategory {
        val cat = DeliverableManager.classifyCategory(fileName, hintText)
        return if (cat == DeliverableCategory.APKS) DeliverableCategory.DOCS else cat
    }

    fun formatSizeCompact(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${(bytes / 1024L).coerceAtLeast(1L)} KB"
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }

    fun subtitleFor(artifact: CanvasArtifact): String =
        "${artifact.type.label} \u00b7 ${formatSizeCompact(artifact.sizeBytes)}"

    fun deriveHumanTitle(fileName: String, contentPreview: String = ""): String {
        val type = typeForFileName(fileName)
        if (contentPreview.isNotBlank()) {
            when (type) {
                CanvasArtifactType.HTML -> {
                    val htmlTitle = HTML_TITLE_RE.find(contentPreview)?.groupValues?.get(1)
                        ?.replace(Regex("\\s+"), " ")
                        ?.trim()
                    if (!htmlTitle.isNullOrBlank() && htmlTitle.length in 2..60) {
                        return htmlTitle
                    }
                }
                CanvasArtifactType.MARKDOWN -> {
                    val mdTitle = MD_H1_RE.find(contentPreview)?.groupValues?.get(1)
                        ?.replace(Regex("[*_`]+"), "")
                        ?.trim()
                    if (!mdTitle.isNullOrBlank() && mdTitle.length in 2..60) {
                        return mdTitle
                    }
                }
                else -> Unit
            }
        }
        val stem = fileName.substringBeforeLast('.')
            .replace(Regex("[_\\-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (stem.isBlank()) return fileName
        return stem.split(" ").joinToString(" ") { word ->
            if (word.length <= 2 && word.all { it.isUpperCase() }) word
            else word.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString() }
        }
    }

    fun buildArtifact(
        messageId: String,
        guestPath: String,
        hostFile: File,
        hintText: String = ""
    ): CanvasArtifact? {
        val type = typeForFileName(hostFile.name) ?: return null
        val previewSnippet = if (type == CanvasArtifactType.HTML || type == CanvasArtifactType.MARKDOWN) {
            runCatching {
                hostFile.inputStream().use { inp ->
                    val buf = ByteArray(4096)
                    val n = inp.read(buf)
                    if (n > 0) String(buf, 0, n, Charsets.UTF_8) else ""
                }
            }.getOrDefault("")
        } else ""
        val cat = downloadCategoryFor(hostFile.name, hintText)
        val canonicalKey = "${messageId}:${hostFile.absolutePath.lowercase(Locale.US)}"
        val ext = DeliverableDetectionLogic.extensionOf(hostFile.name)
        val mime = DeliverableDetectionLogic.probeMimeType(hostFile)
        return CanvasArtifact(
            id = canonicalKey.hashCode().toUInt().toString(16),
            messageId = messageId,
            title = deriveHumanTitle(hostFile.name, previewSnippet),
            fileName = hostFile.name,
            guestPath = guestPath,
            hostPath = hostFile.absolutePath,
            type = type,
            sizeBytes = hostFile.length(),
            category = cat,
            savedDisplayPath = DeliverableManager.resolveDownloadsDisplayPath(hostFile.name, cat),
            updatedAt = hostFile.lastModified(),
            extension = ext,
            mimeType = mime
        )
    }

    fun fromDeliverable(
        messageId: String,
        deliverable: DeliverableFile,
        hintText: String = ""
    ): CanvasArtifact? {
        val f = File(deliverable.hostPath)
        if (f.isFile && f.length() > 0L) {
            return buildArtifact(messageId, deliverable.guestPath, f, hintText)
        }
        val type = typeForFileName(deliverable.fileName) ?: return null
        val cat = downloadCategoryFor(deliverable.fileName, hintText)
        val canonicalKey = "${messageId}:${deliverable.hostPath.ifBlank { deliverable.guestPath }.lowercase(Locale.US)}"
        return CanvasArtifact(
            id = canonicalKey.hashCode().toUInt().toString(16),
            messageId = messageId,
            title = deriveHumanTitle(deliverable.fileName),
            fileName = deliverable.fileName,
            guestPath = deliverable.guestPath,
            hostPath = deliverable.hostPath,
            type = type,
            sizeBytes = deliverable.sizeBytes,
            category = cat,
            savedDisplayPath = DeliverableManager.resolveDownloadsDisplayPath(deliverable.fileName, cat),
            updatedAt = System.currentTimeMillis(),
            extension = deliverable.extension.ifBlank { DeliverableDetectionLogic.extensionOf(deliverable.fileName) },
            mimeType = deliverable.mimeType
        )
    }

    /**
     * Strict 1:1 deduplication per canonical path AND `(fileName, sizeBytes)`.
     */
    fun deduplicateArtifacts(items: List<CanvasArtifact>): List<CanvasArtifact> {
        val out = mutableListOf<CanvasArtifact>()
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

    fun buildAiEditPrompt(artifact: CanvasArtifact, userInstruction: String): String {
        val cleanInst = userInstruction.trim()
        return buildString {
            appendLine("[CodeGram Canvas Inline Edit]")
            appendLine("Update the existing ${artifact.type.label} file in-place:")
            appendLine("- Exact path: ${artifact.guestPath}")
            appendLine("- Title: ${artifact.title}")
            appendLine("- Requested edit: $cleanInst")
            appendLine("Requirements:")
            appendLine("- Preserve the exact file path and overwrite it cleanly with real complete content.")
            if (artifact.type == CanvasArtifactType.PDF) {
                appendLine("- Use publication-grade ReportLab/WeasyPrint layout (clean typography, styled headers, structured tables, balanced margins).")
            } else if (artifact.type == CanvasArtifactType.HTML) {
                appendLine("- Keep it fully self-contained (inline CSS/JS, responsive mobile layout, zero localhost server required).")
            }
            appendLine("- Reply concisely summarizing what you updated and print the exact path `${artifact.guestPath}`.")
        }.trim()
    }

    /** Lightweight plain-text extraction fallback for copying readable strings from simple PDFs. */
    fun extractReadablePdfText(file: File): String {
        if (!file.isFile || file.length() <= 0L) return ""
        return runCatching {
            val bytes = file.readBytes().take(512 * 1024).toByteArray()
            val latin = String(bytes, Charsets.ISO_8859_1)
            val hits = Regex("""\(([^()\\]{3,160})\)\s*Tj""").findAll(latin)
                .map { it.groupValues[1].trim() }
                .filter { it.isNotBlank() && it.any(Char::isLetterOrDigit) }
                .toList()
            hits.joinToString("\n").trim()
        }.getOrDefault("")
    }
}
