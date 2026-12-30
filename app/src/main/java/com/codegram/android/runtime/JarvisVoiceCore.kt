package com.codegram.android.runtime

import com.codegram.android.data.BrainCategory
import com.codegram.android.data.BrainMemory
import com.codegram.android.data.BrainRepoKeyParser
import com.codegram.android.data.BrainScope
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Adaptive spoken style mode for Jarvis Phase 1 Voice Core.
 */
enum class JarvisAdaptiveStyleMode(val id: String, val label: String) {
    AUTO("auto", "Auto Adaptive"),
    PLANNING("planning", "Planning"),
    BUILD_DEBUG("build_debug", "Build / Debug");

    companion object {
        fun fromId(raw: String?): JarvisAdaptiveStyleMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

object JarvisAdaptiveStyleResolver {
    fun resolveEffectiveStyle(
        configured: JarvisAdaptiveStyleMode,
        isBuildOrDebugActive: Boolean,
        isPlanningActive: Boolean
    ): JarvisAdaptiveStyleMode = when (configured) {
        JarvisAdaptiveStyleMode.PLANNING -> JarvisAdaptiveStyleMode.PLANNING
        JarvisAdaptiveStyleMode.BUILD_DEBUG -> JarvisAdaptiveStyleMode.BUILD_DEBUG
        JarvisAdaptiveStyleMode.AUTO -> if (isBuildOrDebugActive && !isPlanningActive) {
            JarvisAdaptiveStyleMode.BUILD_DEBUG
        } else {
            JarvisAdaptiveStyleMode.PLANNING
        }
    }

    fun promptRuleFor(effective: JarvisAdaptiveStyleMode): String = when (effective) {
        JarvisAdaptiveStyleMode.BUILD_DEBUG ->
            "Adaptive style: BUILD/DEBUG. Emit ultra-short one-line spoken updates only; lead with the exact status or error."
        JarvisAdaptiveStyleMode.PLANNING ->
            "Adaptive style: PLANNING. Use crisp, structured reasoning with short numbered spoken steps when planning."
        JarvisAdaptiveStyleMode.AUTO ->
            "Keep spoken replies concise during builds and structured during planning."
    }
}

/**
 * Exponential backoff with jitter for resilient WebSocket reconnection.
 */
object JarvisReconnectBackoff {
    const val BASE_DELAY_MS = 500L
    const val MAX_DELAY_MS = 15_000L
    const val MAX_ATTEMPTS = 6

    fun computeDelayMs(
        attempt: Int,
        jitterUnit: Double = 0.5,
        baseMs: Long = BASE_DELAY_MS,
        maxMs: Long = MAX_DELAY_MS
    ): Long {
        val safeAttempt = attempt.coerceAtLeast(1)
        val raw = (baseMs.toDouble() * 2.0.pow((safeAttempt - 1).toDouble())).toLong()
        val capped = min(raw, maxMs)
        val clampedJitter = jitterUnit.coerceIn(0.0, 1.0)
        // Jitter multiplier in [0.70, 1.30]
        val factor = 0.70 + (clampedJitter * 0.60)
        return (capped.toDouble() * factor).roundToLong().coerceIn(baseMs / 2L, maxMs)
    }

    /**
     * Per official Gemini Live docs, `BidiGenerateContent` `sessionResumption` handles
     * apply to Bidi sessions, not Live Interactions duplex (`gemini-live-duplex-1`).
     */
    fun supportsBidiResumptionHandle(model: JarvisLiveModel): Boolean =
        model != JarvisLiveModel.GEMINI_LIVE_DUPLEX_1
}

/**
 * Pure JVM barge-in epoch controller ensuring stale queued audio chunks are dropped
 * immediately and speaker echo bursts do not falsely self-interrupt Jarvis.
 */
class JarvisBargeInController(
    @Volatile private var speechThresholdRms: Float = DEFAULT_SPEECH_THRESHOLD_RMS,
    @Volatile private var requiredConsecutiveChunks: Int = REQUIRED_CONSECUTIVE_CHUNKS
) {
    fun setSpeechThreshold(value: Float) {
        speechThresholdRms = value.coerceIn(0.14f, 0.55f)
    }

    fun setRequiredChunks(value: Int) {
        requiredConsecutiveChunks = value.coerceIn(1, 5)
    }
    private val epoch = AtomicLong(0L)
    @Volatile
    private var consecutiveSpeechChunks = 0
    @Volatile
    private var lastTriggeredAtMs = 0L
    @Volatile
    var lastSilenceLatencyMs: Long = 0L
        private set

    fun currentEpoch(): Long = epoch.get()

    fun isChunkCurrent(chunkEpoch: Long): Boolean = chunkEpoch == epoch.get()

    fun onTriggerBargeIn(nowMs: Long = System.currentTimeMillis()): Long {
        consecutiveSpeechChunks = 0
        lastTriggeredAtMs = nowMs
        return epoch.incrementAndGet()
    }

    fun onPlaybackSilenced(nowMs: Long = System.currentTimeMillis()): Long {
        val start = lastTriggeredAtMs
        if (start > 0L && nowMs >= start) {
            lastSilenceLatencyMs = nowMs - start
            lastTriggeredAtMs = 0L
        }
        return lastSilenceLatencyMs
    }

    /**
     * Returns true ONLY when sustained local speech exceeds threshold while Jarvis is speaking
     * (prevents brief echo ticks or clicks from self-interrupting).
     */
    fun onLocalMicRms(rms: Float, isJarvisSpeaking: Boolean, autoBargeInEnabled: Boolean): Boolean {
        if (!autoBargeInEnabled || !isJarvisSpeaking) {
            consecutiveSpeechChunks = 0
            return false
        }
        if (rms >= speechThresholdRms) {
            consecutiveSpeechChunks++
            if (consecutiveSpeechChunks >= requiredConsecutiveChunks) {
                consecutiveSpeechChunks = 0
                return true
            }
        } else {
            consecutiveSpeechChunks = 0
        }
        return false
    }

    companion object {
        const val DEFAULT_SPEECH_THRESHOLD_RMS = 0.28f
        const val REQUIRED_CONSECUTIVE_CHUNKS = 3
        const val TARGET_SILENCE_MS = 300L

        /**
         * Pure JVM speaker-echo protection: when Jarvis plays audio on loudspeaker (no headset/BT),
         * require direct user voice clearly above speaker bleed before interrupting or streaming mic audio.
         */
        fun speakerOverrideThreshold(
            baseThreshold: Float,
            speakerOutputRms: Float
        ): Float = maxOf(baseThreshold.coerceIn(0.28f, 0.55f), 0.34f, speakerOutputRms * 1.15f)

        fun isLikelySpeakerEcho(
            micRms: Float,
            speakerOutputRms: Float,
            isSpeakingNow: Boolean,
            isPureFullDuplex: Boolean,
            baseThreshold: Float = DEFAULT_SPEECH_THRESHOLD_RMS
        ): Boolean {
            if (!isSpeakingNow || isPureFullDuplex) return false
            return micRms < speakerOverrideThreshold(baseThreshold, speakerOutputRms)
        }
    }
}

enum class JarvisDetectedLanguage(val label: String, val hint: String) {
    ENGLISH("English", "Reply in clear natural English."),
    HINDI("Hindi", "Reply in natural conversational Hindi."),
    HINGLISH("Hinglish", "Reply in natural Hinglish matching the user's tone.")
}

object JarvisLanguageMirror {
    private val DEVANAGARI_RE = Regex("""[\u0900-\u097F]""")
    private val HINGLISH_WORDS = setOf(
        "bhai", "karo", "kardo", "batao", "bata", "mera", "meri", "mere", "hai", "hain",
        "nahi", "haan", "kya", "kaise", "kyun", "abhi", "yahan", "wahan", "kar", "raha",
        "rahi", "ho", "gaya", "gayi", "chahiye", "dekho", "khol", "ruko", "mat", "sahi"
    )

    fun detectFromUtterance(text: String): JarvisDetectedLanguage {
        val clean = text.trim()
        if (clean.isEmpty()) return JarvisDetectedLanguage.ENGLISH
        if (DEVANAGARI_RE.containsMatchIn(clean)) return JarvisDetectedLanguage.HINDI
        val tokens = clean.lowercase(Locale.US).split(Regex("""[^a-z]+""")).filter { it.isNotEmpty() }
        val hinglishHits = tokens.count { it in HINGLISH_WORDS }
        return if (hinglishHits >= 1) JarvisDetectedLanguage.HINGLISH else JarvisDetectedLanguage.ENGLISH
    }
}

/**
 * Strict per-repo bucket helper bridging Jarvis memory onto CodeGram's existing SQLite `brain_memories`.
 * Zero duplicate store and strictly ZERO cross-project reads.
 */
object JarvisProjectMemoryIsolation {
    fun resolveProjectRepoKey(githubRepoSlug: String?, workspacePath: String?): String {
        val fromRemote = BrainRepoKeyParser.fromGitRemote(githubRepoSlug)
        if (!fromRemote.isNullOrBlank()) return fromRemote.lowercase(Locale.US)
        val cleanPath = workspacePath.orEmpty().trim().trimEnd('/')
        val folder = cleanPath.substringAfterLast('/').trim()
            .lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9._-]+"""), "-")
            .trim('-')
        return if (folder.isNotEmpty() && folder != "workspace") "local/$folder" else "local/default"
    }

    /**
     * Strictly isolates rows so repo A NEVER reads repo B's memories.
     */
    fun filterStrictProjectBucket(
        allRows: List<BrainMemory>,
        activeRepoKey: String,
        includeGlobal: Boolean = true
    ): List<BrainMemory> {
        val normKey = activeRepoKey.trim().lowercase(Locale.US)
        return allRows.filter { row ->
            if (row.isArchived) return@filter false
            when (row.scope) {
                BrainScope.GLOBAL -> includeGlobal
                BrainScope.REPO -> normKey.isNotEmpty() && row.repoKey?.trim()?.lowercase(Locale.US) == normKey
            }
        }
    }

    fun toBrainCategory(cat: JarvisMemoryCategory): BrainCategory = when (cat) {
        JarvisMemoryCategory.PROJECT, JarvisMemoryCategory.DECISION -> BrainCategory.PROJECT
        JarvisMemoryCategory.ROUTINE -> BrainCategory.RULE_FIX
        JarvisMemoryCategory.FACT, JarvisMemoryCategory.PREFERENCE -> BrainCategory.PERSONAL
    }

    fun fromBrainCategory(cat: BrainCategory): JarvisMemoryCategory = when (cat) {
        BrainCategory.PROJECT -> JarvisMemoryCategory.PROJECT
        BrainCategory.RULE_FIX -> JarvisMemoryCategory.ROUTINE
        BrainCategory.PERSONAL -> JarvisMemoryCategory.FACT
    }

    fun toBrainMemory(
        item: JarvisMemoryItem,
        activeRepoKey: String,
        scope: BrainScope = if (item.category == JarvisMemoryCategory.PROJECT || item.category == JarvisMemoryCategory.DECISION) {
            BrainScope.REPO
        } else {
            BrainScope.GLOBAL
        }
    ): BrainMemory {
        val cleanKey = if (scope == BrainScope.REPO) activeRepoKey.trim().lowercase(Locale.US) else null
        return BrainMemory(
            id = item.id,
            scope = scope,
            repoKey = cleanKey,
            category = toBrainCategory(item.category),
            title = item.content.take(48).ifBlank { "Jarvis memory" },
            content = item.content,
            keywords = item.source,
            importance = (item.importance.coerceIn(1, 5) / 5.0),
            isPinned = item.pinned,
            isArchived = false,
            isManual = item.source != "jarvis",
            accessCount = item.hitCount,
            createdAt = if (item.createdAtMs > 0L) item.createdAtMs else System.currentTimeMillis(),
            updatedAt = if (item.updatedAtMs > 0L) item.updatedAtMs else System.currentTimeMillis(),
            lastAccessedAt = if (item.updatedAtMs > 0L) item.updatedAtMs else System.currentTimeMillis()
        )
    }

    fun fromBrainMemory(row: BrainMemory): JarvisMemoryItem = JarvisMemoryItem(
        id = row.id,
        content = row.content,
        category = fromBrainCategory(row.category),
        importance = (row.importance * 5.0).toInt().coerceIn(1, 5),
        pinned = row.isPinned,
        createdAtMs = row.createdAt,
        updatedAtMs = row.updatedAt,
        hitCount = row.accessCount,
        source = if (row.isManual) "user" else "jarvis"
    )
}
