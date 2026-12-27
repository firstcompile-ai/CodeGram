package com.codegram.android.runtime

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class SttInstalledAssets(
    val binaryGuestPath: String,
    val libDirGuestPath: String,
    val encoderGuestPath: String,
    val decoderGuestPath: String,
    val tokensGuestPath: String
)

/**
 * One-time installer & locator for real on-device ARM64 neural STT (`sherpa-onnx` v2.0.4 +
 * multilingual quantized Whisper Tiny INT8 ONNX supporting Hindi, English, and Hinglish).
 *
 * - Stored cleanly in `context.filesDir/stt_models/` (mirrored/extracted into PRoot `/root/.codegram_stt/`).
 * - Zero paid API (`$0/month`), zero APK bloat, zero localhost HTTP ports (direct file/stdio pipe).
 */
class SttModelManager(
    private val context: Context,
    private val prootLauncher: PRootLauncher
) {
    val modelsDir: File
        get() = File(context.filesDir, "stt_models").also { it.mkdirs() }

    private val guestBaseDir = "/root/.codegram_stt"
    private val hostBaseDir: File
        get() = File(prootLauncher.rootfsDir, guestBaseDir.trimStart('/'))

    fun findInstalledAssets(): SttInstalledAssets? {
        val binHost = findFileRecursive(File(hostBaseDir, "runtime"), "sherpa-onnx-offline") ?: return null
        val libDirHost = File(binHost.parentFile?.parentFile ?: return null, "lib")
        val modelRoot = File(hostBaseDir, "model")
        val encoder = findFileRecursive(modelRoot, "tiny-encoder.int8.onnx") ?: return null
        val decoder = findFileRecursive(modelRoot, "tiny-decoder.int8.onnx") ?: return null
        val tokens = findFileRecursive(modelRoot, "tiny-tokens.txt") ?: return null
        if (!binHost.isFile || !encoder.isFile || !decoder.isFile || !tokens.isFile) return null
        return SttInstalledAssets(
            binaryGuestPath = toGuestPath(binHost),
            libDirGuestPath = toGuestPath(libDirHost),
            encoderGuestPath = toGuestPath(encoder),
            decoderGuestPath = toGuestPath(decoder),
            tokensGuestPath = toGuestPath(tokens)
        )
    }

    fun isReady(): Boolean = prootLauncher.isRootfsReady() && findInstalledAssets() != null

    /**
     * Downloads the official `sherpa-onnx` ARM64 runtime (`43.8 MB`) and multilingual Whisper Tiny
     * ONNX model (`116 MB`) once into `filesDir/stt_models/`, then extracts into `/root/.codegram_stt/`
     * via PRoot Python's stdlib `tarfile` (zero extra apt packages, zero localhost ports).
     */
    suspend fun ensureInstalled(
        onProgress: (percent: Int, label: String) -> Unit
    ): Result<SttInstalledAssets> = withContext(Dispatchers.IO) {
        if (!prootLauncher.isRootfsReady()) {
            return@withContext Result.failure(IllegalStateException("Finish Linux runtime setup to enable offline voice"))
        }
        findInstalledAssets()?.let { return@withContext Result.success(it) }

        val runtimeArchive = File(modelsDir, "sherpa-onnx-runtime-arm64.tar.bz2")
        val modelArchive = File(modelsDir, "sherpa-onnx-whisper-tiny.tar.bz2")

        // Step 1: Download ARM64 sherpa-onnx runtime (0% -> 28%)
        if (!runtimeArchive.isFile || runtimeArchive.length() < 10_000_000L) {
            onProgress(1, "Preparing voice engine \u00b7 1%")
            val dl = downloadWithRedirects(RUNTIME_URL, runtimeArchive) { pct ->
                val scaled = (pct * 0.28f).toInt().coerceIn(1, 28)
                onProgress(scaled, "Preparing voice engine \u00b7 $scaled%")
            }
            if (dl.isFailure) return@withContext Result.failure(dl.exceptionOrNull()!!)
        } else {
            onProgress(28, "Preparing voice engine \u00b7 28%")
        }

        // Step 2: Download multilingual Whisper Tiny INT8 model (28% -> 88%)
        if (!modelArchive.isFile || modelArchive.length() < 40_000_000L) {
            val dl = downloadWithRedirects(WHISPER_TINY_URL, modelArchive) { pct ->
                val scaled = (28 + pct * 0.60f).toInt().coerceIn(28, 88)
                onProgress(scaled, "Preparing voice engine \u00b7 $scaled%")
            }
            if (dl.isFailure) return@withContext Result.failure(dl.exceptionOrNull()!!)
        } else {
            onProgress(88, "Preparing voice engine \u00b7 88%")
        }

        // Step 3: Stage archives inside PRoot tmp and extract cleanly using Python stdlib tarfile (88% -> 100%)
        onProgress(90, "Preparing voice engine \u00b7 90%")
        val stagedDir = File(prootLauncher.rootfsDir, "tmp/codegram_stt_setup").also { it.mkdirs() }
        val stagedRt = File(stagedDir, runtimeArchive.name)
        val stagedModel = File(stagedDir, modelArchive.name)
        runtimeArchive.copyTo(stagedRt, overwrite = true)
        modelArchive.copyTo(stagedModel, overwrite = true)

        val extractCmd = """
            python3 -c '
import os, tarfile, shutil
os.makedirs("/root/.codegram_stt/runtime", exist_ok=True)
os.makedirs("/root/.codegram_stt/model", exist_ok=True)
with tarfile.open("/tmp/codegram_stt_setup/${runtimeArchive.name}", "r:bz2") as t:
    t.extractall("/root/.codegram_stt/runtime")
with tarfile.open("/tmp/codegram_stt_setup/${modelArchive.name}", "r:bz2") as t:
    t.extractall("/root/.codegram_stt/model")
for root, dirs, files in os.walk("/root/.codegram_stt/runtime"):
    for fn in files:
        if fn.startswith("sherpa-onnx"):
            os.chmod(os.path.join(root, fn), 0o755)
shutil.rmtree("/tmp/codegram_stt_setup", ignore_errors=True)
'
        """.trimIndent()

        val res = runCatching {
            prootLauncher.runGuestCommand(extractCmd, guestCwd = "/root", inactivityTimeoutMs = 180_000L)
        }
        runCatching { stagedDir.deleteRecursively() }

        val exitPair = res.getOrNull()
        if (exitPair == null || exitPair.first != 0) {
            return@withContext Result.failure(IllegalStateException("Voice engine extraction failed"))
        }

        val installed = findInstalledAssets()
            ?: return@withContext Result.failure(IllegalStateException("Voice engine files missing after extract"))
        onProgress(100, "Voice engine ready")
        Result.success(installed)
    }

    /**
     * Runs real ARM64 `sherpa-onnx-offline` directly via PRoot file/stdio pipe (zero localhost ports).
     * Returns the clean transcribed text for [wavHostFile].
     */
    suspend fun transcribeWavFile(
        assets: SttInstalledAssets,
        wavBytes: ByteArray
    ): String = withContext(Dispatchers.IO) {
        val wavHost = File(prootLauncher.rootfsDir, "tmp/codegram_stt_chunk.wav")
        wavHost.parentFile?.mkdirs()
        wavHost.writeBytes(wavBytes)
        val cmd = buildString {
            append("LD_LIBRARY_PATH='${assets.libDirGuestPath}' ")
            append("'${assets.binaryGuestPath}' ")
            append("--whisper-encoder='${assets.encoderGuestPath}' ")
            append("--whisper-decoder='${assets.decoderGuestPath}' ")
            append("--tokens='${assets.tokensGuestPath}' ")
            append("--whisper-task=transcribe ")
            append("--num-threads=4 ")
            append("/tmp/codegram_stt_chunk.wav 2>&1")
        }
        val out = runCatching {
            prootLauncher.runGuestCommand(cmd, guestCwd = "/root", inactivityTimeoutMs = 30_000L)
        }.getOrNull() ?: return@withContext ""
        val raw = out.second
        parseSherpaStdout(raw)
    }

    private fun downloadWithRedirects(
        urlStr: String,
        target: File,
        onPercent: (Int) -> Unit
    ): Result<File> {
        var currentUrl = urlStr
        val tmp = File(target.parentFile, "${target.name}.part")
        repeat(6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "CodeGram-Android")
            }
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                        ?: return Result.failure(IllegalStateException("Redirect missing Location"))
                    currentUrl = loc
                    return@repeat
                }
                if (code !in 200..299) {
                    return Result.failure(IllegalStateException("Voice download failed (HTTP $code)"))
                }
                val total = conn.contentLengthLong.coerceAtLeast(-1L)
                var readTotal = 0L
                var lastPct = -1
                conn.inputStream.use { inp ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            readTotal += n
                            if (total > 0L) {
                                val pct = ((readTotal * 100L) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onPercent(pct)
                                }
                            }
                        }
                    }
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                return Result.success(target)
            } catch (t: Throwable) {
                return Result.failure(t)
            } finally {
                conn.disconnect()
            }
        }
        return Result.failure(IllegalStateException("Too many redirects downloading voice model"))
    }

    private fun findFileRecursive(root: File, name: String): File? {
        if (!root.exists()) return null
        return root.walkTopDown().maxDepth(4).firstOrNull { it.isFile && it.name == name }
    }

    private fun toGuestPath(hostFile: File): String {
        val rootPath = prootLauncher.rootfsDir.absolutePath.trimEnd('/')
        val full = hostFile.absolutePath
        return if (full.startsWith(rootPath)) full.removePrefix(rootPath).ifBlank { "/" } else full
    }

    companion object {
        const val RUNTIME_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-v2.0.4-linux-aarch64-shared-cpu.tar.bz2"
        const val WHISPER_TINY_URL =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2"

        /**
         * Extracts the clean spoken transcript from `sherpa-onnx-offline` stdout output.
         * Strips `{"text": ...}` JSON wrappers, timestamps, and C++ init logs.
         */
        fun parseSherpaStdout(raw: String): String {
            if (raw.isBlank()) return ""
            // Prefer JSON line emitted by sherpa-onnx-offline: {"text": "...", ...}
            val lines = raw.lines()
            for (ln in lines.asReversed()) {
                val trimmed = ln.trim()
                if (trimmed.startsWith("{") && trimmed.contains("\"text\"")) {
                    val m = Regex("\"text\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").find(trimmed)
                    if (m != null) {
                        val decoded = m.groupValues[1]
                            .replace("\\\"", "\"")
                            .replace("\\n", " ")
                            .replace("\\\\", "\\")
                            .trim()
                        if (decoded.isNotEmpty() && !decoded.startsWith("[")) return decoded
                    }
                }
            }
            // Fallback: clean plain transcript line after "----"
            val afterSep = raw.substringAfterLast("----", "").trim()
            if (afterSep.isNotBlank()) {
                val cleaned = afterSep.lines()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("/tmp/") && !it.startsWith("Elapsed") && !it.startsWith("Real time") && !it.startsWith("Audio duration") }
                    .joinToString(" ")
                    .trim()
                if (cleaned.isNotBlank()) return cleaned
            }
            return ""
        }
    }
}
