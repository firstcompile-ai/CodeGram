package com.codegram.android.data

import com.codegram.android.runtime.ChatWorkspaceAutomation

/**
 * Canonical immutable binding for a Task thread attached to a GitHub repository:
 * `repoSlug = owner/repo`, exact `branch`, and `workspacePath = <reposRoot>/<repoName>`.
 */
data class CanonicalRepoBinding(
    val repoSlug: String,
    val branch: String,
    val workspacePath: String
)

/**
 * Pure planning helpers shared by GitHub repo creation/clone flows and live-output detection.
 * Guarantees every Task repository binds to its canonical `<reposRoot>/<repoName>` directory
 * and that a locked thread never switches to another repository or the bogus `user/repos` API path.
 */
object RepoBindingPolicy {
    fun resolveBranch(existingBranch: String?, detectedBranch: String? = null): String {
        val detected = detectedBranch?.trim().orEmpty()
        if (detected.isNotBlank() &&
            !detected.equals("Default", ignoreCase = true) &&
            !detected.equals("HEAD", ignoreCase = true) &&
            !detected.startsWith("fatal:", ignoreCase = true)
        ) {
            return detected
        }
        val existing = existingBranch?.trim().orEmpty()
        if (existing.isNotBlank() && !existing.equals("Default", ignoreCase = true)) {
            return existing
        }
        return "main"
    }

    fun planCanonicalBinding(
        existing: Conversation?,
        detectedRepoSlug: String?,
        reposRootGuestPath: String,
        branchHint: String? = null
    ): CanonicalRepoBinding? {
        val slug = LiveBuildRepoDetector.normalizeRepoSlug(detectedRepoSlug)
        if (slug.isEmpty()) return null
        val existingRepo = LiveBuildRepoDetector.normalizeRepoSlug(existing?.repoFullName)
        if (existing != null && existing.repoLocked && existingRepo.isNotBlank() &&
            !existingRepo.equals(slug, ignoreCase = true)
        ) {
            return null
        }
        val workspace = ChatWorkspaceAutomation.resolveCanonicalRepoWorkspace(reposRootGuestPath, slug)
        val branch = resolveBranch(existing?.repoBranch, branchHint)
        return CanonicalRepoBinding(
            repoSlug = slug,
            branch = branch,
            workspacePath = workspace
        )
    }

    fun canonicalWorkspace(reposRootGuestPath: String, repoSlug: String): String {
        val normalized = LiveBuildRepoDetector.normalizeRepoSlug(repoSlug)
        val effectiveSlug = normalized.ifBlank { repoSlug.trim().trim('/') }
        return ChatWorkspaceAutomation.resolveCanonicalRepoWorkspace(reposRootGuestPath, effectiveSlug)
    }
}
