package com.codegram.android.data

enum class AgentId(val id: String, val displayName: String, val shortHeader: String) {
    AGY("agy", "Antigravity CLI", "Antigravity"),
    CLAUDE("claude", "Claude Code", "Claude"),
    OPENCODE("opencode", "OpenCode", "OpenCode");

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

enum class ApprovalPolicy(val value: String, val label: String) {
    ASK("ask", "Ask before shell commands"),
    AUTO("auto", "Auto-approve workspace commands");

    companion object {
        fun fromValue(v: String): ApprovalPolicy =
            entries.firstOrNull { it.value == v } ?: ASK
    }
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

data class Conversation(
    val id: String,
    val title: String,
    val agentId: AgentId,
    val workspacePath: String,
    val pinned: Boolean,
    val archived: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long
)

enum class ConversationFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    ARCHIVED("Archived")
}

enum class EffortLevel(val id: String, val label: String, val description: String) {
    LOW("low", "Low", "Fast responses with concise reasoning"),
    MEDIUM("medium", "Medium", "Balanced speed and depth"),
    HIGH("high", "High", "Deep multi-step coding reasoning"),
    EXTRA("extra", "Extra", "Maximum rigor for complex architecture")
}

data class ModelOption(
    val id: String,
    val label: String,
    val description: String
)

object GreetingFormatter {
    fun format(hourOfDay: Int, authenticatedName: String?): String {
        val cleanName = authenticatedName?.trim()?.takeIf { it.isNotEmpty() }
        return when (hourOfDay) {
            in 4..11 -> if (cleanName != null) "Morning, $cleanName" else "Good morning"
            in 12..16 -> if (cleanName != null) "Afternoon, $cleanName" else "Good afternoon"
            else -> if (cleanName != null) "Evening, $cleanName" else "Good evening"
        }
    }
}

object ProjectPillFormatter {
    fun formatLabel(workspacePath: String, repoSlug: String, branch: String = "Default"): String {
        val cleanBranch = branch.trim().ifBlank { "Default" }
        val cleanRepo = repoSlug.trim()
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
    val detail: String = ""
)

data class TaskChecklistItem(
    val id: String,
    val label: String,
    val done: Boolean,
    val active: Boolean = false
)

data class SubagentTaskInfo(
    val id: String,
    val role: String,
    val status: StepStatus,
    val summary: String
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

object TurnActivityFormatter {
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
        if (steps.isEmpty()) return ""
        val labels = steps.map { it.label.substringBefore(':').trim() }.distinct()
        return when {
            labels.size <= 2 -> "Used ${labels.joinToString(", ")}"
            else -> "Used ${labels[0]}, ${labels[1]}, and ${labels.size - 2} more..."
        }
    }

    fun hasFailure(steps: List<ToolStep>): Boolean = steps.any { it.status == StepStatus.ERROR }
}

object SmartScrollLogic {
    fun shouldAutoScroll(lastVisibleIndex: Int, totalItems: Int): Boolean {
        if (totalItems <= 1) return true
        return lastVisibleIndex >= totalItems - 2
    }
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
    val createdAt: Long = System.currentTimeMillis()
) {
    val hasFileChanges: Boolean get() = diffs.isNotEmpty()
    val changedFileCount: Int get() = diffs.size
}

data class ApprovalRequest(
    val requestId: String,
    val command: String,
    val cwd: String,
    val agentName: String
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
    val isImage: Boolean
)

data class TerminalTabState(
    val id: String,
    val title: String,
    val output: String = "",
    val ctrlActive: Boolean = false,
    val altActive: Boolean = false,
    val isConnected: Boolean = false
)

enum class AppScreen {
    ONBOARDING_WELCOME,
    ONBOARDING_BASE_SETUP,
    ONBOARDING_AGENT_PICKER,
    ONBOARDING_SIGN_IN,
    MAIN_CHAT,
    TERMINAL,
    SETTINGS,
    AGENTS_MANAGER,
    PERMISSIONS,
    GITHUB_BUILDER,
    MCP_PLUGINS
}
