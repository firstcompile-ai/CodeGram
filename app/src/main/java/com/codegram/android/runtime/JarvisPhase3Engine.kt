package com.codegram.android.runtime

import java.util.Locale

enum class JarvisCiRetryDecision {
    AUTO_FIX_AND_RERUN,
    ASK_USER_FIRST,
    STOP_AND_REPORT_MAX_RETRIES
}

/**
 * Hard 3-retry self-healing CI controller (Phase 3).
 * Never loops indefinitely, asks first outside an approved plan, and never deletes/skips tests.
 */
object JarvisCiHealingTracker {
    const val MAX_ATTEMPTS = 3

    private val ROOT_CAUSE_PATTERNS = listOf(
        Regex("""(?i)\be:\s*file://\S+.*"""),
        Regex("""(?i)FAILURE:\s+Build failed.*"""),
        Regex("""(?i).*FAILED\s*$"""),
        Regex("""(?i)\b(?:AssertionError|NullPointerException|IllegalStateException|ClassNotFoundException|OutOfMemoryError|SecurityException|FATAL EXCEPTION)\b.*"""),
        Regex("""(?i)error(?:\[\w+\])?:.+""")
    )

    fun decideNextAction(
        isInsideApprovedPlan: Boolean,
        attemptsUsed: Int
    ): JarvisCiRetryDecision = when {
        attemptsUsed >= MAX_ATTEMPTS -> JarvisCiRetryDecision.STOP_AND_REPORT_MAX_RETRIES
        isInsideApprovedPlan -> JarvisCiRetryDecision.AUTO_FIX_AND_RERUN
        else -> JarvisCiRetryDecision.ASK_USER_FIRST
    }

    fun extractRootCauseLine(logText: String): String {
        val redacted = JarvisToolOutputSanitizer.redactSecrets(logText.replace("\r\n", "\n"))
        val lines = redacted.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return "CI failed with empty log output."
        for (pattern in ROOT_CAUSE_PATTERNS) {
            val hit = lines.lastOrNull { pattern.containsMatchIn(it) }
            if (hit != null) return hit.take(220)
        }
        return lines.last().take(220)
    }

    fun buildCiFixPrompt(rootCauseLine: String, attemptNumber: Int): String {
        val safeLine = JarvisToolOutputSanitizer.redactSecrets(rootCauseLine).take(260)
        return buildString {
            appendLine("[JARVIS SELF-HEALING CI ATTEMPT $attemptNumber/$MAX_ATTEMPTS]")
            appendLine("Root cause detected from failing CI log:")
            appendLine(safeLine)
            appendLine("Fix this root cause cleanly and re-run CI.")
            appendLine("HARD RULE: NEVER make CI pass by deleting, commenting out, or skipping any tests.")
        }.trim()
    }
}

data class JarvisDiffNarration(
    val branch: String,
    val changedFileCount: Int,
    val additions: Int,
    val deletions: Int,
    val filesSummary: String,
    val riskyFlags: List<String>,
    val spokenSummary: String
)

object JarvisDiffNarrator {
    private val RISKY_ADDITION_PATTERNS: List<Pair<String, Regex>> = listOf(
        "Potential secret or key" to Regex("""\b(AIza[0-9A-Za-z\-_]{16,}|ghp_[0-9A-Za-z]{16,}|gsk_[0-9A-Za-z]{16,}|sk-[0-9A-Za-z\-_]{16,})"""),
        "Manifest permission change" to Regex("""<uses-permission\b"""),
        "Force or hard reset command" to Regex("""(?i)\b(push\s+--force|reset\s+--hard|rm\s+-rf)\b"""),
        "Test annotation removed" to Regex("""(?i)@Ignore\b|disabled\s*=\s*true""")
    )

    fun narrate(branch: String, changedFiles: List<String>, rawDiff: String): JarvisDiffNarration {
        var additions = 0
        var deletions = 0
        val risks = linkedSetOf<String>()

        for (line in rawDiff.replace("\r\n", "\n").lines()) {
            when {
                line.startsWith("+++") || line.startsWith("---") -> continue
                line.startsWith("+") -> {
                    additions++
                    val body = line.drop(1)
                    RISKY_ADDITION_PATTERNS.forEach { (label, re) ->
                        if (re.containsMatchIn(body)) risks += label
                    }
                }
                line.startsWith("-") -> {
                    deletions++
                    val body = line.drop(1)
                    if (body.contains("@Test")) risks += "Removed @Test annotation"
                }
            }
        }

        val cleanFiles = changedFiles.filter { it.isNotBlank() }.take(15)
        val filesText = if (cleanFiles.isEmpty()) "No changed files" else cleanFiles.joinToString(", ")
        val riskPart = if (risks.isEmpty()) "No risky lines detected." else "Watch out: ${risks.joinToString(", ")}."
        val spoken = if (cleanFiles.isEmpty()) {
            "Working tree is clean on branch ${branch.ifBlank { "current" }}."
        } else {
            "${cleanFiles.size} file(s) changed on ${branch.ifBlank { "current" }} (+$additions / -$deletions). $riskPart"
        }

        return JarvisDiffNarration(
            branch = branch,
            changedFileCount = changedFiles.size,
            additions = additions,
            deletions = deletions,
            filesSummary = filesText,
            riskyFlags = risks.toList(),
            spokenSummary = JarvisToolOutputSanitizer.redactSecrets(spoken)
        )
    }
}

data class JarvisCrashDiagnosis(
    val errorLine: String,
    val suggestedFix: String
)

object JarvisCrashLogAnalyzer {
    fun analyze(rawLog: String): JarvisCrashDiagnosis {
        val line = JarvisCiHealingTracker.extractRootCauseLine(rawLog)
        val lower = line.lowercase(Locale.US)
        val fix = when {
            lower.contains("unresolved reference") -> "Add the missing import or check spelling of the referenced symbol."
            lower.contains("must be exhaustive") -> "Add the missing enum/sealed branch to the Kotlin when expression."
            lower.contains("nullpointerexception") -> "Add a null-safe check or default value before dereferencing."
            lower.contains("assertionerror") -> "Compare the expected vs actual assertion value in the failing unit test."
            lower.contains("outofmemoryerror") -> "Reduce in-memory bitmap/buffer size or page large collections lazily."
            lower.contains("securityexception") -> "Check runtime permission grant and Android 14+ foreground service type."
            lower.contains("classnotfoundexception") || lower.contains("noclassdeffounderror") -> "Verify the dependency and ProGuard/R8 keep rules."
            lower.contains("syntaxerror") -> "Fix the missing bracket, quote, or indentation on the reported line."
            else -> "Inspect the exact file and line above, fix the root cause, and re-run the failing check."
        }
        return JarvisCrashDiagnosis(errorLine = line, suggestedFix = fix)
    }
}

data class JarvisMasterPromptMeta(
    val wordCount: Int,
    val charCount: Int,
    val detectedPipeline: JarvisProjectPipeline,
    val redactedPreview: String,
    val hasPotentialSecret: Boolean
)

object JarvisMasterPromptIntake {
    private val MASTER_PROMPT_PHRASES = listOf(
        "master prompt",
        "detail prompt",
        "detailed prompt",
        "paste prompt",
        "paste my prompt",
        "prompt sheet",
        "prompt box",
        "prompt popup",
        "apna prompt",
        "khud ka prompt",
        "apna khud ka prompt",
        "mera prompt",
        "bada prompt",
        "lamba prompt",
        "poora prompt",
        "pura prompt",
        "full prompt",
        "own prompt",
        "long prompt",
        "custom prompt",
        "write my prompt",
        "मास्टर प्रॉम्प्ट",
        "अपना प्रॉम्प्ट",
        "खुद का प्रॉम्प्ट",
        "मेरा प्रॉम्प्ट",
        "बड़ा प्रॉम्प्ट",
        "लंबा प्रॉम्प्ट",
        "पूरा प्रॉम्प्ट",
        "डिटेल प्रॉम्प्ट",
        "प्रॉम्प्ट शीट",
        "प्रॉम्प्ट पेस्ट",
        "पेस्ट प्रॉम्प्ट"
    )

    private val EXCLUDED_INFO_QUESTIONS = listOf(
        "prompt kya hota",
        "what is a prompt",
        "last prompt",
        "previous prompt",
        "pichla prompt",
        "प्रॉम्प्ट क्या होता",
        "पिछला प्रॉम्प्ट"
    )

    /**
     * Detects when the user asks Jarvis to take their own detailed / pasted prompt
     * across English, Hinglish, AND Devanagari Hindi (Gemini Live STT emits Devanagari for Hindi!),
     * opening the bottom popup sheet automatically with zero manual header button.
     */
    fun isMasterPromptRequest(utterance: String): Boolean {
        val norm = utterance.lowercase(Locale.US)
            .replace(Regex("""[^\p{L}\p{N}\p{M}\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (norm.length < 6) return false
        if (EXCLUDED_INFO_QUESTIONS.any { norm.contains(it) }) return false
        if (MASTER_PROMPT_PHRASES.any { norm.contains(it) }) return true
        val hasPromptWord = norm.contains("prompt") || norm.contains("प्रॉम्प्ट") || norm.contains("प्राम्प्ट")
        val hasGiveIntent = norm.contains("paste") || norm.contains("dena") || norm.contains("dunga") ||
            norm.contains("doonga") || norm.contains("send") || norm.contains("bhej") ||
            norm.contains("open") || norm.contains("khol") || norm.contains("type") || norm.contains("likh") ||
            norm.contains("पेस्ट") || norm.contains("देना") || norm.contains("दूंगा") ||
            norm.contains("भेज") || norm.contains("खोल") || norm.contains("लिख")
        val hasOwnHint = norm.contains("apna") || norm.contains("khud") || norm.contains("mera") ||
            norm.contains("my ") || norm.contains("detail") || norm.contains("full") || norm.contains("master") ||
            norm.contains("अपना") || norm.contains("खुद") || norm.contains("मेरा") ||
            norm.contains("डिटेल") || norm.contains("पूरा") || norm.contains("मास्टर") || norm.contains("बड़ा")
        return hasPromptWord && (hasGiveIntent || hasOwnHint)
    }

    fun inspect(rawPrompt: String): JarvisMasterPromptMeta {
        val clean = rawPrompt.trim()
        val words = if (clean.isEmpty()) 0 else clean.split(Regex("""\s+""")).size
        val firstLine = clean.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val hasSecret = JarvisBrainEngine.containsSensitiveSecret(clean)
        val safePreview = JarvisToolOutputSanitizer.redactSecrets(firstLine).take(120)
        return JarvisMasterPromptMeta(
            wordCount = words,
            charCount = clean.length,
            detectedPipeline = JarvisProjectPipeline.fromQuery(clean),
            redactedPreview = safePreview.ifBlank { "Detailed master prompt" },
            hasPotentialSecret = hasSecret
        )
    }
}

/**
 * Bounded, factual start-to-end build run ledger for master-prompt & Director executions.
 * Only records real observed steps, errors, fixes, CI, and APK states — never fabricates output.
 */
data class JarvisBuildRunLedger(
    val runId: String = "",
    val title: String = "",
    val startedAtMs: Long = 0L,
    val completedSteps: List<String> = emptyList(),
    val errorsSeen: List<String> = emptyList(),
    val fixesApplied: List<String> = emptyList(),
    val ciStatus: String = "",
    val apkSummary: String = "",
    val isActive: Boolean = false,
    val isFinished: Boolean = false,
    val finalRecapText: String = ""
) {
    fun withStep(label: String, isError: Boolean): JarvisBuildRunLedger {
        val clean = JarvisToolOutputSanitizer.redactSecrets(label.trim()).take(100)
        if (clean.isEmpty()) return this
        return if (isError) {
            copy(errorsSeen = (errorsSeen + clean).distinct().takeLast(MAX_ERRORS))
        } else {
            val isFix = clean.contains("fix", ignoreCase = true) || clean.contains("patch", ignoreCase = true)
            copy(
                completedSteps = (completedSteps + clean).takeLast(MAX_STEPS),
                fixesApplied = if (isFix) (fixesApplied + clean).distinct().takeLast(MAX_FIXES) else fixesApplied
            )
        }
    }

    fun withCiStatus(status: String, isFailure: Boolean): JarvisBuildRunLedger {
        val clean = JarvisToolOutputSanitizer.redactSecrets(status.trim()).take(160)
        return copy(
            ciStatus = clean,
            errorsSeen = if (isFailure && clean.isNotEmpty()) (errorsSeen + clean).distinct().takeLast(MAX_ERRORS) else errorsSeen
        )
    }

    fun finalizeRecap(isError: Boolean, wasStopped: Boolean, outcomeSummary: String): JarvisBuildRunLedger {
        val durationSec = if (startedAtMs > 0L) ((System.currentTimeMillis() - startedAtMs) / 1000L).coerceAtLeast(0L) else 0L
        val statusWord = when {
            wasStopped -> "Stopped"
            isError -> "Failed"
            else -> "Completed"
        }
        val text = buildString {
            appendLine("$title — $statusWord (${durationSec}s)")
            appendLine("Steps completed (${completedSteps.size}): ${completedSteps.takeLast(8).joinToString(", ").ifBlank { "None recorded" }}")
            if (errorsSeen.isNotEmpty()) {
                appendLine("Issues encountered (${errorsSeen.size}): ${errorsSeen.joinToString("; ")}")
            } else {
                appendLine("Issues encountered: None recorded")
            }
            if (fixesApplied.isNotEmpty()) {
                appendLine("Fixes applied (${fixesApplied.size}): ${fixesApplied.joinToString("; ")}")
            }
            if (ciStatus.isNotBlank()) appendLine("CI status: $ciStatus")
            if (apkSummary.isNotBlank()) appendLine("APK: $apkSummary")
            if (outcomeSummary.isNotBlank()) {
                append("Result: ").append(JarvisToolOutputSanitizer.redactSecrets(outcomeSummary).take(260))
            }
        }.trim()
        return copy(isActive = false, isFinished = true, finalRecapText = text)
    }

    companion object {
        const val MAX_STEPS = 25
        const val MAX_ERRORS = 15
        const val MAX_FIXES = 15
    }
}
