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
 * Dual-confirmation gate (spoken AND on-screen approval required) for sensitive Jarvis actions:
 * `trigger_ci`, destructive git operations, and write shell commands.
 */
data class JarvisPendingConfirmation(
    val id: String,
    val toolCallId: String,
    val toolName: String,
    val actionType: String,
    val title: String,
    val detail: String,
    val args: Map<String, String> = emptyMap(),
    val onScreenApproved: Boolean = false,
    val spokenConfirmed: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    val isReadyToExecute: Boolean get() = onScreenApproved && spokenConfirmed
}

object JarvisSafetyGate {
    private val DESTRUCTIVE_GIT_PATTERNS = listOf(
        Regex("""(?i)\bgit\s+reset\s+--hard\b"""),
        Regex("""(?i)\bgit\s+clean\s+-[a-z]*f"""),
        Regex("""(?i)\bgit\s+push\s+.*(--force|-f\b|--force-with-lease)"""),
        Regex("""(?i)\bgit\s+branch\s+-D\b"""),
        Regex("""(?i)\bgit\s+checkout\s+--\s+"""),
        Regex("""(?i)\bgit\s+rebase\b""")
    )

    private val WRITE_COMMAND_PATTERNS = listOf(
        Regex("""(?i)\brm\s+(-[a-z]*r[a-z]*f|-[a-z]*f[a-z]*r|-rf|-fr|--recursive)\b"""),
        Regex("""(?i)\b(rm|mv|cp|chmod|chown|tee|truncate)\s+"""),
        Regex("""(?i)\bsed\s+-i\b"""),
        Regex("""(?i)\bgit\s+(commit|push|merge|cherry-pick)\b"""),
        Regex("""(?:^|[^-])>{1,2}\s*\S+""")
    )

    private val CONFIRM_PHRASES = listOf(
        "yes confirm", "confirm it", "confirmed", "confirm",
        "go ahead", "proceed", "approve", "do it",
        "haan confirm", "haan kar do", "ha kar do", "kar do confirm", "yes proceed"
    )

    private val CANCEL_PHRASES = listOf(
        "cancel", "deny", "abort", "reject", "stop it", "don't do", "do not",
        "mat karo", "nahi", "naa", "ruko", "cancel karo"
    )

    fun classifySensitiveAction(toolName: String, args: Map<String, String>): String? {
        if (toolName == JarvisLiveProtocol.TOOL_TRIGGER_CI) {
            return "trigger_ci"
        }
        val combinedText = listOfNotNull(args["prompt"], args["command"], args["action"])
            .joinToString("\n")
        if (DESTRUCTIVE_GIT_PATTERNS.any { it.containsMatchIn(combinedText) }) {
            return "destructive_git"
        }
        if (toolName == JarvisLiveProtocol.TOOL_SEND_TO_AGY &&
            WRITE_COMMAND_PATTERNS.any { it.containsMatchIn(combinedText) }
        ) {
            return "write_command"
        }
        return null
    }

    fun isSpokenConfirmation(utterance: String): Boolean {
        val norm = utterance.lowercase(Locale.US).replace(Regex("""[^a-z0-9\s]"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
        if (norm.isEmpty()) return false
        if (isSpokenCancel(norm)) return false
        return CONFIRM_PHRASES.any { phrase ->
            norm == phrase || norm.contains(" $phrase ") || norm.startsWith("$phrase ") || norm.endsWith(" $phrase")
        }
    }

    fun isSpokenCancel(utterance: String): Boolean {
        val norm = utterance.lowercase(Locale.US).replace(Regex("""[^a-z0-9\s']"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
        if (norm.isEmpty()) return false
        return CANCEL_PHRASES.any { phrase ->
            norm == phrase || norm.contains(" $phrase ") || norm.startsWith("$phrase ") || norm.endsWith(" $phrase")
        }
    }

    fun isFullyApproved(pending: JarvisPendingConfirmation): Boolean =
        pending.onScreenApproved && pending.spokenConfirmed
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
