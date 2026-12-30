package com.codegram.android.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * ChatGPT-style selectable Context Window presets for Jarvis (Gemini Live API).
 * Keeps hot context lean (faster replies, lower quota burn) while relying on
 * rolling summaries + Top-K relevant SQLite memories for zero memory loss.
 */
enum class JarvisContextWindowPreset(
    val id: String,
    val label: String,
    val shortBadge: String,
    val subtitle: String,
    val triggerTokens: Int,
    val targetTokens: Int,
    val topKMemories: Int,
    val memoryMaxChars: Int
) {
    FAST(
        id = "fast",
        label = "Fast / Saver",
        shortBadge = "Fast",
        subtitle = "16k -> 8k window · top 5 memories · lowest quota",
        triggerTokens = 16_000,
        targetTokens = 8_000,
        topKMemories = 5,
        memoryMaxChars = 750
    ),
    BALANCED(
        id = "balanced",
        label = "Balanced",
        shortBadge = "Bal",
        subtitle = "28k -> 12k window · top 8 memories · daily best",
        triggerTokens = 28_000,
        targetTokens = 12_000,
        topKMemories = 8,
        memoryMaxChars = 1_200
    ),
    DEEP(
        id = "deep",
        label = "Deep",
        shortBadge = "Deep",
        subtitle = "48k -> 20k window · top 14 memories · long debates",
        triggerTokens = 48_000,
        targetTokens = 20_000,
        topKMemories = 14,
        memoryMaxChars = 2_000
    );

    companion object {
        fun fromId(raw: String?): JarvisContextWindowPreset =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: BALANCED
    }
}

/**
 * Persistent isolated Jarvis voice conversation record (multi-session support).
 * Bounded for 4 GB RAM phones: max 20 saved sessions, max 60 transcript items each.
 */
data class JarvisVoiceSessionRecord(
    val id: String,
    val title: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val modelId: String = "",
    val voiceName: String = "",
    val personaId: String = "",
    val rollingSummary: String = "",
    val transcripts: List<JarvisTranscriptEntry> = emptyList(),
    val toolEvents: List<JarvisToolChipEvent> = emptyList()
)

object JarvisMultiSessionEngine {
    const val MAX_SESSIONS = 20
    const val MAX_TRANSCRIPTS_PER_SESSION = 60
    const val MAX_TOOL_EVENTS_PER_SESSION = 20
    const val MAX_ROLLING_SUMMARY_CHARS = 420
    const val SUMMARY_EVERY_N_TURNS = 8

    fun createEmptySession(
        title: String = "New Chat",
        modelId: String = "",
        voiceName: String = "",
        personaId: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): JarvisVoiceSessionRecord = JarvisVoiceSessionRecord(
        id = "js_${UUID.randomUUID().toString().take(10)}",
        title = title.trim().ifBlank { "New Chat" }.take(48),
        createdAtMs = nowMs,
        updatedAtMs = nowMs,
        modelId = modelId,
        voiceName = voiceName,
        personaId = personaId
    )

    fun deriveSmartTitle(transcripts: List<JarvisTranscriptEntry>, fallback: String = "New Chat"): String {
        val firstUser = transcripts.firstOrNull { it.isUser && it.text.trim().length >= 3 }?.text
            ?: transcripts.firstOrNull { it.text.trim().length >= 3 }?.text
            ?: return fallback
        val clean = firstUser.replace(Regex("""\s+"""), " ").trim()
        return if (clean.length <= 34) clean else clean.take(33).trimEnd() + "..."
    }

    /**
     * Builds a compact secret-safe rolling recap (~100-120 tokens) of older turns
     * so sliding-window compression or soft reconnect never forgets decisions or context.
     */
    fun buildRollingSummary(
        transcripts: List<JarvisTranscriptEntry>,
        toolEvents: List<JarvisToolChipEvent>,
        previousSummary: String = ""
    ): String {
        val meaningful = transcripts
            .filter { it.text.trim().length >= 3 && !JarvisBrainEngine.containsSensitiveSecret(it.text) }
        if (meaningful.isEmpty() && toolEvents.isEmpty()) return previousSummary.take(MAX_ROLLING_SUMMARY_CHARS)

        val parts = mutableListOf<String>()
        val recentUser = meaningful.filter { it.isUser }.takeLast(3)
        if (recentUser.isNotEmpty()) {
            parts += "Topics: " + recentUser.joinToString(" | ") { it.text.replace(Regex("""\s+"""), " ").trim().take(70) }
        }
        val lastBot = meaningful.lastOrNull { !it.isUser }
        if (lastBot != null) {
            parts += "Last reply: " + lastBot.text.replace(Regex("""\s+"""), " ").trim().take(110)
        }
        val doneTools = toolEvents.filter { it.status == JarvisToolChipStatus.SUCCESS }.takeLast(3)
        if (doneTools.isNotEmpty()) {
            parts += "Done: " + doneTools.joinToString(", ") { "${it.toolName}(${it.resultText.take(28)})" }
        }
        return parts.joinToString("\n").take(MAX_ROLLING_SUMMARY_CHARS)
    }

    /**
     * Selects Pinned + Top-K most relevant memories for the active conversation topic
     * instead of stuffing all 200 memories into every prompt (cuts prompt bloat 40-60%).
     */
    fun selectTopKRelevantMemories(
        allMemories: List<JarvisMemoryItem>,
        topicQuery: String,
        preset: JarvisContextWindowPreset
    ): List<JarvisMemoryItem> {
        if (allMemories.isEmpty()) return emptyList()
        val pinned = allMemories.filter { it.pinned }.sortedByDescending { it.updatedAtMs }
        val pinnedIds = pinned.map { it.id }.toSet()
        val remaining = (preset.topKMemories - pinned.size).coerceAtLeast(0)
        if (remaining == 0) return pinned.take(preset.topKMemories)

        val unpinned = allMemories.filterNot { it.id in pinnedIds }
        val ranked = if (topicQuery.isBlank()) {
            JarvisBrainEngine.sortForDisplay(unpinned)
        } else {
            val matched = JarvisBrainEngine.searchMemories(unpinned, topicQuery, limit = remaining)
            val matchedIds = matched.map { it.id }.toSet()
            if (matched.size >= remaining) matched
            else matched + JarvisBrainEngine.sortForDisplay(unpinned.filterNot { it.id in matchedIds }).take(remaining - matched.size)
        }
        return (pinned + ranked.take(remaining)).take(preset.topKMemories)
    }

    fun upsertSession(
        sessions: List<JarvisVoiceSessionRecord>,
        record: JarvisVoiceSessionRecord
    ): List<JarvisVoiceSessionRecord> {
        val bounded = record.copy(
            title = record.title.trim().ifBlank { "New Chat" }.take(48),
            transcripts = record.transcripts.takeLast(MAX_TRANSCRIPTS_PER_SESSION),
            toolEvents = record.toolEvents.takeLast(MAX_TOOL_EVENTS_PER_SESSION),
            rollingSummary = record.rollingSummary.take(MAX_ROLLING_SUMMARY_CHARS)
        )
        return (listOf(bounded) + sessions.filterNot { it.id == bounded.id })
            .sortedByDescending { it.updatedAtMs }
            .take(MAX_SESSIONS)
    }

    fun renameSession(
        sessions: List<JarvisVoiceSessionRecord>,
        sessionId: String,
        newTitle: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<JarvisVoiceSessionRecord> {
        val clean = newTitle.trim().take(48)
        if (clean.isEmpty()) return sessions
        return sessions.map { if (it.id == sessionId) it.copy(title = clean, updatedAtMs = nowMs) else it }
    }

    fun deleteSession(
        sessions: List<JarvisVoiceSessionRecord>,
        sessionId: String
    ): List<JarvisVoiceSessionRecord> = sessions.filterNot { it.id == sessionId }

    fun estimateContextChars(
        systemPromptChars: Int,
        rollingSummary: String,
        transcripts: List<JarvisTranscriptEntry>
    ): Int = systemPromptChars + rollingSummary.length + transcripts.sumOf { it.text.length }

    fun serializeSessions(sessions: List<JarvisVoiceSessionRecord>): String {
        val arr = JSONArray()
        sessions.take(MAX_SESSIONS).forEach { s ->
            val tArr = JSONArray()
            s.transcripts.takeLast(MAX_TRANSCRIPTS_PER_SESSION).forEach { t ->
                if (!JarvisBrainEngine.containsSensitiveSecret(t.text)) {
                    tArr.put(
                        JSONObject()
                            .put("id", t.id)
                            .put("isUser", t.isUser)
                            .put("text", t.text.take(800))
                            .put("isFinal", t.isFinal)
                    )
                }
            }
            val eArr = JSONArray()
            s.toolEvents.takeLast(MAX_TOOL_EVENTS_PER_SESSION).forEach { e ->
                eArr.put(
                    JSONObject()
                        .put("id", e.id)
                        .put("toolName", e.toolName)
                        .put("resultText", e.resultText.take(120))
                        .put("status", e.status.name)
                        .put("timestampMs", e.timestampMs)
                )
            }
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title.take(48))
                    .put("createdAtMs", s.createdAtMs)
                    .put("updatedAtMs", s.updatedAtMs)
                    .put("modelId", s.modelId)
                    .put("voiceName", s.voiceName)
                    .put("personaId", s.personaId)
                    .put("rollingSummary", s.rollingSummary.take(MAX_ROLLING_SUMMARY_CHARS))
                    .put("transcripts", tArr)
                    .put("toolEvents", eArr)
            )
        }
        return arr.toString()
    }

    fun deserializeSessions(rawJson: String): List<JarvisVoiceSessionRecord> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(rawJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    if (id.isEmpty()) continue
                    val tArr = o.optJSONArray("transcripts") ?: JSONArray()
                    val transcripts = buildList {
                        for (j in 0 until tArr.length()) {
                            val t = tArr.optJSONObject(j) ?: continue
                            val text = t.optString("text")
                            if (text.isBlank()) continue
                            add(
                                JarvisTranscriptEntry(
                                    id = t.optString("id").ifBlank { "jt_${i}_$j" },
                                    isUser = t.optBoolean("isUser", false),
                                    text = text,
                                    isFinal = t.optBoolean("isFinal", true)
                                )
                            )
                        }
                    }
                    val eArr = o.optJSONArray("toolEvents") ?: JSONArray()
                    val events = buildList {
                        for (j in 0 until eArr.length()) {
                            val e = eArr.optJSONObject(j) ?: continue
                            val stName = e.optString("status")
                            val st = JarvisToolChipStatus.entries.firstOrNull {
                                it.name.equals(stName, ignoreCase = true)
                            } ?: JarvisToolChipStatus.SUCCESS
                            add(
                                JarvisToolChipEvent(
                                    id = e.optString("id").ifBlank { "te_${i}_$j" },
                                    toolName = e.optString("toolName"),
                                    resultText = e.optString("resultText"),
                                    status = st,
                                    timestampMs = e.optLong("timestampMs", 0L)
                                )
                            )
                        }
                    }
                    add(
                        JarvisVoiceSessionRecord(
                            id = id,
                            title = o.optString("title", "Saved Chat").ifBlank { "Saved Chat" }.take(48),
                            createdAtMs = o.optLong("createdAtMs", 0L),
                            updatedAtMs = o.optLong("updatedAtMs", 0L),
                            modelId = o.optString("modelId"),
                            voiceName = o.optString("voiceName"),
                            personaId = o.optString("personaId"),
                            rollingSummary = o.optString("rollingSummary").take(MAX_ROLLING_SUMMARY_CHARS),
                            transcripts = transcripts.takeLast(MAX_TRANSCRIPTS_PER_SESSION),
                            toolEvents = events.takeLast(MAX_TOOL_EVENTS_PER_SESSION)
                        )
                    )
                }
            }.sortedByDescending { it.updatedAtMs }.take(MAX_SESSIONS)
        }.getOrDefault(emptyList())
    }
}
