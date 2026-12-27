package com.codegram.android.update

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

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
 * Pure, unit-testable semantic + build version comparison helper.
 */
object VersionComparator {
    private val buildCodeRegex = Regex("""(?i)(?:\+b(?:uild)?|\bbuild[-_\s]*|versioncode[:\s=]+)(\d+)""")
    private val numericCoreRegex = Regex("""(\d+(?:\.\d+)*)""")

    fun normalizeCore(raw: String): String {
        val trimmed = raw.trim().removePrefix("v").removePrefix("V")
        val withoutBuild = trimmed.substringBefore("+").substringBefore("-")
        return numericCoreRegex.find(withoutBuild)?.groupValues?.getOrNull(1).orEmpty()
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
        return 0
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

    private val sha256Regex = Regex("""(?i)(?:sha-?256[:\s]+)([a-f0-9]{64})""")
    private val forceBodyRegex = Regex("""(?i)(?:\[forced\]|force_update\s*[:=]\s*true)""")

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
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

    fun parseReleasesArray(
        rawJson: String,
        includePrerelease: Boolean
    ): List<AppRelease> {
        return runCatching {
            val arr = JSONArray(rawJson)
            val result = mutableListOf<AppRelease>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optBoolean("draft", false)) continue
                val isPre = obj.optBoolean("prerelease", false)
                if (isPre && !includePrerelease) continue
                val tag = obj.optString("tag_name", "").trim()
                if (tag.isEmpty()) continue
                // Stable mode only accepts v* semantic tags (or pure numeric tags).
                if (!includePrerelease && !tag.startsWith("v", ignoreCase = true) && VersionComparator.parseNumericParts(tag).isEmpty()) {
                    continue
                }
                val title = obj.optString("name", tag).trim().ifBlank { tag }
                val body = obj.optString("body", "").trim()
                val assets = obj.optJSONArray("assets") ?: continue
                val chosenAsset = pickApkAsset(assets, preferDebug = includePrerelease && isPre) ?: continue
                val url = chosenAsset.optString("browser_download_url", "").trim()
                if (url.isEmpty()) continue
                val fileName = chosenAsset.optString("name", "CodeGram-$tag.apk").trim()
                    .ifBlank { "CodeGram-$tag.apk" }
                val sizeBytes = chosenAsset.optLong("size", 0L)
                val sha = sha256Regex.find(body)?.groupValues?.getOrNull(1)?.lowercase().orEmpty()
                val publishedAt = obj.optString("published_at", "").trim()
                val remoteCode = VersionComparator.extractBuildCode(tag, body)

                result += AppRelease(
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

    fun fetchLatestUpdate(
        currentVersionName: String,
        currentVersionCode: Int,
        includePrerelease: Boolean,
        githubToken: String = ""
    ): ReleaseCheckResult {
        return runCatching {
            val reqBuilder = Request.Builder()
                .url(RELEASES_API_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "CodeGram-Android/$currentVersionName")
            if (githubToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer ${githubToken.trim()}")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (resp.code == 404) return@use ReleaseCheckResult.UpToDate
                    val hint = if (resp.code == 403 || resp.code == 429) {
                        "GitHub API rate limit reached (HTTP ${resp.code}). Sign in to GitHub or retry shortly."
                    } else {
                        "GitHub Releases check failed (HTTP ${resp.code})."
                    }
                    return@use ReleaseCheckResult.Failed(hint)
                }
                val body = resp.body?.string().orEmpty()
                val candidates = parseReleasesArray(body, includePrerelease)
                val best = selectBestUpdate(candidates, currentVersionName, currentVersionCode)
                if (best != null) ReleaseCheckResult.UpdateFound(best) else ReleaseCheckResult.UpToDate
            }
        }.getOrElse { err ->
            ReleaseCheckResult.Failed(err.message ?: "Network error while checking releases.")
        }
    }
}
