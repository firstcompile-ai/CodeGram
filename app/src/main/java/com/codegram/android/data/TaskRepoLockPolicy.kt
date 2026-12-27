package com.codegram.android.data

object TaskRepoLockPolicy {
    const val NO_PROJECT_LABEL = "No project"
    const val LOCKED_CHIP_MESSAGE = "Repo is locked for this task. Start a new Task to switch."

    /**
     * Fresh Task sessions MUST always start with No project (never carry over the last-used repo).
     */
    fun shouldResetToNoProject(activeChatId: String?, isNewTaskSession: Boolean): Boolean =
        activeChatId.isNullOrBlank() || isNewTaskSession

    /**
     * Locks the repo once real work starts on it inside a Task thread.
     */
    fun shouldLockOnPromptDispatch(
        sessionMode: SessionMode,
        repoFullName: String?,
        localWorkspacePath: String?
    ): Boolean {
        if (sessionMode != SessionMode.TASK) return false
        val hasRepo = !repoFullName.isNullOrBlank()
        val hasCustomLocal = !localWorkspacePath.isNullOrBlank() &&
            localWorkspacePath != "/root/workspace" &&
            !localWorkspacePath.startsWith("/root/chats/")
        return hasRepo || hasCustomLocal
    }

    /**
     * Reopening a historical Task thread with a bound repo always restores it locked.
     */
    fun resolveLockedOnRestore(
        sessionMode: SessionMode,
        storedLocked: Boolean,
        repoFullName: String?
    ): Boolean = sessionMode == SessionMode.TASK && (storedLocked || !repoFullName.isNullOrBlank())

    fun sanitizeAppSlug(rawName: String): String {
        val cleaned = rawName.trim()
            .lowercase()
            .replace(Regex("[^a-z0-9._-]+"), "-")
            .trim('-', '.', '_')
        return cleaned.ifBlank { "new-codegram-app" }.take(48)
    }
}

/**
 * GitHub-Web-style strict typed-name validation for repository deletion.
 * Only enables Delete Repository when input matches `<repo-name>` or `owner/repo` verbatim.
 */
object DeleteRepoConfirmationValidator {
    fun shortRepoName(ownerRepo: String): String =
        ownerRepo.trim().trim('/').substringAfterLast('/').trim()

    fun isConfirmed(ownerRepo: String, typedInput: String): Boolean {
        val cleanTarget = ownerRepo.trim().trim('/')
        val cleanShort = shortRepoName(cleanTarget)
        val cleanTyped = typedInput.trim()
        if (cleanTarget.isEmpty() || cleanShort.isEmpty() || cleanTyped.isEmpty()) return false
        return cleanTyped == cleanShort || cleanTyped == cleanTarget
    }

    /**
     * Detects explicit structured delete-repo request tag emitted by `agy`.
     */
    private val DELETE_REQ_RE = Regex("""\[CODEGRAM_DELETE_REPO:\s*([A-Za-z0-9._-]+/[A-Za-z0-9._-]+)\s*\]""")

    fun extractDeleteRequestSlug(text: String): String? =
        DELETE_REQ_RE.find(text)?.groupValues?.getOrNull(1)?.trim()

    fun stripDeleteRequestTags(text: String): String =
        DELETE_REQ_RE.replace(text, "").trim()
}

enum class OverflowMenuActionId {
    REVIEW_CHANGES,
    FILES,
    SUBAGENTS,
    RECONNECT_STREAM,
    RENAME,
    PIN,
    ARCHIVE,
    DELETE
}

/**
 * Mode-aware 3-dot overflow menu filter:
 * - Chat mode: strictly 4 items (Rename, Pin, Archive, Delete)
 * - Task mode: all 8 dev items
 */
object OverflowMenuPolicy {
    fun actionsFor(sessionMode: SessionMode): List<OverflowMenuActionId> = when (sessionMode) {
        SessionMode.CHAT -> listOf(
            OverflowMenuActionId.RENAME,
            OverflowMenuActionId.PIN,
            OverflowMenuActionId.ARCHIVE,
            OverflowMenuActionId.DELETE
        )
        SessionMode.TASK -> listOf(
            OverflowMenuActionId.REVIEW_CHANGES,
            OverflowMenuActionId.FILES,
            OverflowMenuActionId.SUBAGENTS,
            OverflowMenuActionId.RECONNECT_STREAM,
            OverflowMenuActionId.RENAME,
            OverflowMenuActionId.PIN,
            OverflowMenuActionId.ARCHIVE,
            OverflowMenuActionId.DELETE
        )
    }
}
