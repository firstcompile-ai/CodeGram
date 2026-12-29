package com.codegram.android.data

import com.codegram.android.runtime.ExternalUrlPolicy
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

enum class CliAuthPhase {
    WAITING_BROWSER,
    WAITING_DEVICE_CODE,
    WAITING_AUTH_CODE,
    VERIFYING,
    SIGNED_IN,
    CANCELLED,
    FAILED;

    val isActive: Boolean
        get() = this == WAITING_BROWSER ||
            this == WAITING_DEVICE_CODE ||
            this == WAITING_AUTH_CODE ||
            this == VERIFYING
}

data class CliAuthPromptDetection(
    val loginUrl: String? = null,
    val deviceCode: String? = null,
    val expectsCodeInput: Boolean = false,
    val accountLabel: String? = null,
    val isFailure: Boolean = false,
    val failureLine: String? = null
)

/**
 * Non-secret metadata for an active or recently completed interactive CLI auth session.
 * Never holds raw OAuth tokens, pasted authorization codes, or API keys.
 */
data class CliAuthSessionState(
    val attemptId: String = UUID.randomUUID().toString().take(16),
    val threadId: String = "",
    val commandLabel: String = "",
    val phase: CliAuthPhase = CliAuthPhase.WAITING_BROWSER,
    val loginUrl: String = "",
    val deviceCode: String = "",
    val expectsCodeInput: Boolean = false,
    val hasOwnedPtyStdin: Boolean = false,
    val accountLabel: String = "",
    val errorMessage: String = "",
    val startedAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis(), ttlMs: Long = DEFAULT_TTL_MS): Boolean =
        (nowMs - startedAtMs) > ttlMs

    fun serializeNonSecret(): String = JSONObject().apply {
        put("attemptId", attemptId)
        put("threadId", threadId)
        put("commandLabel", CliAuthPromptParser.redactSecrets(commandLabel).take(140))
        put("phase", phase.name)
        put("loginUrl", ExternalUrlPolicy.sanitize(loginUrl).orEmpty())
        put("deviceCode", deviceCode.take(32))
        put("expectsCodeInput", expectsCodeInput)
        put("accountLabel", CliAuthPromptParser.redactSecrets(accountLabel).take(96))
        put("errorMessage", CliAuthPromptParser.redactSecrets(errorMessage).take(220))
        put("startedAtMs", startedAtMs)
        put("updatedAtMs", updatedAtMs)
    }.toString()

    companion object {
        const val DEFAULT_TTL_MS = 15L * 60L * 1000L

        fun deserialize(rawJson: String): CliAuthSessionState? {
            if (rawJson.isBlank()) return null
            return runCatching {
                val o = JSONObject(rawJson)
                val attemptId = o.optString("attemptId", "").trim()
                if (attemptId.isEmpty()) return@runCatching null
                val phase = runCatching {
                    CliAuthPhase.valueOf(o.optString("phase", CliAuthPhase.WAITING_BROWSER.name))
                }.getOrDefault(CliAuthPhase.WAITING_BROWSER)
                val safeUrl = ExternalUrlPolicy.sanitize(o.optString("loginUrl", "")).orEmpty()
                CliAuthSessionState(
                    attemptId = attemptId,
                    threadId = o.optString("threadId", ""),
                    commandLabel = o.optString("commandLabel", ""),
                    phase = phase,
                    loginUrl = safeUrl,
                    deviceCode = o.optString("deviceCode", ""),
                    expectsCodeInput = o.optBoolean("expectsCodeInput", false),
                    // Process ownership is always runtime-only and verified live in memory.
                    hasOwnedPtyStdin = false,
                    accountLabel = o.optString("accountLabel", ""),
                    errorMessage = o.optString("errorMessage", ""),
                    startedAtMs = o.optLong("startedAtMs", 0L),
                    updatedAtMs = o.optLong("updatedAtMs", 0L)
                )
            }.getOrNull()
        }
    }
}

/**
 * Pure JVM parser & sanitizer for live interactive CLI login output across
 * common developer CLIs (gh, vercel, netlify, wrangler, gcloud, and --no-localhost flows).
 */
object CliAuthPromptParser {
    private val ANSI_CSI_RE = Regex("\\u001B\\[[0-?]*[ -/]*[@-~]")
    private val ANSI_OSC_RE = Regex("\\u001B\\][^\\u0007\\u001B]*(?:\\u0007|\\u001B\\\\)")
    private val ANSI_SINGLE_RE = Regex("\\u001B[@-Z\\\\-_]")
    private val BRAILLE_SPINNER_RE = Regex("[\\u2800-\\u28FF]+")
    private val URL_RE = Regex("https?://[^\\s'\"<>\\]\\)]+")
    private val AUTH_URL_HINT_RE = Regex(
        "(login|signin|sign-in|oauth|authorize|auth|device|activate|verify|consent|account)",
        RegexOption.IGNORE_CASE
    )
    private val DEVICE_CODE_PATTERNS = listOf(
        Regex("(?:one[-\\s]?time|verification|user|device|pairing)\\s+code\\s*(?:is)?\\s*[:=]?\\s*([A-Z0-9]{4}(?:-[A-Z0-9]{4,5})+)", RegexOption.IGNORE_CASE),
        Regex("(?:enter|type|copy)\\s+(?:the\\s+)?code\\s*[:=]?\\s*([A-Z0-9]{4}-[A-Z0-9]{4})", RegexOption.IGNORE_CASE),
        Regex("(?m)^\\s*code\\s*:\\s*([A-Z0-9]{4}-[A-Z0-9]{4})\\s*$", RegexOption.IGNORE_CASE)
    )
    private val CODE_PROMPT_RE = Regex(
        "(paste\\s+(?:the\\s+|this\\s+)?(?:authorization|auth|verification)?\\s*code|" +
            "enter\\s+(?:the\\s+)?(?:authorization|auth|verification)\\s+code|" +
            "enter\\s+(?:your\\s+)?(?:access|auth|personal)\\s+token|" +
            "enter\\s+code\\s*:|" +
            "authorization\\s+code\\s*:)",
        RegexOption.IGNORE_CASE
    )
    private val SUCCESS_PATTERNS = listOf(
        Regex("(?:success!?\\s+)?logged\\s+in\\s+as\\s+([^\\s,;]+@[^\\s,;]+|[A-Za-z0-9._-]{2,48})", RegexOption.IGNORE_CASE),
        Regex("logged\\s+in\\s+to\\s+[^\\s]+\\s+(?:account|as)\\s+([A-Za-z0-9@._-]{2,64})", RegexOption.IGNORE_CASE),
        Regex("authenticated\\s+as\\s+([A-Za-z0-9@._-]{2,64})", RegexOption.IGNORE_CASE),
        Regex("you\\s+are\\s+now\\s+logged\\s+in(?:\\s+as\\s+([A-Za-z0-9@._-]{2,64}))?", RegexOption.IGNORE_CASE),
        Regex("successfully\\s+(?:logged\\s+in|authenticated)(?:\\s+as\\s+([A-Za-z0-9@._-]{2,64}))?", RegexOption.IGNORE_CASE)
    )
    private val FAILURE_RE = Regex(
        "(authentication\\s+failed|login\\s+failed|authorization\\s+denied|access_denied|expired_token|invalid\\s+code)",
        RegexOption.IGNORE_CASE
    )
    private val CLI_LOGIN_CMD_RE = Regex(
        "(?:^|[;&|]\\s*|\\s+)(?:auth\\s+login|login(?:\\s+--no-localhost|\\s+--device|\\s+--web)?|signin|sign-in)(?:\\s|$)",
        RegexOption.IGNORE_CASE
    )

    private val SECRET_REDACT_PATTERNS = listOf(
        Regex("(?i)(bearer\\s+)[A-Za-z0-9._\\-~+/=]{8,}") to "$1[REDACTED]",
        Regex("\\b(gh[pousr]_[A-Za-z0-9_]{16,})") to "[REDACTED]",
        Regex("\\b(ya29\\.[A-Za-z0-9._\\-]{16,})") to "[REDACTED]",
        Regex("\\b(AIza[0-9A-Za-z_\\-]{20,})") to "[REDACTED]",
        Regex("\\b(eyJ[A-Za-z0-9_\\-]{10,}\\.[A-Za-z0-9_\\-]{10,}\\.[A-Za-z0-9_\\-]{6,})") to "[REDACTED]",
        Regex("(?i)((?:access_token|refresh_token|id_token|api_key|token|secret|password)\\s*[:=]\\s*['\"]?)([^\\s'\"]{8,})") to "$1[REDACTED]",
        Regex("(?i)([?&](?:code|token|access_token|client_secret)=)([^&\\s]+)") to "$1[REDACTED]"
    )

    fun stripAnsiAndSpinners(raw: String): String {
        if (raw.isEmpty()) return ""
        var s = raw.replace("\r\n", "\n")
        s = ANSI_OSC_RE.replace(s, "")
        s = ANSI_CSI_RE.replace(s, "")
        s = ANSI_SINGLE_RE.replace(s, "")
        s = BRAILLE_SPINNER_RE.replace(s, "")
        // Collapse CR spinner overwrites by keeping the final segment on each line.
        val cleanedLines = s.split('\n').map { line ->
            val seg = if (line.contains('\r')) line.substringAfterLast('\r') else line
            seg.replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]"), "")
        }
        return cleanedLines.joinToString("\n")
    }

    fun redactSecrets(raw: String): String {
        if (raw.isEmpty()) return ""
        var out = raw
        for ((re, replacement) in SECRET_REDACT_PATTERNS) {
            out = re.replace(out, replacement)
        }
        return out
    }

    fun isCliAuthLoginCommand(command: String): Boolean {
        val clean = command.trim()
        if (clean.isEmpty()) return false
        return CLI_LOGIN_CMD_RE.containsMatchIn(clean)
    }

    /** Strips trailing prose punctuation from URLs extracted out of CLI output. */
    private fun trimTrailingUrlPunctuation(candidate: String): String {
        var u = candidate.trim()
        while (u.isNotEmpty() && u.last() in charArrayOf('.', ',', ';', ':', '!', ')', ']', '"', '\'')) {
            u = u.dropLast(1)
        }
        return u
    }

    fun parseChunk(rawChunk: String): CliAuthPromptDetection? {
        val clean = stripAnsiAndSpinners(rawChunk)
        if (clean.isBlank()) return null

        val urls = URL_RE.findAll(clean)
            .map { trimTrailingUrlPunctuation(it.value) }
            .mapNotNull { ExternalUrlPolicy.sanitize(it) }
            .distinct()
            .toList()
        val bestUrl = urls.firstOrNull { AUTH_URL_HINT_RE.containsMatchIn(it) } ?: urls.firstOrNull()

        var deviceCode: String? = null
        for (re in DEVICE_CODE_PATTERNS) {
            val m = re.find(clean)
            if (m != null) {
                deviceCode = m.groupValues[1].uppercase(Locale.US)
                break
            }
        }

        val expectsCodeInput = CODE_PROMPT_RE.containsMatchIn(clean)

        var accountLabel: String? = null
        var sawSuccess = false
        for (re in SUCCESS_PATTERNS) {
            val m = re.find(clean) ?: continue
            sawSuccess = true
            val candidate = m.groupValues.getOrNull(1).orEmpty().trim().trimEnd('.', ',', '!', ';')
            if (candidate.isNotEmpty() && !looksLikeSecretToken(candidate)) {
                accountLabel = redactSecrets(candidate)
                break
            }
        }

        val failureMatch = FAILURE_RE.find(clean)
        val isFailure = !sawSuccess && failureMatch != null
        val failureLine = if (isFailure) {
            clean.lineSequence()
                .firstOrNull { FAILURE_RE.containsMatchIn(it) }
                ?.trim()
                ?.let { redactSecrets(it).take(180) }
        } else null

        if (bestUrl == null && deviceCode == null && !expectsCodeInput && !sawSuccess && !isFailure) {
            return null
        }

        return CliAuthPromptDetection(
            loginUrl = bestUrl,
            deviceCode = deviceCode,
            expectsCodeInput = expectsCodeInput,
            accountLabel = if (sawSuccess) (accountLabel ?: "") else null,
            isFailure = isFailure,
            failureLine = failureLine
        )
    }

    /** Guards against mistaking a raw OAuth token or secret code for a display username. */
    private fun looksLikeSecretToken(candidate: String): Boolean {
        val low = candidate.lowercase(Locale.US)
        if (low.startsWith("gho_") || low.startsWith("ghp_") || low.startsWith("ghu_") ||
            low.startsWith("ghs_") || low.startsWith("ya29.") || low.startsWith("aiza") ||
            low.startsWith("eyj")
        ) return true
        return candidate.length >= 40 && !candidate.contains('@')
    }
}
