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
    val createdAt: Long,
    val updatedAt: Long
)

enum class StepStatus { RUNNING, DONE, ERROR }

data class ToolStep(
    val id: String,
    val label: String,
    val status: StepStatus,
    val durationMs: Long = 0L,
    val exitCode: Int? = null,
    val added: Int = 0,
    val removed: Int = 0
)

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
