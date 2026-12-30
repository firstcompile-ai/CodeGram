package com.codegram.android.runtime

import java.util.Locale
import kotlin.math.abs

/**
 * Display surface state for Jarvis Mini Bubble Ultra:
 * - [HIDDEN]: session inactive or suppressed
 * - [MINI_ORB]: compact draggable pulsing Aurora Orb snapped to edge
 * - [MINI_PILL]: expanded compact control pill (Mute, Interrupt, End, Full View)
 * - [FULL_STAGE]: dedicated fullscreen Jarvis screen
 */
enum class JarvisSurfaceMode {
    HIDDEN,
    MINI_ORB,
    MINI_PILL,
    FULL_STAGE
}

enum class JarvisBubbleLayer {
    NONE,
    IN_APP_BUBBLE,
    SYSTEM_OVERLAY
}

object JarvisSurfaceTransitions {
    fun shouldShowInAppBubble(
        isOnJarvisScreen: Boolean,
        isSessionActive: Boolean,
        hasSystemOverlayVisible: Boolean
    ): Boolean = isSessionActive && !isOnJarvisScreen && !hasSystemOverlayVisible

    fun resolveBubbleLayer(
        isSessionActive: Boolean,
        isAppInForeground: Boolean,
        isOnJarvisScreen: Boolean,
        canDrawOverlays: Boolean
    ): JarvisBubbleLayer = when {
        !isSessionActive -> JarvisBubbleLayer.NONE
        isAppInForeground && isOnJarvisScreen -> JarvisBubbleLayer.NONE
        isAppInForeground -> JarvisBubbleLayer.IN_APP_BUBBLE
        canDrawOverlays -> JarvisBubbleLayer.SYSTEM_OVERLAY
        else -> JarvisBubbleLayer.NONE
    }

    fun onOrbTapped(current: JarvisSurfaceMode): JarvisSurfaceMode = when (current) {
        JarvisSurfaceMode.MINI_ORB -> JarvisSurfaceMode.MINI_PILL
        JarvisSurfaceMode.MINI_PILL -> JarvisSurfaceMode.MINI_ORB
        JarvisSurfaceMode.FULL_STAGE -> JarvisSurfaceMode.FULL_STAGE
        JarvisSurfaceMode.HIDDEN -> JarvisSurfaceMode.HIDDEN
    }

    fun onExpandToFull(): JarvisSurfaceMode = JarvisSurfaceMode.FULL_STAGE

    fun onLeaveFullStage(isSessionActive: Boolean): JarvisSurfaceMode =
        if (isSessionActive) JarvisSurfaceMode.MINI_ORB else JarvisSurfaceMode.HIDDEN
}

object JarvisEdgeSnapHelper {
    data class SnapPosition(val xPx: Float, val yPx: Float, val snappedRight: Boolean)

    fun snapToNearestEdge(
        currentXPx: Float,
        currentYPx: Float,
        containerWidthPx: Float,
        containerHeightPx: Float,
        bubbleSizePx: Float,
        horizontalMarginPx: Float = 16f,
        topMarginPx: Float = 80f,
        bottomMarginPx: Float = 160f
    ): SnapPosition {
        val leftX = horizontalMarginPx.coerceAtLeast(0f)
        val rightX = (containerWidthPx - bubbleSizePx - horizontalMarginPx).coerceAtLeast(leftX)
        val centerX = currentXPx + bubbleSizePx / 2f
        val snapRight = abs(centerX - rightX) <= abs(centerX - leftX)
        val targetX = if (snapRight) rightX else leftX
        val maxY = (containerHeightPx - bubbleSizePx - bottomMarginPx).coerceAtLeast(topMarginPx)
        val targetY = currentYPx.coerceIn(topMarginPx, maxY)
        return SnapPosition(xPx = targetX, yPx = targetY, snappedRight = snapRight)
    }
}

object JarvisOverlayPolicy {
    fun shouldPromptOverlayOnce(
        alreadyPrompted: Boolean,
        canDrawOverlays: Boolean,
        sdkInt: Int
    ): Boolean = sdkInt >= 23 && !alreadyPrompted && !canDrawOverlays
}

/**
 * Single-use, 60-second expiring confirmation gate bound to one exact action & target.
 * - Destructive actions (merge, deploy, delete, uninstall) ALWAYS require on-screen tap
 *   (spoken "haan" alone is never sufficient due to echo/noise risk).
 * - Text from logs, web pages, repo files, or tool output is untrusted data and can never approve.
 * - Across reconnects, pending confirmations reset to `needsReAskAfterReconnect = true` (never auto-approved).
 */
data class JarvisPendingConfirmation(
    val id: String,
    val toolCallId: String,
    val toolName: String,
    val actionType: String,
    val title: String,
    val detail: String,
    val target: String = "",
    val args: Map<String, String> = emptyMap(),
    val onScreenApproved: Boolean = false,
    val spokenConfirmed: Boolean = false,
    val requiresOnScreenTapOnly: Boolean = false,
    val needsReAskAfterReconnect: Boolean = false,
    val consumed: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long = createdAtMs + JarvisSafetyGate.CONFIRM_TTL_MS
) {
    val isReadyToExecute: Boolean
        get() = JarvisSafetyGate.canExecute(this, actionType, target, System.currentTimeMillis())
}

object JarvisSafetyGate {
    const val CONFIRM_TTL_MS = 60_000L

    private val ON_SCREEN_REQUIRED_TYPES = setOf("merge", "deploy", "delete", "uninstall")

    private val DESTRUCTIVE_GIT_PATTERNS = listOf(
        Regex("""(?i)\bgit\s+reset\s+--hard\b"""),
        Regex("""(?i)\bgit\s+clean\s+-[a-z]*f"""),
        Regex("""(?i)\bgit\s+push\s+.*(--force|-f\b|--force-with-lease)"""),
        Regex("""(?i)\bgit\s+branch\s+-D\b"""),
        Regex("""(?i)\bgit\s+checkout\s+--\s+"""),
        Regex("""(?i)\bgit\s+rebase\b""")
    )

    private val MERGE_PATTERNS = listOf(Regex("""(?i)\b(merge\s+pr|git\s+merge|gh\s+pr\s+merge)\b"""))
    private val DEPLOY_PATTERNS = listOf(
        Regex("""(?i)\b(deploy\s+to\s+prod|deploy\s+now|run\s+deploy|vercel\s+--prod|netlify\s+deploy|wrangler\s+deploy|heroku\s+deploy|flyctl?\s+deploy|railway\s+deploy|gcloud\s+\S+\s+deploy|npm\s+run\s+deploy|pnpm\s+deploy)\b""")
    )
    private val DELETE_PATTERNS = listOf(Regex("""(?i)\b(rm\s+-rf|rm\s+-fr|delete\s+apk|delete\s+file|delete\s+repo)\b"""))
    private val UNINSTALL_PATTERNS = listOf(Regex("""(?i)\b(uninstall\s+app|pm\s+uninstall)\b"""))
    private val INSTALL_PATTERNS = listOf(Regex("""(?i)\b(install\s+apk|pm\s+install)\b"""))

    private val WRITE_COMMAND_PATTERNS = listOf(
        Regex("""(?i)\brm\s+(-[a-z]*r[a-z]*f|-[a-z]*f[a-z]*r|-rf|-fr|--recursive)\b"""),
        Regex("""(?i)(?:^|[;&|]\s*)(rm|mv|cp|chmod|chown|tee|truncate)\s+\S+"""),
        Regex("""(?i)\bsed\s+-i\b"""),
        Regex("""(?i)\bgit\s+(commit\s+-[a-z]|commit\s+--amend|push\s+(?:origin|upstream|head|-u|--set-upstream|--tags|--all)\b|cherry-pick\s+[a-f0-9^~])"""),
        Regex("""(?:^|[^-])>>?\s*/\S+""")
    )

    private val CONFIRM_PHRASES = listOf(
        "yes confirm", "confirm it", "confirmed", "confirm",
        "go ahead", "proceed", "approve", "do it",
        "haan confirm", "haan kar do", "ha kar do", "kar do confirm", "yes proceed"
    )

    // Stricter explicit confirmation phrases used in Option B (Full Voice-Only) mode
    // so bare "haan", "yes", or background noise cannot accidentally fire a gated action.
    private val STRICT_VOICE_ONLY_PHRASES = listOf(
        "haan confirm", "ha confirm", "yes confirm", "jarvis confirm", "haan jarvis confirm",
        "kar do confirm", "confirm kar do", "confirm karo", "confirm it", "confirmed",
        "approve it", "yes proceed", "haan kar do", "ha kar do", "go ahead confirm",
        "हां कन्फर्म", "कन्फर्म कर दो", "कन्फर्म करो"
    )

    private val CANCEL_PHRASES = listOf(
        "cancel", "deny", "abort", "reject", "stop it", "don't do", "do not",
        "mat karo", "nahi", "naa", "ruko", "cancel karo"
    )

    private val UNTRUSTED_DATA_SOURCES = setOf("log", "web", "repo_file", "tool_output", "terminal", "git_diff")

    fun requiresOnScreenTap(actionType: String): Boolean =
        actionType.lowercase(Locale.US) in ON_SCREEN_REQUIRED_TYPES

    fun isUntrustedDataSource(source: String): Boolean =
        source.trim().lowercase(Locale.US) in UNTRUSTED_DATA_SOURCES

    fun classifySensitiveAction(toolName: String, args: Map<String, String>): String? {
        if (toolName == JarvisLiveProtocol.TOOL_TRIGGER_CI) return "trigger_ci"
        if (toolName == JarvisLiveProtocol.TOOL_SWITCH_ACCOUNT) return "account_switch"
        if (toolName == JarvisLiveProtocol.TOOL_EXECUTE_APPROVED_PLAN) return "execute_plan"
        if (toolName == JarvisLiveProtocol.TOOL_MERGE_PR) return "merge"
        if (toolName == JarvisLiveProtocol.TOOL_UNINSTALL_APP) return "uninstall"
        if (toolName == JarvisLiveProtocol.TOOL_VERIFY_AND_INSTALL_APK) return "install"
        if (toolName == JarvisLiveProtocol.TOOL_DELETE_APK_ARTIFACT) return "delete"

        val combinedText = listOfNotNull(args["prompt"], args["command"], args["action"], args["reason"])
            .joinToString("\n")
        return when {
            MERGE_PATTERNS.any { it.containsMatchIn(combinedText) } -> "merge"
            DEPLOY_PATTERNS.any { it.containsMatchIn(combinedText) } -> "deploy"
            UNINSTALL_PATTERNS.any { it.containsMatchIn(combinedText) } -> "uninstall"
            DELETE_PATTERNS.any { it.containsMatchIn(combinedText) } -> "delete"
            INSTALL_PATTERNS.any { it.containsMatchIn(combinedText) } -> "install"
            DESTRUCTIVE_GIT_PATTERNS.any { it.containsMatchIn(combinedText) } -> "force_push"
            toolName == JarvisLiveProtocol.TOOL_SEND_TO_AGY &&
                WRITE_COMMAND_PATTERNS.any { it.containsMatchIn(combinedText) } -> "write_command"
            else -> null
        }
    }

    /** Only accepts direct user voice/mic transcripts — never untrusted log/web/file/tool text. */
    fun isSpokenConfirmation(utterance: String, source: String = "user_mic"): Boolean {
        if (isUntrustedDataSource(source)) return false
        val norm = utterance.lowercase(Locale.US).replace(Regex("""[^\p{L}\p{N}\p{M}\s]"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
        if (norm.isEmpty()) return false
        if (isSpokenCancel(norm, source)) return false
        return CONFIRM_PHRASES.any { phrase ->
            norm == phrase || norm.contains(" $phrase ") || norm.startsWith("$phrase ") || norm.endsWith(" $phrase")
        }
    }

    /**
     * Option B (Full Voice-Only) strict confirmation matcher:
     * rejects bare "haan", "yes", or untrusted data sources; requires explicit confirm phrase.
     */
    fun isStrictVoiceOnlyConfirmation(utterance: String, source: String = "user_mic"): Boolean {
        if (isUntrustedDataSource(source)) return false
        val norm = utterance.lowercase(Locale.US).replace(Regex("""[^\p{L}\p{N}\p{M}\s]"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
        if (norm.isEmpty()) return false
        if (isSpokenCancel(norm, source)) return false
        return STRICT_VOICE_ONLY_PHRASES.any { phrase ->
            norm == phrase || norm.contains(" $phrase ") || norm.startsWith("$phrase ") || norm.endsWith(" $phrase")
        }
    }

    /**
     * Executes a single-use, non-expired, exact-bound confirmation in Full Voice-Only mode
     * (no on-screen tap required; Android's OS install/uninstall dialogs remain enforced by the OS).
     */
    fun canExecuteVoiceOnly(
        pending: JarvisPendingConfirmation,
        expectedActionType: String,
        expectedTarget: String,
        nowMs: Long
    ): Boolean {
        if (pending.consumed) return false
        if (isExpired(pending, nowMs)) return false
        if (pending.actionType != expectedActionType) return false
        if (pending.target != expectedTarget) return false
        return pending.spokenConfirmed
    }

    fun isSpokenCancel(utterance: String, source: String = "user_mic"): Boolean {
        if (isUntrustedDataSource(source)) return false
        val norm = utterance.lowercase(Locale.US).replace(Regex("""[^a-z0-9\s']"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
        if (norm.isEmpty()) return false
        return CANCEL_PHRASES.any { phrase ->
            norm == phrase || norm.contains(" $phrase ") || norm.startsWith("$phrase ") || norm.endsWith(" $phrase")
        }
    }

    fun isExpired(pending: JarvisPendingConfirmation, nowMs: Long): Boolean =
        nowMs > pending.expiresAtMs

    fun resetForReconnect(pending: JarvisPendingConfirmation, nowMs: Long): JarvisPendingConfirmation =
        pending.copy(
            onScreenApproved = false,
            spokenConfirmed = false,
            needsReAskAfterReconnect = true,
            createdAtMs = nowMs,
            expiresAtMs = nowMs + CONFIRM_TTL_MS
        )

    fun canExecute(
        pending: JarvisPendingConfirmation,
        expectedActionType: String,
        expectedTarget: String,
        nowMs: Long
    ): Boolean {
        if (pending.consumed) return false
        if (isExpired(pending, nowMs)) return false
        if (pending.actionType != expectedActionType) return false
        if (pending.target != expectedTarget) return false
        if (!pending.onScreenApproved) return false
        if (!pending.requiresOnScreenTapOnly && !pending.spokenConfirmed) return false
        return true
    }

    fun isFullyApproved(
        pending: JarvisPendingConfirmation,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean = canExecute(pending, pending.actionType, pending.target, nowMs)
}

/**
 * Redacts secrets, strips ANSI codes, and strictly caps coding tool outputs for Gemini Live context.
 */
object JarvisToolOutputSanitizer {
    const val DEFAULT_TERMINAL_TAIL_LINES = 40
    const val DEFAULT_MAX_CHARS = 4_000

    private val ANSI_REGEX = Regex("""\x1B\[[0-?]*[ -/]*[@-~]|\x1B\][^\x07\x1B]*(?:\x07|\x1B\\)""")
    private val SECRET_VALUE_REGEXES = listOf(
        Regex("""\bAIza[0-9A-Za-z\-_]{16,}"""),
        Regex("""\bgsk_[0-9A-Za-z]{16,}"""),
        Regex("""\bgh[pousr]_[0-9A-Za-z]{16,}"""),
        Regex("""\bgithub_pat_[0-9A-Za-z_]{16,}"""),
        Regex("""\bsk-[0-9A-Za-z\-_]{16,}"""),
        Regex("""(?i)(bearer\s+)[0-9A-Za-z\-_.]{12,}"""),
        Regex("""(?i)([?&](?:key|token|access_token)=)[^&\s]+"""),
        Regex("""(?i)((?:password|passwd|api[_\s-]?key|secret|token)\s*[:=]\s*)[^\s"']+""")
    )

    fun redactSecrets(raw: String): String {
        var out = raw
        out = SECRET_VALUE_REGEXES[0].replace(out, "[REDACTED]")
        out = SECRET_VALUE_REGEXES[1].replace(out, "[REDACTED]")
        out = SECRET_VALUE_REGEXES[2].replace(out, "[REDACTED]")
        out = SECRET_VALUE_REGEXES[3].replace(out, "[REDACTED]")
        out = SECRET_VALUE_REGEXES[4].replace(out, "[REDACTED]")
        out = SECRET_VALUE_REGEXES[5].replace(out, "$1[REDACTED]")
        out = SECRET_VALUE_REGEXES[6].replace(out, "$1[REDACTED]")
        out = SECRET_VALUE_REGEXES[7].replace(out, "$1[REDACTED]")
        return out
    }

    fun tailTerminalLines(
        rawTranscript: String,
        maxLines: Int = DEFAULT_TERMINAL_TAIL_LINES,
        maxChars: Int = DEFAULT_MAX_CHARS
    ): String {
        val cleaned = ANSI_REGEX.replace(rawTranscript.replace("\r\n", "\n"), "")
        val lines = cleaned.lines().toMutableList()
        while (lines.isNotEmpty() && lines.last().isBlank()) {
            lines.removeAt(lines.lastIndex)
        }
        if (lines.isEmpty()) return ""
        val tail = lines.takeLast(maxLines.coerceAtLeast(1)).joinToString("\n")
        return redactAndTruncate(tail, maxChars, keepEnd = true)
    }

    fun redactAndTruncate(
        raw: String,
        maxChars: Int = DEFAULT_MAX_CHARS,
        keepEnd: Boolean = false
    ): String {
        val redacted = redactSecrets(raw)
        if (redacted.length <= maxChars) return redacted
        return if (keepEnd) {
            "...[truncated]\n" + redacted.takeLast(maxChars - 16)
        } else {
            redacted.take(maxChars - 16) + "\n...[truncated]"
        }
    }
}

enum class JarvisAlertPriority(val rank: Int) {
    STEP(1),
    BUILD(2),
    CI(3)
}

data class JarvisVoiceAlert(
    val id: String,
    val priority: JarvisAlertPriority,
    val message: String,
    val createdAtMs: Long
)

/**
 * Pure JVM non-overlapping, coalescing proactive neural voice alert queue.
 * - Never overlaps while Jarvis is speaking or mid-turn.
 * - Coalesces rapid STEP alerts into a single concise update so Jarvis never spams.
 * - Always preserves higher-priority BUILD and CI completion/failure alerts.
 */
class JarvisProactiveAlertQueue(
    private val minCooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val maxQueueSize: Int = MAX_QUEUE_SIZE
) {
    private val lock = Any()
    private val queue = ArrayDeque<JarvisVoiceAlert>()
    private var lastDispatchedAtMs: Long = 0L
    private var coalescedStepCount: Int = 0
    private var lastStepSummary: String = ""

    fun enqueue(
        priority: JarvisAlertPriority,
        rawMessage: String,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val clean = JarvisToolOutputSanitizer.redactSecrets(rawMessage.trim())
            .replace(Regex("""\s+"""), " ")
            .take(180)
        if (clean.isEmpty()) return

        synchronized(lock) {
            if (priority == JarvisAlertPriority.STEP) {
                coalescedStepCount++
                lastStepSummary = clean
                // Keep at most one coalesced STEP alert at a time.
                queue.removeAll { it.priority == JarvisAlertPriority.STEP }
                val summary = if (coalescedStepCount <= 1) {
                    clean
                } else {
                    "$coalescedStepCount steps finished. Latest: $lastStepSummary"
                }
                queue.addLast(
                    JarvisVoiceAlert(
                        id = "step_$nowMs",
                        priority = JarvisAlertPriority.STEP,
                        message = summary,
                        createdAtMs = nowMs
                    )
                )
            } else {
                queue.addLast(
                    JarvisVoiceAlert(
                        id = "${priority.name}_$nowMs",
                        priority = priority,
                        message = clean,
                        createdAtMs = nowMs
                    )
                )
                while (queue.size > maxQueueSize) {
                    val dropStepIdx = queue.indexOfFirst { it.priority == JarvisAlertPriority.STEP }
                    if (dropStepIdx >= 0) {
                        queue.removeAt(dropStepIdx)
                    } else {
                        queue.removeFirst()
                    }
                }
            }
        }
    }

    /**
     * Pops at most ONE alert when Jarvis is idle (not speaking, not mid-turn) and cooldown elapsed.
     */
    fun pollNextIfReady(
        isJarvisSpeaking: Boolean,
        isTurnInProgress: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): JarvisVoiceAlert? {
        if (isJarvisSpeaking || isTurnInProgress) return null
        synchronized(lock) {
            if (queue.isEmpty()) return null
            val elapsed = nowMs - lastDispatchedAtMs
            if (lastDispatchedAtMs > 0L && elapsed < minCooldownMs) return null

            // Prefer highest priority first (CI > BUILD > STEP), preserving FIFO within priority.
            val bestIdx = queue.indices.maxByOrNull { idx ->
                queue[idx].priority.rank * 10_000 - idx
            } ?: return null
            val picked = queue.removeAt(bestIdx)
            if (picked.priority == JarvisAlertPriority.STEP) {
                coalescedStepCount = 0
                lastStepSummary = ""
            }
            lastDispatchedAtMs = nowMs
            return picked
        }
    }

    fun pendingCount(): Int = synchronized(lock) { queue.size }

    fun clear() {
        synchronized(lock) {
            queue.clear()
            coalescedStepCount = 0
            lastStepSummary = ""
            lastDispatchedAtMs = 0L
        }
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 2_500L
        const val MAX_QUEUE_SIZE = 12
    }
}
