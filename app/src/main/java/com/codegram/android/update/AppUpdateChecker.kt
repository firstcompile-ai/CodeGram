package com.codegram.android.update

import com.codegram.android.data.GitHubTokenResolver
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

data class AppRelease(
    val tagName: String,
    val title: String,
    val releaseNotes: String,
    val apkDownloadUrl: String,
    val apkFileName: String,
    val apkSizeBytes: Long,
    val isPrerelease: Boolean,
    val isForced: Boolean,
    val expectedSha256: String = "",
    val publishedAt: String = "",
    val remoteVersionCode: Int? = null
)

/**
 * Pure, unit-testable semantic + pre-release + build version comparison helper.
 */
object VersionComparator {
    private val buildCodeRegex = Regex("""(?i)(?:\+b(?:uild)?|\bbuild[-_\s]*|versioncode[:\s=]+)(\d+)""")
    private val numericCoreRegex = Regex("""(\d+(?:\.\d+)*)""")

    fun normalizeCore(raw: String): String {
        val trimmed = raw.trim().removePrefix("v").removePrefix("V")
        val withoutBuild = trimmed.substringBefore("+").substringBefore("-")
        return numericCoreRegex.find(withoutBuild)?.groupValues?.getOrNull(1).orEmpty()
    }

    fun extractPrerelease(raw: String): String {
        val withoutBuild = raw.trim().removePrefix("v").removePrefix("V").substringBefore("+")
        val dashIdx = withoutBuild.indexOf('-')
        if (dashIdx < 0) return ""
        return withoutBuild.substring(dashIdx + 1).trim()
    }

    fun extractBuildCode(raw: String, releaseBody: String = ""): Int? {
        buildCodeRegex.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        if (releaseBody.isNotBlank()) {
            buildCodeRegex.find(releaseBody)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        }
        return null
    }

    fun parseNumericParts(raw: String): List<Int> {
        val core = normalizeCore(raw)
        if (core.isEmpty()) return emptyList()
        return core.split(".").mapNotNull { it.toIntOrNull() }
    }

    private fun comparePrerelease(preA: String, preB: String): Int {
        if (preA.isEmpty() && preB.isEmpty()) return 0
        if (preA.isEmpty()) return 1 // Stable release > pre-release with same core
        if (preB.isEmpty()) return -1
        val partsA = preA.split(".")
        val partsB = preB.split(".")
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            if (i >= partsA.size) return -1
            if (i >= partsB.size) return 1
            val a = partsA[i]
            val b = partsB[i]
            val numA = a.toIntOrNull()
            val numB = b.toIntOrNull()
            val cmp = when {
                numA != null && numB != null -> numA.compareTo(numB)
                numA != null -> -1 // Numeric identifiers have lower precedence than non-numeric
                numB != null -> 1
                else -> a.compareTo(b, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    /**
     * Returns positive if [a] > [b], negative if [a] < [b], 0 if equal.
     */
    fun compareSemantic(a: String, b: String): Int {
        val pa = parseNumericParts(a)
        val pb = parseNumericParts(b)
        if (pa.isEmpty() && pb.isEmpty()) return a.trim().compareTo(b.trim(), ignoreCase = true)
        if (pa.isEmpty()) return -1
        if (pb.isEmpty()) return 1
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return comparePrerelease(extractPrerelease(a), extractPrerelease(b))
    }

    /**
     * Returns true when [remoteTag] (and optional [remoteVersionCode]) is strictly newer than
     * [currentVersionName] / [currentVersionCode].
     */
    fun isNewer(
        remoteTag: String,
        currentVersionName: String,
        remoteVersionCode: Int? = null,
        currentVersionCode: Int? = null
    ): Boolean {
        val semCmp = compareSemantic(remoteTag, currentVersionName)
        if (semCmp > 0) return true
        if (semCmp < 0) return false
        if (remoteVersionCode != null && currentVersionCode != null) {
            return remoteVersionCode > currentVersionCode
        }
        return false
    }
}

data class HttpResponseData(
    val code: Int,
    val body: String
)

sealed interface ReleaseCheckResult {
    data class UpdateFound(val release: AppRelease) : ReleaseCheckResult
    data object UpToDate : ReleaseCheckResult
    data class Failed(val message: String) : ReleaseCheckResult
}

/**
 * Real zero-backend GitHub Releases API checker for firstcompile-ai/CodeGram.
 */
object AppUpdateChecker {
    const val RELEASES_API_URL =
        "https://api.github.com/repos/firstcompile-ai/CodeGram/releases?per_page=10"
    const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/firstcompile-ai/CodeGram/releases/latest"
    const val USER_AGENT_PREFIX = "CodeGram-Android"

    private val sha256Regex = Regex("""(?i)(?:sha-?256[:\s]+)([a-f0-9]{64})""")
    private val forceBodyRegex = Regex("""(?i)(?:\[forced\]|force_update\s*[:=]\s*true)""")

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun formatNetworkFailure(err: Throwable): String {
        val msg = err.message?.trim().orEmpty()
        return when (err) {
            is UnknownHostException -> "No internet connection (DNS failed)"
            is SocketTimeoutException, is InterruptedIOException -> "GitHub request timed out"
            is SSLException -> "Secure connection (TLS) failed"
            else -> if (msg.isNotBlank()) msg.take(90) else "Network error while checking releases"
        }
    }

    fun buildUserAgent(currentVersionName: String): String {
        val clean = currentVersionName.trim()
        return if (clean.isEmpty()) USER_AGENT_PREFIX else "$USER_AGENT_PREFIX/$clean"
    }

    fun isForcedRelease(tag: String, title: String, body: String): Boolean {
        return tag.contains("[FORCED]", ignoreCase = true) ||
            title.contains("[FORCED]", ignoreCase = true) ||
            forceBodyRegex.containsMatchIn(body)
    }

    fun pickApkAsset(assets: JSONArray, preferDebug: Boolean): JSONObject? {
        val apkAssets = mutableListOf<JSONObject>()
        for (i in 0 until assets.length()) {
            val obj = assets.optJSONObject(i) ?: continue
            val name = obj.optString("name", "")
            val url = obj.optString("browser_download_url", "")
            if (name.lowercase().endsWith(".apk") && url.isNotBlank()) {
                apkAssets += obj
            }
        }
        if (apkAssets.isEmpty()) return null
        return if (preferDebug) {
            apkAssets.firstOrNull { it.optString("name").contains("debug", ignoreCase = true) }
                ?: apkAssets.first()
        } else {
            apkAssets.firstOrNull {
                val lower = it.optString("name").lowercase()
                lower.contains("release") && !lower.contains("debug")
            } ?: apkAssets.firstOrNull {
                !it.optString("name").contains("debug", ignoreCase = true)
            } ?: apkAssets.first()
        }
    }

    private fun parseReleaseObject(
        obj: JSONObject,
        includePrerelease: Boolean
    ): AppRelease? {
        if (obj.optBoolean("draft", false)) return null
        val isPre = obj.optBoolean("prerelease", false)
        if (isPre && !includePrerelease) return null
        val tag = obj.optString("tag_name", "").trim()
        if (tag.isEmpty()) return null
        if (!includePrerelease && !tag.startsWith("v", ignoreCase = true) && VersionComparator.parseNumericParts(tag).isEmpty()) {
            return null
        }
        val title = obj.optString("name", tag).trim().ifBlank { tag }
        val body = obj.optString("body", "").trim()
        val assets = obj.optJSONArray("assets") ?: return null
        val chosenAsset = pickApkAsset(assets, preferDebug = includePrerelease && isPre) ?: return null
        val url = chosenAsset.optString("browser_download_url", "").trim()
        if (url.isEmpty()) return null
        val fileName = chosenAsset.optString("name", "CodeGram-$tag.apk").trim()
            .ifBlank { "CodeGram-$tag.apk" }
        val sizeBytes = chosenAsset.optLong("size", 0L)
        val sha = sha256Regex.find(body)?.groupValues?.getOrNull(1)?.lowercase().orEmpty()
        val publishedAt = obj.optString("published_at", "").trim()
        val remoteCode = VersionComparator.extractBuildCode(tag, body)

        return AppRelease(
            tagName = tag,
            title = title,
            releaseNotes = body.ifBlank { "Stability improvements, refinements, and fixes." },
            apkDownloadUrl = url,
            apkFileName = fileName,
            apkSizeBytes = sizeBytes,
            isPrerelease = isPre,
            isForced = isForcedRelease(tag, title, body),
            expectedSha256 = sha,
            publishedAt = publishedAt,
            remoteVersionCode = remoteCode
        )
    }

    fun parseSingleReleaseJson(
        rawJson: String,
        includePrerelease: Boolean = false
    ): AppRelease? {
        return runCatching {
            parseReleaseObject(JSONObject(rawJson), includePrerelease)
        }.getOrNull()
    }

    fun parseReleasesArray(
        rawJson: String,
        includePrerelease: Boolean
    ): List<AppRelease> {
        return runCatching {
            val arr = JSONArray(rawJson)
            val result = mutableListOf<AppRelease>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseReleaseObject(obj, includePrerelease)?.let { result += it }
            }
            result
        }.getOrDefault(emptyList())
    }

    fun selectBestUpdate(
        releases: List<AppRelease>,
        currentVersionName: String,
        currentVersionCode: Int
    ): AppRelease? {
        return releases
            .filter { rel ->
                VersionComparator.isNewer(
                    remoteTag = rel.tagName,
                    currentVersionName = currentVersionName,
                    remoteVersionCode = rel.remoteVersionCode,
                    currentVersionCode = currentVersionCode
                )
            }
            .maxWithOrNull { a, b ->
                val cmp = VersionComparator.compareSemantic(a.tagName, b.tagName)
                if (cmp != 0) cmp
                else (a.remoteVersionCode ?: 0).compareTo(b.remoteVersionCode ?: 0)
            }
    }

    private fun executeGet(
        url: String,
        currentVersionName: String,
        bearerToken: String
    ): HttpResponseData {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", buildUserAgent(currentVersionName))
        if (bearerToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $bearerToken")
        }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            return HttpResponseData(code = resp.code, body = resp.body?.string().orEmpty())
        }
    }

    private fun executeWithAuthFallback(
        url: String,
        cleanToken: String,
        executor: (url: String, token: String) -> HttpResponseData
    ): HttpResponseData {
        val initial = executor(url, cleanToken)
        // Public repo checks must never fail just because a saved GitHub token expired or was revoked.
        if (cleanToken.isNotBlank() && (initial.code == 401 || initial.code == 403)) {
            return executor(url, "")
        }
        return initial
    }

    internal fun fetchLatestUpdateWithExecutor(
        currentVersionName: String,
        currentVersionCode: Int,
        includePrerelease: Boolean,
        githubToken: String = "",
        executor: (url: String, token: String) -> HttpResponseData
    ): ReleaseCheckResult {
        val cleanToken = GitHubTokenResolver.sanitizeToken(githubToken)
        return runCatching {
            val listResp = executeWithAuthFallback(RELEASES_API_URL, cleanToken, executor)
            if (listResp.code == 404) return@runCatching ReleaseCheckResult.UpToDate
            if (listResp.code !in 200..299) {
                val hint = if (listResp.code == 403 || listResp.code == 429) {
                    "GitHub rate limit (HTTP ${listResp.code})"
                } else {
                    "GitHub check failed (HTTP ${listResp.code})"
                }
                return@runCatching ReleaseCheckResult.Failed(hint)
            }
            val candidates = parseReleasesArray(listResp.body, includePrerelease).toMutableList()

            // Stable fallback: if top 10 releases had no newer stable build (e.g. crowded by pre-releases),
            // check releases/latest directly.
            val bestFromList = selectBestUpdate(candidates, currentVersionName, currentVersionCode)
            if (bestFromList != null) {
                return@runCatching ReleaseCheckResult.UpdateFound(bestFromList)
            }
            if (!includePrerelease) {
                val latestResp = executeWithAuthFallback(LATEST_RELEASE_API_URL, cleanToken, executor)
                if (latestResp.code in 200..299) {
                    parseSingleReleaseJson(latestResp.body, includePrerelease = false)?.let { latestRel ->
                        candidates += latestRel
                    }
                }
                val bestOverall = selectBestUpdate(candidates, currentVersionName, currentVersionCode)
                if (bestOverall != null) {
                    return@runCatching ReleaseCheckResult.UpdateFound(bestOverall)
                }
            }
            ReleaseCheckResult.UpToDate
        }.getOrElse { err ->
            ReleaseCheckResult.Failed(formatNetworkFailure(err))
        }
    }

    fun fetchLatestUpdate(
        currentVersionName: String,
        currentVersionCode: Int,
        includePrerelease: Boolean,
        githubToken: String = ""
    ): ReleaseCheckResult {
        return fetchLatestUpdateWithExecutor(
            currentVersionName = currentVersionName,
            currentVersionCode = currentVersionCode,
            includePrerelease = includePrerelease,
            githubToken = githubToken
        ) { url, token ->
            executeGet(url = url, currentVersionName = currentVersionName, bearerToken = token)
        }
    }
}
