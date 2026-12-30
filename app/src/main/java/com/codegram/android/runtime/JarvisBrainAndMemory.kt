package com.codegram.android.runtime

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

enum class JarvisMemoryCategory(val id: String, val label: String) {
    FACT("fact", "User Fact"),
    PREFERENCE("preference", "Preference"),
    PROJECT("project", "Project"),
    ROUTINE("routine", "Routine"),
    DECISION("decision", "Decision");

    companion object {
        fun fromId(raw: String?): JarvisMemoryCategory =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: FACT
    }
}

enum class JarvisPersonaPreset(val id: String, val label: String, val subtitle: String, val directive: String) {
    CLASSIC(
        id = "classic",
        label = "Jarvis Classic",
        subtitle = "Calm, sharp, concise engineer-assistant",
        directive = "Adopt a calm, composed, intelligent assistant tone. Be helpful, crisp, and grounded."
    ),
    MENTOR(
        id = "mentor",
        label = "Tech Mentor",
        subtitle = "Clear explanations with intuition first",
        directive = "Explain concepts step by step with simple real-world analogies when asked to teach."
    ),
    CO_FOUNDER(
        id = "cofounder",
        label = "Co-Founder",
        subtitle = "Direct, strategic, execution-focused",
        directive = "Think like a pragmatic technical co-founder: challenge weak assumptions and focus on shipping."
    ),
    CUSTOM(
        id = "custom",
        label = "Custom",
        subtitle = "Follow your own custom brain directive",
        directive = ""
    );

    companion object {
        fun fromId(raw: String?): JarvisPersonaPreset =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: CLASSIC
    }
}

enum class JarvisResponseStyle(val id: String, val label: String, val promptRule: String) {
    CONCISE("concise", "Concise", "Keep replies ultra-short: 1 to 2 natural spoken sentences unless asked for detail."),
    BALANCED("balanced", "Balanced", "Keep replies clear and natural: usually 2 to 4 spoken sentences."),
    DETAILED("detailed", "Detailed", "Give thorough spoken explanations while staying structured and easy to listen to.");

    companion object {
        fun fromId(raw: String?): JarvisResponseStyle =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: CONCISE
    }
}

enum class JarvisVoiceStyleGroup(val label: String) {
    ALL("All"),
    FIRM("Firm"),
    CLEAR("Clear"),
    WARM("Warm"),
    BRIGHT("Bright")
}

data class JarvisMemoryItem(
    val id: String,
    val content: String,
    val category: JarvisMemoryCategory = JarvisMemoryCategory.FACT,
    val importance: Int = 3,
    val pinned: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val hitCount: Int = 0,
    val source: String = "user"
)

data class JarvisSessionJournalEntry(
    val id: String,
    val startedAtMs: Long,
    val durationSeconds: Int,
    val modelId: String,
    val voiceName: String,
    val turnCount: Int,
    val snippet: String
)

data class JarvisBrainConfig(
    val persona: JarvisPersonaPreset = JarvisPersonaPreset.CLASSIC,
    val customDirective: String = "",
    val responseStyle: JarvisResponseStyle = JarvisResponseStyle.CONCISE,
    val autoLearn: Boolean = true,
    val injectMemories: Boolean = true,
    val injectCustomInstructions: Boolean = true,
    val injectAppContext: Boolean = true,
    val saveSessionJournal: Boolean = true,
    val preferSpeaker: Boolean = true,
    val autoBargeIn: Boolean = true,
    val proactiveAlerts: Boolean = true,
    val enabledTools: Set<String> = JarvisLiveProtocol.ALL_TOOL_NAMES
)

/**
 * Pure JVM Long-Term Memory + AI Smart Brain engine for Jarvis.
 * Zero Android dependencies, secret-safe, deduplicating, bounded, and fast on any device.
 */
object JarvisBrainEngine {
    const val MAX_MEMORIES = 200
    const val MAX_MEMORY_CHARS = 320
    const val MAX_JOURNAL_ENTRIES = 30
    const val MAX_MEMORY_CONTEXT_CHARS = 1_800

    private val SECRET_PATTERNS = listOf(
        Regex("""\bAIza[0-9A-Za-z\-_]{16,}"""),
        Regex("""\bgsk_[0-9A-Za-z]{16,}"""),
        Regex("""\bgh[pousr]_[0-9A-Za-z]{16,}"""),
        Regex("""\bgithub_pat_[0-9A-Za-z_]{16,}"""),
        Regex("""\bsk-[0-9A-Za-z\-_]{16,}"""),
        Regex("""(?i)\bbearer\s+[0-9A-Za-z\-_.]{16,}"""),
        Regex("""(?i)\b(password|passwd|api[_\s-]?key|access[_\s-]?token|oauth[_\s-]?token|secret)\s*[:=]\s*\S+""")
    )

    private val STOP_WORDS = setOf(
        "the", "and", "for", "that", "this", "with", "from", "have", "what", "when", "your",
        "about", "into", "mera", "mere", "meri", "karo", "hai", "hain", "ko", "ka", "ki", "ke",
        "mein", "par", "se", "aur", "kya", "nahi", "please", "jarvis"
    )

    fun containsSensitiveSecret(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        return SECRET_PATTERNS.any { it.containsMatchIn(clean) }
    }

    fun sanitizeMemoryText(raw: String): String =
        raw.trim().replace(Regex("""\s+"""), " ").take(MAX_MEMORY_CHARS)

    private fun normalizeKey(text: String): String =
        text.lowercase(Locale.US).replace(Regex("""[^a-z0-9\u0900-\u097f]+"""), " ").trim()

    fun addOrMergeMemory(
        existing: List<JarvisMemoryItem>,
        rawContent: String,
        category: JarvisMemoryCategory,
        importance: Int = 3,
        pinned: Boolean = false,
        source: String = "user",
        nowMs: Long = System.currentTimeMillis()
    ): Pair<List<JarvisMemoryItem>, JarvisMemoryItem?> {
        val clean = sanitizeMemoryText(rawContent)
        if (clean.length < 3 || containsSensitiveSecret(clean)) {
            return existing to null
        }
        val safeImportance = importance.coerceIn(1, 5)
        val norm = normalizeKey(clean)
        val idx = existing.indexOfFirst { normalizeKey(it.content) == norm }

        val updated = existing.toMutableList()
        val resultItem: JarvisMemoryItem
        if (idx >= 0) {
            val prev = updated[idx]
            resultItem = prev.copy(
                content = clean,
                category = category,
                importance = maxOf(prev.importance, safeImportance),
                pinned = prev.pinned || pinned,
                updatedAtMs = nowMs,
                hitCount = prev.hitCount + 1
            )
            updated[idx] = resultItem
        } else {
            resultItem = JarvisMemoryItem(
                id = "jm_${UUID.randomUUID().toString().take(10)}",
                content = clean,
                category = category,
                importance = safeImportance,
                pinned = pinned,
                createdAtMs = nowMs,
                updatedAtMs = nowMs,
                hitCount = 0,
                source = source
            )
            updated += resultItem
        }

        val bounded = enforceCapacity(updated)
        return bounded to resultItem
    }

    fun updateMemory(
        existing: List<JarvisMemoryItem>,
        id: String,
        newContent: String,
        newCategory: JarvisMemoryCategory,
        newImportance: Int,
        newPinned: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): List<JarvisMemoryItem>? {
        val clean = sanitizeMemoryText(newContent)
        if (clean.length < 3 || containsSensitiveSecret(clean)) return null
        val idx = existing.indexOfFirst { it.id == id }
        if (idx < 0) return existing
        val out = existing.toMutableList()
        out[idx] = out[idx].copy(
            content = clean,
            category = newCategory,
            importance = newImportance.coerceIn(1, 5),
            pinned = newPinned,
            updatedAtMs = nowMs
        )
        return sortForDisplay(out)
    }

    fun togglePin(existing: List<JarvisMemoryItem>, id: String, nowMs: Long = System.currentTimeMillis()): List<JarvisMemoryItem> =
        sortForDisplay(
            existing.map { item ->
                if (item.id == id) item.copy(pinned = !item.pinned, updatedAtMs = nowMs) else item
            }
        )

    fun deleteById(existing: List<JarvisMemoryItem>, id: String): List<JarvisMemoryItem> =
        existing.filterNot { it.id == id }

    fun deleteMatchingQuery(
        existing: List<JarvisMemoryItem>,
        query: String
    ): Pair<List<JarvisMemoryItem>, List<JarvisMemoryItem>> {
        val matches = searchMemories(existing, query = query, categoryFilter = null, limit = 1)
        if (matches.isEmpty()) return existing to emptyList()
        val matchIds = matches.map { it.id }.toSet()
        return existing.filterNot { it.id in matchIds } to matches
    }

    fun searchMemories(
        existing: List<JarvisMemoryItem>,
        query: String,
        categoryFilter: JarvisMemoryCategory? = null,
        limit: Int = MAX_MEMORIES
    ): List<JarvisMemoryItem> {
        val base = if (categoryFilter != null) {
            existing.filter { it.category == categoryFilter }
        } else {
            existing
        }
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            return sortForDisplay(base).take(limit.coerceAtLeast(1))
        }
        val qLower = cleanQuery.lowercase(Locale.US)
        val tokens = qLower
            .split(Regex("""[^a-z0-9\u0900-\u097f]+"""))
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .toSet()

        return base.mapNotNull { item ->
            val hay = "${item.content} ${item.category.label}".lowercase(Locale.US)
            val exactBonus = if (hay.contains(qLower)) 12.0 else 0.0
            val overlap = if (tokens.isEmpty()) 0 else tokens.count { hay.contains(it) }
            if (exactBonus == 0.0 && overlap == 0) return@mapNotNull null
            val score = exactBonus +
                overlap * 4.0 +
                (if (item.pinned) 3.0 else 0.0) +
                item.importance * 0.8 +
                item.hitCount * 0.25
            item to score
        }
            .sortedWith(compareByDescending<Pair<JarvisMemoryItem, Double>> { it.second }.thenByDescending { it.first.updatedAtMs })
            .map { it.first }
            .take(limit.coerceAtLeast(1))
    }

    fun sortForDisplay(items: List<JarvisMemoryItem>): List<JarvisMemoryItem> =
        items.sortedWith(
            compareByDescending<JarvisMemoryItem> { it.pinned }
                .thenByDescending { it.importance }
                .thenByDescending { it.updatedAtMs }
        )

    private fun enforceCapacity(items: List<JarvisMemoryItem>): List<JarvisMemoryItem> {
        if (items.size <= MAX_MEMORIES) return sortForDisplay(items)
        val pinned = items.filter { it.pinned }.sortedByDescending { it.updatedAtMs }
        val unpinned = items.filterNot { it.pinned }
            .sortedWith(compareByDescending<JarvisMemoryItem> { it.importance }.thenByDescending { it.updatedAtMs })
        val remainingSlots = (MAX_MEMORIES - pinned.size).coerceAtLeast(0)
        return sortForDisplay(pinned.take(MAX_MEMORIES) + unpinned.take(remainingSlots))
    }

    fun buildMemoryContextBlock(
        memories: List<JarvisMemoryItem>,
        maxChars: Int = MAX_MEMORY_CONTEXT_CHARS
    ): String {
        if (memories.isEmpty()) return ""
        val ordered = sortForDisplay(memories)
        val sb = StringBuilder()
        for (item in ordered) {
            val pinTag = if (item.pinned) "[PIN] " else ""
            val line = "- $pinTag(${item.category.label}) ${item.content}\n"
            if (sb.length + line.length > maxChars) break
            sb.append(line)
        }
        return sb.toString().trim()
    }

    fun buildJournalContextBlock(
        journal: List<JarvisSessionJournalEntry>,
        maxItems: Int = 4
    ): String {
        if (journal.isEmpty()) return ""
        val recent = journal.sortedByDescending { it.startedAtMs }.take(maxItems)
        return recent.joinToString("\n") { entry ->
            "- (${entry.durationSeconds}s, ${entry.turnCount} turns) ${entry.snippet}"
        }
    }

    fun appendJournalEntry(
        existing: List<JarvisSessionJournalEntry>,
        entry: JarvisSessionJournalEntry
    ): List<JarvisSessionJournalEntry> =
        (listOf(entry) + existing.filterNot { it.id == entry.id })
            .sortedByDescending { it.startedAtMs }
            .take(MAX_JOURNAL_ENTRIES)

    fun buildSessionSnippet(transcripts: List<JarvisTranscriptEntry>): String {
        val meaningful = transcripts.filter { it.text.isNotBlank() }.takeLast(4)
        if (meaningful.isEmpty()) return "Brief voice check-in."
        val combined = meaningful.joinToString(" | ") {
            val who = if (it.isUser) "U" else "J"
            "$who: ${it.text.trim().take(65)}"
        }
        return combined.take(200)
    }

    fun buildFullSystemInstruction(
        brainConfig: JarvisBrainConfig,
        languageMode: VoiceLanguageMode,
        memories: List<JarvisMemoryItem>,
        journal: List<JarvisSessionJournalEntry>,
        customInstructions: String = "",
        liveAppContext: String = ""
    ): String {
        val langHint = when (languageMode) {
            VoiceLanguageMode.AUTO -> "Match the user's language naturally across English, Hindi, and Hinglish."
            VoiceLanguageMode.ENGLISH -> "Respond in clear, natural English."
            VoiceLanguageMode.HINDI -> "Respond in natural conversational Hindi (clear Hinglish is fine for technical terms)."
        }

        return buildString {
            append("You are Jarvis, the advanced real-time voice assistant and AI brain inside CodeGram on Android. ")
            append("CodeGram runs Antigravity CLI (agy) locally on the user's device. ")
            append("Speak naturally without markdown symbols, bullet glyphs, or emojis. ")
            append(brainConfig.responseStyle.promptRule).append(' ')
            append(langHint).append(' ')

            val personaRule = when (brainConfig.persona) {
                JarvisPersonaPreset.CUSTOM -> brainConfig.customDirective.trim()
                else -> brainConfig.persona.directive
            }
            if (personaRule.isNotEmpty()) {
                append(personaRule.take(500)).append(' ')
            }
            if (brainConfig.persona != JarvisPersonaPreset.CUSTOM && brainConfig.customDirective.isNotBlank()) {
                append("Additional user brain rule: ").append(brainConfig.customDirective.trim().take(500)).append(' ')
            }

            if (brainConfig.enabledTools.isNotEmpty()) {
                append("You are connected to real, live CodeGram tools — NEVER say you lack tools or cannot perform actions. ")
                append("Execute actions immediately by calling the matching tool (send_to_agy, open_screen, get_app_status, list_saved_accounts, compare_accounts_quota, switch_account, read_terminal_tail, get_git_status_and_diff, narrate_git_diff, read_build_or_crash_log, browser_control, list_mcp_tools, verify_and_install_apk, list_installed_apps, get_app_info, launch_app, uninstall_app, get_system_stats, etc.) instead of just talking about them. ")
                append("For any coding task, edit, build, test, or chat question for Antigravity CLI, call send_to_agy right away. ")
                append("Whenever the user says they want to give, send, or paste their own detailed/master prompt (e.g. 'apna prompt dena hai', 'khud ka prompt', 'master prompt', 'मुझे अपना प्रॉम्प्ट देना है'), immediately call request_master_prompt_sheet so the bottom popup sheet opens automatically over their current screen. ")
                append("Confirmation mode is VOICE-ONLY (no popup card): for trigger_ci, merge_pr, switch_account, execute_approved_plan, verify_and_install_apk, delete_apk_artifact, uninstall_app, destructive git commands, or mutating write commands, ask concisely for the exact spoken phrase 'haan confirm' (or 'cancel') and wait for confirmation. Never claim an action succeeded before its tool response confirms it. ")
            }
            if (brainConfig.autoLearn && JarvisLiveProtocol.TOOL_REMEMBER_MEMORY in brainConfig.enabledTools) {
                append("When the user shares durable personal preferences, goals, name, tech stack, or key project decisions, proactively call remember_memory silently (never store API keys, passwords, or tokens). ")
            }
            append("Never ask for or repeat API keys, passwords, or OAuth tokens.")

            if (brainConfig.injectAppContext && liveAppContext.isNotBlank()) {
                append("\n\nCurrent CodeGram context:\n").append(liveAppContext.trim().take(500))
            }
            if (brainConfig.injectCustomInstructions && customInstructions.isNotBlank()) {
                append("\n\nUser global instructions:\n").append(customInstructions.trim().take(600))
            }
            if (brainConfig.injectMemories) {
                val memBlock = buildMemoryContextBlock(memories)
                if (memBlock.isNotEmpty()) {
                    append("\n\nLong-term memory about the user:\n").append(memBlock)
                }
            }
            if (brainConfig.saveSessionJournal) {
                val journalBlock = buildJournalContextBlock(journal)
                if (journalBlock.isNotEmpty()) {
                    append("\n\nRecent voice sessions:\n").append(journalBlock)
                }
            }
        }
    }

    fun filterVoices(query: String, group: JarvisVoiceStyleGroup): List<JarvisVoicePreset> {
        val q = query.trim().lowercase(Locale.US)
        return JarvisVoicePreset.entries.filter { voice ->
            val groupMatch = when (group) {
                JarvisVoiceStyleGroup.ALL -> true
                JarvisVoiceStyleGroup.FIRM -> voice.style in setOf("Firm", "Mature", "Gravelly", "Forward")
                JarvisVoiceStyleGroup.CLEAR -> voice.style in setOf("Clear", "Informative", "Knowledgeable", "Even")
                JarvisVoiceStyleGroup.WARM -> voice.style in setOf("Warm", "Soft", "Smooth", "Gentle", "Friendly", "Easy-going", "Casual", "Breathy")
                JarvisVoiceStyleGroup.BRIGHT -> voice.style in setOf("Bright", "Upbeat", "Excitable", "Youthful", "Breezy", "Lively")
            }
            val queryMatch = q.isEmpty() ||
                voice.voiceName.lowercase(Locale.US).contains(q) ||
                voice.style.lowercase(Locale.US).contains(q)
            groupMatch && queryMatch
        }
    }

    fun serializeMemories(items: List<JarvisMemoryItem>): String {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("content", item.content)
                    .put("category", item.category.id)
                    .put("importance", item.importance)
                    .put("pinned", item.pinned)
                    .put("createdAtMs", item.createdAtMs)
                    .put("updatedAtMs", item.updatedAtMs)
                    .put("hitCount", item.hitCount)
                    .put("source", item.source)
            )
        }
        return arr.toString()
    }

    fun deserializeMemories(rawJson: String): List<JarvisMemoryItem> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(rawJson)
            val list = mutableListOf<JarvisMemoryItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val content = sanitizeMemoryText(obj.optString("content", ""))
                if (content.isEmpty() || containsSensitiveSecret(content)) continue
                list += JarvisMemoryItem(
                    id = obj.optString("id", "").ifBlank { "jm_${i}_${System.currentTimeMillis()}" },
                    content = content,
                    category = JarvisMemoryCategory.fromId(obj.optString("category")),
                    importance = obj.optInt("importance", 3).coerceIn(1, 5),
                    pinned = obj.optBoolean("pinned", false),
                    createdAtMs = obj.optLong("createdAtMs", 0L),
                    updatedAtMs = obj.optLong("updatedAtMs", 0L),
                    hitCount = obj.optInt("hitCount", 0).coerceAtLeast(0),
                    source = obj.optString("source", "user")
                )
            }
            sortForDisplay(list)
        }.getOrDefault(emptyList())
    }

    fun serializeJournal(entries: List<JarvisSessionJournalEntry>): String {
        val arr = JSONArray()
        entries.take(MAX_JOURNAL_ENTRIES).forEach { e ->
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("startedAtMs", e.startedAtMs)
                    .put("durationSeconds", e.durationSeconds)
                    .put("modelId", e.modelId)
                    .put("voiceName", e.voiceName)
                    .put("turnCount", e.turnCount)
                    .put("snippet", e.snippet.take(220))
            )
        }
        return arr.toString()
    }

    fun deserializeJournal(rawJson: String): List<JarvisSessionJournalEntry> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(rawJson)
            val out = mutableListOf<JarvisSessionJournalEntry>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val snippet = obj.optString("snippet", "").trim()
                if (snippet.isEmpty()) continue
                out += JarvisSessionJournalEntry(
                    id = obj.optString("id", "").ifBlank { "jj_$i" },
                    startedAtMs = obj.optLong("startedAtMs", 0L),
                    durationSeconds = obj.optInt("durationSeconds", 0).coerceAtLeast(0),
                    modelId = obj.optString("modelId", ""),
                    voiceName = obj.optString("voiceName", ""),
                    turnCount = obj.optInt("turnCount", 0).coerceAtLeast(0),
                    snippet = snippet
                )
            }
            out.sortedByDescending { it.startedAtMs }.take(MAX_JOURNAL_ENTRIES)
        }.getOrDefault(emptyList())
    }
}
