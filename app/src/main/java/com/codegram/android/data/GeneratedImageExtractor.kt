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

    /**
     * Layer 1: Normalizes any image reference (relative, `./`, PRoot guest `/root/...`,
     * `file://`, or host `proot-rootfs`/`linux_runtime/rootfs` path) to a canonical path.
     */
    fun canonicalizePath(
        rawPath: String,
        activeWorkspaceGuestPath: String = "/root/workspace",
        rootfsDir: java.io.File? = null,
        workspaceDir: java.io.File? = null
    ): String {
        var cleaned = rawPath.trim().trim('"', '\'', '`')
        if (cleaned.isEmpty()) return ""
        if (cleaned.startsWith("file://", ignoreCase = true)) {
            cleaned = decodePercentPath(cleaned.substring(7))
        }
        cleaned = cleaned.replace('\\', '/')
        val guestOrHost = if (!cleaned.startsWith("/")) {
            val base = activeWorkspaceGuestPath.trim().trimEnd('/').ifBlank { "/root/workspace" }
            "$base/${cleaned.removePrefix("./")}"
        } else {
            cleaned
        }
        val mapped = when {
            workspaceDir != null && (guestOrHost == "/root/workspace" || guestOrHost.startsWith("/root/workspace/")) -> {
                val rel = guestOrHost.removePrefix("/root/workspace").removePrefix("/")
                if (rel.isEmpty()) workspaceDir else java.io.File(workspaceDir, rel)
            }
            rootfsDir != null && (guestOrHost.contains("/proot-rootfs/") || guestOrHost.contains("/linux_runtime/rootfs/")) -> {
                val marker = if (guestOrHost.contains("/proot-rootfs/")) "/proot-rootfs/" else "/linux_runtime/rootfs/"
                val rel = guestOrHost.substringAfter(marker)
                java.io.File(rootfsDir, rel)
            }
            rootfsDir != null && (guestOrHost.startsWith("/root/") || guestOrHost.startsWith("/tmp/")) -> {
                java.io.File(rootfsDir, guestOrHost.removePrefix("/"))
            }
            else -> java.io.File(guestOrHost)
        }
        return runCatching { mapped.canonicalPath }.getOrElse {
            val parts = ArrayDeque<String>()
            for (seg in mapped.path.replace('\\', '/').split('/')) {
                when {
                    seg.isEmpty() || seg == "." -> continue
                    seg == ".." -> if (parts.isNotEmpty()) parts.removeLast()
                    else -> parts.addLast(seg)
                }
            }
            "/" + parts.joinToString("/")
        }
    }

    fun computeSha256(file: java.io.File): String {
        if (!file.isFile || !file.canRead()) return ""
        return runCatching {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { inp ->
                val buf = ByteArray(8192)
                var n = inp.read(buf)
                while (n > 0) {
                    md.update(buf, 0, n)
                    n = inp.read(buf)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }.getOrDefault("")
    }

    /**
     * Layer 2: Returns true when two image attachments represent the exact same generated file
     * by canonical host path, canonical guest path, SHA-256 content hash, OR (fileName, sizeBytes).
     */
    fun isSameImageAttachment(a: ChatAttachment, b: ChatAttachment): Boolean {
        if (!a.isImage || !b.isImage) return false
        val aHost = canonicalizePath(a.hostPath).lowercase(java.util.Locale.US)
        val bHost = canonicalizePath(b.hostPath).lowercase(java.util.Locale.US)
        if (aHost.isNotEmpty() && bHost.isNotEmpty() && aHost == bHost) return true

        val aGuest = canonicalizePath(a.guestPath).lowercase(java.util.Locale.US)
        val bGuest = canonicalizePath(b.guestPath).lowercase(java.util.Locale.US)
        if (aGuest.isNotEmpty() && bGuest.isNotEmpty() && aGuest == bGuest) return true

        val aName = a.displayName.ifBlank { a.hostPath.substringAfterLast('/') }.lowercase(java.util.Locale.US)
        val bName = b.displayName.ifBlank { b.hostPath.substringAfterLast('/') }.lowercase(java.util.Locale.US)
        if (aName.isNotEmpty() && aName == bName && a.sizeBytes > 0L && b.sizeBytes > 0L && a.sizeBytes == b.sizeBytes) {
            return true
        }

        if (a.hostPath.isNotBlank() && b.hostPath.isNotBlank()) {
            val fA = java.io.File(a.hostPath)
            val fB = java.io.File(b.hostPath)
            if (fA.isFile && fB.isFile && fA.length() > 0L && fA.length() == fB.length()) {
                val hA = computeSha256(fA)
                val hB = computeSha256(fB)
                if (hA.isNotEmpty() && hA == hB) return true
            }
        }
        return false
    }

    /**
     * Layer 2: Appends [candidate] strictly once into [existing] (keeping non-image attachments intact).
     */
    fun appendUniqueImageAttachment(existing: List<ChatAttachment>, candidate: ChatAttachment): List<ChatAttachment> {
        if (!candidate.isImage) return existing + candidate
        if (existing.any { isSameImageAttachment(it, candidate) }) return existing
        return existing + candidate
    }

    /**
     * Layer 2: Deduplicates all image attachments inside a message while preserving order
     * and all non-image attachments.
     */
    fun deduplicateImageAttachments(list: List<ChatAttachment>): List<ChatAttachment> {
        val out = mutableListOf<ChatAttachment>()
        for (att in list) {
            if (!att.isImage) {
                out += att
            } else if (out.none { isSameImageAttachment(it, att) }) {
                out += att
            }
        }
        return out
    }

    /**
     * Layer 3: True if [rawPath] points to a file already rendered in [imageAttachments].
     */
    fun isDuplicateOfImageAttachments(
        rawPath: String,
        imageAttachments: List<ChatAttachment>,
        activeWorkspaceGuestPath: String = "/root/workspace",
        rootfsDir: java.io.File? = null,
        workspaceDir: java.io.File? = null
    ): Boolean {
        if (rawPath.isBlank() || imageAttachments.isEmpty()) return false
        val canon = canonicalizePath(rawPath, activeWorkspaceGuestPath, rootfsDir, workspaceDir).lowercase(java.util.Locale.US)
        val base = rawPath.substringBefore('?').substringBefore('#').substringAfterLast('/').lowercase(java.util.Locale.US)
        return imageAttachments.any { att ->
            if (!att.isImage) return@any false
            val attHost = canonicalizePath(att.hostPath, activeWorkspaceGuestPath, rootfsDir, workspaceDir).lowercase(java.util.Locale.US)
            val attGuest = canonicalizePath(att.guestPath, activeWorkspaceGuestPath, rootfsDir, workspaceDir).lowercase(java.util.Locale.US)
            val attName = att.displayName.ifBlank { att.hostPath.substringAfterLast('/') }.lowercase(java.util.Locale.US)
            val attGuestBase = att.guestPath.substringAfterLast('/').lowercase(java.util.Locale.US)
            (canon.isNotEmpty() && (canon == attHost || canon == attGuest)) ||
                (base.isNotEmpty() && (base == attName || base == attGuestBase))
        }
    }

    enum class ImageGenLifecyclePhase {
        IDLE,
        PREPARING,
        GENERATING,
        SAVING,
        READY,
        ERROR,
        CANCELLED
    }

    data class ImageGenLiveState(
        val phase: ImageGenLifecyclePhase = ImageGenLifecyclePhase.IDLE,
        val statusText: String = "",
        val errorMessage: String = ""
    ) {
        val showPlaceholder: Boolean
            get() = phase == ImageGenLifecyclePhase.PREPARING ||
                phase == ImageGenLifecyclePhase.GENERATING ||
                phase == ImageGenLifecyclePhase.SAVING

        val showErrorOrCancelled: Boolean
            get() = phase == ImageGenLifecyclePhase.ERROR || phase == ImageGenLifecyclePhase.CANCELLED
    }

    private val IMAGE_GEN_INTENT_EN_RE = Regex(
        """\b(?:create|generate|make|draw|paint|render|design|sketch|produce|show\s+me)\b.{0,32}\b(?:image|photo|picture|pic|portrait|logo|wallpaper|illustration|artwork|avatar|poster|banner|drawing)\b""",
        RegexOption.IGNORE_CASE
    )
    private val IMAGE_GEN_INTENT_HINGLISH_RE = Regex(
        """(?:\b(?:image|photo|picture|pic|portrait|logo|wallpaper|tasveer|tasvir|chitra)\b.{0,24}\b(?:generate|banao|bana\s*do|bana\s*de|banaye|create|draw)\b|\b(?:banao|bana\s*do|bana\s*de)\b.{0,20}\b(?:image|photo|picture|pic|portrait|logo|wallpaper|tasveer|tasvir|chitra)\b)""",
        RegexOption.IGNORE_CASE
    )
    private val IMAGE_CODE_EXCLUDE_RE = Regex(
        """\b(?:class|function|component|composable|endpoint|api|loader|url|uploader|picker|viewer|cache|gradle|kotlin|python|script|bug|fix|error|test|imageview)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Instant 0ms intent detector for English & Hindi/Hinglish image-generation prompts.
     * Excludes coding/refactoring prompts (e.g. "create an image loader class").
     */
    fun isImageGenerationIntent(prompt: String): Boolean {
        val clean = prompt.trim()
        if (clean.isEmpty()) return false
        if (IMAGE_CODE_EXCLUDE_RE.containsMatchIn(clean)) return false
        return IMAGE_GEN_INTENT_EN_RE.containsMatchIn(clean) ||
            IMAGE_GEN_INTENT_HINGLISH_RE.containsMatchIn(clean)
    }

    /**
     * Computes safe bottom padding (dp) for the full-screen image viewer action bar.
     * Uses `reportedInsetDp + 28` when system reports nav bar insets, or at least `40.dp`
     * fallback when Compose `Dialog` reports `0dp` inset.
     */
    fun computeViewerBottomClearanceDp(reportedInsetDp: Int): Int {
        val safeInset = reportedInsetDp.coerceAtLeast(0)
        return if (safeInset > 0) safeInset + 28 else 40
    }

    /**
     * Resolves truthful live image-generation lifecycle state strictly from real CLI
     * thought headers and tool steps — plus instant 0ms placeholder on image-gen intent
     * before any tool_use arrives. ZERO fake timers or simulated progress steps.
     */
    fun resolveLiveImageState(
        message: ChatMessage,
        isStreaming: Boolean,
        userPrompt: String = ""
    ): ImageGenLiveState {
        val hasRealImage = message.attachments.any { it.isImage && it.hostPath.isNotBlank() }
        if (hasRealImage) {
            return ImageGenLiveState(phase = ImageGenLifecyclePhase.READY)
        }
        val imageSteps = message.toolSteps.filter { isImageGenerationTool(it) }
        val matchesIntent = isImageGenerationIntent(userPrompt)

        if (!isStreaming) {
            val failed = imageSteps.lastOrNull { it.status == StepStatus.ERROR }
            if (failed != null) {
                val msg = failed.output.trim().ifBlank { failed.detail.trim() }.ifBlank { "Image generation failed." }
                return ImageGenLiveState(
                    phase = ImageGenLifecyclePhase.ERROR,
                    statusText = "Image generation failed",
                    errorMessage = msg.take(180)
                )
            }
            val stopped = imageSteps.lastOrNull { it.status == StepStatus.STOPPED }
            if (stopped != null) {
                return ImageGenLiveState(
                    phase = ImageGenLifecyclePhase.CANCELLED,
                    statusText = "Image generation stopped",
                    errorMessage = "Generation was cancelled before an image was saved."
                )
            }
            return ImageGenLiveState(phase = ImageGenLifecyclePhase.IDLE)
        }

        // Instant 0ms placeholder: before any tool_use arrives and before text-only prose starts
        if (imageSteps.isEmpty()) {
            val isTextOnlyReply = message.content.isNotBlank()
            return if (matchesIntent && !isTextOnlyReply) {
                val status = message.currentThoughtHeading.trim().takeIf { it.isNotEmpty() }?.take(72)
                    ?: "Preparing request\u2026"
                ImageGenLiveState(
                    phase = ImageGenLifecyclePhase.PREPARING,
                    statusText = status
                )
            } else {
                ImageGenLiveState(phase = ImageGenLifecyclePhase.IDLE)
            }
        }

        val running = imageSteps.lastOrNull { it.status == StepStatus.RUNNING }
            ?: return ImageGenLiveState(phase = ImageGenLifecyclePhase.IDLE)
        val rawSignal = "${running.label} ${running.detail} ${running.output}".lowercase(java.util.Locale.US)
        val isSaving = rawSignal.contains("saving") || rawSignal.contains("writing") ||
            rawSignal.contains("saved to") || rawSignal.contains("write_file")
        if (isSaving) {
            return ImageGenLiveState(
                phase = ImageGenLifecyclePhase.SAVING,
                statusText = "Saving image\u2026"
            )
        }
        val thoughtHeading = message.currentThoughtHeading.trim()
        if (thoughtHeading.isNotEmpty()) {
            return ImageGenLiveState(
                phase = ImageGenLifecyclePhase.GENERATING,
                statusText = thoughtHeading.take(72)
            )
        }
        val lowerLabel = running.label.lowercase(java.util.Locale.US)
        if (lowerLabel.contains("prepar") || lowerLabel.contains("init") || lowerLabel.contains("start")) {
            return ImageGenLiveState(
                phase = ImageGenLifecyclePhase.PREPARING,
                statusText = "Preparing request\u2026"
            )
        }
        return ImageGenLiveState(
            phase = ImageGenLifecyclePhase.GENERATING,
            statusText = "Generating image\u2026"
        )
    }

    /**
     * Finds the exact user prompt preceding an assistant message for Regenerate / Retry.
     */
    fun findPromptForRegenerate(messages: List<ChatMessage>, target: ChatMessage): String {
        if (target.role == "user") return target.content.trim()
        val idx = messages.indexOfFirst { it.id == target.id }
        if (idx <= 0) return ""
        return messages.take(idx).lastOrNull { it.role == "user" && it.content.isNotBlank() }?.content?.trim().orEmpty()
    }
}
