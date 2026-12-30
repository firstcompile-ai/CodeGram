package com.codegram.android.runtime

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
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
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Full-duplex PCM audio engine for Gemini Live API (zero Android `TextToSpeech`).
 * - Captures 16 kHz 16-bit LE mono PCM in ~100ms chunks with AEC/NS/AGC when available.
 * - Routes playback to Loudspeaker automatically when no headset/Bluetooth is connected
 *   (preventing Android `MODE_IN_COMMUNICATION` from hiding voice in the quiet earpiece!).
 * - Plays 24 kHz 16-bit LE mono PCM through an `AudioTrack` buffer queue on a dedicated IO coroutine.
 * - Flushes playback immediately on barge-in (`serverContent.interrupted: true`).
 */
class JarvisAudioEngine(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val running = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)
    val bargeInController = JarvisBargeInController()
    val noiseGate = JarvisVoiceActivityGate()
    private val preRollBuffer = JarvisAudioPreRollBuffer(capacity = 4) // ~200ms @ 50ms chunks
    private val silencePolicy = JarvisSilenceKeepalivePolicy()
    @Volatile
    private var ownerMatchHoldUntilMs: Long = 0L
    @Volatile
    private var gateWasOpen: Boolean = false
    @Volatile
    private var lastOutputRms: Float = 0f
    @Volatile
    private var lastPlaybackActiveMs: Long = 0L
    @Volatile
    private var lastDirectUserSpeechMs: Long = 0L
    private val pendingPlaybackChunks = AtomicInteger(0)
    private val pendingPlaybackBytes = AtomicLong(0L)

    fun hasPendingPlayback(): Boolean =
        pendingPlaybackChunks.get() > 0 || pendingPlaybackBytes.get() > 0L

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
    private var configuredBargeInChunks: Int = 2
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
        currentRouteLabel = detectPreferredRouteLabel(preferSpeaker = true)
        noiseGate.mode = mode
        noiseGate.sensitivity = sensitivity
        noiseGate.resetBaseline(baselineFloor)
        // Local gate hangover stays tight so it never stacks on top of Gemini's server silenceDurationMs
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
        if (isPureFullDuplexActive()) {
            // Earbuds/BT or explicit Pure Full-Duplex: zero echo cooldown & instant 1-chunk soft barge-in!
            noiseGate.echoCooldownMs = 0L
            bargeInController.setSpeechThreshold(minOf(configuredBargeInThreshold, 0.16f))
            bargeInController.setRequiredChunks(1)
        } else {
            // Loudspeaker Echo-Safe Duplex: protects against self-interruption while keeping natural interrupt!
            noiseGate.echoCooldownMs = maxOf(configuredEchoCooldownMs, 360L)
            bargeInController.setSpeechThreshold(maxOf(configuredBargeInThreshold, 0.42f))
            bargeInController.setRequiredChunks(maxOf(configuredBargeInChunks, 4))
        }
    }

    /**
     * One-shot offline microphone capture (used for Owner Voice enrollment, verification test,
     * and room Noise Floor auto-calibration). Zero cloud traffic.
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
        val collectedVectors = mutableListOf<FloatArray>()
        val rmsValues = mutableListOf<Float>()
        val buf = ByteArray(MIC_CHUNK_BYTES_50MS)
        val totalChunks = (durationMs / 50L).toInt().coerceIn(10, 80)
        return try {
            attachAudioEffects(rec.audioSessionId)
            rec.startRecording()
            for (step in 0 until totalChunks) {
                val read = runCatching { rec.read(buf, 0, buf.size) }.getOrDefault(-1)
                if (read <= 0) continue
                val rms = LiveVoiceTranscriptMerger.computePcmRmsFromBytes(buf, read)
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
            runCatching { rec.stop() }
            runCatching { rec.release() }
            releaseAudioEffects()
        }
    }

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
    private var playbackChannel: Channel<Pair<Long, ByteArray>>? = null

    private var recordJob: Job? = null
    private var playbackJob: Job? = null
    private val playerLock = Any()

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
        onError: (String) -> Unit
    ): Boolean {
        if (running.getAndSet(true)) return true

        val routeLabel = configureCommunicationRouting(preferSpeaker)
        currentRouteLabel = routeLabel
        applyEffectiveDuplexTuning()
        requestVoiceAudioFocus()
        onRouteChanged(routeLabel)

        val track = createOutputTrack()
        if (track == null) {
            stop()
            onError("Audio output track unavailable")
            return false
        }
        player = track
        val channel = Channel<Pair<Long, ByteArray>>(capacity = MAX_QUEUED_CHUNKS)
        playbackChannel = channel

        runCatching { track.play() }.onFailure {
            stop()
            onError("Failed to start audio playback")
            return false
        }

        playbackJob = scope.launch {
            try {
                for ((chunkEpoch, pcm) in channel) {
                    if (!isActive || !running.get()) break
                    if (!bargeInController.isChunkCurrent(chunkEpoch)) {
                        pendingPlaybackChunks.updateAndGet { (it - 1).coerceAtLeast(0) }
                        pendingPlaybackBytes.updateAndGet { (it - pcm.size.toLong()).coerceAtLeast(0L) }
                        continue
                    }
                    val rms = LiveVoiceTranscriptMerger.computePcmRmsFromBytes(pcm, pcm.size)
                    lastOutputRms = rms
                    lastPlaybackActiveMs = System.currentTimeMillis()
                    onOutputRms(rms)
                    var written = 0
                    var writeRetries = 0
                    while (written < pcm.size && isActive && running.get()) {
                        if (!bargeInController.isChunkCurrent(chunkEpoch)) break
                        val n = synchronized(playerLock) {
                            val activeTrack = player ?: return@synchronized -1
                            if (activeTrack.playState != AudioTrack.PLAYSTATE_PLAYING) {
                                runCatching { activeTrack.play() }
                            }
                            runCatching {
                                activeTrack.write(pcm, written, pcm.size - written, AudioTrack.WRITE_BLOCKING)
                            }.getOrDefault(-1)
                        }
                        if (n < 0) {
                            if (writeRetries < 2) {
                                writeRetries++
                                synchronized(playerLock) {
                                    runCatching { player?.play() }
                                }
                                delay(12L)
                                continue
                            }
                            break
                        }
                        if (n == 0) {
                            delay(4L)
                            continue
                        }
                        written += n
                        lastPlaybackActiveMs = System.currentTimeMillis()
                    }
                    val leftChunks = pendingPlaybackChunks.updateAndGet { (it - 1).coerceAtLeast(0) }
                    pendingPlaybackBytes.updateAndGet { (it - pcm.size.toLong()).coerceAtLeast(0L) }
                    if (leftChunks <= 0) {
                        lastOutputRms = 0f
                        onOutputRms(0f)
                        onPlaybackDrained()
                    }
                }
            } finally {
                pendingPlaybackChunks.set(0)
                pendingPlaybackBytes.set(0L)
                lastOutputRms = 0f
                onOutputRms(0f)
            }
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

        recordJob = scope.launch {
            val chunk = ByteArray(MIC_CHUNK_BYTES_50MS)
            preRollBuffer.clear()
            silencePolicy.reset()
            gateWasOpen = false
            ownerMatchHoldUntilMs = 0L
            try {
                while (isActive && running.get()) {
                    val read = runCatching { rec.read(chunk, 0, chunk.size) }.getOrDefault(-1)
                    if (read < 0) {
                        if (running.get()) {
                            onError("Microphone read failed ($read)")
                        }
                        break
                    }
                    if (read == 0) {
                        delay(8L)
                        continue
                    }
                    if (muted.get()) {
                        onMicRms(0f)
                        preRollBuffer.clear()
                        gateWasOpen = false
                        onNoiseTelemetry(false, noiseGate.currentNoiseFloor())
                        continue
                    }
                    val nowMs = System.currentTimeMillis()
                    val rms = LiveVoiceTranscriptMerger.computePcmRmsFromBytes(chunk, read)
                    onMicRms(rms)
                    val isSpeakingNow = isSpeakingProvider() || hasPendingPlayback() ||
                        (lastPlaybackActiveMs > 0L && (nowMs - lastPlaybackActiveMs) < maxOf(POST_SPEECH_ECHO_TAIL_MS, PLAYBACK_DRAIN_TAIL_MS))
                    val profile = ownerVoiceprint
                    val ownerLockActive = ownerVoiceLockEnabled && profile != null
                    val pureFullDuplex = isPureFullDuplexActive()
                    val bypassGateForPureHeadset = pureFullDuplex && !ownerLockActive

                    if (bypassGateForPureHeadset) {
                        onNoiseTelemetry(true, noiseGate.currentNoiseFloor())
                        gateWasOpen = true
                        if (rms >= 0.08f) lastDirectUserSpeechMs = nowMs
                        if (bargeInController.onLocalMicRms(rms, isSpeakingNow, autoBargeInProvider())) {
                            onLocalSpeechBargeIn()
                        }
                        val slice = if (read == chunk.size) chunk else chunk.copyOf(read)
                        silencePolicy.onSpeechSent(nowMs)
                        onMicChunkBase64(Base64.encodeToString(slice, Base64.NO_WRAP))
                        continue
                    }

                    // Hard Speaker Echo Shield: while Jarvis plays out of the loudspeaker (no headset/BT),
                    // transmit clean zero-silence PCM so speaker echo NEVER triggers Gemini self-interruption or mutes audio!
                    // (Users on earbuds/BT still get instant full-duplex barge-in; speaker users can tap Interrupt anytime.)
                    if (shouldSendSpeakerGuardSilence(isSpeakingNow = isSpeakingNow, isPureFullDuplex = pureFullDuplex)) {
                        preRollBuffer.clear()
                        gateWasOpen = false
                        bargeInController.onLocalMicRms(0f, isSpeakingNow, autoBargeInProvider())
                        onNoiseTelemetry(false, noiseGate.currentNoiseFloor())
                        if (silencePolicy.shouldEmitZeroSilence(nowMs)) {
                            onMicChunkBase64(ZERO_SILENCE_50MS_B64)
                        }
                        continue
                    }

                    val gate = noiseGate.evaluate(chunk, read, rms, isSpeakingNow, nowMs)
                    onNoiseTelemetry(gate.allowTx, gate.noiseFloor)
                    if (!gate.allowTx) {
                        // Save soft opening syllables in pre-roll buffer, and emit CLEAN ZERO-SILENCE
                        // so Gemini Live's server VAD never stalls waiting for silence frames!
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
                                    // Hold match through the sentence burst so mid-word consonants aren't chopped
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
                    if (bargeInController.onLocalMicRms(rms, isSpeakingNow, autoBargeInProvider())) {
                        onLocalSpeechBargeIn()
                    }
                    if (!gateWasOpen) {
                        // Flush pre-roll opening consonants in FIFO order before the loud syllable!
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
        return true
    }

    fun setMuted(value: Boolean) {
        muted.set(value)
    }

    /**
     * Decodes base64 PCM 24 kHz mono chunk tagged with the active playback epoch.
     */
    fun enqueuePlaybackBase64(base64Pcm24k: String): Int {
        if (!running.get() || base64Pcm24k.isBlank()) return 0
        val bytes = runCatching { Base64.decode(base64Pcm24k, Base64.DEFAULT) }.getOrNull() ?: return 0
        if (bytes.isEmpty()) return 0
        val ch = playbackChannel ?: return 0
        val item = bargeInController.currentEpoch() to bytes
        if (ch.trySend(item).isSuccess) {
            pendingPlaybackChunks.incrementAndGet()
            pendingPlaybackBytes.addAndGet(bytes.size.toLong())
        } else {
            // Queue full: drop oldest only as absolute last resort and keep counters exact
            ch.tryReceive().getOrNull()?.let { dropped ->
                pendingPlaybackChunks.decrementAndGet()
                pendingPlaybackBytes.addAndGet(-dropped.second.size.toLong())
            }
            if (ch.trySend(item).isSuccess) {
                pendingPlaybackChunks.incrementAndGet()
                pendingPlaybackBytes.addAndGet(bytes.size.toLong())
            }
        }
        return bytes.size
    }

    /**
     * Atomically bumps the playback epoch, drops queued stale chunks, pauses/flushes `AudioTrack`,
     * and returns the measured silence latency in milliseconds.
     */
    fun flushPlayback(): Long {
        bargeInController.onTriggerBargeIn(System.currentTimeMillis())
        playbackChannel?.let { ch ->
            while (ch.tryReceive().isSuccess) {
                // drain queued PCM from previous epoch
            }
        }
        pendingPlaybackChunks.set(0)
        pendingPlaybackBytes.set(0L)
        synchronized(playerLock) {
            val track = player ?: return bargeInController.onPlaybackSilenced(System.currentTimeMillis())
            runCatching {
                track.pause()
                track.flush()
                if (running.get()) {
                    track.play()
                }
            }
        }
        return bargeInController.onPlaybackSilenced(System.currentTimeMillis())
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        muted.set(false)

        playbackChannel?.close()
        playbackChannel = null

        recordJob?.cancel()
        recordJob = null
        playbackJob?.cancel()
        playbackJob = null

        releaseAudioEffects()

        val rec = recorder
        recorder = null
        runCatching { rec?.stop() }
        runCatching { rec?.release() }

        synchronized(playerLock) {
            val track = player
            player = null
            runCatching { track?.pause() }
            runCatching { track?.flush() }
            runCatching { track?.stop() }
            runCatching { track?.release() }
        }

        abandonVoiceAudioFocus()
        restoreCommunicationRouting()
    }

    @Suppress("DEPRECATION")
    private fun requestVoiceAudioFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener { /* keep playback uninterrupted on transient ducks */ }
                    .build()
                audioFocusRequest = req
                am.requestAudioFocus(req)
            } else {
                am.requestAudioFocus(null, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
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

    @Suppress("DEPRECATION")
    private fun configureCommunicationRouting(preferSpeaker: Boolean): String {
        val am = audioManager ?: return "Default"
        return runCatching {
            savedAudioMode = am.mode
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
                savedSpeakerphoneOn = am.isSpeakerphoneOn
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
        return runCatching {
            val builder = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes((minOutBuf * 3).coerceAtLeast(OUTPUT_BUFFER_MIN_BYTES))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            }
            builder.build()
                .takeIf { it.state == AudioTrack.STATE_INITIALIZED }
        }.getOrNull()
    }

    private fun attachAudioEffects(sessionId: Int) {
        if (sessionId <= 0) return
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        }
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                agc = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
            }
        }
    }

    private fun releaseAudioEffects() {
        runCatching { aec?.release() }; aec = null
        runCatching { ns?.release() }; ns = null
        runCatching { agc?.release() }; agc = null
    }

    companion object {
        const val POST_SPEECH_ECHO_TAIL_MS = 350L
        const val PLAYBACK_DRAIN_TAIL_MS = 650L
        const val OUTPUT_BUFFER_MIN_BYTES = 19_200 // ~400ms low-latency + jitter-safe @ 24 kHz 16-bit mono
        const val ECHO_BARGE_IN_THRESHOLD_RMS = 0.34f

        /** Pure JVM policy: strictly mute mic TX to digital zero-silence during loudspeaker playback. */
        fun shouldSendSpeakerGuardSilence(isSpeakingNow: Boolean, isPureFullDuplex: Boolean): Boolean =
            isSpeakingNow && !isPureFullDuplex
        private const val MIC_CHUNK_BYTES_50MS = 1_600 // 16 kHz * 2 bytes * 0.05s
        private const val MAX_QUEUED_CHUNKS = 480
        private val ZERO_SILENCE_50MS_B64: String by lazy {
            Base64.encodeToString(ByteArray(MIC_CHUNK_BYTES_50MS), Base64.NO_WRAP)
        }
    }
}
