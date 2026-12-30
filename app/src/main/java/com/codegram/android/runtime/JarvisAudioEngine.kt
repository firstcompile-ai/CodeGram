package com.codegram.android.runtime

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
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

/**
 * Full-duplex PCM audio engine for Gemini Live API (zero Android `TextToSpeech`).
 * - Captures 16 kHz 16-bit LE mono PCM in ~100ms chunks with AEC/NS/AGC when available.
 * - Plays 24 kHz 16-bit LE mono PCM through an `AudioTrack` buffer queue on a dedicated IO coroutine.
 * - Flushes playback immediately on barge-in (`serverContent.interrupted: true`).
 * - Restores `AudioManager` mode cleanly when stopped so phone audio is never stuck.
 */
class JarvisAudioEngine(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val running = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)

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
    private var playbackChannel: Channel<ByteArray>? = null

    private var recordJob: Job? = null
    private var playbackJob: Job? = null
    private val playerLock = Any()

    @SuppressLint("MissingPermission")
    fun start(
        onMicChunkBase64: (String) -> Unit,
        onMicRms: (Float) -> Unit,
        onOutputRms: (Float) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        if (running.getAndSet(true)) return true

        runCatching {
            audioManager?.let { am ->
                savedAudioMode = am.mode
                am.mode = AudioManager.MODE_IN_COMMUNICATION
            }
        }

        val track = createOutputTrack()
        if (track == null) {
            stop()
            onError("Audio output track unavailable")
            return false
        }
        player = track
        val channel = Channel<ByteArray>(capacity = MAX_QUEUED_CHUNKS)
        playbackChannel = channel

        runCatching { track.play() }.onFailure {
            stop()
            onError("Failed to start audio playback")
            return false
        }

        playbackJob = scope.launch {
            try {
                for (pcm in channel) {
                    if (!isActive || !running.get()) break
                    val rms = LiveVoiceTranscriptMerger.computePcmRmsFromBytes(pcm, pcm.size)
                    onOutputRms(rms)
                    var written = 0
                    while (written < pcm.size && isActive && running.get()) {
                        val n = synchronized(playerLock) {
                            val activeTrack = player ?: return@synchronized -1
                            runCatching {
                                activeTrack.write(pcm, written, pcm.size - written, AudioTrack.WRITE_BLOCKING)
                            }.getOrDefault(-1)
                        }
                        if (n <= 0) break
                        written += n
                    }
                }
            } finally {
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
            val chunk = ByteArray(MIC_CHUNK_BYTES_100MS)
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
                        delay(10L)
                        continue
                    }
                    if (muted.get()) {
                        onMicRms(0f)
                        continue
                    }
                    val rms = LiveVoiceTranscriptMerger.computePcmRmsFromBytes(chunk, read)
                    onMicRms(rms)
                    val slice = if (read == chunk.size) chunk else chunk.copyOf(read)
                    val b64 = Base64.encodeToString(slice, Base64.NO_WRAP)
                    onMicChunkBase64(b64)
                }
            } finally {
                onMicRms(0f)
            }
        }
        return true
    }

    fun setMuted(value: Boolean) {
        muted.set(value)
    }

    fun enqueuePlaybackBase64(base64Pcm24k: String) {
        if (!running.get() || base64Pcm24k.isBlank()) return
        val bytes = runCatching { Base64.decode(base64Pcm24k, Base64.DEFAULT) }.getOrNull() ?: return
        if (bytes.isEmpty()) return
        val ch = playbackChannel ?: return
        if (ch.trySend(bytes).isFailure) {
            // Drop oldest queued chunk to keep live latency tight if playback stalls.
            ch.tryReceive()
            ch.trySend(bytes)
        }
    }

    fun flushPlayback() {
        playbackChannel?.let { ch ->
            while (ch.tryReceive().isSuccess) {
                // drain queued PCM
            }
        }
        synchronized(playerLock) {
            val track = player ?: return
            runCatching {
                track.pause()
                track.flush()
                if (running.get()) {
                    track.play()
                }
            }
        }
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

        savedAudioMode?.let { mode ->
            savedAudioMode = null
            runCatching { audioManager?.mode = mode }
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
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes((minOutBuf * 2).coerceAtLeast(sampleRate / 2))
                .build()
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
        private const val MIC_CHUNK_BYTES_100MS = 3_200 // 16 kHz * 2 bytes * 0.1s
        private const val MAX_QUEUED_CHUNKS = 128
    }
}
