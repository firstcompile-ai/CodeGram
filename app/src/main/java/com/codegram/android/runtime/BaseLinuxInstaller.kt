package com.codegram.android.runtime

import android.system.Os
import com.codegram.android.data.SetupProgress
import com.codegram.android.data.StageStatus
import com.codegram.android.data.TelemetryMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class BaseLinuxInstaller(private val launcher: PRootLauncher) {

    companion object {
        const val IO_BUFFER_BYTES = 256 * 1024 // 256 KB buffered streams
        const val PROGRESS_THROTTLE_MS = 250L
        const val PROGRESS_THROTTLE_BYTES = 1024L * 1024L // 1 MB delta
        const val STAGE3_APT_TIMEOUT_MS = 300_000L // 5 min activity-aware idle timeout

        // Excludes bloated python3-pip wheel/bytecode compilation that stalls under PRoot ptrace.
        // Split into 2 lean, idempotent batches so every required tool installs reliably.
        const val BATCH_1_PACKAGES = "ca-certificates curl git xz-utils tar gzip unzip"
        const val BATCH_2_PACKAGES = "python3 ripgrep jq openssh-client procps findutils"
        const val ESSENTIAL_PACKAGES = "$BATCH_1_PACKAGES $BATCH_2_PACKAGES"

        const val FAST_APT_FLAGS =
            "-o APT::Sandbox::User=root " +
                "-o Acquire::ForceIPv4=true " +
                "-o Acquire::Languages=none " +
                "-o Acquire::GzipIndexes=true " +
                "-o Acquire::Queue-Mode=access " +
                "-o Acquire::Retries=3 " +
                "-o Acquire::http::Timeout=20 " +
                "-o Acquire::https::Timeout=20 " +
                "-o APT::Install-Recommends=false " +
                "-o APT::Install-Suggests=false " +
                "-o Dpkg::Use-Pty=0 " +
                "-o Dpkg::Progress-Fancy=0 " +
                "-o APT::Status-Fd=1 " +
                "-o Dpkg::Options::=\"--force-confdef\" " +
                "-o Dpkg::Options::=\"--force-confold\" " +
                "-o Dpkg::Options::=\"--force-unsafe-io\""

        /**
         * Builds the hang-proof 2-batch Stage 3 shell command:
         *   1. Cleans stale dpkg/apt locks
         *   2. Self-heals interrupted dpkg via dpkg --configure -a
         *   3. Runs unbuffered apt-get update & 2 lean install batches with ForceIPv4 + Status-Fd=1
         *   4. Cleans apt caches afterwards
         */
        fun buildStage3AptCommand(
            batch1: String = BATCH_1_PACKAGES,
            batch2: String = BATCH_2_PACKAGES
        ): String {
            return "export DEBIAN_FRONTEND=noninteractive APT_LISTCHANGES_FRONTEND=none NEEDRESTART_MODE=a LANG=C.UTF-8; " +
                "rm -f /var/lib/dpkg/lock* /var/lib/apt/lists/lock /var/cache/apt/archives/lock && " +
                "dpkg --configure -a --force-confdef --force-confold --force-unsafe-io && " +
                "apt-get $FAST_APT_FLAGS update -qq && " +
                "apt-get $FAST_APT_FLAGS install -y --no-install-recommends $batch1 && " +
                "apt-get $FAST_APT_FLAGS install -y --no-install-recommends $batch2 && " +
                "apt-get clean && rm -rf /var/cache/apt/archives/*.deb /var/lib/apt/lists/* /tmp/*"
        }

        /**
         * Parses real apt-get / dpkg / APT::Status-Fd=1 output lines into (statusLabel, percent 5..95).
         */
        fun parseStage3AptProgress(rawLine: String, stepCount: Int): Pair<String, Int>? {
            val t = rawLine.trim()
            if (t.startsWith("pmstatus:")) {
                val parts = t.split(":", limit = 4)
                if (parts.size >= 4) {
                    val pctFloat = parts[2].toDoubleOrNull() ?: return null
                    val scaled = (5 + (pctFloat * 0.90)).toInt().coerceIn(5, 95)
                    return parts[3].trim().take(46) to scaled
                }
            }
            val label = when {
                t.startsWith("Unpacking ") -> t.substringBefore(" (").take(46)
                t.startsWith("Setting up ") -> t.substringBefore(" (").take(46)
                t.startsWith("Preparing to unpack ") -> "Preparing " + t.substringAfterLast('/').substringBefore('_').take(32)
                t.startsWith("Get:") -> "Fetching " + t.substringAfter("http").substringAfter('/').substringAfter('/').take(32)
                t.startsWith("Fetched ") -> t.take(46)
                t.startsWith("Reading package lists") -> "Reading package lists"
                else -> return null
            }
            val estimatedPct = (5 + (stepCount * 2)).coerceIn(5, 95)
            return label to estimatedPct
        }

        const val DPKG_NODOC_CONFIG =
            "path-exclude /usr/share/doc/*\n" +
                "path-exclude /usr/share/man/*\n" +
                "path-exclude /usr/share/info/*\n" +
                "path-exclude /usr/share/locale/*\n" +
                "path-include /usr/share/locale/en*\n"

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
                if (remainder.contains('/') && !localeDir.startsWith("en")) {
                    return true
                }
            }
            return false
        }

        /** Writes /etc/dpkg/dpkg.cfg.d/01_nodoc inside rootfs to cut PRoot ptrace syscalls. */
        fun writeDpkgNoDocConfig(rootfsDir: File) {
            runCatching {
                val cfgDir = File(rootfsDir, "etc/dpkg/dpkg.cfg.d")
                cfgDir.mkdirs()
                File(cfgDir, "01_nodoc").writeText(DPKG_NODOC_CONFIG)
            }
        }
    }

    private data class RootfsMirror(val name: String, val url: String, val sha256Url: String)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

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

        // Safe crash recovery — NEVER wipe an existing healthy RootFS unless resetFirst is explicitly requested.
        if (resetFirst) {
            launcher.resetBaseRuntime()
            launcher.markSetupInProgress()
        } else {
            launcher.killOrphanPRootProcesses()
            launcher.removeStaleAptLocks()
            val precheck = launcher.detectExistingRuntime()
            if (!precheck.isFullyReady) {
                launcher.markSetupInProgress()
            }
        }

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

        val existingStatus = if (resetFirst) {
            ExistingRuntimeStatus(false, false, false, false, false)
        } else {
            launcher.detectExistingRuntime()
        }

        // Fast zero-download path: heavy RootFS + toolchain already present on disk.
        if (!resetFirst && existingStatus.isFullyReady) {
            launcher.syncOfflineRuntimeScripts()
            markStage(2, StageStatus.DONE)
            markStage(3, StageStatus.DONE)
            markStage(4, StageStatus.DONE)
            val diskBytes = launcher.computeRuntimeSizeBytes()
            launcher.markBaseReady()
            publish(
                SetupProgress(
                    stageIndex = 4,
                    stageTitle = "Base Linux runtime ready",
                    activeFile = "Existing RootFS preserved (0 MB download)",
                    diskSizeBytes = diskBytes,
                    percent = 100,
                    telemetryMode = TelemetryMode.COMPLETE,
                    stages = stages.toList(),
                    completed = true
                )
            )
            close()
            awaitClose {}
            return@callbackFlow
        }

        // Stage 2: Parallel HTTP/2 downloads (Ubuntu RootFS + Node.js 22 LTS arm64) & 256 KB buffered extraction
        markStage(2, StageStatus.RUNNING)
        launcher.runtimeRoot.mkdirs()
        val rootfsArchive = File(launcher.runtimeRoot, "rootfs_download.tar.gz")
        val nodeArchive = File(launcher.runtimeRoot, "node_arm64.tar.xz")

        val reusingExistingRootfs = !resetFirst && (existingStatus.hasStage2Rootfs || launcher.hasExtractedRootfsWithDpkg())
        var nodeDownloadedParallel = false

        if (reusingExistingRootfs) {
            publish(
                SetupProgress(
                    stageIndex = 2,
                    stageTitle = "Stage 2 of 4 — Reusing RootFS (0 MB download)",
                    activeFile = "Syncing offline helper scripts...",
                    percent = 44,
                    telemetryMode = TelemetryMode.DISK_INSTALL,
                    stages = stages.toList()
                )
            )
            launcher.syncOfflineRuntimeScripts()
            writeDpkgNoDocConfig(launcher.rootfsDir)
            markStage(2, StageStatus.DONE)
        } else {
            val rootfsBytes = AtomicLong(0L)
            val rootfsTotal = AtomicLong(30L * 1024L * 1024L)
            val nodeBytes = AtomicLong(0L)
            val nodeTotal = AtomicLong(30L * 1024L * 1024L)
            val speedWindow = ArrayDeque<Pair<Long, Long>>()
            val lastEmitMs = AtomicLong(0L)
            val lastEmitBytes = AtomicLong(0L)
            val emitLock = Any()

            fun publishParallelProgress(activeLabel: String) {
                val nowMs = System.currentTimeMillis()
                val combinedRead = rootfsBytes.get() + nodeBytes.get()
                val combinedTotal = (rootfsTotal.get() + nodeTotal.get()).coerceAtLeast(1L)
                synchronized(emitLock) {
                    val dt = nowMs - lastEmitMs.get()
                    val db = combinedRead - lastEmitBytes.get()
                    if (dt < PROGRESS_THROTTLE_MS && db < PROGRESS_THROTTLE_BYTES) return
                    lastEmitMs.set(nowMs)
                    lastEmitBytes.set(combinedRead)
                    speedWindow.addLast(nowMs to combinedRead)
                    while (speedWindow.size > 2 && nowMs - speedWindow.first().first > 1_000L) {
                        speedWindow.removeFirst()
                    }
                    val oldest = speedWindow.first()
                    val dtSec = ((nowMs - oldest.first) / 1000.0).coerceAtLeast(0.1)
                    val speed = ((combinedRead - oldest.second).coerceAtLeast(0L) / dtSec).toLong()
                    val clampedRead = combinedRead.coerceAtMost(combinedTotal)
                    val pct = (6 + (clampedRead.toDouble() / combinedTotal * 28.0)).toInt().coerceIn(6, 34)
                    publish(
                        SetupProgress(
                            stageIndex = 2,
                            stageTitle = "Stage 2 of 4 — Parallel HTTP/2 download",
                            activeFile = activeLabel,
                            downloadedBytes = clampedRead,
                            totalBytes = combinedTotal,
                            bytesPerSec = speed,
                            percent = pct,
                            telemetryMode = TelemetryMode.HTTP_DOWNLOAD,
                            stages = stages.toList()
                        )
                    )
                }
            }

            try {
                // Download RootFS tarball AND Node.js 22 LTS arm64 CONCURRENTLY to saturate Wi-Fi/5G
                coroutineScope {
                    val rootfsDeferred = async(Dispatchers.IO) {
                        downloadRootfsWithFallback(rootfsArchive) { read, total ->
                            rootfsBytes.set(read)
                            rootfsTotal.set(total)
                            publishParallelProgress("RootFS + Node.js 22 LTS (parallel)")
                        }
                    }
                    val nodeDeferred = async(Dispatchers.IO) {
                        val (nodeFileName, nodeExpectedSha) = resolveLatestNode22Arm64()
                        downloadWithOkHttp(
                            url = "$nodeDistBase/$nodeFileName",
                            destination = nodeArchive,
                            expectedSha256 = nodeExpectedSha
                        ) { read, total ->
                            nodeBytes.set(read)
                            nodeTotal.set(total)
                            publishParallelProgress("RootFS + $nodeFileName")
                        }
                        true
                    }
                    rootfsDeferred.await()
                    nodeDownloadedParallel = nodeDeferred.await()
                }
            } catch (e: Exception) {
                rootfsArchive.delete()
                nodeArchive.delete()
                markStage(2, StageStatus.ERROR)
                publish(
                    SetupProgress(
                        stageIndex = 2,
                        stageTitle = "Stage 2 of 4 — Download failed",
                        activeFile = "parallel download",
                        telemetryMode = TelemetryMode.VERIFYING,
                        stages = stages.toList(),
                        error = e.message ?: "Download failed"
                    )
                )
                close()
                return@callbackFlow
            }

            // Fast 256 KB buffered extraction skipping doc/man/info/non-en locales
            try {
                launcher.rootfsDir.mkdirs()
                extractTarArchive(
                    archiveFile = rootfsArchive,
                    destinationDir = launcher.rootfsDir,
                    isXz = false,
                    stripTopComponents = 0,
                    skipBloat = true
                ) { archiveRead, archiveTotal, extractedBytes, cleanName ->
                    val fraction = (archiveRead.toDouble() / archiveTotal.coerceAtLeast(1L)).coerceIn(0.0, 1.0)
                    val pct = (34 + (fraction * 14.0)).toInt().coerceIn(34, 48)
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
                rootfsArchive.delete()
                launcher.ensureRuntimeLayout()
                writeDpkgNoDocConfig(launcher.rootfsDir)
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

        // Stage 3a: Skip Node.js download/extraction completely if already present on disk!
        markStage(3, StageStatus.RUNNING)
        if (!resetFirst && existingStatus.hasNode) {
            publish(
                SetupProgress(
                    stageIndex = 3,
                    stageTitle = "Stage 3 of 4 — Node.js ready (0 MB download)",
                    activeFile = "Existing Node.js preserved",
                    percent = 64,
                    telemetryMode = TelemetryMode.DISK_INSTALL,
                    stages = stages.toList()
                )
            )
        } else try {
            if (!nodeDownloadedParallel || !nodeArchive.exists() || nodeArchive.length() == 0L) {
                val (nodeFileName, nodeExpectedSha) = resolveLatestNode22Arm64()
                downloadWithOkHttp(
                    url = "$nodeDistBase/$nodeFileName",
                    destination = nodeArchive,
                    expectedSha256 = nodeExpectedSha
                ) { read, total ->
                    val clamped = read.coerceAtMost(total)
                    val pct = (48 + (clamped.toDouble() / total * 8.0)).toInt().coerceIn(48, 56)
                    publish(
                        SetupProgress(
                            stageIndex = 3,
                            stageTitle = "Stage 3 of 4 — Node.js 22 LTS",
                            activeFile = nodeFileName,
                            downloadedBytes = clamped,
                            totalBytes = total,
                            percent = pct,
                            telemetryMode = TelemetryMode.HTTP_DOWNLOAD,
                            stages = stages.toList()
                        )
                    )
                }
            }

            val usrLocalDir = File(launcher.rootfsDir, "usr/local").apply { mkdirs() }
            extractTarArchive(
                archiveFile = nodeArchive,
                destinationDir = usrLocalDir,
                isXz = true,
                stripTopComponents = 1,
                skipBloat = true
            ) { archiveRead, archiveTotal, extractedBytes, cleanName ->
                val fraction = (archiveRead.toDouble() / archiveTotal.coerceAtLeast(1L)).coerceIn(0.0, 1.0)
                val pct = (56 + (fraction * 8.0)).toInt().coerceIn(56, 64)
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
                    telemetryMode = TelemetryMode.DISK_INSTALL,
                    stages = stages.toList(),
                    error = e.message ?: "Node.js extraction failed."
                )
            )
            close()
            return@callbackFlow
        }

        // Stage 3b: Skip apt-get completely if Stage 3 toolchain (node, python3, git, rg) already exists on disk!
        val postNodeStatus = if (resetFirst) existingStatus else launcher.detectExistingRuntime()
        if (!resetFirst && postNodeStatus.hasStage3Toolchain) {
            publish(
                SetupProgress(
                    stageIndex = 3,
                    stageTitle = "Stage 3 of 4 — Toolchain ready (0 MB download)",
                    activeFile = "Existing python3, git, rg preserved",
                    percent = 94,
                    telemetryMode = TelemetryMode.DISK_INSTALL,
                    stages = stages.toList()
                )
            )
        } else {
        launcher.ensureResolvConf(forceWrite = true)
        launcher.removeStaleAptLocks()
        writeDpkgNoDocConfig(launcher.rootfsDir)
        val batchedAptCmd = buildStage3AptCommand()

        var lastLineEmitMs = 0L
        var stepLines = 0
        publish(
            SetupProgress(
                stageIndex = 3,
                stageTitle = "Stage 3 of 4 — Installing packages",
                activeFile = "Configuring apt & dpkg...",
                percent = 65,
                telemetryMode = TelemetryMode.DISK_INSTALL,
                stages = stages.toList()
            )
        )

        val (aptCode, aptOutput) = launcher.runGuestCommand(
            shellCommand = batchedAptCmd,
            inactivityTimeoutMs = STAGE3_APT_TIMEOUT_MS,
            activityAware = true,
            onActivityHeartbeat = { msg ->
                publish(
                    SetupProgress(
                        stageIndex = 3,
                        stageTitle = "Stage 3 of 4 — Installing packages",
                        activeFile = msg,
                        percent = (65 + (stepLines * 0.6).toInt()).coerceIn(65, 94),
                        telemetryMode = TelemetryMode.DISK_INSTALL,
                        stages = stages.toList()
                    )
                )
            },
            onLine = { rawLine ->
                val parsed = parseStage3AptProgress(rawLine, stepLines + 1)
                if (parsed != null) {
                    stepLines++
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastLineEmitMs >= PROGRESS_THROTTLE_MS) {
                        lastLineEmitMs = nowMs
                        val (label, rawPct) = parsed
                        val mappedPct = (65 + ((rawPct - 5) * 29 / 90)).coerceIn(65, 94)
                        publish(
                            SetupProgress(
                                stageIndex = 3,
                                stageTitle = "Stage 3 of 4 — Installing packages",
                                activeFile = label,
                                percent = mappedPct,
                                telemetryMode = TelemetryMode.DISK_INSTALL,
                                stages = stages.toList()
                            )
                        )
                    }
                }
            }
        )
        if (aptCode != 0) {
            markStage(3, StageStatus.ERROR)
            publish(
                SetupProgress(
                    stageIndex = 3,
                    stageTitle = "Stage 3 of 4 — Install failed",
                    activeFile = "apt-get",
                    diskSizeBytes = launcher.computeRuntimeSizeBytes(),
                    telemetryMode = TelemetryMode.DISK_INSTALL,
                    stages = stages.toList(),
                    error = aptOutput.lines().takeLast(3).joinToString(" ").ifBlank { "Exit code $aptCode" }
                )
            )
            close()
            return@callbackFlow
        }
        }
        markStage(3, StageStatus.DONE)

        // Stage 4: Verify complete developer toolchain
        markStage(4, StageStatus.RUNNING)
        publish(
            SetupProgress(
                stageIndex = 4,
                stageTitle = "Stage 4 of 4 — Verifying tools",
                activeFile = "node, npm, python3, git, rg, curl",
                percent = 96,
                telemetryMode = TelemetryMode.VERIFYING,
                stages = stages.toList()
            )
        )
        val (verifyCode, verifyOut) = launcher.runGuestCommand(
            shellCommand = "export PATH=\"/usr/local/bin:\$PATH\" && node -v && npm -v && git --version && python3 --version && rg --version | head -n 1 && jq --version && curl --version | head -n 1 && ssh -V 2>&1 | head -n 1",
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

    private fun downloadRootfsWithFallback(
        destination: File,
        onBytes: (read: Long, total: Long) -> Unit
    ) {
        var lastError: Exception = IllegalStateException("All Ubuntu ARM64 mirrors failed.")
        for (mirror in mirrors) {
            try {
                val expectedSha = fetchSha256ForFile(mirror.sha256Url, mirror.name)
                downloadWithOkHttp(mirror.url, destination, expectedSha, onBytes)
                return
            } catch (e: Exception) {
                lastError = e
                destination.delete()
            }
        }
        throw lastError
    }

    private fun downloadWithOkHttp(
        url: String,
        destination: File,
        expectedSha256: String?,
        onBytes: (readBytes: Long, totalBytes: Long) -> Unit
    ) {
        val req = Request.Builder().url(url).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} from $url")
            }
            val body = resp.body ?: throw IllegalStateException("Empty response body from $url")
            val contentLength = body.contentLength()
            if (contentLength <= 0L) {
                throw IllegalStateException("Server did not return Content-Length for $url")
            }

            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(IO_BUFFER_BYTES)
            var readTotal = 0L

            body.byteStream().use { input ->
                BufferedOutputStream(FileOutputStream(destination), IO_BUFFER_BYTES).use { output ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n <= 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        readTotal += n
                        onBytes(readTotal.coerceAtMost(contentLength), contentLength)
                    }
                    output.flush()
                }
            }

            if (expectedSha256 != null) {
                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
                    destination.delete()
                    throw SecurityException("SHA-256 mismatch for ${destination.name}")
                }
            }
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
        val counting = CountingInputStream(BufferedInputStream(archiveFile.inputStream(), IO_BUFFER_BYTES))
        val decompressed = if (isXz) XZCompressorInputStream(counting) else GzipCompressorInputStream(counting)
        var extractedBytes = 0L
        var lastEmitMs = 0L
        var lastEmitBytes = 0L
        val copyBuffer = ByteArray(IO_BUFFER_BYTES)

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
                            BufferedOutputStream(FileOutputStream(target), IO_BUFFER_BYTES).use { out ->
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
                    if (nowMs - lastEmitMs >= PROGRESS_THROTTLE_MS || extractedBytes - lastEmitBytes >= PROGRESS_THROTTLE_BYTES) {
                        lastEmitMs = nowMs
                        lastEmitBytes = extractedBytes
                        onProgress(counting.bytesRead.coerceAtMost(archiveTotal), archiveTotal, extractedBytes, cleanName)
                    }
                }
                entry = tar.nextEntry
            }
        }
        onProgress(archiveTotal, archiveTotal, extractedBytes, "complete")
    }

    private fun isSymlink(file: File): Boolean {
        return runCatching {
            val lstat = Os.lstat(file.absolutePath)
            android.system.OsConstants.S_ISLNK(lstat.st_mode)
        }.getOrDefault(false)
    }

    private fun resolveLatestNode22Arm64(): Pair<String, String> {
        val req = Request.Builder().url("$nodeDistBase/SHASUMS256.txt").build()
        httpClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: throw IllegalStateException("Empty SHASUMS256.txt")
            val match = text.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.endsWith("linux-arm64.tar.xz") }
                ?: throw IllegalStateException("Could not find Node.js 22 ARM64 tarball in SHASUMS256.txt")
            val parts = match.split(Regex("\\s+"))
            if (parts.size < 2) throw IllegalStateException("Malformed SHASUMS256.txt entry: $match")
            return parts[1] to parts[0]
        }
    }

    private fun fetchSha256ForFile(shaUrl: String, fileName: String): String? {
        return runCatching {
            val req = Request.Builder().url(shaUrl).build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string() ?: return null
                text.lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.endsWith(fileName) }
                    ?.substringBefore(' ')
            }
        }.getOrNull()
    }
}
