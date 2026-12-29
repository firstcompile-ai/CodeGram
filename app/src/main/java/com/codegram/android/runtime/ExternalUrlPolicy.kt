package com.codegram.android.runtime

import org.json.JSONObject
import java.net.URI
import java.util.Locale

/**
 * Strict URL gate for every external browser launch and guest CLI bridge request.
 * Only absolute http:// and https:// URLs with a real host are accepted; file://,
 * content://, javascript:, intent://, and control-character payloads are rejected.
 */
object ExternalUrlPolicy {
    const val MAX_URL_LENGTH = 8192

    fun sanitize(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > MAX_URL_LENGTH) return null
        for (ch in trimmed) {
            if (ch.code < 0x20 || ch.code == 0x7F) return null
        }
        if (trimmed.contains('\\')) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.isAbsolute != true) return null
        if (uri.host.isNullOrBlank()) return null
        if (uri.rawUserInfo != null) return null
        return trimmed
    }

    fun isAllowed(raw: String?): Boolean = sanitize(raw) != null

    fun host(raw: String?): String? =
        sanitize(raw)?.let { safe ->
            runCatching { URI(safe).host }.getOrNull()?.lowercase(Locale.US)
        }
}

/**
 * Suppresses duplicate rapid auto-opens for the same URL within one auth attempt
 * (for example when both a CLI's browser helper and the PTY parser see the link).
 * Manual "Open Browser" actions bypass this gate and always reopen the link.
 */
class AutoOpenUrlDebouncer(
    private val windowMs: Long = DEFAULT_WINDOW_MS
) {
    private var lastUrl: String? = null
    private var lastAttemptId: String? = null
    private var lastAtMs: Long = Long.MIN_VALUE

    @Synchronized
    fun shouldAutoOpen(url: String, attemptId: String?, nowMs: Long): Boolean {
        val sameAttempt = attemptId == lastAttemptId
        val sameUrl = url == lastUrl
        val withinWindow = lastAtMs != Long.MIN_VALUE &&
            nowMs >= lastAtMs &&
            (nowMs - lastAtMs) < windowMs
        if (sameAttempt && sameUrl && withinWindow) return false
        lastUrl = url
        lastAttemptId = attemptId
        lastAtMs = nowMs
        return true
    }

    @Synchronized
    fun reset() {
        lastUrl = null
        lastAttemptId = null
        lastAtMs = Long.MIN_VALUE
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 3000L
    }
}

data class BridgeUrlRequest(
    val url: String,
    val attemptId: String? = null,
    val timestampMs: Long = 0L,
    val pid: Long = 0L
)

/**
 * Shared protocol constants + parser for the zero-port file bridge mounted at
 * /run/codegram inside PRoot. Guest helpers atomically rename JSON files into
 * /run/codegram/urls; the Application-scoped watcher consumes and deletes them.
 */
object CliBridgeProtocol {
    const val HOST_BRIDGE_DIR_NAME = "cli_bridge"
    const val HOST_URL_SPOOL_DIR_NAME = "urls"
    const val GUEST_BRIDGE_DIR = "/run/codegram"
    const val GUEST_URL_SPOOL_DIR = "/run/codegram/urls"
    const val TYPE_OPEN_URL = "open_url"
    const val MAX_SPOOL_FILE_BYTES = 16_384L
    const val MAX_FILES_PER_SCAN = 50

    private val ATTEMPT_ID_RE = Regex("^[A-Za-z0-9._-]{1,64}$")

    fun parseUrlRequest(jsonText: String): BridgeUrlRequest? {
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        if (obj.optString("type") != TYPE_OPEN_URL) return null
        val url = ExternalUrlPolicy.sanitize(obj.optString("url")) ?: return null
        val attemptId = obj.optString("attempt_id")
            .trim()
            .takeIf { ATTEMPT_ID_RE.matches(it) }
        val ts = obj.optLong("ts", 0L).coerceAtLeast(0L)
        val pid = obj.optLong("pid", 0L).coerceAtLeast(0L)
        return BridgeUrlRequest(
            url = url,
            attemptId = attemptId,
            timestampMs = ts,
            pid = pid
        )
    }
}
