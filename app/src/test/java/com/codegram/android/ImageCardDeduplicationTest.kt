package com.codegram.android

import com.codegram.android.data.CanvasArtifact
import com.codegram.android.data.CanvasArtifactLogic
import com.codegram.android.data.CanvasArtifactType
import com.codegram.android.data.ChatAttachment
import com.codegram.android.data.DeliverableCategory
import org.junit.Assert.assertEquals
import org.junit.Test

class ImageCardDeduplicationTest {

    @Test
    fun suppressesDuplicateImgCardsWhenInlinePreviewExistsButKeepsDocs() {
        val hashImgCard = CanvasArtifact(
            id = "a1",
            messageId = "m1",
            title = "Img 1798401234",
            fileName = "img_1798401234_abcd1234.png",
            guestPath = "/root/.codegram_generated_images/img_1798401234_abcd1234.png",
            hostPath = "/files/generated_images/img_1798401234_abcd1234.png",
            type = CanvasArtifactType.IMAGE,
            sizeBytes = 50_000L,
            category = DeliverableCategory.DOCS,
            savedDisplayPath = "Downloads/CodeGram/docs/img_1798401234_abcd1234.png"
        )
        val carCard = hashImgCard.copy(
            id = "a2",
            title = "Car",
            fileName = "car.png",
            guestPath = "/root/chats/c1/car.png",
            hostPath = "/rootfs/root/chats/c1/car.png"
        )
        val pdfCard = hashImgCard.copy(
            id = "a3",
            title = "Spec Report",
            fileName = "spec.pdf",
            type = CanvasArtifactType.PDF,
            guestPath = "/root/chats/c1/spec.pdf",
            hostPath = "/rootfs/root/chats/c1/spec.pdf"
        )
        val inlineImg = ChatAttachment(
            id = "gen-1",
            displayName = "car.png",
            guestPath = "/root/.codegram_generated_images/img_1798401234_abcd1234.png",
            isImage = true,
            sizeBytes = 50_000L,
            hostPath = "/files/generated_images/img_1798401234_abcd1234.png",
            mimeType = "image/png"
        )

        val filtered = CanvasArtifactLogic.filterOutDuplicateInlineImages(
            artifacts = listOf(hashImgCard, carCard, pdfCard),
            inlineImages = listOf(inlineImg)
        )
        assertEquals(listOf("spec.pdf"), filtered.map { it.fileName })

        // When there is no inline preview, IMG cards remain intact.
        val keptWhenNoInline = CanvasArtifactLogic.filterOutDuplicateInlineImages(
            artifacts = listOf(carCard, pdfCard),
            inlineImages = emptyList()
        )
        assertEquals(listOf("car.png", "spec.pdf"), keptWhenNoInline.map { it.fileName })
    }
}
