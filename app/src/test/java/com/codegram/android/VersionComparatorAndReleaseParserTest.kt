package com.codegram.android

import com.codegram.android.update.AppUpdateChecker
import com.codegram.android.update.HttpResponseData
import com.codegram.android.update.ReleaseCheckResult
import com.codegram.android.update.VersionComparator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class VersionComparatorAndReleaseParserTest {

    @Test
    fun semanticAndBuildCodeComparisonWorks() {
        assertTrue(VersionComparator.isNewer("v1.0.3", "1.0.2"))
        assertTrue(VersionComparator.isNewer("v1.2.0", "1.1.9"))
        assertTrue(VersionComparator.isNewer("2.0.0", "1.99.99"))
        assertTrue(VersionComparator.isNewer("v2.0.1", "2.0.0", remoteVersionCode = null, currentVersionCode = 4))
        assertFalse(VersionComparator.isNewer("v1.0.2", "1.0.2"))
        assertFalse(VersionComparator.isNewer("v1.0.1", "1.0.2"))

        // Pre-release SemVer ordering
        assertTrue(VersionComparator.isNewer("v2.0.1", "2.0.1-beta.1"))
        assertTrue(VersionComparator.isNewer("v2.0.1-beta.2", "2.0.1-beta.1"))
        assertTrue(VersionComparator.isNewer("v2.0.1-beta.1", "2.0.0"))
        assertFalse(VersionComparator.isNewer("v2.0.1-beta.1", "2.0.1"))

        // Build code tie-breaker when semantic version matches
        assertTrue(VersionComparator.isNewer("v1.0.2+build4", "1.0.2", remoteVersionCode = 4, currentVersionCode = 3))
        assertFalse(VersionComparator.isNewer("v1.0.2+build3", "1.0.2", remoteVersionCode = 3, currentVersionCode = 3))
        assertFalse(VersionComparator.isNewer("v1.0.2+build2", "1.0.2", remoteVersionCode = 2, currentVersionCode = 3))
        assertEquals(12, VersionComparator.extractBuildCode("v1.2.0", "versionCode: 12\nBug fixes"))
    }

    @Test
    fun forcedTagDetectionMatchesAllSupportedForms() {
        assertTrue(AppUpdateChecker.isForcedRelease("v1.1.0 [FORCED]", "Release 1.1", "notes"))
        assertTrue(AppUpdateChecker.isForcedRelease("v1.1.0", "Critical [forced] update", "notes"))
        assertTrue(AppUpdateChecker.isForcedRelease("v1.1.0", "Release 1.1", "Please update.\nforce_update: true"))
        assertTrue(AppUpdateChecker.isForcedRelease("v1.1.0", "Release 1.1", "force_update=true"))
        assertFalse(AppUpdateChecker.isForcedRelease("v1.1.0", "Minor polish", "Performance improvements."))
    }

    @Test
    fun stableVsPrereleaseFilteringAndApkSelection() {
        val sampleJson = """
            [
              {
                "tag_name": "v1.1.0-beta.1",
                "name": "Beta Debug Build [FORCED]",
                "prerelease": true,
                "draft": false,
                "body": "Testing build",
                "assets": [
                  {
                    "name": "CodeGram-release.apk",
                    "browser_download_url": "https://example.com/CodeGram-release-beta.apk",
                    "size": 12000000
                  },
                  {
                    "name": "CodeGram-debug.apk",
                    "browser_download_url": "https://example.com/CodeGram-debug-beta.apk",
                    "size": 14000000
                  }
                ]
              },
              {
                "tag_name": "v1.0.5",
                "name": "Stable 1.0.5",
                "prerelease": false,
                "draft": false,
                "body": "SHA-256: 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef\nStable fixes",
                "assets": [
                  {
                    "name": "CodeGram-debug.apk",
                    "browser_download_url": "https://example.com/CodeGram-debug-105.apk",
                    "size": 13000000
                  },
                  {
                    "name": "CodeGram-v1.0.5-release.apk",
                    "browser_download_url": "https://example.com/CodeGram-v1.0.5-release.apk",
                    "size": 10000000
                  }
                ]
              },
              {
                "tag_name": "v9.9.9",
                "name": "Draft Release",
                "prerelease": false,
                "draft": true,
                "body": "Should be ignored",
                "assets": [
                  {
                    "name": "CodeGram-v9.9.9-release.apk",
                    "browser_download_url": "https://example.com/CodeGram-draft.apk",
                    "size": 9000000
                  }
                ]
              }
            ]
        """.trimIndent()

        // Stable mode excludes prerelease and draft, picks signed release APK
        val stable = AppUpdateChecker.parseReleasesArray(sampleJson, includePrerelease = false)
        assertEquals(1, stable.size)
        val bestStable = AppUpdateChecker.selectBestUpdate(stable, "1.0.2", 3)
        assertNotNull(bestStable)
        assertEquals("v1.0.5", bestStable!!.tagName)
        assertEquals("CodeGram-v1.0.5-release.apk", bestStable.apkFileName)
        assertFalse(bestStable.isForced)
        assertEquals(64, bestStable.expectedSha256.length)

        // Pre-release mode includes beta, marks forced, prefers debug APK for pre-release
        val withPre = AppUpdateChecker.parseReleasesArray(sampleJson, includePrerelease = true)
        assertEquals(2, withPre.size)
        val bestPre = AppUpdateChecker.selectBestUpdate(withPre, "1.0.2", 3)
        assertNotNull(bestPre)
        assertEquals("v1.1.0-beta.1", bestPre!!.tagName)
        assertEquals("CodeGram-debug.apk", bestPre.apkFileName)
        assertTrue(bestPre.isForced)
        assertTrue(bestPre.isPrerelease)

        // Already up to date returns null
        assertNull(AppUpdateChecker.selectBestUpdate(stable, "1.0.5", 3))
    }

    @Test
    fun fallsBackToUnauthenticatedOnExpiredToken401AndFindsV201() {
        val v201Json = """
            [
              {
                "tag_name": "v2.0.1",
                "name": "CodeGram v2.0.1",
                "prerelease": false,
                "draft": false,
                "body": "SHA-256: e30dca34bf387abed8f1f3bd7adc1540ad13ba70c288dd2271c90d86004608dd",
                "assets": [
                  {
                    "name": "CodeGram-v2.0.1.apk",
                    "browser_download_url": "https://github.com/firstcompile-ai/CodeGram/releases/download/v2.0.1/CodeGram-v2.0.1.apk",
                    "size": 14746774
                  }
                ]
              }
            ]
        """.trimIndent()

        val seenTokens = mutableListOf<String>()
        val result = AppUpdateChecker.fetchLatestUpdateWithExecutor(
            currentVersionName = "2.0.0",
            currentVersionCode = 4,
            includePrerelease = false,
            githubToken = "Bearer expired_token_123\n"
        ) { url, token ->
            seenTokens += token
            assertEquals(AppUpdateChecker.RELEASES_API_URL, url)
            if (token.isNotBlank()) HttpResponseData(401, """{"message":"Bad credentials"}""")
            else HttpResponseData(200, v201Json)
        }

        assertEquals(listOf("expired_token_123", ""), seenTokens)
        assertTrue(result is ReleaseCheckResult.UpdateFound)
        val rel = (result as ReleaseCheckResult.UpdateFound).release
        assertEquals("v2.0.1", rel.tagName)
        assertEquals("CodeGram-v2.0.1.apk", rel.apkFileName)
    }

    @Test
    fun fallsBackToLatestReleaseEndpointAndReportsRealErrors() {
        val singleLatestJson = """
            {
              "tag_name": "v2.0.1",
              "name": "CodeGram v2.0.1",
              "prerelease": false,
              "draft": false,
              "body": "Stable release",
              "assets": [
                {
                  "name": "CodeGram-v2.0.1.apk",
                  "browser_download_url": "https://example.com/CodeGram-v2.0.1.apk",
                  "size": 14746774
                }
              ]
            }
        """.trimIndent()

        val seenUrls = mutableListOf<String>()
        val fallbackRes = AppUpdateChecker.fetchLatestUpdateWithExecutor(
            currentVersionName = "2.0.0",
            currentVersionCode = 4,
            includePrerelease = false
        ) { url, _ ->
            seenUrls += url
            if (url == AppUpdateChecker.RELEASES_API_URL) HttpResponseData(200, "[]")
            else HttpResponseData(200, singleLatestJson)
        }
        assertEquals(
            listOf(AppUpdateChecker.RELEASES_API_URL, AppUpdateChecker.LATEST_RELEASE_API_URL),
            seenUrls
        )
        assertTrue(fallbackRes is ReleaseCheckResult.UpdateFound)

        val rateLimitRes = AppUpdateChecker.fetchLatestUpdateWithExecutor("2.0.0", 4, false) { _, _ ->
            HttpResponseData(403, "")
        }
        assertEquals(ReleaseCheckResult.Failed("GitHub rate limit (HTTP 403)"), rateLimitRes)

        val http500Res = AppUpdateChecker.fetchLatestUpdateWithExecutor("2.0.0", 4, false) { _, _ ->
            HttpResponseData(500, "")
        }
        assertEquals(ReleaseCheckResult.Failed("GitHub check failed (HTTP 500)"), http500Res)

        assertEquals(
            "No internet connection (DNS failed)",
            AppUpdateChecker.formatNetworkFailure(UnknownHostException("api.github.com"))
        )
        assertEquals(
            "GitHub request timed out",
            AppUpdateChecker.formatNetworkFailure(SocketTimeoutException("timeout"))
        )
        assertEquals("CodeGram-Android/2.0.0", AppUpdateChecker.buildUserAgent("2.0.0"))
        assertEquals("CodeGram-Android", AppUpdateChecker.buildUserAgent(""))
    }
}
