package com.codegram.android.update

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import com.codegram.android.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class ReleaseInfo(
    val versionTag: String,
    val releaseNotes: String,
    val apkDownloadUrl: String,
    val apkFileName: String,
    val apkSizeBytes: Long,
    val expectedSha256: String = ""
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class UpdateAvailable(
        val release: ReleaseInfo,
        val forced: Boolean = true
    ) : UpdateState
    data class Downloading(
        val release: ReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val bytesPerSec: Long,
        val percent: Int
    ) : UpdateState
    data class Verifying(val release: ReleaseInfo) : UpdateState
    data class PermissionNeeded(val release: ReleaseInfo, val apkFile: File) : UpdateState
    data class ReadyToInstall(val release: ReleaseInfo, val apkFile: File) : UpdateState
    data class Error(val release: ReleaseInfo?, val message: String) : UpdateState
}

/**
 * Pure, unit-testable semantic version comparison and GitHub Releases JSON parser.
 */
object ReleaseUpdateParser {
    private val sha256Regex = Regex("(?i)(?:sha-?256[:\\s]+)([a-f0-9]{64})")

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V").substringBefore("-").substringBefore("+")

    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val remoteParts = normalizeVersion(remoteTag).split(".").mapNotNull { it.toIntOrNull() }
        val localParts = normalizeVersion(currentVersion).split(".").mapNotNull { it.toIntOrNull() }
        if (remoteParts.isEmpty() || localParts.isEmpty()) return false
        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }

    fun parseLatestReleaseJson(rawJson: String): ReleaseInfo? {
        return runCatching {
            val root = JSONObject(rawJson)
            val tag = root.optString("tag_name").trim()
            if (tag.isEmpty()) return@runCatching null
            val body = root.optString("body", "").trim()
            val assets = root.optJSONArray("assets") ?: return@runCatching null
            var chosenUrl = ""
            var chosenName = "CodeGram-$tag.apk"
            var chosenSize = 0L
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name", "")
                val url = asset.optString("browser_download_url", "")
                if (name.lowercase().endsWith(".apk") && url.isNotBlank()) {
                    chosenUrl = url
                    chosenName = name
                    chosenSize = asset.optLong("size", 0L)
                    break
                }
            }
            if (chosenUrl.isBlank()) return@runCatching null
            val sha = sha256Regex.find(body)?.groupValues?.getOrNull(1)?.lowercase().orEmpty()
            ReleaseInfo(
                versionTag = tag,
                releaseNotes = body.ifBlank { "Performance improvements and fixes." },
                apkDownloadUrl = chosenUrl,
                apkFileName = chosenName,
                apkSizeBytes = chosenSize,
                expectedSha256 = sha
            )
        }.getOrNull()
    }
}

/**
 * Zero-backend in-app self-update engine powered by GitHub Releases API +
 * real Android DownloadManager + FileProvider package installer.
 */
class UpdateManager(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    @Volatile
    private var activeDownloadId: Long = -1L
    private var pollJob: Job? = null
    private var pendingInstallFile: File? = null
    private var pendingInstallRelease: ReleaseInfo? = null

    fun checkForUpdates(manual: Boolean = false) {
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Verifying) return
        if (manual) _state.value = UpdateState.Checking

        scope.launch {
            val result = runCatching {
                val req = Request.Builder()
                    .url(LATEST_RELEASE_API_URL)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("User-Agent", AppUpdateChecker.buildUserAgent(BuildConfig.VERSION_NAME))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        if (resp.code == 404) return@use null // No published releases yet.
                        error("HTTP ${resp.code}")
                    }
                    val body = resp.body?.string().orEmpty()
                    ReleaseUpdateParser.parseLatestReleaseJson(body)
                }
            }

            result.onSuccess { release ->
                if (release != null && ReleaseUpdateParser.isNewerVersion(release.versionTag, BuildConfig.VERSION_NAME)) {
                    _state.value = UpdateState.UpdateAvailable(release = release, forced = true)
                } else if (manual) {
                    _state.value = UpdateState.UpToDate
                }
            }.onFailure { err ->
                // Silent fail on automatic background check so offline usage is never blocked.
                if (manual) {
                    _state.value = UpdateState.Error(null, AppUpdateChecker.formatNetworkFailure(err))
                }
            }
        }
    }

    fun startDownload(release: ReleaseInfo) {
        cancelActiveDownload()
        val dm = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val downloadsDir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(appContext.filesDir, "downloads")
        downloadsDir.mkdirs()
        val safeName = release.apkFileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "codegram-update.apk" }
        val destFile = File(downloadsDir, safeName)
        if (destFile.exists()) destFile.delete()

        runCatching {
            val req = DownloadManager.Request(Uri.parse(release.apkDownloadUrl))
                .setTitle("CodeGram Update")
                .setDescription("Downloading ${release.versionTag}")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(true)
                .setDestinationUri(Uri.fromFile(destFile))
            val id = dm.enqueue(req)
            activeDownloadId = id
            _state.value = UpdateState.Downloading(
                release = release,
                downloadedBytes = 0L,
                totalBytes = release.apkSizeBytes,
                bytesPerSec = 0L,
                percent = 0
            )
            pollDownloadProgress(dm, id, release, destFile)
        }.onFailure { err ->
            _state.value = UpdateState.Error(release, err.message ?: "Failed to start download")
        }
    }

    private fun pollDownloadProgress(
        dm: DownloadManager,
        downloadId: Long,
        release: ReleaseInfo,
        destFile: File
    ) {
        pollJob?.cancel()
        pollJob = scope.launch {
            var lastBytes = 0L
            var lastTimeMs = System.currentTimeMillis()
            var smoothedSpeed = 0L

            while (activeDownloadId == downloadId) {
                val query = DownloadManager.Query().setFilterById(downloadId)
                var status = DownloadManager.STATUS_PENDING
                var downloaded = 0L
                var total = release.apkSizeBytes

                dm.query(query)?.use { c ->
                    if (c.moveToFirst()) {
                        status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        downloaded = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val reportedTotal = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        if (reportedTotal > 0L) total = reportedTotal
                    }
                }

                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        activeDownloadId = -1L
                        verifyAndProceedToInstall(release, destFile)
                        return@launch
                    }
                    DownloadManager.STATUS_FAILED -> {
                        activeDownloadId = -1L
                        _state.value = UpdateState.Error(release, "Download failed. Check your connection and retry.")
                        return@launch
                    }
                    else -> {
                        val now = System.currentTimeMillis()
                        val elapsedMs = (now - lastTimeMs).coerceAtLeast(1L)
                        if (elapsedMs >= 250L) {
                            val instSpeed = ((downloaded - lastBytes).coerceAtLeast(0L) * 1000L) / elapsedMs
                            smoothedSpeed = if (smoothedSpeed == 0L) instSpeed else (smoothedSpeed * 3 + instSpeed) / 4
                            lastBytes = downloaded
                            lastTimeMs = now
                        }
                        val pct = if (total > 0L) ((downloaded.toDouble() / total) * 100.0).toInt().coerceIn(0, 100) else 0
                        _state.value = UpdateState.Downloading(
                            release = release,
                            downloadedBytes = downloaded,
                            totalBytes = total.coerceAtLeast(downloaded),
                            bytesPerSec = smoothedSpeed,
                            percent = pct
                        )
                    }
                }
                delay(250L)
            }
        }
    }

    private fun verifyAndProceedToInstall(release: ReleaseInfo, apkFile: File) {
        _state.value = UpdateState.Verifying(release)
        if (!apkFile.exists() || apkFile.length() == 0L) {
            _state.value = UpdateState.Error(release, "Downloaded APK file is missing or empty.")
            return
        }
        if (release.expectedSha256.isNotBlank()) {
            val actual = computeSha256(apkFile)
            if (!actual.equals(release.expectedSha256, ignoreCase = true)) {
                apkFile.delete()
                _state.value = UpdateState.Error(release, "SHA-256 verification failed. Tap Retry Download.")
                return
            }
        }
        pendingInstallFile = apkFile
        pendingInstallRelease = release

        if (canRequestPackageInstalls()) {
            _state.value = UpdateState.ReadyToInstall(release, apkFile)
            launchApkInstaller(apkFile)
        } else {
            _state.value = UpdateState.PermissionNeeded(release, apkFile)
        }
    }

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { appContext.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else true
    }

    fun createUnknownSourcesIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${appContext.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun onResumeCheckPendingInstall() {
        val file = pendingInstallFile ?: return
        val release = pendingInstallRelease ?: return
        if (_state.value is UpdateState.PermissionNeeded && canRequestPackageInstalls() && file.exists()) {
            _state.value = UpdateState.ReadyToInstall(release, file)
            launchApkInstaller(file)
        }
    }

    fun launchApkInstaller(apkFile: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            appContext.startActivity(intent)
        }.onFailure { err ->
            val rel = pendingInstallRelease
            _state.value = UpdateState.Error(rel, err.message ?: "Could not launch package installer.")
        }
    }

    fun cancelActiveDownload() {
        val id = activeDownloadId
        activeDownloadId = -1L
        pollJob?.cancel()
        pollJob = null
        if (id >= 0L) {
            runCatching {
                val dm = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.remove(id)
            }
        }
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            var read = input.read(buf)
            while (read > 0) {
                digest.update(buf, 0, read)
                read = input.read(buf)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val LATEST_RELEASE_API_URL =
            "https://api.github.com/repos/firstcompile-ai/CodeGram/releases/latest"
    }
}
