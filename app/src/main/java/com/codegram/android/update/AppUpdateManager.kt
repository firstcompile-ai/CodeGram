package com.codegram.android.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.codegram.android.BuildConfig
import com.codegram.android.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

sealed interface AppUpdateUiState {
    data object Idle : AppUpdateUiState
    data object Checking : AppUpdateUiState
    data object UpToDate : AppUpdateUiState
    data class UpdateAvailable(val release: AppRelease) : AppUpdateUiState
    data class Downloading(
        val release: AppRelease,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val bytesPerSec: Long,
        val percent: Int
    ) : AppUpdateUiState
    data class Verifying(val release: AppRelease) : AppUpdateUiState
    data class ReadyToInstall(val release: AppRelease, val apkFile: File) : AppUpdateUiState
    data class PermissionNeeded(val release: AppRelease, val apkFile: File) : AppUpdateUiState
    data class Error(val release: AppRelease?, val message: String) : AppUpdateUiState
}

/**
 * Zero-backend in-app CodeGram APK Updater:
 * - Queries GitHub Releases API (stable by default, optional pre-release/debug toggle)
 * - Auto-starts real OkHttp streaming download via AppUpdateDownloadService with live progress
 * - Supports Download in Background (re-opens full-screen Install Now on 100% if forced)
 * - Validates file size + optional SHA-256 and launches native Android Package Installer via FileProvider
 */
class AppUpdateManager(
    context: Context,
    private val settings: SettingsStore
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val _state = MutableStateFlow<AppUpdateUiState>(AppUpdateUiState.Idle)
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    private val _isScreenVisible = MutableStateFlow(false)
    val isScreenVisible: StateFlow<Boolean> = _isScreenVisible.asStateFlow()

    private val _isMinimizedInBackground = MutableStateFlow(false)
    val isMinimizedInBackground: StateFlow<Boolean> = _isMinimizedInBackground.asStateFlow()

    @Volatile
    private var activeCall: Call? = null
    @Volatile
    private var pendingRelease: AppRelease? = null
    @Volatile
    private var pendingApkFile: File? = null
    private var fallbackDownloadJob: Job? = null

    fun checkForUpdates(manual: Boolean = false) {
        val current = _state.value
        if (current is AppUpdateUiState.Downloading || current is AppUpdateUiState.Verifying) {
            if (manual) {
                _isMinimizedInBackground.value = false
                _isScreenVisible.value = true
            }
            return
        }
        if (current is AppUpdateUiState.ReadyToInstall && current.apkFile.exists()) {
            if (manual) {
                _isMinimizedInBackground.value = false
                _isScreenVisible.value = true
            }
            return
        }
        if (!manual) {
            val now = System.currentTimeMillis()
            if (now - settings.lastAppUpdateCheckMs < AUTO_CHECK_THROTTLE_MS) return
        }
        if (manual) {
            _state.value = AppUpdateUiState.Checking
        }

        scope.launch {
            val result = AppUpdateChecker.fetchLatestUpdate(
                currentVersionName = BuildConfig.VERSION_NAME,
                currentVersionCode = BuildConfig.VERSION_CODE,
                includePrerelease = settings.includePrereleaseUpdates,
                githubToken = settings.githubToken
            )
            when (result) {
                is ReleaseCheckResult.UpdateFound -> {
                    settings.lastAppUpdateCheckMs = System.currentTimeMillis()
                    val release = result.release
                    pendingRelease = release
                    _state.value = AppUpdateUiState.UpdateAvailable(release)
                    _isMinimizedInBackground.value = false
                    _isScreenVisible.value = true
                    // Auto-start real background download immediately.
                    startDownload(release)
                }
                is ReleaseCheckResult.UpToDate -> {
                    settings.lastAppUpdateCheckMs = System.currentTimeMillis()
                    if (manual) {
                        _state.value = AppUpdateUiState.UpToDate
                    }
                }
                is ReleaseCheckResult.Failed -> {
                    if (manual) {
                        _state.value = AppUpdateUiState.Error(null, result.message)
                    }
                }
            }
        }
    }

    fun startDownload(release: AppRelease) {
        pendingRelease = release
        _state.value = AppUpdateUiState.Downloading(
            release = release,
            downloadedBytes = 0L,
            totalBytes = release.apkSizeBytes,
            bytesPerSec = 0L,
            percent = 0
        )
        val svcIntent = Intent(appContext, AppUpdateDownloadService::class.java).apply {
            action = AppUpdateDownloadService.ACTION_START
            putExtra(AppUpdateDownloadService.EXTRA_TAG, release.tagName)
        }
        val startedService = runCatching {
            ContextCompat.startForegroundService(appContext, svcIntent)
            true
        }.getOrDefault(false)

        if (!startedService) {
            // Fallback in-process streaming if OS disallows starting a foreground service right now.
            fallbackDownloadJob?.cancel()
            fallbackDownloadJob = scope.launch {
                executePendingDownload(onProgress = { _, _, _ -> }, onComplete = { _, _ -> }, onError = {})
            }
        }
    }

    internal fun executePendingDownload(
        onProgress: (percent: Int, downloaded: Long, total: Long) -> Unit,
        onComplete: (release: AppRelease, readyToInstall: Boolean) -> Unit,
        onError: (message: String) -> Unit
    ) {
        val release = pendingRelease ?: run {
            onError("No release selected.")
            return
        }
        val destFile = resolveDestinationFile(release)
        val tmpFile = File(destFile.parentFile, "${destFile.name}.part")
        if (tmpFile.exists()) tmpFile.delete()

        val result = runCatching {
            val reqBuilder = Request.Builder()
                .url(release.apkDownloadUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "CodeGram-Android/${BuildConfig.VERSION_NAME}")
            val call = httpClient.newCall(reqBuilder.build())
            activeCall = call

            call.execute().use { resp ->
                if (!resp.isSuccessful) error("Download failed (HTTP ${resp.code})")
                val body = resp.body ?: error("Empty response body")
                val headerTotal = body.contentLength()
                val totalBytes = if (headerTotal > 0L) headerTotal else release.apkSizeBytes
                var downloaded = 0L
                var lastEmitMs = 0L
                var lastBytes = 0L
                var smoothedSpeed = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var read = input.read(buffer)
                        while (read >= 0) {
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            val elapsed = now - lastEmitMs
                            if (elapsed >= 250L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                if (lastEmitMs > 0L && elapsed > 0L) {
                                    val inst = ((downloaded - lastBytes).coerceAtLeast(0L) * 1000L) / elapsed
                                    smoothedSpeed = if (smoothedSpeed == 0L) inst else (smoothedSpeed * 3 + inst) / 4
                                }
                                lastEmitMs = now
                                lastBytes = downloaded
                                val pct = if (totalBytes > 0L) {
                                    ((downloaded.toDouble() / totalBytes) * 100.0).toInt().coerceIn(0, 100)
                                } else 0
                                _state.value = AppUpdateUiState.Downloading(
                                    release = release,
                                    downloadedBytes = downloaded,
                                    totalBytes = totalBytes.coerceAtLeast(downloaded),
                                    bytesPerSec = smoothedSpeed,
                                    percent = pct
                                )
                                onProgress(pct, downloaded, totalBytes)
                            }
                            read = input.read(buffer)
                        }
                        output.flush()
                    }
                }
            }
            activeCall = null

            _state.value = AppUpdateUiState.Verifying(release)
            if (!tmpFile.exists() || tmpFile.length() == 0L) {
                error("Downloaded APK file is empty.")
            }
            if (release.apkSizeBytes > 0L && tmpFile.length() != release.apkSizeBytes) {
                // Warn only if significantly truncated (>1KB difference)
                if (kotlin.math.abs(tmpFile.length() - release.apkSizeBytes) > 1024L) {
                    error("APK size mismatch (${tmpFile.length()} vs ${release.apkSizeBytes} bytes).")
                }
            }
            if (release.expectedSha256.isNotBlank()) {
                val actualSha = computeSha256(tmpFile)
                if (!actualSha.equals(release.expectedSha256, ignoreCase = true)) {
                    tmpFile.delete()
                    error("SHA-256 verification failed. Tap Retry Download.")
                }
            }
            if (destFile.exists()) destFile.delete()
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }
            destFile
        }

        result.onSuccess { apkFile ->
            pendingApkFile = apkFile
            val ready = canRequestPackageInstalls()
            _state.value = if (ready) {
                AppUpdateUiState.ReadyToInstall(release, apkFile)
            } else {
                AppUpdateUiState.PermissionNeeded(release, apkFile)
            }
            // For Forced updates, automatically re-present full-screen Install Now at 100%.
            if (release.isForced) {
                _isMinimizedInBackground.value = false
                _isScreenVisible.value = true
            }
            onComplete(release, true)
        }.onFailure { err ->
            activeCall = null
            if (tmpFile.exists()) tmpFile.delete()
            val msg = err.message ?: "Download failed. Check your connection and retry."
            if (msg.contains("Canceled", ignoreCase = true)) {
                _state.value = AppUpdateUiState.UpdateAvailable(release)
                onComplete(release, false)
            } else {
                _state.value = AppUpdateUiState.Error(release, msg)
                onError(msg)
            }
        }
    }

    fun minimizeToBackground() {
        _isMinimizedInBackground.value = true
        _isScreenVisible.value = false
    }

    fun dismissOptionalUpdate() {
        val current = _state.value
        val forced = when (current) {
            is AppUpdateUiState.UpdateAvailable -> current.release.isForced
            is AppUpdateUiState.Downloading -> current.release.isForced
            is AppUpdateUiState.Verifying -> current.release.isForced
            is AppUpdateUiState.ReadyToInstall -> current.release.isForced
            is AppUpdateUiState.PermissionNeeded -> current.release.isForced
            is AppUpdateUiState.Error -> current.release?.isForced == true
            else -> false
        }
        if (!forced) {
            _isScreenVisible.value = false
            _isMinimizedInBackground.value = false
        }
    }

    fun reopenUpdateScreenIfActive() {
        val cur = _state.value
        if (cur is AppUpdateUiState.UpdateAvailable ||
            cur is AppUpdateUiState.Downloading ||
            cur is AppUpdateUiState.Verifying ||
            cur is AppUpdateUiState.ReadyToInstall ||
            cur is AppUpdateUiState.PermissionNeeded ||
            (cur is AppUpdateUiState.Error && cur.release != null)
        ) {
            _isMinimizedInBackground.value = false
            _isScreenVisible.value = true
        }
    }

    fun cancelDownload() {
        runCatching { activeCall?.cancel() }
        activeCall = null
        fallbackDownloadJob?.cancel()
        fallbackDownloadJob = null
        val rel = pendingRelease
        if (rel != null) {
            _state.value = AppUpdateUiState.UpdateAvailable(rel)
        } else {
            _state.value = AppUpdateUiState.Idle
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
        val file = pendingApkFile ?: return
        val release = pendingRelease ?: return
        if (_state.value is AppUpdateUiState.PermissionNeeded && canRequestPackageInstalls() && file.exists()) {
            _state.value = AppUpdateUiState.ReadyToInstall(release, file)
            launchApkInstaller(file)
        }
    }

    fun launchApkInstaller(apkFile: File) {
        if (!canRequestPackageInstalls()) {
            val rel = pendingRelease ?: return
            pendingApkFile = apkFile
            _state.value = AppUpdateUiState.PermissionNeeded(rel, apkFile)
            return
        }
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
            _state.value = AppUpdateUiState.Error(pendingRelease, err.message ?: "Could not open package installer.")
        }
    }

    private fun resolveDestinationFile(release: AppRelease): File {
        val baseDir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?.let { File(it, "CodeGram/updates") }
            ?: File(appContext.cacheDir, "updates")
        baseDir.mkdirs()
        val safeName = release.apkFileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "CodeGram-${release.tagName}.apk" }
        return File(baseDir, safeName)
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
        const val AUTO_CHECK_THROTTLE_MS = 6L * 60L * 60L * 1000L
    }
}
