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

    fun submitCurrentAnswer(selectedOptions: List<String>, customText: String): InterviewWizardState {
        val q = currentQuestion ?: return copy(completed = true)
        val entry = InterviewAnswer(
            questionId = q.id,
            questionText = q.text,
            selectedOptions = selectedOptions.distinct(),
            customText = customText.trim()
        )
        val nextAnswers = answers + entry
        return if (currentIndex + 1 >= totalQuestions) {
            copy(answers = nextAnswers, completed = true, skipped = false)
        } else {
            copy(currentIndex = currentIndex + 1, answers = nextAnswers, completed = false)
        }
    }

    fun skipAndBuildNow(): InterviewWizardState {
        return copy(completed = true, skipped = true)
    }
}

/**
 * Adaptive Bottom-Sheet Interview Engine powered by 100% real `agy` deep thinking.
 * Parses fenced ```` ```codegram-interview ``` ```` JSON payloads, prevents duplicate questions,
 * builds Locked Requirements Summary Cards, and generates the kickoff build prompt.
 */
object InterviewParser {
    const val LOCKED_CARD_MARKER = "[CodeGram Locked Requirements]"

    private val INTERVIEW_FENCE_RE = Regex(
        "```\\s*codegram-interview\\s*\\n([\\s\\S]*?)```",
        RegexOption.IGNORE_CASE
    )

    private val COMPLEX_TASK_RE = Regex(
        "(?i)\\b(build|create|make|develop|design|generate|write|banao|bana\\s*do|bana\\s*de|likho)\\b.{0,45}\\b(android\\s*app|app|apk|website|web\\s*app|landing\\s*page|portfolio|dashboard|master\\s*prompt|system\\s*prompt|prompt|pdf|report|document|proposal|resume|ebook|html|script|tool|bot|extension|game|saas|clone)\\b"
    )

    private val SIMPLE_CHAT_RE = Regex(
        "(?i)^\\s*(hi|hello|hey|thanks|thank\\s+you|ok|okay|yes|no|bye|kya\\s+haal|namaste|sup|yo)[!.\\s]*$"
    )

    fun extractInterviewBlock(rawText: String): Pair<InterviewSpec?, String> {
        val match = INTERVIEW_FENCE_RE.find(rawText) ?: return null to rawText
        val jsonStr = match.groupValues[1].trim()
        val spec = parseSpecJson(jsonStr) ?: return null to rawText
        val cleaned = rawText.removeRange(match.range).trim()
        return spec to cleaned
    }

    fun parseSpecJson(rawJson: String): InterviewSpec? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("questions") ?: return@runCatching null
            val seen = mutableSetOf<String>()
            val questions = mutableListOf<InterviewQuestion>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val text = o.optString("text", o.optString("question", "")).trim()
                if (text.isEmpty()) continue
                val norm = text.lowercase(Locale.US).replace(Regex("[^a-z0-9\\u0900-\\u097f]+"), " ").trim()
                if (!seen.add(norm)) continue
                val optsArr = o.optJSONArray("options")
                val opts = if (optsArr != null) {
                    buildList {
                        for (j in 0 until optsArr.length()) {
                            val s = optsArr.optString(j, "").trim()
                            if (s.isNotEmpty() && s !in this) add(s)
                        }
                    }
                } else emptyList()
                questions += InterviewQuestion(
                    id = o.optString("id", "q${i + 1}").ifBlank { "q${i + 1}" },
                    text = text,
                    options = opts,
                    multiSelect = o.optBoolean("multi_select", o.optBoolean("multiSelect", false)),
                    allowCustom = o.optBoolean("allow_custom", true),
                    placeholder = o.optString("placeholder", "Type custom answer...").ifBlank { "Type custom answer..." }
                )
            }
            if (questions.isEmpty()) return@runCatching null
            InterviewSpec(
                projectType = root.optString("project_type", root.optString("projectType", "project")).ifBlank { "project" },
                title = root.optString("title", "Quick Requirements").ifBlank { "Quick Requirements" },
                language = root.optString("language", "en").ifBlank { "en" },
                questions = questions.take(15)
            )
        }.getOrNull()
    }

    fun shouldInjectInterviewGuidance(prompt: String): Boolean {
        val trimmed = prompt.trim()
        if (trimmed.length < 8) return false
        if (SIMPLE_CHAT_RE.matches(trimmed)) return false
        if (trimmed.contains(LOCKED_CARD_MARKER)) return false
        return COMPLEX_TASK_RE.containsMatchIn(trimmed)
    }

    fun buildInterviewGuidanceBlock(userPrompt: String): String {
        return buildString {
            appendLine("[CodeGram Adaptive Interview & Deliverable Rules]")
            appendLine("- First perform real deep thinking on the user's request.")
            appendLine("- If this is an Android App, Website, Master Prompt, PDF, Document, or complex coding task AND key requirements are missing/ambiguous, DO NOT guess or start a blind build yet. Instead, output a single fenced `codegram-interview` JSON block (NO duplicate questions; match the user's exact language — Hindi, Hinglish, or English):")
            appendLine("  - Simpler files/prompts/docs: 4 to 6 sharp questions.")
            appendLine("  - Full Android Apps / Websites: 10 to 15 sharp non-duplicate questions.")
            appendLine("  - Schema: {\"project_type\":\"android_app|website|master_prompt|pdf|document\",\"title\":\"...\",\"language\":\"en|hi|hinglish\",\"questions\":[{\"id\":\"q1\",\"text\":\"...\",\"options\":[\"...\"],\"multi_select\":false,\"allow_custom\":true}]}")
            appendLine("- If the request is already fully specified or simple Q&A, build/answer directly without an interview.")
            appendLine("- When generating real deliverable files (Master Prompt `.md`, PDF `.pdf`, text `.txt`, HTML `.html`, JSON `.json`, CSV `.csv`, ZIP `.zip`), write REAL non-empty files to disk and print each exact absolute file path so CodeGram renders its CardView and saves it into `Downloads/CodeGram/{apks,prompts,docs}/`.")
            appendLine("- For PDF (`.pdf`) deliverables, generate publication-grade PDFs using ReportLab or WeasyPrint with clean typography, styled headers, structured tables, accent bars, and balanced margins (never ugly raw text dumps).")
            appendLine("- For HTML website (`.html`) deliverables, build self-contained responsive HTML/CSS/JS so CodeGram renders it cleanly inside the in-app Canvas Viewer (zero localhost server required).")
            appendLine("- After completing any build, output a thorough truthful Final Summary with: (1) What Was Built, (2) Exact Files Created/Modified & Saved Paths, (3) Build/CI/Download Status, and (4) a Markdown Step-by-Step Test Checklist table (`| Test | Steps | Expected PASS |`).")
        }.trim()
    }

    fun buildLockedRequirementsMarkdown(
        spec: InterviewSpec,
        answers: List<InterviewAnswer>,
        skipped: Boolean
    ): String {
        return buildString {
            appendLine(LOCKED_CARD_MARKER)
            appendLine("**${spec.title}**" + if (skipped) " (Skipped remaining — building now)" else " (Locked)")
            if (answers.isNotEmpty()) {
                appendLine()
                answers.forEachIndexed { idx, ans ->
                    appendLine("${idx + 1}. **${ans.questionText}** -> ${ans.formatValue()}")
                }
            } else {
                appendLine("Proceeding directly with smart defaults based on your request.")
            }
        }.trim()
    }

    fun buildKickoffPrompt(
        originalRequest: String,
        spec: InterviewSpec,
        answers: List<InterviewAnswer>,
        skipped: Boolean
    ): String {
        return buildString {
            appendLine("Build the requested ${spec.projectType}: ${spec.title}.")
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
                appendLine("User selected 'Skip & Build Now' for remaining questions — use production-grade defaults and proceed immediately.")
            }
            appendLine()
            appendLine("Execution requirements:")
            appendLine("- Do NOT emit another `codegram-interview` block; execute the real build right now.")
            appendLine("- Save real non-empty deliverable files (`.md`, `.pdf`, `.txt`, `.html`, `.json`, `.csv`, `.zip`) and print exact absolute file paths.")
            appendLine("- For Android apps, build on GitHub Actions cloud CI (zero heavy local Gradle) and push so CodeGram downloads the APK to `Downloads/CodeGram/apks/`.")
            appendLine("- When finished, output a truthful Final Summary containing: (1) What Was Built, (2) Exact Files Created/Modified & Saved Paths, (3) Build/CI/Download Status, and (4) Step-by-Step Test Checklist table (`| Test | Steps | Expected PASS |`).")
        }.trim()
    }
}
