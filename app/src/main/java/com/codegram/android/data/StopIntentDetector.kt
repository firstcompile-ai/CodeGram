package com.codegram.android.data

import com.codegram.android.runtime.ChatWorkspaceAutomation
import java.util.Locale

enum class StopLanguage {
    ENGLISH,
    HINGLISH,
    HINDI
}

data class StopIntentMatch(
    val language: StopLanguage,
    val confirmationText: String
)

/**
 * Pure JVM-testable synchronous pre-queue stop/cancel intent detector (EN + Hinglish + Hindi Devanagari)
 * with strict false-positive guards for feature/coding prompts.
 */
object StopIntentDetector {
    const val CONFIRM_EN = "Stopped. I've cancelled the current task and won't continue until you tell me."
    const val CONFIRM_HI = "Theek hai, kaam yahin rok diya hai. Jab kahoge tab dobara shuru karunga."

    const val CANCELLED_TASK_HINT =
        "[CodeGram Note: The user explicitly cancelled the previous turn. Do NOT auto-resume the cancelled task unless the user explicitly asks you to continue it.]"

    const val CHAT_ISOLATION_ENVELOPE =
        "[CodeGram Chat Mode: This is a pure normal conversation. Do NOT clone, commit, push, inspect, or touch any GitHub repository.]"

    private val EN_PHRASES = setOf(
        "stop", "stop it", "stop now", "cancel", "cancel this", "abort", "halt",
        "quit", "never mind", "nevermind", "don't do it", "dont do it",
        "don't do this", "dont do this", "leave it", "drop it", "pause", "hold on",
        "please stop", "stop everything", "cancel everything", "abort it"
    )

    private val HINGLISH_PHRASES = listOf(
        "ruk", "ruk ja", "ruko", "ruk jao", "band kar", "band karo",
        "mat kar", "mat karo", "chhod de", "chod de", "chhor de",
        "rehne de", "rahne de", "bas kar", "bas karo", "stop karo",
        "cancel karo", "ye kaam mat kar", "chal chhod de", "abhi mat kar",
        "rok de", "rok do", "rehne do", "rahne do", "chhod do", "chod do"
    )

    private val HINDI_PHRASES = listOf(
        "\u0938\u094d\u091f\u0949\u092a",
        "\u0930\u0941\u0915 \u091c\u093e",
        "\u0930\u0941\u0915\u094b",
        "\u0930\u0941\u0915",
        "\u092c\u0902\u0926 \u0915\u0930\u094b",
        "\u092c\u0902\u0926 \u0915\u0930",
        "\u092e\u0924 \u0915\u0930\u094b",
        "\u092e\u0924 \u0915\u0930",
        "\u091b\u094b\u0921\u093c \u0926\u0947",
        "\u0930\u0939\u0928\u0947 \u0926\u0947",
        "\u0930\u094b\u0915 \u0926\u094b",
        "\u0930\u094b\u0915 \u0926\u0947",
        "\u0915\u0948\u0902\u0938\u0932 \u0915\u0930\u094b",
        "\u0915\u0948\u0902\u0938\u0932",
        "\u092f\u0939 \u0915\u093e\u092e \u092e\u0924 \u0915\u0930"
    )

    private val FEATURE_GUARD_RE = Regex(
        "(?i)\\b(build|create|make|add|implement|write|design|fix|handle|stopwatch|button|dialog|screen|widget|component|feature|endpoint|api|banao|bana\\s*do)\\b"
    )

    fun detect(rawMessage: String): StopIntentMatch? {
        val raw = rawMessage.trim()
        if (raw.isEmpty()) return null
        val cleaned = raw
            .replace(Regex("[.!?,;:]+$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        val lower = cleaned.lowercase(Locale.US)
        val words = lower.split(" ").filter { it.isNotBlank() }
        if (words.isEmpty() || words.size > 12) return null

        // False-positive guard: normal feature/build prompts mentioning "stop" or "cancel"
        if (FEATURE_GUARD_RE.containsMatchIn(lower)) return null

        // Hindi Devanagari check
        for (phrase in HINDI_PHRASES) {
            if (cleaned == phrase || cleaned.contains(phrase)) {
                return StopIntentMatch(StopLanguage.HINDI, CONFIRM_HI)
            }
        }

        // Hinglish exact/contained check
        for (phrase in HINGLISH_PHRASES) {
            val re = Regex("(?i)(?:^|\\s)" + Regex.escape(phrase) + "(?:\\s|$)")
            if (lower == phrase || re.containsMatchIn(lower)) {
                return StopIntentMatch(StopLanguage.HINGLISH, CONFIRM_HI)
            }
        }

        // English exact match or short trailing/leading polite form
        if (lower in EN_PHRASES) {
            return StopIntentMatch(StopLanguage.ENGLISH, CONFIRM_EN)
        }
        val strippedEn = lower
            .removePrefix("please ").removePrefix("hey ").removePrefix("bro ")
            .removeSuffix(" please").removeSuffix(" now").removeSuffix(" bro")
            .trim()
        if (strippedEn in EN_PHRASES) {
            return StopIntentMatch(StopLanguage.ENGLISH, CONFIRM_EN)
        }

        return null
    }
}

data class ResolvedTaskBinding(
    val repoSlug: String,
    val branch: String,
    val workspacePath: String,
    val isExistingLockedProject: Boolean
)

/**
 * Pure JVM-testable helper enforcing strict `Chat` vs `Task` GitHub repository isolation
 * and guaranteeing follow-up turns stay locked to the conversation's own SQLite repo/workspace.
 */
object ChatTaskIsolation {
    fun resolveRepoForMode(mode: SessionMode, selectedTaskRepo: String?): String? {
        if (mode != SessionMode.TASK) return null
        return selectedTaskRepo?.trim()?.takeIf { it.isNotBlank() }
    }

    fun resolveBranchForMode(mode: SessionMode, selectedTaskBranch: String?): String? {
        if (mode != SessionMode.TASK) return null
        return selectedTaskBranch?.trim()?.ifBlank { "main" }
    }

    /**
     * Resolves `(repoSlug, branch, workspacePath)` strictly from the conversation's own SQLite row
     * whenever the thread is locked or already has a saved repo/custom local workspace
     * (including `/root/projects/<slug>`), never falling back to global `settings.*` from another chat.
     */
    fun resolveTaskBindingForTurn(
        mode: SessionMode,
        chatId: String,
        existingConv: Conversation?,
        selectedGlobalRepo: String?,
        selectedGlobalBranch: String?,
        homeDir: String = "/root",
        reposRootGuestPath: String? = null
    ): ResolvedTaskBinding {
        val baseHome = homeDir.trimEnd('/').ifBlank { "/root" }
        if (mode != SessionMode.TASK) {
            return ResolvedTaskBinding(
                repoSlug = "",
                branch = "",
                workspacePath = resolveWorkingDirectory(baseHome, mode, chatId, null),
                isExistingLockedProject = false
            )
        }
        // Reject bogus REST endpoint paths such as `user/repos` from legacy rows.
        val savedRepo = LiveBuildRepoDetector.normalizeRepoSlug(existingConv?.repoFullName)
        val savedBranch = existingConv?.repoBranch?.trim().orEmpty()
        val savedWorkspace = existingConv?.workspacePath?.trim().orEmpty()
        val hasCustomSavedWorkspace = savedWorkspace.isNotBlank() &&
            savedWorkspace != "$baseHome/workspace" &&
            !savedWorkspace.startsWith("$baseHome/chats/")
        val isLocked = existingConv != null && (
            existingConv.repoLocked || savedRepo.isNotBlank() || hasCustomSavedWorkspace
            )
        if (isLocked) {
            return ResolvedTaskBinding(
                repoSlug = savedRepo,
                branch = RepoBindingPolicy.resolveBranch(savedBranch),
                workspacePath = resolveWorkingDirectory(
                    homeDir = baseHome,
                    mode = mode,
                    chatId = chatId,
                    repoSlug = savedRepo.ifBlank { null },
                    existingWorkspacePath = savedWorkspace.ifBlank { null },
                    reposRootGuestPath = reposRootGuestPath
                ),
                isExistingLockedProject = true
            )
        }
        val globalRepo = LiveBuildRepoDetector.normalizeRepoSlug(
            resolveRepoForMode(mode, selectedGlobalRepo)
        )
        val globalBranch = resolveBranchForMode(mode, selectedGlobalBranch).orEmpty()
        return ResolvedTaskBinding(
            repoSlug = globalRepo,
            branch = RepoBindingPolicy.resolveBranch(null, globalBranch),
            workspacePath = resolveWorkingDirectory(
                homeDir = baseHome,
                mode = mode,
                chatId = chatId,
                repoSlug = globalRepo.ifBlank { null },
                existingWorkspacePath = savedWorkspace.ifBlank { null },
                reposRootGuestPath = reposRootGuestPath
            ),
            isExistingLockedProject = false
        )
    }

    fun resolveWorkingDirectory(
        homeDir: String = "/root",
        mode: SessionMode,
        chatId: String,
        repoSlug: String?,
        existingWorkspacePath: String? = null,
        reposRootGuestPath: String? = null
    ): String {
        val baseHome = homeDir.trimEnd('/').ifBlank { "/root" }
        val safeChat = ChatWorkspaceAutomation.sanitizeSegment(chatId, "chat")
        if (mode == SessionMode.CHAT) {
            return "$baseHome/chats/$safeChat"
        }
        val saved = existingWorkspacePath?.trim().orEmpty()
        if (saved.isNotBlank() && saved != "$baseHome/workspace" && !saved.startsWith("$baseHome/chats/")) {
            return saved
        }
        val cleanRepo = LiveBuildRepoDetector.normalizeRepoSlug(repoSlug)
        return if (cleanRepo.isNotBlank()) {
            val root = reposRootGuestPath?.trim().orEmpty()
            if (root.isNotBlank()) {
                ChatWorkspaceAutomation.resolveCanonicalRepoWorkspace(root, cleanRepo)
            } else {
                ChatWorkspaceAutomation.resolveChatWorkspaceGuestPath(baseHome, chatId, cleanRepo)
            }
        } else {
            "$baseHome/workspace"
        }
    }
}
