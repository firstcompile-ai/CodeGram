package com.codegram.android.ui.chat

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader
import com.codegram.android.data.HtmlPreviewLogic
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream

/**
 * Hardened local HTML sandbox shared by the live Canvas website viewer and the cached
 * chat-card snapshot renderer.
 *
 * Security invariants:
 * - Local HTML, CSS, JS, fonts and images are served exclusively through [WebViewAssetLoader]
 *   from the single ephemeral origin `https://appassets.androidplatform.net/codegram-preview/`.
 * - Device file/content access stays disabled on the WebView (`allowFileAccess = false`,
 *   `allowContentAccess = false`, no file URL flags).
 * - No JavaScript bridge is ever attached.
 * - Every request that is not a whitelisted local asset on the ephemeral origin is answered
 *   with an empty 403 response, and network loads are disabled (`blockNetworkLoads = true`).
 */
object HtmlPreviewSandbox {
    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    fun configureSandboxWebView(webView: WebView, allowZoom: Boolean) {
        webView.setBackgroundColor(android.graphics.Color.WHITE)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            databaseEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            blockNetworkLoads = true
            loadsImagesAutomatically = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            setSupportZoom(allowZoom)
            builtInZoomControls = allowZoom
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }
    }

    fun buildAssetLoader(rootDir: File): WebViewAssetLoader {
        val handler = object : WebViewAssetLoader.PathHandler {
            override fun handle(path: String): WebResourceResponse? {
                val file = HtmlPreviewLogic.resolveAllowedFile(rootDir, path) ?: return null
                return runCatching {
                    val mime = HtmlPreviewLogic.mimeTypeForFile(file)
                    val encoding = if (
                        mime.startsWith("text/") ||
                        mime == "application/javascript" ||
                        mime == "application/json" ||
                        mime == "image/svg+xml"
                    ) "UTF-8" else null
                    WebResourceResponse(mime, encoding, FileInputStream(file))
                }.getOrNull()
            }
        }
        return WebViewAssetLoader.Builder()
            .setDomain(HtmlPreviewLogic.ASSET_HOST)
            .addPathHandler(HtmlPreviewLogic.PREVIEW_PATH_PREFIX, handler)
            .build()
    }

    fun blockedResponse(): WebResourceResponse = WebResourceResponse(
        "text/plain",
        "UTF-8",
        403,
        "Blocked",
        mapOf("Cache-Control" to "no-store"),
        ByteArrayInputStream(ByteArray(0))
    )

    fun buildWebViewClient(
        rootDir: File,
        onPageStarted: () -> Unit = {},
        onPageCommitVisible: () -> Unit = {},
        onPageFinished: () -> Unit = {},
        onScaleChanged: (oldScale: Float, newScale: Float) -> Unit = { _, _ -> }
    ): WebViewClient {
        val assetLoader = buildAssetLoader(rootDir)
        return object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val uri: Uri = request?.url ?: return blockedResponse()
                if (!HtmlPreviewLogic.isAllowedPreviewUrl(uri.toString())) {
                    return blockedResponse()
                }
                return assetLoader.shouldInterceptRequest(uri) ?: blockedResponse()
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                // Never navigate out of the local ephemeral preview sandbox.
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                onPageStarted()
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                onPageCommitVisible()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                onPageFinished()
            }

            override fun onScaleChanged(view: WebView?, oldScale: Float, newScale: Float) {
                onScaleChanged(oldScale, newScale)
            }
        }
    }
}
