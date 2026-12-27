package com.codegram.android.data

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class BuildMilestone(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val timestampMs: Long = System.currentTimeMillis()
)

object BuildMilestoneJson {
    fun encode(items: List<BuildMilestone>): String {
        if (items.isEmpty()) return "[]"
        val arr = JSONArray()
        for (m in items) {
            arr.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("text", m.text)
                    put("timestamp_ms", m.timestampMs)
                }
            )
        }
        return arr.toString()
    }

    fun decode(json: String?): List<BuildMilestone> {
        if (json.isNullOrBlank() || json == "[]") return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            List(arr.length()) { idx ->
                val o = arr.getJSONObject(idx)
                BuildMilestone(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                    text = o.optString("text", ""),
                    timestampMs = o.optLong("timestamp_ms", 0L)
                )
            }.filter { it.text.isNotBlank() }
        }.getOrDefault(emptyList())
    }
}

/**
 * Pure JVM-testable tracker keeping ONE live updating plain-text engineering milestone
 * block per assistant turn (zero chat spam) and auto-collapsing on CI success.
 */
object BuildMilestoneTracker {
    private val MD_LINK_RE = Regex("""\[([^\]]+)\]\([^)]+\)""")
    private val CHECKPOINT_LINE_RE = Regex(
        "(?i)(?:\\d+/\\d+\\s+(?:unit\\s+)?tests?|assembleDebug|pushed\\s+[0-9a-f]{7,40}|waiting\\s+for\\s+github\\s+actions|ci\\s+run\\s+\\d+|auto-fixing\\s+ci|workflow\\s+.*(?:passed|failed|green))"
    )

    fun toPlainText(raw: String): String {
        return raw
            .replace(MD_LINK_RE, "$1")
            .replace(Regex("[`*_~]+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(360)
    }

    fun appendUnique(
        existing: List<BuildMilestone>,
        rawText: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<BuildMilestone> {
        val clean = toPlainText(rawText)
        if (clean.isEmpty()) return existing
        if (existing.lastOrNull()?.text.equals(clean, ignoreCase = true)) {
            return existing
        }
        return existing + BuildMilestone(
            id = UUID.randomUUID().toString(),
            text = clean,
            timestampMs = nowMs
        )
    }

    fun extractCheckpointText(raw: String): String? {
        val clean = toPlainText(raw)
        if (clean.length < 12) return null
        return if (CHECKPOINT_LINE_RE.containsMatchIn(clean)) clean else null
    }

    fun shouldAutoCollapse(isStreaming: Boolean, isBackgroundBuildActive: Boolean): Boolean =
        !isStreaming && !isBackgroundBuildActive

    fun collapsedHeaderLabel(count: Int): String =
        "Build updates \u00b7 $count ${if (count == 1) "step" else "steps"}"
}
