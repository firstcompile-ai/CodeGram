package com.codegram.android.runtime

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Full-duplex PCM audio engine for Gemini Live API (zero Android `TextToSpeech`).
 *
 * Permanent stability architecture:
 * - Dedicated `Process.THREAD_PRIORITY_AUDIO` playback thread draining a bounded, monotonic
 *   `turnId` & `epoch`-isolated jitter queue (`JarvisTurnPlaybackQueue`).
 * - Single reusable 24 kHz PCM16 mono `AudioTrack` (`MODE_STREAM`, `USAGE_VOICE_COMMUNICATION`,
 *   `>= 4x minBufferSize` / 800ms minimum, NO `PERFORMANCE_MODE_LOW_LATENCY` fast-path underruns).
 * - ~160ms pre-buffer jitter cushion on turn onset (short utterances flush immediately on `turnComplete`).
 * - Full-write slice loop with `ERROR_DEAD_OBJECT` auto-recovery (zero silently dropped bytes).
 * - Clean hardware tail drain on `turnComplete` using `playbackHeadPosition` (never premature `flush()`/`stop()`).
 * - Smooth 20ms linear fade-out ramp on real user barge-in / Stop (click-free cut).
 * - Echo-safe debounced barge-in (`>= 200ms` sustained speech above echo-aware threshold) + HW AEC/NS/AGC.
 * - Real `AudioFocus` duck/pause/resume handling and live `AudioDeviceCallback` routing updates.
 */
class JarvisAudioEngine(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val running = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)
    val bargeInController = JarvisBargeInController()
    val debouncedBargeIn = JarvisDebouncedBargeInDetector()
    val noiseGate = JarvisVoiceActivityGate()
    private val playbackQueue = JarvisTurnPlaybackQueue()
    private val frameTracker = JarvisPlaybackFrameTracker(JarvisLiveProtocol.OUTPUT_SAMPLE_RATE_HZ)
    private val preRollBuffer = JarvisAudioPreRollBuffer(capacity = 4) // ~200ms @ 50ms chunks
    private val silencePolicy = JarvisSilenceKeepalivePolicy()

    private val focusLock = Object()
    @Volatile
    private var focusPaused: Boolean = false
    @Volatile
    private var focusGain: Float = 1.0f

    @Volatile
    private var ownerMatchHoldUntilMs: Long = 0L
    @Volatile
    private var gateWasOpen: Boolean = false
    @Volatile
    private var lastOutputRms: Float = 0f
    @Volatile
    private var lastOutputRmsEmitMs: Long = 0L
    @Volatile
    private var lastMicRmsEmitMs: Long = 0L
    @Volatile
    private var lastNoiseEmitMs: Long = 0L
    @Volatile
    private var lastPlaybackActiveMs: Long = 0L
    @Volatile
    private var lastDirectUserSpeechMs: Long = 0L
    @Volatile
    private var lastSampleWritten: Short = 0
    @Volatile
    private var activePlaybackTurnId: Long = 0L
    @Volatile
    private var turnWrittenBytes: Long = 0L
    @Volatile
    private var turnStartUnderruns: Int = 0
    @Volatile
    private var aecActive: Boolean = false
    @Volatile
    private var nsActive: Boolean = false
    @Volatile
    private var preferSpeakerSetting: Boolean = true
    private val suppressedBargeInExtra = AtomicInteger(0)

    private var playbackThread: Thread? = null
    private var recordThread: Thread? = null
    private var deviceCallback: AudioDeviceCallback? = null

    @Volatile
    private var recorder: AudioRecord? = null
    @Volatile
    private var aec: AcousticEchoCanceler? = null
    @Volatile
    private var ns: NoiseSuppressor? = null
    @Volatile
    private var agc: AutomaticGainControl? = null
    @Volatile
    private var player: AudioTrack? = null
    @Volatile
    private var savedAudioMode: Int? = null
    @Volatile
    private var savedSpeakerphoneOn: Boolean? = null
    @Volatile
    private var usedCommunicationDeviceApi: Boolean = false
    @Volatile
    private var audioFocusRequest: AudioFocusRequest? = null
    @Volatile
    private var onRouteChangedRef: ((String) -> Unit)? = null
    @Volatile
    private var onTurnTelemetryRef: ((JarvisTurnTelemetry) -> Unit)? = null
    @Volatile
    private var onOutputRmsRef: ((Float) -> Unit)? = null
    @Volatile
    private var onPlaybackDrainedRef: (() -> Unit)? = null
    @Volatile
    private var onPlaybackDrainedTurnRef: ((Long) -> Unit)? = null

    private val trackControlLock = Any()

    /**
     * True while PCM chunks are still queued OR the hardware AudioTrack buffer has unplayed frames.
     */
    fun hasPendingPlayback(): Boolean {
        if (playbackQueue.hasPendingAudio()) return true
        val track = player ?: return false
        return runCatching {
            track.playState == AudioTrack.PLAYSTATE_PLAYING &&
                frameTracker.remainingFrames(track.playbackHeadPosition) > 0L
        }.getOrDefault(false)
    }

    fun currentPlaybackTurnId(): Long = playbackQueue.currentTurnId()
    fun isAecActive(): Boolean = aecActive
    fun isNsActive(): Boolean = nsActive

    fun recordSuppressedBargeIn() {
        suppressedBargeInExtra.incrementAndGet()
    }

    fun hadRecentDirectUserSpeech(windowMs: Long = 900L): Boolean {
        val last = lastDirectUserSpeechMs
        return last > 0L && (System.currentTimeMillis() - last) <= windowMs
    }

    @Suppress("DEPRECATION")
    fun detectPreferredRouteLabel(preferSpeaker: Boolean): String {
        val am = audioManager ?: return "Speaker"
        return runCatching {
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val hasBt = outputs.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
            val hasWired = outputs.any {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            when {
                hasBt -> "Bluetooth"
                hasWired -> "Headset"
                preferSpeaker -> "Speaker"
                else -> "Earpiece"
            }
        }.getOrDefault("Speaker")
    }

    @Volatile
    var ownerVoiceprint: JarvisOwnerVoiceprint? = null
    @Volatile
    var ownerVoiceLockEnabled: Boolean = false
    @Volatile
    var ownerVoiceThreshold: Float = JarvisOwnerVoiceprint.DEFAULT_MATCH_THRESHOLD
    @Volatile
    var duplexMode: JarvisDuplexMode = JarvisDuplexMode.AUTO
    @Volatile
    private var configuredBargeInThreshold: Float = JarvisBargeInController.DEFAULT_SPEECH_THRESHOLD_RMS
    @Volatile
    private var configuredBargeInChunks: Int = 3
    @Volatile
    private var configuredEchoCooldownMs: Long = 350L
    @Volatile
    private var currentRouteLabel: String = "Speaker"
    @Volatile
    private var lastOwnerMatched: Boolean = true
    @Volatile
    private var lastOwnerScore: Float = 0f
    @Volatile
    private var lastOwnerCheckMs: Long = 0L

    fun isLastSpeakerOwner(): Boolean = !ownerVoiceLockEnabled || ownerVoiceprint == null || lastOwnerMatched

    fun isPureFullDuplexActive(): Boolean = when (duplexMode) {
        JarvisDuplexMode.PURE_HEADSET -> true
        JarvisDuplexMode.ECHO_SAFE -> false
        JarvisDuplexMode.AUTO -> currentRouteLabel == "Bluetooth" || currentRouteLabel == "Headset"
    }

    fun updateNoiseAndOwnerConfig(
        mode: JarvisNoiseShieldMode,
        sensitivity: Float,
        baselineFloor: Float,
        echoCooldownMs: Long,
        turnPauseMs: Long,
        bargeInThreshold: Float,
        bargeInChunks: Int,
        duplex: JarvisDuplexMode,
        ownerLock: Boolean,
        ownerThreshold: Float,
        profile: JarvisOwnerVoiceprint?
    ) {
        duplexMode = duplex
        configuredBargeInThreshold = bargeInThreshold
        configuredBargeInChunks = bargeInChunks.coerceIn(1, 5)
        configuredEchoCooldownMs = echoCooldownMs
        currentRouteLabel = detectPreferredRouteLabel(preferSpeaker = preferSpeakerSetting)
        noiseGate.mode = mode
        noiseGate.sensitivity = sensitivity
        noiseGate.resetBaseline(baselineFloor)
        noiseGate.hangoverMs = minOf(turnPauseMs, 360L).coerceIn(220L, 420L)
        applyEffectiveDuplexTuning()
        ownerVoiceLockEnabled = ownerLock
        ownerVoiceThreshold = ownerThreshold
        ownerVoiceprint = profile
        if (!ownerLock || profile == null) {
            lastOwnerMatched = true
        }
    }

    private fun applyEffectiveDuplexTuning() {
        val baseMs = (configuredBargeInChunks.coerceIn(3, 5) * 50L).coerceIn(
            JarvisDebouncedBargeInDetector.MIN_SUSTAINED_MS,
            JarvisDebouncedBargeInDetector.MAX_SUSTAINED_MS
        )
        if (isPureFullDuplexActive()) {
            // Earbuds/BT: still enforce >=180ms sustained speech debounce so coughs/clicks never self-cut!
            noiseGate.echoCooldownMs = 0L
            bargeInController.setSpeechThreshold(minOf(configuredBargeInThreshold, 0.20f))
            bargeInController.setRequiredChunks(maxOf(configuredBargeInChunks, 3))
            debouncedBargeIn.baseThresholdRms = minOf(configuredBargeInThreshold, 0.20f)
            debouncedBargeIn.sustainedMs = 180L
            debouncedBargeIn.echoGuardMultiplier = 1.05f
        } else {
            // Loudspeaker Echo-Safe Duplex: strict echo guard + >=220ms sustained energy
            noiseGate.echoCooldownMs = maxOf(configuredEchoCooldownMs, 360L)
            bargeInController.setSpeechThreshold(maxOf(configuredBargeInThreshold, 0.42f))
            bargeInController.setRequiredChunks(maxOf(configuredBargeInChunks, 4))
            debouncedBargeIn.baseThresholdRms = maxOf(configuredBargeInThreshold, 0.42f)
            debouncedBargeIn.sustainedMs = maxOf(baseMs, 220L)
            debouncedBargeIn.echoGuardMultiplier = 1.35f
        }
    }

    /**
     * One-shot offline microphone capture (used for Owner Voice enrollment, verification test,
     * and room Noise Floor auto-calibration). Uses LOCAL audio effect refs so it never clobbers
     * an active live session's effects.
     */
    @SuppressLint("MissingPermission")
    suspend fun captureVoiceSample(
        durationMs: Long = 2_200L,
        onProgress: (Float) -> Unit = {}
    ): Pair<FloatArray?, List<Float>> {
        val sampleRate = JarvisLiveProtocol.INPUT_SAMPLE_RATE_HZ
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return null to emptyList()
        val rec = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                (minBuf * 2).coerceAtLeast(sampleRate / 2)
            )
        }.getOrNull() ?: return null to emptyList()
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec.release() }
            return null to emptyList()
        }
        val localAec = runCatching {
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } else null
        }.getOrNull()
        val localNs = runCatching {
            if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } else null
        }.getOrNull()
        val collectedVectors = mutableListOf<FloatArray>()
        val rmsValues = mutableListOf<Float>()
        val buf = ByteArray(MIC_CHUNK_BYTES_50MS)
        val totalChunks = (durationMs / 50L).toInt().coerceIn(10, 80)
        return try {
            rec.startRecording()
            for (step in 0 until totalChunks) {
                val read = runCatching { rec.read(buf, 0, buf.size) }.getOrDefault(-1)
                if (read <= 0) continue
                val rms = JarvisPcmFadeHelper.computePcm16RmsFast(buf, read)
                rmsValues += rms
                if (rms >= 0.025f) {
                    JarvisVoiceprintFeatureExtractor.extractNormalized(buf, read, sampleRate)?.let {
                        collectedVectors += it
                    }
                }
                onProgress((step + 1).toFloat() / totalChunks.toFloat())
            }
            val avg = JarvisVoiceprintFeatureExtractor.averageVectors(collectedVectors)?.toFloatArray()
            avg to rmsValues
        } finally {
            runCatching { localAec?.release() }
            runCatching { localNs?.release() }
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
    }

    @SuppressLint("MissingPermission")
    fun start(
        preferSpeaker: Boolean = true,
        isSpeakingProvider: () -> Boolean = { false },
        autoBargeInProvider: () -> Boolean = { true },
        onLocalSpeechBargeIn: () -> Unit = {},
        onMicChunkBase64: (String) -> Unit,
        onMicRms: (Float) -> Unit,
        onOutputRms: (Float) -> Unit,
        onRouteChanged: (String) -> Unit,
        onNoiseTelemetry: (Boolean, Float) -> Unit = { _, _ -> },
        onOwnerTelemetry: (Float, Boolean) -> Unit = { _, _ -> },
        onPlaybackDrained: () -> Unit = {},
        onPlaybackDrainedTurn: (Long) -> Unit = {},
        onTurnTelemetry: (JarvisTurnTelemetry) -> Unit = {},
        onError: (String) -> Unit
    ): Boolean {
        if (running.getAndSet(true)) return true

        preferSpeakerSetting = preferSpeaker
        onRouteChangedRef = onRouteChanged
        onTurnTelemetryRef = onTurnTelemetry
        onOutputRmsRef = onOutputRms
        onPlaybackDrainedRef = onPlaybackDrained
        onPlaybackDrainedTurnRef = onPlaybackDrainedTurn

        focusPaused = false
        focusGain = 1.0f
        lastSampleWritten = 0
        lastOutputRms = 0f
        activePlaybackTurnId = 0L
        turnWrittenBytes = 0L
        turnStartUnderruns = 0
        suppressedBargeInExtra.set(0)
        debouncedBargeIn.reset()
        debouncedBargeIn.drainSuppressedCount()
        frameTracker.reset()
        playbackQueue.resetForStart()

        val routeLabel = configureCommunicationRouting(preferSpeaker)
        currentRouteLabel = routeLabel
        applyEffectiveDuplexTuning()
        requestVoiceAudioFocus()
        registerDeviceCallback()
        onRouteChanged(routeLabel)

        val track = createOutputTrack()
        if (track == null) {
            stop()
            onError("Audio output track unavailable")
            return false
        }
        synchronized(trackControlLock) {
            player = track
        }
        runCatching {
            track.setVolume(focusGain)
            track.play()
        }.onFailure {
            stop()
            onError("Failed to start audio playback")
            return false
        }

        val minRecBuf = AudioRecord.getMinBufferSize(
            JarvisLiveProtocol.INPUT_SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minRecBuf <= 0) {
            stop()
            onError("Microphone buffer unavailable ($minRecBuf)")
            return false
        }

        val rec = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                JarvisLiveProtocol.INPUT_SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                (minRecBuf * 2).coerceAtLeast(JarvisLiveProtocol.INPUT_SAMPLE_RATE_HZ / 2)
            )
        }.getOrNull()

        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec?.release() }
            stop()
            onError("Microphone unavailable for live voice")
            return false
        }
        recorder = rec
        attachAudioEffects(rec.audioSessionId)

        val startedOk = runCatching {
            rec.startRecording()
            rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
        }.getOrElse { false }

        if (!startedOk) {
            stop()
            onError("Failed to start microphone recording")
            return false
        }

        playbackThread = Thread(
            { runPlaybackLoop(onOutputRms, onPlaybackDrained, onPlaybackDrainedTurn, onTurnTelemetry) },
            "JarvisAudioPlayback"
        ).apply {
            isDaemon = true
            start()
        }

        recordThread = Thread(
            {
                runRecordLoop(
                    rec = rec,
                    isSpeakingProvider = isSpeakingProvider,
                    autoBargeInProvider = autoBargeInProvider,
                    onLocalSpeechBargeIn = onLocalSpeechBargeIn,
                    onMicChunkBase64 = onMicChunkBase64,
                    onMicRms = onMicRms,
                    onNoiseTelemetry = onNoiseTelemetry,
                    onOwnerTelemetry = onOwnerTelemetry,
                    onError = onError
                )
            },
            "JarvisAudioRecord"
        ).apply {
            isDaemon = true
            start()
        }
        return true
    }

    private fun runPlaybackLoop(
        onOutputRms: (Float) -> Unit,
        onPlaybackDrained: () -> Unit,
        onPlaybackDrainedTurn: (Long) -> Unit,
        onTurnTelemetry: (JarvisTurnTelemetry) -> Unit
    ) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
        var recoverAttempts = 0
        try {
            while (running.get()) {
                // Soft pause on transient AudioFocus loss without flushing queue or killing session.
                while (running.get() && focusPaused) {
                    synchronized(focusLock) {
                        if (running.get() && focusPaused) {
                            runCatching { focusLock.wait(100L) }
                        }
                    }
                }
                if (!running.get()) break

                val chunk = playbackQueue.pollNext(timeoutMs = 150L) ?: continue
                if (!running.get()) break
                if (!playbackQueue.isChunkCurrent(chunk.turnId, chunk.epoch)) continue

                if (chunk.isEndOfTurn) {
                    handleNormalTurnDrain(
                        turnId = chunk.turnId,
                        epoch = chunk.epoch,
                        onOutputRms = onOutputRms,
                        onPlaybackDrained = onPlaybackDrained,
                        onPlaybackDrainedTurn = onPlaybackDrainedTurn,
                        onTurnTelemetry = onTurnTelemetry
                    )
                    continue
                }

                // Transition tracking cleanly when a new turn begins playing.
                if (activePlaybackTurnId != chunk.turnId) {
                    activePlaybackTurnId = chunk.turnId
                    turnWrittenBytes = 0L
                    turnStartUnderruns = readUnderrunCount()
                    recoverAttempts = 0
                }

                val pcm = chunk.data
                val rms = JarvisPcmFadeHelper.computePcm16RmsFast(pcm, pcm.size)
                lastOutputRms = rms
                val nowEmit = System.currentTimeMillis()
                lastPlaybackActiveMs = nowEmit
                if (nowEmit - lastOutputRmsEmitMs >= JarvisPlaybackBufferPolicy.RMS_UI_THROTTLE_MS) {
                    lastOutputRmsEmitMs = nowEmit
                    onOutputRms(rms)
                }

                var written = 0
                var deadRetries = 0
                while (written < pcm.size && running.get()) {
                    if (!playbackQueue.isChunkCurrent(chunk.turnId, chunk.epoch)) break

                    // Pause softly mid-chunk if transient focus loss occurs (resume at exact byte offset).
                    while (running.get() && focusPaused && playbackQueue.isChunkCurrent(chunk.turnId, chunk.epoch)) {
                        synchronized(focusLock) {
                            if (running.get() && focusPaused) {
                                runCatching { focusLock.wait(100L) }
                            }
                        }
                    }
                    if (!running.get() || !playbackQueue.isChunkCurrent(chunk.turnId, chunk.epoch)) break

                    val activeTrack = player
                    if (activeTrack == null || activeTrack.state != AudioTrack.STATE_INITIALIZED) {
                        if (recoverAttempts < MAX_TRACK_RECOVER_ATTEMPTS && rebuildOutputTrack()) {
                            recoverAttempts++
                            continue
                        }
                        break
                    }
                    if (activeTrack.playState != AudioTrack.PLAYSTATE_PLAYING) {
                        runCatching {
                            activeTrack.setVolume(focusGain)
                            activeTrack.play()
                        }
                    }

                    val sliceLen = minOf(JarvisPlaybackBufferPolicy.WRITE_SLICE_BYTES, pcm.size - written)
                    val n = runCatching {
                        activeTrack.write(pcm, written, sliceLen, AudioTrack.WRITE_BLOCKING)
                    }.getOrDefault(AudioTrack.ERROR_INVALID_OPERATION)

                    when {
                        n > 0 -> {
                            written += n
                            turnWrittenBytes += n.toLong()
                            frameTracker.onBytesWritten(n)
                            lastSampleWritten = JarvisPcmFadeHelper.readLastSample(pcm, written)
                            lastPlaybackActiveMs = System.currentTimeMillis()
                            deadRetries = 0
                        }
                        n == 0 -> {
                            runCatching { Thread.sleep(4L) }
                        }
                        n == AudioTrack.ERROR_DEAD_OBJECT && recoverAttempts < MAX_TRACK_RECOVER_ATTEMPTS -> {
                            recoverAttempts++
                            if (!rebuildOutputTrack()) {
                                runCatching { Thread.sleep(20L) }
                            }
                        }
                        else -> {
                            if (deadRetries < 3 && playbackQueue.isChunkCurrent(chunk.turnId, chunk.epoch)) {
                                deadRetries++
                                runCatching {
                                    activeTrack.setVolume(focusGain)
                                    activeTrack.play()
                                }
                                runCatching { Thread.sleep(15L) }
                            } else if (recoverAttempts < MAX_TRACK_RECOVER_ATTEMPTS) {
                                recoverAttempts++
                                rebuildOutputTrack()
                                deadRetries = 0
                            } else {
                                break
                            }
                        }
                    }
                }
            }
        } finally {
            lastOutputRms = 0f
            onOutputRms(0f)
        }
    }

    private fun handleNormalTurnDrain(
        turnId: Long,
        epoch: Long,
        onOutputRms: (Float) -> Unit,
        onPlaybackDrained: () -> Unit,
        onPlaybackDrainedTurn: (Long) -> Unit,
        onTurnTelemetry: (JarvisTurnTelemetry) -> Unit
    ) {
        val waitStart = System.currentTimeMillis()
        while (running.get() && playbackQueue.isChunkCurrent(turnId, epoch)) {
            if (playbackQueue.hasPendingAudio()) break
            val track = player ?: break
            val remaining = runCatching {
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) 0L
                else frameTracker.remainingFrames(track.playbackHeadPosition)
            }.getOrDefault(0L)
            if (remaining <= 0L) break
            if ((System.currentTimeMillis() - waitStart) >= JarvisPlaybackBufferPolicy.MAX_TAIL_DRAIN_WAIT_MS) break
            lastPlaybackActiveMs = System.currentTimeMillis()
            runCatching { Thread.sleep(25L) }
        }

        if (playbackQueue.isChunkCurrent(turnId, epoch)) {
            val counters = playbackQueue.snapshotCounters(reset = true)
            val underruns = (readUnderrunCount() - turnStartUnderruns).coerceAtLeast(0)
            val suppressed = debouncedBargeIn.drainSuppressedCount() + suppressedBargeInExtra.getAndSet(0)
            onTurnTelemetry(
                JarvisTurnTelemetry(
                    turnId = turnId,
                    underrunCount = underruns,
                    droppedBytes = counters.droppedBytes,
                    queuePeakMs = counters.peakQueueMs,
                    falseBargeInSuppressed = suppressed,
                    sampleRateHz = JarvisLiveProtocol.OUTPUT_SAMPLE_RATE_HZ,
                    routeLabel = currentRouteLabel,
                    writtenBytes = turnWrittenBytes,
                    wasInterrupted = false
                )
            )
            if (!playbackQueue.hasPendingAudio() && running.get()) {
                lastOutputRms = 0f
                lastSampleWritten = 0
                onOutputRms(0f)
                onPlaybackDrained()
                onPlaybackDrainedTurn(turnId)
            }
        }
    }

    private fun runRecordLoop(
        rec: AudioRecord,
        isSpeakingProvider: () -> Boolean,
        autoBargeInProvider: () -> Boolean,
        onLocalSpeechBargeIn: () -> Unit,
        onMicChunkBase64: (String) -> Unit,
        onMicRms: (Float) -> Unit,
        onNoiseTelemetry: (Boolean, Float) -> Unit,
        onOwnerTelemetry: (Float, Boolean) -> Unit,
        onError: (String) -> Unit
    ) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
        val chunk = ByteArray(MIC_CHUNK_BYTES_50MS)
        preRollBuffer.clear()
        silencePolicy.reset()
        gateWasOpen = false
        ownerMatchHoldUntilMs = 0L
        try {
            while (running.get()) {
                val read = runCatching { rec.read(chunk, 0, chunk.size) }.getOrDefault(-1)
                if (read < 0) {
                    if (running.get()) {
                        onError("Microphone read failed ($read)")
                    }
                    break
                }
                if (read == 0) {
                    runCatching { Thread.sleep(8L) }
                    continue
                }
                val nowMs = System.currentTimeMillis()
                if (muted.get()) {
                    if (nowMs - lastMicRmsEmitMs >= JarvisPlaybackBufferPolicy.RMS_UI_THROTTLE_MS) {
                        lastMicRmsEmitMs = nowMs
                        onMicRms(0f)
                    }
                    preRollBuffer.clear()
                    gateWasOpen = false
                    debouncedBargeIn.reset()
                    if (nowMs - lastNoiseEmitMs >= 150L) {
                        lastNoiseEmitMs = nowMs
                        onNoiseTelemetry(false, noiseGate.currentNoiseFloor())
                    }
                    continue
                }
                val rms = JarvisPcmFadeHelper.computePcm16RmsFast(chunk, read)
                if (nowMs - lastMicRmsEmitMs >= JarvisPlaybackBufferPolicy.RMS_UI_THROTTLE_MS) {
                    lastMicRmsEmitMs = nowMs
                    onMicRms(rms)
                }
                val pureFullDuplex = isPureFullDuplexActive()
                val echoTailMs = if (pureFullDuplex) POST_SPEECH_ECHO_TAIL_MS else PLAYBACK_DRAIN_TAIL_MS
                val isSpeakingNow = isSpeakingProvider() || hasPendingPlayback() ||
                    (lastPlaybackActiveMs > 0L && (nowMs - lastPlaybackActiveMs) < echoTailMs)
                val profile = ownerVoiceprint
                val ownerLockActive = ownerVoiceLockEnabled && profile != null
                val bypassGateForPureHeadset = pureFullDuplex && !ownerLockActive

                if (bypassGateForPureHeadset) {
                    if (nowMs - lastNoiseEmitMs >= 150L) {
                        lastNoiseEmitMs = nowMs
                        onNoiseTelemetry(true, noiseGate.currentNoiseFloor())
                    }
                    gateWasOpen = true
                    if (rms >= 0.08f) lastDirectUserSpeechMs = nowMs
                    val triggerBargeIn = debouncedBargeIn.evaluate(
                        micRms = rms,
                        outputRms = lastOutputRms,
                        isJarvisSpeaking = isSpeakingNow,
                        isPureFullDuplex = true,
                        autoBargeInEnabled = autoBargeInProvider(),
                        nowMs = nowMs
                    )
                    if (triggerBargeIn) {
                        onLocalSpeechBargeIn()
                    }
                    val slice = if (read == chunk.size) chunk else chunk.copyOf(read)
                    silencePolicy.onSpeechSent(nowMs)
                    onMicChunkBase64(Base64.encodeToString(slice, Base64.NO_WRAP))
                    continue
                }

                // Hard Speaker Echo Shield: while Jarvis plays out of loudspeaker (no headset/BT),
                // transmit digital zero-silence PCM so speaker echo NEVER triggers Gemini self-interruption.
                if (shouldSendSpeakerGuardSilence(isSpeakingNow = isSpeakingNow, isPureFullDuplex = pureFullDuplex)) {
                    preRollBuffer.clear()
                    gateWasOpen = false
                    debouncedBargeIn.evaluate(
                        micRms = rms,
                        outputRms = lastOutputRms,
                        isJarvisSpeaking = true,
                        isPureFullDuplex = false,
                        autoBargeInEnabled = false,
                        nowMs = nowMs
                    )
                    if (nowMs - lastNoiseEmitMs >= 150L) {
                        lastNoiseEmitMs = nowMs
                        onNoiseTelemetry(false, noiseGate.currentNoiseFloor())
                    }
                    if (silencePolicy.shouldEmitZeroSilence(nowMs)) {
                        onMicChunkBase64(ZERO_SILENCE_50MS_B64)
                    }
                    continue
                }

                val gate = noiseGate.evaluate(chunk, read, rms, isSpeakingNow, nowMs)
                if (nowMs - lastNoiseEmitMs >= 150L) {
                    lastNoiseEmitMs = nowMs
                    onNoiseTelemetry(gate.allowTx, gate.noiseFloor)
                }
                if (!gate.allowTx) {
                    preRollBuffer.push(chunk, read)
                    gateWasOpen = false
                    if (silencePolicy.shouldEmitZeroSilence(nowMs)) {
                        onMicChunkBase64(ZERO_SILENCE_50MS_B64)
                    }
                    continue
                }
                if (gate.isSpeechFrame && (pureFullDuplex || !isSpeakingNow || rms >= 0.40f)) {
                    lastDirectUserSpeechMs = nowMs
                }
                if (ownerLockActive && profile != null) {
                    if (gate.isSpeechFrame && (nowMs - lastOwnerCheckMs >= 160L || nowMs > ownerMatchHoldUntilMs)) {
                        lastOwnerCheckMs = nowMs
                        val vec = JarvisVoiceprintFeatureExtractor.extractNormalized(chunk, read)
                        if (vec != null) {
                            val score = JarvisVoiceprintFeatureExtractor.cosineSimilarity(vec.toList(), profile.features)
                            lastOwnerScore = score
                            lastOwnerMatched = score >= ownerVoiceThreshold
                            if (lastOwnerMatched) {
                                ownerMatchHoldUntilMs = nowMs + 650L
                            }
                            onOwnerTelemetry(score, lastOwnerMatched)
                        }
                    }
                    val allowOwner = lastOwnerMatched || nowMs <= ownerMatchHoldUntilMs
                    if (!allowOwner) {
                        preRollBuffer.clear()
                        gateWasOpen = false
                        if (silencePolicy.shouldEmitZeroSilence(nowMs)) {
                            onMicChunkBase64(ZERO_SILENCE_50MS_B64)
                        }
                        continue
                    }
                }
                val triggerBargeIn = debouncedBargeIn.evaluate(
                    micRms = rms,
                    outputRms = lastOutputRms,
                    isJarvisSpeaking = isSpeakingNow,
                    isPureFullDuplex = pureFullDuplex,
                    autoBargeInEnabled = autoBargeInProvider(),
                    nowMs = nowMs
                )
                if (triggerBargeIn) {
                    onLocalSpeechBargeIn()
                }
                if (!gateWasOpen) {
                    val preFrames = preRollBuffer.drainAll()
                    preFrames.forEach { pf ->
                        onMicChunkBase64(Base64.encodeToString(pf, Base64.NO_WRAP))
                    }
                    gateWasOpen = true
                }
                val slice = if (read == chunk.size) chunk else chunk.copyOf(read)
                silencePolicy.onSpeechSent(nowMs)
                onMicChunkBase64(Base64.encodeToString(slice, Base64.NO_WRAP))
            }
        } finally {
            preRollBuffer.clear()
            onMicRms(0f)
        }
    }

    fun setMuted(value: Boolean) {
        muted.set(value)
    }

    /**
     * Decodes base64 PCM 24 kHz mono chunk and enqueues it on the active playback turn.
     * Returns decoded byte count (0 if dropped/inactive).
     */
    fun enqueuePlaybackBase64(base64Pcm24k: String): Int =
        enqueuePlaybackBase64ForTurn(base64Pcm24k, turnId = null).second

    /**
     * Turn-ID isolated enqueue returning `(assignedTurnId, byteCount)`.
     */
    fun enqueuePlaybackBase64ForTurn(base64Pcm24k: String, turnId: Long?): Pair<Long, Int> {
        if (!running.get() || base64Pcm24k.isBlank()) return 0L to 0
        val bytes = runCatching { Base64.decode(base64Pcm24k, Base64.NO_WRAP) }.getOrNull()
            ?: runCatching { Base64.decode(base64Pcm24k, Base64.DEFAULT) }.getOrNull()
            ?: return 0L to 0
        if (bytes.isEmpty()) return 0L to 0
        val assigned = playbackQueue.enqueue(bytes, turnId)
        return if (assigned > 0L) assigned to bytes.size else 0L to 0
    }

    /**
     * Marks normal end-of-turn so queued PCM drains completely through hardware before signaling
     * playback drained. Never calls `flush()`/`stop()`.
     */
    fun markTurnComplete(turnId: Long? = null): Boolean {
        if (!running.get()) return false
        return playbackQueue.markTurnComplete(turnId)
    }

    /**
     * Strict turn-ID guarded cancellation for real user barge-in / Stop.
     * If [expectedTurnId] belongs to an older turn than what is currently playing, this is a NO-OP.
     */
    fun interruptTurn(expectedTurnId: Long? = null): Long {
        bargeInController.onTriggerBargeIn(System.currentTimeMillis())
        val prevTurnId = activePlaybackTurnId
        val cancelled = playbackQueue.cancelIfCurrent(expectedTurnId)
        if (!cancelled) {
            return 0L
        }
        val counters = playbackQueue.snapshotCounters(reset = true)
        val underruns = (readUnderrunCount() - turnStartUnderruns).coerceAtLeast(0)
        val suppressed = debouncedBargeIn.drainSuppressedCount() + suppressedBargeInExtra.getAndSet(0)
        debouncedBargeIn.reset()

        val track = player
        if (track != null) {
            synchronized(trackControlLock) {
                if (player === track) {
                    runCatching {
                        // Single-writer safety: NEVER call track.write() concurrently with playbackThread.
                        // Stepping gain to 0f before pause/flush lets AudioFlinger ramp down smoothly
                        // without pops or clicks, and wakes any blocked write slice immediately.
                        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                            track.setVolume(0f)
                            track.pause()
                        }
                        track.flush()
                        frameTracker.reset()
                        if (running.get() && !focusPaused) {
                            track.setVolume(focusGain)
                            track.play()
                        }
                    }
                }
            }
        }
        lastSampleWritten = 0
        lastOutputRms = 0f
        onOutputRmsRef?.invoke(0f)

        if (prevTurnId > 0L) {
            onTurnTelemetryRef?.invoke(
                JarvisTurnTelemetry(
                    turnId = prevTurnId,
                    underrunCount = underruns,
                    droppedBytes = counters.droppedBytes,
                    queuePeakMs = counters.peakQueueMs,
                    falseBargeInSuppressed = suppressed,
                    sampleRateHz = JarvisLiveProtocol.OUTPUT_SAMPLE_RATE_HZ,
                    routeLabel = currentRouteLabel,
                    writtenBytes = turnWrittenBytes,
                    wasInterrupted = true
                )
            )
            turnWrittenBytes = 0L
        }
        return bargeInController.onPlaybackSilenced(System.currentTimeMillis())
    }

    /**
     * Atomically cancels the current turn, applies smooth fade-out, flushes `AudioTrack`,
     * and returns the measured silence latency in milliseconds.
     */
    fun flushPlayback(): Long = interruptTurn(expectedTurnId = null)

    fun stop() {
        if (!running.getAndSet(false)) return
        muted.set(false)
        focusPaused = false
        synchronized(focusLock) { focusLock.notifyAll() }

        playbackQueue.shutdown()
        unregisterDeviceCallback()

        // Wake any blocked AudioTrack.write so playbackThread exits promptly before release().
        val existingTrack = player
        runCatching { existingTrack?.pause() }
        runCatching { existingTrack?.flush() }

        val rec = recorder
        recorder = null
        runCatching { rec?.stop() }

        val pThread = playbackThread
        playbackThread = null
        runCatching { pThread?.join(500L) }

        val rThread = recordThread
        recordThread = null
        runCatching { rThread?.join(500L) }

        releaseAudioEffects()
        runCatching { rec?.release() }

        synchronized(trackControlLock) {
            val track = player
            player = null
            runCatching { track?.pause() }
            runCatching { track?.flush() }
            runCatching { track?.stop() }
            runCatching { track?.release() }
        }
        frameTracker.reset()
        lastSampleWritten = 0
        lastOutputRms = 0f
        onRouteChangedRef = null
        onTurnTelemetryRef = null
        onOutputRmsRef = null
        onPlaybackDrainedRef = null
        onPlaybackDrainedTurnRef = null

        abandonVoiceAudioFocus()
        restoreCommunicationRouting()
    }

    private fun readUnderrunCount(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return 0
        val track = player ?: return 0
        return runCatching { track.underrunCount }.getOrDefault(0).coerceAtLeast(0)
    }

    private fun rebuildOutputTrack(): Boolean {
        return synchronized(trackControlLock) {
            if (!running.get()) return@synchronized false
            val old = player
            player = null
            runCatching { old?.pause() }
            runCatching { old?.flush() }
            runCatching { old?.stop() }
            runCatching { old?.release() }

            val fresh = createOutputTrack() ?: return@synchronized false
            player = fresh
            frameTracker.reset()
            turnStartUnderruns = 0
            runCatching {
                fresh.setVolume(focusGain)
                if (!focusPaused) fresh.play()
                true
            }.getOrDefault(false)
        }
    }

    private fun handleAudioFocusChange(change: Int) {
        val transition = JarvisAudioFocusPolicy.onFocusChange(change)
        when (transition.action) {
            JarvisAudioFocusPolicy.PlaybackAction.PLAY_FULL -> {
                focusGain = transition.gain
                focusPaused = false
                synchronized(trackControlLock) {
                    runCatching {
                        player?.let { t ->
                            t.setVolume(1.0f)
                            if (running.get() && t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                                t.play()
                            }
                        }
                    }
                }
                synchronized(focusLock) { focusLock.notifyAll() }
            }
            JarvisAudioFocusPolicy.PlaybackAction.DUCK -> {
                focusGain = transition.gain
                focusPaused = false
                synchronized(trackControlLock) {
                    runCatching { player?.setVolume(transition.gain) }
                }
                synchronized(focusLock) { focusLock.notifyAll() }
            }
            JarvisAudioFocusPolicy.PlaybackAction.PAUSE_SOFT -> {
                // Soft pause: preserve queued PCM & WebSocket session so transient alerts never cut off Jarvis!
                focusPaused = true
                focusGain = 0.0f
                synchronized(trackControlLock) {
                    runCatching { player?.pause() }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun requestVoiceAudioFocus() {
        val am = audioManager ?: return
        runCatching {
            val listener = AudioManager.OnAudioFocusChangeListener { change ->
                handleAudioFocusChange(change)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(true)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(listener, mainHandler)
                    .build()
                audioFocusRequest = req
                am.requestAudioFocus(req)
            } else {
                am.requestAudioFocus(listener, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun abandonVoiceAudioFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                am.abandonAudioFocus(null)
            }
        }
    }

    private fun registerDeviceCallback() {
        val am = audioManager ?: return
        if (deviceCallback != null) return
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                if (running.get()) refreshRoutingAfterDeviceChange()
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                if (running.get()) refreshRoutingAfterDeviceChange()
            }
        }
        runCatching {
            am.registerAudioDeviceCallback(cb, mainHandler)
            deviceCallback = cb
        }
    }

    private fun unregisterDeviceCallback() {
        val am = audioManager ?: return
        val cb = deviceCallback ?: return
        deviceCallback = null
        runCatching { am.unregisterAudioDeviceCallback(cb) }
    }

    private fun refreshRoutingAfterDeviceChange() {
        val nextRoute = configureCommunicationRouting(preferSpeakerSetting)
        if (nextRoute != currentRouteLabel) {
            currentRouteLabel = nextRoute
            applyEffectiveDuplexTuning()
            onRouteChangedRef?.invoke(nextRoute)
        }
        synchronized(trackControlLock) {
            player?.let { t ->
                if (running.get() && !focusPaused && t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    runCatching {
                        t.setVolume(focusGain)
                        t.play()
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun configureCommunicationRouting(preferSpeaker: Boolean): String {
        val am = audioManager ?: return "Default"
        return runCatching {
            if (savedAudioMode == null) savedAudioMode = am.mode
            am.mode = AudioManager.MODE_IN_COMMUNICATION

            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val hasBluetooth = outputs.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
            val hasWired = outputs.any {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val commDevices = am.availableCommunicationDevices
                val preferred = when {
                    hasBluetooth -> commDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    }
                    hasWired -> commDevices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    }
                    preferSpeaker -> commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    else -> commDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                }
                if (preferred != null && am.setCommunicationDevice(preferred)) {
                    usedCommunicationDeviceApi = true
                    return@runCatching when (preferred.type) {
                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                        AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth"
                        AudioDeviceInfo.TYPE_WIRED_HEADSET,
                        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                        AudioDeviceInfo.TYPE_USB_HEADSET -> "Headset"
                        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Earpiece"
                        else -> "Speaker"
                    }
                }
            }

            if (!hasBluetooth && !hasWired) {
                if (savedSpeakerphoneOn == null) savedSpeakerphoneOn = am.isSpeakerphoneOn
                am.isSpeakerphoneOn = preferSpeaker
                if (preferSpeaker) "Speaker" else "Earpiece"
            } else if (hasBluetooth) {
                "Bluetooth"
            } else {
                "Headset"
            }
        }.getOrDefault("Default")
    }

    @Suppress("DEPRECATION")
    private fun restoreCommunicationRouting() {
        val am = audioManager ?: return
        runCatching {
            if (usedCommunicationDeviceApi && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
                usedCommunicationDeviceApi = false
            }
        }
        savedSpeakerphoneOn?.let { prev ->
            savedSpeakerphoneOn = null
            runCatching { am.isSpeakerphoneOn = prev }
        }
        savedAudioMode?.let { mode ->
            savedAudioMode = null
            runCatching { am.mode = mode }
        }
    }

    private fun createOutputTrack(): AudioTrack? {
        val sampleRate = JarvisLiveProtocol.OUTPUT_SAMPLE_RATE_HZ
        val minOutBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minOutBuf <= 0) return null
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val bufferBytes = maxOf(minOutBuf * 4, OUTPUT_BUFFER_MIN_BYTES)
        return runCatching {
            val builder = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(bufferBytes)
            // Intentionally avoid PERFORMANCE_MODE_LOW_LATENCY so AudioFlinger honors the full
            // 4x / 800ms jitter buffer instead of fast-path tiny bursts that crackle on 5G jitter.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
            }
            builder.build()
                .takeIf { it.state == AudioTrack.STATE_INITIALIZED }
        }.getOrNull()
    }

    private fun attachAudioEffects(sessionId: Int) {
        aecActive = false
        nsActive = false
        if (sessionId <= 0) return
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
                aecActive = aec?.enabled == true
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
                nsActive = ns?.enabled == true
            }
        }
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                agc = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
            }
        }
    }

    private fun releaseAudioEffects() {
        runCatching { aec?.release() }; aec = null; aecActive = false
        runCatching { ns?.release() }; ns = null; nsActive = false
        runCatching { agc?.release() }; agc = null
    }

    companion object {
        const val POST_SPEECH_ECHO_TAIL_MS = 350L
        const val PLAYBACK_DRAIN_TAIL_MS = 650L
        const val OUTPUT_BUFFER_MIN_BYTES = JarvisPlaybackBufferPolicy.MIN_TRACK_BUFFER_BYTES // 38,400B (~800ms @ 24kHz)
        const val ECHO_BARGE_IN_THRESHOLD_RMS = 0.34f
        private const val MAX_TRACK_RECOVER_ATTEMPTS = 3

        /** Pure JVM policy: strictly mute mic TX to digital zero-silence during loudspeaker playback. */
        fun shouldSendSpeakerGuardSilence(isSpeakingNow: Boolean, isPureFullDuplex: Boolean): Boolean =
            isSpeakingNow && !isPureFullDuplex

        private const val MIC_CHUNK_BYTES_50MS = 1_600 // 16 kHz * 2 bytes * 0.05s
        private val ZERO_SILENCE_50MS_B64: String by lazy {
            Base64.encodeToString(ByteArray(MIC_CHUNK_BYTES_50MS), Base64.NO_WRAP)
        }
    }
}
