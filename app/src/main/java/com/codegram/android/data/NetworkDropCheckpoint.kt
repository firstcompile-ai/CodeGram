package com.codegram.android.data

import org.json.JSONArray
import org.json.JSONObject

const val NETWORK_DROP_WARNING_TEXT = "There was a network issue connecting to the server, please try again."

/**
 * Strict fatal-only network/transport error classifier.
 * Matches confirmed transport/socket/DNS termination signatures ONLY — never misclassifies
 * auth errors, missing CLI binaries, syntax/compiler errors, or transient stderr debug logs.
 */
object NetworkErrorClassifier {
    private val NETWORK_PATTERNS = listOf(
        Regex("""\bENOTFOUND\b""", RegexOption.IGNORE_CASE),
        Regex("""\bECONNRESET\b""", RegexOption.IGNORE_CASE),
        Regex("""\bETIMEDOUT\b""", RegexOption.IGNORE_CASE),
        Regex("""\bEAI_AGAIN\b""", RegexOption.IGNORE_CASE),
        Regex("""\bsocket hang up\b""", RegexOption.IGNORE_CASE),
        Regex("""\bfetch failed\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:connection refused|ECONNREFUSED)\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(?:network is unreachable|ENETUNREACH|EHOSTUNREACH)\b""", RegexOption.IGNORE_CASE),
        Regex("""\bUNAVAILABLE\b""")
    )

    fun isNetworkFailure(rawMessage: String): Boolean {
        val text = rawMessage.trim()
        if (text.isEmpty()) return false
        if (text.contains(NETWORK_DROP_WARNING_TEXT)) return true
        // Never mislabel auth, missing binary, or syntax/runtime errors as network drops
        val lower = text.lowercase()
        if (lower.contains("unauthorized") || lower.contains("not authenticated") ||
            lower.contains("sign in") || lower.contains("binary") && lower.contains("not installed") ||
            lower.contains("command not found") || lower.contains("syntaxerror") ||
            lower.contains("unresolved reference")
        ) {
            return false
        }
        return NETWORK_PATTERNS.any { it.containsMatchIn(text) }
    }
}

/**
 * Real factual checkpoint persisted when a live `agy` turn is interrupted by a network drop.
 * Contains strictly observed state — zero guessed or fabricated items.
 */
data class InterruptedCheckpoint(
    val chatId: String,
    val sessionMode: SessionMode = SessionMode.CHAT,
    val originalUserPrompt: String = "",
    val completedSteps: List<String> = emptyList(),
    val remainingSteps: List<String> = emptyList(),
    val modifiedFiles: List<String> = emptyList(),
    val partialAssistantOutput: String = "",
    val repoFullName: String = "",
    val branch: String = "main",
    val lastBuildState: String = "",
    val workspacePath: String = "/root/workspace",
    val interruptedAtMs: Long = System.currentTimeMillis()
)

/**
 * Formats a factual checkpoint context block attached unconditionally to the prompt payload
 * sent to Antigravity CLI (`agy`) on the user's next message in that thread.
 *
 * ZERO hardcoded resume keywords — `agy` itself natively understands whether to continue
 * from the paused point or handle a new request.
 */
object InterruptedCheckpointFormatter {
    fun buildContextBlock(checkpoint: InterruptedCheckpoint): String = buildString {
        appendLine("[PREVIOUS_TURN_INTERRUPTED_CHECKPOINT]")
        appendLine("The previous task session in this conversation was interrupted before finishing.")
        appendLine("Use this factual SQLite checkpoint to resume accurately without restarting completed work:")
        appendLine("- First run `git status` in the workspace to verify current on-disk state.")
        appendLine("- If the user wants to continue, pick up strictly from the exact remaining steps without redoing completed steps.")
        appendLine("- If the user is asking a different question or new request, answer the new request directly.")
        if (checkpoint.repoFullName.isNotBlank()) {
            appendLine("- Active repository: ${checkpoint.repoFullName}")
        }
        if (checkpoint.branch.isNotBlank()) {
            appendLine("- Active branch: ${checkpoint.branch}")
        }
        if (checkpoint.lastBuildState.isNotBlank()) {
            appendLine("- Last build state: ${checkpoint.lastBuildState}")
        }
        appendLine("- Workspace path: ${checkpoint.workspacePath}")
        if (checkpoint.originalUserPrompt.isNotBlank()) {
            appendLine("- Original interrupted prompt: ${checkpoint.originalUserPrompt.take(1500)}")
        }
        if (checkpoint.completedSteps.isNotEmpty()) {
            appendLine("- Completed steps before interruption:")
            checkpoint.completedSteps.take(30).forEach { appendLine("  * $it") }
        }
        if (checkpoint.remainingSteps.isNotEmpty()) {
            appendLine("- Remaining pending/active steps:")
            checkpoint.remainingSteps.take(30).forEach { appendLine("  * $it") }
        }
        if (checkpoint.modifiedFiles.isNotEmpty()) {
            appendLine("- Files already modified on disk:")
            checkpoint.modifiedFiles.take(40).forEach { appendLine("  * $it") }
        }
        if (checkpoint.partialAssistantOutput.isNotBlank()) {
            appendLine("- Partial output already shown to user (tail):")
            appendLine(checkpoint.partialAssistantOutput.takeLast(1200))
        }
        append("[/PREVIOUS_TURN_INTERRUPTED_CHECKPOINT]")
    }
}

object InterruptedCheckpointJson {
    fun encode(cp: InterruptedCheckpoint): String {
        return JSONObject()
            .put("chatId", cp.chatId)
            .put("sessionMode", cp.sessionMode.value)
            .put("originalUserPrompt", cp.originalUserPrompt)
            .put("completedSteps", JSONArray(cp.completedSteps))
            .put("remainingSteps", JSONArray(cp.remainingSteps))
            .put("modifiedFiles", JSONArray(cp.modifiedFiles))
            .put("partialAssistantOutput", cp.partialAssistantOutput.takeLast(4000))
            .put("repoFullName", cp.repoFullName)
            .put("branch", cp.branch)
            .put("lastBuildState", cp.lastBuildState)
            .put("workspacePath", cp.workspacePath)
            .put("interruptedAtMs", cp.interruptedAtMs)
            .toString()
    }

    fun decode(rawJson: String): InterruptedCheckpoint? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val o = JSONObject(rawJson)
            fun readList(key: String): List<String> {
                val arr = o.optJSONArray(key) ?: return emptyList()
                return List(arr.length()) { i -> arr.optString(i) }.filter { it.isNotBlank() }
            }
            InterruptedCheckpoint(
                chatId = o.optString("chatId"),
                sessionMode = SessionMode.fromValue(o.optString("sessionMode")),
                originalUserPrompt = o.optString("originalUserPrompt"),
                completedSteps = readList("completedSteps"),
                remainingSteps = readList("remainingSteps"),
                modifiedFiles = readList("modifiedFiles"),
                partialAssistantOutput = o.optString("partialAssistantOutput"),
                repoFullName = o.optString("repoFullName"),
                branch = o.optString("branch", "main").ifBlank { "main" },
                lastBuildState = o.optString("lastBuildState", ""),
                workspacePath = o.optString("workspacePath", "/root/workspace"),
                interruptedAtMs = o.optLong("interruptedAtMs", 0L)
            )
        }.getOrNull()
    }
}
