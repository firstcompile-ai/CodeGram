package com.codegram.android.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class InterviewQuestion(
    val id: String,
    val text: String,
    val options: List<String> = emptyList(),
    val multiSelect: Boolean = false,
    val allowCustom: Boolean = true,
    val placeholder: String = "Type custom answer..."
)

data class InterviewSpec(
    val projectType: String = "project",
    val title: String = "Quick Requirements",
    val language: String = "en",
    val questions: List<InterviewQuestion> = emptyList()
)

data class InterviewAnswer(
    val questionId: String,
    val questionText: String,
    val selectedOptions: List<String>,
    val customText: String
) {
    fun formatValue(): String {
        val parts = buildList {
            addAll(selectedOptions.map { it.trim() }.filter { it.isNotEmpty() })
            val custom = customText.trim()
            if (custom.isNotEmpty()) add(custom)
        }
        return parts.joinToString(", ").ifBlank { "Skipped (use best judgment)" }
    }
}

data class InterviewWizardState(
    val spec: InterviewSpec,
    val originalPrompt: String = "",
    val currentIndex: Int = 0,
    val answers: List<InterviewAnswer> = emptyList(),
    val completed: Boolean = false,
    val skipped: Boolean = false
) {
    val totalQuestions: Int get() = spec.questions.size
    val currentQuestion: InterviewQuestion?
        get() = if (!completed && currentIndex in spec.questions.indices) spec.questions[currentIndex] else null
    val progressLabel: String
        get() = if (totalQuestions <= 0) "0 / 0" else "${(currentIndex + 1).coerceAtMost(totalQuestions)} / $totalQuestions"
    val progressFraction: Float
        get() = if (totalQuestions <= 0) 0f else ((currentIndex + 1).coerceAtMost(totalQuestions).toFloat() / totalQuestions.toFloat()).coerceIn(0f, 1f)
    val isLastQuestion: Boolean get() = totalQuestions > 0 && currentIndex >= totalQuestions - 1

    fun answerFor(questionId: String): InterviewAnswer? =
        answers.firstOrNull { it.questionId == questionId }

    private fun upsertAnswer(entry: InterviewAnswer): List<InterviewAnswer> {
        val idx = answers.indexOfFirst { it.questionId == entry.questionId }
        return if (idx >= 0) {
            answers.toMutableList().apply { set(idx, entry) }
        } else {
            answers + entry
        }
    }

    fun submitCurrentAnswer(selectedOptions: List<String>, customText: String): InterviewWizardState {
        val q = currentQuestion ?: return copy(completed = true)
        val entry = InterviewAnswer(
            questionId = q.id,
            questionText = q.text,
            selectedOptions = selectedOptions.distinct(),
            customText = customText.trim()
        )
        val nextAnswers = upsertAnswer(entry)
        return if (currentIndex + 1 >= totalQuestions) {
            copy(answers = nextAnswers, completed = true, skipped = false)
        } else {
            copy(currentIndex = currentIndex + 1, answers = nextAnswers, completed = false)
        }
    }

    fun stepBack(selectedOptions: List<String>, customText: String): InterviewWizardState {
        if (currentIndex <= 0) return this
        val q = currentQuestion
        val nextAnswers = if (q != null && (selectedOptions.isNotEmpty() || customText.isNotBlank())) {
            upsertAnswer(
                InterviewAnswer(
                    questionId = q.id,
                    questionText = q.text,
                    selectedOptions = selectedOptions.distinct(),
                    customText = customText.trim()
                )
            )
        } else {
            answers
        }
        return copy(currentIndex = currentIndex - 1, answers = nextAnswers, completed = false, skipped = false)
    }

    fun skipAndBuildNow(): InterviewWizardState {
        return copy(completed = true, skipped = true)
    }
}

/**
 * Mandatory Pre-Generation Interview Gate supporting English, Hinglish, and Hindi Devanagari.
 * Detects underspecified Master Prompt, App, Website, and Project Specification requests
 * regardless of verb-first or noun-first word order, while honoring explicit skip phrases.
 */
object InterviewTriggerDetector {
    private val SIMPLE_CHAT_RE = Regex(
        "(?i)^\\s*(hi|hello|hey|thanks|thank\\s+you|ok|okay|yes|no|bye|kya\\s+haal|namaste|sup|yo)[!.\\s]*$"
    )

    private val SKIP_INTERVIEW_RE = Regex(
        "(?i)\\b(skip\\s*(the\\s*)?interview|without\\s*(an?\\s*)?interview|no\\s+interview|bypass\\s+interview|interview\\s+mat\\s+lo|bina\\s+interview|seedhe\\s+prompt\\s+do|skip\\s*&\\s*(generate|build))\\b|इंटरव्यू\\s*मत\\s*लो|बिना\\s*इंटरव्यू|सीधे\\s*प्रॉम्प्ट\\s*दो"
    )

    private val MASTER_PROMPT_RE = Regex(
        "(?i)\\b(master\\s*prompt|system\\s*prompt|prompt\\s+banana|prompt\\s+banao|prompt\\s+bana\\s*do|prompt\\s+bana\\s*de|prompt\\s+do|prompt\\s+likho|prompt\\s+chahiye|ka\\s+prompt|ki\\s+prompt|ke\\s+liye\\s+prompt|(create|generate|write|make|draft)\\s+(a|an|me|the)?\\s*\\w*\\s*prompt)\\b|मास्टर\\s*प्रॉम्प्ट|प्रॉम्प्ट\\s*(बनाना|बनाओ|बना\\s*दो|दो|लिखो|चाहिए)"
    )

    private val VERB_FIRST_COMPLEX_RE = Regex(
        "(?i)\\b(build|create|make|develop|design|generate|write|bana|banao|bana\\s*do|bana\\s*de|likho)\\b.{0,45}\\b(android\\s*app|app|apk|website|web\\s*app|landing\\s*page|portfolio|dashboard|master\\s*prompt|system\\s*prompt|prompt|pdf|notes|resume|cv|guide|handbook|report|document|proposal|ebook|html|\\.md|\\.pdf|\\.txt|\\.html|script|tool|bot|extension|game|saas|clone)\\b"
    )

    private val NOUN_FIRST_COMPLEX_RE = Regex(
        "(?i)\\b(android\\s*app|app|apk|website|web\\s*app|landing\\s*page|portfolio|dashboard|pdf|notes|resume|cv|guide|handbook|report|document|proposal|ebook|game|saas|tool|\\.md|\\.pdf|\\.txt|\\.html)\\b.{0,30}\\b(bana|banana|banani|banwana|banao|bana\\s*do|bana\\s*de|chahiye|ka\\s*plan|ka\\s*spec|specification|blueprint)\\b|ऐप\\s*(बनाना|बनाओ|बना\\s*दो|बना)|वेबसाइट\\s*(बनाना|बनाओ|बना\\s*दो|बना)|पीडीएफ\\s*(बनाना|बनाओ|बना\\s*दो|बना)"
    )

    private val EXPLICIT_INTERVIEW_RE = Regex(
        "(?i)\\b(interview\\s+lo|ask\\s+me\\s+questions|pehle\\s+sawal\\s+pucho|sawal\\s+pucho)\\b|इंटरव्यू\\s*लो|सवाल\\s*पूछो"
    )

    private val CONFIRM_REPLY_RE = Regex(
        "(?i)^\\s*(yes|yep|yeah|ok|okay|haan|ha|han|confirm|proceed|start|go\\s+ahead|generate|generate\\s+prompt|generate\\s+master\\s+prompt|prompt\\s+do|build\\s+now|bana\\s*do|theek\\s+hai|thik\\s+hai|done|chalo|shuru\\s+karo|हां|हाँ|प्रॉम्प्ट\\s*दो|बना\\s*दो|ठीक\\s*है)[!.\\s]*$"
    )

    fun shouldSkipInterview(prompt: String): Boolean {
        return SKIP_INTERVIEW_RE.containsMatchIn(prompt)
    }

    fun isMasterPromptRequest(prompt: String): Boolean {
        return MASTER_PROMPT_RE.containsMatchIn(prompt)
    }

    fun isMasterPromptProject(projectType: String, originalPrompt: String = ""): Boolean {
        if (projectType.contains("prompt", ignoreCase = true)) return true
        return originalPrompt.isNotBlank() && isMasterPromptRequest(originalPrompt)
    }

    fun isConfirmationReply(prompt: String): Boolean {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return false
        val wordCount = trimmed.split(Regex("\\s+")).size
        if (wordCount > 8) return false
        return CONFIRM_REPLY_RE.matches(trimmed)
    }

    private val EXPLICIT_TECH_STACK_RE = Regex(
        "(?i)\\b(kotlin|jetpack\\s*compose|compose|material\\s*3|room|sqlite|android|gradle|react|next\\.?js|vue|svelte|typescript|javascript|tailwind|vite|flutter|dart|node\\.?js|express|python|fastapi|django|flask|postgres|postgresql|rest\\s*api|graphql|mvvm|clean\\s*architecture)\\b"
    )

    private val EXPLICIT_FEATURES_RE = Regex(
        "(?i)\\b(features?|screens?|login|auth|authentication|dashboard|crud|dark\\s*mode|light\\s*mode|offline|sync|notifications?|export|import|search|filter|settings|charts?|analytics|cart|checkout|payments?|notes?|todo|tasks?|habits?|reminders?|timer|calendar|editor|gallery|profile)\\b"
    )

    private val EXPLICIT_WORKFLOW_RE = Regex(
        "(?i)\\b(github\\s*actions?|workflow|ci/cd|\\bci\\b|repo|repository|branch|apk|debug\\s*build|release\\s*build|assembleDebug|push\\s+to|deploy|package\\s+name|com\\.[a-z0-9_]+\\.[a-z0-9_]+|end-to-end|immediately|start\\s+coding)\\b"
    )

    private val EXPLICIT_NAME_RE = Regex(
        "(?i)(\\b(named|called|app\\s*name|project\\s*name|repo\\s*name|naam)\\s+[\"']?[a-zA-Z0-9][a-zA-Z0-9 _-]{1,36}|\\b[a-zA-Z0-9_.-]+/[a-zA-Z0-9_.-]+\\b|\"[A-Z][a-zA-Z0-9 ]{2,28}\")"
    )

    /**
     * Returns true when the user ALREADY supplied concrete app details (name, tech stack,
     * features, and/or workflow) so `agy` should create the repo and start coding immediately
     * instead of blocking behind an unnecessary interview.
     */
    fun hasConcreteBuildSpec(prompt: String): Boolean {
        val trimmed = prompt.trim()
        if (trimmed.length < 40) return false
        var signals = 0
        if (EXPLICIT_TECH_STACK_RE.findAll(trimmed).count() >= 1) signals++
        if (EXPLICIT_FEATURES_RE.findAll(trimmed).count() >= 2) signals++
        if (EXPLICIT_WORKFLOW_RE.containsMatchIn(trimmed)) signals++
        if (EXPLICIT_NAME_RE.containsMatchIn(trimmed)) signals++
        val hasStructuredBullets = Regex("(?m)^\\s*(?:[-*]|\\d+\\.)\\s+\\S+").findAll(trimmed).count() >= 2
        if (hasStructuredBullets && signals >= 2) return true
        return signals >= 3
    }

    fun shouldTriggerPopupInterview(prompt: String): Boolean {
        val trimmed = prompt.trim()
        if (trimmed.length < 8) return false
        if (SIMPLE_CHAT_RE.matches(trimmed)) return false
        if (trimmed.contains(InterviewParser.LOCKED_CARD_MARKER)) return false
        if (trimmed.contains("Do NOT emit another `codegram-interview` block")) return false
        if (trimmed.contains("Do NOT emit another `codegram_interview` block")) return false
        if (trimmed.contains("Confirmed user requirements (LOCKED):")) return false
        if (shouldSkipInterview(trimmed)) return false
        if (EXPLICIT_INTERVIEW_RE.containsMatchIn(trimmed)) return true
        // Concrete detailed specs start coding immediately without blocking behind an interview
        if (hasConcreteBuildSpec(trimmed)) return false
        return MASTER_PROMPT_RE.containsMatchIn(trimmed) ||
            VERB_FIRST_COMPLEX_RE.containsMatchIn(trimmed) ||
            NOUN_FIRST_COMPLEX_RE.containsMatchIn(trimmed)
    }

    fun slugifyTitle(title: String, fallback: String = "master-prompt"): String {
        val slug = title.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(48)
            .trim('-')
        return slug.ifBlank { fallback }
    }
}

/**
 * Adaptive Bottom-Sheet Interview Engine powered by 100% real `agy` deep thinking.
 * Parses fenced ```` ```codegram-interview ``` ```` JSON payloads, prevents duplicate questions,
 * builds Locked Requirements Summary Cards, and generates the kickoff build prompt.
 */
object InterviewParser {
    const val LOCKED_CARD_MARKER = "[CodeGram Locked Requirements]"
    const val BYPASS_EXECUTION_DIRECTIVE =
        "[CodeGram Execution Directive] Interview is already finalized/skipped. Produce the real requested deliverable file now. Do NOT output any codegram-interview JSON or ask more questions."

    private val INTERVIEW_FENCE_RE = Regex(
        "```[ \\t]*codegram[-_]interview(?![A-Za-z0-9_-])(?:[ \\t]+[^\\r\\n`{]*|[ \\t]*)(?:\\r?\\n|\\s*)([\\s\\S]*?)```",
        RegexOption.IGNORE_CASE
    )

    private val INNER_JSON_FENCE_RE = Regex("^```(?:json)?\\s*\\r?\\n([\\s\\S]*?)\\r?\\n```$", RegexOption.IGNORE_CASE)

    @Volatile
    var lastParseFailureDiagnostic: String = ""
        private set

    private fun recordParseFailure(reason: String, rawSnippet: String) {
        val flattened = rawSnippet
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
        val masked = runCatching { com.codegram.android.agents.SecretMasker.mask(flattened) }.getOrDefault(flattened)
        val diag = "codegram-interview parse failed ($reason): ${masked.take(180)}"
        lastParseFailureDiagnostic = diag
        runCatching { android.util.Log.w("CodeGramInterview", diag) }
    }

    fun normalizeJsonForParsing(rawJson: String): String {
        var cleaned = rawJson.trim()
            .removePrefix("\uFEFF")
            .replace("\u200B", "")
            .replace("\u200C", "")
            .replace("\u200D", "")
            .replace("\u00A0", " ")
        INNER_JSON_FENCE_RE.find(cleaned)?.let { inner ->
            cleaned = inner.groupValues[1].trim()
        }
        // Normalize curly quotes emitted by small/low-effort models to standard ASCII quotes.
        cleaned = cleaned
            .replace('\u201C', '"')
            .replace('\u201D', '"')
            .replace('\u2018', '\'')
            .replace('\u2019', '\'')
        // Extract balanced top-level {...} object if model added stray prose inside the fence.
        val firstBrace = cleaned.indexOf('{')
        val lastBrace = cleaned.lastIndexOf('}')
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            cleaned = cleaned.substring(firstBrace, lastBrace + 1)
        }
        return repairLowEffortJson(cleaned).trim()
    }

    /**
     * State-machine JSON repair strictly for content already extracted from a `codegram-interview`
     * fence: strips `//` & block comments outside strings, normalizes single-quoted delimiters
     * and Python literals (`True`/`False`/`None`), escapes literal control chars & unescaped inner
     * double quotes in string values, and drops trailing commas outside strings.
     */
    private fun repairLowEffortJson(input: String): String {
        val out = StringBuilder(input.length + 16)
        var i = 0
        val n = input.length
        var inString = false
        var stringDelim = '"'

        fun isJsonBoundaryAfterCloseQuote(pos: Int): Boolean {
            var p = pos
            while (p < n && (input[p] == ' ' || input[p] == '\t')) p++
            if (p >= n) return true
            val next = input[p]
            if (next == ',' || next == '}' || next == ']' || next == ':') return true
            if (next == '\n' || next == '\r') {
                while (p < n && (input[p] == ' ' || input[p] == '\t' || input[p] == '\n' || input[p] == '\r')) p++
                if (p >= n) return true
                val afterNl = input[p]
                return afterNl == '}' || afterNl == ']' || afterNl == '"' || afterNl == '\''
            }
            return false
        }

        while (i < n) {
            val ch = input[i]
            if (inString) {
                when {
                    ch == '\\' && i + 1 < n -> {
                        val esc = input[i + 1]
                        if (stringDelim == '\'' && esc == '\'') {
                            out.append('\'')
                        } else if (stringDelim == '"' && esc == '"') {
                            out.append("\\\"")
                        } else {
                            out.append(ch).append(esc)
                        }
                        i += 2
                    }
                    ch == stringDelim -> {
                        if (isJsonBoundaryAfterCloseQuote(i + 1)) {
                            out.append('"')
                            inString = false
                        } else {
                            // Unescaped inner quote inside label/value (common on low-effort models).
                            out.append("\\\"")
                        }
                        i++
                    }
                    ch == '"' && stringDelim == '\'' -> {
                        out.append("\\\"")
                        i++
                    }
                    ch == '\n' -> {
                        out.append("\\n")
                        i++
                    }
                    ch == '\r' -> {
                        i++
                    }
                    ch == '\t' -> {
                        out.append("\\t")
                        i++
                    }
                    else -> {
                        out.append(ch)
                        i++
                    }
                }
            } else {
                when {
                    ch == '/' && i + 1 < n && input[i + 1] == '/' -> {
                        i += 2
                        while (i < n && input[i] != '\n') i++
                    }
                    ch == '/' && i + 1 < n && input[i + 1] == '*' -> {
                        i += 2
                        while (i + 1 < n && !(input[i] == '*' && input[i + 1] == '/')) i++
                        i = (i + 2).coerceAtMost(n)
                    }
                    ch == '"' || ch == '\'' -> {
                        inString = true
                        stringDelim = ch
                        out.append('"')
                        i++
                    }
                    ch == ',' -> {
                        var p = i + 1
                        while (p < n && input[p].isWhitespace()) p++
                        if (p < n && (input[p] == '}' || input[p] == ']')) {
                            // Skip trailing comma outside string.
                            i++
                        } else {
                            out.append(ch)
                            i++
                        }
                    }
                    ch.isLetter() -> {
                        val start = i
                        while (i < n && (input[i].isLetterOrDigit() || input[i] == '_')) i++
                        val word = input.substring(start, i)
                        when (word) {
                            "True" -> out.append("true")
                            "False" -> out.append("false")
                            "None" -> out.append("null")
                            else -> out.append(word)
                        }
                    }
                    else -> {
                        out.append(ch)
                        i++
                    }
                }
            }
        }
        return out.toString()
    }

    private fun optFlexibleBool(o: JSONObject?, keys: List<String>, defaultValue: Boolean): Boolean {
        if (o == null) return defaultValue
        for (k in keys) {
            if (!o.has(k) || o.isNull(k)) continue
            val v = o.opt(k)
            if (v is Boolean) return v
            if (v is Number) return v.toInt() != 0
            val s = v?.toString()?.trim()?.lowercase(Locale.US).orEmpty()
            if (s in setOf("true", "1", "yes")) return true
            if (s in setOf("false", "0", "no")) return false
        }
        return defaultValue
    }

    fun extractInterviewBlock(rawText: String): Pair<InterviewSpec?, String> {
        val match = INTERVIEW_FENCE_RE.find(rawText) ?: return null to rawText
        val jsonStr = match.groupValues[1].trim()
        val spec = parseSpecJson(jsonStr) ?: return null to rawText
        val cleaned = rawText.removeRange(match.range).trim()
        return spec to cleaned
    }

    fun parseSpecJson(rawJson: String): InterviewSpec? {
        if (rawJson.isBlank()) {
            recordParseFailure("empty_body", rawJson)
            return null
        }
        val normalized = normalizeJsonForParsing(rawJson)
        val candidates = listOf(rawJson.trim(), normalized).distinct()
        var lastError = "unknown"
        for (candidate in candidates) {
            val result = runCatching {
                val top = JSONObject(candidate)
                val root = if (top.optJSONArray("questions") == null) {
                    listOf("interview", "spec", "data", "payload")
                        .firstNotNullOfOrNull { top.optJSONObject(it) }
                        ?: top
                } else {
                    top
                }
                val arr = root.optJSONArray("questions")
                    ?: root.optJSONArray("items")
                    ?: root.optJSONArray("prompts")
                    ?: run {
                        lastError = "missing_questions_array"
                        return@runCatching null
                    }
                val seen = mutableSetOf<String>()
                val questions = mutableListOf<InterviewQuestion>()
                for (i in 0 until arr.length()) {
                    val rawItem = arr.opt(i) ?: continue
                    val o = rawItem as? JSONObject
                    val text = if (o != null) {
                        listOf("text", "question", "prompt", "label", "title")
                            .firstNotNullOfOrNull { key -> o.optString(key, "").trim().takeIf { it.isNotEmpty() } }
                            .orEmpty()
                    } else {
                        (rawItem as? String)?.trim().orEmpty()
                    }
                    if (text.isEmpty()) continue
                    val norm = text.lowercase(Locale.US).replace(Regex("[^a-z0-9\\u0900-\\u097f]+"), " ").trim()
                    if (!seen.add(norm)) continue
                    val optsRaw = o?.let { obj ->
                        listOf("options", "choices", "answers", "suggested_options", "suggestions")
                            .firstNotNullOfOrNull { key -> if (obj.has(key) && !obj.isNull(key)) obj.opt(key) else null }
                    }
                    val opts = when (optsRaw) {
                        is JSONArray -> buildList {
                            for (j in 0 until optsRaw.length()) {
                                val optItem = optsRaw.opt(j)
                                val s = when (optItem) {
                                    is JSONObject -> listOf("label", "title", "text", "value", "name")
                                        .firstNotNullOfOrNull { k -> optItem.optString(k, "").trim().takeIf { it.isNotEmpty() } }
                                        .orEmpty()
                                    else -> optItem?.toString()?.trim().orEmpty()
                                }
                                if (s.isNotEmpty() && s !in this) add(s)
                            }
                        }
                        is String -> optsRaw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                        else -> emptyList()
                    }
                    val typeStr = o?.optString("type", "").orEmpty().lowercase(Locale.US)
                    val isMulti = optFlexibleBool(
                        o,
                        listOf("multi_select", "multiSelect", "multiple"),
                        defaultValue = typeStr in setOf("multi", "multiple", "checkbox", "multi_select")
                    )
                    questions += InterviewQuestion(
                        id = o?.optString("id", "q${i + 1}")?.ifBlank { "q${i + 1}" } ?: "q${i + 1}",
                        text = text,
                        options = opts,
                        multiSelect = isMulti,
                        allowCustom = optFlexibleBool(o, listOf("allow_custom", "allowCustom", "custom", "allow_other"), defaultValue = true),
                        placeholder = o?.optString("placeholder", "Type custom answer...")?.ifBlank { "Type custom answer..." } ?: "Type custom answer..."
                    )
                }
                if (questions.isEmpty()) {
                    lastError = "zero_valid_questions"
                    return@runCatching null
                }
                InterviewSpec(
                    projectType = root.optString("project_type", root.optString("projectType", "project")).ifBlank { "project" },
                    title = root.optString("title", "Quick Requirements").ifBlank { "Quick Requirements" },
                    language = root.optString("language", "en").ifBlank { "en" },
                    questions = questions.take(15)
                )
            }
            val parsed = result.getOrNull()
            if (parsed != null) return parsed
            result.exceptionOrNull()?.let { ex ->
                lastError = "${ex::class.java.simpleName}: ${ex.message.orEmpty()}"
            }
        }
        recordParseFailure(lastError, normalized)
        return null
    }

    /** Safe fallback wizard when agy emitted an unparseable interview block so the user is never stuck. */
    fun buildFallbackSpec(originalPrompt: String, sessionMode: SessionMode): InterviewSpec {
        val isTask = sessionMode == SessionMode.TASK
        val isMaster = InterviewTriggerDetector.isMasterPromptRequest(originalPrompt)
        val projectType = when {
            isMaster -> "master_prompt"
            isTask -> "android_app"
            else -> "project"
        }
        return InterviewSpec(
            projectType = projectType,
            title = if (isMaster) "Master Prompt Requirements" else "Project Requirements",
            language = "en",
            questions = listOf(
                InterviewQuestion(
                    id = "q1",
                    text = "Which platform / tech stack should we use?",
                    options = listOf("Android (Kotlin + Compose)", "Web (HTML / CSS / JS)", "React / Next.js", "Python Script / CLI")
                ),
                InterviewQuestion(
                    id = "q2",
                    text = "Which theme & visual style do you prefer?",
                    options = listOf("OLED Dark + Sapphire", "Minimal Light Mode", "Modern Glass Dark")
                ),
                InterviewQuestion(
                    id = "q3",
                    text = "Any extra core features or storage requirements?",
                    options = listOf("Offline-first SQLite", "Cloud sync / Auth", "Keep it simple & fast"),
                    multiSelect = true
                )
            )
        )
    }

    fun shouldInjectInterviewGuidance(prompt: String): Boolean {
        return InterviewTriggerDetector.shouldTriggerPopupInterview(prompt)
    }

    fun buildInterviewGuidanceBlock(
        userPrompt: String,
        sessionMode: SessionMode = SessionMode.CHAT
    ): String {
        val isMasterPrompt = InterviewTriggerDetector.isMasterPromptRequest(userPrompt)
        return buildString {
            appendLine("[CodeGram Mandatory Adaptive Interview & Deliverable Rules]")
            appendLine("- First perform real deep thinking on the user's request.")
            appendLine("- HARD GATE: Because this request asks for a Master Prompt, Android App, Website, PDF, Document, or complex project specification without locked answers yet, you are STRICTLY FORBIDDEN from outputting a raw generic Master Prompt or any `[placeholder]` template (like `[Web / Mobile / Desktop]` or `[e.g., Next.js]`) on Turn 1.")
            appendLine("- HARD NATIVE-POPUP-ONLY CONTRACT: NEVER ask numbered (`1. / 2.`) or `A) / B) / C)` clarifying questions in plain chat text. On Turn 1, output ONLY a concise 1-line intro followed by ONE fenced `codegram-interview` JSON block (ZERO duplicate questions; match the user's exact language — Hindi, Hinglish, or English):")
            if (isMasterPrompt) {
                appendLine("  - Master Prompt interview: emit 5 to 6 sharp, concrete questions covering (1) Platform/Tech Stack, (2) Core Features, (3) Storage/Cloud Sync, (4) UI Style/Theme, (5) Offline/Auth, (6) Output Target/Extras.")
                appendLine("  - Set `project_type` to `\"master_prompt\"`.")
            } else {
                appendLine("  - Simpler files/prompts/docs: 4 to 6 sharp questions.")
                appendLine("  - Full Android Apps / Websites: 10 to 15 sharp non-duplicate questions covering Platform/Tech Stack, Core Features, Storage/Sync, UI Style/Theme, Offline/Auth, Extras.")
            }
            appendLine("  - Schema: {\"project_type\":\"android_app|website|master_prompt|pdf|document\",\"title\":\"...\",\"language\":\"en|hi|hinglish\",\"questions\":[{\"id\":\"q1\",\"text\":\"...\",\"options\":[\"...\"],\"multi_select\":false,\"allow_custom\":true}]}")
            appendLine("- Do NOT output `- [ ]` markdown checklists in your Turn 1 reply.")
            appendLine("- When later generating real deliverable files (Master Prompt `.md`, PDF `.pdf`, text `.txt`, HTML `.html`, JSON `.json`, CSV `.csv`, ZIP `.zip`), write REAL non-empty files to disk so CodeGram renders its Canvas CardView (`Open` button) and saves it into `Downloads/CodeGram/{apks,prompts,docs}/`.")
            appendLine("- For PDF (`.pdf`) deliverables in Chat mode, DO NOT install/run WeasyPrint, ReportLab, raw Python PDF encoders, or PNG loops. Instead, write ONE clean, print-styled HTML + CSS file (`@page { size: A4; margin: 14mm; }`, `<!-- codegram-pdf-export -->` at top, filename `<slug>-pdf.html`) in 1 single turn so CodeGram converts it natively on-device into a crisp vector `.pdf` in < 1.5s.")
            appendLine("- For HTML website (`.html`) deliverables, build self-contained responsive HTML/CSS/JS so CodeGram renders it cleanly inside the in-app Canvas Viewer (zero localhost server required).")
            if (ChatModeClutterFilter.shouldIncludeEngineeringReport(sessionMode)) {
                appendLine("- After completing any build, output a thorough truthful Final Summary with: (1) What Was Built, (2) Exact Files Created/Modified & Saved Paths, (3) Build/CI/Download Status, and (4) a Markdown Step-by-Step Test Checklist table (`| Test | Steps | Expected PASS |`).")
            } else {
                appendLine("- CHAT MODE STYLE (post-deliverable ONLY): ONLY AFTER a deliverable file (`.pdf`, `.html`, `.md`, `.txt`, `.json`, `.csv`, `.zip`) is actually written to disk, reply with a warm, concise 1 to 2 line summary in the user's language (zero 4-section engineering report, zero helper script names, zero raw `/root/chats/...` path dumps, zero Test Checklist tables). For normal Chat Q&A and comparisons, use clean Gemini-style Markdown (`###` headings, bold lead-in bullets, compact tables, blank lines).")
            }
        }.trim()
    }

    fun buildLockedRequirementsMarkdown(
        spec: InterviewSpec,
        answers: List<InterviewAnswer>,
        skipped: Boolean,
        awaitingConfirmation: Boolean = false
    ): String {
        val statusSuffix = when {
            skipped -> " · Skipped remaining — proceeding now"
            awaitingConfirmation -> " (Awaiting confirmation)"
            else -> " (Locked)"
        }
        return buildString {
            appendLine(LOCKED_CARD_MARKER)
            appendLine("**${spec.title}**$statusSuffix")
            if (answers.isNotEmpty()) {
                appendLine()
                answers.forEachIndexed { idx, ans ->
                    appendLine("${idx + 1}. **${ans.questionText}** -> ${ans.formatValue()}")
                }
            } else {
                appendLine("Proceeding directly with smart defaults based on your request.")
            }
            if (awaitingConfirmation) {
                appendLine()
                appendLine("Confirm below to generate your tailored Master Prompt (or reply \"yes\" / \"prompt do\").")
            }
        }.trim()
    }

    fun buildKickoffPrompt(
        originalRequest: String,
        spec: InterviewSpec,
        answers: List<InterviewAnswer>,
        skipped: Boolean,
        sessionMode: SessionMode = SessionMode.TASK
    ): String {
        val isMasterPrompt = InterviewTriggerDetector.isMasterPromptProject(spec.projectType, originalRequest)
        val fileSlug = InterviewTriggerDetector.slugifyTitle(spec.title, "master-prompt")
            .let { if (it.endsWith("-prompt")) it else "$it-master-prompt" }
        val isChatDeliverable = sessionMode == SessionMode.CHAT || isMasterPrompt
        return buildString {
            if (isMasterPrompt) {
                appendLine("Generate the final, deeply tailored Master Prompt for: ${spec.title}.")
            } else {
                appendLine("Build the requested ${spec.projectType}: ${spec.title}.")
            }
            if (originalRequest.isNotBlank()) {
                appendLine("Original user request: $originalRequest")
            }
            appendLine()
            if (answers.isNotEmpty()) {
                appendLine("Confirmed user requirements (LOCKED):")
                answers.forEachIndexed { idx, ans ->
                    appendLine("- Q${idx + 1}: ${ans.questionText} => ${ans.formatValue()}")
                }
            }
            if (skipped) {
                appendLine("User selected Skip for remaining questions — use concrete, opinionated production-grade defaults and proceed immediately.")
            }
            appendLine()
            appendLine("Execution requirements:")
            appendLine("- Do NOT emit another `codegram-interview` block; execute immediately.")
            appendLine("- ZERO `[placeholder]` brackets allowed (NEVER write `[Web / Mobile / Desktop]`, `[e.g., Next.js]`, `[Insert X]`, or generic fill-in-the-blank templates). Lock every technical choice to the exact confirmed answers above.")
            if (isMasterPrompt) {
                appendLine("- Write the complete tailored Master Prompt to a REAL non-empty Markdown file named `$fileSlug.md` in your current working directory (so CodeGram saves it to `Downloads/CodeGram/prompts/$fileSlug.md`).")
                appendLine("- ONLY AFTER writing `$fileSlug.md` to disk: keep your post-deliverable confirmation concise (warm 1 to 2 line summary asking if they want edits; do NOT dump raw directory paths, helper scripts, or a giant `- [ ]` checklist).")
            } else if (isChatDeliverable) {
                appendLine("- For PDFs (`.pdf`), DO NOT use WeasyPrint, ReportLab, Python PDF scripts, or PNG verification loops — write ONE clean, print-styled HTML + CSS file (`@page { size: A4; margin: 14mm; }`, `<!-- codegram-pdf-export -->` at top, filename `<slug>-pdf.html`) in ONE single turn so CodeGram converts it natively on-device into a crisp vector `.pdf` in < 1.5s.")
                appendLine("- For other deliverables (`.html`, `.md`, `.txt`, `.json`, `.csv`), save the REAL non-empty file cleanly in your current working directory.")
                appendLine("- ONLY AFTER writing the requested deliverable file to disk: keep that post-deliverable reply to a warm, concise 1 to 2 line summary in the user's language (zero 4-section engineering report, zero `generate_*.py` mentions, zero raw `/root/chats/...` paths, zero `%PDF-1.4` xref audit logs, zero Test Checklist tables, zero `(file:///)` links).")
            } else {
                appendLine("- Save real non-empty deliverable files (`.md`, `.pdf`, `.txt`, `.html`, `.json`, `.csv`, `.zip`) and print exact absolute file paths.")
                appendLine("- For Android apps, build on GitHub Actions cloud CI (zero heavy local Gradle) and push so CodeGram downloads the APK to `Downloads/CodeGram/apks/`.")
                appendLine("- When finished, output a truthful Final Summary containing: (1) What Was Built, (2) Exact Files Created/Modified & Saved Paths, (3) Build/CI/Download Status, and (4) Step-by-Step Test Checklist table (`| Test | Steps | Expected PASS |`).")
            }
        }.trim()
    }
}
