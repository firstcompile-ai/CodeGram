package com.codegram.android.data

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Pure Kotlin detector and stripper for locally generated image references emitted by
 * Antigravity CLI (`agy`) inside PRoot Linux.
 *
 * Handles:
 *  - Markdown image links: `![alt](file:///root/.../img.png)` or `![alt](/root/.../img.jpg)`
 *  - Markdown links to local images: `[car_123.jpg](file:///root/.gemini/.../car_123.jpg)`
 *  - Bare `file://` URLs ending in `.jpg`, `.jpeg`, `.png`, or `.webp`
 *  - Bare absolute guest paths ending in `.jpg`, `.jpeg`, `.png`, or `.webp` (never matches http/https URLs)
 */
object GeneratedImageExtractor {

    data class ExtractedImageRef(
        val guestPath: String,
        val alt: String
    )

    data class ExtractionResult(
        val cleanedText: String,
        val refs: List<ExtractedImageRef>
    )

    private val IMAGE_EXT_GROUP = "(?:jpg|jpeg|png|webp)"

    // Markdown image or link pointing to a local file:// URL or absolute /path
    private val MARKDOWN_IMAGE_LINK_RE = Regex(
        """!?\[([^\]]*)\]\(\s*(?:file://)?(/[^)\s#?]+\.$IMAGE_EXT_GROUP)(?:[?#][^)\s]*)?\s*\)""",
        RegexOption.IGNORE_CASE
    )

    // Bare file:///... URL (not preceded by markdown link punctuation)
    private val BARE_FILE_URL_RE = Regex(
        """file://(/[^\s'\"<>()\[\]#?]+\.$IMAGE_EXT_GROUP)(?:[?#][^\s'\"<>()\[\]]*)?""",
        RegexOption.IGNORE_CASE
    )

    // Bare absolute local path (must NOT be part of http:// or https:// or word char before /)
    private val BARE_ABS_PATH_RE = Regex(
        """(?<![A-Za-z0-9:/_.-])(/(?:root|tmp|sdcard|storage|home|var|data)/[^\s'\"<>()\[\]#?]+\.$IMAGE_EXT_GROUP)(?:[?#][^\s'\"<>()\[\]]*)?""",
        RegexOption.IGNORE_CASE
    )

    // Match lines that become empty bullets/headers after stripping an image link
    private val ORPHAN_BULLET_LINE_RE = Regex("""^[ \t]*(?:[-*+]|\d+\.)[ \t]*$""")
    private val MULTI_BLANK_LINES_RE = Regex("""\n{3,}""")

    private val IMAGE_GEN_TOOL_NAME_RE = Regex(
        """(generate_image|create_image|image_gen|imagen|draw_image|render_image|text_to_image)""",
        RegexOption.IGNORE_CASE
    )

    private val IMAGE_GEN_SCRIPT_RE = Regex(
        """(\.(?:png|jpg|jpeg|webp)\b.*?(?:save|imwrite|savefig)|(?:PIL|Pillow|matplotlib|cairosvg|generate_image|create_image))""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    fun extract(text: String): ExtractionResult {
        if (text.isBlank()) return ExtractionResult(text, emptyList())
        val refs = mutableListOf<ExtractedImageRef>()
        val seenPaths = mutableSetOf<String>()

        fun addRef(rawPath: String, rawAlt: String) {
            val decoded = decodePercentPath(rawPath).trim()
            if (decoded.isBlank() || decoded.contains("..")) return
            if (seenPaths.add(decoded)) {
                val cleanAlt = rawAlt.trim().ifBlank { decoded.substringAfterLast('/') }
                refs += ExtractedImageRef(guestPath = decoded, alt = cleanAlt)
            }
        }

        // 1. Strip markdown image links `![alt](...)` and markdown file links `[name](file:///...)`
        var cleaned = MARKDOWN_IMAGE_LINK_RE.replace(text) { m ->
            val alt = m.groupValues[1]
            val path = m.groupValues[2]
            addRef(path, alt)
            ""
        }

        // 2. Strip bare `file:///.../*.ext` URLs
        cleaned = BARE_FILE_URL_RE.replace(cleaned) { m ->
            val path = m.groupValues[1]
            addRef(path, path.substringAfterLast('/'))
            ""
        }

        // 3. Strip bare absolute local image paths `/root/.../*.ext`, `/tmp/.../*.ext`, etc.
        cleaned = BARE_ABS_PATH_RE.replace(cleaned) { m ->
            val path = m.groupValues[1]
            addRef(path, path.substringAfterLast('/'))
            ""
        }

        if (refs.isEmpty()) return ExtractionResult(text, emptyList())

        cleaned = normalizeAfterStrip(cleaned)
        return ExtractionResult(cleanedText = cleaned, refs = refs)
    }

    /**
     * Convenience helper for rendering: strips any raw local image link strings even if
     * the image attachment has already been copied & persisted on disk.
     */
    fun stripImageLinks(text: String): String = extract(text).cleanedText

    private fun normalizeAfterStrip(raw: String): String {
        val lines = raw.lines()
            .filterNot { ORPHAN_BULLET_LINE_RE.matches(it) }
            .joinToString("\n")
        return MULTI_BLANK_LINES_RE.replace(lines, "\n\n").trim()
    }

    private fun decodePercentPath(path: String): String {
        return runCatching {
            if (path.contains('%')) {
                URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8.name())
            } else {
                path
            }
        }.getOrDefault(path)
    }

    /**
     * True when a ToolStep represents active/recent image generation work.
     * Used strictly to drive the Gemini-style "Creating image…" shimmer placeholder.
     */
    fun isImageGenerationTool(step: ToolStep): Boolean {
        val combined = "${step.label} ${step.kind} ${step.detail}"
        if (IMAGE_GEN_TOOL_NAME_RE.containsMatchIn(combined)) return true
        if (step.command.isNotBlank() && IMAGE_GEN_TOOL_NAME_RE.containsMatchIn(step.command)) return true
        if (step.command.isNotBlank() && IMAGE_GEN_SCRIPT_RE.containsMatchIn(step.command)) return true
        return false
    }

    /**
     * True when an assistant turn is actively generating an image and no rendered
     * generated image attachment has landed yet.
     */
    fun shouldShowImagePlaceholder(message: ChatMessage, isStreaming: Boolean): Boolean {
        if (!isStreaming) return false
        val hasRealImage = message.attachments.any { it.isImage && it.hostPath.isNotBlank() }
        if (hasRealImage) return false
        return message.toolSteps.any { step ->
            step.status == StepStatus.RUNNING && isImageGenerationTool(step)
        }
    }
}
