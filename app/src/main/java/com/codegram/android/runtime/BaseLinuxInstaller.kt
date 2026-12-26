package com.codegram.android.runtime

import android.system.Os
import com.codegram.android.data.SetupProgress
import com.codegram.android.data.SetupStage
import com.codegram.android.data.StageStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class BaseLinuxInstaller(private val launcher: PRootLauncher) {

    private data class RootfsMirror(val name: String, val url: String, val sha256Url: String)

    private val mirrors = listOf(
        RootfsMirror(
            name = "ubuntu-base-24.04.5-base-arm64.tar.gz",
            url = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.5-base-arm64.tar.gz",
            sha256Url = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/SHA256SUMS"
        ),
        RootfsMirror(
            name = "ubuntu-base-24.04.4-base-arm64.tar.gz",
            url = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.4-base-arm64.tar.gz",
            sha256Url = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/SHA256SUMS"
        ),
        RootfsMirror(
            name = "ubuntu-base-24.04.3-base-arm64.tar.gz",
            url = "https://mirrors.edge.kernel.org/ubuntu-cdimage/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.3-base-arm64.tar.gz",
            sha256Url = "https://mirrors.edge.kernel.org/ubuntu-cdimage/ubuntu-base/releases/24.04/release/SHA256SUMS"
        )
    )

    private val estimatedTotalBytes = 350L * 1024L * 1024L

    fun install(): Flow<SetupProgress> = flow {
        val stages = SetupProgress.defaultBaseStages().toMutableList()

        fun markStage(idx: Int, status: StageStatus) {
            val pos = idx - 1
            if (pos in stages.indices) {
                stages[pos] = stages[pos].copy(status = status)
            }
        }

        // Stage 1: Verify native PRoot engine
        markStage(1, StageStatus.RUNNING)
        emit(
            SetupProgress(
                stageIndex = 1,
                stageTitle = "Stage 1 of 4 — Verifying ARM64 PRoot engine",
                activeFile = "jniLibs/arm64-v8a/libproot.so",
                downloadedBytes = 0L,
                totalBytes = estimatedTotalBytes,
                percent = 3,
                stages = stages.toList()
            )
        )

        if (!launcher.areNativeBinariesReady()) {
            markStage(1, StageStatus.ERROR)
            emit(
                SetupProgress(
                    stageIndex = 1,
                    stageTitle = "Stage 1 of 4 — PRoot engine missing",
                    activeFile = launcher.prootBinary.name,
                    stages = stages.toList(),
                    error = "ARM64 libproot.so or libproot_loader.so is missing from native libraries."
                )
            )
            return@flow
        }
        launcher.ensureVersionedLibSymlinks()
        markStage(1, StageStatus.DONE)

        // Stage 2: Download with mirror fallback + SHA-256 check + extract RootFS
        markStage(2, StageStatus.RUNNING)
        val archiveFile = File(launcher.runtimeRoot, "rootfs_download.tar.gz")
        launcher.runtimeRoot.mkdirs()

        var downloadSucceeded = false
        var lastError = "All Ubuntu ARM64 mirrors failed."
        var rootfsBytes = 0L

        for (mirror in mirrors) {
            try {
                emit(
                    SetupProgress(
                        stageIndex = 2,
                        stageTitle = "Stage 2 of 4 — Downloading Linux RootFS",
                        activeFile = mirror.name,
                        downloadedBytes = 0L,
                        totalBytes = estimatedTotalBytes,
                        percent = 8,
                        stages = stages.toList()
                    )
                )

                val expectedSha = fetchExpectedSha256(mirror.sha256Url, mirror.name)
                val conn = (URL(mirror.url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                }
                conn.connect()
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("HTTP ${conn.responseCode} from ${mirror.url}")
                }
                val contentLength = conn.contentLengthLong.takeIf { it > 0L } ?: (32L * 1024L * 1024L)
                val digest = MessageDigest.getInstance("SHA-256")
                val startNs = System.nanoTime()
                var readTotal = 0L
                var lastEmitMs = 0L

                conn.inputStream.use { input ->
                    FileOutputStream(archiveFile).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n <= 0) break
                            output.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            readTotal += n
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastEmitMs > 180L) {
                                lastEmitMs = nowMs
                                val elapsedSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                                val speed = (readTotal / elapsedSec).toLong()
                                val pct = (8 + (readTotal.toDouble() / contentLength * 24.0)).toInt().coerceIn(8, 32)
                                emit(
                                    SetupProgress(
                                        stageIndex = 2,
                                        stageTitle = "Stage 2 of 4 — Downloading Linux RootFS",
                                        activeFile = mirror.name,
                                        downloadedBytes = readTotal,
                                        totalBytes = contentLength,
                                        bytesPerSec = speed,
                                        percent = pct,
                                        stages = stages.toList()
                                    )
                                )
                            }
                        }
                    }
                }
                conn.disconnect()

                if (expectedSha != null) {
                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        archiveFile.delete()
                        throw SecurityException("SHA-256 mismatch for ${mirror.name}")
                    }
                }
                rootfsBytes = readTotal
                downloadSucceeded = true
                break
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                archiveFile.delete()
            }
        }

        if (!downloadSucceeded) {
            markStage(2, StageStatus.ERROR)
            emit(
                SetupProgress(
                    stageIndex = 2,
                    stageTitle = "Stage 2 of 4 — Download failed",
                    activeFile = "rootfs_download.tar.gz",
                    stages = stages.toList(),
                    error = lastError
                )
            )
            return@flow
        }

        // Extract tarball preserving symlinks and executable permissions
        try {
            launcher.rootfsDir.mkdirs()
            var extractedCount = 0
            var lastEmitMs = 0L
            TarArchiveInputStream(
                GzipCompressorInputStream(BufferedInputStream(archiveFile.inputStream()))
            ).use { tar ->
                var entry: TarArchiveEntry? = tar.nextEntry
                while (entry != null) {
                    val cleanName = entry.name.removePrefix("./").removePrefix("/")
                    if (cleanName.isNotEmpty() && !cleanName.contains("..")) {
                        val target = File(launcher.rootfsDir, cleanName)
                        when {
                            entry.isDirectory -> target.mkdirs()
                            entry.isSymbolicLink -> {
                                target.parentFile?.mkdirs()
                                runCatching {
                                    if (target.exists()) target.delete()
                                    Os.symlink(entry.linkName, target.absolutePath)
                                }
                            }
                            entry.isLink -> {
                                target.parentFile?.mkdirs()
                                val linkTarget = File(launcher.rootfsDir, entry.linkName.removePrefix("./"))
                                if (linkTarget.exists()) {
                                    runCatching {
                                        if (target.exists()) target.delete()
                                        Os.link(linkTarget.absolutePath, target.absolutePath)
                                    }
                                }
                            }
                            else -> {
                                target.parentFile?.mkdirs()
                                FileOutputStream(target).use { out ->
                                    tar.copyTo(out)
                                }
                                runCatching { Os.chmod(target.absolutePath, entry.mode and 0x1FF) }
                            }
                        }
                        extractedCount++
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastEmitMs > 220L) {
                            lastEmitMs = nowMs
                            val pct = (32 + (extractedCount / 180.0).coerceAtMost(18.0)).toInt().coerceIn(32, 50)
                            emit(
                                SetupProgress(
                                    stageIndex = 2,
                                    stageTitle = "Stage 2 of 4 — Extracting Linux RootFS",
                                    activeFile = "rootfs/$cleanName",
                                    downloadedBytes = rootfsBytes,
                                    totalBytes = estimatedTotalBytes,
                                    percent = pct,
                                    stages = stages.toList()
                                )
                            )
                        }
                    }
                    entry = tar.nextEntry
                }
            }
            archiveFile.delete()
            launcher.ensureRuntimeLayout()
            markStage(2, StageStatus.DONE)
        } catch (e: Exception) {
            markStage(2, StageStatus.ERROR)
            emit(
                SetupProgress(
                    stageIndex = 2,
                    stageTitle = "Stage 2 of 4 — Extraction failed",
                    activeFile = "rootfs_download.tar.gz",
                    stages = stages.toList(),
                    error = e.message ?: "RootFS extraction error."
                )
            )
            return@flow
        }

        // Stage 3: Install shared Node.js 22 LTS, npm, Python 3, Git inside PRoot
        markStage(3, StageStatus.RUNNING)
        val pkgSteps = listOf(
            "Updating package lists" to "apt-get update -qq",
            "Installing core utilities" to "apt-get install -y --no-install-recommends ca-certificates curl git python3 python3-pip gnupg xz-utils bash",
            "Installing Node.js 22 LTS & npm" to "apt-get install -y --no-install-recommends nodejs npm || (curl -fsSL https://deb.nodesource.com/setup_22.x | bash - && apt-get install -y --no-install-recommends nodejs)"
        )
        var currentPct = 52
        for ((label, cmd) in pkgSteps) {
            emit(
                SetupProgress(
                    stageIndex = 3,
                    stageTitle = "Stage 3 of 4 — Installing Node.js, Python 3, Git",
                    activeFile = label,
                    downloadedBytes = launcher.computeRuntimeSizeBytes().coerceAtLeast(rootfsBytes),
                    totalBytes = estimatedTotalBytes,
                    percent = currentPct,
                    stages = stages.toList()
                )
            )
            val (code, output) = launcher.runGuestCommand(cmd)
            if (code != 0) {
                markStage(3, StageStatus.ERROR)
                emit(
                    SetupProgress(
                        stageIndex = 3,
                        stageTitle = "Stage 3 of 4 — Package install failed",
                        activeFile = label,
                        stages = stages.toList(),
                        error = output.lines().takeLast(4).joinToString(" ").ifBlank { "Exit code $code" }
                    )
                )
                return@flow
            }
            currentPct += 13
        }
        markStage(3, StageStatus.DONE)

        // Stage 4: Real verification commands
        markStage(4, StageStatus.RUNNING)
        emit(
            SetupProgress(
                stageIndex = 4,
                stageTitle = "Stage 4 of 4 — Verifying environment",
                activeFile = "node -v && python3 --version && git --version",
                downloadedBytes = launcher.computeRuntimeSizeBytes(),
                totalBytes = launcher.computeRuntimeSizeBytes().coerceAtLeast(estimatedTotalBytes),
                percent = 94,
                stages = stages.toList()
            )
        )
        val (verifyCode, verifyOut) = launcher.runGuestCommand(
            "node -v && python3 --version && git --version"
        )
        if (verifyCode != 0) {
            markStage(4, StageStatus.ERROR)
            emit(
                SetupProgress(
                    stageIndex = 4,
                    stageTitle = "Stage 4 of 4 — Verification failed",
                    activeFile = "healthcheck",
                    stages = stages.toList(),
                    error = verifyOut.ifBlank { "Runtime check exited with code $verifyCode" }
                )
            )
            return@flow
        }

        val finalSize = launcher.computeRuntimeSizeBytes()
        markStage(4, StageStatus.DONE)
        emit(
            SetupProgress(
                stageIndex = 4,
                stageTitle = "Base Linux runtime ready",
                activeFile = verifyOut.replace("\n", "  "),
                downloadedBytes = finalSize,
                totalBytes = finalSize,
                percent = 100,
                stages = stages.toList(),
                completed = true
            )
        )
    }.flowOn(Dispatchers.IO)

    private fun fetchExpectedSha256(shaUrl: String, fileName: String): String? {
        return runCatching {
            val conn = (URL(shaUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
            }
            conn.inputStream.bufferedReader().useLines { lines ->
                lines.firstOrNull { it.endsWith(fileName) }?.trim()?.substringBefore(' ')
            }
        }.getOrNull()
    }
}
