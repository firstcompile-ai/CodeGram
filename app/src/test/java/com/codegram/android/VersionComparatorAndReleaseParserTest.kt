package com.codegram.android

import com.codegram.android.update.AppUpdateChecker
import com.codegram.android.update.VersionComparator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionComparatorAndReleaseParserTest {

    @Test
    fun semanticAndBuildCodeComparisonWorks() {
        assertTrue(VersionComparator.isNewer("v1.0.3", "1.0.2"))
        assertTrue(VersionComparator.isNewer("v1.2.0", "1.1.9"))
        assertTrue(VersionComparator.isNewer("2.0.0", "1.99.99"))
        assertFalse(VersionComparator.isNewer("v1.0.2", "1.0.2"))
        assertFalse(VersionComparator.isNewer("v1.0.1", "1.0.2"))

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
}
