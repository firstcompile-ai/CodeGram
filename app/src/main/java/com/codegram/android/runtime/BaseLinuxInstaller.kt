package com.codegram.android.runtime

import android.system.Os
import com.codegram.android.data.SetupProgress
import com.codegram.android.data.StageStatus
import com.codegram.android.data.TelemetryMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.ArrayDeque

class BaseLinuxInstaller(private val launcher: PRootLauncher) {

    companion object {
        /**
         * Skips bloat paths directly during tar extraction for 3x faster setup and smaller footprint:
         *   - usr/share/doc/ *
         *   - usr/share/man/ *
         *   - usr/share/info/ *
         *   - non-English usr/share/locale/ * (keeps only en* locales)
         */
        fun shouldSkipExtractionEntry(cleanName: String): Boolean {
            if (cleanName.startsWith("usr/share/doc/") || cleanName == "usr/share/doc") return true
            if (cleanName.startsWith("usr/share/man/") || cleanName == "usr/share/man") return true
            if (cleanName.startsWith("usr/share/info/") || cleanName == "usr/share/info") return true
            if (cleanName.startsWith("usr/share/locale/")) {
                val remainder = cleanName.removePrefix("usr/share/locale/")
                val localeDir = remainder.substringBefore('/')
                // Keep top-level files (e.g. locale.alias) and en* locale directories only.
                if (remainder.contains('/') && !localeDir.startsWith("en")) {
                    return true
                }
            }
            return false
        }
    }

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        @Volatile
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) bytesRead++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) bytesRead += n
            return n
        }
    }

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

    private val nodeDistBase = "https://nodejs.org/dist/latest-v22.x"

    private val aptFlags =
        "-o APT::Sandbox::User=root " +
            "-o Acquire::Retries=3 " +
            "-o Acquire::http::Timeout=25 " +
            "-o Acquire::https::Timeout=25 " +
            "-o Dpkg::Options::=\"--force-confdef\" " +
            "-o Dpkg::Options::=\"--force-confold\" " +
            "-o Dpkg::Options::=\"--force-unsafe-io\""

    fun install(resetFirst: Boolean = false): Flow<SetupProgress> = callbackFlow {
        val stages = SetupProgress.defaultBaseStages().toMutableList()

        fun markStage(idx: Int, status: StageStatus) {
            val pos = idx - 1
            if (pos in stages.indices) {
                stages[pos] = stages[pos].copy(status = status)
            }
        }

        fun publish(progress: SetupProgress) {
            trySend(progress)
        }

        // Safe crash recovery: clean up orphaned PRoot processes & stale apt/dpkg locks first
        if (resetFirst) {
            launcher.resetBaseRuntime()
        } else {
            launcher.killOrphanPRootProcesses()
            launcher.removeStaleAptLocks()
        }
        launcher.markSetupInProgress()

        // Stage 1: Verify native PRoot engine
        markStage(1, StageStatus.RUNNING)
        publish(
            SetupProgress(
                stageIndex = 1,
                stageTitle = "Stage 1 of 4 — Verifying PRoot engine",
                activeFile = "jniLibs/arm64-v8a/libproot.so",
                percent = 3,
                telemetryMode = TelemetryMode.VERIFYING,
                stages = stages.toList()
            )
        )

        if (!launcher.areNativeBinariesReady()) {
            markStage(1, StageStatus.ERROR)
            publish(
                SetupProgress(
                    stageIndex = 1,
                    stageTitle = "Stage 1 of 4 — PRoot engine missing",
                    activeFile = launcher.prootBinary.name,
                    telemetryMode = TelemetryMode.VERIFYING,
                    stages = stages.toList(),
                    error = "ARM64 libproot.so or libproot_loader.so is missing from native libraries."
                )
            )
            close()
            return@callbackFlow
        }
        launcher.ensureVersionedLibSymlinks()
        markStage(1, StageStatus.DONE)

        // Stage 2: Reuse existing valid RootFS on crash-resume (run dpkg --configure -a), else download (~30 MB) + extract
        markStage(2, StageStatus.RUNNING)
        val archiveFile = File(launcher.runtimeRoot, "rootfs_download.tar.gz")
        launcher.runtimeRoot.mkdirs()

        val reusingExistingRootfs = !resetFirst && launcher.hasExtractedRootfsWithDpkg()
        if (reusingExistingRootfs) {
            publish(
                SetupProgress(
                    stageIndex = 2,
                    stageTitle = "Stage 2 of 4 — Resuming RootFS",
                    activeFile = "Running dpkg --configure -a",
                    percent = 40,
                    telemetryMode = TelemetryMode.DISK_INSTALL,
                    stages = stages.toList()
                )
            )
            launcher.ensureRuntimeLayout()
            launcher.removeStaleAptLocks()
            val envPrefix = "DEBIAN_FRONTEND=noninteractive APT_LISTCHANGES_FRONTEND=none NEEDRESTART_MODE=a LANG=C.UTF-8"
            launcher.runGuestCommand(
                shellCommand = "$envPrefix dpkg --configure -a --force-confdef --force-confold",
                inactivityTimeoutMs = 60_000L
            )
            markStage(2, StageStatus.DONE)
        } else {
            var downloadSucceeded = false
            var lastError = "All Ubuntu ARM64 mirrors failed."

            for (mirror in mirrors) {
                try {
                    publish(
                        SetupProgress(
                            stageIndex = 2,
                            stageTitle = "Stage 2 of 4 — Downloading RootFS",
                            activeFile = mirror.name,
                            percent = 6,
                            telemetryMode = TelemetryMode.VERIFYING,
                            stages = stages.toList()
                        )
                    )

                    val expectedSha = fetchSha256ForFile(mirror.sha256Url, mirror.name)
                    downloadFileWithProgress(
                        url = mirror.url,
                        destination = archiveFile,
                        expectedSha256 = expectedSha
                    ) { readBytes, totalBytes, rollingSpeed ->
                        val clampedRead = readBytes.coerceAtMost(totalBytes)
                        val pct = (6 + (clampedRead.toDouble() / totalBytes * 24.0)).toInt().coerceIn(6, 30)
                        publish(
                            SetupProgress(
                                stageIndex = 2,
                                stageTitle = "Stage 2 of 4 — Downloading RootFS",
                                activeFile = mirror.name,
                                downloadedBytes = clampedRead,
                                totalBytes = totalBytes,
                                bytesPerSec = rollingSpeed,
                                percent = pct,
                                telemetryMode = TelemetryMode.HTTP_DOWNLOAD,
                                stages = stages.toList()
                            )
                        )
                    }
                    downloadSucceeded = true
                    break
                } catch (e: Exception) {
                    lastError = e.message ?: e.javaClass.simpleName
                    archiveFile.delete()
                }
            }

            if (!downloadSucceeded) {
                markStage(2, StageStatus.ERROR)
                publish(
                    SetupProgress(
                        stageIndex = 2,
                        stageTitle = "Stage 2 of 4 — Download failed",
                        activeFile = "rootfs_download.tar.gz",
                        telemetryMode = TelemetryMode.VERIFYING,
                        stages = stages.toList(),
                        error = lastError
                    )
                )
                close()
                return@callbackFlow
            }

            // Extract RootFS tarball skipping doc/man/info/non-en locales with O(1) live MB & real %
            try {
                launcher.rootfsDir.mkdirs()
                extractTarArchive(
                    archiveFile = archiveFile,
                    destinationDir = launcher.rootfsDir,
                    isXz = false,
                    stripTopComponents = 0,
                    skipBloat = true
                ) { archiveRead, archiveTotal, extractedBytes, cleanName ->
                    val fraction = if (archiveTotal > 0L) {
                        (archiveRead.toDouble() / archiveTotal.toDouble()).coerceIn(0.0, 1.0)
                    } else 0.0
                    val pct = (30 + (fraction * 15.0)).toInt().coerceIn(30, 45)
                    publish(
                        SetupProgress(
                            stageIndex = 2,
                            stageTitle = "Stage 2 of 4 — Extracting RootFS",
                            activeFile = "rootfs/$cleanName",
                            diskSizeBytes = extractedBytes,
                            percent = pct,
                            telemetryMode = TelemetryMode.DISK_INSTALL,
                            stages = stages.toList()
                        )
                    )
                }
                archiveFile.delete()
                launcher.ensureRuntimeLayout()
                markStage(2, StageStatus.DONE)
            } catch (e: Exception) {
                markStage(2, StageStatus.ERROR)
                publish(
                    SetupProgress(
                        stageIndex = 2,
                        stageTitle = "Stage 2 of 4 — Extraction failed",
                        activeFile = "rootfs_download.tar.gz",
                        telemetryMode = TelemetryMode.DISK_INSTALL,
                        stages = stages.toList(),
                        error = e.message ?: "RootFS extraction error."
                    )
                )
                close()
                return@callbackFlow
            }
        }

        // Stage 3a: Install complete essential Linux developer toolchain with hang-proof PRoot flags
        markStage(3, StageStatus.RUNNING)
        val envPrefix = "DEBIAN_FRONTEND=noninteractive APT_LISTCHANGES_FRONTEND=none NEEDRESTART_MODE=a LANG=C.UTF-8"
        val essentialPackages =
            "ca-certificates curl git python3 python3-pip xz-utils tar gzip unzip ripgrep jq openssh-client procps findutils"
        val aptCommands = listOf(
            "Updating package lists" to "$envPrefix apt-get $aptFlags update -qq",
            "Installing developer toolchain" to "$envPrefix apt-get $aptFlags install -y --no-install-recommends $essentialPackages"
        )

        var lastLineEmitMs = 0L
        var activePct = 46
        for ((stepLabel, cmd) in aptCommands) {
            publish(
                SetupProgress(
                    stageIndex = 3,
                    stageTitle = "Stage 3 of 4 — Core tools",
                    activeFile = stepLabel,
                    diskSizeBytes = launcher.computeRuntimeSizeBytes(),
                    percent = activePct,
                    telemetryMode = TelemetryMode.DISK_INSTALL,
                    stages = stages.toList()
                )
            )

            var stepLines = 0
            val (code, output) = launcher.runGuestCommand(
                shellCommand = cmd,
                inactivityTimeoutMs = 90_000L,
                onLine = { rawLine ->
                    val parsed = summarizeAptLine(rawLine)
                    if (parsed != null) {
                        stepLines++
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastLineEmitMs > 300L) {
                            lastLineEmitMs = nowMs
                            val delta = (stepLines / 4).coerceAtMost(14)
                            publish(
                                SetupProgress(
                                    stageIndex = 3,
                                    stageTitle = "Stage 3 of 4 — Core tools",
                                    activeFile = parsed,
                                    diskSizeBytes = launcher.computeRuntimeSizeBytes(),
                                    percent = (activePct + delta).coerceIn(46, 68),
                                    telemetryMode = TelemetryMode.DISK_INSTALL,
                                    stages = stages.toList()
                                )
                            )
                        }
                    }
                }
            )
            if (code != 0) {
                markStage(3, StageStatus.ERROR)
                publish(
                    SetupProgress(
                        stageIndex = 3,
                        stageTitle = "Stage 3 of 4 — Install failed",
                        activeFile = stepLabel,
                        diskSizeBytes = launcher.computeRuntimeSizeBytes(),
                        telemetryMode = TelemetryMode.DISK_INSTALL,
                        stages = stages.toList(),
                        error = output.lines().takeLast(3).joinToString(" ").ifBlank { "Exit code $code" }
                    )
                )
                close()
                return@callbackFlow
            }
            activePct += 10
        }

        // Stage 3b: Download official Node.js 22 LTS linux-arm64.tar.xz (~30 MB) via Kotlin HTTP
        val nodeArchive = File(launcher.runtimeRoot, "node_arm64.tar.xz")
        try {
            val (nodeFileName, nodeExpectedSha) = resolveLatestNode22Arm64()
            val nodeUrl = "$nodeDistBase/$nodeFileName"

            downloadFileWithProgress(
                url = nodeUrl,
                destination = nodeArchive,
                expectedSha256 = nodeExpectedSha
            ) { readBytes, totalBytes, rollingSpeed ->
                val clampedRead = readBytes.coerceAtMost(totalBytes)
                val pct = (68 + (clampedRead.toDouble() / totalBytes * 18.0)).toInt().coerceIn(68, 86)
                publish(
                    SetupProgress(
                        stageIndex = 3,
                        stageTitle = "Stage 3 of 4 — Node.js 22 LTS",
                        activeFile = nodeFileName,
                        downloadedBytes = clampedRead,
                        totalBytes = totalBytes,
                        bytesPerSec = rollingSpeed,
                        percent = pct,
                        telemetryMode = TelemetryMode.HTTP_DOWNLOAD,
                        stages = stages.toList()
                    )
                )
            }

            // Extract directly into /usr/local inside rootfs (strip leading node-v22.x-linux-arm64/)
            val usrLocalDir = File(launcher.rootfsDir, "usr/local")
            usrLocalDir.mkdirs()
            extractTarArchive(
                archiveFile = nodeArchive,
                destinationDir = usrLocalDir,
                isXz = true,
                stripTopComponents = 1,
                skipBloat = true
            ) { archiveRead, archiveTotal, extractedBytes, cleanName ->
                val fraction = if (archiveTotal > 0L) {
                    (archiveRead.toDouble() / archiveTotal.toDouble()).coerceIn(0.0, 1.0)
                } else 0.0
                val pct = (86 + (fraction * 6.0)).toInt().coerceIn(86, 92)
                publish(
                    SetupProgress(
                        stageIndex = 3,
                        stageTitle = "Stage 3 of 4 — Extracting Node.js",
                        activeFile = "usr/local/$cleanName",
                        diskSizeBytes = extractedBytes,
                        percent = pct,
                        telemetryMode = TelemetryMode.DISK_INSTALL,
                        stages = stages.toList()
                    )
                )
            }
            nodeArchive.delete()
        } catch (e: Exception) {
            nodeArchive.delete()
            markStage(3, StageStatus.ERROR)
            publish(
                SetupProgress(
                    stageIndex = 3,
                    stageTitle = "Stage 3 of 4 — Node.js failed",
                    activeFile = "node-v22-linux-arm64.tar.xz",
                    diskSizeBytes = launcher.computeRuntimeSizeBytes(),
                    telemetryMode = TelemetryMode.DISK_INSTALL,
                    stages = stages.toList(),
                    error = e.message ?: "Failed to download Node.js 22 LTS ARM64."
                )
            )
            close()
            return@callbackFlow
        }

        // Stage 3c: Clean downloaded .deb caches & apt lists (keeps useful developer tools intact)
        publish(
            SetupProgress(
                stageIndex = 3,
                stageTitle = "Stage 3 of 4 — Cleaning cache",
                activeFile = "Removing apt .deb archives",
                diskSizeBytes = launcher.computeRuntimeSizeBytes(),
                percent = 93,
                telemetryMode = TelemetryMode.DISK_INSTALL,
                stages = stages.toList()
            )
        )
        launcher.runGuestCommand(
            shellCommand = "rm -rf /var/cache/apt/archives/*.deb /var/lib/apt/lists/* /tmp/*",
            inactivityTimeoutMs = 45_000L
        )
        markStage(3, StageStatus.DONE)

        // Stage 4: Verify complete developer toolchain
        markStage(4, StageStatus.RUNNING)
        publish(
            SetupProgress(
                stageIndex = 4,
                stageTitle = "Stage 4 of 4 — Verifying tools",
                activeFile = "node, npm, python3, git, rg, curl",
                diskSizeBytes = launcher.computeRuntimeSizeBytes(),
                percent = 96,
                telemetryMode = TelemetryMode.VERIFYING,
                stages = stages.toList()
            )
        )
        val (verifyCode, verifyOut) = launcher.runGuestCommand(
            shellCommand = "export PATH=\"/usr/local/bin:\$PATH\" && node -v && npm -v && python3 --version && git --version && rg --version | head -n 1 && curl --version | head -n 1",
            inactivityTimeoutMs = 30_000L
        )
        if (verifyCode != 0) {
            markStage(4, StageStatus.ERROR)
            publish(
                SetupProgress(
                    stageIndex = 4,
                    stageTitle = "Stage 4 of 4 — Check failed",
                    activeFile = "healthcheck",
                    diskSizeBytes = launcher.computeRuntimeSizeBytes(),
                    telemetryMode = TelemetryMode.VERIFYING,
                    stages = stages.toList(),
                    error = verifyOut.ifBlank { "Verification exited with code $verifyCode" }
                )
            )
            close()
            return@callbackFlow
        }

        val finalDiskBytes = launcher.computeRuntimeSizeBytes()
        launcher.markBaseReady()
        markStage(4, StageStatus.DONE)
        publish(
            SetupProgress(
                stageIndex = 4,
                stageTitle = "Base Linux runtime ready",
                activeFile = verifyOut.lines().filter { it.isNotBlank() }.joinToString("  "),
                diskSizeBytes = finalDiskBytes,
                percent = 100,
                telemetryMode = TelemetryMode.COMPLETE,
                stages = stages.toList(),
                completed = true
            )
        )
        close()
        awaitClose {}
    }.flowOn(Dispatchers.IO)

    private fun downloadFileWithProgress(
        url: String,
        destination: File,
        expectedSha256: String?,
        onProgress: (readBytes: Long, totalBytes: Long, rollingBytesPerSec: Long) -> Unit
    ) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 25_000
            instanceFollowRedirects = true
        }
        try {
            conn.connect()
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode} from $url")
            }
            val contentLength = conn.contentLengthLong
            if (contentLength <= 0L) {
                throw IllegalStateException("Server did not return Content-Length for $url")
            }

            val digest = MessageDigest.getInstance("SHA-256")
            val window = ArrayDeque<Pair<Long, Long>>()
            var readTotal = 0L
            var lastEmitMs = 0L

            conn.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n <= 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        readTotal += n

                        val nowMs = System.currentTimeMillis()
                        window.addLast(nowMs to readTotal)
                        while (window.size > 2 && nowMs - window.first().first > 1_000L) {
                            window.removeFirst()
                        }
                        if (nowMs - lastEmitMs > 180L) {
                            lastEmitMs = nowMs
                            val oldest = window.first()
                            val dtSec = ((nowMs - oldest.first) / 1000.0).coerceAtLeast(0.1)
                            val dBytes = (readTotal - oldest.second).coerceAtLeast(0L)
                            val rollingSpeed = (dBytes / dtSec).toLong()
                            onProgress(readTotal.coerceAtMost(contentLength), contentLength, rollingSpeed)
                        }
                    }
                }
            }

            if (expectedSha256 != null) {
                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
                    destination.delete()
                    throw SecurityException("SHA-256 mismatch for ${destination.name}")
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun extractTarArchive(
        archiveFile: File,
        destinationDir: File,
        isXz: Boolean,
        stripTopComponents: Int,
        skipBloat: Boolean = false,
        onProgress: (archiveReadBytes: Long, archiveTotalBytes: Long, extractedBytes: Long, cleanName: String) -> Unit
    ) {
        val archiveTotal = archiveFile.length().coerceAtLeast(1L)
        val counting = CountingInputStream(BufferedInputStream(archiveFile.inputStream(), 64 * 1024))
        val decompressed = if (isXz) XZCompressorInputStream(counting) else GzipCompressorInputStream(counting)
        var extractedBytes = 0L
        var lastEmitMs = 0L
        val copyBuffer = ByteArray(64 * 1024)

        TarArchiveInputStream(decompressed).use { tar ->
            var entry: TarArchiveEntry? = tar.nextEntry
            while (entry != null) {
                var cleanName = entry.name.removePrefix("./").removePrefix("/")
                if (stripTopComponents > 0) {
                    val parts = cleanName.split("/")
                    cleanName = if (parts.size > stripTopComponents) {
                        parts.drop(stripTopComponents).joinToString("/")
                    } else ""
                }
                if (cleanName.isNotEmpty() && !cleanName.contains("..") && (!skipBloat || !shouldSkipExtractionEntry(cleanName))) {
                    val target = File(destinationDir, cleanName)
                    when {
                        entry.isDirectory -> target.mkdirs()
                        entry.isSymbolicLink -> {
                            target.parentFile?.mkdirs()
                            runCatching {
                                if (target.exists() || isSymlink(target)) target.delete()
                                Os.symlink(entry.linkName, target.absolutePath)
                            }
                        }
                        entry.isLink -> {
                            target.parentFile?.mkdirs()
                            var linkRel = entry.linkName.removePrefix("./").removePrefix("/")
                            if (stripTopComponents > 0) {
                                val lp = linkRel.split("/")
                                linkRel = if (lp.size > stripTopComponents) lp.drop(stripTopComponents).joinToString("/") else ""
                            }
                            val linkTarget = File(destinationDir, linkRel)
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
                                var n = tar.read(copyBuffer)
                                while (n > 0) {
                                    out.write(copyBuffer, 0, n)
                                    extractedBytes += n
                                    n = tar.read(copyBuffer)
                                }
                            }
                            runCatching { Os.chmod(target.absolutePath, entry.mode and 0x1FF) }
                        }
                    }
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastEmitMs >= 250L) {
                        lastEmitMs = nowMs
                        onProgress(counting.bytesRead.coerceAtMost(archiveTotal), archiveTotal, extractedBytes, cleanName)
                    }
                }
                entry = tar.nextEntry
            }
        }
        // Emit final 100% snapshot for this archive extraction phase
        onProgress(archiveTotal, archiveTotal, extractedBytes, "complete")
    }

    private fun isSymlink(file: File): Boolean {
        return runCatching {
            val lstat = Os.lstat(file.absolutePath)
            android.system.OsConstants.S_ISLNK(lstat.st_mode)
        }.getOrDefault(false)
    }

    private fun resolveLatestNode22Arm64(): Pair<String, String> {
        val conn = (URL("$nodeDistBase/SHASUMS256.txt").openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
        }
        try {
            val match = conn.inputStream.bufferedReader().useLines { lines ->
                lines.firstOrNull { it.trim().endsWith("linux-arm64.tar.xz") }?.trim()
            } ?: throw IllegalStateException("Could not find Node.js 22 ARM64 tarball in SHASUMS256.txt")
            val parts = match.split(Regex("\\s+"))
            if (parts.size < 2) {
                throw IllegalStateException("Malformed SHASUMS256.txt entry: $match")
            }
            return parts[1] to parts[0]
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchSha256ForFile(shaUrl: String, fileName: String): String? {
        return runCatching {
            val conn = (URL(shaUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
            }
            try {
                conn.inputStream.bufferedReader().useLines { lines ->
                    lines.firstOrNull { it.trim().endsWith(fileName) }?.trim()?.substringBefore(' ')
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun summarizeAptLine(line: String): String? {
        val t = line.trim()
        return when {
            t.startsWith("Unpacking ") -> t.substringBefore(" (").take(46)
            t.startsWith("Setting up ") -> t.substringBefore(" (").take(46)
            t.startsWith("Preparing to unpack ") -> "Preparing " + t.substringAfterLast('/').substringBefore('_').take(32)
            t.startsWith("Get:") -> "Fetching " + t.substringAfter("http").substringAfter('/').substringAfter('/').take(32)
            t.startsWith("Fetched ") -> t.take(46)
            t.startsWith("Reading package lists") -> "Reading package lists"
            else -> null
        }
    }
}
