package com.codegram.android.agents

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object SecretMasker {
    private val patterns: List<Pair<Regex, String>> = listOf(
        Regex("sk-ant-[A-Za-z0-9_\\-]{12,}") to "[REDACTED]",
        Regex("sk-[A-Za-z0-9_\\-]{16,}") to "[REDACTED]",
        Regex("AIza[0-9A-Za-z_\\-]{20,}") to "[REDACTED]",
        Regex("gh[pousr]_[A-Za-z0-9]{20,}") to "[REDACTED]",
        Regex("(Bearer\\s+)[A-Za-z0-9._\\-]{16,}") to "$1[REDACTED]",
        Regex("((?:access_token|refresh_token|api_key|client_secret|authorization_code|code)=)[^&\\s'\"]{8,}", RegexOption.IGNORE_CASE) to "$1[REDACTED]"
    )

    fun mask(input: String): String {
        if (input.isEmpty()) return input
        var out = input
        for ((regex, repl) in patterns) {
            out = regex.replace(out, repl)
        }
        return out
    }

    /**
     * Extracts an OAuth authorization code whether the user pastes a full
     * callback URL (e.g. http://localhost/callback?code=4/0A...&scope=...)
     * or a raw authorization code directly.
     */
    fun extractOAuthCode(rawInput: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.contains("code=") && (trimmed.startsWith("http://") || trimmed.startsWith("https://") || trimmed.contains("?"))) {
            val query = runCatching { URI(trimmed).rawQuery }.getOrNull()
                ?: trimmed.substringAfter("?", "")
            val pairs = query.split("&")
            for (pair in pairs) {
                if (pair.startsWith("code=")) {
                    val rawValue = pair.removePrefix("code=")
                    return runCatching {
                        URLDecoder.decode(rawValue, StandardCharsets.UTF_8.name())
                    }.getOrDefault(rawValue).trim()
                }
            }
        }
        return trimmed
    }

    /**
     * Extracts the first Google/OAuth URL printed by an interactive PTY login flow.
     */
    fun extractAuthUrl(output: String): String? {
        val regex = Regex("https://(?:accounts\\.google\\.com|claude\\.ai|console\\.anthropic\\.com|openrouter\\.ai|platform\\.openai\\.com|api\\.openai\\.com|aistudio\\.google\\.com|auth\\.[a-z0-9.-]+)/[^\\s'\"<>\\x1b]+")
        return regex.find(output)?.value?.trimEnd('.', ',', ')', ']')
    }
}
