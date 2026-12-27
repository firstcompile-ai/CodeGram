package com.codegram.android.runtime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.view.View
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil

data class PdfAvoidBreakBlock(
    val top: Double,
    val bottom: Double,
    val isHeading: Boolean = false
)

data class PdfPageSlice(
    val startY: Double,
    val endY: Double
) {
    val height: Double get() = (endY - startY).coerceAtLeast(0.0)
}

/**
 * Pure JVM-testable A4 pagination planner and print-CSS injector preventing split cards/tables,
 * orphaned headings, missing @page margins, and trailing blank overflow pages.
 */
object PdfPageSlicePlanner {
    private const val MIN_SLICE_HEIGHT_CSS = 2.0
    private const val MIN_ADVANCE_CSS = 16.0
    private const val MAX_PAGES = 40

    private val PRINT_CSS = """
        @page {
            size: A4 portrait;
            margin: 14mm 12.7mm;
        }
        *, *::before, *::after {
            box-sizing: border-box !important;
        }
        html, body {
            width: 100% !important;
            max-width: 100% !important;
            margin: 0 !important;
            padding: 0 !important;
            min-height: 0 !important;
            height: auto !important;
            background: #ffffff !important;
            -webkit-print-color-adjust: exact !important;
            print-color-adjust: exact !important;
            overflow: visible !important;
        }
        h1, h2, h3, h4, h5, h6 {
            break-after: avoid !important;
            page-break-after: avoid !important;
            break-inside: avoid !important;
            page-break-inside: avoid !important;
        }
        p, li, blockquote, pre, tr, thead, tfoot, img, svg, figure,
        .card, .metric, .metric-card, .summary-card, .stat, .kpi,
        .box, .panel, .grid > *, [class*="card"], [class*="avoid-break"] {
            break-inside: avoid !important;
            page-break-inside: avoid !important;
        }
        table {
            border-collapse: collapse;
            width: 100%;
            max-width: 100%;
            break-inside: avoid;
            page-break-inside: avoid;
        }
        td, th, p, li, div, pre, code {
            overflow-wrap: anywhere;
            word-wrap: break-word;
        }
        pre {
            white-space: pre-wrap !important;
            max-width: 100% !important;
        }
        thead {
            display: table-header-group;
        }
        img, svg {
            max-width: 100% !important;
            height: auto !important;
        }
    """.trimIndent()

    fun injectPrintStyles(rawHtml: String): String {
        val trimmed = rawHtml.trim()
        val styleTag = "<style id=\"codegram-a4-print-css\">$PRINT_CSS</style>"
        val baseFallbackCss = "<style>body{font-family:sans-serif;color:#111827;background:#ffffff;line-height:1.55;}th,td{border:1px solid #d1d5db;padding:8px 10px;text-align:left;}</style>"
        val charsetMeta = "<meta charset=\"utf-8\">"

        if (!trimmed.contains("<html", ignoreCase = true)) {
            return "<!doctype html><html><head>$charsetMeta$baseFallbackCss$styleTag</head><body>$trimmed</body></html>"
        }

        val withCharset = if (trimmed.contains("charset=", ignoreCase = true)) {
            trimmed
        } else {
            insertIntoHead(trimmed, charsetMeta)
        }
        return if (withCharset.contains("codegram-a4-print-css", ignoreCase = true)) {
            withCharset
        } else {
            insertIntoHead(withCharset, styleTag)
        }
    }

    private fun insertIntoHead(html: String, snippet: String): String {
        val headCloseIdx = Regex("(?i)</head>").find(html)?.range?.first
        if (headCloseIdx != null) {
            return html.substring(0, headCloseIdx) + snippet + html.substring(headCloseIdx)
        }
        val headOpenMatch = Regex("(?i)<head[^>]*>").find(html)
        if (headOpenMatch != null) {
            val insertAt = headOpenMatch.range.last + 1
            return html.substring(0, insertAt) + snippet + html.substring(insertAt)
        }
        val bodyOpenIdx = Regex("(?i)<body[^>]*>").find(html)?.range?.first
        if (bodyOpenIdx != null) {
            return html.substring(0, bodyOpenIdx) + "<head>$snippet</head>" + html.substring(bodyOpenIdx)
        }
        return html + snippet
    }

    fun planSlices(
        contentHeightCss: Double,
        pageHeightCss: Double,
        blocks: List<PdfAvoidBreakBlock>,
        maxPages: Int = MAX_PAGES
    ): List<PdfPageSlice> {
        if (pageHeightCss <= 1.0) return emptyList()
        val validBlocks = blocks
            .filter { it.bottom > it.top && it.bottom > 0.0 }
            .sortedWith(compareBy<PdfAvoidBreakBlock> { it.top }.thenBy { it.bottom })

        val effectiveEndY = when {
            validBlocks.isNotEmpty() -> {
                val maxBlockBottom = validBlocks.maxOf { it.bottom }
                val base = if (contentHeightCss > 0.0) minOf(contentHeightCss, maxBlockBottom + 2.0) else maxBlockBottom
                maxOf(base, MIN_SLICE_HEIGHT_CSS + 1.0)
            }
            contentHeightCss > MIN_SLICE_HEIGHT_CSS -> contentHeightCss
            else -> return emptyList()
        }

        val minHeadingKeepPx = minOf(96.0, pageHeightCss * 0.14)
        val slices = mutableListOf<PdfPageSlice>()
        var cursor = 0.0

        while (cursor < effectiveEndY - MIN_SLICE_HEIGHT_CSS && slices.size < maxPages) {
            var sliceEnd = minOf(cursor + pageHeightCss, effectiveEndY)
            if (sliceEnd < effectiveEndY - 0.5) {
                var adjusted = true
                var guard = 0
                while (adjusted && guard < 12) {
                    adjusted = false
                    guard++
                    // 1. Avoid splitting atomic blocks (cards, rows, paragraphs, images, tables <= 1 page)
                    val crossing = validBlocks.firstOrNull { block ->
                        block.top > cursor + MIN_ADVANCE_CSS &&
                            block.top < sliceEnd &&
                            block.bottom > sliceEnd + 0.5 &&
                            (block.bottom - block.top) <= pageHeightCss * 0.96
                    }
                    if (crossing != null && crossing.top > cursor + MIN_ADVANCE_CSS) {
                        sliceEnd = crossing.top
                        adjusted = true
                        continue
                    }
                    // 2. Avoid stranding headings near the bottom edge of a page
                    val trailingHeading = validBlocks.lastOrNull { block ->
                        block.isHeading &&
                            block.top > cursor + MIN_ADVANCE_CSS &&
                            block.top < sliceEnd &&
                            block.bottom <= sliceEnd + 0.5 &&
                            (sliceEnd - block.top) < minHeadingKeepPx
                    }
                    if (trailingHeading != null && trailingHeading.top > cursor + MIN_ADVANCE_CSS) {
                        sliceEnd = trailingHeading.top
                        adjusted = true
                    }
                }
            }

            if (sliceEnd - cursor > MIN_SLICE_HEIGHT_CSS) {
                slices += PdfPageSlice(startY = cursor, endY = sliceEnd)
            }
            if (sliceEnd <= cursor + 0.5) break
            cursor = sliceEnd
        }

        return slices
    }

    /** Returns true when a rendered page thumbnail contains any non-white ink pixel. */
    fun hasNonWhiteInk(pixels: IntArray): Boolean {
        for (p in pixels) {
            val a = (p ushr 24) and 0xFF
            if (a <= 16) continue
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            if (r < 245 || g < 245 || b < 245) {
                return true
            }
        }
        return false
    }
}

/**
 * Fast on-device A4 HTML-to-PDF converter using an off-screen headless Android WebView
 * (`loadDataWithBaseURL` — zero localhost ports) rendered into crisp vector [PdfDocument] pages
 * with real A4 margins, DOM-aware `break-inside: avoid` pagination, and blank-page elimination.
 */
object NativeHtmlToPdfConverter {
    // Standard A4 point dimensions at 72 DPI
    private const val A4_WIDTH_PT = 595
    private const val A4_HEIGHT_PT = 842
    private const val MARGIN_X_PT = 36f
    private const val MARGIN_Y_PT = 40f
    private const val CONTENT_WIDTH_PT = A4_WIDTH_PT - (MARGIN_X_PT * 2f)
    private const val CONTENT_HEIGHT_PT = A4_HEIGHT_PT - (MARGIN_Y_PT * 2f)
    private const val A4_CSS_CONTENT_WIDTH = 700
    private const val CONVERT_TIMEOUT_MS = 15_000L

    private const val LAYOUT_MEASURE_JS = """
        (function() {
            var docEl = document.documentElement;
            var body = document.body;
            var innerW = window.innerWidth || docEl.clientWidth || 700;
            var scrollX = window.scrollX || docEl.scrollLeft || 0;
            var scrollY = window.scrollY || docEl.scrollTop || 0;
            var scrollW = Math.max(body ? body.scrollWidth : 0, docEl ? docEl.scrollWidth : 0);
            var scrollH = Math.max(body ? body.scrollHeight : 0, docEl ? docEl.scrollHeight : 0);
            var selector = 'h1,h2,h3,h4,h5,h6,tr,thead,tfoot,p,li,blockquote,pre,img,svg,figure,table,section,article,.card,.metric,.metric-card,.summary-card,.stat,.kpi,.box,.panel,[class*="card"],[class*="avoid-break"]';
            var nodes = document.querySelectorAll(selector);
            var blocks = [];
            var maxBottom = 0;
            var maxRight = innerW;
            for (var i = 0; i < nodes.length; i++) {
                var el = nodes[i];
                var cs = window.getComputedStyle(el);
                if (!cs || cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity) === 0) continue;
                var rect = el.getBoundingClientRect();
                if (rect.width < 1 || rect.height < 1) continue;
                var top = rect.top + scrollY;
                var bottom = rect.bottom + scrollY;
                var right = rect.right + scrollX;
                if (bottom <= 0) continue;
                if (bottom > maxBottom) maxBottom = bottom;
                if (right > maxRight) maxRight = right;
                var tag = el.tagName ? el.tagName.toLowerCase() : '';
                var isHeading = /^h[1-6]$/.test(tag);
                blocks.push({ top: top, bottom: bottom, h: isHeading });
            }
            if (maxBottom <= 0 && body) {
                var walker = document.createTreeWalker(body, NodeFilter.SHOW_TEXT, null);
                var n;
                while ((n = walker.nextNode())) {
                    if (n.nodeValue && n.nodeValue.trim().length > 0) {
                        var range = document.createRange();
                        range.selectNodeContents(n);
                        var rr = range.getBoundingClientRect();
                        if (rr.height > 0 && rr.bottom + scrollY > maxBottom) {
                            maxBottom = rr.bottom + scrollY;
                        }
                        if (rr.width > 0 && rr.right + scrollX > maxRight) {
                            maxRight = rr.right + scrollX;
                        }
                    }
                }
            }
            return JSON.stringify({
                innerWidth: innerW,
                scrollWidth: Math.max(scrollW, maxRight),
                scrollHeight: scrollH,
                contentBottom: maxBottom,
                blocks: blocks
            });
        })();
    """

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun convertHtmlToPdf(
        context: Context,
        htmlContent: String,
        outputPdfFile: File
    ): Result<File> = withContext(Dispatchers.Main) {
        if (htmlContent.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("HTML content is empty."))
        }
        val wrappedHtml = PdfPageSlicePlanner.injectPrintStyles(htmlContent)
        var webView: WebView? = null
        try {
            val loaded = CompletableDeferred<Unit>()
            val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
            val viewWidthPx = (A4_CSS_CONTENT_WIDTH * density).toInt().coerceAtLeast(A4_CSS_CONTENT_WIDTH)
            val initialHeightPx = (viewWidthPx * (CONTENT_HEIGHT_PT / CONTENT_WIDTH_PT)).toInt()

            webView = WebView(context.applicationContext).apply {
                setBackgroundColor(Color.WHITE)
                setInitialScale(100)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    useWideViewPort = true
                    loadWithOverviewMode = false
                    textZoom = 100
                    defaultTextEncodingName = "UTF-8"
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (!loaded.isCompleted) loaded.complete(Unit)
                    }
                }
            }

            webView.measure(
                View.MeasureSpec.makeMeasureSpec(viewWidthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(initialHeightPx, View.MeasureSpec.EXACTLY)
            )
            webView.layout(0, 0, viewWidthPx, initialHeightPx)
            webView.loadDataWithBaseURL(null, wrappedHtml, "text/html", "UTF-8", null)

            val ready = withTimeoutOrNull(CONVERT_TIMEOUT_MS) {
                loaded.await()
                true
            } ?: false
            if (!ready) {
                return@withContext Result.failure(IllegalStateException("HTML render timed out."))
            }

            // Let Chromium layout, CSS boxes, and system fonts settle before DOM measurement.
            delay(240L)

            val layoutJsonStr = evaluateJsString(webView, LAYOUT_MEASURE_JS)
            val parsedLayout = parseLayoutInfo(layoutJsonStr, fallbackCssWidth = A4_CSS_CONTENT_WIDTH.toDouble())
            val cssWidth = parsedLayout.innerWidth.coerceAtLeast(200.0)
            val effectiveCssWidth = maxOf(cssWidth, parsedLayout.scrollWidth)
            val cssContentHeight = maxOf(parsedLayout.contentBottom, parsedLayout.scrollHeight)
                .takeIf { it > 1.0 }
                ?: (webView.contentHeight.toDouble().coerceAtLeast(1.0))
            val pxPerCssPx = viewWidthPx.toDouble() / cssWidth
            val fullDrawWidthPx = ceil(effectiveCssWidth * pxPerCssPx).toInt().coerceAtLeast(viewWidthPx)
            val fullHeightPx = ceil(cssContentHeight * pxPerCssPx).toInt().coerceAtLeast(initialHeightPx)

            webView.measure(
                View.MeasureSpec.makeMeasureSpec(fullDrawWidthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(fullHeightPx, View.MeasureSpec.EXACTLY)
            )
            webView.layout(0, 0, fullDrawWidthPx, fullHeightPx)
            delay(90L)

            // Scale width cleanly inside A4 printable area so wide tables/cards NEVER clip on the right edge.
            val pageHeightCss = effectiveCssWidth * (CONTENT_HEIGHT_PT / CONTENT_WIDTH_PT)
            val plannedSlices = PdfPageSlicePlanner.planSlices(
                contentHeightCss = if (parsedLayout.contentBottom > 0.0) parsedLayout.contentBottom else cssContentHeight,
                pageHeightCss = pageHeightCss,
                blocks = parsedLayout.blocks
            ).ifEmpty {
                listOf(PdfPageSlice(0.0, minOf(cssContentHeight, pageHeightCss)))
            }

            // Verify every rendered page contains real non-white ink so zero blank overflow pages ship.
            val verifiedSlices = plannedSlices.filter { slice ->
                sliceHasNonWhiteContent(webView, fullDrawWidthPx, effectiveCssWidth, pxPerCssPx, slice)
            }.ifEmpty {
                listOf(plannedSlices.first())
            }

            val toPtScale = CONTENT_WIDTH_PT / fullDrawWidthPx.toFloat()
            val pdf = PdfDocument()
            try {
                verifiedSlices.forEachIndexed { index, slice ->
                    val info = PdfDocument.PageInfo.Builder(A4_WIDTH_PT, A4_HEIGHT_PT, index + 1).create()
                    val page = pdf.startPage(info)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)

                    val sliceTopPx = (slice.startY * pxPerCssPx).toFloat()
                    val sliceHeightPx = (slice.height * pxPerCssPx).toFloat()
                    val drawHeightPt = (sliceHeightPx * toPtScale).coerceIn(1f, CONTENT_HEIGHT_PT)

                    canvas.save()
                    canvas.clipRect(
                        RectF(
                            MARGIN_X_PT,
                            MARGIN_Y_PT,
                            MARGIN_X_PT + CONTENT_WIDTH_PT,
                            MARGIN_Y_PT + drawHeightPt
                        )
                    )
                    canvas.translate(MARGIN_X_PT, MARGIN_Y_PT - sliceTopPx * toPtScale)
                    canvas.scale(toPtScale, toPtScale)
                    webView.draw(canvas)
                    canvas.restore()
                    pdf.finishPage(page)
                }

                withContext(Dispatchers.IO) {
                    outputPdfFile.parentFile?.mkdirs()
                    FileOutputStream(outputPdfFile).use { fos ->
                        pdf.writeTo(fos)
                        fos.flush()
                    }
                }
            } finally {
                pdf.close()
            }

            if (outputPdfFile.isFile && outputPdfFile.length() > 0L) {
                Result.success(outputPdfFile)
            } else {
                Result.failure(IllegalStateException("Generated PDF file was empty."))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching {
                webView?.stopLoading()
                webView?.destroy()
            }
        }
    }

    private suspend fun evaluateJsString(webView: WebView, script: String): String {
        val deferred = CompletableDeferred<String>()
        webView.evaluateJavascript(script) { raw ->
            if (!deferred.isCompleted) deferred.complete(raw.orEmpty())
        }
        val result = withTimeoutOrNull(3_000L) { deferred.await() }.orEmpty()
        return unquoteJsString(result)
    }

    private fun unquoteJsString(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "null") return ""
        return runCatching { JSONObject("{\"v\":$trimmed}").optString("v", "") }.getOrDefault("")
    }

    private data class MeasuredLayout(
        val innerWidth: Double,
        val scrollWidth: Double,
        val scrollHeight: Double,
        val contentBottom: Double,
        val blocks: List<PdfAvoidBreakBlock>
    )

    private fun parseLayoutInfo(jsonStr: String, fallbackCssWidth: Double): MeasuredLayout {
        if (jsonStr.isBlank()) {
            return MeasuredLayout(fallbackCssWidth, fallbackCssWidth, 0.0, 0.0, emptyList())
        }
        return runCatching {
            val obj = JSONObject(jsonStr)
            val arr = obj.optJSONArray("blocks")
            val blocks = buildList {
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val b = arr.optJSONObject(i) ?: continue
                        val top = b.optDouble("top", -1.0)
                        val bottom = b.optDouble("bottom", -1.0)
                        if (top >= 0.0 && bottom > top) {
                            add(PdfAvoidBreakBlock(top = top, bottom = bottom, isHeading = b.optBoolean("h", false)))
                        }
                    }
                }
            }
            val innerW = obj.optDouble("innerWidth", fallbackCssWidth).takeIf { it > 0.0 } ?: fallbackCssWidth
            MeasuredLayout(
                innerWidth = innerW,
                scrollWidth = obj.optDouble("scrollWidth", innerW).takeIf { it > 0.0 } ?: innerW,
                scrollHeight = obj.optDouble("scrollHeight", 0.0).coerceAtLeast(0.0),
                contentBottom = obj.optDouble("contentBottom", 0.0).coerceAtLeast(0.0),
                blocks = blocks
            )
        }.getOrDefault(MeasuredLayout(fallbackCssWidth, fallbackCssWidth, 0.0, 0.0, emptyList()))
    }

    private fun sliceHasNonWhiteContent(
        webView: WebView,
        viewWidthPx: Int,
        cssWidth: Double,
        pxPerCssPx: Double,
        slice: PdfPageSlice
    ): Boolean {
        if (slice.height <= 2.0) return false
        val thumbW = 160
        val aspect = (slice.height / cssWidth.coerceAtLeast(1.0)).coerceIn(0.08, 2.0)
        val thumbH = (thumbW * aspect).toInt().coerceIn(16, 320)
        val bmp = Bitmap.createBitmap(thumbW, thumbH, Bitmap.Config.ARGB_8888)
        return try {
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            val scale = thumbW.toFloat() / viewWidthPx.toFloat()
            val topPx = (slice.startY * pxPerCssPx).toFloat()
            canvas.save()
            canvas.translate(0f, -topPx * scale)
            canvas.scale(scale, scale)
            webView.draw(canvas)
            canvas.restore()

            val pixels = IntArray(thumbW * thumbH)
            bmp.getPixels(pixels, 0, thumbW, 0, 0, thumbW, thumbH)
            PdfPageSlicePlanner.hasNonWhiteInk(pixels)
        } catch (_: Throwable) {
            true
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    suspend fun convertHtmlFileToPdf(
        context: Context,
        htmlFile: File,
        outputPdfFile: File
    ): Result<File> {
        val html = withContext(Dispatchers.IO) {
            runCatching { htmlFile.readText(Charsets.UTF_8) }.getOrDefault("")
        }
        return convertHtmlToPdf(context, html, outputPdfFile)
    }
}
