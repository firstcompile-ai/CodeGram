package com.codegram.android

import com.codegram.android.data.ReaGroupState
import com.codegram.android.data.ReaInstallStatus
import com.codegram.android.data.ReaLogic
import com.codegram.android.data.ReaToolGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaManagerTest {

    @Test
    fun parsesDynamicStatusOutputAndAdvertisesOnlyInstalledGroupsInTaskMode() {
        val output = """
            REA_GROUP:apk_core|INSTALLED|jadx 1.5.1 / apktool 2.11.0|jadx=1.5.1, apktool=2.11.0, aapt2=/usr/bin/aapt2
            REA_GROUP:cross_platform|NOT_INSTALLED||Helpers not installed
            REA_GROUP:native_bin|INSTALLED|GNU readelf (GNU Binutils) 2.42|readelf, objdump, nm, strings ready
        """.trimIndent()
        val parsed = ReaLogic.parseStatusOutput(output)
        assertEquals(ReaInstallStatus.INSTALLED, parsed[ReaToolGroup.APK_CORE]?.status)
        assertEquals("jadx 1.5.1 / apktool 2.11.0", parsed[ReaToolGroup.APK_CORE]?.detectedVersion)
        assertEquals(ReaInstallStatus.NOT_INSTALLED, parsed[ReaToolGroup.CROSS_PLATFORM]?.status)
        assertEquals(ReaInstallStatus.INSTALLED, parsed[ReaToolGroup.NATIVE_BIN]?.status)

        val merged = ReaLogic.mergeStates(ReaLogic.defaultStates(), parsed)
        val promptSection = ReaLogic.buildTaskPromptSection(merged)
        assertTrue(promptSection.contains("jadx"))
        assertTrue(promptSection.contains("readelf"))
        assertFalse(promptSection.contains("codegram-rea-rn-inspect"))

        // Empty when nothing is installed
        assertEquals("", ReaLogic.buildTaskPromptSection(ReaLogic.defaultStates()))

        // Persistence round-trip
        val decoded = ReaLogic.decodeStatesJson(ReaLogic.encodeStatesJson(merged))
        assertEquals(ReaInstallStatus.INSTALLED, decoded.first { it.group == ReaToolGroup.APK_CORE }.status)
        assertEquals(ReaInstallStatus.NOT_INSTALLED, decoded.first { it.group == ReaToolGroup.CROSS_PLATFORM }.status)

        // Allowlisted command builder
        assertEquals("bash /usr/local/bin/rea-setup.sh status", ReaLogic.buildSetupCommand("status").getOrThrow())
        assertEquals("bash /usr/local/bin/rea-setup.sh install apk_core", ReaLogic.buildSetupCommand("install", ReaToolGroup.APK_CORE).getOrThrow())
        assertTrue(ReaLogic.buildSetupCommand("rm -rf /", ReaToolGroup.APK_CORE).isFailure)
        assertTrue(ReaLogic.buildSetupCommand("install", null).isFailure)
    }

    @Test
    fun parsesStructuredProgressDeterminateIndeterminateErrorsAndCancelCleanly() {
        var st = ReaGroupState(group = ReaToolGroup.APK_CORE, status = ReaInstallStatus.INSTALLING)

        // Step resets progress to honest indeterminate
        st = ReaLogic.applyProgressLine(st, "[REA_STEP] Downloading jadx...")
        assertEquals("Downloading jadx...", st.currentStep)
        assertEquals(null, st.progressPercent)

        // Determinate real progress updates stats without spamming Live Log
        st = ReaLogic.applyProgressLine(st, "[REA_PROGRESS] 42|12.50|30.00|2.10")
        assertEquals(42, st.progressPercent)
        assertEquals(12.5f, st.downloadedMb!!, 0.001f)
        assertEquals(30.0f, st.totalMb!!, 0.001f)
        assertEquals(2.1f, st.speedMbps!!, 0.001f)
        assertEquals("12.5 / 30.0 MB | 2.10 MB/s | 42%", ReaLogic.formatTransferStats(st))
        assertEquals(1, st.logLines.size)

        // Unknown Content-Length stays honestly indeterminate (-1)
        st = ReaLogic.applyProgressLine(st, "[REA_PROGRESS] -1|4.20|0.00|1.05")
        assertEquals(null, st.progressPercent)
        assertEquals(null, st.totalMb)
        assertEquals("4.2 MB downloaded | 1.05 MB/s", ReaLogic.formatTransferStats(st))

        // Step transition resets stale transfer stats
        st = ReaLogic.applyProgressLine(st, "[REA_STEP] Extracting jadx...")
        assertEquals("Extracting jadx...", st.currentStep)
        assertEquals(null, st.progressPercent)
        assertEquals(null, st.downloadedMb)

        // Done and error lines
        st = ReaLogic.applyProgressLine(st, "[REA_DONE] apk_core|Verified")
        assertEquals(100, st.progressPercent)
        assertEquals("Verified", st.currentStep)

        st = ReaLogic.applyProgressLine(st, "[REA_ERROR] GitHub API HTTP 403")
        assertEquals("GitHub API HTTP 403", st.lastError)
        assertEquals("Failed", st.currentStep)
        assertEquals(null, st.progressPercent)

        // Trailing log cap
        repeat(80) { idx ->
            st = ReaLogic.applyProgressLine(st, "Setting up pkg-$idx ...")
        }
        assertEquals(ReaLogic.MAX_LOG_LINES, st.logLines.size)
        assertEquals("Setting up pkg-79 ...", st.logLines.last())

        // Cancel preserves log tail and resets transfer stats cleanly
        val cancelled = ReaLogic.markCancelled(st)
        assertEquals(ReaInstallStatus.CANCELLED, cancelled.status)
        assertEquals("Cancelled - tap Install to retry", cancelled.currentStep)
        assertEquals(null, cancelled.progressPercent)
        assertEquals("", cancelled.lastError)
        assertFalse(cancelled.verified)
        assertEquals("Cancelled by user", cancelled.logLines.last())
    }
}
