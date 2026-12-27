package com.codegram.android.data

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Strictly sanitizes Antigravity CLI (`agy`) assistant text so raw `codegram-interview`
 * JSON payloads NEVER leak visibly into chat bubbles during live streaming or after completion.
 *
 * Also detects partial/in-progress interview blocks during streaming so the UI can show
 * a clean "Preparing questions..." status until the popup interview opens.
 */
object InterviewBlockSanitizer {
    const val PREPARING_QUESTIONS_LABEL = "Preparing questions..."

    private val COMPLETE_INTERVIEW_FENCE_RE = Regex(
        "```\\s*codegram[-_]interview[^\\n]*\\r?\\n[\\s\\S]*?```",
        RegexOption.IGNORE_CASE
    )

    private val PARTIAL_INTERVIEW_FENCE_RE = Regex(
        "```\\s*codegram[-_]interview[\\s\\S]*$",
        RegexOption.IGNORE_CASE
    )

    private val COMPLETE_ANY_FENCE_RE = Regex(
        "```\\s*(json)?[^\\n]*\\r?\\n([\\s\\S]*?)```",
        RegexOption.IGNORE_CASE
    )

    private val PARTIAL_JSON_FENCE_RE = Regex(
        "```\\s*json[^\\n]*\\r?\\n([\\s\\S]*)$",
        RegexOption.IGNORE_CASE
    )

    private val PARTIAL_UNTAGGED_FENCE_RE = Regex(
        "```\\s*\\r?\\n([\\s\\S]*)$"
    )

    private val QUESTIONS_KEY_RE = Regex("\"questions\"\\s*:", RegexOption.IGNORE_CASE)
    private val SCHEMA_KEY_RE = Regex(
        "\"(?:project_type|projectType|allow_custom|allowCustom|multi_select|multiSelect|options|choices)\"\\s*:",
        RegexOption.IGNORE_CASE
    )
    private val EXTRA_BLANK_LINES_RE = Regex("\\n{3,}")

    /**
     * Returns true when `text` contains the interview JSON schema signature.
     * Unrelated JSON snippets (package.json, API responses, Kotlin/Python code) return false.
     */
    fun hasInterviewSchemaKeys(text: String): Boolean {
        if (text.isBlank()) return false
        return QUESTIONS_KEY_RE.containsMatchIn(text) && SCHEMA_KEY_RE.containsMatchIn(text)
    }

    /**
     * Returns true when a fenced or raw interview block is still streaming (unclosed).
     */
    fun containsInProgressInterviewBlock(rawText: String): Boolean {
        if (rawText.isBlank()) return false
        val withoutComplete = COMPLETE_INTERVIEW_FENCE_RE.replace(rawText, "")
        if (PARTIAL_INTERVIEW_FENCE_RE.containsMatchIn(withoutComplete)) return true
        val partialFenceMatch = PARTIAL_JSON_FENCE_RE.find(withoutComplete)
        if (partialFenceMatch != null && hasInterviewSchemaKeys(partialFenceMatch.groupValues[1])) {
            return true
        }
        val untaggedMatch = PARTIAL_UNTAGGED_FENCE_RE.find(withoutComplete)
        if (untaggedMatch != null && hasInterviewSchemaKeys(untaggedMatch.groupValues[1])) {
            return true
        }
        return findUnclosedRawInterviewJsonStart(withoutComplete) >= 0
    }

    /**
     * Returns true when `rawText` contains any complete or partial interview block/JSON.
     */
    fun containsAnyInterviewSchema(rawText: String): Boolean {
        if (rawText.isBlank()) return false
        if (Regex("```\\s*codegram[-_]interview", RegexOption.IGNORE_CASE).containsMatchIn(rawText)) return true
        return hasInterviewSchemaKeys(rawText)
    }

    /**
     * Returns true when a completed message contains an interview block/JSON payload that
     * failed to parse or yielded 0 valid questions — so the UI NEVER silently swallows it
     * and instead renders an inline fallback card with Open Questions / Skip & Start Building.
     */
    fun containsUnparsedInterviewBlock(rawText: String): Boolean {
        if (!containsAnyInterviewSchema(rawText)) return false
        val (spec, _) = extractInterviewSpecFallback(rawText)
        return spec == null || spec.questions.isEmpty()
    }

    /**
     * Strips ALL complete and partial `codegram-interview` fences and raw interview JSON objects
     * from visible chat text while keeping normal `kotlin`, `python`, and unrelated `json` blocks intact.
     */
    fun sanitizeForDisplay(rawText: String): String {
        if (rawText.isBlank()) return rawText
        var text = COMPLETE_INTERVIEW_FENCE_RE.replace(rawText, "")
        text = PARTIAL_INTERVIEW_FENCE_RE.replace(text, "")

        // Remove complete fenced JSON / untagged blocks matching interview schema keys only
        text = COMPLETE_ANY_FENCE_RE.replace(text) { match ->
            val body = match.groupValues[2]
            if (hasInterviewSchemaKeys(body)) "" else match.value
        }

        // Remove partial/unclosed fenced JSON blocks matching interview schema keys
        val pJson = PARTIAL_JSON_FENCE_RE.find(text)
        if (pJson != null && hasInterviewSchemaKeys(pJson.groupValues[1])) {
            text = text.substring(0, pJson.range.first)
        }
        val pUntagged = PARTIAL_UNTAGGED_FENCE_RE.find(text)
        if (pUntagged != null && hasInterviewSchemaKeys(pUntagged.groupValues[1])) {
            text = text.substring(0, pUntagged.range.first)
        }

        // Remove complete unfenced raw JSON objects matching interview schema keys
        text = stripRawInterviewJsonObjects(text)

        // Remove unclosed streaming raw JSON object tail matching interview schema keys
        val unclosedIdx = findUnclosedRawInterviewJsonStart(text)
        if (unclosedIdx >= 0) {
            text = text.substring(0, unclosedIdx)
        }

        // Clean up orphan trailing partial fence like "```codeg" while streaming
        text = text.replace(Regex("```\\s*c(?:o(?:d(?:e(?:g(?:r(?:a(?:m(?:[-_]i(?:n(?:t(?:e(?:r(?:v(?:i(?:e(?:w)?)?)?)?)?)?)?)?)?)?)?)?)?)?)?)?\\s*$", RegexOption.IGNORE_CASE), "")

        return EXTRA_BLANK_LINES_RE.replace(text, "\n\n").trim()
    }

    /**
     * Extracts an [InterviewSpec] from either a fenced `codegram-interview` block OR a
     * fallback fenced `json` / raw unfenced JSON object containing the interview schema keys.
     * Always returns display-sanitized remaining text.
     */
    fun extractInterviewSpecFallback(rawText: String): Pair<InterviewSpec?, String> {
        val (primarySpec, _) = InterviewParser.extractInterviewBlock(rawText)
        if (primarySpec != null) {
            return primarySpec to sanitizeForDisplay(rawText)
        }
        // Fallback 1: fenced ```json ... ``` block with interview schema keys
        for (match in COMPLETE_ANY_FENCE_RE.findAll(rawText)) {
            val body = match.groupValues[2].trim()
            if (hasInterviewSchemaKeys(body)) {
                val parsed = InterviewParser.parseSpecJson(body)
                if (parsed != null) return parsed to sanitizeForDisplay(rawText)
            }
        }
        // Fallback 2: unfenced raw JSON object with interview schema keys
        for (obj in extractTopLevelJsonObjects(rawText)) {
            if (hasInterviewSchemaKeys(obj.second)) {
                val parsed = InterviewParser.parseSpecJson(obj.second)
                if (parsed != null) return parsed to sanitizeForDisplay(rawText)
            }
        }
        return null to sanitizeForDisplay(rawText)
    }

    private fun stripRawInterviewJsonObjects(input: String): String {
        val objects = extractTopLevelJsonObjects(input)
            .filter { hasInterviewSchemaKeys(it.second) }
        if (objects.isEmpty()) return input
        val sb = StringBuilder(input.length)
        var cursor = 0
        for ((range, _) in objects) {
            if (range.first > cursor) sb.append(input, cursor, range.first)
            cursor = (range.last + 1).coerceAtLeast(cursor)
        }
        if (cursor < input.length) sb.append(input, cursor, input.length)
        return sb.toString()
    }

    private fun findUnclosedRawInterviewJsonStart(input: String): Int {
        var idx = 0
        var inString = false
        var escape = false
        var depth = 0
        var openStart = -1
        while (idx < input.length) {
            val ch = input[idx]
            if (inString) {
                if (escape) {
                    escape = false
                } else if (ch == '\\') {
                    escape = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> {
                        if (depth == 0) openStart = idx
                        depth++
                    }
                    '}' -> {
                        if (depth > 0) {
                            depth--
                            if (depth == 0) openStart = -1
                        }
                    }
                }
            }
            idx++
        }
        if (depth > 0 && openStart >= 0) {
            val tail = input.substring(openStart)
            if (hasInterviewSchemaKeys(tail) ||
                Regex("\"project_type\"\\s*:", RegexOption.IGNORE_CASE).containsMatchIn(tail) ||
                Regex("\"projectType\"\\s*:", RegexOption.IGNORE_CASE).containsMatchIn(tail)
            ) {
                return openStart
            }
        }
        return -1
    }

    private fun extractTopLevelJsonObjects(input: String): List<Pair<IntRange, String>> {
        val out = mutableListOf<Pair<IntRange, String>>()
        var idx = 0
        var inString = false
        var escape = false
        var depth = 0
        var start = -1
        while (idx < input.length) {
            val ch = input[idx]
            if (inString) {
                if (escape) {
                    escape = false
                } else if (ch == '\\') {
                    escape = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> {
                        if (depth == 0) start = idx
                        depth++
                    }
                    '}' -> {
                        if (depth > 0) {
                            depth--
                            if (depth == 0 && start >= 0) {
                                out += (start..idx) to input.substring(start, idx + 1)
                                start = -1
                            }
                        }
                    }
                }
            }
            idx++
        }
        return out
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
