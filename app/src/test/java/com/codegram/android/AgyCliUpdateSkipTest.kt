package com.codegram.android

import com.codegram.android.update.AgyCliVersionParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgyCliUpdateSkipTest {

    @Test
    fun parsesInstalledAndRemoteAgyVersionsHonestly() {
        assertEquals("1.6.4", AgyCliVersionParser.parseInstalledVersion("agy version 1.6.4\n"))
        assertEquals("1.7.0", AgyCliVersionParser.parseInstalledVersion("\u001B[32mv1.7.0\u001B[0m"))
        assertNull(AgyCliVersionParser.parseInstalledVersion(""))

        assertEquals(
            "1.8.2",
            AgyCliVersionParser.parseRemoteVersionFromOutput("Latest version available: 1.8.2\n")
        )
        assertEquals(
            "1.9.0",
            AgyCliVersionParser.parseRemoteVersionFromOutput("#!/usr/bin/env bash\nVERSION=\"1.9.0\"\n")
        )
        // Random text without explicit version/latest marker must NOT fabricate a version
        assertNull(AgyCliVersionParser.parseRemoteVersionFromOutput("Checking environment... ok 2026"))
    }

    @Test
    fun skipDownloadLaterSuppressesOnlySkippedVersionUntilNewerArrives() {
        // Not skipped -> prompt
        assertTrue(
            AgyCliVersionParser.shouldPromptUpdate(
                installedVersion = "1.6.4",
                latestVersion = "1.7.0",
                skippedVersion = "",
                manualCheck = false
            )
        )
        // Skipped exact version -> suppress on automatic check
        assertFalse(
            AgyCliVersionParser.shouldPromptUpdate(
                installedVersion = "1.6.4",
                latestVersion = "1.7.0",
                skippedVersion = "1.7.0",
                manualCheck = false
            )
        )
        // Manual check overrides skip so user can always update on demand
        assertTrue(
            AgyCliVersionParser.shouldPromptUpdate(
                installedVersion = "1.6.4",
                latestVersion = "1.7.0",
                skippedVersion = "1.7.0",
                manualCheck = true
            )
        )
        // Newer version after skipped version -> prompt automatically again
        assertTrue(
            AgyCliVersionParser.shouldPromptUpdate(
                installedVersion = "1.6.4",
                latestVersion = "1.7.1",
                skippedVersion = "1.7.0",
                manualCheck = false
            )
        )
        // Already up to date -> never prompt
        assertFalse(
            AgyCliVersionParser.shouldPromptUpdate(
                installedVersion = "1.7.0",
                latestVersion = "1.7.0",
                skippedVersion = "",
                manualCheck = true
            )
        )
    }
}
