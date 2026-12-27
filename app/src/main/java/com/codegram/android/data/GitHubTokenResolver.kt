package com.codegram.android.data

import java.io.File

/**
 * Pure JVM-testable GitHub token hygiene, PRoot CLI credential fallback extractor,
 * and automatic `HTTP 401` recovery wrapper. Zero tokens ever logged.
 */
sealed interface TokenResolutionResult {
    data class Valid(
        val token: String,
        val recoveredFromCli: Boolean,
        val login: String = ""
    ) : TokenResolutionResult

    data object NeedsReconnect : TokenResolutionResult
}

object GitHubTokenResolver {
    private val PREFIX_RE = Regex("(?i)^(?:bearer|token)\\s+")
    private val GIT_CREDS_RE = Regex("^https?://[^:@\\s]+:([^@\\s]+)@github\\.com(?:/.*)?$", RegexOption.IGNORE_CASE)
    private val GH_OAUTH_TOKEN_RE = Regex("^\\s*oauth_token\\s*:\\s*[\"']?([^\"'\\s#]+)[\"']?\\s*$")

    /** Strips whitespace, CR/LF, and accidental `token ` / `Bearer ` prefixes. */
    fun sanitizeToken(raw: String?): String {
        var clean = raw.orEmpty()
            .replace("\r", "")
            .replace("\n", "")
            .trim()
        while (PREFIX_RE.containsMatchIn(clean)) {
            clean = clean.replaceFirst(PREFIX_RE, "").trim()
        }
        return clean
    }

    fun extractTokenFromGitCredentials(content: String): String {
        if (content.isBlank()) return ""
        for (line in content.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val m = GIT_CREDS_RE.find(trimmed) ?: continue
            val tok = sanitizeToken(m.groupValues[1])
            if (tok.isNotBlank()) return tok
        }
        return ""
    }

    fun extractTokenFromGhHostsYml(content: String): String {
        if (content.isBlank()) return ""
        var inGithubSection = false
        for (line in content.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            if (!line.startsWith(" ") && !line.startsWith("\t") && trimmed.endsWith(":")) {
                inGithubSection = trimmed.equals("github.com:", ignoreCase = true)
                continue
            }
            if (inGithubSection) {
                val m = GH_OAUTH_TOKEN_RE.find(line) ?: continue
                val tok = sanitizeToken(m.groupValues[1])
                if (tok.isNotBlank()) return tok
            }
        }
        return ""
    }

    /** Probes PRoot CLI credentials in order: `gh/hosts.yml`, then `.git-credentials`. */
    fun readCandidateTokensFromPRoot(rootfsDir: File): List<String> {
        val candidates = linkedSetOf<String>()
        val ghHosts = File(rootfsDir, "root/.config/gh/hosts.yml")
        if (ghHosts.isFile) {
            runCatching { extractTokenFromGhHostsYml(ghHosts.readText(Charsets.UTF_8)) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { candidates += it }
        }
        val gitCreds = File(rootfsDir, "root/.git-credentials")
        if (gitCreds.isFile) {
            runCatching { extractTokenFromGitCredentials(gitCreds.readText(Charsets.UTF_8)) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { candidates += it }
        }
        return candidates.toList()
    }

    fun isHttp401(error: Throwable?): Boolean {
        val msg = error?.message.orEmpty()
        return msg.contains("HTTP 401", ignoreCase = true) ||
            msg.contains("401 Unauthorized", ignoreCase = true) ||
            msg.contains("Bad credentials", ignoreCase = true)
    }

    fun resolveValidToken(
        storedToken: String,
        cliCandidates: List<String>,
        validator: (String) -> String?
    ): TokenResolutionResult {
        val cleanStored = sanitizeToken(storedToken)
        if (cleanStored.isNotBlank()) {
            val login = runCatching { validator(cleanStored) }.getOrNull()
            if (!login.isNullOrBlank()) {
                return TokenResolutionResult.Valid(cleanStored, recoveredFromCli = false, login = login)
            }
        }
        for (raw in cliCandidates) {
            val cand = sanitizeToken(raw)
            if (cand.isBlank() || cand == cleanStored) continue
            val login = runCatching { validator(cand) }.getOrNull()
            if (!login.isNullOrBlank()) {
                return TokenResolutionResult.Valid(cand, recoveredFromCli = true, login = login)
            }
        }
        return TokenResolutionResult.NeedsReconnect
    }

    fun <T> executeWith401Retry(
        storedToken: String,
        cliCandidates: List<String>,
        validator: (String) -> String?,
        onRecoveredToken: (token: String, login: String) -> Unit,
        onNeedsReconnect: () -> Unit,
        call: (String) -> Result<T>
    ): Result<T> {
        val cleanStored = sanitizeToken(storedToken)
        if (cleanStored.isNotBlank()) {
            val first = call(cleanStored)
            if (first.isSuccess) return first
            if (!isHttp401(first.exceptionOrNull())) return first
        }
        val filteredCandidates = cliCandidates.map { sanitizeToken(it) }.filter { it.isNotBlank() && it != cleanStored }.distinct()
        return when (val resolved = resolveValidToken("", filteredCandidates, validator)) {
            is TokenResolutionResult.Valid -> {
                onRecoveredToken(resolved.token, resolved.login)
                call(resolved.token)
            }
            TokenResolutionResult.NeedsReconnect -> {
                onNeedsReconnect()
                Result.failure(IllegalStateException("GitHub session expired"))
            }
        }
    }
}

enum class CreateRepoStep(val label: String) {
    IDLE(""),
    CREATING("Creating on GitHub..."),
    SYNCING("Syncing workspace..."),
    READY("Ready")
}

object CreateGitHubRepoFlow {
    const val FETCH_TIMEOUT_SEC = 4

    /**
     * Fast non-hanging workspace init + bounded 4-second shallow fetch so GitHub's
     * initial `auto_init` commit never stalls repository creation.
     */
    fun buildFastLocalInitCommand(
        workspaceDir: String,
        cloneUrl: String,
        defaultBranch: String,
        authCloneUrl: String = cloneUrl
    ): String {
        val dir = workspaceDir.replace("\"", "\\\"")
        val branch = defaultBranch.ifBlank { "main" }.replace("\"", "\\\"")
        val remoteUrl = cloneUrl.replace("\"", "\\\"")
        val fetchUrl = authCloneUrl.replace("\"", "\\\"")
        return "mkdir -p \"$dir\" && " +
            "if [ ! -d \"$dir/.git\" ]; then git -C \"$dir\" init -b \"$branch\" >/dev/null 2>&1 || git -C \"$dir\" init >/dev/null 2>&1; fi && " +
            "(git -C \"$dir\" remote add origin \"$remoteUrl\" >/dev/null 2>&1 || git -C \"$dir\" remote set-url origin \"$remoteUrl\" >/dev/null 2>&1) && " +
            "if command -v timeout >/dev/null 2>&1; then " +
            "timeout $FETCH_TIMEOUT_SEC git -C \"$dir\" fetch --depth 1 \"$fetchUrl\" \"$branch\" >/dev/null 2>&1 || true; " +
            "else git -C \"$dir\" fetch --depth 1 \"$fetchUrl\" \"$branch\" >/dev/null 2>&1 || true; fi"
    }

    fun prependRepo(existing: List<GitHubRepo>, created: GitHubRepo): List<GitHubRepo> {
        val withoutDup = existing.filterNot { it.fullName.equals(created.fullName, ignoreCase = true) }
        return listOf(created) + withoutDup
    }
}
