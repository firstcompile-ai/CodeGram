package com.codegram.android.runtime

/**
 * Isolated per-chat GitHub repository workspace resolver and Cloud CI prompt builder.
 *
 * Guarantees that two parallel chats attached to the same or different GitHub repos
 * NEVER collide on local directories, git branches, or build artifacts.
 */
object ChatWorkspaceAutomation {
    const val DEFAULT_HOME = "/root"

    private val RELEASE_INTENT_RE = Regex(
        "(?i)\\b(signed\\s+release|release\\s+apk|publish\\s+release|github\\s+release|create\\s+release|release\\s+build|keystore|assembleRelease)\\b"
    )

    private val CI_WATCH_INTENT_RE = Regex(
        "(?i)\\b(github\\s+actions|ci\\s+build|build\\s+apk|fix\\s+ci|fix\\s+build|watch\\s+ci|deploy|workflow|push\\s+and\\s+build|apk\\s+banao|build\\s+karo)\\b"
    )

    fun sanitizeSegment(raw: String, fallback: String): String {
        val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .take(48)
        return cleaned.ifBlank { fallback }
    }

    fun extractRepoName(repoSlug: String): String {
        val clean = repoSlug.trim().trim('/').removeSuffix(".git")
        val safe = sanitizeSegment(clean.substringAfterLast('/'), "repo")
        return if (safe == "." || safe == "..") "repo" else safe
    }

    /**
     * Canonical Task repo root + exact `<reposRoot>/<repoName>` workspace.
     * All newly created/cloned/detected Task repositories bind here so subsequent
     * `agy` turns always run with the exact canonical cwd and remote context.
     */
    fun resolveCanonicalRepoWorkspace(reposRootGuestPath: String, repoSlug: String): String {
        val root = reposRootGuestPath.trim().trimEnd('/').ifBlank { "/root/workspace" }
        val repoName = extractRepoName(repoSlug)
        return "$root/$repoName"
    }

    /**
     * Resolves an isolated per-chat PRoot guest workspace directory:
     * `$homeDir/workspaces/<chatId>/<repoName>`
     */
    fun resolveChatWorkspaceGuestPath(
        homeDir: String = DEFAULT_HOME,
        chatId: String,
        repoSlug: String
    ): String {
        val baseHome = homeDir.trimEnd('/').ifBlank { DEFAULT_HOME }
        val safeChatId = sanitizeSegment(chatId, "chat")
        val safeRepoName = extractRepoName(repoSlug)
        return "$baseHome/workspaces/$safeChatId/$safeRepoName"
    }

    /**
     * Builds an idempotent PRoot shell command to clone (or fetch+pull) the repo into
     * its isolated per-chat directory using PRoot `$HOME/.git-credentials` (zero token in stdout).
     */
    fun buildCloneOrPullCommand(
        guestWorkspacePath: String,
        repoSlug: String
    ): String {
        val cleanSlug = repoSlug.trim().trim('/').removeSuffix(".git")
        val safePath = guestWorkspacePath.replace("\"", "\\\"")
        val parent = guestWorkspacePath.substringBeforeLast('/').replace("\"", "\\\"")
        val cloneUrl = "https://github.com/$cleanSlug.git"
        return "mkdir -p \"$parent\" && " +
            "if [ -d \"$safePath/.git\" ]; then " +
            "git -C \"$safePath\" fetch --all --prune && " +
            "if ! git -C \"$safePath\" pull --ff-only; then " +
            "echo \"CODEGRAM_PULL_WARNING: Fast-forward pull failed (branch may have diverged or has uncommitted changes).\"; " +
            "fi; " +
            "else git clone \"$cloneUrl\" \"$safePath\"; fi"
    }

    /**
     * Default build type is always fast Debug APK unless the user explicitly requests
     * a signed Release APK / GitHub Release publish.
     */
    fun isSignedReleaseRequested(prompt: String): Boolean {
        val txt = prompt.trim()
        if (txt.isEmpty()) return false
        return RELEASE_INTENT_RE.containsMatchIn(txt)
    }

    fun shouldWatchCiAfterTurn(
        repoSlug: String,
        prompt: String,
        beforeSha: String,
        afterSha: String
    ): Boolean {
        if (repoSlug.isBlank() || !repoSlug.contains("/")) return false
        val pushedOrCommitted = afterSha.isNotBlank() && afterSha != beforeSha
        return pushedOrCommitted || CI_WATCH_INTENT_RE.containsMatchIn(prompt)
    }

    /**
     * Permanent production-ready Android App Build Standards injected into every Android build/update.
     */
    fun buildAndroidProductionStandardsBlock(): String {
        return buildString {
            appendLine("[Mandatory Android Production Standards]")
            appendLine("- Stack: 100% Kotlin + Jetpack Compose + Material 3, edge-to-edge insets (`statusBarsPadding`, `navigationBarsPadding`, `imePadding`), full Dark Mode + Light Mode.")
            appendLine("- Flagship UI/UX & Animations: crisp hierarchy, smooth lightweight Compose animations (`AnimatedVisibility`, `AnimatedContent`, `animateContentSize`), zero clipped text or overlapping controls.")
            appendLine("- Complete Real Resources: all Vector Drawables (`res/drawable/ic_*.xml`), adaptive launcher icons (`mipmap-*`), `themes.xml`, `strings.xml` — ZERO missing resources, ZERO Unicode emojis as UI icons.")
            appendLine("- 100% Real, Functional & Production-Ready: real persistence (SQLite/Room/DataStore), real navigation, validation, loading/empty/error states — STRICTLY ZERO fake data, ZERO demo screens, ZERO dummy buttons, ZERO `TODO()` stubs.")
            appendLine("- Mandatory Accurate `README.md`: always create/update root `README.md` documenting ONLY verified details (Overview, Tech Stack, Real Features, Project Structure, Build/Test/CI instructions), plus unit tests and `.github/workflows/android.yml`.")
        }.trim()
    }

    /**
     * Structured, concise workspace & GitHub Actions Cloud Build context injected
     * into `agy` when a GitHub repository is attached to the chat.
     */
    fun buildCloudCiContextBlock(
        repoSlug: String,
        guestWorkspacePath: String,
        branch: String = "main",
        wantsSignedRelease: Boolean = false,
        isExistingLockedProject: Boolean = false
    ): String {
        val cleanSlug = repoSlug.trim().trim('/')
        val cleanBranch = branch.trim().ifBlank { "main" }
        val buildMode = if (wantsSignedRelease) {
            "Signed Release APK requested: configure signing from base64 keystore secret (GitHub Actions secrets), run `./gradlew assembleRelease` in CI, and publish a GitHub Release with the signed APK asset."
        } else {
            "Default Build Type: fast Debug APK (`./gradlew assembleDebug` + `:app:testDebugUnitTest` on GitHub Actions pushes to `$cleanBranch`)."
        }
        return buildString {
            appendLine("[CodeGram Attached Repo Context]")
            appendLine("- Repository: $cleanSlug (branch: $cleanBranch)")
            appendLine("- Isolated local workspace: $guestWorkspacePath")
            appendLine("- Auth: PRoot git credentials & GitHub REST API are pre-configured; `git push` works directly with zero password prompts.")
            appendLine("- Cloud CI Rule: ALWAYS build Android apps on GitHub Actions cloud servers (ZERO heavy local Gradle builds on the phone). Read all user requirements carefully before coding, create/update `.github/workflows/*.yml` so builds run on push and upload APK artifacts, then commit & push your changes.")
            appendLine("- $buildMode")
            appendLine("- After you push, CodeGram automatically polls GitHub Actions, feeds any failed job logs back into this chat to auto-fix until GREEN, and renders an in-chat APK Artifact Card (`Download` -> `Install` -> `Open App` / `Update`).")
            appendLine("- Engineering Milestones: emit crisp, plain-text checkpoint updates whenever tests/builds run, a fix is applied, a commit SHA is pushed, or GitHub Actions CI is running (real values only, zero fabricated stats).")
            if (isExistingLockedProject) {
                appendLine()
                appendLine("[Existing Locked Project — Surgical Follow-Up Mode]")
                appendLine("- This Task thread is strictly LOCKED to `$cleanSlug` (branch: `$cleanBranch`, workspace: `$guestWorkspacePath`).")
                appendLine("- Explore, search, and read existing files first, then make minimal surgical edits to ONLY the relevant files for the requested feature or fix.")
                appendLine("- NEVER run `gh repo create`, NEVER create a duplicate repository, and NEVER re-scaffold or overwrite unrelated files from scratch.")
                appendLine("- Commit and push to `$cleanSlug` (`$cleanBranch`), then monitor and verify the updated APK build (`Run #2+`) on GitHub Actions until `success`.")
            }
            appendLine()
            appendLine(buildAndroidProductionStandardsBlock())
        }.trim()
    }
}
