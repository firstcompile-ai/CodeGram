package com.codegram.android.data

enum class AgentId(val id: String, val displayName: String, val shortHeader: String) {
    AGY("agy", "Antigravity CLI", "Antigravity");

    companion object {
        fun fromId(value: String): AgentId =
            entries.firstOrNull { it.id.equals(value, ignoreCase = true) } ?: AGY
    }
}

enum class AuthStatus(val value: String) {
    SIGNED_OUT("signed_out"),
    SIGNED_IN("signed_in"),
    API_KEY("api_key");

    companion object {
        fun fromValue(v: String): AuthStatus =
            entries.firstOrNull { it.value == v } ?: SIGNED_OUT
    }
}

enum class ApprovalPolicy(val value: String, val label: String, val description: String) {
    ASK("ask", "Ask", "Auto-approve safe reads; ask before edits, deletes, and shell commands."),
    AUTO_EDIT("auto_edit", "Auto Edit", "Auto-approve edits and routine dev/build commands; ask before sensitive actions."),
    AUTO("full_access", "Full Access", "100% autonomous — zero permission approval cards, full tool & build access.");

    val isFullAccess: Boolean get() = this == AUTO

    companion object {
        fun fromValue(v: String): ApprovalPolicy = when (v.lowercase().trim()) {
            "full_access", "auto", "turbo", "yolo" -> AUTO
            "auto_edit", "auto-edit", "autoedit", "balanced" -> AUTO_EDIT
            else -> ASK
        }
    }
}

enum class PermissionDecision { ALLOW, ASK }

/**
 * Pure JUnit-testable 3-tier permission classifier mirroring agy_acp_client.py exactly.
 */
object PermissionPolicyClassifier {
    private val READ_TOOLS = setOf("read_file", "view_file", "list_dir", "grep_search", "find_by_name")
    private val EDIT_TOOLS = setOf("write_file", "write_to_file", "edit_file", "replace_file_content", "multi_replace_file_content", "sed_file", "notebook_edit")
    private val DELETE_RE = Regex("(delete_file|remove_file|unlink|rmdir|\\brm\\s+(-[rRfF]+\\s+)?)", RegexOption.IGNORE_CASE)
    private val DESTRUCTIVE_GIT_RE = Regex("git\\s+(push\\s+(--force|-f)|reset\\s+--hard|clean\\s+-[a-zA-Z]*f)", RegexOption.IGNORE_CASE)
    private val SENSITIVE_PATH_RE = Regex("(\\.env\\b|\\.jks\\b|\\.keystore\\b|keystore\\.properties|/root/\\.agy|/root/\\.gemini|/etc/)", RegexOption.IGNORE_CASE)
    private val PIPE_SH_RE = Regex("(curl|wget)[^\\n|]*\\|\\s*(sh|bash|zsh)", RegexOption.IGNORE_CASE)
    private val ROUTINE_CMD_RE = Regex(
        "^\\s*(ls|cat|head|tail|pwd|echo|rg|grep|find|git\\s+(status|diff|log|branch)|python3\\b|node\\b|npm\\s+(test|run\\s+build|run\\s+lint)|\\./gradlew\\b|pytest\\b|javac\\b|ktlint\\b|cd\\s+)",
        RegexOption.IGNORE_CASE
    )

    fun isSensitiveAction(toolName: String, targetOrCommand: String): Boolean {
        val name = toolName.lowercase().trim()
        val txt = targetOrCommand.trim()
        return DELETE_RE.containsMatchIn(name) ||
            DELETE_RE.containsMatchIn(txt) ||
            DESTRUCTIVE_GIT_RE.containsMatchIn(txt) ||
            SENSITIVE_PATH_RE.containsMatchIn(txt) ||
            PIPE_SH_RE.containsMatchIn(txt) ||
            txt.contains("chmod 777", ignoreCase = true) ||
            txt.contains("mkfs", ignoreCase = true) ||
            txt.contains("sudo rm", ignoreCase = true)
    }

    fun isRoutineDevCommand(command: String): Boolean {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return false
        if (isSensitiveAction("run_command", trimmed)) return false
        // Support chained commands only if every segment is routine (no hidden destructive segment)
        val segments = trimmed.split(Regex("\\s*&&\\s*|\\s*;\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
        return segments.isNotEmpty() && segments.all { seg ->
            ROUTINE_CMD_RE.containsMatchIn(seg) || seg.contains("py_compile")
        }
    }

    fun isReadTool(toolName: String, kind: String): Boolean {
        val name = toolName.lowercase().trim()
        val k = kind.lowercase().trim()
        return k in listOf("read", "search") || name in READ_TOOLS
    }

    fun isEditTool(toolName: String, kind: String): Boolean {
        val name = toolName.lowercase().trim()
        val k = kind.lowercase().trim()
        return k in listOf("edit", "write") || name in EDIT_TOOLS
    }

    fun isCommandTool(toolName: String, kind: String): Boolean {
        val name = toolName.lowercase().trim()
        val k = kind.lowercase().trim()
        return k == "execute" || name in listOf("run_command", "run_shell_command", "bash", "shell", "execute")
    }

    /** Pure lexical containment guard (Python ACP client also verifies os.path.realpath). */
    fun isPathInsideWorkspace(targetPath: String, workspace: String): Boolean {
        val raw = targetPath.trim().trim('"', '\'')
        if (raw.isEmpty()) return false
        if (workspace.isBlank()) return raw.startsWith("/") || (!raw.startsWith("..") && !raw.contains("/../"))
        return try {
            val ws = java.nio.file.Paths.get(workspace).toAbsolutePath().normalize()
            val candidate = when {
                raw.startsWith("~/") || raw == "~" -> java.nio.file.Paths.get("/root").resolve(raw.removePrefix("~").trimStart('/')).normalize()
                raw.startsWith("/") -> java.nio.file.Paths.get(raw).toAbsolutePath().normalize()
                else -> ws.resolve(raw).normalize()
            }
            candidate.startsWith(ws)
        } catch (_: Exception) {
            false
        }
    }

    fun classifyTitle(toolName: String, commandOrPath: String): Pair<String, Boolean> {
        val sensitive = isSensitiveAction(toolName, commandOrPath)
        val name = toolName.lowercase()
        val title = when {
            DELETE_RE.containsMatchIn(name) || DELETE_RE.containsMatchIn(commandOrPath) -> "Delete file"
            sensitive -> "Sensitive action"
            name in EDIT_TOOLS -> "Edit file"
            name in listOf("run_command", "run_shell_command", "bash", "shell", "execute") -> "Run command"
            name in READ_TOOLS -> "Read file"
            else -> if (toolName.isNotBlank()) "Allow $toolName" else "Review action"
        }
        return title to sensitive
    }

    fun decide(
        policy: ApprovalPolicy,
        toolName: String,
        kind: String,
        targetOrCommand: String,
        workspacePath: String = ""
    ): PermissionDecision {
        if (policy == ApprovalPolicy.AUTO) return PermissionDecision.ALLOW
        val name = toolName.lowercase().trim()
        val isRead = isReadTool(name, kind)
        val isEdit = isEditTool(name, kind)
        val isCmd = isCommandTool(name, kind)

        if (isSensitiveAction(name, targetOrCommand)) return PermissionDecision.ASK

        val pathAllowed = if (isRead || isEdit) {
            targetOrCommand.isNotBlank() && isPathInsideWorkspace(targetOrCommand, workspacePath)
        } else {
            true
        }
        return when (policy) {
            ApprovalPolicy.ASK -> if (isRead && pathAllowed) PermissionDecision.ALLOW else PermissionDecision.ASK
            ApprovalPolicy.AUTO_EDIT -> when {
                (isRead || isEdit) && pathAllowed -> PermissionDecision.ALLOW
                isCmd && isRoutineDevCommand(targetOrCommand) -> PermissionDecision.ALLOW
                else -> PermissionDecision.ASK
            }
            ApprovalPolicy.AUTO -> PermissionDecision.ALLOW
        }
    }
}

/**
 * Maps UI approval decisions to real server-provided option ids.
 * Any unknown, blank, denied, or cancelled decision resolves to a non-allow outcome
 * so an unanswered/unrecognized action can NEVER be executed.
 */
object ApprovalDecisionResolver {
    const val CANCEL = "__cancelled__"

    fun allowOptionId(options: List<ApprovalOption>): String? {
        if (options.isEmpty()) return null
        return options.firstOrNull {
            it.kind.equals("allow_always", true) || it.optionId.equals("allow_always", true)
        }?.optionId ?: options.firstOrNull {
            it.kind.equals("allow_once", true) || it.optionId.equals("allow_once", true)
        }?.optionId ?: options.firstOrNull {
            it.kind.startsWith("allow", true) || it.optionId.equals("allow", true)
        }?.optionId
    }

    fun rejectOptionId(options: List<ApprovalOption>): String? {
        if (options.isEmpty()) return null
        return options.firstOrNull {
            it.kind.startsWith("reject", true) || it.kind.startsWith("deny", true) ||
                it.optionId.equals("deny", true) || it.optionId.equals("reject", true)
        }?.optionId
    }

    fun resolve(options: List<ApprovalOption>, decision: String): String {
        val raw = decision.trim()
        if (raw.isEmpty()) {
            return rejectOptionId(options) ?: if (options.isEmpty()) "deny" else CANCEL
        }
        // Direct server option ids are passed through (including reject ids).
        if (options.any { it.optionId == raw }) return raw

        val lower = raw.lowercase()
        val wantsAllow = lower in setOf("allow", "allow_once", "allow_session", "allow_always")
        if (wantsAllow) {
            return allowOptionId(options) ?: if (options.isEmpty()) raw else CANCEL
        }
        if (lower in setOf("deny", "reject", "cancel", "__cancelled__")) {
            return rejectOptionId(options) ?: if (options.isEmpty()) "deny" else CANCEL
        }
        // Unknown decision must NEVER allow execution.
        return rejectOptionId(options) ?: CANCEL
    }
}

enum class ThemeMode(val id: String, val label: String) {
    SYSTEM("system", "System"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun fromId(v: String): ThemeMode = entries.firstOrNull { it.id == v } ?: DARK
    }
}

enum class LogoStyle(val id: String, val label: String) {
    FULL_COLOR("full_color", "Full color"),
    ZENITH("zenith", "Zenith"),
    GRAPHITE("graphite", "Graphite");

    companion object {
        fun fromId(v: String): LogoStyle = entries.firstOrNull { it.id == v } ?: FULL_COLOR
    }
}

data class AgentUsageRollup(
    val todayTurns: Int = 0,
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val lastContextPercent: Int = 0,
    val quotaLabel: String = "",
    val isEstimated: Boolean = true
)

data class ProviderUsageStats(
    val agentId: AgentId,
    val isInstalled: Boolean = false,
    val authStatus: AuthStatus = AuthStatus.SIGNED_OUT,
    val activeModelLabel: String = "CLI Default",
    val contextPercent: Int = 0,
    val todayTurns: Int = 0,
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val totalSessions: Int = 0,
    val quotaLabel: String = "",
    val isEstimated: Boolean = true
)

data class RealUsageMetrics(
    val contextPercent: Int = 0,
    val runtimeSizeBytes: Long = 0L,
    val runtimeBudgetBytes: Long = 1024L * 1024L * 1024L,
    val todayTurns: Int = 0,
    val todayEstimatedTokens: Int = 0,
    val totalConversations: Int = 0,
    val providers: List<ProviderUsageStats> = AgentId.entries.map { ProviderUsageStats(agentId = it) }
) {
    val runtimeDiskPercent: Int
        get() = if (runtimeBudgetBytes <= 0L) 0 else ((runtimeSizeBytes.toDouble() / runtimeBudgetBytes) * 100.0).toInt().coerceIn(0, 100)
}

object AgentModelDiscoveryParser {
    private val PAREN_EFFORT_REGEX = Regex("\\s*\\((xhigh|extra|high|medium|low)\\)\\s*$", RegexOption.IGNORE_CASE)
    private val SUFFIX_EFFORT_REGEX = Regex("[-_:\\s]+(xhigh|extra|high|medium|low)\\s*$", RegexOption.IGNORE_CASE)

    fun extractEffort(raw: String): Pair<String, EffortLevel?> {
        val trimmed = raw.trim()
        val paren = PAREN_EFFORT_REGEX.find(trimmed)
        if (paren != null) {
            val base = trimmed.removeRange(paren.range).trim()
            return base to parseEffortToken(paren.groupValues[1])
        }
        val suf = SUFFIX_EFFORT_REGEX.find(trimmed)
        if (suf != null) {
            val base = trimmed.removeRange(suf.range).trim()
            if (base.isNotEmpty()) {
                return base to parseEffortToken(suf.groupValues[1])
            }
        }
        return trimmed to null
    }

    private fun parseEffortToken(tok: String): EffortLevel = when (tok.lowercase()) {
        "low" -> EffortLevel.LOW
        "medium" -> EffortLevel.MEDIUM
        "high" -> EffortLevel.HIGH
        "xhigh", "extra" -> EffortLevel.EXTRA
        else -> EffortLevel.HIGH
    }

    fun baseModelKey(raw: String): String {
        val (base, _) = extractEffort(raw.substringAfterLast('/'))
        return base.lowercase()
            .replace('-', ' ')
            .replace('_', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun cleanBaseLabel(raw: String): String {
        val (base, _) = extractEffort(raw.substringAfterLast('/'))
        return base.replace(Regex("\\s+"), " ").trim().ifBlank { raw.trim() }
    }

    fun buildModelOptions(rawEntries: List<ModelOption>): List<ModelOption> {
        val grouped = linkedMapOf<String, MutableList<ModelOption>>()
        rawEntries.forEach { m ->
            val rawId = m.id.trim()
            if (rawId.isEmpty() || rawId.equals("default", ignoreCase = true)) return@forEach
            val key = baseModelKey(m.label.ifBlank { rawId }).ifBlank { baseModelKey(rawId) }
            if (key.isNotEmpty()) {
                grouped.getOrPut(key) { mutableListOf() }.add(m)
            }
        }
        return grouped.values.map { variants ->
            val first = variants.first()
            val baseLbl = cleanBaseLabel(first.label.ifBlank { first.id })
            val baseId = extractEffort(first.id).first.ifBlank { first.id }
            val levels = variants.mapNotNull { entry ->
                extractEffort(entry.label.ifBlank { entry.id }).second
                    ?: extractEffort(entry.id).second
            }.distinct().sortedBy { it.ordinal }
            val levelsLabel = if (levels.isNotEmpty()) levels.joinToString(" · ") { it.label } else ""
            ModelOption(id = baseId, label = baseLbl, description = levelsLabel)
        }
    }

    /**
     * Returns ONLY the real EffortLevels reported by `agy models` for the selected model.
     * Returns emptyList() when `agy` provides no capability level (never guesses).
     */
    fun supportedEffortsForModel(
        selectedModelOrVariant: String,
        rawEntries: List<ModelOption>
    ): List<EffortLevel> {
        if (selectedModelOrVariant.isBlank() || selectedModelOrVariant == "default" || rawEntries.isEmpty()) {
            return emptyList()
        }
        val targetKey = baseModelKey(selectedModelOrVariant)
        return rawEntries
            .filter { entry ->
                baseModelKey(entry.label.ifBlank { entry.id }) == targetKey ||
                    baseModelKey(entry.id) == targetKey
            }
            .mapNotNull { entry ->
                extractEffort(entry.label.ifBlank { entry.id }).second
                    ?: extractEffort(entry.id).second
            }
            .distinct()
            .sortedBy { it.ordinal }
    }

    /**
     * Maps a selected base model + effort level to the EXACT real CLI variant ID.
     * Example: ("Gemini Helium", EffortLevel.EXTRA) -> "Gemini Helium (XHigh)" / "gemini-helium-xhigh".
     */
    fun resolveExactCliModelId(
        selectedModelOrVariant: String,
        effort: EffortLevel,
        rawEntries: List<ModelOption>
    ): String {
        if (selectedModelOrVariant.isBlank() || selectedModelOrVariant == "default") return "default"
        val targetKey = baseModelKey(selectedModelOrVariant)
        val matching = rawEntries.filter { entry ->
            baseModelKey(entry.label.ifBlank { entry.id }) == targetKey ||
                baseModelKey(entry.id) == targetKey
        }
        if (matching.isEmpty()) return selectedModelOrVariant

        // Exact effort match first (EXTRA matches both xhigh and extra)
        matching.firstOrNull { entry ->
            val e = extractEffort(entry.label.ifBlank { entry.id }).second
                ?: extractEffort(entry.id).second
            e == effort
        }?.let { return it.id }

        // Deterministic fallback order if that specific variant isn't available
        val fallbackOrder = listOf(EffortLevel.HIGH, EffortLevel.MEDIUM, EffortLevel.LOW, EffortLevel.EXTRA)
        for (fb in fallbackOrder) {
            matching.firstOrNull { entry ->
                val e = extractEffort(entry.label.ifBlank { entry.id }).second
                    ?: extractEffort(entry.id).second
                e == fb
            }?.let { return it.id }
        }
        return matching.first().id
    }

    fun parseModelsFromJsonArray(arr: org.json.JSONArray): List<ModelOption> {
        val list = mutableListOf<ModelOption>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isEmpty()) continue
            val label = obj.optString("label").ifBlank { id }
            val desc = obj.optString("description").ifBlank { "" }
            list += ModelOption(id, label, desc)
        }
        return list
    }

    fun serializeModels(models: List<ModelOption>): List<String> =
        models.filter { it.id != "default" }.map {
            "${it.id}\t${it.label.replace("\t", " ")}\t${it.description.replace("\t", " ")}"
        }

    private val IGNORED_CLI_WORDS = setOf(
        "default", "model", "models", "id", "name", "flags", "usage", "available",
        "acp", "agent", "agents", "agentview", "changelog", "conversations", "help",
        "install", "login", "logout", "mcp", "mic-serve", "plugin", "plugins",
        "remote-control", "server", "update"
    )

    fun isValidRealModelId(rawId: String): Boolean {
        val id = rawId.trim()
        if (id.isEmpty()) return false
        if (id.lowercase() in IGNORED_CLI_WORDS) return false
        if (id.contains(' ')) return false
        return Regex("^[a-z0-9][a-z0-9._:/-]+$", RegexOption.IGNORE_CASE).matches(id)
    }

    fun deserializeModels(lines: List<String>): List<ModelOption> {
        return lines.mapNotNull { line ->
            val t = line.trim()
            if (t.isEmpty()) return@mapNotNull null
            val parts = t.split("\t")
            val id = parts[0].trim()
            if (!isValidRealModelId(id)) return@mapNotNull null
            val label = parts.getOrNull(1)?.trim().orEmpty().ifBlank { id }
            val desc = parts.getOrNull(2)?.trim().orEmpty()
            // Drop any legacy cached --help descriptions that slipped in before the strict parser fix
            val lowerLbl = label.lowercase()
            if (lowerLbl.contains("serve this machine") ||
                lowerLbl.contains("remote control (start") ||
                lowerLbl.contains("manage mcp servers") ||
                lowerLbl.contains("show changelog")
            ) {
                return@mapNotNull null
            }
            ModelOption(id, label, desc)
        }
    }

    fun parseCliModelsText(output: String): List<ModelOption> {
        // Strict two-column parser matching `agy models` stdout only.
        // Never matches --help descriptions, subcommands (mic-serve, remote-control), or free text.
        val rowRegex = Regex("^([a-z0-9][a-z0-9._-]+)(?:\\t+|\\s{2,})(.+)$", RegexOption.IGNORE_CASE)
        val seen = mutableSetOf<String>()
        val result = mutableListOf<ModelOption>()
        output.lines().forEach { raw ->
            val afterSpinner = if (raw.contains('\r')) raw.split('\r').lastOrNull { it.isNotBlank() }.orEmpty() else raw
            val clean = afterSpinner.replace(Regex("\\u001B\\[[0-9;?]*[A-Za-z]"), "").trim()
            if (clean.isEmpty() || clean.startsWith("ERROR: logging before") || clean.contains("Fetching available models")) {
                return@forEach
            }
            val match = rowRegex.matchEntire(clean) ?: return@forEach
            val id = match.groupValues[1].trim()
            val label = match.groupValues[2].trim()
            if (isValidRealModelId(id) && seen.add(id.lowercase())) {
                result += ModelOption(id, label, "")
            }
        }
        return result.take(60)
    }

    fun shortModelDisplayName(modelId: String, options: List<ModelOption>): String {
        if (modelId.isBlank() || modelId == "default") return "Select model"
        val key = baseModelKey(modelId)
        val matched = options.firstOrNull {
            it.id == modelId || baseModelKey(it.id) == key || baseModelKey(it.label) == key
        }
        val rawBase = cleanBaseLabel(matched?.label ?: modelId)
        val prettyWords = rawBase
            .replace('-', ' ')
            .replace('_', ' ')
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .map { tok ->
                if (tok.any { it.isDigit() }) tok.uppercase()
                else tok.replaceFirstChar { it.uppercaseChar() }
            }
        // For codename models like "Gemini Helium" -> concise "Helium" (never duplicates effort label)
        val concise = if (prettyWords.size == 2 &&
            prettyWords[0].equals("Gemini", ignoreCase = true) &&
            prettyWords[1].none { it.isDigit() }
        ) {
            prettyWords[1]
        } else {
            prettyWords.joinToString(" ")
        }
        return concise.take(22)
    }
}

object UsageCalculator {
    fun compute(
        messages: List<ChatMessage>,
        runtimeSizeBytes: Long,
        todayTurns: Int,
        todayChars: Long,
        totalConversations: Int,
        providers: List<ProviderUsageStats> = AgentId.entries.map { ProviderUsageStats(agentId = it) }
    ): RealUsageMetrics {
        val ctxPct = ContextEstimator.estimatePercent(messages)
        val estTokens = (todayChars / 4L).toInt().coerceAtLeast(0)
        return RealUsageMetrics(
            contextPercent = ctxPct,
            runtimeSizeBytes = runtimeSizeBytes.coerceAtLeast(0L),
            todayTurns = todayTurns.coerceAtLeast(0),
            todayEstimatedTokens = estTokens,
            totalConversations = totalConversations.coerceAtLeast(0),
            providers = providers
        )
    }

    fun computePerProvider(
        installedAgents: List<InstalledAgent>,
        rollups: Map<AgentId, AgentUsageRollup>,
        sessionsByAgent: Map<AgentId, Int>,
        activeModelLabels: Map<AgentId, String>,
        activeAgentId: AgentId,
        activeConversationMessages: List<ChatMessage>
    ): List<ProviderUsageStats> {
        val activeCtx = ContextEstimator.estimatePercent(activeConversationMessages)
        return AgentId.entries.map { agent ->
            val installed = installedAgents.firstOrNull { it.agentId == agent }
            val rollup = rollups[agent] ?: AgentUsageRollup()
            val ctx = if (agent == activeAgentId && activeConversationMessages.isNotEmpty()) {
                maxOf(activeCtx, rollup.lastContextPercent)
            } else {
                rollup.lastContextPercent
            }
            ProviderUsageStats(
                agentId = agent,
                isInstalled = installed != null,
                authStatus = installed?.authStatus ?: AuthStatus.SIGNED_OUT,
                activeModelLabel = activeModelLabels[agent].orEmpty().ifBlank { "CLI Default" },
                contextPercent = ctx.coerceIn(0, 100),
                todayTurns = rollup.todayTurns.coerceAtLeast(0),
                inputTokens = rollup.inputTokens.coerceAtLeast(0L),
                outputTokens = rollup.outputTokens.coerceAtLeast(0L),
                totalTokens = rollup.totalTokens.coerceAtLeast(0L),
                totalSessions = (sessionsByAgent[agent] ?: 0).coerceAtLeast(0),
                quotaLabel = rollup.quotaLabel,
                isEstimated = rollup.isEstimated
            )
        }
    }
}

enum class SmartErrorKind { OFFLINE, AGENT_AUTH_EXPIRED, GITHUB_AUTH_REQUIRED, CLI_FAILURE }

data class SmartErrorState(
    val kind: SmartErrorKind,
    val title: String,
    val message: String,
    val actionLabel: String,
    val detail: String = ""
)

object SmartErrorMapper {
    fun map(rawError: String): SmartErrorState {
        val lower = rawError.lowercase()
        return when {
            lower.contains("unknownhostexception") || lower.contains("unable to resolve host") ||
                lower.contains("no internet") || lower.contains("network is unreachable") ||
                lower.contains("failed to connect") -> SmartErrorState(
                kind = SmartErrorKind.OFFLINE,
                title = "You're offline",
                message = "Check your internet connection and retry.",
                actionLabel = "Retry",
                detail = rawError
            )
            lower.contains("401") || lower.contains("unauthorized") ||
                lower.contains("token expired") || lower.contains("invalid_grant") ||
                lower.contains("not logged in") || lower.contains("sign in required") -> {
                if (lower.contains("github")) {
                    SmartErrorState(
                        kind = SmartErrorKind.GITHUB_AUTH_REQUIRED,
                        title = "Connect GitHub",
                        message = "GitHub authorization is required or expired.",
                        actionLabel = "Authorize",
                        detail = rawError
                    )
                } else {
                    SmartErrorState(
                        kind = SmartErrorKind.AGENT_AUTH_EXPIRED,
                        title = "Authentication expired",
                        message = "Please re-authenticate your active coding agent.",
                        actionLabel = "Re-Authenticate",
                        detail = rawError
                    )
                }
            }
            else -> SmartErrorState(
                kind = SmartErrorKind.CLI_FAILURE,
                title = "Command failed",
                message = rawError.lines().firstOrNull()?.take(120).orEmpty().ifBlank { "An unexpected error occurred." },
                actionLabel = "Retry",
                detail = rawError
            )
        }
    }
}

data class PluginToolItem(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val installed: Boolean,
    val version: String = "",
    val isGitHubCli: Boolean = false,
    val connected: Boolean = false
)

object RealPluginsCatalog {
    fun baseTools(): List<PluginToolItem> = listOf(
        PluginToolItem("gh", "GitHub CLI (gh)", "CLI", "Direct OAuth/PAT git workflows and PRs", installed = false, isGitHubCli = true),
        PluginToolItem("node", "Node.js 22 LTS", "Runtime", "JavaScript runtime & npm package manager", installed = false),
        PluginToolItem("python3", "Python 3", "Runtime", "Python runtime for scripts, PTY & stdio bridges", installed = false),
        PluginToolItem("git", "Git", "VCS", "Version control, branching & ShadowGit Undo", installed = false),
        PluginToolItem("rg", "ripgrep (rg)", "Search", "Fast recursive code search inside workspace", installed = false),
        PluginToolItem("jq", "jq", "CLI", "Command-line JSON processor for tooling", installed = false),
        PluginToolItem("ssh", "OpenSSH Client", "Network", "SSH keys & remote git transport", installed = false)
    )
}

data class AgentSpec(
    val id: AgentId,
    val badge: String,
    val subtitle: String,
    val installCommand: String,
    val verifyCommand: String,
    val removeCommand: String,
    val loginCommand: String,
    val envKeyName: String?,
    val signInTitle: String,
    val signInSubtitle: String,
    val primaryActionLabel: String,
    val codePlaceholder: String,
    val dividerLabel: String
)

data class InstalledAgent(
    val agentId: AgentId,
    val version: String,
    val isActive: Boolean,
    val authStatus: AuthStatus,
    val installedAt: Long
)

enum class SessionMode(val value: String, val label: String) {
    CHAT("chat", "Chat"),
    TASK("task", "Task");

    companion object {
        fun fromValue(v: String?): SessionMode =
            if (v.equals("task", ignoreCase = true)) TASK else CHAT
    }
}

object SessionModeLogic {
    private val TASK_PROMOTION_RE = Regex(
        "(?i)(" +
            "\\b(?:build|create|make|develop|ship|generate)\\b.{0,30}\\b(?:android\\s*app|apk|full\\s*website|website|web\\s*app|portfolio|landing\\s*page|mobile\\s*app)\\b" +
            "|\\b(?:android\\s*app|apk|website|web\\s*app|app)\\b.{0,22}\\b(?:banao|bana\\s*do|bana\\s*de|banaye|build\\s*karo)\\b" +
            "|\\b(?:banao|bana\\s*do|bana\\s*de)\\b.{0,22}\\b(?:android\\s*app|apk|website|web\\s*app|app)\\b" +
            "|\\bfix\\b.{0,25}\\b(?:github\\s*ci|actions|gradle\\s*build|failing\\s*build)\\b" +
            ")"
    )

    /** Strict UI separation: repo pill, Terminal, Build Status, and files-changed chips ONLY in Task mode. */
    fun shouldShowTaskChrome(mode: SessionMode): Boolean = mode == SessionMode.TASK

    fun shouldAutoPromoteToTask(currentMode: SessionMode, prompt: String): Boolean {
        // Permanently disabled: HTML websites, PDFs, MD, TXT, and master prompts stay 100% in Chat.
        // The user switches to Task manually whenever they want GitHub repo / APK CI work.
        return false
    }

    fun resolveModeForPrompt(currentMode: SessionMode, prompt: String): SessionMode {
        return currentMode
    }
}

data class Conversation(
    val id: String,
    val title: String,
    val agentId: AgentId,
    val workspacePath: String,
    val pinned: Boolean,
    val archived: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    val cliSessionId: String = "",
    val sessionMode: SessionMode = SessionMode.CHAT,
    val repoFullName: String? = null,
    val repoBranch: String? = null,
    val repoLocked: Boolean = false,
    val lastStoppedByUser: Boolean = false,
    val cancelledAtMs: Long = 0L,
    val titleUserRenamed: Boolean = false,
    val browserEnabled: Boolean = false
)

enum class ConversationFilter(val label: String) {
    ALL("All"),
    CHATS("Chats"),
    TASKS("Tasks"),
    ARCHIVED("Archived")
}

enum class EffortLevel(val id: String, val label: String, val description: String) {
    LOW("low", "Low", "Fast responses with concise reasoning"),
    MEDIUM("medium", "Medium", "Balanced speed and depth"),
    HIGH("high", "High", "Deep multi-step coding reasoning"),
    EXTRA("xhigh", "XHigh", "Maximum rigor for complex architecture")
}

data class ModelOption(
    val id: String,
    val label: String,
    val description: String
)

object GreetingFormatter {
    fun format(hourOfDay: Int, authenticatedName: String?): String {
        val raw = authenticatedName?.trim()
        val cleanName = raw?.takeIf {
            it.isNotEmpty() &&
                !it.equals("null", ignoreCase = true) &&
                !it.equals("undefined", ignoreCase = true)
        }
        return when (hourOfDay) {
            in 4..11 -> if (cleanName != null) "Good morning, $cleanName" else "Good morning"
            in 12..16 -> if (cleanName != null) "Good afternoon, $cleanName" else "Good afternoon"
            else -> if (cleanName != null) "Good evening, $cleanName" else "Good evening"
        }
    }
}

object ProjectPillFormatter {
    fun formatLabel(workspacePath: String, repoSlug: String, branch: String = "Default"): String {
        val cleanBranch = branch.trim().ifBlank { "Default" }
        val cleanRepo = LiveBuildRepoDetector.normalizeRepoSlug(repoSlug)
        if (cleanRepo.isNotEmpty()) {
            return "$cleanRepo · $cleanBranch"
        }
        val cleanPath = workspacePath.trim().trimEnd('/')
        if (
            cleanPath.isEmpty() ||
            cleanPath == "/root/workspace" ||
            cleanPath == "/sdcard/CodeGramProjects"
        ) {
            return "No project"
        }
        val name = cleanPath.substringAfterLast('/')
        return if (name.isBlank()) "No project" else "$name · $cleanBranch"
    }

    fun isProjectSelected(workspacePath: String, repoSlug: String): Boolean {
        return formatLabel(workspacePath, repoSlug) != "No project"
    }
}

object RelativeTimeFormatter {
    fun format(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val deltaSec = ((nowMs - timestampMs) / 1000L).coerceAtLeast(0L)
        return when {
            deltaSec < 60L -> "now"
            deltaSec < 3600L -> "${deltaSec / 60L}m"
            deltaSec < 86400L -> "${deltaSec / 3600L}h"
            else -> "${deltaSec / 86400L}d"
        }
    }
}

object ContextEstimator {
    const val COMPACT_THRESHOLD_PERCENT = 80

    fun estimatePercent(messages: List<ChatMessage>, maxContextTokens: Int = 128_000): Int {
        if (messages.isEmpty()) return 0
        val chars = messages.sumOf { it.content.length + it.diffs.sumOf { d -> d.hunk.length } }
        val approxTokens = chars / 4
        return ((approxTokens.toDouble() / maxContextTokens) * 100.0).toInt().coerceIn(0, 100)
    }

    fun shouldShowCompactWarning(percent: Int): Boolean = percent >= COMPACT_THRESHOLD_PERCENT
}

enum class StepStatus { RUNNING, DONE, ERROR, STOPPED }

data class ToolStep(
    val id: String,
    val label: String,
    val status: StepStatus,
    val durationMs: Long = 0L,
    val exitCode: Int? = null,
    val added: Int = 0,
    val removed: Int = 0,
    val detail: String = "",
    val kind: String = "",
    val command: String = "",
    val cwd: String = "",
    val output: String = "",
    val diffText: String = ""
)

data class TaskChecklistItem(
    val id: String,
    val label: String,
    val done: Boolean,
    val active: Boolean = false,
    val failed: Boolean = false,
    val stopped: Boolean = false
)

data class SubagentTaskInfo(
    val id: String,
    val role: String,
    val status: StepStatus,
    val summary: String,
    val typeName: String = "",
    val promptPreview: String = "",
    val toolCount: Int = 0,
    val failedToolCount: Int = 0,
    val activeTool: String = "",
    val lastOutput: String = "",
    val childId: String = "",
    val startedAtMs: Long = 0L
)

enum class UnifiedLineKind { HUNK, ADDED, REMOVED, CONTEXT }

data class UnifiedDiffLine(
    val kind: UnifiedLineKind,
    val text: String,
    val oldLineNum: Int? = null,
    val newLineNum: Int? = null
)

data class UnifiedDiffFile(
    val filePath: String,
    val statusLabel: String,
    val added: Int,
    val removed: Int,
    val lines: List<UnifiedDiffLine>
)

data class UnifiedDiffSummary(
    val files: List<UnifiedDiffFile>,
    val totalAdded: Int,
    val totalRemoved: Int
)

object UnifiedDiffParser {
    private val hunkRegex = Regex("^@@\\s+-(\\d+)(?:,\\d+)?\\s+\\+(\\d+)(?:,\\d+)?\\s+@@.*$")

    fun parseFromFileDiffs(diffs: List<FileDiff>): UnifiedDiffSummary {
        var sumAdd = 0
        var sumRem = 0
        val parsed = diffs.map { d ->
            val lines = parseHunkLines(d.hunk)
            val addCount = if (d.added > 0) d.added else lines.count { it.kind == UnifiedLineKind.ADDED }
            val remCount = if (d.removed > 0) d.removed else lines.count { it.kind == UnifiedLineKind.REMOVED }
            sumAdd += addCount
            sumRem += remCount
            val status = when {
                remCount == 0 && addCount > 0 && d.hunk.contains("new file mode") -> "Added"
                addCount == 0 && remCount > 0 && d.hunk.contains("deleted file mode") -> "Deleted"
                else -> "Modified"
            }
            UnifiedDiffFile(d.file, status, addCount, remCount, lines)
        }
        return UnifiedDiffSummary(parsed, sumAdd, sumRem)
    }

    fun parseHunkLines(rawHunk: String): List<UnifiedDiffLine> {
        val out = mutableListOf<UnifiedDiffLine>()
        var oldNum = 1
        var newNum = 1
        for (line in rawHunk.lines()) {
            when {
                line.startsWith("diff --git") || line.startsWith("index ") ||
                    line.startsWith("--- ") || line.startsWith("+++ ") -> continue
                line.startsWith("@@") -> {
                    val m = hunkRegex.find(line)
                    if (m != null) {
                        oldNum = m.groupValues[1].toIntOrNull() ?: 1
                        newNum = m.groupValues[2].toIntOrNull() ?: 1
                    }
                    out += UnifiedDiffLine(UnifiedLineKind.HUNK, line)
                }
                line.startsWith("+") -> {
                    out += UnifiedDiffLine(UnifiedLineKind.ADDED, line, oldLineNum = null, newLineNum = newNum++)
                }
                line.startsWith("-") -> {
                    out += UnifiedDiffLine(UnifiedLineKind.REMOVED, line, oldLineNum = oldNum++, newLineNum = null)
                }
                else -> {
                    out += UnifiedDiffLine(UnifiedLineKind.CONTEXT, line, oldLineNum = oldNum++, newLineNum = newNum++)
                }
            }
        }
        return out
    }
}

object ChecklistBarPolicy {
    /**
     * Show the input-bar plan card strictly when structured plan items exist for the chat
     * (in either Chat or Task mode, including completed/stopped/failed/restored states).
     * Never scrape Markdown checkboxes from prose.
     */
    fun shouldShow(
        @Suppress("UNUSED_PARAMETER") sessionMode: SessionMode,
        @Suppress("UNUSED_PARAMETER") isRunning: Boolean,
        structuredPlanItems: List<TaskChecklistItem>
    ): Boolean {
        return structuredPlanItems.isNotEmpty()
    }
}

object TaskChecklistParser {
    private val checkRegex = Regex("^\\s*[-*]\\s+\\[([ xX])]\\s+(.+)$")

    fun parseFromMarkdown(text: String): List<TaskChecklistItem> {
        val raw = mutableListOf<Pair<Boolean, String>>()
        for (line in text.lines()) {
            val m = checkRegex.find(line) ?: continue
            val done = m.groupValues[1].equals("x", ignoreCase = true)
            val label = m.groupValues[2].trim()
            if (label.isNotEmpty()) raw += done to label
        }
        if (raw.size < 2) return emptyList()
        val firstPending = raw.indexOfFirst { !it.first }
        return raw.mapIndexed { idx, (done, label) ->
            TaskChecklistItem(
                id = "chk-$idx",
                label = label,
                done = done,
                active = idx == firstPending
            )
        }
    }
}

object ThoughtHeadingParser {
    private val BOLD_HEADING_REGEX = Regex("\\*\\*([^*]{3,72})\\*\\*")
    private val MD_HEADING_REGEX = Regex("(?m)^#{1,4}\\s+([^\\n]{3,72})$")

    fun extractLatestHeading(text: String): String {
        if (text.isBlank()) return ""
        val boldMatches = BOLD_HEADING_REGEX.findAll(text).toList()
        for (m in boldMatches.asReversed()) {
            val clean = m.groupValues[1].replace("\n", " ").replace(Regex("\\s+"), " ").trim(' ', ':', '-', '.')
            if (clean.length in 3..72) return clean
        }
        val mdMatches = MD_HEADING_REGEX.findAll(text).toList()
        for (m in mdMatches.asReversed()) {
            val clean = m.groupValues[1].replace(Regex("\\s+"), " ").trim(' ', ':', '-', '.')
            if (clean.length in 3..72) return clean
        }
        return ""
    }
}

enum class ThoughtDisplayMode {
    HIDDEN,
    LIVE_PREVIEW,
    COLLAPSED
}

/**
 * Pure JVM-testable state machine for the 2-line live thought preview card.
 * - Zero thoughts emitted by CLI -> [ThoughtDisplayMode.HIDDEN] (never renders fake/empty box).
 * - Actively streaming thoughts before answer text starts -> [ThoughtDisplayMode.LIVE_PREVIEW].
 * - First non-thought answer token starts OR turn finishes -> auto-collapses to [ThoughtDisplayMode.COLLAPSED].
 */
object ThoughtDisplayLogic {
    fun resolveMode(
        thoughtsText: String,
        answerContent: String,
        isStreaming: Boolean
    ): ThoughtDisplayMode {
        if (thoughtsText.isBlank()) return ThoughtDisplayMode.HIDDEN
        return if (isStreaming && answerContent.isBlank()) {
            ThoughtDisplayMode.LIVE_PREVIEW
        } else {
            ThoughtDisplayMode.COLLAPSED
        }
    }

    fun resolveHeaderLabel(thoughtsText: String, currentHeading: String): String {
        val explicit = currentHeading.trim()
        if (explicit.isNotEmpty()) return explicit
        return ThoughtHeadingParser.extractLatestHeading(thoughtsText).ifBlank { "Thinking" }
    }

    fun formatLiveTimer(durationMs: Long): String {
        val ms = durationMs.coerceAtLeast(0L)
        return if (ms >= 60_000L) {
            "${ms / 60_000L}m ${(ms % 60_000L) / 1000L}s"
        } else {
            String.format(java.util.Locale.US, "%.1fs", ms / 1000.0)
        }
    }

    fun formatThoughtToggleLabel(durationMs: Long): String {
        val ms = durationMs.coerceAtLeast(0L)
        if (ms < 500L) return if (ms > 0L) "Thought for <1s" else "Thought"
        val totalSec = (ms / 1000L).coerceAtLeast(1L)
        return if (totalSec >= 60L) {
            "Thought for ${totalSec / 60L}m ${totalSec % 60L}s"
        } else {
            "Thought for ${totalSec}s"
        }
    }
}

object TurnActivityFormatter {
    fun realToolSteps(steps: List<ToolStep>): List<ToolStep> =
        steps.filterNot { it.kind == "thinking" || it.label.equals("Thinking", ignoreCase = true) }

    fun effectiveThoughts(message: ChatMessage): String {
        if (message.thoughtsText.isNotBlank()) return message.thoughtsText
        // Backward compatibility for legacy chats stored with kind="thinking" ToolStep rows
        return message.toolSteps
            .filter { it.kind == "thinking" || it.label.equals("Thinking", ignoreCase = true) }
            .mapNotNull { it.detail.trim().takeIf { d -> d.isNotEmpty() } }
            .joinToString("\n\n")
    }

    fun effectiveThinkingDurationMs(message: ChatMessage): Long {
        if (message.thinkingDurationMs > 0L) return message.thinkingDurationMs
        val legacyMs = message.toolSteps
            .filter { it.kind == "thinking" || it.label.equals("Thinking", ignoreCase = true) }
            .sumOf { it.durationMs }
        if (legacyMs > 0L) return legacyMs
        return realToolSteps(message.toolSteps).sumOf { it.durationMs }
    }

    fun formatDurationShort(durationMs: Long): String {
        val ms = durationMs.coerceAtLeast(0L)
        return when {
            ms >= 60_000L -> "${ms / 60_000L}m ${(ms % 60_000L) / 1000L}s"
            ms >= 1_000L -> "${ms / 1000L}s"
            else -> "1s"
        }
    }

    fun formatToolDuration(durationMs: Long): String {
        val ms = durationMs.coerceAtLeast(0L)
        return when {
            ms <= 0L -> ""
            ms < 1000L -> "${String.format("%.1f", ms / 1000.0)}s"
            ms < 60_000L -> "${String.format("%.1f", ms / 1000.0)}s"
            else -> "${ms / 60_000L}m ${(ms % 60_000L) / 1000L}s"
        }
    }

    fun unifiedLiveTitle(message: ChatMessage): String {
        val realTools = realToolSteps(message.toolSteps)
        val runningTool = realTools.lastOrNull { it.status == StepStatus.RUNNING }
        if (runningTool != null && runningTool.label.isNotBlank()) return runningTool.label
        val heading = message.currentThoughtHeading.ifBlank {
            ThoughtHeadingParser.extractLatestHeading(effectiveThoughts(message))
        }
        if (heading.isNotBlank()) return heading
        if (message.content.isNotBlank()) return "Generating response..."
        return "Thinking..."
    }

    fun unifiedCollapsedTitle(message: ChatMessage, stopped: Boolean = false): String {
        val realTools = realToolSteps(message.toolSteps)
        if (stopped || realTools.any { it.status == StepStatus.STOPPED }) return "Stopped"
        val hasThoughts = effectiveThoughts(message).isNotBlank()
        val durMs = if (hasThoughts) effectiveThinkingDurationMs(message) else realTools.sumOf { it.durationMs }
        val durText = formatDurationShort(durMs)
        val toolCount = realTools.size
        val toolLabel = if (toolCount == 1) "1 tool" else "$toolCount tools"
        return when {
            hasThoughts && toolCount > 0 -> "Thought for $durText · $toolLabel"
            hasThoughts -> "Thought for $durText"
            toolCount > 0 -> "Worked for $durText · $toolLabel"
            else -> "Thought for $durText"
        }
    }

    fun summaryTitle(steps: List<ToolStep>, stopped: Boolean = false): String {
        if (stopped || steps.any { it.status == StepStatus.STOPPED }) return "Stopped"
        val totalMs = steps.sumOf { it.durationMs }
        return if (totalMs >= 60_000L) {
            "Worked for ${totalMs / 60_000L}m"
        } else {
            val secs = ((totalMs / 1000L).coerceAtLeast(1L))
            "Worked for ${secs}s"
        }
    }

    fun summarySubtitle(steps: List<ToolStep>): String {
        val real = realToolSteps(steps)
        if (real.isEmpty()) return ""
        val labels = real.map { it.label.substringBefore(':').trim() }.distinct()
        return when {
            labels.size <= 2 -> "Used ${labels.joinToString(", ")}"
            else -> "Used ${labels[0]}, ${labels[1]}, and ${labels.size - 2} more..."
        }
    }

    fun hasFailure(steps: List<ToolStep>): Boolean = realToolSteps(steps).any { it.status == StepStatus.ERROR }
}

object SmartScrollLogic {
    fun shouldAutoScroll(lastVisibleIndex: Int, totalItems: Int): Boolean {
        if (totalItems <= 1) return true
        return lastVisibleIndex >= totalItems - 2
    }

    /**
     * Exact check against Compose LazyColumn layoutInfo (including top/bottom spacer items).
     * True when the user is already near or at the bottom so live updates may follow smoothly.
     */
    fun isNearBottom(
        lastVisibleIndex: Int,
        totalLayoutItems: Int,
        canScrollForward: Boolean
    ): Boolean {
        if (totalLayoutItems <= 0 || !canScrollForward) return true
        return lastVisibleIndex >= totalLayoutItems - 2
    }

    fun shouldShowJumpToBottom(
        userScrolledUp: Boolean,
        canScrollForward: Boolean,
        messageCount: Int
    ): Boolean = messageCount > 0 && userScrolledUp && canScrollForward

    /**
     * Returns the bottom trailing spacer index in ChatScreen's LazyColumn:
     * index 0 = top spacer, 1..messageCount = messages, messageCount + 1 = bottom spacer.
     */
    fun bottomItemIndex(uniqueMessageCount: Int): Int =
        if (uniqueMessageCount <= 0) 0 else uniqueMessageCount + 1
}

data class FileDiff(
    val file: String,
    val added: Int,
    val removed: Int,
    val hunk: String
)

data class ChatMessage(
    val id: String,
    val conversationId: String,
    val role: String, // "user" | "assistant" | "system"
    val content: String,
    val toolSteps: List<ToolStep> = emptyList(),
    val diffs: List<FileDiff> = emptyList(),
    val shadowGitRef: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val attachments: List<ChatAttachment> = emptyList(),
    val thoughtsText: String = "",
    val currentThoughtHeading: String = "",
    val thinkingDurationMs: Long = 0L,
    val pastedBlocks: List<PastedPromptBlock> = emptyList(),
    val buildMilestones: List<BuildMilestone> = emptyList(),
    val deliverables: List<CanvasArtifact> = emptyList(),
    val browserTrace: BrowserTurnTrace? = null
) {
    val hasFileChanges: Boolean get() = diffs.isNotEmpty()
    val changedFileCount: Int get() = diffs.size
}

data class ApprovalOption(
    val optionId: String,
    val name: String,
    val kind: String
)

data class ApprovalRequest(
    val requestId: String,
    val command: String,
    val cwd: String,
    val agentName: String,
    val toolName: String = "",
    val kind: String = "",
    val options: List<ApprovalOption> = emptyList()
)

data class ApprovalRule(
    val id: Long,
    val pattern: String,
    val scope: String,
    val createdAt: Long
)

enum class StageStatus { PENDING, RUNNING, DONE, ERROR }

data class SetupStage(
    val index: Int,
    val title: String,
    val status: StageStatus = StageStatus.PENDING
)

enum class TelemetryMode {
    HTTP_DOWNLOAD,
    DISK_INSTALL,
    VERIFYING,
    COMPLETE
}

data class SetupProgress(
    val stageIndex: Int = 1,
    val totalStages: Int = 4,
    val stageTitle: String = "Stage 1 of 4 — Verifying PRoot engine",
    val activeFile: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val diskSizeBytes: Long = 0L,
    val bytesPerSec: Long = 0L,
    val percent: Int = 0,
    val telemetryMode: TelemetryMode = TelemetryMode.VERIFYING,
    val stages: List<SetupStage> = defaultBaseStages(),
    val error: String? = null,
    val completed: Boolean = false
) {
    companion object {
        fun defaultBaseStages(): List<SetupStage> = listOf(
            SetupStage(1, "ARM64 PRoot engine verified"),
            SetupStage(2, "Linux RootFS extracted"),
            SetupStage(3, "Node 22, Python, Git, ripgrep & tools"),
            SetupStage(4, "Environment verified")
        )
    }
}

data class AgentInstallProgress(
    val agentId: AgentId,
    val running: Boolean = false,
    val percent: Int = 0,
    val statusLine: String = "",
    val error: String? = null
)

data class ChatAttachment(
    val id: String,
    val displayName: String,
    val guestPath: String,
    val isImage: Boolean,
    val sizeBytes: Long = 0L,
    val hostPath: String = "",
    val mimeType: String = "",
    val width: Int = 0,
    val height: Int = 0
) {
    val prootPath: String get() = guestPath
    val localFilePath: String get() = hostPath

    fun formattedSize(): String {
        if (sizeBytes <= 0L) return ""
        return when {
            sizeBytes < 1024L -> "$sizeBytes B"
            sizeBytes < 1024L * 1024L -> "${sizeBytes / 1024L} KB"
            else -> String.format(java.util.Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0))
        }
    }
}

data class TerminalTabState(
    val id: String,
    val title: String,
    val customTitle: String = "",
    val output: String = "",
    val outputRevision: Int = 0,
    val cwd: String = "/root/workspace",
    val ctrlActive: Boolean = false,
    val altActive: Boolean = false,
    val ctrlLocked: Boolean = false,
    val altLocked: Boolean = false,
    val isConnected: Boolean = false
) {
    val displayTitle: String get() = customTitle.ifBlank { title }
}

enum class AppScreen {
    ONBOARDING_WELCOME,
    ONBOARDING_BASE_SETUP,
    ONBOARDING_AGENT_PICKER,
    ONBOARDING_SIGN_IN,
    MAIN_CHAT,
    AGY_SIGN_IN,
    FILES,
    TERMINAL,
    GIT,
    PREVIEW,
    SETTINGS,
    SETTINGS_CUSTOM_INSTRUCTIONS,
    SETTINGS_MEMORY_BRAIN,
    SETTINGS_SKILLS,
    SETTINGS_REA,
    SETTINGS_USAGE,
    SETTINGS_PLUGINS,
    SETTINGS_APPEARANCE,
    SETTINGS_SECURITY,
    SETTINGS_VOICE,
    JARVIS_LIVE,
    SETTINGS_ABOUT,
    SETTINGS_TERMS,
    SETTINGS_PRIVACY,
    SETTINGS_LICENSES,
    AGENTS_MANAGER,
    AGENT_ACCOUNT_AUTH,
    PERMISSIONS,
    GITHUB_BUILDER,
    MCP_PLUGINS
}
