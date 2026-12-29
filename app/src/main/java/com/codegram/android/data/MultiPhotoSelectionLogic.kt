package com.codegram.android.data

import java.util.Locale

/**
 * Pure selection, deduplication, compression sizing, and grid-layout rules
 * for multi-photo attachments (up to 10 images per message).
 */
object MultiPhotoSelectionLogic {
    const val MAX_IMAGES_PER_MESSAGE: Int = 10
    const val MAX_IMAGE_LONG_EDGE_PX: Int = 1600
    const val IMAGE_JPEG_QUALITY: Int = 85

    data class BatchPlan(
        val acceptedUris: List<String>,
        val skippedDuplicates: Int,
        val droppedOverLimit: Int,
        val toastMessage: String?
    )

    data class AppendResult(
        val merged: List<ChatAttachment>,
        val added: List<ChatAttachment>,
        val rejectedDuplicates: List<ChatAttachment>,
        val rejectedOverLimit: List<ChatAttachment>,
        val toastMessage: String?
    )

    fun imageCount(attachments: List<ChatAttachment>): Int =
        attachments.count { it.isImage }

    fun remainingSlots(
        attachments: List<ChatAttachment>,
        maxImages: Int = MAX_IMAGES_PER_MESSAGE
    ): Int = (maxImages - imageCount(attachments)).coerceAtLeast(0)

    /**
     * Plans which candidate URIs to stage from a picker result while preserving
     * append semantics, deduplicating against already-attached URIs and intra-batch
     * repeats, and enforcing the hard cap.
     */
    fun planImageBatch(
        existingCount: Int,
        existingKeys: Set<String>,
        candidateUris: List<String>,
        maxImages: Int = MAX_IMAGES_PER_MESSAGE
    ): BatchPlan {
        val cleanExisting = existingCount.coerceAtLeast(0)
        val remaining = (maxImages - cleanExisting).coerceAtLeast(0)
        if (remaining == 0) {
            val dropped = candidateUris.count { it.isNotBlank() }
            return BatchPlan(
                acceptedUris = emptyList(),
                skippedDuplicates = 0,
                droppedOverLimit = dropped,
                toastMessage = "Maximum $maxImages images per message"
            )
        }

        val seen = existingKeys.filter { it.isNotBlank() }.toMutableSet()
        val accepted = mutableListOf<String>()
        var duplicates = 0
        var dropped = 0

        for (raw in candidateUris) {
            val key = raw.trim()
            if (key.isEmpty()) continue
            if (!seen.add(key)) {
                duplicates++
                continue
            }
            if (accepted.size >= remaining) {
                dropped++
                continue
            }
            accepted.add(key)
        }

        val toast = formatSelectionLimitToast(
            addedCount = accepted.size,
            totalCount = cleanExisting + accepted.size,
            skippedDuplicates = duplicates,
            droppedOverLimit = dropped,
            maxImages = maxImages
        )
        return BatchPlan(
            acceptedUris = accepted,
            skippedDuplicates = duplicates,
            droppedOverLimit = dropped,
            toastMessage = toast
        )
    }

    /**
     * Appends newly staged image attachments onto existing attachments without
     * wiping earlier photos or non-image files. Deduplicates by id, guestPath,
     * hostPath, and optional SHA-256 content hashes.
     */
    fun appendImagesWithCap(
        existing: List<ChatAttachment>,
        incoming: List<ChatAttachment>,
        maxImages: Int = MAX_IMAGES_PER_MESSAGE,
        existingHashes: Set<String> = emptySet(),
        incomingHashes: Map<String, String> = emptyMap()
    ): AppendResult {
        val existingIds = existing.map { it.id }.toMutableSet()
        val existingGuestPaths = existing.mapNotNull { it.guestPath.takeIf(String::isNotBlank) }.toMutableSet()
        val existingHostPaths = existing.mapNotNull { it.hostPath.takeIf(String::isNotBlank) }.toMutableSet()
        val seenHashes = existingHashes.filter { it.isNotBlank() }.toMutableSet()

        var currentImages = imageCount(existing)
        val merged = existing.toMutableList()
        val added = mutableListOf<ChatAttachment>()
        val rejectedDupes = mutableListOf<ChatAttachment>()
        val rejectedOverLimit = mutableListOf<ChatAttachment>()

        for (att in incoming) {
            val hash = incomingHashes[att.id]?.trim().orEmpty()
            val isDuplicate = att.id in existingIds ||
                (att.guestPath.isNotBlank() && att.guestPath in existingGuestPaths) ||
                (att.hostPath.isNotBlank() && att.hostPath in existingHostPaths) ||
                (hash.isNotEmpty() && hash in seenHashes)

            if (isDuplicate) {
                rejectedDupes.add(att)
                continue
            }
            if (att.isImage && currentImages >= maxImages) {
                rejectedOverLimit.add(att)
                continue
            }

            merged.add(att)
            added.add(att)
            existingIds.add(att.id)
            if (att.guestPath.isNotBlank()) existingGuestPaths.add(att.guestPath)
            if (att.hostPath.isNotBlank()) existingHostPaths.add(att.hostPath)
            if (hash.isNotEmpty()) seenHashes.add(hash)
            if (att.isImage) currentImages++
        }

        val toast = formatSelectionLimitToast(
            addedCount = added.count { it.isImage },
            totalCount = currentImages,
            skippedDuplicates = rejectedDupes.size,
            droppedOverLimit = rejectedOverLimit.size,
            maxImages = maxImages
        )
        return AppendResult(
            merged = merged,
            added = added,
            rejectedDuplicates = rejectedDupes,
            rejectedOverLimit = rejectedOverLimit,
            toastMessage = toast
        )
    }

    fun removeAttachmentById(existing: List<ChatAttachment>, id: String): List<ChatAttachment> =
        existing.filterNot { it.id == id }

    fun formatSelectionLimitToast(
        addedCount: Int,
        totalCount: Int,
        skippedDuplicates: Int,
        droppedOverLimit: Int,
        maxImages: Int = MAX_IMAGES_PER_MESSAGE
    ): String? = when {
        droppedOverLimit > 0 && addedCount == 0 ->
            "Maximum $maxImages images per message"
        droppedOverLimit > 0 ->
            "Limit reached: max $maxImages images ($droppedOverLimit skipped)"
        skippedDuplicates > 0 && addedCount == 0 ->
            "Photo already attached"
        addedCount > 0 && totalCount >= maxImages ->
            "$maxImages/$maxImages images attached (limit reached)"
        else -> null
    }

    /**
     * Power-of-2 BitmapFactory inSampleSize so decoded images stay memory-safe
     * on 4 GB RAM devices before exact downscaling.
     */
    fun computeSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        maxLongEdge: Int = MAX_IMAGE_LONG_EDGE_PX
    ): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || maxLongEdge <= 0) return 1
        val longEdge = maxOf(srcWidth, srcHeight)
        var sample = 1
        while (longEdge / (sample * 2) >= maxLongEdge) {
            sample *= 2
        }
        return sample
    }

    /**
     * Exact aspect-ratio preserving dimensions capped at [maxLongEdge].
     * Never upscales smaller images.
     */
    fun computeScaledDimensions(
        srcWidth: Int,
        srcHeight: Int,
        maxLongEdge: Int = MAX_IMAGE_LONG_EDGE_PX
    ): Pair<Int, Int> {
        if (srcWidth <= 0 || srcHeight <= 0 || maxLongEdge <= 0) return srcWidth to srcHeight
        val longEdge = maxOf(srcWidth, srcHeight)
        if (longEdge <= maxLongEdge) return srcWidth to srcHeight
        val scale = maxLongEdge.toDouble() / longEdge.toDouble()
        val outW = (srcWidth * scale).toInt().coerceAtLeast(1)
        val outH = (srcHeight * scale).toInt().coerceAtLeast(1)
        return outW to outH
    }

    fun normalizeJpegFileName(rawName: String, fallbackTs: Long = 0L): String {
        val cleaned = rawName.trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .ifBlank { "photo_$fallbackTs" }
        val lower = cleaned.lowercase(Locale.US)
        val knownExts = listOf(".jpeg", ".jpg", ".png", ".webp", ".heic", ".heif", ".bmp", ".gif")
        val stem = knownExts.firstOrNull { lower.endsWith(it) }
            ?.let { cleaned.dropLast(it.length) }
            ?.ifBlank { "photo_$fallbackTs" }
            ?: cleaned
        return "$stem.jpg"
    }

    fun userBubbleGridColumns(imageCount: Int): Int = when {
        imageCount <= 1 -> 1
        imageCount <= 4 -> 2
        else -> 3
    }
}
