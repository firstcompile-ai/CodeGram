package com.codegram.android.data

import java.io.File

/**
 * Immutable snapshot entry for real Canvas Artifact Undo/Redo history.
 */
data class ArtifactRevision(
    val index: Int,
    val contentBytes: ByteArray,
    val createdAt: Long = System.currentTimeMillis()
) {
    val contentText: String
        get() = String(contentBytes, Charsets.UTF_8)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ArtifactRevision) return false
        return index == other.index &&
            createdAt == other.createdAt &&
            contentBytes.contentEquals(other.contentBytes)
    }

    override fun hashCode(): Int {
        var result = index
        result = 31 * result + contentBytes.contentHashCode()
        result = 31 * result + createdAt.hashCode()
        return result
    }
}

/**
 * Pure JVM-testable bounded Undo/Redo revision stack for real Canvas artifacts.
 * Supports push (truncating redo branch on new edit after undo), undo(), redo(),
 * canUndo, canRedo, and exact byte/text restoration.
 */
class ArtifactRevisionStack(
    private val maxRevisions: Int = 20
) {
    private val revisions = mutableListOf<ArtifactRevision>()
    var currentIndex: Int = -1
        private set

    val size: Int get() = revisions.size
    val canUndo: Boolean get() = currentIndex > 0
    val canRedo: Boolean get() = currentIndex >= 0 && currentIndex < revisions.lastIndex
    val current: ArtifactRevision? get() = revisions.getOrNull(currentIndex)
    val allRevisions: List<ArtifactRevision> get() = revisions.toList()

    fun load(saved: List<ArtifactRevision>, activeIndex: Int = saved.lastIndex) {
        revisions.clear()
        revisions.addAll(saved.sortedBy { it.index }.mapIndexed { idx, r -> r.copy(index = idx) })
        currentIndex = if (revisions.isEmpty()) -1 else activeIndex.coerceIn(0, revisions.lastIndex)
    }

    fun push(bytes: ByteArray, timestampMs: Long = System.currentTimeMillis()): Boolean {
        val existing = current
        if (existing != null && existing.contentBytes.contentEquals(bytes)) {
            return false
        }
        // Truncate any forward redo branch when a new edit happens after undo.
        while (revisions.lastIndex > currentIndex) {
            revisions.removeAt(revisions.lastIndex)
        }
        revisions += ArtifactRevision(
            index = revisions.size,
            contentBytes = bytes.copyOf(),
            createdAt = timestampMs
        )
        while (revisions.size > maxRevisions) {
            revisions.removeAt(0)
        }
        // Re-index cleanly from 0..lastIndex
        for (i in revisions.indices) {
            if (revisions[i].index != i) {
                revisions[i] = revisions[i].copy(index = i)
            }
        }
        currentIndex = revisions.lastIndex
        return true
    }

    fun pushText(text: String, timestampMs: Long = System.currentTimeMillis()): Boolean =
        push(text.toByteArray(Charsets.UTF_8), timestampMs)

    fun undo(): ArtifactRevision? {
        if (!canUndo) return null
        currentIndex -= 1
        return revisions[currentIndex]
    }

    fun redo(): ArtifactRevision? {
        if (!canRedo) return null
        currentIndex += 1
        return revisions[currentIndex]
    }

    fun restoreToFile(targetFile: File, revision: ArtifactRevision): Boolean {
        return runCatching {
            targetFile.parentFile?.mkdirs()
            targetFile.writeBytes(revision.contentBytes)
            true
        }.getOrDefault(false)
    }
}
