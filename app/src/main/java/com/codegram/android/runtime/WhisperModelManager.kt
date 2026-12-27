package com.codegram.android.runtime

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Manages real on-device `whisper.cpp` GGML models downloaded from HuggingFace
 * (`ggerganov/whisper.cpp`), with progress %, cancel, SHA-256 verification, delete,
 * and automatic cleanup of legacy Vosk model directories.
 */
class WhisperModelManager(
    context: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeCalls = ConcurrentHashMap<WhisperModelVariant, Call>()
    private val activeJobs = ConcurrentHashMap<WhisperModelVariant, Job>()

    val modelsRoot: File
        get() = File(appContext.filesDir, "whisper_models").also { it.mkdirs() }

    private val _statuses = MutableStateFlow<Map<WhisperModelVariant, WhisperModelStatus>>(
        WhisperModelVariant.entries.associateWith { WhisperModelStatus.NotDownloaded }
    )
    val statuses: StateFlow<Map<WhisperModelVariant, WhisperModelStatus>> = _statuses.asStateFlow()

    init {
        refreshStatuses()
    }

    fun modelFile(variant: WhisperModelVariant): File = File(modelsRoot, variant.fileName)

    fun isModelInstalled(variant: WhisperModelVariant): Boolean {
        val file = modelFile(variant)
        return file.isFile && file.length() > 1_000_000L
    }

    fun findBestInstalledVariant(preferred: WhisperModelVariant): WhisperModelVariant? {
        if (isModelInstalled(preferred)) return preferred
        return WhisperModelVariant.entries.firstOrNull { isModelInstalled(it) }
    }

    /** Deletes legacy downloaded Vosk model files from app-private storage if present. */
    fun cleanupLegacyVoskModels() {
        runCatching {
            val legacyDir = File(appContext.filesDir, "vosk_models")
            if (legacyDir.exists()) legacyDir.deleteRecursively()
        }
    }

    fun refreshStatuses() {
        val map = mutableMapOf<WhisperModelVariant, WhisperModelStatus>()
        for (variant in WhisperModelVariant.entries) {
            val existing = _statuses.value[variant]
            if (existing is WhisperModelStatus.Downloading || existing is WhisperModelStatus.Verifying) {
                map[variant] = existing
                continue
            }
            val file = modelFile(variant)
            map[variant] = if (file.isFile && file.length() > 1_000_000L) {
                val exactMatch = file.length() == variant.exactSizeBytes
                WhisperModelStatus.Ready(sizeBytes = file.length(), verified = exactMatch)
            } else {
                WhisperModelStatus.NotDownloaded
            }
        }
        _statuses.value = map
    }

    fun downloadModel(variant: WhisperModelVariant) {
        if (activeJobs[variant]?.isActive == true) return
        val destFile = modelFile(variant)
        val tmpFile = File(modelsRoot, "${variant.fileName}.part")

        setStatus(variant, WhisperModelStatus.Downloading(0, 0L, variant.exactSizeBytes))

        val job = scope.launch {
            try {
                if (tmpFile.exists()) tmpFile.delete()
                val req = Request.Builder()
                    .url(variant.downloadUrl)
                    .header("User-Agent", "CodeGram-Android")
                    .build()
                val call = httpClient.newCall(req)
                activeCalls[variant] = call

                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Download failed (HTTP ${resp.code})")
                    }
                    val body = resp.body
                        ?: throw IllegalStateException("Empty download response")
                    val total = body.contentLength().takeIf { it > 0L } ?: variant.exactSizeBytes
                    var downloaded = 0L
                    var lastEmitMs = 0L
                    var lastPct = -1

                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                output.write(buf, 0, n)
                                downloaded += n
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 99)
                                val now = System.currentTimeMillis()
                                if (pct != lastPct || now - lastEmitMs >= 300L) {
                                    lastPct = pct
                                    lastEmitMs = now
                                    setStatus(variant, WhisperModelStatus.Downloading(pct, downloaded, total))
                                }
                            }
                            output.flush()
                        }
                    }
                }
                activeCalls.remove(variant)

                setStatus(variant, WhisperModelStatus.Verifying)
                if (tmpFile.length() != variant.exactSizeBytes) {
                    throw IllegalStateException(
                        "Size mismatch (${tmpFile.length()} vs ${variant.exactSizeBytes} bytes)"
                    )
                }
                val actualSha = computeSha256(tmpFile)
                if (!actualSha.equals(variant.sha256, ignoreCase = true)) {
                    throw IllegalStateException("SHA-256 verification failed")
                }

                if (destFile.exists()) destFile.delete()
                if (!tmpFile.renameTo(destFile)) {
                    tmpFile.copyTo(destFile, overwrite = true)
                    tmpFile.delete()
                }
                setStatus(variant, WhisperModelStatus.Ready(destFile.length(), verified = true))
            } catch (_: CancellationException) {
                runCatching { tmpFile.delete() }
                refreshStatuses()
            } catch (t: Throwable) {
                runCatching { tmpFile.delete() }
                val msg = t.message?.trim().orEmpty()
                if (msg.contains("Canceled", ignoreCase = true)) {
                    refreshStatuses()
                } else {
                    setStatus(
                        variant,
                        WhisperModelStatus.Error(msg.ifBlank { "Download failed" })
                    )
                }
            } finally {
                activeCalls.remove(variant)
                activeJobs.remove(variant)
            }
        }
        activeJobs[variant] = job
    }

    fun cancelDownload(variant: WhisperModelVariant) {
        runCatching { activeCalls.remove(variant)?.cancel() }
        activeJobs.remove(variant)?.cancel()
        runCatching { File(modelsRoot, "${variant.fileName}.part").delete() }
        refreshStatuses()
    }

    suspend fun verifyModel(variant: WhisperModelVariant): Result<String> = withContext(Dispatchers.IO) {
        val file = modelFile(variant)
        if (!file.isFile || file.length() == 0L) {
            setStatus(variant, WhisperModelStatus.NotDownloaded)
            return@withContext Result.failure(IllegalStateException("${variant.displayName} is not downloaded"))
        }
        setStatus(variant, WhisperModelStatus.Verifying)
        val sizeOk = file.length() == variant.exactSizeBytes
        val sha = runCatching { computeSha256(file) }.getOrElse { err ->
            setStatus(variant, WhisperModelStatus.Error(err.message ?: "Verify failed"))
            return@withContext Result.failure(err)
        }
        val shaOk = sha.equals(variant.sha256, ignoreCase = true)
        if (sizeOk && shaOk) {
            setStatus(variant, WhisperModelStatus.Ready(file.length(), verified = true))
            Result.success("Verified SHA-256 (${variant.approxSizeLabel})")
        } else {
            val errMsg = "Checksum mismatch — delete and re-download"
            setStatus(variant, WhisperModelStatus.Error(errMsg))
            Result.failure(IllegalStateException(errMsg))
        }
    }

    fun deleteModel(variant: WhisperModelVariant) {
        cancelDownload(variant)
        runCatching { modelFile(variant).delete() }
        runCatching { File(modelsRoot, "${variant.fileName}.part").delete() }
        setStatus(variant, WhisperModelStatus.NotDownloaded)
    }

    private fun setStatus(variant: WhisperModelVariant, status: WhisperModelStatus) {
        _statuses.update { it + (variant to status) }
    }

    companion object {
        fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
