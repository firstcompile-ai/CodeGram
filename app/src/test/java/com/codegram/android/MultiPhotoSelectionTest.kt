package com.codegram.android

import com.codegram.android.data.ChatAttachment
import com.codegram.android.data.MultiPhotoSelectionLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MultiPhotoSelectionTest {

    private fun imageAtt(id: String, name: String = "$id.jpg"): ChatAttachment =
        ChatAttachment(
            id = id,
            displayName = name,
            guestPath = "/root/.codegram_uploads/$id.jpg",
            isImage = true,
            sizeBytes = 12_345L,
            hostPath = "/data/user/0/com.codegram.android/files/linux_runtime/rootfs/root/.codegram_uploads/$id.jpg",
            mimeType = "image/jpeg"
        )

    private fun fileAtt(id: String, name: String = "$id.txt"): ChatAttachment =
        ChatAttachment(
            id = id,
            displayName = name,
            guestPath = "/root/.codegram_uploads/$id.txt",
            isImage = false,
            sizeBytes = 256L,
            hostPath = "/data/user/0/com.codegram.android/files/linux_runtime/rootfs/root/.codegram_uploads/$id.txt",
            mimeType = "text/plain"
        )

    private fun source(relPath: String): String =
        listOf(File("src/main/$relPath"), File("app/src/main/$relPath"))
            .first { it.exists() }
            .readText()

    @Test
    fun batchPlanEnforcesHardTenImageCapAndDeduplicates() {
        val candidates = (1..14).map { "content://media/picker/$it" } +
            listOf("content://media/picker/2", "content://media/picker/5")

        val plan = MultiPhotoSelectionLogic.planImageBatch(
            existingCount = 0,
            existingKeys = emptySet(),
            candidateUris = candidates
        )

        assertEquals(10, plan.acceptedUris.size)
        assertEquals((1..10).map { "content://media/picker/$it" }, plan.acceptedUris)
        assertEquals(2, plan.skippedDuplicates)
        assertEquals(4, plan.droppedOverLimit)
        assertNotNull(plan.toastMessage)
        assertTrue(plan.toastMessage!!.contains("10"))
    }

    @Test
    fun appendModePreservesEarlierSelectionsAndSkipsDuplicates() {
        val existing = listOf(imageAtt("img1"), fileAtt("doc1"), imageAtt("img2"))
        val existingKeys = setOf("content://media/1", "content://media/2")

        // Remaining slots exclude non-image files (10 - 2 = 8).
        assertEquals(8, MultiPhotoSelectionLogic.remainingSlots(existing))

        val plan = MultiPhotoSelectionLogic.planImageBatch(
            existingCount = MultiPhotoSelectionLogic.imageCount(existing),
            existingKeys = existingKeys,
            candidateUris = listOf("content://media/2", "content://media/3", "content://media/4")
        )
        assertEquals(listOf("content://media/3", "content://media/4"), plan.acceptedUris)
        assertEquals(1, plan.skippedDuplicates)
        assertEquals(0, plan.droppedOverLimit)
        assertNull(plan.toastMessage)

        val result = MultiPhotoSelectionLogic.appendImagesWithCap(
            existing = existing,
            incoming = listOf(
                imageAtt("img2"), // duplicate id/path
                imageAtt("img3"),
                imageAtt("img4-hash-dup"), // duplicate SHA-256 hash
                imageAtt("img5")
            ),
            existingHashes = setOf("hash-img1", "hash-img2"),
            incomingHashes = mapOf(
                "img3" to "hash-img3",
                "img4-hash-dup" to "hash-img1",
                "img5" to "hash-img5"
            )
        )

        assertEquals(listOf("img1", "doc1", "img2", "img3", "img5"), result.merged.map { it.id })
        assertEquals(listOf("img3", "img5"), result.added.map { it.id })
        assertEquals(2, result.rejectedDuplicates.size)
        assertEquals(0, result.rejectedOverLimit.size)
    }

    @Test
    fun hittingLimitAndRemovingSlotsWorksCleanly() {
        val existing = (1..9).map { imageAtt("img$it") }
        assertEquals(1, MultiPhotoSelectionLogic.remainingSlots(existing))

        val fillToTen = MultiPhotoSelectionLogic.appendImagesWithCap(
            existing = existing,
            incoming = listOf(imageAtt("img10"), imageAtt("img11"))
        )
        assertEquals(10, MultiPhotoSelectionLogic.imageCount(fillToTen.merged))
        assertEquals(listOf("img10"), fillToTen.added.map { it.id })
        assertEquals(listOf("img11"), fillToTen.rejectedOverLimit.map { it.id })
        assertNotNull(fillToTen.toastMessage)
        assertTrue(fillToTen.toastMessage!!.contains("10"))

        // When already full at 10, picking more returns 0 accepted + limit toast.
        val fullPlan = MultiPhotoSelectionLogic.planImageBatch(
            existingCount = 10,
            existingKeys = emptySet(),
            candidateUris = listOf("content://media/99")
        )
        assertTrue(fullPlan.acceptedUris.isEmpty())
        assertEquals("Maximum 10 images per message", fullPlan.toastMessage)

        // Removing one photo frees exactly one slot again.
        val afterRemove = MultiPhotoSelectionLogic.removeAttachmentById(fillToTen.merged, "img4")
        assertEquals(9, MultiPhotoSelectionLogic.imageCount(afterRemove))
        assertEquals(1, MultiPhotoSelectionLogic.remainingSlots(afterRemove))
        assertEquals(
            listOf("img1", "img2", "img3", "img5", "img6", "img7", "img8", "img9", "img10"),
            afterRemove.map { it.id }
        )
    }

    @Test
    fun compressionSizingAndJpegNormalizationRespect1600pxMaxEdge() {
        assertEquals(1600 to 1200, MultiPhotoSelectionLogic.computeScaledDimensions(4000, 3000))
        assertEquals(900 to 1600, MultiPhotoSelectionLogic.computeScaledDimensions(2250, 4000))
        // Never upscales small images.
        assertEquals(800 to 600, MultiPhotoSelectionLogic.computeScaledDimensions(800, 600))
        // Sample size stays power-of-2 and memory-safe on 48 MP photos.
        assertEquals(1, MultiPhotoSelectionLogic.computeSampleSize(1600, 1200))
        assertEquals(2, MultiPhotoSelectionLogic.computeSampleSize(4000, 3000))
        assertEquals(4, MultiPhotoSelectionLogic.computeSampleSize(8000, 6000))

        assertEquals("screenshot.jpg", MultiPhotoSelectionLogic.normalizeJpegFileName("screenshot.png"))
        assertEquals("camera_pic.jpg", MultiPhotoSelectionLogic.normalizeJpegFileName("camera pic.HEIC"))
        assertEquals("photo_42.jpg", MultiPhotoSelectionLogic.normalizeJpegFileName("", fallbackTs = 42L))

        assertEquals(1, MultiPhotoSelectionLogic.userBubbleGridColumns(1))
        assertEquals(2, MultiPhotoSelectionLogic.userBubbleGridColumns(2))
        assertEquals(2, MultiPhotoSelectionLogic.userBubbleGridColumns(4))
        assertEquals(3, MultiPhotoSelectionLogic.userBubbleGridColumns(5))
        assertEquals(3, MultiPhotoSelectionLogic.userBubbleGridColumns(10))
    }

    @Test
    fun sourceContractsVerifyMultiPickerFallbackCompressionAndFullListCliPassing() {
        val main = source("java/com/codegram/android/MainActivity.kt")
        assertTrue(main.contains("PickMultipleVisualMedia(maxItems = MultiPhotoSelectionLogic.MAX_IMAGES_PER_MESSAGE)"))
        assertTrue(main.contains("Intent.EXTRA_ALLOW_MULTIPLE"))
        assertTrue(main.contains("viewModel.attachImageUris("))

        val app = source("java/com/codegram/android/CodeGramApp.kt")
        assertTrue(app.contains("MAX_IMAGE_LONG_EDGE_PX"))
        assertTrue(app.contains("IMAGE_JPEG_QUALITY"))
        assertTrue(app.contains("Bitmap.CompressFormat.JPEG, jpegQuality"))
        assertTrue(app.contains("computeFileSha256"))

        val bridge = source("java/com/codegram/android/pty/StdioAgentBridge.kt")
        assertTrue(bridge.contains("attachments.forEach"))

        val acp = source("assets/runtime/agy_acp_client.py")
        assertTrue(acp.contains("for att in attachments:"))

        val runner = source("assets/runtime/agent_stdio_runner.py")
        assertTrue(runner.contains("for att in attachments:"))
    }
}
