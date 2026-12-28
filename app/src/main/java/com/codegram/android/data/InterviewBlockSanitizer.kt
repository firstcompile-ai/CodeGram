package com.codegram.android.data

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Strictly sanitizes Antigravity CLI (`agy`) assistant text so raw `codegram-interview`
 * (or `codegram_interview`) fenced JSON payloads NEVER leak visibly into chat bubbles during
 * live streaming or after completion.
 *
 * Contract:
 * - Matches ONLY fenced ```codegram-interview / ```codegram_interview blocks, case-insensitively,
 *   including unclosed/mid-stream blocks before the closing fence.
 * - Normal fenced/unfenced JSON (even with "questions"/"options" keys) is left 100% untouched.
 * - Also detects in-progress interview blocks during streaming so UI can show a clean
 *   "Preparing questions..." status until the Style 3 popup interview opens.
 */
object InterviewBlockSanitizer {
    const val PREPARING_QUESTIONS_LABEL = "Preparing questions..."

    private val INTERVIEW_OPEN_TAG_RE = Regex(
        "```[ \\t]*codegram[-_]interview(?![A-Za-z0-9_-])",
        RegexOption.IGNORE_CASE
    )

    private val COMPLETE_INTERVIEW_FENCE_RE = Regex(
        "```[ \\t]*codegram[-_]interview(?![A-Za-z0-9_-])(?:[ \\t]+[^\\r\\n`{]*|[ \\t]*)(?:\\r?\\n|\\s*)([\\s\\S]*?)```",
        RegexOption.IGNORE_CASE
    )

    private val PARTIAL_INTERVIEW_FENCE_RE = Regex(
        "```[ \\t]*codegram[-_]interview(?![A-Za-z0-9_-])(?:[ \\t]+[^\\r\\n`{]*|[ \\t]*)(?:\\r?\\n|\\s*)([\\s\\S]*)$",
        RegexOption.IGNORE_CASE
    )

    private val EXTRA_BLANK_LINES_RE = Regex("\\n{3,}")

    private val QUESTIONS_KEY_RE = Regex("\"questions\"\\s*:", RegexOption.IGNORE_CASE)
    private val SCHEMA_KEY_RE = Regex(
        "\"(?:project_type|projectType|allow_custom|allowCustom|multi_select|multiSelect|options|choices)\"\\s*:",
        RegexOption.IGNORE_CASE
    )

    /**
     * Returns true when `text` contains the interview JSON schema signature.
     * Kept as a pure schema helper; it is NEVER used to scrape or strip normal JSON blocks.
     */
    fun hasInterviewSchemaKeys(text: String): Boolean {
        if (text.isBlank()) return false
        return QUESTIONS_KEY_RE.containsMatchIn(text) && SCHEMA_KEY_RE.containsMatchIn(text)
    }

    /**
     * Returns true when a fenced codegram-interview block is still streaming (opening tag
     * present before/without the closing fence), including partial opening tags at the tail.
     */
    fun containsInProgressInterviewBlock(rawText: String): Boolean {
        if (rawText.isBlank()) return false
        val withoutComplete = COMPLETE_INTERVIEW_FENCE_RE.replace(rawText, "")
        if (INTERVIEW_OPEN_TAG_RE.containsMatchIn(withoutComplete)) return true
        return findPartialInterviewTagStart(withoutComplete) >= 0
    }

    /**
     * Returns true when `rawText` contains any complete or partial codegram-interview fence.
     */
    fun containsAnyInterviewSchema(rawText: String): Boolean {
        if (rawText.isBlank()) return false
        if (INTERVIEW_OPEN_TAG_RE.containsMatchIn(rawText)) return true
        return findPartialInterviewTagStart(rawText) >= 0
    }

    /**
     * Returns true when a completed message contains a codegram-interview fence that failed
     * to parse or yielded 0 valid questions so the UI shows a short inline error + Retry button.
     */
    fun containsUnparsedInterviewBlock(rawText: String): Boolean {
        if (!containsAnyInterviewSchema(rawText)) return false
        val (spec, _) = extractInterviewSpecFallback(rawText)
        return spec == null || spec.questions.isEmpty()
    }

    /**
     * Strips ONLY complete, partial, and mid-stream ```codegram-interview /
     * ```codegram_interview fences (case-insensitive). Normal JSON/Kotlin/Python blocks remain
     * byte-for-byte identical.
     */
    fun sanitizeForDisplay(rawText: String): String {
        if (rawText.isBlank()) return rawText
        var text = COMPLETE_INTERVIEW_FENCE_RE.replace(rawText, "")
        text = PARTIAL_INTERVIEW_FENCE_RE.replace(text, "")
        val partialTagStart = findPartialInterviewTagStart(text)
        if (partialTagStart >= 0) {
            text = text.substring(0, partialTagStart)
        }
        return EXTRA_BLANK_LINES_RE.replace(text, "\n\n").trim()
    }

    /**
     * Extracts an [InterviewSpec] ONLY from a complete fenced ```codegram-interview or
     * ```codegram_interview block (case-insensitive). Normal JSON blocks are never parsed or
     * modified. Always returns display-sanitized remaining text.
     */
    fun extractInterviewSpecFallback(rawText: String): Pair<InterviewSpec?, String> {
        for (match in COMPLETE_INTERVIEW_FENCE_RE.findAll(rawText)) {
            val body = match.groupValues[1].trim()
            if (body.isEmpty()) continue
            val parsed = InterviewParser.parseSpecJson(body)
            if (parsed != null) {
                return parsed to sanitizeForDisplay(rawText)
            }
        }
        // Completed reply may omit the trailing ``` fence after valid JSON; recover safely.
        val partialMatch = PARTIAL_INTERVIEW_FENCE_RE.find(rawText)
        if (partialMatch != null) {
            val body = partialMatch.groupValues[1].trim()
            if (body.startsWith("{") && body.endsWith("}")) {
                val parsed = InterviewParser.parseSpecJson(body)
                if (parsed != null) {
                    return parsed to sanitizeForDisplay(rawText)
                }
            }
        }
        return null to sanitizeForDisplay(rawText)
    }

    /**
     * Detects an orphan trailing partial opening fence such as "```codegram-in" while tokens
     * stream in, without ever touching unrelated fences.
     */
    private fun findPartialInterviewTagStart(input: String): Int {
        val lower = input.lowercase()
        val tags = listOf("codegram-interview", "codegram_interview")
        var searchFrom = 0
        while (true) {
            val idx = lower.indexOf("```", searchFrom)
            if (idx < 0) return -1
            searchFrom = idx + 3
            // Only consider a partial opening fence at the very tail of the visible text.
            var cursor = idx + 3
            while (cursor < input.length && (input[cursor] == ' ' || input[cursor] == '\t')) cursor++
            val tail = lower.substring(cursor)
            if (tail.isEmpty()) continue
            if (tail.contains('\n') || tail.contains('\r')) continue
            val isPartialTag = tags.any { tag -> tail.length < tag.length && tag.startsWith(tail) }
            if (isPartialTag) return idx
        }
    }
}

/**
 * Atomic single-fire guard + dispatch plan builder for interview completion / skip actions.
 * Prevents double taps, duplicate summary cards, internal prompt leaks, and interview re-trigger loops.
 */
data class InterviewDispatchPayload(
    val visibleSummaryCard: String,
    val hiddenBackendPrompt: String,
    val bypassInterviewGate: Boolean = true,
    val skipUserMessageInsert: Boolean = true
)

class InterviewDispatchGuard {
    private val inFlight = AtomicBoolean(false)

    fun tryAcquire(): Boolean = inFlight.compareAndSet(false, true)

    fun reset() {
        inFlight.set(false)
    }

    fun isLocked(): Boolean = inFlight.get()

    /**
     * Auto-cancels any pending popup interview immediately when the user sends a direct
     * text reply OR a deliverable file has already been generated for that request.
     */
    fun shouldAutoCancelPendingInterview(
        hasPendingInterview: Boolean,
        hasDirectUserReply: Boolean,
        hasDeliverableCreated: Boolean
    ): Boolean {
        return hasPendingInterview && (hasDirectUserReply || hasDeliverableCreated)
    }

    fun buildPayload(
        state: InterviewWizardState,
        sessionMode: SessionMode = SessionMode.TASK
    ): InterviewDispatchPayload {
        val visible = InterviewParser.buildLockedRequirementsMarkdown(
            spec = state.spec,
            answers = state.answers,
            skipped = state.skipped,
            awaitingConfirmation = false
        )
        val hidden = InterviewParser.buildKickoffPrompt(
            originalRequest = state.originalPrompt,
            spec = state.spec,
            answers = state.answers,
            skipped = state.skipped,
            sessionMode = sessionMode
        )
        return InterviewDispatchPayload(
            visibleSummaryCard = visible,
            hiddenBackendPrompt = hidden,
            bypassInterviewGate = true,
            skipUserMessageInsert = true
        )
    }
}
