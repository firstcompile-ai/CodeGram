package com.codegram.android.data

import org.json.JSONObject
import java.security.SecureRandom

/**
 * Shared IPC wire protocol between `codegram_browser_mcp.py` (inside PRoot) and
 * `BrowserBridgeServer` (Android host). Zero TCP/HTTP ports — uses abstract Unix
 * domain socket with peer UID + session token verification, with atomic file-queue
 * fallback under `/run/codegram/browser/<sessionId>/`.
 */
object BrowserBridgeProtocol {
    const val HOST_BROWSER_DIR_NAME = "browser"
    const val REQ_DIR_NAME = "req"
    const val RES_DIR_NAME = "res"
    const val GUEST_BROWSER_ROOT = "/run/codegram/browser"
    const val MAX_FRAME_BYTES = 2 * 1024 * 1024 // 2 MB cap (screenshots fit comfortably)
    const val MAX_SPOOL_FILE_BYTES = 256 * 1024

    val SUPPORTED_ACTIONS: Set<String> = setOf(
        "search",
        "open",
        "read_text",
        "click",
        "type",
        "select",
        "scroll",
        "screenshot",
        "back",
        "status"
    )

    data class Request(
        val id: String,
        val sessionId: String,
        val token: String,
        val action: String,
        val params: JSONObject
    )

    data class Response(
        val id: String,
        val ok: Boolean,
        val data: JSONObject = JSONObject(),
        val errorCode: String = "",
        val errorMessage: String = ""
    ) {
        fun toJsonLine(): String {
            val obj = JSONObject()
                .put("id", id)
                .put("ok", ok)
            if (ok) {
                obj.put("data", data)
            } else {
                obj.put(
                    "error",
                    JSONObject()
                        .put("code", errorCode.ifBlank { "browser_error" })
                        .put("message", BrowserSecurityPolicy.redactSecrets(errorMessage).ifBlank { "Browser action failed" })
                )
            }
            return obj.toString()
        }
    }

    fun generateSessionToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun generateSocketName(sessionToken: String): String =
        "codegram_browser_${sessionToken.take(16)}"

    fun isSafeId(raw: String?): Boolean {
        val clean = raw?.trim().orEmpty()
        return clean.isNotEmpty() && clean.length <= 96 && clean.all {
            it.isLetterOrDigit() || it == '_' || it == '-'
        }
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length || a.isEmpty()) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }

    fun parseRequest(
        rawJson: String,
        expectedToken: String,
        expectedSessionId: String
    ): Pair<Request?, Response?> {
        if (rawJson.toByteArray(Charsets.UTF_8).size > MAX_FRAME_BYTES) {
            return null to Response("", false, errorCode = "frame_too_large", errorMessage = "Request exceeded 2 MB limit")
        }
        val obj = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return null to Response("", false, errorCode = "invalid_json", errorMessage = "Malformed JSON request")
        val id = obj.optString("id", "").trim()
        if (!isSafeId(id)) {
            return null to Response(id.take(40), false, errorCode = "invalid_id", errorMessage = "Missing or invalid request id")
        }
        val token = obj.optString("token", "")
        if (!constantTimeEquals(token, expectedToken)) {
            return null to Response(id, false, errorCode = "unauthorized", errorMessage = "Invalid browser session token")
        }
        val sessionId = obj.optString("session_id", "").trim()
        if (!isSafeId(sessionId) || sessionId != expectedSessionId) {
            return null to Response(id, false, errorCode = "wrong_session", errorMessage = "Browser session mismatch")
        }
        val action = obj.optString("action", "").trim().lowercase()
        if (action !in SUPPORTED_ACTIONS) {
            return null to Response(id, false, errorCode = "unsupported_action", errorMessage = "Unsupported browser tool: $action")
        }
        val params = obj.optJSONObject("params") ?: JSONObject()
        return Request(id = id, sessionId = sessionId, token = token, action = action, params = params) to null
    }
}
