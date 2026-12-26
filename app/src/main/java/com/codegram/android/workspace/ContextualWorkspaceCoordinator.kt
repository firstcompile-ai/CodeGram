package com.codegram.android.workspace

import com.codegram.android.data.AppScreen
import com.codegram.android.data.ChatMessage
import com.codegram.android.data.StepStatus
import com.codegram.android.data.TerminalTabState
import com.codegram.android.data.ToolStep
import java.io.File

/**
 * Pure, deterministic coordinator for contextual workspace section visibility
 * (Terminal running indicator / auto-open, Preview ready, Git repo detection,
 * Files auto-open on agent changes, and the "Show section tabs" setting).
 */
object ContextualWorkspaceCoordinator {

    private val SHELL_STEP_KINDS = setOf("execute", "command", "shell", "terminal", "bash")
    private val FILE_CHANGE_KINDS = setOf("edit", "write", "create", "delete", "patch", "move")
    private val WEB_BUILD_HINTS = listOf(
        "npm run build", "yarn build", "pnpm build", "vite", "next build", "astro build",
        "http-server", "live-server", "index.html", ".html"
    )

    /** Top pill tab row is strictly hidden by default unless user turns on "Show section tabs". */
    fun shouldShowSectionTabBar(showSectionTabsSetting: Boolean): Boolean = showSectionTabsSetting

    /** Real check for whether [hostDir] is a Git repository (supports `.git` dir or worktree file). */
    fun isGitRepositoryHost(hostDir: File?): Boolean {
        if (hostDir == null || !hostDir.isDirectory) return false
        val gitMarker = File(hostDir, ".git")
        return gitMarker.exists()
    }

    /** True when [step] represents a real shell / CLI command execution. */
    fun isShellExecutionStep(step: ToolStep): Boolean {
        val kind = step.kind.lowercase().trim()
        val label = step.label.lowercase().trim()
        return step.command.isNotBlank() ||
            kind in SHELL_STEP_KINDS ||
            label.startsWith("running ") ||
            label.startsWith("ran ") ||
            label.startsWith("shell:") ||
            label.startsWith("bash:")
    }

    /** True when [step] represents a real file creation/modification/deletion. */
    fun isFileChangeStep(step: ToolStep): Boolean {
        val kind = step.kind.lowercase().trim()
        val label = step.label.lowercase().trim()
        return kind in FILE_CHANGE_KINDS ||
            step.diffText.isNotBlank() ||
            label.startsWith("wrote ") ||
            label.startsWith("edited ") ||
            label.startsWith("created ") ||
            label.startsWith("updated ") ||
            label.startsWith("deleted ")
    }

    /**
     * Exact count of real running terminal/command jobs (zero fake numbers).
     * Counts live connected PTY tabs plus an active agent shell command if not already counted.
     */
    fun computeRunningJobCount(
        terminalTabs: List<TerminalTabState>,
        isGenerating: Boolean,
        latestAssistantSteps: List<ToolStep>
    ): Int {
        val connectedPtys = terminalTabs.count { it.isConnected }
        val activeAgentShell = if (isGenerating) {
            latestAssistantSteps.count { it.status == StepStatus.RUNNING && isShellExecutionStep(it) }
        } else 0
        return (connectedPtys + activeAgentShell).coerceAtLeast(0)
    }

    /**
     * Returns the ToolStep ID to auto-open Terminal for, ONCE per newly started running command,
     * only while the user is currently viewing MAIN_CHAT.
     */
    fun findCommandStepToAutoOpen(
        currentScreen: AppScreen,
        isGenerating: Boolean,
        latestAssistantSteps: List<ToolStep>,
        handledStepIds: Set<String>
    ): String? {
        if (currentScreen != AppScreen.MAIN_CHAT || !isGenerating) return null
        val runningCmd = latestAssistantSteps.lastOrNull { step ->
            step.status == StepStatus.RUNNING &&
                isShellExecutionStep(step) &&
                step.id !in handledStepIds
        }
        return runningCmd?.id
    }

    /**
     * Returns a stable key representing newly created/changed files on the latest assistant message
     * so Files opens automatically ONCE per batch of file changes (never fights Back navigation).
     */
    fun findFileChangeKeyToAutoOpen(
        currentScreen: AppScreen,
        latestAssistantMessage: ChatMessage?,
        handledFileChangeKeys: Set<String>
    ): String? {
        if (currentScreen != AppScreen.MAIN_CHAT || latestAssistantMessage == null) return null
        if (latestAssistantMessage.role != "assistant") return null
        val diffFiles = latestAssistantMessage.diffs.map { it.file }.distinct().sorted()
        val doneFileSteps = latestAssistantMessage.toolSteps
            .filter { it.status == StepStatus.DONE && isFileChangeStep(it) }
            .map { it.id }
            .sorted()
        if (diffFiles.isEmpty() && doneFileSteps.isEmpty()) return null
        val key = "${latestAssistantMessage.id}|d:${diffFiles.joinToString(",")}|s:${doneFileSteps.joinToString(",")}"
        return if (key in handledFileChangeKeys) null else key
    }

    /** Count of files created or modified in the active conversation. */
    fun countChangedFiles(messages: List<ChatMessage>): Int {
        val diffPaths = messages.flatMap { it.diffs }.map { it.file }.toSet()
        val stepIds = messages
            .flatMap { it.toolSteps }
            .filter { it.status == StepStatus.DONE && isFileChangeStep(it) }
            .map { it.id }
            .toSet()
        return maxOf(diffPaths.size, stepIds.size)
    }

    /** Returns true when a web project has been built/run or has real HTML entrypoints ready to preview. */
    fun isWebPreviewReady(
        htmlCandidates: List<String>,
        recentToolSteps: List<ToolStep>
    ): Boolean {
        if (htmlCandidates.isEmpty()) return false
        val sawWebBuildOrHtmlStep = recentToolSteps.any { step ->
            val combined = "${step.command} ${step.label} ${step.output}".lowercase()
            WEB_BUILD_HINTS.any { hint -> combined.contains(hint) }
        }
        return sawWebBuildOrHtmlStep || htmlCandidates.any { it.lowercase().endsWith("/index.html") }
    }
}
