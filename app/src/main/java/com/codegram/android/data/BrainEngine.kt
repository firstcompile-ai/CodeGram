package com.codegram.android.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.exp
import org.json.JSONArray
import org.json.JSONObject

enum class BrainFtsMode(val id: String, val label: String) {
    FTS5("fts5", "FTS5"),
    FTS4("fts4", "FTS4"),
    LIKE("like", "LIKE")
}

object BrainFtsSelector {
    fun chooseMode(fts5Available: Boolean, fts4Available: Boolean): BrainFtsMode = when {
        fts5Available -> BrainFtsMode.FTS5
        fts4Available -> BrainFtsMode.FTS4
        else -> BrainFtsMode.LIKE
    }
}

object BrainSecretDetector {
    private val SECRET_PATTERNS: List<Regex> = listOf(
        Regex("sk-ant-[A-Za-z0-9_\\-]{12,}"),
        Regex("sk-[A-Za-z0-9_\\-]{16,}"),
        Regex("AIza[0-9A-Za-z_\\-]{20,}"),
        Regex("gh[pousr]_[A-Za-z0-9]{20,}"),
        Regex("github_pat_[A-Za-z0-9_]{20,}"),
        Regex("xox[baprs]-[A-Za-z0-9\\-]{10,}"),
        Regex("AKIA[0-9A-Z]{16}"),
        Regex("eyJ[A-Za-z0-9_\\-]{10,}\\.[A-Za-z0-9_\\-]{10,}\\.[A-Za-z0-9_\\-]{10,}"),
        Regex("(?i)Authorization\\s*:\\s*(Bearer|Basic|Token)\\s+\\S+"),
        Regex("(?i)Bearer\\s+[A-Za-z0-9._\\-]{16,}"),
        Regex("(?i)X-API-Key\\s*:\\s*\\S+"),
        Regex("-----BEGIN\\s+(?:[A-Z0-9 ]+\\s+)?PRIVATE KEY-----"),
        Regex("(?i)\\b(?:password|passwd|pwd|secret|api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret|auth[_-]?token)\\s*[:=]\\s*['\"]?\\S{4,}"),
        Regex("https?://[^/\\s:@]+:[^/\\s@]+@")
    )

    fun containsSecret(text: String): Boolean {
        if (text.isBlank()) return false
        return SECRET_PATTERNS.any { it.containsMatchIn(text) }
    }

    const val REJECTED_MESSAGE = "Blocked: memory appears to contain a secret or credential."
}

object BrainRepoKeyParser {
    private val SCHEME_RE = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    private val SCP_RE = Regex("^(?:[^@\\s]+@)?([^:/\\s]+):(.+)$")
    private val SAFE_SEGMENT_RE = Regex("^[A-Za-z0-9._-]+$")

    /**
     * Parses `owner/repo` strictly from a git remote URL (or bare `owner/repo`),
     * stripping any embedded credentials/userinfo, ports, query strings, fragments, and `.git`.
     * Returns null when empty, invalid, or unsafe.
     */
    fun fromGitRemote(remoteUrl: String?): String? {
        val raw = remoteUrl?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val pathPart = when {
            SCHEME_RE.containsMatchIn(raw) -> {
                val withoutScheme = SCHEME_RE.replaceFirst(raw, "")
                val authorityEnd = withoutScheme.indexOf('/')
                if (authorityEnd < 0) return null
                // Strip authority (including user:token@host:port) completely.
                withoutScheme.substring(authorityEnd + 1)
            }
            raw.contains(':') && raw.contains('@') -> {
                SCP_RE.find(raw)?.groupValues?.getOrNull(2) ?: return null
            }
            raw.contains(':') -> {
                // Reject arbitrary host:port without path or non-SCP scheme strings.
                val afterColon = SCP_RE.find(raw)?.groupValues?.getOrNull(2) ?: return null
                afterColon
            }
            else -> raw
        }
        val cleaned = pathPart
            .substringBefore('?')
            .substringBefore('#')
            .trim()
            .trim('/')
            .removeSuffix(".git")
            .trim('/')
        if (cleaned.isEmpty() || cleaned.contains('@') || cleaned.contains(':')) return null
        val segments = cleaned.split('/').filter { it.isNotBlank() }
        if (segments.size < 2) return null
        val owner = segments[segments.size - 2]
        val repo = segments[segments.size - 1]
        if (!SAFE_SEGMENT_RE.matches(owner) || !SAFE_SEGMENT_RE.matches(repo)) return null
        return "${owner.lowercase(Locale.US)}/${repo.lowercase(Locale.US)}"
    }
}

enum class BrainScope(val value: String, val label: String) {
    GLOBAL("GLOBAL", "Global"),
    REPO("REPO", "Repo");

    companion object {
        fun fromValue(v: String?): BrainScope =
            if (v.equals("REPO", ignoreCase = true)) REPO else GLOBAL
    }
}

enum class BrainCategory(val value: String, val label: String) {
    PERSONAL("PERSONAL", "Personal"),
    PROJECT("PROJECT", "Projects"),
    RULE_FIX("RULE_FIX", "Rules & Fixes");

    companion object {
        fun fromValue(v: String?): BrainCategory = when (v?.uppercase(Locale.US)) {
            "PROJECT", "PROJECTS" -> PROJECT
            "RULE_FIX", "RULES_FIXES", "RULES", "FIXES" -> RULE_FIX
            else -> PERSONAL
        }
    }
}

data class BrainMemory(
    val id: String = UUID.randomUUID().toString(),
    val scope: BrainScope = BrainScope.GLOBAL,
    val repoKey: String? = null,
    val category: BrainCategory = BrainCategory.PERSONAL,
    val title: String,
    val content: String,
    val keywords: String = "",
    val importance: Double = 0.6,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val supersedesId: String? = null,
    val isManual: Boolean = false,
    val sourceChatId: String? = null,
    val sourceTurnId: String? = null,
    val accessCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val lastAccessedAt: Long = System.currentTimeMillis()
) {
    val isProtected: Boolean
        get() = isPinned || category == BrainCategory.RULE_FIX

    val importanceLevel: Int
        get() = Math.round((importance.coerceIn(0.2, 1.0) * 5.0)).toInt().coerceIn(1, 5)

    fun scopeBadge(): String =
        if (scope == BrainScope.REPO && !repoKey.isNullOrBlank()) repoKey else "Global"

    companion object {
        fun importanceFromLevel(level: Int): Double = level.coerceIn(1, 5) / 5.0
    }
}

data class ChatRollingSummary(
    val chatId: String,
    val repoKey: String? = null,
    val summaryText: String,
    val lastCompactedMsgId: String,
    val updatedAt: Long = System.currentTimeMillis()
)

data class BrainStats(
    val activeCount: Int = 0,
    val archivedCount: Int = 0,
    val approxBytes: Long = 0L
) {
    fun formatCapSummary(cap: Int = BrainMaintenanceWorker.DEFAULT_SOFT_CAP): String =
        "$activeCount active \u00b7 $archivedCount archived / $cap cap"

    fun formatCompact(): String {
        val sizeStr = when {
            approxBytes < 1024L -> "$approxBytes B"
            approxBytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", approxBytes / 1024.0)
            else -> String.format(Locale.US, "%.2f MB", approxBytes / (1024.0 * 1024.0))
        }
        return "$activeCount active \u00b7 $archivedCount archived \u00b7 $sizeStr"
    }
}

data class BrainBackupResult(
    val imported: Int,
    val merged: Int,
    val summariesImported: Int,
    val skippedDuplicates: Int = 0
)

interface BrainStore {
    val ftsMode: BrainFtsMode get() = BrainFtsMode.LIKE
    fun upsertMemory(memory: BrainMemory)
    fun getMemory(id: String): BrainMemory?
    fun deleteMemory(id: String)
    fun listMemories(includeArchived: Boolean = true): List<BrainMemory>
    fun searchMemories(query: String, includeArchived: Boolean = true, limit: Int = 50): List<BrainMemory>
    fun bumpMemoryAccess(ids: List<String>, accessedAtMs: Long = System.currentTimeMillis())
    fun hasSavedTurnId(turnId: String): Boolean = false
    fun runInTransaction(block: () -> Unit) = block()
    fun upsertRollingSummary(summary: ChatRollingSummary)
    fun getRollingSummary(chatId: String): ChatRollingSummary?
    fun listRollingSummaries(excludeChatId: String? = null, limit: Int = 25): List<ChatRollingSummary>
    fun rebuildFtsIndex()
}

object BrainTextUtils {
    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "that", "this", "from", "have", "has", "was", "were",
        "are", "but", "not", "you", "your", "can", "will", "about", "into", "when", "what",
        "use", "using", "used", "make", "made", "want", "please", "also", "just", "very",
        "near", "or"
    )
    private val NON_UNICODE_TOKEN_RE = Regex("[^\\p{L}\\p{M}\\p{N}._-]+")
    private val NON_UNICODE_SPACE_RE = Regex("[^\\p{L}\\p{M}\\p{N}\\s/_-]+")
    private val NON_FTS_SAFE_RE = Regex("[^\\p{L}\\p{M}\\p{N}_\\s]+")
    private val ASCII_WORD_RE = Regex("^[a-z0-9_]+$")

    fun normalizeRepoKey(repoSlug: String?): String? {
        val raw = repoSlug?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return BrainRepoKeyParser.fromGitRemote(raw)
            ?: raw.lowercase(Locale.US)
                .takeIf { !it.contains('@') && !it.contains(':') && !it.contains(' ') }
                ?.trim('/')
                ?.takeIf { it.isNotBlank() }
    }

    fun normalizeTopicTitle(raw: String): String =
        raw.lowercase(Locale.US)
            .replace(NON_UNICODE_SPACE_RE, " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)

    fun normalizeContentForDedup(raw: String): String =
        raw.lowercase(Locale.US)
            .replace(Regex("\\s+"), " ")
            .trim()

    fun containsNonAscii(text: String): Boolean = text.any { it.code > 127 }

    fun tokenize(text: String): Set<String> =
        text.lowercase(Locale.US)
            .split(NON_UNICODE_TOKEN_RE)
            .map { it.trim('.', '-', '_') }
            .filter { it.length >= 2 && it !in STOP_WORDS && !(it.length == 2 && it.all { ch -> ch.code < 128 }) }
            .toSet()

    fun extractKeywords(text: String, maxCount: Int = 8): String =
        tokenize(text).take(maxCount).joinToString(",")

    fun tokenOverlap(a: String, b: String): Double {
        val ta = tokenize(a)
        val tb = tokenize(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val inter = ta.intersect(tb).size.toDouble()
        val union = ta.union(tb).size.toDouble()
        return if (union == 0.0) 0.0 else inter / union
    }

    fun escapeLikePattern(raw: String): String =
        raw.replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")

    fun sanitizeFtsQuery(raw: String, ftsMode: BrainFtsMode = BrainFtsMode.FTS5): String {
        val cleaned = raw
            .replace(':', ' ')
            .replace('"', ' ')
            .replace('\'', ' ')
            .replace('-', ' ')
            .replace('*', ' ')
            .replace('(', ' ')
            .replace(')', ' ')
            .replace('^', ' ')
            .replace(NON_FTS_SAFE_RE, " ")
        val terms = cleaned.lowercase(Locale.US)
            .split(Regex("\\s+"))
            .map { it.trim('_') }
            .filter { it.length >= 2 && it != "and" && it != "or" && it != "not" && it != "near" }
            .distinct()
            .take(8)
        if (terms.isEmpty()) return ""
        return when (ftsMode) {
            BrainFtsMode.FTS5 -> terms.joinToString(" OR ") { "\"$it\"*" }
            BrainFtsMode.FTS4 -> terms.joinToString(" OR ") { term ->
                if (ASCII_WORD_RE.matches(term)) "$term*" else "\"$term\""
            }
            BrainFtsMode.LIKE -> terms.joinToString(" ")
        }
    }

    /**
     * Conservative token estimate that accounts for Devanagari/Hindi and other non-ASCII scripts
     * (which encode ~3 UTF-8 bytes per char and often tokenize near 1 token per 1-2 chars).
     */
    fun estimateTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var asciiChars = 0
        var nonAsciiChars = 0
        for (ch in text) {
            if (ch.code <= 127) asciiChars++ else nonAsciiChars++
        }
        val weighted = (asciiChars / 4.0) + (nonAsciiChars * 0.75)
        return maxOf((text.length + 3) / 4, kotlin.math.ceil(weighted).toInt())
    }
}

sealed interface BrainConflictAction {
    data object InsertNew : BrainConflictAction
    data class UpdateReplace(val existing: BrainMemory) : BrainConflictAction
    data class MergeDetail(val existing: BrainMemory) : BrainConflictAction
}

object BrainConflictResolver {
    fun resolve(incoming: BrainMemory, existingAll: List<BrainMemory>): BrainConflictAction {
        val candidates = existingAll.filter {
            !it.isArchived &&
                it.scope == incoming.scope &&
                BrainTextUtils.normalizeRepoKey(it.repoKey) == BrainTextUtils.normalizeRepoKey(incoming.repoKey) &&
                it.category == incoming.category
        }
        val inTitleNorm = BrainTextUtils.normalizeTopicTitle(incoming.title)
        val inBody = "${incoming.title} ${incoming.content}"

        var bestMatch: BrainMemory? = null
        var bestScore = 0.0
        var exactTitle = false

        for (c in candidates) {
            val cTitleNorm = BrainTextUtils.normalizeTopicTitle(c.title)
            if (cTitleNorm.isNotEmpty() && cTitleNorm == inTitleNorm) {
                bestMatch = c
                exactTitle = true
                bestScore = 1.0
                break
            }
            val titleOv = BrainTextUtils.tokenOverlap(c.title, incoming.title)
            val bodyOv = BrainTextUtils.tokenOverlap("${c.title} ${c.content}", inBody)
            val score = maxOf(titleOv, bodyOv)
            if (score > bestScore) {
                bestScore = score
                bestMatch = c
            }
        }

        val match = bestMatch ?: return BrainConflictAction.InsertNew
        if (exactTitle) {
            val contentOv = BrainTextUtils.tokenOverlap(match.content, incoming.content)
            return if (contentOv >= 0.72) BrainConflictAction.MergeDetail(match)
            else BrainConflictAction.UpdateReplace(match)
        }
        if (bestScore >= 0.62) return BrainConflictAction.MergeDetail(match)
        if (bestScore >= 0.42) return BrainConflictAction.UpdateReplace(match)
        return BrainConflictAction.InsertNew
    }

    fun applyAction(store: BrainStore, incoming: BrainMemory, nowMs: Long = System.currentTimeMillis()): BrainMemory {
        val all = store.listMemories(includeArchived = false)
        return when (val action = resolve(incoming, all)) {
            is BrainConflictAction.InsertNew -> {
                val created = incoming.copy(
                    repoKey = BrainTextUtils.normalizeRepoKey(incoming.repoKey),
                    keywords = incoming.keywords.ifBlank { BrainTextUtils.extractKeywords("${incoming.title} ${incoming.content}") },
                    updatedAt = nowMs
                )
                store.upsertMemory(created)
                created
            }
            is BrainConflictAction.UpdateReplace -> {
                val replaced = action.existing.copy(
                    title = incoming.title.ifBlank { action.existing.title },
                    content = incoming.content,
                    keywords = BrainTextUtils.extractKeywords("${incoming.title} ${incoming.content}"),
                    importance = maxOf(action.existing.importance, incoming.importance).coerceIn(0.1, 1.0),
                    isPinned = action.existing.isPinned || incoming.isPinned,
                    sourceChatId = incoming.sourceChatId ?: action.existing.sourceChatId,
                    updatedAt = nowMs
                )
                store.upsertMemory(replaced)
                replaced
            }
            is BrainConflictAction.MergeDetail -> {
                val mergedContent = if (action.existing.content.contains(incoming.content.trim(), ignoreCase = true)) {
                    action.existing.content
                } else {
                    "${action.existing.content.trim()} | ${incoming.content.trim()}".take(420)
                }
                val merged = action.existing.copy(
                    content = mergedContent,
                    keywords = BrainTextUtils.extractKeywords("${action.existing.title} $mergedContent"),
                    importance = maxOf(action.existing.importance, incoming.importance).coerceIn(0.1, 1.0),
                    isPinned = action.existing.isPinned || incoming.isPinned,
                    updatedAt = nowMs
                )
                store.upsertMemory(merged)
                merged
            }
        }
    }
}

object BrainExtractor {
    private val NAME_RE = Regex("(?i)\\b(?:my name is|i am|call me|mera naam)\\s+([A-Z][a-zA-Z]{2,24})\\b")
    private val PREF_RE = Regex("(?i)\\b(?:always|never|prefer|hamesha|mat karo|don't ever|must always)\\b.{6,140}")
    private val FIX_RE = Regex("(?i)\\b(?:fixed|resolved|root cause|solution|fix was|error was)\\b.{8,180}")
    private val STACK_RE = Regex("(?i)\\b(?:jetpack compose|material 3|sqlite|room|ktor|retrofit|hilt|reportlab|weasyprint|github actions|webview|pdfrenderer)\\b")

    fun extractFromTurn(
        userText: String,
        assistantText: String,
        chatId: String,
        repoSlug: String?,
        nowMs: Long = System.currentTimeMillis()
    ): List<BrainMemory> {
        val out = mutableListOf<BrainMemory>()
        val repoKey = BrainTextUtils.normalizeRepoKey(repoSlug)
        val cleanUser = userText.trim()
        val cleanAssistant = assistantText.trim()
        if (cleanUser.isEmpty() && cleanAssistant.isEmpty()) return emptyList()

        // 1. Personal: user name
        NAME_RE.find(cleanUser)?.groupValues?.get(1)?.let { name ->
            out += BrainMemory(
                scope = BrainScope.GLOBAL,
                category = BrainCategory.PERSONAL,
                title = "User name",
                content = "User prefers to be called $name.",
                importance = 0.88,
                sourceChatId = chatId,
                createdAt = nowMs,
                updatedAt = nowMs,
                lastAccessedAt = nowMs
            )
        }

        // 2. Personal: Hinglish/Hindi language style detection
        val hinglishHits = Regex("(?i)\\b(bhai|karo|banao|batao|samjhe|mera|meri|apna|kaise|kya|nahi|hai|mein|aur|chahiye)\\b").findAll(cleanUser).count()
        if (hinglishHits >= 2) {
            out += BrainMemory(
                scope = BrainScope.GLOBAL,
                category = BrainCategory.PERSONAL,
                title = "Language preference",
                content = "User often communicates in Hinglish (Hindi + English mix); keep replies clear and direct.",
                importance = 0.72,
                sourceChatId = chatId,
                createdAt = nowMs,
                updatedAt = nowMs,
                lastAccessedAt = nowMs
            )
        }

        // 3. Rules & Fixes: explicit user rules
        PREF_RE.find(cleanUser)?.value?.trim()?.take(180)?.let { rule ->
            val isRepoRule = repoKey != null && Regex("(?i)\\b(this repo|this app|this project|gradle|workflow|apk)\\b").containsMatchIn(rule)
            out += BrainMemory(
                scope = if (isRepoRule) BrainScope.REPO else BrainScope.GLOBAL,
                repoKey = if (isRepoRule) repoKey else null,
                category = BrainCategory.RULE_FIX,
                title = rule.split(Regex("\\s+")).take(5).joinToString(" ").take(48),
                content = rule,
                importance = 0.92,
                sourceChatId = chatId,
                createdAt = nowMs,
                updatedAt = nowMs,
                lastAccessedAt = nowMs
            )
        }

        // 4. Rules & Fixes: verified CI/bug fixes in assistant output
        FIX_RE.find(cleanAssistant)?.value?.trim()?.take(200)?.let { fix ->
            out += BrainMemory(
                scope = if (repoKey != null) BrainScope.REPO else BrainScope.GLOBAL,
                repoKey = repoKey,
                category = BrainCategory.RULE_FIX,
                title = "Verified fix: ${fix.split(Regex("\\s+")).take(4).joinToString(" ")}".take(48),
                content = fix,
                importance = 0.90,
                sourceChatId = chatId,
                createdAt = nowMs,
                updatedAt = nowMs,
                lastAccessedAt = nowMs
            )
        }

        // 5. Project brain: stack/architecture mentions inside a repo task
        if (repoKey != null) {
            val stacks = STACK_RE.findAll("$cleanUser $cleanAssistant").map { it.value.trim() }.distinct().toList()
            if (stacks.size >= 2) {
                out += BrainMemory(
                    scope = BrainScope.REPO,
                    repoKey = repoKey,
                    category = BrainCategory.PROJECT,
                    title = "Tech stack for $repoKey",
                    content = "Uses ${stacks.joinToString(", ")}.",
                    importance = 0.80,
                    sourceChatId = chatId,
                    createdAt = nowMs,
                    updatedAt = nowMs,
                    lastAccessedAt = nowMs
                )
            }
        }
        return out
    }
}

data class BrainContextResult(
    val envelope: String,
    val retrievedMemoryIds: List<String>
)

object SmartBrainContextBuilder {
    const val MAX_MEMORIES = 12
    const val MAX_TOKENS = 1_500

    fun scoreMemory(
        memory: BrainMemory,
        query: String,
        activeRepoKey: String?,
        nowMs: Long = System.currentTimeMillis()
    ): Double {
        val ftsRelevance = if (query.isBlank()) 0.25 else {
            BrainTextUtils.tokenOverlap("${memory.title} ${memory.content} ${memory.keywords}", query).coerceIn(0.0, 1.0)
        }
        val ageDays = ((nowMs - memory.updatedAt).coerceAtLeast(0L) / 86_400_000.0)
        val recencyDecay = exp(-ageDays / 30.0).coerceIn(0.05, 1.0)
        val repoBoost = when {
            activeRepoKey != null && BrainTextUtils.normalizeRepoKey(memory.repoKey) == activeRepoKey -> 1.0
            memory.scope == BrainScope.GLOBAL -> 0.45
            else -> 0.0
        }
        return (ftsRelevance * 0.45) + (memory.importance.coerceIn(0.1, 1.0) * 0.25) + (recencyDecay * 0.15) + (repoBoost * 0.15)
    }

    fun buildContextEnvelope(
        store: BrainStore,
        userQuery: String,
        sessionMode: SessionMode,
        repoSlug: String?,
        currentChatId: String?,
        nowMs: Long = System.currentTimeMillis()
    ): BrainContextResult {
        val activeRepo = BrainTextUtils.normalizeRepoKey(repoSlug)
        val activeMemories = store.listMemories(includeArchived = false)
        if (activeMemories.isEmpty() && store.listRollingSummaries(excludeChatId = currentChatId, limit = 3).isEmpty()) {
            return BrainContextResult("", emptyList())
        }

        val ranked = activeMemories
            .filter { m -> m.scope == BrainScope.GLOBAL || (activeRepo != null && BrainTextUtils.normalizeRepoKey(m.repoKey) == activeRepo) }
            .sortedByDescending { scoreMemory(it, userQuery, activeRepo, nowMs) }

        val userProfile = ranked.filter { it.scope == BrainScope.GLOBAL && it.category == BrainCategory.PERSONAL }.take(3)
        val projectBrain = if (sessionMode == SessionMode.TASK && activeRepo != null) {
            ranked.filter { it.scope == BrainScope.REPO && it.category == BrainCategory.PROJECT }.take(3)
        } else emptyList()
        val mistakeGuard = ranked.filter { it.category == BrainCategory.RULE_FIX }.take(4)

        val selected = linkedMapOf<String, BrainMemory>()
        (userProfile + projectBrain + mistakeGuard).forEach { m ->
            if (selected.size < MAX_MEMORIES) selected[m.id] = m
        }

        // Cross-chat recall summaries
        val otherSummaries = store.listRollingSummaries(excludeChatId = currentChatId, limit = 12)
            .sortedByDescending { s ->
                BrainTextUtils.tokenOverlap(s.summaryText, userQuery) * 0.7 +
                    if (activeRepo != null && BrainTextUtils.normalizeRepoKey(s.repoKey) == activeRepo) 0.3 else 0.0
            }
            .take(3)

        val sb = StringBuilder()
        sb.appendLine("[CodeGram Local AI Brain — Silent Context]")
        var usedTokens = BrainTextUtils.estimateTokens(sb.toString())
        val includedIds = mutableListOf<String>()

        fun appendSection(heading: String, items: List<BrainMemory>) {
            val valid = items.filter { it.id in selected }
            if (valid.isEmpty()) return
            val header = "$heading:\n"
            if (usedTokens + BrainTextUtils.estimateTokens(header) > MAX_TOKENS) return
            sb.append(header)
            usedTokens += BrainTextUtils.estimateTokens(header)
            for (m in valid) {
                val line = "- ${m.title}: ${m.content}\n"
                val t = BrainTextUtils.estimateTokens(line)
                if (usedTokens + t > MAX_TOKENS) break
                sb.append(line)
                usedTokens += t
                includedIds += m.id
            }
        }

        appendSection("User Profile & Preferences", userProfile)
        appendSection("Active Project Brain", projectBrain)
        appendSection("Mistake Guard (Rules & Verified Fixes)", mistakeGuard)

        if (otherSummaries.isNotEmpty() && usedTokens < MAX_TOKENS - 60) {
            sb.append("Cross-Chat Recall:\n")
            usedTokens += 6
            for (s in otherSummaries) {
                val line = "- ${s.summaryText.take(220)}\n"
                val t = BrainTextUtils.estimateTokens(line)
                if (usedTokens + t > MAX_TOKENS) break
                sb.append(line)
                usedTokens += t
            }
        }

        if (includedIds.isEmpty() && otherSummaries.isEmpty()) {
            return BrainContextResult("", emptyList())
        }
        return BrainContextResult(sb.toString().trim(), includedIds.distinct())
    }
}

data class CompactionResult(
    val summary: ChatRollingSummary,
    val recentMessages: List<ChatMessage>,
    val compactedCount: Int
)

object ChatCompactor {
    const val COMPACT_MESSAGE_THRESHOLD = 24
    const val KEEP_RECENT_MESSAGES = 12

    fun shouldCompact(messages: List<ChatMessage>): Boolean {
        if (messages.size > COMPACT_MESSAGE_THRESHOLD) return true
        val totalChars = messages.sumOf { it.content.length }
        return messages.size > KEEP_RECENT_MESSAGES && totalChars > 24_000
    }

    /**
     * Distills older messages into `ChatRollingSummary` while preserving recent verbatim turns.
     * NEVER deletes raw messages from visible SQLite UI history.
     */
    fun compact(
        chatId: String,
        repoKey: String?,
        messages: List<ChatMessage>,
        existingSummary: ChatRollingSummary?,
        nowMs: Long = System.currentTimeMillis()
    ): CompactionResult? {
        if (!shouldCompact(messages)) return null
        val splitIdx = (messages.size - KEEP_RECENT_MESSAGES).coerceAtLeast(1)
        val older = messages.take(splitIdx)
        val recent = messages.drop(splitIdx)
        val highlights = older.mapNotNull { m ->
            val clean = m.content.replace(Regex("\\s+"), " ").trim()
            if (clean.isEmpty()) null else "${m.role}: ${clean.take(120)}"
        }.takeLast(10)
        val mergedSummary = buildString {
            if (existingSummary != null && existingSummary.summaryText.isNotBlank()) {
                append(existingSummary.summaryText.take(600))
                append(" | ")
            }
            append(highlights.joinToString(" ; "))
        }.take(1_400)

        val summary = ChatRollingSummary(
            chatId = chatId,
            repoKey = BrainTextUtils.normalizeRepoKey(repoKey),
            summaryText = mergedSummary,
            lastCompactedMsgId = older.last().id,
            updatedAt = nowMs
        )
        return CompactionResult(summary, recent, older.size)
    }
}

object BrainMaintenanceWorker {
    const val DEFAULT_SOFT_CAP = 500

    fun runMaintenance(
        store: BrainStore,
        softCap: Int = DEFAULT_SOFT_CAP,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<Int, Int> {
        val active = store.listMemories(includeArchived = false)
        if (active.size <= softCap) return 0 to 0

        // Archive only oldest, lowest-importance NON-PROTECTED entries (never archive or delete pinned or RULE_FIX).
        val excess = active.size - softCap
        val archivable = active
            .filterNot { it.isProtected }
            .sortedWith(
                compareBy<BrainMemory> { it.importance }
                    .thenBy { it.updatedAt }
                    .thenBy { it.lastAccessedAt }
            )
        var archivedCount = 0
        for (victim in archivable.take(excess)) {
            store.upsertMemory(victim.copy(isArchived = true, updatedAt = nowMs))
            archivedCount++
        }
        return 0 to archivedCount
    }
}

object BrainBackupCodec {
    const val FORMAT_VERSION = 1
    const val MAX_BACKUP_BYTES = 2 * 1024 * 1024
    const val MAX_BACKUP_ENTRIES = 2_000

    fun exportJson(store: BrainStore, exportedAtMs: Long = System.currentTimeMillis()): String {
        val root = JSONObject().apply {
            put("version", FORMAT_VERSION)
            put("exported_at", exportedAtMs)
            val memArr = JSONArray()
            for (m in store.listMemories(includeArchived = true)) {
                memArr.put(
                    JSONObject().apply {
                        put("id", m.id)
                        put("scope", m.scope.value)
                        put("repo_key", m.repoKey ?: JSONObject.NULL)
                        put("category", m.category.value)
                        put("title", m.title)
                        put("content", m.content)
                        put("keywords", m.keywords)
                        put("importance", m.importance)
                        put("importance_level", m.importanceLevel)
                        put("is_pinned", m.isPinned)
                        put("is_archived", m.isArchived)
                        put("supersedes_id", m.supersedesId ?: JSONObject.NULL)
                        put("is_manual", m.isManual)
                        put("source_chat_id", m.sourceChatId ?: JSONObject.NULL)
                        put("source_turn_id", m.sourceTurnId ?: JSONObject.NULL)
                        put("access_count", m.accessCount)
                        put("created_at", m.createdAt)
                        put("updated_at", m.updatedAt)
                        put("last_accessed_at", m.lastAccessedAt)
                    }
                )
            }
            put("brain_memories", memArr)

            val sumArr = JSONArray()
            for (s in store.listRollingSummaries(excludeChatId = null, limit = 500)) {
                sumArr.put(
                    JSONObject().apply {
                        put("chat_id", s.chatId)
                        put("repo_key", s.repoKey ?: JSONObject.NULL)
                        put("summary_text", s.summaryText)
                        put("last_compacted_msg_id", s.lastCompactedMsgId)
                        put("updated_at", s.updatedAt)
                    }
                )
            }
            put("chat_rolling_summaries", sumArr)
        }
        return root.toString(2)
    }

    fun importJson(store: BrainStore, json: String): Result<BrainBackupResult> = runCatching {
        require(json.toByteArray(Charsets.UTF_8).size <= MAX_BACKUP_BYTES) {
            "Backup file exceeds ${MAX_BACKUP_BYTES / (1024 * 1024)} MB limit."
        }
        val root = JSONObject(json)
        val version = root.optInt("version", FORMAT_VERSION)
        require(version in 1..FORMAT_VERSION) { "Unsupported backup version: $version" }
        require(root.has("brain_memories")) { "Invalid backup: missing brain_memories" }
        val memArr = root.optJSONArray("brain_memories")
            ?: error("Invalid backup: brain_memories must be an array")
        require(memArr.length() <= MAX_BACKUP_ENTRIES) {
            "Backup exceeds $MAX_BACKUP_ENTRIES memory entries limit."
        }

        // Validate EVERY record completely before starting the transaction so a bad file changes nothing.
        val parsedMemories = ArrayList<BrainMemory>(memArr.length())
        for (i in 0 until memArr.length()) {
            val o = memArr.optJSONObject(i) ?: error("Invalid memory entry at index $i")
            val content = o.optString("content", "").trim()
            val title = o.optString("title", "").trim()
            if (title.isBlank() && content.isBlank()) continue
            val keywords = o.optString("keywords", "")
            require(!BrainSecretDetector.containsSecret(content) && !BrainSecretDetector.containsSecret(title) && !BrainSecretDetector.containsSecret(keywords)) {
                "Blocked import: entry at index $i contains a secret or credential."
            }
            val scopeRaw = o.optString("scope", "GLOBAL")
            val rawRepo = if (o.isNull("repo_key")) null else o.optString("repo_key").takeIf { it.isNotBlank() }
            val normRepo = BrainTextUtils.normalizeRepoKey(rawRepo)
            val resolvedScope = if (BrainScope.fromValue(scopeRaw) == BrainScope.REPO && normRepo != null) {
                BrainScope.REPO
            } else {
                BrainScope.GLOBAL
            }
            val impDouble = when {
                o.has("importance_level") && !o.isNull("importance_level") ->
                    BrainMemory.importanceFromLevel(o.optInt("importance_level", 3))
                else -> o.optDouble("importance", 0.6).coerceIn(0.1, 1.0)
            }
            parsedMemories += BrainMemory(
                id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                scope = resolvedScope,
                repoKey = if (resolvedScope == BrainScope.REPO) normRepo else null,
                category = BrainCategory.fromValue(o.optString("category")),
                title = title.ifBlank { content.take(48) },
                content = content.ifBlank { title },
                keywords = keywords,
                importance = impDouble,
                isPinned = o.optBoolean("is_pinned", false),
                isArchived = o.optBoolean("is_archived", false),
                supersedesId = if (o.isNull("supersedes_id")) null else o.optString("supersedes_id").takeIf { it.isNotBlank() },
                isManual = o.optBoolean("is_manual", false),
                sourceChatId = if (o.isNull("source_chat_id")) null else o.optString("source_chat_id").takeIf { it.isNotBlank() },
                sourceTurnId = if (o.isNull("source_turn_id")) null else o.optString("source_turn_id").takeIf { it.isNotBlank() },
                accessCount = o.optInt("access_count", 0).coerceAtLeast(0),
                createdAt = o.optLong("created_at", System.currentTimeMillis()),
                updatedAt = o.optLong("updated_at", System.currentTimeMillis()),
                lastAccessedAt = o.optLong("last_accessed_at", System.currentTimeMillis())
            )
        }

        val parsedSummaries = mutableListOf<ChatRollingSummary>()
        if (root.has("chat_rolling_summaries")) {
            val sumArr = root.optJSONArray("chat_rolling_summaries")
                ?: error("Invalid backup: chat_rolling_summaries must be an array")
            for (i in 0 until sumArr.length()) {
                val o = sumArr.optJSONObject(i) ?: error("Invalid summary entry at index $i")
                val cid = o.optString("chat_id")
                if (cid.isBlank()) continue
                parsedSummaries += ChatRollingSummary(
                    chatId = cid,
                    repoKey = if (o.isNull("repo_key")) null else BrainTextUtils.normalizeRepoKey(o.optString("repo_key")),
                    summaryText = o.optString("summary_text"),
                    lastCompactedMsgId = o.optString("last_compacted_msg_id"),
                    updatedAt = o.optLong("updated_at", System.currentTimeMillis())
                )
            }
        }

        var imported = 0
        var merged = 0
        var skippedDuplicates = 0
        store.runInTransaction {
            val existingAll = store.listMemories(includeArchived = true)
            val existingById = existingAll.associateBy { it.id }.toMutableMap()
            val dedupKeys = existingAll.mapTo(HashSet(existingAll.size)) {
                Triple(
                    it.scope,
                    BrainTextUtils.normalizeRepoKey(it.repoKey) ?: "",
                    "${it.category.value}|${BrainTextUtils.normalizeContentForDedup(it.content)}"
                )
            }

            for (m in parsedMemories) {
                val dedupKey = Triple(
                    m.scope,
                    BrainTextUtils.normalizeRepoKey(m.repoKey) ?: "",
                    "${m.category.value}|${BrainTextUtils.normalizeContentForDedup(m.content)}"
                )
                val existing = existingById[m.id]
                if (existing != null) {
                    if (BrainTextUtils.normalizeContentForDedup(existing.content) == BrainTextUtils.normalizeContentForDedup(m.content) &&
                        existing.isPinned == m.isPinned &&
                        existing.isArchived == m.isArchived
                    ) {
                        skippedDuplicates++
                    } else {
                        store.upsertMemory(m)
                        existingById[m.id] = m
                        merged++
                    }
                } else if (dedupKey in dedupKeys) {
                    skippedDuplicates++
                } else {
                    store.upsertMemory(m)
                    existingById[m.id] = m
                    dedupKeys.add(dedupKey)
                    imported++
                }
            }
            for (s in parsedSummaries) {
                store.upsertRollingSummary(s)
            }
            store.rebuildFtsIndex()
        }
        BrainBackupResult(
            imported = imported,
            merged = merged,
            summariesImported = parsedSummaries.size,
            skippedDuplicates = skippedDuplicates
        )
    }

    fun buildBackupFileName(nowMs: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(nowMs))
        return "codegram-brain-$stamp.json"
    }

    fun saveBackupToDownloads(context: Context, json: String, fileName: String = buildBackupFileName()): Result<String> = runCatching {
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/CodeGram/brain")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create MediaStore entry.")
            resolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: error("Could not open backup stream.")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "CodeGram/brain"
            ).apply { mkdirs() }
            FileOutputStream(File(dir, fileName)).use { out ->
                out.write(bytes)
                out.flush()
            }
        }
        "Downloads/CodeGram/brain/$fileName"
    }
}
