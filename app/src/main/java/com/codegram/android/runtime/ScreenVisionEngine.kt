package com.codegram.android.runtime

/**
 * Pure JVM-testable controller & math engine for real live screen vision streamed to Gemini Live.
 *
 * Enforces strict performance & privacy invariants:
 * - Strict **1 FPS** frame emission cap ([FRAME_INTERVAL_MS] = 1_000ms).
 * - Downscaled JPEG width `<= 720px` ([MAX_WIDTH_PX]), quality `65%` ([JPEG_QUALITY]).
 * - Static-frame pixel hash skip (zero wasted encode/upload on unchanged screens).
 * - Deterministic state machine guaranteeing `isPrivacyDotVisible == false` on stop/error/disconnect.
 */
class ScreenVisionEngine {
    enum class Mode(val label: String) {
        IDLE("Off"),
        REQUESTING_CONSENT("Requesting consent"),
        ACTIVE_PROJECTION("Live screen"),
        ACTIVE_PIXEL_COPY("In-app snapshot"),
        STOPPED("Stopped"),
        ERROR("Error")
    }

    data class Snapshot(
        val mode: Mode = Mode.IDLE,
        val isPrivacyDotVisible: Boolean = false,
        val framesSent: Long = 0L,
        val framesSkipped: Long = 0L,
        val lastError: String = ""
    )

    @Volatile
    private var snapshot = Snapshot()

    fun current(): Snapshot = snapshot

    fun isPrivacyDotVisible(): Boolean = snapshot.isPrivacyDotVisible

    @Synchronized
    fun onRequestConsent(): Snapshot {
        snapshot = snapshot.copy(mode = Mode.REQUESTING_CONSENT, isPrivacyDotVisible = false, lastError = "")
        return snapshot
    }

    @Synchronized
    fun onProjectionStarted(): Snapshot {
        snapshot = Snapshot(mode = Mode.ACTIVE_PROJECTION, isPrivacyDotVisible = true, framesSent = 0L, framesSkipped = 0L, lastError = "")
        return snapshot
    }

    @Synchronized
    fun onPixelCopyStarted(): Snapshot {
        snapshot = snapshot.copy(mode = Mode.ACTIVE_PIXEL_COPY, isPrivacyDotVisible = true, lastError = "")
        return snapshot
    }

    @Synchronized
    fun onFrameSent(): Snapshot {
        snapshot = snapshot.copy(framesSent = snapshot.framesSent + 1L)
        return snapshot
    }

    @Synchronized
    fun onFrameSkipped(): Snapshot {
        snapshot = snapshot.copy(framesSkipped = snapshot.framesSkipped + 1L)
        return snapshot
    }

    @Synchronized
    fun onStopped(): Snapshot {
        snapshot = snapshot.copy(mode = Mode.STOPPED, isPrivacyDotVisible = false)
        return snapshot
    }

    @Synchronized
    fun onDisconnected(): Snapshot {
        snapshot = Snapshot(mode = Mode.IDLE, isPrivacyDotVisible = false)
        return snapshot
    }

    @Synchronized
    fun onError(reason: String): Snapshot {
        snapshot = snapshot.copy(
            mode = Mode.ERROR,
            isPrivacyDotVisible = false,
            lastError = reason.trim().take(120)
        )
        return snapshot
    }

    companion object {
        const val MAX_WIDTH_PX = 720
        const val JPEG_QUALITY = 65
        const val FRAME_INTERVAL_MS = 1_000L // Strict 1 FPS cap

        /**
         * Computes aspect-ratio-preserving even dimensions capped at [maxWidth] pixels wide.
         * Never upscales smaller frames and always returns positive even dimensions (`>= 2`).
         */
        fun computeDownscaledSize(
            srcWidth: Int,
            srcHeight: Int,
            maxWidth: Int = MAX_WIDTH_PX
        ): Pair<Int, Int> {
            val safeW = srcWidth.coerceAtLeast(2)
            val safeH = srcHeight.coerceAtLeast(2)
            val safeMax = maxWidth.coerceAtLeast(2)
            if (safeW <= safeMax) {
                val ew = ((safeW / 2) * 2).coerceAtLeast(2)
                val eh = ((safeH / 2) * 2).coerceAtLeast(2)
                return ew to eh
            }
            val scale = safeMax.toDouble() / safeW.toDouble()
            val outW = ((safeMax / 2) * 2).coerceAtLeast(2)
            val outH = (((safeH.toDouble() * scale).toInt() / 2) * 2).coerceAtLeast(2)
            return outW to outH
        }

        /**
         * Strict 1 FPS emission throttle gate.
         */
        fun shouldEmitFrame(
            lastEmitMs: Long,
            nowMs: Long,
            minIntervalMs: Long = FRAME_INTERVAL_MS
        ): Boolean {
            if (lastEmitMs <= 0L) return true
            return (nowMs - lastEmitMs) >= minIntervalMs.coerceAtLeast(200L)
        }

        /**
         * Delegates to [JarvisFrameChangeDetector] so live vision & tests share one fast hash.
         */
        fun computePixelHash(samples: IntArray): Long = JarvisFrameChangeDetector.computeSignature(samples)

        fun hasFrameChanged(
            previousHash: Long?,
            currentHash: Long,
            force: Boolean = false,
            minChangedBits: Int = 2
        ): Boolean = JarvisFrameChangeDetector.shouldSendFrame(
            previousHash = previousHash,
            currentHash = currentHash,
            forceSend = force,
            minChangedBits = minChangedBits
        )
    }
}
