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
    private val PDF_INTENT_RE = Regex("(?i)\\b(pdf|resume|cv|handbook|guide|report|ebook|brochure|invoice)\\b")
    private val HTML_INTENT_RE = Regex("(?i)\\b(html|website|landing\\s*page|portfolio|web\\s*page|dashboard)\\b")
    private val MD_INTENT_RE = Regex("(?i)\\b(master\\s*prompt|markdown|\\.md|guide\\s+doc)\\b")
    private val CREATE_DOC_VERB_RE = Regex("(?i)\\b(create|generate|make|build|write|bana|banao|bana\\s*do|bana\\s*de|likho|export|pdf|html|document)\\b")
    private val FILE_EXT_RE = Regex("(?i)\\.(pdf|html|htm|md|txt)\\b")

    fun resolveCardState(
        sessionMode: SessionMode,
        isStreaming: Boolean,
        userPrompt: String,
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
        userPrompt: String,
        toolSteps: List<ToolStep>
    ): DeliverableCardState.CreatingDocument? {
        // Prefer real active tool target file when present
        val activeFileStep = toolSteps.lastOrNull { step ->
            val target = "${step.label} ${step.command}"
            FILE_EXT_RE.containsMatchIn(target) &&
                !target.contains(".py", ignoreCase = true) &&
                !target.contains(".sh", ignoreCase = true)
        }
        if (activeFileStep != null) {
            val ext = FILE_EXT_RE.find("${activeFileStep.label} ${activeFileStep.command}")
                ?.groupValues?.get(1)?.lowercase(Locale.US).orEmpty()
            val fileName = Regex("([A-Za-z0-9._-]+\\.(?:pdf|html|htm|md|txt))", RegexOption.IGNORE_CASE)
                .find("${activeFileStep.label} ${activeFileStep.command}")?.groupValues?.get(1).orEmpty()
            val title = if (fileName.isNotBlank()) CanvasArtifactLogic.deriveHumanTitle(fileName) else defaultTitleForExt(ext)
            return buildCreatingForExt(ext, title)
        }

        val prompt = userPrompt.trim()
        if (prompt.isEmpty() || !CREATE_DOC_VERB_RE.containsMatchIn(prompt)) return null
        return when {
            PDF_INTENT_RE.containsMatchIn(prompt) && (prompt.contains("pdf", ignoreCase = true) || CREATE_DOC_VERB_RE.containsMatchIn(prompt)) ->
                buildCreatingForExt("pdf", "PDF Document")
            HTML_INTENT_RE.containsMatchIn(prompt) ->
                buildCreatingForExt("html", "HTML Preview")
            MD_INTENT_RE.containsMatchIn(prompt) ->
                buildCreatingForExt("md", "Markdown Document")
            else -> null
        }
    }

    private fun buildCreatingForExt(ext: String, title: String): DeliverableCardState.CreatingDocument {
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
                statusText = "Creating document..."
            )
            "md" -> DeliverableCardState.CreatingDocument(
                typeLabel = "Markdown",
                badgeText = "MD",
                title = title,
                statusText = "Creating document..."
            )
            else -> DeliverableCardState.CreatingDocument(
                typeLabel = "Document",
                badgeText = "TXT",
                title = title,
                statusText = "Creating document..."
            )
        }
    }

    private fun defaultTitleForExt(ext: String): String = when (ext) {
        "pdf" -> "PDF Document"
        "html", "htm" -> "Web Page"
        "md" -> "Markdown Document"
        else -> "Document"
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
            appendLine("- For PDF requests (`.pdf`): DO NOT install/run WeasyPrint, ReportLab, raw Python PDF byte encoders, or render PNG verification loops.")
            appendLine("- Instead, write ONE clean, self-contained, print-styled HTML + CSS document (`@page { size: A4; margin: 14mm; }`, clean typography, tables, metric cards, full Unicode/Hindi/Hinglish font support) with `<!-- codegram-pdf-export -->` at the top and filename `<slug>-pdf.html` in ONE single turn. CodeGram converts it natively on-device into a crisp vector `.pdf` in < 1.5s.")
            appendLine("- For HTML websites, `.md`, `.txt`, `.json`, `.csv`: write the REAL non-empty file cleanly in your current working directory (self-contained responsive HTML/CSS/JS, zero localhost server required).")
            appendLine("- STRICTLY keep your chat reply to a warm, concise 1 to 2 line summary in the user's language (for example, that the document is ready and asking if they want edits or extra sections).")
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
        val formatted = rawThoughtText
            .replace("\r\n", "\n")
            .replace(Regex("(?m)^#{1,6}\\s*"), "")
            .replace(Regex("(?m)^\\s*[-*+]\\s+"), "")
            .replace(Regex("[*`~]+|__+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (formatted.isNotBlank()) {
            val tail = if (formatted.length > 150) {
                formatted.takeLast(150).substringAfter(' ', formatted.takeLast(150))
            } else formatted
            val clean = tail.trim().trimEnd('.')
            if (clean.isNotBlank()) "$clean..." else heldThoughtText
        } else {
            heldThoughtText
        }
    }
}

/**
 * Detects HTML files generated as fast print-styled sources for on-device native HTML-to-PDF conversion.
 */
object NativePdfExportDetector {
    const val PDF_EXPORT_MARKER = "<!-- codegram-pdf-export -->"

    fun isHtmlPdfExportSource(fileName: String, htmlContent: String, userPrompt: String = ""): Boolean {
        val lower = fileName.lowercase(Locale.US)
        if (!lower.endsWith(".html") && !lower.endsWith(".htm")) return false
        if (lower.endsWith("-pdf.html") || lower.endsWith("_pdf.html")) return true
        if (htmlContent.contains(PDF_EXPORT_MARKER, ignoreCase = true)) return true
        if (userPrompt.contains("pdf", ignoreCase = true) && !userPrompt.contains("website", ignoreCase = true)) {
            return true
        }
        return false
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
    private val STOP_CONFIRM_RE = Regex("(?i)^(stopped|cancelled|canceled|rok diya|band kar diya|task stopped)\\b")
    private val INTERVIEW_INTRO_RE = Regex("(?i)(quick questions|kuch sawal|bas yeh details|yeh details bata|answer a few|tailor this for you|pehle kuch)")
    private val MULTI_SECTION_SPEC_RE = Regex("(?m)^(#{1,3}\\s+|\\d+\\.\\s+|[-*]\\s+)")

    const val MIN_LONG_COPY_CHARS = 280
    const val MIN_LONG_COPY_LINES = 5

    fun shouldShowCopyButton(
        displayText: String,
        hasDeliverableCard: Boolean = false,
        isStreaming: Boolean = false,
        isStopConfirmation: Boolean = false
    ): Boolean {
        if (isStreaming) return false
        val trimmed = displayText.trim()
        if (trimmed.isEmpty()) return false
        if (isStopConfirmation || (trimmed.length <= 80 && STOP_CONFIRM_RE.containsMatchIn(trimmed))) {
            return false
        }
        val lines = trimmed.lines().filter { it.isNotBlank() }
        // Hide Copy on short 1-line interview intros
        if (lines.size <= 1 && trimmed.length <= 140 && INTERVIEW_INTRO_RE.containsMatchIn(trimmed)) {
            return false
        }
        // Hide Copy on short handoff captions paired with a Canvas Deliverable CardView
        if (hasDeliverableCard && lines.size <= 2 && trimmed.length <= 220 && !trimmed.contains("```")) {
            return false
        }
        // Strict rule: message-level Copy ONLY appears for substantive/long replies or structured specs/prompts.
        if (trimmed.length >= MIN_LONG_COPY_CHARS) return true
        if (lines.size >= MIN_LONG_COPY_LINES) return true
        val sectionHits = MULTI_SECTION_SPEC_RE.findAll(trimmed).count()
        if (sectionHits >= 3 && trimmed.length >= 120) return true
        return false
    }

    /**
     * Strictly returns ONLY the single message's own clean text (never concatenates conversation history).
     */
    fun extractSingleMessageCopyPayload(cleanDisplayContent: String, fallbackMessageContent: String): String {
        val candidate = cleanDisplayContent.trim().ifBlank { fallbackMessageContent.trim() }
        return candidate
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
