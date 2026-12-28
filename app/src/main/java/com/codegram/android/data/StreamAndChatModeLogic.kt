package com.codegram.android.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure JVM-testable streaming deduplicator preventing 2x/3x assistant text replay
 * when a CLI emits both incremental deltas and a final aggregated result event.
 */
object AssistantStreamAccumulator {
    /**
     * Merges an incoming streaming token/chunk into the current assistant message buffer.
     * Guarantees:
     * - Exact duplicate full replays return [current] unchanged.
     * - Cumulative snapshots starting with [current] replace rather than double-append.
     * - Substring replays (>= 24 chars) or repeated suffixes (>= 16 chars) are ignored.
     */
    fun mergeToken(current: String, incoming: String): String {
        if (incoming.isEmpty()) return current
        if (current.isEmpty()) return incoming

        val curTrim = current.trim()
        val incTrim = incoming.trim()
        if (incTrim.isEmpty()) {
            return if (current.endsWith(incoming)) current else current + incoming
        }

        // Exact replay of the entire buffered response
        if (curTrim == incTrim) return current

        // Cumulative snapshot (e.g., full response re-emitted on top of partial stream)
        if (incTrim.length > curTrim.length && incTrim.startsWith(curTrim)) {
            return incoming
        }

        // Duplicate chunk / full-text replay already contained inside buffer
        if (incTrim.length >= 24 && curTrim.contains(incTrim)) {
            return current
        }

        // Exact repeated suffix chunk
        if (incTrim.length >= 16 && curTrim.endsWith(incTrim)) {
            return current
        }

        // Suffix-prefix overlap dedup (handles overlapping replay boundaries)
        val maxOverlap = minOf(current.length, incoming.length, 4000)
        for (len in maxOverlap downTo 24) {
            if (current.regionMatches(current.length - len, incoming, 0, len)) {
                return current + incoming.substring(len)
            }
        }

        return current + incoming
    }

    /**
     * Finalizes a turn when a full `TurnResult` / `FinalMessage` text arrives.
     * Replaces instead of appending on top of already-streamed deltas.
     */
    fun mergeFinalText(current: String, finalText: String): String {
        if (finalText.isBlank()) return deduplicateRepeatedBlocks(current)
        if (current.isBlank()) return deduplicateRepeatedBlocks(finalText)
        val curNorm = current.trim()
        val finNorm = finalText.trim()
        if (curNorm == finNorm) return current
        if (finNorm.startsWith(curNorm) || finNorm.length >= curNorm.length) {
            return deduplicateRepeatedBlocks(finalText)
        }
        return deduplicateRepeatedBlocks(current)
    }

    /**
     * Collapses 2x/3x identical full multi-line response replays if a CLI runner emits
     * the exact same response block back-to-back.
     */
    fun deduplicateRepeatedBlocks(text: String): String {
        if (text.length < 48) return text
        val trimmed = text.trim()

        // Fast exact k-repeat detection (handles 2x and 3x full response duplication)
        for (repeats in listOf(3, 2)) {
            val parts = splitEqualNormalizedParts(trimmed, repeats)
            if (parts != null) return parts
        }

        // Paragraph-level consecutive duplicate collapse (for substantial >= 32 char blocks)
        val paragraphs = text.split(Regex("\\n{2,}"))
        if (paragraphs.size < 2) return text
        val out = mutableListOf<String>()
        var lastSig = ""
        for (p in paragraphs) {
            val sig = p.trim().replace(Regex("\\s+"), " ")
            if (sig.length >= 32 && sig == lastSig) {
                continue
            }
            out += p
            if (sig.isNotEmpty()) lastSig = sig
        }
        return out.joinToString("\n\n").trim()
    }

    private fun splitEqualNormalizedParts(trimmed: String, repeats: Int): String? {
        val len = trimmed.length
        if (len < repeats * 24) return null
        val approx = len / repeats
        val firstChunk = trimmed.substring(0, approx).trim()
        if (firstChunk.length < 24) return null
        // Try splitting cleanly on exact occurrences of the first 24 chars
        val anchor = firstChunk.take(24)
        val hits = mutableListOf<Int>()
        var idx = 0
        while (idx < trimmed.length) {
            val found = trimmed.indexOf(anchor, idx)
            if (found < 0) break
            hits += found
            idx = found + anchor.length
        }
        if (hits.size == repeats && hits[0] == 0) {
            val slices = hits.mapIndexed { i, start ->
                val end = if (i + 1 < hits.size) hits[i + 1] else trimmed.length
                trimmed.substring(start, end).trim()
            }
            if (slices.all { it == slices[0] }) {
                return slices[0]
            }
        }
        return null
    }
}

/**
 * Live state for the Gemini-style in-chat Deliverable CardView.
 * Transitions in-place from CreatingDocument -> Ready(artifact, timestamp · size).
 */
sealed interface DeliverableCardState {
    data object Hidden : DeliverableCardState

    data class CreatingDocument(
        val typeLabel: String,
        val badgeText: String,
        val title: String,
        val statusText: String
    ) : DeliverableCardState

    data class Ready(
        val artifact: CanvasArtifact,
        val subtitle: String
    ) : DeliverableCardState
}

object DeliverableCardTransitionLogic {
    /**
     * Resolves the in-chat deliverable card strictly from real persisted artifacts and
     * currently running real write/image-generation tool steps. The user prompt is never
     * inspected for document/extension keywords.
     */
    fun resolveCardState(
        sessionMode: SessionMode,
        isStreaming: Boolean,
        @Suppress("UNUSED_PARAMETER") userPrompt: String,
        toolSteps: List<ToolStep>,
        readyArtifact: CanvasArtifact?
    ): DeliverableCardState {
        if (readyArtifact != null && readyArtifact.sizeBytes > 0L) {
            return DeliverableCardState.Ready(
                artifact = readyArtifact,
                subtitle = formatTimestampAndSize(readyArtifact.updatedAt, readyArtifact.sizeBytes)
            )
        }
        if (sessionMode == SessionMode.CHAT && isStreaming) {
            val creating = detectCreatingIntent(userPrompt, toolSteps)
            if (creating != null) return creating
        }
        return DeliverableCardState.Hidden
    }

    fun detectCreatingIntent(
        @Suppress("UNUSED_PARAMETER") userPrompt: String,
        toolSteps: List<ToolStep>
    ): DeliverableCardState.CreatingDocument? {
        // Only an actually running real tool call can show an in-progress card.
        val active = toolSteps.lastOrNull { it.status == StepStatus.RUNNING } ?: return null
        if (isImageGenerationToolStep(active)) {
            val fileName = DeliverableDetectionLogic
                .extractDeliverableFileNames("${active.command}\n${active.label}")
                .lastOrNull { DeliverableDetectionLogic.isImageFileName(it) }
            val title = fileName?.let { CanvasArtifactLogic.deriveHumanTitle(it) } ?: "Image"
            return DeliverableCardState.CreatingDocument(
                typeLabel = "Image",
                badgeText = "IMG",
                title = title,
                statusText = "Generating image..."
            )
        }
        if (!isRealFileWriteToolStep(active)) return null
        val fileName = DeliverableDetectionLogic
            .extractDeliverableFileNames("${active.command}\n${active.label}")
            .lastOrNull { !DeliverableDetectionLogic.isIgnoredPath(it) }
            ?: return null
        return buildCreatingForFileName(fileName)
    }

    private fun isRealFileWriteToolStep(step: ToolStep): Boolean {
        val kind = step.kind.trim().lowercase(Locale.US)
        if (kind == "edit" || kind == "write") return true
        val label = step.label.trim().lowercase(Locale.US)
        if (label.startsWith("writing ") || label.startsWith("editing ")) return true
        val text = "${step.label} ${step.command}".lowercase(Locale.US)
        return text.contains("write_file") ||
            text.contains("write_to_file") ||
            text.contains("edit_file") ||
            text.contains("replace_file_content") ||
            text.contains("multi_replace_file_content")
    }

    private fun isImageGenerationToolStep(step: ToolStep): Boolean {
        val text = "${step.label} ${step.command}".lowercase(Locale.US)
        return text.contains("generate_image") ||
            text.contains("create_image") ||
            text.contains("image_gen") ||
            text.contains("imagen") ||
            text.contains("draw_image") ||
            text.contains("render_image") ||
            text.contains("generate image") ||
            text.contains("generating image")
    }

    private fun buildCreatingForFileName(fileName: String): DeliverableCardState.CreatingDocument? {
        val ext = DeliverableDetectionLogic.extensionOf(fileName)
        val title = CanvasArtifactLogic.deriveHumanTitle(fileName)
        return when (ext) {
            "pdf" -> DeliverableCardState.CreatingDocument(
                typeLabel = "PDF Document",
                badgeText = "PDF",
                title = title,
                statusText = "Generating PDF..."
            )
            "html", "htm" -> DeliverableCardState.CreatingDocument(
                typeLabel = "HTML Website",
                badgeText = "HTML",
                title = title,
                statusText = "Creating webpage..."
            )
            "md" -> DeliverableCardState.CreatingDocument(
                typeLabel = "Markdown",
                badgeText = "MD",
                title = title,
                statusText = "Creating document..."
            )
            "txt" -> DeliverableCardState.CreatingDocument(
                typeLabel = "Plain Text",
                badgeText = "TXT",
                title = title,
                statusText = "Creating document..."
            )
            "png", "jpg", "jpeg", "webp", "gif" -> DeliverableCardState.CreatingDocument(
                typeLabel = "Image",
                badgeText = "IMG",
                title = title,
                statusText = "Generating image..."
            )
            "json" -> DeliverableCardState.CreatingDocument(
                typeLabel = "JSON",
                badgeText = "JSON",
                title = title,
                statusText = "Creating file..."
            )
            "csv" -> DeliverableCardState.CreatingDocument(
                typeLabel = "CSV",
                badgeText = "CSV",
                title = title,
                statusText = "Creating file..."
            )
            "zip" -> DeliverableCardState.CreatingDocument(
                typeLabel = "ZIP Archive",
                badgeText = "ZIP",
                title = title,
                statusText = "Creating archive..."
            )
            else -> null
        }
    }

    fun formatTimestampAndSize(updatedAtMs: Long, sizeBytes: Long): String {
        val sizeText = CanvasArtifactLogic.formatSizeCompact(sizeBytes)
        if (updatedAtMs <= 0L) return sizeText
        val fmt = SimpleDateFormat("d MMM, h:mm a", Locale.US)
        return "${fmt.format(Date(updatedAtMs))} \u00b7 $sizeText"
    }
}

/**
 * Keeps Chat mode ultra-clean and Gemini-minimal while preserving full engineering tools in Task mode.
 */
object ChatModeClutterFilter {
    private val HELPER_SCRIPT_EXTS = setOf("py", "pyc", "sh", "bash", "tmp", "log")
    private val CHAT_RAW_PATH_RE = Regex("/root/chats/[^\\s)`'\"]+")
    private val CHAT_SCRIPT_MENTION_RE = Regex("(?im)^.*\\b(generate_[\\w-]+\\.py|build_[\\w-]+\\.py|%PDF-1\\.\\d|xref\\s+table|Test\\s+Checklist).*$\\n?")
    private val ENGINEERING_SECTION_RE = Regex("(?is)(?:^|\\n)#{1,3}\\s*1\\.\\s*What\\s+Was\\s+Built[\\s\\S]*$")

    fun shouldShowCollapsedActivityHeader(
        sessionMode: SessionMode,
        hasActivitySteps: Boolean,
        isStreaming: Boolean
    ): Boolean {
        if (sessionMode == SessionMode.CHAT) return false
        return !isStreaming && hasActivitySteps
    }

    fun shouldShowDiffCard(sessionMode: SessionMode, nonImageDiffCount: Int): Boolean {
        return sessionMode == SessionMode.TASK && nonImageDiffCount > 0
    }

    fun shouldShowUndoButton(
        sessionMode: SessionMode,
        hasFileChanges: Boolean,
        shadowGitRef: String
    ): Boolean {
        return sessionMode == SessionMode.TASK && hasFileChanges && shadowGitRef.isNotBlank()
    }

    fun shouldShowRawFileChips(sessionMode: SessionMode): Boolean {
        return sessionMode == SessionMode.TASK
    }

    fun shouldIncludeEngineeringReport(sessionMode: SessionMode): Boolean {
        return sessionMode == SessionMode.TASK
    }

    fun filterDeliverableCandidates(paths: List<String>, sessionMode: SessionMode): List<String> {
        if (sessionMode == SessionMode.TASK) return paths
        return paths.filterNot { path ->
            val name = path.substringAfterLast('/').lowercase(Locale.US)
            val ext = name.substringAfterLast('.', "")
            ext in HELPER_SCRIPT_EXTS || name.startsWith("generate_") && ext == "py"
        }
    }

    /**
     * Removes developer clutter (raw `/root/chats/...` paths, helper `.py` mentions,
     * `%PDF-1.4` xref audit lines, and the 4-section engineering report template)
     * from visible assistant prose in Chat mode ONLY.
     */
    fun stripChatModePathsAndNoise(text: String, sessionMode: SessionMode): String {
        if (sessionMode != SessionMode.CHAT || text.isBlank()) return text
        var out = ENGINEERING_SECTION_RE.replace(text, "")
        out = CHAT_SCRIPT_MENTION_RE.replace(out, "")
        out = out.replace(Regex("(?i)`?/root/chats/[^\\s)`'\"]+`?"), "")
        out = out.replace(CHAT_RAW_PATH_RE, "")
        out = out.replace(Regex("(?m)^\\s*(?:Saved to|File path|Path):\\s*$", RegexOption.IGNORE_CASE), "")
        out = out.replace(Regex("\\n{3,}"), "\n\n")
        return out.trim()
    }

    fun buildChatModeDeliverableDirective(): String {
        return buildString {
            appendLine("[CodeGram Chat Mode Output Contract]")
            appendLine("- Create EXACTLY the deliverable the user asked for, with the exact requested extension/format. NEVER substitute Markdown, HTML, TXT, or an unrequested file for another requested format.")
            appendLine("- For PDF requests (`.pdf`): DO NOT install/run WeasyPrint, ReportLab, raw Python PDF byte encoders, or render PNG verification loops.")
            appendLine("- For PDF requests ONLY, write ONE clean, self-contained, print-styled HTML + CSS source (`@page { size: A4; margin: 14mm; }`, clean typography, tables, metric cards, full Unicode/Hindi/Hinglish font support) with `<!-- codegram-pdf-export -->` at the top and filename `<slug>-pdf.html` in ONE single turn. CodeGram converts that marked source natively on-device into the real requested `.pdf` in < 1.5s.")
            appendLine("- For image requests: use the real native `generate_image` tool if available. If image generation is unavailable or fails, say so honestly in one line and NEVER write a fake placeholder image, renamed document, or unrelated file.")
            appendLine("- For HTML websites, `.md`, `.txt`, `.json`, `.csv`: write only the REAL non-empty requested file cleanly in your current working directory (self-contained responsive HTML/CSS/JS, zero localhost server required).")
            appendLine("- NEVER create extra unrequested deliverable files (for example, do not also create a README.md or summary.md when only an image or HTML page was requested).")
            appendLine("- ONLY AFTER creating a deliverable file (`.pdf`, `.html`, `.md`, `.txt`, `.json`, `.csv`, `.zip`, or generated image): keep that post-deliverable completion reply to a warm, concise 1 to 2 line summary in the user's language (for example, that the file is ready and asking if they want edits or extra sections). Do NOT apply this 1 to 2 line limit to normal Chat Q&A.")
            appendLine("- FOR NORMAL CHAT Q&A, explanations, lists, how-tos, and comparisons (no deliverable file requested — e.g., \"Kotlin vs Java detail mein batao\"): keep quick greetings and yes/no answers to 1-2 crisp lines, and structure detailed answers in clean Gemini-style Markdown with short `###` headings, **bold lead-in bullets**, compact comparison tables where helpful, and blank lines between sections (respecting Custom Instructions if the user explicitly asks for brevity).")
            appendLine("- DO NOT output a 4-section engineering report (`What Was Built`, `Exact Files Created`, `Build/CI Status`, `Test Checklist`).")
            appendLine("- DO NOT mention helper scripts (`generate_*.py`), `%PDF-1.4` / `xref` logs, or dump raw directory listings or `(file:///)` links in your chat reply.")
        }.trim()
    }
}

/**
 * Hold-Until-Next-Real-Thought state tracker (zero fake "Writing response..." fallback).
 * - Before any real `agy` thought arrives: returns `""` (UI shows ONLY the 3x3 sapphire dot matrix).
 * - Once a real thought arrives: holds it visible until the NEXT real thought replaces it.
 * - The instant final answer text or Deliverable CardView begins rendering: returns `""` and hides cleanly.
 */
object RealThoughtHoldTracker {
    fun resolveDisplayedThought(
        isStreaming: Boolean,
        hasFinalAnswerContent: Boolean,
        hasDeliverableCard: Boolean,
        rawThoughtText: String,
        heldThoughtText: String
    ): String {
        if (!isStreaming || hasFinalAnswerContent || hasDeliverableCard) return ""
        val preview = ThoughtPreviewFormatter.latestCleanPreview(rawThoughtText, maxChars = 150)
        if (preview.isNotBlank()) {
            val clean = preview.trim().trimEnd('.')
            return if (clean.isNotBlank()) "$clean..." else heldThoughtText
        }
        return heldThoughtText
    }
}

/**
 * Detects HTML files generated as fast print-styled sources for on-device native HTML-to-PDF conversion.
 */
object NativePdfExportDetector {
    const val PDF_EXPORT_MARKER = "<!-- codegram-pdf-export -->"

    fun isHtmlPdfExportSource(
        fileName: String,
        htmlContent: String,
        @Suppress("UNUSED_PARAMETER") userPrompt: String = ""
    ): Boolean {
        val lower = fileName.lowercase(Locale.US)
        if (!lower.endsWith(".html") && !lower.endsWith(".htm")) return false
        // Strictly filename marker or explicit export marker ONLY — never prompt keyword guessing.
        return lower.endsWith("-pdf.html") ||
            lower.endsWith("_pdf.html") ||
            htmlContent.contains(PDF_EXPORT_MARKER, ignoreCase = true)
    }

    fun targetPdfFileName(htmlFileName: String): String {
        val stem = htmlFileName
            .substringBeforeLast('.')
            .removeSuffix("-pdf")
            .removeSuffix("_pdf")
            .trim('-', '_')
            .ifBlank { "document" }
        return "$stem.pdf"
    }
}

/**
 * Smart visibility policy for the Copy button below assistant messages.
 * Hidden on 1-line interview intros, Stop confirmations, and short card handoff captions.
 */
object ChatCopyButtonPolicy {
    private val MASTER_PROMPT_LANGS = setOf("prompt", "master-prompt", "master_prompt", "system-prompt", "system_prompt")

    /**
     * Strictly returns `false` for all normal conversational assistant messages.
     * Copy buttons appear ONLY in the top-right header of fenced code blocks & dedicated master-prompt blocks.
     * Regular messages use clean long-press single-message copy instead.
     */
    @Suppress("UNUSED_PARAMETER")
    fun shouldShowCopyButton(
        displayText: String,
        hasDeliverableCard: Boolean = false,
        isStreaming: Boolean = false,
        isStopConfirmation: Boolean = false
    ): Boolean = false

    fun isMasterPromptBlockLanguage(language: String): Boolean {
        return language.trim().lowercase(Locale.US) in MASTER_PROMPT_LANGS
    }

    fun shouldShowBlockCopyHeader(language: String): Boolean = true

    fun formatBlockHeaderLabel(language: String): String {
        val norm = language.trim().lowercase(Locale.US)
        return when (norm) {
            "prompt", "master-prompt", "master_prompt" -> "MASTER PROMPT"
            "system-prompt", "system_prompt" -> "SYSTEM PROMPT"
            else -> language.trim().ifBlank { "text" }.uppercase(Locale.US)
        }
    }

    /**
     * Strictly returns ONLY the single message's own clean text (never concatenates conversation history).
     */
    fun extractSingleMessageCopyPayload(cleanDisplayContent: String, fallbackMessageContent: String): String {
        return cleanDisplayContent.trim().ifBlank { fallbackMessageContent.trim() }
    }
}

/**
 * Sanitizes broken empty `(file:///)` Markdown links into clean plain text labels.
 */
object LinkSanitizer {
    private val BROKEN_FILE_LINK_RE = Regex("\\[([^\\]]+)\\]\\(\\s*file:///*\\s*\\)")
    private val BARE_EMPTY_FILE_URI_RE = Regex("\\(\\s*file:///*\\s*\\)")

    fun stripBrokenFileLinks(text: String): String {
        if (!text.contains("file://", ignoreCase = true)) return text
        var out = BROKEN_FILE_LINK_RE.replace(text) { it.groupValues[1] }
        out = BARE_EMPTY_FILE_URI_RE.replace(out, "")
        return out
    }
}
