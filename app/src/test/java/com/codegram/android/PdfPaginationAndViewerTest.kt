package com.codegram.android

import com.codegram.android.runtime.PdfAvoidBreakBlock
import com.codegram.android.runtime.PdfPageSlicePlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PdfPaginationAndViewerTest {

    @Test
    fun injectsA4PageAndAvoidBreakCssEvenIntoFullHtmlDocuments() {
        val fullHtml = "<!doctype html><html><head><title>Report</title></head><body><div class='card'>Hi</div></body></html>"
        val out = PdfPageSlicePlanner.injectPrintStyles(fullHtml)
        assertTrue(out.contains("size: A4 portrait"))
        assertTrue(out.contains("break-inside: avoid"))
        assertTrue(out.contains("page-break-inside: avoid"))
        assertTrue(out.contains("break-after: avoid"))
        assertTrue(out.indexOf("codegram-a4-print-css") < out.indexOf("</head>"))

        // Idempotent when injected twice
        val twice = PdfPageSlicePlanner.injectPrintStyles(out)
        assertEquals(out, twice)

        // Wraps raw HTML fragments cleanly
        val frag = PdfPageSlicePlanner.injectPrintStyles("<h1>Summary</h1><p>Content</p>")
        assertTrue(frag.contains("<!doctype html><html><head>"))
        assertTrue(frag.contains("size: A4 portrait"))
    }

    @Test
    fun plansPageSlicesWithoutSplittingCardsOrphaningHeadingsOrTrailingBlanks() {
        // 1. Trailing whitespace / 100vh overflow beyond real content -> strictly 1 page
        val singlePage = PdfPageSlicePlanner.planSlices(
            contentHeightCss = 1850.0,
            pageHeightCss = 1000.0,
            blocks = listOf(
                PdfAvoidBreakBlock(top = 0.0, bottom = 48.0, isHeading = true),
                PdfAvoidBreakBlock(top = 60.0, bottom = 740.0, isHeading = false)
            )
        )
        assertEquals(1, singlePage.size)
        assertEquals(0.0, singlePage[0].startY, 0.01)

        // 2. Card crossing page boundary (900..1120) pulls break up to 900
        val cardBreak = PdfPageSlicePlanner.planSlices(
            contentHeightCss = 1400.0,
            pageHeightCss = 1000.0,
            blocks = listOf(
                PdfAvoidBreakBlock(top = 0.0, bottom = 880.0),
                PdfAvoidBreakBlock(top = 900.0, bottom = 1120.0),
                PdfAvoidBreakBlock(top = 1140.0, bottom = 1360.0)
            )
        )
        assertEquals(2, cardBreak.size)
        assertEquals(900.0, cardBreak[0].endY, 0.01)
        assertEquals(900.0, cardBreak[1].startY, 0.01)

        // 3. Heading stranded at bottom (940..985) moves with its section to page 2
        val headingBreak = PdfPageSlicePlanner.planSlices(
            contentHeightCss = 1400.0,
            pageHeightCss = 1000.0,
            blocks = listOf(
                PdfAvoidBreakBlock(top = 0.0, bottom = 920.0),
                PdfAvoidBreakBlock(top = 940.0, bottom = 985.0, isHeading = true),
                PdfAvoidBreakBlock(top = 1000.0, bottom = 1320.0)
            )
        )
        assertEquals(2, headingBreak.size)
        assertEquals(940.0, headingBreak[0].endY, 0.01)
        assertEquals(940.0, headingBreak[1].startY, 0.01)
    }

    @Test
    fun detectsBlankWhitePagesVersusRealInk() {
        val allWhite = IntArray(64) { 0xFFFFFFFF.toInt() }
        assertFalse(PdfPageSlicePlanner.hasNonWhiteInk(allWhite))

        val withText = IntArray(64) { 0xFFFFFFFF.toInt() }.apply {
            this[17] = 0xFF1E293B.toInt()
        }
        assertTrue(PdfPageSlicePlanner.hasNonWhiteInk(withText))
    }

    @Test
    fun canvasPdfViewerClearsTopBarCachesBitmapsAndShowsSkeleton() {
        val src = listOf(
            File("src/main/java/com/codegram/android/ui/chat/CanvasArtifactUi.kt"),
            File("app/src/main/java/com/codegram/android/ui/chat/CanvasArtifactUi.kt")
        ).first { it.exists() }.readText()

        assertTrue(src.contains("private object PdfBitmapPageCache"))
        assertTrue(src.contains("LruCache<String, Bitmap>"))
        assertTrue(src.contains("CanvasPdfLoadingSkeleton"))
        assertTrue(src.contains("top = 74.dp"))
        assertTrue(src.contains(".statusBarsPadding()"))
        assertTrue(src.contains("artifact.type != CanvasArtifactType.PDF"))
        assertTrue(src.contains("onPageCommitVisible"))
        assertTrue(src.contains("onFirstPageReady"))
        assertTrue(src.contains("requestDisallowInterceptTouchEvent(true)"))
        assertTrue(src.contains("HtmlPreviewSandbox.configureSandboxWebView(this, allowZoom = true)"))
        val sandboxSrc = listOf(
            File("src/main/java/com/codegram/android/ui/chat/HtmlPreviewSandbox.kt"),
            File("app/src/main/java/com/codegram/android/ui/chat/HtmlPreviewSandbox.kt")
        ).first { it.exists() }.readText()
        assertTrue(sandboxSrc.contains("setSupportZoom(allowZoom)"))
    }

    @Test
    fun canvasZoomLogicClampsScaleAndProportionalPanBoundsAndDoubleTap() {
        val zoom = com.codegram.android.ui.chat.CanvasZoomLogic
        assertEquals(1f, zoom.clampScale(0.3f), 0.001f)
        assertEquals(2.5f, zoom.clampScale(2.5f), 0.001f)
        assertEquals(5f, zoom.clampScale(9f), 0.001f)

        assertEquals(2.5f, zoom.toggleDoubleTapScale(1f), 0.001f)
        assertEquals(1f, zoom.toggleDoubleTapScale(2.5f), 0.001f)

        // At 1f scale, offset always resets cleanly to (0, 0)
        assertEquals(
            androidx.compose.ui.geometry.Offset.Zero,
            zoom.clampPanOffset(
                androidx.compose.ui.geometry.Offset(400f, -300f),
                scale = 1f,
                viewportWidthPx = 1000f,
                viewportHeightPx = 2000f
            )
        )

        // At 3f scale on 1000x2000 viewport -> maxX = 1000, maxY = 2000
        val clamped = zoom.clampPanOffset(
            androidx.compose.ui.geometry.Offset(1800f, -2600f),
            scale = 3f,
            viewportWidthPx = 1000f,
            viewportHeightPx = 2000f
        )
        assertEquals(1000f, clamped.x, 0.01f)
        assertEquals(-2000f, clamped.y, 0.01f)
    }

    @Test
    fun htmlPdfConverterFitsFullScrollWidthAndScrollButtonUsesTotalItemsCountMinusOne() {
        val pdfConv = listOf(
            File("src/main/java/com/codegram/android/runtime/NativeHtmlToPdfConverter.kt"),
            File("app/src/main/java/com/codegram/android/runtime/NativeHtmlToPdfConverter.kt")
        ).first { it.exists() }.readText()
        assertTrue(pdfConv.contains("scrollWidth"))
        assertTrue(pdfConv.contains("fullDrawWidthPx"))
        assertTrue(pdfConv.contains("CONTENT_WIDTH_PT / fullDrawWidthPx.toFloat()"))
        assertTrue(pdfConv.contains("overflow-wrap: anywhere"))

        val chatSrc = listOf(
            File("src/main/java/com/codegram/android/ui/chat/ChatScreen.kt"),
            File("app/src/main/java/com/codegram/android/ui/chat/ChatScreen.kt")
        ).first { it.exists() }.readText()
        assertTrue(chatSrc.contains("listState.layoutInfo.totalItemsCount - 1"))
        assertTrue(chatSrc.contains("listState.scrollBy("))
    }
}
