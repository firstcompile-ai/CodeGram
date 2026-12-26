package com.codegram.android.workspace

import com.codegram.android.runtime.PRootLauncher

data class GitPorcelainEntry(
    val path: String,
    val indexStatus: Char,
    val workTreeStatus: Char
) {
    val isUntracked: Boolean get() = indexStatus == '?' && workTreeStatus == '?'
    val isStaged: Boolean get() = !isUntracked && indexStatus != ' '
    val isUnstaged: Boolean get() = !isUntracked && workTreeStatus != ' '
    val badge: String
        get() = when {
            isUntracked -> "U"
            isStaged && isUnstaged -> "${indexStatus}${workTreeStatus}"
            isStaged -> indexStatus.toString()
            else -> workTreeStatus.toString()
        }
}

data class GitWorkspaceSnapshot(
    val isRepo: Boolean = false,
    val branch: String = "",
    val ahead: Int = 0,
    val behind: Int = 0,
    val entries: List<GitPorcelainEntry> = emptyList(),
    val branches: List<String> = emptyList(),
    val error: String = ""
)

/**
 * Real PRoot Git operations and pure porcelain status / branch parsers for the Git Control panel.
 */
object GitWorkspaceManager {
    private val AHEAD_REGEX = Regex("ahead (\\d+)")
    private val BEHIND_REGEX = Regex("behind (\\d+)")

    fun shellQuote(raw: String): String = WorkspaceFileManager.shellQuote(raw)

    /**
     * Parses `git status --porcelain=v1 -b` output into branch, ahead/behind counts, and file entries.
     */
    fun parseStatusPorcelain(output: String): Triple<String, Pair<Int, Int>, List<GitPorcelainEntry>> {
        var branch = ""
        var ahead = 0
        var behind = 0
        val entries = mutableListOf<GitPorcelainEntry>()

        for (raw in output.replace("\r\n", "\n").lines()) {
            if (raw.isEmpty()) continue
            if (raw.startsWith("## ")) {
                val header = raw.removePrefix("## ").trim()
                val branchPart = header.substringBefore("...")
                    .substringBefore(" [")
                    .removePrefix("No commits yet on ")
                    .trim()
                branch = branchPart
                ahead = AHEAD_REGEX.find(header)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                behind = BEHIND_REGEX.find(header)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                continue
            }
            if (raw.length < 4) continue
            val x = raw[0]
            val y = raw[1]
            val pathPart = raw.substring(3).trim()
            val cleanPath = if (pathPart.contains(" -> ")) pathPart.substringAfter(" -> ").trim() else pathPart
            val unquoted = cleanPath.removeSurrounding("\"")
            if (unquoted.isNotEmpty()) {
                entries += GitPorcelainEntry(
                    path = unquoted,
                    indexStatus = x,
                    workTreeStatus = y
                )
            }
        }
        return Triple(branch, ahead to behind, entries)
    }

    /** Parses `git branch --list --no-color --format='%(refname:short)'` output. */
    fun parseBranchList(output: String): List<String> {
        return output.lineSequence()
            .map { it.trim().removePrefix("* ").trim() }
            .filter { it.isNotEmpty() && !it.startsWith("(") }
            .distinct()
            .toList()
    }

    fun loadSnapshot(launcher: PRootLauncher, cwd: String): GitWorkspaceSnapshot {
        val (checkCode, _) = launcher.runGuestCommand(
            shellCommand = "git rev-parse --is-inside-work-tree",
            guestCwd = cwd,
            inactivityTimeoutMs = 15_000L
        )
        if (checkCode != 0) {
            return GitWorkspaceSnapshot(isRepo = false)
        }
        val (statusCode, statusOut) = launcher.runGuestCommand(
            shellCommand = "git status --porcelain=v1 -b",
            guestCwd = cwd,
            inactivityTimeoutMs = 15_000L
        )
        if (statusCode != 0) {
            return GitWorkspaceSnapshot(isRepo = true, error = statusOut.ifBlank { "git status failed" })
        }
        val (branch, aheadBehind, entries) = parseStatusPorcelain(statusOut)
        val (_, branchOut) = launcher.runGuestCommand(
            shellCommand = "git branch --list --no-color --format='%(refname:short)'",
            guestCwd = cwd,
            inactivityTimeoutMs = 15_000L
        )
        val branches = parseBranchList(branchOut)
        return GitWorkspaceSnapshot(
            isRepo = true,
            branch = branch.ifBlank { branches.firstOrNull().orEmpty() },
            ahead = aheadBehind.first,
            behind = aheadBehind.second,
            entries = entries,
            branches = branches
        )
    }

    fun getDiff(launcher: PRootLauncher, cwd: String, path: String?, staged: Boolean): String {
        val stagedFlag = if (staged) "--cached " else ""
        val pathArg = if (!path.isNullOrBlank()) " -- ${shellQuote(path)}" else ""
        val (_, out) = launcher.runGuestCommand(
            shellCommand = "git diff --no-color $stagedFlag$pathArg",
            guestCwd = cwd,
            inactivityTimeoutMs = 20_000L
        )
        return out
    }

    fun stageFile(launcher: PRootLauncher, cwd: String, path: String): Pair<Int, String> =
        launcher.runGuestCommand("git add -- ${shellQuote(path)}", guestCwd = cwd, inactivityTimeoutMs = 15_000L)

    fun unstageFile(launcher: PRootLauncher, cwd: String, path: String): Pair<Int, String> =
        launcher.runGuestCommand("git reset HEAD -- ${shellQuote(path)}", guestCwd = cwd, inactivityTimeoutMs = 15_000L)

    fun stageAll(launcher: PRootLauncher, cwd: String): Pair<Int, String> =
        launcher.runGuestCommand("git add -A", guestCwd = cwd, inactivityTimeoutMs = 20_000L)

    fun unstageAll(launcher: PRootLauncher, cwd: String): Pair<Int, String> =
        launcher.runGuestCommand("git reset HEAD", guestCwd = cwd, inactivityTimeoutMs = 15_000L)

    fun commit(launcher: PRootLauncher, cwd: String, message: String): Pair<Int, String> {
        val clean = message.trim()
        if (clean.isEmpty()) return -1 to "Commit message cannot be empty"
        return launcher.runGuestCommand(
            "git commit -m ${shellQuote(clean)}",
            guestCwd = cwd,
            inactivityTimeoutMs = 30_000L
        )
    }

    fun push(launcher: PRootLauncher, cwd: String): Pair<Int, String> =
        launcher.runGuestCommand("git push", guestCwd = cwd, inactivityTimeoutMs = 60_000L)

    fun pull(launcher: PRootLauncher, cwd: String): Pair<Int, String> =
        launcher.runGuestCommand("git pull", guestCwd = cwd, inactivityTimeoutMs = 60_000L)

    fun checkoutBranch(launcher: PRootLauncher, cwd: String, branch: String): Pair<Int, String> =
        launcher.runGuestCommand("git checkout ${shellQuote(branch.trim())}", guestCwd = cwd, inactivityTimeoutMs = 20_000L)

    fun createBranch(launcher: PRootLauncher, cwd: String, branch: String): Pair<Int, String> {
        val clean = branch.trim()
        if (clean.isEmpty() || clean.contains(" ")) return -1 to "Invalid branch name"
        return launcher.runGuestCommand("git checkout -b ${shellQuote(clean)}", guestCwd = cwd, inactivityTimeoutMs = 20_000L)
    }

    fun initRepo(launcher: PRootLauncher, cwd: String): Pair<Int, String> =
        launcher.runGuestCommand("git init -b main", guestCwd = cwd, inactivityTimeoutMs = 15_000L)
}
