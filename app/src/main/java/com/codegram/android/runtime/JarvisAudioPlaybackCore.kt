package com.codegram.android.runtime

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.roundToInt

/**
 * Immutable PCM payload tagged with a monotonic [turnId] and barge-in [epoch].
 * When [isEndOfTurn] is true, [data] is empty and signals normal tail drain (never flush/stop).
 */
class JarvisPcmTurnChunk(
    val turnId: Long,
    val epoch: Long,
    val data: ByteArray,
    val isEndOfTurn: Boolean = false
)

/**
 * Lightweight per-turn playback diagnostics emitted on turn end / interruption.
 */
data class JarvisTurnTelemetry(
    val turnId: Long,
    val underrunCount: Int,
    val droppedBytes: Long,
    val queuePeakMs: Long,
    val falseBargeInSuppressed: Int,
    val sampleRateHz: Int,
    val routeLabel: String,
    val writtenBytes: Long,
    val wasInterrupted: Boolean
) {
    fun toLogSummary(): String =
        "turn=$turnId sr=${sampleRateHz}Hz route=$routeLabel underruns=$underrunCount " +
            "dropped=${droppedBytes}B qPeak=${queuePeakMs}ms suppressedBargeIn=$falseBargeInSuppressed " +
            "written=${writtenBytes}B interrupted=$wasInterrupted"
}

/**
 * Shared constants tuned for smooth 24 kHz PCM16 mono playback on 4 GB+ Android devices
 * over jittery 5G / Wi-Fi links.
 */
object JarvisPlaybackBufferPolicy {
    const val SAMPLE_RATE_HZ = 24_000
    const val BYTES_PER_SAMPLE = 2
    const val BYTES_PER_MS = (SAMPLE_RATE_HZ * BYTES_PER_SAMPLE) / 1_000 // 48 bytes/ms
    const val PREBUFFER_MS = 160L
    const val PREBUFFER_BYTES = (PREBUFFER_MS * BYTES_PER_MS).toInt() // 7,680 bytes (~160ms)
    const val MIN_TRACK_BUFFER_BYTES = 38_400 // 800ms @ 24 kHz 16-bit mono
    const val MAX_QUEUE_BYTES = SAMPLE_RATE_HZ * BYTES_PER_SAMPLE * 30 // 30s bounded cap (~1.44 MB)
    const val WRITE_SLICE_BYTES = 4_800 // 100ms write slice: prompt interrupt, zero busy-spin
    const val FADE_OUT_MS = 20L
    const val RMS_UI_THROTTLE_MS = 50L
    const val MAX_TAIL_DRAIN_WAIT_MS = 1_500L

    fun bytesToMs(bytes: Long): Long = if (bytes <= 0L) 0L else bytes / BYTES_PER_MS.toLong()
    fun bytesToFrames(bytes: Long): Long = if (bytes <= 0L) 0L else bytes / BYTES_PER_SAMPLE.toLong()
    fun framesToMs(frames: Long): Long = if (frames <= 0L) 0L else (frames * 1_000L) / SAMPLE_RATE_HZ.toLong()
}

/**
 * Pure JVM linear fade-out helper for click-free barge-in / Stop transitions.
 * Strictly clamps PCM16 samples to [Short.MIN_VALUE, Short.MAX_VALUE] with zero overflow or NaN.
 */
object JarvisPcmFadeHelper {
    /**
     * Applies an in-place linear fade-out over the last [fadeMs] of [pcm16Le] up to [length] bytes.
     * Safe for odd byte counts, empty arrays, and extreme Short values.
     */
    fun applyFadeOutPcm16Le(
        pcm16Le: ByteArray,
        length: Int = pcm16Le.size,
        sampleRateHz: Int = JarvisPlaybackBufferPolicy.SAMPLE_RATE_HZ,
        fadeMs: Long = JarvisPlaybackBufferPolicy.FADE_OUT_MS
    ): Int {
        val usableLen = minOf(length, pcm16Le.size)
        val totalSamples = usableLen / 2
        if (totalSamples <= 0 || sampleRateHz <= 0 || fadeMs <= 0L) return 0
        val fadeSamples = ((sampleRateHz.toLong() * fadeMs) / 1_000L)
            .toInt()
            .coerceIn(1, totalSamples)
        val startSample = totalSamples - fadeSamples
        for (i in 0 until fadeSamples) {
            val sampleIndex = startSample + i
            val byteOffset = sampleIndex * 2
            val lo = pcm16Le[byteOffset].toInt() and 0xFF
            val hi = pcm16Le[byteOffset + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort().toInt()
            // Last sample ramps all the way to 0 for click-free stop.
            val remaining = (fadeSamples - 1 - i).coerceAtLeast(0)
            val gain = if (fadeSamples <= 1) 0f else remaining.toFloat() / (fadeSamples - 1).toFloat()
            val scaled = (sample.toFloat() * gain).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            pcm16Le[byteOffset] = (scaled and 0xFF).toByte()
            pcm16Le[byteOffset + 1] = ((scaled shr 8) and 0xFF).toByte()
        }
        return fadeSamples
    }

    /**
     * Generates a short PCM16 LE fade-out ramp from [lastSample] down to 0 so an abrupt
     * barge-in/stop can smoothly extinguish speaker output in 15–25ms.
     */
    fun buildFadeOutRamp(
        lastSample: Short,
        sampleRateHz: Int = JarvisPlaybackBufferPolicy.SAMPLE_RATE_HZ,
        fadeMs: Long = JarvisPlaybackBufferPolicy.FADE_OUT_MS
    ): ByteArray {
        if (sampleRateHz <= 0 || fadeMs <= 0L) return ByteArray(0)
        val samples = ((sampleRateHz.toLong() * fadeMs) / 1_000L).toInt().coerceIn(1, 2_400)
        val out = ByteArray(samples * 2)
        val start = lastSample.toInt()
        for (i in 0 until samples) {
            val gain = if (samples <= 1) 0f else (samples - 1 - i).toFloat() / (samples - 1).toFloat()
            val v = (start.toFloat() * gain).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }

    fun readLastSample(pcm16Le: ByteArray, length: Int = pcm16Le.size): Short {
        val usable = minOf(length, pcm16Le.size)
        if (usable < 2) return 0
        val idx = (usable / 2 - 1) * 2
        val lo = pcm16Le[idx].toInt() and 0xFF
        val hi = pcm16Le[idx + 1].toInt()
        return ((hi shl 8) or lo).toShort()
    }

    /**
     * Zero-allocation RMS calculation for PCM16 LE byte slices.
     */
    fun computePcm16RmsFast(pcm16Le: ByteArray, length: Int = pcm16Le.size): Float {
        val sampleCount = minOf(length, pcm16Le.size) / 2
        if (sampleCount <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        val byteEnd = sampleCount * 2
        while (i < byteEnd) {
            val lo = pcm16Le[i].toInt() and 0xFF
            val hi = pcm16Le[i + 1].toInt()
            val s = ((hi shl 8) or lo).toShort() / 32768.0
            sumSq += s * s
            i += 2
        }
        val rms = kotlin.math.sqrt(sumSq / sampleCount.toDouble())
        return if (rms.isNaN() || rms.isInfinite()) 0f else rms.toFloat().coerceIn(0f, 1f)
    }
}

/**
 * Thread-safe, bounded, monotonic `turnId` & `epoch`-isolated PCM jitter queue.
 *
 * Guarantees:
 * - Zero busy-spin (uses [ReentrantLock] + [Condition]).
 * - Atomic byte/chunk accounting under one lock (eliminates producer/consumer drain races).
 * - Pre-buffer jitter cushion (~160ms) before starting playback on turn onset, with immediate
 *   release if `markTurnComplete` arrives for a shorter utterance (zero hang on "Haan"/"OK").
 * - Strict `turnId` isolation: stale cancel/flush/complete calls can never touch a newer turn.
 * - Normal `markTurnComplete` never drops or flushes queued bytes.
 */
class JarvisTurnPlaybackQueue(
    private val prebufferBytes: Int = JarvisPlaybackBufferPolicy.PREBUFFER_BYTES,
    private val maxQueueBytes: Int = JarvisPlaybackBufferPolicy.MAX_QUEUE_BYTES
) {
    private val lock = ReentrantLock()
    private val notEmpty = lock.newCondition()
    private val queue = ArrayDeque<JarvisPcmTurnChunk>(64)

    private var activeTurnId: Long = 0L
    private var minValidTurnId: Long = 1L
    private var activeEpoch: Long = 0L
    private var openTurnId: Long = 0L
    private var prebufferSatisfiedForTurn: Boolean = false
    private var endOfTurnQueuedForTurn: Long = 0L
    private var queuedBytes: Long = 0L
    private var peakQueuedBytes: Long = 0L
    private var droppedBytes: Long = 0L
    private var closed: Boolean = false

    fun currentTurnId(): Long = lock.withLock { activeTurnId }
    fun currentEpoch(): Long = lock.withLock { activeEpoch }
    fun isChunkCurrent(turnId: Long, epoch: Long): Boolean = lock.withLock {
        epoch == activeEpoch && turnId >= minValidTurnId
    }

    fun hasPendingAudio(): Boolean = lock.withLock {
        queue.any { !it.isEndOfTurn }
    }

    fun hasPendingForTurn(turnId: Long): Boolean = lock.withLock {
        if (turnId <= 0L) return@withLock false
        queue.any { it.turnId == turnId && !it.isEndOfTurn }
    }

    fun queuedBytes(): Long = lock.withLock { queuedBytes }
    fun peakQueueMs(): Long = lock.withLock { JarvisPlaybackBufferPolicy.bytesToMs(peakQueuedBytes) }
    fun droppedBytes(): Long = lock.withLock { droppedBytes }

    /**
     * Starts a new monotonic playback turn if none is currently open (or forces a new one when requested).
     * Never flushes prior queued audio unless caller explicitly invokes [cancelIfCurrent].
     */
    fun beginOrGetActiveTurnId(forceNew: Boolean = false): Long = lock.withLock {
        if (forceNew || openTurnId == 0L || endOfTurnQueuedForTurn == openTurnId) {
            activeTurnId++
            openTurnId = activeTurnId
            prebufferSatisfiedForTurn = false
        }
        openTurnId
    }

    /**
     * Enqueues a PCM chunk tagged with [turnId] (defaults to active/new turn).
     * Returns false if closed or chunk belongs to a stale cancelled turn.
     */
    fun enqueue(pcm: ByteArray, turnId: Long? = null): Long {
        if (pcm.isEmpty()) return 0L
        lock.withLock {
            if (closed) return 0L
            val targetTurnId = when {
                turnId != null && turnId < minValidTurnId -> return 0L // stale cancelled turn rejected
                turnId != null && turnId > activeTurnId -> {
                    activeTurnId = turnId
                    openTurnId = turnId
                    prebufferSatisfiedForTurn = false
                    turnId
                }
                turnId != null -> {
                    if (endOfTurnQueuedForTurn == turnId) return 0L // already closed this turn
                    turnId
                }
                else -> {
                    if (openTurnId == 0L || endOfTurnQueuedForTurn == openTurnId) {
                        activeTurnId++
                        openTurnId = activeTurnId
                        prebufferSatisfiedForTurn = false
                    }
                    openTurnId
                }
            }

            // Enforce bounded memory by evicting oldest audio chunks ONLY as last resort.
            while (queuedBytes + pcm.size.toLong() > maxQueueBytes.toLong() && queue.isNotEmpty()) {
                val oldest = queue.removeFirst()
                if (!oldest.isEndOfTurn) {
                    val removed = oldest.data.size.toLong()
                    queuedBytes = (queuedBytes - removed).coerceAtLeast(0L)
                    droppedBytes += removed
                }
            }
            if (pcm.size.toLong() > maxQueueBytes.toLong()) {
                droppedBytes += pcm.size.toLong()
                return 0L
            }

            queue.addLast(JarvisPcmTurnChunk(turnId = targetTurnId, epoch = activeEpoch, data = pcm))
            queuedBytes += pcm.size.toLong()
            if (queuedBytes > peakQueuedBytes) peakQueuedBytes = queuedBytes

            if (!prebufferSatisfiedForTurn && queuedBytes >= prebufferBytes.toLong()) {
                prebufferSatisfiedForTurn = true
            }
            if (prebufferSatisfiedForTurn || queue.any { it.isEndOfTurn }) {
                notEmpty.signalAll()
            }
            return targetTurnId
        }
    }

    /**
     * Marks normal end-of-turn so queued PCM drains completely before signaling playback drained.
     * NEVER flushes or stops audio. Stale [turnId] calls are ignored safely.
     */
    fun markTurnComplete(turnId: Long?): Boolean = lock.withLock {
        if (closed) return false
        val target = turnId ?: openTurnId
        if (target <= 0L || target < minValidTurnId) return false
        if (endOfTurnQueuedForTurn == target) return false
        endOfTurnQueuedForTurn = target
        // Short utterance shorter than pre-buffer cushion must still play immediately!
        prebufferSatisfiedForTurn = true
        queue.addLast(JarvisPcmTurnChunk(turnId = target, epoch = activeEpoch, data = EMPTY_BYTES, isEndOfTurn = true))
        notEmpty.signalAll()
        return true
    }

    /**
     * Blocks until a playable chunk (after pre-buffer cushion or end-of-turn release) is available,
     * [timeoutMs] expires, or queue is closed.
     */
    fun pollNext(timeoutMs: Long = 200L): JarvisPcmTurnChunk? {
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(1L))
        lock.withLock {
            while (!closed) {
                val head = queue.firstOrNull()
                if (head != null) {
                    val ready = head.isEndOfTurn ||
                        prebufferSatisfiedForTurn ||
                        head.turnId < openTurnId ||
                        endOfTurnQueuedForTurn == head.turnId ||
                        queuedBytes >= prebufferBytes.toLong()
                    if (ready) {
                        val item = queue.removeFirst()
                        if (!item.isEndOfTurn) {
                            queuedBytes = (queuedBytes - item.data.size.toLong()).coerceAtLeast(0L)
                        }
                        if (!prebufferSatisfiedForTurn && !item.isEndOfTurn) {
                            prebufferSatisfiedForTurn = true
                        }
                        return item
                    }
                }
                val remainingNanos = deadlineNanos - System.nanoTime()
                if (remainingNanos <= 0L) return null
                notEmpty.awaitNanos(remainingNanos)
            }
            return null
        }
    }

    /**
     * Non-blocking snapshot poll used by deterministic unit tests.
     */
    fun tryPollReady(): JarvisPcmTurnChunk? = lock.withLock {
        val head = queue.firstOrNull() ?: return null
        val ready = head.isEndOfTurn ||
            prebufferSatisfiedForTurn ||
            head.turnId < openTurnId ||
            endOfTurnQueuedForTurn == head.turnId ||
            queuedBytes >= prebufferBytes.toLong()
        if (!ready) return null
        val item = queue.removeFirst()
        if (!item.isEndOfTurn) {
            queuedBytes = (queuedBytes - item.data.size.toLong()).coerceAtLeast(0L)
        }
        return item
    }

    /**
     * Strict turn-ID guarded cancellation for real user barge-in / Stop / disconnect.
     * If [expectedTurnId] is older than the currently active turn, this is a safe NO-OP.
     *
     * Returns true iff the cancellation actually bumped the epoch and cleared pending audio.
     */
    fun cancelIfCurrent(expectedTurnId: Long? = null): Boolean = lock.withLock {
        if (expectedTurnId != null && expectedTurnId > 0L && expectedTurnId < activeTurnId) {
            return false
        }
        activeEpoch++
        activeTurnId++
        minValidTurnId = activeTurnId
        openTurnId = 0L
        endOfTurnQueuedForTurn = 0L
        prebufferSatisfiedForTurn = false
        queue.clear()
        queuedBytes = 0L
        notEmpty.signalAll()
        return true
    }

    /**
     * Re-opens a previously closed queue cleanly for session restart.
     */
    fun resetForStart() = lock.withLock {
        closed = false
        queue.clear()
        queuedBytes = 0L
        peakQueuedBytes = 0L
        droppedBytes = 0L
        activeTurnId = 0L
        minValidTurnId = 1L
        openTurnId = 0L
        endOfTurnQueuedForTurn = 0L
        prebufferSatisfiedForTurn = false
    }

    fun shutdown() = lock.withLock {
        closed = true
        activeEpoch++
        queue.clear()
        queuedBytes = 0L
        openTurnId = 0L
        endOfTurnQueuedForTurn = 0L
        prebufferSatisfiedForTurn = false
        notEmpty.signalAll()
    }

    data class Counters(val peakQueueMs: Long, val droppedBytes: Long)

    fun snapshotCounters(reset: Boolean = false): Counters = lock.withLock {
        val snap = Counters(peakQueueMs = JarvisPlaybackBufferPolicy.bytesToMs(peakQueuedBytes), droppedBytes = droppedBytes)
        if (reset) {
            peakQueuedBytes = queuedBytes
            droppedBytes = 0L
        }
        snap
    }

    companion object {
        private val EMPTY_BYTES = ByteArray(0)
    }
}

/**
 * Pure JVM hardware-frame tracker converting cumulative written bytes and Android's
 * unsigned 32-bit `AudioTrack.getPlaybackHeadPosition()` into exact remaining playback frames/ms.
 */
class JarvisPlaybackFrameTracker(private val sampleRateHz: Int = JarvisPlaybackBufferPolicy.SAMPLE_RATE_HZ) {
    private var totalWrittenFrames: Long = 0L
    private var lastRawHead: Long = 0L
    private var totalHeadFrames: Long = 0L

    @Synchronized
    fun onBytesWritten(bytesWritten: Int) {
        if (bytesWritten <= 0) return
        totalWrittenFrames += (bytesWritten / JarvisPlaybackBufferPolicy.BYTES_PER_SAMPLE).toLong()
    }

    @Synchronized
    fun updatePlaybackHead(rawHeadPosition: Int): Long {
        // Android playbackHeadPosition is an unsigned 32-bit counter encoded in a signed Int.
        val unsignedHead = rawHeadPosition.toLong() and 0xFFFF_FFFFL
        if (unsignedHead < lastRawHead) {
            // Wrapped around 2^32 (or reset after flush); advance only on genuine wrap.
            val deltaWrap = (0x1_0000_0000L - lastRawHead) + unsignedHead
            if (deltaWrap < 0x1000_0000L) {
                totalHeadFrames += deltaWrap
            } else {
                // Track was reset/flushed back to 0.
                totalHeadFrames = unsignedHead
            }
        } else {
            totalHeadFrames += (unsignedHead - lastRawHead)
        }
        lastRawHead = unsignedHead
        return totalHeadFrames
    }

    @Synchronized
    fun remainingFrames(rawHeadPosition: Int): Long {
        val played = updatePlaybackHead(rawHeadPosition)
        return (totalWrittenFrames - played).coerceAtLeast(0L)
    }

    @Synchronized
    fun remainingMs(rawHeadPosition: Int): Long {
        val frames = remainingFrames(rawHeadPosition)
        return if (sampleRateHz <= 0) 0L else (frames * 1_000L) / sampleRateHz.toLong()
    }

    @Synchronized
    fun reset() {
        totalWrittenFrames = 0L
        lastRawHead = 0L
        totalHeadFrames = 0L
    }
}

/**
 * Time-based, echo-aware sustained-speech barge-in detector.
 * Ignores isolated spikes, clicks, and loudspeaker bleed while Jarvis is speaking;
 * triggers cleanly only once energy exceeds the echo-aware threshold continuously for >= [sustainedMs].
 */
class JarvisDebouncedBargeInDetector(
    @Volatile var baseThresholdRms: Float = DEFAULT_BASE_THRESHOLD_RMS,
    @Volatile var echoGuardMultiplier: Float = DEFAULT_ECHO_GUARD_MULTIPLIER,
    @Volatile var sustainedMs: Long = DEFAULT_SUSTAINED_MS
) {
    private var speechAboveThresholdSinceMs: Long = 0L
    private var suppressedSpikeCount = AtomicInteger(0)
    private var triggeredCount = AtomicLong(0L)

    fun effectiveThreshold(isJarvisSpeaking: Boolean, outputRms: Float, isPureFullDuplex: Boolean): Float {
        val base = baseThresholdRms.coerceIn(0.12f, 0.55f)
        if (!isJarvisSpeaking) return base
        return if (isPureFullDuplex) {
            maxOf(base * 0.85f, 0.14f, outputRms * 0.70f)
        } else {
            maxOf(base, SPEAKER_MIN_THRESHOLD_RMS, outputRms * echoGuardMultiplier.coerceIn(1.05f, 2.2f))
        }
    }

    fun evaluate(
        micRms: Float,
        outputRms: Float,
        isJarvisSpeaking: Boolean,
        isPureFullDuplex: Boolean,
        autoBargeInEnabled: Boolean,
        nowMs: Long
    ): Boolean {
        if (!autoBargeInEnabled || !isJarvisSpeaking) {
            speechAboveThresholdSinceMs = 0L
            return false
        }
        val threshold = effectiveThreshold(isJarvisSpeaking = true, outputRms = outputRms, isPureFullDuplex = isPureFullDuplex)
        val requiredMs = sustainedMs.coerceIn(MIN_SUSTAINED_MS, MAX_SUSTAINED_MS)
        if (micRms >= threshold) {
            if (speechAboveThresholdSinceMs == 0L) {
                speechAboveThresholdSinceMs = nowMs
                return false
            }
            val heldMs = nowMs - speechAboveThresholdSinceMs
            if (heldMs >= requiredMs) {
                speechAboveThresholdSinceMs = 0L
                triggeredCount.incrementAndGet()
                return true
            }
            return false
        } else {
            if (speechAboveThresholdSinceMs > 0L) {
                // Brief spike rose above threshold then fell before debounce window: suppressed false barge-in!
                suppressedSpikeCount.incrementAndGet()
                speechAboveThresholdSinceMs = 0L
            }
            return false
        }
    }

    fun suppressedCount(): Int = suppressedSpikeCount.get()
    fun drainSuppressedCount(): Int = suppressedSpikeCount.getAndSet(0)
    fun reset() {
        speechAboveThresholdSinceMs = 0L
    }

    companion object {
        const val DEFAULT_BASE_THRESHOLD_RMS = 0.24f
        const val SPEAKER_MIN_THRESHOLD_RMS = 0.36f
        const val DEFAULT_ECHO_GUARD_MULTIPLIER = 1.25f
        const val DEFAULT_SUSTAINED_MS = 200L
        const val MIN_SUSTAINED_MS = 180L
        const val MAX_SUSTAINED_MS = 350L
    }
}

/**
 * Pure JVM AudioFocus state transition helper.
 * Ensures transient loss/ducking NEVER permanently kills or flushes an active Jarvis voice session.
 */
object JarvisAudioFocusPolicy {
    enum class PlaybackAction {
        PLAY_FULL,
        DUCK,
        PAUSE_SOFT
    }

    data class FocusState(
        val action: PlaybackAction,
        val gain: Float,
        val shouldResumeWhenGained: Boolean
    )

    // Matches android.media.AudioManager constants directly so this stays 100% JVM-testable.
    const val FOCUS_GAIN = 1
    const val FOCUS_LOSS = -1
    const val FOCUS_LOSS_TRANSIENT = -2
    const val FOCUS_LOSS_TRANSIENT_CAN_DUCK = -3

    fun onFocusChange(change: Int): FocusState = when (change) {
        FOCUS_GAIN -> FocusState(PlaybackAction.PLAY_FULL, gain = 1.0f, shouldResumeWhenGained = true)
        FOCUS_LOSS_TRANSIENT_CAN_DUCK -> FocusState(PlaybackAction.DUCK, gain = 0.25f, shouldResumeWhenGained = true)
        FOCUS_LOSS_TRANSIENT -> FocusState(PlaybackAction.PAUSE_SOFT, gain = 0.0f, shouldResumeWhenGained = true)
        FOCUS_LOSS -> FocusState(PlaybackAction.PAUSE_SOFT, gain = 0.0f, shouldResumeWhenGained = true)
        else -> FocusState(PlaybackAction.PLAY_FULL, gain = 1.0f, shouldResumeWhenGained = false)
    }
}
