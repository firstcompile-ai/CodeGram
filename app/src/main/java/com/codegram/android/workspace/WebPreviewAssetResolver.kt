package com.codegram.android.workspace

import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

/**
 * Pure JVM-testable zero-port asset resolver for [com.codegram.android.ui.workspace.WebPreviewScreen].
 *
 * Maps PRoot guest paths (`/root/workspace/...`, `/workspace/...`, `/root/...`, `/sdcard/...`)
 * onto real host filesystem directories, serves built SPA/Vite `dist/` bundles over the synthetic
 * HTTPS origin `https://preview.codegram.local/` (never `file://` and zero localhost HTTP ports),
 * enforces strict canonical path-traversal guards, and returns ES-module-safe MIME types.
 */
object WebPreviewAssetResolver {
    const val SYNTHETIC_HOST = "preview.codegram.local"
    const val SYNTHETIC_ORIGIN = "https://$SYNTHETIC_HOST"
    private val PERCENT_ESCAPE_RE = Regex("%[0-9A-Fa-f]{2}")

    /**
     * Normalizes a raw guest path (supports `/workspace/...` alias for `/root/workspace/...`).
     * Returns null when empty, contains NUL bytes, or contains traversal segments.
     */
    fun normalizeGuestPath(rawGuestPath: String): String? {
        val cleaned = rawGuestPath.trim()
            .removePrefix("file://")
            .substringBefore('?')
            .substringBefore('#')
            .replace('\\', '/')
        if (cleaned.isEmpty() || cleaned.contains('\u0000')) return null
        val decoded = decodePercentSafely(cleaned) ?: return null
        if (decoded.contains('\u0000')) return null
        val normalizedSlashes = decoded.replace('\\', '/')
        val segments = normalizedSlashes.split('/')
        if (segments.any { it == ".." }) return null
        val joined = segments.filter { it.isNotEmpty() && it != "." }.joinToString("/")
        if (joined.isEmpty()) return null
        val absolute = "/$joined"
        return when {
            absolute == "/workspace" -> "/root/workspace"
            absolute.startsWith("/workspace/") -> "/root/workspace/${absolute.removePrefix("/workspace/")}"
            else -> absolute
        }
    }

    /**
     * Translates a PRoot guest path into a real canonical host [File] strictly confined inside
     * the corresponding allowed root (`workspaceDir`, `rootfsDir`, or `sdcardRealDir`).
     * Returns null on traversal, symlink escape, or invalid path.
     */
    fun resolveGuestPathToHostFile(
        rawGuestPath: String,
        workspaceDir: File,
        rootfsDir: File,
        sdcardRealDir: File? = null
    ): File? {
        val guest = normalizeGuestPath(rawGuestPath) ?: return null
        val (allowedRoot, relPath) = when {
            guest == "/root/workspace" -> workspaceDir to ""
            guest.startsWith("/root/workspace/") -> workspaceDir to guest.removePrefix("/root/workspace/")
            guest == "/sdcard" -> (sdcardRealDir ?: File(rootfsDir, "sdcard")) to ""
            guest.startsWith("/sdcard/") -> {
                val rel = guest.removePrefix("/sdcard/")
                val realRoot = sdcardRealDir
                if (realRoot != null && File(realRoot, rel).exists()) {
                    realRoot to rel
                } else {
                    File(rootfsDir, "sdcard") to rel
                }
            }
            guest.startsWith("/") -> rootfsDir to guest.removePrefix("/")
            else -> return null
        }

        val rootCanonical = runCatching { allowedRoot.canonicalFile }.getOrNull() ?: return null
        if (relPath.isEmpty()) return rootCanonical
        val target = runCatching { File(rootCanonical, relPath).canonicalFile }.getOrNull() ?: return null
        val rootPrefix = rootCanonical.path.trimEnd(File.separatorChar) + File.separatorChar
        if (target.path != rootCanonical.path && !target.path.startsWith(rootPrefix)) {
            return null
        }
        return target
    }

    /**
     * Returns the synthetic HTTPS entry URL for the selected preview HTML file.
     * Standard `index.html` loads at `https://preview.codegram.local/` so root-relative
     * `/assets/...` and `./assets/...` both resolve cleanly inside `dist/` or project root.
     */
    fun buildEntryUrl(entryFileName: String): String {
        val cleanName = entryFileName.trim().trimStart('/')
        if (cleanName.isEmpty() || cleanName.equals("index.html", ignoreCase = true)) {
            return "$SYNTHETIC_ORIGIN/"
        }
        val encoded = runCatching { URLEncoder.encode(cleanName, Charsets.UTF_8.name()) }
            .getOrDefault(cleanName)
            .replace("+", "%20")
        return "$SYNTHETIC_ORIGIN/$encoded"
    }

    /**
     * Returns true when [rawUrl] targets our synthetic HTTPS preview origin.
     */
    fun isSyntheticPreviewUrl(rawUrl: String): Boolean {
        return runCatching {
            val uri = URI(rawUrl.trim())
            uri.scheme.equals("https", ignoreCase = true) &&
                uri.host.equals(SYNTHETIC_HOST, ignoreCase = true) &&
                uri.port == -1
        }.getOrDefault(false)
    }

    sealed interface AssetLookupResult {
        data class Found(val file: File, val mimeType: String, val charset: String?) : AssetLookupResult
        data class NotFound(val requestPath: String) : AssetLookupResult
        data object IgnoreExternal : AssetLookupResult
    }

    /**
     * Resolves a WebView `shouldInterceptRequest` URL against [projectRootDir]:
     * - External origins return [AssetLookupResult.IgnoreExternal].
     * - `/` maps to [entryFileName] (or `index.html`).
     * - `/assets/app.js`, `./assets/app.js`, CSS, SVG, fonts, WASM, images resolve strictly inside [projectRootDir].
     * - Extensionless SPA routes (e.g. `/dashboard`, `/items/42`) fall back to [entryFileName] / `index.html`.
     * - Missing extensioned assets (e.g. `/assets/missing.js`) return [AssetLookupResult.NotFound].
     */
    fun resolveInterceptedRequest(
        projectRootDir: File,
        entryFileName: String,
        rawRequestUrl: String
    ): AssetLookupResult {
        val uri = runCatching { URI(rawRequestUrl.trim()) }.getOrNull() ?: return AssetLookupResult.IgnoreExternal
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !uri.host.equals(SYNTHETIC_HOST, ignoreCase = true) ||
            uri.port != -1
        ) {
            return AssetLookupResult.IgnoreExternal
        }

        val rawPath = uri.rawPath.orEmpty()
        val decoded = decodePercentSafely(rawPath) ?: return AssetLookupResult.NotFound(rawPath)
        if (decoded.contains('\u0000')) return AssetLookupResult.NotFound(rawPath)

        val normalizedSlashes = decoded.replace('\\', '/')
        val rawSegments = normalizedSlashes.split('/')
        if (rawSegments.any { it == ".." }) return AssetLookupResult.NotFound(rawPath)

        val cleanSegments = rawSegments.filter { it.isNotEmpty() && it != "." }
        val rootCanonical = runCatching { projectRootDir.canonicalFile }.getOrNull()
            ?: return AssetLookupResult.NotFound(rawPath)
        if (!rootCanonical.isDirectory) return AssetLookupResult.NotFound(rawPath)
        val rootPrefix = rootCanonical.path.trimEnd(File.separatorChar) + File.separatorChar

        val defaultEntry = entryFileName.trim().ifBlank { "index.html" }

        fun safeFile(rel: String): File? {
            val candidate = runCatching { File(rootCanonical, rel).canonicalFile }.getOrNull() ?: return null
            if (!candidate.path.startsWith(rootPrefix)) return null
            return candidate.takeIf { it.isFile }
        }

        val resolved: File? = if (cleanSegments.isEmpty()) {
            safeFile(defaultEntry) ?: safeFile("index.html")
        } else {
            val joined = cleanSegments.joinToString("/")
            val direct = safeFile(joined)
            if (direct != null) {
                direct
            } else {
                val dirIndex = safeFile("$joined/index.html")
                if (dirIndex != null) {
                    dirIndex
                } else {
                    val last = cleanSegments.last()
                    val hasExtension = last.contains('.') && !last.startsWith('.') && !last.endsWith('.')
                    if (!hasExtension) {
                        // SPA client-side route fallback (e.g. /dashboard, /users/42)
                        safeFile(defaultEntry) ?: safeFile("index.html")
                    } else {
                        null
                    }
                }
            }
        }

        if (resolved == null) {
            return AssetLookupResult.NotFound(if (cleanSegments.isEmpty()) "/" else "/${cleanSegments.joinToString("/")}")
        }
        val mime = mimeTypeForPath(resolved.name)
        return AssetLookupResult.Found(
            file = resolved,
            mimeType = mime,
            charset = charsetForMime(mime)
        )
    }

    /**
     * Maps file extensions to browser-strict MIME types.
     * Notably maps `.js`/`.mjs`/`.cjs` to `text/javascript` so `<script type="module">` works cleanly.
     */
    fun mimeTypeForPath(pathOrName: String): String {
        val fileName = pathOrName.substringAfterLast('/').substringAfterLast('\\')
        val ext = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase(Locale.US)
        return when (ext) {
            "html", "htm" -> "text/html"
            "js", "mjs", "cjs" -> "text/javascript"
            "css" -> "text/css"
            "json", "map" -> "application/json"
            "webmanifest" -> "application/manifest+json"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "ico" -> "image/x-icon"
            "avif" -> "image/avif"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "wasm" -> "application/wasm"
            "xml" -> "application/xml"
            "txt", "md", "csv" -> "text/plain"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            else -> "application/octet-stream"
        }
    }

    fun charsetForMime(mimeType: String): String? {
        val lower = mimeType.lowercase(Locale.US)
        return if (lower.startsWith("text/") ||
            lower == "application/json" ||
            lower == "image/svg+xml" ||
            lower == "application/xml" ||
            lower == "application/manifest+json"
        ) {
            "UTF-8"
        } else {
            null
        }
    }

    fun responseHeaders(): Map<String, String> = mapOf(
        "Access-Control-Allow-Origin" to "*",
        "Cache-Control" to "no-store",
        "X-Content-Type-Options" to "nosniff"
    )

    private fun decodePercentSafely(raw: String): String? {
        if (!PERCENT_ESCAPE_RE.containsMatchIn(raw)) return raw
        return runCatching {
            URLDecoder.decode(raw.replace("+", "%2B"), Charsets.UTF_8.name())
        }.getOrNull()
    }
}
