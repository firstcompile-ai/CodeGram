package com.codegram.android.runtime

import java.util.Locale

/**
 * Floating bubble appearance style (selectable in Jarvis Settings -> Orb & Bubble).
 */
enum class JarvisBubbleFaceStyle(val id: String, val label: String) {
    CYBER_VISOR("cyber_visor", "Cyber Visor"),
    MINI_BOT("mini_bot", "Mini Bot"),
    CLASSIC_ORB("classic_orb", "Classic Orb");

    companion object {
        fun fromId(raw: String?): JarvisBubbleFaceStyle =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: CYBER_VISOR
    }
}

/**
 * Live screen-vision state reflected directly on Jarvis's eyes & notification status.
 */
enum class JarvisVisionState(val label: String, val isEyesOpen: Boolean) {
    OFF("Eyes closed", false),
    REQUESTING_PERMISSION("Requesting screen access", false),
    WATCHING("Watching screen", true),
    THROTTLED_WARM("Watching (cool mode)", true),
    THERMAL_PAUSED("Paused (cooling down)", false),
    SCREEN_OFF_PAUSED("Paused (screen off)", false)
}

/**
 * Real-time micro-expression mood rendered on Cyber Visor & Mini Bot faces.
 */
enum class JarvisFaceMood(val label: String) {
    SLEEP("Sleep"),
    NEUTRAL("Calm"),
    LISTENING("Listening"),
    THINKING("Thinking"),
    SPEAKING("Speaking"),
    HAPPY("Happy"),
    SAD("Empathy"),
    ANGRY("Alert"),
    SURPRISED("Surprised"),
    CONFUSED("Confused"),
    THERMAL_PAUSED("Cooling")
}

/**
 * Pure JVM thermal & battery safety policy guaranteeing Jarvis screen vision
 * never overheats the phone.
 */
object JarvisThermalPolicy {
    const val TEMP_WARM_C = 39.0f
    const val TEMP_HOT_C = 42.0f
    const val INTERVAL_NORMAL_MS = 1_000L
    const val INTERVAL_IDLE_MS = 2_500L
    const val INTERVAL_WARM_MS = 3_000L
    const val IDLE_UNCHANGED_STREAK_THRESHOLD = 4
    const val MAX_FRAME_EDGE_PX = 720
    const val JPEG_QUALITY = 65
    const val DEFAULT_AUTO_OFF_SEC = 180

    // Matches android.os.PowerManager THERMAL_STATUS_* constants for pure JVM testing.
    const val THERMAL_STATUS_NONE = 0
    const val THERMAL_STATUS_LIGHT = 1
    const val THERMAL_STATUS_MODERATE = 2
    const val THERMAL_STATUS_SEVERE = 3

    data class Decision(
        val visionState: JarvisVisionState,
        val nextIntervalMs: Long,
        val shouldPauseCapture: Boolean,
        val reason: String
    )

    fun evaluate(
        batteryTempC: Float,
        thermalStatus: Int,
        screenInteractive: Boolean,
        unchangedStreak: Int
    ): Decision {
        if (!screenInteractive) {
            return Decision(
                visionState = JarvisVisionState.SCREEN_OFF_PAUSED,
                nextIntervalMs = INTERVAL_WARM_MS,
                shouldPauseCapture = true,
                reason = "Screen turned off"
            )
        }
        if (thermalStatus >= THERMAL_STATUS_SEVERE || (batteryTempC > 0f && batteryTempC >= TEMP_HOT_C)) {
            return Decision(
                visionState = JarvisVisionState.THERMAL_PAUSED,
                nextIntervalMs = INTERVAL_WARM_MS,
                shouldPauseCapture = true,
                reason = if (batteryTempC >= TEMP_HOT_C) {
                    "Phone temp ${"%.1f".format(Locale.US, batteryTempC)}C reached cool guard"
                } else {
                    "Device thermal status severe ($thermalStatus)"
                }
            )
        }
        if (thermalStatus >= THERMAL_STATUS_LIGHT || (batteryTempC > 0f && batteryTempC >= TEMP_WARM_C)) {
            return Decision(
                visionState = JarvisVisionState.THROTTLED_WARM,
                nextIntervalMs = INTERVAL_WARM_MS,
                shouldPauseCapture = false,
                reason = "Warm throttle active (status=$thermalStatus temp=${"%.1f".format(Locale.US, batteryTempC)}C)"
            )
        }
        val interval = if (unchangedStreak >= IDLE_UNCHANGED_STREAK_THRESHOLD) {
            INTERVAL_IDLE_MS
        } else {
            INTERVAL_NORMAL_MS
        }
        return Decision(
            visionState = JarvisVisionState.WATCHING,
            nextIntervalMs = interval,
            shouldPauseCapture = false,
            reason = "Normal cool cadence"
        )
    }
}

/**
 * Lightweight 64-bit frame signature checker so identical static screens skip JPEG encode & upload.
 */
object JarvisFrameChangeDetector {
    /**
     * Computes a compact 64-bit difference hash over a sampled luminance grid (8x8 = 64 cells).
     */
    fun computeSignature(samples: IntArray): Long {
        if (samples.isEmpty()) return 0L
        var sum = 0L
        for (v in samples) sum += (v and 0xFF)
        val avg = sum / samples.size.toLong()
        var hash = 0L
        val limit = minOf(samples.size, 64)
        for (i in 0 until limit) {
            if ((samples[i] and 0xFF).toLong() >= avg) {
                hash = hash or (1L shl i)
            }
        }
        return hash
    }

    fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /**
     * Returns true when a frame should be JPEG-encoded and sent to Gemini Live.
     * Skips static/near-identical screens (<= [minChangedBits] differing cells) unless [forceSend].
     */
    fun shouldSendFrame(
        previousHash: Long?,
        currentHash: Long,
        forceSend: Boolean = false,
        minChangedBits: Int = 2
    ): Boolean {
        if (forceSend || previousHash == null) return true
        return hammingDistance(previousHash, currentHash) >= minChangedBits
    }
}

/**
 * Pure JVM zero-cost emotion cue detector and mood resolver for Jarvis's robotic face.
 * Combines live connection state, vision state, thermal guard, tool outcomes, and
 * Gemini Live output transcript sentiment cues (English + Hinglish).
 */
object JarvisEmotionClassifier {
    const val REACTION_HOLD_MS = 3_800L

    private val HAPPY_TERMS = listOf(
        "awesome", "great", "perfect", "done!", "success", "congrats", "nice", "yay", "haha", "smile",
        "shaandar", "shandar", "badhiya", "zabardast", "mast", "wah", "khush", "balle", "ho gaya", "ban gaya", "mil gaya", "pass ho"
    )
    private val SAD_TERMS = listOf(
        "sorry", "unfortunately", "sad", "apologize", "couldn't", "cannot", "unable",
        "maaf", "afsos", "dukh", "nahi ho paya", "nahi mila", "sorry bro", "problem hui"
    )
    private val ANGRY_TERMS = listOf(
        "danger", "blocked", "warning", "critical", "error", "failed", "crash", "fatal", "denied",
        "gussa", "galat", "khatra", "ruk", "rok diya", "band karo", "fail ho"
    )
    private val SURPRISED_TERMS = listOf(
        "whoa", "wow", "unexpected", "suddenly", "amazing", "incredible", "unbelievable",
        "arre", "arey", "baap re", "kamaal", "sach mein", "oh!"
    )
    private val CONFUSED_TERMS = listOf(
        "unclear", "confused", "not sure", "maybe", "ambiguous", "hmm", "which one", "clarify",
        "samajh nahi", "confuse", "clear nahi", "kaunsa", "bata do kya"
    )

    fun detectCue(text: String): JarvisFaceMood? {
        val clean = text.trim().lowercase(Locale.US)
        if (clean.length < 3) return null
        return when {
            SURPRISED_TERMS.any { clean.contains(it) } -> JarvisFaceMood.SURPRISED
            ANGRY_TERMS.any { clean.contains(it) } -> JarvisFaceMood.ANGRY
            SAD_TERMS.any { clean.contains(it) } -> JarvisFaceMood.SAD
            CONFUSED_TERMS.any { clean.contains(it) } -> JarvisFaceMood.CONFUSED
            HAPPY_TERMS.any { clean.contains(it) } -> JarvisFaceMood.HAPPY
            else -> null
        }
    }

    fun resolveMood(
        connectionState: JarvisConnectionState,
        visionState: JarvisVisionState,
        isMuted: Boolean,
        reactionMood: JarvisFaceMood?,
        reactionExpiresAtMs: Long,
        nowMs: Long
    ): JarvisFaceMood {
        if (visionState == JarvisVisionState.THERMAL_PAUSED) return JarvisFaceMood.THERMAL_PAUSED
        if (connectionState == JarvisConnectionState.ERROR) return JarvisFaceMood.ANGRY
        if (reactionMood != null && nowMs < reactionExpiresAtMs) return reactionMood
        return when (connectionState) {
            JarvisConnectionState.THINKING,
            JarvisConnectionState.TOOL_RUNNING,
            JarvisConnectionState.CONNECTING,
            JarvisConnectionState.RESUMING -> JarvisFaceMood.THINKING
            JarvisConnectionState.SPEAKING -> JarvisFaceMood.SPEAKING
            JarvisConnectionState.LISTENING -> if (!visionState.isEyesOpen && isMuted) {
                JarvisFaceMood.SLEEP
            } else if (visionState.isEyesOpen) {
                JarvisFaceMood.LISTENING
            } else {
                JarvisFaceMood.NEUTRAL
            }
            else -> if (visionState.isEyesOpen) JarvisFaceMood.NEUTRAL else JarvisFaceMood.SLEEP
        }
    }
}

/**
 * Pure JVM voice-command detector for hands-free screen vision triggers without changing
 * the locked 36-tool Gemini Live declaration contract.
 */
object JarvisVisionVoiceTrigger {
    enum class Action {
        OPEN_ONCE,
        OPEN_LIVE,
        CLOSE
    }

    private val CLOSE_PHRASES = listOf(
        "dekhna band", "aankhein band", "aankhe band", "eyes close", "close your eyes",
        "stop watching", "stop looking", "screen dekhna band", "nazar hatao"
    )
    private val LIVE_OPEN_PHRASES = listOf(
        "dekhte raho", "aankhein kholo", "aankhe kholo", "open your eyes", "eyes open",
        "keep watching", "start watching", "live dekho", "continuous dekho"
    )
    private val ONCE_OPEN_PHRASES = listOf(
        "dekho screen", "screen dekho", "meri screen dekho", "look at my screen",
        "look at screen", "see my screen", "check my screen", "ye error dekho",
        "ye screen dekho", "what is on my screen", "what's on my screen", "screen par kya hai",
        "is screen ko dekho", "screen check karo", "zara dekho"
    )

    fun classify(utterance: String): Action? {
        val clean = utterance.trim().lowercase(Locale.US).replace(Regex("""\s+"""), " ")
        if (clean.length < 6) return null
        return when {
            CLOSE_PHRASES.any { clean.contains(it) } -> Action.CLOSE
            LIVE_OPEN_PHRASES.any { clean.contains(it) } -> Action.OPEN_LIVE
            ONCE_OPEN_PHRASES.any { clean.contains(it) } -> Action.OPEN_ONCE
            else -> null
        }
    }
}
