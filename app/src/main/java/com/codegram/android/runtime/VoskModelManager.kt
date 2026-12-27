package com.codegram.android.runtime

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

enum class VoiceLang(
    val code: String,
    val shortLabel: String,
    val archiveUrl: String,
    val approxSizeMb: Int
) {
    EN_IN(
        code = "en-IN",
        shortLabel = "EN",
        archiveUrl = "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip",
        approxSizeMb = 36
    ),
    HI_IN(
        code = "hi-IN",
        shortLabel = "HI",
        archiveUrl = "https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip",
        approxSizeMb = 42
    );

    fun toggled(): VoiceLang = if (this == EN_IN) HI_IN else EN_IN
}

/**
 * Real on-demand Vosk offline speech model manager.
 * - Stores extracted models permanently in `File(context.filesDir, "vosk_models/<lang>")`.
 * - Streams official `.zip` downloads via OkHttp with real `0..100%` progress.
 * - Extracts safely with zip-slip protection (`canonicalPath` check) and removes the `.zip`.
 * - Zero API cost (`$0/month`), 100% offline on every subsequent Mic tap.
 */
class VoskModelManager(
    private val context: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {
    val modelsRoot: File
        get() = File(context.filesDir, "vosk_models").also { it.mkdirs() }

    fun modelDir(lang: VoiceLang): File = File(modelsRoot, lang.code)

    fun isModelReady(lang: VoiceLang): Boolean {
        val dir = modelDir(lang)
        return dir.isDirectory &&
            File(dir, "am").isDirectory &&
            File(dir, "conf").isDirectory
    }

    /**
     * Ensures the requested [lang] model exists on disk, downloading & extracting once if absent.
     * Reports real download progress via [onProgress] (`0..100`).
     */
    suspend fun ensureModelReady(
        lang: VoiceLang,
        onProgress: (percent: Int, label: String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (isModelReady(lang)) {
            onProgress(100, "")
            return@withContext Result.success(modelDir(lang))
        }

        val targetDir = modelDir(lang)
        val zipFile = File(modelsRoot, "${lang.code}.zip")
        val tmpZip = File(modelsRoot, "${lang.code}.zip.part")
        val extractTemp = File(modelsRoot, "${lang.code}_tmp")

        try {
            onProgress(0, "Downloading voice model \u00b7 0%")
            val req = Request.Builder()
                .url(lang.archiveUrl)
                .header("User-Agent", "CodeGram-Android")
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Voice model download failed (HTTP ${resp.code})")
                    )
                }
                val body = resp.body
                    ?: return@withContext Result.failure(IllegalStateException("Empty voice model response"))
                val total = body.contentLength()
                var downloaded = 0L
                var lastPct = -1
                body.byteStream().use { inp ->
                    FileOutputStream(tmpZip).use { out ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            downloaded += n
                            if (total > 0L) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 99)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct, "Downloading voice model \u00b7 $pct%")
                                }
                            }
                        }
                    }
                }
            }

            if (zipFile.exists()) zipFile.delete()
            if (!tmpZip.renameTo(zipFile)) {
                tmpZip.copyTo(zipFile, overwrite = true)
                tmpZip.delete()
            }

            onProgress(99, "Unpacking voice model\u2026")
            if (extractTemp.exists()) extractTemp.deleteRecursively()
            extractTemp.mkdirs()

            val extractCanonical = extractTemp.canonicalPath + File.separator
            ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val dest = File(extractTemp, entry.name)
                    val destCanonical = dest.canonicalPath
                    // Strict zip-slip protection
                    if (!destCanonical.startsWith(extractCanonical) && destCanonical != extractTemp.canonicalPath) {
                        zis.closeEntry()
                        throw SecurityException("Blocked unsafe zip entry: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        dest.mkdirs()
                    } else {
                        dest.parentFile?.mkdirs()
                        FileOutputStream(dest).use { fos ->
                            while (true) {
                                val n = zis.read(buf)
                                if (n <= 0) break
                                fos.write(buf, 0, n)
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }

            // Locate the actual model root (archive wraps files inside `vosk-model-small-.../`)
            val unpackedRoot = when {
                File(extractTemp, "am").isDirectory && File(extractTemp, "conf").isDirectory -> extractTemp
                else -> extractTemp.listFiles()?.firstOrNull {
                    it.isDirectory && File(it, "am").isDirectory && File(it, "conf").isDirectory
                } ?: return@withContext Result.failure(
                    IllegalStateException("Extracted voice model is incomplete")
                )
            }

            if (targetDir.exists()) targetDir.deleteRecursively()
            if (!unpackedRoot.renameTo(targetDir)) {
                unpackedRoot.copyRecursively(targetDir, overwrite = true)
            }
            extractTemp.deleteRecursively()
            zipFile.delete()

            if (!isModelReady(lang)) {
                return@withContext Result.failure(IllegalStateException("Voice model verification failed"))
            }
            onProgress(100, "")
            Result.success(targetDir)
        } catch (t: Throwable) {
            runCatching { tmpZip.delete() }
            runCatching { zipFile.delete() }
            runCatching { extractTemp.deleteRecursively() }
            Result.failure(t)
        }
    }
}
