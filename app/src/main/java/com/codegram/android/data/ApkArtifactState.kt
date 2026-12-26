package com.codegram.android.data

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

enum class ApkCardStatus {
    NOT_DOWNLOADED,
    DOWNLOADING,
    INSTALL,
    UPDATE,
    OPEN_APP
}

data class ApkArtifactMeta(
    val id: String,
    val messageId: String = "",
    val repoSlug: String,
    val branch: String = "main",
    val runId: Long = 0L,
    val runNumber: Int = 1,
    val buildType: String = "debug",
    val fileName: String,
    val sizeBytes: Long = 0L,
    val htmlUrl: String = "",
    val stagedPath: String = "",
    val savedDisplayPath: String = "",
    val packageName: String = "",
    val apkVersionCode: Long = 0L,
    val isRelease: Boolean = false
)

data class ParsedCiRunRef(
    val repoSlug: String,
    val runId: Long,
    val runNumber: Int,
    val buildType: String,
    val htmlUrl: String
)

/**
 * Pure JVM-testable state machine and helpers for the in-chat APK Artifact Card.
 */
object ApkArtifactStateMachine {
    private val CI_RUN_URL_RE = Regex(
        "https://github\\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)/actions/runs/(\\d+)",
        RegexOption.IGNORE_CASE
    )
    private val RUN_NUMBER_RE = Regex("run\\s*#(\\d+)", RegexOption.IGNORE_CASE)

    fun resolveStatus(
        isDownloading: Boolean,
        stagedFileExists: Boolean,
        apkVersionCode: Long,
        installedVersionCode: Long?
    ): ApkCardStatus {
        if (isDownloading) return ApkCardStatus.DOWNLOADING
        if (!stagedFileExists) return ApkCardStatus.NOT_DOWNLOADED
        if (installedVersionCode == null) return ApkCardStatus.INSTALL
        return if (apkVersionCode > installedVersionCode) {
            ApkCardStatus.UPDATE
        } else {
            ApkCardStatus.OPEN_APP
        }
    }

    fun extractCiRunRef(text: String): ParsedCiRunRef? {
        if (text.isBlank()) return null
        val urlMatch = CI_RUN_URL_RE.find(text) ?: return null
        val slug = urlMatch.groupValues[1]
        val runId = urlMatch.groupValues[2].toLongOrNull() ?: return null
        val runNum = RUN_NUMBER_RE.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: runId.toInt().coerceAtLeast(1)
        val buildType = if (text.contains("release", ignoreCase = true) && !text.contains("debug", ignoreCase = true)) {
            "release"
        } else "debug"
        return ParsedCiRunRef(
            repoSlug = slug,
            runId = runId,
            runNumber = runNum,
            buildType = buildType,
            htmlUrl = urlMatch.value
        )
    }

    /** Extracts the first `.apk` entry from a zip InputStream into `destFile` with live `%` progress. */
    fun extractApkFromZipStream(
        zipInputStream: InputStream,
        destFile: File,
        expectedBytes: Long = -1L,
        onProgress: (Int) -> Unit = {}
    ): Long {
        destFile.parentFile?.mkdirs()
        var total = 0L
        ZipInputStream(zipInputStream).use { zis ->
            var found = false
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entry.name.lowercase(Locale.US).endsWith(".apk")) {
                    val entrySize = if (entry.size > 0L) entry.size else expectedBytes
                    FileOutputStream(destFile).use { out ->
                        val buf = ByteArray(32 * 1024)
                        var read = zis.read(buf)
                        var lastPct = -1
                        while (read >= 0) {
                            out.write(buf, 0, read)
                            total += read
                            if (entrySize > 0L) {
                                val pct = ((total * 100L) / entrySize).toInt().coerceIn(0, 99)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                            read = zis.read(buf)
                        }
                        out.flush()
                    }
                    found = true
                    break
                }
                entry = zis.nextEntry
            }
            if (!found) error("Artifact zip did not contain an .apk file.")
        }
        onProgress(100)
        return total
    }

    fun getInstalledVersionCode(context: Context, packageName: String): Long? {
        if (packageName.isBlank()) return null
        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
        }.getOrNull()
    }

    fun parseArchiveMetadata(context: Context, apkFile: File): Pair<String, Long> {
        if (!apkFile.isFile || apkFile.length() <= 0L) return "" to 0L
        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
            } ?: return@runCatching "" to 0L
            val pkg = info.packageName.orEmpty()
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            pkg to vCode
        }.getOrDefault("" to 0L)
    }
}

/**
 * User-initiated streaming APK downloader with live `0%..100%` progress.
 * Writes BOTH:
 *  - Public `Downloads/CodeGram/apks/<RepoName>-<buildType>-<runNumber>.apk`
 *  - FileProvider-accessible staged copy at `filesDir/staged_apks/<fileName>`
 */
object ApkArtifactDownloader {
    private val noRedirectHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    private val downloadHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
    }

    fun downloadAndStageApk(
        context: Context,
        token: String,
        meta: ApkArtifactMeta,
        onProgress: (Int) -> Unit
    ): Result<ApkArtifactMeta> = runCatching {
        onProgress(0)
        val fileName = meta.fileName.ifBlank {
            GitHubCiAutomation.buildApkFileName(meta.repoSlug, meta.buildType, meta.runNumber)
        }
        val stagedDir = File(context.filesDir, "staged_apks").apply { mkdirs() }
        val stagedFile = File(stagedDir, fileName)
        val tmpFile = File(stagedDir, "$fileName.part")

        var url = ""
        var accept = "application/vnd.github+json"
        var isZip = true

        if (meta.isRelease) {
            val asset = GitHubCiAutomation.pickBestApkReleaseAsset(
                GitHubCiAutomation.fetchLatestReleaseAssets(token, meta.repoSlug),
                wantsRelease = true
            )
            if (asset != null) {
                url = asset.apiUrl.ifBlank { asset.browserDownloadUrl }
                accept = if (asset.apiUrl.isNotBlank()) "application/octet-stream" else "*/*"
                isZip = false
            }
        }
        if (url.isBlank()) {
            val artifact = GitHubCiAutomation.pickBestApkArtifact(
                GitHubCiAutomation.fetchArtifacts(token, meta.repoSlug, meta.runId),
                wantsRelease = meta.isRelease
            ) ?: error("No APK artifact found for run #${meta.runNumber}.")
            url = artifact.archiveDownloadUrl
            accept = "application/vnd.github+json"
            isZip = true
        }

        val req = Request.Builder()
            .url(url)
            .header("Accept", accept)
            .header("User-Agent", "CodeGram-Android")
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}") }
            .build()

        val bytesWritten = noRedirectHttp.newCall(req).execute().use { resp ->
            val location = resp.header("Location")
            if (resp.code in 300..399 && !location.isNullOrBlank()) {
                // Follow signed S3/CDN redirect without leaking GitHub Authorization header.
                downloadHttp.newCall(Request.Builder().url(location).build()).execute().use { cdn ->
                    if (!cdn.isSuccessful) error("Download failed (HTTP ${cdn.code})")
                    val body = cdn.body ?: error("Empty download body")
                    writeToTemp(body.byteStream(), body.contentLength(), tmpFile, isZip, onProgress)
                }
            } else {
                if (!resp.isSuccessful) error("Download failed (HTTP ${resp.code})")
                val body = resp.body ?: error("Empty download body")
                writeToTemp(body.byteStream(), body.contentLength(), tmpFile, isZip, onProgress)
            }
        }

        if (stagedFile.exists()) stagedFile.delete()
        if (!tmpFile.renameTo(stagedFile)) {
            tmpFile.copyTo(stagedFile, overwrite = true)
            tmpFile.delete()
        }

        // Mirror copy into public Downloads/CodeGram/apks/
        val savedDisplay = copyToPublicDownloadsApks(context, stagedFile, fileName)
        val (pkgName, vCode) = ApkArtifactStateMachine.parseArchiveMetadata(context, stagedFile)
        onProgress(100)

        meta.copy(
            fileName = fileName,
            sizeBytes = bytesWritten,
            stagedPath = stagedFile.absolutePath,
            savedDisplayPath = savedDisplay,
            packageName = pkgName,
            apkVersionCode = vCode
        )
    }

    private fun writeToTemp(
        input: InputStream,
        expectedLen: Long,
        tmpFile: File,
        isZip: Boolean,
        onProgress: (Int) -> Unit
    ): Long {
        if (isZip) {
            return ApkArtifactStateMachine.extractApkFromZipStream(input, tmpFile, expectedLen, onProgress)
        }
        var total = 0L
        FileOutputStream(tmpFile).use { out ->
            val buf = ByteArray(32 * 1024)
            var read = input.read(buf)
            var lastPct = -1
            while (read >= 0) {
                out.write(buf, 0, read)
                total += read
                if (expectedLen > 0L) {
                    val pct = ((total * 100L) / expectedLen).toInt().coerceIn(0, 99)
                    if (pct != lastPct) {
                        lastPct = pct
                        onProgress(pct)
                    }
                }
                read = input.read(buf)
            }
            out.flush()
        }
        return total
    }

    private fun copyToPublicDownloadsApks(context: Context, stagedFile: File, fileName: String): String {
        val relDir = GitHubCiAutomation.buildDownloadsRelativePath()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                put(MediaStore.Downloads.RELATIVE_PATH, relDir)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                runCatching {
                    resolver.openOutputStream(uri)?.use { out ->
                        stagedFile.inputStream().use { inp -> inp.copyTo(out, 32 * 1024) }
                        out.flush()
                    }
                    resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                }.onFailure {
                    runCatching { resolver.delete(uri, null, null) }
                }
            }
        } else {
            runCatching {
                @Suppress("DEPRECATION")
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "${GitHubCiAutomation.DOWNLOADS_SUBDIR}/apks"
                ).apply { mkdirs() }
                stagedFile.copyTo(File(dir, fileName), overwrite = true)
            }
        }
        return GitHubCiAutomation.buildDownloadsDisplayPath(fileName)
    }
}
