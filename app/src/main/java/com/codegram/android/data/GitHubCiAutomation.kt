package com.codegram.android.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.codegram.android.runtime.ChatWorkspaceAutomation
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

data class WorkflowRunDetail(
    val id: Long,
    val runNumber: Int,
    val name: String,
    val status: String,
    val conclusion: String,
    val headSha: String,
    val headBranch: String,
    val htmlUrl: String,
    val durationSec: Long = 0L
) {
    val isCompleted: Boolean get() = status.equals("completed", ignoreCase = true)
    val isSuccess: Boolean get() = isCompleted && conclusion.equals("success", ignoreCase = true)
    val isFailure: Boolean
        get() = isCompleted && conclusion.lowercase(Locale.US) in setOf(
            "failure", "timed_out", "action_required", "startup_failure"
        )
    val isCancelled: Boolean get() = isCompleted && conclusion.equals("cancelled", ignoreCase = true)
}

data class CiArtifact(
    val id: Long,
    val name: String,
    val sizeInBytes: Long,
    val archiveDownloadUrl: String,
    val expired: Boolean = false
)

data class CiReleaseAsset(
    val id: Long,
    val name: String,
    val sizeInBytes: Long,
    val browserDownloadUrl: String,
    val apiUrl: String = ""
)

data class DownloadedApkResult(
    val displayName: String,
    val relativePath: String,
    val sizeBytes: Long,
    val sourceUrl: String,
    val runNumber: Int,
    val buildType: String
)

sealed interface CiLoopOutcome {
    data class Green(
        val run: WorkflowRunDetail,
        val downloadedApk: DownloadedApkResult?,
        val downloadError: String? = null,
        val attempts: Int = 1
    ) : CiLoopOutcome

    data class Stopped(val reason: String, val run: WorkflowRunDetail? = null) : CiLoopOutcome
    data class Error(val message: String) : CiLoopOutcome
}

interface CiAutomationClient {
    suspend fun fetchLatestRun(repoSlug: String, branch: String, afterSha: String): WorkflowRunDetail?
    suspend fun fetchFailedLog(repoSlug: String, runId: Long): String
    suspend fun downloadApk(repoSlug: String, run: WorkflowRunDetail, wantsRelease: Boolean): Result<DownloadedApkResult>
}

/**
 * Real GitHub Actions watcher, failed-log extractor, continuous unlimited auto-fix loop,
 * and MediaStore `Downloads/CodeGram/` streaming APK downloader.
 */
object GitHubCiAutomation {
    const val DOWNLOADS_SUBDIR = "CodeGram"

    private val apiHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    // Separate client with followRedirects=false for artifact zips so Authorization header
    // is never forwarded to external signed blob storage URLs.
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

    // --- Pure JVM Unit-Testable Builders & Parsers ---

    /**
     * Exact requested APK filename format: `<RepoName>-<buildType>-<runNumber>.apk`
     */
    fun buildApkFileName(repoSlug: String, buildType: String, runNumber: Int): String {
        val repoName = ChatWorkspaceAutomation.extractRepoName(repoSlug)
        val cleanType = ChatWorkspaceAutomation.sanitizeSegment(buildType.lowercase(Locale.US), "debug")
        val safeNum = runNumber.coerceAtLeast(1)
        return "$repoName-$cleanType-$safeNum.apk"
    }

    fun buildDownloadsRelativePath(): String = "Download/$DOWNLOADS_SUBDIR/apks"

    fun buildDownloadsDisplayPath(fileName: String): String = "Downloads/$DOWNLOADS_SUBDIR/apks/$fileName"

    fun formatFileSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            safe >= 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            else -> "$safe B"
        }
    }

    fun pickBestApkArtifact(artifacts: List<CiArtifact>, wantsRelease: Boolean): CiArtifact? {
        val live = artifacts.filter { !it.expired }
        if (live.isEmpty()) return null
        val targetTag = if (wantsRelease) "release" else "debug"
        return live.firstOrNull { it.name.lowercase(Locale.US).contains(targetTag) && it.name.lowercase(Locale.US).contains("apk") }
            ?: live.firstOrNull { it.name.lowercase(Locale.US).contains(targetTag) }
            ?: live.firstOrNull { it.name.lowercase(Locale.US).contains("apk") }
            ?: live.firstOrNull()
    }

    fun pickBestApkReleaseAsset(assets: List<CiReleaseAsset>, wantsRelease: Boolean): CiReleaseAsset? {
        val apks = assets.filter { it.name.lowercase(Locale.US).endsWith(".apk") }
        if (apks.isEmpty()) return null
        val targetTag = if (wantsRelease) "release" else "debug"
        return apks.firstOrNull { it.name.lowercase(Locale.US).contains(targetTag) }
            ?: apks.firstOrNull()
    }

    fun formatAutoFixPrompt(
        repoSlug: String,
        run: WorkflowRunDetail,
        failedLogSnippet: String,
        attempt: Int,
        wantsRelease: Boolean
    ): String {
        val mode = if (wantsRelease) "signed release APK" else "debug APK"
        val cleanLog = failedLogSnippet.trim().take(10_000).ifBlank { "No log output returned by GitHub Actions API." }
        return buildString {
            appendLine("GitHub Actions CI run #${run.runNumber} (${run.name}) FAILED for $repoSlug (auto-fix attempt #$attempt, target: $mode).")
            if (run.htmlUrl.isNotBlank()) appendLine("Run URL: ${run.htmlUrl}")
            appendLine("Inspect the exact failure log below, fix the root cause in code/workflow, commit and push to `${run.headBranch.ifBlank { "main" }}`. Do NOT stop to ask me — fix and push so CI re-runs automatically.")
            appendLine()
            appendLine("```text")
            appendLine(cleanLog)
            appendLine("```")
        }.trim()
    }

    fun formatBuildSummaryMessage(
        repoSlug: String,
        run: WorkflowRunDetail,
        downloadedApk: DownloadedApkResult?,
        downloadError: String?,
        attempts: Int
    ): String {
        return buildString {
            appendLine("GitHub Actions Build Passed (`$repoSlug`, run #${run.runNumber}${if (attempts > 1) ", fixed on attempt #$attempts" else ""})")
            if (downloadedApk != null) {
                appendLine("- **APK Saved:** `${downloadedApk.relativePath}` (${formatFileSize(downloadedApk.sizeBytes)})")
            } else if (!downloadError.isNullOrBlank()) {
                appendLine("- **APK Download:** $downloadError")
            } else {
                appendLine("- **APK Download:** No APK artifact or release asset found on this run.")
            }
            if (run.htmlUrl.isNotBlank()) {
                appendLine("- **CI Run:** ${run.htmlUrl}")
            }
        }.trim()
    }

    fun parseWorkflowRunDetailJson(rawJson: String): WorkflowRunDetail? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val root = JSONObject(rawJson)
            val arr = root.optJSONArray("workflow_runs") ?: return@runCatching null
            if (arr.length() == 0) return@runCatching null
            parseSingleRunObject(arr.getJSONObject(0))
        }.getOrNull()
    }

    fun parseWorkflowRunsListJson(rawJson: String): List<WorkflowRunDetail> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONObject(rawJson).optJSONArray("workflow_runs") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { obj ->
                        parseSingleRunObject(obj)?.let { add(it) }
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parseSingleRunObject(o: JSONObject): WorkflowRunDetail? {
        val id = o.optLong("id", 0L)
        if (id <= 0L) return null
        val startStr = o.optString("run_started_at").ifBlank { o.optString("created_at") }
        val endStr = o.optString("updated_at")
        val duration = runCatching {
            (Instant.parse(endStr).epochSecond - Instant.parse(startStr).epochSecond).coerceAtLeast(0L)
        }.getOrDefault(0L)
        return WorkflowRunDetail(
            id = id,
            runNumber = o.optInt("run_number", 1),
            name = o.optString("name", "Workflow"),
            status = o.optString("status", "queued"),
            conclusion = if (o.isNull("conclusion")) "" else o.optString("conclusion", ""),
            headSha = o.optString("head_sha", ""),
            headBranch = o.optString("head_branch", "main"),
            htmlUrl = o.optString("html_url", ""),
            durationSec = duration
        )
    }

    fun parseArtifactsJson(rawJson: String): List<CiArtifact> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONObject(rawJson).optJSONArray("artifacts") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optLong("id", 0L)
                    val url = o.optString("archive_download_url", "")
                    if (id <= 0L || url.isBlank()) continue
                    add(
                        CiArtifact(
                            id = id,
                            name = o.optString("name", "artifact"),
                            sizeInBytes = o.optLong("size_in_bytes", 0L),
                            archiveDownloadUrl = url,
                            expired = o.optBoolean("expired", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun parseReleaseAssetsJson(rawJson: String): List<CiReleaseAsset> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONObject(rawJson).optJSONArray("assets") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optLong("id", 0L)
                    val name = o.optString("name", "")
                    val url = o.optString("browser_download_url", "")
                    if (id <= 0L || name.isBlank() || url.isBlank()) continue
                    add(
                        CiReleaseAsset(
                            id = id,
                            name = name,
                            sizeInBytes = o.optLong("size", 0L),
                            browserDownloadUrl = url,
                            apiUrl = o.optString("url", "")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun parseFailedJobIdsJson(rawJson: String): List<Long> {
        if (rawJson.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONObject(rawJson).optJSONArray("jobs") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val conc = o.optString("conclusion", "").lowercase(Locale.US)
                    if (conc == "failure" || conc == "timed_out") {
                        val jid = o.optLong("id", 0L)
                        if (jid > 0L) add(jid)
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Unlimited continuous GitHub Actions CI watch + auto-fix loop.
     *
     * Polls until the run completes:
     * - GREEN: immediately downloads APK artifact/release asset and returns [CiLoopOutcome.Green].
     * - CANCELLED: returns [CiLoopOutcome.Stopped].
     * - FAILURE: fetches exact failed job logs, calls [runFixTurn] to let `agy` patch, commit & push,
     *   and continues polling the newly triggered workflow run until GREEN or coroutine cancellation!
     */
    suspend fun runContinuousCiAutoFixLoop(
        repoSlug: String,
        branch: String,
        initialSha: String,
        wantsRelease: Boolean,
        client: CiAutomationClient,
        pollIntervalMs: Long = 10_000L,
        initialRunAppearWaitMs: Long = 90_000L,
        autoDownloadApk: Boolean = true,
        onStatus: (String) -> Unit,
        runFixTurn: suspend (fixPrompt: String, attempt: Int) -> String?, // returns new HEAD sha (or null if stopped/error)
        isStopped: () -> Boolean
    ): CiLoopOutcome {
        var attempt = 1
        var targetSha = initialSha
        var waitedForAppearMs = 0L

        while (!isStopped()) {
            val run = client.fetchLatestRun(repoSlug, branch, targetSha)
            if (run == null) {
                waitedForAppearMs += pollIntervalMs
                onStatus("Waiting for GitHub Actions run (attempt #$attempt)...")
                if (waitedForAppearMs >= initialRunAppearWaitMs && attempt == 1) {
                    return CiLoopOutcome.Error("No GitHub Actions workflow run appeared for $repoSlug ($branch). Make sure .github/workflows/*.yml triggers on push.")
                }
                delay(pollIntervalMs)
                continue
            }
            waitedForAppearMs = 0L

            if (!run.isCompleted) {
                onStatus("CI #${run.runNumber} ${run.status}: ${run.name}")
                delay(pollIntervalMs)
                continue
            }

            if (run.isSuccess) {
                if (autoDownloadApk) {
                    onStatus("CI #${run.runNumber} passed — downloading APK...")
                    val dl = client.downloadApk(repoSlug, run, wantsRelease)
                    return CiLoopOutcome.Green(
                        run = run,
                        downloadedApk = dl.getOrNull(),
                        downloadError = dl.exceptionOrNull()?.message,
                        attempts = attempt
                    )
                }
                onStatus("CI #${run.runNumber} passed — APK ready to download.")
                return CiLoopOutcome.Green(
                    run = run,
                    downloadedApk = null,
                    downloadError = null,
                    attempts = attempt
                )
            }

            if (run.isCancelled) {
                return CiLoopOutcome.Stopped("CI run #${run.runNumber} was cancelled.", run)
            }

            if (run.isFailure) {
                onStatus("CI #${run.runNumber} failed — fetching logs for auto-fix #$attempt...")
                val failedLog = client.fetchFailedLog(repoSlug, run.id)
                if (isStopped()) return CiLoopOutcome.Stopped("Stopped by user.", run)
                val fixPrompt = formatAutoFixPrompt(repoSlug, run, failedLog, attempt, wantsRelease)
                onStatus("Auto-fixing CI failure #$attempt with Antigravity...")
                val newSha = runFixTurn(fixPrompt, attempt)
                if (isStopped()) return CiLoopOutcome.Stopped("Stopped by user.", run)
                if (newSha == null) {
                    return CiLoopOutcome.Error("Auto-fix turn #$attempt ended before pushing a fix.")
                }
                targetSha = newSha
                attempt += 1
                delay(pollIntervalMs)
                continue
            }

            delay(pollIntervalMs)
        }
        return CiLoopOutcome.Stopped("Stopped by user.")
    }

    // --- Real Authenticated GitHub REST API Client ---

    fun createRealClient(context: Context, tokenProvider: () -> String): CiAutomationClient = object : CiAutomationClient {
        override suspend fun fetchLatestRun(repoSlug: String, branch: String, afterSha: String): WorkflowRunDetail? {
            return fetchLatestRunForShaOrBranch(tokenProvider(), repoSlug, branch, afterSha)
        }

        override suspend fun fetchFailedLog(repoSlug: String, runId: Long): String {
            return fetchFailedJobsLog(tokenProvider(), repoSlug, runId)
        }

        override suspend fun downloadApk(repoSlug: String, run: WorkflowRunDetail, wantsRelease: Boolean): Result<DownloadedApkResult> {
            return downloadApkToDownloads(context, tokenProvider(), repoSlug, run, wantsRelease)
        }
    }

    fun fetchLatestRunForShaOrBranch(
        token: String,
        repoSlug: String,
        branch: String,
        targetSha: String
    ): WorkflowRunDetail? {
        val cleanSlug = repoSlug.trim().trim('/')
        val cleanBranch = branch.trim().ifBlank { "main" }
        val url = "https://api.github.com/repos/$cleanSlug/actions/runs?branch=$cleanBranch&per_page=10"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "CodeGram-Android")
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}") }
            .build()
        return runCatching {
            apiHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val runs = parseWorkflowRunsListJson(resp.body?.string().orEmpty())
                if (targetSha.isNotBlank()) {
                    runs.firstOrNull { it.headSha.startsWith(targetSha.take(7), ignoreCase = true) }
                        ?: runs.firstOrNull()
                } else {
                    runs.firstOrNull()
                }
            }
        }.getOrNull()
    }

    fun fetchFailedJobsLog(
        token: String,
        repoSlug: String,
        runId: Long,
        maxChars: Int = 12_000
    ): String {
        val cleanSlug = repoSlug.trim().trim('/')
        val jobsReq = Request.Builder()
            .url("https://api.github.com/repos/$cleanSlug/actions/runs/$runId/jobs")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "CodeGram-Android")
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}") }
            .build()
        val failedJobIds = runCatching {
            apiHttp.newCall(jobsReq).execute().use { resp ->
                if (!resp.isSuccessful) emptyList() else parseFailedJobIdsJson(resp.body?.string().orEmpty())
            }
        }.getOrDefault(emptyList())

        val sb = StringBuilder()
        for (jobId in failedJobIds.take(3)) {
            val logReq = Request.Builder()
                .url("https://api.github.com/repos/$cleanSlug/actions/jobs/$jobId/logs")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "CodeGram-Android")
                .apply { if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}") }
                .build()
            val logText = runCatching {
                noRedirectHttp.newCall(logReq).execute().use { resp ->
                    val location = resp.header("Location")
                    if (resp.code in 300..399 && !location.isNullOrBlank()) {
                        downloadHttp.newCall(Request.Builder().url(location).build()).execute().use { s3 ->
                            if (s3.isSuccessful) s3.body?.string().orEmpty() else ""
                        }
                    } else if (resp.isSuccessful) {
                        resp.body?.string().orEmpty()
                    } else ""
                }
            }.getOrDefault("")
            if (logText.isNotBlank()) {
                // Keep the tail (where Gradle/Kotlin compiler errors live)
                val tail = if (logText.length > maxChars / 2) logText.takeLast(maxChars / 2) else logText
                sb.appendLine("=== Failed Job #$jobId ===").appendLine(tail).appendLine()
            }
        }
        return sb.toString().takeLast(maxChars)
    }

    fun fetchArtifacts(token: String, repoSlug: String, runId: Long): List<CiArtifact> {
        val cleanSlug = repoSlug.trim().trim('/')
        val req = Request.Builder()
            .url("https://api.github.com/repos/$cleanSlug/actions/runs/$runId/artifacts")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "CodeGram-Android")
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}") }
            .build()
        return runCatching {
            apiHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) emptyList() else parseArtifactsJson(resp.body?.string().orEmpty())
            }
        }.getOrDefault(emptyList())
    }

    fun fetchLatestReleaseAssets(token: String, repoSlug: String): List<CiReleaseAsset> {
        val cleanSlug = repoSlug.trim().trim('/')
        val req = Request.Builder()
            .url("https://api.github.com/repos/$cleanSlug/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "CodeGram-Android")
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}") }
            .build()
        return runCatching {
            apiHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) emptyList() else parseReleaseAssetsJson(resp.body?.string().orEmpty())
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Streams the built APK (from GitHub Release asset or unzipped Workflow Run Artifact)
     * directly into `Downloads/CodeGram/<RepoName>-<buildType>-<runNumber>.apk`.
     */
    fun downloadApkToDownloads(
        context: Context,
        token: String,
        repoSlug: String,
        run: WorkflowRunDetail,
        wantsRelease: Boolean
    ): Result<DownloadedApkResult> = runCatching {
        val buildType = if (wantsRelease) "release" else "debug"
        val fileName = buildApkFileName(repoSlug, buildType, run.runNumber)

        // 1. Prefer direct APK asset from GitHub Release when release is requested
        if (wantsRelease) {
            val asset = pickBestApkReleaseAsset(fetchLatestReleaseAssets(token, repoSlug), wantsRelease = true)
            if (asset != null) {
                val url = asset.apiUrl.ifBlank { asset.browserDownloadUrl }
                val bytesWritten = streamUrlToDownloads(
                    context = context,
                    fileName = fileName,
                    url = url,
                    token = token,
                    accept = if (asset.apiUrl.isNotBlank()) "application/octet-stream" else "*/*",
                    isZip = false
                )
                return@runCatching DownloadedApkResult(
                    displayName = fileName,
                    relativePath = buildDownloadsDisplayPath(fileName),
                    sizeBytes = bytesWritten,
                    sourceUrl = asset.browserDownloadUrl,
                    runNumber = run.runNumber,
                    buildType = buildType
                )
            }
        }

        // 2. Fallback / default: Workflow Run Artifact (.zip containing .apk)
        val artifact = pickBestApkArtifact(fetchArtifacts(token, repoSlug, run.id), wantsRelease = wantsRelease)
            ?: error("No APK artifact found for run #${run.runNumber}.")

        val bytesWritten = streamUrlToDownloads(
            context = context,
            fileName = fileName,
            url = artifact.archiveDownloadUrl,
            token = token,
            accept = "application/vnd.github+json",
            isZip = true
        )
        DownloadedApkResult(
            displayName = fileName,
            relativePath = buildDownloadsDisplayPath(fileName),
            sizeBytes = bytesWritten,
            sourceUrl = run.htmlUrl,
            runNumber = run.runNumber,
            buildType = buildType
        )
    }

    private fun streamUrlToDownloads(
        context: Context,
        fileName: String,
        url: String,
        token: String,
        accept: String,
        isZip: Boolean
    ): Long {
        val initialReq = Request.Builder()
            .url(url)
            .header("Accept", accept)
            .header("User-Agent", "CodeGram-Android")
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}") }
            .build()

        noRedirectHttp.newCall(initialReq).execute().use { resp ->
            val location = resp.header("Location")
            if (resp.code in 300..399 && !location.isNullOrBlank()) {
                // Follow signed S3/CDN URL WITHOUT forwarding GitHub Authorization header.
                downloadHttp.newCall(Request.Builder().url(location).build()).execute().use { finalResp ->
                    if (!finalResp.isSuccessful) error("Download failed (HTTP ${finalResp.code})")
                    val bodyStream = finalResp.body?.byteStream() ?: error("Empty download stream")
                    return writeApkStream(context, fileName, bodyStream, isZip)
                }
            }
            if (!resp.isSuccessful) error("Download failed (HTTP ${resp.code})")
            val bodyStream = resp.body?.byteStream() ?: error("Empty download stream")
            return writeApkStream(context, fileName, bodyStream, isZip)
        }
    }

    private fun writeApkStream(
        context: Context,
        fileName: String,
        inputStream: InputStream,
        isZip: Boolean
    ): Long {
        var bytesWritten = 0L
        val writeTo: (OutputStream) -> Unit = { out ->
            if (isZip) {
                ZipInputStream(inputStream).use { zis ->
                    var found = false
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.lowercase(Locale.US).endsWith(".apk")) {
                            bytesWritten = zis.copyTo(out, bufferSize = 32 * 1024)
                            found = true
                            break
                        }
                        entry = zis.nextEntry
                    }
                    if (!found) error("Downloaded artifact zip did not contain an .apk file.")
                }
            } else {
                bytesWritten = inputStream.copyTo(out, bufferSize = 32 * 1024)
            }
            out.flush()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                put(MediaStore.Downloads.RELATIVE_PATH, buildDownloadsRelativePath())
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create MediaStore download entry.")
            try {
                resolver.openOutputStream(uri)?.use(writeTo)
                    ?: error("Could not open MediaStore output stream.")
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                DOWNLOADS_SUBDIR
            ).apply { mkdirs() }
            val tmp = File(dir, "$fileName.part")
            val dest = File(dir, fileName)
            try {
                FileOutputStream(tmp).use(writeTo)
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    tmp.copyTo(dest, overwrite = true)
                    tmp.delete()
                }
            } catch (t: Throwable) {
                tmp.delete()
                throw t
            }
        }
        return bytesWritten
    }
}
