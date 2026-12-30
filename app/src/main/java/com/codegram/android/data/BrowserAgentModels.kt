package com.codegram.android.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Persisted and live models for CodeGram's inline Live Browser Agent.
 */
enum class BrowserAgentStatus(val wire: String, val label: String) {
    IDLE("idle", "Idle"),
    RUNNING("running", "Live"),
    WAITING_APPROVAL("waiting_approval", "Approval"),
    PAUSED_TAKEOVER("paused_takeover", "Take Over"),
    COMPLETED("completed", "Done"),
    STOPPED("stopped", "Stopped"),
    ERROR("error", "Error");

    companion object {
        fun fromWire(raw: String?): BrowserAgentStatus =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: IDLE
    }
}

data class BrowserStepRecord(
    val id: String,
    val action: String,
    val summary: String,
    val url: String = "",
    val status: String = "ok", // "ok" | "running" | "blocked" | "denied" | "error"
    val timestampMs: Long = System.currentTimeMillis()
)

data class BrowserSourceItem(
    val title: String,
    val url: String,
    val readAtMs: Long = System.currentTimeMillis()
)

data class BrowserApprovalRequest(
    val requestId: String,
    val action: String,
    val category: String, // "payment" | "password" | "delete" | "account" | "confirm"
    val reason: String,
    val targetLabel: String,
    val url: String,
    val expiresAtMs: Long
)

data class BrowserTurnTrace(
    val status: BrowserAgentStatus = BrowserAgentStatus.IDLE,
    val currentAction: String = "",
    val currentUrl: String = "",
    val currentTitle: String = "",
    val stepCount: Int = 0,
    val maxSteps: Int = BrowserSecurityPolicy.MAX_STEPS_PER_TURN,
    val startedAtMs: Long = 0L,
    val elapsedMs: Long = 0L,
    val steps: List<BrowserStepRecord> = emptyList(),
    val sources: List<BrowserSourceItem> = emptyList(),
    val summary: String = "",
    val oauthBlockedNotice: String = "",
    val errorMessage: String = ""
) {
    val domain: String
        get() = BrowserSecurityPolicy.extractDisplayDomain(currentUrl)

    fun toJsonString(): String {
        val obj = JSONObject()
            .put("status", status.wire)
            .put("current_action", BrowserSecurityPolicy.redactSecrets(currentAction))
            .put("current_url", BrowserSecurityPolicy.redactSecrets(currentUrl))
            .put("current_title", BrowserSecurityPolicy.redactSecrets(currentTitle))
            .put("step_count", stepCount)
            .put("max_steps", maxSteps)
            .put("started_at_ms", startedAtMs)
            .put("elapsed_ms", elapsedMs)
            .put("summary", BrowserSecurityPolicy.redactSecrets(summary))
            .put("oauth_notice", BrowserSecurityPolicy.redactSecrets(oauthBlockedNotice))
            .put("error_message", BrowserSecurityPolicy.redactSecrets(errorMessage))
        val stepsArr = JSONArray()
        steps.takeLast(BrowserSecurityPolicy.MAX_STEPS_PER_TURN + 10).forEach { s ->
            stepsArr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("action", s.action)
                    .put("summary", BrowserSecurityPolicy.redactSecrets(s.summary))
                    .put("url", BrowserSecurityPolicy.redactSecrets(s.url))
                    .put("status", s.status)
                    .put("ts", s.timestampMs)
            )
        }
        obj.put("steps", stepsArr)
        val sourcesArr = JSONArray()
        sources.take(20).forEach { src ->
            sourcesArr.put(
                JSONObject()
                    .put("title", BrowserSecurityPolicy.redactSecrets(src.title))
                    .put("url", BrowserSecurityPolicy.redactSecrets(src.url))
                    .put("ts", src.readAtMs)
            )
        }
        obj.put("sources", sourcesArr)
        return obj.toString()
    }

    companion object {
        fun fromJsonString(raw: String?): BrowserTurnTrace? {
            val clean = raw?.trim().orEmpty()
            if (clean.isEmpty()) return null
            return runCatching {
                val obj = JSONObject(clean)
                val steps = mutableListOf<BrowserStepRecord>()
                val stepsArr = obj.optJSONArray("steps")
                if (stepsArr != null) {
                    for (i in 0 until stepsArr.length()) {
                        val s = stepsArr.optJSONObject(i) ?: continue
                        steps.add(
                            BrowserStepRecord(
                                id = s.optString("id", "s$i"),
                                action = s.optString("action", ""),
                                summary = s.optString("summary", ""),
                                url = s.optString("url", ""),
                                status = s.optString("status", "ok"),
                                timestampMs = s.optLong("ts", 0L)
                            )
                        )
                    }
                }
                val sources = mutableListOf<BrowserSourceItem>()
                val srcArr = obj.optJSONArray("sources")
                if (srcArr != null) {
                    for (i in 0 until srcArr.length()) {
                        val s = srcArr.optJSONObject(i) ?: continue
                        val url = s.optString("url", "").trim()
                        if (url.isNotBlank() && BrowserSecurityPolicy.validateUrl(url).allowed) {
                            sources.add(
                                BrowserSourceItem(
                                    title = s.optString("title", url),
                                    url = url,
                                    readAtMs = s.optLong("ts", 0L)
                                )
                            )
                        }
                    }
                }
                val rawStatus = BrowserAgentStatus.fromWire(obj.optString("status"))
                // Restored traces from disk must never pretend to still be actively running.
                val settledStatus = when (rawStatus) {
                    BrowserAgentStatus.RUNNING,
                    BrowserAgentStatus.WAITING_APPROVAL,
                    BrowserAgentStatus.PAUSED_TAKEOVER -> BrowserAgentStatus.STOPPED
                    else -> rawStatus
                }
                BrowserTurnTrace(
                    status = settledStatus,
                    currentAction = obj.optString("current_action", ""),
                    currentUrl = obj.optString("current_url", ""),
                    currentTitle = obj.optString("current_title", ""),
                    stepCount = obj.optInt("step_count", steps.size),
                    maxSteps = obj.optInt("max_steps", BrowserSecurityPolicy.MAX_STEPS_PER_TURN),
                    startedAtMs = obj.optLong("started_at_ms", 0L),
                    elapsedMs = obj.optLong("elapsed_ms", 0L),
                    steps = steps,
                    sources = sources,
                    summary = obj.optString("summary", ""),
                    oauthBlockedNotice = obj.optString("oauth_notice", ""),
                    errorMessage = obj.optString("error_message", "")
                )
            }.getOrNull()
        }
    }
}

data class BrowserSearchResult(
    val title: String,
    val url: String,
    val snippet: String
)

enum class BrowserSearchEngine(val id: String, val label: String) {
    DUCKDUCKGO("ddg", "DuckDuckGo"),
    BRAVE("brave", "Brave Search"),
    STARTPAGE("startpage", "Startpage");

    fun buildSearchUrl(query: String): String {
        val encoded = java.net.URLEncoder.encode(query.trim(), Charsets.UTF_8.name())
        return when (this) {
            DUCKDUCKGO -> "https://html.duckduckgo.com/html/?q=$encoded"
            BRAVE -> "https://search.brave.com/search?q=$encoded&source=web"
            STARTPAGE -> "https://www.startpage.com/sp/search?query=$encoded"
        }
    }
}
