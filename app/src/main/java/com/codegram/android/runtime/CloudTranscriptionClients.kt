package com.codegram.android.runtime

import android.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Pure JVM-testable JSON parsers for Groq Whisper and Gemini Live Transcribe APIs.
 */
object CloudTranscriptParsers {
    fun parseGroqTranscript(rawJson: String): String {
        if (rawJson.isBlank()) return ""
        return runCatching {
            JSONObject(rawJson).optString("text", "").trim().replace(Regex("\\s+"), " ")
        }.getOrDefault("")
    }

    fun extractGeminiErrorMessage(rawJson: String): String? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val root = JSONObject(rawJson)
            root.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun parseGeminiLiveFrame(rawJson: String): Pair<Boolean, String?> {
        if (rawJson.isBlank()) return false to null
        return runCatching {
            val root = JSONObject(rawJson)
            val setupDone = root.has("setupComplete")
            val serverContent = root.optJSONObject("serverContent") ?: return@runCatching setupDone to null

            val inputTrans = serverContent.optJSONObject("inputTranscription")?.optString("text")?.trim()
            if (!inputTrans.isNullOrEmpty()) return@runCatching false to inputTrans

            val outputTrans = serverContent.optJSONObject("outputTranscription")?.optString("text")?.trim()
            if (!outputTrans.isNullOrEmpty()) return@runCatching false to outputTrans

            val interimTrans = serverContent.optJSONObject("interimInputTranscription")?.optString("text")?.trim()
            if (!interimTrans.isNullOrEmpty()) return@runCatching false to interimTrans

            val parts = serverContent.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) {
                val sb = StringBuilder()
                for (i in 0 until parts.length()) {
                    val t = parts.optJSONObject(i)?.optString("text")?.trim().orEmpty()
                    if (t.isNotEmpty()) {
                        if (sb.isNotEmpty()) sb.append(' ')
                        sb.append(t)
                    }
                }
                if (sb.isNotEmpty()) return@runCatching false to sb.toString()
            }
            false to null
        }.getOrDefault(false to null)
    }

    fun buildGeminiSetupPayload(
        model: GeminiTranscribeModel,
        languageMode: VoiceLanguageMode
    ): String {
        val inputConfig = JSONObject().put("mode", "SMART")
        if (languageMode != VoiceLanguageMode.AUTO) {
            val code = if (languageMode == VoiceLanguageMode.HINDI) "hi-IN" else "en-IN"
            inputConfig.put("languageCodes", JSONArray().put(code))
        }
        val setup = JSONObject()
            .put("model", "models/${model.modelId}")
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("TEXT")))
            .put("inputAudioTranscription", inputConfig)
        return JSONObject().put("setup", setup).toString()
    }
}

/**
 * Real Groq Whisper Large v3 Turbo REST client (`POST /openai/v1/audio/transcriptions`).
 */
class GroqWhisperClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()
) {
    suspend fun transcribeWav(
        wavBytes: ByteArray,
        apiKey: String,
        languageMode: VoiceLanguageMode
    ): Result<Pair<String, Long>> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Groq API key not configured"))
        }
        val started = System.currentTimeMillis()
        runCatching {
            val bodyBuilder = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "file",
                    "audio.wav",
                    wavBytes.toRequestBody("audio/wav".toMediaType())
                )
                .addFormDataPart("model", MODEL_ID)
                .addFormDataPart("response_format", "json")
                .addFormDataPart("temperature", "0")

            if (languageMode != VoiceLanguageMode.AUTO) {
                bodyBuilder.addFormDataPart("language", languageMode.whisperCode)
            } else {
                bodyBuilder.addFormDataPart(
                    "prompt",
                    "Natural English, Hindi, or Hinglish mix (use clean readable script)."
                )
            }

            val req = Request.Builder()
                .url(TRANSCRIPTIONS_URL)
                .header("Authorization", "Bearer $cleanKey")
                .header("User-Agent", "CodeGram-Android")
                .post(bodyBuilder.build())
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val apiErr = runCatching {
                        JSONObject(raw).optJSONObject("error")?.optString("message").orEmpty()
                    }.getOrDefault("")
                    val detail = apiErr.take(90).ifBlank { "HTTP ${resp.code}" }
                    throw IllegalStateException("Groq HTTP ${resp.code}: $detail")
                }
                val text = CloudTranscriptParsers.parseGroqTranscript(raw)
                text to (System.currentTimeMillis() - started).coerceAtLeast(1L)
            }
        }
    }

    suspend fun testConnection(apiKey: String): VoiceConnectionTestResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext VoiceConnectionTestResult(
                engine = VoiceEngineType.GROQ_WHISPER,
                success = false,
                detail = "Enter and save a Groq API key first"
            )
        }
        val started = System.currentTimeMillis()
        runCatching {
            val req = Request.Builder()
                .url(MODELS_URL)
                .header("Authorization", "Bearer $cleanKey")
                .header("User-Agent", "CodeGram-Android")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                val body = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val hasTurbo = body.contains(MODEL_ID)
                    VoiceConnectionTestResult(
                        engine = VoiceEngineType.GROQ_WHISPER,
                        success = true,
                        httpCode = resp.code,
                        latencyMs = latency,
                        detail = if (hasTurbo) "$MODEL_ID available" else "Connected (model list OK)"
                    )
                } else {
                    VoiceConnectionTestResult(
                        engine = VoiceEngineType.GROQ_WHISPER,
                        success = false,
                        httpCode = resp.code,
                        latencyMs = latency,
                        detail = "HTTP ${resp.code}"
                    )
                }
            }
        }.getOrElse { err ->
            VoiceConnectionTestResult(
                engine = VoiceEngineType.GROQ_WHISPER,
                success = false,
                latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                detail = err.message?.take(80) ?: "Connection failed"
            )
        }
    }

    companion object {
        const val TRANSCRIPTIONS_URL = "https://api.groq.com/openai/v1/audio/transcriptions"
        const val MODELS_URL = "https://api.groq.com/openai/v1/models"
        const val MODEL_ID = "whisper-large-v3-turbo"
    }
}

/**
 * Real Gemini Live Transcribe WebSocket client supporting `gemini-3.5-transcribe-live`
 * and `gemini-transcribe-live-1` over `BidiGenerateContent`.
 */
class GeminiTranscribeClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()
) {
    suspend fun transcribePcm(
        pcmBytes: ByteArray,
        apiKey: String,
        model: GeminiTranscribeModel,
        languageMode: VoiceLanguageMode
    ): Result<Pair<String, Long>> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key not configured"))
        }
        val started = System.currentTimeMillis()
        val setupReady = CompletableDeferred<Unit>()
        val transcriptDone = CompletableDeferred<String>()
        val finalChunks = mutableListOf<String>()
        var latestInterim = ""

        val wsUrl = "$LIVE_WS_URL?key=$cleanKey"
        val req = Request.Builder()
            .url(wsUrl)
            .header("User-Agent", "CodeGram-Android")
            .build()

        var socket: WebSocket? = null
        try {
            socket = httpClient.newWebSocket(
                req,
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        val setupJson = CloudTranscriptParsers.buildGeminiSetupPayload(model, languageMode)
                        webSocket.send(setupJson)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val err = CloudTranscriptParsers.extractGeminiErrorMessage(text)
                        if (err != null) {
                            val ex = IllegalStateException("Gemini error: ${err.take(90)}")
                            setupReady.completeExceptionally(ex)
                            transcriptDone.completeExceptionally(ex)
                            return
                        }
                        val (isSetupDone, piece) = CloudTranscriptParsers.parseGeminiLiveFrame(text)
                        if (isSetupDone && !setupReady.isCompleted) {
                            setupReady.complete(Unit)
                        }
                        if (!piece.isNullOrBlank()) {
                            synchronized(finalChunks) {
                                if (text.contains("\"inputTranscription\"") || text.contains("\"outputTranscription\"") || text.contains("\"modelTurn\"")) {
                                    if (finalChunks.lastOrNull() != piece) finalChunks += piece
                                    latestInterim = ""
                                } else {
                                    latestInterim = piece
                                }
                            }
                        }
                        if (text.contains("\"turnComplete\":true") || text.contains("\"turnComplete\": true")) {
                            val joined = synchronized(finalChunks) {
                                (finalChunks + listOfNotNull(latestInterim.takeIf { it.isNotBlank() }))
                                    .joinToString(" ")
                                    .trim()
                            }
                            if (!transcriptDone.isCompleted) transcriptDone.complete(joined)
                        }
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        if (!setupReady.isCompleted) {
                            setupReady.completeExceptionally(
                                IllegalStateException("Gemini closed ($code): ${reason.ifBlank { "rejected" }}")
                            )
                        }
                        if (!transcriptDone.isCompleted) {
                            val joined = synchronized(finalChunks) {
                                (finalChunks + listOfNotNull(latestInterim.takeIf { it.isNotBlank() }))
                                    .joinToString(" ")
                                    .trim()
                            }
                            if (joined.isNotEmpty() || code == 1000) {
                                transcriptDone.complete(joined)
                            } else {
                                transcriptDone.completeExceptionally(
                                    IllegalStateException("Gemini closed ($code): ${reason.ifBlank { "error" }}")
                                )
                            }
                        }
                        webSocket.close(code, null)
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        val codePart = response?.code?.let { "HTTP $it: " }.orEmpty()
                        val ex = IllegalStateException("Gemini ${codePart}${t.message?.take(80) ?: "connection failed"}")
                        if (!setupReady.isCompleted) setupReady.completeExceptionally(ex)
                        if (!transcriptDone.isCompleted) transcriptDone.completeExceptionally(ex)
                    }
                }
            )

            val setupOk = withTimeoutOrNull(10_000L) {
                setupReady.await()
                true
            } ?: false
            if (!setupOk) {
                return@withContext Result.failure(IllegalStateException("Gemini Live setup timed out"))
            }

            // Stream 16kHz 16-bit mono PCM in 16000-byte (~0.5s) chunks
            val chunkSize = 16_000
            var offset = 0
            while (offset < pcmBytes.size) {
                val end = (offset + chunkSize).coerceAtMost(pcmBytes.size)
                val slice = pcmBytes.copyOfRange(offset, end)
                val b64 = Base64.encodeToString(slice, Base64.NO_WRAP)
                val mediaMsg = JSONObject().put(
                    "realtimeInput",
                    JSONObject().put(
                        "mediaChunks",
                        JSONArray().put(
                            JSONObject()
                                .put("mimeType", "audio/pcm;rate=16000")
                                .put("data", b64)
                        )
                    )
                ).toString()
                socket.send(mediaMsg)
                offset = end
            }

            // Signal end of audio stream so server finalizes transcript
            val endMsg = JSONObject().put(
                "clientContent",
                JSONObject().put("turnComplete", true)
            ).toString()
            socket.send(endMsg)

            val transcript = withTimeoutOrNull(15_000L) {
                transcriptDone.await()
            } ?: synchronized(finalChunks) {
                (finalChunks + listOfNotNull(latestInterim.takeIf { it.isNotBlank() }))
                    .joinToString(" ")
                    .trim()
            }
            Result.success(transcript.trim() to (System.currentTimeMillis() - started).coerceAtLeast(1L))
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { socket?.close(1000, "done") }
        }
    }

    suspend fun testConnection(
        apiKey: String,
        model: GeminiTranscribeModel
    ): VoiceConnectionTestResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext VoiceConnectionTestResult(
                engine = VoiceEngineType.GEMINI_TRANSCRIBE,
                success = false,
                detail = "Enter and save a Gemini API key first"
            )
        }
        val started = System.currentTimeMillis()
        runCatching {
            val url = "$MODELS_BASE_URL/${model.modelId}?key=$cleanKey"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "CodeGram-Android")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
                val body = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    VoiceConnectionTestResult(
                        engine = VoiceEngineType.GEMINI_TRANSCRIBE,
                        success = true,
                        httpCode = resp.code,
                        latencyMs = latency,
                        detail = "${model.modelId} reachable"
                    )
                } else {
                    val apiErr = CloudTranscriptParsers.extractGeminiErrorMessage(body)
                    VoiceConnectionTestResult(
                        engine = VoiceEngineType.GEMINI_TRANSCRIBE,
                        success = false,
                        httpCode = resp.code,
                        latencyMs = latency,
                        detail = apiErr?.take(70) ?: "HTTP ${resp.code}"
                    )
                }
            }
        }.getOrElse { err ->
            VoiceConnectionTestResult(
                engine = VoiceEngineType.GEMINI_TRANSCRIBE,
                success = false,
                latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                detail = err.message?.take(80) ?: "Connection failed"
            )
        }
    }

    companion object {
        const val LIVE_WS_URL =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        const val MODELS_BASE_URL =
            "https://generativelanguage.googleapis.com/v1beta/models"
    }
}
