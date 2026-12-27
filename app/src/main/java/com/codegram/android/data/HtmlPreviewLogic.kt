package com.codegram.android.data

import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale

/**
 * Pure JVM-testable security and caching rules for HTML/website deliverable previews.
 *
 * Every local HTML preview (chat thumbnail snapshot and full-screen Canvas viewer) is served
 * from a single ephemeral origin (`https://appassets.androidplatform.net/codegram-preview/`)
 * strictly through `WebViewAssetLoader`. Device file access and network access stay disabled.
 */
object HtmlPreviewLogic {
    const val ASSET_HOST = "appassets.androidplatform.net"
    const val PREVIEW_PATH_PREFIX = "/codegram-preview/"
    const val ORIGIN_BASE_URL = "https://$ASSET_HOST$PREVIEW_PATH_PREFIX"

    const val SNAPSHOT_DIR_NAME = "html_preview_snapshots"
    const val SNAPSHOT_WIDTH_PX = 480
    const val SNAPSHOT_HEIGHT_PX = 300
    const val SNAPSHOT_CSS_WIDTH_DP = 480
    const val SNAPSHOT_CSS_HEIGHT_DP = 300

    private val PERCENT_ESCAPE_RE = Regex("%[0-9A-Fa-f]{2}")

    fun isHtmlFileName(name: String): Boolean {
        val ext = DeliverableDetectionLogic.extensionOf(name.substringAfterLast('/'))
        return ext == "html" || ext == "htm"
    }

    fun isHtmlArtifact(artifact: CanvasArtifact): Boolean =
        artifact.type == CanvasArtifactType.HTML ||
            isHtmlFileName(artifact.fileName) ||
            isHtmlFileName(artifact.hostPath) ||
            isHtmlFileName(artifact.guestPath)

    fun cardActionLabel(artifact: CanvasArtifact): String =
        if (isHtmlArtifact(artifact)) "Preview" else "Open"

    fun previewUrl(hostPath: String, versionToken: Long = 0L): String {
        val rawName = File(hostPath).name.ifBlank { "index.html" }
        val encoded = runCatching { URLEncoder.encode(rawName, Charsets.UTF_8.name()) }
            .getOrDefault(rawName)
            .replace("+", "%20")
        val query = if (versionToken != 0L) "?v=$versionToken" else ""
        return "$ORIGIN_BASE_URL$encoded$query"
    }

    fun isAllowedPreviewUrl(rawUrl: String): Boolean {
        return runCatching {
            val uri = URI(rawUrl.trim())
            uri.scheme.equals("https", ignoreCase = true) &&
                uri.host.equals(ASSET_HOST, ignoreCase = true) &&
                uri.port == -1 &&
                uri.path?.startsWith(PREVIEW_PATH_PREFIX) == true
        }.getOrDefault(false)
    }

    /**
     * Resolves a WebViewAssetLoader path into a real file strictly inside [rootDir].
     * Rejects traversal (`..`), encoded traversal, NUL bytes, symlinks escaping the root,
     * directories and missing files. The root itself is the HTML artifact's parent directory.
     */
    fun resolveAllowedFile(rootDir: File, rawPath: String): File? {
        if (!rootDir.isDirectory) return null
        val rootCanonical = runCatching { rootDir.canonicalFile }.getOrNull() ?: return null
        var rel = rawPath.trim()
        if (rel.startsWith(PREVIEW_PATH_PREFIX)) rel = rel.removePrefix(PREVIEW_PATH_PREFIX)
        rel = rel.trimStart('/')
        if (rel.isBlank()) rel = "index.html"
        val decoded = if (PERCENT_ESCAPE_RE.containsMatchIn(rel)) {
            runCatching { URLDecoder.decode(rel.replace("+", "%2B"), Charsets.UTF_8.name()) }
                .getOrNull() ?: return null
        } else {
            rel
        }
        if (decoded.contains('\u0000')) return null
        val normalizedRaw = decoded.replace('\\', '/').trimStart('/')
        if (normalizedRaw.isBlank()) return null
        val rawSegments = normalizedRaw.split('/')
        if (rawSegments.any { it == ".." }) return null
        val normalized = rawSegments.filter { it.isNotEmpty() && it != "." }.joinToString("/")
        if (normalized.isBlank()) return null
        val candidate = runCatching { File(rootCanonical, normalized).canonicalFile }.getOrNull() ?: return null
        val rootPrefix = rootCanonical.path.trimEnd(File.separatorChar) + File.separatorChar
        if (!candidate.path.startsWith(rootPrefix)) return null
        if (!candidate.isFile) return null
        return candidate
    }

    fun mimeTypeForFile(file: File): String {
        val ext = DeliverableDetectionLogic.extensionOf(file.name)
        return when (ext.lowercase(Locale.US)) {
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "js", "mjs" -> "application/javascript"
            "svg" -> "image/svg+xml"
            "json" -> "application/json"
            "ico" -> "image/x-icon"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "wasm" -> "application/wasm"
            else -> DeliverableDetectionLogic.mimeTypeForExtension(ext)
        }
    }

    fun snapshotCacheKey(hostPath: String, lastModifiedMs: Long, lengthBytes: Long): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$hostPath|$lastModifiedMs|$lengthBytes".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte ->
            (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
        }.take(40)
    }

    fun snapshotCacheDir(cacheDir: File): File = File(cacheDir, SNAPSHOT_DIR_NAME)

    fun snapshotCacheFile(
        cacheDir: File,
        hostPath: String,
        lastModifiedMs: Long,
        lengthBytes: Long
    ): File = File(
        snapshotCacheDir(cacheDir),
        "${snapshotCacheKey(hostPath, lastModifiedMs, lengthBytes)}.png"
    )
}
