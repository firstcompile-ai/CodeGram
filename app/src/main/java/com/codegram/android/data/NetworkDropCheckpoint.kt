package com.codegram.android.data

import org.json.JSONArray
import org.json.JSONObject

const val NETWORK_DROP_WARNING_TEXT = "There was a network issue connecting to the server, please try again."

/**
 * Real network/transport error detector matching real `agy` CLI, ACP, Node, Go, Python,
 * and Android socket/DNS/TLS failure signals. Never matches generic compiler or syntax errors.
 */
object NetworkErrorClassifier {
    private val NETWORK_PATTERNS = listOf(
        Regex("""\bECONNRESET\b""", RegexOption.IGNORE_CASE),
        Regex("""\bETIMEDOUT\b""", RegexOption.IGNORE_CASE),
        Regex("""\bENOTFOUND\b""", RegexOption.IGNORE_CASE),
        Regex("""\bEAI_AGAIN\b""", RegexOption.IGNORE_CASE),
        Regex("""\bECONNREFUSED\b""", RegexOption.IGNORE_CASE),
        Regex("""\bEHOSTUNREACH\b""", RegexOption.IGNORE_CASE),
        Regex("""\bENETUNREACH\b""", RegexOption.IGNORE_CASE),
        Regex("""socket hang up""", RegexOption.IGNORE_CASE),
        Regex("""fetch failed""", RegexOption.IGNORE_CASE),
        Regex("""\bUNAVAILABLE\b"""),
        Regex("""connection reset""", RegexOption.IGNORE_CASE),
        Regex("""network (?:is )?unreachable""", RegexOption.IGNORE_CASE),
        Regex("""no route to host""", RegexOption.IGNORE_CASE),
        Regex("""network timeout""", RegexOption.IGNORE_CASE),
        Regex("""deadline exceeded""", RegexOption.IGNORE_CASE),
        Regex("""dial tcp""", RegexOption.IGNORE_CASE),
        Regex("""(?:dns|tls|ssl) (?:error|handshake|timeout|lookup|failure)""", RegexOption.IGNORE_CASE),
        Regex("""unable to resolve host""", RegexOption.IGNORE_CASE),
        Regex("""failed to connect""", RegexOption.IGNORE_CASE),
        Regex("""broken pipe""", RegexOption.IGNORE_CASE),
        Regex("""no internet""", RegexOption.IGNORE_CASE),
        Regex("""transport is closing""", RegexOption.IGNORE_CASE),
        Regex("""stream error.*(?:network|connect|timeout)""", RegexOption.IGNORE_CASE)
    )

    fun isNetworkFailure(rawMessage: String): Boolean {
        val text = rawMessage.trim()
        if (text.isEmpty()) return false
        if (text.contains(NETWORK_DROP_WARNING_TEXT)) return true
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
        appendLine("[PREVIOUS_TURN_INTERRUPTED_BY_NETWORK_CHECKPOINT]")
        appendLine("Your previous turn in this conversation was interrupted by a network connection loss.")
        appendLine("Use this factual state to interpret the user's next message naturally:")
        appendLine("- If the user wants to pick up where you stopped, inspect the files already on disk and continue strictly from the remaining work without redoing completed steps.")
        appendLine("- If the user is asking a different question or new request, answer the new request directly.")
        if (checkpoint.repoFullName.isNotBlank()) {
            appendLine("- Active repository: ${checkpoint.repoFullName}")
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
        append("[/PREVIOUS_TURN_INTERRUPTED_BY_NETWORK_CHECKPOINT]")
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
                workspacePath = o.optString("workspacePath", "/root/workspace"),
                interruptedAtMs = o.optLong("interruptedAtMs", 0L)
            )
        }.getOrNull()
    }
}
