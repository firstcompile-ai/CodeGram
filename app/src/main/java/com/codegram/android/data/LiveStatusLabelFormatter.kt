package com.codegram.android.data

import java.util.Locale

/**
 * Current high-level phase of an active `agy` turn.
 * Used as the fallback live status label whenever no tool is currently running.
 */
enum class LiveTurnPhase {
    IDLE,
    THINKING,
    GENERATING,
    WORKING
}

/**
 * Normalized snapshot of an active real `agy` tool call derived strictly from
 * ACP / `StdioAgentBridge` event fields (`tool`, `kind`, `summary`, `detail`, `cwd`).
 */
data class RunningToolSnapshot(
    val callId: String,
    val tool: String,
    val kind: String = "",
    val summary: String = "",
    val detail: String = "",
    val cwd: String = "",
    val isNewFile: Boolean = false
)

/**
 * Pure JVM-testable formatter mapping real `agy` turn phases and tool events
 * into concise single-line muted status labels with strict secret redaction.
 */
object LiveStatusLabelFormatter {
    const val THINKING = "Thinking\u2026"
    const val GENERATING = "Generating\u2026"
    const val WORKING = "Working\u2026"
    const val WAITING_FOR_APPROVAL = "Waiting for approval"
    const val GENERATING_IMAGE = "Generating image\u2026"

    private val IMAGE_TOOLS = setOf(
        "generate_image", "create_image", "image_gen", "imagen", "draw_image", "render_image"
    )
    private val WEB_BROWSE_TOOLS = setOf(
        "read_url_content", "fetch_url", "web_fetch", "browse_url", "open_url", "http_fetch"
    )
    private val WEB_SEARCH_TOOLS = setOf("web_search", "search_web")
    private val CREATE_ONLY_TOOLS = setOf("create_file", "new_file", "create_new_file")
    private val EDIT_TOOLS = setOf(
        "write_file", "write_to_file", "edit_file",
        "replace_file_content", "multi_replace_file_content",
        "sed_file", "notebook_edit"
    )
    private val LIST_TOOLS = setOf("list_dir", "find_by_name", "glob", "ls")
    private val SEARCH_TOOLS = setOf("grep_search", "rg", "grep", "search_files")
    private val READ_TOOLS = setOf("read_file", "view_file")
    private val SHELL_TOOLS = setOf("run_command", "run_shell_command", "bash", "shell", "execute")

    private val DELETE_TOOL_RE = Regex("""\b(?:delete|remove|unlink|rm_file|rm)\b""")
    private val URL_RE = Regex("""https?://[^\s'"`<>)]+""", RegexOption.IGNORE_CASE)
    private val URL_HOST_RE = Regex("""^https?://(?:[^/@\s]+@)?([A-Za-z0-9.\-:]+)(?:[/?#].*)?$""", RegexOption.IGNORE_CASE)
    private val ENV_ASSIGN_RE = Regex("""(?:^|\s)(?:export\s+)?[A-Za-z_][A-Za-z0-9_]*=(?:"[^"]*"|'[^']*'|[^\s;&|]*)""")
    private val AUTH_HEADER_FLAG_RE = Regex("""(?i)(?:-H|--header)(?:\s+|=)(?:"[^"]*"|'[^']*'|\S+)""")
    private val AUTH_HEADER_INLINE_RE = Regex("""(?i)\b(?:authorization|proxy-authorization|cookie|set-cookie|x-api-key|x-auth-token)\s*:\s*(?:"[^"]*"|'[^']*'|\S+(?:\s+\S+)?)""")
    private val SECRET_FLAG_RE = Regex("""(?i)(?:--(?:token|api-key|apikey|password|passwd|pwd|pass|secret|auth|bearer|client-secret|access-token)|-[up])(?:\s+|=)(?:"[^"]*"|'[^']*'|\S+)""")
    private val BEARER_TOKEN_RE = Regex("""(?i)\b(?:bearer|basic)\s+[A-Za-z0-9._~+/=-]+""")
    private val KNOWN_SECRET_VALUE_RE = Regex(
        """\b(?:gh[pousr]_[A-Za-z0-9_]{10,}|github_pat_[A-Za-z0-9_]{10,}|sk-[A-Za-z0-9_-]{10,}|AIza[A-Za-z0-9_-]{10,}|ya29\.[A-Za-z0-9._-]+|xox[baprs]-[A-Za-z0-9-]+|AKIA[0-9A-Z]{12,}|eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]*)\b"""
    )
    private val URL_QUERY_FRAGMENT_RE = Regex("""(https?://[^\s?#'"`<>)]+)[?#][^\s'"`<>)]*""", RegexOption.IGNORE_CASE)
    private val URL_USERINFO_RE = Regex("""(https?://)[^/@\s]+@""", RegexOption.IGNORE_CASE)
    private val WHITESPACE_RE = Regex("""\s+""")

    private val INSTALL_CMD_RE = Regex(
        """^(?:sudo\s+)?(?:apt-get|apt|pip3?|npm|pnpm|yarn|pkg|cargo)\s+(?:install|add|i)\b(.*)$""",
        RegexOption.IGNORE_CASE
    )
    private val APK_BUILD_RE = Regex(
        """\b(?:gradlew|gradle)\b.*\b(?:assemble\w*|bundle\w*)\b|\b(?:apksigner|aapt2)\b""",
        RegexOption.IGNORE_CASE
    )
    private val TEST_CMD_RE = Regex(
        """\b(?:gradlew|gradle)\b.*\b(?:test\w*|check|connectedandroidtest)\b|\b(?:pytest|jest|vitest)\b|\bpython3?\s+-m\s+unittest\b|\b(?:npm|yarn|pnpm)\s+test\b|\b(?:cargo|go|flutter)\s+test\b""",
        RegexOption.IGNORE_CASE
    )
    private val GIT_SYNC_RE = Regex(
        """\bgit\s+(?:pull|push|fetch|clone|sync|rebase)\b""",
        RegexOption.IGNORE_CASE
    )
    private val CD_PREFIX_RE = Regex("""^cd\s+(?:"[^"]*"|'[^']*'|[^\s;&|]+)\s*(?:&&|;)\s*""")
    private val PACKAGE_TOKEN_RE = Regex("""^@?[A-Za-z0-9][A-Za-z0-9._:/-]*$""")

    fun formatLabel(
        phase: LiveTurnPhase,
        pendingApproval: Boolean,
        activeTool: RunningToolSnapshot?,
        workspacePath: String = ""
    ): String {
        if (pendingApproval) return WAITING_FOR_APPROVAL
        if (activeTool != null) return formatTool(activeTool, workspacePath)
        return when (phase) {
            LiveTurnPhase.THINKING -> THINKING
            LiveTurnPhase.GENERATING -> GENERATING
            LiveTurnPhase.WORKING -> WORKING
            LiveTurnPhase.IDLE -> ""
        }
    }

    fun formatTool(tool: RunningToolSnapshot, workspacePath: String = ""): String {
        val name = tool.tool.trim().lowercase(Locale.US)
        val kind = tool.kind.trim().lowercase(Locale.US)
        val effectiveWs = tool.cwd.ifBlank { workspacePath }

        // 1. Image generation
        if (name in IMAGE_TOOLS) {
            return GENERATING_IMAGE
        }

        // 2. Web browsing / URL fetching
        if (name in WEB_BROWSE_TOOLS || name.startsWith("browser_")) {
            val host = extractSafeHost(tool.detail)
            return if (host.isNotBlank()) "Browsing $host" else "Browsing"
        }
        if (name in WEB_SEARCH_TOOLS) {
            val host = extractSafeHost(tool.detail)
            if (host.isNotBlank()) return "Browsing $host"
            val q = extractSearchQuery(tool)
            return if (q.isNotBlank()) "Searching $q" else "Searching"
        }

        // 3. Delete
        if (kind == "delete" || DELETE_TOOL_RE.containsMatchIn(name)) {
            val file = formatShortFile(tool.detail, effectiveWs)
            return if (file.isNotBlank()) "Deleting $file" else "Deleting"
        }

        // 4. Create vs Edit (use Creating ONLY when the event explicitly proves the file is new)
        if (tool.isNewFile || kind == "create" || name in CREATE_ONLY_TOOLS) {
            val file = formatShortFile(tool.detail, effectiveWs)
            return if (file.isNotBlank()) "Creating $file" else "Creating"
        }
        if (kind in setOf("edit", "write") || name in EDIT_TOOLS) {
            val file = formatShortFile(tool.detail, effectiveWs)
            return if (file.isNotBlank()) "Editing $file" else "Editing"
        }

        // 5. List / Search / Read
        if (kind == "list" || name in LIST_TOOLS) {
            val folder = formatShortFolder(tool.detail, effectiveWs)
            return if (folder.isNotBlank()) "Exploring $folder" else "Exploring"
        }
        if (kind == "search" || name in SEARCH_TOOLS) {
            val query = extractSearchQuery(tool)
            return if (query.isNotBlank()) "Searching $query" else "Searching"
        }
        if (kind == "read" || name in READ_TOOLS) {
            val file = formatShortFile(tool.detail, effectiveWs)
            return if (file.isNotBlank()) "Reading $file" else "Reading"
        }

        // 6. Shell command
        if (kind == "execute" || name in SHELL_TOOLS) {
            return formatShellCommand(tool.detail)
        }

        // 7. MCP tools
        if (isMcpToolName(name)) {
            val cleanTool = cleanMcpToolName(name)
            return if (cleanTool.isNotBlank()) "Calling $cleanTool" else "Calling"
        }

        // 8. Unknown tool fallback
        return WORKING
    }

    private fun isMcpToolName(lowerName: String): Boolean {
        return lowerName.startsWith("mcp__") ||
            lowerName.startsWith("mcp_") ||
            lowerName.startsWith("mcp:") ||
            lowerName.contains("__")
    }

    private fun cleanMcpToolName(lowerName: String): String {
        val stripped = when {
            lowerName.startsWith("mcp__") -> lowerName.substringAfterLast("__")
            lowerName.startsWith("mcp:") -> lowerName.substringAfterLast(":")
            lowerName.contains("__") -> lowerName.substringAfterLast("__")
            lowerName.startsWith("mcp_") -> lowerName.removePrefix("mcp_")
            else -> lowerName
        }
        val safe = redactSecrets(stripped).replace(Regex("[^a-zA-Z0-9._-]"), "")
        return shortenSingleLine(safe, maxChars = 32)
    }

    fun formatShellCommand(rawCommand: String): String {
        val candidate = extractFirstMeaningfulCommandLine(rawCommand)
        if (candidate.isBlank()) return "Running"

        if (APK_BUILD_RE.containsMatchIn(candidate)) return "Building APK"
        if (TEST_CMD_RE.containsMatchIn(candidate)) return "Running tests"
        if (GIT_SYNC_RE.containsMatchIn(candidate)) return "Syncing Git"

        val installMatch = INSTALL_CMD_RE.find(candidate)
        if (installMatch != null) {
            val pkg = extractFirstPackageToken(installMatch.groupValues[1])
            return if (pkg.isNotBlank()) "Installing $pkg" else "Installing"
        }

        val short = shortenSingleLine(candidate, maxChars = 36)
        return if (short.isNotBlank()) "Running $short" else "Running"
    }

    private val BARE_CD_LINE_RE = Regex("""^cd\s+(?:"[^"]*"|'[^']*'|[^\s;&|]+)$""")
    private val SET_OPT_LINE_RE = Regex("""^set\s+-[a-zA-Z]+(?:\s+pipefail)?$""")

    fun extractFirstMeaningfulCommandLine(raw: String): String {
        if (raw.isBlank()) return ""
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            if (BARE_CD_LINE_RE.matches(trimmed) || SET_OPT_LINE_RE.matches(trimmed)) continue
            val redacted = redactSecrets(trimmed)
            if (redacted.isBlank() || redacted == "export") continue
            val stripped = stripLeadingCdAndExports(redacted)
            if (stripped.isBlank() || stripped == "export") continue
            if (BARE_CD_LINE_RE.matches(stripped) || SET_OPT_LINE_RE.matches(stripped)) continue
            return stripped
        }
        return ""
    }

    private fun stripLeadingCdAndExports(cmd: String): String {
        var cur = cmd.trim()
        repeat(4) {
            val afterCd = CD_PREFIX_RE.replaceFirst(cur, "").trim()
            if (afterCd != cur) {
                cur = afterCd
                return@repeat
            }
            val afterEnv = cur.replaceFirst(Regex("""^(?:export\s+)?[A-Za-z_][A-Za-z0-9_]*=(?:"[^"]*"|'[^']*'|[^\s;&|]+)\s*"""), "").trim()
            if (afterEnv != cur) {
                cur = afterEnv
                return@repeat
            }
            return cur
        }
        return cur
    }

    private fun extractFirstPackageToken(rawArgs: String): String {
        val tokens = rawArgs.trim().split(WHITESPACE_RE)
        var skipNext = false
        for (tok in tokens) {
            if (tok.isBlank()) continue
            if (skipNext) {
                skipNext = false
                continue
            }
            if (tok == "&&" || tok == ";" || tok == "|" || tok == "||") break
            if (tok == "-r" || tok == "--requirement" || tok == "-c" || tok == "--constraint" || tok == "-o" || tok == "-t") {
                skipNext = true
                continue
            }
            if (tok.startsWith("-")) continue
            if (tok.contains("://") || tok.contains("=") || tok.startsWith(".") || tok.startsWith("/")) continue
            val clean = tok.trim('"', '\'', ',', ';')
            if (clean.isNotBlank() && PACKAGE_TOKEN_RE.matches(clean) && !KNOWN_SECRET_VALUE_RE.containsMatchIn(clean)) {
                return shortenSingleLine(clean, maxChars = 28)
            }
        }
        return ""
    }

    fun redactSecrets(raw: String): String {
        if (raw.isBlank()) return ""
        var out = raw.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ')
        out = URL_USERINFO_RE.replace(out, "$1")
        out = URL_QUERY_FRAGMENT_RE.replace(out, "$1")
        out = AUTH_HEADER_FLAG_RE.replace(out, "")
        out = AUTH_HEADER_INLINE_RE.replace(out, "")
        out = SECRET_FLAG_RE.replace(out, "")
        out = BEARER_TOKEN_RE.replace(out, "")
        out = ENV_ASSIGN_RE.replace(out, " ")
        out = KNOWN_SECRET_VALUE_RE.replace(out, "[redacted]")
        out = out.replace(Regex("""^\s*(?:&&|;|\|\|?)\s*"""), "")
        out = out.replace(Regex("""\s*(?:&&|;|\|\|?)\s*$"""), "")
        out = out.replace(WHITESPACE_RE, " ").trim()
        return out
    }

    fun extractSafeHost(raw: String): String {
        if (raw.isBlank()) return ""
        val trimmed = raw.trim()
        val url = URL_RE.find(trimmed)?.value ?: trimmed
        val hostMatch = URL_HOST_RE.find(url) ?: return ""
        val host = hostMatch.groupValues[1].trim()
        return if (host.contains('.') || host.equals("localhost", ignoreCase = true)) {
            shortenSingleLine(host, maxChars = 36)
        } else {
            ""
        }
    }

    private fun extractSearchQuery(tool: RunningToolSnapshot): String {
        val summary = tool.summary.trim()
        val candidate = when {
            summary.startsWith("Searching for ", ignoreCase = true) ->
                summary.removeRange(0, "Searching for ".length).trim()
            summary.startsWith("Searching web: ", ignoreCase = true) ->
                summary.removeRange(0, "Searching web: ".length).trim()
            summary.startsWith("Searching ", ignoreCase = true) &&
                !summary.equals("Searching code", ignoreCase = true) &&
                !summary.equals("Searching web", ignoreCase = true) ->
                summary.removeRange(0, "Searching ".length).trim()
            tool.detail.isNotBlank() && !looksLikeBarePath(tool.detail) -> tool.detail.trim()
            else -> ""
        }
        if (candidate.isBlank()) return ""
        if (KNOWN_SECRET_VALUE_RE.containsMatchIn(candidate) ||
            candidate.contains("authorization:", ignoreCase = true) ||
            candidate.contains("bearer ", ignoreCase = true) ||
            candidate.contains("--token", ignoreCase = true) ||
            candidate.contains("--password", ignoreCase = true) ||
            candidate.contains("--api-key", ignoreCase = true) ||
            Regex("""^[A-Za-z_][A-Za-z0-9_]*=""").containsMatchIn(candidate)
        ) {
            return ""
        }
        val clean = redactSecrets(candidate)
        if (clean.isBlank() || clean == "[redacted]") return ""
        return shortenSingleLine(clean, maxChars = 32)
    }

    private fun looksLikeBarePath(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.startsWith("/") || trimmed.startsWith("./") || trimmed.startsWith("../")
    }

    fun formatShortFile(rawPath: String, workspacePath: String = ""): String {
        val single = redactSecrets(rawPath).trim('"', '\'', ' ')
        if (single.isBlank() || single == "[redacted]") return ""
        if (single.contains("://")) return ""
        val normalized = single.replace('\\', '/').trimEnd('/')
        if (normalized.isBlank()) return ""
        val wsNorm = workspacePath.replace('\\', '/').trimEnd('/')
        val rel = if (wsNorm.isNotBlank() && normalized.startsWith("$wsNorm/")) {
            normalized.removePrefix("$wsNorm/")
        } else {
            normalized
        }
        val base = rel.substringAfterLast('/')
        return shortenSingleLine(base, maxChars = 32)
    }

    fun formatShortFolder(rawPath: String, workspacePath: String = ""): String {
        val single = redactSecrets(rawPath).trim('"', '\'', ' ')
        if (single.isBlank() || single == "[redacted]") return ""
        if (single.contains("://")) return ""
        val normalized = single.replace('\\', '/').trimEnd('/')
        if (normalized.isBlank() || normalized == "/") return ""
        val wsNorm = workspacePath.replace('\\', '/').trimEnd('/')
        val rel = when {
            wsNorm.isNotBlank() && normalized == wsNorm -> normalized.substringAfterLast('/')
            wsNorm.isNotBlank() && normalized.startsWith("$wsNorm/") -> normalized.removePrefix("$wsNorm/")
            else -> normalized.split('/').filter { it.isNotBlank() }.takeLast(2).joinToString("/")
        }
        val parts = rel.split('/').filter { it.isNotBlank() }
        val shortRel = parts.takeLast(2).joinToString("/")
        return shortenSingleLine(shortRel, maxChars = 32)
    }

    private fun shortenSingleLine(raw: String, maxChars: Int): String {
        val clean = raw.replace(WHITESPACE_RE, " ").trim()
        if (clean.length <= maxChars) return clean
        val cut = clean.take(maxChars - 1)
        val lastSpace = cut.lastIndexOf(' ')
        val base = if (lastSpace >= maxChars / 2) cut.substring(0, lastSpace) else cut
        return base.trimEnd(' ', ',', ';', '.', '-', '_') + "\u2026"
    }
}

/**
 * Thread-safe per-session tracker that maintains the active phase, running tool order,
 * finished tool IDs (ignoring late updates), and pending permission override.
 * Emits a new String ONLY when the visible label actually changes.
 */
class LiveStatusTracker {
    private var phase: LiveTurnPhase = LiveTurnPhase.IDLE
    private var pendingApproval: Boolean = false
    private val runningTools: LinkedHashMap<String, RunningToolSnapshot> = LinkedHashMap()
    private val finishedToolIds: MutableSet<String> = HashSet()
    private var workspacePath: String = ""
    private var lastEmittedLabel: String = ""

    @Synchronized
    fun beginTurn(workspacePath: String): String? {
        this.workspacePath = workspacePath
        phase = LiveTurnPhase.THINKING
        pendingApproval = false
        runningTools.clear()
        finishedToolIds.clear()
        return emitIfChanged()
    }

    @Synchronized
    fun onThought(): String? {
        if (phase == LiveTurnPhase.IDLE) return null
        phase = LiveTurnPhase.THINKING
        return emitIfChanged()
    }

    @Synchronized
    fun onToken(): String? {
        if (phase == LiveTurnPhase.IDLE) return null
        phase = LiveTurnPhase.GENERATING
        return emitIfChanged()
    }

    @Synchronized
    fun onToolStart(snapshot: RunningToolSnapshot): String? {
        if (snapshot.callId.isBlank()) return null
        if (snapshot.callId in finishedToolIds) return null
        phase = LiveTurnPhase.WORKING
        val existing = runningTools[snapshot.callId]
        if (existing != null) {
            // Preserve insertion order so an older running tool never steals focus from a newer tool.
            runningTools[snapshot.callId] = existing.copy(
                tool = snapshot.tool.ifBlank { existing.tool },
                kind = snapshot.kind.ifBlank { existing.kind },
                summary = snapshot.summary.ifBlank { existing.summary },
                detail = snapshot.detail.ifBlank { existing.detail },
                cwd = snapshot.cwd.ifBlank { existing.cwd },
                isNewFile = existing.isNewFile || snapshot.isNewFile
            )
        } else {
            runningTools[snapshot.callId] = snapshot
        }
        return emitIfChanged()
    }

    @Synchronized
    fun onToolEnd(callId: String): String? {
        if (callId.isBlank()) return null
        finishedToolIds.add(callId)
        runningTools.remove(callId)
        if (phase == LiveTurnPhase.IDLE) return null
        return emitIfChanged()
    }

    @Synchronized
    fun onPendingApproval(isPending: Boolean): String? {
        if (phase == LiveTurnPhase.IDLE && !isPending) return null
        pendingApproval = isPending
        return emitIfChanged()
    }

    @Synchronized
    fun clear(): String? {
        phase = LiveTurnPhase.IDLE
        pendingApproval = false
        runningTools.clear()
        finishedToolIds.clear()
        return emitIfChanged()
    }

    @Synchronized
    fun currentLabel(): String {
        val mostRecentRunning = runningTools.values.lastOrNull()
        return LiveStatusLabelFormatter.formatLabel(
            phase = phase,
            pendingApproval = pendingApproval,
            activeTool = mostRecentRunning,
            workspacePath = workspacePath
        )
    }

    private fun emitIfChanged(): String? {
        val next = currentLabel()
        if (next == lastEmittedLabel) return null
        lastEmittedLabel = next
        return next
    }
}
