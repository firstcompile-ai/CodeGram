package com.codegram.android.data

import java.util.Locale

/**
 * Pure JVM-testable per-thread deduplication and turn-timestamp scoping helpers
 * preventing previous-turn file deliverable cards, APK cards, and CI Run chips
 * from re-attaching to later follow-up replies (e.g. "good").
 */
object TurnReplayDedupLogic {

    /**
     * Strictly accepts files created or modified during the current turn (at or after [turnStartedAtMillis]).
     * If [turnStartedAtMillis] <= 0L, returns true safely.
     */
    fun isFileFromCurrentTurn(fileLastModifiedMs: Long, turnStartedAtMillis: Long): Boolean {
        if (turnStartedAtMillis <= 0L) return true
        return fileLastModifiedMs >= turnStartedAtMillis
    }

    /**
     * Scopes bottom file-chip attachments strictly to files actually created or modified
     * during the current turn (from real turn diffs and execution-tree edit records),
     * never arbitrary filenames mentioned only in assistant reply prose.
     * When a file is resolvable on disk via [resolveLastModifiedMs], enforces mtime >= [turnStartedAtMillis].
     */
    fun filterCurrentTurnFileChips(
        diffPaths: List<String>,
        editedTreePaths: List<String>,
        turnStartedAtMillis: Long,
        resolveLastModifiedMs: (String) -> Long?
    ): List<String> {
        val result = linkedSetOf<String>()
        (diffPaths + editedTreePaths).forEach { raw ->
            val path = raw.trim()
            if (path.isEmpty() || path.startsWith("http") || path.contains("..")) return@forEach
            if (com.codegram.android.runtime.AndroidBuildHelper.isJunkApkArtifact(path)) return@forEach
            val mtime = resolveLastModifiedMs(path)
            if (mtime != null && !isFileFromCurrentTurn(mtime, turnStartedAtMillis)) {
                return@forEach
            }
            result += path
        }
        return result.toList().take(8)
    }

    /**
     * Computes which assistant message ID owns the single rendered APK artifact card
     * for each unique GitHub Actions `(repoSlug, runId)` and artifact path/filename.
     */
    fun resolveFirstMessageIdByApkCard(
        messages: List<ChatMessage>,
        apkArtifacts: Map<String, ApkArtifactMeta>
    ): Map<String, String> {
        val ownerByKey = mutableMapOf<String, String>()
        val result = mutableMapOf<String, String>()
        for (msg in messages) {
            if (msg.role != "assistant") continue
            val ciRef = ApkArtifactStateMachine.extractCiRunRef(msg.content) ?: continue
            val runKey = "${ciRef.repoSlug.trim().lowercase(Locale.US)}:${ciRef.runId}"
            val meta = apkArtifacts["${ciRef.repoSlug}:${ciRef.runId}"]
            val pathKey = meta?.stagedPath?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
            val existingOwner = ownerByKey[runKey] ?: (if (pathKey != null) ownerByKey[pathKey] else null)
            if (existingOwner == null) {
                ownerByKey[runKey] = msg.id
                if (pathKey != null) ownerByKey[pathKey] = msg.id
                result[msg.id] = runKey
            }
        }
        return result
    }

    /**
     * Computes which assistant message ID owns the single rendered `CI Run` chip
     * for each unique normalized GitHub Actions run URL in the thread.
     */
    fun resolveFirstMessageIdByCiChip(messages: List<ChatMessage>): Set<String> {
        val seenUrls = mutableSetOf<String>()
        val allowedMessageIds = mutableSetOf<String>()
        for (msg in messages) {
            if (msg.role != "assistant") continue
            val ciRef = ApkArtifactStateMachine.extractCiRunRef(msg.content) ?: continue
            val urlKey = ciRef.htmlUrl.trim().lowercase(Locale.US)
            if (urlKey.isBlank()) continue
            if (seenUrls.add(urlKey)) {
                allowedMessageIds.add(msg.id)
            }
        }
        return allowedMessageIds
    }
}
