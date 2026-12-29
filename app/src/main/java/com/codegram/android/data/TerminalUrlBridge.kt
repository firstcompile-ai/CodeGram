package com.codegram.android.data

import java.net.URI

/**
 * Pure parsing/validation contract for the guest-to-Android URL bridge.
 *
 * `termux-open-url` writes an atomic request file into the shared PRoot `/tmp`
 * spool (zero network ports) and/or emits OSC 777 on interactive PTYs. Both
 * paths funnel through [normalizeHttpUrl] so only well-formed `http`/`https`
 * URLs are ever passed to Android's `ACTION_VIEW` intent.
 */
object TerminalUrlBridge {
    const val SPOOL_DIR_NAME = "codegram-open-url"
    const val RELATIVE_SPOOL_PATH = "tmp/codegram-open-url"
    private const val MAX_URL_LENGTH = 4096

    fun normalizeHttpUrl(raw: String?): String? {
        val candidate = raw?.trim().orEmpty()
        if (candidate.isEmpty() || candidate.length > MAX_URL_LENGTH) return null
        if (candidate.any { it.code <= 0x20 || it.code == 0x7F }) return null
        val lower = candidate.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank() && uri.rawAuthority.isNullOrBlank()) return null
        return candidate
    }

    fun extractFromBridgeFile(content: String?): String? {
        if (content == null) return null
        for (line in content.lineSequence()) {
            val normalized = normalizeHttpUrl(line)
            if (normalized != null) return normalized
        }
        return null
    }

    fun parseOscOpenUrlPayload(payload: String?): String? = normalizeHttpUrl(payload)
}
